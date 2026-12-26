package com.liverec.desktop.platform.douyu

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.sanitizeHttpCookieHeader
import com.liverec.desktop.platform.CredentialCheck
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
import java.util.concurrent.ConcurrentHashMap

/**
 * 斗鱼靓号/短号/字母别名 -> 真实数字 `room_id` 进程级缓存。
 * 供导入、开播检测、取流及弹幕连接共享，避免重复请求移动端落地页。
 */
internal object DouyuRoomAliasCache {
    private const val NEGATIVE_TTL_MILLIS = 10 * 60 * 1000L
    private val map = ConcurrentHashMap<String, String>()
    private val negativeUntil = ConcurrentHashMap<String, Long>()

    fun get(alias: String): String? = map[alias.trim().lowercase()]

    fun put(alias: String, realRoomId: String) {
        val key = alias.trim().lowercase()
        val value = realRoomId.trim()
        if (key.isNotEmpty() && value.isNotEmpty()) {
            map[key] = value
            negativeUntil.remove(key)
        }
    }

    fun isRecentlyUnresolvable(alias: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val key = alias.trim().lowercase()
        val until = negativeUntil[key] ?: return false
        if (nowMillis < until) return true
        negativeUntil.remove(key, until)
        return false
    }

    fun markUnresolvable(alias: String, nowMillis: Long = System.currentTimeMillis()) {
        val key = alias.trim().lowercase()
        if (key.isNotEmpty() && !map.containsKey(key)) {
            negativeUntil[key] = nowMillis + NEGATIVE_TTL_MILLIS
        }
    }

    fun clear() {
        map.clear()
        negativeUntil.clear()
    }
}

/**
 * 斗鱼直播取流。
 */
class DouyuPlatform(
    private val client: OkHttpClient = Http.client,
    private val cookieProvider: () -> String? = { Credentials.cookieFor(PlatformId.DOUYU) },
) : LivePlatform {

    override val id: PlatformId = PlatformId.DOUYU

    override val qualityOptions: List<QualityOption> =
        listOf(QualityOption(QUALITY_AUTO, "自动（最高可用）")) + DOUYU_QUALITY_LADDER

    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        val ref = parseDouyuInputRef(input) ?: return@withContext null
        DouyuRoomAliasCache.get(ref.candidate)?.let { return@withContext it }

        if (ref.isNumeric) {
            try {
                val text = getText(betardUrl(ref.candidate))
                val info = parseRoomInfo(text)
                if (info != null) {
                    if (info.roomId != ref.candidate) {
                        DouyuRoomAliasCache.put(ref.candidate, info.roomId)
                    }
                    return@withContext info.roomId
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.code != 404) {
                    AppLog.w(TAG, "规范化斗鱼房间号 ${ref.candidate} 查询 betard HTTP ${e.code}，尝试反查真实房间号")
                    val resolved = resolveRealRoomIdFromPage(ref.candidate, allowNegativeCache = false)
                    if (resolved != null) {
                        DouyuRoomAliasCache.put(ref.candidate, resolved)
                        return@withContext resolved
                    }
                    // 非 404（如 429/502/503）属于瞬态服务异常，保留合法数字输入避免阻断添加
                    return@withContext ref.candidate
                }
            } catch (e: IOException) {
                // 断网/临时波动时先尝试页面反查，仍失败则保留数字输入避免阻断离线添加
                AppLog.w(TAG, "规范化斗鱼房间号 ${ref.candidate} 网络异常：${e.message}")
                val resolved = resolveRealRoomIdFromPage(ref.candidate, allowNegativeCache = false)
                if (resolved != null) {
                    DouyuRoomAliasCache.put(ref.candidate, resolved)
                    return@withContext resolved
                }
                return@withContext ref.candidate
            }

            // betard 返回非 JSON（靓号常见 1.5KB XHTML 错误页）或 error!=0 时，从移动端/桌面页反查真实 room_id
            val resolved = resolveRealRoomIdFromPage(ref.candidate, allowNegativeCache = false)
            if (resolved != null) {
                DouyuRoomAliasCache.put(ref.candidate, resolved)
                AppLog.i(TAG, "斗鱼靓号 ${ref.candidate} 已反查真实房间号：$resolved")
                return@withContext resolved
            }
            return@withContext null
        }

        // 字母靓号（如 douyu.com/yjj）必须反查到真实数字 room_id
        val resolved = resolveRealRoomIdFromPage(ref.candidate, allowNegativeCache = false)
        if (resolved != null) {
            DouyuRoomAliasCache.put(ref.candidate, resolved)
            AppLog.i(TAG, "斗鱼字母靓号 ${ref.candidate} 已反查真实房间号：$resolved")
            return@withContext resolved
        }
        null
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        val effectiveId = DouyuRoomAliasCache.get(roomId) ?: roomId
        try {
            val (text, info) = fetchBetardOrHeal(originalId = roomId, effectiveId = effectiveId)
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
            var effectiveId = DouyuRoomAliasCache.get(roomId) ?: roomId
            val cookie = cookieHeader()
            val did = extractDouyuDid(cookie) ?: processDid
            val requestedRate = quality?.takeIf { it >= 0 } ?: 0

            // ── ① getEncryption（与 getH5PlayV1 同带 Cookie 与同一 did） ──────
            val encCall = get("$DOUYU_WEB_BASE$DOUYU_ENCRYPTION_PATH?did=$did", cookie = cookie)
            val encText = encCall.first
            val tt = serverSeconds(encCall.second)
            val enc = parseEncryption(encText)
                ?: throw IOException("getEncryption 响应解析失败（前 120 字符）：${encText.take(120)}")

            // ── ② 签名 & ③ getH5PlayV1（若旧配置存了靓号返回 -3 房间不存在，自愈反查真实房号重试一次） ──
            var auth = douyuAuth(
                randStr = enc.randStr,
                key = enc.key,
                encTime = enc.encTime,
                isSpecial = enc.isSpecial,
                rid = effectiveId,
                tt = tt,
            )

            var firstPlayText = postPlay(
                roomId = effectiveId,
                form = buildPlayForm(
                    encData = enc.encData,
                    tt = tt,
                    did = did,
                    auth = auth,
                    rate = requestedRate,
                ),
                cookie = cookie,
            )

            var firstResult = parsePlayResponse(firstPlayText)
            if (firstResult is DouyuPlayResult.Unavailable && firstResult.reason == "房间不存在") {
                val healed = resolveRealRoomIdFromPage(roomId)
                if (healed != null && healed != effectiveId) {
                    DouyuRoomAliasCache.put(roomId, healed)
                    AppLog.i(TAG, "取流自愈：斗鱼靓号 $roomId -> 真实房间号 $healed")
                    effectiveId = healed
                    auth = douyuAuth(
                        randStr = enc.randStr,
                        key = enc.key,
                        encTime = enc.encTime,
                        isSpecial = enc.isSpecial,
                        rid = effectiveId,
                        tt = tt,
                    )
                    firstPlayText = postPlay(
                        roomId = effectiveId,
                        form = buildPlayForm(
                            encData = enc.encData,
                            tt = tt,
                            did = did,
                            auth = auth,
                            rate = requestedRate,
                        ),
                        cookie = cookie,
                    )
                    firstResult = parsePlayResponse(firstPlayText)
                }
            }

            val firstStream = when (firstResult) {
                is DouyuPlayResult.Ok -> firstResult.stream
                is DouyuPlayResult.Unavailable ->
                    throw StreamNotAvailableException(firstResult.reason)
                is DouyuPlayResult.ApiError ->
                    throw IOException("取流失败 error=${firstResult.error}：${firstResult.reason}")
            }

            // ── ④ CDN 避让 scdn：命中 scdn 且有非 scdn 节点时，用同组签名重取一次 ──
            val finalStream = if (isDouyuScdn(firstStream.rtmpCdn)) {
                val targetCdn = pickPreferredNonScdnCdn(firstStream.cdnsWithName)
                if (targetCdn != null) {
                    val retried = try {
                        val retryText = postPlay(
                            roomId = effectiveId,
                            form = buildPlayForm(
                                encData = enc.encData,
                                tt = tt,
                                did = did,
                                auth = auth,
                                rate = requestedRate,
                                cdn = targetCdn,
                            ),
                            cookie = cookie,
                        )
                        when (val retryResult = parsePlayResponse(retryText)) {
                            is DouyuPlayResult.Ok -> retryResult.stream.copy(
                                multirates = retryResult.stream.multirates.ifEmpty { firstStream.multirates },
                                cdnsWithName = retryResult.stream.cdnsWithName.ifEmpty { firstStream.cdnsWithName },
                            )
                            is DouyuPlayResult.Unavailable -> {
                                AppLog.w(TAG, "避让 scdn 重试 cdn=$targetCdn 返回不可用（${retryResult.reason}），保留首次结果")
                                null
                            }
                            is DouyuPlayResult.ApiError -> {
                                AppLog.w(TAG, "避让 scdn 重试 cdn=$targetCdn 失败 error=${retryResult.error}，保留首次结果")
                                null
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.w(TAG, "避让 scdn 重试 cdn=$targetCdn 异常：${e.message}，保留首次结果")
                        null
                    }
                    if (retried != null) {
                        AppLog.i(
                            TAG,
                            "避让 scdn 成功：${firstStream.rtmpCdn} -> ${retried.rtmpCdn ?: targetCdn}",
                        )
                        retried
                    } else {
                        firstStream
                    }
                } else {
                    firstStream
                }
            } else {
                firstStream
            }

            val resolvedLabel = douyuQualityLabel(finalStream.rate, finalStream.multirates)
            val finalUrl = patchDouyuWsExpireUrl(
                url = finalStream.url,
                rtmpCdn = finalStream.rtmpCdn,
                hasCookie = cookie != null,
            )

            AppLog.i(
                TAG,
                "取流成功：请求档位 ${quality?.takeIf { it >= 0 } ?: "自动(0)"}，" +
                    "服务端实际给到 ${finalStream.rate}" +
                    "（${resolvedLabel ?: "未收录的档位码"}），" +
                    "cdn=${finalStream.rtmpCdn ?: "-"}，streamStatus=${finalStream.streamStatus ?: -1}",
            )
            if (isDouyuAnonymousDowngrade(requestedRate, finalStream.rate, finalStream.multirates, hasCookie = cookie != null)) {
                AppLog.i(
                    TAG,
                    "检测到斗鱼匿名降档：请求 rate=$requestedRate 实际返回 rate=${finalStream.rate}" +
                        "（${resolvedLabel ?: "未知"}），登录斗鱼账号后可解锁原画/高码率",
                )
            }

            StreamInfo(
                url = finalUrl,
                format = StreamFormat.FLV,
                headers = douyuCdnHeaders(),
                expiresAtMillis = enc.expireAtSeconds * 1000L,
                qualityLabel = resolvedLabel,
                roomTitle = null,
                anchorName = null,
            )
        }

    override suspend fun verifyCredential(): CredentialCheck = withContext(Dispatchers.IO) {
        val cookie = cookieHeader() ?: return@withContext CredentialCheck.NotSet
        try {
            val text = get("$DOUYU_WEB_BASE$DOUYU_VERIFY_PATH", cookie = cookie).first
            parseDouyuVerifyResponse(text, cookie)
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
            val effectiveId = DouyuRoomAliasCache.get(roomId) ?: roomId
            val (_, info) = fetchBetardOrHeal(originalId = roomId, effectiveId = effectiveId)
            if (info == null) return@withContext null
            RoomInfo(
                title = info.roomName,
                anchorName = info.nickname,
                avatarUrl = info.avatarUrl,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 查询 `betard` 并在命中靓号 HTML 错误页或无效房间时自动通过移动端/桌面页反查真实 `room_id` 重试一次。
     */
    private fun fetchBetardOrHeal(originalId: String, effectiveId: String): Pair<String, DouyuRoomInfo?> {
        val text = try {
            getText(betardUrl(effectiveId))
        } catch (e: HttpStatusException) {
            if (e.code == 404) {
                val healed = resolveRealRoomIdFromPage(originalId)
                if (healed != null && healed != effectiveId) {
                    DouyuRoomAliasCache.put(originalId, healed)
                    AppLog.i(TAG, "检测到斗鱼靓号房间 $originalId（betard 404），已自愈反查真实房间号：$healed")
                    val retriedText = getText(betardUrl(healed))
                    return retriedText to parseRoomInfo(retriedText)
                }
            }
            throw e
        }
        val info = parseRoomInfo(text)
        if (info != null) {
            if (info.roomId != originalId) {
                DouyuRoomAliasCache.put(originalId, info.roomId)
            }
            return text to info
        }
        val healed = resolveRealRoomIdFromPage(originalId)
        if (healed != null && healed != effectiveId) {
            DouyuRoomAliasCache.put(originalId, healed)
            AppLog.i(TAG, "检测到斗鱼靓号/别名房间 $originalId，已自愈反查真实房间号：$healed")
            val retriedText = getText(betardUrl(healed))
            return retriedText to parseRoomInfo(retriedText)
        }
        return text to null
    }

    /**
     * 先查 `m.douyu.com/<alias>`（返回轻量化内联 `roomInfo.rid`），失败再回退 `www.douyu.com/<alias>`。
     * 对 `alias` 严格白名单校验，防止异常历史配置拼接非法路径，并对无效房号做短时负缓存避免轮询放大。
     */
    internal fun resolveRealRoomIdFromPage(
        alias: String,
        allowNegativeCache: Boolean = true,
    ): String? {
        val clean = alias.trim()
        if (!SAFE_ALIAS_REGEX.matches(clean)) return null
        if (allowNegativeCache && DouyuRoomAliasCache.isRecentlyUnresolvable(clean)) return null

        val mobileHtml = try {
            get(
                url = "$DOUYU_MOBILE_BASE/$clean",
                userAgent = DOUYU_MOBILE_UA,
                referer = DOUYU_MOBILE_REFERER,
            ).first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "反查斗鱼移动端页面 m.douyu.com/$clean 失败：${e.message}")
            null
        }
        if (mobileHtml != null) {
            parseDouyuRealRoomIdFromHtml(mobileHtml)?.let { return it }
        }

        val webHtml = try {
            get(
                url = "$DOUYU_WEB_BASE/$clean",
                userAgent = DOUYU_UA,
                referer = DOUYU_REFERER,
            ).first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "反查斗鱼桌面页面 www.douyu.com/$clean 失败：${e.message}")
            null
        }
        val resolved = webHtml?.let(::parseDouyuRealRoomIdFromHtml)
        if (resolved == null && allowNegativeCache) {
            DouyuRoomAliasCache.markUnresolvable(clean)
        }
        return resolved
    }

    private fun cookieHeader(): String? =
        cookieProvider()?.let(::sanitizeHttpCookieHeader)

    private fun betardUrl(roomId: String): String = "$DOUYU_WEB_BASE/betard/$roomId"

    private fun buildPlayForm(
        encData: String,
        tt: Long,
        did: String,
        auth: String,
        rate: Int,
        cdn: String? = null,
        hevc: Int = 0,
    ): FormBody = FormBody.Builder()
        .add("enc_data", encData)
        .add("tt", tt.toString())
        .add("did", did)
        .add("auth", auth)
        .add("rate", rate.toString())
        .add("iar", "0")
        .add("ive", "0")
        .add("hevc", hevc.toString())
        .add("ver", DOUYU_PLAY_VER)
        .add("fa", "0")
        .add("sov", "0")
        .apply {
            val cleanCdn = cdn?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanCdn != null) add("cdn", cleanCdn)
        }
        .build()

    private fun postPlay(roomId: String, form: FormBody, cookie: String?): String = try {
        post("$DOUYU_WEB_BASE$DOUYU_PLAY_PATH/$roomId", form, cookie = cookie)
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

    private fun get(
        url: String,
        cookie: String? = null,
        userAgent: String = DOUYU_UA,
        referer: String = DOUYU_REFERER,
    ): Pair<String, Headers> {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Referer", referer)
        if (cookie != null) builder.header("Cookie", cookie)

        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            return response.body?.string().orEmpty() to response.headers
        }
    }

    private fun getText(url: String): String = get(url).first

    private fun post(url: String, form: FormBody, cookie: String? = null): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", DOUYU_UA)
            .header("Referer", DOUYU_REFERER)
            .post(form)
        if (cookie != null) builder.header("Cookie", cookie)

        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            return response.body?.string().orEmpty()
        }
    }

    private companion object {
        const val TAG = "Douyu"
        val SAFE_ALIAS_REGEX = Regex("""^[A-Za-z0-9_-]{1,64}$""")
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
