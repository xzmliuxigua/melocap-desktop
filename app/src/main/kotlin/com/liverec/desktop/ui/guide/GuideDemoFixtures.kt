package com.liverec.desktop.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.danmaku.GiftMarkers
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.PlaybackBookmark
import com.liverec.desktop.player.formatPlayerClock
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.ui.components.PulsingDot
import com.liverec.desktop.ui.editing.MaterialItem
import com.liverec.desktop.ui.editing.MaterialTab
import com.liverec.desktop.ui.editing.materialIdOf
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 纯内存示例播放器会话：
 * - 零 FFmpeg、零磁盘文件、零播放历史/设置副作用；
 * - 内置两段弹幕密度波峰、SC、高额礼物/大航海高光、手动+自动高能书签及带气口/水词的双语字幕。
 */
data class GuideDemoPlayerSession(
    val title: String,
    val subtitle: String,
    val durationMillis: Long,
    val initialPositionMillis: Long,
    val platform: PlatformId,
    val media: MediaInfo,
    val danmaku: List<DanmakuItem>,
    val bookmarks: List<PlaybackBookmark>,
    val subtitles: List<SubtitleCue>,
)

/**
 * 纯内存示例剪辑工作台会话：
 * - 不写入 `LiveRecEditing/projects/`，不进入 `EditingScreen` 列表或 `RecordingCleaner` 扫描；
 * - 首帧立即可用，直接展示 3 段视频切片、弹幕密度波峰、礼物标记带和可实操的「剪口播」面板。
 */
data class GuideDemoEditorSession(
    val projectId: String,
    val project: ClipProject,
    val materials: List<MaterialItem>,
    val danmaku: List<DanmakuItem>,
    val giftMarkers: List<GiftHighlightMarker>,
    val subtitles: List<SubtitleCue>,
    val platform: PlatformId,
)

object GuideDemoFixtures {
    const val DEMO_DURATION_MS = 180_000L
    const val DEMO_INITIAL_POSITION_MS = 42_000L
    const val DEMO_EDITOR_PROJECT_ID = "__guide_demo_project__"
    private const val DEMO_SOURCE_REF = "demo_streamer/20261231_demo"

    @Volatile
    private var cachedBackdrop: ImageBitmap? = null

    fun createDemoPlayerSession(language: AppLanguage = AppLanguage.ZH_CN): GuideDemoPlayerSession {
        val danmaku = buildDemoDanmaku(language)
        val subtitles = buildDemoSubtitles()
        val bookmarks = buildDemoBookmarks(language)
        return GuideDemoPlayerSession(
            title = I18nCatalog.tr(language, "示例直播回放 · 内置引导演示"),
            subtitle = I18nCatalog.tr(language, "西瓜演播室 · 示例数据（不占硬盘）"),
            durationMillis = DEMO_DURATION_MS,
            initialPositionMillis = DEMO_INITIAL_POSITION_MS,
            platform = PlatformId.BILIBILI,
            media = MediaInfo(
                width = 1920,
                height = 1080,
                fps = 30.0,
                durationMillis = DEMO_DURATION_MS,
                hasVideo = true,
                hasAudio = true,
                videoCodec = "h264 (demo)",
                audioCodec = "aac (demo)",
                videoBitrate = 4_800_000,
                audioSampleRate = 48_000,
                audioChannels = 2,
                audioBitrate = 128_000,
                frameCount = 5_400L,
                fileSizeBytes = 0L,
                videoDurationMillis = DEMO_DURATION_MS,
                audioDurationMillis = DEMO_DURATION_MS,
                pixelFormat = "yuv420p",
                videoStreamIndex = 0,
                audioStreamIndex = 1,
            ),
            danmaku = danmaku,
            bookmarks = bookmarks,
            subtitles = subtitles,
        )
    }

    fun createDemoPlaybackRequest(language: AppLanguage = AppLanguage.ZH_CN): PlaybackRequest {
        val session = createDemoPlayerSession(language)
        return PlaybackRequest(
            files = emptyList(),
            sessionDir = null,
            title = session.title,
            subtitle = session.subtitle,
            startAtMillis = session.initialPositionMillis,
            allowSubtitleTools = true,
            demoSession = session,
        )
    }

    fun createDemoEditorSession(language: AppLanguage = AppLanguage.ZH_CN): GuideDemoEditorSession {
        val danmaku = buildDemoDanmaku(language)
        val subtitles = buildDemoSubtitles()
        val source1 = ClipSource.session(DEMO_SOURCE_REF)
        val source2 = ClipSource.session("demo_streamer/20261231_demo_bonus")
        val segments = listOf(
            ClipSegment.Video(
                id = "demo_seg_1",
                source = source1,
                range = ClipRange(0L, 55_000L),
            ),
            ClipSegment.Video(
                id = "demo_seg_2",
                source = source1,
                range = ClipRange(55_000L, 115_000L),
            ),
            ClipSegment.Video(
                id = "demo_seg_3",
                source = source2,
                range = ClipRange(0L, 65_000L),
            ),
        )
        val project = ClipProject(
            name = I18nCatalog.tr(language, "示例剪辑草稿 · 工作台演示"),
            segments = segments,
            createdAtMillis = 1_767_110_400_000L,
            updatedAtMillis = 1_767_110_400_000L,
        )
        val materials = listOf(
            MaterialItem(
                id = materialIdOf(source1),
                tab = MaterialTab.RECORDING,
                source = source1,
                title = I18nCatalog.tr(language, "示例录制 · 主舞台回放"),
                subtitle = "01:55 · 1080p",
                file = File("demo_live_replay.flv"),
                coverFile = null,
            ),
            MaterialItem(
                id = materialIdOf(source2),
                tab = MaterialTab.RECORDING,
                source = source2,
                title = I18nCatalog.tr(language, "示例录制 · 高能返场片段"),
                subtitle = "01:05 · 1080p",
                file = File("demo_live_bonus.flv"),
                coverFile = null,
            ),
        )
        val giftMarkers = GiftMarkers.extractMarkers(
            items = danmaku,
            durationMillis = DEMO_DURATION_MS,
            sessionPlatform = PlatformId.BILIBILI,
        )
        return GuideDemoEditorSession(
            projectId = DEMO_EDITOR_PROJECT_ID,
            project = project,
            materials = materials,
            danmaku = danmaku,
            giftMarkers = giftMarkers,
            subtitles = subtitles,
            platform = PlatformId.BILIBILI,
        )
    }

    /** 生成并缓存 960×540 纯几何渐变演播室底图（零 FFmpeg、零字体依赖）。 */
    fun demoBackdropBitmap(): ImageBitmap {
        cachedBackdrop?.let { return it }
        synchronized(this) {
            cachedBackdrop?.let { return it }
            val w = 960
            val h = 540
            val bmp = ImageBitmap(w, h)
            val canvas = Canvas(bmp)
            val drawScope = CanvasDrawScope()
            drawScope.draw(
                density = Density(1f),
                layoutDirection = LayoutDirection.Ltr,
                canvas = canvas,
                size = Size(w.toFloat(), h.toFloat()),
            ) {
                // 深色午夜演播室底色渐变
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF0E1424), Color(0xFF161D33), Color(0xFF0B101B)),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                )
                // 左上冷蓝聚光光晕
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x4D3B82F6), Color(0x001E293B)),
                        center = Offset(size.width * 0.24f, size.height * 0.20f),
                        radius = size.width * 0.44f,
                    ),
                )
                // 右下西瓜珊瑚暖色光晕
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x40FB7185), Color(0x000F172A)),
                        center = Offset(size.width * 0.78f, size.height * 0.76f),
                        radius = size.width * 0.42f,
                    ),
                )
                // 细腻演播室网格线
                val gridColor = Color.White.copy(alpha = 0.045f)
                var x = 80f
                while (x < size.width) {
                    drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                    x += 80f
                }
                var y = 60f
                while (y < size.height) {
                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    y += 60f
                }
                // 柔和波形剪影装饰
                val wavePath = Path().apply {
                    moveTo(0f, size.height * 0.68f)
                    var px = 0f
                    while (px <= size.width) {
                        val norm = px / size.width
                        val wy = size.height * 0.66f +
                            sin(norm * 2.0 * PI * 2.2).toFloat() * 24f +
                            sin(norm * 2.0 * PI * 5.0 + 0.8).toFloat() * 10f
                        lineTo(px, wy)
                        px += 12f
                    }
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(
                    path = wavePath,
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0x2838BDF8), Color(0x050B101B)),
                        startY = size.height * 0.56f,
                        endY = size.height,
                    ),
                )
                // 第二层暖色装饰波形线
                val linePath = Path().apply {
                    var px = 0f
                    while (px <= size.width) {
                        val norm = px / size.width
                        val wy = size.height * 0.62f +
                            sin(norm * 2.0 * PI * 1.6 + 1.2).toFloat() * 18f +
                            sin(norm * 2.0 * PI * 4.0).toFloat() * 7f
                        if (px == 0f) moveTo(px, wy) else lineTo(px, wy)
                        px += 12f
                    }
                }
                drawPath(
                    path = linePath,
                    color = Color(0x55FB7185),
                    style = Stroke(width = 2.2f),
                )
                // 中心柔和取景框装饰
                val frameW = 460f
                val frameH = 220f
                val frameLeft = (size.width - frameW) / 2f
                val frameTop = (size.height - frameH) / 2f - 12f
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.06f),
                    topLeft = Offset(frameLeft, frameTop),
                    size = Size(frameW, frameH),
                    cornerRadius = CornerRadius(24f, 24f),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.14f),
                    topLeft = Offset(frameLeft, frameTop),
                    size = Size(frameW, frameH),
                    cornerRadius = CornerRadius(24f, 24f),
                    style = Stroke(width = 1.4f),
                )
                // 中心播放视觉圆环
                val center = Offset(size.width / 2f, size.height / 2f - 12f)
                drawCircle(
                    color = Color(0x2EFFFFFF),
                    radius = 44f,
                    center = center,
                )
                drawCircle(
                    color = Color(0x59FFFFFF),
                    radius = 44f,
                    center = center,
                    style = Stroke(width = 1.5f),
                )
                val tri = Path().apply {
                    moveTo(center.x - 10f, center.y - 16f)
                    lineTo(center.x + 18f, center.y)
                    lineTo(center.x - 10f, center.y + 16f)
                    close()
                }
                drawPath(tri, color = Color(0xBFFFFFFF))
            }
            cachedBackdrop = bmp
            return bmp
        }
    }

    private fun buildDemoBookmarks(language: AppLanguage): List<PlaybackBookmark> = listOf(
        PlaybackBookmark(
            id = "demo_bm_1",
            positionMs = 22_000L,
            label = I18nCatalog.tr(language, "开场互动"),
            createdAt = 1_767_110_022_000L,
            source = MarkerSource.PLAYBACK,
        ),
        PlaybackBookmark(
            id = "demo_bm_2",
            positionMs = 44_000L,
            label = I18nCatalog.tr(language, "高能爆发峰值"),
            createdAt = 1_767_110_044_000L,
            source = MarkerSource.AUTO_PEAK,
        ),
        PlaybackBookmark(
            id = "demo_bm_3",
            positionMs = 122_000L,
            label = I18nCatalog.tr(language, "老板送礼名场面"),
            createdAt = 1_767_110_122_000L,
            source = MarkerSource.LIVE,
        ),
    )

    private fun buildDemoDanmaku(language: AppLanguage): List<DanmakuItem> {
        val items = mutableListOf<DanmakuItem>()
        val users = listOf(
            I18nCatalog.tr(language, "小瓜"),
            I18nCatalog.tr(language, "星河"),
            I18nCatalog.tr(language, "橘子汽水"),
            I18nCatalog.tr(language, "夜行猫"),
            I18nCatalog.tr(language, "阿茶"),
            I18nCatalog.tr(language, "远山"),
            I18nCatalog.tr(language, "云朵"),
            I18nCatalog.tr(language, "听风"),
        )
        val medalName = I18nCatalog.tr(language, "西瓜粉")
        val calmTexts = listOf(
            I18nCatalog.tr(language, "晚上好呀"),
            I18nCatalog.tr(language, "声音挺清楚的"),
            I18nCatalog.tr(language, "前排围观"),
            I18nCatalog.tr(language, "今天播什么呀"),
            I18nCatalog.tr(language, "这画质很舒服"),
            I18nCatalog.tr(language, "来了来了"),
            I18nCatalog.tr(language, "打卡"),
            I18nCatalog.tr(language, "弹幕测试正常"),
        )
        val peakTexts = listOf(
            I18nCatalog.tr(language, "太帅了吧！"),
            I18nCatalog.tr(language, "高能预警！！！"),
            I18nCatalog.tr(language, "这波操作绝了"),
            "666666",
            I18nCatalog.tr(language, "哈哈哈笑死"),
            I18nCatalog.tr(language, "名场面预定"),
            I18nCatalog.tr(language, "切片安排上"),
            I18nCatalog.tr(language, "全场沸腾"),
        )

        // 背景常规弹幕（均匀分布，维持基础水位）
        var t = 4_000L
        var i = 0
        while (t < DEMO_DURATION_MS - 3_000L) {
            items += DanmakuItem(
                atMillis = t,
                text = calmTexts[i % calmTexts.size],
                user = users[i % users.size],
                uid = 10_000L + i,
                kind = DanmakuKind.CHAT,
                medalName = medalName,
                medalLevel = 8 + (i % 9),
            )
            t += 7_500L
            i++
        }

        // 高能波峰 1（36s ~ 50s）：进入播放器 42s 时立即可见热闹弹幕 + 波峰
        for (idx in 0 until 20) {
            val at = 36_000L + idx * 700L
            items += DanmakuItem(
                atMillis = at,
                text = peakTexts[idx % peakTexts.size],
                user = users[(idx + 2) % users.size],
                uid = 20_000L + idx,
                kind = DanmakuKind.CHAT,
                medalName = medalName,
                medalLevel = 12 + (idx % 6),
            )
        }

        // 高能波峰 2（114s ~ 128s）：第二处高能波峰
        for (idx in 0 until 18) {
            val at = 114_000L + idx * 780L
            items += DanmakuItem(
                atMillis = at,
                text = peakTexts[(idx + 3) % peakTexts.size],
                user = users[(idx + 5) % users.size],
                uid = 30_000L + idx,
                kind = DanmakuKind.CHAT,
                medalName = medalName,
                medalLevel = 15 + (idx % 5),
            )
        }

        // 醒目留言 SC 1（38s 起停留 30s，打开播放器即在画布右侧显示）
        items += DanmakuItem(
            atMillis = 38_000L,
            text = I18nCatalog.tr(language, "这一段高能太精彩了，顺便试试拖动 SC 卡片贴边吧！"),
            user = users[1],
            uid = 88_001L,
            kind = DanmakuKind.SUPER_CHAT,
            medalName = medalName,
            medalLevel = 18,
            price = 50,
            holdMillis = 30_000L,
        )

        // 礼物 1（41s，触发第 1 个礼物高光标记）
        items += DanmakuItem(
            atMillis = 41_000L,
            text = I18nCatalog.tr(language, "赠送了 荧光棒礼盒 ×1"),
            user = users[2],
            uid = 88_002L,
            kind = DanmakuKind.GIFT,
            price = 52,
            gift = GiftMeta(
                sourcePlatform = "bilibili",
                giftId = 101,
                giftName = I18nCatalog.tr(language, "荧光棒礼盒"),
                count = 1,
                coinType = "gold",
                totalCoin = 52_000,
            ),
        )

        // 醒目留言 SC 2（118s 起停留 30s）
        items += DanmakuItem(
            atMillis = 118_000L,
            text = I18nCatalog.tr(language, "老板大气，这段可以直接用礼物高光一键切出来！"),
            user = users[5],
            uid = 88_003L,
            kind = DanmakuKind.SUPER_CHAT,
            medalName = medalName,
            medalLevel = 22,
            price = 100,
            holdMillis = 30_000L,
        )

        // 大航海与大额礼物 2（120s、123s，触发第 2 个礼物高光标记）
        items += DanmakuItem(
            atMillis = 120_000L,
            text = I18nCatalog.tr(language, "开通了 舰长"),
            user = users[5],
            uid = 88_003L,
            kind = DanmakuKind.MEMBER,
            price = 198,
            gift = GiftMeta(
                sourcePlatform = "bilibili",
                giftId = 10001,
                giftName = I18nCatalog.tr(language, "舰长"),
                count = 1,
                coinType = "gold",
                totalCoin = 198_000,
                guardLevel = 3,
            ),
        )
        items += DanmakuItem(
            atMillis = 123_000L,
            text = I18nCatalog.tr(language, "赠送了 星空火箭 ×1"),
            user = users[7],
            uid = 88_004L,
            kind = DanmakuKind.GIFT,
            price = 120,
            gift = GiftMeta(
                sourcePlatform = "bilibili",
                giftId = 102,
                giftName = I18nCatalog.tr(language, "星空火箭"),
                count = 1,
                coinType = "gold",
                totalCoin = 120_000,
            ),
        )

        return items.sortedBy { it.atMillis }
    }

    /**
     * 含自然停顿气口（1.4s、1.8s、1.3s）、内置口癖水词（「嗯」「那个」「就是」）及相邻重复句的双语字幕，
     * 确保「剪口播」面板默认呈现真实非零的「去气口」与「去水词」计数。
     */
    private fun buildDemoSubtitles(): List<SubtitleCue> = listOf(
        SubtitleCue(2_000L, 6_500L, "大家好，欢迎来到西瓜录制示例演播室", "Welcome to the MeloCap interactive demo studio"),
        // 停顿 1.4s -> [...1.4s]
        SubtitleCue(7_900L, 9_000L, "嗯", "Uh"),
        SubtitleCue(9_200L, 14_500L, "今天我们快速逛一遍播放器和剪辑工作台", "Today we will tour the player and clip editor"),
        // 重复相邻句
        SubtitleCue(14_800L, 18_500L, "先把高能片段标出来", "Let's mark the highlight moments first"),
        SubtitleCue(19_000L, 22_500L, "先把高能片段标出来", "Let's mark the highlight moments first"),
        // 停顿 1.8s -> [...1.8s]
        SubtitleCue(24_300L, 25_600L, "那个", "Well"),
        SubtitleCue(26_000L, 33_000L, "你可以直接拖进度条，或者点击波形峰顶跳转", "Drag the seekbar or click waveform peaks to jump"),
        // 停顿 1.3s -> [...1.3s]
        SubtitleCue(34_300L, 39_500L, "注意看右边，马上要进入第一波弹幕高潮了", "Watch the right side—the first danmaku spike is coming"),
        // 42s 初始打开位置立即可见双语字幕
        SubtitleCue(40_000L, 46_000L, "就是这里，SC 和礼物高光会同步出现在时间轴上", "Right here: SuperChats and gift highlights sync on the timeline"),
        SubtitleCue(48_000L, 54_000L, "就是", "Like"),
        SubtitleCue(56_000L, 64_000L, "按 B 键随时打书签，按 A 键可以设置 A-B 循环", "Press B to bookmark anytime, or A to set an A-B loop"),
        SubtitleCue(116_000L, 125_000L, "这里是第二处礼物高光，点一下就能直接切出来", "Second gift highlight here—one click sends it to the clipper"),
        SubtitleCue(130_000L, 138_000L, "录好自己的视频后，所有操作都会一模一样", "Everything works identically on your own recordings"),
    )
}

/**
 * 示例演播室轻量前景 HUD（仅在 demo 模式下叠加，高频进度仅在叶子组件读取）。
 * 统一收拢在左上单枚紧凑胶囊内，避免遮挡中央播放键、底部字幕、右侧聊天流/SC 或工作台紧凑预览。
 */
@Composable
fun GuideDemoStageOverlay(
    positionMillisFlow: StateFlow<Long>,
    modifier: Modifier = Modifier,
) {
    val positionMs by positionMillisFlow.collectAsState()
    val pulseStep = remember(positionMs / 180L) { (positionMs / 180L).toInt() }
    val barHeights = remember(pulseStep) {
        List(5) { idx ->
            val wave = abs(sin((pulseStep * 0.42) + idx * 0.7))
            (4f + wave.toFloat() * 10f).dp
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 14.dp, top = 12.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xB3101522))
                .border(0.7.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            PulsingDot(
                color = EditorColors.Accent,
                size = 7.dp,
                pulsing = true,
            )
            Text(
                text = tr("示例演示画面 · 无需录制即可体验"),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.90f),
            )
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                modifier = Modifier.height(14.dp),
            ) {
                barHeights.forEach { bh ->
                    Box(
                        modifier = Modifier
                            .width(2.5.dp)
                            .height(bh)
                            .clip(CircleShape)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xCCFB7185), Color(0x8838BDF8)),
                                ),
                            ),
                    )
                }
            }
            Text(
                text = formatPlayerClock(positionMs),
                style = TabularNumberStyle,
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.76f),
            )
        }
    }
}
