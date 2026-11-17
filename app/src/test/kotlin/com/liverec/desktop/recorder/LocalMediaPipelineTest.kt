package com.liverec.desktop.recorder

import com.liverec.desktop.danmaku.*
import com.liverec.desktop.platform.*
import com.liverec.desktop.postprocess.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Uses real FFmpeg and a loopback stream, never a remote room or the user's recordings. */
class LocalMediaPipelineTest {
    @get:Rule val temp = TemporaryFolder()
    private fun runCommand(vararg args: String): String {
        val log = temp.newFile()
        val process = ProcessBuilder(*args).redirectErrorStream(true).redirectOutput(log).start()
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            fail("Process timed out: ${args.first()}")
        }
        val text = log.readText()
        assertEquals(text.takeLast(3000), 0, process.exitValue())
        return text
    }

    @Test fun `loopback FLV records playable segments and real remux soft subtitles and burn succeed`() = runBlocking {
        val ffmpeg = FFmpegEngine.resolveFfmpegPath()
        assumeTrue("Real FFmpeg not installed", runCatching {
            val p = ProcessBuilder(ffmpeg, "-version").redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0
        }.getOrDefault(false))
        val source = File(temp.newFolder(), "source.flv")
        runCommand(ffmpeg, "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=25",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100", "-t", "3", "-c:v", "libx264",
            "-preset", "ultrafast", "-g", "25", "-c:a", "aac", "-f", "flv", source.absolutePath)
        val bytes = source.readBytes()
        val server = ServerSocket(0)
        val worker = thread(isDaemon = true) {
            runCatching { server.accept().use { socket ->
                val reader = socket.getInputStream().bufferedReader()
                while (!reader.readLine().isNullOrEmpty()) { }
                socket.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(bytes); flush()
                }
            } }
        }
        val session = temp.newFolder("session")
        val calls = AtomicInteger()
        val recorder = FlvRecorder(session, resolve = {
            if (calls.getAndIncrement() == 0) StreamInfo("http://127.0.0.1:${server.localPort}/stream.flv", StreamFormat.FLV)
            else throw StreamNotAvailableException("Local fixture finished")
        }, segmentMillis = 1000L)
        try { recorder.run() } finally { server.close(); worker.join(2000) }
        assertFalse(recorder.stats.value.running)
        val segments = RecordingStorage.segments(session)
        assertTrue(segments.size >= 2)
        assertFalse(session.listFiles()!!.any { it.name.endsWith(".part") })
        for (segment in segments) runCommand(ffmpeg, "-v", "error", "-i", segment.absolutePath, "-f", "null", "-")
        val store = DanmakuStore.open(session)
        val items = listOf(DanmakuItem(0, "弹幕", "测试", 1),
            DanmakuItem(800, "礼物 ×2", "测试", 2, DanmakuKind.GIFT, price = 2),
            DanmakuItem(1400, "SC留言", "测试", 3, DanmakuKind.SUPER_CHAT, price = 30))
        items.forEach(store::append); store.finish()
        File(session, "danmaku.ass").writeText(DanmakuExport.toAss(DanmakuStore.read(session), 320, 180))
        val mp4 = RemuxWorker.remuxToMp4(session, ffmpeg)
        assertNotNull(mp4)
        assertTrue(FFmpegEngine.probeDurationMillis(mp4!!, ffmpeg) > 2000)
        val mkv = RemuxWorker.remuxToMkvWithSubtitles(session, ffmpeg)
        assertNotNull(mkv)
        val streams = runCommand(FFmpegEngine.resolveFfprobePath(ffmpeg), "-v", "error", "-show_entries", "stream=codec_type,codec_name", "-of", "json", mkv!!.absolutePath)
        assertTrue(streams.contains("subtitle")); assertTrue(streams.contains("ass"))
        val burned = DanmakuBurnWorker.burnDanmaku(session, ffmpeg, "none")
        assertNotNull(burned)
        runCommand(ffmpeg, "-v", "error", "-i", burned!!.absolutePath, "-f", "null", "-")
        assertTrue(segments.all { it.exists() })
        assertFalse(session.listFiles()!!.any { it.name.endsWith(".tmp") })
    }
}
