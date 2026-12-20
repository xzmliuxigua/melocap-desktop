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

    @Test
    fun `parseSemVer 与 compareSemVer 正确处理前缀、补零与预发布后缀`() {
        assertEquals(listOf(1, 0, 1), parseSemVer("v1.0.1"))
        assertEquals(listOf(2, 3, 4), parseSemVer(" V2.3.4-beta.1+build7 "))
        assertNull(parseSemVer("invalid"))
        assertNull(parseSemVer("v1.a.0"))
        assertTrue(compareSemVer("v1.0.1", "1.0.0")!! > 0)
        assertTrue(compareSemVer("1.2.0", "1.0.9")!! > 0)
        assertEquals(0, compareSemVer("v1.0.0", "1.0"))
        assertTrue(compareSemVer("v0.9.9", "1.0.0")!! < 0)
    }

    @Test
    fun `parseGitHubReleaseApi 提取标题、正文摘要、页面地址与 exe 安装包链接并忽略草稿或预发布`() {
        val raw = """
            {
              "tag_name": "v1.0.2",
              "name": "MeloCap v1.0.2 (Windows x64)",
              "html_url": "https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v1.0.2",
              "draft": false,
              "prerelease": false,
              "body": "## 更新内容\n\n- **窗口拖拽**更丝滑\n- 新增 `GitHub` 检查更新",
              "assets": [
                {
                  "name": "MeloCap-Setup-1.0.2-x64.exe.sha256",
                  "browser_download_url": "https://example.com/setup.exe.sha256"
                },
                {
                  "name": "MeloCap-Setup-1.0.2-x64.exe",
                  "browser_download_url": "https://example.com/MeloCap-Setup-1.0.2-x64.exe"
                }
              ]
            }
        """.trimIndent()
        val info = parseGitHubReleaseApi(raw)
        assertNotNull(info)
        requireNotNull(info)
        assertEquals(0, info.versionCode)
        assertEquals("v1.0.2", info.versionName)
        assertEquals("MeloCap v1.0.2 (Windows x64)", info.title)
        assertEquals("https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v1.0.2", info.downloadUrl)
        assertEquals("https://example.com/MeloCap-Setup-1.0.2-x64.exe", info.assetDownloadUrl)
        assertTrue(info.isDownloadAction)
        assertFalse(info.message.contains("##"))
        assertFalse(info.message.contains("**"))
        assertTrue(info.message.contains("窗口拖拽"))

        val draft = raw.replace("\"draft\": false", "\"draft\": true")
        assertNull(parseGitHubReleaseApi(draft))
        val pre = raw.replace("\"prerelease\": false", "\"prerelease\": true")
        assertNull(parseGitHubReleaseApi(pre))
    }

    @Test
    fun `parseGitHubLatestWebJson 解析免限流 JSON 并拼接发布页地址`() {
        val raw = """{"id":487803004,"tag_name":"v1.0.3"}"""
        val info = parseGitHubLatestWebJson(raw)
        assertNotNull(info)
        requireNotNull(info)
        assertEquals("v1.0.3", info.versionName)
        assertEquals("https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v1.0.3", info.downloadUrl)
        assertTrue(info.isDownloadAction)
        assertNull(parseGitHubLatestWebJson("""{"id":1,"tag_name":"nightly"}"""))
    }
}
