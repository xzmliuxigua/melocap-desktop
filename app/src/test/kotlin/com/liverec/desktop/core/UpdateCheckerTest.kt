package com.liverec.desktop.core

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UpdateCheckerTest {

    private val checker = UpdateChecker()

    @Test
    fun `云端 versionCode 大于本地时返回 HasUpdate`() {
        val remote = RemoteUpdateInfo(
            versionCode = 2,
            versionName = "v1.1",
            title = "发现新版本",
            message = "更新内容",
            videoUrl = "https://b23.tv/demo",
        )
        val result = checker.evaluateUpdate(remote, currentVersionCode = 1)
        assertTrue(result is UpdateCheckResult.HasUpdate)
        val info = (result as UpdateCheckResult.HasUpdate).info
        assertEquals(2, info.versionCode)
        assertFalse(info.forceUpdate)
    }

    @Test
    fun `云端 versionCode 等于或小于本地时返回 AlreadyLatest`() {
        val equal = RemoteUpdateInfo(versionCode = 1, versionName = "v1.0")
        assertEquals(
            UpdateCheckResult.AlreadyLatest,
            checker.evaluateUpdate(equal, currentVersionCode = 1),
        )

        val lower = RemoteUpdateInfo(versionCode = 1, versionName = "v1.0")
        assertEquals(
            UpdateCheckResult.AlreadyLatest,
            checker.evaluateUpdate(lower, currentVersionCode = 2),
        )
    }

    @Test
    fun `本地版本低于 minSupportedCode 时自动升格为强更`() {
        val remote = RemoteUpdateInfo(
            versionCode = 3,
            versionName = "v1.2",
            minSupportedCode = 2,
            forceUpdate = false,
        )
        val result = checker.evaluateUpdate(remote, currentVersionCode = 1)
        assertTrue(result is UpdateCheckResult.HasUpdate)
        assertTrue((result as UpdateCheckResult.HasUpdate).info.forceUpdate)
    }

    @Test
    fun `空 URL 直接返回 Failed 不发请求`() = runTest {
        val result = checker.checkForUpdate(url = "   ", currentVersionCode = 1)
        assertTrue(result is UpdateCheckResult.Failed)
    }

    @Test
    fun `HTTP 200 返回新版本 JSON 时正确解析并返回 HasUpdate`() = runTest {
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val json = """
                        {
                          "versionCode": 5,
                          "versionName": "v1.5",
                          "title": "新版本发布",
                          "message": "支持自动更新推送",
                          "videoUrl": "https://www.bilibili.com/video/BV1test"
                        }
                    """.trimIndent()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(json.toResponseBody("application/json".toMediaType()))
                        .build()
                },
            )
            .build()

        val result = UpdateChecker(fakeClient).checkForUpdate(
            url = "https://example.com/liverec/version.json",
            currentVersionCode = 1,
        )
        assertTrue(result is UpdateCheckResult.HasUpdate)
        val info = (result as UpdateCheckResult.HasUpdate).info
        assertEquals(5, info.versionCode)
        assertEquals("v1.5", info.versionName)
        assertEquals("https://www.bilibili.com/video/BV1test", info.videoUrl)
    }

    @Test
    fun `HTTP 404 或网络异常时静默返回 Failed 不抛崩溃`() = runTest {
        val notFoundClient = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                },
            )
            .build()

        val res404 = UpdateChecker(notFoundClient).checkForUpdate(
            url = "https://example.com/liverec/version.json",
            currentVersionCode = 1,
        )
        assertEquals(UpdateCheckResult.Failed("HTTP 404"), res404)

        val brokenClient = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor {
                    throw IOException("Network unreachable")
                },
            )
            .build()

        val resIo = UpdateChecker(brokenClient).checkForUpdate(
            url = "https://example.com/liverec/version.json",
            currentVersionCode = 1,
        )
        assertEquals(UpdateCheckResult.Failed("网络请求失败"), resIo)
    }

    @Test
    fun `GitHub API 返回 403 限流时自动回退免限流发布页接口并识别新版本`() = runTest {
        val requestedUrls = mutableListOf<String>()
        val fallbackClient = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val url = chain.request().url.toString()
                    requestedUrls += url
                    when {
                        url == UpdateChecker.GITHUB_API_LATEST_URL -> Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(403)
                            .message("Forbidden")
                            .body("""{"message":"API rate limit exceeded"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                        url == UpdateChecker.GITHUB_WEB_LATEST_URL -> Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"id":487803004,"tag_name":"v1.0.1"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                        else -> error("Unexpected URL: $url")
                    }
                },
            )
            .build()

        val result = UpdateChecker(fallbackClient).checkForUpdate(
            currentVersionCode = 1,
            currentVersionName = "1.0.0",
        )
        assertEquals(
            listOf(UpdateChecker.GITHUB_API_LATEST_URL, UpdateChecker.GITHUB_WEB_LATEST_URL),
            requestedUrls,
        )
        assertTrue(result is UpdateCheckResult.HasUpdate)
        val info = (result as UpdateCheckResult.HasUpdate).info
        assertEquals("v1.0.1", info.versionName)
        assertTrue(info.isDownloadAction)
        assertEquals("https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v1.0.1", info.primaryUrl)
    }

    @Test
    fun `GitHub 发布页回退接口返回当前版本时判定为 AlreadyLatest`() = runTest {
        val sameClient = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val url = chain.request().url.toString()
                    if (url == UpdateChecker.GITHUB_API_LATEST_URL) {
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(403)
                            .message("Forbidden")
                            .body("".toResponseBody("application/json".toMediaType()))
                            .build()
                    } else {
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"id":487803004,"tag_name":"v1.0.0"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                },
            )
            .build()

        val result = UpdateChecker(sameClient).checkForUpdate(
            currentVersionCode = 1,
            currentVersionName = "1.0.0",
        )
        assertEquals(UpdateCheckResult.AlreadyLatest, result)
    }

    @Test
    fun `GitHub Release 语义版本比较与通知去重编码准确`() {
        val remoteNew = RemoteUpdateInfo(
            versionCode = 0,
            versionName = "v1.2.0",
            downloadUrl = "https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v1.2.0",
        )
        assertTrue(checker.evaluateUpdate(remoteNew, currentVersionCode = 1, currentVersionName = "1.0.9") is UpdateCheckResult.HasUpdate)
        assertEquals(
            UpdateCheckResult.AlreadyLatest,
            checker.evaluateUpdate(remoteNew, currentVersionCode = 1, currentVersionName = "1.2.0"),
        )
        assertTrue(semVerToNotificationCode("v1.0.1") > semVerToNotificationCode("v1.0.0"))
        assertTrue(semVerToNotificationCode("v1.2.0") > semVerToNotificationCode("v1.0.9"))
    }
}
