package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GppMaybe
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.sniffer.CapturedResource
import com.liverec.desktop.sniffer.ChannelsSnifferService
import com.liverec.desktop.sniffer.ChannelsSnifferUiState
import com.liverec.desktop.sniffer.SnifferCaptureScope
import com.liverec.desktop.sniffer.SnifferClassifier
import com.liverec.desktop.sniffer.SnifferDownloadManager
import com.liverec.desktop.sniffer.SnifferDownloadPhase
import com.liverec.desktop.sniffer.SnifferDownloadTask
import com.liverec.desktop.sniffer.SnifferImageRepository
import com.liverec.desktop.sniffer.SnifferPreviewSession
import com.liverec.desktop.sniffer.SnifferResourceKind
import com.liverec.desktop.sniffer.SnifferSizeFilter
import com.liverec.desktop.sniffer.WebPageSnifferEngine
import com.liverec.desktop.sniffer.WebPageSnifferService
import com.liverec.desktop.sniffer.WebPageSnifferUiState
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

enum class SnifferDialogTab(val label: String) {
    WEB_PAGE("指定网页"),
    LIVE_SNIFFER("实时嗅探"),
    DOWNLOAD_QUEUE("下载任务"),
    DIRECT_DOWNLOAD("粘贴直链"),
}

private data class SnifferLightboxRequest(
    val images: List<CapturedResource>,
    val initialIndex: Int,
    val thumbnails: Map<String, ImageBitmap>,
    val extraLocalFiles: Map<String, File> = emptyMap(),
)

private data class SnifferMediaPreviewRequest(
    val resource: CapturedResource,
    val localFile: File?,
)

private val SnifferDownloadTask.isActive: Boolean
    get() = phase == SnifferDownloadPhase.QUEUED || phase == SnifferDownloadPhase.RUNNING

/**
 * 全能资源嗅探工作台弹窗：
 *
 * - 「指定网页」：粘贴任意单个网页网址，调用本机 Edge/Chrome 隔离会话只抓这一页的视频/音频/图片/直播流/文件
 *   （零系统代理修改、零证书安装、支持静默自动滚屏或独立窗口边登录边抓）；
 * - 「实时嗅探」：本地选择性代理监听，专治电脑版微信视频号直播等无法粘贴网址的场景，也支持全网资源抓包；
 * - 「下载任务」：双通道并发队列（直播流走 FFmpeg 分片 MP4 无损存盘，其余走原生 HTTP 直下并安全透传防盗链头）；
 * - 「粘贴直链」：自动探测任意终端资源 URL 的真实类型与文件名并直接入队下载。
 */
@Composable
fun ResourceSnifferDialog(
    onDismissRequest: () -> Unit,
    onPlayDownloaded: ((File) -> Unit)? = null,
    onStartChannelsRecord: ((url: String, displayName: String?) -> Unit)? = null,
    initialTab: SnifferDialogTab = SnifferDialogTab.WEB_PAGE,
) {
    val coroutineScope = rememberCoroutineScope()
    val downloadManager = SnifferDownloadManager.shared

    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }

    val webPageState by WebPageSnifferService.state.collectAsState()
    val webPageThumbnails by WebPageSnifferService.thumbnails.collectAsState()
    val snifferState by ChannelsSnifferService.state.collectAsState()
    val proxyThumbnails by ChannelsSnifferService.thumbnails.collectAsState()
    val downloadTasks by downloadManager.tasks.collectAsState()
    val customSaveDir by downloadManager.customSaveDir.collectAsState()

    // --- 指定网页输入与过滤状态 ---
    var webPageUrlInput by remember { mutableStateOf(webPageState.activeUrl) }
    var webSelectedKind by remember { mutableStateOf<SnifferResourceKind?>(null) }
    var webSizeFilter by remember { mutableStateOf(SnifferSizeFilter.KB_20) }
    var webSearchQuery by remember { mutableStateOf("") }
    var webSelectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    // --- 实时代理嗅探过滤与勾选状态 ---
    var liveSelectedKind by remember { mutableStateOf<SnifferResourceKind?>(null) }
    var liveSizeFilter by remember { mutableStateOf(SnifferSizeFilter.KB_20) }
    var liveSearchQuery by remember { mutableStateOf("") }
    var liveSelectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    var customAnchorName by remember { mutableStateOf("") }
    var toastFeedback by remember { mutableStateOf<String?>(null) }

    // --- 内置预览浮层状态（打开预览时保持嗅探弹窗存活，关闭预览立即回到原位） ---
    var lightboxRequest by remember { mutableStateOf<SnifferLightboxRequest?>(null) }
    var mediaPreviewRequest by remember { mutableStateOf<SnifferMediaPreviewRequest?>(null) }
    val previewFeedback = remember(lightboxRequest, mediaPreviewRequest) { SnifferPreviewActionFeedback() }

    // --- 粘贴直链状态 ---
    var urlInput by remember { mutableStateOf("") }
    var isProbing by remember { mutableStateOf(false) }
    var probedUrl by remember { mutableStateOf<String?>(null) }
    var probedResource by remember { mutableStateOf<CapturedResource?>(null) }
    var probeMessage by remember { mutableStateOf<String?>(null) }
    var probeIsError by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        ChannelsSnifferService.refreshCertStatus()
        WebPageSnifferService.refreshBrowserStatus()
    }

    LaunchedEffect(webPageState.resources) {
        val valid = webPageState.resources.mapTo(HashSet()) { it.dedupKey }
        if (webSelectedKeys.any { it !in valid }) {
            webSelectedKeys = webSelectedKeys.filterTo(HashSet()) { it in valid }
        }
    }

    LaunchedEffect(snifferState.resources) {
        val valid = snifferState.resources.mapTo(HashSet()) { it.dedupKey }
        if (liveSelectedKeys.any { it !in valid }) {
            liveSelectedKeys = liveSelectedKeys.filterTo(HashSet()) { it in valid }
        }
    }

    LaunchedEffect(toastFeedback) {
        if (toastFeedback != null) {
            delay(2500L)
            toastFeedback = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            // 关闭弹窗时强制停止代理监听与单页隔离浏览器会话（已入队的下载任务可在后台继续）
            ChannelsSnifferService.stopListening()
            WebPageSnifferService.stopSniff()
        }
    }

    val activeTaskCount = remember(downloadTasks) { downloadTasks.count { it.isActive } }
    val finishedTaskCount = downloadTasks.size - activeTaskCount
    val downloadingDedupKeys = remember(downloadTasks) {
        downloadTasks.filter { it.isActive }.mapTo(HashSet()) { it.resource.dedupKey }
    }
    val effectiveSaveRoot = remember(customSaveDir) { downloadManager.effectiveRootDir() }

    val taskByDedupKey = remember(downloadTasks) {
        val map = HashMap<String, SnifferDownloadTask>(downloadTasks.size)
        for (t in downloadTasks) {
            map.putIfAbsent(t.resource.dedupKey, t)
        }
        map
    }

    val completedFilesByDedupKey = remember(downloadTasks) {
        val map = HashMap<String, File>()
        for (t in downloadTasks) {
            if (t.phase == SnifferDownloadPhase.COMPLETED) {
                val file = t.outputFile?.takeIf { it.isFile }
                if (file != null) {
                    map.putIfAbsent(t.resource.dedupKey, file)
                }
            }
        }
        map
    }

    fun copyResourceUrl(resource: CapturedResource, fromPreview: Boolean = false) {
        val copied = runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(resource.url), null)
        }.isSuccess
        val message = if (copied) "已复制" else "复制失败，请重试"
        toastFeedback = if (copied) "$message ${resource.formatBadge} 链接" else message
        if (fromPreview) previewFeedback.show(resource.dedupKey, message)
    }

    fun enqueuePreviewDownload(resource: CapturedResource) {
        // 点击时读队列的最新状态，覆盖双击快于界面刷新的情况。
        val alreadyQueued = downloadManager.tasks.value.any { it.isActive && it.resource.dedupKey == resource.dedupKey }
        val message = if (alreadyQueued) {
            "已在下载队列中"
        } else {
            downloadManager.enqueue(resource)
            "已加入下载队列"
        }
        toastFeedback = if (alreadyQueued) message else "$message：${resource.suggestedFilename}"
        previewFeedback.show(resource.dedupKey, message)
    }

    fun openImagePreview(
        imageList: List<CapturedResource>,
        target: CapturedResource,
        thumbs: Map<String, ImageBitmap>,
        explicitFile: File? = null,
    ) {
        val frozen = imageList.toList().ifEmpty { listOf(target) }
        val idx = frozen.indexOfFirst { it.dedupKey == target.dedupKey }.coerceAtLeast(0)
        val extra = explicitFile?.takeIf { it.isFile }?.let { mapOf(target.dedupKey to it) } ?: emptyMap()
        mediaPreviewRequest = null
        lightboxRequest = SnifferLightboxRequest(
            images = frozen,
            initialIndex = idx,
            thumbnails = thumbs,
            extraLocalFiles = extra,
        )
    }

    fun openMediaPreview(resource: CapturedResource, explicitFile: File? = null) {
        val local = explicitFile?.takeIf { it.isFile } ?: completedFilesByDedupKey[resource.dedupKey]
        lightboxRequest = null
        mediaPreviewRequest = SnifferMediaPreviewRequest(resource = resource, localFile = local)
    }

    fun chooseSaveDirectory() {
        val curDir = effectiveSaveRoot
        SwingUtilities.invokeLater {
            val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
            val chooser = JFileChooser().apply {
                dialogTitle = "选择嗅探资源保存目录"
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                isAcceptAllFileFilterUsed = false
                if (curDir.exists()) {
                    currentDirectory = curDir
                } else if (curDir.parentFile?.exists() == true) {
                    currentDirectory = curDir.parentFile
                }
            }
            if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) {
                chooser.selectedFile?.let { picked ->
                    downloadManager.setCustomSaveDir(picked)
                    toastFeedback = "保存目录已设为：${picked.absolutePath}"
                }
            }
        }
    }

    fun enqueueDirectUrlAndSwitch() {
        val target = urlInput.trim()
        if (target.isBlank()) {
            probeMessage = "请先粘贴要下载的视频、音频、图片、文件或直播流链接"
            probeIsError = true
            return
        }
        val cached = probedResource?.takeIf { probedUrl == target }
        if (cached != null) {
            downloadManager.enqueue(cached)
            toastFeedback = "已加入下载队列：${cached.suggestedFilename}"
            activeTab = SnifferDialogTab.DOWNLOAD_QUEUE
            return
        }
        isProbing = true
        probeMessage = null
        probeIsError = false
        coroutineScope.launch {
            val (res, msg) = downloadManager.probeUrl(target)
            isProbing = false
            if (res != null) {
                probedUrl = target
                probedResource = res
                probeMessage = msg
                probeIsError = false
                downloadManager.enqueue(res)
                toastFeedback = "已加入下载队列：${res.suggestedFilename}"
                activeTab = SnifferDialogTab.DOWNLOAD_QUEUE
            } else {
                probedResource = null
                probeMessage = msg
                probeIsError = true
            }
        }
    }

    fun handleBatchDownload(batch: List<CapturedResource>, clearSelection: () -> Unit) {
        val deduped = batch.filter { res ->
            val existing = taskByDedupKey[res.dedupKey]
            existing == null || (existing.phase != SnifferDownloadPhase.QUEUED && existing.phase != SnifferDownloadPhase.RUNNING)
        }
        if (deduped.isEmpty()) {
            toastFeedback = "所选资源均已在下载队列中"
            return
        }
        if (deduped.any { it.kind == SnifferResourceKind.LIVE }) {
            ChannelsSnifferService.stopListening()
        }
        downloadManager.enqueueBatch(deduped)
        clearSelection()
        val skipped = batch.size - deduped.size
        toastFeedback = if (skipped > 0) {
            "已批量加入 ${deduped.size} 项（已跳过 $skipped 项下载中任务）"
        } else {
            "已批量加入 ${deduped.size} 项到下载队列（可在「下载任务」查看进度）"
        }
    }

    fun handleRecordLive(resource: CapturedResource) {
        ChannelsSnifferService.stopListening()
        WebPageSnifferService.stopSniff()
        val handler = onStartChannelsRecord
        if (handler != null) {
            handler(resource.url, customAnchorName.trim().takeIf { it.isNotBlank() })
            onDismissRequest()
        } else {
            downloadManager.enqueue(resource)
            activeTab = SnifferDialogTab.DOWNLOAD_QUEUE
        }
    }

    fun handleOpenDownloadedDir(file: File) {
        val targetDir = file.parentFile ?: file
        if (targetDir.exists()) {
            DesktopUtils.openDirectory(targetDir)
        } else {
            toastFeedback = "目标文件已被移动或删除，已打开嗅探根目录"
            DesktopUtils.openDirectory(effectiveSaveRoot, createIfMissing = true)
        }
    }

    val anySniffRunning = snifferState.running || webPageState.running

    DesktopModalDialog(
        onDismissRequest = {
            when {
                lightboxRequest != null -> lightboxRequest = null
                mediaPreviewRequest != null -> mediaPreviewRequest = null
                else -> {
                    ChannelsSnifferService.stopListening()
                    WebPageSnifferService.stopSniff()
                    onDismissRequest()
                }
            }
        },
        title = "全能资源嗅探工作台",
        subtitle = "支持「指定单个网页」零代理精准抓包，也保留「实时嗅探」供电脑版微信视频号直播一键抓流开录",
        width = 960.dp,
        maxHeight = 680.dp,
        showCloseButton = true,
        dismissOnClickOutside = !anySniffRunning && lightboxRequest == null && mediaPreviewRequest == null,
        extraFooterStart = {
            AppTooltip("当前保存根目录：${effectiveSaveRoot.absolutePath}") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .widthIn(max = 300.dp)
                        .clip(AppDimens.RadiusControl)
                        .background(AppleColors.SurfaceElevated)
                        .border(0.7.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = AppleColors.LabelSecondary,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = effectiveSaveRoot.absolutePath,
                        fontSize = 11.sp,
                        color = AppleColors.LabelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            DesktopGhostButton(
                onClick = { chooseSaveDirectory() },
                modifier = Modifier.height(28.dp),
                contentPadding = PaddingValues(horizontal = 9.dp),
            ) {
                Text("更改目录", fontSize = 11.5.sp)
            }
            if (customSaveDir != null) {
                DesktopGhostButton(
                    onClick = {
                        downloadManager.setCustomSaveDir(null)
                        toastFeedback = "已恢复默认分类保存目录"
                    },
                    modifier = Modifier.height(28.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("默认", fontSize = 11.sp, color = AppleColors.LabelTertiary)
                }
            }
            DesktopGhostButton(
                onClick = { DesktopUtils.openDirectory(effectiveSaveRoot, createIfMissing = true) },
                modifier = Modifier.height(28.dp),
                contentPadding = PaddingValues(horizontal = 9.dp),
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("打开目录", fontSize = 11.5.sp)
            }
        },
        dismissButton = {
            DesktopSecondaryButton(
                onClick = {
                    ChannelsSnifferService.stopListening()
                    WebPageSnifferService.stopSniff()
                    onDismissRequest()
                },
            ) { Text("关闭") }
        },
        confirmButton = {
            when (activeTab) {
                SnifferDialogTab.WEB_PAGE -> {
                    if (webPageState.running) {
                        DesktopDangerPrimaryButton(
                            onClick = { WebPageSnifferService.stopSniff() },
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("停止网页嗅探")
                        }
                    } else {
                        DesktopPrimaryButton(
                            onClick = {
                                WebPageSnifferService.startSniff(
                                    rawUrl = webPageUrlInput,
                                    showWindow = webPageState.showWindow,
                                )
                            },
                            enabled = webPageUrlInput.isNotBlank() && !webPageState.clearingProfile,
                        ) {
                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (webPageState.showWindow) "打开窗口并嗅探" else "开始抓取此网页")
                        }
                    }
                }
                SnifferDialogTab.LIVE_SNIFFER -> {
                    if (snifferState.running) {
                        DesktopDangerPrimaryButton(
                            onClick = { ChannelsSnifferService.stopListening() },
                            enabled = !snifferState.busy,
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("停止嗅探并恢复代理")
                        }
                    } else {
                        DesktopPrimaryButton(
                            onClick = {
                                WebPageSnifferService.stopSniff()
                                ChannelsSnifferService.startListening(snifferState.captureScope)
                            },
                            enabled = !snifferState.busy,
                        ) {
                            Icon(Icons.Default.WifiTethering, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (snifferState.busy) "启动中…" else "开始实时嗅探")
                        }
                    }
                }
                SnifferDialogTab.DOWNLOAD_QUEUE -> {
                    if (activeTaskCount > 0) {
                        DesktopDangerPrimaryButton(
                            onClick = { downloadManager.cancelAll() },
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("取消全部进行中")
                        }
                    } else if (finishedTaskCount > 0) {
                        DesktopSecondaryButton(
                            onClick = { downloadManager.clearFinished() },
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("清理已完成")
                        }
                    }
                }
                SnifferDialogTab.DIRECT_DOWNLOAD -> {
                    DesktopPrimaryButton(
                        onClick = { enqueueDirectUrlAndSwitch() },
                        enabled = !isProbing && urlInput.isNotBlank(),
                    ) {
                        if (isProbing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = LocalContentColor.current,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("探测并入队…")
                        } else {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("加入下载队列")
                        }
                    }
                }
            }
        },
    ) {
        // 顶部工作区导航条：左 4 Tab，右按当前模式展示专属控制项
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            SnifferDialogTab.entries.forEach { tab ->
                val tabLabel = when (tab) {
                    SnifferDialogTab.WEB_PAGE -> if (webPageState.resources.isNotEmpty()) {
                        "${tab.label} (${webPageState.resources.size})"
                    } else tab.label
                    SnifferDialogTab.LIVE_SNIFFER -> if (snifferState.resources.isNotEmpty()) {
                        "${tab.label} (${snifferState.resources.size})"
                    } else tab.label
                    SnifferDialogTab.DOWNLOAD_QUEUE -> when {
                        activeTaskCount > 0 -> "${tab.label} ($activeTaskCount)"
                        downloadTasks.isNotEmpty() -> "${tab.label} (${downloadTasks.size})"
                        else -> tab.label
                    }
                    SnifferDialogTab.DIRECT_DOWNLOAD -> tab.label
                }
                DesktopFilterPill(
                    selected = activeTab == tab,
                    onClick = { activeTab = tab },
                    label = tabLabel,
                )
            }

            Spacer(Modifier.weight(1f))

            when (activeTab) {
                SnifferDialogTab.WEB_PAGE -> {
                    if (webPageState.running) {
                        LiveStatusPill(label = if (webPageState.showWindow) "窗口抓包中" else "单页抓包中")
                    }
                    DesktopSegmentedControl(
                        options = listOf(false, true),
                        selected = webPageState.showWindow,
                        labelFor = { show -> if (show) "弹窗浏览" else "静默抓包" },
                        onSelect = { show ->
                            if (!webPageState.running && !webPageState.clearingProfile) {
                                WebPageSnifferService.setShowWindow(show)
                            }
                        },
                        slotWidth = 76.dp,
                        enabled = !webPageState.running && !webPageState.clearingProfile,
                    )
                    AppTooltip("清理单页嗅探独立浏览器的登录态与缓存（不影响你日常使用的浏览器）") {
                        DesktopGhostButton(
                            onClick = { WebPageSnifferService.clearBrowserProfile() },
                            enabled = !webPageState.running && !webPageState.clearingProfile,
                            modifier = Modifier.height(30.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Text(
                                text = if (webPageState.clearingProfile) "清理中…" else "清登录态",
                                fontSize = 11.sp,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                    }
                }
                SnifferDialogTab.LIVE_SNIFFER -> {
                    if (snifferState.running) {
                        LiveStatusPill(label = "嗅探中 :${snifferState.listenPort}")
                    } else if (webPageState.running) {
                        LiveStatusPill(label = "单页抓包中")
                    }
                    DesktopSegmentedControl(
                        options = SnifferCaptureScope.entries,
                        selected = snifferState.captureScope,
                        labelFor = { it.label },
                        onSelect = { scope ->
                            if (!snifferState.busy && scope != snifferState.captureScope) {
                                ChannelsSnifferService.setCaptureScope(scope)
                            }
                        },
                        slotWidth = 92.dp,
                    )
                    CertificateStatusButton(
                        caInstalled = snifferState.caInstalled,
                        busy = snifferState.certBusy,
                        onInstall = { ChannelsSnifferService.installCertificate() },
                        onUninstall = { ChannelsSnifferService.uninstallCertificate() },
                    )
                }
                else -> {
                    if (snifferState.running) {
                        LiveStatusPill(label = "代理嗅探中 :${snifferState.listenPort}")
                    } else if (webPageState.running) {
                        LiveStatusPill(label = "单页抓包中")
                    }
                }
            }
        }

        AnimatedContent(
            targetState = activeTab,
            transitionSpec = {
                AppMotion.tabFadeSpec(direction = targetState.ordinal.compareTo(initialState.ordinal))
            },
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            label = "sniffer_dialog_tab_transition",
        ) { tab ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (tab) {
                    SnifferDialogTab.WEB_PAGE -> {
                        WebPageSnifferTabBody(
                            state = webPageState,
                            urlInput = webPageUrlInput,
                            onUrlInputChange = {
                                webPageUrlInput = it.replace("\r", "").replace("\n", "")
                                WebPageSnifferService.clearError()
                            },
                            onSubmitUrl = {
                                if (!webPageState.running && !webPageState.clearingProfile && webPageUrlInput.isNotBlank()) {
                                    WebPageSnifferService.startSniff(
                                        rawUrl = webPageUrlInput,
                                        showWindow = webPageState.showWindow,
                                    )
                                }
                            },
                            onLoginAndResniff = {
                                if (!webPageState.running && !webPageState.clearingProfile && webPageUrlInput.isNotBlank()) {
                                    WebPageSnifferService.loginAndResniff(webPageUrlInput)
                                }
                            },
                            onPasteClipboard = {
                                val raw = runCatching {
                                    Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
                                }.getOrNull()?.trim()
                                val extracted = raw?.let { WebPageSnifferEngine.extractFirstHttpUrl(it) }
                                if (extracted != null) {
                                    webPageUrlInput = extracted
                                    WebPageSnifferService.clearError()
                                } else if (!raw.isNullOrBlank()) {
                                    webPageUrlInput = raw.replace("\r", " ").replace("\n", " ").trim()
                                    toastFeedback = "未从剪贴板识别到标准 http(s) 链接，请核对网址"
                                } else {
                                    toastFeedback = "剪贴板中没有文本网址"
                                }
                            },
                            thumbnails = webPageThumbnails,
                            taskByDedupKey = taskByDedupKey,
                            selectedKind = webSelectedKind,
                            onSelectKind = { webSelectedKind = it },
                            sizeFilter = webSizeFilter,
                            onSelectSizeFilter = { webSizeFilter = it },
                            searchQuery = webSearchQuery,
                            onSearchQueryChange = { webSearchQuery = it },
                            selectedKeys = webSelectedKeys,
                            onSelectedKeysChange = { webSelectedKeys = it },
                            customAnchorName = customAnchorName,
                            onAnchorNameChange = { customAnchorName = it },
                            toastFeedback = toastFeedback,
                            onClearList = {
                                WebPageSnifferService.clearCaptured()
                                webSelectedKeys = emptySet()
                            },
                            onRecordLive = ::handleRecordLive,
                            onDownloadResource = { resource, jumpToQueue ->
                                downloadManager.enqueue(resource)
                                toastFeedback = "已加入下载队列：${resource.suggestedFilename}"
                                if (jumpToQueue) activeTab = SnifferDialogTab.DOWNLOAD_QUEUE
                            },
                            onBatchDownload = { batch ->
                                handleBatchDownload(batch) { webSelectedKeys = emptySet() }
                            },
                            onCopyUrl = { copyResourceUrl(it) },
                            onOpenDownloadedDir = ::handleOpenDownloadedDir,
                            onPreviewImage = { imageList, target ->
                                openImagePreview(imageList, target, webPageThumbnails)
                            },
                            onPreviewMedia = { resource ->
                                openMediaPreview(resource)
                            },
                        )
                    }

                    SnifferDialogTab.LIVE_SNIFFER -> {
                        LiveSnifferTabBody(
                            state = snifferState,
                            thumbnails = proxyThumbnails,
                            taskByDedupKey = taskByDedupKey,
                            selectedKind = liveSelectedKind,
                            onSelectKind = { liveSelectedKind = it },
                            sizeFilter = liveSizeFilter,
                            onSelectSizeFilter = { liveSizeFilter = it },
                            searchQuery = liveSearchQuery,
                            onSearchQueryChange = { liveSearchQuery = it },
                            selectedKeys = liveSelectedKeys,
                            onSelectedKeysChange = { liveSelectedKeys = it },
                            customAnchorName = customAnchorName,
                            onAnchorNameChange = { customAnchorName = it },
                            toastFeedback = toastFeedback,
                            onClearList = {
                                ChannelsSnifferService.clearCaptured()
                                liveSelectedKeys = emptySet()
                            },
                            onRecordLive = ::handleRecordLive,
                            onDownloadResource = { resource, jumpToQueue ->
                                if (resource.kind == SnifferResourceKind.LIVE) {
                                    ChannelsSnifferService.stopListening()
                                }
                                downloadManager.enqueue(resource)
                                toastFeedback = "已加入下载队列：${resource.suggestedFilename}"
                                if (jumpToQueue) activeTab = SnifferDialogTab.DOWNLOAD_QUEUE
                            },
                            onBatchDownload = { batch ->
                                handleBatchDownload(batch) { liveSelectedKeys = emptySet() }
                            },
                            onCopyUrl = { copyResourceUrl(it) },
                            onOpenDownloadedDir = ::handleOpenDownloadedDir,
                            onPreviewImage = { imageList, target ->
                                openImagePreview(imageList, target, proxyThumbnails)
                            },
                            onPreviewMedia = { resource ->
                                openMediaPreview(resource)
                            },
                        )
                    }

                    SnifferDialogTab.DOWNLOAD_QUEUE -> {
                        DownloadQueueTabBody(
                            tasks = downloadTasks,
                            effectiveSaveRoot = effectiveSaveRoot,
                            onStopAndSaveLive = { downloadManager.stopAndSaveLive(it) },
                            onCancelTask = { downloadManager.cancel(it) },
                            onRetryTask = { downloadManager.retry(it) },
                            onPlayDownloaded = { file ->
                                if (onPlayDownloaded != null) {
                                    ChannelsSnifferService.stopListening()
                                    WebPageSnifferService.stopSniff()
                                    onPlayDownloaded(file)
                                    onDismissRequest()
                                } else {
                                    DesktopUtils.openFile(file)
                                }
                            },
                            onOpenFile = { DesktopUtils.openFile(it) },
                            onOpenDir = { DesktopUtils.openDirectory(it, createIfMissing = true) },
                            onPreviewImage = { resource, file ->
                                openImagePreview(
                                    imageList = listOf(resource),
                                    target = resource,
                                    thumbs = webPageThumbnails + proxyThumbnails,
                                    explicitFile = file,
                                )
                            },
                            onPreviewMedia = { resource, file ->
                                openMediaPreview(resource, explicitFile = file)
                            },
                        )
                    }

                    SnifferDialogTab.DIRECT_DOWNLOAD -> {
                        DirectDownloadTabBody(
                            urlInput = urlInput,
                            onUrlChange = {
                                urlInput = it
                                probeIsError = false
                                if (probedUrl != it.trim()) {
                                    probedResource = null
                                    probeMessage = null
                                }
                            },
                            isProbing = isProbing,
                            probedResource = probedResource,
                            probeMessage = probeMessage,
                            probeIsError = probeIsError,
                            onProbe = {
                                val target = urlInput.trim()
                                if (target.isBlank()) {
                                    probeMessage = "请输入待探测的 HTTP / HTTPS 链接"
                                    probeIsError = true
                                    return@DirectDownloadTabBody
                                }
                                isProbing = true
                                probeMessage = null
                                probeIsError = false
                                coroutineScope.launch {
                                    val (res, msg) = downloadManager.probeUrl(target)
                                    isProbing = false
                                    probedUrl = target
                                    probedResource = res
                                    probeMessage = msg
                                    probeIsError = res == null
                                }
                            },
                            onPreviewProbed = { resource ->
                                if (resource.kind == SnifferResourceKind.IMAGE) {
                                    openImagePreview(listOf(resource), resource, emptyMap())
                                } else if (SnifferPreviewSession.isMediaPreviewable(resource.kind)) {
                                    openMediaPreview(resource)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    lightboxRequest?.let { req ->
        SnifferImageLightboxDialog(
            images = req.images,
            initialIndex = req.initialIndex,
            preCapturedThumbnails = req.thumbnails,
            localFilesByDedupKey = if (req.extraLocalFiles.isEmpty()) {
                completedFilesByDedupKey
            } else {
                completedFilesByDedupKey + req.extraLocalFiles
            },
            onDismissRequest = { lightboxRequest = null },
            onCopyUrl = { copyResourceUrl(it, fromPreview = true) },
            onDownload = { enqueuePreviewDownload(it) },
            downloadingDedupKeys = downloadingDedupKeys,
            actionFeedback = previewFeedback,
        )
    }

    mediaPreviewRequest?.let { req ->
        SnifferMediaPreviewDialog(
            resource = req.resource,
            localFile = req.localFile,
            onDismissRequest = { mediaPreviewRequest = null },
            onCopyUrl = { copyResourceUrl(it, fromPreview = true) },
            onDownload = { enqueuePreviewDownload(it) },
            isDownloading = req.resource.dedupKey in downloadingDedupKeys,
            actionFeedback = previewFeedback,
            onOpenFullPlayer = onPlayDownloaded?.let { playCb ->
                { file ->
                    mediaPreviewRequest = null
                    ChannelsSnifferService.stopListening()
                    WebPageSnifferService.stopSniff()
                    playCb(file)
                    onDismissRequest()
                }
            },
            onOpenDir = ::handleOpenDownloadedDir,
        )
    }
}

@Composable
private fun LiveStatusPill(label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(CircleShape)
            .background(AppleColors.AccentSoft)
            .border(0.7.dp, AppleColors.Accent.copy(alpha = 0.35f), CircleShape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        PulsingDot(color = AppleColors.Accent, size = 6.dp, pulsing = true)
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            style = TabularNumberStyle,
            color = AppleColors.Accent,
        )
    }
}

@Composable
private fun CertificateStatusButton(
    caInstalled: Boolean,
    busy: Boolean,
    onInstall: () -> Unit,
    onUninstall: () -> Unit,
) {
    val isDark = AppleColors.isDark
    if (caInstalled) {
        AppTooltip("本机抓流根证书已受信任，点击可随时卸载") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .height(30.dp)
                    .clip(CircleShape)
                    .background(AppleColors.SurfaceElevated)
                    .border(0.7.dp, AppleColors.HairlineBorder, CircleShape)
                    .pointerHoverIcon(if (!busy) PointerIcon.Hand else PointerIcon.Default)
                    .clickable(enabled = !busy, role = Role.Button, onClick = onUninstall)
                    .padding(horizontal = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = AppleColors.SuccessText,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (busy) "处理中…" else "证书已信任",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.LabelSecondary,
                )
            }
        }
    } else {
        AppTooltip("首次嗅探 HTTPS 视频/图片/视频号需信任本机自签根证书（免管理员权限，私钥仅存本机，随时可卸载）") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .height(30.dp)
                    .clip(CircleShape)
                    .background(AppleColors.SystemOrange.copy(alpha = if (isDark) 0.16f else 0.12f))
                    .border(0.8.dp, AppleColors.SystemOrange.copy(alpha = 0.48f), CircleShape)
                    .pointerHoverIcon(if (!busy) PointerIcon.Hand else PointerIcon.Default)
                    .clickable(enabled = !busy, role = Role.Button, onClick = onInstall)
                    .padding(horizontal = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.GppMaybe,
                    contentDescription = null,
                    tint = AppleColors.SystemOrange,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (busy) "安装中…" else "安装本机证书",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.WarningText,
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.WebPageSnifferTabBody(
    state: WebPageSnifferUiState,
    urlInput: String,
    onUrlInputChange: (String) -> Unit,
    onSubmitUrl: () -> Unit,
    onLoginAndResniff: () -> Unit,
    onPasteClipboard: () -> Unit,
    thumbnails: Map<String, ImageBitmap>,
    taskByDedupKey: Map<String, SnifferDownloadTask>,
    selectedKind: SnifferResourceKind?,
    onSelectKind: (SnifferResourceKind?) -> Unit,
    sizeFilter: SnifferSizeFilter,
    onSelectSizeFilter: (SnifferSizeFilter) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedKeys: Set<String>,
    onSelectedKeysChange: (Set<String>) -> Unit,
    customAnchorName: String,
    onAnchorNameChange: (String) -> Unit,
    toastFeedback: String?,
    onClearList: () -> Unit,
    onRecordLive: (CapturedResource) -> Unit,
    onDownloadResource: (CapturedResource, Boolean) -> Unit,
    onBatchDownload: (List<CapturedResource>) -> Unit,
    onCopyUrl: (CapturedResource) -> Unit,
    onOpenDownloadedDir: (File) -> Unit,
    onPreviewImage: (List<CapturedResource>, CapturedResource) -> Unit,
    onPreviewMedia: (CapturedResource) -> Unit,
) {
    // 1. 目标网页地址输入条（粘贴网址 -> 只抓此页）
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DesktopTextField(
            value = urlInput,
            onValueChange = onUrlInputChange,
            placeholder = "粘贴目标网页链接，例如 https://space.bilibili.com/1366321010/dynamic（只抓此页，不改系统代理）",
            singleLine = true,
            enabled = !state.running && !state.clearingProfile,
            modifier = Modifier
                .weight(1f)
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && (ev.key == Key.Enter || ev.key == Key.NumPadEnter)) {
                        onSubmitUrl()
                        true
                    } else false
                },
        )
        AppTooltip("从剪贴板一键粘贴网址") {
            DesktopSecondaryButton(
                onClick = onPasteClipboard,
                enabled = !state.running && !state.clearingProfile,
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("粘贴", fontSize = 11.5.sp)
            }
        }
        AppTooltip("在独立窗口打开目标网页完成登录或手动切换 1080P/4K，关闭窗口后将自动用最新登录态重抓") {
            DesktopSecondaryButton(
                onClick = onLoginAndResniff,
                enabled = urlInput.isNotBlank() && !state.running && !state.clearingProfile,
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("弹窗登录并重抓", fontSize = 11.5.sp)
            }
        }
    }

    // 2. 状态提示条（即时 toast 反馈优先显示，避免被陈旧错误横幅长期遮挡）
    val engineSummary = state.detectedBrowserName?.let { "$it 隔离引擎就绪" } ?: "静态 HTML 兜底模式"
    val bannerText = when {
        toastFeedback != null -> toastFeedback
        state.errorMessage != null -> state.errorMessage
        !state.statusMessage.isNullOrBlank() -> state.statusMessage
        state.showWindow -> "$engineSummary · 「弹窗浏览」将打开独立浏览器窗口，适合 B 站动态/小红书等需登录、滑块或手动点播放的网页"
        else -> "$engineSummary · 「静默抓包」不改系统代理、不装证书、不混入其他标签流量；视频号请切「实时嗅探」"
    }
    SnifferStatusBanner(
        text = bannerText,
        isError = toastFeedback == null && state.errorMessage != null,
        isToast = toastFeedback != null,
        isWarn = false,
    )

    val authHint = state.authStatusHint?.takeIf { it.isNotBlank() }
    if (authHint != null) {
        SnifferAuthStatusBar(
            hint = authHint,
            isGuest = state.isGuestSession,
            showLoginAction = state.isGuestSession && urlInput.isNotBlank() && !state.running && !state.clearingProfile,
            onLoginAndResniff = onLoginAndResniff,
        )
    }

    // 3. 统一的分类筛选、搜索、缩略图预览与批量下载区
    CapturedResourceWorkspace(
        resources = state.resources,
        thumbnails = thumbnails,
        taskByDedupKey = taskByDedupKey,
        selectedKind = selectedKind,
        onSelectKind = onSelectKind,
        sizeFilter = sizeFilter,
        onSelectSizeFilter = onSelectSizeFilter,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        selectedKeys = selectedKeys,
        onSelectedKeysChange = onSelectedKeysChange,
        showLiveNoteBar = false,
        allowChannelsDirectRecord = false,
        customAnchorName = customAnchorName,
        onAnchorNameChange = onAnchorNameChange,
        emptyIcon = Icons.Default.Language,
        isRunning = state.running,
        runningTitle = if (state.showWindow) "正在监听独立浏览器窗口…" else "正在静默加载并滚动抓取此网页…",
        idleTitle = "粘贴任意单个网页网址，点右下角「开始抓取此网页」",
        runningSubtitle = if (state.showWindow) {
            "在弹出的独立窗口里登录、滚动或点播视频，捕获到的资源会实时出现在这里；关闭窗口即可结束"
        } else {
            "只捕获该单一网页的视频、音频、图片、直播流与文件；若该站点需要登录或滑块，可切右上角「弹窗浏览」"
        },
        idleSubtitle = "零系统代理修改、零其他网页杂音；电脑版微信视频号直播请切换到「实时嗅探」标签",
        listMinHeight = if (authHint != null) 170.dp else 190.dp,
        listMaxHeight = 290.dp,
        onClearList = onClearList,
        onRecordLive = onRecordLive,
        onDownloadResource = onDownloadResource,
        onBatchDownload = onBatchDownload,
        onCopyUrl = onCopyUrl,
        onOpenDownloadedDir = onOpenDownloadedDir,
        onPreviewImage = onPreviewImage,
        onPreviewMedia = onPreviewMedia,
    )
}

@Composable
private fun ColumnScope.LiveSnifferTabBody(
    state: ChannelsSnifferUiState,
    thumbnails: Map<String, ImageBitmap>,
    taskByDedupKey: Map<String, SnifferDownloadTask>,
    selectedKind: SnifferResourceKind?,
    onSelectKind: (SnifferResourceKind?) -> Unit,
    sizeFilter: SnifferSizeFilter,
    onSelectSizeFilter: (SnifferSizeFilter) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedKeys: Set<String>,
    onSelectedKeysChange: (Set<String>) -> Unit,
    customAnchorName: String,
    onAnchorNameChange: (String) -> Unit,
    toastFeedback: String?,
    onClearList: () -> Unit,
    onRecordLive: (CapturedResource) -> Unit,
    onDownloadResource: (CapturedResource, Boolean) -> Unit,
    onBatchDownload: (List<CapturedResource>) -> Unit,
    onCopyUrl: (CapturedResource) -> Unit,
    onOpenDownloadedDir: (File) -> Unit,
    onPreviewImage: (List<CapturedResource>, CapturedResource) -> Unit,
    onPreviewMedia: (CapturedResource) -> Unit,
) {
    val bannerText = when {
        state.errorMessage != null -> state.errorMessage
        toastFeedback != null -> toastFeedback
        !state.caInstalled -> "首次嗅探 HTTPS 资源（视频号、桌面客户端媒体）请先点右上角「安装本机证书」；网银/微信聊天/支付默认自动直通跳过"
        !state.statusMessage.isNullOrBlank() -> buildString {
            append(state.statusMessage)
            if (!state.upstreamProxySummary.isNullOrBlank()) {
                append(" · 已自动级联原代理 ${state.upstreamProxySummary}")
            }
        }
        else -> "${state.captureScope.summary} · 关闭弹窗或停止嗅探即自动恢复系统代理"
    }
    SnifferStatusBanner(
        text = bannerText,
        isError = state.errorMessage != null,
        isToast = state.errorMessage == null && toastFeedback != null,
        isWarn = state.errorMessage == null && toastFeedback == null && !state.caInstalled,
    )

    val showLiveNoteBar = state.captureScope == SnifferCaptureScope.CHANNELS_ONLY ||
        state.resources.any { it.kind == SnifferResourceKind.LIVE }

    CapturedResourceWorkspace(
        resources = state.resources,
        thumbnails = thumbnails,
        taskByDedupKey = taskByDedupKey,
        selectedKind = selectedKind,
        onSelectKind = onSelectKind,
        sizeFilter = sizeFilter,
        onSelectSizeFilter = onSelectSizeFilter,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        selectedKeys = selectedKeys,
        onSelectedKeysChange = onSelectedKeysChange,
        showLiveNoteBar = showLiveNoteBar,
        allowChannelsDirectRecord = true,
        customAnchorName = customAnchorName,
        onAnchorNameChange = onAnchorNameChange,
        emptyIcon = Icons.Default.WifiTethering,
        isRunning = state.running,
        runningTitle = "正在实时监听网络资源…",
        idleTitle = "尚未开启实时嗅探",
        runningSubtitle = "现在打开 PC 微信视频号直播间/小程序或播放音视频，捕获到的直播流与媒体会自动出现在这里",
        idleSubtitle = "点击右下角「开始实时嗅探」，再去打开目标视频号直播间即可自动抓包（只抓单个网页请用「指定网页」标签）",
        listMinHeight = 210.dp,
        listMaxHeight = 330.dp,
        onClearList = onClearList,
        onRecordLive = onRecordLive,
        onDownloadResource = onDownloadResource,
        onBatchDownload = onBatchDownload,
        onCopyUrl = onCopyUrl,
        onOpenDownloadedDir = onOpenDownloadedDir,
        onPreviewImage = onPreviewImage,
        onPreviewMedia = onPreviewMedia,
    )
}

@Composable
private fun SnifferAuthStatusBar(
    hint: String,
    isGuest: Boolean,
    showLoginAction: Boolean,
    onLoginAndResniff: () -> Unit,
) {
    val cardShape = AppDimens.RadiusControl
    val isDark = AppleColors.isDark
    val dotColor = when {
        isGuest -> AppleColors.SystemOrange
        hint.startsWith("已") -> AppleColors.Accent
        else -> AppleColors.LabelTertiary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(
                if (isGuest) {
                    AppleColors.SystemOrange.copy(alpha = if (isDark) 0.13f else 0.09f)
                } else {
                    AppleColors.SurfaceElevated.copy(alpha = 0.72f)
                },
            )
            .border(
                0.7.dp,
                if (isGuest) AppleColors.SystemOrange.copy(alpha = 0.36f) else AppleColors.HairlineBorder,
                cardShape,
            )
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = hint,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = if (isGuest) AppleColors.WarningText else AppleColors.LabelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (showLoginAction) {
            DesktopGhostButton(
                onClick = onLoginAndResniff,
                modifier = Modifier.height(24.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    tint = AppleColors.WarningText,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "弹窗登录并重抓",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.WarningText,
                )
            }
        }
    }
}

@Composable
private fun SnifferStatusBanner(
    text: String,
    isError: Boolean,
    isToast: Boolean,
    isWarn: Boolean,
) {
    val cardShape = AppDimens.RadiusControl
    val isDark = AppleColors.isDark
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(
                when {
                    isError -> AppleColors.SystemRed.copy(alpha = if (isDark) 0.14f else 0.09f)
                    isToast -> AppleColors.AccentSoft
                    isWarn -> AppleColors.SystemOrange.copy(alpha = if (isDark) 0.13f else 0.09f)
                    else -> AppleColors.SurfaceElevated
                },
            )
            .border(
                0.7.dp,
                when {
                    isError -> AppleColors.SystemRed.copy(alpha = 0.35f)
                    isToast -> AppleColors.Accent.copy(alpha = 0.32f)
                    isWarn -> AppleColors.SystemOrange.copy(alpha = 0.38f)
                    else -> AppleColors.HairlineBorder
                },
                cardShape,
            )
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            color = when {
                isError -> AppleColors.DangerText
                isToast -> AppleColors.Accent
                isWarn -> AppleColors.WarningText
                else -> AppleColors.LabelSecondary
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ColumnScope.CapturedResourceWorkspace(
    resources: List<CapturedResource>,
    thumbnails: Map<String, ImageBitmap>,
    taskByDedupKey: Map<String, SnifferDownloadTask>,
    selectedKind: SnifferResourceKind?,
    onSelectKind: (SnifferResourceKind?) -> Unit,
    sizeFilter: SnifferSizeFilter,
    onSelectSizeFilter: (SnifferSizeFilter) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedKeys: Set<String>,
    onSelectedKeysChange: (Set<String>) -> Unit,
    showLiveNoteBar: Boolean,
    allowChannelsDirectRecord: Boolean = true,
    customAnchorName: String,
    onAnchorNameChange: (String) -> Unit,
    emptyIcon: ImageVector,
    isRunning: Boolean,
    runningTitle: String,
    idleTitle: String,
    runningSubtitle: String,
    idleSubtitle: String,
    listMinHeight: androidx.compose.ui.unit.Dp,
    listMaxHeight: androidx.compose.ui.unit.Dp,
    onClearList: () -> Unit,
    onRecordLive: (CapturedResource) -> Unit,
    onDownloadResource: (CapturedResource, Boolean) -> Unit,
    onBatchDownload: (List<CapturedResource>) -> Unit,
    onCopyUrl: (CapturedResource) -> Unit,
    onOpenDownloadedDir: (File) -> Unit,
    onPreviewImage: (List<CapturedResource>, CapturedResource) -> Unit,
    onPreviewMedia: (CapturedResource) -> Unit,
) {
    val cardShape = AppDimens.RadiusControl
    val countsByKind = remember(resources) {
        SnifferResourceKind.entries.associateWith { kind -> resources.count { it.kind == kind } }
    }
    val filteredResources = remember(resources, selectedKind, sizeFilter, searchQuery) {
        resources.filter { SnifferClassifier.matchesFilter(it, selectedKind, sizeFilter, searchQuery) }
    }
    val filteredImages = remember(filteredResources) {
        filteredResources.filter { it.kind == SnifferResourceKind.IMAGE }
    }
    val selectedVisible = remember(filteredResources, selectedKeys) {
        filteredResources.filter { it.dedupKey in selectedKeys }
    }
    val batchAllCandidates = remember(filteredResources, selectedKind) {
        filteredResources.filter { selectedKind == SnifferResourceKind.LIVE || it.kind != SnifferResourceKind.LIVE }
            .ifEmpty { filteredResources }
    }

    // 1. 分类计数胶囊栏
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DesktopFilterPill(
            selected = selectedKind == null,
            onClick = { onSelectKind(null) },
            label = "全部 (${resources.size})",
        )
        SnifferResourceKind.entries.forEach { kind ->
            val count = countsByKind[kind] ?: 0
            DesktopFilterPill(
                selected = selectedKind == kind,
                onClick = { onSelectKind(kind) },
                label = if (count > 0) "${kind.label} ($count)" else kind.label,
                leadingIcon = iconForKind(kind),
                leadingColor = if (selectedKind == kind) AppleColors.Accent else tintForKind(kind),
            )
        }
    }

    // 2. 搜索 + 体积降噪 + 勾选与批量操作栏
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val allVisibleSelected = filteredResources.isNotEmpty() && selectedVisible.size == filteredResources.size
        AppTooltip(if (allVisibleSelected) "取消全选当前列表" else "全选当前筛选结果") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .height(34.dp)
                    .clip(AppDimens.RadiusControl)
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                    .pointerHoverIcon(if (filteredResources.isNotEmpty()) PointerIcon.Hand else PointerIcon.Default)
                    .clickable(enabled = filteredResources.isNotEmpty(), role = Role.Checkbox) {
                        val next = selectedKeys.toMutableSet()
                        if (allVisibleSelected) {
                            filteredResources.forEach { next.remove(it.dedupKey) }
                        } else {
                            filteredResources.forEach { next.add(it.dedupKey) }
                        }
                        onSelectedKeysChange(next)
                    }
                    .padding(horizontal = 9.dp),
            ) {
                SnifferCheckboxVisual(checked = allVisibleSelected)
                Text(
                    text = if (selectedVisible.isNotEmpty()) "已选 ${selectedVisible.size}" else "全选",
                    fontSize = 11.5.sp,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelPrimary,
                )
            }
        }

        AppSearchField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = "筛选已捕获列表（文件名、域名或格式如 mp4 / png / pdf）…",
            modifier = Modifier.weight(1f),
        )

        DesktopDropdown(
            options = SnifferSizeFilter.entries,
            selected = sizeFilter,
            labelFor = { it.label },
            onSelect = onSelectSizeFilter,
            modifier = Modifier.width(114.dp),
        )

        if (selectedVisible.isNotEmpty()) {
            DesktopPrimaryButton(
                onClick = { onBatchDownload(selectedVisible) },
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 11.dp),
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("下载已选 (${selectedVisible.size})", fontSize = 11.5.sp)
            }
        } else {
            DesktopSecondaryButton(
                onClick = { onBatchDownload(batchAllCandidates) },
                enabled = batchAllCandidates.isNotEmpty(),
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 11.dp),
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("下载全部 (${batchAllCandidates.size})", fontSize = 11.5.sp)
            }
        }

        DesktopGhostButton(
            onClick = onClearList,
            enabled = resources.isNotEmpty(),
            modifier = Modifier.height(34.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text("清空", fontSize = 11.5.sp, color = AppleColors.LabelSecondary)
        }
    }

    if (showLiveNoteBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "直播录制备注名",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = AppleColors.LabelSecondary,
            )
            DesktopTextField(
                value = customAnchorName,
                onValueChange = onAnchorNameChange,
                placeholder = "选填（点击「立即录制」后作为录播媒体库主播名称，留空默认「视频号直播」）",
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
    }

    // 3. 捕获资源列表
    val listState = rememberLazyListState()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .heightIn(min = listMinHeight, max = listMaxHeight)
            .clip(cardShape)
            .background(AppleColors.SurfaceElevated.copy(alpha = 0.58f))
            .border(0.8.dp, AppleColors.HairlineBorder, cardShape),
    ) {
        if (filteredResources.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = listMinHeight)
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = emptyIcon,
                    contentDescription = null,
                    tint = if (isRunning) AppleColors.Accent else AppleColors.LabelTertiary,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = when {
                        resources.isNotEmpty() -> "当前筛选条件下没有匹配的资源"
                        isRunning -> runningTitle
                        else -> idleTitle
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        resources.isNotEmpty() -> "共捕获 ${resources.size} 条资源，可切换分类、清空筛选词或将体积筛选调整为「全部大小」查看"
                        isRunning -> runningSubtitle
                        else -> idleSubtitle
                    },
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelTertiary,
                    lineHeight = 16.sp,
                )
            }
        } else {
            val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(items = filteredResources, key = { it.dedupKey }) { resource ->
                    CapturedResourceRow(
                        resource = resource,
                        thumbnail = if (resource.kind == SnifferResourceKind.IMAGE) thumbnails[resource.dedupKey] else null,
                        downloadTask = taskByDedupKey[resource.dedupKey],
                        selected = resource.dedupKey in selectedKeys,
                        allowChannelsDirectRecord = allowChannelsDirectRecord,
                        timeText = timeFmt.format(Date(resource.capturedAtMillis)),
                        onToggleSelect = {
                            val next = selectedKeys.toMutableSet()
                            if (resource.dedupKey in next) next.remove(resource.dedupKey) else next.add(resource.dedupKey)
                            onSelectedKeysChange(next)
                        },
                        onPreview = {
                            if (resource.kind == SnifferResourceKind.IMAGE) {
                                onPreviewImage(filteredImages, resource)
                            } else if (SnifferPreviewSession.isMediaPreviewable(resource.kind)) {
                                onPreviewMedia(resource)
                            }
                        },
                        onCopy = { onCopyUrl(resource) },
                        onDownload = { jump -> onDownloadResource(resource, jump) },
                        onRecordLive = { onRecordLive(resource) },
                        onOpenDir = onOpenDownloadedDir,
                    )
                }
            }
            AppVerticalScrollbar(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(vertical = 6.dp, horizontal = 2.dp),
            )
        }
    }
}

@Composable
private fun CapturedResourceRow(
    resource: CapturedResource,
    thumbnail: ImageBitmap?,
    downloadTask: SnifferDownloadTask?,
    selected: Boolean,
    allowChannelsDirectRecord: Boolean = true,
    timeText: String,
    onToggleSelect: () -> Unit,
    onPreview: () -> Unit,
    onCopy: () -> Unit,
    onDownload: (jumpToQueue: Boolean) -> Unit,
    onRecordLive: () -> Unit,
    onOpenDir: (File) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val rowShape = RoundedCornerShape(10.dp)
    val kindTint = tintForKind(resource.kind)
    val isImage = resource.kind == SnifferResourceKind.IMAGE
    val isMediaPreviewable = SnifferPreviewSession.isMediaPreviewable(resource.kind)
    val isPreviewable = isImage || isMediaPreviewable

    val completedOutputFile = downloadTask
        ?.takeIf { it.phase == SnifferDownloadPhase.COMPLETED }
        ?.outputFile
    val existingDoneFile = remember(completedOutputFile?.absolutePath, downloadTask?.phase) {
        completedOutputFile?.takeIf { it.isFile }
    }

    var resolvedThumb by remember(resource.dedupKey, thumbnail) { mutableStateOf(thumbnail) }
    LaunchedEffect(
        resource.dedupKey,
        resource.url,
        resource.cookieHeader,
        resource.referer,
        thumbnail,
        existingDoneFile?.absolutePath,
    ) {
        if (thumbnail != null) {
            resolvedThumb = thumbnail
        } else if (isImage) {
            val localBmp = existingDoneFile?.let { file ->
                SnifferImageRepository.shared.loadLocalImage(file, maxEdgePx = 160).getOrNull()?.bitmap
            }
            resolvedThumb = localBmp ?: SnifferImageRepository.shared.loadThumbnail(
                resource = resource,
                preCaptured = null,
                maxEdgePx = 160,
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(
                when {
                    selected -> AppleColors.AccentSoft.copy(alpha = 0.55f)
                    hovered -> AppleColors.SurfaceHover.copy(alpha = 0.45f)
                    else -> AppleColors.CardBackground
                },
            )
            .border(
                0.75.dp,
                if (selected) AppleColors.Accent.copy(alpha = 0.42f) else AppleColors.HairlineBorder,
                rowShape,
            )
            .hoverable(interaction)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(6.dp))
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(role = Role.Checkbox, onClick = onToggleSelect),
            contentAlignment = Alignment.Center,
        ) {
            SnifferCheckboxVisual(checked = selected)
        }

        val thumbShape = RoundedCornerShape(8.dp)
        val thumbInteraction = remember { MutableInteractionSource() }
        val thumbHovered by thumbInteraction.collectIsHoveredAsState()
        val thumbContent: @Composable () -> Unit = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(thumbShape)
                    .background(kindTint.copy(alpha = if (AppleColors.isDark) 0.16f else 0.11f))
                    .border(
                        width = if (isPreviewable && thumbHovered) 1.dp else 0.7.dp,
                        color = if (isPreviewable && thumbHovered) {
                            AppleColors.Accent.copy(alpha = 0.72f)
                        } else {
                            kindTint.copy(alpha = 0.28f)
                        },
                        shape = thumbShape,
                    )
                    .then(
                        if (isPreviewable) {
                            Modifier
                                .hoverable(thumbInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = thumbInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = onPreview,
                                )
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (resolvedThumb != null) {
                    Image(
                        bitmap = resolvedThumb!!,
                        contentDescription = resource.suggestedFilename,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = iconForKind(resource.kind),
                        contentDescription = resource.kind.label,
                        tint = kindTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
                if (isMediaPreviewable && (hovered || thumbHovered)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.56f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "内置预览播放",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
        if (isPreviewable) {
            AppTooltip(if (isImage) "点击放大预览图片" else "点击内置预览播放") {
                thumbContent()
            }
        } else {
            thumbContent()
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = resource.formatBadge,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = kindTint,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(kindTint.copy(alpha = if (AppleColors.isDark) 0.18f else 0.12f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
                val codec = resource.codecLabel?.trim()?.takeIf {
                    it.isNotEmpty() && !resource.formatBadge.contains(it, ignoreCase = true)
                }
                if (codec != null) {
                    Text(
                        text = codec,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelSecondary,
                        maxLines = 1,
                    )
                }
                Text(
                    text = resource.suggestedFilename,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val sizeLabel = when {
                    resource.contentLength > 0L -> Format.formatBytes(resource.contentLength)
                    resource.kind == SnifferResourceKind.LIVE -> "实时流"
                    else -> "未知大小"
                }
                Text(
                    text = "$sizeLabel · $timeText",
                    fontSize = 10.5.sp,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelTertiary,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${resource.host}  ${resource.url}",
                    fontSize = 10.5.sp,
                    color = AppleColors.LabelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (downloadTask != null) {
                    InlineTaskStatusBadge(task = downloadTask)
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            AppTooltip("复制资源直链") {
                DesktopGhostButton(
                    onClick = onCopy,
                    modifier = Modifier.height(28.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "复制", modifier = Modifier.size(13.dp))
                }
            }

            if (isPreviewable) {
                AppTooltip(if (isImage) "放大预览图片" else "内置预览播放") {
                    DesktopGhostButton(
                        onClick = onPreview,
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(
                            imageVector = if (isImage) Icons.Default.Visibility else Icons.Default.PlayArrow,
                            contentDescription = "预览",
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text("预览", fontSize = 11.sp)
                    }
                }
            }

            if (resource.kind == SnifferResourceKind.LIVE) {
                if (allowChannelsDirectRecord) {
                    DesktopSecondaryButton(
                        onClick = { onDownload(true) },
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 9.dp),
                    ) {
                        Text("存为 MP4", fontSize = 11.sp)
                    }
                    DesktopPrimaryButton(
                        onClick = onRecordLive,
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text("立即录制", fontSize = 11.sp)
                    }
                } else {
                    DesktopPrimaryButton(
                        onClick = { onDownload(true) },
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text("录为 MP4", fontSize = 11.sp)
                    }
                }
            } else {
                if (completedOutputFile != null) {
                    DesktopSecondaryButton(
                        onClick = { onOpenDir(completedOutputFile) },
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 9.dp),
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("打开位置", fontSize = 11.sp)
                    }
                } else {
                    val isBusy = downloadTask?.phase == SnifferDownloadPhase.RUNNING ||
                        downloadTask?.phase == SnifferDownloadPhase.QUEUED
                    DesktopPrimaryButton(
                        onClick = { onDownload(false) },
                        enabled = !isBusy,
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isBusy) "队列中" else "下载", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineTaskStatusBadge(task: SnifferDownloadTask) {
    val (label, color) = when (task.phase) {
        SnifferDownloadPhase.QUEUED -> "排队中" to AppleColors.WarningText
        SnifferDownloadPhase.RUNNING -> {
            val pct = task.progressFraction?.let { "${(it * 100).toInt()}%" } ?: Format.formatBytes(task.downloadedBytes)
            "下载中 $pct" to AppleColors.Accent
        }
        SnifferDownloadPhase.COMPLETED -> "已保存" to AppleColors.SuccessText
        SnifferDownloadPhase.FAILED -> "失败" to AppleColors.DangerText
        SnifferDownloadPhase.CANCELLED -> "已取消" to AppleColors.LabelTertiary
    }
    Text(
        text = label,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        style = TabularNumberStyle,
        color = color,
    )
}

@Composable
private fun ColumnScope.DownloadQueueTabBody(
    tasks: List<SnifferDownloadTask>,
    effectiveSaveRoot: File,
    onStopAndSaveLive: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onRetryTask: (String) -> Unit,
    onPlayDownloaded: (File) -> Unit,
    onOpenFile: (File) -> Unit,
    onOpenDir: (File) -> Unit,
    onPreviewImage: (CapturedResource, File) -> Unit,
    onPreviewMedia: (CapturedResource, File) -> Unit,
) {
    val cardShape = AppDimens.RadiusControl
    val runningCount = tasks.count { it.phase == SnifferDownloadPhase.RUNNING || it.phase == SnifferDownloadPhase.QUEUED }
    val doneCount = tasks.count { it.phase == SnifferDownloadPhase.COMPLETED }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(AppleColors.SurfaceElevated)
            .border(0.7.dp, AppleColors.HairlineBorder, cardShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "共 ${tasks.size} 项任务 · 进行中 $runningCount · 已完成 $doneCount（最多 3 路并发，重名自动编号不覆盖）",
            fontSize = 11.5.sp,
            style = TabularNumberStyle,
            color = AppleColors.LabelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "默认按 直播与视频 / 音频 / 图片 / 文件 归档",
            fontSize = 11.sp,
            color = AppleColors.LabelTertiary,
            maxLines = 1,
        )
    }

    val listState = rememberLazyListState()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .heightIn(min = 240.dp, max = 410.dp)
            .clip(cardShape)
            .background(AppleColors.SurfaceElevated.copy(alpha = 0.58f))
            .border(0.8.dp, AppleColors.HairlineBorder, cardShape),
    ) {
        if (tasks.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    tint = AppleColors.LabelTertiary,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "暂无下载任务",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "在「指定网页」「实时嗅探」点击下载/批量下载，或在「粘贴直链」入队后，实时进度与速度将显示在这里",
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelTertiary,
                )
                Spacer(Modifier.height(10.dp))
                DesktopGhostButton(onClick = { onOpenDir(effectiveSaveRoot) }) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("查看已保存目录", fontSize = 11.5.sp)
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                items(items = tasks, key = { it.id }) { task ->
                    DownloadTaskRow(
                        task = task,
                        onStopAndSaveLive = { onStopAndSaveLive(task.id) },
                        onCancel = { onCancelTask(task.id) },
                        onRetry = { onRetryTask(task.id) },
                        onPlayDownloaded = onPlayDownloaded,
                        onOpenFile = onOpenFile,
                        onOpenDir = onOpenDir,
                        onPreviewImage = onPreviewImage,
                        onPreviewMedia = onPreviewMedia,
                    )
                }
            }
            AppVerticalScrollbar(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(vertical = 6.dp, horizontal = 2.dp),
            )
        }
    }
}

@Composable
private fun DownloadTaskRow(
    task: SnifferDownloadTask,
    onStopAndSaveLive: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onPlayDownloaded: (File) -> Unit,
    onOpenFile: (File) -> Unit,
    onOpenDir: (File) -> Unit,
    onPreviewImage: (CapturedResource, File) -> Unit,
    onPreviewMedia: (CapturedResource, File) -> Unit,
) {
    val rowShape = RoundedCornerShape(10.dp)
    val kindTint = tintForKind(task.resource.kind)
    val phaseColor = when (task.phase) {
        SnifferDownloadPhase.QUEUED -> AppleColors.WarningText
        SnifferDownloadPhase.RUNNING -> AppleColors.Accent
        SnifferDownloadPhase.COMPLETED -> AppleColors.SuccessText
        SnifferDownloadPhase.FAILED -> AppleColors.DangerText
        SnifferDownloadPhase.CANCELLED -> AppleColors.LabelTertiary
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(AppleColors.CardBackground)
            .border(0.75.dp, AppleColors.HairlineBorder, rowShape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = iconForKind(task.resource.kind),
                contentDescription = null,
                tint = kindTint,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = task.resource.formatBadge,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = kindTint,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(kindTint.copy(alpha = if (AppleColors.isDark) 0.18f else 0.12f))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
            val codec = task.resource.codecLabel?.trim()?.takeIf {
                it.isNotEmpty() && !task.resource.formatBadge.contains(it, ignoreCase = true)
            }
            if (codec != null) {
                Text(
                    text = codec,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                )
            }
            Text(
                text = task.targetFileName,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.LabelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = task.phase.label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = phaseColor,
            )

            when (task.phase) {
                SnifferDownloadPhase.RUNNING -> {
                    if (task.resource.kind == SnifferResourceKind.LIVE) {
                        DesktopSecondaryButton(
                            onClick = onStopAndSaveLive,
                            modifier = Modifier.height(26.dp),
                            contentPadding = PaddingValues(horizontal = 9.dp),
                        ) {
                            Text("停止并保存", fontSize = 11.sp)
                        }
                    }
                    DesktopGhostButton(
                        onClick = onCancel,
                        modifier = Modifier.height(26.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("取消", fontSize = 11.sp, color = AppleColors.LabelSecondary)
                    }
                }
                SnifferDownloadPhase.QUEUED -> {
                    DesktopGhostButton(
                        onClick = onCancel,
                        modifier = Modifier.height(26.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("取消", fontSize = 11.sp, color = AppleColors.LabelSecondary)
                    }
                }
                SnifferDownloadPhase.FAILED, SnifferDownloadPhase.CANCELLED -> {
                    DesktopSecondaryButton(
                        onClick = onRetry,
                        modifier = Modifier.height(26.dp),
                        contentPadding = PaddingValues(horizontal = 9.dp),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重试", fontSize = 11.sp)
                    }
                }
                SnifferDownloadPhase.COMPLETED -> {
                    val file = task.outputFile
                    val hasValidFile = remember(file?.absolutePath, task.phase) { file?.isFile == true }
                    if (file != null) {
                        DesktopGhostButton(
                            onClick = { onOpenDir(file.parentFile ?: file) },
                            modifier = Modifier.height(26.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Text("打开目录", fontSize = 11.sp)
                        }
                        val isMedia = SnifferPreviewSession.isMediaPreviewable(task.resource.kind)
                        val isImage = task.resource.kind == SnifferResourceKind.IMAGE
                        if (isMedia) {
                            if (hasValidFile) {
                                AppTooltip("在弹窗内快速预览播放") {
                                    DesktopSecondaryButton(
                                        onClick = { onPreviewMedia(task.resource, file) },
                                        modifier = Modifier.height(26.dp),
                                        contentPadding = PaddingValues(horizontal = 9.dp),
                                    ) {
                                        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(13.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text("预览", fontSize = 11.sp)
                                    }
                                }
                            }
                            DesktopPrimaryButton(
                                onClick = { onPlayDownloaded(file) },
                                modifier = Modifier.height(26.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("播放", fontSize = 11.sp)
                            }
                        } else if (isImage) {
                            DesktopSecondaryButton(
                                onClick = { onOpenFile(file) },
                                modifier = Modifier.height(26.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp),
                            ) {
                                Text("打开文件", fontSize = 11.sp)
                            }
                            if (hasValidFile) {
                                DesktopPrimaryButton(
                                    onClick = { onPreviewImage(task.resource, file) },
                                    modifier = Modifier.height(26.dp),
                                    contentPadding = PaddingValues(horizontal = 9.dp),
                                ) {
                                    Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("预览", fontSize = 11.sp)
                                }
                            }
                        } else {
                            DesktopSecondaryButton(
                                onClick = { onOpenFile(file) },
                                modifier = Modifier.height(26.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp),
                            ) {
                                Text("打开文件", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        if (task.phase == SnifferDownloadPhase.RUNNING || task.phase == SnifferDownloadPhase.QUEUED) {
            val frac = task.progressFraction
            if (frac != null) {
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = AppleColors.Accent,
                    trackColor = AppleColors.SurfaceElevated,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = AppleColors.Accent,
                    trackColor = AppleColors.SurfaceElevated,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val bytesInfo = if (task.totalBytes > 0L) {
                    "${Format.formatBytes(task.downloadedBytes)} / ${Format.formatBytes(task.totalBytes)}"
                } else {
                    "已写入 ${Format.formatBytes(task.downloadedBytes)}"
                }
                Text(
                    text = bytesInfo,
                    fontSize = 11.sp,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelSecondary,
                )
                val speedText = if (task.speedBytesPerSec > 0L) "${Format.formatBytes(task.speedBytesPerSec)}/s" else "连接中…"
                Text(
                    text = speedText,
                    fontSize = 11.sp,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelTertiary,
                )
            }
        } else if (task.phase == SnifferDownloadPhase.COMPLETED && task.outputFile != null) {
            Text(
                text = "${Format.formatBytes(task.downloadedBytes)} · ${task.outputFile.absolutePath}",
                fontSize = 11.sp,
                style = TabularNumberStyle,
                color = AppleColors.LabelTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (task.phase == SnifferDownloadPhase.FAILED && !task.errorMessage.isNullOrBlank()) {
            Text(
                text = task.errorMessage,
                fontSize = 11.sp,
                color = AppleColors.DangerText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ColumnScope.DirectDownloadTabBody(
    urlInput: String,
    onUrlChange: (String) -> Unit,
    isProbing: Boolean,
    probedResource: CapturedResource?,
    probeMessage: String?,
    probeIsError: Boolean,
    onProbe: () -> Unit,
    onPreviewProbed: (CapturedResource) -> Unit,
) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .heightIn(min = 260.dp, max = 440.dp)
            .verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DesktopTextField(
            value = urlInput,
            onValueChange = onUrlChange,
            label = "任意终端资源直链（HTTP / HTTPS）",
            placeholder = "支持 FLV / M3U8 直播流、MP4 / WebM 视频、MP3 / FLAC 音频、JPG / PNG / WebP 图片及 PDF / ZIP 等直链",
            singleLine = false,
            minLines = 3,
            maxLines = 5,
            isError = probeIsError,
            supportingText = if (probeIsError) probeMessage else null,
            enabled = !isProbing,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DesktopSecondaryButton(
                onClick = onProbe,
                enabled = !isProbing && urlInput.isNotBlank(),
            ) {
                if (isProbing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("探测中…")
                } else {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("探测资源类型与大小")
                }
            }
            Text(
                text = "若要粘贴普通网页链接抓取其全部媒体，请使用「指定网页」标签",
                fontSize = 11.5.sp,
                color = AppleColors.LabelTertiary,
            )
        }

        if (probedResource != null) {
            val tint = tintForKind(probedResource.kind)
            val isImage = probedResource.kind == SnifferResourceKind.IMAGE
            val canPreviewProbed = isImage || SnifferPreviewSession.isMediaPreviewable(probedResource.kind)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppDimens.RadiusControl)
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(tint.copy(alpha = if (AppleColors.isDark) 0.18f else 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = iconForKind(probedResource.kind),
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${probedResource.kind.label} · ${probedResource.formatBadge}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = tint,
                        )
                        Text(
                            text = probedResource.suggestedFilename,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.LabelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = probeMessage.orEmpty(),
                        fontSize = 11.5.sp,
                        color = AppleColors.LabelSecondary,
                    )
                    Text(
                        text = if (probedResource.kind == SnifferResourceKind.LIVE) {
                            "下载通道：FFmpeg 无损分片封装 MP4（支持随时秒停保存）"
                        } else {
                            "下载通道：原生 HTTP 流式直下（自动保留原扩展名并按分类归档）"
                        },
                        fontSize = 11.sp,
                        color = AppleColors.LabelTertiary,
                    )
                }
                if (canPreviewProbed) {
                    DesktopSecondaryButton(
                        onClick = { onPreviewProbed(probedResource) },
                        modifier = Modifier.height(30.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Icon(
                            imageVector = if (isImage) Icons.Default.Visibility else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("预览", fontSize = 11.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SnifferCheckboxVisual(checked: Boolean) {
    val shape = RoundedCornerShape(5.dp)
    Box(
        modifier = Modifier
            .size(16.dp)
            .clip(shape)
            .background(if (checked) AppleColors.Accent else Color.Transparent)
            .border(
                width = if (checked) 0.dp else 1.2.dp,
                color = if (checked) AppleColors.Accent else AppleColors.LabelTertiary.copy(alpha = 0.65f),
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(11.dp),
            )
        }
    }
}

private fun iconForKind(kind: SnifferResourceKind): ImageVector = when (kind) {
    SnifferResourceKind.LIVE -> Icons.Default.WifiTethering
    SnifferResourceKind.VIDEO -> Icons.Default.Movie
    SnifferResourceKind.AUDIO -> Icons.Default.MusicNote
    SnifferResourceKind.IMAGE -> Icons.Default.Image
    SnifferResourceKind.FILE -> Icons.Default.Description
}

@Composable
private fun tintForKind(kind: SnifferResourceKind): Color = when (kind) {
    SnifferResourceKind.LIVE -> AppleColors.SystemRed
    SnifferResourceKind.VIDEO -> AppleColors.SystemIndigo
    SnifferResourceKind.AUDIO -> AppleColors.SystemOrange
    SnifferResourceKind.IMAGE -> AppleColors.SystemTeal
    SnifferResourceKind.FILE -> AppleColors.SystemBlue
}
