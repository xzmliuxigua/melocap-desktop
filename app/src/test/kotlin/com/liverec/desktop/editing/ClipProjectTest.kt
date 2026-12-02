package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 剪辑工程的数据模型与时间线算术。
 *
 * 这些函数的错误全是**安静的**：算错一段的位置不会报错，只会让成片里画面错位。
 * 每一条边界都钉一个。
 */
class ClipProjectTest {

    private fun video(ref: String, inMs: Long, outMs: Long) =
        ClipSegment.Video(id = "v-$ref-$inMs", source = ClipSource.session(ref), range = ClipRange(inMs, outMs))

    private fun still(ref: String, durationMs: Long) =
        ClipSegment.Still(id = "s-$ref", source = ClipSource.file(ref), durationMillis = durationMs)

    @Test
    fun `次构造函数生成非空且不同的 id`() {
        // 曾经这两个次构造把 id 写死成 ""，于是素材选择器加进来的每一段都共用同一个
        // 空键 —— 时间线里 remember(segment.id) 互相串味，拖一块会连带另一块
        val a = ClipSegment.Video(ClipSource.session("s"), 0L, 1_000L)
        val b = ClipSegment.Video(ClipSource.session("s"), ClipRange(0L, 1_000L))
        val c = ClipSegment.Still(ClipSource.file("media/p.png"), 2_000L)
        assertTrue(a.id.isNotBlank())
        assertTrue(b.id.isNotBlank())
        assertTrue(c.id.isNotBlank())
        assertEquals(3, setOf(a.id, b.id, c.id).size)
    }

    @Test
    fun `sanitize 会给空 id 补一个新的`() {
        val blank = ClipSegment.Video("", ClipSource.session("s"), ClipRange(0L, 1_000L))
        val clean = sanitizeClipSegment(blank)!!
        assertTrue(clean.id.isNotBlank())
    }

    @Test
    fun `旧草稿里的空 id 读回来也不为空`() {
        val legacy = """
            {"version":1,"name":"x","segments":[
              {"id":"","type":"video","source":{"kind":"SESSION","ref":"s"},"inMillis":0,"outMillis":1000}
            ]}
        """.trimIndent()
        val decoded = decodeClipProject(legacy)!!
        assertEquals(1, decoded.segments.size)
        assertTrue(decoded.segments[0].id.isNotBlank())
    }

    @Test
    fun `编解码往返后 id 仍然非空`() {
        val original = ClipSegment.Video(ClipSource.session("s"), 0L, 1_000L)
        val decoded = decodeClipProject(encodeClipProject(ClipProject("x", listOf(original))))!!
        assertEquals(original.id, decoded.segments[0].id)
    }

    @Test
    fun `编解码往返保留每一段`() {
        val project = ClipProject(
            name = "开场三分钟",
            segments = listOf(
                video("bilibili_1/20260101_120000", 1000, 5000),
                still("media/20260101_120000_pic.png", 3000),
            ),
            createdAtMillis = 1_700_000_000_000,
            updatedAtMillis = 1_700_000_100_000,
        )

        val decoded = decodeClipProject(encodeClipProject(project))
        assertNotNull(decoded)
        assertEquals("开场三分钟", decoded!!.name)
        assertEquals(2, decoded.segments.size)
        assertEquals(4000L, decoded.segments[0].durationMillis)
        assertEquals(3000L, decoded.segments[1].durationMillis)
        assertEquals(7000L, decoded.durationMillis)
        assertTrue(decoded.segments[1] is ClipSegment.Still)
    }

    @Test
    fun `未来版本号拒绝读取`() {
        val future = """{"version":99,"name":"x","segments":[]}"""
        assertNull(decodeClipProject(future))
    }

    @Test
    fun `缺省 version 的旧草稿照样读得出来`() {
        val legacy = """{"name":"旧草稿","segments":[]}"""
        val decoded = decodeClipProject(legacy)
        assertNotNull(decoded)
        assertEquals("旧草稿", decoded!!.name)
    }

    @Test
    fun `已废弃的 audios 字段被安全忽略`() {
        val legacy = """
            {"version":1,"name":"x","segments":[],"audios":[{"ref":"a.mp3"}]}
        """.trimIndent()
        val decoded = decodeClipProject(legacy)
        assertNotNull(decoded)
        assertTrue(decoded!!.segments.isEmpty())
    }

    @Test
    fun `零长或倒置的视频段被丢弃`() {
        assertNull(sanitizeClipSegment(video("a", 5000, 5000)))
        assertNull(sanitizeClipSegment(video("a", 5000, 1000)))
    }

    @Test
    fun `负入点被夹到零`() {
        val clean = sanitizeClipSegment(video("a", -3000, 2000))
        assertNotNull(clean)
        assertEquals(0L, (clean as ClipSegment.Video).inMillis)
        assertEquals(2000L, clean.durationMillis)
    }

    @Test
    fun `图片时长被夹进合法区间`() {
        val tooShort = sanitizeClipSegment(still("p", 10)) as ClipSegment.Still
        assertEquals(ClipProject.MIN_STILL_MILLIS, tooShort.durationMillis)

        val tooLong = sanitizeClipSegment(still("p", 60L * 60L * 1000L)) as ClipSegment.Still
        assertEquals(ClipProject.MAX_STILL_MILLIS, tooLong.durationMillis)
    }

    @Test
    fun `clipOffsetOf 越界不抛异常`() {
        val segments = listOf(video("a", 0, 1000), video("b", 0, 2000))
        assertEquals(0L, clipOffsetOf(segments, -5))
        assertEquals(0L, clipOffsetOf(segments, 0))
        assertEquals(1000L, clipOffsetOf(segments, 1))
        assertEquals(3000L, clipOffsetOf(segments, 2))
        assertEquals(3000L, clipOffsetOf(segments, 99))
    }

    @Test
    fun `moveClipSegment 是插入而不是交换`() {
        val a = video("a", 0, 1000)
        val b = video("b", 0, 1000)
        val c = video("c", 0, 1000)
        val moved = moveClipSegment(listOf(a, b, c), 0, 2)
        assertEquals(listOf("b", "c", "a"), moved.map { (it as ClipSegment.Video).source.ref })
    }

    @Test
    fun `moveClipSegment 下标越界原样返回`() {
        val segments = listOf(video("a", 0, 1000), video("b", 0, 1000))
        assertEquals(segments, moveClipSegment(segments, -1, 0))
        assertEquals(segments, moveClipSegment(segments, 0, 5))
        assertEquals(segments, moveClipSegment(segments, 1, 1))
    }

    @Test
    fun `appendClipSegment 丢弃作废段`() {
        val base = listOf(video("a", 0, 1000))
        assertEquals(base, appendClipSegment(base, video("b", 500, 500)))
        assertEquals(2, appendClipSegment(base, video("b", 0, 1000)).size)
    }

    @Test
    fun `cleanProjectName 抹平换行并截断`() {
        val cleaned = cleanProjectName("  第一\n第二\t\t章  ")
        assertEquals("第一 第二 章", cleaned)
        assertEquals(ClipProject.MAX_NAME_LENGTH, cleanProjectName("x".repeat(200)).length)
    }

    @Test
    fun `读不懂的内容返回 null 而不是空工程`() {
        assertNull(decodeClipProject(null))
        assertNull(decodeClipProject(""))
        assertNull(decodeClipProject("not json"))
        assertFalse(decodeClipProject("") is ClipProject)
    }

    @Test
    fun `视频音量静音与倍速支持范围夹断与输出时长换算`() {
        val fast = ClipSegment.Video(
            id = "v-fast",
            source = ClipSource.session("s"),
            range = ClipRange(0L, 10_000L),
            volume = 3.5f,
            muted = true,
            speed = 2.0f,
        )
        assertEquals(10_000L, fast.sourceDurationMillis)
        assertEquals(5_000L, fast.durationMillis)

        val clean = sanitizeClipSegment(fast) as ClipSegment.Video
        assertEquals(2.0f, clean.volume, 0.0001f)
        assertTrue(clean.muted)
        assertEquals(2.0f, clean.speed, 0.0001f)

        val slow = sanitizeClipSegment(
            ClipSegment.Video(
                id = "v-slow",
                source = ClipSource.session("s"),
                range = ClipRange(0L, 1_000L),
                volume = -2f,
                speed = 0.05f,
            ),
        ) as ClipSegment.Video
        assertEquals(0f, slow.volume, 0.0001f)
        assertEquals(0.25f, slow.speed, 0.0001f)
        assertEquals(4_000L, slow.durationMillis)
    }

    @Test
    fun `音量静音倍速仅在非默认值时序列化并向后兼容旧版 v1 草稿`() {
        val defaultSeg = ClipSegment.Video(id = "v1", source = ClipSource.session("s"), range = ClipRange(0L, 2_000L))
        val defaultJson = encodeClipProject(ClipProject("默认", listOf(defaultSeg)))
        assertFalse("默认值不应污染 JSON", defaultJson.contains("\"volume\"") || defaultJson.contains("\"muted\"") || defaultJson.contains("\"speed\""))

        val customSeg = ClipSegment.Video(
            id = "v2",
            source = ClipSource.session("s"),
            range = ClipRange(1_000L, 9_000L),
            volume = 1.4f,
            muted = true,
            speed = 2.0f,
        )
        val decoded = decodeClipProject(encodeClipProject(ClipProject("自定义", listOf(customSeg))))!!
        val restored = decoded.segments.single() as ClipSegment.Video
        assertEquals(1.4f, restored.volume, 0.001f)
        assertTrue(restored.muted)
        assertEquals(2.0f, restored.speed, 0.001f)
        assertEquals(4_000L, restored.durationMillis)
    }
}
