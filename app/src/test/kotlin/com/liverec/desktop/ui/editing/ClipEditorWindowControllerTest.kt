package com.liverec.desktop.ui.editing

import com.liverec.desktop.data.ClipEditorLayoutPrefs
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.MonitorConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ClipEditorWindowControllerTest {

    private var savedScheduler: (((() -> Unit) -> Unit))? = null
    private var savedPersist: (((ClipEditorLayoutPrefs.() -> ClipEditorLayoutPrefs) -> Unit))? = null

    @Before
    fun setUp() {
        savedScheduler = ClipEditorWindowController.transferScheduler
        savedPersist = ClipEditorWindowController.persistPrefsHook
        ClipEditorWindowController.resetForTest()
        ClipEditorWindowController.persistPrefsHook = { }
    }

    @After
    fun tearDown() {
        ClipEditorWindowController.resetForTest()
        savedScheduler?.let { ClipEditorWindowController.transferScheduler = it }
        savedPersist?.let { ClipEditorWindowController.persistPrefsHook = it }
    }

    @Test
    fun `popOut and dockToMain enforce strict mutual exclusion via TRANSFERRING gate and flush hook`() {
        val scheduled = mutableListOf<() -> Unit>()
        ClipEditorWindowController.transferScheduler = { block -> scheduled += block }

        var flushCalls = 0
        val token = ClipEditorWindowController.registerFlushHook("proj-1") {
            flushCalls++
            ClipEditorWindowController.stashHandoff(
                TransientEditorHandoff(
                    projectId = "proj-1",
                    playheadMs = 12_345L,
                    pxPerSecond = 88f,
                    selectedIndex = 2,
                    selectedIds = setOf("seg-a", "seg-b"),
                    leftPanelMode = EditorLeftPanelMode.SPEECH_CUT,
                    activeInspectorTab = InspectorTab.CLIP,
                    undoItems = emptyList(),
                    redoItems = emptyList(),
                ),
            )
        }
        try {
            assertFalse(ClipEditorWindowController.openProject("proj-1"))
            assertEquals(ClipEditorHostMode.MAIN, ClipEditorWindowController.state.value.hostMode)
            assertTrue(ClipEditorWindowController.state.value.activeInMain)

            var popReady = false
            ClipEditorWindowController.popOut("proj-1") { popReady = true }
            assertEquals(1, flushCalls)
            assertEquals(ClipEditorHostMode.TRANSFERRING, ClipEditorWindowController.state.value.hostMode)
            assertFalse(ClipEditorWindowController.state.value.activeInMain)
            assertFalse(ClipEditorWindowController.state.value.poppedOut)
            assertFalse(popReady)

            // 模拟旧窗口释放完成后调度切入独立窗
            scheduled.removeFirst().invoke()
            assertTrue(popReady)
            assertEquals(ClipEditorHostMode.POPOUT, ClipEditorWindowController.state.value.hostMode)
            assertTrue(ClipEditorWindowController.state.value.poppedOut)

            val handoff = ClipEditorWindowController.consumeHandoff("proj-1")
            assertNotNull(handoff)
            assertEquals(12_345L, handoff!!.playheadMs)
            assertEquals(88f, handoff.pxPerSecond, 0.001f)
            assertEquals(setOf("seg-a", "seg-b"), handoff.selectedIds)
            // 一次性消费：第二次读取返回 null
            assertNull(ClipEditorWindowController.consumeHandoff("proj-1"))

            // 切回主窗口同样先过 TRANSFERRING 闸门
            var dockReady = false
            ClipEditorWindowController.dockToMain { dockReady = true }
            assertEquals(2, flushCalls)
            assertEquals(ClipEditorHostMode.TRANSFERRING, ClipEditorWindowController.state.value.hostMode)
            scheduled.removeFirst().invoke()
            assertTrue(dockReady)
            assertTrue(ClipEditorWindowController.state.value.activeInMain)
        } finally {
            ClipEditorWindowController.unregisterFlushHook(token)
        }
    }

    @Test
    fun `openProject reuses popout window when already popped out and closeProject resets state`() {
        ClipEditorWindowController.transferScheduler = { it() }
        ClipEditorWindowController.openProject("proj-1")
        ClipEditorWindowController.popOut("proj-1")
        assertTrue(ClipEditorWindowController.state.value.poppedOut)

        val reused = ClipEditorWindowController.openProject("proj-2")
        assertTrue(reused)
        assertEquals("proj-2", ClipEditorWindowController.state.value.projectId)
        assertTrue(ClipEditorWindowController.state.value.poppedOut)

        ClipEditorWindowController.closeProject()
        assertEquals(ClipEditorHostMode.NONE, ClipEditorWindowController.state.value.hostMode)
        assertNull(ClipEditorWindowController.state.value.projectId)
    }

    @Test
    fun `ClipEditorLayoutPrefs persists and clamps popout bounds cleanly`() {
        val prefs = ClipEditorLayoutPrefs(
            popoutAlwaysOnTop = true,
            popoutWidthDp = 1440,
            popoutHeightDp = 900,
            popoutX = 120,
            popoutY = 80,
        )
        val encoded = ConfigCodec.encodeConfig(MonitorConfig(clipEditorLayout = prefs))
        val decoded = ConfigCodec.decodeConfig(encoded).clipEditorLayout
        assertTrue(decoded.popoutAlwaysOnTop)
        assertEquals(1440, decoded.popoutWidthDp)
        assertEquals(900, decoded.popoutHeightDp)
        assertEquals(120, decoded.popoutX)
        assertEquals(80, decoded.popoutY)

        // 过小尺寸会被夹紧至安全最小值 980x640
        val clamped = ClipEditorLayoutPrefs(popoutWidthDp = 400, popoutHeightDp = 300).sanitized()
        assertEquals(ClipEditorLayoutPrefs.MIN_POPOUT_WIDTH_DP, clamped.popoutWidthDp)
        assertEquals(ClipEditorLayoutPrefs.MIN_POPOUT_HEIGHT_DP, clamped.popoutHeightDp)
    }
}
