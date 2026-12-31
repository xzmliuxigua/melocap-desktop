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

    @Test
    fun `parseRemoteUpdateInfo 解析显式 links 数组并过滤非 HTTP(S) 危险协议`() {
        val raw = """
            {
              "versionCode": 3,
              "versionName": "v2.1",
              "title": "新版本",
              "message": "支持多链接直跳",
              "videoUrl": "https://space.bilibili.com/1366321010",
              "links": [
                {"label": "GitHub 开源", "url": "https://github.com/xzmliuxigua/melocap-desktop"},
                {"label": "", "url": "https://pan.quark.cn/s/dd0f1ca48b83"},
                {"label": "危险脚本", "url": "javascript:alert(1)"},
                {"label": "本地文件", "url": "file:///C:/Windows/win.ini"}
              ]
            }
        """.trimIndent()
        val info = parseRemoteUpdateInfo(raw)
        assertNotNull(info)
        requireNotNull(info)
        assertEquals(
            listOf(
                UpdateLink("GitHub 开源", "https://github.com/xzmliuxigua/melocap-desktop"),
                UpdateLink("夸克网盘", "https://pan.quark.cn/s/dd0f1ca48b83"),
            ),
            info.links,
        )
        assertEquals(
            listOf(
                UpdateLink("GitHub 开源", "https://github.com/xzmliuxigua/melocap-desktop"),
                UpdateLink("夸克网盘", "https://pan.quark.cn/s/dd0f1ca48b83"),
                UpdateLink("B站主页", "https://space.bilibili.com/1366321010"),
            ),
            info.resolvedLinks(),
        )
    }

    @Test
    fun `从 v2_0 正文提取四条真实链接并保留百度网盘提取码与前缀标签`() {
        val message = """
            西瓜录制 v2.0 正式发布（12/25 至今重磅更新）：
            【开源 / 网盘 / B站主页】
            • 开源：https://github.com/xzmliuxigua/melocap-desktop
            • 夸克：https://pan.quark.cn/s/dd0f1ca48b83
            • 百度：https://pan.baidu.com/s/1oK6KJfpPS1b7wVc_Wnevjg?pwd=m56u
            • B站：https://space.bilibili.com/1366321010
        """.trimIndent()

        val extracted = extractUpdateLinksFromText(message)
        assertEquals(
            listOf(
                UpdateLink("开源", "https://github.com/xzmliuxigua/melocap-desktop"),
                UpdateLink("夸克", "https://pan.quark.cn/s/dd0f1ca48b83"),
                UpdateLink("百度", "https://pan.baidu.com/s/1oK6KJfpPS1b7wVc_Wnevjg?pwd=m56u"),
                UpdateLink("B站", "https://space.bilibili.com/1366321010"),
            ),
            extracted,
        )

        val info = RemoteUpdateInfo(
            versionCode = 2,
            versionName = "v2.0",
            message = message,
            videoUrl = "https://space.bilibili.com/1366321010",
        )
        assertEquals(4, info.resolvedLinks().size)
    }

    @Test
    fun `parseUpdateMessageSegments 正确解析 Markdown 链接、末尾标点剥离且不丢字符`() {
        val raw = "下载：[夸克网盘](https://pan.quark.cn/s/dd0f1ca48b83)，或直接访问 https://github.com/xzmliuxigua/melocap-desktop。"
        val segments = parseUpdateMessageSegments(raw)
        assertEquals(
            listOf(
                UpdateMessageSegment.PlainText("下载："),
                UpdateMessageSegment.Link("夸克网盘", "https://pan.quark.cn/s/dd0f1ca48b83", "夸克网盘"),
                UpdateMessageSegment.PlainText("，或直接访问 "),
                UpdateMessageSegment.Link("https://github.com/xzmliuxigua/melocap-desktop", "https://github.com/xzmliuxigua/melocap-desktop", null),
                UpdateMessageSegment.PlainText("。"),
            ),
            segments,
        )

        val withAsciiPunct = "详见 (https://en.wikipedia.org/wiki/Foo_(bar)). 结束"
        val asciiSegments = parseUpdateMessageSegments(withAsciiPunct)
        assertEquals(
            listOf(
                UpdateMessageSegment.PlainText("详见 ("),
                UpdateMessageSegment.Link("https://en.wikipedia.org/wiki/Foo_(bar)", "https://en.wikipedia.org/wiki/Foo_(bar)", null),
                UpdateMessageSegment.PlainText("). 结束"),
            ),
            asciiSegments,
        )
        val reconstructed = asciiSegments.joinToString("") {
            when (it) {
                is UpdateMessageSegment.PlainText -> it.text
                is UpdateMessageSegment.Link -> it.displayText
            }
        }
        assertEquals(withAsciiPunct, reconstructed)
    }

    @Test
    fun `parseGitHubReleaseApi 在超长正文中保留底部链接、清洗按钮标签且不破坏含双下划线的 URL`() {
        val longIntro = "功能说明行内容".repeat(320)
        val raw = """
            {
              "tag_name": "v2.1.0",
              "name": "MeloCap v2.1.0 (Windows x64)",
              "html_url": "https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v2.1.0",
              "draft": false,
              "prerelease": false,
              "body": "## 更新详情\n\n$longIntro\n\n- **百度**：https://pan.baidu.com/s/1abc__def__ghi?pwd=m56u\n- [**夸克网盘**](https://pan.quark.cn/s/dd0f1ca48b83)",
              "assets": [
                {
                  "name": "MeloCap-Setup-2.1.0-x64.exe",
                  "browser_download_url": "https://example.com/MeloCap-Setup-2.1.0-x64.exe"
                }
              ]
            }
        """.trimIndent()

        val info = parseGitHubReleaseApi(raw)
        assertNotNull(info)
        requireNotNull(info)
        val resolved = info.resolvedLinks()
        val labelByUrl = resolved.associate { it.url to it.label }
        assertEquals("百度", labelByUrl["https://pan.baidu.com/s/1abc__def__ghi?pwd=m56u"])
        assertEquals("夸克网盘", labelByUrl["https://pan.quark.cn/s/dd0f1ca48b83"])
        assertEquals("直接下载安装包", labelByUrl["https://example.com/MeloCap-Setup-2.1.0-x64.exe"])
        assertEquals("GitHub 发布页", labelByUrl["https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v2.1.0"])
        assertTrue(info.message.length <= 2000)
        assertFalse(resolved.any { it.url.contains("…") })

        val shortRaw = """
            {
              "tag_name": "v2.1.1",
              "name": "MeloCap v2.1.1",
              "html_url": "https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v2.1.1",
              "draft": false,
              "prerelease": false,
              "body": "__重要提示__：百度链接 https://pan.baidu.com/s/1abc__def__ghi?pwd=m56u"
            }
        """.trimIndent()
        val shortInfo = parseGitHubReleaseApi(shortRaw)
        assertNotNull(shortInfo)
        requireNotNull(shortInfo)
        assertTrue(shortInfo.message.contains("重要提示"))
        assertFalse(shortInfo.message.contains("__重要提示__"))
        assertTrue(shortInfo.message.contains("https://pan.baidu.com/s/1abc__def__ghi?pwd=m56u"))
    }

    @Test
    fun `截断边界落在 URL 中间时不产生残缺链接且保留完整底部按钮`() {
        val prefix = "甲".repeat(1985)
        val targetUrl = "https://pan.baidu.com/s/1oK6KJfpPS1b7wVc_Wnevjg?pwd=m56u"
        val raw = """
            {
              "tag_name": "v2.1.2",
              "name": "MeloCap v2.1.2",
              "html_url": "https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v2.1.2",
              "draft": false,
              "prerelease": false,
              "body": "$prefix\n- **百度**：$targetUrl"
            }
        """.trimIndent()
        val info = parseGitHubReleaseApi(raw)
        assertNotNull(info)
        requireNotNull(info)
        assertFalse("Truncated message must not contain partial URL", info.message.contains("https://pan.baidu"))
        val resolved = info.resolvedLinks()
        assertFalse("Resolved links must not contain truncated ellipsis URL: $resolved", resolved.any { it.url.contains("…") })
        assertTrue(resolved.any { it.label == "百度" && it.url == targetUrl })
    }

    @Test
    fun `支持 Markdown 括号 URL、反引号包裹、弯引号、省略号与默认端口大小写去重`() {
        val mdWithParens = parseUpdateMessageSegments("说明：[维基](https://en.wikipedia.org/wiki/Foo_(bar)) 完")
        assertEquals(
            listOf(
                UpdateMessageSegment.PlainText("说明："),
                UpdateMessageSegment.Link("维基", "https://en.wikipedia.org/wiki/Foo_(bar)", "维基"),
                UpdateMessageSegment.PlainText(" 完"),
            ),
            mdWithParens,
        )

        val wrappedText = "请用 `https://pan.quark.cn/s/dd0f1ca48b83` 或 “HTTPS://pan.quark.cn:443/s/dd0f1ca48b83/” — 详见 https://example.com/a…"
        val extracted = extractUpdateLinksFromText(wrappedText)
        assertEquals(
            listOf(
                UpdateLink("夸克网盘", "https://pan.quark.cn/s/dd0f1ca48b83"),
                UpdateLink("example.com", "https://example.com/a"),
            ),
            extracted,
        )
    }

    @Test
    fun `version_json 含非法 downloadUrl 时 primaryUrl 安全回退至合法链接`() {
        val raw = """
            {
              "versionCode": 5,
              "versionName": "v2.3",
              "downloadUrl": "javascript:alert(1)",
              "assetDownloadUrl": "file:///C:/evil.exe",
              "videoUrl": "https://space.bilibili.com/1366321010"
            }
        """.trimIndent()
        val info = parseRemoteUpdateInfo(raw)
        assertNotNull(info)
        requireNotNull(info)
        assertEquals("", info.downloadUrl)
        assertEquals("", info.assetDownloadUrl)
        assertFalse(info.isDownloadAction)
        assertEquals("https://space.bilibili.com/1366321010", info.primaryUrl)
    }
}
