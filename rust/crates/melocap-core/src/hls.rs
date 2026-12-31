//! 原生纯 Rust HLS (`.m3u8`) 与 MPEG-TS → FLV 解复用器（录制期不再强依赖外部 FFmpeg 管道）。

use crate::flv::{FlvTag, TAG_AUDIO, TAG_VIDEO};
use futures_util::StreamExt;
use reqwest::header::{HeaderMap, HeaderName, HeaderValue, CONTENT_TYPE};
use std::collections::{BTreeMap, HashSet, VecDeque};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};
use thiserror::Error;
use url::Url;

const TS_PACKET_LEN: usize = 188;
const TS_SYNC_BYTE: u8 = 0x47;
const PAT_PID: u16 = 0x0000;
const MAX_SEEN_SEGMENTS: usize = 256;
const PTS_WRAP_MOD: i64 = 1i64 << 33; // 33-bit 90kHz clock (~26.5 hours)

const AAC_SAMPLE_RATES: [u64; 13] = [
    96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350,
];

#[derive(Debug, Error)]
pub enum HlsError {
    #[error("unsupported HLS feature: {0}")]
    Unsupported(String),
    #[error("invalid playlist: {0}")]
    InvalidPlaylist(String),
    #[error("http error: {0}")]
    Http(String),
    #[error("stream stalled")]
    Stalled,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HlsVariant {
    pub url: String,
    pub bandwidth: u64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HlsSegment {
    pub sequence: u64,
    pub url: String,
    pub duration_secs: f64_eq_wrapper::F64,
    pub discontinuity: bool,
}

mod f64_eq_wrapper {
    #[derive(Debug, Clone, Copy)]
    pub struct F64(pub f64);

    impl PartialEq for F64 {
        fn eq(&self, other: &Self) -> bool {
            self.0.to_bits() == other.0.to_bits()
        }
    }
    impl Eq for F64 {}
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MediaPlaylist {
    pub target_duration_secs: f64_eq_wrapper::F64,
    pub media_sequence: u64,
    pub end_list: bool,
    pub segments: Vec<HlsSegment>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum HlsPlaylist {
    Master { variants: Vec<HlsVariant> },
    Media(MediaPlaylist),
}

impl HlsPlaylist {
    pub fn best_variant(&self) -> Option<&HlsVariant> {
        match self {
            HlsPlaylist::Master { variants } => variants.iter().max_by_key(|v| v.bandwidth),
            HlsPlaylist::Media(_) => None,
        }
    }
}

/// 解析 HLS `.m3u8` 主播单或媒体分片清单。
pub fn parse_m3u8(content: &str, base_url: &str) -> Result<HlsPlaylist, HlsError> {
    let base = Url::parse(base_url)
        .map_err(|e| HlsError::InvalidPlaylist(format!("invalid base url '{base_url}': {e}")))?;

    let mut is_master = false;
    let mut variants = Vec::new();
    let mut segments = Vec::new();
    let mut target_duration = 4.0f64;
    let mut media_sequence = 0u64;
    let mut end_list = false;

    let mut pending_bandwidth: Option<u64> = None;
    let mut pending_duration: Option<f64> = None;
    let mut pending_discontinuity = false;

    for raw_line in content.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXT-X-KEY:") {
            let method = extract_attr(rest, "METHOD").unwrap_or("NONE");
            if !method.eq_ignore_ascii_case("NONE") {
                return Err(HlsError::Unsupported(format!(
                    "encrypted HLS stream (METHOD={method})"
                )));
            }
            continue;
        }
        if line.starts_with("#EXT-X-MAP:") {
            return Err(HlsError::Unsupported(
                "fMP4 HLS (#EXT-X-MAP) is not yet supported by native TS demuxer".to_string(),
            ));
        }
        if let Some(val) = line.strip_prefix("#EXT-X-TARGETDURATION:") {
            if let Ok(d) = val.trim().parse::<f64>() {
                if d > 0.0 {
                    target_duration = d;
                }
            }
            continue;
        }
        if let Some(val) = line.strip_prefix("#EXT-X-MEDIA-SEQUENCE:") {
            if let Ok(seq) = val.trim().parse::<u64>() {
                media_sequence = seq;
            }
            continue;
        }
        if line == "#EXT-X-ENDLIST" {
            end_list = true;
            continue;
        }
        if line == "#EXT-X-DISCONTINUITY" {
            pending_discontinuity = true;
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXT-X-STREAM-INF:") {
            is_master = true;
            let bw = extract_attr(rest, "AVERAGE-BANDWIDTH")
                .or_else(|| extract_attr(rest, "BANDWIDTH"))
                .and_then(|s| s.parse::<u64>().ok())
                .unwrap_or(0);
            pending_bandwidth = Some(bw);
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXTINF:") {
            let dur_part = rest.split(',').next().unwrap_or("0").trim();
            pending_duration = dur_part.parse::<f64>().ok().or(Some(target_duration));
            continue;
        }
        if line.starts_with('#') {
            continue;
        }

        let resolved = base
            .join(line)
            .map_err(|e| HlsError::InvalidPlaylist(format!("bad uri '{line}': {e}")))?
            .to_string();

        if let Some(bw) = pending_bandwidth.take() {
            variants.push(HlsVariant {
                url: resolved,
                bandwidth: bw,
            });
        } else {
            let seq = media_sequence + segments.len() as u64;
            let dur = pending_duration.take().unwrap_or(target_duration);
            segments.push(HlsSegment {
                sequence: seq,
                url: resolved,
                duration_secs: f64_eq_wrapper::F64(dur),
                discontinuity: pending_discontinuity,
            });
            pending_discontinuity = false;
        }
    }

    if is_master {
        if variants.is_empty() {
            return Err(HlsError::InvalidPlaylist(
                "master playlist contains no variants".to_string(),
            ));
        }
        Ok(HlsPlaylist::Master { variants })
    } else {
        Ok(HlsPlaylist::Media(MediaPlaylist {
            target_duration_secs: f64_eq_wrapper::F64(target_duration),
            media_sequence,
            end_list,
            segments,
        }))
    }
}

fn extract_attr<'a>(attrs: &'a str, key: &str) -> Option<&'a str> {
    for part in attrs.split(',') {
        let trimmed = part.trim();
        if let Some((k, v)) = trimmed.split_once('=') {
            if k.trim().eq_ignore_ascii_case(key) {
                return Some(v.trim().trim_matches('"'));
            }
        }
    }
    None
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum TrackKind {
    H264,
    H265,
    Aac,
}

#[derive(Default)]
struct TimestampUnwrapper {
    last_raw: Option<i64>,
    offset: i64,
}

impl TimestampUnwrapper {
    fn unwrap_to_ms(&mut self, raw_90k: i64) -> i64 {
        if let Some(last) = self.last_raw {
            let diff = raw_90k - last;
            if diff < -(PTS_WRAP_MOD / 2) {
                self.offset += PTS_WRAP_MOD;
            } else if diff > (PTS_WRAP_MOD / 2) {
                self.offset -= PTS_WRAP_MOD;
            }
        }
        self.last_raw = Some(raw_90k);
        (raw_90k + self.offset) / 90
    }

    fn reset(&mut self) {
        self.last_raw = None;
        self.offset = 0;
    }
}

struct PesBuffer {
    kind: TrackKind,
    data: Vec<u8>,
}

/// 纯 Rust MPEG-TS → FLV 实时解复用器（支持 H.264 / H.265 Enhanced FLV / AAC ADTS）。
pub struct TsToFlvDemuxer {
    residual: Vec<u8>,
    pmt_pid: Option<u16>,
    tracks: BTreeMap<u16, TrackKind>,
    pes_buffers: BTreeMap<u16, PesBuffer>,
    video_pts: TimestampUnwrapper,
    video_dts: TimestampUnwrapper,
    audio_pts: TimestampUnwrapper,

    has_video: bool,

    avc_sps: Option<Vec<u8>>,
    avc_pps: Option<Vec<u8>>,
    last_avc_config: Option<Vec<u8>>,

    hevc_vps: Option<Vec<u8>>,
    hevc_sps: Option<Vec<u8>>,
    hevc_pps: Option<Vec<u8>>,
    last_hevc_config: Option<Vec<u8>>,

    last_aac_config: Option<[u8; 2]>,
}

impl Default for TsToFlvDemuxer {
    fn default() -> Self {
        Self::new()
    }
}

impl TsToFlvDemuxer {
    pub fn new() -> Self {
        Self {
            residual: Vec::new(),
            pmt_pid: None,
            tracks: BTreeMap::new(),
            pes_buffers: BTreeMap::new(),
            video_pts: TimestampUnwrapper::default(),
            video_dts: TimestampUnwrapper::default(),
            audio_pts: TimestampUnwrapper::default(),
            has_video: false,
            avc_sps: None,
            avc_pps: None,
            last_avc_config: None,
            hevc_vps: None,
            hevc_sps: None,
            hevc_pps: None,
            last_hevc_config: None,
            last_aac_config: None,
        }
    }

    pub fn has_video(&self) -> bool {
        self.has_video
    }

    /// 遇到 `#EXT-X-DISCONTINUITY` 时重置包缓冲与时钟回绕基准。
    pub fn reset(&mut self) {
        self.residual.clear();
        self.pes_buffers.clear();
        self.video_pts.reset();
        self.video_dts.reset();
        self.audio_pts.reset();
    }

    /// 喂入任意长度的 MPEG-TS 字节块，返回解复用出的 FLV Tag 列表。
    pub fn push_bytes(&mut self, data: &[u8]) -> Vec<FlvTag> {
        self.residual.extend_from_slice(data);
        let mut out = Vec::new();
        let mut pos = 0usize;

        while self.residual.len().saturating_sub(pos) >= TS_PACKET_LEN {
            if self.residual[pos] != TS_SYNC_BYTE {
                pos += 1;
                continue;
            }
            // 若紧邻下一包存在则确认 sync byte 连续对齐
            if self.residual.len().saturating_sub(pos) >= TS_PACKET_LEN + 1
                && self.residual[pos + TS_PACKET_LEN] != TS_SYNC_BYTE
            {
                pos += 1;
                continue;
            }
            let pkt: [u8; TS_PACKET_LEN] = self.residual[pos..pos + TS_PACKET_LEN]
                .try_into()
                .expect("slice len is 188");
            pos += TS_PACKET_LEN;
            self.process_packet(&pkt, &mut out);
        }

        if pos > 0 {
            self.residual.drain(..pos);
        }
        out
    }

    /// 刷新末尾尚未遇下一帧 `pusi` 的 PES 缓冲。
    pub fn flush(&mut self) -> Vec<FlvTag> {
        let mut out = Vec::new();
        let pending = std::mem::take(&mut self.pes_buffers);
        for (_, buf) in pending {
            if !buf.data.is_empty() {
                self.process_pes(buf.kind, &buf.data, &mut out);
            }
        }
        out
    }

    fn process_packet(&mut self, pkt: &[u8; TS_PACKET_LEN], out: &mut Vec<FlvTag>) {
        // transport_error_indicator
        if (pkt[1] & 0x80) != 0 {
            return;
        }
        let pusi = (pkt[1] & 0x40) != 0;
        let pid = (((pkt[1] & 0x1F) as u16) << 8) | (pkt[2] as u16);
        let afc = (pkt[3] >> 4) & 0x03;
        if afc == 0 || afc == 2 {
            return; // 无负载
        }
        let payload_start = if afc == 3 {
            let af_len = pkt[4] as usize;
            5 + af_len
        } else {
            4
        };
        if payload_start >= TS_PACKET_LEN {
            return;
        }
        let payload = &pkt[payload_start..];

        if pid == PAT_PID {
            self.parse_pat(payload, pusi);
            return;
        }
        if Some(pid) == self.pmt_pid {
            self.parse_pmt(payload, pusi);
            return;
        }
        let Some(&kind) = self.tracks.get(&pid) else {
            return;
        };

        if pusi {
            if let Some(prev) = self.pes_buffers.remove(&pid) {
                if !prev.data.is_empty() {
                    self.process_pes(prev.kind, &prev.data, out);
                }
            }
            self.pes_buffers.insert(
                pid,
                PesBuffer {
                    kind,
                    data: payload.to_vec(),
                },
            );
        } else if let Some(buf) = self.pes_buffers.get_mut(&pid) {
            buf.data.extend_from_slice(payload);
        }
    }

    fn parse_pat(&mut self, payload: &[u8], pusi: bool) {
        let Some(section) = psi_section(payload, pusi) else {
            return;
        };
        if section.len() < 12 || section[0] != 0x00 {
            return;
        }
        let sec_len = (((section[1] & 0x0F) as usize) << 8) | (section[2] as usize);
        let end = (3 + sec_len).min(section.len()).saturating_sub(4);
        let mut i = 8;
        while i + 4 <= end {
            let prog_num = ((section[i] as u16) << 8) | (section[i + 1] as u16);
            let prog_pid = (((section[i + 2] & 0x1F) as u16) << 8) | (section[i + 3] as u16);
            if prog_num != 0 {
                self.pmt_pid = Some(prog_pid);
                break;
            }
            i += 4;
        }
    }

    fn parse_pmt(&mut self, payload: &[u8], pusi: bool) {
        let Some(section) = psi_section(payload, pusi) else {
            return;
        };
        if section.len() < 16 || section[0] != 0x02 {
            return;
        }
        let sec_len = (((section[1] & 0x0F) as usize) << 8) | (section[2] as usize);
        let end = (3 + sec_len).min(section.len()).saturating_sub(4);
        let prog_info_len = (((section[10] & 0x0F) as usize) << 8) | (section[11] as usize);
        let mut i = 12 + prog_info_len;
        let mut next_tracks = BTreeMap::new();
        let mut found_video = false;
        while i + 5 <= end {
            let stream_type = section[i];
            let es_pid = (((section[i + 1] & 0x1F) as u16) << 8) | (section[i + 2] as u16);
            let es_info_len = (((section[i + 3] & 0x0F) as usize) << 8) | (section[i + 4] as usize);
            match stream_type {
                0x1B => {
                    next_tracks.insert(es_pid, TrackKind::H264);
                    found_video = true;
                }
                0x24 => {
                    next_tracks.insert(es_pid, TrackKind::H265);
                    found_video = true;
                }
                0x0F => {
                    next_tracks.insert(es_pid, TrackKind::Aac);
                }
                _ => {}
            }
            i += 5 + es_info_len;
        }
        if !next_tracks.is_empty() {
            self.tracks = next_tracks;
            if found_video {
                self.has_video = true;
            }
        }
    }

    fn process_pes(&mut self, kind: TrackKind, buf: &[u8], out: &mut Vec<FlvTag>) {
        if buf.len() < 9 || buf[0] != 0 || buf[1] != 0 || buf[2] != 1 {
            return;
        }
        let stream_id = buf[3];
        let is_video_stream = (0xE0..=0xEF).contains(&stream_id);
        let is_audio_stream = (0xC0..=0xDF).contains(&stream_id);
        if !is_video_stream && !is_audio_stream {
            return;
        }
        let pts_dts_flags = (buf[7] >> 6) & 0x03;
        let hdr_data_len = buf[8] as usize;
        let payload_offset = 9 + hdr_data_len;
        if payload_offset > buf.len() {
            return;
        }
        let payload = &buf[payload_offset..];
        if payload.is_empty() {
            return;
        }

        let (pts_90k, dts_90k) = match pts_dts_flags {
            0x02 if hdr_data_len >= 5 && buf.len() >= 14 => {
                let pts = parse_pes_timestamp(&buf[9..14]);
                (Some(pts), Some(pts))
            }
            0x03 if hdr_data_len >= 10 && buf.len() >= 19 => {
                let pts = parse_pes_timestamp(&buf[9..14]);
                let dts = parse_pes_timestamp(&buf[14..19]);
                (Some(pts), Some(dts))
            }
            _ => (None, None),
        };

        match kind {
            TrackKind::H264 => {
                let Some(pts_raw) = pts_90k else {
                    return;
                };
                let dts_raw = dts_90k.unwrap_or(pts_raw);
                let pts_ms = self.video_pts.unwrap_to_ms(pts_raw);
                let dts_ms = self.video_dts.unwrap_to_ms(dts_raw);
                let cts_ms = (pts_ms - dts_ms).clamp(-0x7F_FFFF, 0x7F_FFFF) as i32;
                self.process_h264(payload, dts_ms, cts_ms, out);
            }
            TrackKind::H265 => {
                let Some(pts_raw) = pts_90k else {
                    return;
                };
                let dts_raw = dts_90k.unwrap_or(pts_raw);
                let pts_ms = self.video_pts.unwrap_to_ms(pts_raw);
                let dts_ms = self.video_dts.unwrap_to_ms(dts_raw);
                let cts_ms = (pts_ms - dts_ms).clamp(-0x7F_FFFF, 0x7F_FFFF) as i32;
                self.process_h265(payload, dts_ms, cts_ms, out);
            }
            TrackKind::Aac => {
                let Some(pts_raw) = pts_90k else {
                    return;
                };
                let base_ms = self.audio_pts.unwrap_to_ms(pts_raw);
                self.process_aac(payload, base_ms, out);
            }
        }
    }

    fn process_h264(&mut self, annex_b: &[u8], dts_ms: i64, cts_ms: i32, out: &mut Vec<FlvTag>) {
        let nalus = split_annex_b_nalus(annex_b);
        let mut config_updated = false;
        let mut has_idr = false;
        let mut avcc_payload = Vec::new();

        for nalu in nalus {
            if nalu.is_empty() {
                continue;
            }
            let nal_type = nalu[0] & 0x1F;
            match nal_type {
                7 => {
                    if self.avc_sps.as_deref() != Some(nalu) {
                        self.avc_sps = Some(nalu.to_vec());
                        config_updated = true;
                    }
                }
                8 => {
                    if self.avc_pps.as_deref() != Some(nalu) {
                        self.avc_pps = Some(nalu.to_vec());
                        config_updated = true;
                    }
                }
                9 | 12 => {
                    // AUD / Filler
                }
                _ => {
                    if nal_type == 5 {
                        has_idr = true;
                    }
                    avcc_payload.extend_from_slice(&(nalu.len() as u32).to_be_bytes());
                    avcc_payload.extend_from_slice(nalu);
                }
            }
        }

        if let (Some(sps), Some(pps)) = (self.avc_sps.as_ref(), self.avc_pps.as_ref()) {
            if (config_updated || self.last_avc_config.is_none()) && sps.len() >= 4 {
                let cfg = build_avc_config_tag(sps, pps);
                if self.last_avc_config.as_deref() != Some(cfg.as_slice()) {
                    self.last_avc_config = Some(cfg.clone());
                    out.push(FlvTag::new(TAG_VIDEO, dts_ms, cfg));
                }
            }
        }

        if !avcc_payload.is_empty() {
            let mut body = Vec::with_capacity(5 + avcc_payload.len());
            body.push(if has_idr { 0x17 } else { 0x27 });
            body.push(0x01); // AVC NALU
            push_i24_be(&mut body, cts_ms);
            body.extend_from_slice(&avcc_payload);
            out.push(FlvTag::new(TAG_VIDEO, dts_ms, body));
        }
    }

    fn process_h265(&mut self, annex_b: &[u8], dts_ms: i64, cts_ms: i32, out: &mut Vec<FlvTag>) {
        let nalus = split_annex_b_nalus(annex_b);
        let mut config_updated = false;
        let mut has_irap = false;
        let mut hvcc_payload = Vec::new();

        for nalu in nalus {
            if nalu.len() < 2 {
                continue;
            }
            let nal_type = (nalu[0] >> 1) & 0x3F;
            match nal_type {
                32 => {
                    if self.hevc_vps.as_deref() != Some(nalu) {
                        self.hevc_vps = Some(nalu.to_vec());
                        config_updated = true;
                    }
                }
                33 => {
                    if self.hevc_sps.as_deref() != Some(nalu) {
                        self.hevc_sps = Some(nalu.to_vec());
                        config_updated = true;
                    }
                }
                34 => {
                    if self.hevc_pps.as_deref() != Some(nalu) {
                        self.hevc_pps = Some(nalu.to_vec());
                        config_updated = true;
                    }
                }
                35 | 38 => {
                    // AUD / Filler
                }
                _ => {
                    if (16..=21).contains(&nal_type) {
                        has_irap = true;
                    }
                    hvcc_payload.extend_from_slice(&(nalu.len() as u32).to_be_bytes());
                    hvcc_payload.extend_from_slice(nalu);
                }
            }
        }

        if let (Some(vps), Some(sps), Some(pps)) = (
            self.hevc_vps.as_ref(),
            self.hevc_sps.as_ref(),
            self.hevc_pps.as_ref(),
        ) {
            if config_updated || self.last_hevc_config.is_none() {
                let cfg = build_hevc_enhanced_config_tag(vps, sps, pps);
                if self.last_hevc_config.as_deref() != Some(cfg.as_slice()) {
                    self.last_hevc_config = Some(cfg.clone());
                    out.push(FlvTag::new(TAG_VIDEO, dts_ms, cfg));
                }
            }
        }

        if !hvcc_payload.is_empty() {
            let mut body = Vec::with_capacity(8 + hvcc_payload.len());
            // Enhanced FLV: IsExHeader=1, FrameType=1(key)/2(inter), PacketType=1(CodedFrames)
            body.push(if has_irap { 0x91 } else { 0xA1 });
            body.extend_from_slice(b"hvc1");
            push_i24_be(&mut body, cts_ms);
            body.extend_from_slice(&hvcc_payload);
            out.push(FlvTag::new(TAG_VIDEO, dts_ms, body));
        }
    }

    fn process_aac(&mut self, data: &[u8], base_ms: i64, out: &mut Vec<FlvTag>) {
        let mut pos = 0usize;
        let mut frame_index = 0u64;
        while pos + 7 <= data.len() {
            if data[pos] != 0xFF || (data[pos + 1] & 0xF0) != 0xF0 {
                pos += 1;
                continue;
            }
            let protection_absent = (data[pos + 1] & 0x01) != 0;
            let hdr_len = if protection_absent { 7 } else { 9 };
            let profile = (data[pos + 2] >> 6) & 0x03;
            let sf_idx = (data[pos + 2] >> 2) & 0x0F;
            let ch_cfg = ((data[pos + 2] & 0x01) << 2) | ((data[pos + 3] >> 6) & 0x03);
            let frame_len = (((data[pos + 3] & 0x03) as usize) << 11)
                | ((data[pos + 4] as usize) << 3)
                | ((data[pos + 5] >> 5) as usize);

            if frame_len < hdr_len || pos + frame_len > data.len() {
                break;
            }

            let aot = profile + 1;
            let asc = [(aot << 3) | (sf_idx >> 1), ((sf_idx & 0x01) << 7) | (ch_cfg << 3)];
            let sample_rate = AAC_SAMPLE_RATES
                .get(sf_idx as usize)
                .copied()
                .unwrap_or(48000);
            let ts_ms = base_ms + ((frame_index * 1024 * 1000) / sample_rate) as i64;

            if self.last_aac_config != Some(asc) {
                self.last_aac_config = Some(asc);
                out.push(FlvTag::new(TAG_AUDIO, ts_ms, vec![0xAF, 0x00, asc[0], asc[1]]));
            }

            let payload = &data[pos + hdr_len..pos + frame_len];
            let mut body = Vec::with_capacity(2 + payload.len());
            body.push(0xAF);
            body.push(0x01); // AAC raw
            body.extend_from_slice(payload);
            out.push(FlvTag::new(TAG_AUDIO, ts_ms, body));

            frame_index += 1;
            pos += frame_len;
        }
    }
}

fn psi_section(payload: &[u8], pusi: bool) -> Option<&[u8]> {
    if !pusi || payload.is_empty() {
        return None;
    }
    let pointer = payload[0] as usize;
    let start = 1 + pointer;
    (start < payload.len()).then_some(&payload[start..])
}

fn parse_pes_timestamp(b: &[u8]) -> i64 {
    let p0 = ((b[0] as i64 >> 1) & 0x07) << 30;
    let p1 = (b[1] as i64) << 22;
    let p2 = ((b[2] as i64 >> 1) & 0x7F) << 15;
    let p3 = (b[3] as i64) << 7;
    let p4 = (b[4] as i64 >> 1) & 0x7F;
    p0 | p1 | p2 | p3 | p4
}

fn push_i24_be(buf: &mut Vec<u8>, value: i32) {
    let v = value as u32;
    buf.push(((v >> 16) & 0xFF) as u8);
    buf.push(((v >> 8) & 0xFF) as u8);
    buf.push((v & 0xFF) as u8);
}

fn build_avc_config_tag(sps: &[u8], pps: &[u8]) -> Vec<u8> {
    let mut cfg = Vec::with_capacity(16 + sps.len() + pps.len());
    cfg.extend_from_slice(&[0x17, 0x00, 0x00, 0x00, 0x00]);
    cfg.push(0x01); // configurationVersion
    cfg.push(sps[1]); // AVCProfileIndication
    cfg.push(sps[2]); // profile_compatibility
    cfg.push(sps[3]); // AVCLevelIndication
    cfg.push(0xFF); // lengthSizeMinusOne = 3 (4-byte lengths)
    cfg.push(0xE1); // numOfSequenceParameterSets = 1
    cfg.extend_from_slice(&(sps.len() as u16).to_be_bytes());
    cfg.extend_from_slice(sps);
    cfg.push(0x01); // numOfPictureParameterSets = 1
    cfg.extend_from_slice(&(pps.len() as u16).to_be_bytes());
    cfg.extend_from_slice(pps);
    cfg
}

fn build_hevc_enhanced_config_tag(vps: &[u8], sps: &[u8], pps: &[u8]) -> Vec<u8> {
    let mut cfg = Vec::with_capacity(48 + vps.len() + sps.len() + pps.len());
    // Enhanced FLV: IsExHeader=1, FrameType=1(key), PacketType=0(SequenceStart)
    cfg.push(0x90);
    cfg.extend_from_slice(b"hvc1");
    // Minimal 23-byte HEVCDecoderConfigurationRecord header
    cfg.push(0x01); // configurationVersion
    cfg.extend_from_slice(&[0u8; 12]); // profile/tier/level placeholder
    cfg.extend_from_slice(&[0xF0, 0x00]); // min_spatial_segmentation_idc
    cfg.push(0xFC); // parallelismType
    cfg.push(0xFD); // chromaFormat = 1 (4:2:0)
    cfg.push(0xF8); // bitDepthLumaMinus8 = 0
    cfg.push(0xF8); // bitDepthChromaMinus8 = 0
    cfg.extend_from_slice(&[0x00, 0x00]); // avgFrameRate
    cfg.push(0x0F); // constantFrameRate=0, numTemporalLayers=1, temporalIdNested=1, lengthSizeMinusOne=3
    cfg.push(0x03); // numOfArrays = 3 (VPS, SPS, PPS)

    for (nal_type, data) in [(32u8, vps), (33u8, sps), (34u8, pps)] {
        cfg.push(0x80 | nal_type); // array_completeness=1
        cfg.extend_from_slice(&1u16.to_be_bytes());
        cfg.extend_from_slice(&(data.len() as u16).to_be_bytes());
        cfg.extend_from_slice(data);
    }
    cfg
}

fn split_annex_b_nalus(data: &[u8]) -> Vec<&[u8]> {
    let mut starts = Vec::new();
    let mut i = 0usize;
    while i + 3 <= data.len() {
        if data[i] == 0 && data[i + 1] == 0 {
            if data[i + 2] == 1 {
                starts.push((i, i + 3));
                i += 3;
                continue;
            }
            if i + 4 <= data.len() && data[i + 2] == 0 && data[i + 3] == 1 {
                starts.push((i, i + 4));
                i += 4;
                continue;
            }
        }
        i += 1;
    }
    let mut nalus = Vec::with_capacity(starts.len());
    for idx in 0..starts.len() {
        let content_start = starts[idx].1;
        let content_end = if idx + 1 < starts.len() {
            starts[idx + 1].0
        } else {
            data.len()
        };
        if content_end > content_start {
            nalus.push(&data[content_start..content_end]);
        }
    }
    nalus
}

pub struct HlsPullResult {
    pub bytes_downloaded: u64,
    pub closed_by_server: bool,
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

fn looks_like_m3u8(url: &str, content_type: &str, prefix: &[u8]) -> bool {
    let path_lower = url.split('?').next().unwrap_or(url).to_ascii_lowercase();
    if path_lower.ends_with(".m3u8") || path_lower.ends_with(".m3u") {
        return true;
    }
    let ct_lower = content_type.to_ascii_lowercase();
    if ct_lower.contains("mpegurl") {
        return true;
    }
    let trimmed = prefix
        .iter()
        .copied()
        .skip_while(|b| b.is_ascii_whitespace())
        .take(7)
        .collect::<Vec<_>>();
    trimmed.starts_with(b"#EXTM3U")
}

/// 异步拉取 HLS (`.m3u8`) 或原始 HTTP MPEG-TS 流并实时解复用为 FLV Tag 回调。
pub async fn pull_hls_or_ts<F>(
    client: &reqwest::Client,
    url: &str,
    headers: &[(String, String)],
    stopped: &AtomicBool,
    stall_timeout: Duration,
    mut on_tag: F,
) -> Result<HlsPullResult, HlsError>
where
    F: FnMut(FlvTag, bool) -> Result<bool, HlsError>,
{
    let header_map = build_header_map(headers);
    let resp = client
        .get(url)
        .headers(header_map.clone())
        .send()
        .await
        .map_err(|e| HlsError::Http(e.to_string()))?;

    if !resp.status().is_success() {
        return Err(HlsError::Http(format!("HTTP {}", resp.status())));
    }

    let final_url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get(CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("")
        .to_string();

    let mut stream = resp.bytes_stream();
    let first_chunk = tokio::time::timeout(stall_timeout, stream.next())
        .await
        .map_err(|_| HlsError::Stalled)?;
    let Some(first_res) = first_chunk else {
        return Ok(HlsPullResult {
            bytes_downloaded: 0,
            closed_by_server: true,
        });
    };
    let first_bytes = first_res.map_err(|e| HlsError::Http(e.to_string()))?;

    if looks_like_m3u8(&final_url, &content_type, &first_bytes) {
        let mut playlist_bytes = first_bytes.to_vec();
        while let Some(chunk_res) = tokio::time::timeout(stall_timeout, stream.next())
            .await
            .map_err(|_| HlsError::Stalled)?
        {
            let chunk = chunk_res.map_err(|e| HlsError::Http(e.to_string()))?;
            playlist_bytes.extend_from_slice(&chunk);
            if playlist_bytes.len() > 2 * 1024 * 1024 {
                return Err(HlsError::InvalidPlaylist("playlist too large".to_string()));
            }
        }
        let initial_text = String::from_utf8_lossy(&playlist_bytes).into_owned();
        drop(stream);
        return pull_m3u8_loop(
            client,
            final_url,
            initial_text,
            header_map,
            stopped,
            stall_timeout,
            &mut on_tag,
        )
        .await;
    }

    // Raw HTTP MPEG-TS stream
    let mut demuxer = TsToFlvDemuxer::new();
    let mut bytes_downloaded = first_bytes.len() as u64;
    for tag in demuxer.push_bytes(&first_bytes) {
        if !on_tag(tag, demuxer.has_video())? {
            return Ok(HlsPullResult {
                bytes_downloaded,
                closed_by_server: false,
            });
        }
    }

    while !stopped.load(Ordering::Relaxed) {
        let next = tokio::time::timeout(stall_timeout, stream.next())
            .await
            .map_err(|_| HlsError::Stalled)?;
        let Some(chunk_res) = next else {
            for tag in demuxer.flush() {
                if !on_tag(tag, demuxer.has_video())? {
                    break;
                }
            }
            return Ok(HlsPullResult {
                bytes_downloaded,
                closed_by_server: true,
            });
        };
        let chunk = chunk_res.map_err(|e| HlsError::Http(e.to_string()))?;
        bytes_downloaded += chunk.len() as u64;
        for tag in demuxer.push_bytes(&chunk) {
            if !on_tag(tag, demuxer.has_video())? {
                return Ok(HlsPullResult {
                    bytes_downloaded,
                    closed_by_server: false,
                });
            }
        }
    }

    Ok(HlsPullResult {
        bytes_downloaded,
        closed_by_server: false,
    })
}

async fn pull_m3u8_loop<F>(
    client: &reqwest::Client,
    mut media_url: String,
    initial_text: String,
    header_map: HeaderMap,
    stopped: &AtomicBool,
    stall_timeout: Duration,
    on_tag: &mut F,
) -> Result<HlsPullResult, HlsError>
where
    F: FnMut(FlvTag, bool) -> Result<bool, HlsError>,
{
    let mut demuxer = TsToFlvDemuxer::new();
    let mut seen_order: VecDeque<String> = VecDeque::new();
    let mut seen_set: HashSet<String> = HashSet::new();
    let mut bytes_downloaded = 0u64;
    let mut last_new_segment = Instant::now();
    let mut current_text = Some(initial_text);

    // 若初始清单是 Master Playlist，自动切到最高码率子清单
    if let Some(text) = current_text.take() {
        let parsed = parse_m3u8(&text, &media_url)?;
        match parsed {
            HlsPlaylist::Master { variants } => {
                let best = variants
                    .iter()
                    .max_by_key(|v| v.bandwidth)
                    .ok_or_else(|| HlsError::InvalidPlaylist("empty master playlist".to_string()))?;
                media_url = best.url.clone();
            }
            HlsPlaylist::Media(_) => {
                current_text = Some(text);
            }
        }
    }

    while !stopped.load(Ordering::Relaxed) {
        let text = match current_text.take() {
            Some(t) => t,
            None => {
                let resp = client
                    .get(&media_url)
                    .headers(header_map.clone())
                    .send()
                    .await
                    .map_err(|e| HlsError::Http(e.to_string()))?;
                if !resp.status().is_success() {
                    return Err(HlsError::Http(format!("playlist HTTP {}", resp.status())));
                }
                resp.text()
                    .await
                    .map_err(|e| HlsError::Http(e.to_string()))?
            }
        };

        let playlist = match parse_m3u8(&text, &media_url)? {
            HlsPlaylist::Media(m) => m,
            HlsPlaylist::Master { variants } => {
                let best = variants
                    .iter()
                    .max_by_key(|v| v.bandwidth)
                    .ok_or_else(|| HlsError::InvalidPlaylist("empty master playlist".to_string()))?;
                media_url = best.url.clone();
                continue;
            }
        };

        let mut downloaded_any = false;
        for seg in &playlist.segments {
            if stopped.load(Ordering::Relaxed) {
                return Ok(HlsPullResult {
                    bytes_downloaded,
                    closed_by_server: false,
                });
            }
            let key = format!("{}:{}", seg.sequence, seg.url);
            if seen_set.contains(&key) {
                continue;
            }
            if seen_order.len() >= MAX_SEEN_SEGMENTS {
                if let Some(old) = seen_order.pop_front() {
                    seen_set.remove(&old);
                }
            }
            seen_order.push_back(key.clone());
            seen_set.insert(key);
            downloaded_any = true;
            last_new_segment = Instant::now();

            if seg.discontinuity {
                for tag in demuxer.flush() {
                    if !on_tag(tag, demuxer.has_video())? {
                        return Ok(HlsPullResult {
                            bytes_downloaded,
                            closed_by_server: false,
                        });
                    }
                }
                demuxer.reset();
            }

            let seg_resp = client
                .get(&seg.url)
                .headers(header_map.clone())
                .send()
                .await
                .map_err(|e| HlsError::Http(e.to_string()))?;
            if !seg_resp.status().is_success() {
                return Err(HlsError::Http(format!("segment HTTP {}", seg_resp.status())));
            }

            let mut seg_stream = seg_resp.bytes_stream();
            while !stopped.load(Ordering::Relaxed) {
                let next = tokio::time::timeout(stall_timeout, seg_stream.next())
                    .await
                    .map_err(|_| HlsError::Stalled)?;
                let Some(chunk_res) = next else {
                    break;
                };
                let chunk = chunk_res.map_err(|e| HlsError::Http(e.to_string()))?;
                bytes_downloaded += chunk.len() as u64;
                for tag in demuxer.push_bytes(&chunk) {
                    if !on_tag(tag, demuxer.has_video())? {
                        return Ok(HlsPullResult {
                            bytes_downloaded,
                            closed_by_server: false,
                        });
                    }
                }
            }
        }

        if playlist.end_list {
            for tag in demuxer.flush() {
                if !on_tag(tag, demuxer.has_video())? {
                    break;
                }
            }
            return Ok(HlsPullResult {
                bytes_downloaded,
                closed_by_server: true,
            });
        }

        if !downloaded_any && last_new_segment.elapsed() >= stall_timeout {
            return Err(HlsError::Stalled);
        }

        let wait_ms = ((playlist.target_duration_secs.0 * 500.0) as u64).clamp(200, 2000);
        tokio::time::sleep(Duration::from_millis(wait_ms)).await;
    }

    Ok(HlsPullResult {
        bytes_downloaded,
        closed_by_server: false,
    })
}

/// 生成供单元测试使用的最小 188 字节 MPEG-TS 字节流（PAT + PMT + H.264 + AAC ADTS）。
#[doc(hidden)]
pub fn build_synthetic_ts_segment(
    base_pts_ms: i64,
    include_idr: bool,
    sps: &[u8],
    pps: &[u8],
    idr_payload: &[u8],
    p_payload: &[u8],
) -> Vec<u8> {
    fn pack_ts(pid: u16, pusi: bool, cc: &mut u8, payload: &[u8]) -> Vec<u8> {
        let mut out = Vec::new();
        let mut offset = 0usize;
        let mut first = true;
        while offset < payload.len() || first {
            let mut pkt = [0xFFu8; TS_PACKET_LEN];
            pkt[0] = TS_SYNC_BYTE;
            pkt[1] = if first && pusi { 0x40 } else { 0x00 } | ((pid >> 8) as u8 & 0x1F);
            pkt[2] = (pid & 0xFF) as u8;
            let remain = payload.len().saturating_sub(offset);
            if remain >= 184 {
                pkt[3] = 0x10 | (*cc & 0x0F);
                pkt[4..188].copy_from_slice(&payload[offset..offset + 184]);
                offset += 184;
            } else {
                let stuff_len = 184 - remain;
                if stuff_len == 1 {
                    pkt[3] = 0x30 | (*cc & 0x0F);
                    pkt[4] = 0;
                    pkt[5..5 + remain].copy_from_slice(&payload[offset..]);
                } else {
                    pkt[3] = 0x30 | (*cc & 0x0F);
                    pkt[4] = (stuff_len - 1) as u8;
                    pkt[5] = 0x00;
                    let start = 4 + stuff_len;
                    pkt[start..start + remain].copy_from_slice(&payload[offset..]);
                }
                offset = payload.len();
            }
            *cc = (*cc + 1) & 0x0F;
            out.extend_from_slice(&pkt);
            first = false;
        }
        out
    }

    fn encode_pts(marker: u8, pts_90k: u64) -> [u8; 5] {
        [
            (marker << 4) | (((pts_90k >> 30) as u8 & 0x07) << 1) | 1,
            ((pts_90k >> 22) & 0xFF) as u8,
            (((pts_90k >> 15) as u8 & 0x7F) << 1) | 1,
            ((pts_90k >> 7) & 0xFF) as u8,
            (((pts_90k as u8) & 0x7F) << 1) | 1,
        ]
    }

    fn wrap_pes(stream_id: u8, pts_90k: u64, es: &[u8]) -> Vec<u8> {
        let mut pes = Vec::with_capacity(14 + es.len());
        pes.extend_from_slice(&[0x00, 0x00, 0x01, stream_id]);
        pes.extend_from_slice(&0u16.to_be_bytes()); // unspecified length for video/test
        pes.extend_from_slice(&[0x80, 0x80, 0x05]); // PTS only
        pes.extend_from_slice(&encode_pts(0x02, pts_90k));
        pes.extend_from_slice(es);
        pes
    }

    fn build_adts_frame(raw_aac: &[u8]) -> Vec<u8> {
        let frame_len = 7 + raw_aac.len();
        // profile=1 (AAC-LC), sf_idx=3 (48kHz), ch=2 (stereo)
        let mut adts = Vec::with_capacity(frame_len);
        adts.push(0xFF);
        adts.push(0xF1);
        adts.push((1 << 6) | (3 << 2) | 0);
        adts.push((2 << 6) | (((frame_len >> 11) & 0x03) as u8));
        adts.push(((frame_len >> 3) & 0xFF) as u8);
        adts.push((((frame_len & 0x07) as u8) << 5) | 0x1F);
        adts.push(0xFC);
        adts.extend_from_slice(raw_aac);
        adts
    }

    let mut ts = Vec::new();
    let mut pat_cc = 0u8;
    let mut pmt_cc = 0u8;
    let mut vid_cc = 0u8;
    let mut aud_cc = 0u8;

    // PAT pointing program 1 -> PMT PID 0x1000
    let pat = [
        0x00, // pointer field
        0x00, 0xB0, 0x0D, // table_id=0, section_length=13
        0x00, 0x01, 0xC1, 0x00, 0x00,
        0x00, 0x01, 0xF0, 0x00, // program 1 -> PID 0x1000
        0x00, 0x00, 0x00, 0x00, // dummy CRC
    ];
    ts.extend_from_slice(&pack_ts(0x0000, true, &mut pat_cc, &pat));

    // PMT declaring H.264 on 0x0100 and AAC on 0x0101
    let pmt = [
        0x00, // pointer field
        0x02, 0xB0, 0x17, // table_id=2, section_length=23
        0x00, 0x01, 0xC1, 0x00, 0x00,
        0xE1, 0x00, // PCR PID 0x0100
        0xF0, 0x00, // program_info_length = 0
        0x1B, 0xE1, 0x00, 0xF0, 0x00, // H.264 PID 0x0100
        0x0F, 0xE1, 0x01, 0xF0, 0x00, // AAC PID 0x0101
        0x00, 0x00, 0x00, 0x00, // dummy CRC
    ];
    ts.extend_from_slice(&pack_ts(0x1000, true, &mut pmt_cc, &pmt));

    if include_idr {
        let mut es = Vec::new();
        es.extend_from_slice(&[0, 0, 0, 1]);
        es.extend_from_slice(sps);
        es.extend_from_slice(&[0, 0, 0, 1]);
        es.extend_from_slice(pps);
        es.extend_from_slice(&[0, 0, 0, 1]);
        es.extend_from_slice(idr_payload);
        let pes = wrap_pes(0xE0, (base_pts_ms as u64) * 90, &es);
        ts.extend_from_slice(&pack_ts(0x0100, true, &mut vid_cc, &pes));
    }

    let adts = build_adts_frame(&[0x21, 0x10, 0x04, 0x60, 0x8C, 0x1C]);
    let apes = wrap_pes(0xC0, ((base_pts_ms + 20) as u64) * 90, &adts);
    ts.extend_from_slice(&pack_ts(0x0101, true, &mut aud_cc, &apes));

    let mut es2 = Vec::new();
    es2.extend_from_slice(&[0, 0, 0, 1]);
    es2.extend_from_slice(p_payload);
    let vpes2 = wrap_pes(0xE0, ((base_pts_ms + 40) as u64) * 90, &es2);
    ts.extend_from_slice(&pack_ts(0x0100, true, &mut vid_cc, &vpes2));

    ts
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_master_and_media_m3u8_playlists() {
        let master = "\
#EXTM3U
#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
low/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=3200000,RESOLUTION=1920x1080
high/index.m3u8
";
        let parsed = parse_m3u8(master, "https://example.com/live/master.m3u8").unwrap();
        let best = parsed.best_variant().unwrap();
        assert_eq!(best.bandwidth, 3_200_000);
        assert_eq!(best.url, "https://example.com/live/high/index.m3u8");

        let media = "\
#EXTM3U
#EXT-X-TARGETDURATION:4
#EXT-X-MEDIA-SEQUENCE:10
#EXTINF:4.0,
seg10.ts
#EXT-X-DISCONTINUITY
#EXTINF:3.5,
seg11.ts
#EXT-X-ENDLIST
";
        let HlsPlaylist::Media(m) =
            parse_m3u8(media, "https://example.com/live/high/index.m3u8").unwrap()
        else {
            panic!("expected media playlist");
        };
        assert!(m.end_list);
        assert_eq!(m.segments.len(), 2);
        assert_eq!(m.segments[0].sequence, 10);
        assert_eq!(
            m.segments[0].url,
            "https://example.com/live/high/seg10.ts"
        );
        assert!(!m.segments[0].discontinuity);
        assert_eq!(m.segments[1].sequence, 11);
        assert!(m.segments[1].discontinuity);
    }

    #[test]
    fn parse_m3u8_rejects_encrypted_and_fmp4_playlists() {
        let enc = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\n#EXTINF:2,\n0.ts\n";
        assert!(matches!(
            parse_m3u8(enc, "https://example.com/a.m3u8"),
            Err(HlsError::Unsupported(_))
        ));

        let fmp4 = "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:2,\n0.m4s\n";
        assert!(matches!(
            parse_m3u8(fmp4, "https://example.com/a.m3u8"),
            Err(HlsError::Unsupported(_))
        ));
    }

    #[test]
    fn ts_demuxer_converts_h264_and_aac_to_valid_flv_tags() {
        let sps = [0x67, 0x64, 0x00, 0x1F, 0xAC, 0xD9];
        let pps = [0x68, 0xEB, 0xEF, 0x20];
        let idr = [0x65, 0x88, 0x84, 0x00, 0x11, 0x22];
        let pframe = [0x41, 0x9A, 0x22, 0x33];

        let ts = build_synthetic_ts_segment(1000, true, &sps, &pps, &idr, &pframe);
        let mut demuxer = TsToFlvDemuxer::new();
        let mut tags = demuxer.push_bytes(&ts[..100]);
        tags.extend(demuxer.push_bytes(&ts[100..]));
        tags.extend(demuxer.flush());

        assert!(demuxer.has_video());
        assert!(tags.iter().any(|t| t.is_video_config()));
        assert!(tags.iter().any(|t| t.is_keyframe() && t.timestamp == 1000));
        assert!(tags.iter().any(|t| t.is_audio_config()));
        assert!(tags
            .iter()
            .any(|t| t.is_audio() && !t.is_audio_config() && t.timestamp == 1020));
        assert!(tags
            .iter()
            .any(|t| t.is_video_media_frame() && !t.is_keyframe() && t.timestamp == 1040));

        // Verify AVCC 4-byte length prefix on IDR frame
        let idr_tag = tags.iter().find(|t| t.is_keyframe()).unwrap();
        let nalu_len = u32::from_be_bytes(idr_tag.data[5..9].try_into().unwrap()) as usize;
        assert_eq!(nalu_len, idr.len());
        assert_eq!(&idr_tag.data[9..9 + idr.len()], &idr);
    }
}
