//! 高可用直播流录制器、故障转移、看门狗与切段状态机（对齐 Kotlin `FlvRecorder.kt`）。

use crate::flv::{self, AsyncFlvReader, FlvTag};
use crate::hls::{self, HlsError};
use crate::relay::RelayChannel;
use crate::segment::SegmentWriter;
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::future::Future;
use std::path::PathBuf;
use std::pin::Pin;
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use thiserror::Error;
use tokio::sync::{oneshot, Notify};
use tokio_util::io::StreamReader;

pub const DEFAULT_SEGMENT_MILLIS: i64 = 30 * 60 * 1000;
pub const SEGMENT_NEVER: i64 = i64::MAX;
pub const DEFAULT_HEALTHY_BYTES: u64 = 256 * 1024;
pub const DEFAULT_MAX_CONSECUTIVE_FAILURES: u32 = 8;
pub const DEFAULT_MAX_TS_STEP_MILLIS: i64 = 15_000;
pub const DEFAULT_STALL_TIMEOUT_MILLIS: i64 = 60_000;
pub const DEFAULT_MAX_DEAD_CONNECTIONS: u32 = 2;
pub const DEFAULT_INITIAL_BACKOFF_MILLIS: u64 = 2_000;
pub const DEFAULT_MAX_BACKOFF_MILLIS: u64 = 60_000;
pub const DEFAULT_VIDEO_ABSENT_FALLBACK_MILLIS: i64 = 30_000;
const SPEED_SAMPLE_MILLIS: i64 = 2_000;
const STATS_PUBLISH_INTERVAL: Duration = Duration::from_millis(250);
const HEADER_VIDEO_PROBE_TAGS: u64 = 120;
const CONFIG_FALLBACK_TAGS: u64 = 300;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "UPPERCASE")]
pub enum StreamFormat {
    Flv,
    Ts,
    Rtmp,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct StreamFallback {
    pub url: String,
    pub format: StreamFormat,
    #[serde(default)]
    pub headers: Vec<(String, String)>,
    pub label: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct StreamInfo {
    pub url: String,
    pub format: StreamFormat,
    #[serde(default)]
    pub headers: Vec<(String, String)>,
    pub quality_label: Option<String>,
    pub room_title: Option<String>,
    pub anchor_name: Option<String>,
    #[serde(default)]
    pub fallbacks: Vec<StreamFallback>,
}

#[derive(Debug, Clone, Error)]
pub enum ResolveError {
    #[error("stream not available: {0}")]
    StreamNotAvailable(String),
    #[error("transient resolve error: {0}")]
    Transient(String),
}

#[derive(Debug, Error)]
pub enum RecorderError {
    #[error("unsupported stream format: {0}")]
    UnsupportedFormat(String),
    #[error("http error: {0}")]
    Http(String),
    #[error("flv error: {0}")]
    Flv(#[from] flv::FlvError),
    #[error("hls error: {0}")]
    Hls(#[from] HlsError),
    #[error("io error: {0}")]
    Io(#[from] std::io::Error),
    #[error("stream stalled for {0}ms")]
    Stalled(i64),
}

pub type BoxFuture<'a, T> = Pin<Box<dyn Future<Output = T> + Send + 'a>>;

pub trait StreamResolver: Send + Sync {
    fn resolve(&self) -> BoxFuture<'_, Result<StreamInfo, ResolveError>>;
    fn on_stream_success(&self, _info: &StreamInfo) {}
    fn on_stream_failure(&self, _info: &StreamInfo, _reason: &str) {}
}

pub trait FlvTagSink: Send + Sync {
    fn on_tag(&self, tag: &FlvTag, out_ts: i64, wall_clock_millis: i64) -> u64;
    fn on_stream_reset(&self, _reason: &str) {}
    fn close(&self, _final_out_ts: i64) {}
}

pub trait RecorderCallbacks: Send + Sync {
    fn on_stats(&self, _stats: &RecorderStats) {}
    fn on_finishing(&self) {}
    fn on_segment_closed(&self, _file: &PathBuf, _span_start_millis: i64, _span_duration_millis: i64) {}
    fn on_session_ended(&self, _stats: &RecorderStats) {}
}

#[derive(Default)]
pub struct NoopCallbacks;
impl RecorderCallbacks for NoopCallbacks {}

#[derive(Debug, Clone)]
pub struct RecorderConfig {
    pub session_dir: PathBuf,
    /// `<= 0` 或 `i64::MAX` 表示不按时长自动切割。
    pub segment_millis: i64,
    pub stall_timeout_millis: i64,
    pub max_ts_step_millis: i64,
    pub video_absent_fallback_millis: i64,
    pub healthy_bytes: u64,
    pub max_consecutive_failures: u32,
    pub max_dead_connections: u32,
    pub initial_backoff_millis: u64,
    pub max_backoff_millis: u64,
    pub http_connect_timeout: Duration,
    pub http_read_timeout: Duration,
}

impl RecorderConfig {
    pub fn new(session_dir: impl Into<PathBuf>) -> Self {
        Self {
            session_dir: session_dir.into(),
            segment_millis: DEFAULT_SEGMENT_MILLIS,
            stall_timeout_millis: DEFAULT_STALL_TIMEOUT_MILLIS,
            max_ts_step_millis: DEFAULT_MAX_TS_STEP_MILLIS,
            video_absent_fallback_millis: DEFAULT_VIDEO_ABSENT_FALLBACK_MILLIS,
            healthy_bytes: DEFAULT_HEALTHY_BYTES,
            max_consecutive_failures: DEFAULT_MAX_CONSECUTIVE_FAILURES,
            max_dead_connections: DEFAULT_MAX_DEAD_CONNECTIONS,
            initial_backoff_millis: DEFAULT_INITIAL_BACKOFF_MILLIS,
            max_backoff_millis: DEFAULT_MAX_BACKOFF_MILLIS,
            http_connect_timeout: Duration::from_secs(15),
            http_read_timeout: Duration::from_secs(30),
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecorderStats {
    pub running: bool,
    pub started_at_millis: i64,
    pub first_tag_at_millis: i64,
    pub output_duration_millis: i64,
    pub bytes_total: u64,
    pub segments_opened: u32,
    pub segments_finished: u32,
    pub reconnects: u32,
    pub current_segment_bytes: u64,
    pub kbps: u32,
    pub last_error: Option<String>,
    pub marker_position_millis: i64,
    pub split_pending: bool,
    pub reconnecting: bool,
    pub reconnect_attempt: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SplitSegmentRequestStatus {
    Queued,
    AlreadyPending,
    NotReady,
    NotRecording,
    Unsupported,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SplitSegmentOutcome {
    Completed { file: PathBuf, duration_millis: i64 },
    TimedOut,
    Cancelled,
}

pub struct SplitSegmentSubmission {
    pub status: SplitSegmentRequestStatus,
    pub completion: Option<oneshot::Receiver<SplitSegmentOutcome>>,
}

struct PendingSplit {
    token: u64,
    tx: oneshot::Sender<SplitSegmentOutcome>,
}

struct SharedControl {
    running: AtomicBool,
    stopped: AtomicBool,
    segment_ready_for_split: AtomicBool,
    segment_millis: AtomicI64,
    max_output_ts: AtomicI64,
    marker_position_millis: AtomicI64,
    has_tag_sink: bool,
    split_token_seq: AtomicU64,
    split_pending_flag: AtomicBool,
    pending_split: Mutex<Option<PendingSplit>>,
    finished_spans: Mutex<Vec<(String, i64)>>,
    latest_stats: Mutex<RecorderStats>,
    stop_notify: Notify,
}

impl SharedControl {
    fn new(segment_millis: i64, has_tag_sink: bool) -> Self {
        let normalized = normalize_segment_millis(segment_millis);
        Self {
            running: AtomicBool::new(false),
            stopped: AtomicBool::new(false),
            segment_ready_for_split: AtomicBool::new(false),
            segment_millis: AtomicI64::new(normalized),
            max_output_ts: AtomicI64::new(-1),
            marker_position_millis: AtomicI64::new(0),
            has_tag_sink,
            split_token_seq: AtomicU64::new(1),
            split_pending_flag: AtomicBool::new(false),
            pending_split: Mutex::new(None),
            finished_spans: Mutex::new(Vec::new()),
            latest_stats: Mutex::new(RecorderStats::default()),
            stop_notify: Notify::new(),
        }
    }

    fn take_pending_split(&self) -> Option<PendingSplit> {
        let mut guard = self.pending_split.lock().unwrap();
        let taken = guard.take();
        self.split_pending_flag.store(false, Ordering::Release);
        taken
    }

    fn cancel_pending_split_if_token(&self, expected_token: u64) -> bool {
        let taken = {
            let mut guard = self.pending_split.lock().unwrap();
            if guard.as_ref().is_some_and(|p| p.token == expected_token) {
                self.split_pending_flag.store(false, Ordering::Release);
                guard.take()
            } else {
                None
            }
        };
        if let Some(p) = taken {
            let _ = p.tx.send(SplitSegmentOutcome::TimedOut);
            true
        } else {
            false
        }
    }
}

#[derive(Clone)]
pub struct RecorderHandle {
    ctrl: Arc<SharedControl>,
    callbacks: Arc<dyn RecorderCallbacks>,
}

impl RecorderHandle {
    pub fn stop(&self) {
        self.ctrl.stopped.store(true, Ordering::SeqCst);
        self.ctrl.stop_notify.notify_waiters();
    }

    pub fn update_segment_millis(&self, new_segment_millis: i64) {
        let normalized = normalize_segment_millis(new_segment_millis);
        self.ctrl.segment_millis.store(normalized, Ordering::SeqCst);
    }

    pub fn current_output_duration_millis(&self) -> i64 {
        self.ctrl.max_output_ts.load(Ordering::Acquire).max(0)
    }

    pub fn current_timeline_millis(&self) -> i64 {
        self.ctrl.marker_position_millis.load(Ordering::Acquire)
    }

    pub fn is_split_pending(&self) -> bool {
        self.ctrl.split_pending_flag.load(Ordering::Acquire)
    }

    pub fn segment_durations(&self) -> Vec<(String, i64)> {
        self.ctrl.finished_spans.lock().unwrap().clone()
    }

    pub fn stats_snapshot(&self) -> RecorderStats {
        self.ctrl.latest_stats.lock().unwrap().clone()
    }

    /// 请求在下一个关键帧无损切出当前分段。带 Dekker 双重校验防止并发停录/切段竞态。
    pub fn request_segment_split(&self, timeout: Option<Duration>) -> SplitSegmentSubmission {
        if self.ctrl.has_tag_sink {
            return SplitSegmentSubmission {
                status: SplitSegmentRequestStatus::Unsupported,
                completion: None,
            };
        }
        if !self.ctrl.running.load(Ordering::SeqCst) || self.ctrl.stopped.load(Ordering::SeqCst) {
            return SplitSegmentSubmission {
                status: SplitSegmentRequestStatus::NotRecording,
                completion: None,
            };
        }
        if !self.ctrl.segment_ready_for_split.load(Ordering::SeqCst) {
            return SplitSegmentSubmission {
                status: SplitSegmentRequestStatus::NotReady,
                completion: None,
            };
        }

        let token = self.ctrl.split_token_seq.fetch_add(1, Ordering::Relaxed);
        let (tx, rx) = oneshot::channel();
        {
            let mut guard = self.ctrl.pending_split.lock().unwrap();
            if guard.is_some() {
                return SplitSegmentSubmission {
                    status: SplitSegmentRequestStatus::AlreadyPending,
                    completion: None,
                };
            }
            *guard = Some(PendingSplit { token, tx });
            self.ctrl.split_pending_flag.store(true, Ordering::SeqCst);
        }

        // Dekker 二次检查屏障：防止 CAS 后恰逢停录/切段收尾造成悬挂请求泄露到下一分段
        if !self.ctrl.running.load(Ordering::SeqCst)
            || self.ctrl.stopped.load(Ordering::SeqCst)
            || !self.ctrl.segment_ready_for_split.load(Ordering::SeqCst)
        {
            if let Some(rolled_back) = self.ctrl.take_pending_split() {
                let _ = rolled_back.tx.send(SplitSegmentOutcome::Cancelled);
            }
            let status = if !self.ctrl.running.load(Ordering::SeqCst)
                || self.ctrl.stopped.load(Ordering::SeqCst)
            {
                SplitSegmentRequestStatus::NotRecording
            } else {
                SplitSegmentRequestStatus::NotReady
            };
            return SplitSegmentSubmission {
                status,
                completion: None,
            };
        }

        // 立刻刷新一次统计，让 UI 能立即感知 split_pending=true
        {
            let mut s = self.ctrl.latest_stats.lock().unwrap();
            s.split_pending = true;
            let snapshot = s.clone();
            drop(s);
            self.callbacks.on_stats(&snapshot);
        }

        if let Some(limit) = timeout {
            let ctrl = Arc::clone(&self.ctrl);
            let cb = Arc::clone(&self.callbacks);
            tokio::spawn(async move {
                tokio::time::sleep(limit).await;
                if ctrl.cancel_pending_split_if_token(token) {
                    let mut s = ctrl.latest_stats.lock().unwrap();
                    s.split_pending = false;
                    let snapshot = s.clone();
                    drop(s);
                    cb.on_stats(&snapshot);
                }
            });
        }

        SplitSegmentSubmission {
            status: SplitSegmentRequestStatus::Queued,
            completion: Some(rx),
        }
    }
}

pub struct FlvRecorder {
    config: RecorderConfig,
    resolver: Arc<dyn StreamResolver>,
    callbacks: Arc<dyn RecorderCallbacks>,
    relay: Option<Arc<RelayChannel>>,
    tag_sink: Option<Arc<dyn FlvTagSink>>,
    ctrl: Arc<SharedControl>,
    client: reqwest::Client,
}

impl FlvRecorder {
    pub fn new(
        config: RecorderConfig,
        resolver: Arc<dyn StreamResolver>,
        callbacks: Arc<dyn RecorderCallbacks>,
    ) -> Self {
        let client = reqwest::Client::builder()
            .connect_timeout(config.http_connect_timeout)
            .read_timeout(config.http_read_timeout)
            .build()
            .unwrap_or_else(|_| reqwest::Client::new());
        let ctrl = Arc::new(SharedControl::new(config.segment_millis, false));
        Self {
            config,
            resolver,
            callbacks,
            relay: None,
            tag_sink: None,
            ctrl,
            client,
        }
    }

    pub fn with_relay(mut self, relay: Arc<RelayChannel>) -> Self {
        self.relay = Some(relay);
        self
    }

    pub fn with_tag_sink(mut self, sink: Arc<dyn FlvTagSink>) -> Self {
        self.tag_sink = Some(sink);
        self.ctrl = Arc::new(SharedControl::new(self.config.segment_millis, true));
        self
    }

    pub fn handle(&self) -> RecorderHandle {
        RecorderHandle {
            ctrl: Arc::clone(&self.ctrl),
            callbacks: Arc::clone(&self.callbacks),
        }
    }

    pub async fn run(&self) -> RecorderStats {
        let mut state = EngineState::new(
            self.config.clone(),
            Arc::clone(&self.ctrl),
            Arc::clone(&self.callbacks),
            self.relay.clone(),
            self.tag_sink.clone(),
        );
        state.started_at_millis = now_millis();
        state.running = true;
        self.ctrl.running.store(true, Ordering::SeqCst);
        state.last_speed_sample_at = state.started_at_millis;
        state.publish_stats_now();

        let mut consecutive_failures: u32 = 0;
        let mut dead_connections: u32 = 0;

        while !self.ctrl.stopped.load(Ordering::SeqCst) {
            let mut healthy_in_round = false;
            let mut all_candidates_closed_short = false;

            let resolve_res = tokio::select! {
                _ = self.ctrl.stop_notify.notified() => break,
                r = self.resolver.resolve() => r,
            };

            match resolve_res {
                Ok(info) => {
                    let candidates = build_candidate_streams(&info);
                    let mut tried_any = false;
                    let mut every_tried_closed_short = true;

                    for entry in &candidates {
                        if self.ctrl.stopped.load(Ordering::SeqCst) {
                            every_tried_closed_short = false;
                            break;
                        }
                        tried_any = true;
                        let candidate = &entry.info;
                        let reported_healthy = Arc::new(AtomicBool::new(false));
                        let mark_healthy = {
                            let reported = Arc::clone(&reported_healthy);
                            let resolver = Arc::clone(&self.resolver);
                            let cand_clone = candidate.clone();
                            move || {
                                if reported
                                    .compare_exchange(false, true, Ordering::SeqCst, Ordering::SeqCst)
                                    .is_ok()
                                {
                                    resolver.on_stream_success(&cand_clone);
                                }
                            }
                        };

                        let attempt_pulled;
                        let mut attempt_closed_by_server = false;
                        let mut attempt_error: Option<String> = None;

                        match self.pull_once(candidate, &mut state, &mark_healthy).await {
                            Ok(res) => {
                                attempt_pulled = res.bytes;
                                attempt_closed_by_server = res.closed_by_server;
                            }
                            Err(err) => {
                                attempt_pulled = state.last_attempt_pulled;
                                attempt_error = Some(err.to_string());
                                if !self.ctrl.stopped.load(Ordering::SeqCst) {
                                    state.last_error = attempt_error.clone();
                                    state.publish_stats_now();
                                }
                            }
                        }

                        if self.ctrl.stopped.load(Ordering::SeqCst) {
                            every_tried_closed_short = false;
                            break;
                        }

                        if reported_healthy.load(Ordering::SeqCst)
                            || attempt_pulled >= self.config.healthy_bytes
                        {
                            healthy_in_round = true;
                            every_tried_closed_short = false;
                            mark_healthy();
                            // 当前线路已稳定；即便后续中断也不误冷却或复用旧备用流，直接重新 resolve()
                            break;
                        }

                        let is_short_server_close =
                            attempt_error.is_none() && attempt_closed_by_server;
                        if !is_short_server_close {
                            every_tried_closed_short = false;
                        }

                        let failure_reason = match attempt_error {
                            Some(msg) => msg,
                            None if attempt_closed_by_server => {
                                format!("server_eof_short({attempt_pulled}B)")
                            }
                            None => format!("unhealthy_disconnect({attempt_pulled}B)"),
                        };
                        self.resolver.on_stream_failure(candidate, &failure_reason);
                    }

                    all_candidates_closed_short =
                        tried_any && every_tried_closed_short && !healthy_in_round;
                }
                Err(ResolveError::StreamNotAvailable(msg)) => {
                    state.last_error = Some(msg);
                    state.publish_stats_now();
                    break;
                }
                Err(ResolveError::Transient(msg)) => {
                    state.last_error = Some(msg);
                    state.publish_stats_now();
                }
            }

            if self.ctrl.stopped.load(Ordering::SeqCst) {
                break;
            }

            dead_connections = if all_candidates_closed_short {
                dead_connections + 1
            } else {
                0
            };
            if dead_connections >= self.config.max_dead_connections {
                break;
            }

            if healthy_in_round {
                consecutive_failures = 0;
            } else {
                consecutive_failures += 1;
            }
            state.reconnects += 1;
            if consecutive_failures >= self.config.max_consecutive_failures {
                state.last_error = Some(format!(
                    "连续 {consecutive_failures} 次拉流失败，停止录制"
                ));
                state.reconnecting = false;
                state.reconnect_attempt = 0;
                state.publish_stats_now();
                break;
            }

            state.reconnecting = true;
            state.reconnect_attempt = consecutive_failures.max(1);
            state.kbps = 0;
            state.publish_stats_now();

            let wait = backoff_duration(
                consecutive_failures,
                self.config.initial_backoff_millis,
                self.config.max_backoff_millis,
            );
            tokio::select! {
                _ = self.ctrl.stop_notify.notified() => break,
                _ = tokio::time::sleep(wait) => {}
            }
        }

        // 收尾阶段：严格保证 on_finishing 先于最后一段 close_segment (on_segment_closed)
        state.reconnecting = false;
        state.reconnect_attempt = 0;
        if let Some(sink) = self.tag_sink.as_ref() {
            sink.close(state.max_output_ts.max(0));
        } else {
            self.callbacks.on_finishing();
            state.close_segment(state.max_output_ts, false);
        }

        self.ctrl.running.store(false, Ordering::SeqCst);
        self.ctrl
            .segment_ready_for_split
            .store(false, Ordering::SeqCst);
        if let Some(pending) = self.ctrl.take_pending_split() {
            let _ = pending.tx.send(SplitSegmentOutcome::Cancelled);
        }
        state.running = false;
        state.kbps = 0;
        state.current_segment_bytes = 0;
        let final_stats = state.publish_stats_now();
        self.callbacks.on_session_ended(&final_stats);
        final_stats
    }

    async fn pull_once<F>(
        &self,
        info: &StreamInfo,
        state: &mut EngineState,
        on_healthy: &F,
    ) -> Result<PullResult, RecorderError>
    where
        F: Fn(),
    {
        state.last_attempt_pulled = 0;
        let url_lower = info.url.to_ascii_lowercase();
        if info.format == StreamFormat::Rtmp
            || url_lower.starts_with("rtmp://")
            || url_lower.starts_with("rtmps://")
        {
            return Err(RecorderError::UnsupportedFormat("RTMP".to_string()));
        }

        if info.format == StreamFormat::Ts {
            return self.pull_ts_once(info, state, on_healthy).await;
        }

        let headers = build_header_map(&info.headers);
        let resp = tokio::select! {
            _ = self.ctrl.stop_notify.notified() => {
                return Ok(PullResult { bytes: 0, closed_by_server: false });
            }
            r = self.client.get(&info.url).headers(headers).send() => {
                r.map_err(|e| RecorderError::Http(e.to_string()))?
            }
        };

        if !resp.status().is_success() {
            return Err(RecorderError::Http(format!("HTTP {}", resp.status())));
        }

        use futures_util::StreamExt;
        let byte_stream = resp
            .bytes_stream()
            .map(|res| res.map_err(|e| std::io::Error::new(std::io::ErrorKind::Other, e)));
        let reader = StreamReader::new(byte_stream);
        let mut flv_reader = AsyncFlvReader::new(reader);

        let header_has_video = tokio::select! {
            _ = self.ctrl.stop_notify.notified() => {
                return Ok(PullResult { bytes: 0, closed_by_server: false });
            }
            r = flv_reader.read_file_header() => r?,
        };
        state.begin_connection(header_has_video);

        let mut conn_ctx = ConnectionContext::new();
        let stall_timeout = Duration::from_millis(self.config.stall_timeout_millis.max(100) as u64);

        loop {
            if self.ctrl.stopped.load(Ordering::SeqCst) {
                return Ok(PullResult {
                    bytes: conn_ctx.pulled,
                    closed_by_server: false,
                });
            }

            let next = tokio::select! {
                _ = self.ctrl.stop_notify.notified() => {
                    return Ok(PullResult {
                        bytes: conn_ctx.pulled,
                        closed_by_server: false,
                    });
                }
                r = tokio::time::timeout(stall_timeout, flv_reader.read_tag()) => r,
            };

            let tag_opt = match next {
                Ok(Ok(t)) => t,
                Ok(Err(e)) => {
                    state.last_attempt_pulled = conn_ctx.pulled;
                    return Err(RecorderError::Flv(e));
                }
                Err(_) => {
                    state.last_attempt_pulled = conn_ctx.pulled;
                    return Err(RecorderError::Stalled(self.config.stall_timeout_millis));
                }
            };

            let Some(tag) = tag_opt else {
                state.last_attempt_pulled = conn_ctx.pulled;
                return Ok(PullResult {
                    bytes: conn_ctx.pulled,
                    closed_by_server: true,
                });
            };

            let keep_going = state.process_incoming_tag(tag, &mut conn_ctx, on_healthy);
            state.last_attempt_pulled = conn_ctx.pulled;
            if !keep_going {
                return Ok(PullResult {
                    bytes: conn_ctx.pulled,
                    closed_by_server: false,
                });
            }
        }
    }

    async fn pull_ts_once<F>(
        &self,
        info: &StreamInfo,
        state: &mut EngineState,
        on_healthy: &F,
    ) -> Result<PullResult, RecorderError>
    where
        F: Fn(),
    {
        let stall_timeout = Duration::from_millis(self.config.stall_timeout_millis.max(100) as u64);
        let mut conn_started = false;
        let mut conn_ctx = ConnectionContext::new();

        let res = tokio::select! {
            _ = self.ctrl.stop_notify.notified() => {
                return Ok(PullResult { bytes: conn_ctx.pulled, closed_by_server: false });
            }
            r = hls::pull_hls_or_ts(
                &self.client,
                &info.url,
                &info.headers,
                &self.ctrl.stopped,
                stall_timeout,
                |tag, has_video| {
                    if !conn_started {
                        conn_started = true;
                        state.begin_connection(has_video);
                    } else if has_video {
                        state.header_declares_video = true;
                    }
                    let keep = state.process_incoming_tag(tag, &mut conn_ctx, on_healthy);
                    state.last_attempt_pulled = conn_ctx.pulled;
                    Ok(keep)
                },
            ) => r,
        };

        match res {
            Ok(hls_res) => Ok(PullResult {
                bytes: conn_ctx.pulled.max(hls_res.bytes_downloaded),
                closed_by_server: hls_res.closed_by_server,
            }),
            Err(e) => {
                state.last_attempt_pulled = conn_ctx.pulled;
                Err(RecorderError::Hls(e))
            }
        }
    }
}

struct PullResult {
    bytes: u64,
    closed_by_server: bool,
}

struct CandidateStream {
    info: StreamInfo,
}

fn build_candidate_streams(primary: &StreamInfo) -> Vec<CandidateStream> {
    if primary.fallbacks.is_empty() {
        return vec![CandidateStream {
            info: primary.clone(),
        }];
    }
    let mut out = Vec::with_capacity(1 + primary.fallbacks.len());
    let mut seen = HashSet::with_capacity(1 + primary.fallbacks.len());
    seen.insert(primary.url.clone());
    out.push(CandidateStream {
        info: primary.clone(),
    });
    for fb in &primary.fallbacks {
        if fb.url.is_empty() || !seen.insert(fb.url.clone()) {
            continue;
        }
        out.push(CandidateStream {
            info: StreamInfo {
                url: fb.url.clone(),
                format: fb.format,
                headers: fb.headers.clone(),
                quality_label: primary.quality_label.clone(),
                room_title: primary.room_title.clone(),
                anchor_name: primary.anchor_name.clone(),
                fallbacks: Vec::new(),
            },
        });
    }
    out
}

fn build_header_map(headers: &[(String, String)]) -> HeaderMap {
    let mut map = HeaderMap::new();
    for (k, v) in headers {
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(k.as_bytes()),
            HeaderValue::from_str(v),
        ) {
            map.insert(name, val);
        }
    }
    map
}

fn normalize_segment_millis(ms: i64) -> i64 {
    if ms <= 0 {
        SEGMENT_NEVER
    } else {
        ms
    }
}

fn now_millis() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

fn backoff_duration(failures: u32, initial_ms: u64, max_ms: u64) -> Duration {
    let shift = failures.saturating_sub(1).min(5);
    let ms = initial_ms.saturating_mul(1u64 << shift).min(max_ms);
    Duration::from_millis(ms)
}

struct ConnectionContext {
    pulled: u64,
    healthy_notified: bool,
    first_tag_of_connection: bool,
    tags_this_connection: u64,
    last_raw_ts: i64,
    last_advance_wall: i64,
}

impl ConnectionContext {
    fn new() -> Self {
        Self {
            pulled: 0,
            healthy_notified: false,
            first_tag_of_connection: true,
            tags_this_connection: 0,
            last_raw_ts: 0,
            last_advance_wall: now_millis(),
        }
    }
}

struct EngineState {
    config: RecorderConfig,
    ctrl: Arc<SharedControl>,
    callbacks: Arc<dyn RecorderCallbacks>,
    relay: Option<Arc<RelayChannel>>,
    tag_sink: Option<Arc<dyn FlvTagSink>>,

    running: bool,
    started_at_millis: i64,
    first_tag_at_millis: i64,
    bytes_total: u64,
    current_segment_bytes: u64,
    segments_opened: u32,
    segments_finished: u32,
    reconnects: u32,
    reconnecting: bool,
    reconnect_attempt: u32,
    kbps: u32,
    last_error: Option<String>,
    marker_position_millis: i64,
    first_marker_frame_out_ts: Option<i64>,
    last_stats_publish_at: Option<Instant>,
    last_attempt_pulled: u64,

    segment: Option<SegmentWriter>,
    segment_seq: u32,
    segment_has_frames: bool,
    segment_media_frames: u32,

    max_output_ts: i64,
    connection_offset: i64,
    has_connected_before: bool,
    segment_start_out_ts: i64,

    pending_rotate: bool,
    pending_rotate_armed_out_ts: i64,
    last_video_media_out_ts: i64,
    pending_config_rotate: bool,
    awaiting_keyframe_after_reset: bool,
    awaiting_video_keyframe: bool,
    header_declares_video: bool,
    seen_video: bool,
    segment_has_video_config: bool,
    segment_has_audio_config: bool,
    tags_seen: u64,
    connection_tags_seen: u64,

    script_tag: Option<FlvTag>,
    video_config: Option<FlvTag>,
    audio_config: Option<FlvTag>,

    last_speed_sample_at: i64,
    last_speed_sample_bytes: u64,
}

impl EngineState {
    fn new(
        config: RecorderConfig,
        ctrl: Arc<SharedControl>,
        callbacks: Arc<dyn RecorderCallbacks>,
        relay: Option<Arc<RelayChannel>>,
        tag_sink: Option<Arc<dyn FlvTagSink>>,
    ) -> Self {
        Self {
            config,
            ctrl,
            callbacks,
            relay,
            tag_sink,
            running: false,
            started_at_millis: 0,
            first_tag_at_millis: 0,
            bytes_total: 0,
            current_segment_bytes: 0,
            segments_opened: 0,
            segments_finished: 0,
            reconnects: 0,
            reconnecting: false,
            reconnect_attempt: 0,
            kbps: 0,
            last_error: None,
            marker_position_millis: 0,
            first_marker_frame_out_ts: None,
            last_stats_publish_at: None,
            last_attempt_pulled: 0,
            segment: None,
            segment_seq: 0,
            segment_has_frames: false,
            segment_media_frames: 0,
            max_output_ts: -1,
            connection_offset: 0,
            has_connected_before: false,
            segment_start_out_ts: 0,
            pending_rotate: false,
            pending_rotate_armed_out_ts: -1,
            last_video_media_out_ts: -1,
            pending_config_rotate: false,
            awaiting_keyframe_after_reset: false,
            awaiting_video_keyframe: false,
            header_declares_video: false,
            seen_video: false,
            segment_has_video_config: false,
            segment_has_audio_config: false,
            tags_seen: 0,
            connection_tags_seen: 0,
            script_tag: None,
            video_config: None,
            audio_config: None,
            last_speed_sample_at: 0,
            last_speed_sample_bytes: 0,
        }
    }

    fn begin_connection(&mut self, header_has_video: bool) {
        self.header_declares_video = header_has_video;
        self.connection_tags_seen = 0;
    }

    fn process_incoming_tag<F>(
        &mut self,
        tag: FlvTag,
        ctx: &mut ConnectionContext,
        on_healthy: &F,
    ) -> bool
    where
        F: Fn(),
    {
        let now = now_millis();
        let is_non_media_metadata = tag.is_script()
            || tag.is_video_config()
            || tag.is_audio_config()
            || tag.is_video_sequence_end()
            || tag.is_video_command_frame();

        if ctx.first_tag_of_connection && is_non_media_metadata {
            if self.first_tag_at_millis == 0 {
                self.first_tag_at_millis = now;
                self.publish_stats_now();
            }
            ctx.tags_this_connection += 1;
            if let Some(sink) = self.tag_sink.clone() {
                let normalized = if tag.is_script() {
                    flv::sanitize_script_tag(&tag)
                } else {
                    tag
                };
                let out_ts = self.max_output_ts.max(0);
                if let Some(relay) = self.relay.as_ref() {
                    relay.on_tag(normalized.clone(), out_ts);
                }
                let written = sink.on_tag(&normalized, out_ts, now);
                ctx.pulled += written;
                self.bytes_total += written;
                self.publish_stats_throttled();
            } else {
                let written = self.handle_tag(tag);
                ctx.pulled += written;
                if let Some(seg) = self.segment.as_mut() {
                    seg.sync_if_due();
                }
            }
            return true;
        }

        let skip_jump_check = !ctx.first_tag_of_connection && is_non_media_metadata;
        let delta = tag.timestamp - ctx.last_raw_ts;
        let jumped = !ctx.first_tag_of_connection
            && !skip_jump_check
            && (delta > self.config.max_ts_step_millis || delta < -self.config.max_ts_step_millis);

        if ctx.first_tag_of_connection || jumped {
            self.connection_offset = (self.max_output_ts + 1) - tag.timestamp;
            ctx.last_raw_ts = tag.timestamp;
            ctx.last_advance_wall = now;
            if ctx.first_tag_of_connection {
                if self.reconnecting {
                    self.reconnecting = false;
                    self.reconnect_attempt = 0;
                    self.publish_stats_now();
                }
                if self.has_connected_before
                    && self.tag_sink.is_none()
                    && self.segment.is_some()
                    && self.segment_media_frames > 0
                {
                    // 重连收到新数据后无损封口上一段，隔离新旧流 SPS/PPS
                    self.pending_rotate = false;
                    self.pending_rotate_armed_out_ts = -1;
                    self.pending_config_rotate = false;
                    self.close_segment(self.max_output_ts, false);
                    self.awaiting_keyframe_after_reset = true;
                    self.awaiting_video_keyframe = false;
                }
                if self.first_tag_at_millis == 0 {
                    self.first_tag_at_millis = now;
                    self.publish_stats_now();
                }
            }
            if let Some(sink) = self.tag_sink.as_ref() {
                if jumped {
                    sink.on_stream_reset("timestamp_jump");
                } else if self.has_connected_before {
                    sink.on_stream_reset("reconnect");
                }
            }
            if jumped || self.has_connected_before {
                if let Some(relay) = self.relay.as_ref() {
                    relay.on_stream_reset();
                }
            }
            self.has_connected_before = true;
            ctx.first_tag_of_connection = false;
        } else if !skip_jump_check && tag.timestamp > ctx.last_raw_ts {
            ctx.last_raw_ts = tag.timestamp;
            ctx.last_advance_wall = now;
        } else if now - ctx.last_advance_wall >= self.config.stall_timeout_millis {
            return false;
        }

        ctx.tags_this_connection += 1;
        if let Some(sink) = self.tag_sink.clone() {
            let normalized = if tag.is_script() {
                flv::sanitize_script_tag(&tag)
            } else {
                tag
            };
            let out_ts = (normalized.timestamp + self.connection_offset).max(self.max_output_ts);
            self.max_output_ts = out_ts;
            self.ctrl.max_output_ts.store(out_ts, Ordering::Release);
            if let Some(relay) = self.relay.as_ref() {
                relay.on_tag(normalized.clone(), out_ts);
            }
            let written = sink.on_tag(&normalized, out_ts, now);
            ctx.pulled += written;
            self.bytes_total += written;
            self.publish_stats_throttled();
        } else {
            let written = self.handle_tag(tag);
            ctx.pulled += written;
            if let Some(seg) = self.segment.as_mut() {
                seg.sync_if_due();
            }
        }

        if !ctx.healthy_notified && ctx.pulled >= self.config.healthy_bytes {
            ctx.healthy_notified = true;
            on_healthy();
        }
        self.update_speed(now);
        true
    }

    fn handle_tag(&mut self, tag: FlvTag) -> u64 {
        self.tags_seen += 1;
        self.connection_tags_seen += 1;
        let normalized = if tag.is_script() {
            flv::sanitize_script_tag(&tag)
        } else {
            tag
        };

        // 丢弃视频序列结束标记与命令帧（FrameType == 5）
        if normalized.is_video_sequence_end() || normalized.is_video_command_frame() {
            return 0;
        }

        if normalized.is_video_config() || normalized.is_video_media_frame() {
            self.seen_video = true;
        }

        if normalized.is_script() {
            self.script_tag = Some(normalized.clone());
            if let Some(relay) = self.relay.as_ref() {
                relay.on_tag(normalized.clone(), self.max_output_ts.max(0));
            }
            if self.segment.is_none() || self.segment_media_frames > 0 {
                return 0;
            }
        }

        if normalized.is_video_config() {
            let changed = self
                .video_config
                .as_ref()
                .is_some_and(|prev| prev.data != normalized.data);
            self.video_config = Some(normalized.clone());
            if let Some(relay) = self.relay.as_ref() {
                if changed {
                    relay.on_stream_reset();
                }
                relay.on_tag(normalized.clone(), self.max_output_ts.max(0));
            }
            if self.segment.is_some() && self.segment_media_frames > 0 {
                if changed || !self.segment_has_video_config {
                    self.pending_config_rotate = true;
                    self.awaiting_keyframe_after_reset = true;
                }
                return 0;
            }
            if self.segment.is_none() {
                return 0;
            }
        }

        if normalized.is_audio_config() {
            let changed = self
                .audio_config
                .as_ref()
                .is_some_and(|prev| prev.data != normalized.data);
            self.audio_config = Some(normalized.clone());
            if let Some(relay) = self.relay.as_ref() {
                if changed {
                    relay.on_stream_reset();
                }
                relay.on_tag(normalized.clone(), self.max_output_ts.max(0));
            }
            if self.segment.is_some() && self.segment_media_frames > 0 {
                if changed {
                    self.pending_config_rotate = true;
                    self.awaiting_keyframe_after_reset = true;
                    return 0;
                }
                if self.segment_has_audio_config {
                    return 0;
                }
            }
            if self.segment.is_none() {
                return 0;
            }
        }

        let expect_video = self.expects_video();
        let has_manual_split = self.ctrl.split_pending_flag.load(Ordering::Acquire);
        if self.segment.is_some() && self.segment_media_frames > 0 {
            self.refresh_pending_rotate();
        }

        let audio_fallback_allowed = self.pending_rotate
            && !self.pending_config_rotate
            && expect_video
            && self.seen_video
            && self.pending_rotate_armed_out_ts >= 0
            && self.max_output_ts - self.pending_rotate_armed_out_ts
                >= self.config.video_absent_fallback_millis
            && (self.last_video_media_out_ts < 0
                || self.max_output_ts - self.last_video_media_out_ts
                    >= self.config.video_absent_fallback_millis);

        let can_rotate_now = normalized.can_start_segment(if audio_fallback_allowed {
            false
        } else {
            expect_video
        });

        if self.segment.is_none() {
            if !self.can_open_segment(&normalized) {
                return 0;
            }
            if self.open_segment().is_err() {
                return 0;
            }
            self.awaiting_keyframe_after_reset = false;
            self.awaiting_video_keyframe = false;
        } else if (self.pending_rotate || self.pending_config_rotate || has_manual_split)
            && self.segment_media_frames > 0
            && can_rotate_now
        {
            let opened_via_audio_fallback =
                audio_fallback_allowed && normalized.is_audio() && self.seen_video;
            let next_out_ts = (normalized.timestamp + self.connection_offset).max(self.max_output_ts);

            // 先关闭切段就绪标志再取出等待者，配合 request_segment_split 双重屏障
            self.ctrl
                .segment_ready_for_split
                .store(false, Ordering::SeqCst);
            let split_waiter = self.ctrl.take_pending_split();
            self.pending_rotate = false;
            self.pending_rotate_armed_out_ts = -1;
            self.pending_config_rotate = false;
            self.awaiting_keyframe_after_reset = false;

            let outcome = self.close_segment(next_out_ts, true);
            if self.open_segment().is_ok() {
                self.awaiting_video_keyframe = opened_via_audio_fallback;
            }
            if let Some(waiter) = split_waiter {
                let _ = waiter.tx.send(outcome);
            }
        } else if self.awaiting_keyframe_after_reset {
            // 新旧配置切换窗口内、在下一关键帧到达前丢弃孤立帧，防止花屏/绿屏
            return 0;
        } else if self.awaiting_video_keyframe && normalized.is_video_media_frame() {
            if !normalized.is_keyframe() {
                return 0;
            }
            self.awaiting_video_keyframe = false;
        }

        let written = self.write_tag_to_active(&normalized);
        self.refresh_pending_rotate();
        written
    }

    fn refresh_pending_rotate(&mut self) {
        let Some(active) = self.segment.as_ref() else {
            return;
        };
        let target = self.ctrl.segment_millis.load(Ordering::Acquire);
        if (1..SEGMENT_NEVER).contains(&target) {
            let active_dur = active.duration_millis();
            if !self.pending_rotate && active_dur >= target {
                self.pending_rotate = true;
                self.pending_rotate_armed_out_ts = self.max_output_ts;
            } else if self.pending_rotate && active_dur < target {
                self.pending_rotate = false;
                self.pending_rotate_armed_out_ts = -1;
            }
        } else if self.pending_rotate {
            self.pending_rotate = false;
            self.pending_rotate_armed_out_ts = -1;
        }
    }

    fn expects_video(&self) -> bool {
        self.seen_video
            || (self.header_declares_video && self.connection_tags_seen <= HEADER_VIDEO_PROBE_TAGS)
    }

    fn can_open_segment(&self, tag: &FlvTag) -> bool {
        if self.expects_video() {
            if !tag.is_video() || !tag.is_keyframe() {
                return false;
            }
            self.video_config.is_some() || self.tags_seen > CONFIG_FALLBACK_TAGS
        } else {
            if !tag.can_start_segment(false) {
                return false;
            }
            self.video_config.is_some()
                || self.audio_config.is_some()
                || self.tags_seen > CONFIG_FALLBACK_TAGS
        }
    }

    fn write_tag_to_active(&mut self, tag: &FlvTag) -> u64 {
        let out_ts = (tag.timestamp + self.connection_offset).max(self.max_output_ts);
        let Some(seg) = self.segment.as_mut() else {
            return 0;
        };
        self.max_output_ts = out_ts;
        self.ctrl.max_output_ts.store(out_ts, Ordering::Release);

        if !self.segment_has_frames {
            self.segment_has_frames = true;
            self.segment_start_out_ts = out_ts;
        }

        let file_ts = out_ts - self.segment_start_out_ts;
        if let Err(err) = seg.write_tag(tag, file_ts) {
            self.last_error = Some(err.to_string());
            return 0;
        }

        if !tag.is_script() && !tag.is_video_config() && !tag.is_audio_config() {
            if let Some(relay) = self.relay.as_ref() {
                relay.on_tag(tag.clone(), out_ts);
            }
        }

        if tag.is_video_config() {
            self.segment_has_video_config = true;
        }
        if tag.is_audio_config() {
            self.segment_has_audio_config = true;
        }
        if tag.is_video_media_frame() {
            self.last_video_media_out_ts = out_ts;
        }

        if (tag.is_video() || tag.is_audio())
            && !tag.is_video_config()
            && !tag.is_audio_config()
            && !tag.data.is_empty()
        {
            self.segment_media_frames += 1;
            self.ctrl
                .segment_ready_for_split
                .store(true, Ordering::SeqCst);
            let origin = *self.first_marker_frame_out_ts.get_or_insert(out_ts);
            self.marker_position_millis = out_ts - origin;
            self.ctrl
                .marker_position_millis
                .store(self.marker_position_millis, Ordering::Release);
        }

        let written = (tag.data.len() + 15) as u64;
        self.bytes_total += written;
        self.current_segment_bytes = seg.bytes();
        self.publish_stats_throttled();
        written
    }

    fn open_segment(&mut self) -> std::io::Result<()> {
        let name = format!("seg_{:03}.flv", self.segment_seq);
        self.segment_seq += 1;
        let part_path = self.config.session_dir.join(format!("{name}.part"));
        let final_path = self.config.session_dir.join(&name);
        let mut writer = SegmentWriter::create(part_path, final_path)?;

        if let Some(t) = self.script_tag.as_ref() {
            if let Err(e) = writer.write_tag(t, 0) {
                writer.abandon();
                return Err(e);
            }
        }
        if let Some(t) = self.video_config.as_ref() {
            if let Err(e) = writer.write_tag(t, 0) {
                writer.abandon();
                return Err(e);
            }
        }
        if let Some(t) = self.audio_config.as_ref() {
            if let Err(e) = writer.write_tag(t, 0) {
                writer.abandon();
                return Err(e);
            }
        }

        self.segment_has_frames = false;
        self.segment_media_frames = 0;
        self.ctrl
            .segment_ready_for_split
            .store(false, Ordering::SeqCst);
        self.segment_has_video_config = self.video_config.is_some();
        self.segment_has_audio_config = self.audio_config.is_some();
        self.segments_opened += 1;
        self.current_segment_bytes = writer.bytes();
        self.segment = Some(writer);
        self.publish_stats_now();
        Ok(())
    }

    fn close_segment(&mut self, end_out_ts: i64, defer_split_completion: bool) -> SplitSegmentOutcome {
        self.ctrl
            .segment_ready_for_split
            .store(false, Ordering::SeqCst);
        let waiter = if defer_split_completion {
            None
        } else {
            self.ctrl.take_pending_split()
        };

        let Some(seg) = self.segment.take() else {
            if let Some(w) = waiter {
                let _ = w.tx.send(SplitSegmentOutcome::Cancelled);
            }
            return SplitSegmentOutcome::Cancelled;
        };

        self.segment_media_frames = 0;
        self.pending_rotate_armed_out_ts = -1;
        self.awaiting_video_keyframe = false;

        let span_start = self.segment_start_out_ts;
        let span = (end_out_ts - span_start).max(0);
        let file_name = seg
            .final_path()
            .file_name()
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_default();

        match seg.finish() {
            Ok(finished_path) => {
                self.ctrl
                    .finished_spans
                    .lock()
                    .unwrap()
                    .push((file_name, span));
                self.segments_finished += 1;
                self.current_segment_bytes = 0;
                self.publish_stats_now();
                self.callbacks
                    .on_segment_closed(&finished_path, span_start, span);
                let outcome = SplitSegmentOutcome::Completed {
                    file: finished_path,
                    duration_millis: span,
                };
                if let Some(w) = waiter {
                    let _ = w.tx.send(outcome.clone());
                }
                outcome
            }
            Err(err) => {
                self.last_error = Some(err.to_string());
                self.current_segment_bytes = 0;
                self.publish_stats_now();
                if let Some(w) = waiter {
                    let _ = w.tx.send(SplitSegmentOutcome::Cancelled);
                }
                SplitSegmentOutcome::Cancelled
            }
        }
    }

    fn update_speed(&mut self, now: i64) {
        let elapsed = now - self.last_speed_sample_at;
        if elapsed < SPEED_SAMPLE_MILLIS {
            return;
        }
        let delta_bytes = self.bytes_total.saturating_sub(self.last_speed_sample_bytes);
        self.kbps = ((delta_bytes.saturating_mul(8)) / elapsed as u64) as u32;
        self.last_speed_sample_at = now;
        self.last_speed_sample_bytes = self.bytes_total;
        self.publish_stats_throttled();
    }

    fn snapshot(&self) -> RecorderStats {
        RecorderStats {
            running: self.running,
            started_at_millis: self.started_at_millis,
            first_tag_at_millis: self.first_tag_at_millis,
            output_duration_millis: self.max_output_ts.max(0),
            bytes_total: self.bytes_total,
            segments_opened: self.segments_opened,
            segments_finished: self.segments_finished,
            reconnects: self.reconnects,
            current_segment_bytes: self.current_segment_bytes,
            kbps: self.kbps,
            last_error: self.last_error.clone(),
            marker_position_millis: self.marker_position_millis,
            split_pending: self.ctrl.split_pending_flag.load(Ordering::Acquire),
            reconnecting: self.reconnecting,
            reconnect_attempt: self.reconnect_attempt,
        }
    }

    fn publish_stats_now(&mut self) -> RecorderStats {
        let snap = self.snapshot();
        self.last_stats_publish_at = Some(Instant::now());
        *self.ctrl.latest_stats.lock().unwrap() = snap.clone();
        self.callbacks.on_stats(&snap);
        snap
    }

    fn publish_stats_throttled(&mut self) {
        let should_publish = self
            .last_stats_publish_at
            .is_none_or(|t| t.elapsed() >= STATS_PUBLISH_INTERVAL);
        if should_publish {
            self.publish_stats_now();
        }
    }
}
