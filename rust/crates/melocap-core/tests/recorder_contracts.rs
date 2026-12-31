use melocap_core::flv::{self, FlvTag, TAG_AUDIO, TAG_SCRIPT, TAG_VIDEO};
use melocap_core::hls::build_synthetic_ts_segment;
use melocap_core::recorder::{
    BoxFuture, FlvRecorder, RecorderCallbacks, RecorderConfig, RecorderStats, ResolveError,
    SplitSegmentOutcome, SplitSegmentRequestStatus, StreamFallback, StreamFormat, StreamInfo,
    StreamResolver, SEGMENT_NEVER,
};
use melocap_core::relay::LiveFlvRelayHub;
use std::collections::VecDeque;
use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};

struct TempDir(PathBuf);

impl TempDir {
    fn new(prefix: &str) -> Self {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let path = std::env::temp_dir().join(format!("{prefix}_{}_{nanos}", std::process::id()));
        std::fs::create_dir_all(&path).unwrap();
        Self(path)
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

fn encode_flv_stream(header_flags: u8, tags: &[(FlvTag, i64)]) -> Vec<u8> {
    let mut out = Vec::new();
    let header = [0x46, 0x4C, 0x56, 0x01, header_flags, 0x00, 0x00, 0x00, 0x09];
    out.extend_from_slice(&header);
    out.extend_from_slice(&0u32.to_be_bytes());
    for (tag, ts) in tags {
        flv::write_tag(&mut out, tag, *ts).unwrap();
    }
    out
}

fn avc_cfg(marker: u8) -> FlvTag {
    FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x00, 0, 0, 0, 0x01, marker])
}

fn aac_cfg(marker: u8) -> FlvTag {
    FlvTag::new(TAG_AUDIO, 0, vec![0xAF, 0x00, 0x12, marker])
}

fn idr(ts: i64, fill_len: usize, marker: u8) -> (FlvTag, i64) {
    let mut data = vec![0x17, 0x01, 0, 0, 0, marker];
    if fill_len > data.len() {
        data.resize(fill_len, marker);
    }
    (FlvTag::new(TAG_VIDEO, ts, data), ts)
}

fn pframe(ts: i64, marker: u8) -> (FlvTag, i64) {
    (FlvTag::new(TAG_VIDEO, ts, vec![0x27, 0x01, 0, 0, 0, marker]), ts)
}

fn audio(ts: i64, marker: u8) -> (FlvTag, i64) {
    (FlvTag::new(TAG_AUDIO, ts, vec![0xAF, 0x01, marker]), ts)
}

async fn spawn_http_server<F>(handler: F) -> (String, tokio::task::JoinHandle<()>)
where
    F: Fn(String) -> (u16, &'static str, Vec<u8>) + Send + Sync + 'static,
{
    let listener = TcpListener::bind(("127.0.0.1", 0)).await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let handler = Arc::new(handler);
    let handle = tokio::spawn(async move {
        loop {
            let Ok((mut stream, _)) = listener.accept().await else {
                break;
            };
            let h = Arc::clone(&handler);
            tokio::spawn(async move {
                let mut buf = vec![0u8; 4096];
                let n = stream.read(&mut buf).await.unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]);
                let path = req
                    .lines()
                    .next()
                    .and_then(|l| l.split_whitespace().nth(1))
                    .unwrap_or("/")
                    .to_string();
                let (code, ct, body) = h(path);
                let status = match code {
                    200 => "200 OK",
                    403 => "403 Forbidden",
                    404 => "404 Not Found",
                    _ => "500 Internal Server Error",
                };
                let hdr = format!(
                    "HTTP/1.1 {status}\r\nContent-Type: {ct}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    body.len()
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                let _ = stream.write_all(&body).await;
                let _ = stream.flush().await;
            });
        }
    });
    (format!("http://127.0.0.1:{port}"), handle)
}

struct QueueResolver {
    items: Mutex<VecDeque<Result<StreamInfo, ResolveError>>>,
    successes: Mutex<Vec<String>>,
    failures: Mutex<Vec<(String, String)>>,
}

impl QueueResolver {
    fn new(items: Vec<Result<StreamInfo, ResolveError>>) -> Self {
        Self {
            items: Mutex::new(items.into()),
            successes: Mutex::new(Vec::new()),
            failures: Mutex::new(Vec::new()),
        }
    }
}

impl StreamResolver for QueueResolver {
    fn resolve(&self) -> BoxFuture<'_, Result<StreamInfo, ResolveError>> {
        let next = self
            .items
            .lock()
            .unwrap()
            .pop_front()
            .unwrap_or_else(|| Err(ResolveError::StreamNotAvailable("done".to_string())));
        Box::pin(async move { next })
    }

    fn on_stream_success(&self, info: &StreamInfo) {
        self.successes.lock().unwrap().push(info.url.clone());
    }

    fn on_stream_failure(&self, info: &StreamInfo, reason: &str) {
        self.failures
            .lock()
            .unwrap()
            .push((info.url.clone(), reason.to_string()));
    }
}

#[derive(Default)]
struct RecordingEvents {
    events: Mutex<Vec<String>>,
    closed_segments: Mutex<Vec<(PathBuf, i64, i64)>>,
}

impl RecorderCallbacks for RecordingEvents {
    fn on_finishing(&self) {
        self.events.lock().unwrap().push("finishing".to_string());
    }

    fn on_segment_closed(&self, file: &PathBuf, span_start: i64, span_dur: i64) {
        self.events
            .lock()
            .unwrap()
            .push(format!("closed:{}", file.file_name().unwrap().to_string_lossy()));
        self.closed_segments
            .lock()
            .unwrap()
            .push((file.clone(), span_start, span_dur));
    }

    fn on_session_ended(&self, _stats: &RecorderStats) {
        self.events.lock().unwrap().push("ended".to_string());
    }
}

fn fast_config(dir: PathBuf, segment_millis: i64) -> RecorderConfig {
    let mut cfg = RecorderConfig::new(dir);
    cfg.segment_millis = segment_millis;
    cfg.initial_backoff_millis = 10;
    cfg.max_backoff_millis = 20;
    cfg.max_dead_connections = 1;
    cfg.healthy_bytes = 64 * 1024;
    cfg
}

#[tokio::test]
async fn gop_alignment_contiguous_spans_and_finishing_order() {
    let tmp = TempDir::new("melocap_gop");
    let tags = vec![
        (avc_cfg(1), 0),
        (aac_cfg(1), 0),
        pframe(100, 1), // orphan before first IDR must be dropped
        idr(1000, 32, 1),
        pframe(1500, 2),
        pframe(2200, 3), // exceeds 1000ms but Non-IDR -> must NOT split
        idr(2500, 32, 4), // splits here -> seg_000 span = 2500 - 1000 = 1500ms
        pframe(3000, 5),
        audio(3200, 6),
    ];
    let body = encode_flv_stream(0x05, &tags);
    let (base, srv) = spawn_http_server(move |_| (200, "video/x-flv", body.clone())).await;

    let resolver = Arc::new(QueueResolver::new(vec![Ok(StreamInfo {
        url: format!("{base}/live.flv"),
        format: StreamFormat::Flv,
        headers: vec![],
        quality_label: Some("原画".to_string()),
        room_title: None,
        anchor_name: None,
        fallbacks: vec![],
    })]));
    let events = Arc::new(RecordingEvents::default());
    let rec = FlvRecorder::new(
        fast_config(tmp.0.clone(), 1000),
        resolver,
        Arc::clone(&events) as Arc<dyn RecorderCallbacks>,
    );
    let handle = rec.handle();
    let stats = rec.run().await;
    srv.abort();

    assert!(!stats.running);
    assert_eq!(stats.segments_finished, 2);
    // pframe(100) establishes offset=-100 -> audio(3200) gives output_duration_millis=3100,
    // while marker_position_millis starts at first written media frame idr(1000) -> 2200.
    assert_eq!(stats.output_duration_millis, 3100);
    assert_eq!(stats.marker_position_millis, 2200);

    let spans = handle.segment_durations();
    assert_eq!(spans, vec![("seg_000.flv".to_string(), 1500), ("seg_001.flv".to_string(), 700)]);

    // Strict ordering: seg_000 closed -> finishing -> seg_001 closed -> ended
    let ev = events.events.lock().unwrap().clone();
    assert_eq!(
        ev,
        vec!["closed:seg_000.flv", "finishing", "closed:seg_001.flv", "ended"]
    );

    // Every segment starts media at ts=0 and has homogeneous codec config
    let s0 = flv::inspect_flv_file(&tmp.0.join("seg_000.flv")).unwrap();
    let s1 = flv::inspect_flv_file(&tmp.0.join("seg_001.flv")).unwrap();
    assert!(s0.has_video && s0.has_audio && !s0.has_internal_config_change());
    assert!(s1.has_video && s1.has_audio && !s1.has_internal_config_change());
    assert_eq!(s0.duration_millis, 1200);
    assert_eq!(s1.duration_millis, 700);
}

#[tokio::test]
async fn sps_pps_change_and_reconnect_isolate_segments() {
    let tmp = TempDir::new("melocap_sps");
    let conn1_tags = vec![
        (avc_cfg(1), 0),
        idr(0, 32, 1),
        pframe(200, 1),
        (avc_cfg(2), 300), // config changed!
        pframe(350, 2),    // orphan inter-frame with new config must be dropped
        idr(500, 32, 2),   // clean cut to seg_001
        pframe(700, 2),
    ];
    let conn2_tags = vec![
        (avc_cfg(3), 0),
        idr(0, 32, 3),
        pframe(200, 3),
    ];
    let b1 = encode_flv_stream(0x05, &conn1_tags);
    let b2 = encode_flv_stream(0x05, &conn2_tags);
    let (base, srv) = spawn_http_server(move |path| {
        if path.contains("c1") {
            (200, "video/x-flv", b1.clone())
        } else {
            (200, "video/x-flv", b2.clone())
        }
    })
    .await;

    let resolver = Arc::new(QueueResolver::new(vec![
        Ok(StreamInfo {
            url: format!("{base}/c1.flv"),
            format: StreamFormat::Flv,
            headers: vec![],
            quality_label: None,
            room_title: None,
            anchor_name: None,
            fallbacks: vec![],
        }),
        Ok(StreamInfo {
            url: format!("{base}/c2.flv"),
            format: StreamFormat::Flv,
            headers: vec![],
            quality_label: None,
            room_title: None,
            anchor_name: None,
            fallbacks: vec![],
        }),
    ]));

    let mut cfg = fast_config(tmp.0.clone(), SEGMENT_NEVER);
    cfg.max_dead_connections = 3; // allow reconnect between c1 and c2
    let rec = FlvRecorder::new(cfg, resolver, Arc::new(melocap_core::recorder::NoopCallbacks));
    let stats = rec.run().await;
    srv.abort();

    assert_eq!(stats.segments_finished, 3);
    for name in ["seg_000.flv", "seg_001.flv", "seg_002.flv"] {
        let info = flv::inspect_flv_file(&tmp.0.join(name)).unwrap();
        assert!(
            !info.has_internal_config_change(),
            "{name} leaked mixed SPS/PPS configs"
        );
        assert_eq!(info.distinct_video_configs.len(), 1);
    }
}

#[tokio::test]
async fn audio_only_with_fake_video_header_and_command_frames_opens_cleanly() {
    let tmp = TempDir::new("melocap_audio");
    let mut tags = vec![
        (aac_cfg(1), 0),
        (FlvTag::new(TAG_VIDEO, 0, vec![0x57, 0x00, 0, 0, 0]), 0), // std command frame
        (FlvTag::new(TAG_VIDEO, 0, vec![0xD0, b'h', b'v', b'c', b'1']), 0), // ex command frame
        (FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x02, 0, 0, 0]), 0), // sequence end
    ];
    for i in 0..140 {
        tags.push(audio(i * 20, 1));
    }
    let body = encode_flv_stream(0x05, &tags); // falsely sets video bit
    let (base, srv) = spawn_http_server(move |_| (200, "video/x-flv", body.clone())).await;

    let resolver = Arc::new(QueueResolver::new(vec![Ok(StreamInfo {
        url: format!("{base}/audio.flv"),
        format: StreamFormat::Flv,
        headers: vec![],
        quality_label: None,
        room_title: None,
        anchor_name: None,
        fallbacks: vec![],
    })]));
    let rec = FlvRecorder::new(
        fast_config(tmp.0.clone(), SEGMENT_NEVER),
        resolver,
        Arc::new(melocap_core::recorder::NoopCallbacks),
    );
    let stats = rec.run().await;
    srv.abort();

    assert_eq!(stats.segments_finished, 1);
    let info = flv::inspect_flv_file(&tmp.0.join("seg_000.flv")).unwrap();
    assert!(!info.has_video);
    assert!(info.has_audio);
}

#[tokio::test]
async fn timestamp_jump_metadata_stale_ts_and_audio_fallback_cut() {
    let tmp = TempDir::new("melocap_jump");
    let tags = vec![
        (avc_cfg(1), 0),
        (aac_cfg(1), 0),
        idr(0, 32, 1),
        (FlvTag::new(TAG_SCRIPT, 999_999, vec![0x02, 0x00, 0x04, b't', b'e', b's', b't']), 999_999), // stale ts must NOT jump
        pframe(500, 1),
        idr(50_000, 32, 2), // forward jump > 15s -> reset offset monotonically
        pframe(50_400, 2),
        audio(50_600, 1),
        audio(51_000, 2), // advances max_output_ts past 500ms video-absent threshold
        audio(51_200, 3), // audio fallback triggers cut
        pframe(51_300, 3), // resumed Non-IDR video dropped until IDR
        idr(51_500, 32, 4),
    ];
    let body = encode_flv_stream(0x05, &tags);
    let (base, srv) = spawn_http_server(move |_| (200, "video/x-flv", body.clone())).await;

    let resolver = Arc::new(QueueResolver::new(vec![Ok(StreamInfo {
        url: format!("{base}/jump.flv"),
        format: StreamFormat::Flv,
        headers: vec![],
        quality_label: None,
        room_title: None,
        anchor_name: None,
        fallbacks: vec![],
    })]));
    let mut cfg = fast_config(tmp.0.clone(), 400);
    cfg.video_absent_fallback_millis = 500;
    let rec = FlvRecorder::new(cfg, resolver, Arc::new(melocap_core::recorder::NoopCallbacks));
    let stats = rec.run().await;
    srv.abort();

    // Monotonic duration must be ~2.0s (NOT 51.5s!)
    assert!(
        stats.output_duration_millis < 5_000,
        "unexpected jumped duration: {}",
        stats.output_duration_millis
    );
    assert!(stats.segments_finished >= 2);
}

#[tokio::test]
async fn failover_tries_fallback_on_403_and_skips_after_healthy_stream() {
    let tmp = TempDir::new("melocap_failover");
    let big_tags = vec![(avc_cfg(1), 0), idr(0, 70 * 1024, 1), idr(1000, 4096, 2)];
    let healthy_body = encode_flv_stream(0x05, &big_tags);
    let fallback_hits = Arc::new(AtomicUsize::new(0));
    let fb_hits_srv = Arc::clone(&fallback_hits);

    let (base, srv) = spawn_http_server(move |path| {
        if path.contains("primary403") {
            (403, "text/plain", b"forbidden".to_vec())
        } else {
            fb_hits_srv.fetch_add(1, Ordering::SeqCst);
            (200, "video/x-flv", healthy_body.clone())
        }
    })
    .await;

    let primary_url = format!("{base}/primary403.flv");
    let fallback_url = format!("{base}/fallback_ok.flv");
    let resolver = Arc::new(QueueResolver::new(vec![Ok(StreamInfo {
        url: primary_url.clone(),
        format: StreamFormat::Flv,
        headers: vec![],
        quality_label: None,
        room_title: None,
        anchor_name: None,
        fallbacks: vec![StreamFallback {
            url: fallback_url.clone(),
            format: StreamFormat::Flv,
            headers: vec![],
            label: Some("backup".to_string()),
        }],
    })]));

    let mut cfg = fast_config(tmp.0.clone(), SEGMENT_NEVER);
    cfg.healthy_bytes = 32 * 1024;
    let rec = FlvRecorder::new(
        cfg,
        Arc::clone(&resolver) as Arc<dyn StreamResolver>,
        Arc::new(melocap_core::recorder::NoopCallbacks),
    );
    let stats = rec.run().await;
    srv.abort();

    assert_eq!(stats.segments_finished, 1);
    assert_eq!(fallback_hits.load(Ordering::SeqCst), 1);
    assert_eq!(resolver.successes.lock().unwrap().as_slice(), &[fallback_url]);
    assert_eq!(resolver.failures.lock().unwrap().len(), 1);
    assert_eq!(resolver.failures.lock().unwrap()[0].0, primary_url);
}

#[tokio::test]
async fn manual_split_and_hot_segment_update_work_cleanly() {
    let tmp = TempDir::new("melocap_split");
    let listener = TcpListener::bind(("127.0.0.1", 0)).await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let (gate_tx, gate_rx) = tokio::sync::oneshot::channel::<()>();
    let gate_rx = Arc::new(Mutex::new(Some(gate_rx)));

    let srv = tokio::spawn(async move {
        let (mut stream, _) = listener.accept().await.unwrap();
        let mut req_buf = vec![0u8; 1024];
        let _ = stream.read(&mut req_buf).await;
        let hdr = "HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n";
        stream.write_all(hdr.as_bytes()).await.unwrap();

        let first_part = encode_flv_stream(
            0x05,
            &[(avc_cfg(1), 0), idr(0, 32, 1), pframe(300, 1)],
        );
        stream.write_all(&first_part).await.unwrap();
        stream.flush().await.unwrap();

        let rx = gate_rx.lock().unwrap().take();
        if let Some(rx) = rx {
            let _ = rx.await;
        }
        let mut rest = Vec::new();
        for (tag, ts) in [idr(600, 32, 2), pframe(900, 2), idr(1200, 32, 3), pframe(1500, 3)] {
            flv::write_tag(&mut rest, &tag, ts).unwrap();
        }
        let _ = stream.write_all(&rest).await;
        let _ = stream.flush().await;
    });

    let resolver = Arc::new(QueueResolver::new(vec![Ok(StreamInfo {
        url: format!("http://127.0.0.1:{port}/live.flv"),
        format: StreamFormat::Flv,
        headers: vec![],
        quality_label: None,
        room_title: None,
        anchor_name: None,
        fallbacks: vec![],
    })]));
    let rec = Arc::new(FlvRecorder::new(
        fast_config(tmp.0.clone(), SEGMENT_NEVER),
        resolver,
        Arc::new(melocap_core::recorder::NoopCallbacks),
    ));
    let handle = rec.handle();
    // Before run() starts -> NotRecording
    assert_eq!(
        handle.request_segment_split(None).status,
        SplitSegmentRequestStatus::NotRecording
    );

    let rec_task = {
        let r = Arc::clone(&rec);
        tokio::spawn(async move { r.run().await })
    };

    // Wait until first media frame is written
    for _ in 0..100 {
        if handle.current_output_duration_millis() >= 300 {
            break;
        }
        tokio::time::sleep(Duration::from_millis(10)).await;
    }

    let sub1 = handle.request_segment_split(Some(Duration::from_secs(3)));
    assert_eq!(sub1.status, SplitSegmentRequestStatus::Queued);
    // Duplicate click while pending -> AlreadyPending
    assert_eq!(
        handle.request_segment_split(None).status,
        SplitSegmentRequestStatus::AlreadyPending
    );
    // Also hot-update segment duration to 300ms (seg_001 opens at idr(600), pframe(900) => 300ms) so seg_001 cuts at idr(1200)
    handle.update_segment_millis(300);

    let _ = gate_tx.send(());
    let outcome = sub1.completion.unwrap().await.unwrap();
    assert!(matches!(outcome, SplitSegmentOutcome::Completed { duration_millis: 600, .. }));

    let stats = rec_task.await.unwrap();
    srv.abort();
    assert_eq!(stats.segments_finished, 3);
}

#[tokio::test]
async fn native_hls_m3u8_records_valid_flv_and_feeds_live_relay() {
    let tmp = TempDir::new("melocap_hls");
    let sps = [0x67, 0x64, 0x00, 0x1F, 0xAC, 0xD9];
    let pps = [0x68, 0xEB, 0xEF, 0x20];
    let ts_seg = build_synthetic_ts_segment(0, true, &sps, &pps, &[0x65, 0x88, 0x01], &[0x41, 0x9A, 0x02]);
    let m3u8 = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:2.0,\nseg0.ts\n#EXT-X-ENDLIST\n"
        .as_bytes()
        .to_vec();

    let (base, srv) = spawn_http_server(move |path| {
        if path.ends_with(".m3u8") {
            (200, "application/vnd.apple.mpegurl", m3u8.clone())
        } else {
            (200, "video/mp2t", ts_seg.clone())
        }
    })
    .await;

    let hub = LiveFlvRelayHub::new();
    let relay_ch = hub.open_channel("hls:1", Some("高清".to_string())).unwrap();

    let resolver = Arc::new(QueueResolver::new(vec![Ok(StreamInfo {
        url: format!("{base}/live.m3u8"),
        format: StreamFormat::Ts,
        headers: vec![],
        quality_label: Some("高清".to_string()),
        room_title: None,
        anchor_name: None,
        fallbacks: vec![],
    })]));
    let rec = FlvRecorder::new(
        fast_config(tmp.0.clone(), SEGMENT_NEVER),
        resolver,
        Arc::new(melocap_core::recorder::NoopCallbacks),
    )
    .with_relay(Arc::clone(&relay_ch));

    let stats = rec.run().await;
    srv.abort();

    assert_eq!(stats.segments_finished, 1);
    let info = flv::inspect_flv_file(&tmp.0.join("seg_000.flv")).unwrap();
    assert!(info.has_video && info.has_audio);
    assert_eq!(info.distinct_audio_configs.len(), 1);
    assert!(info.duration_millis > 0);
    assert!(relay_ch.is_ready_for_preview());
    assert!(hub.resolve_local_stream(&["hls:1"]).is_some());

    // Also verify relay TCP endpoint serves valid FLV header
    let port = hub.listening_port();
    let mut c = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
    c.write_all(b"GET /live/hls%3A1.flv HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")
        .await
        .unwrap();
    let mut buf = vec![0u8; 1024];
    let n = tokio::time::timeout(Duration::from_millis(500), c.read(&mut buf))
        .await
        .unwrap()
        .unwrap();
    let text = String::from_utf8_lossy(&buf[..n]);
    assert!(text.starts_with("HTTP/1.1 200 OK"));
    assert!(buf[..n].windows(3).any(|w| w == b"FLV"));

    relay_ch.close();
    hub.shutdown();
}

#[tokio::test]
async fn healthy_stream_mid_error_skips_stale_fallback_and_dead_rounds_stop() {
    let tmp = TempDir::new("melocap_healthy_err");
    let mut healthy_then_truncated = encode_flv_stream(
        0x05,
        &[(avc_cfg(1), 0), idr(0, 40 * 1024, 1), pframe(500, 1)],
    );
    // Append a truncated FLV tag header so AsyncFlvReader returns FlvError::Truncated after > healthy_bytes
    healthy_then_truncated.extend_from_slice(&[TAG_VIDEO, 0x00, 0x00, 0x10]);

    let short_eof = encode_flv_stream(0x05, &[(avc_cfg(1), 0), idr(0, 64, 1)]);
    let fallback_hits = Arc::new(AtomicUsize::new(0));
    let fb_hits_srv = Arc::clone(&fallback_hits);

    let (base, srv) = spawn_http_server(move |path| {
        if path.contains("healthy_trunc") {
            (200, "video/x-flv", healthy_then_truncated.clone())
        } else if path.contains("dead_short") {
            (200, "video/x-flv", short_eof.clone())
        } else {
            fb_hits_srv.fetch_add(1, Ordering::SeqCst);
            (200, "video/x-flv", short_eof.clone())
        }
    })
    .await;

    let healthy_url = format!("{base}/healthy_trunc.flv");
    let dead_url = format!("{base}/dead_short.flv");
    let stale_fb_url = format!("{base}/stale_fallback.flv");

    let resolver = Arc::new(QueueResolver::new(vec![
        Ok(StreamInfo {
            url: healthy_url.clone(),
            format: StreamFormat::Flv,
            headers: vec![],
            quality_label: None,
            room_title: None,
            anchor_name: None,
            fallbacks: vec![StreamFallback {
                url: stale_fb_url.clone(),
                format: StreamFormat::Flv,
                headers: vec![],
                label: Some("stale".to_string()),
            }],
        }),
        Ok(StreamInfo {
            url: dead_url.clone(),
            format: StreamFormat::Flv,
            headers: vec![],
            quality_label: None,
            room_title: None,
            anchor_name: None,
            fallbacks: vec![],
        }),
        Ok(StreamInfo {
            url: dead_url.clone(),
            format: StreamFormat::Flv,
            headers: vec![],
            quality_label: None,
            room_title: None,
            anchor_name: None,
            fallbacks: vec![],
        }),
    ]));

    let mut cfg = fast_config(tmp.0.clone(), SEGMENT_NEVER);
    cfg.healthy_bytes = 32 * 1024;
    cfg.max_dead_connections = 2;
    let rec = FlvRecorder::new(
        cfg,
        Arc::clone(&resolver) as Arc<dyn StreamResolver>,
        Arc::new(melocap_core::recorder::NoopCallbacks),
    );
    let stats = rec.run().await;
    srv.abort();

    // Round 1 was healthy -> stale fallback NOT hit, primary reported success, NO failure for primary
    assert_eq!(fallback_hits.load(Ordering::SeqCst), 0);
    assert_eq!(resolver.successes.lock().unwrap().as_slice(), &[healthy_url]);
    let failures = resolver.failures.lock().unwrap().clone();
    assert_eq!(failures.len(), 2);
    assert!(failures.iter().all(|(url, _)| url == &dead_url));
    assert_eq!(stats.reconnects, 2); // reconnected after round 1 and dead round 2, stopped after dead round 3
}

#[tokio::test]
async fn manual_split_timeout_cancels_and_allows_retry() {
    let tmp = TempDir::new("melocap_split_timeout");
    let listener = TcpListener::bind(("127.0.0.1", 0)).await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let (gate_tx, gate_rx) = tokio::sync::oneshot::channel::<()>();
    let gate_rx = Arc::new(Mutex::new(Some(gate_rx)));

    let srv = tokio::spawn(async move {
        let (mut stream, _) = listener.accept().await.unwrap();
        let mut req_buf = vec![0u8; 1024];
        let _ = stream.read(&mut req_buf).await;
        let hdr = "HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n";
        stream.write_all(hdr.as_bytes()).await.unwrap();
        let first_part = encode_flv_stream(
            0x05,
            &[(avc_cfg(1), 0), idr(0, 32, 1), pframe(200, 1)],
        );
        stream.write_all(&first_part).await.unwrap();
        stream.flush().await.unwrap();

        let rx = gate_rx.lock().unwrap().take();
        if let Some(rx) = rx {
            let _ = rx.await;
        }
        let mut rest = Vec::new();
        for (tag, ts) in [idr(500, 32, 2), pframe(700, 2)] {
            flv::write_tag(&mut rest, &tag, ts).unwrap();
        }
        let _ = stream.write_all(&rest).await;
        let _ = stream.flush().await;
    });

    let resolver = Arc::new(QueueResolver::new(vec![Ok(StreamInfo {
        url: format!("http://127.0.0.1:{port}/live.flv"),
        format: StreamFormat::Flv,
        headers: vec![],
        quality_label: None,
        room_title: None,
        anchor_name: None,
        fallbacks: vec![],
    })]));
    let rec = Arc::new(FlvRecorder::new(
        fast_config(tmp.0.clone(), SEGMENT_NEVER),
        resolver,
        Arc::new(melocap_core::recorder::NoopCallbacks),
    ));
    let handle = rec.handle();
    let rec_task = {
        let r = Arc::clone(&rec);
        tokio::spawn(async move { r.run().await })
    };

    for _ in 0..100 {
        if handle.current_output_duration_millis() >= 200 {
            break;
        }
        tokio::time::sleep(Duration::from_millis(10)).await;
    }

    let first = handle.request_segment_split(Some(Duration::from_millis(80)));
    assert_eq!(first.status, SplitSegmentRequestStatus::Queued);
    assert_eq!(
        first.completion.unwrap().await.unwrap(),
        SplitSegmentOutcome::TimedOut
    );
    assert!(!handle.is_split_pending());

    let retry = handle.request_segment_split(Some(Duration::from_secs(3)));
    assert_eq!(retry.status, SplitSegmentRequestStatus::Queued);
    let _ = gate_tx.send(());
    assert!(matches!(
        retry.completion.unwrap().await.unwrap(),
        SplitSegmentOutcome::Completed { duration_millis: 500, .. }
    ));

    let stats = rec_task.await.unwrap();
    srv.abort();
    assert_eq!(stats.segments_finished, 2);
}
