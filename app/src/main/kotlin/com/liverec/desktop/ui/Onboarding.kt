package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.WatermelonLogo
import com.liverec.desktop.ui.components.WindowCaptionButtons
import com.liverec.desktop.ui.components.WindowDragHandleArea
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopCanvasAtmosphere
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors

/**
 * 首次启动向导。
 *
 * ## 为什么是「一道门」而不是一个页面
 *
 * 主窗口的导航是 `when (selectedNav)`，没有返回栈。给向导单开一条路由要先把导航
 * 换成 NavHost，代价远大于收益。所以向导做成主窗口之上的一道门：没确认过就整屏
 * 渲染向导，确认过就渲染原来的东西。副作用是没有「关掉向导」的入口 —— 而这正是想要的。
 *
 * ## 为什么用 LazyColumn 而不是 Column + verticalScroll
 *
 * 按钮必须一直可见：它是这一屏**唯一的出口**。而小窗口下正文必然溢出。
 * 尝试过 `Column + weight(1f)` 和 `BoxWithConstraints + heightIn`，两者在 Compose Desktop 的
 * 这个嵌套层级下都拿不到有界高度，滚动区会吃满整屏把按钮挤出去（实测）。
 * LazyColumn 的约束来自父容器本身，不依赖 weight 或二次测量，因此稳定。
 */

/**
 * 免责声明正文。向导和设置页「关于」卡片共用。
 *
 * **绝不能出现第二份拷贝** —— 两处文案一旦分叉，用户看到的就取决于他从哪个入口进来。
 */
internal const val DISCLAIMER_TEXT =
    "本 App 通过解析各直播平台公开的网页接口来获取流地址，仅供个人学习研究使用。" +
        "录制的内容请遵守平台规定与著作权法，不要传播或用于商业用途。"

/**
 * 该不该弹向导。
 *
 * 判据只有一条：有没有确认时刻。[seenAtMillis] 非正数一律当成「没有记录」。
 *
 * 为什么不写 `== 0L`：这个值是从 `monitor.json` 读回来的，而那个文件用户能手改、
 * 老版本可能写坏、将来还可能被别的工具改写。`-1` 和 `0` 在「有没有确认过」这个问题上
 * 是同一个答案，但在 `== 0L` 下会走向两个相反的结论 —— 一个坏掉的文件就能让用户
 * 永远看不到免责声明，而且没有任何提示。
 */
internal fun shouldShowOnboarding(seenAtMillis: Long): Boolean = seenAtMillis <= 0L

@Composable
internal fun OnboardingScreen(onDone: () -> Unit) {
    val chromeActions = LocalWindowChromeActions.current
    val strings = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppleColors.WindowBackground)
            .desktopCanvasAtmosphere(),
    ) {
        if (chromeActions != null) {
            val endPadding = if (chromeActions.isMaximized) 6.dp else 14.dp
            WindowDragHandleArea(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                onDoubleClick = chromeActions.onToggleMaximize,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = endPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(Modifier.weight(1f))
                    WindowCaptionButtons()
                }
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    WatermelonLogo(size = 44.dp, drawBackground = true)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(strings.onboardingTitle, style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = strings.onboardingSubtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                }
            }

            item {
                OnboardingCard(strings.onboardingCard1Title, notice = false, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Text(strings.onboardingCard1Body, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = strings.onboardingCard1Note,
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }

            item {
                OnboardingCard(strings.onboardingCard2Title, notice = true, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Text(
                        text = strings.onboardingCard2Body,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = strings.onboardingCard2Warn,
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.DangerText,
                    )
                }
            }

            item {
                OnboardingCard(strings.onboardingCard3Title, notice = false, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Text(
                        text = strings.onboardingCard3Body,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = strings.onboardingCard3Note,
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }

            item {
                Text(
                    text = strings.onboardingFooterHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelTertiary,
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                )
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                color = AppleColors.HairlineBorder.copy(alpha = 0.8f),
                thickness = 0.7.dp,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                DesktopPrimaryButton(
                    onClick = onDone,
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().height(42.dp),
                ) {
                    Text(strings.onboardingCta, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun OnboardingCard(
    title: String,
    notice: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .appleCardSurface(
                shape = AppDimens.RadiusCard,
                accentColor = if (notice) AppleColors.SystemRed else null,
            )
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .clip(CircleShape)
                    .background(if (notice) AppleColors.SystemRed else AppleColors.Accent),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (notice) AppleColors.DangerText else AppleColors.LabelPrimary,
            )
        }
        content()
    }
}
