package com.liverec.desktop.ui
import com.liverec.desktop.data.localizedTitle

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.AvatarCache
import com.liverec.desktop.data.DanmakuChatEnterAnim
import com.liverec.desktop.data.DanmakuChatLayoutMode
import com.liverec.desktop.data.DanmakuChatStyle
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.multiview.MultiViewController
import com.liverec.desktop.multiview.MultiViewLiveDanmaku
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.PlaybackAbRepeat
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.components.DanmakuChatOverlay
import com.liverec.desktop.ui.components.DanmakuDensityStrip
import com.liverec.desktop.ui.components.LocalCardAmbientPhase
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.WatermelonLogo
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.components.desktopCanvasAtmosphere
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.appStringsFor
import com.liverec.desktop.ui.player.PlayerAdjustSidebar
import com.liverec.desktop.ui.player.PlayerSettingsTab
import com.liverec.desktop.ui.player.PlayerSeekBar
import com.liverec.desktop.ui.screens.MediaViewMode
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.screens.MultiViewScreen
import com.liverec.desktop.ui.screens.multiViewTestStatusesOverride
import com.liverec.desktop.ui.screens.multiViewTestStreamersOverride
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface as SkiaSurface
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities

/**
 * 仅在显式传入 `-Dmelocap.captureDocs=true` 时运行的文档截图离屏渲染工具。
 * 默认 `:app:test` 自动跳过，不会改动 `docs/assets/`。
 */
class DocsScreenshotCaptureTest {

    private fun isCaptureEnabled(): Boolean =
        System.getenv("MELOCAP_CAPTURE_DOCS")?.equals("true", ignoreCase = true) == true ||
            System.getProperty("melocap.captureDocs")?.equals("true", ignoreCase = true) == true

    @Test
    fun captureDocsScreenshots() {
        Assume.assumeTrue("Skip unless -Dmelocap.captureDocs=true", isCaptureEnabled())
        val outDir = File(System.getProperty("user.dir")).let { cwd ->
            val direct = File(cwd, "docs/assets")
            if (direct.parentFile?.isDirectory == true && File(cwd, "README.md").isFile) direct
            else File(cwd.parentFile, "docs/assets")
        }
        outDir.mkdirs()

        val tempAvatars = Files.createTempDirectory("melocap-doc-avatars").toFile()
        try {
            val now = System.currentTimeMillis()
            val streamers = listOf(
                Streamer(
                    id = "doc-bili",
                    platform = PlatformId.BILIBILI,
                    roomInput = "21452505",
                    roomId = "21452505",
                    displayName = "晚安星野",
                    liveMode = LiveTriggerMode.FULL_RECORD,
                    segmentMinutes = 30,
                    keepForever = true,
                ),
                Streamer(
                    id = "doc-douyin",
                    platform = PlatformId.DOUYIN,
                    roomInput = "88401293",
                    roomId = "88401293",
                    displayName = "林间小鹿鹿",
                    liveMode = LiveTriggerMode.INSTANT_REPLAY,
                    replayDurationSeconds = 300,
                ),
                Streamer(
                    id = "doc-huya",
                    platform = PlatformId.HUYA,
                    roomInput = "991234",
                    roomId = "991234",
                    displayName = "南风知意",
                    liveMode = LiveTriggerMode.WATCH_ONLY,
                ),
                Streamer(
                    id = "doc-kuaishou",
                    platform = PlatformId.KUAISHOU,
                    roomInput = "ks778899",
                    roomId = "ks778899",
                    displayName = "北巷听雨",
                    liveMode = LiveTriggerMode.FULL_RECORD,
                ),
            )

            // 使用高饱和度渐变插画头像预热临时 AvatarCache，确保 3D 发光卡片展现完整光晕融合质感
            AvatarCache.resetForTest(cacheDir = tempAvatars)
            seedStylizedAvatar(streamers[0].sessionKey, intArrayOf(0xFFFF6E9D.toInt(), 0xFF8B5CF6.toInt(), 0xFF2B1842.toInt()), glyph = "星")
            seedStylizedAvatar(streamers[1].sessionKey, intArrayOf(0xFF22D3EE.toInt(), 0xFF2563EB.toInt(), 0xFF0F172A.toInt()), glyph = "鹿")
            seedStylizedAvatar(streamers[2].sessionKey, intArrayOf(0xFFFFB020.toInt(), 0xFFF97316.toInt(), 0xFF3F1D0B.toInt()), glyph = "风")
            seedStylizedAvatar(streamers[3].sessionKey, intArrayOf(0xFF34D399.toInt(), 0xFF0D9488.toInt(), 0xFF0B2926.toInt()), glyph = "雨")
            runBlocking { AvatarCache.preloadFromDisk(streamers.map { it.sessionKey }) }

            val directory = mapOf(
                streamers[0].sessionKey to RoomDirectory.Entry(title = "深夜杂谈与高能排位 · 1080P 原画", anchorName = "晚安星野", fetchedAtMillis = now, fromNetwork = false),
                streamers[1].sessionKey to RoomDirectory.Entry(title = "治愈歌回电台 · 即时回放守护", anchorName = "林间小鹿鹿", fetchedAtMillis = now, fromNetwork = false),
                streamers[2].sessionKey to RoomDirectory.Entry(title = "春日游戏挑战 · 仅开播提醒", anchorName = "南风知意", fetchedAtMillis = now, fromNetwork = false),
                streamers[3].sessionKey to RoomDirectory.Entry(title = "暴雨窗边伴学 · 自动重连保护", anchorName = "北巷听雨", fetchedAtMillis = now, fromNetwork = false),
            )
            val statuses = mapOf(
                "doc-bili" to RoomStatus("doc-bili", MonitorPhase.RECORDING, lastCheckAtMillis = now - 5_000L),
                "doc-douyin" to RoomStatus("doc-douyin", MonitorPhase.REPLAY_BUFFERING, lastCheckAtMillis = now - 4_000L),
                "doc-huya" to RoomStatus("doc-huya", MonitorPhase.WATCH_ONLY, note = "直播中 · 仅检测提醒", lastCheckAtMillis = now - 8_000L),
                "doc-kuaishou" to RoomStatus("doc-kuaishou", MonitorPhase.BACKOFF, consecutiveFailures = 1, lastError = "网络波动，自动重试中", lastCheckAtMillis = now - 15_000L, nextCheckAtMillis = now + 22_000L),
            )
            val recSessions = listOf(
                RecordingSession(
                    key = streamers[0].sessionKey,
                    platform = PlatformId.BILIBILI,
                    roomInput = streamers[0].roomInput,
                    phase = Phase.RECORDING,
                    qualityLabel = "原画",
                    stats = RecorderStats(outputDurationMillis = 6_138_000L, kbps = 6840, bytesTotal = 4_820_000_000L),
                ),
            )
            val replaySessions = listOf(
                ReplaySession(
                    key = streamers[1].sessionKey,
                    platform = PlatformId.DOUYIN,
                    roomInput = streamers[1].roomInput,
                    roomId = streamers[1].roomId,
                    streamerId = streamers[1].id,
                    displayName = streamers[1].displayName,
                    automatic = true,
                    phase = ReplayPhase.BUFFERING,
                    targetWindowSeconds = 300,
                    bufferedMillis = 248_000L,
                    bufferBytes = 196_000_000L,
                    kbps = 5420,
                ),
            )

            renderMonitorPng(File(outDir, "monitor-dark.png"), dark = true, streamers, statuses, recSessions, replaySessions, directory)
            renderMonitorPng(File(outDir, "monitor-light.png"), dark = false, streamers, statuses, recSessions, replaySessions, directory)
            renderMultiViewPng(File(outDir, "multiview-dark.png"), dark = true, streamers, statuses, directory)
            renderMultiViewPng(File(outDir, "multiview-light.png"), dark = false, streamers, statuses, directory)
            renderPlayerChatSidebarPng(File(outDir, "player-chat-sidebar.png"))
        } finally {
            AvatarCache.resetForTest(cacheDir = null)
            tempAvatars.deleteRecursively()
        }
    }

    private fun seedStylizedAvatar(sessionKey: String, colors: IntArray, glyph: String) {
        val size = 256
        val bytes = SkiaSurface.makeRasterN32Premul(size, size).use { surface ->
            val canvas = surface.canvas
            val bgPaint = Paint().apply {
                shader = Shader.makeLinearGradient(0f, 0f, size.toFloat(), size.toFloat(), colors)
                isAntiAlias = true
            }
            canvas.drawRect(org.jetbrains.skia.Rect.makeWH(size.toFloat(), size.toFloat()), bgPaint)
            bgPaint.close()

            // 柔光氛围色斑，营造层次丰富的海报底图感
            val glow1 = Paint().apply {
                shader = Shader.makeRadialGradient(size * 0.28f, size * 0.26f, size * 0.58f, intArrayOf(0xAAFFFFFF.toInt(), 0x00FFFFFF))
                isAntiAlias = true
            }
            canvas.drawCircle(size * 0.28f, size * 0.26f, size * 0.58f, glow1)
            glow1.close()

            val glow2 = Paint().apply {
                shader = Shader.makeRadialGradient(size * 0.78f, size * 0.74f, size * 0.48f, intArrayOf(0x66FFFFFF, 0x00FFFFFF))
                isAntiAlias = true
            }
            canvas.drawCircle(size * 0.78f, size * 0.74f, size * 0.48f, glow2)
            glow2.close()

            // 细微几何星环装饰
            val ringPaint = Paint().apply {
                color = 0x38FFFFFF
                isAntiAlias = true
                mode = org.jetbrains.skia.PaintMode.STROKE
                strokeWidth = 2.5f
            }
            canvas.drawCircle(size * 0.50f, size * 0.46f, size * 0.30f, ringPaint)
            canvas.drawCircle(size * 0.50f, size * 0.46f, size * 0.38f, ringPaint)
            ringPaint.close()

            // 中心半透明毛玻璃圆章与清晰单字标识
            val badgeBg = Paint().apply { color = 0x420B1018; isAntiAlias = true }
            canvas.drawCircle(size * 0.50f, size * 0.46f, size * 0.21f, badgeBg)
            badgeBg.close()
            val badgeStroke = Paint().apply {
                color = 0x88FFFFFF.toInt()
                isAntiAlias = true
                mode = org.jetbrains.skia.PaintMode.STROKE
                strokeWidth = 2.5f
            }
            canvas.drawCircle(size * 0.50f, size * 0.46f, size * 0.21f, badgeStroke)
            badgeStroke.close()

            val typeface = org.jetbrains.skia.FontMgr.default.matchFamilyStyle("Microsoft YaHei", org.jetbrains.skia.FontStyle.BOLD)
                ?: org.jetbrains.skia.Typeface.makeEmpty()
            val font = org.jetbrains.skia.Font(typeface, 46f)
            val txt = Paint().apply { color = 0xF5FFFFFF.toInt(); isAntiAlias = true }
            val line = org.jetbrains.skia.TextLine.make(glyph, font)
            canvas.drawTextLine(line, size * 0.50f - line.width / 2f, size * 0.46f + 16f, txt)
            line.close()
            txt.close()
            font.close()
            typeface.close()

            surface.makeImageSnapshot().use { img ->
                checkNotNull(img.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            }
        }
        val file = AvatarCache.cacheFileForTest(sessionKey)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    private fun makeCommenterAvatarBitmap(colors: IntArray, eyeAccent: Int): ImageBitmap {
        val size = 96
        return SkiaSurface.makeRasterN32Premul(size, size).use { surface ->
            val canvas = surface.canvas
            val bg = Paint().apply {
                shader = Shader.makeLinearGradient(0f, 0f, size.toFloat(), size.toFloat(), colors)
                isAntiAlias = true
            }
            canvas.drawRect(org.jetbrains.skia.Rect.makeWH(size.toFloat(), size.toFloat()), bg)
            bg.close()

            val bokeh = Paint().apply {
                shader = Shader.makeRadialGradient(size * 0.30f, size * 0.24f, size * 0.50f, intArrayOf(0xAAFFFFFF.toInt(), 0x00FFFFFF))
                isAntiAlias = true
            }
            canvas.drawCircle(size * 0.30f, size * 0.24f, size * 0.50f, bokeh)
            bokeh.close()

            val face = Paint().apply { color = 0xF5FFF8F5.toInt(); isAntiAlias = true }
            canvas.drawCircle(size * 0.5f, size * 0.52f, size * 0.25f, face)
            face.close()

            val hair = Paint().apply { color = eyeAccent; isAntiAlias = true }
            canvas.drawArc(size * 0.22f, size * 0.22f, size * 0.78f, size * 0.72f, 180f, 180f, true, hair)
            hair.close()

            val eye = Paint().apply { color = 0xFF1F2937.toInt(); isAntiAlias = true }
            canvas.drawCircle(size * 0.41f, size * 0.54f, 4.2f, eye)
            canvas.drawCircle(size * 0.59f, size * 0.54f, 4.2f, eye)
            eye.close()

            val blush = Paint().apply { color = 0x66FF6B8A; isAntiAlias = true }
            canvas.drawCircle(size * 0.35f, size * 0.61f, 5.5f, blush)
            canvas.drawCircle(size * 0.65f, size * 0.61f, 5.5f, blush)
            blush.close()

            val smile = Paint().apply {
                color = 0xFF1F2937.toInt()
                isAntiAlias = true
                mode = org.jetbrains.skia.PaintMode.STROKE
                strokeWidth = 2.6f
            }
            canvas.drawArc(size * 0.44f, size * 0.56f, size * 0.56f, size * 0.65f, 20f, 140f, false, smile)
            smile.close()

            surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
        }
    }

    private fun renderMonitorPng(
        targetFile: File,
        dark: Boolean,
        streamers: List<Streamer>,
        statuses: Map<String, RoomStatus>,
        recSessions: List<RecordingSession>,
        replaySessions: List<ReplaySession>,
        directory: Map<String, RoomDirectory.Entry>,
    ) {
        val chrome = WindowChromeActions(
            isMaximized = false,
            onMinimize = {},
            onToggleMaximize = {},
            onClose = {},
        )
        val ambientState = mutableFloatStateOf(0.26f)
        val strings = appStringsFor(AppLanguage.ZH_CN)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1280, 780), 1f) {
                CompositionLocalProvider(
                    LocalAppLanguage provides AppLanguage.ZH_CN,
                    LocalAppStrings provides strings,
                    LocalWindowChromeActions provides chrome,
                    LocalCardAmbientPhase provides ambientState,
                ) {
                    LiveRecDesktopTheme(isDark = dark) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(AppleColors.WindowBackground)
                                .desktopCanvasAtmosphere(),
                        ) {
                            DocSidebar(dark = dark, liveBadge = "3")
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(1.dp)
                                    .background(AppleColors.HairlineBorder.copy(alpha = 0.85f)),
                            )
                            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                MonitorWorkbench(
                                    streamers = streamers,
                                    statuses = statuses,
                                    activeSessions = recSessions,
                                    replaySessions = replaySessions,
                                    directory = directory,
                                    config = MonitorConfig(
                                        themeMode = if (dark) "dark" else "light",
                                    ),
                                    isMonitoring = true,
                                    allowRecordingPulse = false,
                                    onAdd = {},
                                    onBatchCheck = {},
                                    onManualRecord = {},
                                    onSniffer = {},
                                    onToggleScheduling = {},
                                    onRoomAction = { _, _ -> },
                                    onOpenSettings = {},
                                    wideThreshold = 1400.dp,
                                    viewState = remember { mutableStateOf(MediaViewMode.Grid) },
                                )
                            }
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                scene.render()
                targetFile.writeBytes(scene.snapshot().toPngBytes())
            }
        }
    }

    @Composable
    private fun DocSidebar(
        dark: Boolean,
        liveBadge: String,
        selectedNav: NavItem = NavItem.MONITOR,
    ) {
        val strings = LocalAppStrings.current
        Surface(
            modifier = Modifier.width(216.dp).fillMaxHeight(),
            color = AppleColors.SidebarBackground,
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WatermelonLogo(size = 28.dp, drawBackground = true)
                        Text(
                            text = strings.appName,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.LabelPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = null,
                            tint = AppleColors.LabelSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.82f), thickness = 0.7.dp)
                    Spacer(Modifier.height(10.dp))

                    NavItem.entries.forEach { item ->
                        val selected = item == selectedNav
                        val bg = if (selected) {
                            if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.055f)
                        } else Color.Transparent
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 2.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(bg)
                                .border(
                                    width = if (selected) 0.7.dp else 0.dp,
                                    color = if (selected) AppleColors.Accent.copy(alpha = 0.25f) else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(16.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) AppleColors.Accent else Color.Transparent),
                            )
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                tint = if (selected) AppleColors.Accent else AppleColors.LabelSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                            Text(
                                text = item.localizedTitle(strings),
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item == NavItem.MONITOR) {
                                Text(
                                    text = liveBadge,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TabularNumberStyle,
                                    color = if (dark) Color(0xFFFF8A80) else Color(0xFFC62828),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color(0xFFEF4444).copy(alpha = if (dark) 0.20f else 0.12f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            } else if (item == NavItem.CONVERSION) {
                                Text(
                                    text = "2",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TabularNumberStyle,
                                    color = AppleColors.Accent,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(AppleColors.AccentSoft)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.7.dp)
                    Text(
                        text = "● 1 路录制 · 1 路回放 · 1.5 MB/s",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        style = TabularNumberStyle,
                        color = AppleColors.Accent,
                        maxLines = 1,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("已用 54%", fontSize = 11.sp, style = TabularNumberStyle, color = AppleColors.LabelSecondary)
                        Text("剩 412.6 GB", fontSize = 11.sp, style = TabularNumberStyle, color = AppleColors.LabelSecondary)
                    }
                    Box(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(AppleColors.HairlineBorder),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth(0.54f).fillMaxHeight().clip(CircleShape).background(AppleColors.Accent),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(AppVersion.display, fontSize = 11.sp, style = TabularNumberStyle, color = AppleColors.LabelTertiary)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SidebarPill("简中")
                            SidebarPill(if (dark) "深色" else "浅色")
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SidebarPill(label: String) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = AppleColors.LabelSecondary,
            modifier = Modifier
                .clip(CircleShape)
                .background(AppleColors.CardBackground)
                .border(0.6.dp, AppleColors.HairlineBorder, CircleShape)
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }

    private fun renderPlayerChatSidebarPng(targetFile: File) {
        val chatItems = listOf(
            DanmakuItem(atMillis = 12_000L, text = "这波操作直接拉满！！", user = "草莓汽水", uid = 1001L, medalName = "西瓜团", medalLevel = 24),
            DanmakuItem(atMillis = 13_400L, text = "刚切完段秒进播放，丝滑", user = "晚风寄信", uid = 1002L, medalName = "老粉", medalLevel = 16),
            DanmakuItem(
                atMillis = 14_300L,
                text = "小花花 × 5",
                user = "海风舰长",
                uid = 1003L,
                kind = DanmakuKind.GIFT,
                gift = GiftMeta(
                    sourcePlatform = PlatformId.BILIBILI.key,
                    giftName = "小花花",
                    count = 5,
                    coinType = "gold",
                    totalCoin = 5_000,
                ),
                price = 5,
            ),
            DanmakuItem(atMillis = 15_100L, text = "右侧聊天流配上真实头像质感真绝", user = "星海漫游", uid = 1004L, medalName = "西瓜团", medalLevel = 21),
            DanmakuItem(atMillis = 15_800L, text = "666666 这把稳了", user = "午后红茶", uid = 1005L),
        )
        val avatars = mapOf(
            EmoteImages.chatAvatarUidKey(1001L) to makeCommenterAvatarBitmap(intArrayOf(0xFFFF7EB3.toInt(), 0xFFFF4D6D.toInt()), 0xFF4A1D2F.toInt()),
            EmoteImages.chatAvatarUidKey(1002L) to makeCommenterAvatarBitmap(intArrayOf(0xFF60A5FA.toInt(), 0xFF3B82F6.toInt()), 0xFF1E3A5F.toInt()),
            EmoteImages.chatAvatarUidKey(1003L) to makeCommenterAvatarBitmap(intArrayOf(0xFFFBBF24.toInt(), 0xFFF59E0B.toInt()), 0xFF4C2E05.toInt()),
            EmoteImages.chatAvatarUidKey(1004L) to makeCommenterAvatarBitmap(intArrayOf(0xFFA78BFA.toInt(), 0xFF7C3AED.toInt()), 0xFF2E1A5E.toInt()),
            EmoteImages.chatAvatarUidKey(1005L) to makeCommenterAvatarBitmap(intArrayOf(0xFF34D399.toInt(), 0xFF059669.toInt()), 0xFF0F3D31.toInt()),
        )
        val style = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatStyle = DanmakuChatStyle.BUBBLE,
            chatLayout = DanmakuChatLayoutMode.STACKED,
            chatShowAvatar = true,
            chatShowGifts = true,
            chatEnterAnim = true,
            chatEnterAnimStyle = DanmakuChatEnterAnim.SPRING_UP,
            chatWidthRatio = 0.35f,
            opacity = 0.94f,
            fontScale = 1.0f,
        )
        val densityTimestamps = buildList {
            for (sec in 0..5400 step 45) {
                val base = when {
                    sec in 2300..2650 -> 14
                    sec in 950..1200 -> 10
                    sec in 3800..4100 -> 12
                    else -> 2 + (sec % 4)
                }
                repeat(base) { add(sec * 1000L + it * 1500L) }
            }
        }
        val strings = appStringsFor(AppLanguage.ZH_CN)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1280, 760), 1f) {
                CompositionLocalProvider(
                    LocalAppLanguage provides AppLanguage.ZH_CN,
                    LocalAppStrings provides strings,
                ) {
                    EditorTheme(isDark = true) {
                        Row(modifier = Modifier.fillMaxSize().background(Color(0xFF0A0D12))) {
                            // 左侧完整视频播放舞台（不被侧栏遮挡）
                            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                // 顶栏 HUD
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                        .background(Color(0xFF0F131B))
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color(0xFFE5EAF2), modifier = Modifier.size(18.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "晚安星野 · 深夜杂谈与高能对局",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFFF3F6FB),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text("B站 · 21452505 · 1080P60 原画 · seg_002.flv", fontSize = 11.sp, color = Color(0xFF8C97AB), style = TabularNumberStyle)
                                    }
                                    HudChip("CC", active = false)
                                    HudChip("聊天流弹幕", active = true)
                                    HudChip("设置", active = true, icon = true)
                                }

                                // 模拟直播画面舞台 + 真实 DanmakuChatOverlay
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .background(Color(0xFF06080C))
                                        .padding(14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(maxHeight.coerceAtMost(maxWidth * 9f / 16f))
                                            .clip(RoundedCornerShape(12.dp))
                                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp)),
                                    ) {
                                        SimulatedLiveStageCanvas(Modifier.fillMaxSize())
                                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                            val w = constraints.maxWidth.toFloat()
                                            val h = constraints.maxHeight.toFloat()
                                            DanmakuChatOverlay(
                                                items = chatItems,
                                                playheadMsProvider = { 16_000L },
                                                viewportRect = Rect(0f, 0f, w, h),
                                                style = style,
                                                avatarBitmaps = avatars,
                                                sessionPlatform = PlatformId.BILIBILI,
                                                includeGifts = true,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        // 底部左上角直播标签（视觉上完整呈现画面未受遮挡）
                                        Row(
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(14.dp)
                                                .clip(CircleShape)
                                                .background(Color(0x880B0F17))
                                                .border(0.6.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF4ADE80)))
                                            Text("00:42:18 · 6840 kbps", fontSize = 11.sp, color = Color(0xFFEAF2FF), style = TabularNumberStyle)
                                        }
                                    }
                                }

                                // 底部密度条 + 进度条 + 主控行
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF0F131B))
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    DanmakuDensityStrip(
                                        timestamps = densityTimestamps,
                                        totalMillis = 5_400_000L,
                                        height = 28.dp,
                                        playheadMillis = 2_538_000L,
                                        onDarkSurface = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    PlayerSeekBar(
                                        positionMillis = 2_538_000L,
                                        durationMillis = 5_400_000L,
                                        abRepeat = PlaybackAbRepeat(),
                                        bookmarks = emptyList(),
                                        onSeek = {},
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Box(
                                                modifier = Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF3FD97A)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(Icons.Default.Pause, null, tint = Color(0xFF071A0E), modifier = Modifier.size(18.dp))
                                            }
                                            Text("00:42:18 / 01:30:00", fontSize = 12.sp, color = Color(0xFFD5DDEA), style = TabularNumberStyle)
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Text("1.0x", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color(0xFFD5DDEA), style = TabularNumberStyle)
                                            Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = Color(0xFFD5DDEA), modifier = Modifier.size(18.dp))
                                            Icon(Icons.Default.Fullscreen, null, tint = Color(0xFFD5DDEA), modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }

                            // 右侧独立停靠侧边栏（完全不遮挡左侧视频）
                            PlayerAdjustSidebar(
                                danmakuOn = true,
                                danmakuStyle = style,
                                danmakuFilter = DanmakuFilterConfig(),
                                onStartChatAdjust = {},
                                hasGiftBanners = true,
                                hasSuperChat = true,
                                filteredDanmakuCount = 1248,
                                rawDanmakuCount = 1312,
                                allowSubtitleTools = true,
                                subtitleEnabled = true,
                                activeTab = PlayerSettingsTab.DANMAKU,
                                onDismiss = {},
                                modifier = Modifier.width(348.dp).fillMaxHeight(),
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                scene.render()
                targetFile.writeBytes(scene.snapshot().toPngBytes())
            }
        }
    }

    @Composable
    private fun HudChip(label: String, active: Boolean, icon: Boolean = false) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(if (active) Color(0xFF173A26) else Color(0xFF1B212E))
                .border(0.7.dp, if (active) Color(0xFF3FD97A).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.12f), CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon) Icon(Icons.Default.Tune, null, tint = if (active) Color(0xFF56E38B) else Color(0xFFC2CCDC), modifier = Modifier.size(12.dp))
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (active) Color(0xFF56E38B) else Color(0xFFD0D8E6))
        }
    }

    @Composable
    private fun SimulatedLiveStageCanvas(modifier: Modifier) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF141B2D), Color(0xFF211738), Color(0xFF112A34)),
                    start = Offset.Zero,
                    end = Offset(w, h),
                ),
            )
            // 柔和霓虹光晕模拟直播演播室背景
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x66FF5C8D), Color.Transparent),
                    center = Offset(w * 0.22f, h * 0.28f),
                    radius = w * 0.36f,
                ),
                radius = w * 0.36f,
                center = Offset(w * 0.22f, h * 0.28f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x5522D3EE), Color.Transparent),
                    center = Offset(w * 0.64f, h * 0.68f),
                    radius = w * 0.42f,
                ),
                radius = w * 0.42f,
                center = Offset(w * 0.64f, h * 0.68f),
            )
            // 模拟宽屏游戏透视网格与地平线
            val horizon = h * 0.58f
            drawLine(Color(0x4438BDF8), Offset(0f, horizon), Offset(w, horizon), strokeWidth = 1.5f)
            for (i in 1..6) {
                val y = horizon + (h - horizon) * (i / 6f) * (i / 6f)
                drawLine(Color(0x2238BDF8), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            for (i in -5..5) {
                drawLine(
                    Color(0x22818CF8),
                    Offset(w * 0.45f + i * w * 0.04f, horizon),
                    Offset(w * 0.45f + i * w * 0.16f, h),
                    strokeWidth = 1f,
                )
            }
            // 中央发光能量波形
            val wave = Path().apply {
                val cy = h * 0.42f
                moveTo(w * 0.06f, cy)
                val steps = 40
                for (i in 1..steps) {
                    val t = i / steps.toFloat()
                    val x = w * (0.06f + t * 0.52f)
                    val amp = kotlin.math.sin(t * Math.PI).toFloat() * h * 0.09f
                    val y = cy + kotlin.math.sin(t * Math.PI * 7.0).toFloat() * amp
                    lineTo(x, y)
                }
            }
            drawPath(wave, color = Color(0xCC5EEAD4), style = Stroke(width = 3f))
            // 左下角画中画摄像头框
            val pipW = w * 0.22f
            val pipH = pipW * 0.62f
            val pipX = w * 0.04f
            val pipY = h - pipH - h * 0.06f
            drawRoundRect(
                color = Color(0xAA161B2A),
                topLeft = Offset(pipX, pipY),
                size = Size(pipW, pipH),
                cornerRadius = CornerRadius(12f, 12f),
            )
            drawRoundRect(
                color = Color(0x66A78BFA),
                topLeft = Offset(pipX, pipY),
                size = Size(pipW, pipH),
                cornerRadius = CornerRadius(12f, 12f),
                style = Stroke(width = 1.5f),
            )
            drawCircle(Color(0x88F9A8D4), radius = pipH * 0.22f, center = Offset(pipX + pipW * 0.5f, pipY + pipH * 0.42f))
            drawRoundRect(
                color = Color(0x66C4B5FD),
                topLeft = Offset(pipX + pipW * 0.30f, pipY + pipH * 0.66f),
                size = Size(pipW * 0.40f, pipH * 0.28f),
                cornerRadius = CornerRadius(14f, 14f),
            )
        }
    }

    private fun makeMultiViewStageFrame(
        width: Int = 960,
        height: Int = 540,
        variant: Int,
    ): ManagedSkiaFrame {
        val w = width.toFloat()
        val h = height.toFloat()
        val image = SkiaSurface.makeRasterN32Premul(width, height).use { surface ->
            val canvas = surface.canvas
            val bgColors = when (variant) {
                0 -> intArrayOf(0xFF141B2D.toInt(), 0xFF23183D.toInt(), 0xFF0E2B38.toInt())
                1 -> intArrayOf(0xFF2B1438.toInt(), 0xFF4A1D43.toInt(), 0xFF3E1F2A.toInt())
                else -> intArrayOf(0xFF0E272B.toInt(), 0xFF123542.toInt(), 0xFF1A2540.toInt())
            }
            val bgPaint = Paint().apply {
                shader = Shader.makeLinearGradient(0f, 0f, w, h, bgColors)
                isAntiAlias = true
            }
            canvas.drawRect(org.jetbrains.skia.Rect.makeWH(w, h), bgPaint)
            bgPaint.close()

            when (variant) {
                0 -> {
                    val glowPink = Paint().apply {
                        shader = Shader.makeRadialGradient(w * 0.22f, h * 0.28f, w * 0.36f, intArrayOf(0x70FF5C8D, 0x00FF5C8D))
                        isAntiAlias = true
                    }
                    canvas.drawCircle(w * 0.22f, h * 0.28f, w * 0.36f, glowPink)
                    glowPink.close()

                    val glowCyan = Paint().apply {
                        shader = Shader.makeRadialGradient(w * 0.68f, h * 0.66f, w * 0.44f, intArrayOf(0x6622D3EE, 0x0022D3EE))
                        isAntiAlias = true
                    }
                    canvas.drawCircle(w * 0.68f, h * 0.66f, w * 0.44f, glowCyan)
                    glowCyan.close()

                    val horizon = h * 0.58f
                    val gridPaint = Paint().apply {
                        color = 0x4438BDF8
                        isAntiAlias = true
                        strokeWidth = 1.6f
                    }
                    canvas.drawLine(0f, horizon, w, horizon, gridPaint)
                    gridPaint.color = 0x2638BDF8
                    for (i in 1..6) {
                        val y = horizon + (h - horizon) * (i / 6f) * (i / 6f)
                        canvas.drawLine(0f, y, w, y, gridPaint)
                    }
                    gridPaint.color = 0x24818CF8
                    for (i in -6..6) {
                        canvas.drawLine(w * 0.46f + i * w * 0.042f, horizon, w * 0.46f + i * w * 0.16f, h, gridPaint)
                    }
                    gridPaint.close()

                    val wavePath = org.jetbrains.skia.Path()
                    val cy = h * 0.40f
                    wavePath.moveTo(w * 0.08f, cy)
                    val steps = 64
                    for (i in 1..steps) {
                        val t = i / steps.toFloat()
                        val x = w * (0.08f + t * 0.58f)
                        val amp = kotlin.math.sin(t * Math.PI).toFloat() * h * 0.11f
                        val y = cy + kotlin.math.sin(t * Math.PI * 7.0).toFloat() * amp
                        wavePath.lineTo(x, y)
                    }
                    val wavePaint = Paint().apply {
                        color = 0xDC5EEAD4.toInt()
                        isAntiAlias = true
                        mode = org.jetbrains.skia.PaintMode.STROKE
                        strokeWidth = 4f
                    }
                    canvas.drawPath(wavePath, wavePaint)
                    wavePaint.close()
                    wavePath.close()

                    val pipW = w * 0.21f
                    val pipH = pipW * 0.62f
                    val pipX = w * 0.045f
                    val pipY = h - pipH - h * 0.075f
                    val pipRect = org.jetbrains.skia.RRect.makeXYWH(pipX, pipY, pipW, pipH, 12f)
                    val pipFill = Paint().apply { color = 0xBA161B2A.toInt(); isAntiAlias = true }
                    canvas.drawRRect(pipRect, pipFill)
                    pipFill.close()
                    val pipStroke = Paint().apply {
                        color = 0x80A78BFA.toInt()
                        isAntiAlias = true
                        mode = org.jetbrains.skia.PaintMode.STROKE
                        strokeWidth = 2f
                    }
                    canvas.drawRRect(pipRect, pipStroke)
                    pipStroke.close()
                    val head = Paint().apply { color = 0x99F9A8D4.toInt(); isAntiAlias = true }
                    canvas.drawCircle(pipX + pipW * 0.5f, pipY + pipH * 0.41f, pipH * 0.21f, head)
                    head.close()
                    val body = Paint().apply { color = 0x77C4B5FD; isAntiAlias = true }
                    canvas.drawRRect(
                        org.jetbrains.skia.RRect.makeXYWH(pipX + pipW * 0.29f, pipY + pipH * 0.65f, pipW * 0.42f, pipH * 0.28f, 14f),
                        body,
                    )
                    body.close()
                }
                1 -> {
                    val spot1 = Paint().apply {
                        shader = Shader.makeRadialGradient(w * 0.30f, h * 0.22f, w * 0.48f, intArrayOf(0x88FB923C.toInt(), 0x00FB923C))
                        isAntiAlias = true
                    }
                    canvas.drawCircle(w * 0.30f, h * 0.22f, w * 0.48f, spot1)
                    spot1.close()

                    val spot2 = Paint().apply {
                        shader = Shader.makeRadialGradient(w * 0.78f, h * 0.38f, w * 0.42f, intArrayOf(0x70E879F9, 0x00E879F9))
                        isAntiAlias = true
                    }
                    canvas.drawCircle(w * 0.78f, h * 0.38f, w * 0.42f, spot2)
                    spot2.close()

                    val barCount = 24
                    val gap = w * 0.012f
                    val totalW = w * 0.74f
                    val barW = (totalW - gap * (barCount - 1)) / barCount
                    val startX = (w - totalW) / 2f
                    val baseY = h * 0.78f
                    val barPaint = Paint().apply { isAntiAlias = true }
                    for (i in 0 until barCount) {
                        val norm = i / (barCount - 1f)
                        val wave = kotlin.math.abs(kotlin.math.sin(norm * Math.PI * 2.5 + 0.4)).toFloat()
                        val env = kotlin.math.sin(norm * Math.PI).toFloat().coerceAtLeast(0.18f)
                        val barH = (h * 0.08f + h * 0.32f * wave * env)
                        barPaint.shader = Shader.makeLinearGradient(
                            0f, baseY - barH, 0f, baseY,
                            intArrayOf(0xEEFFD6A5.toInt(), 0xB8F472B6.toInt()),
                        )
                        val x = startX + i * (barW + gap)
                        canvas.drawRRect(org.jetbrains.skia.RRect.makeXYWH(x, baseY - barH, barW, barH, barW / 2f), barPaint)
                    }
                    barPaint.close()

                    val ring = Paint().apply {
                        color = 0x55FFF1E6
                        isAntiAlias = true
                        mode = org.jetbrains.skia.PaintMode.STROKE
                        strokeWidth = 3f
                    }
                    canvas.drawCircle(w * 0.50f, h * 0.36f, h * 0.19f, ring)
                    ring.color = 0x2EFFF1E6
                    canvas.drawCircle(w * 0.50f, h * 0.36f, h * 0.27f, ring)
                    ring.close()
                }
                else -> {
                    val glow = Paint().apply {
                        shader = Shader.makeRadialGradient(w * 0.50f, h * 0.48f, w * 0.44f, intArrayOf(0x6634D399, 0x0034D399))
                        isAntiAlias = true
                    }
                    canvas.drawCircle(w * 0.50f, h * 0.48f, w * 0.44f, glow)
                    glow.close()

                    val cx = w * 0.50f
                    val cy = h * 0.50f
                    val arcPaint = Paint().apply {
                        color = 0x556EE7B7
                        isAntiAlias = true
                        mode = org.jetbrains.skia.PaintMode.STROKE
                        strokeWidth = 2.4f
                    }
                    canvas.drawCircle(cx, cy, h * 0.16f, arcPaint)
                    arcPaint.color = 0x3838BDF8
                    canvas.drawCircle(cx, cy, h * 0.29f, arcPaint)
                    arcPaint.color = 0x286EE7B7
                    canvas.drawCircle(cx, cy, h * 0.41f, arcPaint)
                    canvas.drawLine(cx - h * 0.44f, cy, cx + h * 0.44f, cy, arcPaint)
                    canvas.drawLine(cx, cy - h * 0.44f, cx, cy + h * 0.44f, arcPaint)
                    arcPaint.close()

                    val sweep = Paint().apply {
                        color = 0x552DD4BF
                        isAntiAlias = true
                    }
                    canvas.drawArc(cx - h * 0.29f, cy - h * 0.29f, cx + h * 0.29f, cy + h * 0.29f, -55f, 48f, true, sweep)
                    sweep.close()

                    val dot = Paint().apply { color = 0xEEFDE047.toInt(); isAntiAlias = true }
                    canvas.drawCircle(cx + h * 0.19f, cy - h * 0.14f, 6f, dot)
                    canvas.drawCircle(cx - h * 0.24f, cy + h * 0.10f, 5f, dot)
                    dot.close()
                }
            }
            surface.makeImageSnapshot()
        }
        return ManagedSkiaFrame(image)
    }

    private fun renderMultiViewPng(
        targetFile: File,
        dark: Boolean,
        streamers: List<Streamer>,
        statuses: Map<String, RoomStatus>,
        directory: Map<String, RoomDirectory.Entry>,
    ) {
        val chrome = WindowChromeActions(
            isMaximized = false,
            onMinimize = {},
            onToggleMaximize = {},
            onClose = {},
        )
        val ambientState = mutableFloatStateOf(0.26f)
        val strings = appStringsFor(AppLanguage.ZH_CN)
        val frame0 = makeMultiViewStageFrame(width = 720, height = 960, variant = 0)
        val frame1 = makeMultiViewStageFrame(width = 720, height = 840, variant = 1)
        val frame2 = makeMultiViewStageFrame(width = 720, height = 840, variant = 2)
        try {
            RoomDirectory.resetForTest()
            MultiViewController.resetForTest()
            streamers.forEach { s ->
                val entry = directory[s.sessionKey] ?: return@forEach
                RoomDirectory.remember(
                    s.sessionKey,
                    RoomInfo(title = entry.title, anchorName = entry.anchorName),
                    entry.fetchedAtMillis,
                )
            }
            multiViewTestStreamersOverride = MutableStateFlow(streamers)
            multiViewTestStatusesOverride = MutableStateFlow(statuses)

            MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
            MultiViewController.setDirectorCutMode(true)
            MultiViewController.assignSlot(0, streamers[0].id)
            MultiViewController.assignSlot(1, streamers[1].id)
            MultiViewController.assignSlot(2, streamers[2].id)
            MultiViewController.seedPlayingTileForTest(
                slotIndex = 0,
                frame = frame0,
                qualityLabel = "1080P60 原画",
                audioLevel = 0.72f,
                isLocalRelay = true,
                danmaku = listOf(
                    MultiViewLiveDanmaku(1L, "草莓汽水", "导播切主屏太丝滑了！", 0xFFFFFF),
                    MultiViewLiveDanmaku(2L, "海风舰长", "本地直连零卡顿，60帧拉满", 0x7DD3FC),
                    MultiViewLiveDanmaku(3L, "星海漫游", "SC：晚安星野加油！！", 0xFFFFFF, isSuperChat = true),
                ),
            )
            MultiViewController.seedPlayingTileForTest(
                slotIndex = 1,
                frame = frame1,
                qualityLabel = "真原画",
                audioLevel = 0.56f,
                danmakuSurgeActive = true,
            )
            MultiViewController.seedPlayingTileForTest(
                slotIndex = 2,
                frame = frame2,
                qualityLabel = "蓝光 20M",
                audioLevel = 0.34f,
            )

            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1280, 780), 1f) {
                    CompositionLocalProvider(
                        LocalAppLanguage provides AppLanguage.ZH_CN,
                        LocalAppStrings provides strings,
                        LocalWindowChromeActions provides chrome,
                        LocalCardAmbientPhase provides ambientState,
                    ) {
                        LiveRecDesktopTheme(isDark = dark) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(AppleColors.WindowBackground)
                                    .desktopCanvasAtmosphere(),
                            ) {
                                DocSidebar(dark = dark, liveBadge = "3", selectedNav = NavItem.MULTIVIEW)
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .width(1.dp)
                                        .background(AppleColors.HairlineBorder.copy(alpha = 0.85f)),
                                )
                                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                    MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                                }
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val drawerBtn = scene.semanticsNodes().firstOrNull {
                        it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                            .any { desc -> desc.contains("在播主播列表") }
                    }
                    drawerBtn?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
                    scene.render()
                    scene.render()
                    targetFile.writeBytes(scene.snapshot().toPngBytes())
                }
            }
        } finally {
            MultiViewController.resetForTest()
            frame0.release()
            frame1.release()
            frame2.release()
            multiViewTestStreamersOverride = null
            multiViewTestStatusesOverride = null
            RoomDirectory.resetForTest()
        }
    }

    private fun java.awt.image.BufferedImage.toPngBytes(): ByteArray =
        java.io.ByteArrayOutputStream().use { baos ->
            javax.imageio.ImageIO.write(this, "png", baos)
            baos.toByteArray()
        }
}
