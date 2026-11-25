package com.liverec.desktop.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal const val DEFAULT_UPDATE_TITLE = "🎉 发现全新版本！"

/**
 * 云端 `version.json` 描述的更新信息。
 *
 * - [versionCode]：核心比较字段（整数，单调递增）。大于本地 `versionCode` 时弹窗提醒。
 * - [versionName]：展示给用户看的版本号（如 `v1.1`）。
 * - [minSupportedCode]：最低兼容版本；本地低于此值时自动视为强提示。
 */
data class RemoteUpdateInfo(
    val versionCode: Int,
    val versionName: String = "",
    val title: String = DEFAULT_UPDATE_TITLE,
    val message: String = "",
    val videoUrl: String = "",
    val minSupportedCode: Int = 1,
    val forceUpdate: Boolean = false,
)

sealed interface UpdateCheckResult {
    data class HasUpdate(val info: RemoteUpdateInfo) : UpdateCheckResult
    data object AlreadyLatest : UpdateCheckResult
    data class Failed(val reason: String) : UpdateCheckResult
}

/**
 * 解析云端返回的 `version.json` 文本。
 *
 * 若 JSON 畸变或缺少有效的正整数 `versionCode`，返回 `null`。
 */
internal fun parseRemoteUpdateInfo(raw: String): RemoteUpdateInfo? {
    if (raw.isBlank()) return null
    return runCatching {
        val obj = JSONObject(raw)
        val code = obj.optInt("versionCode", 0)
        if (code <= 0) return null
        RemoteUpdateInfo(
            versionCode = code,
            versionName = obj.optString("versionName", "").trim(),
            title = obj.optString("title", "").trim().ifBlank { DEFAULT_UPDATE_TITLE },
            message = obj.optString("message", "").trim(),
            videoUrl = obj.optString("videoUrl", "").trim(),
            minSupportedCode = obj.optInt("minSupportedCode", 1).coerceAtLeast(1),
            forceUpdate = obj.optBoolean("forceUpdate", false),
        )
    }.getOrNull()
}

/**
 * 轻量级无状态版本更新检查器。
 *
 * 客户端仅通过干净的对象存储 CDN 链接读取几百字节的 `liverec/version.json`，
 * 不依赖 GitHub API，不暴露源码仓库；遇断网、弱网或超时一律捕获并静默返回 [UpdateCheckResult.Failed]。
 */
class UpdateChecker(
    private val client: OkHttpClient = defaultOkHttpClient,
) {

    fun evaluateUpdate(remoteInfo: RemoteUpdateInfo, currentVersionCode: Int): UpdateCheckResult {
        return if (remoteInfo.versionCode > currentVersionCode) {
            val effectiveForce = remoteInfo.forceUpdate || currentVersionCode < remoteInfo.minSupportedCode
            UpdateCheckResult.HasUpdate(
                if (effectiveForce != remoteInfo.forceUpdate) {
                    remoteInfo.copy(forceUpdate = effectiveForce)
                } else {
                    remoteInfo
                },
            )
        } else {
            UpdateCheckResult.AlreadyLatest
        }
    }

    suspend fun checkForUpdate(
        url: String = DEFAULT_UPDATE_URL,
        currentVersionCode: Int,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        if (url.isBlank()) {
            return@withContext UpdateCheckResult.Failed("未配置更新检查地址")
        }

        try {
            val request = Request.Builder()
                .url(url)
                .header("Cache-Control", "no-cache")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    AppLog.w(TAG, "检查更新 HTTP 状态码异常：${response.code}")
                    return@withContext UpdateCheckResult.Failed("HTTP ${response.code}")
                }

                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@withContext UpdateCheckResult.Failed("响应内容为空")
                }

                val remoteInfo = parseRemoteUpdateInfo(body)
                    ?: return@withContext UpdateCheckResult.Failed("版本配置解析失败")

                evaluateUpdate(remoteInfo, currentVersionCode)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            AppLog.w(TAG, "检查更新网络请求失败：${e.message}")
            UpdateCheckResult.Failed("网络请求失败")
        } catch (e: Exception) {
            AppLog.w(TAG, "检查更新异常：${e.message}")
            UpdateCheckResult.Failed("检查更新异常")
        }
    }

    companion object {
        private const val TAG = "UpdateChecker"

        /** 默认更新配置 CDN 地址（与手机版 `liverec/version.json` 隔离，避免版本号互串）。 */
        const val DEFAULT_UPDATE_URL =
            "https://aaatranslator-1505472964.cos.ap-beijing.myqcloud.com/liverec-desktop/version.json"

        private val defaultOkHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }
}
