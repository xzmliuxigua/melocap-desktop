//! 严格 GOP 关键帧切段、DTS 归零与 `.part` + 5s `fsync` 原子落盘（对齐 Kotlin `SegmentWriter.kt`）。

use crate::flv::{self, FlvTag, FLV_HEADER_LEN};
use std::fs::{self, File};
use std::io::{self, BufWriter, Write};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

const BUFFER_BYTES: usize = 256 * 1024;
const SYNC_INTERVAL: Duration = Duration::from_secs(5);

pub struct SegmentWriter {
    part_path: PathBuf,
    final_path: PathBuf,
    writer: Option<BufWriter<File>>,
    bytes: u64,
    first_timestamp: Option<i64>,
    last_timestamp: i64,
    closed: bool,
    last_sync_at: Instant,
}

impl SegmentWriter {
    pub fn create(part_path: PathBuf, final_path: PathBuf) -> io::Result<Self> {
        if let Some(parent) = part_path.parent() {
            if !parent.as_os_str().is_empty() {
                fs::create_dir_all(parent)?;
            }
        }
        let file = File::create(&part_path)?;
        let mut writer = BufWriter::with_capacity(BUFFER_BYTES, file);
        flv::write_file_header(&mut writer)?;
        Ok(Self {
            part_path,
            final_path,
            writer: Some(writer),
            bytes: FLV_HEADER_LEN as u64,
            first_timestamp: None,
            last_timestamp: 0,
            closed: false,
            last_sync_at: Instant::now(),
        })
    }

    pub fn part_path(&self) -> &Path {
        &self.part_path
    }

    pub fn final_path(&self) -> &Path {
        &self.final_path
    }

    pub fn bytes(&self) -> u64 {
        self.bytes
    }

    pub fn duration_millis(&self) -> i64 {
        match self.first_timestamp {
            Some(first) => (self.last_timestamp - first).max(0),
            None => 0,
        }
    }

    pub fn write_tag(&mut self, tag: &FlvTag, timestamp: i64) -> io::Result<()> {
        if self.closed {
            return Ok(());
        }
        let Some(writer) = self.writer.as_mut() else {
            return Ok(());
        };
        flv::write_tag(writer, tag, timestamp)?;
        self.bytes += (11 + tag.data.len() + 4) as u64;
        if self.first_timestamp.is_none() {
            self.first_timestamp = Some(timestamp);
        }
        self.last_timestamp = timestamp;
        Ok(())
    }

    pub fn sync_if_due(&mut self) -> bool {
        if self.closed || self.last_sync_at.elapsed() < SYNC_INTERVAL {
            return false;
        }
        self.last_sync_at = Instant::now();
        let Some(writer) = self.writer.as_mut() else {
            return false;
        };
        writer.flush().is_ok() && writer.get_ref().sync_data().is_ok()
    }

    /// 正常收尾：刷盘 → `sync_data()` → 关闭文件句柄 → `.part` 原子改名为正式文件。
    pub fn finish(mut self) -> io::Result<PathBuf> {
        if self.closed {
            return Err(io::Error::new(
                io::ErrorKind::BrokenPipe,
                "segment writer already closed",
            ));
        }
        self.closed = true;
        if let Some(mut writer) = self.writer.take() {
            writer.flush()?;
            writer.get_ref().sync_data()?;
            // 必须在 Windows 上先释放文件句柄再 rename，否则会触发共享冲突错误 32。
            drop(writer);
        }
        if self.final_path.exists() {
            let _ = fs::remove_file(&self.final_path);
        }
        fs::rename(&self.part_path, &self.final_path)?;
        Ok(self.final_path.clone())
    }

    /// 异常路径兜底关闭：尽可能刷盘并保留 `.part` 供启动时孤儿恢复。
    pub fn abandon(mut self) {
        self.abandon_in_place();
    }

    fn abandon_in_place(&mut self) {
        if self.closed {
            return;
        }
        self.closed = true;
        if let Some(mut writer) = self.writer.take() {
            let _ = writer.flush();
            let _ = writer.get_ref().sync_data();
            drop(writer);
        }
    }
}

impl Drop for SegmentWriter {
    fn drop(&mut self) {
        self.abandon_in_place();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::flv::{inspect_flv_file, TAG_AUDIO, TAG_VIDEO};

    #[test]
    fn finish_flushes_drops_handle_and_renames_part_to_final() {
        let dir = std::env::temp_dir().join(format!("melocap_seg_ok_{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let part = dir.join("seg_000.flv.part");
        let final_p = dir.join("seg_000.flv");

        let mut writer = SegmentWriter::create(part.clone(), final_p.clone()).unwrap();
        assert!(part.exists());
        assert!(!final_p.exists());
        assert_eq!(writer.bytes(), 13);

        writer
            .write_tag(&FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x00, 0, 0, 0]), 0)
            .unwrap();
        writer
            .write_tag(&FlvTag::new(TAG_AUDIO, 0, vec![0xAF, 0x00, 0x12, 0x10]), 0)
            .unwrap();
        writer
            .write_tag(&FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x01, 0, 0, 0, 1]), 0)
            .unwrap();
        writer
            .write_tag(&FlvTag::new(TAG_VIDEO, 500, vec![0x27, 0x01, 0, 0, 0, 2]), 500)
            .unwrap();

        assert_eq!(writer.duration_millis(), 500);
        let finished = writer.finish().unwrap();
        assert_eq!(finished, final_p);
        assert!(!part.exists());
        assert!(final_p.exists());

        let inspection = inspect_flv_file(&final_p).unwrap();
        assert!(inspection.has_video && inspection.has_audio);
        assert_eq!(inspection.duration_millis, 500);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn abandon_keeps_part_file_without_renaming() {
        let dir = std::env::temp_dir().join(format!("melocap_seg_abn_{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let part = dir.join("seg_001.flv.part");
        let final_p = dir.join("seg_001.flv");

        let mut writer = SegmentWriter::create(part.clone(), final_p.clone()).unwrap();
        writer
            .write_tag(&FlvTag::new(TAG_VIDEO, 0, vec![0x17, 0x01, 0, 0, 0, 9]), 0)
            .unwrap();
        writer.abandon();

        assert!(part.exists());
        assert!(!final_p.exists());
        assert!(inspect_flv_file(&part).unwrap().has_video);

        let _ = fs::remove_dir_all(&dir);
    }
}
