package com.liverec.desktop.sniffer

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebPageDashSnifferTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `SnifferClassifier classifies full DASH m4s tracks into VIDEO and AUDIO while filtering small m4s chunks and ts segments`() {
        val video = SnifferClassifier.classify(
            url = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12/34/56-1-100026.m4s?e=1",
            statusCode = 206,
            contentType = "application/octet-stream",
            contentLength = 15_000_000L
        )
        assertEquals(SnifferResourceKind.VIDEO, video?.kind)
        assertEquals("DASH", video?.formatBadge)
        assertEquals("m4s", video?.extension)

        val audio = SnifferClassifier.classify(
            url = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12/34/56-1-30280.m4s?e=1",
            statusCode = 206,
            contentType = "application/octet-stream",
            contentLength = 3_200_000L
        )
        assertEquals(SnifferResourceKind.AUDIO, audio?.kind)
        assertEquals("M4A", audio?.formatBadge)
        assertEquals("m4a", audio?.extension)

        val trackUrl = "https://cdn.example.com/full-track.m4s"
        assertEquals(
            SnifferResourceKind.VIDEO,
            SnifferClassifier.classify(trackUrl, 200, "video/mp4", contentLength = 512 * 1024L)?.kind
        )
        assertEquals(
            SnifferResourceKind.AUDIO,
            SnifferClassifier.classify(trackUrl, 200, "audio/mp4", contentLength = 512 * 1024L)?.kind
        )

        assertNull(
            SnifferClassifier.classify(
                "https://cdn.example.com/chunk-001.m4s", 200, "video/mp4", contentLength = 48 * 1024L
            )
        )
        assertNull(
            SnifferClassifier.classify(
                "https://cdn.example.com/seg_01.ts", 200, "video/mp2t", contentLength = 2_000_000L
            )
        )
    }

    @Test
    fun `buildBrowserLaunchArgs enables autoplay without user gesture in headless mode only`() {
        val executablePath = temp.newFile("chrome.exe").absolutePath
        val profileDir = temp.newFolder("launch-profile")
        val origin = "http://127.0.0.1:9222"
        val autoplayFlag = "--autoplay-policy=no-user-gesture-required"

        val headless = WebPageSnifferEngine.buildBrowserLaunchArgs(
            executablePath, 9222, origin, profileDir, showWindow = false
        )
        val windowed = WebPageSnifferEngine.buildBrowserLaunchArgs(
            executablePath, 9222, origin, profileDir, showWindow = true
        )

        assertTrue(autoplayFlag in headless)
        assertFalse(autoplayFlag in windowed)
    }

    @Test
    fun `WebPageDashExtractor parses Bilibili DASH streams with paired audio and origin-only cross-origin referer`() {
        val pageUrl = "https://www.bilibili.com/video/BV1test/?vd_source=secret"
        val videoUrl = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1-100026.m4s"
        val audioUrl = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1-30280.m4s"
        val dashStream = JSONObject()
            .put("url", videoUrl)
            .put("audioUrl", audioUrl)
            .put("label", "1080P")
            .put("badge", "1080P·合流")
            .put("bandwidth", 2_400_000)
            .put("durationSec", 120)
            .put("mime", "video/mp4")
        val directStream = JSONObject()
            .put("kind", "audio")
            .put("url", audioUrl)
            .put("badge", "M4A")
            .put("ext", "m4a")
            .put("label", "音频")
            .put("mime", "audio/mp4")
            .put("size", -1)
        val value = JSONObject()
            .put("href", pageUrl)
            .put("title", "科技评测")
            .put("dashStreams", JSONArray().put(dashStream))
            .put("directStreams", JSONArray().put(directStream))
            .put("knownDashUrls", JSONArray().put(videoUrl).put(audioUrl))

        val result = WebPageDashExtractor.parseStructuredMedia(
            valueObj = value,
            fallbackPageUrl = pageUrl,
            browserUserAgent = "Mozilla/5.0 (WebPageDashSnifferTest)"
        )
        val video = checkNotNull(result.resources.firstOrNull { it.kind == SnifferResourceKind.VIDEO }) {
            "No DASH video in ${result.resources}"
        }
        val audio = checkNotNull(result.resources.firstOrNull { it.kind == SnifferResourceKind.AUDIO }) {
            "No standalone audio in ${result.resources}"
        }

        assertEquals("科技评测_1080P.mp4", video.suggestedFilename)
        assertEquals("1080P·合流", video.formatBadge)
        assertEquals(audioUrl, video.companionAudioUrl)
        assertTrue("Expected a positive estimated content length", video.contentLength > 0L)
        assertEquals("https://www.bilibili.com/", video.referer)
        assertEquals("科技评测_音频.m4a", audio.suggestedFilename)
        assertTrue(result.knownDashUrls.isNotEmpty())
    }

    @Test
    fun `headless CDP engine captures Bilibili-style window __playinfo__ DASH video with paired audio`() {
        Assume.assumeNotNull(WebPageSnifferEngine.detectChromiumBrowser())

        LoopbackHttpServer { port, path, _ ->
            if (path != "/video/BV1test/") {
                null
            } else {
                val html = """
                    <!doctype html>
                    <html>
                    <head>
                      <meta charset="UTF-8">
                      <title>测试科技视频_哔哩哔哩_bilibili</title>
                    </head>
                    <body>
                      <video src="blob:http://127.0.0.1:$port/fake"></video>
                      <script>
                        window.__playinfo__ = {
                          data: {
                            dash: {
                              duration: 120,
                              video: [
                                {
                                  id: 80, height: 1080, width: 1920, codecs: "avc1.640028",
                                  bandwidth: 2400000, mimeType: "video/mp4",
                                  baseUrl: "http://127.0.0.1:$port/upgcxcode/100-1-100026.m4s"
                                },
                                {
                                  id: 80, height: 1080, width: 1920, codecs: "av01.0.08M.08",
                                  bandwidth: 3000000, mimeType: "video/mp4",
                                  baseUrl: "http://127.0.0.1:$port/upgcxcode/100-1-100029.m4s"
                                }
                              ],
                              audio: [
                                {
                                  id: 30280, bandwidth: 192000, mimeType: "audio/mp4",
                                  baseUrl: "http://127.0.0.1:$port/upgcxcode/100-1-30280.m4s"
                                }
                              ]
                            }
                          }
                        };
                      </script>
                    </body>
                    </html>
                """.trimIndent()
                HttpResponse("text/html; charset=UTF-8", html.toByteArray(Charsets.UTF_8))
            }
        }.use { server ->
            val captured = CopyOnWriteArrayList<CapturedResource>()
            val status = runBlocking {
                WebPageSnifferEngine(profileDirProvider = { temp.newFolder("dash-cdp") })
                    .sniffPage(
                        rawUrl = "http://127.0.0.1:${server.port}/video/BV1test/",
                        showWindow = false,
                        onStatus = {},
                        onResourceCaptured = { resource, _ -> captured.add(resource) }
                    )
            }

            assertTrue(
                "Expected a paired AVC DASH video; status=$status, captured=$captured",
                captured.any {
                    it.kind == SnifferResourceKind.VIDEO &&
                        it.suggestedFilename == "测试科技视频_1080P.mp4" &&
                        it.formatBadge == "1080P·合流" &&
                        it.url.endsWith("/100-1-100026.m4s") &&
                        it.companionAudioUrl?.endsWith("/100-1-30280.m4s") == true
                }
            )
            assertTrue(
                "Expected standalone DASH audio; status=$status, captured=$captured",
                captured.any {
                    it.kind == SnifferResourceKind.AUDIO &&
                        it.suggestedFilename == "测试科技视频_音频.m4a"
                }
            )
        }
    }

    @Test
    fun `SnifferDownloadManager downloads DASH video and companion audio with cross-origin cookie isolation and FFmpeg -f mp4 mux`() {
        val muxArgs = SnifferDashMuxer.buildDashMuxArgs("v.tmp", "a.tmp", "out.mp4.tmp")
        val requiredOptions = listOf("-c" to "copy", "-movflags" to "+faststart", "-f" to "mp4")
        val adjacentArgs = muxArgs.zipWithNext()
        for (option in requiredOptions) {
            assertTrue("Missing $option in $muxArgs", option in adjacentArgs)
        }
        assertEquals("out.mp4.tmp", muxArgs.lastOrNull())

        Assume.assumeTrue(
            "The fake FFmpeg is a Windows batch file",
            System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)
        )

        val ffmpegDir = temp.newFolder("fake-ffmpeg")
        val batFile = File(ffmpegDir, "ffmpeg.bat")
        val script = """
            @echo off
            setlocal EnableExtensions EnableDelayedExpansion
            set "LAST="
            for %%A in (%*) do set "LAST=%%~A"
            echo %* > "%~dp0args.txt"
            echo MUXED_MP4_DATA > "!LAST!"
        """.trimIndent()
        batFile.writeText((script + "\n").replace("\n", "\r\n"), Charsets.US_ASCII)

        val outDir = temp.newFolder("downloads")
        val videoBody = ByteArray(64 * 1024)
        val audioBody = ByteArray(32 * 1024)
        val referer = "http://www.bilibili.com/"
        val cookie = "SESSDATA=secret123"
        val receivedHeaders = ConcurrentHashMap<String, CopyOnWriteArrayList<Map<String, String>>>()

        LoopbackHttpServer { _, path, headers ->
            val response = when (path) {
                "/video.m4s" -> HttpResponse("video/mp4", videoBody)
                "/audio.m4a" -> HttpResponse("audio/mp4", audioBody)
                else -> null
            }
            if (response != null) {
                receivedHeaders.computeIfAbsent(path) { CopyOnWriteArrayList() }.add(headers)
            }
            response
        }.use { server ->
            val port = server.port
            val client = OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        if (hostname == "localhost") {
                            listOf(InetAddress.getByName("127.0.0.1"))
                        } else {
                            Dns.SYSTEM.lookup(hostname)
                        }
                })
                .build()
            val manager = SnifferDownloadManager(
                httpClient = client,
                ffmpegResolver = { batFile.absolutePath },
                defaultBaseDirProvider = { outDir }
            )
            val taskId = manager.enqueue(
                CapturedResource(
                    id = "dash-video",
                    url = "http://127.0.0.1:$port/video.m4s",
                    host = "127.0.0.1",
                    kind = SnifferResourceKind.VIDEO,
                    formatBadge = "1080P·合流",
                    extension = "mp4",
                    contentType = "video/mp4",
                    contentLength = videoBody.size.toLong(),
                    suggestedFilename = "演示视频_1080P.mp4",
                    referer = referer,
                    cookieHeader = cookie,
                    companionAudioUrl = "http://localhost:$port/audio.m4a"
                )
            )

            val completed = awaitCompleted(manager, taskId)
            val output = File(checkNotNull(completed.outputFile) { "No output file for $taskId" }.toString())
            assertTrue("Mux output does not exist: $output", output.isFile)
            assertTrue("Expected an .mp4 output: $output", output.name.endsWith(".mp4"))
            assertEquals("MUXED_MP4_DATA", output.readText().trim())

            val videoRequests = receivedHeaders["/video.m4s"].orEmpty()
            val audioRequests = receivedHeaders["/audio.m4a"].orEmpty()
            assertTrue("No request for /video.m4s", videoRequests.isNotEmpty())
            assertTrue("No request for /audio.m4a", audioRequests.isNotEmpty())
            for (headers in videoRequests) {
                assertEquals(cookie, headers["Cookie"])
                assertEquals(referer, headers["Referer"])
            }
            for (headers in audioRequests) {
                assertNull("Cookie must not be forwarded to the companion audio origin", headers["Cookie"])
                assertEquals(referer, headers["Referer"])
            }

            val argsFile = File(ffmpegDir, "args.txt")
            assertTrue("Fake FFmpeg did not write $argsFile", argsFile.isFile)
            val loggedArgs = argsFile.readText()
            for ((flag, value) in requiredOptions) {
                assertTrue("Missing '$flag $value' in FFmpeg arguments: $loggedArgs", "$flag $value" in loggedArgs)
            }

            val temporaryFiles = outDir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
                .toList()
            assertTrue("Temporary files left behind: $temporaryFiles", temporaryFiles.isEmpty())
        }
    }

    private fun awaitCompleted(manager: SnifferDownloadManager, taskId: String): SnifferDownloadTask {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8L)
        while (true) {
            val task = manager.tasks.value.firstOrNull { it.id == taskId }
            if (task != null) {
                when (task.phase) {
                    SnifferDownloadPhase.COMPLETED -> return task
                    SnifferDownloadPhase.FAILED, SnifferDownloadPhase.CANCELLED ->
                        throw AssertionError("Download $taskId ended in ${task.phase}: ${task.errorMessage}")
                    else -> Unit
                }
            }
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0L) {
                throw AssertionError(
                    "Download $taskId did not complete within 8s " +
                        "(phase=${task?.phase}, error=${task?.errorMessage})"
                )
            }
            TimeUnit.NANOSECONDS.sleep(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(25L)))
        }
    }

    private data class HttpResponse(val contentType: String, val body: ByteArray)

    private class LoopbackHttpServer(
        private val respond: (port: Int, path: String, headers: Map<String, String>) -> HttpResponse?
    ) : Closeable {
        private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port: Int = listener.localPort

        private val workers = Executors.newCachedThreadPool { task ->
            Thread(task, "dash-test-http-request").apply { isDaemon = true }
        }

        private val acceptThread = thread(name = "dash-test-http-accept", isDaemon = true) {
            try {
                while (!listener.isClosed) {
                    val client = listener.accept()
                    workers.execute {
                        try {
                            client.use { serve(it) }
                        } catch (_: IOException) {
                        }
                    }
                }
            } catch (e: SocketException) {
                if (!listener.isClosed) throw e
            }
        }

        private fun serve(client: Socket) {
            client.soTimeout = 2_000
            val input = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val request = input.readLine()?.split(' ', limit = 3) ?: return
            if (request.size != 3) return

            val headers = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
            while (true) {
                val line = input.readLine() ?: return
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim()] = line.substring(colon + 1).trim()
                }
            }

            val response = respond(port, request[1].substringBefore('?'), headers)
            val status = if (response == null) "404 Not Found" else "200 OK"
            val body = response?.body ?: ByteArray(0)
            val head = "HTTP/1.1 $status\r\n" +
                "Content-Type: ${response?.contentType ?: "text/plain"}\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Connection: close\r\n\r\n"
            val output = client.getOutputStream().buffered()
            output.write(head.toByteArray(Charsets.US_ASCII))
            if (request[0] != "HEAD") output.write(body)
            output.flush()
        }

        override fun close() {
            try {
                listener.close()
                acceptThread.join()
            } finally {
                workers.shutdown()
                if (!workers.awaitTermination(3L, TimeUnit.SECONDS)) {
                    workers.shutdownNow()
                }
            }
        }
    }
}