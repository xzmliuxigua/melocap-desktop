package com.liverec.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.Surface
import org.junit.Assert.assertTrue
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/** Exercises real Compose layout and drawing without opening a window or moving the desktop pointer. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal class TypographyScene(
    size: IntSize,
    private val scale: Float,
    content: @Composable () -> Unit,
) : AutoCloseable {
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
    private val scene = CanvasLayersComposeScene(density = Density(scale), size = size, composeSceneContext = context)
    private var frameTime = System.nanoTime()

    init { scene.setContent(content) }

    fun render() {
        repeat(6) {
            frameTime += 100_000_000L
            surface.canvas.clear(org.jetbrains.skia.Color.TRANSPARENT)
            scene.render(surface.canvas.asComposeCanvas(), frameTime)
        }
    }

    fun hover(xDp: Int, yDp: Int) {
        scene.sendPointerEvent(PointerEventType.Move, Offset(xDp * scale, yDp * scale))
        render()
    }

    /** 发送真实的鼠标按下+抬起指针事件（走完整 hit-test 与 Final 消费阶段，不走语义 OnClick 捷径）。 */
    fun pointerTap(offsetPx: Offset) {
        scene.sendPointerEvent(PointerEventType.Press, offsetPx)
        render()
        scene.sendPointerEvent(PointerEventType.Release, offsetPx)
        render()
    }

    /** 发送真实的鼠标按下事件（带主键按下状态，供拖拽手势实机回归测试）。 */
    fun pointerDown(offsetPx: Offset, altPressed: Boolean = false) {
        scene.sendPointerEvent(
            eventType = PointerEventType.Press,
            position = offsetPx,
            buttons = PointerButtons(isPrimaryPressed = true),
            keyboardModifiers = PointerKeyboardModifiers(isAltPressed = altPressed),
        )
        render()
    }

    /** 发送真实的鼠标移动事件（默认保持主键按下以驱动拖拽手势）。 */
    fun pointerMove(offsetPx: Offset, primaryPressed: Boolean = true, altPressed: Boolean = false) {
        scene.sendPointerEvent(
            eventType = PointerEventType.Move,
            position = offsetPx,
            buttons = PointerButtons(isPrimaryPressed = primaryPressed),
            keyboardModifiers = PointerKeyboardModifiers(isAltPressed = altPressed),
        )
        render()
    }

    /** 发送真实的鼠标抬起事件，结束拖拽手势。 */
    fun pointerUp(offsetPx: Offset, altPressed: Boolean = false) {
        scene.sendPointerEvent(
            eventType = PointerEventType.Release,
            position = offsetPx,
            buttons = PointerButtons(isPrimaryPressed = false),
            keyboardModifiers = PointerKeyboardModifiers(isAltPressed = altPressed),
        )
        render()
    }

    fun click(text: String) {
        val action = nodesWithText(text).firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick) }
        assertTrue("'$text' must be clickable", action.action?.invoke() == true)
        render()
    }

    fun layout(text: String): TextLayoutResult {
        val action = nodesWithText(text).single { it.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null }
            .config[SemanticsActions.GetTextLayoutResult]
        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue("Text layout must be available for '$text'", action.action?.invoke(layouts) == true)
        return layouts.single()
    }

    fun press(key: Key) {
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
        render()
    }

    /** 发送单次键盘按下或抬起事件，用于验证 KeyDown/KeyUp 拦截一致性。 */
    fun keyEvent(key: Key, type: KeyEventType) {
        scene.sendKeyEvent(KeyEvent(key, type))
        render()
    }

    fun semanticsNodes(): List<SemanticsNode> {
        fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
        return owners.flatMap { walk(it.rootSemanticsNode) }
    }

    private fun nodesWithText(text: String): List<SemanticsNode> = semanticsNodes().filter { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } == text
    }

    fun snapshot(): BufferedImage = pngBytes().inputStream().use { checkNotNull(ImageIO.read(it)) }

    fun capture(name: String) {
        val directory = System.getProperty("font.captures")?.let(::File) ?: return
        directory.mkdirs()
        File(directory, name).writeBytes(pngBytes())
    }

    private fun pngBytes(): ByteArray = surface.makeImageSnapshot().use { image ->
        checkNotNull(image.encodeToData()).use { it.bytes }
    }

    override fun close() {
        scene.close()
        surface.close()
    }
}

internal fun forEachTypographyAppearance(
    widthDp: Int,
    heightDp: Int,
    content: @Composable (dark: Boolean) -> Unit,
    check: (scene: TypographyScene, dark: Boolean, scale: Float) -> Unit,
) {
    for (dark in listOf(false, true)) {
        for (scale in listOf(1f, 1.5f)) {
            SwingUtilities.invokeAndWait {
                val size = IntSize((widthDp * scale).toInt(), (heightDp * scale).toInt())
                TypographyScene(size, scale) { content(dark) }.use {
                    it.render()
                    check(it, dark, scale)
                }
            }
        }
    }
}

internal fun typographyCaptureName(surface: String, dark: Boolean, scale: Float): String =
    "$surface-${if (dark) "dark" else "light"}-${(scale * 100).toInt()}.png"
