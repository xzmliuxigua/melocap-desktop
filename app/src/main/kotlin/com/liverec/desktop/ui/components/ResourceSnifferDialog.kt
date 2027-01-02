package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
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
import com.liverec.desktop.sniffer.SnifferSortMode
import com.liverec.desktop.sniffer.WebPageSnifferEngine
import com.liverec.desktop.sniffer.WebPageSnifferService
import com.liverec.desktop.sniffer.WebPageSnifferUiState
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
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
    val language = LocalAppLanguage.current
    val latestLanguage by rememberUpdatedState(language)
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
    var webSortMode by remember { mutableStateOf(SnifferSortMode.DEFAULT) }
    var webSearchQuery by remember { mutableStateOf("") }
    var webSelectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    // --- 实时代理嗅探过滤与勾选状态 ---
    var liveSelectedKind by remember { mutableStateOf<SnifferResourceKind?>(null) }
    var liveSizeFilter by remember { mutableStateOf(SnifferSizeFilter.KB_20) }
    var liveSortMode by remember { mutableStateOf(SnifferSortMode.DEFAULT) }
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
        val lang = latestLanguage
        val copied = runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(resource.url), null)
        }.isSuccess
        val message = if (copied) I18nCatalog.tr(lang, "已复制") else I18nCatalog.tr(lang, "复制失败，请重试")
        toastFeedback = if (copied) {
            I18nCatalog.format(lang, "已复制 {0} 链接", localizeSnifferBadge(lang, resource.formatBadge))
        } else {
            message
        }
        if (fromPreview) previewFeedback.show(resource.dedupKey, message)
    }

    fun enqueuePreviewDownload(resource: CapturedResource) {
        val lang = latestLanguage
        // 点击时读队列的最新状态，覆盖双击快于界面刷新的情况。
        val alreadyQueued = downloadManager.tasks.value.any { it.isActive && it.resource.dedupKey == resource.dedupKey }
        val message = if (alreadyQueued) {
            I18nCatalog.tr(lang, "已在下载队列中")
        } else {
            downloadManager.enqueue(resource)
            I18nCatalog.tr(lang, "已加入下载队列")
        }
        toastFeedback = if (alreadyQueued) {
            message
        } else {
            I18nCatalog.format(lang, "已加入下载队列：{0}", resource.suggestedFilename)
        }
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
        val lang = latestLanguage
        SwingUtilities.invokeLater {
            val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
            val chooser = JFileChooser().apply {
                dialogTitle = I18nCatalog.tr(lang, "选择嗅探资源保存目录")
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
                    toastFeedback = I18nCatalog.format(lang, "保存目录已设为：{0}", picked.absolutePath)
                }
            }
        }
    }

    fun enqueueDirectUrlAndSwitch() {
        val lang = latestLanguage
        val target = urlInput.trim()
        if (target.isBlank()) {
            probeMessage = I18nCatalog.tr(lang, "请先粘贴要下载的视频、音频、图片、文件或直播流链接")
            probeIsError = true
            return
        }
        val cached = probedResource?.takeIf { probedUrl == target }
        if (cached != null) {
            downloadManager.enqueue(cached)
            toastFeedback = I18nCatalog.format(lang, "已加入下载队列：{0}", cached.suggestedFilename)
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
                toastFeedback = I18nCatalog.format(latestLanguage, "已加入下载队列：{0}", res.suggestedFilename)
                activeTab = SnifferDialogTab.DOWNLOAD_QUEUE
            } else {
                probedResource = null
                probeMessage = msg
                probeIsError = true
            }
        }
    }

    fun handleBatchDownload(batch: List<CapturedResource>, clearSelection: () -> Unit) {
        val lang = latestLanguage
        val deduped = batch.filter { res ->
            val existing = taskByDedupKey[res.dedupKey]
            existing == null || (existing.phase != SnifferDownloadPhase.QUEUED && existing.phase != SnifferDownloadPhase.RUNNING)
        }
        if (deduped.isEmpty()) {
            toastFeedback = I18nCatalog.tr(lang, "所选资源均已在下载队列中")
            return
        }
        if (deduped.any { it.kind == SnifferResourceKind.LIVE }) {
            ChannelsSnifferService.stopListening()
        }
        downloadManager.enqueueBatch(deduped)
        clearSelection()
        val skipped = batch.size - deduped.size
        toastFeedback = if (skipped > 0) {
            I18nCatalog.format(lang, "已批量加入 {0} 项（已跳过 {1} 项下载中任务）", deduped.size, skipped)
        } else {
            I18nCatalog.format(lang, "已批量加入 {0} 项到下载队列（可在「下载任务」查看进度）", deduped.size)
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
            toastFeedback = I18nCatalog.tr(latestLanguage, "目标文件已被移动或删除，已打开嗅探根目录")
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
        title = tr("全能资源嗅探工作台"),
        subtitle = tr("支持「指定单个网页」零代理精准抓包，也保留「实时嗅探」供电脑版微信视频号直播一键抓流开录"),
        width = 960.dp,
        maxHeight = 680.dp,
        showCloseButton = true,
        dismissOnClickOutside = !anySniffRunning && lightboxRequest == null && mediaPreviewRequest == null,
        extraFooterStart = {
            AppTooltip(tr("当前保存根目录：{0}", effectiveSaveRoot.absolutePath)) {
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
                        fontSize = 12.sp,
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
                Text(tr("更改目录"), fontSize = 12.sp)
            }
            if (customSaveDir != null) {
                DesktopGhostButton(
                    onClick = {
                        downloadManager.setCustomSaveDir(null)
                        toastFeedback = I18nCatalog.tr(latestLanguage, "已恢复默认分类保存目录")
                    },
                    modifier = Modifier.height(28.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text(tr("默认"), fontSize = 12.sp, color = AppleColors.LabelTertiary)
                }
            }
            DesktopGhostButton(
                onClick = { DesktopUtils.openDirectory(effectiveSaveRoot, createIfMissing = true) },
                modifier = Modifier.height(28.dp),
                contentPadding = PaddingValues(horizontal = 9.dp),
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(tr("打开目录"), fontSize = 12.sp)
            }
        },
        dismissButton = {
            DesktopSecondaryButton(
                onClick = {
                    ChannelsSnifferService.stopListening()
                    WebPageSnifferService.stopSniff()
                    onDismissRequest()
                },
            ) { Text(tr("关闭")) }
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
                            Text(tr("停止网页嗅探"))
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
                            Text(if (webPageState.showWindow) tr("打开窗口并嗅探") else tr("开始抓取此网页"))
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
                            Text(tr("停止嗅探并恢复代理"))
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
                            Text(if (snifferState.busy) tr("启动中…") else tr("开始实时嗅探"))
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
                            Text(tr("取消全部进行中"))
                        }
                    } else if (finishedTaskCount > 0) {
                        DesktopSecondaryButton(
                            onClick = { downloadManager.clearFinished() },
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(tr("清理已完成"))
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
                            Text(tr("探测并入队…"))
                        } else {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("加入下载队列"))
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
                val baseLabel = localizeSnifferTab(language, tab)
                val tabLabel = when (tab) {
                    SnifferDialogTab.WEB_PAGE -> if (webPageState.resources.isNotEmpty()) {
                        "$baseLabel (${webPageState.resources.size})"
                    } else baseLabel
                    SnifferDialogTab.LIVE_SNIFFER -> if (snifferState.resources.isNotEmpty()) {
                        "$baseLabel (${snifferState.resources.size})"
                    } else baseLabel
                    SnifferDialogTab.DOWNLOAD_QUEUE -> when {
                        activeTaskCount > 0 -> "$baseLabel ($activeTaskCount)"
                        downloadTasks.isNotEmpty() -> "$baseLabel (${downloadTasks.size})"
                        else -> baseLabel
                    }
                    SnifferDialogTab.DIRECT_DOWNLOAD -> baseLabel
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
                        LiveStatusPill(label = if (webPageState.showWindow) tr("窗口抓包中") else tr("单页抓包中"))
                    }
                    DesktopSegmentedControl(
                        options = listOf(false, true),
                        selected = webPageState.showWindow,
                        labelFor = { show -> if (show) I18nCatalog.tr(language, "弹窗浏览") else I18nCatalog.tr(language, "静默抓包") },
                        onSelect = { show ->
                            if (!webPageState.running && !webPageState.clearingProfile) {
                                WebPageSnifferService.setShowWindow(show)
                            }
                        },
                        slotWidth = 76.dp,
                        enabled = !webPageState.running && !webPageState.clearingProfile,
                    )
                    AppTooltip(tr("清理单页嗅探独立浏览器的登录态与缓存（不影响你日常使用的浏览器）")) {
                        DesktopGhostButton(
                            onClick = { WebPageSnifferService.clearBrowserProfile() },
                            enabled = !webPageState.running && !webPageState.clearingProfile,
                            modifier = Modifier.height(30.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Text(
                                text = if (webPageState.clearingProfile) tr("清理中…") else tr("清登录态"),
                                fontSize = 12.sp,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                    }
                }
                SnifferDialogTab.LIVE_SNIFFER -> {
                    if (snifferState.running) {
                        LiveStatusPill(label = tr("嗅探中 :{0}", snifferState.listenPort))
                    } else if (webPageState.running) {
                        LiveStatusPill(label = tr("单页抓包中"))
                    }
                    DesktopSegmentedControl(
                        options = SnifferCaptureScope.entries,
                        selected = snifferState.captureScope,
                        labelFor = { localizeSnifferCaptureScope(language, it) },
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
                        LiveStatusPill(label = tr("代理嗅探中 :{0}", snifferState.listenPort))
                    } else if (webPageState.running) {
                        LiveStatusPill(label = tr("单页抓包中"))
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
                                    toastFeedback = I18nCatalog.tr(latestLanguage, "未从剪贴板识别到标准 http(s) 链接，请核对网址")
                                } else {
                                    toastFeedback = I18nCatalog.tr(latestLanguage, "剪贴板中没有文本网址")
                                }
                            },
                            thumbnails = webPageThumbnails,
                            taskByDedupKey = taskByDedupKey,
                            selectedKind = webSelectedKind,
                            onSelectKind = { webSelectedKind = it },
                            sizeFilter = webSizeFilter,
                            onSelectSizeFilter = { webSizeFilter = it },
                            sortMode = webSortMode,
                            onSelectSortMode = { webSortMode = it },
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
                            onSizeResolved = { key, bytes ->
                                WebPageSnifferService.updateResourceSize(key, bytes, overwriteExisting = false)
                            },
                            onRecordLive = ::handleRecordLive,
                            onDownloadResource = { resource, jumpToQueue ->
                                downloadManager.enqueue(resource)
                                toastFeedback = I18nCatalog.format(latestLanguage, "已加入下载队列：{0}", resource.suggestedFilename)
                                if (jumpToQueue) activeTab = SnifferDialogTab.DOWNLOAD_QUEUE
                            },
                            onBatchDownload = { batch ->
                                val batchKeys = batch.mapTo(HashSet()) { it.dedupKey }
                                handleBatchDownload(batch) { webSelectedKeys = webSelectedKeys - batchKeys }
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
                            sortMode = liveSortMode,
                            onSelectSortMode = { liveSortMode = it },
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
                            onSizeResolved = { key, bytes ->
                                ChannelsSnifferService.updateResourceSize(key, bytes, overwriteExisting = false)
                            },
                            onRecordLive = ::handleRecordLive,
                            onDownloadResource = { resource, jumpToQueue ->
                                if (resource.kind == SnifferResourceKind.LIVE) {
                                    ChannelsSnifferService.stopListening()
                                }
                                downloadManager.enqueue(resource)
                                toastFeedback = I18nCatalog.format(latestLanguage, "已加入下载队列：{0}", resource.suggestedFilename)
                                if (jumpToQueue) activeTab = SnifferDialogTab.DOWNLOAD_QUEUE
                            },
                            onBatchDownload = { batch ->
                                val batchKeys = batch.mapTo(HashSet()) { it.dedupKey }
                                handleBatchDownload(batch) { liveSelectedKeys = liveSelectedKeys - batchKeys }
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
                                    probeMessage = I18nCatalog.tr(latestLanguage, "请输入待探测的 HTTP / HTTPS 链接")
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
            fontSize = 12.sp,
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
        AppTooltip(tr("本机抓流根证书已受信任，点击可随时卸载")) {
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
                    text = if (busy) tr("处理中…") else tr("证书已信任"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.LabelSecondary,
                )
            }
        }
    } else {
        AppTooltip(tr("首次嗅探 HTTPS 视频/图片/视频号需信任本机自签根证书（免管理员权限，私钥仅存本机，随时可卸载）")) {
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
                    text = if (busy) tr("安装中…") else tr("安装本机证书"),
                    fontSize = 12.sp,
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
    sortMode: SnifferSortMode,
    onSelectSortMode: (SnifferSortMode) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedKeys: Set<String>,
    onSelectedKeysChange: (Set<String>) -> Unit,
    customAnchorName: String,
    onAnchorNameChange: (String) -> Unit,
    toastFeedback: String?,
    onClearList: () -> Unit,
    onSizeResolved: (String, Long) -> Unit,
    onRecordLive: (CapturedResource) -> Unit,
    onDownloadResource: (CapturedResource, Boolean) -> Unit,
    onBatchDownload: (List<CapturedResource>) -> Unit,
    onCopyUrl: (CapturedResource) -> Unit,
    onOpenDownloadedDir: (File) -> Unit,
    onPreviewImage: (List<CapturedResource>, CapturedResource) -> Unit,
    onPreviewMedia: (CapturedResource) -> Unit,
) {
    val language = LocalAppLanguage.current
    // 1. 目标网页地址输入条（粘贴网址 -> 只抓此页）
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DesktopTextField(
            value = urlInput,
            onValueChange = onUrlInputChange,
            placeholder = tr("粘贴目标网页链接，例如 https://space.bilibili.com/1366321010/dynamic（只抓此页，不改系统代理）"),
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
        AppTooltip(tr("从剪贴板一键粘贴网址")) {
            DesktopSecondaryButton(
                onClick = onPasteClipboard,
                enabled = !state.running && !state.clearingProfile,
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(tr("粘贴"), fontSize = 12.sp)
            }
        }
        AppTooltip(tr("在独立窗口打开目标网页完成登录或手动切换 1080P/4K，关闭窗口后将自动用最新登录态重抓")) {
            DesktopSecondaryButton(
                onClick = onLoginAndResniff,
                enabled = urlInput.isNotBlank() && !state.running && !state.clearingProfile,
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(tr("弹窗登录并重抓"), fontSize = 12.sp)
            }
        }
    }

    // 2. 状态提示条（即时 toast 反馈优先显示，避免被陈旧错误横幅长期遮挡）
    val engineSummary = state.detectedBrowserName?.let { tr("{0} 隔离引擎就绪", it) } ?: tr("静态 HTML 兜底模式")
    val bannerText = when {
        toastFeedback != null -> toastFeedback
        state.errorMessage != null -> localizeSnifferDynamicMessage(language, state.errorMessage)
        !state.statusMessage.isNullOrBlank() -> localizeSnifferDynamicMessage(language, state.statusMessage)
        state.showWindow -> tr("{0} · 「弹窗浏览」将打开独立浏览器窗口，适合 B 站动态/小红书等需登录、滑块或手动点播放的网页", engineSummary)
        else -> tr("{0} · 「静默抓包」不改系统代理、不装证书、不混入其他标签流量；视频号请切「实时嗅探」", engineSummary)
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
        sortMode = sortMode,
        onSelectSortMode = onSelectSortMode,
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
        runningTitle = if (state.showWindow) tr("正在监听独立浏览器窗口…") else tr("正在静默加载并滚动抓取此网页…"),
        idleTitle = tr("粘贴任意单个网页网址，点右下角「开始抓取此网页」"),
        runningSubtitle = if (state.showWindow) {
            tr("在弹出的独立窗口里登录、滚动或点播视频，捕获到的资源会实时出现在这里；关闭窗口即可结束")
        } else {
            tr("只捕获该单一网页的视频、音频、图片、直播流与文件；若该站点需要登录或滑块，可切右上角「弹窗浏览」")
        },
        idleSubtitle = tr("零系统代理修改、零其他网页杂音；电脑版微信视频号直播请切换到「实时嗅探」标签"),
        listMinHeight = if (authHint != null) 170.dp else 190.dp,
        listMaxHeight = 290.dp,
        onClearList = onClearList,
        onSizeResolved = onSizeResolved,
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
    sortMode: SnifferSortMode,
    onSelectSortMode: (SnifferSortMode) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedKeys: Set<String>,
    onSelectedKeysChange: (Set<String>) -> Unit,
    customAnchorName: String,
    onAnchorNameChange: (String) -> Unit,
    toastFeedback: String?,
    onClearList: () -> Unit,
    onSizeResolved: (String, Long) -> Unit,
    onRecordLive: (CapturedResource) -> Unit,
    onDownloadResource: (CapturedResource, Boolean) -> Unit,
    onBatchDownload: (List<CapturedResource>) -> Unit,
    onCopyUrl: (CapturedResource) -> Unit,
    onOpenDownloadedDir: (File) -> Unit,
    onPreviewImage: (List<CapturedResource>, CapturedResource) -> Unit,
    onPreviewMedia: (CapturedResource) -> Unit,
) {
    val language = LocalAppLanguage.current
    val bannerText = when {
        toastFeedback != null -> toastFeedback
        state.errorMessage != null -> localizeSnifferDynamicMessage(language, state.errorMessage)
        !state.caInstalled -> tr("首次嗅探 HTTPS 资源（视频号、桌面客户端媒体）请先点右上角「安装本机证书」；网银/微信聊天/支付默认自动直通跳过")
        !state.statusMessage.isNullOrBlank() -> buildString {
            append(localizeSnifferDynamicMessage(language, state.statusMessage))
            if (!state.upstreamProxySummary.isNullOrBlank()) {
                append(I18nCatalog.format(language, " · 已自动级联原代理 {0}", state.upstreamProxySummary))
            }
        }
        else -> tr("{0} · 关闭弹窗或停止嗅探即自动恢复系统代理", localizeSnifferCaptureScopeSummary(language, state.captureScope))
    }
    SnifferStatusBanner(
        text = bannerText,
        isError = toastFeedback == null && state.errorMessage != null,
        isToast = toastFeedback != null,
        isWarn = toastFeedback == null && state.errorMessage == null && !state.caInstalled,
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
        sortMode = sortMode,
        onSelectSortMode = onSelectSortMode,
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
        runningTitle = tr("正在实时监听网络资源…"),
        idleTitle = tr("尚未开启实时嗅探"),
        runningSubtitle = tr("现在打开 PC 微信视频号直播间/小程序或播放音视频，捕获到的直播流与媒体会自动出现在这里"),
        idleSubtitle = tr("点击右下角「开始实时嗅探」，再去打开目标视频号直播间即可自动抓包（只抓单个网页请用「指定网页」标签）"),
        listMinHeight = 210.dp,
        listMaxHeight = 330.dp,
        onClearList = onClearList,
        onSizeResolved = onSizeResolved,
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
    val language = LocalAppLanguage.current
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
            text = localizeSnifferDynamicMessage(language, hint),
            fontSize = 12.sp,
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
                    text = tr("弹窗登录并重抓"),
                    fontSize = 12.sp,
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
            fontSize = 12.sp,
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

internal fun resolveSnifferEffectiveSize(
    resource: CapturedResource,
    task: SnifferDownloadTask?,
): Long {
    if (resource.kind == SnifferResourceKind.LIVE) return -1L
    if (resource.contentLength > 0L) return resource.contentLength
    if (task != null) {
        if (task.phase == SnifferDownloadPhase.COMPLETED) {
            val doneLen = task.downloadedBytes.takeIf { it > 0L }
                ?: task.outputFile?.takeIf { it.isFile }?.length()?.takeIf { it > 0L }
            if (doneLen != null) return doneLen
        }
        if (task.totalBytes > 0L) return task.totalBytes
    }
    return -1L
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.CapturedResourceWorkspace(
    resources: List<CapturedResource>,
    thumbnails: Map<String, ImageBitmap>,
    taskByDedupKey: Map<String, SnifferDownloadTask>,
    selectedKind: SnifferResourceKind?,
    onSelectKind: (SnifferResourceKind?) -> Unit,
    sizeFilter: SnifferSizeFilter,
    onSelectSizeFilter: (SnifferSizeFilter) -> Unit,
    sortMode: SnifferSortMode,
    onSelectSortMode: (SnifferSortMode) -> Unit,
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
    onSizeResolved: (String, Long) -> Unit,
    onRecordLive: (CapturedResource) -> Unit,
    onDownloadResource: (CapturedResource, Boolean) -> Unit,
    onBatchDownload: (List<CapturedResource>) -> Unit,
    onCopyUrl: (CapturedResource) -> Unit,
    onOpenDownloadedDir: (File) -> Unit,
    onPreviewImage: (List<CapturedResource>, CapturedResource) -> Unit,
    onPreviewMedia: (CapturedResource) -> Unit,
) {
    val language = LocalAppLanguage.current
    val cardShape = AppDimens.RadiusControl
    val countsByKind = remember(resources) {
        SnifferResourceKind.entries.associateWith { kind -> resources.count { it.kind == kind } }
    }
    val filteredResources = remember(resources, taskByDedupKey, selectedKind, sizeFilter, sortMode, searchQuery) {
        val matched = resources.filter { res ->
            val effectiveSize = resolveSnifferEffectiveSize(res, taskByDedupKey[res.dedupKey])
            SnifferClassifier.matchesFilter(res, selectedKind, sizeFilter, searchQuery, effectiveSize = effectiveSize)
        }
        SnifferClassifier.sortResources(matched, sortMode) { res ->
            resolveSnifferEffectiveSize(res, taskByDedupKey[res.dedupKey])
        }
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

    // 1. 分类计数胶囊栏 + 右侧文件大小排序选择器
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DesktopFilterPill(
                selected = selectedKind == null,
                onClick = { onSelectKind(null) },
                label = tr("全部 ({0})", resources.size),
            )
            SnifferResourceKind.entries.forEach { kind ->
                val count = countsByKind[kind] ?: 0
                val kindLabel = localizeSnifferKind(language, kind)
                DesktopFilterPill(
                    selected = selectedKind == kind,
                    onClick = { onSelectKind(kind) },
                    label = if (count > 0) "$kindLabel ($count)" else kindLabel,
                    leadingIcon = iconForKind(kind),
                    leadingColor = if (selectedKind == kind) AppleColors.Accent else tintForKind(kind),
                )
            }
        }
        DesktopDropdown(
            options = SnifferSortMode.entries,
            selected = sortMode,
            labelFor = { localizeSnifferSortMode(language, it) },
            onSelect = onSelectSortMode,
            modifier = Modifier.widthIn(min = 132.dp, max = 200.dp),
        )
    }

    // 2. 搜索 + 体积降噪 + 勾选与批量操作栏
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val allVisibleSelected = filteredResources.isNotEmpty() && selectedVisible.size == filteredResources.size
        AppTooltip(if (allVisibleSelected) tr("取消全选当前列表") else tr("全选当前筛选结果")) {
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
                    text = if (selectedVisible.isNotEmpty()) tr("已选 {0}", selectedVisible.size) else tr("全选"),
                    fontSize = 12.sp,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelPrimary,
                )
            }
        }

        AppSearchField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = tr("筛选已捕获列表（文件名、域名或格式如 mp4 / png / pdf）…"),
            modifier = Modifier.weight(1f),
        )

        DesktopDropdown(
            options = SnifferSizeFilter.entries,
            selected = sizeFilter,
            labelFor = { if (it == SnifferSizeFilter.ANY) I18nCatalog.tr(language, "全部大小") else it.label },
            onSelect = onSelectSizeFilter,
            modifier = Modifier.widthIn(min = 104.dp, max = 148.dp),
        )

        if (selectedVisible.isNotEmpty()) {
            DesktopPrimaryButton(
                onClick = { onBatchDownload(selectedVisible) },
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 11.dp),
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(tr("下载已选 ({0})", selectedVisible.size), fontSize = 12.sp, style = TabularNumberStyle)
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
                Text(tr("下载全部 ({0})", batchAllCandidates.size), fontSize = 12.sp, style = TabularNumberStyle)
            }
        }

        AppTooltip(tr("清空当前标签下已捕获的全部资源")) {
            DesktopGhostButton(
                onClick = onClearList,
                enabled = resources.isNotEmpty(),
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(tr("清空"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
            }
        }
    }

    if (showLiveNoteBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = tr("直播录制备注名"),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = AppleColors.LabelSecondary,
            )
            DesktopTextField(
                value = customAnchorName,
                onValueChange = onAnchorNameChange,
                placeholder = tr("选填（点击「立即录制」后作为录播媒体库主播名称，留空默认「视频号直播」）"),
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
    }

    // 3. 捕获资源列表
    val listState = rememberLazyListState()
    LaunchedEffect(sortMode, selectedKind, sizeFilter, searchQuery) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0)
        }
    }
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
                        resources.isNotEmpty() -> tr("当前筛选条件下没有匹配的资源")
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
                        resources.isNotEmpty() -> tr("共捕获 {0} 条资源，可切换分类、清空筛选词或将体积筛选调整为「全部大小」查看", resources.size)
                        isRunning -> runningSubtitle
                        else -> idleSubtitle
                    },
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    lineHeight = 16.sp,
                )
                if (resources.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    DesktopSecondaryButton(
                        onClick = {
                            onSelectKind(null)
                            onSelectSizeFilter(SnifferSizeFilter.ANY)
                            onSearchQueryChange("")
                        },
                        modifier = Modifier.height(30.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Text(tr("重置筛选"), fontSize = 12.sp)
                    }
                }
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
                        onSizeResolved = { bytes -> onSizeResolved(resource.dedupKey, bytes) },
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
    onSizeResolved: (Long) -> Unit,
) {
    val language = LocalAppLanguage.current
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
    val effectiveSize = remember(resource.kind, resource.contentLength, downloadTask?.phase, downloadTask?.downloadedBytes, downloadTask?.totalBytes, existingDoneFile?.absolutePath) {
        resolveSnifferEffectiveSize(resource, downloadTask)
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
            val localLoaded = existingDoneFile?.let { file ->
                SnifferImageRepository.shared.loadLocalImage(file, maxEdgePx = 160).getOrNull()
            }
            if (localLoaded != null) {
                if (localLoaded.byteSize > 0L && resource.contentLength <= 0L) {
                    onSizeResolved(localLoaded.byteSize)
                }
                resolvedThumb = localLoaded.bitmap
            } else {
                resolvedThumb = SnifferImageRepository.shared.loadThumbnail(
                    resource = resource,
                    preCaptured = null,
                    maxEdgePx = 160,
                    onSizeResolved = { bytes ->
                        if (resource.contentLength <= 0L) onSizeResolved(bytes)
                    },
                )
            }
        }
    }

    val isBusy = downloadTask?.phase == SnifferDownloadPhase.RUNNING ||
        downloadTask?.phase == SnifferDownloadPhase.QUEUED

    // 在右键点击时懒构建菜单项，始终捕获最新的 resource / 筛选图片列表 / 回调闭包
    ContextMenuArea(
        items = {
            buildList {
                if (isPreviewable) {
                    add(
                        ContextMenuItem(
                            I18nCatalog.tr(language, if (isImage) "放大预览图片" else "内置预览播放"),
                            onPreview,
                        ),
                    )
                }
                add(ContextMenuItem(I18nCatalog.tr(language, "复制资源直链"), onCopy))
                if (resource.kind == SnifferResourceKind.LIVE) {
                    if (allowChannelsDirectRecord) {
                        add(ContextMenuItem(I18nCatalog.tr(language, "立即录制"), onRecordLive))
                        add(ContextMenuItem(I18nCatalog.tr(language, "存为 MP4")) { onDownload(true) })
                    } else {
                        add(ContextMenuItem(I18nCatalog.tr(language, "录为 MP4")) { onDownload(true) })
                    }
                } else if (completedOutputFile != null) {
                    add(ContextMenuItem(I18nCatalog.tr(language, "打开位置")) { onOpenDir(completedOutputFile) })
                } else if (!isBusy) {
                    add(ContextMenuItem(I18nCatalog.tr(language, "下载到本地")) { onDownload(false) })
                }
            }
        },
    ) {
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
                    val language = LocalAppLanguage.current
                    Icon(
                        imageVector = iconForKind(resource.kind),
                        contentDescription = localizeSnifferKind(language, resource.kind),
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
                            contentDescription = tr("内置预览播放"),
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
        if (isPreviewable) {
            AppTooltip(if (isImage) tr("点击放大预览图片") else tr("点击内置预览播放")) {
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
                    text = localizeSnifferBadge(language, resource.formatBadge),
                    fontSize = 12.sp,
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
                        fontSize = 12.sp,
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
                    modifier = Modifier.weight(1f),
                )
                val sizeLabel = when {
                    effectiveSize > 0L -> Format.formatBytes(effectiveSize)
                    resource.kind == SnifferResourceKind.LIVE -> tr("实时流")
                    else -> tr("未知大小")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = sizeLabel,
                        fontSize = 12.sp,
                        fontWeight = if (effectiveSize > 0L) FontWeight.Medium else FontWeight.Normal,
                        style = TabularNumberStyle,
                        color = if (effectiveSize > 0L) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                        maxLines = 1,
                    )
                    Text(
                        text = "· $timeText",
                        fontSize = 11.5.sp,
                        style = TabularNumberStyle,
                        color = AppleColors.LabelSecondary,
                        maxLines = 1,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = resource.url,
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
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
            AppTooltip(tr("复制资源直链")) {
                DesktopGhostButton(
                    onClick = onCopy,
                    modifier = Modifier.height(28.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = tr("复制"), modifier = Modifier.size(13.dp))
                }
            }

            if (isPreviewable) {
                AppTooltip(if (isImage) tr("放大预览图片") else tr("内置预览播放")) {
                    DesktopGhostButton(
                        onClick = onPreview,
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(
                            imageVector = if (isImage) Icons.Default.Visibility else Icons.Default.PlayArrow,
                            contentDescription = tr("预览"),
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(tr("预览"), fontSize = 12.sp)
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
                        Text(tr("存为 MP4"), fontSize = 12.sp)
                    }
                    DesktopPrimaryButton(
                        onClick = onRecordLive,
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text(tr("立即录制"), fontSize = 12.sp)
                    }
                } else {
                    DesktopPrimaryButton(
                        onClick = { onDownload(true) },
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text(tr("录为 MP4"), fontSize = 12.sp)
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
                        Text(tr("打开位置"), fontSize = 12.sp)
                    }
                } else {
                    DesktopPrimaryButton(
                        onClick = { onDownload(false) },
                        enabled = !isBusy,
                        modifier = Modifier.height(28.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isBusy) tr("队列中") else tr("下载"), fontSize = 12.sp)
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun InlineTaskStatusBadge(task: SnifferDownloadTask) {
    val (label, color) = when (task.phase) {
        SnifferDownloadPhase.QUEUED -> tr("排队中") to AppleColors.WarningText
        SnifferDownloadPhase.RUNNING -> {
            val pct = task.progressFraction?.let { "${(it * 100).toInt()}%" } ?: Format.formatBytes(task.downloadedBytes)
            tr("下载中 {0}", pct) to AppleColors.Accent
        }
        SnifferDownloadPhase.COMPLETED -> tr("已保存") to AppleColors.SuccessText
        SnifferDownloadPhase.FAILED -> tr("失败") to AppleColors.DangerText
        SnifferDownloadPhase.CANCELLED -> tr("已取消") to AppleColors.LabelTertiary
    }
    Text(
        text = label,
        fontSize = 12.sp,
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
            text = tr("共 {0} 项任务 · 进行中 {1} · 已完成 {2}（最多 3 路并发，重名自动编号不覆盖）", tasks.size, runningCount, doneCount),
            fontSize = 12.sp,
            style = TabularNumberStyle,
            color = AppleColors.LabelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = tr("默认按 直播与视频 / 音频 / 图片 / 文件 归档"),
            fontSize = 12.sp,
            color = AppleColors.LabelSecondary,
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
                    text = tr("暂无下载任务"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = tr("在「指定网页」「实时嗅探」点击下载/批量下载，或在「粘贴直链」入队后，实时进度与速度将显示在这里"),
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                )
                Spacer(Modifier.height(10.dp))
                DesktopGhostButton(onClick = { onOpenDir(effectiveSaveRoot) }) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(tr("查看已保存目录"), fontSize = 12.sp)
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
    val language = LocalAppLanguage.current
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
                text = localizeSnifferBadge(language, task.resource.formatBadge),
                fontSize = 12.sp,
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
                    fontSize = 12.sp,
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
                text = localizeSnifferPhase(language, task.phase),
                fontSize = 12.sp,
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
                            Text(tr("停止并保存"), fontSize = 12.sp)
                        }
                    }
                    DesktopGhostButton(
                        onClick = onCancel,
                        modifier = Modifier.height(26.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(tr("取消"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                    }
                }
                SnifferDownloadPhase.QUEUED -> {
                    DesktopGhostButton(
                        onClick = onCancel,
                        modifier = Modifier.height(26.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(tr("取消"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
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
                        Text(tr("重试"), fontSize = 12.sp)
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
                            Text(tr("打开目录"), fontSize = 12.sp)
                        }
                        val isMedia = SnifferPreviewSession.isMediaPreviewable(task.resource.kind)
                        val isImage = task.resource.kind == SnifferResourceKind.IMAGE
                        if (isMedia) {
                            if (hasValidFile) {
                                AppTooltip(tr("在弹窗内快速预览播放")) {
                                    DesktopSecondaryButton(
                                        onClick = { onPreviewMedia(task.resource, file) },
                                        modifier = Modifier.height(26.dp),
                                        contentPadding = PaddingValues(horizontal = 9.dp),
                                    ) {
                                        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(13.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text(tr("预览"), fontSize = 12.sp)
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
                                Text(tr("播放"), fontSize = 12.sp)
                            }
                        } else if (isImage) {
                            DesktopSecondaryButton(
                                onClick = { onOpenFile(file) },
                                modifier = Modifier.height(26.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp),
                            ) {
                                Text(tr("打开文件"), fontSize = 12.sp)
                            }
                            if (hasValidFile) {
                                DesktopPrimaryButton(
                                    onClick = { onPreviewImage(task.resource, file) },
                                    modifier = Modifier.height(26.dp),
                                    contentPadding = PaddingValues(horizontal = 9.dp),
                                ) {
                                    Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text(tr("预览"), fontSize = 12.sp)
                                }
                            }
                        } else {
                            DesktopSecondaryButton(
                                onClick = { onOpenFile(file) },
                                modifier = Modifier.height(26.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp),
                            ) {
                                Text(tr("打开文件"), fontSize = 12.sp)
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
                    tr("已写入 {0}", Format.formatBytes(task.downloadedBytes))
                }
                Text(
                    text = bytesInfo,
                    fontSize = 12.sp,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelSecondary,
                )
                val speedText = if (task.speedBytesPerSec > 0L) "${Format.formatBytes(task.speedBytesPerSec)}/s" else tr("连接中…")
                Text(
                    text = speedText,
                    fontSize = 12.sp,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelSecondary,
                )
            }
        } else if (task.phase == SnifferDownloadPhase.COMPLETED && task.outputFile != null) {
            Text(
                text = "${Format.formatBytes(task.downloadedBytes)} · ${task.outputFile.absolutePath}",
                fontSize = 12.sp,
                style = TabularNumberStyle,
                color = AppleColors.LabelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (task.phase == SnifferDownloadPhase.FAILED && !task.errorMessage.isNullOrBlank()) {
            Text(
                text = localizeSnifferDynamicMessage(language, task.errorMessage),
                fontSize = 12.sp,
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
    val language = LocalAppLanguage.current
    val scroll = rememberScrollState()
    val localizedProbeMessage = probeMessage?.let { localizeSnifferDynamicMessage(language, it) }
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
            label = tr("任意终端资源直链（HTTP / HTTPS）"),
            placeholder = tr("支持 FLV / M3U8 直播流、MP4 / WebM 视频、MP3 / FLAC 音频、JPG / PNG / WebP 图片及 PDF / ZIP 等直链"),
            singleLine = false,
            minLines = 3,
            maxLines = 5,
            isError = probeIsError,
            supportingText = if (probeIsError) localizedProbeMessage else null,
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
                    Text(tr("探测中…"))
                } else {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(tr("探测资源类型与大小"))
                }
            }
            Text(
                text = tr("若要粘贴普通网页链接抓取其全部媒体，请使用「指定网页」标签"),
                fontSize = 12.sp,
                color = AppleColors.LabelSecondary,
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
                            text = "${localizeSnifferKind(language, probedResource.kind)} · ${localizeSnifferBadge(language, probedResource.formatBadge)}",
                            fontSize = 12.sp,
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
                        text = localizedProbeMessage.orEmpty(),
                        fontSize = 12.sp,
                        color = AppleColors.LabelSecondary,
                    )
                    Text(
                        text = if (probedResource.kind == SnifferResourceKind.LIVE) {
                            tr("下载通道：FFmpeg 无损分片封装 MP4（支持随时秒停保存）")
                        } else {
                            tr("下载通道：原生 HTTP 流式直下（自动保留原扩展名并按分类归档）")
                        },
                        fontSize = 12.sp,
                        color = AppleColors.LabelSecondary,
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
                        Text(tr("预览"), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun localizeSnifferTab(language: AppLanguage, tab: SnifferDialogTab): String = when (tab) {
    SnifferDialogTab.WEB_PAGE -> I18nCatalog.tr(language, "指定网页")
    SnifferDialogTab.LIVE_SNIFFER -> I18nCatalog.tr(language, "实时嗅探")
    SnifferDialogTab.DOWNLOAD_QUEUE -> I18nCatalog.tr(language, "下载任务")
    SnifferDialogTab.DIRECT_DOWNLOAD -> I18nCatalog.tr(language, "粘贴直链")
}

private fun localizeSnifferKind(language: AppLanguage, kind: SnifferResourceKind): String = when (kind) {
    SnifferResourceKind.LIVE -> I18nCatalog.tr(language, "直播流")
    SnifferResourceKind.VIDEO -> I18nCatalog.tr(language, "视频")
    SnifferResourceKind.AUDIO -> I18nCatalog.tr(language, "音频")
    SnifferResourceKind.IMAGE -> I18nCatalog.tr(language, "图片")
    SnifferResourceKind.FILE -> I18nCatalog.tr(language, "文件")
}

private fun localizeSnifferCaptureScope(language: AppLanguage, scope: SnifferCaptureScope): String = when (scope) {
    SnifferCaptureScope.ALL_MEDIA -> I18nCatalog.tr(language, "全网资源")
    SnifferCaptureScope.CHANNELS_ONLY -> I18nCatalog.tr(language, "仅视频号直播")
}

private fun localizeSnifferCaptureScopeSummary(language: AppLanguage, scope: SnifferCaptureScope): String = when (scope) {
    SnifferCaptureScope.ALL_MEDIA -> I18nCatalog.tr(language, "浏览器、微信、小程序与音视频站均可嗅探（自动透传跳过网银/登录/聊天等敏感域名）")
    SnifferCaptureScope.CHANNELS_ONLY -> I18nCatalog.tr(language, "仅识别视频号与常用直播 CDN，其他站点全部直通不解密")
}

private fun localizeSnifferPhase(language: AppLanguage, phase: SnifferDownloadPhase): String = when (phase) {
    SnifferDownloadPhase.QUEUED -> I18nCatalog.tr(language, "排队中")
    SnifferDownloadPhase.RUNNING -> I18nCatalog.tr(language, "下载中")
    SnifferDownloadPhase.COMPLETED -> I18nCatalog.tr(language, "已完成")
    SnifferDownloadPhase.FAILED -> I18nCatalog.tr(language, "失败")
    SnifferDownloadPhase.CANCELLED -> I18nCatalog.tr(language, "已取消")
}

internal fun localizeSnifferSortMode(language: AppLanguage, mode: SnifferSortMode): String = when (mode) {
    SnifferSortMode.DEFAULT -> I18nCatalog.tr(language, "默认顺序")
    SnifferSortMode.SIZE_DESC -> I18nCatalog.tr(language, "文件从大到小")
    SnifferSortMode.SIZE_ASC -> I18nCatalog.tr(language, "文件从小到大")
}

internal fun localizeSnifferBadge(language: AppLanguage, badge: String): String {
    if (badge.isBlank() || language == AppLanguage.ZH_CN) return badge
    var out = badge
    if (out.contains("杜比视界")) {
        out = out.replace("杜比视界", I18nCatalog.tr(language, "杜比视界"))
    }
    if (out.endsWith("·合流")) {
        out = out.removeSuffix("·合流") + I18nCatalog.tr(language, "·合流")
    }
    return out
}

private val SNIFFER_LISTEN_NO_CA_REGEX = Regex("""^正在监听 127\.0\.0\.1:(\d+)（(.+)） · 未安装本机证书时仅捕获 HTTP，请先点击右上角安装证书$""")
private val SNIFFER_LISTEN_REGEX = Regex("""^正在监听 127\.0\.0\.1:(\d+)（(.+)）$""")
private val SNIFFER_START_LISTEN_FAIL_REGEX = Regex("""^启动监听失败：(.+)$""")
private val SNIFFER_INIT_CERT_FAIL_REGEX = Regex("""^初始化本机证书失败：(.+)$""")
private val SNIFFER_CERT_INSTALL_FAIL_REGEX = Regex("""^调用 certutil 安装证书失败：(.+)$""")
private val SNIFFER_CERT_UNTRUSTED_REGEX = Regex("""^未完成证书信任：(.+)$""")
private val SNIFFER_CERT_UNINSTALL_FAIL_REGEX = Regex("""^卸载证书失败：(.+)$""")
private val SNIFFER_STATIC_DONE_REGEX = Regex("""^静态解析完成，发现 (\d+) 条媒体/文件链接（安装 Edge 或 Chrome 可支持动态网页抓包）$""")
private val SNIFFER_CDP_TIMEOUT_REGEX = Regex("""^(.+) 调试通道启动超时，请关闭可能占用的后台浏览器窗口后重试$""")
private val SNIFFER_DIRECT_CAPTURED_REGEX = Regex("""^已捕获目标直链资源（共 (\d+) 条，未写入浏览器默认下载目录）$""")
private val SNIFFER_NAV_FAIL_REGEX = Regex("""^目标网页加载失败（(.+)），请检查网址是否可访问$""")
private val SNIFFER_SCROLL_STEP_REGEX = Regex("""^页面已加载，正在自动滚动触发懒加载资源（(\d+)/3）…$""")
private val SNIFFER_SILENT_DONE_REGEX = Regex("""^单页静默抓包已完成（本次共捕获 (\d+) 条资源，系统代理未受影响）$""")
private val SNIFFER_WINDOW_DONE_REGEX = Regex("""^独立窗口浏览嗅探已结束（累计捕获 (\d+) 条资源）$""")
private val SNIFFER_WEB_DONE_REGEX = Regex("""^指定网页嗅探完成（已捕获 (\d+) 条资源）$""")
private val SNIFFER_WEB_STOP_REGEX = Regex("""^已停止指定网页嗅探（已捕获 (\d+) 条资源）$""")
private val SNIFFER_AUTH_SYNC_REGEX = Regex("""^已自动同步 (.+) 设置页登录态$""")
private val SNIFFER_PROBE_FALLBACK_REGEX = Regex("""^未能探测到响应头，已按 (.+) \((.+)\) 准备直接尝试下载$""")
private val SNIFFER_PROBE_HTTP_ERR_REGEX = Regex("""^探测失败：服务器返回 HTTP (\d+)（链接可能已过期、需鉴权或禁止访问）$""")
private val SNIFFER_PROBE_OK_REGEX = Regex("""^探测成功：(.+) \((.+)\) · 大小：(.+) · 文件名：(.+)$""")
private val SNIFFER_HTTP_CODE_REGEX = Regex("""^服务器返回 HTTP (\d+)$""")
private val SNIFFER_FFMPEG_EXIT_REGEX = Regex("""^FFmpeg 退出码 (-?\d+)，未能保存流文件$""")
private val SNIFFER_DASH_FAIL_REGEX = Regex("""^FFmpeg 合并音视频失败（退出码 (-?\d+)）$""")
private val SNIFFER_HTML_FAIL_REGEX = Regex("""^静态抓取网页失败：(.+)$""")
private val SNIFFER_HTML_HTTP_REGEX = Regex("""^网页访问失败：服务器返回 HTTP (\d+)$""")
private val SNIFFER_IMG_DENIED_REGEX = Regex("""^图片请求被拒绝（HTTP (\d+)），登录态可能已过期或被防盗链拦截$""")
private val SNIFFER_IMG_HTTP_FAIL_REGEX = Regex("""^图片请求失败（HTTP (\d+)）$""")
private val SNIFFER_IMG_TOO_LARGE_REGEX = Regex("""^图片体积超过 (.+)$""")

internal fun localizeSnifferDynamicMessage(language: AppLanguage, raw: String): String {
    if (raw.isBlank() || language == AppLanguage.ZH_CN) return raw
    SNIFFER_LISTEN_NO_CA_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "正在监听 127.0.0.1:{0}（{1}） · 未安装本机证书时仅捕获 HTTP，请先点击右上角安装证书",
            m.groupValues[1],
            I18nCatalog.tr(language, m.groupValues[2]),
        )
    }
    SNIFFER_LISTEN_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "正在监听 127.0.0.1:{0}（{1}）",
            m.groupValues[1],
            I18nCatalog.tr(language, m.groupValues[2]),
        )
    }
    SNIFFER_START_LISTEN_FAIL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "启动监听失败：{0}", m.groupValues[1])
    }
    SNIFFER_INIT_CERT_FAIL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "初始化本机证书失败：{0}", m.groupValues[1])
    }
    SNIFFER_CERT_INSTALL_FAIL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "调用 certutil 安装证书失败：{0}", m.groupValues[1])
    }
    SNIFFER_CERT_UNTRUSTED_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "未完成证书信任：{0}", m.groupValues[1])
    }
    SNIFFER_CERT_UNINSTALL_FAIL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "卸载证书失败：{0}", m.groupValues[1])
    }
    SNIFFER_STATIC_DONE_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "静态解析完成，发现 {0} 条媒体/文件链接（安装 Edge 或 Chrome 可支持动态网页抓包）", m.groupValues[1])
    }
    SNIFFER_CDP_TIMEOUT_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "{0} 调试通道启动超时，请关闭可能占用的后台浏览器窗口后重试", m.groupValues[1])
    }
    SNIFFER_DIRECT_CAPTURED_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "已捕获目标直链资源（共 {0} 条，未写入浏览器默认下载目录）", m.groupValues[1])
    }
    SNIFFER_NAV_FAIL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "目标网页加载失败（{0}），请检查网址是否可访问", m.groupValues[1])
    }
    SNIFFER_SCROLL_STEP_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "页面已加载，正在自动滚动触发懒加载资源（{0}/3）…", m.groupValues[1])
    }
    SNIFFER_SILENT_DONE_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "单页静默抓包已完成（本次共捕获 {0} 条资源，系统代理未受影响）", m.groupValues[1])
    }
    SNIFFER_WINDOW_DONE_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "独立窗口浏览嗅探已结束（累计捕获 {0} 条资源）", m.groupValues[1])
    }
    SNIFFER_WEB_DONE_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "指定网页嗅探完成（已捕获 {0} 条资源）", m.groupValues[1])
    }
    SNIFFER_WEB_STOP_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "已停止指定网页嗅探（已捕获 {0} 条资源）", m.groupValues[1])
    }
    SNIFFER_AUTH_SYNC_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "已自动同步 {0} 设置页登录态", I18nCatalog.tr(language, m.groupValues[1]))
    }
    SNIFFER_PROBE_FALLBACK_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "未能探测到响应头，已按 {0} ({1}) 准备直接尝试下载",
            I18nCatalog.tr(language, m.groupValues[1]),
            localizeSnifferBadge(language, m.groupValues[2]),
        )
    }
    SNIFFER_PROBE_HTTP_ERR_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "探测失败：服务器返回 HTTP {0}（链接可能已过期、需鉴权或禁止访问）", m.groupValues[1])
    }
    SNIFFER_PROBE_OK_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "探测成功：{0} ({1}) · 大小：{2} · 文件名：{3}",
            I18nCatalog.tr(language, m.groupValues[1]),
            localizeSnifferBadge(language, m.groupValues[2]),
            I18nCatalog.tr(language, m.groupValues[3]),
            m.groupValues[4],
        )
    }
    SNIFFER_HTTP_CODE_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "服务器返回 HTTP {0}", m.groupValues[1])
    }
    SNIFFER_FFMPEG_EXIT_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "FFmpeg 退出码 {0}，未能保存流文件", m.groupValues[1])
    }
    SNIFFER_DASH_FAIL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "FFmpeg 合并音视频失败（退出码 {0}）", m.groupValues[1])
    }
    SNIFFER_HTML_FAIL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "静态抓取网页失败：{0}", I18nCatalog.tr(language, m.groupValues[1]))
    }
    SNIFFER_HTML_HTTP_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "网页访问失败：服务器返回 HTTP {0}", m.groupValues[1])
    }
    SNIFFER_IMG_DENIED_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "图片请求被拒绝（HTTP {0}），登录态可能已过期或被防盗链拦截", m.groupValues[1])
    }
    SNIFFER_IMG_HTTP_FAIL_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "图片请求失败（HTTP {0}）", m.groupValues[1])
    }
    SNIFFER_IMG_TOO_LARGE_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "图片体积超过 {0}", m.groupValues[1])
    }
    return I18nCatalog.tr(language, raw)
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
