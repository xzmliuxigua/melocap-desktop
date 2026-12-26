package com.liverec.desktop.platform.huya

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
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 虎牙直播取流：优先走 WUP (`huyaliveui.getLivingInfo` + `liveui.getCdnTokenInfoEx`)
 * 获取完整档位表与长租约稳流签名，并在常规非赛事 `HS` 线路安全剥离 `-imgplus` 以直拉真原画；
 * 当 `mp.huya.com` 波动/限流时自动回退至 `www.huya.com` 新版 `hyPlayerConfig` 内联 JSON 网页解析，
 * 当裸流名被 CDN 拒绝时自动回退保留 `-imgplus` 或备选线路。
 */
class HuyaPlatform(
    private val client: OkHttpClient = Http.client,
    private val cookieProvider: () -> String? = { Credentials.cookieFor(PlatformId.HUYA) },
    private val nowMillisProvider: () -> Long = System::currentTimeMillis,
    internal val strippedHsProber: ((url: String, headers: Map<String, String>) -> Boolean)? = null,
) : LivePlatform {

    private val wupClient = HuyaWupClient(
        client = client,
        cookieProvider = { cookieHeader() },
    )

    override val id: PlatformId = PlatformId.HUYA

    override val qualityOptions: List<QualityOption> = listOf(
        QualityOption(QUALITY_AUTO, "自动（最高可用）"),
        QualityOption(HUYA_QUALITY_ORIGIN, "原画"),
        QualityOption(20000, "蓝光20M"),
        QualityOption(HUYA_RATIO_2K_HDR, "2K HDR"),
        QualityOption(HUYA_RATIO_2K, "2K"),
        QualityOption(10000, "蓝光10M"),
        QualityOption(8000, "蓝光8M"),
        QualityOption(4000, "蓝光4M"),
        QualityOption(2000, "超清"),
        QualityOption(500, "流畅"),
    )

    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        parseBareRoomId(input)?.let { digits ->
            if (!shouldRetryBareIdAsUid(checkLive(digits))) return@withContext digits
            AppLog.i(TAG, "房间 $digits 不存在，按主播 uid 再试一次")
            return@withContext resolveSlug(digits)
        }
        val slug = parseHostSlug(input) ?: return@withContext null
        resolveSlug(slug)
    }

    private fun resolveSlug(slug: String): String? = try {
        parseProfileRoomFromPage(getText(HUYA_WEB_BASE + slug, Http.DESKTOP_UA))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "解析主播名 $slug 的房间页失败：${e.message}", e)
        null
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        val primary = try {
            parseLiveStatus(fetchRoom(roomId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            if (e.code == 429) LiveState.RateLimited() else LiveState.Failure("HTTP ${e.code}", e)
        } catch (e: IOException) {
            LiveState.Failure("网络异常：${e.message}", e)
        } catch (e: Exception) {
            LiveState.Failure("查询失败：${e.message}", e)
        }
        if (primary is LiveState.Living || primary is LiveState.Offline || primary is LiveState.Unavailable) {
            return@withContext primary
        }
        tryFetchWebSnapshot(roomId)?.liveState ?: primary
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo =
        withContext(Dispatchers.IO) {
            var mpJson: JSONObject? = null
            var mpError: Throwable? = null
            try {
                mpJson = fetchRoom(roomId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.code == 404 || e.code == 410) {
                    throw StreamNotAvailableException("房间 $roomId 不存在：HTTP ${e.code}")
                }
                mpError = IOException("房间 $roomId 查询失败：HTTP ${e.code}", e)
            } catch (e: Exception) {
                mpError = e
            }

            var webSnapshot: HuyaWebPageSnapshot? = null
            val mpState = mpJson?.let(::parseLiveStatus)
            if (mpState != null) {
                when (mpState) {
                    is LiveState.Living -> Unit
                    is LiveState.Unavailable -> throw StreamNotAvailableException(mpState.reason)
                    LiveState.Offline -> throw StreamNotAvailableException("房间 $roomId 没在播")
                    is LiveState.RateLimited, is LiveState.Failure -> {
                        AppLog.w(TAG, "mp.huya.com 状态异常（$mpState），尝试回退网页 hyPlayerConfig 解析")
                        mpJson = null
                        webSnapshot = tryFetchWebSnapshot(roomId)
                    }
                }
            } else {
                AppLog.w(TAG, "mp.huya.com 请求失败（${mpError?.message}），尝试回退网页 hyPlayerConfig 解析")
                webSnapshot = tryFetchWebSnapshot(roomId)
            }

            if (mpJson == null) {
                val snap = webSnapshot ?: throw (mpError as? IOException
                    ?: IOException("房间 $roomId 查询失败：${mpError?.message}", mpError))
                when (val ws = snap.liveState) {
                    is LiveState.Living -> Unit
                    is LiveState.Unavailable -> throw StreamNotAvailableException(ws.reason)
                    LiveState.Offline -> throw StreamNotAvailableException("房间 $roomId 没在播")
                    is LiveState.RateLimited -> throw IOException("被虎牙限流了")
                    is LiveState.Failure -> throw IOException(ws.reason, ws.cause)
                }
            }

            var uid = mpJson?.let(::parsePresenterUid) ?: webSnapshot?.presenterUid
            if (uid == null && webSnapshot == null) {
                webSnapshot = tryFetchWebSnapshot(roomId)
                uid = webSnapshot?.presenterUid
            }
            val presenterUid = uid ?: throw IOException("响应里没有主播 uid，无法计算签名")

            // 1. 优先调 WUP getLivingInfo 补全真实档位表（含 iBitRate=0、20M、2K HDR、HDR 10M）与线路
            val wupLiving = tryFetchWupLivingInfo(presenterUid)
            val usableWup = wupLiving?.takeIf {
                it.isLiving && (it.streams.isNotEmpty() || it.bitRates.isNotEmpty())
            }

            val wupTiers = usableWup?.let { parseWupQualityTiers(it.bitRates, it.settingBitRate) }.orEmpty()
            val mpTiers = mpJson?.let(::parseMpQualityTiers).orEmpty()
            var webTiers = webSnapshot?.tiers.orEmpty()

            // 2. 合并 WUP、mp.huya.com 与网页 hyPlayerConfig 的 CDN 线路
            val wupCandidates = usableWup?.let { wupStreamsToCandidates(it.streams) }.orEmpty()
            val mpCandidates = mpJson?.let(::parseMpStreamCandidates).orEmpty()
            var mergedCandidates = mergeStreamCandidates(
                wupCandidates,
                mergeStreamCandidates(mpCandidates, webSnapshot?.candidates.orEmpty()),
            )
            if (mergedCandidates.isEmpty() && webSnapshot == null) {
                webSnapshot = tryFetchWebSnapshot(roomId)
                webTiers = webSnapshot?.tiers.orEmpty()
                mergedCandidates = mergeStreamCandidates(wupCandidates, webSnapshot?.candidates.orEmpty())
            }
            if (mergedCandidates.isEmpty()) {
                throw StreamNotAvailableException("没有可用线路（线路全被禁用或房间未开播）")
            }

            val availableTiers = wupTiers.ifEmpty { mpTiers }.ifEmpty { webTiers }
            val qualitySelection = selectHuyaQuality(
                available = availableTiers,
                requested = quality,
                fallbackLabelOf = { code ->
                    qualityOptions.firstOrNull { it.code == code }?.label
                        ?: huyaDefaultQualityLabel(code)
                },
            )

            val wupAvailable = usableWup != null
            val initialChoice = selectHuyaStreamLine(
                candidates = mergedCandidates,
                selection = qualitySelection,
                preferLocallyResignable = !wupAvailable,
            ) ?: throw StreamNotAvailableException("没有可用线路（线路全被禁用或房间未开播）")

            // 3. 签流：优先 WUP getCdnTokenInfoEx（对实际拉流 streamName，含剥离 -imgplus 后的流名）
            val nowMillis = nowMillisProvider()
            var resolved = signSelectedLine(
                initialChoice = initialChoice,
                allCandidates = mergedCandidates,
                selection = qualitySelection,
                presenterUid = presenterUid,
                nowMillis = nowMillis,
            )

            val codecParam = if (qualitySelection.requiresHevc) "265" else null
            var finalUrl = appendStreamQueryParams(
                url = resolved.signedUrl,
                ratio = qualitySelection.ratio,
                codec = codecParam,
            )
            var finalHeaders = streamHeadersForUrl(finalUrl)

            // 4. 若常规 HS 剥离 -imgplus 后被 CDN 拒绝（403/404），自动回退保留 -imgplus 原流名或备选线路
            if (resolved.imgplusStripped && !isStrippedHsReachable(finalUrl, finalHeaders)) {
                AppLog.w(TAG, "HS 去 -imgplus 裸流探测失败，自动回退保留原流名或备选 CDN 线路")
                val restoredChoice = HuyaLineChoice(
                    candidate = initialChoice.candidate,
                    effectiveStreamName = initialChoice.candidate.streamName,
                    imgplusStripped = false,
                )
                resolved = signSelectedLine(
                    initialChoice = restoredChoice,
                    allCandidates = mergedCandidates,
                    selection = qualitySelection,
                    presenterUid = presenterUid,
                    nowMillis = nowMillis,
                )
                finalUrl = appendStreamQueryParams(
                    url = resolved.signedUrl,
                    ratio = qualitySelection.ratio,
                    codec = codecParam,
                )
                finalHeaders = streamHeadersForUrl(finalUrl)
            }

            val qualityLabel = qualitySelection.label
                ?: availableTiers.firstOrNull()?.label
                ?: huyaDefaultQualityLabel(HUYA_QUALITY_ORIGIN)

            AppLog.i(
                TAG,
                "取流成功：cdnType=${resolved.cdnType}，" +
                    "streamName=${resolved.effectiveStreamName}（${if (resolved.imgplusStripped) "已剥离 -imgplus" else "保留原流名"}），" +
                    "ratio=${qualitySelection.ratio?.toString() ?: "未指定(原画)"}，" +
                    "codec=${codecParam ?: "默认"}，" +
                    "qualityLabel=${qualityLabel ?: "未知"}，" +
                    "签流=${resolved.signSource}",
            )

            StreamInfo(
                url = finalUrl,
                format = StreamFormat.FLV,
                headers = finalHeaders,
                expiresAtMillis = parseExpiry(queryValue(finalUrl, "wsTime")),
                qualityLabel = qualityLabel,
                roomTitle = mpJson?.let(::parseRoomTitle) ?: usableWup?.roomTitle ?: webSnapshot?.roomTitle,
                anchorName = mpJson?.let(::parseAnchorName) ?: usableWup?.nick ?: webSnapshot?.anchorName,
            )
        }

    override suspend fun verifyCredential(): CredentialCheck = withContext(Dispatchers.IO) {
        if (cookieHeader() == null) return@withContext CredentialCheck.NotSet
        try {
            parseHuyaCheckLoginResponse(getJson(HUYA_CHECK_LOGIN_URL, Http.DESKTOP_UA))
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            CredentialCheck.Failed("HTTP ${e.code}")
        } catch (e: IOException) {
            CredentialCheck.Failed("网络异常：${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            CredentialCheck.Failed("验证失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        try {
            val json = fetchRoom(roomId)
            RoomInfo(
                title = parseRoomTitle(json),
                anchorName = parseAnchorName(json),
                avatarUrl = parseAvatarUrl(json),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            tryFetchWebSnapshot(roomId)?.let { snap ->
                RoomInfo(
                    title = snap.roomTitle,
                    anchorName = snap.anchorName,
                    avatarUrl = snap.avatarUrl,
                )
            }
        }
    }

    private fun tryFetchWebSnapshot(roomId: String): HuyaWebPageSnapshot? {
        val clean = roomId.trim()
        if (clean.isEmpty()) return null
        return try {
            parseHuyaWebPageSnapshot(getText(HUYA_WEB_BASE + clean, Http.DESKTOP_UA))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "虎牙网页 hyPlayerConfig 回退获取失败（room=$clean）：${e.message}")
            null
        }
    }

    private fun isStrippedHsReachable(url: String, headers: Map<String, String>): Boolean {
        val custom = strippedHsProber
        if (custom != null) return custom(url, headers)
        // 仅在默认真实客户端上执行短超时轻量连通探测，避免影响注入 mock OkHttpClient 的纯单测
        if (client !== Http.client) return true
        val probeClient = probeHttpClient
        val req = Request.Builder().url(url).apply {
            headers.forEach { (k, v) -> header(k, v) }
        }.get().build()
        val call = probeClient.newCall(req)
        return try {
            call.execute().use { resp ->
                val ok = resp.code !in setOf(403, 404, 410)
                // 直播流响应为无限 FLV 流：读完状态码立即 cancel 避免 close() 排空阻塞或污染连接池
                call.cancel()
                ok
            }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: Exception) {
            call.cancel()
            AppLog.w(TAG, "HS 去 -imgplus 探测出现网络波动（保留该线路交由录制器重试）：${e.message}")
            true
        }
    }

    private data class SignedStreamResult(
        val signedUrl: String,
        val cdnType: String,
        val effectiveStreamName: String,
        val imgplusStripped: Boolean,
        val signSource: String,
    )

    private fun tryFetchWupLivingInfo(presenterUid: Long): HuyaLivingInfo? = try {
        wupClient.getLivingInfo(presenterUid)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "WUP getLivingInfo 失败，降级回退 mp.huya.com：${e.message}")
        null
    }

    private fun tryFetchWupCdnToken(streamName: String, flvUrl: String): HuyaCdnTokenEx? = try {
        wupClient.getCdnTokenInfoEx(streamName = streamName, flvUrl = flvUrl)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "WUP getCdnTokenInfoEx 失败，回退本地重签：${e.message}")
        null
    }

    private fun signSelectedLine(
        initialChoice: HuyaLineChoice,
        allCandidates: List<HuyaStreamCandidate>,
        selection: HuyaQualitySelection,
        presenterUid: Long,
        nowMillis: Long,
    ): SignedStreamResult {
        val primary = initialChoice.candidate
        val primaryStreamName = initialChoice.effectiveStreamName

        // 1. 优先用 WUP getCdnTokenInfoEx 对实际流名（若已去 -imgplus 则为剥离后流名）签长租约 token
        val wupToken = tryFetchWupCdnToken(primaryStreamName, primary.flvUrl)
        if (wupToken != null) {
            val wupSigned = buildAnticodeFromParams(
                antiCode = wupToken.flvToken,
                streamName = primaryStreamName,
                presenterUid = presenterUid,
                nowMillis = nowMillis,
            )
            if (wupSigned != null) {
                return SignedStreamResult(
                    signedUrl = "${primary.baseFlvPath(primaryStreamName)}?$wupSigned",
                    cdnType = primary.cdnType,
                    effectiveStreamName = primaryStreamName,
                    imgplusStripped = initialChoice.imgplusStripped,
                    signSource = "WUP(huya_pc_exe)",
                )
            }
        }

        // 2. WUP 失败时尝试对首选线路本地重签（同样支持已去 -imgplus 的常规 HS 线路）
        val localPrimary = buildAnticodeFromParams(
            antiCode = primary.flvAntiCode,
            streamName = primaryStreamName,
            presenterUid = presenterUid,
            nowMillis = nowMillis,
        )
        if (localPrimary != null) {
            return SignedStreamResult(
                signedUrl = "${primary.baseFlvPath(primaryStreamName)}?$localPrimary",
                cdnType = primary.cdnType,
                effectiveStreamName = primaryStreamName,
                imgplusStripped = initialChoice.imgplusStripped,
                signSource = "本地重算",
            )
        }

        // 3. 若首选线路不可本地重签（例如 t=103），在候选线路中改挑最优可重签线路
        val fallbackChoice = selectHuyaStreamLine(
            candidates = allCandidates,
            selection = selection,
            preferLocallyResignable = true,
        )
        if (fallbackChoice != null && fallbackChoice.candidate !== primary) {
            val fb = fallbackChoice.candidate
            val fbStream = fallbackChoice.effectiveStreamName
            val localFallback = buildAnticodeFromParams(
                antiCode = fb.flvAntiCode,
                streamName = fbStream,
                presenterUid = presenterUid,
                nowMillis = nowMillis,
            )
            if (localFallback != null) {
                return SignedStreamResult(
                    signedUrl = "${fb.baseFlvPath(fbStream)}?$localFallback",
                    cdnType = fb.cdnType,
                    effectiveStreamName = fbStream,
                    imgplusStripped = fallbackChoice.imgplusStripped,
                    signSource = "本地重算(避让不可重签线)",
                )
            }
        }

        // 4. 全部不可重签时退回原始地址（保留原流名，避免破坏服务端原始签名）
        AppLog.w(TAG, "无法通过 WUP 或本地重算签名，退回平台原始地址（可能短租约断流）")
        return SignedStreamResult(
            signedUrl = primary.fallbackRawUrl(),
            cdnType = primary.cdnType,
            effectiveStreamName = primary.streamName,
            imgplusStripped = false,
            signSource = "原始地址",
        )
    }

    /**
     * CDN 拉流请求头：严格不携带账号 Cookie，按签流 `ctype` 对齐 UA 并附带 Referer。
     */
    internal fun streamHeadersForUrl(url: String): Map<String, String> = mapOf(
        "User-Agent" to huyaStreamUserAgentForUrl(url, desktopUa = Http.DESKTOP_UA, mobileUa = Http.MOBILE_UA),
        "Referer" to HUYA_WEB_BASE,
    )

    internal fun streamHeaders(): Map<String, String> = mapOf(
        "User-Agent" to Http.MOBILE_UA,
        "Referer" to HUYA_WEB_BASE,
    )

    private fun cookieHeader(): String? =
        cookieProvider()?.let(::sanitizeHttpCookieHeader)

    private fun fetchRoom(roomId: String): JSONObject {
        if (roomId.isEmpty() || !roomId.all(Char::isDigit)) {
            throw IOException("房间号必须是纯数字，实际是「$roomId」")
        }
        return getJson(HUYA_PROFILE_ROOM_URL + roomId, Http.MOBILE_UA)
    }

    private fun getJson(url: String, userAgent: String): JSONObject {
        val text = getText(url, userAgent)
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException("响应不是合法 JSON（前 120 字符）：${text.take(120)}", e)
        }
    }

    private fun getText(url: String, userAgent: String): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Referer", HUYA_WEB_BASE)
            .header("Accept", "application/json, text/plain, */*")
        cookieHeader()?.let { builder.header("Cookie", it) }

        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            return response.body?.string().orEmpty()
        }
    }

    private companion object {
        const val TAG = "Huya"
        val probeHttpClient: OkHttpClient by lazy {
            Http.client.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
        }
    }
}
