package com.liverec.desktop.translate

import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SubtitleModelConfig
import com.liverec.desktop.postprocess.FFmpegEngine
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class CloudAsrAndVadTest {

    private fun synthSinePcm(
        totalSeconds: Double,
        amplitudeAtSec: (Double) -> Float,
    ): ByteArray {
        val sampleRate = AudioVadSegmenter.SAMPLE_RATE
        val totalSamples = (totalSeconds * sampleRate).toInt()
        val samples = FloatArray(totalSamples) { i ->
            val t = i.toDouble() / sampleRate
            val amp = amplitudeAtSec(t)
            if (amp <= 0f) 0f else (amp * sin(2.0 * PI * 440.0 * t)).toFloat()
        }
        return WavEncoder.toPcm16le(samples)
    }

    private fun writeWav(dir: File, name: String, pcm: ByteArray): File {
        val file = File(dir, name)
        file.writeBytes(WavEncoder.encodePcm16leToWav(pcm, sampleRate = AudioVadSegmenter.SAMPLE_RATE))
        return file
    }

    @Test
    fun `AudioVadSegmenter splits clean utterances skips silence and slices valid wav chunks`() {
        val tmpDir = Files.createTempDirectory("vad-clean-test").toFile()
        try {
            val pcm = synthSinePcm(totalSeconds = 9.0) { t ->
                when {
                    t in 0.5..2.5 -> 0.25f
                    t in 3.8..5.6 -> 0.22f
                    t in 7.0..8.2 -> 0.20f
                    else -> 0f
                }
            }
            val wav = writeWav(tmpDir, "clean.wav", pcm)
            val range = AudioVadSegmenter.inspectPcm16Mono16kWav(wav)
            assertNotNull(range)
            assertEquals(9_000L, range!!.durationMillis)

            val spans = AudioVadSegmenter.segmentWavFile(
                wavFile = wav,
                dataRange = range,
                enableVad = true,
                minSilenceSec = 0.35f,
                maxSpeechSec = 5,
            )
            assertEquals("Expected 3 distinct utterances, got $spans", 3, spans.size)
            assertTrue(spans[0].startMillis in 200L..600L)
            assertTrue(spans[0].endMillis in 2400L..2800L)
            assertTrue(spans[1].startMillis in 3500L..3900L)
            assertTrue(spans[1].endMillis in 5500L..5900L)
            assertTrue(spans[2].startMillis in 6700L..7100L)
            assertTrue(spans[2].endMillis in 8100L..8500L)

            java.io.RandomAccessFile(wav, "r").use { raf ->
                val sliceBytes = AudioVadSegmenter.readSegmentWav(raf, range, spans[1])
                assertTrue(sliceBytes.size > 44)
                assertEquals("RIFF", String(sliceBytes, 0, 4, Charsets.US_ASCII))
                assertEquals("WAVE", String(sliceBytes, 8, 4, Charsets.US_ASCII))
                val sliceFile = File(tmpDir, "slice.wav").apply { writeBytes(sliceBytes) }
                val sliceRange = AudioVadSegmenter.inspectPcm16Mono16kWav(sliceFile)
                assertNotNull(sliceRange)
                assertEquals(spans[1].durationMillis, sliceRange!!.durationMillis)
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `AudioVadSegmenter skips pure silence and adapts to continuous game BGM`() {
        val tmpDir = Files.createTempDirectory("vad-noise-test").toFile()
        try {
            // 1. Pure silence -> 0 spans
            val silentWav = writeWav(tmpDir, "silent.wav", synthSinePcm(4.0) { 0.0005f })
            val silentRange = AudioVadSegmenter.inspectPcm16Mono16kWav(silentWav)!!
            val silentSpans = AudioVadSegmenter.segmentWavFile(silentWav, silentRange, true, 0.35f, 5)
            assertTrue("Pure silence should emit zero segments", silentSpans.isEmpty())

            // 2. Game BGM noise floor (0.02) + 2 speech bursts (0.18) -> detects 2 segments
            val noisyWav = writeWav(tmpDir, "game.wav", synthSinePcm(8.0) { t ->
                when {
                    t in 1.0..2.8 -> 0.18f
                    t in 5.0..6.8 -> 0.16f
                    else -> 0.02f
                }
            })
            val noisyRange = AudioVadSegmenter.inspectPcm16Mono16kWav(noisyWav)!!
            val noisySpans = AudioVadSegmenter.segmentWavFile(noisyWav, noisyRange, true, 0.35f, 5)
            assertEquals("Expected 2 speech segments over BGM, got $noisySpans", 2, noisySpans.size)
            assertTrue(noisySpans[0].startMillis in 700L..1200L)
            assertTrue(noisySpans[1].startMillis in 4700L..5200L)

            // 3. Flat constant BGM (0.02) without speech bursts -> 0 segments
            val flatBgmRms = FloatArray(500) { if (it % 2 == 0) 0.020f else 0.023f }
            val flatSpans = AudioVadSegmenter.planSegments(
                frameRms = flatBgmRms,
                totalSamples = 500L * AudioVadSegmenter.FRAME_SAMPLES,
                enableVad = true,
            )
            assertTrue("Flat ambient BGM should not trigger speech segments, got $flatSpans", flatSpans.isEmpty())

            // 4. Soft microphone speech (0.008) in same block as loud SFX burst (0.30) -> soft speech still captured
            val softWithBoomRms = FloatArray(300) { f ->
                val sec = f * 0.02
                when {
                    sec in 1.0..2.5 -> 0.008f
                    sec in 4.0..4.4 -> 0.30f
                    else -> 0.0002f
                }
            }
            val softSpans = AudioVadSegmenter.planSegments(
                frameRms = softWithBoomRms,
                totalSamples = 300L * AudioVadSegmenter.FRAME_SAMPLES,
                enableVad = true,
            )
            assertEquals("Soft speech should not be suppressed by loud SFX in block, got $softSpans", 2, softSpans.size)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `AudioVadSegmenter splits continuous speech at energy valleys and supports fixed chunking when VAD disabled`() {
        // 12 seconds continuous speech with quiet dips around 4.2s and 8.4s (maxSpeechSec = 5)
        val frameCount = 600 // 12s @ 20ms
        val rms = FloatArray(frameCount) { f ->
            val sec = f * 0.02
            when {
                abs(sec - 4.2) < 0.08 -> 0.015f
                abs(sec - 8.4) < 0.08 -> 0.015f
                else -> 0.14f
            }
        }
        val totalSamples = frameCount.toLong() * AudioVadSegmenter.FRAME_SAMPLES
        val valleySpans = AudioVadSegmenter.planSegments(
            frameRms = rms,
            totalSamples = totalSamples,
            enableVad = true,
            minSilenceSec = 0.35f,
            maxSpeechSec = 5,
        )
        assertEquals("Expected 3 valley-split segments, got $valleySpans", 3, valleySpans.size)
        assertTrue("First cut should land near 4.2s valley, got ${valleySpans[0].endMillis}", valleySpans[0].endMillis in 4000L..4400L)
        assertTrue("Second cut should land near 8.4s valley, got ${valleySpans[1].endMillis}", valleySpans[1].endMillis in 8200L..8600L)
        assertEquals(valleySpans[0].endSample, valleySpans[1].startSample)
        assertEquals(valleySpans[1].endSample, valleySpans[2].startSample)

        // enableVad = false -> covers full duration without dropping low-amplitude audio
        val quietRms = FloatArray(1250) { 0.001f } // 25s
        val fixedSpans = AudioVadSegmenter.planSegments(
            frameRms = quietRms,
            totalSamples = 1250L * AudioVadSegmenter.FRAME_SAMPLES,
            enableVad = false,
            fixedChunkSec = 10,
        )
        assertTrue(fixedSpans.size >= 2)
        assertEquals(0L, fixedSpans.first().startMillis)
        assertEquals(25_000L, fixedSpans.last().endMillis)

        // 2. Continuous low-dynamic soft speech (RMS 0.03) must not be dropped as silent
        val softContinuousRms = FloatArray(500) { 0.030f } // 10s
        val softContSpans = AudioVadSegmenter.planSegments(
            frameRms = softContinuousRms,
            totalSamples = 500L * AudioVadSegmenter.FRAME_SAMPLES,
            enableVad = true,
            maxSpeechSec = 5,
        )
        assertTrue("Continuous 0.03 speech must not be dropped", softContSpans.size >= 2)
        softContSpans.forEach { span ->
            assertTrue("Each chunk must stay <= 5000ms, got ${span.durationMillis}", span.durationMillis <= 5_000L)
        }

        // 3. Hard cap check: 5.5s continuous speech with maxSpeechSec = 5 splits into two <=5s chunks without tiny tails
        val overCapFrames = 275 // 5.5s
        val overCapRms = FloatArray(overCapFrames) { 0.12f }
        val cappedSpans = AudioVadSegmenter.planSegments(
            frameRms = overCapRms,
            totalSamples = overCapFrames.toLong() * AudioVadSegmenter.FRAME_SAMPLES,
            enableVad = true,
            maxSpeechSec = 5,
        )
        assertEquals(2, cappedSpans.size)
        assertTrue(cappedSpans[0].durationMillis in 600L..5_000L)
        assertTrue(cappedSpans[1].durationMillis in 600L..5_000L)
        assertEquals(cappedSpans[0].endSample, cappedSpans[1].startSample)

        // 3b. Long continuous speech (> 2 * maxSpeechSec, e.g. 45s) must never hit empty coerceIn range
        val longFrames = 2250 // 45s
        val longRms = FloatArray(longFrames) { 0.14f }
        val longSpans = AudioVadSegmenter.planSegments(
            frameRms = longRms,
            totalSamples = longFrames.toLong() * AudioVadSegmenter.FRAME_SAMPLES,
            enableVad = true,
            maxSpeechSec = 5,
        )
        assertTrue(longSpans.size >= 9)
        assertEquals(0L, longSpans.first().startMillis)
        assertEquals(45_000L, longSpans.last().endMillis)
        longSpans.forEachIndexed { i, span ->
            assertTrue("Long span #$i must be <= 5000ms, got ${span.durationMillis}", span.durationMillis <= 5_000L)
            if (i > 0) assertEquals(longSpans[i - 1].endSample, span.startSample)
        }

        // 4. Streaming enableVad = false directly on WAV file covers full duration without full-file RMS array
        val tmpDir = Files.createTempDirectory("vad-stream-fixed").toFile()
        try {
            val wav = writeWav(tmpDir, "fixed.wav", synthSinePcm(12.0) { 0.01f })
            val range = AudioVadSegmenter.inspectPcm16Mono16kWav(wav)!!
            val streamSpans = AudioVadSegmenter.segmentWavFile(
                wavFile = wav,
                dataRange = range,
                enableVad = false,
                minSilenceSec = 0.35f,
                maxSpeechSec = 5,
                fixedChunkSec = 5,
            )
            assertTrue(streamSpans.size >= 3)
            assertEquals(0L, streamSpans.first().startMillis)
            assertEquals(12_000L, streamSpans.last().endMillis)
            streamSpans.forEach { assertTrue(it.durationMillis <= 5_000L) }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `CloudAsrClient endpoint detection tag cleaning and error formatting`() {
        assertTrue(CloudAsrClient.isSiliconFlowEndpoint(AsrEngine.SILICONFLOW_ASR, "https://example.com/v1"))
        assertTrue(CloudAsrClient.isSiliconFlowEndpoint(AsrEngine.WHISPER_API, "https://api.siliconflow.cn/v1/audio/transcriptions"))
        assertTrue(CloudAsrClient.isSiliconFlowEndpoint(AsrEngine.WHISPER_API, "https://api.siliconflow.com/v1/audio/transcriptions"))
        assertFalse(CloudAsrClient.isSiliconFlowEndpoint(AsrEngine.WHISPER_API, "https://api.openai.com/v1/audio/transcriptions"))
        assertFalse(CloudAsrClient.isSiliconFlowEndpoint(AsrEngine.WHISPER_API, "http://127.0.0.1:8000/v1/audio/transcriptions"))

        assertEquals(
            "你好 世界",
            CloudAsrClient.cleanTranscriptionText("<|zh|><|NEUTRAL|><|Speech|><|woitn|> 你好   世界 "),
        )
        assertEquals(
            "测试文本",
            CloudAsrClient.parseTranscriptionText("""{"text":"<|zh|>测试文本"}"""),
        )

        val emptyBodyMsg = CloudAsrClient.formatHttpError(
            statusCode = 400,
            httpMessage = "Bad Request",
            rawBody = "",
            model = "Qwen/Qwen3-ASR-1.7B",
            audioBytes = 160_000,
            durationMillis = 5_000L,
            traceId = "sf-trace-999",
        )
        assertTrue(emptyBodyMsg.contains("HTTP 400"))
        assertTrue(emptyBodyMsg.contains("Qwen/Qwen3-ASR-1.7B"))
        assertTrue(emptyBodyMsg.contains("5.0s"))
        assertTrue(emptyBodyMsg.contains("sf-trace-999"))
        assertTrue(emptyBodyMsg.contains("服务端未返回详情"))
        assertFalse("Error should never end with blank colon", emptyBodyMsg.trim().endsWith("："))

        val jsonBodyMsg = CloudAsrClient.formatHttpError(
            statusCode = 400,
            httpMessage = "Bad Request",
            rawBody = """{"code":20015,"message":"unsupported audio format"}""",
            model = "Qwen/Qwen3-ASR-1.7B",
            audioBytes = 32_000,
            durationMillis = 1_000L,
        )
        assertTrue(jsonBodyMsg.contains("unsupported audio format"))
    }

    @Test
    fun `BuiltInSubtitleEngine SiliconFlow sends minimal WAV multipart without verbose_json or language and restores timestamps`() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val seq = AtomicInteger(0)
        server.createContext("/v1/audio/transcriptions") { ex ->
            val bodyBytes = ex.requestBody.readBytes()
            val bodyStr = String(bodyBytes, Charsets.ISO_8859_1)
            requests += bodyStr
            val idx = seq.incrementAndGet()
            val reply = when (idx) {
                1 -> """{"text":"<|zh|><|Speech|>第一句开场白"}"""
                else -> """{"text":"第二句精彩操作"}"""
            }.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.sendResponseHeaders(200, reply.size.toLong())
            ex.responseBody.use { it.write(reply) }
        }
        val serverExecutor = Executors.newCachedThreadPool()
        server.executor = serverExecutor
        server.start()

        val tmpDir = Files.createTempDirectory("sf-e2e-test").toFile()
        try {
            val wav = writeWav(
                tmpDir,
                "clip.wav",
                synthSinePcm(7.0) { t ->
                    when {
                        t in 0.5..2.3 -> 0.24f
                        t in 4.2..6.0 -> 0.24f
                        else -> 0f
                    }
                },
            )
            val endpoint = "http://127.0.0.1:${server.address.port}/v1/audio/transcriptions"
            val options = SubtitleOptions(
                moduleEnabled = true,
                engineMode = "cloud",
                allowNetwork = true,
                language = "zh",
                translate = false,
                recognizeOnly = true,
                runtimeRoot = tmpDir.absolutePath,
                asrApiUrl = endpoint,
                asrApiKey = "test-key",
                asrModel = "Qwen/Qwen3-ASR-1.7B",
                subtitleModel = SubtitleModelConfig(
                    asrEngine = AsrEngine.SILICONFLOW_ASR,
                    asrEndpoint = endpoint,
                    asrModel = "Qwen/Qwen3-ASR-1.7B",
                    enableVad = true,
                    vadMinSilenceSec = 0.35f,
                    vadMaxSpeechSec = 5,
                ),
            )

            val stages = mutableListOf<String>()
            val result = BuiltInSubtitleEngine.recognize(wav, options) { stage, _ -> stages += stage }

            assertEquals("Expected 2 WAV uploads for 2 utterances", 2, requests.size)
            requests.forEach { reqBody ->
                assertTrue("Must upload audio/wav", reqBody.contains("Content-Type: audio/wav"))
                assertTrue("Must contain RIFF header", reqBody.contains("RIFF"))
                assertTrue("Must include model field", reqBody.contains("name=\"model\""))
                assertTrue("Must send chosen model", reqBody.contains("Qwen/Qwen3-ASR-1.7B"))
                assertFalse("SiliconFlow must NOT send response_format", reqBody.contains("name=\"response_format\""))
                assertFalse("SiliconFlow must NOT send verbose_json", reqBody.contains("verbose_json"))
                assertFalse("SiliconFlow must NOT send language", reqBody.contains("name=\"language\""))
            }

            assertEquals(2, result.cues.size)
            assertEquals("第一句开场白", result.cues[0].source)
            assertEquals("第二句精彩操作", result.cues[1].source)
            assertTrue("Cue 0 timestamp should align near 0.5..2.3s, got ${result.cues[0]}", result.cues[0].startMillis in 200L..600L && result.cues[0].endMillis in 2200L..2600L)
            assertTrue("Cue 1 timestamp should align near 4.2..6.0s, got ${result.cues[1]}", result.cues[1].startMillis in 3900L..4300L && result.cues[1].endMillis in 5900L..6300L)
            assertTrue(result.cues[0].endMillis < result.cues[1].startMillis)
            assertTrue(stages.any { it.contains("硅基流动识别") })
        } finally {
            server.stop(0)
            serverExecutor.shutdownNow()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `CloudAsrClient retries HTTP 429 and surfaces rich diagnostics on empty HTTP 400 and cancels promptly`() = runBlocking {
        val attempts = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/retry429") { ex ->
            ex.requestBody.readBytes()
            val n = attempts.incrementAndGet()
            if (n <= 2) {
                ex.responseHeaders.add("Retry-After", "0")
                val err = """{"message":"RPM limit reached"}""".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(429, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            } else {
                val ok = """{"text":"限流退避成功"}""".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            }
        }

        server.createContext("/empty400") { ex ->
            ex.requestBody.readBytes()
            ex.responseHeaders.add("x-siliconcloud-trace-id", "trace-empty-400")
            ex.sendResponseHeaders(400, -1) // empty body
            ex.close()
        }

        server.createContext("/slow") { ex ->
            ex.requestBody.readBytes()
            try {
                Thread.sleep(8_000)
                val ok = """{"text":"late"}""".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            } catch (_: Throwable) {
                ex.close()
            }
        }

        server.createContext("/slow-body") { ex ->
            ex.requestBody.readBytes()
            ex.responseHeaders.add("Content-Type", "application/json")
            // Send 200 OK headers immediately, then drip/block body read
            ex.sendResponseHeaders(200, 128)
            try {
                ex.responseBody.write("""{"text":"""".toByteArray(Charsets.UTF_8))
                ex.responseBody.flush()
                Thread.sleep(8_000)
                ex.responseBody.close()
            } catch (_: Throwable) {
                ex.close()
            }
        }

        server.createContext("/html200") { ex ->
            ex.requestBody.readBytes()
            val html = "<!DOCTYPE html><html><body>Login Required</body></html>".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }

        server.createContext("/badjson200") { ex ->
            ex.requestBody.readBytes()
            val bad = """{"error":{"message":"upstream busy"}}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bad.size.toLong())
            ex.responseBody.use { it.write(bad) }
        }

        val serverExecutor = Executors.newCachedThreadPool()
        server.executor = serverExecutor
        server.start()

        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val wavBytes = WavEncoder.encodePcm16leToWav(ByteArray(3200))

            // 1. 429 retry succeeds on 3rd attempt
            val raw = CloudAsrClient.transcribeAudioBytes(
                endpoint = "$base/retry429",
                apiKey = "k",
                model = "Qwen/Qwen3-ASR-1.7B",
                audioBytes = wavBytes,
                durationMillis = 100L,
                maxRetries = 4,
                baseRetryDelayMs = 10L,
            )
            assertEquals(3, attempts.get())
            assertEquals("限流退避成功", CloudAsrClient.parseTranscriptionText(raw))

            // 1b. HTTP-date Retry-After & EndpointUrlPolicy query preservation
            val fixedNow = Instant.parse("2026-11-29T12:00:00Z").toEpochMilli()
            assertEquals(
                5_000L,
                CloudAsrClient.parseRetryAfterMillis("Sun, 29 Nov 2026 12:00:05 GMT", nowMillis = { fixedNow }),
            )
            assertEquals(
                "https://proxy.example.com/openai/deployments/asr/audio/transcriptions?api-version=2024-06-01",
                EndpointUrlPolicy.resolve(
                    "https://proxy.example.com/openai/deployments/asr?api-version=2024-06-01",
                    "/audio/transcriptions",
                    "Whisper",
                ),
            )

            // 2. Empty HTTP 400 produces informative diagnostics
            try {
                CloudAsrClient.transcribeAudioBytes(
                    endpoint = "$base/empty400",
                    apiKey = "k",
                    model = "Qwen/Qwen3-ASR-1.7B",
                    audioBytes = wavBytes,
                    durationMillis = 2500L,
                    maxRetries = 2,
                    baseRetryDelayMs = 10L,
                )
                fail("Expected CloudAsrHttpException")
            } catch (e: CloudAsrHttpException) {
                assertEquals(400, e.statusCode)
                assertTrue("Message missing traceId: ${e.message}", e.message!!.contains("trace-empty-400"))
                assertTrue("Message missing model: ${e.message}", e.message!!.contains("Qwen/Qwen3-ASR-1.7B"))
                assertTrue("Message missing fallback text: ${e.message}", e.message!!.contains("服务端未返回详情"))
            }

            // 2b. HTTP 200 HTML / error-object payloads are rejected instead of written into SRT
            assertTrue(
                runCatching {
                    CloudAsrClient.transcribeAudioBytes(
                        endpoint = "$base/html200",
                        apiKey = "k",
                        model = "Qwen/Qwen3-ASR-1.7B",
                        audioBytes = wavBytes,
                        maxRetries = 0,
                    )
                }.exceptionOrNull() is IOException,
            )
            assertTrue(
                runCatching {
                    CloudAsrClient.transcribeAudioBytes(
                        endpoint = "$base/badjson200",
                        apiKey = "k",
                        model = "Qwen/Qwen3-ASR-1.7B",
                        audioBytes = wavBytes,
                        maxRetries = 0,
                    )
                }.exceptionOrNull() is IOException,
            )

            // 3. Cancellation aborts in-flight HTTP call quickly (before headers AND while streaming body)
            val t0 = System.currentTimeMillis()
            val job = launch(Dispatchers.IO) {
                CloudAsrClient.transcribeAudioBytes(
                    endpoint = "$base/slow",
                    apiKey = "k",
                    model = "Qwen/Qwen3-ASR-1.7B",
                    audioBytes = wavBytes,
                    maxRetries = 0,
                )
            }
            delay(150)
            job.cancel()
            job.join()
            val elapsed = System.currentTimeMillis() - t0
            assertTrue("Expected prompt header cancel (< 2500ms), took ${elapsed}ms", elapsed < 2500L)

            val t1 = System.currentTimeMillis()
            val bodyJob = launch(Dispatchers.IO) {
                CloudAsrClient.transcribeAudioBytes(
                    endpoint = "$base/slow-body",
                    apiKey = "k",
                    model = "Qwen/Qwen3-ASR-1.7B",
                    audioBytes = wavBytes,
                    maxRetries = 0,
                )
            }
            delay(200)
            bodyJob.cancel()
            bodyJob.join()
            val bodyElapsed = System.currentTimeMillis() - t1
            assertTrue("Expected prompt body-stream cancel (< 2500ms), took ${bodyElapsed}ms", bodyElapsed < 2500L)
        } finally {
            server.stop(0)
            serverExecutor.shutdownNow()
        }
    }

    @Test
    fun `BuiltInSubtitleEngine fails fast on fatal 401 and falls back from WHISPER_API 400 to segmented WAV`() = runBlocking {
        val callCount401 = AtomicInteger(0)
        val fallbackCalls = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/authfail/audio/transcriptions") { ex ->
            ex.requestBody.readBytes()
            callCount401.incrementAndGet()
            val body = """{"message":"Invalid API Key"}""".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(401, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }

        server.createContext("/fallback/audio/transcriptions") { ex ->
            val bodyStr = String(ex.requestBody.readBytes(), Charsets.ISO_8859_1)
            fallbackCalls += bodyStr
            if (bodyStr.contains("verbose_json")) {
                val err = """{"message":"verbose_json not supported"}""".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(400, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            } else {
                val ok = """{"text":"回退短句成功"}""".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            }
        }

        val serverExecutor = Executors.newCachedThreadPool()
        server.executor = serverExecutor
        server.start()

        val tmpDir = Files.createTempDirectory("sf-fallback-test").toFile()
        try {
            val wav = writeWav(
                tmpDir,
                "two.wav",
                synthSinePcm(6.0) { t ->
                    when {
                        t in 0.5..2.0 -> 0.25f
                        t in 3.5..5.0 -> 0.25f
                        else -> 0f
                    }
                },
            )
            val base = "http://127.0.0.1:${server.address.port}"

            // 1. Fatal 401 stops on very first chunk (not looping over all utterances)
            val authOpts = SubtitleOptions(
                moduleEnabled = true,
                engineMode = "cloud",
                allowNetwork = true,
                recognizeOnly = true,
                runtimeRoot = tmpDir.absolutePath,
                asrApiUrl = "$base/authfail/audio/transcriptions",
                asrApiKey = "bad-key",
                asrModel = "Qwen/Qwen3-ASR-1.7B",
                subtitleModel = SubtitleModelConfig(
                    asrEngine = AsrEngine.SILICONFLOW_ASR,
                    asrEndpoint = "$base/authfail/audio/transcriptions",
                    asrModel = "Qwen/Qwen3-ASR-1.7B",
                ),
            )
            try {
                BuiltInSubtitleEngine.recognize(wav, authOpts)
                fail("Expected 401 failure")
            } catch (e: CloudAsrHttpException) {
                assertEquals(401, e.statusCode)
                assertEquals("Fatal 401 should stop immediately after 1 call", 1, callCount401.get())
            }

            // 2. WHISPER_API receiving 400 on verbose_json falls back cleanly to segmented WAV (when FFmpeg present)
            val ffmpeg = FFmpegEngine.resolveFfmpegPath("")
            val hasFfmpeg = runCatching {
                ProcessBuilder(ffmpeg, "-version").redirectErrorStream(true).start().waitFor() == 0
            }.getOrDefault(false)
            assumeTrue("FFmpeg unavailable in test environment", hasFfmpeg)

            val whisperOpts = SubtitleOptions(
                moduleEnabled = true,
                engineMode = "cloud",
                allowNetwork = true,
                language = "zh",
                recognizeOnly = true,
                runtimeRoot = tmpDir.absolutePath,
                asrApiUrl = "$base/fallback/audio/transcriptions",
                asrApiKey = "ok-key",
                asrModel = "custom-asr",
                subtitleModel = SubtitleModelConfig(
                    asrEngine = AsrEngine.WHISPER_API,
                    asrEndpoint = "$base/fallback/audio/transcriptions",
                    asrModel = "custom-asr",
                ),
            )
            val fallbackResult = BuiltInSubtitleEngine.recognize(wav, whisperOpts)
            assertEquals("Expected 2 cues from WAV fallback", 2, fallbackResult.cues.size)
            assertTrue(fallbackCalls.first().contains("verbose_json"))
            assertTrue(fallbackCalls.drop(1).all { !it.contains("verbose_json") && it.contains("audio/wav") })
            assertEquals("回退短句成功", fallbackResult.cues[0].source)
        } finally {
            server.stop(0)
            serverExecutor.shutdownNow()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `timestamp clamping config alignment live auth revocation and standalone import lock`() = runBlocking {
        // 1. Out-of-bounds segment timestamps are clamped strictly inside chunk boundaries
        val clamped = BuiltInSubtitleEngine.parseSegmentedCloudResponse(
            rawBody = """{"segments":[{"start":0.2,"end":12.0,"text":"超长一句"},{"start":4.0,"end":5.0,"text":"越界一句"}]}""",
            offsetMillis = 10_000L,
            spanDurationMillis = 2_000L,
        )
        assertEquals(1, clamped.size)
        assertEquals(10_200L, clamped[0].startMillis)
        assertEquals(12_000L, clamped[0].endMillis)

        // 2. Config consistency after incremental import (new subtitleModel.asrEngine beats stale flat subtitleAsrApiUrl)
        val localStale = MonitorConfig(
            subtitleModuleEnabled = true,
            subtitleAllowNetwork = true,
            subtitleEngineMode = "cloud",
            subtitleAsrApiUrl = "https://stale-old-whisper.invalid/v1/audio/transcriptions",
            subtitleAsrModel = "old-whisper",
        )
        val importedJson = org.json.JSONObject().put(
            "config",
            org.json.JSONObject()
                .put("subtitleAllowNetwork", true)
                .put(
                    "subtitleModel",
                    org.json.JSONObject()
                        .put("asrEngine", "siliconflow_asr")
                        .put("asrModel", "Qwen/Qwen3-ASR-1.7B")
                        .put("asrEndpoint", "https://api.siliconflow.cn/v1/audio/transcriptions"),
                ),
        )
        val parsed = ConfigTransfer.parse(
            org.json.JSONObject()
                .put("kind", "liverec-config")
                .put("version", 1)
                .put("config", importedJson.getJSONObject("config"))
                .put("streamers", org.json.JSONArray())
                .toString(),
        )!!
        val merged = ConfigTransfer.applyImportedConfig(localStale, parsed)
        val effectiveOptions = merged.subtitleOptions()
        assertEquals("https://api.siliconflow.cn/v1/audio/transcriptions", effectiveOptions.asrApiUrl)
        assertEquals("Qwen/Qwen3-ASR-1.7B", effectiveOptions.asrModel)
        val runtimeState = BuiltInSubtitleRuntime.inspect(
            config = merged,
            ffmpegAvailable = { true },
            asrKeyLookup = { "sf-key" },
        )
        assertTrue(runtimeState.ready)
        assertTrue(runtimeState.message.contains("Qwen/Qwen3-ASR-1.7B"))

        // 3. Live authorization check stops uploads when network or module is disabled mid-session
        assertTrue(
            runCatching {
                SubtitleService.checkLiveAuthorization(
                    options = effectiveOptions,
                    liveConfig = merged.copy(subtitleAllowNetwork = false),
                )
            }.exceptionOrNull() is IOException,
        )
        assertTrue(
            runCatching {
                SubtitleService.checkLiveAuthorization(
                    options = effectiveOptions,
                    liveConfig = merged.copy(subtitleModuleEnabled = false),
                )
            }.exceptionOrNull() is CancellationException,
        )

        // 4. Standalone file importSrt refuses to write while generateForFile queue key is active
        val dir = Files.createTempDirectory("standalone-lock-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val queue = SubtitleTaskQueue(scope) { _, _, _ ->
            entered.complete(Unit)
            release.await()
            SubtitleResult(emptyList())
        }
        try {
            val mp4 = File(dir, "export.mp4").apply { writeText("v") }
            assertTrue(queue.submitForFile(mp4, SubtitleOptions()))
            entered.await()
            var guardBodyInvoked = false
            val blocked = runCatching {
                queue.guardNotBusy(mp4.canonicalPath, "字幕任务仍在运行，请先取消") {
                    guardBodyInvoked = true
                }
            }.exceptionOrNull()
            assertFalse("guardNotBusy must not execute block while active", guardBodyInvoked)
            assertTrue("Expected IllegalStateException, got $blocked", blocked is IllegalStateException)
            release.complete(Unit)
            queue.awaitIdleKey(mp4.canonicalPath)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `zero or negative clamp omits full text cue and runtime compatibility matches architecture`() {
        assertTrue(
            BuiltInSubtitleEngine.parseVerboseJsonTranscription(
                jsonText = """{"segments":[{"start":0.0,"end":1.2,"text":"片段测试"}]}""",
                clampToDurationMillis = -10L,
            ).isEmpty(),
        )
        assertTrue(
            BuiltInSubtitleEngine.parseVerboseJsonTranscription(
                jsonText = """{"text":"全文回退测试"}""",
                offsetMillis = 100L,
                clampToDurationMillis = 0L,
            ).isEmpty(),
        )
        assertTrue(
            BuiltInSubtitleEngine.parseVerboseJsonTranscription(
                jsonText = """{"text":"负上限测试"}""",
                offsetMillis = 100L,
                clampToDurationMillis = -5L,
            ).isEmpty(),
        )
        assertTrue(
            BuiltInSubtitleEngine.parseSegmentedCloudResponse(
                rawBody = """{"text":"零时长切片"}""",
                offsetMillis = 100L,
                spanDurationMillis = 0L,
            ).isEmpty(),
        )

        val tmpRoot = Files.createTempDirectory("local-runtime-compat-test").toFile()
        try {
            val weightsDir = File(tmpRoot, "models/asr/sensevoice-small").apply { mkdirs() }
            File(weightsDir, "model.int8.onnx").writeBytes(ByteArray(64))
            File(weightsDir, "tokens.txt").writeText("a\n")
            val cfg = MonitorConfig(
                subtitleModuleEnabled = true,
                subtitleEngineMode = "local",
                subtitleModel = SubtitleModelConfig(
                    asrEngine = AsrEngine.SENSEVOICE_LOCAL,
                    asrLocalModelId = "sensevoice-small",
                ),
            )

            val noRuntime = BuiltInSubtitleRuntime.inspect(cfg, rootDir = tmpRoot, ffmpegAvailable = { true })
            assertEquals(BuiltInSubtitleStatus.RUNTIME_MISSING, noRuntime.status)
            assertFalse(noRuntime.ready)

            // Importing whisper-cli.exe alone must NOT falsely mark SenseVoice ONNX ready
            val rtDir = BuiltInSubtitleRuntime.runtimeDir(tmpRoot).apply { mkdirs() }
            File(rtDir, "whisper-cli.exe").writeBytes(ByteArray(32))
            val mismatch = BuiltInSubtitleRuntime.inspect(cfg, rootDir = tmpRoot, ffmpegAvailable = { true })
            assertEquals(BuiltInSubtitleStatus.RUNTIME_MISSING, mismatch.status)
            assertFalse(mismatch.ready)
            assertTrue(mismatch.message.contains("sherpa-onnx-offline.exe"))

            // Unrelated executables like ffmpeg.exe or whisper-server.exe must NOT satisfy whisper GGML models
            val ggmlDir = Files.createTempDirectory("ggml-unrelated-exe").toFile()
            try {
                val ggmlRtDir = BuiltInSubtitleRuntime.runtimeDir(ggmlDir).apply { mkdirs() }
                File(ggmlRtDir, "ffmpeg.exe").writeBytes(ByteArray(32))
                File(ggmlRtDir, "whisper-server.exe").writeBytes(ByteArray(32))
                File(BuiltInSubtitleRuntime.modelsDir(ggmlDir).apply { mkdirs() }, "ggml-tiny.bin").writeBytes(ByteArray(64))
                val badExe = BuiltInSubtitleRuntime.inspect(
                    config = MonitorConfig(subtitleModuleEnabled = true, subtitleEngineMode = "local"),
                    rootDir = ggmlDir,
                    ffmpegAvailable = { true },
                )
                assertEquals(BuiltInSubtitleStatus.RUNTIME_MISSING, badExe.status)
                assertFalse(badExe.ready)
            } finally {
                ggmlDir.deleteRecursively()
            }

            // TTS/server/punctuation/websocket-client sherpa executables must NOT satisfy SenseVoice ASR; incomplete/zero-byte weights must return MODEL_MISSING
            val ttsDir = File(rtDir, "tools").apply { mkdirs() }
            File(ttsDir, "sherpa-onnx-offline-tts.exe").writeBytes(ByteArray(32))
            File(ttsDir, "sherpa-onnx-offline-punctuation.exe").writeBytes(ByteArray(32))
            File(ttsDir, "sherpa-onnx-offline-websocket-client.exe").writeBytes(ByteArray(32))
            val ttsMismatch = BuiltInSubtitleRuntime.inspect(cfg, rootDir = tmpRoot, ffmpegAvailable = { true })
            assertEquals(BuiltInSubtitleStatus.RUNTIME_MISSING, ttsMismatch.status)

            // Nested valid runtime dir (e.g. extracted release/bin/*.exe) + self-copy rejection
            val nestedBinDir = File(rtDir, "release/bin").apply { mkdirs() }
            File(nestedBinDir, "sherpa-onnx-offline.exe").writeBytes(ByteArray(32))
            val matched = BuiltInSubtitleRuntime.inspect(cfg, rootDir = tmpRoot, ffmpegAvailable = { true })
            assertEquals(BuiltInSubtitleStatus.READY, matched.status)
            assertTrue(matched.ready)
            assertEquals("sherpa-onnx-offline.exe", matched.selectedRuntime?.name)

            // Importing an empty directory or 0-byte weight file must fail BEFORE touching existing valid weights
            val emptyImportDir = Files.createTempDirectory("empty-weights-src").toFile()
            val presetObj = LocalAsrModelCatalog.getPresetById(tmpRoot, "sensevoice-small")
            try {
                val badImport = runCatching {
                    BuiltInSubtitleRuntime.importPresetModelDir(emptyImportDir, presetObj, tmpRoot)
                }.exceptionOrNull()
                assertTrue(badImport is IllegalArgumentException)
                assertTrue("Existing model.int8.onnx must remain untouched", File(weightsDir, "model.int8.onnx").isFile)
                assertTrue("Existing tokens.txt must remain untouched", File(weightsDir, "tokens.txt").isFile)
            } finally {
                emptyImportDir.deleteRecursively()
            }

            // 0-byte ggml import must reject without overwriting existing valid ggml-tiny.bin
            val ggmlSafeguardDir = Files.createTempDirectory("zero-bin-safeguard").toFile()
            try {
                val validModel = File(BuiltInSubtitleRuntime.modelsDir(ggmlSafeguardDir).apply { mkdirs() }, "ggml-tiny.bin").apply {
                    writeBytes(ByteArray(128) { 9 })
                }
                val zeroBin = File(ggmlSafeguardDir, "src/ggml-tiny.bin").apply { parentFile.mkdirs(); createNewFile() }
                val zeroErr = runCatching { BuiltInSubtitleRuntime.importModel(zeroBin, ggmlSafeguardDir) }.exceptionOrNull()
                assertTrue(zeroErr is IllegalArgumentException)
                assertEquals(128L, validModel.length())

                // Single-file GGML whisper preset directory import must bind exact canonical path in isolated root (and subsequent file import replaces old weight cleanly)
                val whisperRoot = Files.createTempDirectory("whisper-preset-isolated").toFile()
                try {
                    val whisperSrcDir = File(ggmlSafeguardDir, "whisper-pack").apply { mkdirs() }
                    val expectedBytes = ByteArray(256) { 5 }
                    File(whisperSrcDir, "ggml-small.bin").writeBytes(expectedBytes)
                    val whisperPreset = LocalAsrModelCatalog.getPresetById(whisperRoot, "whisper-small")
                    val importedDir = BuiltInSubtitleRuntime.importPresetModelDir(whisperSrcDir, whisperPreset, whisperRoot)
                    val dirProbe = LocalAsrModelCatalog.probe(whisperRoot, "whisper-small")
                    assertTrue(dirProbe.isReady)
                    assertEquals(File(importedDir, "ggml-small.bin").canonicalFile, dirProbe.files["whisper_ggml"]?.canonicalFile)
                    assertTrue(dirProbe.files["whisper_ggml"]!!.readBytes().contentEquals(expectedBytes))

                    // Importing a differently named z.bin via importPresetModelFile must supersede ggml-small.bin cleanly
                    val zBinSrc = File(ggmlSafeguardDir, "z.bin").apply { writeBytes(ByteArray(192) { 3 }) }
                    val importedZ = BuiltInSubtitleRuntime.importPresetModelFile(zBinSrc, whisperPreset, whisperRoot)
                    val zProbe = LocalAsrModelCatalog.probe(whisperRoot, "whisper-small")
                    assertTrue(zProbe.isReady)
                    assertEquals(importedZ.canonicalFile, zProbe.files["whisper_ggml"]?.canonicalFile)
                } finally {
                    whisperRoot.deleteRecursively()
                }
            } finally {
                ggmlSafeguardDir.deleteRecursively()
            }

            // 0-byte model.int8.onnx or missing tokens.txt must report MODEL_MISSING even with sherpa-onnx-offline.exe present
            File(weightsDir, "model.int8.onnx").writeBytes(ByteArray(0))
            assertEquals(BuiltInSubtitleStatus.MODEL_MISSING, BuiltInSubtitleRuntime.inspect(cfg, rootDir = tmpRoot, ffmpegAvailable = { true }).status)
            File(weightsDir, "model.int8.onnx").writeBytes(ByteArray(64))
            File(weightsDir, "tokens.txt").delete()
            val incompleteState = BuiltInSubtitleRuntime.inspect(cfg, rootDir = tmpRoot, ffmpegAvailable = { true })
            assertEquals(BuiltInSubtitleStatus.MODEL_MISSING, incompleteState.status)
            assertFalse(incompleteState.ready)
            File(weightsDir, "tokens.txt").writeText("a\n")

            // Selecting runtime/ itself targets runtime/runtime; ancestor guard must reject before touching files
            val selfCopyErr = runCatching { BuiltInSubtitleRuntime.importRuntime(rtDir, tmpRoot) }.exceptionOrNull()
            assertTrue("Copying runtime/ into runtime/runtime must fail, got $selfCopyErr", selfCopyErr is IllegalArgumentException)
            val parentIntoChild = runCatching { BuiltInSubtitleRuntime.importRuntime(tmpRoot, tmpRoot) }.exceptionOrNull()
            assertTrue("Copying ancestor dir into runtime/ must fail, got $parentIntoChild", parentIntoChild is IllegalArgumentException)
            assertTrue(File(nestedBinDir, "sherpa-onnx-offline.exe").isFile)

            // Qwen3-ASR CLI flags must map conv_frontend/encoder/decoder/tokenizer instead of --sense-voice-model
            val qwenDir = File(tmpRoot, "models/asr/qwen3-asr-0.6b").apply { mkdirs() }
            val conv = File(qwenDir, "conv_frontend.onnx").apply { writeBytes(ByteArray(8)) }
            val enc = File(qwenDir, "encoder.int8.onnx").apply { writeBytes(ByteArray(8)) }
            val dec = File(qwenDir, "decoder.int8.onnx").apply { writeBytes(ByteArray(8)) }
            val tok = File(qwenDir, "tokenizer").apply { mkdirs() }
            val qwenCmd = BuiltInSubtitleEngine.buildLocalCliCommand(
                runtimeExe = File(nestedBinDir, "sherpa-onnx-offline.exe"),
                modelEntry = qwenDir,
                wavFile = File(tmpRoot, "audio.wav"),
                outPrefix = File(tmpRoot, "out"),
                language = "zh",
                architecture = LocalAsrArch.QWEN3_ASR,
                archFiles = mapOf("conv_frontend" to conv, "encoder" to enc, "decoder" to dec, "tokenizer" to tok),
            )
            assertTrue(qwenCmd.any { it.startsWith("--qwen3-asr-conv-frontend=") })
            assertTrue(qwenCmd.any { it.startsWith("--qwen3-asr-encoder=") })
            assertTrue(qwenCmd.any { it.startsWith("--qwen3-asr-decoder=") })
            assertTrue(qwenCmd.any { it.startsWith("--qwen3-asr-tokenizer=") })
            assertFalse(qwenCmd.any { it.startsWith("--sense-voice-model=") })
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `vad boundary frames and retry auth revocation and failure reset behave consistently`() = runBlocking {
        // 1. Exact M, M+1, M+T, M+T+1 frames + non-multiple samples on BOTH planSegments and segmentFixedStream
        val maxSec = 5
        val frameSamples = AudioVadSegmenter.FRAME_SAMPLES
        val mFrames = (maxSec * 1000) / AudioVadSegmenter.FRAME_MS // 250
        val tFrames = minOf(30, mFrames / 3).coerceAtLeast(10) // 30
        val tmpDir = Files.createTempDirectory("retry-auth-reset-test").toFile()
        listOf(
            mFrames.toLong() * frameSamples, // M frames (5.0s)
            (mFrames + 1).toLong() * frameSamples, // M + 1 frames (5.02s)
            (mFrames + tFrames).toLong() * frameSamples, // M + T frames (5.60s)
            (mFrames + tFrames + 1).toLong() * frameSamples, // M + T + 1 frames exact (5.62s)
            (mFrames + tFrames).toLong() * frameSamples + 123L, // fractional samples -> ceil M + T + 1 frames
        ).forEach { totalSamples ->
            val fc = ((totalSamples + frameSamples - 1L) / frameSamples).toInt()
            val rms = FloatArray(fc) { 0.14f }
            val spans = AudioVadSegmenter.planSegments(rms, totalSamples, enableVad = true, maxSpeechSec = maxSec)
            assertTrue(spans.isNotEmpty())
            assertEquals(0L, spans.first().startSample)
            assertEquals(totalSamples, spans.last().endSample)
            for (i in spans.indices) {
                assertTrue(spans[i].endSample > spans[i].startSample)
                assertTrue(spans[i].durationMillis <= maxSec * 1000L)
                if (i > 0) assertEquals(spans[i - 1].endSample, spans[i].startSample)
            }

            // Fixed-chunk stream path (enableVad = false, fixedChunkSec = maxSec) on identical totalSamples
            val samplesArr = FloatArray(totalSamples.toInt()) { i -> (0.14f * sin(2.0 * PI * 440.0 * i / AudioVadSegmenter.SAMPLE_RATE)).toFloat() }
            val fixedWav = writeWav(tmpDir, "fixed_$totalSamples.wav", WavEncoder.toPcm16le(samplesArr))
            val range = AudioVadSegmenter.inspectPcm16Mono16kWav(fixedWav)!!
            val fixedSpans = AudioVadSegmenter.segmentWavFile(fixedWav, range, enableVad = false, minSilenceSec = 0.35f, maxSpeechSec = maxSec, fixedChunkSec = maxSec)
            assertTrue(fixedSpans.isNotEmpty())
            assertEquals(0L, fixedSpans.first().startSample)
            assertEquals(totalSamples, fixedSpans.last().endSample)
            for (i in fixedSpans.indices) {
                assertTrue(fixedSpans[i].endSample > fixedSpans[i].startSample)
                assertTrue(fixedSpans[i].durationMillis <= maxSec * 1000L)
                if (i > 0) assertEquals(fixedSpans[i - 1].endSample, fixedSpans[i].startSample)
            }
        }

        // 2. Retry re-checks beforeAttempt before uploading after HTTP 429 backoff
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val exec = Executors.newCachedThreadPool()
        server.executor = exec
        val retryUploads = AtomicInteger(0)
        val segIdx = AtomicInteger(0)
        val emptyAfterErrIdx = AtomicInteger(0)
        val liveRevokeIdx = AtomicInteger(0)
        val liveAllowNet = java.util.concurrent.atomic.AtomicBoolean(true)
        val oneShotUploads = AtomicInteger(0)
        try {
            server.createContext("/retry_revoke") { ex ->
                ex.requestBody.readBytes()
                retryUploads.incrementAndGet()
                ex.responseHeaders.add("Retry-After", "0")
                val err = """{"message":"rate limited"}""".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(429, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            }
            // HTTP 503 + Retry-After: 0 must NOT be silently retried inside a single OkHttp Call when maxRetries=0
            server.createContext("/oneshot_503") { ex ->
                ex.requestBody.readBytes()
                oneShotUploads.incrementAndGet()
                ex.responseHeaders.add("Retry-After", "0")
                val err = """{"message":"upstream busy"}""".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(503, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            }
            // seg 0 -> ok ("开场"), seg 1 -> fail A, seg 2 -> ok ("第二句"), seg 3..5 -> fail B (must throw B, not A)
            server.createContext("/reset_error/v1/audio/transcriptions") { ex ->
                ex.requestBody.readBytes()
                val idx = segIdx.getAndIncrement()
                if (idx == 0 || idx == 2) {
                    val ok = """{"text":"句子$idx"}""".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(200, ok.size.toLong())
                    ex.responseBody.use { it.write(ok) }
                } else {
                    val msg = if (idx == 1) "old error A" else "fresh error B"
                    val err = """{"message":"$msg"}""".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(422, err.size.toLong())
                    ex.responseBody.use { it.write(err) }
                }
            }
            // seg 0 -> non-fatal HTTP 413 (continues to seg 1), seg 1 -> 200 {"text":""} -> must throw HTTP 413 via firstAnyError
            server.createContext("/fail_then_empty/v1/audio/transcriptions") { ex ->
                ex.requestBody.readBytes()
                val idx = emptyAfterErrIdx.getAndIncrement()
                if (idx == 0) {
                    val err = """{"message":"seg0 transient err"}""".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(413, err.size.toLong())
                    ex.responseBody.use { it.write(err) }
                } else {
                    val ok = """{"text":""}""".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(200, ok.size.toLong())
                    ex.responseBody.use { it.write(ok) }
                }
            }
            // seg 0 -> ok, seg 1 -> revokes liveAllowNet on first upload and returns 429 Retry-After: 0 -> retry must abort without 2nd upload
            server.createContext("/engine_revoke/v1/audio/transcriptions") { ex ->
                ex.requestBody.readBytes()
                val idx = liveRevokeIdx.getAndIncrement()
                if (idx == 0) {
                    val ok = """{"text":"首句成功"}""".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(200, ok.size.toLong())
                    ex.responseBody.use { it.write(ok) }
                } else {
                    liveAllowNet.set(false)
                    ex.responseHeaders.add("Retry-After", "0")
                    val err = """{"message":"rate limit"}""".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(429, err.size.toLong())
                    ex.responseBody.use { it.write(err) }
                }
            }
            server.start()

            val tinyWav = writeWav(tmpDir, "tiny.wav", synthSinePcm(1.0) { if (it in 0.1..0.8) 0.1f else 0f })
            val oneShotErr = runCatching {
                CloudAsrClient.transcribeAudioBytes(
                    endpoint = "http://127.0.0.1:${server.address.port}/oneshot_503",
                    apiKey = "k",
                    model = "Qwen/Qwen3-ASR-1.7B",
                    audioBytes = tinyWav.readBytes(),
                    maxRetries = 0,
                )
            }.exceptionOrNull()
            assertTrue(oneShotErr is CloudAsrHttpException && oneShotErr.statusCode == 503)
            assertEquals("One-shot multipart must prevent OkHttp internal 503 replay", 1, oneShotUploads.get())

            val attemptsCount = AtomicInteger(0)
            val revokedErr = runCatching {
                CloudAsrClient.transcribeAudioBytes(
                    endpoint = "http://127.0.0.1:${server.address.port}/retry_revoke",
                    apiKey = "k",
                    model = "Qwen/Qwen3-ASR-1.7B",
                    audioBytes = tinyWav.readBytes(),
                    maxRetries = 3,
                    baseRetryDelayMs = 1L,
                    beforeAttempt = {
                        if (attemptsCount.incrementAndGet() >= 2) throw IOException("联网授权已关闭")
                    },
                )
            }.exceptionOrNull()
            assertTrue(revokedErr is IOException)
            assertTrue(revokedErr!!.message!!.contains("联网授权已关闭"))
            assertEquals("Revocation before retry #2 must skip 2nd HTTP upload", 1, retryUploads.get())

            // Test consecutive failure streakError reset on 6 slices (12s @ maxSpeechSec=2)
            val wavLong = writeWav(tmpDir, "long12.wav", synthSinePcm(12.0) { 0.14f })
            val endpoint = "http://127.0.0.1:${server.address.port}/reset_error/v1/audio/transcriptions"
            val vadOpts = SubtitleOptions(
                moduleEnabled = true,
                engineMode = "cloud",
                allowNetwork = true,
                translate = false,
                recognizeOnly = true,
                runtimeRoot = tmpDir.absolutePath,
                asrApiUrl = endpoint,
                asrApiKey = "k",
                asrModel = "Qwen/Qwen3-ASR-1.7B",
                subtitleModel = SubtitleModelConfig(
                    asrEngine = AsrEngine.SILICONFLOW_ASR,
                    asrEndpoint = endpoint,
                    asrModel = "Qwen/Qwen3-ASR-1.7B",
                    enableVad = true,
                    vadMaxSpeechSec = 2,
                ),
            )
            val thrown = runCatching { BuiltInSubtitleEngine.recognize(wavLong, vadOpts) }.exceptionOrNull()
            assertNotNull("3 consecutive errors after recovery must fail", thrown)
            assertTrue("Must throw fresh error B, not stale error A, got: ${thrown!!.message}", thrown.message!!.contains("fresh error B"))
            assertFalse(thrown.message!!.contains("old error A"))

            // Test [non-fatal 413, 200 ""] when 0 cues produced still throws 413 instead of returning empty "no speech"
            val wavTwo = writeWav(
                tmpDir,
                "two_utterances.wav",
                synthSinePcm(4.0) { t -> if (t in 0.2..1.5 || t in 2.4..3.7) 0.14f else 0f },
            )
            val epFailEmpty = "http://127.0.0.1:${server.address.port}/fail_then_empty/v1/audio/transcriptions"
            val optsFailEmpty = vadOpts.copy(
                asrApiUrl = epFailEmpty,
                subtitleModel = vadOpts.subtitleModel.copy(asrEndpoint = epFailEmpty, vadMaxSpeechSec = 5),
            )
            val errFailEmpty = runCatching { BuiltInSubtitleEngine.recognize(wavTwo, optsFailEmpty) }.exceptionOrNull()
            assertTrue(errFailEmpty is CloudAsrHttpException && errFailEmpty.statusCode == 413)
            assertEquals("Both slices must be attempted before surfacing firstAnyError", 2, emptyAfterErrIdx.get())

            // Test authorize revocation right after actual slice 1 upload inside BuiltInSubtitleEngine.recognize aborts without retry upload
            val epEngineRevoke = "http://127.0.0.1:${server.address.port}/engine_revoke/v1/audio/transcriptions"
            val optsEngineRevoke = vadOpts.copy(
                asrApiUrl = epEngineRevoke,
                subtitleModel = vadOpts.subtitleModel.copy(asrEndpoint = epEngineRevoke, vadMaxSpeechSec = 5),
            )
            val revokeJobErr = runCatching {
                BuiltInSubtitleEngine.recognize(
                    video = wavTwo,
                    options = optsEngineRevoke,
                    authorize = {
                        if (!liveAllowNet.get()) throw IOException("实时断网中止")
                    },
                )
            }.exceptionOrNull()
            assertTrue("Expected immediate IOException abort on auth revoke, got $revokeJobErr", revokeJobErr is IOException)
            assertTrue(revokeJobErr!!.message!!.contains("实时断网中止"))
            assertEquals("Must upload slice 0 and initial slice 1 only (no post-revoke retry upload)", 2, liveRevokeIdx.get())
        } finally {
            server.stop(0)
            exec.shutdownNow()
            tmpDir.deleteRecursively()
        }
    }
}
