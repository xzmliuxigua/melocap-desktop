package com.liverec.desktop.platform.douyin

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.sanitizeHttpCookieHeader
import com.liverec.desktop.platform.CredentialCheck
import com.liverec.desktop.platform.HttpStatusException
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.recorder.FlvReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal const val REAL_ORIGIN_PROBE_CONNECT_SECONDS = 3L
internal const val REAL_ORIGIN_PROBE_READ_SECONDS = 5L
internal const val REAL_ORIGIN_PROBE_TIMEOUT_MILLIS = 5_000L
internal const val REAL_ORIGIN_PROBE_MAX_BYTES = 4L * 1024L * 1024L

internal sealed interface RealOriginProbeResult {
    data class HasVideo(val bytesRead: Long) : RealOriginProbeResult
    data class Failure(val reason: String) : RealOriginProbeResult
}

/**
 * `real_origin` 预检失败的房间级 10 分钟短期退避表，避免重复试探不可用流。
 */
internal object DouyinRealOriginBackoff {
    const val BACKOFF_MILLIS = 10 * 60 * 1000L
    private const val MAX_ENTRIES = 128

    private val lock = Any()
    private val failedAt = LinkedHashMap<String, Long>(MAX_ENTRIES, 0.75f, true)

    fun isBackedOff(roomId: String, nowMillis: Long): Boolean = synchronized(lock) {
        val at = failedAt[roomId] ?: return false
        val elapsed = nowMillis - at
        if (elapsed < 0L || elapsed >= BACKOFF_MILLIS) {
            failedAt.remove(roomId)
            return false
        }
        true
    }

    fun recordFailure(roomId: String, nowMillis: Long) = synchronized(lock) {
        failedAt[roomId] = nowMillis
        while (failedAt.size > MAX_ENTRIES) {
            val oldest = failedAt.keys.firstOrNull() ?: break
            failedAt.remove(oldest)
        }
    }

    fun clear(roomId: String? = null) = synchronized(lock) {
        if (roomId == null) {
            failedAt.clear()
        } else {
            failedAt.remove(roomId)
        }
    }
}

private class ProbeByteLimitException(message: String) : IOException(message)

private class ByteLimitSource(
    delegate: Source,
    private val maxBytes: Long,
) : ForwardingSource(delegate) {
    var bytesRead: Long = 0L
        private set

    override fun read(sink: Buffer, byteCount: Long): Long {
        val remaining = maxBytes - bytesRead
        if (remaining <= 0L) {
            throw ProbeByteLimitException("读取超过预检上限（$maxBytes 字节）仍未见到视频帧")
        }
        val n = super.read(sink, minOf(byteCount, remaining))
        if (n > 0L) bytesRead += n
        return n
    }
}

/**
 * 抖音 CDN 拉流请求头：仅含 `User-Agent` 与 `Referer`，严禁附带任何 `Cookie`。
 */
internal fun douyinCdnHeaders(): Map<String, String> = mapOf(
    "User-Agent" to DOUYIN_UA,
    "Referer" to DOUYIN_REFERER,
)

/**
 * 仅针对 `ao` 派生 `real_origin` 的首视频帧安全预检：
 * - 短超时 client（connect=3s, read=5s, 总预算 ≤ 5s, 读取上限 4MB）；
 * - 仅带 `User-Agent` + `Referer`，严格不带 `Cookie`；
 * - 复用 `FlvReader` 校验 FLV 文件头并扫描直到见到首个视频 tag 即刻 `call.cancel()` 放行；
 * - 非 200、超时无视频帧（纯音频）、EOF 或非 FLV 均返回 [RealOriginProbeResult.Failure]。
 */
internal fun probeDouyinRealOrigin(
    client: OkHttpClient,
    url: String,
    headers: Map<String, String> = douyinCdnHeaders(),
    maxProbeMillis: Long = REAL_ORIGIN_PROBE_TIMEOUT_MILLIS,
    maxBytes: Long = REAL_ORIGIN_PROBE_MAX_BYTES,
): RealOriginProbeResult {
    val safeTimeoutMs = maxProbeMillis.coerceAtLeast(100L)
    val connectMs = minOf(TimeUnit.SECONDS.toMillis(REAL_ORIGIN_PROBE_CONNECT_SECONDS), safeTimeoutMs)
    val readMs = minOf(TimeUnit.SECONDS.toMillis(REAL_ORIGIN_PROBE_READ_SECONDS), safeTimeoutMs)

    val probeClient = client.newBuilder()
        .connectTimeout(connectMs, TimeUnit.MILLISECONDS)
        .readTimeout(readMs, TimeUnit.MILLISECONDS)
        .callTimeout(safeTimeoutMs, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    val requestBuilder = Request.Builder().url(url)
    for ((k, v) in headers) {
        if (!k.equals("Cookie", ignoreCase = true)) {
            requestBuilder.header(k, v)
        }
    }
    val call = probeClient.newCall(requestBuilder.build())
    val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(safeTimeoutMs)

    try {
        call.execute().use { response ->
            if (response.code != 200) {
                call.cancel()
                return RealOriginProbeResult.Failure("HTTP ${response.code}")
            }
            val body = response.body ?: run {
                call.cancel()
                return RealOriginProbeResult.Failure("空响应体")
            }
            val limited = ByteLimitSource(body.source(), maxBytes)
            val reader = FlvReader(limited.buffer())
            reader.readFileHeader()

            while (true) {
                if (System.nanoTime() > deadlineNanos) {
                    call.cancel()
                    return RealOriginProbeResult.Failure("预检超时（${safeTimeoutMs}ms）未见到视频帧")
                }
                val tag = reader.readTag() ?: run {
                    call.cancel()
                    return RealOriginProbeResult.Failure("流结束（EOF）前未见到视频帧")
                }
                if (tag.isVideo && tag.data.isNotEmpty()) {
                    call.cancel()
                    return RealOriginProbeResult.HasVideo(bytesRead = limited.bytesRead)
                }
            }
        }
    } catch (e: CancellationException) {
        call.cancel()
        throw e
    } catch (e: Exception) {
        call.cancel()
        return RealOriginProbeResult.Failure(e.message ?: e.javaClass.simpleName)
    }
}

/**
 * 抖音直播取流。
 *
 * 主路径是 HTML SSR（支持 React Flight 跨片解引用与 `stream_data` 全量解析），
 * 缺失原画或完整 `stream_data` 时自动补调 `reflow/info`。
 */
class DouyinPlatform internal constructor(
    private val client: OkHttpClient,
    private val nowMillis: () -> Long,
    private val cookieProvider: () -> String?,
    private val realOriginProbeTimeoutMillis: Long,
    private val realOriginProbeMaxBytes: Long,
    private val realOriginProber: (
        OkHttpClient,
        String,
        Map<String, String>,
        Long,
        Long,
    ) -> RealOriginProbeResult,
) : LivePlatform {

    constructor(client: OkHttpClient = Http.client) : this(
        client = client,
        nowMillis = System::currentTimeMillis,
        cookieProvider = ::defaultDouyinUserCookie,
        realOriginProbeTimeoutMillis = REAL_ORIGIN_PROBE_TIMEOUT_MILLIS,
        realOriginProbeMaxBytes = REAL_ORIGIN_PROBE_MAX_BYTES,
        realOriginProber = ::probeDouyinRealOrigin,
    )

    override val id: PlatformId = PlatformId.DOUYIN

    override val qualityOptions: List<QualityOption> =
        listOf(QualityOption(QUALITY_AUTO, "自动（最高可用）")) + DOUYIN_QUALITY_LADDER

    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        resolveDouyinRoomId(
            input,
            { url -> douyinRedirectLocation(client, url) },
            { url -> douyinLandingHtml(client, url) },
        )
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        try {
            when (val room = roomOf(roomId)) {
                null -> LiveState.Failure("抖音页面解析失败：房间 $roomId")
                else -> if (room.isLiving) {
                    LiveState.Living(liveSessionId = room.roomId?.takeIf { it.isNotBlank() })
                } else {
                    LiveState.Offline
                }
            }
        } catch (e: DouyinBlockedException) {
            AppLog.w(DOUYIN_LOG_TAG, "房间 $roomId 被风控：响应是 HTTP 200 但 body 为空")
            LiveState.RateLimited()
        } catch (e: HttpStatusException) {
            if (e.code == 429 || e.code == 444) LiveState.RateLimited()
            else LiveState.Failure("HTTP ${e.code}", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            LiveState.Failure("网络异常：${e.message}", e)
        } catch (e: Exception) {
            LiveState.Failure("查询失败：${e.message}", e)
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo =
        withContext(Dispatchers.IO) {
            val room = roomOf(roomId, forStream = true)
                ?: throw IOException("抖音页面解析失败：房间 $roomId（解析不出来不等于下播，不要停录）")

            if (!room.isLiving) {
                throw StreamNotAvailableException(
                    "房间 $roomId 没有在播（status=${room.status}, isReplay=${room.isReplay}, " +
                        "finishReason=${room.finishReason}, finishTime=${room.finishTime}, lastPingTime=${room.lastPingTime}）",
                )
            }

            val candidates = rankDouyinStreamCandidates(room, quality)
            if (candidates.isEmpty()) {
                throw StreamNotAvailableException("房间 $roomId 在播但没有可用的流地址")
            }

            val cdnHeaders = douyinCdnHeaders()
            val picked = selectVerifiedCandidate(roomId, candidates, cdnHeaders)
                ?: throw StreamNotAvailableException("房间 $roomId 所有候选流均不可用")

            val qualityLabel = picked.level?.let(::douyinQualityLabel)
            val sourceDesc = buildString {
                append(picked.origin.logName)
                if (picked.isBackup) append(":backup")
            }

            AppLog.i(
                DOUYIN_LOG_TAG,
                "取流成功：room=$roomId req=${quality ?: "auto"} " +
                    "source=$sourceDesc sdk_key=${picked.key} label=${qualityLabel ?: "未知"} " +
                    "format=${picked.format} vbitrate=${picked.sdkParams.vbitrate} " +
                    "VCodec=${picked.sdkParams.vCodec ?: "-"} " +
                    "resolution=${picked.sdkParams.resolution ?: "-"} " +
                    "roomSource=${room.source.name.lowercase()} candidates=${candidates.size}",
            )

            StreamInfo(
                url = picked.url,
                format = picked.format,
                headers = cdnHeaders,
                expiresAtMillis = parseDouyinExpiresAtMillis(picked.url),
                qualityLabel = qualityLabel,
                roomTitle = room.title,
                anchorName = room.nickname,
            )
        }

    private fun selectVerifiedCandidate(
        roomId: String,
        candidates: List<DouyinStreamCandidate>,
        cdnHeaders: Map<String, String>,
    ): DouyinStreamCandidate? {
        val now = nowMillis()
        val backedOff = DouyinRealOriginBackoff.isBackedOff(roomId, now)
        var triedRealOrigin = false
        var realOriginSucceeded = false

        for (candidate in candidates) {
            if (!candidate.isRealOriginDerived) {
                if (triedRealOrigin && !realOriginSucceeded) {
                    DouyinRealOriginBackoff.recordFailure(roomId, nowMillis())
                }
                return candidate
            }

            if (backedOff) continue

            triedRealOrigin = true
            when (
                val verdict = realOriginProber(
                    client,
                    candidate.url,
                    cdnHeaders,
                    realOriginProbeTimeoutMillis,
                    realOriginProbeMaxBytes,
                )
            ) {
                is RealOriginProbeResult.HasVideo -> {
                    realOriginSucceeded = true
                    AppLog.i(
                        DOUYIN_LOG_TAG,
                        "real_origin 首视频帧预检通过：room=$roomId backup=${candidate.isBackup} " +
                            "bytesRead=${verdict.bytesRead}",
                    )
                    return candidate
                }
                is RealOriginProbeResult.Failure -> {
                    AppLog.w(
                        DOUYIN_LOG_TAG,
                        "real_origin 首视频帧预检失败，回退下一候选：room=$roomId " +
                            "backup=${candidate.isBackup} reason=${verdict.reason}",
                    )
                }
            }
        }

        if (triedRealOrigin && !realOriginSucceeded) {
            DouyinRealOriginBackoff.recordFailure(roomId, nowMillis())
        }
        return null
    }

    override suspend fun verifyCredential(): CredentialCheck = withContext(Dispatchers.IO) {
        val cookie = cookieProvider()?.let(::sanitizeHttpCookieHeader)
            ?: return@withContext CredentialCheck.NotSet

        if (!hasDouyinLoginSessionCookie(cookie)) {
            if (cookieContainsTtwid(cookie)) {
                AppLog.i(
                    DOUYIN_LOG_TAG,
                    "抖音 Cookie 仅含匿名 ttwid，缺少登录会话字段（sessionid/sessionid_ss/sid_tt），判定为未登录",
                )
            } else {
                AppLog.i(
                    DOUYIN_LOG_TAG,
                    "抖音 Cookie 缺少登录会话字段（sessionid/sessionid_ss/sid_tt），判定为未登录",
                )
            }
            return@withContext CredentialCheck.NotLoggedIn
        }

        try {
            val request = Request.Builder()
                .url(DOUYIN_VERIFY_URL)
                .header("User-Agent", DOUYIN_UA)
                .header("Referer", DOUYIN_REFERER)
                .header("Accept", "application/json, text/plain, */*")
                .header("Cookie", cookie)
                .build()

            client.newCall(request).execute().use { response ->
                if (response.code == 401) return@withContext CredentialCheck.NotLoggedIn
                if (!response.isSuccessful) return@withContext CredentialCheck.Failed("HTTP ${response.code}")
                val body = response.body?.string().orEmpty()
                if (body.isEmpty()) {
                    return@withContext CredentialCheck.Failed("抖音返回空响应（可能触发风控）")
                }
                parseDouyinVerifyResponse(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            if (e.code == 401) CredentialCheck.NotLoggedIn
            else CredentialCheck.Failed("HTTP ${e.code}")
        } catch (e: IOException) {
            CredentialCheck.Failed("网络异常：${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            CredentialCheck.Failed("验证失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        try {
            roomOf(roomId)?.let { RoomInfo(title = it.title, anchorName = it.nickname, avatarUrl = it.avatarUrl) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun roomOf(roomId: String, forStream: Boolean = false): DouyinRoom? =
        loadDouyinRoom(
            client = client,
            roomId = roomId,
            forStream = forStream,
            nowMillis = nowMillis,
            cookieProvider = cookieProvider,
        )
}

/**
 * 风控：`HTTP 200` + 空 body。
 */
internal class DouyinBlockedException(message: String) : IOException(message)

private const val DOUYIN_VERIFY_URL = "$DOUYIN_LIVE_BASE/webcast/user/me/?aid=6383&live_id=1"

private val DOUYIN_LOGIN_SESSION_KEYS = setOf(
    "sessionid",
    "sessionid_ss",
    "sid_tt",
    "sid_guard",
    "uid_tt",
)

internal fun hasDouyinLoginSessionCookie(cookie: String?): Boolean {
    val text = cookie?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    for (segment in text.split(';')) {
        val eq = segment.indexOf('=')
        if (eq <= 0) continue
        val key = segment.substring(0, eq).trim().lowercase()
        if (key !in DOUYIN_LOGIN_SESSION_KEYS) continue
        val value = segment.substring(eq + 1).trim().removeSurrounding("\"").trim()
        if (value.isNotEmpty()) return true
    }
    return false
}

internal fun parseDouyinVerifyResponse(text: String): CredentialCheck {
    val json = runCatching { JSONObject(text) }.getOrNull()
        ?: return CredentialCheck.Failed("抖音响应非 JSON（可能被拦截）")

    val statusCode = when {
        json.has("status_code") && !json.isNull("status_code") -> json.optInt("status_code", -1)
        json.has("code") && !json.isNull("code") -> json.optInt("code", -1)
        else -> -1
    }
    val data = json.optJSONObject("data")
    val msg = data?.optString("prompts")?.takeIf { it.isNotBlank() }
        ?: data?.optString("message")?.takeIf { it.isNotBlank() }
        ?: json.optString("message").trim()

    if (statusCode == 0) {
        val user = data?.optJSONObject("user") ?: data
        val who = user?.optString("nickname")?.trim()?.takeIf { it.isNotEmpty() }
            ?: user?.optString("screen_name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: user?.optString("display_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: user?.optString("id_str")?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
            ?: user?.optLong("id", 0L)?.takeIf { it > 0L }?.let { "UID $it" }
        if (who == null && ("login" in msg.lowercase() || "登录" in msg)) {
            return CredentialCheck.NotLoggedIn
        }
        return CredentialCheck.Valid(who = who)
    }

    if (statusCode == 20003 || statusCode == 8 || statusCode == 401 ||
        "login" in msg.lowercase() || "登录" in msg
    ) {
        return CredentialCheck.NotLoggedIn
    }

    return CredentialCheck.Failed(
        buildString {
            append("抖音返回 status_code=").append(statusCode)
            if (msg.isNotEmpty()) append("：").append(msg)
        },
    )
}
