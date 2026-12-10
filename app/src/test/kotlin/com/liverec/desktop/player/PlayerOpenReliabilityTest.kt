package com.liverec.desktop.player

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleStore
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.player.PlayerScreen
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

class PlayerOpenReliabilityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test(timeout = 10_000L)
    fun `共享线程残留中断位时 runCancellableProbe 清理中断并正常返回`() = runBlocking {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-stale-interrupt-io").apply { isDaemon = true }
        }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            // 先让前置任务在同一工作线程上遗留未清理的中断标记
            withContext(dispatcher) {
                Thread.currentThread().interrupt()
            }

            var interruptedInsideBlock = true
            val result = MediaProbe.runCancellableProbe(dispatcher = dispatcher) {
                interruptedInsideBlock = Thread.currentThread().isInterrupted
                "ok"
            }

            assertEquals("ok", result)
            assertFalse("进入探测块后残留中断位必须已清理", interruptedInsideBlock)
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 10_000L)
    fun `真实取消协程时 runCancellableProbe 立即中断并抛出 CancellationException`() = runBlocking {
        val entered = CountDownLatch(1)
        val interruptedObserved = CountDownLatch(1)
        val job = launch(Dispatchers.Default) {
            MediaProbe.runCancellableProbe {
                entered.countDown()
                try {
                    Thread.sleep(30_000L)
                } catch (e: InterruptedException) {
                    interruptedObserved.countDown()
                    throw e
                }
            }
        }
        assertTrue("探测块未启动", entered.await(3, TimeUnit.SECONDS))
        job.cancel()
        assertTrue("取消未触发阻塞线程中断", interruptedObserved.await(3, TimeUnit.SECONDS))
        withTimeout(3_000L) { job.join() }
        assertTrue(job.isCancelled)
    }

    @Test(timeout = 10_000L)
    fun `打开流程探测遭意外 CancellationException 时绝不卡死在 PREPARING`() = runBlocking {
        val dummy = tempFolder.newFile("stale-interrupt.mp4").apply { writeText("stub") }
        PlaybackController("ffmpeg", listOf(dummy)).use { controller ->
            controller.probeOverrideForTest = {
                throw CancellationException("simulated stale interrupt")
            }
            controller.open()
            val settled = withTimeout(5_000L) {
                controller.state.first { it.phase != PlaybackPhase.PREPARING && it.phase != PlaybackPhase.IDLE }
            }
            assertEquals(PlaybackPhase.FAILED, settled.phase)
            assertNotNull(settled.error)
            AppLog.flush(1_000L)
            assertTrue(
                "期望记录意外中断告警日志",
                AppLog.lines.value.any { it.contains("打开播放列表被意外中断：stale-interrupt.mp4") },
            )
        }
    }

    @Test(timeout = 10_000L)
    fun `打开流程发生未捕获异常时进入 FAILED 并暴露错误信息`() = runBlocking {
        val dummy = tempFolder.newFile("boom.mp4").apply { writeText("stub") }
        PlaybackController("ffmpeg", listOf(dummy)).use { controller ->
            controller.probeOverrideForTest = { error("boom") }
            controller.open()
            val settled = withTimeout(5_000L) {
                controller.state.first { it.phase != PlaybackPhase.PREPARING && it.phase != PlaybackPhase.IDLE }
            }
            assertEquals(PlaybackPhase.FAILED, settled.phase)
            assertTrue("错误信息应包含异常内容，实际=${settled.error}", settled.error?.contains("boom") == true)
        }
    }

    @Test(timeout = 20_000L)
    fun `共享线程残留中断位时真实 ffprobe 探测与 PlaybackController 快搜均正常完成`() = runBlocking {
        val ffmpeg = requireFfmpeg()
        val sample = tempFolder.newFile("probe-interrupt-sample.mp4")
        generateSampleMp4(ffmpeg, sample)

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-real-probe-interrupt").apply { isDaemon = true }
        }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            withContext(dispatcher) {
                Thread.currentThread().interrupt()
            }
            val probeProcess = MediaProbe.ProbeProcess()
            val probed = MediaProbe.runCancellableProbe(dispatcher = dispatcher) {
                MediaProbe.probeInput(ffmpeg, MediaInput.LocalFile(sample), probeProcess)
            }
            assertEquals(160, probed.width)
            assertEquals(90, probed.height)
            assertTrue(probed.hasVideo)
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }

        PlaybackController(ffmpeg, listOf(sample)).use { controller ->
            controller.open()
            val ready = withTimeout(8_000L) {
                controller.state.first { it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(ready.error, PlaybackPhase.PAUSED, ready.phase)
            controller.seekTo(200L)
            controller.seekTo(500L)
            val afterSeek = withTimeout(8_000L) {
                controller.state.first { it.positionMillis >= 500L || it.phase == PlaybackPhase.FAILED }
            }
            assertEquals(afterSeek.error, PlaybackPhase.PAUSED, afterSeek.phase)
        }
    }

    @Test(timeout = 30_000L)
    fun `PlayerScreen 缺失文件退出正在解码并支持点击重新加载恢复字幕与弹幕`() {
        val ffmpeg = requireFfmpeg()
        val baseSample = tempFolder.newFile("reload-valid-base.mp4")
        generateSampleMp4(ffmpeg, baseSample)
        val sessionDir = tempFolder.newFolder("reload-session").also { dir ->
            SessionMetaStore.write(dir, SessionMeta(PlatformId.BILIBILI, "1001", 1_000L))
            SubtitleStore.replace(dir, listOf(SubtitleCue(0L, 800L, "开场字幕")))
            DanmakuStore.writeAll(
                DanmakuStore.fileOf(dir),
                listOf(
                    DanmakuItem(atMillis = 100L, text = "正常弹幕", user = "u1", uid = 1L),
                    DanmakuItem(atMillis = 300L, text = "广告关键词", user = "u2", uid = 2L),
                ),
            )
        }
        val missingOrRecovered = File(sessionDir, RecordingStorage.MP4_NAME)

        withIsolatedMonitorStore(ffmpeg, autoLoadDanmaku = true) { isolatedStore ->
            lateinit var scene: TypographyScene
            SwingUtilities.invokeAndWait {
                scene = TypographyScene(IntSize(1024, 680), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        PlayerScreen(
                            files = listOf(missingOrRecovered),
                            sessionDir = sessionDir,
                            title = "缺失视频重载测试",
                            allowSubtitleTools = false,
                            onBack = {},
                        )
                    }
                }
            }
            try {
                val failedTexts = awaitSceneTexts(scene, timeoutMs = 8_000L) { texts ->
                    !texts.contains("正在解码…") &&
                        texts.any { it.contains("无法解码媒体流") } &&
                        texts.contains("重新加载")
                }
                assertFalse("打开失败阶段不应展示弹幕统计：$failedTexts", failedTexts.any { it.contains("显示 2/2 条") })
                assertFalse("打开失败阶段不应展示字幕开关：$failedTexts", failedTexts.contains("隐藏字幕") || failedTexts.contains("显示字幕"))

                // 恢复媒体文件后点击「重新加载」，必须真实脱离错误态并重新载入字幕与弹幕
                baseSample.copyTo(missingOrRecovered, overwrite = true)
                SwingUtilities.invokeAndWait {
                    scene.click("重新加载")
                }
                val recoveredTexts = awaitSceneTexts(scene, timeoutMs = 10_000L) { texts ->
                    !texts.contains("正在解码…") &&
                        texts.any { it.contains("160×90") } &&
                        texts.any { it.contains("显示 2/2 条") } &&
                        (texts.contains("隐藏字幕") || texts.contains("显示字幕"))
                }
                assertFalse("重新加载成功后不应残留错误提示：$recoveredTexts", recoveredTexts.any { it.contains("无法解码") })
                assertTrue("重新加载成功后应保持弹幕自动开启：$recoveredTexts", recoveredTexts.any { it.contains("关闭弹幕") })

                // 验证移除 key(controller) 后，更新弹幕过滤规则仍能同步重算展示数量
                isolatedStore.updateConfig {
                    it.copy(danmakuFilter = DanmakuFilterConfig(blockedKeywords = listOf("广告")))
                }
                val filteredTexts = awaitSceneTexts(scene, timeoutMs = 8_000L) { texts ->
                    texts.any { it.contains("显示 1/2 条") }
                }
                assertTrue("弹幕过滤规则变更后应更新过滤数量：$filteredTexts", filteredTexts.any { it.contains("显示 1/2 条") })
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
                PlaybackController.awaitPendingCleanups(5_000L)
            }
        }
    }

    @Test(timeout = 30_000L)
    fun `PlayerScreen 加载有效 MP4 脱离正在解码并展示分辨率信息`() {
        val ffmpeg = requireFfmpeg()
        val sample = tempFolder.newFile("valid-sample.mp4")
        generateSampleMp4(ffmpeg, sample)

        withIsolatedMonitorStore(ffmpeg) {
            lateinit var scene: TypographyScene
            SwingUtilities.invokeAndWait {
                scene = TypographyScene(IntSize(1024, 680), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        PlayerScreen(
                            files = listOf(sample),
                            sessionDir = null,
                            title = "实测有效视频",
                            subtitle = "test",
                            allowSubtitleTools = false,
                            onBack = {},
                        )
                    }
                }
            }
            try {
                val readyTexts = awaitSceneTexts(scene, timeoutMs = 10_000L) { texts ->
                    !texts.contains("正在解码…") && texts.any { it.contains("160×90") }
                }
                assertFalse("就绪后不应出现失败提示：$readyTexts", readyTexts.any { it.contains("无法解码") })
                assertTrue("就绪后应展示分辨率信息：$readyTexts", readyTexts.any { it.contains("160×90") })
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
                PlaybackController.awaitPendingCleanups(5_000L)
            }
        }
    }

    @Test(timeout = 60_000L)
    fun `PlayerScreen 在预热后的连续重组中不会误关闭控制器且多次打开均正常就绪`() {
        val ffmpeg = requireFfmpeg()
        val baseSample = tempFolder.newFile("recompose-base.mp4")
        generateSampleMp4(ffmpeg, baseSample)

        withIsolatedMonitorStore(ffmpeg) {
            for (attempt in 1..3) {
                val sample = tempFolder.newFile("recompose-sample-$attempt.mp4")
                baseSample.copyTo(sample, overwrite = true)
                val recomposeTick = mutableStateOf(0)
                lateinit var scene: TypographyScene
                SwingUtilities.invokeAndWait {
                    scene = TypographyScene(IntSize(1024, 680), 1f) {
                        LiveRecDesktopTheme(isDark = true) {
                            PlayerScreen(
                                files = listOf(sample),
                                sessionDir = null,
                                title = "预热重组测试#$attempt",
                                subtitle = "tick-${recomposeTick.value}",
                                allowSubtitleTools = false,
                                onBack = {},
                            )
                        }
                    }
                }
                try {
                    var renderedTicks = 0
                    val readyTexts = awaitSceneTexts(
                        scene = scene,
                        timeoutMs = 10_000L,
                        pollIntervalMs = 15L,
                        onBeforeRender = {
                            if (renderedTicks < 6) {
                                renderedTicks++
                                recomposeTick.value = renderedTicks
                            }
                        },
                    ) { texts ->
                        !texts.contains("正在解码…") && texts.any { it.contains("160×90") }
                    }
                    assertFalse("第 $attempt 次打开不应出现失败提示：$readyTexts", readyTexts.any { it.contains("无法解码") })
                    assertTrue("第 $attempt 次打开未展示分辨率：$readyTexts", readyTexts.any { it.contains("160×90") })
                } finally {
                    SwingUtilities.invokeAndWait { scene.close() }
                    PlaybackController.awaitPendingCleanups(5_000L)
                }
            }
            AppLog.flush(1_000L)
            assertFalse(
                "连续重组不应误触发已关闭控制器的打开请求",
                AppLog.lines.value.any {
                    it.contains("忽略已关闭控制器的打开请求") && it.contains("recompose-sample-")
                },
            )
        }
    }

    private fun requireFfmpeg(): String {
        val resolved = FFmpegEngine.resolveFfmpegPath("")
        assumeTrue("当前环境未提供可用 ffmpeg", resolved != "ffmpeg" && File(resolved).isFile)
        return resolved
    }

    private fun generateSampleMp4(ffmpeg: String, output: File) {
        val process = ProcessBuilder(
            ffmpeg,
            "-v", "error",
            "-nostdin",
            "-y",
            "-f", "lavfi",
            "-i", "color=c=blue:s=160x90:d=1:r=10",
            "-f", "lavfi",
            "-i", "anullsrc=channel_layout=stereo:sample_rate=48000",
            "-t", "1",
            "-c:v", "libx264",
            "-pix_fmt", "yuv420p",
            "-c:a", "aac",
            output.absolutePath,
        ).redirectErrorStream(true).start()
        val outputText = process.inputStream.bufferedReader().use { it.readText() }
        assertTrue("生成测试 MP4 超时", process.waitFor(15, TimeUnit.SECONDS))
        assertEquals("生成测试 MP4 失败：$outputText", 0, process.exitValue())
        assertTrue("测试 MP4 为空", output.length() > 0L)
    }

    private fun withIsolatedMonitorStore(
        ffmpegPath: String,
        autoLoadDanmaku: Boolean = false,
        block: (MonitorStore) -> Unit,
    ) {
        val hostStoreField = MonitorHost::class.java.getDeclaredField("_store").apply { isAccessible = true }
        val storageRootField = RecordingStorage::class.java.getDeclaredField("customRoot").apply { isAccessible = true }
        val previousStore = hostStoreField.get(MonitorHost)
        val previousRoot = storageRootField.get(RecordingStorage)

        val isolatedDir = tempFolder.newFolder("isolated-store")
        val recordingsDir = File(isolatedDir, "recordings").apply { mkdirs() }
        val isolatedStore = MonitorStore(File(isolatedDir, "monitor.json"))
        isolatedStore.updateConfig {
            it.copy(
                ffmpegPath = ffmpegPath,
                recordingRootPath = recordingsDir.absolutePath,
                autoLoadDanmaku = autoLoadDanmaku,
            )
        }
        runBlocking { isolatedStore.flush() }
        hostStoreField.set(MonitorHost, isolatedStore)
        RecordingStorage.setRootDirectory(recordingsDir)
        try {
            block(isolatedStore)
        } finally {
            runBlocking { isolatedStore.flush() }
            hostStoreField.set(MonitorHost, previousStore)
            storageRootField.set(RecordingStorage, previousRoot)
        }
    }

    private fun awaitSceneTexts(
        scene: TypographyScene,
        timeoutMs: Long,
        pollIntervalMs: Long = 30L,
        onBeforeRender: () -> Unit = {},
        predicate: (List<String>) -> Boolean,
    ): List<String> {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        var lastTexts: List<String> = emptyList()
        while (System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait {
                onBeforeRender()
                scene.render()
                lastTexts = collectTexts(scene)
            }
            if (predicate(lastTexts)) return lastTexts
            Thread.sleep(pollIntervalMs)
        }
        throw AssertionError("等待场景状态超时，最后一次可见文本=$lastTexts")
    }

    private fun collectTexts(scene: TypographyScene): List<String> =
        scene.semanticsNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }
}
