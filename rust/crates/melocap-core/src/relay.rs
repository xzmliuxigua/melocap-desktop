//! 内置本地回环 HTTP FLV 扇出中继（对齐 Kotlin `LiveFlvRelay.kt`）。

use crate::flv::{self, FlvTag};
use percent_encoding::{percent_decode_str, utf8_percent_encode, NON_ALPHANUMERIC};
use std::collections::{HashMap, VecDeque};
use std::io;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::{mpsc, Notify, Semaphore};

const MAX_GOP_TAGS: usize = 720;
const MAX_GOP_BYTES: usize = 16 * 1024 * 1024;
const AUDIO_ONLY_MAX_TAGS: usize = 40;
const SUBSCRIBER_QUEUE_CAPACITY: usize = 640;
const REBASE_STEP_MS: i64 = 33;
const MAX_CONCURRENT_CLIENTS: usize = 16;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LocalRelayStream {
    pub url: String,
    pub quality_label: Option<String>,
}

#[derive(Clone)]
struct TimestampedTag {
    tag: FlvTag,
    out_ts: i64,
    rebase_timestamp: bool,
}

struct SubscriberEntry {
    tx: mpsc::Sender<TimestampedTag>,
    closed: Arc<AtomicBool>,
    awaiting_keyframe: bool,
    pending_rebase: bool,
}

struct ChannelState {
    script_tag: Option<FlvTag>,
    video_config: Option<FlvTag>,
    audio_config: Option<FlvTag>,
    seen_video: bool,
    awaiting_gop_start: bool,
    gop_truncated: bool,
    current_gop: VecDeque<TimestampedTag>,
    current_gop_bytes: usize,
    subscribers: Vec<SubscriberEntry>,
    quality_label: Option<String>,
}

impl Default for ChannelState {
    fn default() -> Self {
        Self {
            script_tag: None,
            video_config: None,
            audio_config: None,
            seen_video: false,
            awaiting_gop_start: false,
            gop_truncated: false,
            current_gop: VecDeque::with_capacity(64),
            current_gop_bytes: 0,
            subscribers: Vec::new(),
            quality_label: None,
        }
    }
}

struct InitSnapshot {
    script_tag: Option<FlvTag>,
    video_config: Option<FlvTag>,
    audio_config: Option<FlvTag>,
    gop: Vec<TimestampedTag>,
    has_video: bool,
}

struct HubInner {
    channels: Mutex<HashMap<String, Arc<RelayChannel>>>,
    listening_port: AtomicUsize,
    server_started: AtomicBool,
    shutdown_notify: Notify,
    client_slots: Arc<Semaphore>,
}

/// 录看同源非阻塞本地 FLV 中继中心。
#[derive(Clone)]
pub struct LiveFlvRelayHub {
    inner: Arc<HubInner>,
}

impl Default for LiveFlvRelayHub {
    fn default() -> Self {
        Self::new()
    }
}

impl LiveFlvRelayHub {
    pub fn new() -> Self {
        Self {
            inner: Arc::new(HubInner {
                channels: Mutex::new(HashMap::new()),
                listening_port: AtomicUsize::new(0),
                server_started: AtomicBool::new(false),
                shutdown_notify: Notify::new(),
                client_slots: Arc::new(Semaphore::new(MAX_CONCURRENT_CLIENTS)),
            }),
        }
    }

    pub fn listening_port(&self) -> u16 {
        self.inner.listening_port.load(Ordering::Acquire) as u16
    }

    /// 懒启动回环 HTTP 服务（必须在 Tokio runtime 内调用）。
    pub fn ensure_started(&self) -> io::Result<u16> {
        let port = self.listening_port();
        if port > 0 {
            return Ok(port);
        }
        let std_listener = std::net::TcpListener::bind(("127.0.0.1", 0))?;
        std_listener.set_nonblocking(true)?;
        let bound_port = std_listener.local_addr()?.port();
        let listener = TcpListener::from_std(std_listener)?;

        if self
            .inner
            .server_started
            .compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire)
            .is_ok()
        {
            self.inner
                .listening_port
                .store(bound_port as usize, Ordering::Release);
            let inner = Arc::clone(&self.inner);
            tokio::spawn(async move {
                run_accept_loop(inner, listener).await;
            });
            Ok(bound_port)
        } else {
            drop(listener);
            Ok(self.listening_port())
        }
    }

    pub fn open_channel(
        &self,
        key: impl Into<String>,
        quality_label: Option<String>,
    ) -> io::Result<Arc<RelayChannel>> {
        self.ensure_started()?;
        let key = key.into();
        let channel = Arc::new(RelayChannel {
            key: key.clone(),
            hub: Arc::clone(&self.inner),
            closed: AtomicBool::new(false),
            has_media: AtomicBool::new(false),
            video_ready: AtomicBool::new(true),
            state: Mutex::new(ChannelState {
                quality_label,
                ..ChannelState::default()
            }),
        });
        let previous = {
            let mut map = self.inner.channels.lock().unwrap();
            map.insert(key, Arc::clone(&channel))
        };
        if let Some(prev) = previous {
            prev.close();
        }
        Ok(channel)
    }

    pub fn resolve_local_stream(&self, candidate_keys: &[&str]) -> Option<LocalRelayStream> {
        let port = self.listening_port();
        if port == 0 {
            return None;
        }
        let map = self.inner.channels.lock().unwrap();
        for raw in candidate_keys {
            let k = raw.trim();
            if k.is_empty() {
                continue;
            }
            let Some(ch) = map.get(k) else {
                continue;
            };
            if !ch.is_ready_for_preview() {
                continue;
            }
            let encoded = utf8_percent_encode(&ch.key, NON_ALPHANUMERIC).to_string();
            return Some(LocalRelayStream {
                url: format!("http://127.0.0.1:{port}/live/{encoded}.flv"),
                quality_label: ch.quality_label(),
            });
        }
        None
    }

    pub fn shutdown(&self) {
        let channels: Vec<Arc<RelayChannel>> = {
            let mut map = self.inner.channels.lock().unwrap();
            map.drain().map(|(_, ch)| ch).collect()
        };
        for ch in channels {
            ch.close();
        }
        self.inner.listening_port.store(0, Ordering::Release);
        self.inner.server_started.store(false, Ordering::Release);
        self.inner.shutdown_notify.notify_waiters();
    }
}

pub struct RelayChannel {
    key: String,
    hub: Arc<HubInner>,
    closed: AtomicBool,
    has_media: AtomicBool,
    video_ready: AtomicBool,
    state: Mutex<ChannelState>,
}

impl RelayChannel {
    pub fn key(&self) -> &str {
        &self.key
    }

    pub fn is_open(&self) -> bool {
        !self.closed.load(Ordering::Acquire)
    }

    pub fn is_ready_for_preview(&self) -> bool {
        self.is_open()
            && self.has_media.load(Ordering::Acquire)
            && self.video_ready.load(Ordering::Acquire)
    }

    pub fn quality_label(&self) -> Option<String> {
        self.state.lock().unwrap().quality_label.clone()
    }

    pub fn update_quality_label(&self, label: Option<String>) {
        if let Some(clean) = label.and_then(|s| {
            let t = s.trim().to_string();
            (!t.is_empty()).then_some(t)
        }) {
            self.state.lock().unwrap().quality_label = Some(clean);
        }
    }

    pub fn subscriber_count(&self) -> usize {
        self.state.lock().unwrap().subscribers.len()
    }

    pub fn on_stream_reset(&self) {
        if !self.is_open() {
            return;
        }
        let mut st = self.state.lock().unwrap();
        st.current_gop.clear();
        st.current_gop_bytes = 0;
        st.gop_truncated = false;
        st.awaiting_gop_start = st.seen_video;
        let seen_video = st.seen_video;
        for sub in &mut st.subscribers {
            sub.awaiting_keyframe = seen_video;
            sub.pending_rebase = true;
        }
    }

    /// 非阻塞推流入口：锁内完成 GOP 更新与 `try_send` 扇出，绝不阻塞录制写盘。
    pub fn on_tag(&self, tag: FlvTag, out_ts: i64) {
        if !self.is_open() || tag.is_video_sequence_end() {
            return;
        }
        let entry = TimestampedTag {
            tag,
            out_ts,
            rebase_timestamp: false,
        };
        let mut is_header_update = false;

        let mut st = self.state.lock().unwrap();
        if !self.is_open() {
            return;
        }
        if entry.tag.is_video() && !st.seen_video {
            st.seen_video = true;
            st.current_gop.clear();
            st.current_gop_bytes = 0;
            st.gop_truncated = false;
            st.awaiting_gop_start = true;
            self.has_media.store(false, Ordering::Release);
            self.video_ready
                .store(st.video_config.is_some(), Ordering::Release);
        }

        if entry.tag.is_script() {
            st.script_tag = Some(entry.tag.clone());
            is_header_update = true;
        } else if entry.tag.is_video_config() {
            if st
                .video_config
                .as_ref()
                .is_some_and(|prev| prev.data == entry.tag.data)
            {
                return;
            }
            st.video_config = Some(entry.tag.clone());
            self.video_ready.store(true, Ordering::Release);
            is_header_update = true;
        } else if entry.tag.is_audio_config() {
            if st
                .audio_config
                .as_ref()
                .is_some_and(|prev| prev.data == entry.tag.data)
            {
                return;
            }
            st.audio_config = Some(entry.tag.clone());
            is_header_update = true;
        } else if st.seen_video {
            if entry.tag.is_video() && entry.tag.is_keyframe() {
                st.current_gop.clear();
                st.current_gop_bytes = 0;
                st.gop_truncated = false;
                st.awaiting_gop_start = false;
                if st.video_config.is_some() {
                    self.has_media.store(true, Ordering::Release);
                }
            }
            if !st.awaiting_gop_start && !st.gop_truncated {
                if st.current_gop.len() < MAX_GOP_TAGS
                    && st.current_gop_bytes + entry.tag.data.len() <= MAX_GOP_BYTES
                {
                    st.current_gop_bytes += entry.tag.data.len();
                    st.current_gop.push_back(entry.clone());
                } else {
                    st.current_gop.clear();
                    st.current_gop_bytes = 0;
                    st.gop_truncated = true;
                }
            }
        } else if entry.tag.is_audio() {
            self.has_media.store(true, Ordering::Release);
            self.video_ready.store(true, Ordering::Release);
            while st.current_gop.len() >= AUDIO_ONLY_MAX_TAGS {
                if let Some(dropped) = st.current_gop.pop_front() {
                    st.current_gop_bytes = st.current_gop_bytes.saturating_sub(dropped.tag.data.len());
                }
            }
            st.current_gop_bytes += entry.tag.data.len();
            st.current_gop.push_back(entry.clone());
        }

        if st.subscribers.is_empty() {
            return;
        }

        let seen_video = st.seen_video;
        st.subscribers.retain_mut(|sub| {
            if sub.closed.load(Ordering::Acquire) {
                return false;
            }
            if sub.awaiting_keyframe {
                if is_header_update {
                    // 序列头照常下发
                } else if (seen_video && entry.tag.is_video() && entry.tag.is_keyframe())
                    || (!seen_video && entry.tag.is_audio())
                {
                    sub.awaiting_keyframe = false;
                } else {
                    return true;
                }
            }

            let mut to_send = entry.clone();
            if !is_header_update && sub.pending_rebase {
                to_send.rebase_timestamp = true;
            }

            match sub.tx.try_send(to_send) {
                Ok(()) => {
                    if !is_header_update && sub.pending_rebase {
                        sub.pending_rebase = false;
                    }
                    true
                }
                Err(mpsc::error::TrySendError::Full(_)) => {
                    // 慢消费端背压保护：标记等待下一关键帧并重锚时间戳，绝不阻塞发布端
                    sub.awaiting_keyframe = seen_video;
                    sub.pending_rebase = true;
                    true
                }
                Err(mpsc::error::TrySendError::Closed(_)) => {
                    sub.closed.store(true, Ordering::Release);
                    false
                }
            }
        });
    }

    pub fn close(&self) {
        if self
            .closed
            .compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire)
            .is_err()
        {
            return;
        }
        {
            let mut map = self.hub.channels.lock().unwrap();
            if let Some(existing) = map.get(&self.key) {
                if std::ptr::eq(Arc::as_ptr(existing), self) {
                    map.remove(&self.key);
                }
            }
        }
        let mut st = self.state.lock().unwrap();
        st.current_gop.clear();
        st.current_gop_bytes = 0;
        for sub in st.subscribers.drain(..) {
            sub.closed.store(true, Ordering::Release);
        }
    }

    async fn serve_client(self: Arc<Self>, mut stream: TcpStream) {
        if !self.is_open() {
            return;
        }
        let (mut rx, closed_flag, snapshot) = {
            let mut st = self.state.lock().unwrap();
            if !self.is_open() {
                return;
            }
            let can_replay_gop = !st.current_gop.is_empty()
                && !st.gop_truncated
                && (!st.seen_video || st.video_config.is_some());
            let wait_for_keyframe = st.seen_video && !can_replay_gop;
            let (tx, rx) = mpsc::channel(SUBSCRIBER_QUEUE_CAPACITY);
            let closed_flag = Arc::new(AtomicBool::new(false));
            st.subscribers.push(SubscriberEntry {
                tx,
                closed: Arc::clone(&closed_flag),
                awaiting_keyframe: wait_for_keyframe,
                pending_rebase: false,
            });
            let snapshot = InitSnapshot {
                script_tag: st.script_tag.clone(),
                video_config: st.video_config.clone(),
                audio_config: st.audio_config.clone(),
                gop: if can_replay_gop {
                    st.current_gop.iter().cloned().collect()
                } else {
                    Vec::new()
                },
                has_video: st.seen_video,
            };
            (rx, closed_flag, snapshot)
        };

        let _ = stream.set_nodelay(true);
        let mut header_buf = Vec::with_capacity(16 * 1024);
        header_buf.extend_from_slice(
            b"HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
        );
        let _ = flv::write_file_header(&mut header_buf);
        if let Some(t) = snapshot.script_tag.as_ref() {
            let _ = flv::write_tag(&mut header_buf, t, 0);
        }
        if let Some(t) = snapshot.video_config.as_ref() {
            let _ = flv::write_tag(&mut header_buf, t, 0);
        }
        if let Some(t) = snapshot.audio_config.as_ref() {
            let _ = flv::write_tag(&mut header_buf, t, 0);
        }

        let mut base_out_ts: Option<i64> = None;
        let mut last_sent_ts: i64 = 0;
        for item in &snapshot.gop {
            let base = *base_out_ts.get_or_insert(item.out_ts);
            let rel = (item.out_ts - base).max(last_sent_ts);
            last_sent_ts = rel;
            let _ = flv::write_tag(&mut header_buf, &item.tag, rel);
        }

        if stream.write_all(&header_buf).await.is_err() || stream.flush().await.is_err() {
            closed_flag.store(true, Ordering::Release);
            return;
        }

        let mut sent_media = !snapshot.gop.is_empty();
        let mut tag_buf = Vec::with_capacity(64 * 1024);
        while self.is_open() && !closed_flag.load(Ordering::Acquire) {
            let Some(item) = rx.recv().await else {
                break;
            };
            tag_buf.clear();
            let tag = &item.tag;
            if tag.is_script() || tag.is_video_config() || tag.is_audio_config() {
                let _ = flv::write_tag(&mut tag_buf, tag, last_sent_ts);
                if stream.write_all(&tag_buf).await.is_err() {
                    break;
                }
                continue;
            }
            if !sent_media {
                if snapshot.has_video && !(tag.is_video() && tag.is_keyframe()) {
                    continue;
                }
                base_out_ts = Some(item.out_ts);
                sent_media = true;
            } else if item.rebase_timestamp {
                base_out_ts = Some(item.out_ts - (last_sent_ts + REBASE_STEP_MS));
            }
            let base = *base_out_ts.get_or_insert(item.out_ts);
            let rel = (item.out_ts - base).max(last_sent_ts);
            last_sent_ts = rel;
            let _ = flv::write_tag(&mut tag_buf, tag, rel);
            if stream.write_all(&tag_buf).await.is_err() {
                break;
            }
        }
        closed_flag.store(true, Ordering::Release);
    }
}

async fn run_accept_loop(inner: Arc<HubInner>, listener: TcpListener) {
    loop {
        tokio::select! {
            _ = inner.shutdown_notify.notified() => break,
            accepted = listener.accept() => {
                let Ok((stream, _)) = accepted else {
                    break;
                };
                let Ok(permit) = Arc::clone(&inner.client_slots).try_acquire_owned() else {
                    let mut s = stream;
                    let _ = write_status_and_close(&mut s, "503 Service Unavailable").await;
                    continue;
                };
                let inner_clone = Arc::clone(&inner);
                tokio::spawn(async move {
                    let _permit = permit;
                    handle_client(inner_clone, stream).await;
                });
            }
        }
    }
}

async fn handle_client(inner: Arc<HubInner>, stream: TcpStream) {
    let mut reader = BufReader::new(stream);
    let mut req_line = String::new();
    let read_res = tokio::time::timeout(
        std::time::Duration::from_secs(5),
        reader.read_line(&mut req_line),
    )
    .await;
    let Ok(Ok(n)) = read_res else {
        return;
    };
    if n == 0 {
        return;
    }

    for _ in 0..64 {
        let mut line = String::new();
        match reader.read_line(&mut line).await {
            Ok(0) | Err(_) => break,
            Ok(_) if line.trim().is_empty() => break,
            Ok(_) => {}
        }
    }

    let mut stream = reader.into_inner();
    let parts: Vec<&str> = req_line.split_whitespace().collect();
    if parts.len() < 2 || !parts[0].eq_ignore_ascii_case("GET") {
        let _ = write_status_and_close(&mut stream, "405 Method Not Allowed").await;
        return;
    }
    let raw_path = parts[1].split('?').next().unwrap_or(parts[1]);
    let Some(encoded_key) = raw_path
        .strip_prefix("/live/")
        .and_then(|s| s.strip_suffix(".flv"))
    else {
        let _ = write_status_and_close(&mut stream, "404 Not Found").await;
        return;
    };
    let decoded_key = percent_decode_str(encoded_key)
        .decode_utf8_lossy()
        .into_owned();

    let channel = {
        let map = inner.channels.lock().unwrap();
        map.get(&decoded_key).cloned()
    };
    let Some(channel) = channel else {
        let _ = write_status_and_close(&mut stream, "404 Not Found").await;
        return;
    };
    if !channel.is_open() {
        let _ = write_status_and_close(&mut stream, "404 Not Found").await;
        return;
    }

    channel.serve_client(stream).await;
}

async fn write_status_and_close(stream: &mut TcpStream, status: &str) -> io::Result<()> {
    let body = format!("HTTP/1.1 {status}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
    stream.write_all(body.as_bytes()).await?;
    stream.flush().await?;
    let _ = stream.shutdown().await;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::flv::{TAG_AUDIO, TAG_VIDEO};
    use tokio::io::AsyncReadExt;

    #[tokio::test]
    async fn relay_hides_until_ready_replays_gop_and_closes_cleanly() {
        let hub = LiveFlvRelayHub::new();
        let ch = hub.open_channel("bili:123", Some("原画".to_string())).unwrap();

        // Not ready before video config + IDR
        assert!(hub.resolve_local_stream(&["bili:123"]).is_none());
        ch.on_tag(FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x00, 0, 0, 0, 1]), 0);
        assert!(hub.resolve_local_stream(&["bili:123"]).is_none());

        // IDR makes channel ready
        ch.on_tag(FlvTag::new(TAG_VIDEO, 1000, vec![0x17, 0x01, 0, 0, 0, 2]), 1000);
        ch.on_tag(FlvTag::new(TAG_AUDIO, 1020, vec![0xAF, 0x01, 0x33]), 1020);
        let stream = hub.resolve_local_stream(&["bili:123"]).expect("relay ready");
        assert!(stream.url.starts_with("http://127.0.0.1:"));

        // Connect HTTP client and inspect header + FLV signature
        let port = hub.listening_port();
        let mut client = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        let encoded = utf8_percent_encode("bili:123", NON_ALPHANUMERIC).to_string();
        let req = format!("GET /live/{encoded}.flv HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n");
        client.write_all(req.as_bytes()).await.unwrap();

        // Read response header + initial FLV bytes then close channel
        let mut buf = vec![0u8; 4096];
        let mut received = Vec::new();
        for _ in 0..20 {
            match tokio::time::timeout(std::time::Duration::from_millis(200), client.read(&mut buf))
                .await
            {
                Ok(Ok(n)) if n > 0 => {
                    received.extend_from_slice(&buf[..n]);
                    if received.windows(3).any(|w| w == b"FLV") {
                        break;
                    }
                }
                _ => break,
            }
        }
        let header_end = received
            .windows(4)
            .position(|w| w == b"\r\n\r\n")
            .expect("http header end");
        let hdr_text = String::from_utf8_lossy(&received[..header_end]);
        assert!(hdr_text.starts_with("HTTP/1.1 200 OK"));
        assert!(hdr_text.contains("Content-Type: video/x-flv"));
        assert_eq!(&received[header_end + 4..header_end + 7], b"FLV");

        // Close channel -> resolveLocalStream returns None, HTTP returns 404
        ch.close();
        assert!(hub.resolve_local_stream(&["bili:123"]).is_none());

        let mut c2 = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        c2.write_all(req.as_bytes()).await.unwrap();
        let mut r2 = Vec::new();
        c2.read_to_end(&mut r2).await.unwrap();
        assert!(String::from_utf8_lossy(&r2).starts_with("HTTP/1.1 404"));

        hub.shutdown();
    }

    #[tokio::test]
    async fn slow_subscriber_never_blocks_on_tag() {
        let hub = LiveFlvRelayHub::new();
        let ch = hub.open_channel("slow:1", None).unwrap();
        ch.on_tag(FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x00, 0, 0, 0, 1]), 0);
        ch.on_tag(FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x01, 0, 0, 0, 2]), 0);

        let port = hub.listening_port();
        let mut client = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        let encoded = utf8_percent_encode("slow:1", NON_ALPHANUMERIC).to_string();
        let req = format!("GET /live/{encoded}.flv HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n");
        client.write_all(req.as_bytes()).await.unwrap();

        tokio::time::sleep(std::time::Duration::from_millis(30)).await;
        // Flood well beyond SUBSCRIBER_QUEUE_CAPACITY without reading from client
        for i in 1..=(SUBSCRIBER_QUEUE_CAPACITY + 200) {
            ch.on_tag(
                FlvTag::new(TAG_VIDEO, i as i64 * 33, vec![0x27, 0x01, 0, 0, 0, 3]),
                i as i64 * 33,
            );
        }
        ch.close();
        hub.shutdown();
    }
}
