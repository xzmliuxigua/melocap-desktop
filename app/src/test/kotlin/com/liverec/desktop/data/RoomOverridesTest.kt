package com.liverec.desktop.data

import com.liverec.desktop.platform.PlatformId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 房间级录制选项的继承语义。
 *
 * 核心不变量：房间没设过的项目必须跟全局走，
 * 否则用户改了全局设置，老房间会被锤死在旧值上。
 */
class RoomOverridesTest {

    private fun streamer(vararg overrides: Pair<String, Any>): Streamer {
        var s = Streamer(
            id = "s1",
            platform = PlatformId.BILIBILI,
            roomInput = "123",
            roomId = "123",
        )
        overrides.forEach { (field, value) ->
            s = when (field) {
                "autoConvertToMp4" -> s.copy(autoConvertToMp4 = value as Int)
                "deleteSourceAfterConvert" -> s.copy(deleteSourceAfterConvert = value as Int)
                "autoSubtitle" -> s.copy(autoSubtitle = value as Int)
                "subtitleTranslate" -> s.copy(subtitleTranslate = value as Int)
                "subtitleEngine" -> s.copy(subtitleEngine = value as String)
                "subtitleLanguage" -> s.copy(subtitleLanguage = value as String)
                else -> error("unknown field $field")
            }
        }
        return s
    }

    @Test
    fun `新房间默认全部跟随全局`() {
        val s = streamer()
        assertEquals(INHERIT_SWITCH, s.autoConvertToMp4)
        assertEquals(INHERIT_SWITCH, s.deleteSourceAfterConvert)
        assertEquals(INHERIT_SWITCH, s.autoSubtitle)
        assertEquals(INHERIT_SWITCH, s.subtitleTranslate)
        assertEquals("", s.subtitleEngine)
        assertEquals("", s.subtitleLanguage)
    }

    @Test
    fun `识别语言跟随全局与房间覆盖`() {
        assertEquals("zh", effectiveSubtitleLanguage("", "zh"))
        assertEquals("auto", effectiveSubtitleLanguage("", "auto"))
        assertEquals("en", effectiveSubtitleLanguage("en", "zh"))
        assertEquals("ja", effectiveSubtitleLanguage("ja", "auto"))
    }

    @Test
    fun `跟随全局时取全局值`() {
        assertTrue(effectiveSwitch(INHERIT_SWITCH, global = true))
        assertFalse(effectiveSwitch(INHERIT_SWITCH, global = false))
    }

    @Test
    fun `房间显式设置时覆盖全局`() {
        assertTrue(effectiveSwitch(SWITCH_ON, global = false))
        assertFalse(effectiveSwitch(SWITCH_OFF, global = true))
    }

    @Test
    fun `异常值归为跟随全局`() {
        assertEquals(INHERIT_SWITCH, sanitizePerRoomSwitch(42))
        assertEquals(INHERIT_SWITCH, sanitizePerRoomSwitch(-99))
    }

    @Test
    fun `字幕引擎空串跟随全局`() {
        assertEquals("local_sensevoice", effectiveSubtitleEngine("", "local_sensevoice"))
        assertEquals("local_sensevoice", effectiveSubtitleEngine("   ", "local_sensevoice"))
    }

    @Test
    fun `字幕引擎显式设置时覆盖`() {
        assertEquals(
            "generic_openai",
            effectiveSubtitleEngine("generic_openai", "local_sensevoice"),
        )
    }

    @Test
    fun `未知字幕引擎被归为跟随全局`() {
        assertEquals("", sanitizePerRoomSubtitleEngine("some_garbage"))
        assertEquals("local_sensevoice", effectiveSubtitleEngine("some_garbage", "local_sensevoice"))
    }

    @Test
    fun `RoomOverrides 从 Streamer 如实取值`() {
        val s = streamer(
            "autoConvertToMp4" to SWITCH_OFF,
            "deleteSourceAfterConvert" to SWITCH_ON,
            "autoSubtitle" to SWITCH_ON,
            "subtitleTranslate" to SWITCH_OFF,
            "subtitleEngine" to "generic_openai",
        )
        val o = com.liverec.desktop.recorder.RoomOverrides.of(s)
        assertEquals(SWITCH_OFF, o.autoConvertToMp4)
        assertEquals(SWITCH_ON, o.deleteSourceAfterConvert)
        assertEquals(SWITCH_ON, o.autoSubtitle)
        assertEquals(SWITCH_OFF, o.subtitleTranslate)
        assertEquals("generic_openai", o.subtitleEngine)
    }

    @Test
    fun `编码解码往返一致`() {
        val original = streamer(
            "autoConvertToMp4" to SWITCH_ON,
            "deleteSourceAfterConvert" to SWITCH_OFF,
            "autoSubtitle" to SWITCH_ON,
            "subtitleTranslate" to SWITCH_ON,
            "subtitleEngine" to "generic_openai",
        )
        val json = ConfigCodec.encodeStreamer(original)
        val restored = ConfigCodec.decodeStreamer(JSONObject(json.toString()))
        assertEquals(original.autoConvertToMp4, restored!!.autoConvertToMp4)
        assertEquals(original.deleteSourceAfterConvert, restored.deleteSourceAfterConvert)
        assertEquals(original.autoSubtitle, restored.autoSubtitle)
        assertEquals(original.subtitleTranslate, restored.subtitleTranslate)
        assertEquals(original.subtitleEngine, restored.subtitleEngine)
    }

    @Test
    fun `旧版房间缺字段时全部跟随全局`() {
        val legacy = JSONObject(
            """{"id":"old","platform":"bilibili","roomInput":"1","roomId":"1","segmentMinutes":-1}""",
        )
        val restored = ConfigCodec.decodeStreamer(legacy)!!
        assertEquals(INHERIT_SWITCH, restored.autoConvertToMp4)
        assertEquals(INHERIT_SWITCH, restored.deleteSourceAfterConvert)
        assertEquals(INHERIT_SWITCH, restored.autoSubtitle)
        assertEquals(INHERIT_SWITCH, restored.subtitleTranslate)
        assertEquals("", restored.subtitleEngine)
    }
}
