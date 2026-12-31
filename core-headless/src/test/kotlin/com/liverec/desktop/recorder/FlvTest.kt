package com.liverec.desktop.recorder

import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class FlvTest {

    @Test
    fun testFileHeaderAndTagRoundTrip() {
        val out = ByteArrayOutputStream()

        // 1. 写入 FLV 文件头
        Flv.writeFileHeader(out)

        // 2. 构造视频序列头 Tag (AVC Sequence Header)
        // 0x17: FrameType=1 (keyframe), CodecID=7 (AVC)
        // 0x00: AVCPacketType=0 (AVC sequence header)
        val spsPpsBody = byteArrayOf(0x17.toByte(), 0x00.toByte(), 0x00, 0x00, 0x00, 0x01, 0x64, 0x00)
        val videoConfigTag = FlvTag(
            type = Flv.TAG_VIDEO,
            timestamp = 0L,
            data = spsPpsBody,
        )
        assertTrue(videoConfigTag.isVideo)
        assertFalse(videoConfigTag.isKeyframe)
        assertTrue(videoConfigTag.isVideoConfig)
        assertFalse(videoConfigTag.canStartSegment(streamHasVideo = true))

        Flv.writeTag(out, videoConfigTag, timestamp = 0L)

        // 3. 构造音频 AAC 序列头 Tag
        // 0xAF: SoundFormat=10 (AAC), SoundRate=3 (44kHz), SoundSize=1 (16-bit), SoundType=1 (Stereo)
        // 0x00: AACPacketType=0 (AAC sequence header)
        val aacConfigBody = byteArrayOf(0xAF.toByte(), 0x00.toByte(), 0x12, 0x10)
        val audioConfigTag = FlvTag(
            type = Flv.TAG_AUDIO,
            timestamp = 0L,
            data = aacConfigBody,
        )
        assertTrue(audioConfigTag.isAudio)
        assertTrue(audioConfigTag.isAudioConfig)
        Flv.writeTag(out, audioConfigTag, timestamp = 0L)

        // 4. 构造包含大时间戳（测试 24 位溢出与 ExtendedTimestamp 位移）的关键帧 Tag
        val testTs = 0x12345678L // > 0x00FFFFFF
        val idrBody = byteArrayOf(0x17.toByte(), 0x01.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x65)
        val idrTag = FlvTag(
            type = Flv.TAG_VIDEO,
            timestamp = testTs,
            data = idrBody,
        )
        assertTrue(idrTag.isKeyframe)
        assertFalse(idrTag.isVideoConfig)
        Flv.writeTag(out, idrTag, timestamp = testTs)

        // 5. 使用 FlvReader 读回流并逐一校验
        val bytes = out.toByteArray()
        val buffer = Buffer().write(bytes)
        val reader = FlvReader(buffer)

        // 验证文件头解析
        reader.readFileHeader()

        // 验证 Tag 1 (Video Config)
        val tag1 = reader.readTag()
        assertNotNull(tag1)
        assertEquals(Flv.TAG_VIDEO, tag1!!.type)
        assertEquals(0L, tag1.timestamp)
        assertArrayEquals(spsPpsBody, tag1.data)
        assertTrue(tag1.isVideoConfig)

        // 验证 Tag 2 (Audio Config)
        val tag2 = reader.readTag()
        assertNotNull(tag2)
        assertEquals(Flv.TAG_AUDIO, tag2!!.type)
        assertEquals(0L, tag2.timestamp)
        assertArrayEquals(aacConfigBody, tag2.data)
        assertTrue(tag2.isAudioConfig)

        // 验证 Tag 3 (高时间戳 IDR 关键帧)
        val tag3 = reader.readTag()
        assertNotNull(tag3)
        assertEquals(Flv.TAG_VIDEO, tag3!!.type)
        assertEquals(testTs, tag3.timestamp)
        assertArrayEquals(idrBody, tag3.data)
        assertTrue(tag3.isKeyframe)
        assertFalse(tag3.isVideoConfig)
    }

    @Test
    fun testNonKeyframeRejectionForSegmentStart() {
        // FrameType = 2 (Inter-frame / P-frame), CodecID = 7 (AVC)
        val pFrameBody = byteArrayOf(0x27.toByte(), 0x01.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x41)
        val pTag = FlvTag(
            type = Flv.TAG_VIDEO,
            timestamp = 1000L,
            data = pFrameBody,
        )
        assertTrue(pTag.isVideo)
        assertFalse("P-frame must not be recognized as keyframe", pTag.isKeyframe)
        assertFalse("P-frame cannot start a new segment", pTag.canStartSegment(streamHasVideo = true))
    }
}
