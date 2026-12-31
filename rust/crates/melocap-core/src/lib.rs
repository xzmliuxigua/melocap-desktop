//! MeloCap 跨平台共用核心库（桌面 Sidecar 与 Android UniFFI 共用）。

pub mod danmaku;
pub mod flv;
pub mod hls;
pub mod recorder;
pub mod relay;
pub mod segment;

pub use flv::{
    inspect_flv_file, probe_flv_duration_millis, sanitize_script_tag, AsyncFlvReader, FlvError,
    FlvFileInspection, FlvReader, FlvTag, TAG_AUDIO, TAG_SCRIPT, TAG_VIDEO,
};
pub use hls::{parse_m3u8, HlsError, HlsPlaylist, TsToFlvDemuxer};
pub use recorder::{
    FlvRecorder, FlvTagSink, RecorderCallbacks, RecorderConfig, RecorderError, RecorderHandle,
    RecorderStats, ResolveError, SplitSegmentOutcome, SplitSegmentRequestStatus,
    SplitSegmentSubmission, StreamFallback, StreamFormat, StreamInfo, StreamResolver,
};
pub use relay::{LiveFlvRelayHub, LocalRelayStream, RelayChannel};
pub use segment::SegmentWriter;

use serde::{Deserialize, Serialize};
use thiserror::Error;

pub const ENGINE_NAME: &str = "melocap-core";
pub const PROTOCOL_VERSION: u32 = 1;

#[derive(Debug, Error)]
pub enum CoreError {
    #[error("invalid argument: {0}")]
    InvalidArgument(String),
    #[error("io error: {0}")]
    Io(#[from] std::io::Error),
    #[error("serialization error: {0}")]
    Serialization(#[from] serde_json::Error),
    #[error("flv error: {0}")]
    Flv(#[from] FlvError),
    #[error("hls error: {0}")]
    Hls(#[from] HlsError),
    #[error("recorder error: {0}")]
    Recorder(#[from] RecorderError),
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CoreInfo {
    pub engine_name: String,
    pub version: String,
    pub protocol_version: u32,
    pub capabilities: Vec<String>,
}

pub fn core_info() -> CoreInfo {
    CoreInfo {
        engine_name: ENGINE_NAME.to_string(),
        version: env!("CARGO_PKG_VERSION").to_string(),
        protocol_version: PROTOCOL_VERSION,
        capabilities: vec![
            "flv-recorder".to_string(),
            "enhanced-flv".to_string(),
            "hls-ts-native".to_string(),
            "live-flv-relay".to_string(),
            "sidecar-daemon".to_string(),
            "android-uniffi".to_string(),
        ],
    }
}

pub fn ping(message: &str) -> String {
    if message.trim().is_empty() {
        "pong".to_string()
    } else {
        format!("pong:{message}")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn core_info_contains_expected_metadata() {
        let info = core_info();
        assert_eq!(info.engine_name, "melocap-core");
        assert_eq!(info.version, env!("CARGO_PKG_VERSION"));
        assert_eq!(info.protocol_version, 1);
        for cap in [
            "flv-recorder",
            "enhanced-flv",
            "hls-ts-native",
            "live-flv-relay",
            "sidecar-daemon",
            "android-uniffi",
        ] {
            assert!(
                info.capabilities.contains(&cap.to_string()),
                "missing capability: {cap}"
            );
        }
    }

    #[test]
    fn core_info_json_round_trip() {
        let info = core_info();
        let json = serde_json::to_string(&info).expect("serialize CoreInfo");
        let decoded: CoreInfo = serde_json::from_str(&json).expect("deserialize CoreInfo");
        assert_eq!(decoded, info);
    }

    #[test]
    fn ping_formats_empty_and_non_empty_messages() {
        assert_eq!(ping(""), "pong");
        assert_eq!(ping("   "), "pong");
        assert_eq!(ping("hello"), "pong:hello");
    }
}
