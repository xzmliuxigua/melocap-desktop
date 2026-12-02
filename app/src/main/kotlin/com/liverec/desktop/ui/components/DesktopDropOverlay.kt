package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppleColors
import java.awt.Component
import java.awt.Container
import java.awt.Window
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.io.File
import javax.swing.SwingUtilities

data class ExternalDropPayload(
    val files: List<File> = emptyList(),
    val text: String? = null,
)

fun parseExternalDrop(transferable: Transferable): ExternalDropPayload? {
    val files = runCatching {
        if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            @Suppress("UNCHECKED_CAST")
            (transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>).orEmpty()
        } else {
            emptyList()
        }
    }.getOrDefault(emptyList())

    val text = runCatching {
        if (transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
            (transferable.getTransferData(DataFlavor.stringFlavor) as? String)?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
    }.getOrNull()

    return if (files.isEmpty() && text == null) null else ExternalDropPayload(files, text)
}

private fun attachDropTargetRecursively(component: Component, listener: DropTargetAdapter) {
    runCatching { DropTarget(component, DnDConstants.ACTION_COPY_OR_MOVE, listener, true) }
    if (component is Container) {
        component.components.forEach { child -> attachDropTargetRecursively(child, listener) }
    }
}

private fun detachDropTargetRecursively(component: Component) {
    runCatching { component.dropTarget = null }
    if (component is Container) {
        component.components.forEach(::detachDropTargetRecursively)
    }
}

/**
 * 为桌面 AWT 窗口及其内部 Skia/Swing 子视图挂载全局拖放识别。
 */
@Composable
fun InstallWindowDropTarget(
    window: Window?,
    onDragActiveChanged: (Boolean) -> Unit,
    onDropPayload: (ExternalDropPayload) -> Unit,
) {
    val latestOnDragActiveChanged by rememberUpdatedState(onDragActiveChanged)
    val latestOnDropPayload by rememberUpdatedState(onDropPayload)
    DisposableEffect(window) {
        if (window == null) return@DisposableEffect onDispose {}
        val listener = object : DropTargetAdapter() {
            override fun dragEnter(dtde: DropTargetDragEvent) {
                dtde.acceptDrag(DnDConstants.ACTION_COPY)
                SwingUtilities.invokeLater { latestOnDragActiveChanged(true) }
            }

            override fun dragOver(dtde: DropTargetDragEvent) {
                dtde.acceptDrag(DnDConstants.ACTION_COPY)
            }

            override fun dragExit(dte: DropTargetEvent) {
                SwingUtilities.invokeLater { latestOnDragActiveChanged(false) }
            }

            override fun drop(dtde: DropTargetDropEvent) {
                dtde.acceptDrop(DnDConstants.ACTION_COPY)
                val payload = parseExternalDrop(dtde.transferable)
                dtde.dropComplete(payload != null)
                SwingUtilities.invokeLater {
                    latestOnDragActiveChanged(false)
                    if (payload != null) latestOnDropPayload(payload)
                }
            }
        }
        attachDropTargetRecursively(window, listener)
        onDispose {
            detachDropTargetRecursively(window)
            latestOnDragActiveChanged(false)
        }
    }
}

/**
 * 外部链接 / 配置文件 / 视频文件拖入时的全屏毛玻璃高亮引导遮罩。
 */
@Composable
fun DesktopDropOverlay(
    visible: Boolean,
    modifier: Modifier = Modifier,
    title: String = "松手导入到西瓜录制",
    subtitle: String = "松开鼠标后将自动识别类型并打开对应操作",
    hints: List<String> = listOf("直播间分享/链接", ".json 跨端配置", "本地视频直接播放"),
) {
    val isDark = AppleColors.isDark
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.96f,
        animationSpec = AppMotion.PressSpring,
        label = "drop_overlay_scale",
    )
    val accent = AppleColors.Accent

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(130)),
        exit = fadeOut(tween(110)),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isDark) Color(0x9E0B0D13) else Color(0x88EBF0F7)),
            contentAlignment = Alignment.Center,
        ) {
            val cardShape = RoundedCornerShape(24.dp)
            Box(
                modifier = Modifier
                    .padding(24.dp)
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .shadow(
                        elevation = 16.dp,
                        shape = cardShape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.08f),
                        spotColor = accent.copy(alpha = if (isDark) 0.26f else 0.14f),
                    )
                    .clip(cardShape)
                    .background(if (isDark) Color(0xF01B1E28) else Color(0xFAFFFFFF))
                    .border(1.dp, accent.copy(alpha = 0.45f), cardShape)
                    .padding(14.dp),
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val corner = 16.dp.toPx()
                    drawRoundRect(
                        color = accent.copy(alpha = if (isDark) 0.42f else 0.34f),
                        cornerRadius = CornerRadius(corner, corner),
                        style = Stroke(
                            width = 1.4.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                        ),
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        accent.copy(alpha = if (isDark) 0.26f else 0.18f),
                                        accent.copy(alpha = 0.05f),
                                    ),
                                ),
                            )
                            .border(1.dp, accent.copy(alpha = 0.35f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FileUpload,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(30.dp),
                        )
                    }

                    Text(
                        text = title,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                    )
                    Text(
                        text = subtitle,
                        fontSize = 12.5.sp,
                        color = AppleColors.LabelSecondary,
                        textAlign = TextAlign.Center,
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        hints.forEach { hint ->
                            DropHintPill(hint)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DropHintPill(label: String) {
    Text(
        text = label,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = AppleColors.Accent,
        modifier = Modifier
            .clip(CircleShape)
            .background(AppleColors.AccentSoft)
            .border(0.6.dp, AppleColors.Accent.copy(alpha = 0.28f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}
