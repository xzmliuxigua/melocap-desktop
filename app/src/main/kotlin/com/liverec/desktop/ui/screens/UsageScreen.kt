package com.liverec.desktop.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors

/**
 * 使用方法。
 *
 * 内容不是「功能清单」，是**用户会踩的事**。排序是有理由的：第一节是台面端特有的
 * 失败方式（托盘被关掉、窗口被彻底退出）—— 用户以为它在录，其实早就不在了，
 * 而事后没有任何地方能看出来。
 *
 * 第四节（FLV）用淡黄底单独挑出来，那是另一个方向的坑：**用户以为出问题了，其实没有**。
 */
@Composable
fun UsageScreen(onBack: () -> Unit) {
    val language = LocalAppLanguage.current
    val scrollState = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize()) {
        DesktopTopBar(
            title = tr("使用方法"),
            subtitle = tr("排查指南与录制须知"),
            onBack = onBack,
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(24.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 860.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = tr("它替你盯着几个直播间：谁开播就自动录下来，下播自动收尾，录完的文件都在「录播媒体库」。下面八节按「踩到的概率」排。"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppleColors.LabelSecondary,
                    )

                    usageSections(language).forEachIndexed { index, section ->
                        Text(
                            tr("{0}、{1}", index + 1, section.title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        val notice = index == NOTICE_SECTION_INDEX
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .appleCardSurface(AppDimens.RadiusCard)
                                .let { mod ->
                                    if (notice) mod.border(0.9.dp, StatusColors.Queued.copy(alpha = 0.4f), AppDimens.RadiusCard) else mod
                                }
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            section.body.forEach { paragraph ->
                                Text(paragraph, style = MaterialTheme.typography.bodyMedium, lineHeight = 22.sp)
                            }
                        }
                    }

                    Text(
                        tr("作者：西瓜录制 Desktop"),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppleColors.LabelTertiary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
                    )
                }
            }
            AppVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/** 一节。`body` 的每个元素是一个段落。 */
data class UsageSection(val title: String, val body: List<String>)

private const val NOTICE_SECTION_INDEX = 3

/**
 * 八节。文案全部写在这里，并通过 [I18nCatalog] 映射到 9 种界面语言。
 *
 * 几句话是刻意这么写的：
 * - 第一节必须明说「不会有任何提示」。这是用户唯一无法自救的失败方式
 * - 第四节必须点到 FLV 与播放器
 * - 第六节**不许**写「选原画就是原画」。给哪一档由房间自己公布的档位决定
 */
fun usageSections(): List<UsageSection> = usageSections(AppLanguage.ZH_CN)

fun usageSections(language: AppLanguage): List<UsageSection> = RAW_USAGE_SECTIONS.map { section ->
    UsageSection(
        title = I18nCatalog.tr(language, section.title),
        body = section.body.map { I18nCatalog.tr(language, it) },
    )
}

private val RAW_USAGE_SECTIONS: List<UsageSection> = listOf(
    UsageSection(
        title = "后台守护（最重要）",
        body = listOf(
            "主窗口关闭时默认最小化到 Windows 系统托盘，监控仍在后台跑。" +
                "但在托盘图标上右键选「退出」就是真的退出了 —— 正在录的那一场当场就断了。",
            "电脑睡眠会让网络中断。「设置 → 录制期间阻止系统睡眠」默认是开的，" +
                "有活跃录制时会告诉 Windows 不要睡。但手动点开始菜单里的「睡眠」仍然会睡 —— 那个拦不住。",
            "断掉的时候不会有任何提示：托盘图标还在、列表里也不报错。" +
                "你只会在事后发现某一场的文件少了半段。所以录完一场，隔天去媒体库扫一眼是值得的。",
        ),
    ),
    UsageSection(
        title = "它平时在干什么",
        body = listOf(
            "每隔几分钟问一次平台：这几个房间开播了吗。",
            "开到播就自动开始录，下播自动停止、收尾。中间不需要你守着，" +
                "也不用把窗口一直摆在前台。",
            "问的间隔在「设置 → 开播检测轮询间隔」里改，默认 30 秒。" +
                "问得越勤发现得越快，也越容易触发平台风控 —— 想第一时间录到就调短一点。",
        ),
    ),
    UsageSection(
        title = "文件在哪 · 怎么导出",
        body = listOf(
            "录下来的文件都存在「设置 → 录制文件存储根目录」指定的位置，" +
                "默认在用户目录下。",
            "每一场按 30 分钟切一个文件（可以在「设置 → 切割时长」改）。" +
                "切开是为了万一段了，前面录好的部分还在，不至于整场全废。",
            "导出：到「录播媒体库」按平台和房间找到那一场，右键或直接点播放。",
            "媒体库只列出录到过东西的场次。0 字节的场次不会出现在那里 —— " +
                "也就是说，媒体库里没有它，不等于 App 没试过录。",
        ),
    ),
    UsageSection(
        title = "导出到播放器，点开是黑的？",
        body = listOf(
            "录下来的是 FLV —— 直播的原始格式。它完整、占了全部码率，" +
                "但很多播放器不认它，点开就是黑屏，或者只有声音没有画面。",
            "这不是文件坏了。到「转码队列」或媒体库里点一下「转 MP4」，转完就能正常播放。" +
                "也可以在「设置 → 录完自动转封装 MP4」里开启自动转。",
            "转 MP4 会多占一份空间，转完可以把 FLV 源文件删掉。" +
                "「设置 → 转封装完成后删除原始 FLV」里有这个开关，默认不删。",
        ),
    ),
    UsageSection(
        title = "开播了没录上，先看这四处",
        body = listOf(
            "① 监控页上面那个总开关，是开着的吗？",
            "② 这个房间自己的开关是开着的吗？关掉的房间只监控、不录。",
            "③ 同时录制路数是否用满了？（见「设置 → 同时录制路数」）",
            "④ 上面三条都排除了，到「设置 → 系统运行日志」复制日志发给我。" +
                "日志里会写清楚每一次查询的结果和每一次失败的原因。",
        ),
    ),
    UsageSection(
        title = "画质怎么选",
        body = listOf(
            "默认的「自动」：让平台给它能给的最高档。绝大多数情况选这个就够了。",
            "也可以指定档位（原画 / 超清 / 高清 / 流畅）。但具体给不给得到，" +
                "由房间自己公布的那几档决定，不是 App 说了算 —— " +
                "有的房间压根没有「原画」这一档，你指定了，它会给你一个有的一档。",
            "所以指定档位之后，到主播设置里点一次「测一下」，看实际拿到的是哪一档。" +
                "正在录的那一路实际拿到什么，也会写在「录制大盘」上。",
        ),
    ),
    UsageSection(
        title = "即时回放（只抓高能，不占整场硬盘）",
        body = listOf(
            "给某个主播切到「即时回放」模式后，软件像行车记录仪一样只在后台循环暂存最近几分钟画面，" +
                "不把几小时直播全写满硬盘。默认用磁盘临时目录（录制目录同级的 LiveRecReplayBuffer）循环缓存，几乎不占内存，退出即自动清空；" +
                "若内存充裕、想挂机全程不写硬盘，可在设置中切到「纯内存（零写盘）」模式，同样按「回溯缓存时长」保留画面并内置自动防爆内存保护；" +
                "两种模式都只在你点保存或触发自动抓拍时，才会把那一段正式归档到「录播媒体库」。",
            "抓拍有三种用法：① 事后拍大腿按全局快捷键或卡片按钮「即时回溯」，立刻存下刚刚过去的几分钟" +
                "（短时间连按会自动按设定的接续重叠时长接着存，默认 5 秒、可自定义 0～30 秒，不存重样）；② 预判马上要出事用「前瞻抓拍」，自动留住当前回溯缓存里的前置铺垫并继续往后录完整反应（不受自动抓拍开关影响）；" +
                "③ 人不在电脑前可以开「弹幕刷屏自动抓拍」，会自动过滤单人刷屏和抽奖口令，结合画面波动往前多留几秒起手，" +
                "高潮没停就自动顺延，等弹幕安静收尾后还会在进度条标出 1～3 个橙黄色高能峰值书签。",
            "大多数直播间全保持默认就够用；不同房间的弹幕速度差异很大，冷清房间和热门大主播建议在各自「配置主播设置」里单独开关自动抓拍或微调 3 项灵敏度参数；" +
                "防误触、防切头补偿上限、顺延封顶与防重复连存间隔等精细项收在「设置 → 录制与并发 → 即时回放高级微调」里，所有时间项点开下拉都支持精确输入秒或分钟。",
            "怕精彩回放越攒越多，可以到「设置 → 存储与硬件 → 即时回放空间清理」打开独立配额（空间上限或保留天数）。" +
                "开启「空间满时优先留精彩片段」后，空间紧张时会先删热度低的自动回放、尽量把手动保存的片子留到最后（超出保留天数或空间仍不足时仍会清理）；" +
                "真正永久免删的是打过手动书签（或重命名过自动书签）、已拉进剪辑草稿，以及主播标了「永久保留」的片子。",
        ),
    ),
    UsageSection(
        title = "版权说明",
        body = listOf(
            "这个 App 只是把公开的直播流存到本地，供你个人备份和回看。",
            "请遵守各平台的服务条款和当地法律，不要拿它做传播、二次分发或者任何商业用途。",
        ),
    ),
)
