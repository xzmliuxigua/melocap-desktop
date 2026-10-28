package com.liverec.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * 西瓜录制官方应用图标。
 *
 * 100% 逐点复刻手机端（E:\AI\record）自适应图标设计（ic_launcher_foreground.xml）：
 * - 深色背景：#1A1B22
 * - 逆时针 26° 动感切角（中心 54, 54 旋转 -26°）
 * - 瓜皮：深色强调绿 #20B438（半径 29）
 * - 皮白：纯净米白 #F2F2F5（半径 25.5）
 * - 瓜瓤：鲜亮录制红 #FF453A（半径 22.5）
 * - 瓜籽：三颗水滴籽 #1A1B22
 */
object WatermelonIcon {

    val DarkBackground = Color(0xFF1A1B22)
    val WatermelonGreen = Color(0xFF20B438)
    val WatermelonWhite = Color(0xFFF2F2F5)
    val WatermelonRed = Color(0xFFFF453A)
    val SeedDark = Color(0xFF1A1B22)

    fun drawIcon(drawScope: DrawScope, drawBackground: Boolean = true) {
        with(drawScope) {
            val s = min(size.width, size.height) / 108f

            if (drawBackground) {
                drawRoundRect(
                    color = DarkBackground,
                    cornerRadius = CornerRadius(size.minDimension * 0.22f),
                )
            }

            withTransform({
                scale(s, s, Offset.Zero)
                rotate(-26f, Offset(54f, 54f))
            }) {
                // 1. 瓜皮（半径 29）
                val rindPath = Path().apply {
                    moveTo(25f, 44f)
                    arcTo(Rect(25f, 15f, 83f, 73f), 0f, 180f, false)
                    close()
                }
                drawPath(rindPath, WatermelonGreen)

                // 2. 皮白（半径 25.5）
                val whitePath = Path().apply {
                    moveTo(28.5f, 44f)
                    arcTo(Rect(28.5f, 18.5f, 79.5f, 69.5f), 0f, 180f, false)
                    close()
                }
                drawPath(whitePath, WatermelonWhite)

                // 3. 瓜瓤（半径 22.5）
                val fleshPath = Path().apply {
                    moveTo(31.5f, 44f)
                    arcTo(Rect(31.5f, 21.5f, 76.5f, 66.5f), 0f, 180f, false)
                    close()
                }
                drawPath(fleshPath, WatermelonRed)

                // 4. 瓜籽（三颗水滴椭圆）
                drawOval(
                    color = SeedDark,
                    topLeft = Offset(44f - 2.2f, 54.3f - 3.3f),
                    size = Size(4.4f, 6.6f),
                )
                drawOval(
                    color = SeedDark,
                    topLeft = Offset(64f - 2.2f, 54.3f - 3.3f),
                    size = Size(4.4f, 6.6f),
                )
                drawOval(
                    color = SeedDark,
                    topLeft = Offset(54f - 2.2f, 60.3f - 3.3f),
                    size = Size(4.4f, 6.6f),
                )
            }
        }
    }

    fun asPainter(drawBackground: Boolean = true): Painter = object : Painter() {
        override val intrinsicSize: androidx.compose.ui.geometry.Size
            get() = androidx.compose.ui.geometry.Size(108f, 108f)

        override fun DrawScope.onDraw() {
            drawIcon(this, drawBackground)
        }
    }
}

@Composable
fun WatermelonLogo(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    drawBackground: Boolean = true,
) {
    Canvas(modifier = modifier.size(size)) {
        WatermelonIcon.drawIcon(this, drawBackground)
    }
}
