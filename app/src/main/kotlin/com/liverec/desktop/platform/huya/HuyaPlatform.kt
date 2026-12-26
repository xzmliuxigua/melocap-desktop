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
import com.liverec.desktop.platform.StreamFallback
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
import java.util.concurrent.ConcurrentHashMap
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

    /** 房间级故障 CDN 节点短时冷却表：`"$roomId|$hostLower" -> failedAtMillis`。 */
    private val hostCooldowns = ConcurrentHashMap<String, Long>()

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

            val nowMillis = nowMillisProvider()
            val penalizedHosts = activePenalizedHosts(roomId, nowMillis)
            val wupAvailable = usableWup != null
            val initialChoice = selectHuyaStreamLine(
                candidates = mergedCandidates,
                selection = qualitySelection,
                preferLocallyResignable = !wupAvailable,
                penalizedHosts = penalizedHosts,
            ) ?: throw StreamNotAvailableException("没有可用线路（线路全被禁用或房间未开播）")

            // 3. 签流：优先 WUP getCdnTokenInfoEx（对实际拉流 streamName，含剥离 -imgplus 后的流名）
            var resolved = signSelectedLine(
                initialChoice = initialChoice,
                allCandidates = mergedCandidates,
                selection = qualitySelection,
                presenterUid = presenterUid,
                nowMillis = nowMillis,
                penalizedHosts = penalizedHosts,
            )

            val codecParam = if (qualitySelection.requiresHevc) "265" else null
            var finalUrl = appendStreamQueryParams(
                url = resolved.signedUrl,
                ratio = qualitySelection.ratio,
                codec = codecParam,
            )
            var finalHeaders = streamHeadersForUrl(finalUrl)

            // 4. 若常规 HS 剥离 -imgplus 后被 CDN 拒绝（403/404），先回退保留 -imgplus 原流名；
            //    若原流名在同节点依然被拒绝，则立即冷却该节点并切至备选 CDN 线路。
            if (resolved.imgplusStripped && !isStrippedHsReachable(finalUrl, finalHeaders)) {
                AppLog.w(TAG, "HS 去 -imgplus 裸流探测失败，自动回退保留原流名或备选 CDN 线路")
                val restoreNow = nowMillisProvider()
                val restorePenalized = activePenalizedHosts(roomId, restoreNow)
                val restoredChoice = HuyaLineChoice(
                    candidate = resolved.candidate,
                    effectiveStreamName = resolved.candidate.streamName,
                    imgplusStripped = false,
                )
                var restored = signSelectedLine(
                    initialChoice = restoredChoice,
                    allCandidates = mergedCandidates,
                    selection = qualitySelection,
                    presenterUid = presenterUid,
                    nowMillis = restoreNow,
                    penalizedHosts = restorePenalized,
                )
                var restoredUrl = appendStreamQueryParams(
                    url = restored.signedUrl,
                    ratio = qualitySelection.ratio,
                    codec = codecParam,
                )
                var restoredHeaders = streamHeadersForUrl(restoredUrl)

                val altCandidate = if (restored.candidate === resolved.candidate) {
                    orderHuyaFallbackCandidates(
                        primary = restored.candidate,
                        allCandidates = mergedCandidates,
                        preferLocallyResignable = !wupAvailable,
                        penalizedHosts = restorePenalized,
                        maxCount = 1,
                    ).firstOrNull()
                } else {
                    null
                }
                if (altCandidate != null && !isStrippedHsReachable(restoredUrl, restoredHeaders)) {
                    reportStreamFailure(roomId, restoredUrl, "probe_rejected_after_restore")
                    val switchNow = nowMillisProvider()
                    val refreshedPenalized = activePenalizedHosts(roomId, switchNow)
                    AppLog.w(TAG, "HS 保留原流名后仍被 CDN 拒绝，直接切换备用线路：${altCandidate.cdnType}")
                    restored = signSelectedLine(
                        initialChoice = HuyaLineChoice(
                            candidate = altCandidate,
                            effectiveStreamName = altCandidate.streamName,
                            imgplusStripped = false,
                        ),
                        allCandidates = mergedCandidates,
                        selection = qualitySelection,
                        presenterUid = presenterUid,
                        nowMillis = switchNow,
                        penalizedHosts = refreshedPenalized,
                    )
                    restoredUrl = appendStreamQueryParams(
                        url = restored.signedUrl,
                        ratio = qualitySelection.ratio,
                        codec = codecParam,
                    )
                    restoredHeaders = streamHeadersForUrl(restoredUrl)
                }

                resolved = restored
                finalUrl = restoredUrl
                finalHeaders = restoredHeaders
            }

            // 5. 生成同轮即时切换备用流（零额外 WUP 网络开销），避免单节点 403 / 0 秒秒断死循环
            val fallbackNow = nowMillisProvider()
            val fallbacks = buildFallbackStreams(
                resolved = resolved,
                primaryUrl = finalUrl,
                allCandidates = mergedCandidates,
                preferLocallyResignable = !wupAvailable,
                penalizedHosts = activePenalizedHosts(roomId, fallbackNow),
                presenterUid = presenterUid,
                nowMillis = fallbackNow,
                ratio = qualitySelection.ratio,
                codec = codecParam,
            )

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
                    "签流=${resolved.signSource}" +
                    if (fallbacks.isNotEmpty()) "，备用线路=${fallbacks.size}" else "",
            )

            StreamInfo(
                url = finalUrl,
                format = StreamFormat.FLV,
                headers = finalHeaders,
                expiresAtMillis = parseExpiry(queryValue(finalUrl, "wsTime")),
                qualityLabel = qualityLabel,
                roomTitle = mpJson?.let(::parseRoomTitle) ?: usableWup?.roomTitle ?: webSnapshot?.roomTitle,
                anchorName = mpJson?.let(::parseAnchorName) ?: usableWup?.nick ?: webSnapshot?.anchorName,
                fallbacks = fallbacks,
            )
        }

    override fun reportStreamFailure(roomId: String, url: String, reason: String) {
        val cleanRoom = roomId.trim()
        val host = extractUrlHost(url)?.lowercase() ?: return
        if (cleanRoom.isEmpty()) return
        val now = nowMillisProvider()
        pruneCooldowns(now)
        hostCooldowns[cooldownKey(cleanRoom, host)] = now
        AppLog.w(TAG, "标记虎牙故障节点冷却 ${CDN_COOLDOWN_MILLIS / 60_000} 分钟：room=$cleanRoom，host=$host，原因=$reason")
    }

    override fun reportStreamSuccess(roomId: String, url: String) {
        val cleanRoom = roomId.trim()
        val host = extractUrlHost(url)?.lowercase() ?: return
        if (cleanRoom.isEmpty()) return
        if (hostCooldowns.remove(cooldownKey(cleanRoom, host)) != null) {
            AppLog.i(TAG, "虎牙节点拉流恢复健康，提前解除冷却：room=$cleanRoom，host=$host")
        }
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
        val candidate: HuyaStreamCandidate,
        val signedUrl: String,
        val cdnType: String,
        val effectiveStreamName: String,
        val imgplusStripped: Boolean,
        val signSource: String,
        val wupFlvToken: String? = null,
    )

    private fun cooldownKey(roomId: String, hostLower: String): String = "$roomId|$hostLower"

    private fun isCooldownExpired(failedAtMillis: Long, nowMillis: Long): Boolean {
        val age = nowMillis - failedAtMillis
        // 轻微负值（并发线程刚写入更新时间戳）视为有效冷却，仅在超过 TTL 或极端时钟回拨时清理
        return age >= CDN_COOLDOWN_MILLIS || age < -CDN_COOLDOWN_MILLIS
    }

    private fun activePenalizedHosts(roomId: String, nowMillis: Long): Map<String, Long> {
        val prefix = "${roomId.trim()}|"
        if (prefix == "|") return emptyMap()
        val result = LinkedHashMap<String, Long>()
        for ((key, failedAt) in hostCooldowns.entries) {
            if (isCooldownExpired(failedAt, nowMillis)) {
                hostCooldowns.remove(key, failedAt)
                continue
            }
            if (key.startsWith(prefix)) {
                val host = key.removePrefix(prefix)
                if (host.isNotEmpty()) result[host] = failedAt
            }
        }
        return result
    }

    private fun pruneCooldowns(nowMillis: Long) {
        for ((key, failedAt) in hostCooldowns.entries) {
            if (isCooldownExpired(failedAt, nowMillis)) {
                hostCooldowns.remove(key, failedAt)
            }
        }
        while (hostCooldowns.size >= MAX_COOLDOWN_ENTRIES) {
            val oldest = hostCooldowns.entries.minByOrNull { it.value } ?: break
            hostCooldowns.remove(oldest.key, oldest.value)
        }
    }

    private fun signFallbackLocally(
        candidate: HuyaStreamCandidate,
        streamName: String,
        presenterUid: Long,
        nowMillis: Long,
        reusableWupToken: String?,
        reusableWupStreamName: String,
    ): String? {
        val ownSigned = buildAnticodeFromParams(
            antiCode = candidate.flvAntiCode,
            streamName = streamName,
            presenterUid = presenterUid,
            nowMillis = nowMillis,
        )
        if (ownSigned != null) {
            return "${candidate.baseFlvPath(streamName)}?$ownSigned"
        }
        if (!reusableWupToken.isNullOrBlank() && streamName == reusableWupStreamName) {
            val sharedSigned = buildAnticodeFromParams(
                antiCode = reusableWupToken,
                streamName = streamName,
                presenterUid = presenterUid,
                nowMillis = nowMillis,
            )
            if (sharedSigned != null) {
                return "${candidate.baseFlvPath(streamName)}?$sharedSigned"
            }
        }
        // 严禁产出不含防盗链查询串的裸 URL，避免切备用线必吃 403 并把健康 CDN 误冷却
        val hasRawSignature = candidate.flvAntiCode.isNotBlank() ||
            (!candidate.rawUrl.isNullOrBlank() && '?' in candidate.rawUrl)
        if (!hasRawSignature) return null
        return candidate.fallbackRawUrl()
    }

    private fun buildFallbackStreams(
        resolved: SignedStreamResult,
        primaryUrl: String,
        allCandidates: List<HuyaStreamCandidate>,
        preferLocallyResignable: Boolean,
        penalizedHosts: Map<String, Long>,
        presenterUid: Long,
        nowMillis: Long,
        ratio: Int?,
        codec: String?,
    ): List<StreamFallback> {
        val out = mutableListOf<StreamFallback>()
        val seenUrls = HashSet<String>().apply { add(primaryUrl) }

        fun appendCandidate(candidate: HuyaStreamCandidate, streamName: String, label: String?): Boolean {
            val signed = signFallbackLocally(
                candidate = candidate,
                streamName = streamName,
                presenterUid = presenterUid,
                nowMillis = nowMillis,
                reusableWupToken = resolved.wupFlvToken,
                reusableWupStreamName = resolved.effectiveStreamName,
            ) ?: return false
            val fullUrl = appendStreamQueryParams(signed, ratio = ratio, codec = codec)
            if (!seenUrls.add(fullUrl)) return false
            out += StreamFallback(
                url = fullUrl,
                format = StreamFormat.FLV,
                headers = streamHeadersForUrl(fullUrl),
                label = label?.takeIf { it.isNotBlank() },
            )
            return true
        }

        // 若主线剥离了 -imgplus，先把保留 -imgplus 的同节点原流作为第一顺位兜底
        if (resolved.imgplusStripped && resolved.candidate.streamName != resolved.effectiveStreamName) {
            val baseLabel = resolved.cdnType.ifBlank { extractUrlHost(resolved.candidate.flvUrl) ?: "HS" }
            appendCandidate(resolved.candidate, resolved.candidate.streamName, "$baseLabel(原流名)")
        }

        val preferResignableForFallbacks = preferLocallyResignable ||
            resolved.wupFlvToken.isNullOrBlank() ||
            resolved.imgplusStripped
        val altCandidates = orderHuyaFallbackCandidates(
            primary = resolved.candidate,
            allCandidates = allCandidates,
            preferLocallyResignable = preferResignableForFallbacks,
            penalizedHosts = penalizedHosts,
            maxCount = allCandidates.size,
        )
        var addedAlt = 0
        for (alt in altCandidates) {
            val label = alt.cdnType.ifBlank { extractUrlHost(alt.flvUrl) }
            if (appendCandidate(alt, alt.streamName, label)) {
                addedAlt++
                if (addedAlt >= MAX_FALLBACK_LINES) break
            }
        }
        return out
    }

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
        penalizedHosts: Map<String, Long> = emptyMap(),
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
                    candidate = primary,
                    signedUrl = "${primary.baseFlvPath(primaryStreamName)}?$wupSigned",
                    cdnType = primary.cdnType,
                    effectiveStreamName = primaryStreamName,
                    imgplusStripped = initialChoice.imgplusStripped,
                    signSource = "WUP(huya_pc_exe)",
                    wupFlvToken = wupToken.flvToken,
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
                candidate = primary,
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
            penalizedHosts = penalizedHosts,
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
                    candidate = fb,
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
            candidate = primary,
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

    internal companion object {
        const val TAG = "Huya"
        internal const val CDN_COOLDOWN_MILLIS = 5 * 60 * 1000L
        private const val MAX_COOLDOWN_ENTRIES = 512
        private const val MAX_FALLBACK_LINES = 3
        val probeHttpClient: OkHttpClient by lazy {
            Http.client.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
        }
    }
}
