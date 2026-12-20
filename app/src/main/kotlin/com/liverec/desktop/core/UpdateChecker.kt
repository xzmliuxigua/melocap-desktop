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
private const val MAX_RELEASE_MESSAGE_CHARS = 420

/**
 * 远程更新信息（兼容 GitHub Releases 与历史 `version.json`）。
 *
 * - [versionCode]：历史 `version.json` 比较字段（正整数，单调递增）；GitHub Release 为 `0`，改用 [versionName] 语义版本比较。
 * - [versionName]：展示给用户看的版本号（如 `v1.0.1`）。
 * - [downloadUrl]：发布页或下载页地址（GitHub Release 时优先使用）。
 * - [assetDownloadUrl]：直接指向 `.exe` 安装包的资源链接（仅作附加信息）。
 * - [minSupportedCode]：最低兼容版本；仅对 `versionCode > 0` 的配置生效。
 */
data class RemoteUpdateInfo(
    val versionCode: Int,
    val versionName: String = "",
    val title: String = DEFAULT_UPDATE_TITLE,
    val message: String = "",
    val videoUrl: String = "",
    val downloadUrl: String = "",
    val assetDownloadUrl: String = "",
    val minSupportedCode: Int = 1,
    val forceUpdate: Boolean = false,
) {
    val primaryUrl: String get() = downloadUrl.ifBlank { videoUrl }
    val isDownloadAction: Boolean get() = downloadUrl.isNotBlank()
}

sealed interface UpdateCheckResult {
    data class HasUpdate(val info: RemoteUpdateInfo) : UpdateCheckResult
    data object AlreadyLatest : UpdateCheckResult
    data class Failed(val reason: String) : UpdateCheckResult
}

/**
 * 解析语义化版本号（如 `v1.0.1`、`1.2.0-beta.1` -> `[1, 0, 1]`）。
 */
internal fun parseSemVer(raw: String): List<Int>? {
    val cleaned = raw.trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('-')
        .substringBefore('+')
        .trim()
    if (cleaned.isEmpty()) return null
    val parts = cleaned.split('.')
    if (parts.isEmpty() || parts.size > 4) return null
    val nums = ArrayList<Int>(parts.size)
    for (part in parts) {
        if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
        val n = part.toIntOrNull() ?: return null
        nums += n
    }
    return nums
}

/**
 * 比较两个语义化版本号；返回值 > 0 表示 [remote] 更新，== 0 表示一致，< 0 表示更旧，null 表示无法解析。
 */
internal fun compareSemVer(remote: String, current: String): Int? {
    val r = parseSemVer(remote) ?: return null
    val c = parseSemVer(current) ?: return null
    val maxLen = maxOf(r.size, c.size)
    for (i in 0 until maxLen) {
        val rv = r.getOrElse(i) { 0 }
        val cv = c.getOrElse(i) { 0 }
        if (rv != cv) return rv.compareTo(cv)
    }
    return 0
}

/**
 * 将 `major.minor.patch` 转为可持久化的单调递增整数，供静默弹窗「已提醒」去重使用。
 */
internal fun semVerToNotificationCode(versionName: String): Int {
    val parts = parseSemVer(versionName) ?: return 0
    val major = parts.getOrElse(0) { 0 }.coerceIn(0, 2000)
    val minor = parts.getOrElse(1) { 0 }.coerceIn(0, 999)
    val patch = parts.getOrElse(2) { 0 }.coerceIn(0, 999)
    return major * 1_000_000 + minor * 1_000 + patch
}

private fun summarizeReleaseBody(raw: String): String {
    if (raw.isBlank()) return ""
    val lines = raw
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .map { line ->
            line.trim()
                .replace(Regex("""^#{1,6}\s+"""), "")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
        }
        .filter { it.isNotBlank() && !it.startsWith("---") }
    val joined = lines.joinToString("\n").trim()
    return if (joined.length > MAX_RELEASE_MESSAGE_CHARS) {
        joined.take(MAX_RELEASE_MESSAGE_CHARS - 1).trimEnd() + "…"
    } else {
        joined
    }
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
            downloadUrl = obj.optString("downloadUrl", "").trim(),
            assetDownloadUrl = obj.optString("assetDownloadUrl", "").trim(),
            minSupportedCode = obj.optInt("minSupportedCode", 1).coerceAtLeast(1),
            forceUpdate = obj.optBoolean("forceUpdate", false),
        )
    }.getOrNull()
}

/**
 * 解析 GitHub Releases API (`releases/latest`) 响应 JSON。
 */
internal fun parseGitHubReleaseApi(
    raw: String,
    repoSlug: String = UpdateChecker.DEFAULT_GITHUB_REPO,
): RemoteUpdateInfo? {
    if (raw.isBlank()) return null
    return runCatching {
        val obj = JSONObject(raw)
        if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) return null
        val tagName = obj.optString("tag_name", "").trim()
        if (tagName.isBlank() || parseSemVer(tagName) == null) return null

        val releaseName = obj.optString("name", "").trim()
        val body = summarizeReleaseBody(obj.optString("body", ""))
        val htmlUrl = obj.optString("html_url", "").trim()
            .ifBlank { "https://github.com/$repoSlug/releases/tag/$tagName" }

        var exeAssetUrl = ""
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "").trim().lowercase()
                val dl = asset.optString("browser_download_url", "").trim()
                if (name.endsWith(".exe") && dl.isNotBlank()) {
                    exeAssetUrl = dl
                    break
                }
            }
        }

        RemoteUpdateInfo(
            versionCode = 0,
            versionName = tagName,
            title = releaseName.ifBlank { DEFAULT_UPDATE_TITLE },
            message = body,
            downloadUrl = htmlUrl,
            assetDownloadUrl = exeAssetUrl,
        )
    }.getOrNull()
}

/**
 * 解析免 API 限流的 `github.com/<repo>/releases/latest` (`Accept: application/json`) 响应 JSON。
 */
internal fun parseGitHubLatestWebJson(
    raw: String,
    repoSlug: String = UpdateChecker.DEFAULT_GITHUB_REPO,
): RemoteUpdateInfo? {
    if (raw.isBlank()) return null
    return runCatching {
        val obj = JSONObject(raw)
        val tagName = obj.optString("tag_name", "").trim()
        if (tagName.isBlank() || parseSemVer(tagName) == null) return null
        RemoteUpdateInfo(
            versionCode = 0,
            versionName = tagName,
            title = DEFAULT_UPDATE_TITLE,
            message = "",
            downloadUrl = "https://github.com/$repoSlug/releases/tag/$tagName",
        )
    }.getOrNull()
}

/**
 * 轻量级无状态版本更新检查器。
 *
 * 默认先请求 GitHub Releases API 获取完整更新说明与安装包地址；
 * 若共享 IP 触发 API 限流（403/429）或超时，则自动回退至免限流的 `github.com/.../releases/latest` JSON 端点。
 * 遇断网、弱网或解析异常一律静默返回 [UpdateCheckResult.Failed]，不会中断软件运行。
 */
class UpdateChecker(
    private val client: OkHttpClient = defaultOkHttpClient,
) {

    fun evaluateUpdate(
        remoteInfo: RemoteUpdateInfo,
        currentVersionCode: Int,
        currentVersionName: String = AppVersion.NAME,
    ): UpdateCheckResult {
        if (remoteInfo.versionCode > 0) {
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

        val cmp = compareSemVer(remoteInfo.versionName, currentVersionName)
            ?: return UpdateCheckResult.Failed("版本配置解析失败")
        return if (cmp > 0) {
            UpdateCheckResult.HasUpdate(remoteInfo)
        } else {
            UpdateCheckResult.AlreadyLatest
        }
    }

    suspend fun checkForUpdate(
        url: String = DEFAULT_UPDATE_URL,
        currentVersionCode: Int,
        currentVersionName: String = AppVersion.NAME,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        if (url.isBlank()) {
            return@withContext UpdateCheckResult.Failed("未配置更新检查地址")
        }

        if (url == DEFAULT_UPDATE_URL) {
            val apiResult = fetchAndEvaluate(
                url = GITHUB_API_LATEST_URL,
                acceptHeader = "application/vnd.github+json",
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                parser = { body -> parseGitHubReleaseApi(body) },
            )
            if (apiResult !is UpdateCheckResult.Failed) {
                return@withContext apiResult
            }
            AppLog.w(TAG, "GitHub API 检查失败（${apiResult.reason}），正在回退免限流发布页接口…")
            val webResult = fetchAndEvaluate(
                url = GITHUB_WEB_LATEST_URL,
                acceptHeader = "application/json",
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                parser = { body -> parseGitHubLatestWebJson(body) },
            )
            return@withContext if (webResult !is UpdateCheckResult.Failed) webResult else apiResult
        }

        fetchAndEvaluate(
            url = url,
            acceptHeader = "application/json",
            currentVersionCode = currentVersionCode,
            currentVersionName = currentVersionName,
            parser = { body ->
                parseRemoteUpdateInfo(body)
                    ?: parseGitHubReleaseApi(body)
                    ?: parseGitHubLatestWebJson(body)
            },
        )
    }

    private fun fetchAndEvaluate(
        url: String,
        acceptHeader: String,
        currentVersionCode: Int,
        currentVersionName: String,
        parser: (String) -> RemoteUpdateInfo?,
    ): UpdateCheckResult {
        try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", acceptHeader)
                .header("User-Agent", "MeloCap-Desktop/${AppVersion.NAME}")
                .header("Cache-Control", "no-cache")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    AppLog.w(TAG, "检查更新 HTTP 状态码异常：${response.code} ($url)")
                    return UpdateCheckResult.Failed("HTTP ${response.code}")
                }

                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return UpdateCheckResult.Failed("响应内容为空")
                }

                val remoteInfo = parser(body)
                    ?: return UpdateCheckResult.Failed("版本配置解析失败")

                return evaluateUpdate(remoteInfo, currentVersionCode, currentVersionName)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            AppLog.w(TAG, "检查更新网络请求失败：${e.message}")
            return UpdateCheckResult.Failed("网络请求失败")
        } catch (e: Exception) {
            AppLog.w(TAG, "检查更新异常：${e.message}")
            return UpdateCheckResult.Failed("检查更新异常")
        }
    }

    companion object {
        private const val TAG = "UpdateChecker"

        const val DEFAULT_GITHUB_REPO = "xzmliuxigua/melocap-desktop"
        const val GITHUB_REPO_PAGE = "https://github.com/$DEFAULT_GITHUB_REPO"
        const val GITHUB_RELEASES_PAGE = "https://github.com/$DEFAULT_GITHUB_REPO/releases"
        const val GITHUB_API_LATEST_URL = "https://api.github.com/repos/$DEFAULT_GITHUB_REPO/releases/latest"
        const val GITHUB_WEB_LATEST_URL = "https://github.com/$DEFAULT_GITHUB_REPO/releases/latest"
        const val DEFAULT_UPDATE_URL = GITHUB_API_LATEST_URL

        private val defaultOkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
