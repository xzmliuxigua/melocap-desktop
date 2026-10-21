package com.liverec.desktop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateModelTest {

    @Test
    fun `完整 JSON 能正确解析所有字段`() {
        val raw = """
            {
              "versionCode": 2,
              "versionName": "v1.1",
              "title": "🎉 发现全新版本！",
              "message": "新增自动更新推送与界面优化，快来看看最新的演示视频吧！",
              "videoUrl": "https://www.bilibili.com/video/BV1xxxxxx",
              "minSupportedCode": 2,
              "forceUpdate": true
            }
        """.trimIndent()

        val info = parseRemoteUpdateInfo(raw)
        assertNotNull(info)
        requireNotNull(info)
        assertEquals(2, info.versionCode)
        assertEquals("v1.1", info.versionName)
        assertEquals("🎉 发现全新版本！", info.title)
        assertEquals("新增自动更新推送与界面优化，快来看看最新的演示视频吧！", info.message)
        assertEquals("https://www.bilibili.com/video/BV1xxxxxx", info.videoUrl)
        assertEquals(2, info.minSupportedCode)
        assertTrue(info.forceUpdate)
    }

    @Test
    fun `缺省可选字段时使用安全默认值`() {
        val raw = """
            {
              "versionCode": 3,
              "versionName": "v1.2",
              "videoUrl": "https://b23.tv/demo"
            }
        """.trimIndent()

        val info = parseRemoteUpdateInfo(raw)
        assertNotNull(info)
        requireNotNull(info)
        assertEquals(3, info.versionCode)
        assertEquals("v1.2", info.versionName)
        assertEquals(DEFAULT_UPDATE_TITLE, info.title)
        assertEquals("", info.message)
        assertEquals("https://b23.tv/demo", info.videoUrl)
        assertEquals(1, info.minSupportedCode)
        assertFalse(info.forceUpdate)
    }

    @Test
    fun `空白或畸变 JSON 返回 null 不抛异常`() {
        assertNull(parseRemoteUpdateInfo(""))
        assertNull(parseRemoteUpdateInfo("   "))
        assertNull(parseRemoteUpdateInfo("not a json"))
        assertNull(parseRemoteUpdateInfo("""{"versionName": "v1.0"}"""))
        assertNull(parseRemoteUpdateInfo("""{"versionCode": 0}"""))
        assertNull(parseRemoteUpdateInfo("""{"versionCode": -1}"""))
    }
}
