package com.liverec.desktop.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.player.PlaybackAbRepeat
import com.liverec.desktop.player.PlaybackBookmark
import com.liverec.desktop.ui.editing.PreviewProgressBar
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.jetbrains.skia.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.SwingUtilities
import kotlin.math.abs

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class PlayerSeekBarInteractionTest {

    private class SeekBarTestScene(
        size: IntSize,
        scale: Float = 1f,
        content: @Composable () -> Unit,
    ) : AutoCloseable {
        val scheduler = TestCoroutineScheduler()
        private val dispatcher = UnconfinedTestDispatcher(scheduler)
        private val owners = mutableListOf<SemanticsOwner>()
        private val surface = Surface.makeRasterN32Premul(size.width, size.height)
        private val context = object : ComposeSceneContext {
            override val platformContext = object : PlatformContext by PlatformContext.Empty {
                override val windowInfo = object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerSize = size
                }
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(owner: SemanticsOwner) { owners += owner }
                    override fun onSemanticsOwnerRemoved(owner: SemanticsOwner) { owners -= owner }
                    override fun onSemanticsChange(owner: SemanticsOwner) {}
                    override fun onLayoutChange(owner: SemanticsOwner, semanticsNodeId: Int) {}
                }
            }
        }
        private val scene = CanvasLayersComposeScene(
            density = Density(scale),
            size = size,
            coroutineContext = dispatcher,
            composeSceneContext = context,
        )
        private var frameTimeNanos = 1_000_000_000L

        init {
            scene.setContent(content)
            render()
        }

        fun render(frames: Int = 4, stepNanos: Long = 16_000_000L) {
            repeat(frames) {
                scheduler.runCurrent()
                frameTimeNanos += stepNanos
                surface.canvas.clear(org.jetbrains.skia.Color.TRANSPARENT)
                scene.render(surface.canvas.asComposeCanvas(), frameTimeNanos)
                scheduler.runCurrent()
            }
        }

        fun advanceTimeBy(millis: Long) {
            require(millis >= 0L)
            val stepMs = 50L
            var remaining = millis
            while (remaining > 0L) {
                val delta = minOf(stepMs, remaining)
                scheduler.advanceTimeBy(delta)
                scheduler.runCurrent()
                render(frames = 2, stepNanos = delta * 1_000_000L)
                remaining -= delta
            }
        }

        fun pointerDown(
            offsetPx: Offset,
            buttons: PointerButtons = PointerButtons(isPrimaryPressed = true),
        ) {
            scene.sendPointerEvent(
                eventType = PointerEventType.Press,
                position = offsetPx,
                buttons = buttons,
            )
            render(frames = 2)
        }

        fun pointerMove(
            offsetPx: Offset,
            buttons: PointerButtons = PointerButtons(isPrimaryPressed = true),
        ) {
            scene.sendPointerEvent(
                eventType = PointerEventType.Move,
                position = offsetPx,
                buttons = buttons,
            )
            render(frames = 2)
        }

        fun pointerUp(
            offsetPx: Offset,
            buttons: PointerButtons = PointerButtons(isPrimaryPressed = false),
        ) {
            scene.sendPointerEvent(
                eventType = PointerEventType.Release,
                position = offsetPx,
                buttons = buttons,
            )
            render(frames = 2)
        }

        fun findNodeByTag(tag: String): SemanticsNode? {
            fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
            return owners.flatMap { walk(it.rootSemanticsNode) }
                .firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        }

        fun nodeByTag(tag: String): SemanticsNode =
            requireNotNull(findNodeByTag(tag)) { "未找到 testTag=$tag 的节点" }

        override fun close() {
            scene.close()
            surface.close()
        }
    }

    private fun sampleGiftMarker(atMillis: Long = 50_000L) = GiftHighlightMarker(
        id = "gift-$atMillis",
        atMillis = atMillis,
        endMillis = atMillis + 3_000L,
        clipStartMs = (atMillis - 10_000L).coerceAtLeast(0L),
        clipEndMs = atMillis + 20_000L,
        title = "观众 送出 舰长",
        subtitle = "合计 ¥198 · 1 条事件",
        totalYuan = 198.0,
        eventCount = 1,
        hasMember = true,
        hasSuperChat = false,
        primaryKind = DanmakuKind.MEMBER,
        iconUrl = null,
    )

    @Test
    fun `高频重组与非稳定回调下单击进度条仍精确触发 onSeek`() {
        val durationMs = 100_000L
        val positionState = mutableLongStateOf(10_000L)
        val seeks = mutableListOf<Long>()
        val giftClicks = mutableListOf<GiftHighlightMarker>()
        val giftClips = mutableListOf<GiftHighlightMarker>()
        val clickLambdaIds = linkedSetOf<Int>()
        val clipLambdaIds = linkedSetOf<Int>()
        var recomposeCount = 0

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 80)) {
                LiveRecDesktopTheme(isDark = true) {
                    val currentPos = positionState.longValue
                    recomposeCount++
                    // 每次重组构造全新 lambda 实例，模拟 PlayerScreen 播放态非稳定回调引用
                    val onGiftClick: (GiftHighlightMarker) -> Unit = { marker ->
                        if (currentPos >= -1L) giftClicks += marker
                    }
                    val onGiftClip: (GiftHighlightMarker) -> Unit = { marker ->
                        if (currentPos >= -1L) giftClips += marker
                    }
                    val onSeekCb: (Long) -> Unit = { target ->
                        if (currentPos >= -1L) seeks += target
                    }
                    clickLambdaIds += System.identityHashCode(onGiftClick)
                    clipLambdaIds += System.identityHashCode(onGiftClip)

                    Box(modifier = Modifier.fillMaxWidth()) {
                        PlayerSeekBar(
                            positionMillis = currentPos,
                            durationMillis = durationMs,
                            abRepeat = PlaybackAbRepeat(),
                            bookmarks = emptyList(),
                            onSeek = onSeekCb,
                            giftMarkers = listOf(sampleGiftMarker(atMillis = 90_000L)),
                            onGiftMarkerClick = onGiftClick,
                            onGiftMarkerClip = onGiftClip,
                            modifier = Modifier.fillMaxWidth().testTag("player-seekbar"),
                        )
                    }
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("player-seekbar").boundsInRoot
                val tapPoint = Offset(bounds.left + bounds.width * 0.6f, bounds.center.y)
                val beforePressRecomposes = recomposeCount

                scene.pointerDown(tapPoint)
                // Press 与 Release 之间持续推进播放进度触发高频重组
                repeat(12) {
                    positionState.longValue += 16L
                    Snapshot.sendApplyNotifications()
                    scene.render(frames = 2)
                }
                val recomposesDuringPress = recomposeCount - beforePressRecomposes
                scene.pointerUp(tapPoint)

                assertTrue("Press 与 Release 之间应至少发生 10 次重组，实际=$recomposesDuringPress", recomposesDuringPress >= 10)
                assertTrue("测试应确实传入非稳定回调引用，实际 click=${clickLambdaIds.size} clip=${clipLambdaIds.size}",
                    clickLambdaIds.size >= 10 && clipLambdaIds.size >= 10)
                assertEquals("单点松手应精确触发一次 onSeek，实际=$seeks", 1, seeks.size)
                assertTrue("跳转目标应接近 60000ms，实际=${seeks.single()}", abs(seeks.single() - 60_000L) <= 500L)
                assertTrue("空白处单点不应误触发礼物回调", giftClicks.isEmpty() && giftClips.isEmpty())
            }
        }
    }

    @Test
    fun `慢点击空白进度条超过500ms不被长按吞掉仍正常触发 onSeek`() {
        val durationMs = 100_000L
        val seeks = mutableListOf<Long>()
        val giftClicks = mutableListOf<GiftHighlightMarker>()
        val giftClips = mutableListOf<GiftHighlightMarker>()

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 80)) {
                LiveRecDesktopTheme(isDark = true) {
                    PlayerSeekBar(
                        positionMillis = 5_000L,
                        durationMillis = durationMs,
                        abRepeat = PlaybackAbRepeat(),
                        bookmarks = emptyList(),
                        onSeek = { seeks += it },
                        giftMarkers = listOf(sampleGiftMarker(atMillis = 85_000L)),
                        onGiftMarkerClick = { giftClicks += it },
                        onGiftMarkerClip = { giftClips += it },
                        modifier = Modifier.fillMaxWidth().testTag("player-seekbar"),
                    )
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("player-seekbar").boundsInRoot
                val blankPoint = Offset(bounds.left + bounds.width * 0.3f, bounds.center.y)

                scene.pointerDown(blankPoint)
                scene.advanceTimeBy(600L)
                assertTrue("松手前不应提前触发 seek", seeks.isEmpty())
                scene.pointerUp(blankPoint)

                assertTrue("空白处慢点击不应触发礼物长按或单击", giftClips.isEmpty() && giftClicks.isEmpty())
                assertEquals("慢点击松手必须正常触发一次 onSeek，实际=$seeks", 1, seeks.size)
                assertTrue("跳转目标应接近 30000ms，实际=${seeks.single()}", abs(seeks.single() - 30_000L) <= 500L)
            }
        }
    }

    @Test
    fun `水平拖动进度条拖动期间不重复 seek 且松手提交终点位置`() {
        val durationMs = 100_000L
        val seeks = mutableListOf<Long>()

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 80)) {
                LiveRecDesktopTheme(isDark = true) {
                    PlayerSeekBar(
                        positionMillis = 10_000L,
                        durationMillis = durationMs,
                        abRepeat = PlaybackAbRepeat(),
                        bookmarks = emptyList(),
                        onSeek = { seeks += it },
                        modifier = Modifier.fillMaxWidth().testTag("player-seekbar"),
                    )
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("player-seekbar").boundsInRoot
                val start = Offset(bounds.left + bounds.width * 0.2f, bounds.center.y)
                val mid1 = Offset(bounds.left + bounds.width * 0.45f, bounds.center.y)
                val mid2 = Offset(bounds.left + bounds.width * 0.7f, bounds.center.y + 24f)
                val end = Offset(bounds.left + bounds.width * 0.8f, bounds.center.y + 24f)

                scene.pointerDown(start)
                assertTrue("按下瞬间不应立即 seek", seeks.isEmpty())
                scene.pointerMove(mid1)
                scene.pointerMove(mid2)
                assertTrue("水平拖动过程中只更新预览，不应频繁 seek", seeks.isEmpty())
                scene.pointerMove(end)
                scene.pointerUp(end)

                assertEquals("松手应提交一次最终 seek，实际=$seeks", 1, seeks.size)
                assertTrue("最终 seek 应落在 80000ms 附近，实际=${seeks.single()}", abs(seeks.single() - 80_000L) <= 500L)
            }
        }
    }

    @Test
    fun `礼物打点单击触发 onGiftMarkerClick 且长按超过500ms触发 onGiftMarkerClip 不重复 seek`() {
        val durationMs = 100_000L
        val marker = sampleGiftMarker(atMillis = 50_000L)
        val seeks = mutableListOf<Long>()
        val giftClicks = mutableListOf<GiftHighlightMarker>()
        val giftClips = mutableListOf<GiftHighlightMarker>()

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 80)) {
                LiveRecDesktopTheme(isDark = true) {
                    PlayerSeekBar(
                        positionMillis = 10_000L,
                        durationMillis = durationMs,
                        abRepeat = PlaybackAbRepeat(),
                        bookmarks = emptyList(),
                        onSeek = { seeks += it },
                        giftMarkers = listOf(marker),
                        onGiftMarkerClick = { giftClicks += it },
                        onGiftMarkerClip = { giftClips += it },
                        modifier = Modifier.fillMaxWidth().testTag("player-seekbar"),
                    )
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("player-seekbar").boundsInRoot
                val markerPoint = Offset(bounds.left + bounds.width * 0.5f, bounds.center.y)

                // 1) 单击礼物打点 -> 触发 onGiftMarkerClick，不触发 onSeek / onGiftMarkerClip
                scene.pointerDown(markerPoint)
                scene.pointerUp(markerPoint)
                assertEquals("单击礼物打点应触发 onGiftMarkerClick", listOf(marker), giftClicks)
                assertTrue("单击不应触发 onGiftMarkerClip", giftClips.isEmpty())
                assertTrue("有 onGiftMarkerClick 时单击礼物打点不应重复触发 onSeek", seeks.isEmpty())

                giftClicks.clear()

                // 2) 长按礼物打点 >500ms -> 触发 onGiftMarkerClip，松手后不重复触发 onSeek 或 onGiftMarkerClick
                scene.pointerDown(markerPoint)
                scene.advanceTimeBy(600L)
                assertEquals("长按超过阈值应立即触发 onGiftMarkerClip", listOf(marker), giftClips)
                scene.pointerUp(markerPoint)

                assertEquals("松手不应重复触发 onGiftMarkerClip", listOf(marker), giftClips)
                assertTrue("长按松手不应触发 onGiftMarkerClick", giftClicks.isEmpty())
                assertTrue("长按松手不应触发 onSeek", seeks.isEmpty())
            }
        }
    }

    @Test
    fun `右键点击不误触发 seek 且书签吸附保持正常`() {
        val durationMs = 100_000L
        val bookmark = PlaybackBookmark(id = "bm-1", positionMs = 40_000L, label = "名场面", source = MarkerSource.LIVE)
        val seeks = mutableListOf<Long>()

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 80)) {
                LiveRecDesktopTheme(isDark = true) {
                    PlayerSeekBar(
                        positionMillis = 10_000L,
                        durationMillis = durationMs,
                        abRepeat = PlaybackAbRepeat(),
                        bookmarks = listOf(bookmark),
                        onSeek = { seeks += it },
                        modifier = Modifier.fillMaxWidth().testTag("player-seekbar"),
                    )
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("player-seekbar").boundsInRoot
                val rightClickPoint = Offset(bounds.left + bounds.width * 0.7f, bounds.center.y)

                scene.pointerDown(rightClickPoint, buttons = PointerButtons(isSecondaryPressed = true))
                scene.pointerUp(rightClickPoint, buttons = PointerButtons(isSecondaryPressed = false))
                assertTrue("右键点击进度条不应触发 onSeek，实际=$seeks", seeks.isEmpty())

                // 距书签 40% 位置偏移 4px（在 10dp 吸附半径内），左键单点应吸附至书签精确时间
                val nearBookmark = Offset(bounds.left + bounds.width * 0.4f + 4f, bounds.center.y)
                scene.pointerDown(nearBookmark)
                scene.pointerUp(nearBookmark)
                assertEquals("左键点击书签附近应吸附至书签时间", listOf(40_000L), seeks)
            }
        }
    }

    @Test
    fun `rememberClipPicker 跨重组返回稳定引用并同步最新回调`() {
        val tickState = mutableStateOf(0)
        val observedPickers = mutableListOf<ClipPicker>()
        var doneTag = -1
        var doneRanges: List<ClipRange> = emptyList()

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(200, 80)) {
                val tick = tickState.value
                val picker = rememberClipPicker(
                    key = "session-stable",
                    onDone = { ranges ->
                        doneTag = tick
                        doneRanges = ranges
                    },
                )
                observedPickers += picker
            }.use { scene ->
                repeat(5) {
                    tickState.value += 1
                    Snapshot.sendApplyNotifications()
                    scene.render(frames = 2)
                }
                assertTrue("应收集多次重组中的 picker 引用", observedPickers.size >= 5)
                val first = observedPickers.first()
                observedPickers.forEach { current ->
                    assertSame("同一 key 跨重组必须返回同一个稳定 ClipPicker 实例", first, current)
                }
                first.onMark(5_000L)
                first.onMark(12_000L)
                first.onDone()
                assertEquals(listOf(ClipRange(5_000L, 12_000L)), first.ranges)
                assertEquals(listOf(ClipRange(5_000L, 12_000L)), doneRanges)
                assertEquals("onDone 应调用最新一次重组传入的回调", tickState.value, doneTag)
            }
        }
    }

    @Test
    fun `剪辑预览条 PreviewProgressBar 具有 24dp 热区且单点触发 onSeek 与 onSeekFinished`() {
        val totalMs = 100_000L
        val playheadState = mutableLongStateOf(0L)
        val seeks = mutableListOf<Long>()
        var finishedCount = 0

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 64)) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        PreviewProgressBar(
                            playheadMsProvider = { playheadState.longValue },
                            totalMs = totalMs,
                            onSeek = { target ->
                                seeks += target
                                playheadState.longValue = target
                            },
                            onSeekFinished = { finishedCount++ },
                        )
                    }
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("preview_progress_bar").boundsInRoot
                assertEquals("PreviewProgressBar 垂直可交互热区应放宽至 24dp", 24f, bounds.height, 0.5f)

                // 在 24dp 热区靠上沿位置单点，验证大热区不会因轻微垂直偏移失效
                val tapPoint = Offset(bounds.left + bounds.width * 0.5f, bounds.top + 3f)
                scene.pointerDown(tapPoint)
                scene.pointerUp(tapPoint)

                assertEquals("单点应精确触发一次 onSeek，实际=$seeks", 1, seeks.size)
                assertTrue("单点应跳转到 50000ms 附近，实际=${seeks.single()}", abs(seeks.single() - 50_000L) <= 500L)
                assertEquals("单点松手必须触发 onSeekFinished", 1, finishedCount)

                // 拖动从 25% 到 75%
                seeks.clear()
                val dragStart = Offset(bounds.left + bounds.width * 0.25f, bounds.center.y)
                val dragEnd = Offset(bounds.left + bounds.width * 0.75f, bounds.center.y)
                scene.pointerDown(dragStart)
                scene.pointerMove(dragEnd)
                scene.pointerUp(dragEnd)

                assertTrue("拖动应触发多次 onSeek，实际=$seeks", seeks.size >= 2)
                assertTrue("拖动终点应在 75000ms 附近，实际=${seeks.last()}", abs(seeks.last() - 75_000L) <= 500L)
                assertEquals("拖动结束应再次触发 onSeekFinished", 2, finishedCount)
            }
        }
    }

    @Composable
    private fun ClipPickerSummaryChild(
        picker: ClipPicker,
        onRecompose: () -> Unit,
    ) {
        onRecompose()
        Text(
            text = "pending=${picker.pendingStart};count=${picker.ranges.size};msg=${picker.message}",
            modifier = Modifier.testTag("clip-picker-child-summary"),
        )
    }

    @Test
    fun `拖出 PlayerSeekBar 纵向边界并松手后不残留悬停时间浮窗`() {
        val durationMs = 100_000L
        val seeks = mutableListOf<Long>()

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 120)) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(modifier = Modifier.fillMaxSize().padding(top = 40.dp)) {
                        PlayerSeekBar(
                            positionMillis = 10_000L,
                            durationMillis = durationMs,
                            abRepeat = PlaybackAbRepeat(),
                            bookmarks = emptyList(),
                            onSeek = { seeks += it },
                            modifier = Modifier.fillMaxWidth().testTag("player-seekbar"),
                        )
                    }
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("player-seekbar").boundsInRoot
                val insideStart = Offset(bounds.left + bounds.width * 0.25f, bounds.center.y)
                val belowOutside = Offset(bounds.left + bounds.width * 0.65f, bounds.bottom + 24f)

                // 先悬停进入进度条，验证悬停浮窗正常出现
                scene.pointerMove(insideStart, buttons = PointerButtons(isPrimaryPressed = false))
                assertNotNull("悬停在进度条内时应展示时间浮窗", scene.findNodeByTag("seekbar-hover-popup"))

                // 按下并拖出下边界，再在界外松手（不额外发送 Exit 事件）
                scene.pointerDown(insideStart)
                scene.pointerMove(belowOutside)
                assertNotNull("拖拽进行中仍应展示拖拽预览浮窗", scene.findNodeByTag("seekbar-hover-popup"))
                scene.pointerUp(belowOutside)

                assertEquals("界外松手仍应提交本次拖拽寻帧", 1, seeks.size)
                assertTrue("拖拽目标应接近 65000ms，实际=${seeks.single()}", abs(seeks.single() - 65_000L) <= 500L)
                assertNull("拖出下边界松手后不应残留悬停时间浮窗", scene.findNodeByTag("seekbar-hover-popup"))

                // 再次从条内拖出上边界并松手，同样不残留悬停浮窗
                val midStart = Offset(bounds.left + bounds.width * 0.5f, bounds.center.y)
                val aboveOutside = Offset(bounds.left + bounds.width * 0.35f, bounds.top - 24f)
                scene.pointerDown(midStart)
                scene.pointerMove(aboveOutside)
                assertNotNull("向上拖出界外但未松手时仍应展示预览浮窗", scene.findNodeByTag("seekbar-hover-popup"))
                scene.pointerUp(aboveOutside)

                assertEquals("第二次拖出上边界松手应正常提交寻帧", 2, seeks.size)
                assertNull("拖出上边界松手后不应残留悬停时间浮窗", scene.findNodeByTag("seekbar-hover-popup"))
            }
        }
    }

    @Test
    fun `鼠标左键按下介入右键并先松左键时 PlayerSeekBar 与 PreviewProgressBar 均不把右键移动当拖拽`() {
        val durationMs = 100_000L
        val seekBarSeeks = mutableListOf<Long>()

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 120)) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(modifier = Modifier.fillMaxSize().padding(top = 40.dp)) {
                        PlayerSeekBar(
                            positionMillis = 10_000L,
                            durationMillis = durationMs,
                            abRepeat = PlaybackAbRepeat(),
                            bookmarks = emptyList(),
                            onSeek = { seekBarSeeks += it },
                            modifier = Modifier.fillMaxWidth().testTag("player-seekbar"),
                        )
                    }
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("player-seekbar").boundsInRoot
                val start = Offset(bounds.left + bounds.width * 0.2f, bounds.center.y)
                val draggingOutside = Offset(bounds.left + bounds.width * 0.55f, bounds.bottom + 24f)
                val rightMovePoint = Offset(bounds.left + bounds.width * 0.85f, bounds.bottom + 24f)

                // 1) PlayerSeekBar 拖拽中右键介入 -> 立即取消拖拽并关闭浮窗，且不提交误寻帧
                scene.pointerDown(start, buttons = PointerButtons(isPrimaryPressed = true))
                scene.pointerMove(draggingOutside, buttons = PointerButtons(isPrimaryPressed = true))
                assertNotNull("拖拽中应显示预览浮窗", scene.findNodeByTag("seekbar-hover-popup"))

                scene.pointerDown(
                    draggingOutside,
                    buttons = PointerButtons(isPrimaryPressed = true, isSecondaryPressed = true),
                )
                scene.pointerUp(
                    draggingOutside,
                    buttons = PointerButtons(isPrimaryPressed = false, isSecondaryPressed = true),
                )
                assertNull(
                    "右键介入并松开左键后（即使右键仍按住）应立即退出拖拽态",
                    scene.findNodeByTag("seekbar-hover-popup"),
                )

                scene.pointerMove(
                    rightMovePoint,
                    buttons = PointerButtons(isPrimaryPressed = false, isSecondaryPressed = true),
                )
                assertNull("按住右键移动不应重新触发拖拽预览", scene.findNodeByTag("seekbar-hover-popup"))
                scene.pointerUp(
                    rightMovePoint,
                    buttons = PointerButtons(isPrimaryPressed = false, isSecondaryPressed = false),
                )
                assertTrue("右键介入中断拖拽后不应提交误寻帧，实际=$seekBarSeeks", seekBarSeeks.isEmpty())

                // 2) PlayerSeekBar slop 内左键按下 -> 右键介入 -> 先松左键 -> 移动 -> 松右键：不触发点击寻帧
                val slopPoint = Offset(bounds.left + bounds.width * 0.3f, bounds.center.y)
                scene.pointerDown(slopPoint, buttons = PointerButtons(isPrimaryPressed = true))
                scene.pointerDown(
                    slopPoint,
                    buttons = PointerButtons(isPrimaryPressed = true, isSecondaryPressed = true),
                )
                scene.pointerUp(
                    slopPoint,
                    buttons = PointerButtons(isPrimaryPressed = false, isSecondaryPressed = true),
                )
                scene.pointerMove(
                    Offset(bounds.left + bounds.width * 0.7f, bounds.center.y),
                    buttons = PointerButtons(isPrimaryPressed = false, isSecondaryPressed = true),
                )
                scene.pointerUp(
                    Offset(bounds.left + bounds.width * 0.7f, bounds.center.y),
                    buttons = PointerButtons(isPrimaryPressed = false, isSecondaryPressed = false),
                )
                assertTrue("slop 内右键介入不应触发单击或拖拽寻帧，实际=$seekBarSeeks", seekBarSeeks.isEmpty())

                // 3) 恢复后正常左键单击应继续工作
                val normalTap = Offset(bounds.left + bounds.width * 0.4f, bounds.center.y)
                scene.pointerDown(normalTap)
                scene.pointerUp(normalTap)
                assertEquals("中断手势恢复后正常左键单击应触发一次 seek", 1, seekBarSeeks.size)
                assertTrue("恢复后的寻帧应接近 40000ms，实际=${seekBarSeeks.single()}", abs(seekBarSeeks.single() - 40_000L) <= 500L)
            }
        }

        // 4) PreviewProgressBar 同样验证：左键按下 -> 右键介入 -> 先松左键时立即结束 scrub，且右键移动不触发 onSeek
        val previewSeeks = mutableListOf<Long>()
        val playheadState = mutableLongStateOf(0L)
        var finishedCount = 0

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 64)) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        PreviewProgressBar(
                            playheadMsProvider = { playheadState.longValue },
                            totalMs = durationMs,
                            onSeek = { target ->
                                previewSeeks += target
                                playheadState.longValue = target
                            },
                            onSeekFinished = { finishedCount++ },
                        )
                    }
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("preview_progress_bar").boundsInRoot
                val p1 = Offset(bounds.left + bounds.width * 0.2f, bounds.center.y)
                val p2 = Offset(bounds.left + bounds.width * 0.45f, bounds.center.y)
                val pRightMove = Offset(bounds.left + bounds.width * 0.85f, bounds.center.y)

                scene.pointerDown(p1, buttons = PointerButtons(isPrimaryPressed = true))
                scene.pointerMove(p2, buttons = PointerButtons(isPrimaryPressed = true))
                assertEquals("正常拖动中尚未松手不应提前调用 onSeekFinished", 0, finishedCount)

                scene.pointerDown(p2, buttons = PointerButtons(isPrimaryPressed = true, isSecondaryPressed = true))
                scene.pointerUp(p2, buttons = PointerButtons(isPrimaryPressed = false, isSecondaryPressed = true))
                assertEquals("右键介入并先松左键时应立即释放 scrub 并触发 onSeekFinished", 1, finishedCount)
                val seeksBeforeRightMove = previewSeeks.size

                scene.pointerMove(
                    pRightMove,
                    buttons = PointerButtons(isPrimaryPressed = false, isSecondaryPressed = true),
                )
                assertEquals("按住右键移动不应触发任何 PreviewProgressBar onSeek", seeksBeforeRightMove, previewSeeks.size)

                scene.pointerUp(
                    pRightMove,
                    buttons = PointerButtons(isPrimaryPressed = false, isSecondaryPressed = false),
                )
                assertEquals("松开右键不应重复触发 onSeek", seeksBeforeRightMove, previewSeeks.size)
                assertEquals("松开右键不应重复触发 onSeekFinished", 1, finishedCount)

                // 恢复后再次左键单击应正常工作
                val pNormal = Offset(bounds.left + bounds.width * 0.6f, bounds.center.y)
                scene.pointerDown(pNormal)
                scene.pointerUp(pNormal)
                assertEquals("恢复后左键单击应触发第二次 onSeekFinished", 2, finishedCount)
                assertTrue("恢复后应跳转至 60000ms 附近，实际=${previewSeeks.last()}", abs(previewSeeks.last() - 60_000L) <= 500L)
            }
        }
    }

    @Test
    fun `durationMillis 为 0 且存在零时刻礼物标记时渲染悬停与点击不崩溃且长按不误触发`() {
        val durationState = mutableLongStateOf(0L)
        val zeroMarker = sampleGiftMarker(atMillis = 0L)
        val midMarker = sampleGiftMarker(atMillis = 50_000L)
        val markersState = mutableStateOf(listOf(zeroMarker))
        val seeks = mutableListOf<Long>()
        val giftClicks = mutableListOf<GiftHighlightMarker>()
        val giftClips = mutableListOf<GiftHighlightMarker>()

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 80)) {
                LiveRecDesktopTheme(isDark = true) {
                    PlayerSeekBar(
                        positionMillis = 0L,
                        durationMillis = durationState.longValue,
                        abRepeat = PlaybackAbRepeat(),
                        bookmarks = emptyList(),
                        onSeek = { seeks += it },
                        giftMarkers = markersState.value,
                        onGiftMarkerClick = { giftClicks += it },
                        onGiftMarkerClip = { giftClips += it },
                        modifier = Modifier.fillMaxWidth().testTag("player-seekbar"),
                    )
                }
            }.use { scene ->
                val bounds = scene.nodeByTag("player-seekbar").boundsInRoot
                val leftEdge = Offset(bounds.left, bounds.center.y)
                val center = Offset(bounds.center.x, bounds.center.y)

                // 1) durationMillis == 0 且存在 atMillis == 0 标记时，悬停/单击/长按均不崩溃不产生 NaN 且不触发回调
                scene.pointerMove(leftEdge, buttons = PointerButtons(isPrimaryPressed = false))
                assertNull("durationMillis == 0 时不应显示时间浮窗", scene.findNodeByTag("seekbar-hover-popup"))
                scene.pointerDown(leftEdge)
                scene.pointerUp(leftEdge)
                scene.pointerDown(center)
                scene.advanceTimeBy(600L)
                scene.pointerUp(center)

                assertTrue("durationMillis == 0 时不应触发任何回调", seeks.isEmpty() && giftClicks.isEmpty() && giftClips.isEmpty())

                // 2) 长按礼物标记期间若 durationMillis 归零，超时前二次校验应阻止误触发 onGiftMarkerClip
                durationState.longValue = 100_000L
                markersState.value = listOf(midMarker)
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)

                scene.pointerDown(center)
                scene.advanceTimeBy(200L)
                durationState.longValue = 0L
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)
                scene.advanceTimeBy(450L)
                scene.pointerUp(center)

                assertTrue("长按期间 durationMillis 归零后不应触发 onGiftMarkerClip", giftClips.isEmpty())
                assertTrue("长按期间 durationMillis 归零后不应触发 onGiftMarkerClick 或 onSeek", giftClicks.isEmpty() && seeks.isEmpty())
            }
        }
    }

    @Test
    fun `PreviewProgressBar 禁用态跳过交互与语义且途中禁用或归零安全收尾`() {
        val enabledState = mutableStateOf(false)
        val totalMsState = mutableLongStateOf(100_000L)
        val playheadState = mutableLongStateOf(20_000L)
        val seeks = mutableListOf<Long>()
        var finishedCount = 0

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(400, 64)) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        PreviewProgressBar(
                            playheadMsProvider = { playheadState.longValue },
                            totalMs = totalMsState.longValue,
                            onSeek = { target ->
                                seeks += target
                                playheadState.longValue = target
                            },
                            onSeekFinished = { finishedCount++ },
                            enabled = enabledState.value,
                        )
                    }
                }
            }.use { scene ->
                val disabledNode = scene.nodeByTag("preview_progress_bar")
                assertNull("禁用态不应暴露 SetProgress 语义动作", disabledNode.config.getOrNull(SemanticsActions.SetProgress))
                assertNotNull("禁用态应标记 Disabled 语义", disabledNode.config.getOrNull(SemanticsProperties.Disabled))

                val bounds = disabledNode.boundsInRoot
                val tapPoint = Offset(bounds.left + bounds.width * 0.5f, bounds.center.y)
                scene.pointerDown(tapPoint)
                scene.pointerMove(Offset(bounds.left + bounds.width * 0.8f, bounds.center.y))
                scene.pointerUp(Offset(bounds.left + bounds.width * 0.8f, bounds.center.y))
                assertTrue("禁用态不应触发 onSeek", seeks.isEmpty())
                assertEquals("禁用态不应触发 onSeekFinished", 0, finishedCount)

                // 启用后开始拖拽，途中切换为禁用 -> 立即释放 scrub 触发 onSeekFinished
                enabledState.value = true
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)
                assertNotNull("启用态应恢复 SetProgress 语义动作", scene.nodeByTag("preview_progress_bar").config.getOrNull(SemanticsActions.SetProgress))

                scene.pointerDown(Offset(bounds.left + bounds.width * 0.3f, bounds.center.y))
                assertEquals("按下后应先触发初始 onSeek", 1, seeks.size)
                assertEquals("拖拽中尚未触发 onSeekFinished", 0, finishedCount)

                enabledState.value = false
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)
                assertEquals("途中切换为禁用应立即由 finally 释放 scrub 并触发 onSeekFinished", 1, finishedCount)

                scene.pointerMove(Offset(bounds.left + bounds.width * 0.7f, bounds.center.y))
                scene.pointerUp(Offset(bounds.left + bounds.width * 0.7f, bounds.center.y))
                assertEquals("禁用后的移动与松手不应再触发 onSeek", 1, seeks.size)
                assertEquals("禁用后的移动与松手不应重复触发 onSeekFinished", 1, finishedCount)

                // 启用状态下拖拽途中 totalMs 归零 -> 不得多发一次 onSeek(0L)
                enabledState.value = true
                totalMsState.longValue = 100_000L
                seeks.clear()
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)

                scene.pointerDown(Offset(bounds.left + bounds.width * 0.4f, bounds.center.y))
                assertEquals(1, seeks.size)
                totalMsState.longValue = 0L
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)
                scene.pointerMove(Offset(bounds.left + bounds.width * 0.75f, bounds.center.y))
                scene.pointerUp(Offset(bounds.left + bounds.width * 0.75f, bounds.center.y))

                assertEquals("totalMs 途中归零后不应多发一次 onSeek(0L)，实际=$seeks", 1, seeks.size)
                assertFalse("不应发出错误的 0L 寻帧", seeks.any { it == 0L })
                assertEquals("归零后松手应正常收尾触发 onSeekFinished", 2, finishedCount)
            }
        }
    }

    @Test
    fun `rememberClipPicker 切换 key 后重置状态且子 Composable 正确重组`() {
        val keyState = mutableStateOf("session-A")
        val doneEvents = mutableListOf<Pair<String, List<ClipRange>>>()
        var currentPicker: ClipPicker? = null
        var childRecompositions = 0

        SwingUtilities.invokeAndWait {
            SeekBarTestScene(IntSize(240, 80)) {
                LiveRecDesktopTheme(isDark = true) {
                    val activeKey = keyState.value
                    val picker = rememberClipPicker(
                        key = activeKey,
                        onDone = { ranges -> doneEvents += activeKey to ranges },
                    )
                    currentPicker = picker
                    ClipPickerSummaryChild(
                        picker = picker,
                        onRecompose = { childRecompositions++ },
                    )
                }
            }.use { scene ->
                fun readSummary(): String =
                    scene.nodeByTag("clip-picker-child-summary")
                        .config.getOrNull(SemanticsProperties.Text)
                        ?.joinToString("") { it.text }
                        .orEmpty()

                val pickerA = requireNotNull(currentPicker)
                assertEquals("pending=null;count=0;msg=null", readSummary())

                val beforeMarkRecompositions = childRecompositions
                pickerA.onMark(5_000L)
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)
                assertTrue("标起点后子 Composable 应触发重组", childRecompositions > beforeMarkRecompositions)
                assertEquals("pending=5000;count=0;msg=null", readSummary())

                val beforeEndRecompositions = childRecompositions
                pickerA.onMark(14_000L)
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)
                assertTrue("标终点后子 Composable 应再次触发重组", childRecompositions > beforeEndRecompositions)
                assertEquals("pending=null;count=1;msg=null", readSummary())
                assertEquals(listOf(ClipRange(5_000L, 14_000L)), pickerA.ranges)

                // 切换 key -> 返回全新 ClipPicker、重置内部状态，且子 Composable 重组显示空状态
                val beforeKeySwitchRecompositions = childRecompositions
                keyState.value = "session-B"
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)

                val pickerB = requireNotNull(currentPicker)
                assertNotSame("切换 key 必须重建 ClipPicker 实例", pickerA, pickerB)
                assertTrue("切换 key 后状态应重置为空", pickerB.ranges.isEmpty() && pickerB.pendingStart == null && pickerB.message == null)
                assertTrue("切换 key 后子 Composable 应触发重组", childRecompositions > beforeKeySwitchRecompositions)
                assertEquals("pending=null;count=0;msg=null", readSummary())

                // 在新 key 下标记并完成，验证绑定最新回调且不串扰旧 key
                pickerB.onMark(20_000L)
                pickerB.onMark(30_000L)
                pickerB.onDone()
                Snapshot.sendApplyNotifications()
                scene.render(frames = 2)
                assertEquals(listOf("session-B" to listOf(ClipRange(20_000L, 30_000L))), doneEvents)
                assertEquals("pending=null;count=1;msg=null", readSummary())

                // 辅构造器预构不可变快照：重复读取不重新构造列表
                val snapshotRanges = listOf(ClipRange(1_000L, 6_000L))
                val staticPicker = ClipPicker(
                    ranges = snapshotRanges,
                    pendingStart = 9_000L,
                    message = "提示",
                    onMark = {},
                    onUndo = {},
                    onDone = {},
                )
                assertSame("辅构造器应返回预构快照中的同一 ranges 引用", snapshotRanges, staticPicker.ranges)
                assertEquals(9_000L, staticPicker.pendingStart)
                assertEquals("提示", staticPicker.message)
            }
        }
    }
}
