package com.liverec.desktop.sniffer

import com.liverec.desktop.core.Http
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class WebPageCookieCache(
    private val isSessionActive: (String) -> Boolean,
    private val ttlMs: Long = WebPageSnifferUtils.COOKIE_CACHE_TTL_MS,
    private val fetchCookies: suspend (sessionId: String, canonicalUrl: String) -> JSONArray?,
) {
    private class MemoryCookie(val path: String, val token: String, val expires: Double) {
        fun matches(requestPath: String, nowSeconds: Double): Boolean {
            if (expires >= 0.0 && expires <= nowSeconds) return false
            return requestPath == path ||
                (requestPath.startsWith(path) &&
                    (path.endsWith('/') || requestPath.getOrNull(path.length) == '/'))
        }
    }

    private class CookieEntry(val fetchedAt: Long, val cookies: List<MemoryCookie>) {
        fun header(path: String): String? {
            val nowSeconds = System.currentTimeMillis() / 1000.0
            return cookies.asSequence()
                .filter { it.matches(path, nowSeconds) }
                .joinToString("; ") { it.token }
                .ifEmpty { null }
        }
    }

    private val entries = LinkedHashMap<String, CookieEntry>()
    private val inFlight = HashMap<String, CompletableDeferred<CookieEntry?>>()

    suspend fun header(sessionId: String, url: String): String? {
        if (sessionId.isBlank() || !isSessionActive(sessionId)) return null
        val parsed = url.toHttpUrlOrNull() ?: return null
        if (WebPageSnifferUtils.isSensitiveCookieHost(parsed.host)) return null
        val canonicalUrl = parsed.newBuilder().query(null).fragment(null).build().toString()
        val key = "$sessionId:$canonicalUrl"
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!isSessionActive(sessionId)) return null
            val now = System.nanoTime()
            var existingWaiter: CompletableDeferred<CookieEntry?>? = null
            var ownedDeferred: CompletableDeferred<CookieEntry?>? = null
            synchronized(entries) {
                val cached = entries[key]
                if (cached != null && now - cached.fetchedAt < TimeUnit.MILLISECONDS.toNanos(ttlMs)) {
                    return cached.header(parsed.encodedPath)
                }
                entries.remove(key)
                existingWaiter = inFlight[key]
                if (existingWaiter == null) {
                    ownedDeferred = CompletableDeferred<CookieEntry?>().also { inFlight[key] = it }
                }
            }

            if (existingWaiter != null) {
                return try {
                    existingWaiter!!.await()?.header(parsed.encodedPath)
                } catch (_: CancellationException) {
                    // 若领跑协程被单独取消，当前协程仍活跃则重新发起查询而非误返空 Cookie
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }

            val deferred = ownedDeferred!!
            var entry: CookieEntry? = null
            var cancelledByOwner: CancellationException? = null
            try {
                val cookies = fetchCookies(sessionId, canonicalUrl)
                if (cookies != null) {
                    val parsedEntry = CookieEntry(System.nanoTime(), parseCookieTokens(cookies))
                    synchronized(entries) {
                        if (isSessionActive(sessionId)) {
                            putEntryLocked(key, parsedEntry)
                            entry = parsedEntry
                        }
                    }
                }
            } catch (ce: CancellationException) {
                cancelledByOwner = ce
                throw ce
            } finally {
                synchronized(entries) {
                    if (inFlight[key] === deferred) inFlight.remove(key)
                }
                val ce = cancelledByOwner
                if (ce != null) {
                    deferred.cancel(ce)
                } else {
                    deferred.complete(entry)
                }
            }
            return entry?.header(parsed.encodedPath)
        }
    }

    /** 同源批量预热 Cookie 缓存，减少百图页面的串行 CDP 往返次数，同时保持严格的路径级隔离。 */
    suspend fun prefetch(
        sessionId: String,
        urls: Collection<String>,
        fetchBatch: suspend (sessionId: String, canonicalUrls: List<String>) -> JSONArray?,
    ) {
        if (sessionId.isBlank() || !isSessionActive(sessionId) || urls.isEmpty()) return
        val now = System.nanoTime()
        val ttlNanos = TimeUnit.MILLISECONDS.toNanos(ttlMs)
        val byOrigin = LinkedHashMap<String, LinkedHashSet<String>>()
        synchronized(entries) {
            for (raw in urls) {
                val parsed = raw.toHttpUrlOrNull() ?: continue
                if (WebPageSnifferUtils.isSensitiveCookieHost(parsed.host)) continue
                val canonicalUrl = parsed.newBuilder().query(null).fragment(null).build().toString()
                val key = "$sessionId:$canonicalUrl"
                val cached = entries[key]
                if (cached != null && now - cached.fetchedAt < ttlNanos) continue
                val origin = "${parsed.scheme}://${parsed.host}:${parsed.port}"
                byOrigin.computeIfAbsent(origin) { LinkedHashSet() }.add(canonicalUrl)
            }
        }
        for ((_, group) in byOrigin) {
            for (chunk in group.chunked(32)) {
                if (!isSessionActive(sessionId)) return
                val cookies = fetchBatch(sessionId, chunk) ?: continue
                val entry = CookieEntry(System.nanoTime(), parseCookieTokens(cookies))
                synchronized(entries) {
                    if (!isSessionActive(sessionId)) return
                    for (canonicalUrl in chunk) {
                        putEntryLocked("$sessionId:$canonicalUrl", entry)
                    }
                }
            }
        }
    }

    private fun parseCookieTokens(cookies: JSONArray): List<MemoryCookie> {
        val tokens = ArrayList<MemoryCookie>(cookies.length())
        for (i in 0 until cookies.length()) {
            val cookie = cookies.optJSONObject(i) ?: continue
            val name = WebPageSnifferUtils.sanitizeCookieToken(cookie.optString("name"))
            val value = WebPageSnifferUtils.sanitizeCookieToken(cookie.optString("value"))
            if (name.isEmpty() || name.any { it <= ' ' || it == ';' || it == '=' || it > '~' }) continue
            if (value.any { it < ' ' || it == ';' || it > '~' }) continue
            tokens.add(
                MemoryCookie(
                    cookie.optString("path", "/").ifEmpty { "/" },
                    "$name=$value",
                    cookie.optDouble("expires", -1.0),
                ),
            )
        }
        return tokens.sortedByDescending { it.path.length }
    }

    private fun putEntryLocked(key: String, entry: CookieEntry) {
        entries.remove(key)
        if (entries.size >= 256) {
            entries.remove(entries.keys.first())
        }
        entries[key] = entry
    }

    fun removeSession(sessionId: String) {
        val prefix = "$sessionId:"
        synchronized(entries) {
            entries.keys.removeIf { it.startsWith(prefix) }
            inFlight.entries.removeIf { (k, d) ->
                if (k.startsWith(prefix)) {
                    d.complete(null)
                    true
                } else false
            }
        }
    }

    fun clear() {
        synchronized(entries) {
            entries.clear()
            inFlight.values.forEach { it.complete(null) }
            inFlight.clear()
        }
    }
}

internal class WebPageCdpSession(
    private val client: OkHttpClient,
    private val wsUrl: String,
    private val originHeader: String,
    private val scope: CoroutineScope,
    private val pageHintUrl: String,
    private val disableHttpCache: Boolean,
    private val onResourceCaptured: (CapturedResource, ByteArray?) -> Unit,
) {
    private enum class ManifestKind { BILIBILI_PLAYURL, HLS_PLAYLIST }

    private class RequestMeta(
        val url: String,
        val method: String,
        val referer: String?,
        val documentUrl: String,
        val createdSeq: Long,
    )

    private class PendingImageBody(
        val sessionId: String,
        val requestId: String,
        val resource: CapturedResource,
    )

    private class PendingSizeTrack(
        val sessionId: String,
        val resource: CapturedResource,
        val deferredEmission: Boolean,
    )

    private data class DashAudioTrack(
        val url: String,
        val contentLength: Long,
    )

    private class PendingManifest(
        val sessionId: String,
        val requestId: String,
        val url: String,
        val documentUrl: String,
        val kind: ManifestKind,
    )

    @Volatile private var ws: WebSocket? = null
    @Volatile private var browserUserAgent = Http.DESKTOP_UA
    @Volatile private var primarySessionId: String? = null

    private val closed = AtomicBoolean()
    private val opened = CompletableDeferred<Unit>()
    private val firstPageAttached = CompletableDeferred<String>()
    private val primaryLoadFired = CompletableDeferred<Unit>()
    private val everAttachedPage = AtomicBoolean()
    private val navigationStarted = AtomicBoolean()
    private val nextCommandId = AtomicLong()
    private val requestSequence = AtomicLong()
    private val pendingCalls = ConcurrentHashMap<Long, CompletableDeferred<JSONObject?>>()
    private val enableDeferredBySession = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val attachedTargetIds = ConcurrentHashMap<String, String>()
    private val attachedSessions = ConcurrentHashMap.newKeySet<String>()
    private val pageSessionIds = ConcurrentHashMap.newKeySet<String>()
    private val requestMetaByKey = ConcurrentHashMap<String, RequestMeta>()
    private val pendingImageByKey = ConcurrentHashMap<String, PendingImageBody>()
    private val pendingSizeByKey = ConcurrentHashMap<String, PendingSizeTrack>()
    private val capturedDedupKeys = ConcurrentHashMap.newKeySet<String>()
    private val seenDomUrls = ConcurrentHashMap.newKeySet<String>()
    private val dashBackupsBySession = ConcurrentHashMap<String, Set<String>>()
    private val latestDashAudioBySession = ConcurrentHashMap<String, DashAudioTrack>()
    private val unpairedDashVideosBySession = ConcurrentHashMap<String, ConcurrentHashMap<String, CapturedResource>>()
    private val pageTitleBySession = ConcurrentHashMap<String, String>()
    private val pendingManifests = ConcurrentHashMap<String, PendingManifest>()
    private val inFlightCaptures = AtomicInteger()
    private val thumbBudget = AtomicInteger(WebPageSnifferUtils.MAX_INLINE_THUMBNAILS)
    private val cookieCache = WebPageCookieCache(
        isSessionActive = { sid -> !closed.get() && attachedSessions.contains(sid) },
    ) { sessionId, canonicalUrl ->
        sendCommand(
            "Network.getCookies",
            JSONObject().put("urls", JSONArray().put(canonicalUrl)),
            sessionId,
        )?.optJSONArray("cookies")
    }

    fun isClosed(): Boolean = closed.get()

    fun capturedCount(): Int = capturedDedupKeys.size

    fun hasNoOpenPages(): Boolean = everAttachedPage.get() && pageSessionIds.isEmpty()

    fun markNavigationStarted() {
        navigationStarted.set(true)
    }

    suspend fun connect() {
        val message = "连接本地浏览器 CDP WebSocket 失败"
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (closed.get()) return
                val envelope = try {
                    JSONObject(text)
                } catch (_: JSONException) {
                    return
                }
                if (envelope.has("id")) {
                    pendingCalls.remove(envelope.optLong("id"))?.complete(envelope.optJSONObject("result"))
                } else {
                    handleEvent(
                        envelope.optString("method"),
                        envelope.optJSONObject("params") ?: return,
                        envelope.optString("sessionId"),
                    )
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                terminate(IllegalStateException(message, t))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                terminate(IllegalStateException(message))
            }
        }

        try {
            synchronized(this) {
                check(!closed.get() && ws == null) { message }
                ws = client.newWebSocket(
                    Request.Builder().url(wsUrl).header("Origin", originHeader).build(),
                    listener,
                )
            }
            check(withTimeoutOrNull(5_000L) { opened.await() } != null && !closed.get()) { message }
            sendCommand("Browser.getVersion")?.optString("userAgent")
                ?.takeIf { it.isNotBlank() }?.let { browserUserAgent = it }
        } catch (e: CancellationException) {
            closeSocket()
            throw e
        } catch (e: Exception) {
            closeSocket()
            throw IllegalStateException(message, e)
        }
    }

    suspend fun ensurePrimaryPageAttached(): String? {
        withTimeoutOrNull(450L) { firstPageAttached.await() }
            ?.takeIf { it.isNotBlank() }?.let { return it }
        if (closed.get()) return null
        val targets = sendCommand("Target.getTargets")?.optJSONArray("targetInfos")
        if (targets != null) {
            for (i in 0 until targets.length()) {
                val info = targets.optJSONObject(i) ?: continue
                val targetId = info.optString("targetId")
                if (info.optString("type") != "page" || targetId.isBlank()) continue
                attachedTargetIds[targetId]?.let { return it }
                val sid = sendCommand(
                    "Target.attachToTarget",
                    JSONObject().put("targetId", targetId).put("flatten", true),
                )?.optString("sessionId")
                if (!sid.isNullOrBlank()) return registerTarget(targetId, sid, "page")
                break
            }
        }
        return withTimeoutOrNull(3_500L) { firstPageAttached.await() }?.takeIf { it.isNotBlank() }
    }

    @Synchronized
    private fun registerTarget(targetId: String, sid: String, type: String): String {
        val existing = attachedTargetIds.putIfAbsent(targetId, sid)
        if (existing != null) return existing
        attachedSessions.add(sid)
        if (type == "page") {
            pageSessionIds.add(sid)
            everAttachedPage.set(true)
            if (primarySessionId == null) primarySessionId = sid
            firstPageAttached.complete(sid)
        }
        return sid
    }

    suspend fun enableDomainsForSession(sessionId: String) {
        val newDeferred = CompletableDeferred<Unit>()
        val existing = enableDeferredBySession.putIfAbsent(sessionId, newDeferred)
        if (existing != null) {
            withTimeoutOrNull(4_000L) { existing.await() }
            return
        }
        try {
            sendCommand(
                "Network.enable",
                JSONObject().put("maxTotalBufferSize", 32 * 1024 * 1024)
                    .put("maxResourceBufferSize", 4 * 1024 * 1024),
                sessionId = sessionId,
            )
            if (disableHttpCache) {
                sendCommand("Network.setCacheDisabled", JSONObject().put("cacheDisabled", true), sessionId)
            }
            sendCommand("Page.enable", JSONObject(), sessionId)
            sendCommand("Runtime.enable", JSONObject(), sessionId)
        } finally {
            newDeferred.complete(Unit)
        }
    }

    suspend fun awaitPrimaryLoad(timeoutMs: Long) {
        withTimeoutOrNull(timeoutMs) { primaryLoadFired.await() }
    }

    suspend fun awaitPendingCaptures(timeoutMs: Long) {
        fun settled() = inFlightCaptures.get() <= 0 &&
            pendingImageByKey.isEmpty() &&
            pendingManifests.isEmpty() &&
            pendingSizeByKey.values.none { it.deferredEmission }
        withTimeoutOrNull(timeoutMs) {
            while (!closed.get()) {
                if (settled()) {
                    delay(120L)
                    if (settled()) break
                } else {
                    delay(100L)
                }
            }
        }
    }

    suspend fun evaluateScript(sessionId: String, expression: String): JSONObject? =
        sendCommand(
            "Runtime.evaluate",
            JSONObject().put("expression", expression)
                .put("returnByValue", true)
                .put("awaitPromise", false),
            sessionId,
        )

    suspend fun collectDomMediaAllPages(fallbackPageUrl: String) {
        for (sid in attachedSessions.toList().ifEmpty { listOfNotNull(primarySessionId) }) {
            collectDomMedia(sid, fallbackPageUrl)
        }
    }

    suspend fun collectDomMedia(sessionId: String, fallbackPageUrl: String) {
        val value = evaluateScript(sessionId, WebPageSnifferUtils.DOM_MEDIA_EXTRACT_JS)
            ?.optJSONObject("result")?.optJSONObject("value") ?: return
        value.optString("title").takeIf { it.isNotBlank() }?.let { pageTitleBySession[sessionId] = it }
        val structured = WebPageDashExtractor.parseStructuredMedia(value, fallbackPageUrl, browserUserAgent)
        publishStructured(sessionId, structured)

        val pageHref = WebPageSnifferUtils.validateWebPageUrl(value.optString("href")) ?: fallbackPageUrl
        val urls = value.optJSONArray("urls") ?: return
        val pendingResources = ArrayList<CapturedResource>()
        for (i in 0 until urls.length()) {
            if (closed.get()) return
            val validated = WebPageSnifferUtils.validateWebPageUrl(urls.optString(i)) ?: continue
            if (validated in dashBackupsBySession[sessionId].orEmpty() || !seenDomUrls.add(validated)) continue
            val resource = classifyResource(
                validated, 200, null, null, -1L,
                WebPageSnifferUtils.safeFallbackReferer(pageHref, validated),
            ) ?: continue
            pendingResources.add(resource)
        }
        if (pendingResources.isEmpty()) return
        prefetchCookies(sessionId, pendingResources.map { it.url })
        // 倒序提交以抵消服务层头插法，使 DOM 靠前的视频/音频保持在列表顶部
        for (resource in pendingResources.asReversed()) {
            if (closed.get()) return
            emitCaptured(resource.copy(cookieHeader = fetchMemoryCookieHeader(sessionId, resource.url)), null)
        }
    }

    private suspend fun publishStructured(sessionId: String, result: StructuredMediaResult) {
        if (result.hasDashMetadata) {
            val emittedUrls = result.resources.mapTo(HashSet()) { it.url }
            dashBackupsBySession.compute(sessionId) { _, prev ->
                (prev.orEmpty() + result.knownDashUrls) - emittedUrls
            }
            result.resources.firstOrNull { it.kind == SnifferResourceKind.AUDIO }?.let { audio ->
                latestDashAudioBySession[sessionId] = DashAudioTrack(audio.url, audio.contentLength)
            }
        }
        val urlsToPrefetch = result.resources.flatMap { listOfNotNull(it.url, it.companionAudioUrl) }
        prefetchCookies(sessionId, urlsToPrefetch)
        // 倒序提交结构化轨道，经服务层头插后保持 4K -> 1080P -> 720P -> 音频 的高画质优先顺序
        for (item in result.resources.asReversed()) {
            if (closed.get() || sessionId !in attachedSessions) return
            seenDomUrls.add(item.url)
            val cookie = fetchMemoryCookieHeader(sessionId, item.url)
            val audioCookie = item.companionAudioUrl?.let { fetchMemoryCookieHeader(sessionId, it) }
            emitCaptured(item.copy(cookieHeader = cookie, companionAudioCookieHeader = audioCookie), null)
        }
    }

    suspend fun sendCommand(
        method: String,
        params: JSONObject = JSONObject(),
        sessionId: String? = null,
        timeoutMs: Long = 4_000L,
    ): JSONObject? {
        if (closed.get()) return null
        val socket = ws ?: return null
        val id = nextCommandId.incrementAndGet()
        val command = JSONObject().put("id", id).put("method", method).put("params", params)
        if (sessionId != null) command.put("sessionId", sessionId)
        val reply = CompletableDeferred<JSONObject?>()
        if (closed.get()) return null
        pendingCalls[id] = reply
        try {
            if (closed.get() || !socket.send(command.toString())) return null
            return withTimeoutOrNull(timeoutMs) { reply.await() }
        } finally {
            pendingCalls.remove(id, reply)
        }
    }

    suspend fun gracefulCloseBrowser() {
        if (!closed.get()) sendCommand("Browser.close", timeoutMs = 800L)
    }

    @Synchronized
    fun closeSocket() {
        closed.set(true)
        try {
            ws?.close(1000, null)
        } finally {
            ws = null
            terminate(IllegalStateException("CDP WebSocket closed"))
        }
    }

    private fun terminate(cause: Throwable) {
        closed.set(true)
        opened.completeExceptionally(cause)
        failAllPending()
        pendingImageByKey.clear()
        pendingSizeByKey.clear()
        pendingManifests.clear()
        cookieCache.clear()
    }

    private fun failAllPending() {
        pendingCalls.values.forEach { it.complete(null) }
        pendingCalls.clear()
        enableDeferredBySession.values.forEach { it.complete(Unit) }
        firstPageAttached.complete("")
        primaryLoadFired.complete(Unit)
    }

    private fun handleEvent(method: String, params: JSONObject, sessionId: String) {
        val requestId = params.optString("requestId")
        val key = "$sessionId:$requestId"
        when (method) {
            "Target.attachedToTarget" -> {
                val info = params.optJSONObject("targetInfo") ?: return
                val type = info.optString("type")
                val sid = params.optString("sessionId")
                val target = info.optString("targetId")
                if ((type != "page" && type != "iframe") || sid.isBlank() || target.isBlank()) return
                if (registerTarget(target, sid, type) == sid) {
                    scope.launch {
                        try {
                            enableDomainsForSession(sid)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // The target may disappear while domains are being enabled.
                        }
                    }
                }
            }
            "Target.detachedFromTarget" -> detachSession(params.optString("sessionId"))
            "Page.loadEventFired" -> {
                if (navigationStarted.get() && sessionId == primarySessionId) primaryLoadFired.complete(Unit)
            }
            "Network.requestWillBeSent" -> trackRequest(key, params)
            "Network.requestServedFromCache" -> {
                val tracked = requestMetaByKey[key] ?: return
                if (!tracked.method.equals("GET", ignoreCase = true)) return
                val resource = classifyResource(tracked.url, 200, null, null, -1L, tracked.referer) ?: return
                captureWithoutBody(sessionId, resource)
            }
            "Network.responseReceived" -> handleResponse(key, sessionId, requestId, params)
            "Network.loadingFinished" -> {
                requestMetaByKey.remove(key)
                val encodedLength = params.optLong("encodedDataLength", -1L)
                val manifest = pendingManifests.remove(key)
                if (manifest != null) {
                    launchCapture { finishManifest(manifest) }
                }
                val pendingSize = pendingSizeByKey.remove(key)
                if (pendingSize != null) {
                    if (pendingSize.resource.kind == SnifferResourceKind.IMAGE && encodedLength in 1L until 1024L) {
                        // 缩略图额度用尽后依然丢弃 <1KB 像素级追踪图
                    } else if (encodedLength > 0L) {
                        captureWithoutBody(pendingSize.sessionId, pendingSize.resource.copy(contentLength = encodedLength))
                    } else if (pendingSize.deferredEmission) {
                        captureWithoutBody(pendingSize.sessionId, pendingSize.resource)
                    }
                }
                val image = pendingImageByKey.remove(key) ?: return
                if (image.resource.contentLength <= 0L && encodedLength in 1L until 1024L) return
                launchCapture { finishImage(image, encodedLength) }
            }
            "Network.loadingFailed" -> {
                requestMetaByKey.remove(key)
                pendingImageByKey.remove(key)
                pendingSizeByKey.remove(key)
                pendingManifests.remove(key)
            }
        }
    }

    @Synchronized
    private fun detachSession(sid: String) {
        if (sid.isBlank()) return
        attachedSessions.remove(sid)
        pageSessionIds.remove(sid)
        enableDeferredBySession.remove(sid)?.complete(Unit)
        attachedTargetIds.entries.removeIf { it.value == sid }
        val prefix = "$sid:"
        requestMetaByKey.keys.removeIf { it.startsWith(prefix) }
        pendingImageByKey.keys.removeIf { it.startsWith(prefix) }
        pendingSizeByKey.keys.removeIf { it.startsWith(prefix) }
        pendingManifests.keys.removeIf { it.startsWith(prefix) }
        dashBackupsBySession.remove(sid)
        latestDashAudioBySession.remove(sid)
        unpairedDashVideosBySession.remove(sid)
        pageTitleBySession.remove(sid)
        cookieCache.removeSession(sid)
    }

    private fun trackRequest(key: String, params: JSONObject) {
        // Redirects reuse the request id, including when the new URL isn't trackable.
        requestMetaByKey.remove(key)
        pendingImageByKey.remove(key)
        pendingSizeByKey.remove(key)
        pendingManifests.remove(key)
        val request = params.optJSONObject("request") ?: return
        val url = WebPageSnifferUtils.validateWebPageUrl(request.optString("url")) ?: return
        val explicitReferer = WebPageSnifferUtils.headerIgnoreCase(request.optJSONObject("headers"), "referer")
            ?.let(WebPageSnifferUtils::validateWebPageUrl)
        val docUrl = WebPageSnifferUtils.validateWebPageUrl(params.optString("documentURL"))
        val referer = explicitReferer ?: WebPageSnifferUtils.safeFallbackReferer(docUrl ?: pageHintUrl, url)
        if (requestMetaByKey.size >= WebPageSnifferUtils.MAX_TRACKED_REQUESTS) {
            requestMetaByKey.entries.sortedBy { it.value.createdSeq }
                .take(requestMetaByKey.size / 2)
                .forEach { requestMetaByKey.remove(it.key, it.value) }
        }
        requestMetaByKey[key] = RequestMeta(
            url, request.optString("method", "GET"), referer, docUrl ?: pageHintUrl, requestSequence.incrementAndGet(),
        )
    }

    private fun handleResponse(key: String, sessionId: String, requestId: String, params: JSONObject) {
        val response = params.optJSONObject("response") ?: return
        val url = WebPageSnifferUtils.validateWebPageUrl(response.optString("url")) ?: return
        val tracked = requestMetaByKey[key]
        if (tracked != null && !tracked.method.equals("GET", ignoreCase = true)) return
        val headers = response.optJSONObject("headers")
        fun header(name: String) = WebPageSnifferUtils.headerIgnoreCase(headers, name)?.trim()
        val status = response.optInt("status")
        val cl = header("content-length")?.toLongOrNull()?.takeIf { it >= 0L }
        val rangeTotal = header("content-range")?.substringAfterLast('/', "")?.trim()
            ?.toLongOrNull()?.takeIf { it >= 0L }
        val totalLength = if (status == 206) rangeTotal ?: -1L else rangeTotal ?: cl ?: -1L
        val contentType = header("content-type")?.takeIf { it.isNotBlank() }
            ?: response.optString("mimeType").takeIf { it.isNotBlank() }
        val isHls = isHlsPlaylist(url, contentType)
        if (status == 200 && requestId.isNotBlank() && sessionId.isNotBlank() && pendingManifests.size < 32) {
            val docUrl = tracked?.documentUrl ?: pageHintUrl
            if (isBilibiliPlayUrl(url, contentType) && (cl == null || cl <= MAX_BILI_PLAYURL_BYTES)) {
                pendingManifests[key] = PendingManifest(sessionId, requestId, url, docUrl, ManifestKind.BILIBILI_PLAYURL)
                return
            }
            if (isHls && (cl == null || cl <= WebPageDashExtractor.MAX_PLAYLIST_BYTES)) {
                pendingManifests[key] = PendingManifest(sessionId, requestId, url, docUrl, ManifestKind.HLS_PLAYLIST)
            }
        }
        val effectiveLength = if (isHls) -1L else totalLength
        val resource = classifyResource(
            url, if (status == 304) 200 else status, contentType, header("content-disposition"),
            effectiveLength, tracked?.referer ?: WebPageSnifferUtils.safeFallbackReferer(pageHintUrl, url),
        ) ?: return
        val contentEncoding = header("content-encoding").orEmpty().lowercase()
        val isIdentityEncoding = contentEncoding.isEmpty() || contentEncoding == "identity"
        val isUncached200 = status == 200 &&
            !response.optBoolean("fromDiskCache") &&
            !response.optBoolean("fromServiceWorker") &&
            requestId.isNotBlank() &&
            sessionId.isNotBlank() &&
            isIdentityEncoding
        val wantsThumb = resource.kind == SnifferResourceKind.IMAGE && (status == 200 || status == 304) &&
            (cl == null || cl in 1024L..WebPageSnifferUtils.MAX_THUMB_BODY_BYTES.toLong()) &&
            thumbBudget.get() > 0 && pendingImageByKey.size < WebPageSnifferUtils.MAX_PENDING_IMAGES
        if (wantsThumb && requestId.isNotBlank() && sessionId.isNotBlank()) {
            pendingImageByKey[key] = PendingImageBody(sessionId, requestId, resource)
        } else if (resource.kind == SnifferResourceKind.IMAGE && isUncached200 &&
            effectiveLength <= 0L && pendingSizeByKey.size < WebPageSnifferUtils.MAX_PENDING_IMAGES
        ) {
            pendingSizeByKey[key] = PendingSizeTrack(sessionId, resource, deferredEmission = true)
        } else {
            if (resource.kind != SnifferResourceKind.IMAGE && resource.kind != SnifferResourceKind.LIVE &&
                isUncached200 && effectiveLength <= 0L && pendingSizeByKey.size < WebPageSnifferUtils.MAX_PENDING_IMAGES
            ) {
                pendingSizeByKey[key] = PendingSizeTrack(sessionId, resource, deferredEmission = false)
            }
            captureWithoutBody(sessionId, resource)
        }
    }

    private fun classifyResource(
        url: String,
        status: Int,
        contentType: String?,
        disposition: String?,
        length: Long,
        referer: String?,
    ): CapturedResource? {
        val cls = SnifferClassifier.classify(
            url = url, statusCode = status, contentType = contentType, contentDisposition = disposition,
            contentLength = length, scope = SnifferCaptureScope.ALL_MEDIA,
        ) ?: return null
        return CapturedResource(
            id = UUID.randomUUID().toString(),
            url = url,
            host = url.toHttpUrlOrNull()?.host ?: return null,
            kind = cls.kind,
            formatBadge = cls.formatBadge,
            extension = cls.extension,
            contentType = contentType,
            contentLength = length,
            suggestedFilename = SnifferClassifier.deriveFilename(url, disposition, cls),
            referer = referer,
            userAgent = browserUserAgent,
        )
    }

    private fun launchCapture(block: suspend () -> Unit) {
        inFlightCaptures.incrementAndGet()
        scope.launch {
            try {
                if (!closed.get()) block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An individual capture failure must not cancel sibling captures.
            }
        }.invokeOnCompletion { inFlightCaptures.decrementAndGet() }
    }

    private fun captureWithoutBody(sessionId: String, resource: CapturedResource) {
        if (resource.url in dashBackupsBySession[sessionId].orEmpty()) {
            if (resource.dedupKey !in capturedDedupKeys) return
            launchCapture {
                emitCaptured(resource.copy(cookieHeader = fetchMemoryCookieHeader(sessionId, resource.url)), null)
            }
            return
        }

        val isDashAudio = resource.kind == SnifferResourceKind.AUDIO &&
            (resource.extension == "m4a" ||
                resource.url.substringBefore('?').endsWith(".m4s", ignoreCase = true) ||
                resource.contentType.orEmpty().startsWith("audio/mp4", ignoreCase = true))
        if (isDashAudio) {
            val audioTrack = DashAudioTrack(resource.url, resource.contentLength)
            latestDashAudioBySession[sessionId] = audioTrack
            unpairedDashVideosBySession.remove(sessionId)?.values?.forEach { vid ->
                launchCapture {
                    val cookieHeader = fetchMemoryCookieHeader(sessionId, vid.url)
                    val audioCookie = fetchMemoryCookieHeader(sessionId, audioTrack.url)
                    val combinedLen = if (vid.contentLength > 0L && audioTrack.contentLength > 0L) {
                        vid.contentLength + audioTrack.contentLength
                    } else vid.contentLength
                    emitCaptured(
                        vid.copy(
                            contentLength = combinedLen,
                            cookieHeader = cookieHeader,
                            companionAudioUrl = audioTrack.url,
                            companionAudioCookieHeader = audioCookie,
                            extension = "mp4",
                            formatBadge = "DASH·合流",
                            suggestedFilename = vid.suggestedFilename.substringBeforeLast('.') + ".mp4",
                        ),
                        null,
                    )
                }
            }
        }

        var effectiveResource = resource
        if (resource.kind == SnifferResourceKind.VIDEO && resource.extension == "m4s") {
            val audioTrack = latestDashAudioBySession[sessionId]
            if (audioTrack != null) {
                val combinedLen = if (resource.contentLength > 0L && audioTrack.contentLength > 0L) {
                    resource.contentLength + audioTrack.contentLength
                } else resource.contentLength
                effectiveResource = resource.copy(
                    contentLength = combinedLen,
                    companionAudioUrl = audioTrack.url,
                    extension = "mp4",
                    formatBadge = "DASH·合流",
                    suggestedFilename = resource.suggestedFilename.substringBeforeLast('.') + ".mp4",
                )
            } else {
                val unpairedVideos = unpairedDashVideosBySession.computeIfAbsent(sessionId) { ConcurrentHashMap() }
                if (unpairedVideos.size < 16) unpairedVideos[resource.dedupKey] = resource
            }
        }

        launchCapture {
            val cookieHeader = fetchMemoryCookieHeader(sessionId, resource.url)
            val audioCookie = effectiveResource.companionAudioUrl?.let { fetchMemoryCookieHeader(sessionId, it) }
            emitCaptured(
                effectiveResource.copy(cookieHeader = cookieHeader, companionAudioCookieHeader = audioCookie),
                null,
            )
        }
    }

    private suspend fun finishImage(pendingImg: PendingImageBody, encodedDataLength: Long) {
        val maxBytes = WebPageSnifferUtils.MAX_THUMB_BODY_BYTES
        var previewBytes: ByteArray? = null
        var decodedLength = -1L
        if ((encodedDataLength <= 0L || encodedDataLength <= maxBytes) && thumbBudget.get() > 0) {
            val result = sendCommand(
                "Network.getResponseBody",
                JSONObject().put("requestId", pendingImg.requestId),
                pendingImg.sessionId,
            )
            if (result != null) {
                val rawBody = result.optString("body")
                val decoded = if (result.optBoolean("base64Encoded")) {
                    if (rawBody.length <= maxBytes.toLong() * 4L / 3L + 64L) {
                        try {
                            Base64.getDecoder().decode(rawBody)
                        } catch (_: IllegalArgumentException) {
                            null
                        }
                    } else null
                } else if (rawBody.isNotEmpty() && rawBody.length <= maxBytes) {
                    // 文本型 SVG 等图片响应 Chromium 返回 base64Encoded=false
                    rawBody.toByteArray(Charsets.UTF_8)
                } else null
                if (decoded != null) {
                    decodedLength = decoded.size.toLong()
                    if (decoded.size in 1024..maxBytes) previewBytes = decoded
                }
            }
        }
        val resource = pendingImg.resource
        val effectiveLen = when {
            resource.contentLength > 0L -> resource.contentLength
            decodedLength >= 0L -> decodedLength
            encodedDataLength > 0L -> encodedDataLength
            else -> resource.contentLength
        }
        if (effectiveLen in 0L until 1024L) return
        if (previewBytes != null && thumbBudget.decrementAndGet() < 0) previewBytes = null
        val finalRes = resource.copy(
            contentLength = effectiveLen,
            cookieHeader = fetchMemoryCookieHeader(pendingImg.sessionId, resource.url),
        )
        emitCaptured(finalRes, previewBytes)
    }

    private fun isBilibiliPlayUrl(url: String, contentType: String?): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        val host = parsed.host.lowercase()
        if (host != "bilibili.com" && !host.endsWith(".bilibili.com")) return false
        val path = parsed.encodedPath.lowercase()
        if (!path.contains("/playurl")) return false
        val mime = contentType.orEmpty().lowercase()
        return mime.isBlank() || mime.contains("json") || mime.contains("text/plain")
    }

    private fun isHlsPlaylist(url: String, contentType: String?): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        if (path.endsWith(".m3u8")) return true
        return contentType.orEmpty().contains("mpegurl", ignoreCase = true)
    }

    private suspend fun finishManifest(pending: PendingManifest) {
        if (closed.get() || pending.sessionId !in attachedSessions) return
        val maxBytes = when (pending.kind) {
            ManifestKind.BILIBILI_PLAYURL -> MAX_BILI_PLAYURL_BYTES
            ManifestKind.HLS_PLAYLIST -> WebPageDashExtractor.MAX_PLAYLIST_BYTES
        }
        val responseBody = sendCommand(
            "Network.getResponseBody",
            JSONObject().put("requestId", pending.requestId),
            pending.sessionId,
        ) ?: return
        val rawBody = responseBody.optString("body")
        if (rawBody.isBlank()) return
        val bodyText = if (responseBody.optBoolean("base64Encoded")) {
            if (rawBody.length > maxBytes.toLong() * 4L / 3L + 64L) return
            val decoded = try {
                Base64.getDecoder().decode(rawBody)
            } catch (_: IllegalArgumentException) {
                return
            }
            if (decoded.size > maxBytes) return
            decoded.toString(Charsets.UTF_8)
        } else {
            if (rawBody.length > maxBytes) return
            rawBody
        }
        val title = pageTitleBySession[pending.sessionId]
            ?: evaluateScript(pending.sessionId, "(document.title || '').trim().slice(0, 60)")
                ?.optJSONObject("result")?.optString("value")
                ?.takeIf { it.isNotBlank() }
                ?.also { pageTitleBySession[pending.sessionId] = it }
            ?: ""
        when (pending.kind) {
            ManifestKind.BILIBILI_PLAYURL -> {
                val structured = WebPageDashExtractor.parseBilibiliPlayInfoJson(
                    bodyText, pending.documentUrl, title, browserUserAgent,
                )
                if (structured.resources.isNotEmpty()) publishStructured(pending.sessionId, structured)
            }
            ManifestKind.HLS_PLAYLIST -> {
                val variants = WebPageDashExtractor.parseMasterM3u8Variants(
                    bodyText, pending.url, pending.documentUrl, title, browserUserAgent,
                )
                prefetchCookies(pending.sessionId, variants.map { it.url })
                // 倒序提交使高画质变体经服务层头插后位于列表顶部
                for (variant in variants.asReversed()) {
                    if (closed.get() || pending.sessionId !in attachedSessions) return
                    val cookie = fetchMemoryCookieHeader(pending.sessionId, variant.url)
                    emitCaptured(variant.copy(cookieHeader = cookie), null)
                }
            }
        }
    }

    private suspend fun prefetchCookies(sessionId: String, urls: Collection<String>) {
        cookieCache.prefetch(sessionId, urls) { sid, canonicalUrls ->
            val arr = JSONArray()
            canonicalUrls.forEach { arr.put(it) }
            sendCommand("Network.getCookies", JSONObject().put("urls", arr), sid)?.optJSONArray("cookies")
        }
    }

    private fun emitCaptured(resource: CapturedResource, previewBytes: ByteArray?) {
        if (!closed.get()) {
            capturedDedupKeys.add(resource.dedupKey)
            onResourceCaptured(resource, previewBytes)
        }
    }

    private suspend fun fetchMemoryCookieHeader(sessionId: String, url: String): String? =
        cookieCache.header(sessionId, url)

    companion object {
        private const val MAX_BILI_PLAYURL_BYTES = 2 * 1024 * 1024
    }
}
