package com.liverec.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipMaterialResolver
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.ExportPlan
import com.liverec.desktop.editing.MIN_VIDEO_MILLIS
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.UndoStack
import com.liverec.desktop.editing.appendClipSegment
import com.liverec.desktop.editing.canSplitAt
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.deleteSegment
import com.liverec.desktop.editing.importExternalMedia
import com.liverec.desktop.editing.insertAtTime
import com.liverec.desktop.editing.planExport
import com.liverec.desktop.editing.projectDanmakuTimestamps
import com.liverec.desktop.editing.reorderSegments
import com.liverec.desktop.editing.resizeSegment
import com.liverec.desktop.editing.resolvePlayheadSegment
import com.liverec.desktop.editing.splitSegment
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.editing.CoverFrameCache
import com.liverec.desktop.ui.editing.EditorShortcut
import com.liverec.desktop.ui.editing.FRAME_STEP_MILLIS
import com.liverec.desktop.ui.editing.HorizontalSplitter
import com.liverec.desktop.ui.editing.InspectorPanel
import com.liverec.desktop.ui.editing.MaterialLibraryPanel
import com.liverec.desktop.ui.editing.MaterialTab
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.ui.editing.PreviewPanel
import com.liverec.desktop.ui.editing.PreviewPlayer
import com.liverec.desktop.ui.editing.TimelineMetrics
import com.liverec.desktop.ui.editing.TimelineView
import com.liverec.desktop.ui.editing.clampStageFraction
import com.liverec.desktop.ui.editing.shiftWeights
import com.liverec.desktop.ui.editing.VerticalSplitter
import com.liverec.desktop.ui.editing.addedMaterialIds
import com.liverec.desktop.ui.editing.loadProjectMedia
import com.liverec.desktop.ui.editing.loadRecordingMaterials
import com.liverec.desktop.ui.editing.MaterialItem
import com.liverec.desktop.ui.editing.rememberCoverFrameCache
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 用于在页面离开或切出组合树时兜底落盘，避免阻塞 UI 线程或因作用域取消丢改动。 */
private val editorSaveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** 时间线至少要有这么高（工具条 34 + 间隔 6 + 标尺 22 + 轨道 76 + 上下 padding 12）。 */
private const val MIN_TIMELINE_HEIGHT_DP = 156f

/**
 * 剪辑工作台（剪映式布局）。
 *
 * ## 版面
 *
 * 顶栏 → 工作区（素材 40 / 预览 32 / 属性 28）→ 通栏时间线。编辑页**整窗铺满**，
 * 不再画全局侧栏：窗口最小 980dp，减掉 200dp 导航后按 40/32/28 分，
 * 预览只剩两百多，撑不起剪映那种开阔感。
 *
 * ## 落盘为什么防抖，以及为什么还要兜底
 *
 * 拖一下位置、切一刀都算一次改动。每次都写盘的话，一次拖动会在几十毫秒里写几十遍。
 * 500ms 是「用户停手了」的合理判定。
 *
 * 但防抖必须有兜底：这个页面在开预览时会被**整棵移出组合**
 *（`MainWindow.kt` 在 `playback != null` 时提前 return），离开页面也一样 ——
 * 那两种情形下 `LaunchedEffect` 的 `delay(500)` 会被取消，改动就没了。
 * 所以另外在 `onDispose`、返回、开预览三个入口各 flush 一次。
 *
 * ## 一次拖拽 = 一条撤销记录
 *
 * 裁剪按每个指针位移更新状态，如果每次都 `undo.push`，拖 20 帧就把 20 格的栈吃光，
 * 撤销看起来像坏了。所以拖动开始时只**记下快照**，松手才 push 一次。
 */
@Composable
fun ClipEditorScreen(
    projectId: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val config by MonitorHost.config.collectAsState()
    val ffmpegPath = remember(config.ffmpegPath) {
        FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
    }
    val store = remember { EditingStorage.projects() }
    val projectDir = remember(projectId) { EditingStorage.projectDir(projectId) }
    val resolver = remember(projectDir, ffmpegPath) {
        ClipMaterialResolver(RecordingStorage.root(), projectDir) { ffmpegPath }
    }
    val coverCache = rememberCoverFrameCache(File(projectDir, ".cache/covers"))
    val previewPlayer = remember(projectId, ffmpegPath) { PreviewPlayer(ffmpegPath) }
    val previewPlaying by previewPlayer.playing.collectAsState()

    var project by remember(projectId) { mutableStateOf<ClipProject?>(null) }
    var loading by remember(projectId) { mutableStateOf(true) }
    var selectedIndex by remember(projectId) { mutableIntStateOf(0) }
    var playheadMs by remember(projectId) { mutableLongStateOf(0L) }
    var pxPerSecond by remember(projectId) { mutableFloatStateOf(TimelineMetrics.DEFAULT_PX_PER_SECOND) }
    var magnetEnabled by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var saveFailed by remember(projectId) { mutableStateOf(false) }
    var trackScrollPx by remember(projectId) { mutableFloatStateOf(0f) }
    var sourceMaxDurations by remember(projectId) { mutableStateOf<Map<ClipSource, Long>>(emptyMap()) }
    var subtitleAdjusting by remember(projectId) { mutableStateOf(false) }
    var draftSubtitleStyle by remember(projectId) {
        mutableStateOf<com.liverec.desktop.data.SubtitleStyleConfig?>(null)
    }
    val activeSubtitleStyle = remember(draftSubtitleStyle, config.subtitleStyle) {
        (draftSubtitleStyle ?: config.subtitleStyle).sanitized()
    }
    val focusManager = LocalFocusManager.current

    var materials by remember { mutableStateOf<List<MaterialItem>>(emptyList()) }
    var materialsLoading by remember { mutableStateOf(true) }
    var mediaVersion by remember { mutableIntStateOf(0) }

    var segmentCovers by remember(projectId) { mutableStateOf<Map<String, File>>(emptyMap()) }
    // 项目时间轴上的弹幕时间戳。只在切片结构变化时重算，
    // 不跟着播放头或缩放重算 —— 重算要重读整个弹幕文件。
    var danmakuTimestamps by remember(projectId) { mutableStateOf<List<Long>>(emptyList()) }

    var trackBounds by remember { mutableStateOf<Rect?>(null) }
    var dragGhost by remember { mutableStateOf<Pair<MaterialItem, Offset>?>(null) }
    var editorRootOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val tailPaddingPx = with(density) { 240.dp.toPx() }
    val minTimelinePx = with(density) { MIN_TIMELINE_HEIGHT_DP.dp.toPx() }

    // 工作台板块可拉伸比例：上下分栏（stageFraction 占上半）与上半三栏权重（material/preview/inspector）
    var stageFraction by remember { mutableFloatStateOf(0.56f) }
    var materialWeight by remember { mutableFloatStateOf(0.23f) }
    var previewWeight by remember { mutableFloatStateOf(0.53f) }
    var inspectorWeight by remember { mutableFloatStateOf(0.24f) }

    var containerHeightPx by remember { mutableFloatStateOf(800f) }
    var upperRowWidthPx by remember { mutableFloatStateOf(1200f) }

    // 窗口变矮时把上半占比收回合法区间，否则时间线会被挤成一条细线
    LaunchedEffect(containerHeightPx, minTimelinePx) {
        stageFraction = clampStageFraction(stageFraction, containerHeightPx, minTimelinePx)
    }

    val undo = remember(projectId) { UndoStack<ClipProject>(capacity = 20) }
    var resizeSnapshot by remember(projectId) { mutableStateOf<ClipProject?>(null) }

    // 编辑器根节点的焦点：Compose 的 `clickable` 在控件获得焦点后会把
    // Spacebar / Enter 当成「激活」，于是按空格会点到当时最后获得焦点的按钮上
    // （实测是工具条的删除）。根节点必须自己拿焦点，并在**预览阶段**拦下按键，
    // 才能保证空格永远是播放/暂停。
    val editorFocus = remember { FocusRequester() }
    var rootFocused by remember { mutableStateOf(false) }
    var textEditing by remember { mutableStateOf(false) }
    LaunchedEffect(projectId, loading) {
        if (!loading) runCatching { editorFocus.requestFocus() }
    }

    val jobs by EditingExportController.jobs.collectAsState()
    // 优先还在跑的那笔：只取第一条的话，旧任务没收起时会一直显示它的结果。
    val job = jobs.filter { it.projectId == projectId }
        .maxByOrNull { it.phase == ExportPhase.RUNNING }

    LaunchedEffect(projectId) {
        val loaded = withContext(Dispatchers.IO) { store.read(projectId) }
        project = loaded
        loading = false
        selectedIndex = 0
    }

    LaunchedEffect(mediaVersion) {
        materialsLoading = true
        materials = withContext(Dispatchers.IO) {
            loadRecordingMaterials(RecordingStorage.root()) + loadProjectMedia(projectDir)
        }
        materialsLoading = false
    }

    // 改动后 500ms 落盘（使用 WriteGate 版本门控防止旧写覆盖新状态或复活已删除草稿）
    LaunchedEffect(dirty, project) {
        if (!dirty) return@LaunchedEffect
        val snapshot = project ?: return@LaunchedEffect
        val version = store.reserveWrite(projectId) ?: return@LaunchedEffect
        delay(500)
        val result = withContext(Dispatchers.IO) {
            store.writeReserved(projectId, snapshot.copy(updatedAtMillis = System.currentTimeMillis()), version)
        }
        when (result) {
            com.liverec.desktop.editing.ClipProjectStore.WriteResult.WRITTEN -> {
                dirty = false
                saveFailed = false
            }
            com.liverec.desktop.editing.ClipProjectStore.WriteResult.SKIPPED_STALE -> Unit
            com.liverec.desktop.editing.ClipProjectStore.WriteResult.FAILED -> {
                saveFailed = true
            }
        }
    }

    // 防抖只能覆盖「用户还在这个页面上」的情形。离开页面、开预览都会把整棵
    // 编辑页移出组合，那时 LaunchedEffect 的 delay 被取消，改动就没了。
    val latestProject by rememberUpdatedState(project)
    val latestDirty by rememberUpdatedState(dirty)

    fun retrySave() {
        val snapshot = latestProject ?: return
        val version = store.reserveWrite(projectId) ?: return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                store.writeReserved(projectId, snapshot.copy(updatedAtMillis = System.currentTimeMillis()), version)
            }
            when (result) {
                com.liverec.desktop.editing.ClipProjectStore.WriteResult.WRITTEN -> {
                    dirty = false
                    saveFailed = false
                }
                com.liverec.desktop.editing.ClipProjectStore.WriteResult.SKIPPED_STALE -> Unit
                com.liverec.desktop.editing.ClipProjectStore.WriteResult.FAILED -> saveFailed = true
            }
        }
    }

    /** 把尚未落盘的改动异步提交到持久化线程，避免在 onDispose / 返回时阻塞 EDT。 */
    fun flushIfDirty() {
        if (!latestDirty) return
        val snapshot = latestProject ?: return
        val version = store.reserveWrite(projectId) ?: return
        dirty = false
        val targetId = projectId
        editorSaveScope.launch {
            val result = store.writeReserved(targetId, snapshot.copy(updatedAtMillis = System.currentTimeMillis()), version)
            if (result == com.liverec.desktop.editing.ClipProjectStore.WriteResult.FAILED) {
                saveFailed = true
            }
        }
    }

    DisposableEffect(projectId) {
        onDispose { flushIfDirty() }
    }

    DisposableEffect(previewPlayer) {
        onDispose { previewPlayer.release() }
    }

    /**
     * 每次真正的改动都先压一份旧快照，再换上新状态。
     *
     * 空操作不入栈、不置脏：越界删除、裁剪到已经到顶的边界都会返回原列表，
     * 那不是用户做了一次修改，不该占一格撤销栈。
     */
    fun mutate(transform: (ClipProject) -> ClipProject) {
        val current = project ?: return
        val next = transform(current)
        if (next.segments == current.segments) return
        undo.push(current)
        resizeSnapshot = null
        val stamped = next.copy(updatedAtMillis = System.currentTimeMillis())
        project = stamped
        dirty = true
        selectedIndex = selectedIndex.coerceIn(0, (stamped.segments.size - 1).coerceAtLeast(0))
        playheadMs = playheadMs.coerceIn(0L, stamped.durationMillis)
    }

    fun exportNow() {
        val current = project ?: return
        // 规划要 ffprobe 量分段时长，不能在组合线程上跑 —— 否则点一下导出，界面先卡住几百毫秒。
        scope.launch {
            val plan = withContext(Dispatchers.IO) {
                planExport(current) { source -> resolver.resolve(source) }
            }
            if (plan !is ExportPlan.Ready) {
                message = (plan as ExportPlan.Blocked).problems.joinToString("\n")
                return@launch
            }
            val id = EditingExportController.start(
                projectId = projectId,
                projectName = current.name,
                plan = plan,
                // 成片与高光切片汇到**同一个**导出目录：用户要的是一个
                // 「导出作品」页，不是两个地方各看一半
                filmsDir = ExportLibrary.root(),
            )
            if (id == null) message = "这份剪辑导不出来，先检查上面的提示"
            else if (plan.notes.isNotEmpty()) message = plan.notes.joinToString("\n")
        }
    }

    /** 造一段素材。场次优先走整场多段解析，量不出来或没有画面就拒绝并说明。 */
    suspend fun segmentFor(item: MaterialItem): ClipSegment? {
        if (item.tab == MaterialTab.IMAGE) {
            return ClipSegment.Still(source = item.source, durationMillis = 3000L)
        }
        if (item.source.kind == ClipSourceKind.SESSION) {
            val resolved = withContext(Dispatchers.IO) { resolver.resolve(item.source) }
            val endMillis = resolved?.parts
                ?.map { it.endMillis }
                ?.filter { it > 0L && it < com.liverec.desktop.editing.UNKNOWN_MATERIAL_MILLIS }
                ?.maxOrNull() ?: 0L
            if (resolved != null && endMillis > 0L) {
                if (!resolved.hasVideo) {
                    message = "这是纯音频文件，剪辑需要带画面的素材"
                    return null
                }
                sourceMaxDurations = sourceMaxDurations + (item.source to endMillis)
                return ClipSegment.Video(source = item.source, range = ClipRange(0L, endMillis))
            }
        }
        val info = withContext(Dispatchers.IO) {
            MediaProbe.probe(item.file, ffmpegPath)
        }
        if (info.durationMillis <= 0L) {
            message = "这份素材量不出时长，可能文件还没写完或已损坏"
            return null
        }
        if (!info.hasVideo) {
            message = "这是纯音频文件，剪辑需要带画面的素材"
            return null
        }
        sourceMaxDurations = sourceMaxDurations + (item.source to info.durationMillis)
        return ClipSegment.Video(source = item.source, range = ClipRange(0L, info.durationMillis))
    }

    fun addToEnd(item: MaterialItem) {
        scope.launch {
            val segment = segmentFor(item) ?: return@launch
            mutate { it.copy(segments = appendClipSegment(it.segments, segment)) }
            selectedIndex = (project?.segments?.lastIndex ?: 0).coerceAtLeast(0)
        }
    }

    fun dropAt(item: MaterialItem, position: Offset) {
        val rect = trackBounds ?: return
        if (!rect.contains(position)) return
        val timeMs = TimelineMetrics.dropTimeForPointer(
            pointerX = position.x,
            trackLeftPx = rect.left,
            scrollPx = trackScrollPx,
            pxPerSecond = pxPerSecond,
        )
        scope.launch {
            val segment = segmentFor(item) ?: return@launch
            val current = project ?: return@launch
            val result = insertAtTime(current.segments, timeMs, segment)
            mutate { it.copy(segments = result.segments) }
            selectedIndex = result.insertedIndex
            playheadMs = clipOffsetOf(result.segments, result.insertedIndex)
        }
    }

    fun importFile(tab: MaterialTab) {
        val filter = when (tab) {
            MaterialTab.IMAGE -> FileNameExtensionFilter("图片文件", "png", "jpg", "jpeg", "bmp", "webp", "gif")
            else -> FileNameExtensionFilter("视频文件", "mp4", "mov", "mkv", "webm", "avi", "flv")
        }
        val chooser = JFileChooser().apply {
            dialogTitle = if (tab == MaterialTab.IMAGE) "选择图片" else "选择视频"
            fileSelectionMode = JFileChooser.FILES_ONLY
            fileFilter = filter
            isAcceptAllFileFilterUsed = false
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return
        val picked = chooser.selectedFile ?: return
        scope.launch {
            val landed = importExternalMedia(
                projectDir = projectDir,
                originalName = picked.name,
                atMillis = System.currentTimeMillis(),
                open = { runCatching { picked.inputStream() }.getOrNull() },
            )
            if (landed == null) {
                message = "导入失败：读不到这份文件，或者它本身是空的"
                return@launch
            }
            try {
                withContext(Dispatchers.IO) { com.liverec.desktop.translate.copySubtitleSidecar(picked, landed) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { message = "视频已导入，字幕复制失败：${e.message}" }
            mediaVersion++
        }
    }

    // 片段块的封面帧：按「素材 + 入点秒」抽一次，结果由缓存兜住。
    // inMillis 必须进 key：左边缘裁剪若总时长恰好不变，只比 durationMillis 会停在旧帧。
    // 裁剪手势期间保留后台素材快照，时间线仍使用实时 project 更新。
    val previewProject = resizeSnapshot ?: project
    val segmentsKey = previewProject?.segments
        ?.joinToString("|") { "${it.id}:${it.range.startMillis}:${it.durationMillis}:${it.source.ref}" }
        .orEmpty()
    LaunchedEffect(segmentsKey, projectDir) {
        val segments = previewProject?.segments.orEmpty().take(24)
        val covers = mutableMapOf<String, File>()
        for (segment in segments) {
            when (segment) {
                is ClipSegment.Still -> {
                    if (segment.source.kind == com.liverec.desktop.editing.ClipSourceKind.FILE) {
                        val file = withContext(Dispatchers.IO) {
                            RecordingStorage.resolveRelative(projectDir, segment.source.ref)
                                ?.takeIf { it.isFile }
                        }
                        if (file != null) covers[segment.id] = file
                    }
                }
                is ClipSegment.Video -> {
                    val file = withContext(Dispatchers.IO) {
                        resolver.resolve(segment.source)?.parts?.firstOrNull()?.file
                    } ?: continue
                    val frame = coverCache.frameFor(file, (segment.inMillis / 1000).toInt())
                    if (frame != null) covers[segment.id] = frame
                }
            }
            segmentCovers = covers.toMap()
        }
    }

    // 弹幕时间戳只在切片结构变化时重算。跨源场次的时间映射见 projectDanmakuTimestamps。
    LaunchedEffect(segmentsKey) {
        val snapshot = previewProject?.segments.orEmpty()
        danmakuTimestamps = withContext(Dispatchers.IO) {
            projectDanmakuTimestamps(snapshot)
        }
    }

    val current = project
    val segments = current?.segments.orEmpty()
    LaunchedEffect(segmentsKey, resolver) {
        val videoSources = segments.filterIsInstance<ClipSegment.Video>().map { it.source }.distinct()
        val missing = videoSources.filter { it !in sourceMaxDurations }
        if (missing.isEmpty()) return@LaunchedEffect
        val resolved = withContext(Dispatchers.IO) {
            missing.mapNotNull { src ->
                val mat = resolver.resolve(src) ?: return@mapNotNull null
                val maxEnd = mat.parts
                    .map { it.endMillis }
                    .filter { it > 0L && it < com.liverec.desktop.editing.UNKNOWN_MATERIAL_MILLIS }
                    .maxOrNull() ?: 0L
                if (maxEnd > 0L) src to maxEnd else null
            }.toMap()
        }
        if (resolved.isNotEmpty()) {
            sourceMaxDurations = sourceMaxDurations + resolved
        }
    }
    val selectedSegment = segments.getOrNull(selectedIndex)
    val selectedMaterialLabel = remember(selectedSegment, materials) {
        selectedSegment?.let { seg ->
            materials.firstOrNull { it.source.ref == seg.source.ref }?.title ?: seg.source.ref.substringAfterLast('/')
        }
    }
    // 预览吃的是导出同一份切片表：裁剪、拼接、图片时长全在里面，
    // 所以中栏看到的就是导出后的成片。
    // 算切片表要跑 ffprobe（量分段时长），不能在组合线程上做。
    var previewSubtitleCues by remember(projectId) { mutableStateOf<List<com.liverec.desktop.translate.SubtitleCue>>(emptyList()) }
    var previewSlices by remember(projectId) { mutableStateOf<List<ExportSlice>>(emptyList()) }
    LaunchedEffect(previewProject?.segments, resolver) {
        val p = previewProject ?: return@LaunchedEffect
        val slices = withContext(Dispatchers.IO) {
            val plan = planExport(p) { source -> resolver.resolve(source) }
            (plan as? ExportPlan.Ready)?.slices.orEmpty()
        }
        previewSubtitleCues = withContext(Dispatchers.IO) {
            try { com.liverec.desktop.translate.mapSliceSubtitles(slices) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { message = "字幕读取失败：${e.message}"; emptyList() }
        }
        previewSlices = slices
        previewPlayer.setSlices(slices, p.durationMillis)
    }

    // 预览播放时把播放头跟着走，否则时间线与画面各走各的。
    LaunchedEffect(previewPlayer) {
        previewPlayer.positionMillis.collect { pos ->
            if (previewPlayer.playing.value) playheadMs = pos
        }
    }

    var isScrubbing by remember(projectId) { mutableStateOf(false) }
    fun seekTo(timeMs: Long) {
        // 用 project 的最新值，而不是外层的 `current`。
        // `seekTo` 会被捕进 `pointerInput` 闭包，拉长片段后闭包里的总时长还是旧的，
        // 于是点在拉长出来的那一段上会被夹回旧末尾 —— 表现就是「指针移不到拉长后的位置」。
        val total = project?.durationMillis ?: 0L
        playheadMs = timeMs.coerceIn(0L, total)
        previewPlayer.seekTo(playheadMs)
        resolvePlayheadSegment(project?.segments.orEmpty(), playheadMs)?.let { (index, _) ->
            selectedIndex = index
        }
    }

    fun beginTimelineScrub() {
        isScrubbing = true
        previewPlayer.beginScrub()
    }

    fun endTimelineScrub() {
        isScrubbing = false
        previewPlayer.endScrub()
    }

    var highlightSource by remember { mutableStateOf<ClipSegment.Video?>(null) }
    var highlightFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var highlightDir by remember { mutableStateOf<File?>(null) }
    highlightSource?.let { origin ->
        com.liverec.desktop.ui.components.HighlightAnalysisDialog(
            highlightFiles, highlightDir, onDismiss = { highlightSource = null },
            onAdd = { suggestion ->
                mutate { p -> p.copy(segments = p.segments + ClipSegment.Video(
                    id = java.util.UUID.randomUUID().toString(), source = origin.source,
                    range = ClipRange(suggestion.startMillis, suggestion.endMillis),
                )) }
                message = "已加入剪辑"
            },
        )
    }

    fun splitAtPlayhead() {
        val currentSegments = project?.segments.orEmpty()
        val located = resolvePlayheadSegment(currentSegments, playheadMs)
        val index = located?.first
        val target = index?.let { currentSegments.getOrNull(it) }
        val halves = located?.let { (_, offset) -> target?.let { splitSegment(it, offset) } }
        when {
            located == null -> message = "先把播放头点到要切开的位置"
            halves == null -> message = if (target is ClipSegment.Still) {
                "图片每段至少要 1 秒，播放头离两端都太近了"
            } else {
                "最少保留 $MIN_VIDEO_MILLIS 毫秒，播放头再挪开一点"
            }
            index != null -> {
                val (first, second) = halves
                mutate {
                    val list = it.segments.toMutableList()
                    list[index] = first
                    list.add(index + 1, second)
                    it.copy(segments = list)
                }
                selectedIndex = index + 1
            }
        }
    }

    fun deleteSelected() {
        val currentSegments = project?.segments.orEmpty()
        val idx = selectedIndex
        if (idx !in currentSegments.indices) return
        mutate { it.copy(segments = deleteSegment(it.segments, idx)) }
    }

    fun undoOnce() {
        val currentProject = project
        val previous = currentProject?.let { undo.undo(it) }
        if (previous != null) {
            project = previous
            dirty = true
            selectedIndex = selectedIndex.coerceIn(0, (previous.segments.size - 1).coerceAtLeast(0))
            playheadMs = playheadMs.coerceIn(0L, previous.durationMillis)
        }
    }

    fun redoOnce() {
        val currentProject = project
        val next = currentProject?.let { undo.redo(it) }
        if (next != null) {
            project = next
            dirty = true
            selectedIndex = selectedIndex.coerceIn(0, (next.segments.size - 1).coerceAtLeast(0))
            playheadMs = playheadMs.coerceIn(0L, next.durationMillis)
        }
    }

    fun handleShortcut(shortcut: EditorShortcut) {
        when (shortcut) {
            EditorShortcut.TOGGLE_PLAY -> previewPlayer.togglePlay()
            EditorShortcut.SPLIT -> splitAtPlayhead()
            EditorShortcut.DELETE -> deleteSelected()
            EditorShortcut.UNDO -> undoOnce()
            EditorShortcut.REDO -> redoOnce()
            EditorShortcut.NUDGE_LEFT -> seekTo(playheadMs - FRAME_STEP_MILLIS)
            EditorShortcut.NUDGE_RIGHT -> seekTo(playheadMs + FRAME_STEP_MILLIS)
            EditorShortcut.EXIT_TEXT_EDIT -> {
                focusManager.clearFocus()
                textEditing = false
                runCatching { editorFocus.requestFocus() }
            }
            EditorShortcut.BACK -> {
                if (subtitleAdjusting) {
                    draftSubtitleStyle = null
                    subtitleAdjusting = false
                } else {
                    flushIfDirty()
                    onBack()
                }
            }
        }
    }

    EditorTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EditorColors.Background)
                .focusRequester(editorFocus)
                .onFocusChanged { rootFocused = it.isFocused }
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (loading || project == null) return@onPreviewKeyEvent false
                    val shortcut = EditorShortcut.resolve(
                        key = event.key.toString(),
                        ctrl = event.isCtrlPressed,
                        shift = event.isShiftPressed,
                        textEditing = textEditing,
                    ) ?: return@onPreviewKeyEvent false
                    handleShortcut(shortcut)
                    true
                }
                .onGloballyPositioned {
                    editorRootOrigin = it.positionInRoot()
                    containerHeightPx = it.size.height.toFloat().coerceAtLeast(100f)
                },
        ) {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            // ── 顶栏 ──
            Row(
                modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                com.liverec.desktop.ui.components.AppTooltip(text = "返回剪辑列表") {
                    val backInteraction = remember { MutableInteractionSource() }
                    val backHovered by backInteraction.collectIsHoveredAsState()
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (backHovered) EditorColors.Raised else EditorColors.Panel)
                            .border(
                                width = 0.8.dp,
                                color = if (backHovered) EditorColors.Accent.copy(alpha = 0.50f) else EditorColors.Divider,
                                shape = RoundedCornerShape(9.dp),
                            )
                            .hoverable(backInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = backInteraction,
                                indication = null,
                                onClick = { flushIfDirty(); onBack() },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回剪辑列表",
                            tint = EditorColors.TextPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = current?.name ?: "剪辑",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = EditorColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = current?.let {
                            "${it.segments.size} 段 · ${Format.formatDuration(it.durationMillis)}"
                        } ?: "读取中…",
                        fontSize = 11.sp,
                        color = EditorColors.TextSecondary,
                        style = TabularNumberStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                ClipAiHighlightsAction(selectedSegment is ClipSegment.Video) {
                    val origin = selectedSegment as? ClipSegment.Video ?: return@ClipAiHighlightsAction
                    previewPlayer.pause()
                    scope.launch {
                        val material = withContext(Dispatchers.IO) { resolver.resolve(origin.source) }
                        if (material == null) { message = "素材不可用"; return@launch }
                        highlightFiles = material.parts.map { it.file }
                        highlightDir = if (origin.source.kind == ClipSourceKind.SESSION) highlightFiles.firstOrNull()?.parentFile else null
                        highlightSource = origin
                    }
                }
                DesktopSecondaryButton(
                    onClick = {
                        if (subtitleAdjusting) {
                            draftSubtitleStyle = null
                            subtitleAdjusting = false
                        } else {
                            draftSubtitleStyle = config.subtitleStyle
                            subtitleAdjusting = true
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Text(if (subtitleAdjusting) "收起字幕样式" else "字幕样式", fontSize = 12.sp)
                }
                DesktopPrimaryButton(
                    onClick = { exportNow() },
                    enabled = current != null && segments.isNotEmpty() && job?.phase != ExportPhase.RUNNING,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (job?.phase == ExportPhase.RUNNING) "导出中…" else "导出成片", fontSize = 12.sp)
                }
            }
            HorizontalDivider(color = EditorColors.Divider, thickness = 0.8.dp)
            Spacer(modifier = Modifier.height(8.dp))

            if (saveFailed) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(EditorColors.Danger.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = EditorColors.Danger,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "草稿保存失败，请检查磁盘空间或文件权限",
                        fontSize = 11.sp,
                        color = EditorColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { retrySave() }) {
                        Text("重试保存", color = EditorColors.Accent, fontSize = 11.sp)
                    }
                }
            }

            job?.let {
                ExportBanner(
                    phase = it.phase,
                    progress = it.progress,
                    message = it.message,
                    onCancel = { EditingExportController.cancel(it.id) },
                    onDismiss = { EditingExportController.dismiss(it.id) },
                )
            }

            message?.let { text ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(EditorColors.Danger.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = EditorColors.Danger,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = text,
                        fontSize = 11.sp,
                        color = EditorColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { message = null }) {
                        Text("知道了", color = EditorColors.Accent, fontSize = 11.sp)
                    }
                }
            }

            if (loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = EditorColors.Accent)
                }
            } else {
                // ── 工作区：素材 / 预览 / 属性（可水平拉伸调节宽度） ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(stageFraction)
                        .padding(horizontal = 12.dp)
                        .onGloballyPositioned { upperRowWidthPx = it.size.width.toFloat().coerceAtLeast(100f) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MaterialLibraryPanel(
                        items = materials,
                        loading = materialsLoading,
                        addedIds = addedMaterialIds(segments),
                        coverCache = coverCache,
                        onAdd = { addToEnd(it) },
                        onImport = { importFile(it) },
                        onDrag = { item, position -> dragGhost = item to position },
                        onDragEnd = { item, position ->
                            dragGhost = null
                            dropAt(item, position)
                        },
                        onDragCancel = { dragGhost = null },
                        modifier = Modifier.weight(materialWeight).fillMaxSize(),
                    )

                    VerticalSplitter(
                        onDelta = { dx ->
                            val (m, p) = shiftWeights(
                                left = materialWeight,
                                right = previewWeight,
                                delta = dx / upperRowWidthPx,
                                leftRange = 0.18f..0.60f,
                                rightRange = 0.20f..0.65f,
                            )
                            materialWeight = m
                            previewWeight = p
                        },
                    )

                    PreviewPanel(
                        subtitleCues = previewSubtitleCues,
                        subtitleStyle = activeSubtitleStyle,
                        subtitleAdjusting = subtitleAdjusting,
                        onSubtitlePositionChange = { xPct, yPct ->
                            draftSubtitleStyle = (draftSubtitleStyle ?: config.subtitleStyle)
                                .copy(posXPercent = xPct, posYPercent = yPct)
                                .sanitized()
                        },
                        frameFlow = previewPlayer.frame,
                        playing = previewPlaying,
                        label = selectedSegment?.let { "第 ${selectedIndex + 1} 段 · ${Format.formatDuration(it.durationMillis)}" }
                            ?: "加一段素材就能在这里预览",
                        playheadMs = playheadMs,
                        totalMs = current?.durationMillis ?: 0L,
                        hasContent = previewSlices.isNotEmpty(),
                        onTogglePlay = { previewPlayer.togglePlay() },
                        onSeek = { targetMs ->
                            if (!isScrubbing) beginTimelineScrub()
                            seekTo(targetMs)
                        },
                        onSeekFinished = { endTimelineScrub() },
                        modifier = Modifier.weight(previewWeight).fillMaxSize(),
                    )

                    VerticalSplitter(
                        onDelta = { dx ->
                            val (p, i) = shiftWeights(
                                left = previewWeight,
                                right = inspectorWeight,
                                delta = dx / upperRowWidthPx,
                                leftRange = 0.20f..0.65f,
                                rightRange = 0.15f..0.50f,
                            )
                            previewWeight = p
                            inspectorWeight = i
                        },
                    )

                    InspectorPanel(
                        segments = segments,
                        selectedIndex = selectedIndex,
                        materialLabel = selectedMaterialLabel,
                        onJumpTo = {
                            val currentSegments = project?.segments.orEmpty()
                            val idx = selectedIndex
                            if (idx in currentSegments.indices) {
                                seekTo(clipOffsetOf(currentSegments, idx))
                            }
                        },
                        onDelete = { deleteSelected() },
                        onTextEditingChange = { textEditing = it },
                        onStillDurationChange = { millis ->
                            mutate { currentProject ->
                                val idx = selectedIndex
                                val target = currentProject.segments.getOrNull(idx) as? ClipSegment.Still
                                    ?: return@mutate currentProject
                                val list = currentProject.segments.toMutableList()
                                list[idx] = resizeSegment(target, TrimEdge.RIGHT, millis - target.durationMillis)
                                currentProject.copy(segments = list)
                            }
                        },
                        modifier = Modifier.weight(inspectorWeight).fillMaxSize(),
                    )
                }

                // ── 上下工作台与时间线拉伸分隔条 ──
                HorizontalSplitter(
                    onDelta = { dy ->
                        stageFraction = clampStageFraction(
                            fraction = stageFraction + dy / containerHeightPx,
                            containerHeightPx = containerHeightPx,
                            minTimelinePx = minTimelinePx,
                        )
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )

                // ── 通栏时间线 ──
                TimelineView(
                    segments = segments,
                    selectedIndex = selectedIndex,
                    playheadMs = playheadMs,
                    pxPerSecond = pxPerSecond,
                    magnetEnabled = magnetEnabled,
                    canUndo = undo.canUndo,
                    canRedo = undo.canRedo,
                    canSplit = canSplitAt(segments, playheadMs),
                    segmentCovers = segmentCovers,
                    coverCache = coverCache,
                    danmakuTimestamps = danmakuTimestamps,
                    onSelect = { index ->
                        selectedIndex = index
                    },
                    onSeek = { seekTo(it) },
                    onScrubStart = { beginTimelineScrub() },
                    onScrubEnd = { endTimelineScrub() },
                    onMove = { from, to ->
                        mutate { it.copy(segments = reorderSegments(it.segments, from, to)) }
                        val updatedSegments = project?.segments.orEmpty()
                        if (to in updatedSegments.indices) {
                            selectedIndex = to
                            playheadMs = clipOffsetOf(updatedSegments, to)
                        }
                    },
                    onResizeStart = { if (resizeSnapshot == null) resizeSnapshot = project },
                    onResize = { index, edge, delta ->
                        val currentProject = project
                        val target = currentProject?.segments?.getOrNull(index)
                        if (currentProject != null && target != null) {
                            val updated = currentProject.segments.toMutableList()
                            val maxOut = (target as? ClipSegment.Video)
                                ?.let { sourceMaxDurations[it.source] }
                                ?: Long.MAX_VALUE
                            updated[index] = resizeSegment(target, edge, delta, maxOutMillis = maxOut)
                            project = currentProject.copy(
                                segments = updated,
                                updatedAtMillis = System.currentTimeMillis(),
                            )
                            dirty = true
                        }
                    },
                    onResizeEnd = {
                        // 只比 segments：`project` 每次都刷新了 updatedAtMillis，
                        // 拿整个对象比永远不相等，空操作也会入栈。
                        val snapshot = resizeSnapshot
                        if (snapshot != null && snapshot.segments != project?.segments) undo.push(snapshot)
                        resizeSnapshot = null
                    },
                    onZoomChange = { pxPerSecond = TimelineMetrics.pxPerSecondForZoom(it) },
                    onFit = { viewportPx ->
                        // 内容宽自带 240dp 尾部留白；拿它当视口宽去铺会自反放大，
                        // 所以这里用真正量到的可视宽，再扣掉那截留白。
                        val usable = (viewportPx - tailPaddingPx).coerceAtLeast(1f)
                        pxPerSecond = TimelineMetrics.fitPxPerSecond(
                            totalMillis = current?.durationMillis ?: 0L,
                            viewportPx = usable,
                        )
                    },
                    onToggleMagnet = { magnetEnabled = !magnetEnabled },
                    onSplit = { splitAtPlayhead() },
                    onDelete = { deleteSelected() },
                    onUndo = { undoOnce() },
                    onRedo = { redoOnce() },
                    onTrackBounds = { trackBounds = it },
                    onTrackScrollPx = { trackScrollPx = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f - stageFraction)
                        .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                )
            }
        }

        // 素材拖到轨道时的跟随卡片：挂在根 Overlay Box，才能悬浮覆盖侧栏、预览与时间线之上
        dragGhost?.let { (item, position) ->
            Column(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (position.x - editorRootOrigin.x + 12f).roundToInt(),
                            (position.y - editorRootOrigin.y + 12f).roundToInt(),
                        )
                    }
                    .width(96.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(EditorColors.Raised.copy(alpha = 0.92f))
                    .padding(6.dp),
            ) {
                Text(
                    text = item.title,
                    color = EditorColors.TextPrimary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }

        if (subtitleAdjusting) {
            com.liverec.desktop.ui.player.SubtitleStylePanel(
                style = activeSubtitleStyle,
                onChange = { draftSubtitleStyle = it },
                onSave = {
                    val savedStyle = (draftSubtitleStyle ?: config.subtitleStyle).sanitized()
                    MonitorHost.store.updateConfig { it.copy(subtitleStyle = savedStyle) }
                    draftSubtitleStyle = null
                    subtitleAdjusting = false
                },
                onCancel = {
                    draftSubtitleStyle = null
                    subtitleAdjusting = false
                },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}
}

@Composable
private fun ExportBanner(
    phase: ExportPhase,
    progress: Float,
    message: String?,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val (tint, title) = when (phase) {
        ExportPhase.RUNNING -> EditorColors.Accent to "正在导出成片"
        ExportPhase.COMPLETED -> EditorColors.ClipStroke to "导出完成"
        ExportPhase.FAILED -> EditorColors.Danger to "导出失败"
        ExportPhase.CANCELLED -> EditorColors.TextSecondary to "已取消"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(tint.copy(alpha = 0.10f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (phase == ExportPhase.RUNNING) {
                CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = tint)
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(text = title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${(progress * 100).toInt()}%",
                fontSize = 11.sp,
                color = EditorColors.TextSecondary,
                style = TabularNumberStyle,
            )
            if (phase == ExportPhase.RUNNING) {
                TextButton(onClick = onCancel) { Text("取消", color = EditorColors.Danger, fontSize = 11.sp) }
            } else {
                TextButton(onClick = onDismiss) { Text("收起", color = EditorColors.Accent, fontSize = 11.sp) }
            }
        }
        if (phase == ExportPhase.RUNNING) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = tint,
                trackColor = tint.copy(alpha = 0.15f),
            )
        }
        message?.let {
            Text(text = it, fontSize = 10.sp, color = EditorColors.TextSecondary)
        }
    }
}

private val ClipSource.refOrEmpty: String get() = ref

@Composable
internal fun ClipAiHighlightsAction(hasVideo: Boolean, onClick: () -> Unit) {
    val availability = com.liverec.desktop.analysis.AiHighlightsAvailability
    TextButton(enabled = availability.enabled && hasVideo,
        onClick = { if (availability.enabled && hasVideo) onClick() }) { Text(availability.actionLabel) }
}
