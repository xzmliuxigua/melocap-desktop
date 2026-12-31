//! FLV 与 Enhanced FLV 解析、校验、元数据清洗及本地文件探测（对齐 Kotlin `Flv.kt`）。

use bytes::Bytes;
use std::fs::File;
use std::io::{self, BufReader, Read, Seek, SeekFrom, Write};
use std::path::Path;
use thiserror::Error;
use tokio::io::{AsyncRead, AsyncReadExt};

pub const TAG_AUDIO: u8 = 8;
pub const TAG_VIDEO: u8 = 9;
pub const TAG_SCRIPT: u8 = 18;

pub const MAX_TAG_BYTES: usize = 16 * 1024 * 1024;
pub const FLV_HEADER_LEN: usize = 13; // 9B header + 4B PreviousTagSize0

pub const FILE_HEADER: [u8; 9] = [0x46, 0x4C, 0x56, 0x01, 0x05, 0x00, 0x00, 0x00, 0x09];

#[derive(Debug, Error)]
pub enum FlvError {
    #[error("stream too short to read FLV header")]
    HeaderTooShort,
    #[error("not an FLV stream (first bytes: {0})")]
    InvalidMagic(String),
    #[error("invalid tag size {0}, stream corrupted")]
    InvalidTagSize(usize),
    #[error("truncated FLV tag")]
    Truncated,
    #[error("io error: {0}")]
    Io(#[from] io::Error),
}

/// 一条 FLV tag。`data` 是 tag body，不含 11 字节 tag header 与尾部 4 字节 PreviousTagSize。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FlvTag {
    pub tag_type: u8,
    pub timestamp: i64,
    pub data: Bytes,
}

impl FlvTag {
    pub fn new(tag_type: u8, timestamp: i64, data: impl Into<Bytes>) -> Self {
        Self {
            tag_type,
            timestamp,
            data: data.into(),
        }
    }

    pub fn is_audio(&self) -> bool {
        self.tag_type == TAG_AUDIO
    }

    pub fn is_video(&self) -> bool {
        self.tag_type == TAG_VIDEO
    }

    pub fn is_script(&self) -> bool {
        self.tag_type == TAG_SCRIPT
    }

    /// 视频关键帧：支持标准 FLV（排除 AVC/HEVC SequenceStart 与 EndOfSequence）与 Enhanced FLV。
    pub fn is_keyframe(&self) -> bool {
        if !self.is_video() || self.data.is_empty() {
            return false;
        }
        let b0 = self.data[0];
        if (b0 & 0x80) != 0 {
            let frame_type = (b0 >> 4) & 0x07;
            let packet_type = b0 & 0x0F;
            frame_type == 1 && (packet_type == 1 || packet_type == 3)
        } else {
            let frame_type = (b0 >> 4) & 0x0F;
            if frame_type != 1 {
                return false;
            }
            let codec_id = b0 & 0x0F;
            if codec_id == 7 || codec_id == 12 {
                self.data.len() >= 2 && self.data[1] == 1
            } else {
                true
            }
        }
    }

    /// 视频序列头：支持标准 FLV AVCPacketType == 0 与 Enhanced FLV SequenceStart。
    pub fn is_video_config(&self) -> bool {
        if !self.is_video() || self.data.is_empty() {
            return false;
        }
        let b0 = self.data[0];
        if (b0 & 0x80) != 0 {
            let frame_type = (b0 >> 4) & 0x07;
            frame_type != 5 && (b0 & 0x0F) == 0 && self.data.len() >= 5
        } else {
            let frame_type = (b0 >> 4) & 0x0F;
            let codec_id = b0 & 0x0F;
            frame_type != 5 && (codec_id == 7 || codec_id == 12) && self.data.len() >= 2 && self.data[1] == 0
        }
    }

    /// 视频序列结束标记：标准 FLV AVCPacketType == 2 或 Enhanced FLV PacketType == 2。
    pub fn is_video_sequence_end(&self) -> bool {
        if !self.is_video() || self.data.is_empty() {
            return false;
        }
        let b0 = self.data[0];
        if (b0 & 0x80) != 0 {
            let frame_type = (b0 >> 4) & 0x07;
            frame_type != 5 && (b0 & 0x0F) == 2
        } else {
            let frame_type = (b0 >> 4) & 0x0F;
            let codec_id = b0 & 0x0F;
            frame_type != 5 && (codec_id == 7 || codec_id == 12) && self.data.len() >= 2 && self.data[1] == 2
        }
    }

    /// 视频信息/命令帧（FrameType == 5），不应把纯音频流判定为有视频流。
    pub fn is_video_command_frame(&self) -> bool {
        if !self.is_video() || self.data.is_empty() {
            return false;
        }
        let b0 = self.data[0];
        if (b0 & 0x80) != 0 {
            ((b0 >> 4) & 0x07) == 5
        } else {
            ((b0 >> 4) & 0x0F) == 5
        }
    }

    /// 真实视频媒体帧（排除序列头、序列结束标记与命令帧）。
    pub fn is_video_media_frame(&self) -> bool {
        self.is_video()
            && !self.is_video_config()
            && !self.is_video_sequence_end()
            && !self.is_video_command_frame()
            && !self.data.is_empty()
    }

    /// AAC / Enhanced Audio 序列头：含音频解码配置。
    pub fn is_audio_config(&self) -> bool {
        if !self.is_audio() || self.data.is_empty() {
            return false;
        }
        let b0 = self.data[0];
        let format = (b0 >> 4) & 0x0F;
        match format {
            10 => self.data.len() >= 2 && self.data[1] == 0,
            9 => (b0 & 0x0F) == 0 && self.data.len() >= 5,
            _ => false,
        }
    }

    pub fn can_start_segment(&self, stream_has_video: bool) -> bool {
        if self.is_video() {
            self.is_keyframe()
        } else if self.is_audio() {
            !stream_has_video
        } else {
            false
        }
    }
}

pub fn write_file_header<W: Write>(out: &mut W) -> io::Result<()> {
    out.write_all(&FILE_HEADER)?;
    out.write_all(&0u32.to_be_bytes())
}

pub fn write_tag<W: Write>(out: &mut W, tag: &FlvTag, timestamp: i64) -> io::Result<()> {
    let size = tag.data.len();
    let ts = (timestamp.max(0)) as u64;
    let header: [u8; 11] = [
        tag.tag_type,
        ((size >> 16) & 0xFF) as u8,
        ((size >> 8) & 0xFF) as u8,
        (size & 0xFF) as u8,
        ((ts >> 16) & 0xFF) as u8,
        ((ts >> 8) & 0xFF) as u8,
        (ts & 0xFF) as u8,
        ((ts >> 24) & 0xFF) as u8,
        0,
        0,
        0,
    ];
    out.write_all(&header)?;
    out.write_all(&tag.data)?;
    let prev_tag_size = (11 + size) as u32;
    out.write_all(&prev_tag_size.to_be_bytes())
}

/// 清除上游 `onMetaData` 脚本头里的 `duration` 与 `filesize`，避免误导 concat 拼接。
pub fn sanitize_script_tag(tag: &FlvTag) -> FlvTag {
    if !tag.is_script() || tag.data.len() < 16 {
        return tag.clone();
    }
    let raw = tag.data.as_ref();
    // AMF0 String marker 0x02 + uint16 length 10 + "onMetaData"
    if raw[0] != 0x02 {
        return tag.clone();
    }
    let header_len = read_u16_be(raw, 1);
    if header_len != 10 || 3 + header_len >= raw.len() {
        return tag.clone();
    }
    if &raw[3..3 + header_len] != b"onMetaData" {
        return tag.clone();
    }

    let mut pos = 3 + header_len;
    let container_marker = raw[pos];
    pos = match container_marker {
        0x08 => pos + 5, // ECMA Array: marker(1) + approximateCount(4)
        0x03 => pos + 1, // Object: marker(1)
        _ => return tag.clone(),
    };
    if pos > raw.len() {
        return tag.clone();
    }

    let mut copy: Option<Vec<u8>> = None;
    while pos + 2 <= raw.len() {
        let name_len = read_u16_be(raw, pos);
        if name_len == 0 {
            // AMF0 Object End Marker: 0x00 0x00 0x09
            break;
        }
        pos += 2;
        if pos + name_len >= raw.len() {
            break;
        }
        let name = &raw[pos..pos + name_len];
        pos += name_len;
        let value_type = raw[pos];
        pos += 1;
        if value_type == 0x00 {
            if pos + 8 > raw.len() {
                break;
            }
            if name == b"duration" || name == b"filesize" {
                let target = copy.get_or_insert_with(|| raw.to_vec());
                target[pos..pos + 8].fill(0);
            }
            pos += 8;
        } else {
            let Some(next) = skip_amf0_value(raw, value_type, pos, 0) else {
                break;
            };
            if next > raw.len() {
                break;
            }
            pos = next;
        }
    }

    match copy {
        Some(modified) => FlvTag::new(tag.tag_type, tag.timestamp, modified),
        None => tag.clone(),
    }
}

#[inline]
fn read_u16_be(bytes: &[u8], offset: usize) -> usize {
    ((bytes[offset] as usize) << 8) | (bytes[offset + 1] as usize)
}

#[inline]
fn read_u32_be(bytes: &[u8], offset: usize) -> u64 {
    ((bytes[offset] as u64) << 24)
        | ((bytes[offset + 1] as u64) << 16)
        | ((bytes[offset + 2] as u64) << 8)
        | (bytes[offset + 3] as u64)
}

#[inline]
fn parse_tag_header(header: &[u8; 11]) -> Result<(u8, usize, i64), FlvError> {
    let tag_type = header[0];
    let data_size = ((header[1] as usize) << 16) | ((header[2] as usize) << 8) | (header[3] as usize);
    if data_size == 0 || data_size > MAX_TAG_BYTES {
        return Err(FlvError::InvalidTagSize(data_size));
    }
    let timestamp = ((header[7] as i64) << 24)
        | ((header[4] as i64) << 16)
        | ((header[5] as i64) << 8)
        | (header[6] as i64);
    Ok((tag_type, data_size, timestamp))
}

fn skip_amf0_value(bytes: &[u8], value_type: u8, start: usize, depth: usize) -> Option<usize> {
    if depth > 8 || start > bytes.len() {
        return None;
    }
    match value_type {
        0x00 => (start + 8 <= bytes.len()).then_some(start + 8), // Number
        0x01 => (start + 1 <= bytes.len()).then_some(start + 1), // Boolean
        0x02 => {
            if start + 2 > bytes.len() {
                return None;
            }
            let len = read_u16_be(bytes, start);
            let end = start + 2 + len;
            (end <= bytes.len()).then_some(end)
        }
        0x03 => skip_amf0_pairs(bytes, start, depth + 1), // Object
        0x05 | 0x06 | 0x0D => Some(start),                // Null, Undefined, Unsupported
        0x07 => (start + 2 <= bytes.len()).then_some(start + 2), // Reference
        0x08 => {
            if start + 4 > bytes.len() {
                return None;
            }
            skip_amf0_pairs(bytes, start + 4, depth + 1)
        }
        0x0A => {
            if start + 4 > bytes.len() {
                return None;
            }
            let count = read_u32_be(bytes, start);
            if count > 100_000 {
                return None;
            }
            let mut pos = start + 4;
            for _ in 0..count {
                if pos >= bytes.len() {
                    return None;
                }
                let elem_type = bytes[pos];
                pos += 1;
                pos = skip_amf0_value(bytes, elem_type, pos, depth + 1)?;
            }
            Some(pos)
        }
        0x0B => (start + 10 <= bytes.len()).then_some(start + 10), // Date
        0x0C => {
            if start + 4 > bytes.len() {
                return None;
            }
            let len = read_u32_be(bytes, start);
            let rem = (bytes.len() - (start + 4)) as u64;
            (len <= rem).then_some(start + 4 + len as usize)
        }
        _ => None,
    }
}

fn skip_amf0_pairs(bytes: &[u8], start: usize, depth: usize) -> Option<usize> {
    let mut pos = start;
    while pos + 2 <= bytes.len() {
        let name_len = read_u16_be(bytes, pos);
        if name_len == 0 {
            return (pos + 3 <= bytes.len() && bytes[pos + 2] == 0x09).then_some(pos + 3);
        }
        pos += 2 + name_len;
        if pos >= bytes.len() {
            return None;
        }
        let v_type = bytes[pos];
        pos += 1;
        pos = skip_amf0_value(bytes, v_type, pos, depth)?;
    }
    None
}

fn format_hex_prefix(bytes: &[u8]) -> String {
    bytes
        .iter()
        .take(4)
        .map(|b| format!("{b:02X}"))
        .collect::<Vec<_>>()
        .join(" ")
}

/// 同步 FLV 读取器。
pub struct FlvReader<R: Read> {
    reader: R,
    pub header_has_video: bool,
}

impl<R: Read> FlvReader<R> {
    pub fn new(reader: R) -> Self {
        Self {
            reader,
            header_has_video: false,
        }
    }

    pub fn read_file_header(&mut self) -> Result<bool, FlvError> {
        let mut header = [0u8; FLV_HEADER_LEN];
        read_exact_or_err(&mut self.reader, &mut header, FlvError::HeaderTooShort)?;
        if &header[0..3] != b"FLV" {
            return Err(FlvError::InvalidMagic(format_hex_prefix(&header)));
        }
        self.header_has_video = (header[4] & 0x01) != 0;
        Ok(self.header_has_video)
    }

    pub fn read_tag(&mut self) -> Result<Option<FlvTag>, FlvError> {
        let mut header = [0u8; 11];
        if !read_header_or_eof(&mut self.reader, &mut header)? {
            return Ok(None);
        }
        let (tag_type, data_size, timestamp) = parse_tag_header(&header)?;
        let mut data = vec![0u8; data_size];
        read_exact_or_err(&mut self.reader, &mut data, FlvError::Truncated)?;
        let mut prev_size = [0u8; 4];
        read_exact_or_err(&mut self.reader, &mut prev_size, FlvError::Truncated)?;
        Ok(Some(FlvTag::new(tag_type, timestamp, data)))
    }
}

fn read_exact_or_err<R: Read>(reader: &mut R, buf: &mut [u8], eof_err: FlvError) -> Result<(), FlvError> {
    let mut offset = 0;
    while offset < buf.len() {
        match reader.read(&mut buf[offset..]) {
            Ok(0) => return Err(eof_err),
            Ok(n) => offset += n,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(FlvError::Io(e)),
        }
    }
    Ok(())
}

fn read_header_or_eof<R: Read>(reader: &mut R, header: &mut [u8; 11]) -> Result<bool, FlvError> {
    let mut offset = 0;
    while offset < header.len() {
        match reader.read(&mut header[offset..]) {
            Ok(0) => {
                if offset == 0 {
                    return Ok(false);
                }
                return Err(FlvError::Truncated);
            }
            Ok(n) => offset += n,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(FlvError::Io(e)),
        }
    }
    Ok(true)
}

/// 异步 FLV 读取器（用于 HTTP 流式拉流）。
pub struct AsyncFlvReader<R: AsyncRead + Unpin> {
    reader: R,
    pub header_has_video: bool,
}

impl<R: AsyncRead + Unpin> AsyncFlvReader<R> {
    pub fn new(reader: R) -> Self {
        Self {
            reader,
            header_has_video: false,
        }
    }

    pub async fn read_file_header(&mut self) -> Result<bool, FlvError> {
        let mut header = [0u8; FLV_HEADER_LEN];
        let mut offset = 0;
        while offset < header.len() {
            let n = self.reader.read(&mut header[offset..]).await?;
            if n == 0 {
                return Err(FlvError::HeaderTooShort);
            }
            offset += n;
        }
        if &header[0..3] != b"FLV" {
            return Err(FlvError::InvalidMagic(format_hex_prefix(&header)));
        }
        self.header_has_video = (header[4] & 0x01) != 0;
        Ok(self.header_has_video)
    }

    pub async fn read_tag(&mut self) -> Result<Option<FlvTag>, FlvError> {
        let mut header = [0u8; 11];
        let mut offset = 0;
        while offset < header.len() {
            let n = self.reader.read(&mut header[offset..]).await?;
            if n == 0 {
                if offset == 0 {
                    return Ok(None);
                }
                return Err(FlvError::Truncated);
            }
            offset += n;
        }
        let (tag_type, data_size, timestamp) = parse_tag_header(&header)?;
        let mut data = vec![0u8; data_size];
        self.reader.read_exact(&mut data).await.map_err(|e| {
            if e.kind() == io::ErrorKind::UnexpectedEof {
                FlvError::Truncated
            } else {
                FlvError::Io(e)
            }
        })?;
        let mut prev_size = [0u8; 4];
        self.reader.read_exact(&mut prev_size).await.map_err(|e| {
            if e.kind() == io::ErrorKind::UnexpectedEof {
                FlvError::Truncated
            } else {
                FlvError::Io(e)
            }
        })?;
        Ok(Some(FlvTag::new(tag_type, timestamp, data)))
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FlvFileInspection {
    pub has_video: bool,
    pub has_audio: bool,
    pub distinct_video_configs: Vec<Vec<u8>>,
    pub distinct_audio_configs: Vec<Vec<u8>>,
    pub duration_millis: i64,
    pub stream_order: String,
}

impl FlvFileInspection {
    pub fn has_internal_config_change(&self) -> bool {
        self.distinct_video_configs.len() > 1 || self.distinct_audio_configs.len() > 1
    }
}

fn read_exact_bool<R: Read>(input: &mut R, buf: &mut [u8]) -> bool {
    let mut read = 0;
    while read < buf.len() {
        match input.read(&mut buf[read..]) {
            Ok(0) => return false,
            Ok(n) => read += n,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(_) => return false,
        }
    }
    true
}

fn skip_exact_bool<R: Read>(input: &mut R, mut total: u64) -> bool {
    let mut scratch = [0u8; 4096];
    while total > 0 {
        let want = (total.min(scratch.len() as u64)) as usize;
        match input.read(&mut scratch[..want]) {
            Ok(0) => return false,
            Ok(n) => total -= n as u64,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(_) => return false,
        }
    }
    true
}

/// 快速扫描本地 FLV 文件结构：提取去重后的视频/音频 Sequence Header 与精确媒体帧时长差值。
pub fn inspect_flv_file(path: &Path) -> Option<FlvFileInspection> {
    let meta = std::fs::metadata(path).ok()?;
    if !meta.is_file() || meta.len() < FLV_HEADER_LEN as u64 {
        return None;
    }
    let file = File::open(path).ok()?;
    let mut input = BufReader::with_capacity(64 * 1024, file);
    let mut header = [0u8; FLV_HEADER_LEN];
    if !read_exact_bool(&mut input, &mut header) {
        return None;
    }
    if &header[0..3] != b"FLV" {
        return None;
    }

    let mut video_configs: Vec<Vec<u8>> = Vec::new();
    let mut audio_configs: Vec<Vec<u8>> = Vec::new();
    let mut stream_order = String::with_capacity(2);
    let mut has_video = false;
    let mut has_audio = false;
    let mut first_media_ts: Option<i64> = None;
    let mut last_media_ts: Option<i64> = None;

    let mut tag_header = [0u8; 11];
    let mut probe_prefix = [0u8; 5];

    while read_exact_bool(&mut input, &mut tag_header) {
        let Ok((tag_type, data_size, ts)) = parse_tag_header(&tag_header) else {
            break;
        };
        if tag_type == TAG_VIDEO || tag_type == TAG_AUDIO {
            let prefix_len = data_size.min(probe_prefix.len());
            if !read_exact_bool(&mut input, &mut probe_prefix[..prefix_len]) {
                break;
            }
            let remaining_body = data_size - prefix_len;
            let probe = FlvTag::new(tag_type, ts, Bytes::copy_from_slice(&probe_prefix[..prefix_len]));
            if tag_type == TAG_VIDEO {
                if probe.is_video_command_frame() {
                    if !skip_exact_bool(&mut input, remaining_body as u64 + 4) {
                        break;
                    }
                    continue;
                }
                if !has_video {
                    stream_order.push('V');
                }
                has_video = true;
                if probe.is_video_config() {
                    let mut cfg = vec![0u8; data_size];
                    cfg[..prefix_len].copy_from_slice(&probe_prefix[..prefix_len]);
                    if remaining_body > 0 && !read_exact_bool(&mut input, &mut cfg[prefix_len..]) {
                        break;
                    }
                    if !video_configs.iter().any(|c| c == &cfg) {
                        video_configs.push(cfg);
                    }
                    if !skip_exact_bool(&mut input, 4) {
                        break;
                    }
                    continue;
                } else if !probe.is_video_sequence_end() {
                    first_media_ts = Some(first_media_ts.map_or(ts, |f| f.min(ts)));
                    last_media_ts = Some(last_media_ts.map_or(ts, |l| l.max(ts)));
                }
            } else {
                if !has_audio {
                    stream_order.push('A');
                }
                has_audio = true;
                if probe.is_audio_config() {
                    let mut cfg = vec![0u8; data_size];
                    cfg[..prefix_len].copy_from_slice(&probe_prefix[..prefix_len]);
                    if remaining_body > 0 && !read_exact_bool(&mut input, &mut cfg[prefix_len..]) {
                        break;
                    }
                    if !audio_configs.iter().any(|c| c == &cfg) {
                        audio_configs.push(cfg);
                    }
                    if !skip_exact_bool(&mut input, 4) {
                        break;
                    }
                    continue;
                } else {
                    first_media_ts = Some(first_media_ts.map_or(ts, |f| f.min(ts)));
                    last_media_ts = Some(last_media_ts.map_or(ts, |l| l.max(ts)));
                }
            }
            if !skip_exact_bool(&mut input, remaining_body as u64 + 4) {
                break;
            }
        } else if !skip_exact_bool(&mut input, data_size as u64 + 4) {
            break;
        }
    }

    let duration_millis = match (first_media_ts, last_media_ts) {
        (Some(f), Some(l)) if l >= f => l - f,
        _ => 0,
    };

    Some(FlvFileInspection {
        has_video,
        has_audio,
        distinct_video_configs: video_configs,
        distinct_audio_configs: audio_configs,
        duration_millis,
        stream_order,
    })
}

/// O(1) 读取本地 FLV 精确时长（毫秒）：正扫头部首个媒体 tag + 按尾部 `PreviousTagSize` 逆向定位最后媒体 tag。
pub fn probe_flv_duration_millis(path: &Path) -> i64 {
    let Ok(meta) = std::fs::metadata(path) else {
        return 0;
    };
    let file_len = meta.len();
    if !meta.is_file() || file_len < 28 {
        return 0;
    }
    let Ok(mut file) = File::open(path) else {
        return 0;
    };

    let mut header = [0u8; FLV_HEADER_LEN];
    if file.read_exact(&mut header).is_err() || &header[0..3] != b"FLV" {
        return 0;
    }

    let mut tag_header = [0u8; 11];
    let mut prefix = [0u8; 5];
    let mut first_ts: Option<i64> = None;

    for _ in 0..64 {
        let Ok(cur) = file.stream_position() else {
            return 0;
        };
        if cur + 15 > file_len {
            break;
        }
        if file.read_exact(&mut tag_header).is_err() {
            break;
        }
        let Ok((tag_type, data_size, ts)) = parse_tag_header(&tag_header) else {
            break;
        };
        let body_start = cur + 11;
        let next_pos = body_start + data_size as u64 + 4;
        if next_pos > file_len {
            break;
        }
        if tag_type == TAG_VIDEO || tag_type == TAG_AUDIO {
            let p_len = data_size.min(prefix.len());
            if file.read_exact(&mut prefix[..p_len]).is_err() {
                break;
            }
            let probe = FlvTag::new(tag_type, ts, Bytes::copy_from_slice(&prefix[..p_len]));
            if !probe.is_video_config()
                && !probe.is_audio_config()
                && !probe.is_video_sequence_end()
                && !probe.is_video_command_frame()
            {
                first_ts = Some(ts);
                break;
            }
        }
        if file.seek(SeekFrom::Start(next_pos)).is_err() {
            break;
        }
    }

    let Some(first_ts) = first_ts else {
        return 0;
    };

    let mut pos = file_len;
    let mut last_ts: i64 = -1;
    let mut size_buf = [0u8; 4];

    for scanned_tail in 0..32 {
        if pos < 17 {
            break;
        }
        if file.seek(SeekFrom::Start(pos - 4)).is_err() || file.read_exact(&mut size_buf).is_err() {
            break;
        }
        let prev_tag_size = read_u32_be(&size_buf, 0);
        if prev_tag_size < 12 || prev_tag_size > (MAX_TAG_BYTES as u64) + 11 {
            break;
        }
        if pos - 4 < prev_tag_size {
            break;
        }
        let tag_start = pos - 4 - prev_tag_size;
        if tag_start < FLV_HEADER_LEN as u64 {
            break;
        }
        if file.seek(SeekFrom::Start(tag_start)).is_err() || file.read_exact(&mut tag_header).is_err() {
            break;
        }
        let Ok((tag_type, data_size, ts)) = parse_tag_header(&tag_header) else {
            break;
        };
        if (data_size as u64) + 11 != prev_tag_size {
            break;
        }
        if tag_type == TAG_VIDEO || tag_type == TAG_AUDIO {
            let p_len = data_size.min(prefix.len());
            if file.read_exact(&mut prefix[..p_len]).is_err() {
                break;
            }
            let probe = FlvTag::new(tag_type, ts, Bytes::copy_from_slice(&prefix[..p_len]));
            if !probe.is_video_config()
                && !probe.is_audio_config()
                && !probe.is_video_sequence_end()
                && !probe.is_video_command_frame()
            {
                if ts > last_ts {
                    last_ts = ts;
                }
                if scanned_tail >= 4 {
                    break;
                }
            }
        }
        pos = tag_start;
    }

    if last_ts > first_ts {
        last_ts - first_ts
    } else {
        0
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    fn build_on_metadata(duration: f64, filesize: f64, width: f64) -> FlvTag {
        let mut buf = Vec::new();
        buf.push(0x02);
        buf.extend_from_slice(&10u16.to_be_bytes());
        buf.extend_from_slice(b"onMetaData");
        buf.push(0x08); // ECMA Array
        buf.extend_from_slice(&3u32.to_be_bytes());

        // nested object before duration to ensure AMF0 skip works
        buf.extend_from_slice(&4u16.to_be_bytes());
        buf.extend_from_slice(b"meta");
        buf.push(0x03);
        buf.extend_from_slice(&1u16.to_be_bytes());
        buf.extend_from_slice(b"x");
        buf.push(0x01);
        buf.push(1);
        buf.extend_from_slice(&[0x00, 0x00, 0x09]);

        buf.extend_from_slice(&8u16.to_be_bytes());
        buf.extend_from_slice(b"duration");
        buf.push(0x00);
        buf.extend_from_slice(&duration.to_be_bytes());

        buf.extend_from_slice(&8u16.to_be_bytes());
        buf.extend_from_slice(b"filesize");
        buf.push(0x00);
        buf.extend_from_slice(&filesize.to_be_bytes());

        buf.extend_from_slice(&5u16.to_be_bytes());
        buf.extend_from_slice(b"width");
        buf.push(0x00);
        buf.extend_from_slice(&width.to_be_bytes());

        buf.extend_from_slice(&[0x00, 0x00, 0x09]);
        FlvTag::new(TAG_SCRIPT, 0, buf)
    }

    #[test]
    fn extended_32bit_timestamp_round_trips() {
        let ts = 0x1234_5678i64;
        let tag = FlvTag::new(TAG_VIDEO, ts, vec![0x17, 0x01, 0x00, 0x00, 0x00, 0xAA]);
        let mut buf = Vec::new();
        write_file_header(&mut buf).unwrap();
        write_tag(&mut buf, &tag, ts).unwrap();

        let mut reader = FlvReader::new(Cursor::new(buf));
        assert!(reader.read_file_header().unwrap());
        let read = reader.read_tag().unwrap().unwrap();
        assert_eq!(read.tag_type, TAG_VIDEO);
        assert_eq!(read.timestamp, ts);
        assert_eq!(read.data, tag.data);
        assert!(reader.read_tag().unwrap().is_none());
    }

    #[test]
    fn flv_tag_classification_covers_standard_and_enhanced() {
        // Standard AVC config, IDR, non-IDR, seq end, command frame
        assert!(FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x00, 0, 0, 0]).is_video_config());
        assert!(!FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x00, 0, 0, 0]).is_keyframe());
        assert!(FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x01, 0, 0, 0]).is_keyframe());
        assert!(!FlvTag::new(TAG_VIDEO, 0, vec![0x27, 0x01, 0, 0, 0]).is_keyframe());
        assert!(FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x02, 0, 0, 0]).is_video_sequence_end());
        let cmd_std = FlvTag::new(TAG_VIDEO, 0, vec![0x57, 0x00, 0, 0, 0]);
        assert!(cmd_std.is_video_command_frame());
        assert!(!cmd_std.is_video_config());
        assert!(!cmd_std.is_video_media_frame());

        // Enhanced FLV HEVC (ExHeader=1)
        let ex_cfg = FlvTag::new(TAG_VIDEO, 0, vec![0x90, b'h', b'v', b'c', b'1', 0x01]);
        assert!(ex_cfg.is_video_config());
        assert!(!ex_cfg.is_keyframe());
        let ex_idr = FlvTag::new(TAG_VIDEO, 0, vec![0x91, b'h', b'v', b'c', b'1', 0x00]);
        assert!(ex_idr.is_keyframe());
        let ex_idr_x = FlvTag::new(TAG_VIDEO, 0, vec![0x93, b'h', b'v', b'c', b'1']);
        assert!(ex_idr_x.is_keyframe());
        let ex_end = FlvTag::new(TAG_VIDEO, 0, vec![0x92, b'h', b'v', b'c', b'1']);
        assert!(ex_end.is_video_sequence_end());
        let ex_cmd = FlvTag::new(TAG_VIDEO, 0, vec![0xD0, b'h', b'v', b'c', b'1']);
        assert!(ex_cmd.is_video_command_frame());
        assert!(!ex_cmd.is_video_config());

        // AAC & Enhanced Audio config
        assert!(FlvTag::new(TAG_AUDIO, 0, vec![0xAF, 0x00, 0x12, 0x10]).is_audio_config());
        assert!(!FlvTag::new(TAG_AUDIO, 0, vec![0xAF, 0x01, 0x21]).is_audio_config());
        assert!(FlvTag::new(TAG_AUDIO, 0, vec![0x90, b'f', b'L', b'a', b'C']).is_audio_config());
    }

    #[test]
    fn sanitize_script_tag_zeroes_duration_and_filesize_only() {
        let tag = build_on_metadata(3600.5, 987654321.0, 1920.0);
        let clean = sanitize_script_tag(&tag);
        let bytes = clean.data.as_ref();

        let dur_pos = bytes.windows(8).position(|w| w == b"duration").unwrap() + 9;
        let fs_pos = bytes.windows(8).position(|w| w == b"filesize").unwrap() + 9;
        let w_pos = bytes.windows(5).position(|w| w == b"width").unwrap() + 6;

        assert_eq!(&bytes[dur_pos..dur_pos + 8], &[0u8; 8]);
        assert_eq!(&bytes[fs_pos..fs_pos + 8], &[0u8; 8]);
        assert_eq!(
            f64::from_be_bytes(bytes[w_pos..w_pos + 8].try_into().unwrap()),
            1920.0
        );
    }

    #[test]
    fn inspect_and_probe_duration_match_exact_media_span() {
        let tmp = std::env::temp_dir().join(format!("melocap_flv_test_{}.flv", std::process::id()));
        {
            let mut f = File::create(&tmp).unwrap();
            write_file_header(&mut f).unwrap();
            write_tag(&mut f, &FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x00, 0, 0, 0, 1]), 0).unwrap();
            write_tag(&mut f, &FlvTag::new(TAG_AUDIO, 0, vec![0xAF, 0x00, 0x12, 0x10]), 0).unwrap();
            write_tag(&mut f, &FlvTag::new(TAG_VIDEO, 100, vec![0x17, 0x01, 0, 0, 0, 2]), 100).unwrap();
            write_tag(&mut f, &FlvTag::new(TAG_AUDIO, 120, vec![0xAF, 0x01, 0x22]), 120).unwrap();
            write_tag(&mut f, &FlvTag::new(TAG_VIDEO, 2600, vec![0x27, 0x01, 0, 0, 0, 3]), 2600).unwrap();
        }
        let info = inspect_flv_file(&tmp).unwrap();
        assert!(info.has_video && info.has_audio);
        assert_eq!(info.stream_order, "VA");
        assert_eq!(info.duration_millis, 2500);
        assert!(!info.has_internal_config_change());
        assert_eq!(probe_flv_duration_millis(&tmp), 2500);
        let _ = std::fs::remove_file(&tmp);
    }
}
