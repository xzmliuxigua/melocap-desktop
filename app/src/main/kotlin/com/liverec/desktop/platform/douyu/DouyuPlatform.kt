package com.liverec.desktop.platform.douyu

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.HttpStatusException
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.SecureRandom

/**
 * 斗鱼直播取流。
 */
class DouyuPlatform(
    private val client: OkHttpClient = Http.client,
) : LivePlatform {

    override val id: PlatformId = PlatformId.DOUYU

    override val qualityOptions: List<QualityOption> =
        listOf(QualityOption(QUALITY_AUTO, "自动（最高可用）")) + DOUYU_QUALITY_LADDER

    override suspend fun normalizeRoomId(input: String): String? = normalizeDouyuRoomId(input)

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        try {
            val text = getText(betardUrl(roomId))
            val info = parseRoomInfo(text)
            when {
                info != null -> if (info.isLiving) LiveState.Living() else LiveState.Offline
                !text.trimStart().startsWith("{") ->
                    LiveState.Failure("betard 响应非 JSON（可能被拦截，响应 ${text.length} 字节）")
                else -> {
                    val errorCode = runCatching {
                        org.json.JSONObject(text).optInt("error", 0)
                    }.getOrDefault(0)
                    if (errorCode == 0) LiveState.Failure("betard 缺少房间数据")
                    else LiveState.Unavailable("房间 $roomId 不存在")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            when (e.code) {
                429 -> LiveState.RateLimited()
                404 -> LiveState.Unavailable("房间 $roomId 不存在")
                else -> LiveState.Failure("HTTP ${e.code}", e)
            }
        } catch (e: IOException) {
            LiveState.Failure("网络异常：${e.message}", e)
        } catch (e: Exception) {
            LiveState.Failure("查询失败：${e.message}", e)
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo =
        withContext(Dispatchers.IO) {
            val did = processDid

            // ── ① getEncryption ──────────────────────────────────────────────
            val encCall = get("$DOUYU_WEB_BASE$DOUYU_ENCRYPTION_PATH?did=$did")
            val encText = encCall.first
            val tt = serverSeconds(encCall.second)
            val enc = parseEncryption(encText)
                ?: throw IOException("getEncryption 响应解析失败（前 120 字符）：${encText.take(120)}")

            // ── ② 签名 ──────────────────────────────────────────────────────
            val auth = douyuAuth(
                randStr = enc.randStr,
                key = enc.key,
                encTime = enc.encTime,
                isSpecial = enc.isSpecial,
                rid = roomId,
                tt = tt,
            )

            // ── ③ getH5PlayV1 ───────────────────────────────────────────────
            val form = FormBody.Builder()
                .add("enc_data", enc.encData)
                .add("tt", tt.toString())
                .add("did", did)
                .add("auth", auth)
                .add("rate", (quality ?: 0).toString())
                .build()

            val playText = try {
                post("$DOUYU_WEB_BASE$DOUYU_PLAY_PATH/$roomId", form)
            } catch (e: HttpStatusException) {
                throw when (e.code) {
                    403 -> IOException(
                        "斗鱼鉴权失败（HTTP 403）：enc_data 已过期（约 10 分钟），" +
                            "或两次调用的 UA/did 不一致",
                        e,
                    )
                    502 -> IOException("斗鱼返回 502（通常是缺 enc_data）", e)
                    else -> IOException("取流请求失败 HTTP ${e.code}", e)
                }
            }

            when (val result = parsePlayResponse(playText)) {
                is DouyuPlayResult.Ok -> {
                    AppLog.i(
                        TAG,
                        "取流成功：请求档位 ${quality ?: "自动(0)"}，" +
                            "服务端实际给到 ${result.stream.rate}" +
                            "（${douyuQualityLabel(result.stream.rate) ?: "未收录的档位码"}）",
                    )
                    StreamInfo(
                        url = result.stream.url,
                        format = StreamFormat.FLV,
                        headers = mapOf("User-Agent" to DOUYU_UA),
                        expiresAtMillis = enc.expireAtSeconds * 1000L,
                        qualityLabel = douyuQualityLabel(result.stream.rate),
                        roomTitle = null,
                        anchorName = null,
                    )
                }

                is DouyuPlayResult.Unavailable ->
                    throw StreamNotAvailableException(result.reason)

                is DouyuPlayResult.ApiError ->
                    throw IOException("取流失败 error=${result.error}：${result.reason}")
            }
        }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        try {
            val info = parseRoomInfo(getText(betardUrl(roomId)))
            RoomInfo(
                title = info?.roomName,
                anchorName = info?.nickname,
                avatarUrl = info?.avatarUrl,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun betardUrl(roomId: String): String = "$DOUYU_WEB_BASE/betard/$roomId"

    private fun get(url: String): Pair<String, Headers> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DOUYU_UA)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            return response.body?.string().orEmpty() to response.headers
        }
    }

    private fun getText(url: String): String = get(url).first

    private fun post(url: String, form: FormBody): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DOUYU_UA)
            .post(form)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            return response.body?.string().orEmpty()
        }
    }

    private companion object {
        const val TAG = "Douyu"
    }
}

private fun serverSeconds(headers: Headers): Long {
    val fromHeader = headers.getDate("Date")?.time
    if (fromHeader != null) return fromHeader / 1000L

    AppLog.w("Douyu", "响应里没有 Date 头，退回本机时钟算 tt（容差 ±600 秒）")
    return System.currentTimeMillis() / 1000L
}

private val processDid: String by lazy {
    val bytes = ByteArray(16)
    SecureRandom().nextBytes(bytes)
    bytes.joinToString("") { "%02x".format(it) }
}
