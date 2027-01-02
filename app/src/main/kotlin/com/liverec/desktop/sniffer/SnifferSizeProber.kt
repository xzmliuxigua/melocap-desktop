package com.liverec.desktop.sniffer

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

/**
 * 轻量后台文件大小探测器：
 * - 始终直连不经过系统代理（防止全局代理模式下形成回环），生产环境强制公网地址校验防 SSRF；
 * - 先发 HEAD，遇不支持或 200 缺 Content-Length 时自动回退 `Range: bytes=0-0` 读取 `Content-Range` 总长。
 */
internal class SnifferSizeProber(
    baseClient: OkHttpClient = defaultProbeClient(),
    private val allowLoopbackForTest: Boolean = false,
    private val perAttemptTimeoutMs: Long = 6_000L,
) {
    private val probeClient: OkHttpClient = SnifferHttpTransport.createDirectClient(baseClient).let {
        if (allowLoopbackForTest) it else SnifferHttpTransport.publicOnly(it)
    }

    suspend fun probeContentLength(
        context: SnifferRequestContext,
        maxRedirects: Int = 5,
    ): Long {
        if (context.url.isBlank()) return -1L
        var skipRange = false
        val headLength = try {
            withTimeoutOrNull(perAttemptTimeoutMs) {
                SnifferHttpTransport.openWithSafeRedirects(
                    client = probeClient,
                    context = context,
                    method = "HEAD",
                    maxRedirects = maxRedirects,
                    allowLoopbackTarget = allowLoopbackForTest,
                ).use { resp ->
                    if (resp.code == 404 || resp.code == 410) {
                        skipRange = true
                        return@use -1L
                    }
                    if (resp.code in 200..299) {
                        resp.header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: -1L
                    } else {
                        -1L
                    }
                }
            } ?: -1L
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            -1L
        }

        if (headLength > 0L || skipRange) return headLength

        return try {
            withTimeoutOrNull(perAttemptTimeoutMs) {
                SnifferHttpTransport.openWithSafeRedirects(
                    client = probeClient,
                    context = context,
                    method = "GET",
                    rangeHeader = "bytes=0-0",
                    maxRedirects = maxRedirects,
                    allowLoopbackTarget = allowLoopbackForTest,
                ).use { resp ->
                    if (resp.code !in 200..299) return@use -1L
                    val rangeTotal = parseContentRangeTotal(resp.header("Content-Range"))
                    if (resp.code == 206) {
                        rangeTotal ?: -1L
                    } else {
                        rangeTotal ?: resp.header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: -1L
                    }
                }
            } ?: -1L
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            -1L
        }
    }

    suspend fun probeResourceSize(resource: CapturedResource): Long {
        if (resource.kind == SnifferResourceKind.LIVE) return -1L
        val primary = probeContentLength(resource.toVideoRequestContext())
        if (primary <= 0L) return -1L
        val audioCtx = resource.toCompanionAudioRequestContext() ?: return primary
        val audio = probeContentLength(audioCtx)
        return if (audio > 0L) primary + audio else primary
    }

    companion object {
        private fun defaultProbeClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(4, 30, TimeUnit.SECONDS))
            .build()

        internal fun parseContentRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            return header.substringAfterLast('/', "").trim().toLongOrNull()?.takeIf { it > 0L }
        }
    }
}

/**
 * 有界并发后台大小探测协调器：
 * - 对同一 `dedupKey` 去重不重复发包，限制最大排队数防止百图页面打爆连接；
 * - 携带清空代际号，清空列表或关机后自动忽略在途过期回写。
 */
internal class SnifferSizeProbeCoordinator(
    private val scope: CoroutineScope,
    private val prober: SnifferSizeProber = SnifferSizeProber(),
    maxConcurrent: Int = 4,
    private val maxQueued: Int = 64,
    private val currentGeneration: () -> Long,
    private val isShuttingDown: () -> Boolean,
    private val onSizeResolved: (dedupKey: String, sizeBytes: Long) -> Unit,
) {
    private val semaphore = Semaphore(maxConcurrent.coerceIn(1, 8))
    private val pending = AtomicInteger(0)
    private val attemptedKeys = ConcurrentHashMap.newKeySet<String>()
    private val batchJob = AtomicReference<CompletableJob>(SupervisorJob(scope.coroutineContext[Job]))

    fun enqueueIfNeeded(resource: CapturedResource, generation: Long) {
        if (isShuttingDown() || resource.kind == SnifferResourceKind.LIVE || resource.contentLength > 0L) return
        val key = resource.dedupKey
        if (attemptedKeys.size >= MAX_ATTEMPTED_KEYS) return
        if (!attemptedKeys.add(key)) return
        if (pending.incrementAndGet() > maxQueued) {
            pending.decrementAndGet()
            attemptedKeys.remove(key)
            return
        }
        val activeBatch = batchJob.get()
        scope.launch(activeBatch) {
            try {
                semaphore.withPermit {
                    if (isShuttingDown() || currentGeneration() != generation) return@withPermit
                    val resolved = prober.probeResourceSize(resource)
                    if (resolved > 0L && !isShuttingDown() && currentGeneration() == generation) {
                        onSizeResolved(key, resolved)
                    }
                }
            } finally {
                pending.decrementAndGet()
            }
        }
    }

    fun reset() {
        val prev = batchJob.getAndSet(SupervisorJob(scope.coroutineContext[Job]))
        prev.cancel()
        attemptedKeys.clear()
    }

    companion object {
        private const val MAX_ATTEMPTED_KEYS = 256
    }
}
