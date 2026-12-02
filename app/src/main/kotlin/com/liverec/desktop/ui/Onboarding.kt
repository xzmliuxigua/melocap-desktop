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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.WindowCaptionButtons
import com.liverec.desktop.ui.components.WindowDragHandleArea
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.desktopCanvasAtmosphere
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors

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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppleColors.WindowBackground)
            .desktopCanvasAtmosphere(),
    ) {
        if (chromeActions != null) {
            WindowDragHandleArea(
                modifier = Modifier.fillMaxWidth().height(48.dp),
                onDoubleClick = chromeActions.onToggleMaximize,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 14.dp),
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
            contentPadding = PaddingValues(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("欢迎使用西瓜录制", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = "开始之前有三件事要说清楚，大概花一分钟。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }

            item {
                OnboardingCard("一、免责声明", notice = false, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Text(DISCLAIMER_TEXT, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "它不会绕过任何登录校验，也不会解密受保护的流。能录到的，都是任何人打开网页都能看到的。",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }

            item {
                OnboardingCard("二、关闭窗口 ≠ 退出程序", notice = true, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Text(
                        text = "点窗口右上角的 × 只是最小化到 Windows 系统托盘，监控仍在后台跑。" +
                            "要重新打开，双击托盘图标即可。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "但在托盘图标上右键选「退出程序」就是真的退出了 —— 正在录的那一场当场就断。" +
                            "这个区别不会有任何确认框提醒你，所以单独说一遍。",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusColors.Recording,
                    )
                }
            }

            item {
                OnboardingCard("三、别让电脑睡着", notice = false, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Text(
                        text = "电脑进入睡眠会切断网络，录制随之中断。醒来后它不会自动补录，" +
                            "你只会在事后发现某一场的文件少了半段。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "「设置 → 录制期间阻止系统睡眠」默认是开的，录制时不会睡。" +
                            "但手动合盖 / 开始菜单里点睡眠仍然会睡 —— 那个开关拦不住。长时间挂机建议插着电。",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }

            item {
                Text(
                    text = "其余细节（文件在哪、FLV 为什么点开是黑的、开播了没录上先查什么）都在「设置 → 使用方法」里。",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelTertiary,
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                )
            }

            item {
                HorizontalDivider(
                    color = AppleColors.HairlineBorder,
                    thickness = 0.8.dp,
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                )
            }

            item {
                DesktopPrimaryButton(
                    onClick = onDone,
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().height(42.dp),
                ) {
                    Text("我知道了，开始使用", fontWeight = FontWeight.Bold)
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
            .appleCardSurface(AppDimens.RadiusCard)
            .let { mod ->
                if (notice) mod.border(0.9.dp, StatusColors.Recording.copy(alpha = 0.35f), AppDimens.RadiusCard) else mod
            }
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (notice) StatusColors.Recording else AppleColors.LabelPrimary,
        )
        content()
    }
}
