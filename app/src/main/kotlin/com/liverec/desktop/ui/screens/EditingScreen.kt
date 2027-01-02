package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.ExportJob
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.cleanProjectName
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.ui.components.AppFeedbackToastHost
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppSearchField
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopConfirmDialog
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.DesktopModalDialog
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopTextField
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.LocalIsWindowResizing
import com.liverec.desktop.ui.components.LocalTabActive
import com.liverec.desktop.ui.components.ThumbnailCache
import com.liverec.desktop.ui.components.VideoDurationBadge
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.components.luminous3dCard
import com.liverec.desktop.ui.editing.CoverFrameCache
import com.liverec.desktop.ui.i18n.EditingStrings
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.onNavRequested
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 剪辑专区入口页：管理剪辑草稿与多轨工作台入口；已导出的成片统一在「导出作品」页查看。
 * 删除草稿只影响工程及其导入副本，不触及已导出的历史作品。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditingScreen(
    onOpenEditor: (String) -> Unit,
    onNavigateToExports: () -> Unit = { onNavRequested?.invoke(NavItem.EXPORT) },
    onNavigateToQueue: () -> Unit = { onNavRequested?.invoke(NavItem.CONVERSION) },
    onStartEditorDemoGuide: (() -> Unit)? = null,
    poppedOutProjectId: String? = null,
    onFocusPoppedOutEditor: (() -> Unit)? = null,
    onDockPoppedOutEditor: (() -> Unit)? = null,
) {
    val strings = LocalAppStrings.current
    val es = strings.editing
    val scope = rememberCoroutineScope()
    val tabActive = LocalTabActive.current
    val recordingRevision by RecordingStorage.revision.collectAsState()
    val editingRevision by EditingStorage.revision.collectAsState()

    val recordingsRoot = remember(recordingRevision) { RecordingStorage.root() }
    val projectsRootDir = remember(recordingsRoot) { EditingStorage.projectsRoot(recordingsRoot) }
    val projectsRootKey = remember(projectsRootDir) { MediaScreenCache.rootKeyFor(projectsRootDir) }
    val initialSnapshot = remember(projectsRootKey) { MediaScreenCache.editingProjectsByRoot[projectsRootKey] }

    var refreshToken by remember { mutableIntStateOf(0) }
    var handledRefreshToken by remember(projectsRootKey) { mutableIntStateOf(0) }
    var projects by remember(projectsRootKey) { mutableStateOf(initialSnapshot.orEmpty()) }
    var initialLoaded by remember(projectsRootKey) { mutableStateOf(initialSnapshot != null) }
    var refreshing by remember(projectsRootKey) { mutableStateOf(false) }
    var loadError by remember(projectsRootKey) { mutableStateOf<Throwable?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<FeedbackMessage?>(null) }

    var showNewDialog by remember { mutableStateOf(false) }
    var creatingProject by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ClipProjectEntry?>(null) }
    var renamingBusy by remember { mutableStateOf(false) }
    var deletingProject by remember { mutableStateOf<ClipProjectEntry?>(null) }
    var deletingBusy by remember { mutableStateOf(false) }

    val jobs by EditingExportController.jobs.collectAsState()
    // 提升到加载态分支外，从工作台返回、刷新或重命名后保留滚动位置不闪跳
    val gridState = rememberLazyGridState()

    LaunchedEffect(refreshToken, projectsRootKey, editingRevision, tabActive) {
        if (!tabActive) return@LaunchedEffect
        val manualRefresh = refreshToken != handledRefreshToken
        val cacheFresh = !manualRefresh &&
            initialLoaded &&
            MediaScreenCache.isEditingCacheFresh(projectsRootKey, editingRevision)
        if (cacheFresh) {
            MediaScreenCache.editingProjectsByRoot[projectsRootKey]?.let { projects = it }
            return@LaunchedEffect
        }
        handledRefreshToken = refreshToken
        refreshing = true
        loadError = null
        try {
            // 若刚从 ClipEditorScreen 退出，先等待内存/异步落盘收尾再读取磁盘列表，避免显示旧时长
            MediaScreenCache.awaitPendingProjectSaves(projectsRootKey)
            val revAtStart = EditingStorage.revision.value
            val loaded = withContext(Dispatchers.IO) {
                requireReadableMediaDirectory(projectsRootDir)
                EditingStorage.projects(recordingsRoot).list()
            }
            MediaScreenCache.putEditingProjects(projectsRootKey, loaded, revAtStart)
            projects = loaded
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (projects.isEmpty()) loadError = t
        } finally {
            initialLoaded = true
            refreshing = false
        }
    }

    // 切离保活页签时收起临时弹窗，防止窗口级 Dialog 跨页悬浮
    LaunchedEffect(tabActive) {
        if (!tabActive) {
            if (!creatingProject) showNewDialog = false
            if (!renamingBusy) renaming = null
            if (!deletingBusy) deletingProject = null
        }
    }

    val filteredProjects = remember(projects, searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            projects
        } else {
            projects.filter { it.project.name.contains(trimmed, ignoreCase = true) }
        }
    }
    val loadState = editingLoadState(
        loaded = initialLoaded,
        error = loadError,
        totalCount = projects.size,
        visibleCount = filteredProjects.size,
        query = searchQuery,
    )
    val showSearchBar = projects.size >= 6 || searchQuery.isNotEmpty()
    val isWindowResizing = LocalIsWindowResizing.current
    val latestOnOpenEditor by rememberUpdatedState(onOpenEditor)
    val latestPoppedOutProjectId by rememberUpdatedState(poppedOutProjectId)
    val latestOnFocusPoppedOut by rememberUpdatedState(onFocusPoppedOutEditor)
    val poppedOutLockedMsg = tr("该草稿正在独立窗口中编辑，请先召回或关闭独立窗口后再操作")
    val latestPoppedOutLockedMsg by rememberUpdatedState(poppedOutLockedMsg)
    val onOpenProject = remember {
        { id: String ->
            if (!deletingBusy && !renamingBusy) {
                if (id == latestPoppedOutProjectId && latestOnFocusPoppedOut != null) {
                    latestOnFocusPoppedOut?.invoke()
                } else {
                    latestOnOpenEditor(id)
                }
            }
        }
    }
    val onRenameProject = remember {
        { entry: ClipProjectEntry ->
            if (!deletingBusy && !renamingBusy) {
                if (entry.id == latestPoppedOutProjectId) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Warning, latestPoppedOutLockedMsg)
                } else {
                    renaming = entry
                }
            }
        }
    }
    val onDeleteProject = remember {
        { entry: ClipProjectEntry ->
            if (!deletingBusy && !renamingBusy) {
                if (entry.id == latestPoppedOutProjectId) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Warning, latestPoppedOutLockedMsg)
                } else {
                    deletingProject = entry
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            DesktopTopBar(
                title = es.screenTitle,
                subtitle = es.draftCountSubtitle(projects.size),
                actions = {
                    AppTooltip(es.actionRefreshTooltip) {
                        IconButton(
                            onClick = { if (!refreshing) refreshToken++ },
                            enabled = !refreshing,
                            modifier = Modifier
                                .size(32.dp)
                                .pointerHoverIcon(if (refreshing) PointerIcon.Default else PointerIcon.Hand),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = if (refreshing) es.actionRefreshing else es.actionRefresh,
                                tint = if (refreshing) AppleColors.LabelTertiary else AppleColors.LabelSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                    DesktopPrimaryButton(
                        onClick = { showNewDialog = true },
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(32.dp).guideAnchor(GuideAnchorId.EDITING_NEW_PROJECT),
                    ) {
                        Icon(Icons.Default.Add, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(es.actionNewProject, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                },
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .guideAnchor(GuideAnchorId.EDITING_CONTENT_AREA)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (poppedOutProjectId != null) {
                    val activePoppedEntry = remember(projects, poppedOutProjectId) {
                        projects.firstOrNull { it.id == poppedOutProjectId }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .appleCardSurface(AppDimens.RadiusCard)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(AppleColors.AccentSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                tint = AppleColors.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = activePoppedEntry?.project?.name?.let {
                                    tr("正在独立窗口中编辑：{0}").replace("{0}", it)
                                } ?: tr("剪辑工作台已在独立窗口中运行"),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = tr("可边浏览主窗口监控或录播库，边在副屏继续剪辑；关闭外窗将自动召回。"),
                                fontSize = 11.5.sp,
                                color = AppleColors.LabelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (onFocusPoppedOutEditor != null) {
                            DesktopSecondaryButton(
                                onClick = onFocusPoppedOutEditor,
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(tr("切到独立窗口"), fontSize = 12.sp, maxLines = 1)
                            }
                        }
                        if (onDockPoppedOutEditor != null) {
                            DesktopPrimaryButton(
                                onClick = onDockPoppedOutEditor,
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.CallReceived, null, Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("召回到主窗口"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                    }
                }
                AnimatedVisibility(
                    visible = showSearchBar,
                    enter = fadeIn(AppMotion.quickTween(140)) + expandVertically(AppMotion.quickTween(160)),
                    exit = fadeOut(AppMotion.quickExitTween(100)) + shrinkVertically(AppMotion.quickExitTween(140)),
                ) {
                    AppSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = es.searchPlaceholder,
                        shape = AppDimens.RadiusPill,
                        modifier = Modifier.widthIn(max = 280.dp).fillMaxWidth(),
                    )
                }

                AnimatedContent(
                    targetState = loadState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = {
                        if (isWindowResizing) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(AppMotion.quickTween(160)) togetherWith fadeOut(AppMotion.quickExitTween(100))
                        }
                    },
                    label = "editing_load_state",
                ) { state ->
                    when (state) {
                        EditingLoadState.Loading -> {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = AppleColors.Accent, strokeWidth = 2.dp)
                            }
                        }
                        EditingLoadState.Error -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .appleCardSurface(AppDimens.RadiusCard),
                                contentAlignment = Alignment.Center,
                            ) {
                                DesktopEmptyState(
                                    icon = Icons.Default.ErrorOutline,
                                    title = es.loadErrorTitle,
                                    subtitle = es.loadErrorSubtitle,
                                    action = {
                                        DesktopSecondaryButton(onClick = { refreshToken++ }) {
                                            Text(es.actionRetry)
                                        }
                                    },
                                )
                            }
                        }
                        EditingLoadState.Empty -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .appleCardSurface(AppDimens.RadiusCard),
                                contentAlignment = Alignment.Center,
                            ) {
                                DesktopEmptyState(
                                    icon = Icons.Default.ContentCut,
                                    title = es.emptyTitle,
                                    subtitle = es.emptySubtitle,
                                    action = {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            DesktopPrimaryButton(
                                                onClick = { showNewDialog = true },
                                                contentPadding = PaddingValues(horizontal = 16.dp),
                                                modifier = Modifier.height(34.dp),
                                            ) {
                                                Icon(Icons.Default.Add, null, Modifier.size(15.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    es.actionNewProject,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (onStartEditorDemoGuide != null) {
                                                DesktopSecondaryButton(
                                                    onClick = onStartEditorDemoGuide,
                                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                                    modifier = Modifier.height(34.dp).testTag("editing-empty-demo-editor-guide"),
                                                ) {
                                                    Text(
                                                        tr("体验示例草稿（工作台引导）"),
                                                        fontSize = 12.5.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                        EditingLoadState.NoMatch -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .appleCardSurface(AppDimens.RadiusCard),
                                contentAlignment = Alignment.Center,
                            ) {
                                DesktopEmptyState(
                                    icon = Icons.Default.SearchOff,
                                    title = es.noMatchTitle,
                                    subtitle = es.noMatchSubtitle,
                                    action = {
                                        DesktopSecondaryButton(onClick = { searchQuery = "" }) {
                                            Text(es.actionClearSearch)
                                        }
                                    },
                                )
                            }
                        }
                        EditingLoadState.Ready -> {
                            // 离散列数跳过边界：同列数分桶内拉伸窗口时仅计算 columns，完整跳过草稿网格重组。
                            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                val columns = when {
                                    maxWidth >= 1020.dp -> (maxWidth / 340.dp).toInt().coerceIn(3, 4)
                                    maxWidth >= 560.dp -> 2
                                    else -> 1
                                }
                                EditingProjectsGridBody(
                                    columns = columns,
                                    filteredProjects = filteredProjects,
                                    jobs = jobs,
                                    recordingsRoot = recordingsRoot,
                                    projectsRootKey = projectsRootKey,
                                    previewRefreshVersion = refreshToken,
                                    gridState = gridState,
                                    isWindowResizing = isWindowResizing,
                                    onOpenProject = onOpenProject,
                                    onRenameProject = onRenameProject,
                                    onDeleteProject = onDeleteProject,
                                    onNavigateToExports = onNavigateToExports,
                                    onNavigateToQueue = onNavigateToQueue,
                                )
                            }
                        }
                    }
                }
            }
        }

        AppFeedbackToastHost(
            feedback = feedback,
            onDismiss = { feedback = null },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    if (tabActive && showNewDialog) {
        val suggestedName = remember(projects, es.defaultProjectBaseName) {
            suggestNextUntitledName(projects, es.defaultProjectBaseName)
        }
        NewProjectDialog(
            es = es,
            cancelLabel = strings.actionCancel,
            defaultName = suggestedName,
            busy = creatingProject,
            onDismiss = { if (!creatingProject) showNewDialog = false },
            onCreate = { name ->
                if (creatingProject) return@NewProjectDialog
                creatingProject = true
                scope.launch {
                    val now = System.currentTimeMillis()
                    val id = try {
                        withContext(Dispatchers.IO) {
                            EditingStorage.projects(recordingsRoot).create(name, now)
                        }
                    } finally {
                        creatingProject = false
                    }
                    showNewDialog = false
                    if (id == null) {
                        feedback = FeedbackMessage(DesktopFeedbackTone.Error, es.toastCreateFailed)
                        refreshToken++
                    } else {
                        val cleaned = cleanProjectName(name)
                        MediaScreenCache.upsertEditingProjectEntry(
                            projectsRootKey,
                            ClipProjectEntry(
                                id = id,
                                project = ClipProject(name = cleaned, createdAtMillis = now, updatedAtMillis = now),
                                updatedAtMillis = now,
                            ),
                        )
                        onOpenEditor(id)
                    }
                }
            },
        )
    }

    if (tabActive) {
    renaming?.let { entry ->
        RenameProjectDialog(
            es = es,
            cancelLabel = strings.actionCancel,
            initial = entry.project.name,
            busy = renamingBusy,
            onDismiss = { if (!renamingBusy) renaming = null },
            onConfirm = { nextName ->
                if (renamingBusy) return@RenameProjectDialog
                val cleaned = cleanProjectName(nextName)
                if (cleaned == entry.project.name) {
                    renaming = null
                    return@RenameProjectDialog
                }
                renamingBusy = true
                scope.launch {
                    try {
                        val now = System.currentTimeMillis()
                        val updatedEntry = withContext(Dispatchers.IO) {
                            val store = EditingStorage.projects(recordingsRoot)
                            val latest = store.read(entry.id) ?: return@withContext null
                            val updated = latest.copy(name = cleaned, updatedAtMillis = now)
                            if (store.write(entry.id, updated)) {
                                ClipProjectEntry(entry.id, updated, now)
                            } else {
                                null
                            }
                        }
                        renaming = null
                        if (updatedEntry != null) {
                            MediaScreenCache.upsertEditingProjectEntry(projectsRootKey, updatedEntry)
                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, es.toastRenamed)
                            refreshToken++
                        } else {
                            feedback = FeedbackMessage(DesktopFeedbackTone.Error, es.toastRenameFailed)
                        }
                    } finally {
                        renamingBusy = false
                    }
                }
            },
        )
    }

    deletingProject?.let { entry ->
        val dirSizeBytes by produceState<Long?>(initialValue = null, key1 = entry.id, key2 = projectsRootKey) {
            value = withContext(Dispatchers.IO) {
                computeDirectoryBytes(EditingStorage.projects(recordingsRoot).dirOf(entry.id))
            }
        }
        val sizeText = dirSizeBytes?.takeIf { it > 0L }?.let(Format::formatBytes)
        val runningJobs = jobs.filter { it.projectId == entry.id && it.phase == ExportPhase.RUNNING }
        val isExporting = runningJobs.isNotEmpty()
        DesktopConfirmDialog(
            onDismissRequest = { if (!deletingBusy) deletingProject = null },
            title = if (isExporting) es.deleteDialogExportingTitle else es.deleteDialogTitle,
            message = if (isExporting) {
                es.deleteDialogExportingMessage(entry.project.name, sizeText)
            } else {
                es.deleteDialogMessage(entry.project.name, sizeText)
            },
            confirmText = when {
                deletingBusy && isExporting -> es.deleteDialogCancelingConfirm
                deletingBusy -> es.deleteDialogDeletingConfirm
                isExporting -> es.menuCancelExportAndDelete
                else -> es.deleteDialogConfirm
            },
            dismissText = strings.actionCancel,
            danger = true,
            confirmEnabled = !deletingBusy,
            dismissEnabled = !deletingBusy,
            dismissOnClickOutside = !deletingBusy,
            onConfirm = {
                if (deletingBusy) return@DesktopConfirmDialog
                deletingBusy = true
                scope.launch {
                    try {
                        val activeJobIds = EditingExportController.jobs.value
                            .asSequence()
                            .filter { it.projectId == entry.id && it.phase == ExportPhase.RUNNING }
                            .map { it.id }
                            .toList()
                        val hadRunningExport = activeJobIds.isNotEmpty()
                        // 先向该草稿下所有运行中的导出任务发出取消信号，再逐个 await 句柄释放
                        activeJobIds.forEach { EditingExportController.cancel(it) }
                        val outcome = cancelExportsAndDeleteDraft(
                            runningJobIds = activeJobIds,
                            cancelAndJoin = { jobId -> EditingExportController.cancelAndJoin(jobId) },
                            deleteDraft = {
                                withContext(Dispatchers.IO) {
                                    EditingStorage.projects(recordingsRoot).delete(entry.id)
                                }
                            },
                        )
                        deletingProject = null
                        when (outcome) {
                            DraftDeleteOutcome.DELETED -> {
                                MediaScreenCache.editingProjectsByRoot.computeIfPresent(projectsRootKey) { _, list ->
                                    list.filterNot { it.id == entry.id }
                                }
                                feedback = FeedbackMessage(
                                    DesktopFeedbackTone.Success,
                                    if (hadRunningExport) es.toastCanceledAndDeleted else es.toastDeleted(entry.project.name),
                                )
                            }
                            DraftDeleteOutcome.CANCEL_TIMEOUT -> {
                                feedback = FeedbackMessage(DesktopFeedbackTone.Error, es.toastCancelTimeout)
                            }
                            DraftDeleteOutcome.DELETE_FAILED -> {
                                feedback = FeedbackMessage(DesktopFeedbackTone.Error, es.toastDeleteFailed)
                            }
                        }
                        refreshToken++
                    } finally {
                        deletingBusy = false
                    }
                }
            },
        )
    }
    }
}

@Composable
private fun EditingProjectsGridBody(
    columns: Int,
    filteredProjects: List<ClipProjectEntry>,
    jobs: List<ExportJob>,
    recordingsRoot: File,
    projectsRootKey: String,
    previewRefreshVersion: Int,
    gridState: LazyGridState,
    isWindowResizing: Boolean,
    onOpenProject: (String) -> Unit,
    onRenameProject: (ClipProjectEntry) -> Unit,
    onDeleteProject: (ClipProjectEntry) -> Unit,
    onNavigateToExports: () -> Unit,
    onNavigateToQueue: () -> Unit,
) {
    val gridCells = remember(columns) { GridCells.Fixed(columns) }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = gridCells,
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .desktopSmoothWheelScroll(gridState),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(end = 10.dp, bottom = 12.dp),
        ) {
            items(filteredProjects, key = { it.id }) { entry ->
                val projectJob = latestExportJobFor(jobs, entry.id)
                val isExporting = projectJob?.phase == ExportPhase.RUNNING
                Box(
                    modifier = Modifier.animateItem(
                        fadeInSpec = null,
                        placementSpec = if (isWindowResizing) null else AppMotion.PlacementSpring,
                        fadeOutSpec = if (isWindowResizing) null else tween(AppMotion.QuickDurationMs),
                    ),
                ) {
                    EditingProjectCard(
                        entry = entry,
                        exporting = isExporting,
                        exportJob = projectJob,
                        recordingsRootOverride = recordingsRoot,
                        projectsRootKey = projectsRootKey,
                        previewRefreshVersion = previewRefreshVersion,
                        onOpen = { onOpenProject(entry.id) },
                        onRename = { onRenameProject(entry) },
                        onDelete = { onDeleteProject(entry) },
                        onNavigateToExports = onNavigateToExports,
                        onNavigateToQueue = onNavigateToQueue,
                    )
                }
            }
        }
        AppVerticalScrollbar(
            gridState = gridState,
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp),
        )
    }
}

private enum class EditingLoadState { Loading, Error, Empty, NoMatch, Ready }

private fun editingLoadState(
    loaded: Boolean,
    error: Throwable?,
    totalCount: Int,
    visibleCount: Int,
    query: String,
): EditingLoadState = when {
    error != null -> EditingLoadState.Error
    !loaded -> EditingLoadState.Loading
    totalCount == 0 -> EditingLoadState.Empty
    visibleCount == 0 && query.isNotBlank() -> EditingLoadState.NoMatch
    else -> EditingLoadState.Ready
}

internal fun suggestNextUntitledName(existing: List<ClipProjectEntry>, baseName: String): String {
    val taken = existing.asSequence().map { it.project.name }.toHashSet()
    if (baseName !in taken) return baseName
    var index = 2
    while ("$baseName $index" in taken) {
        index++
    }
    return "$baseName $index"
}

private fun computeDirectoryBytes(dir: File): Long {
    if (!dir.exists()) return 0L
    return runCatching {
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
}

internal enum class DraftDeleteOutcome {
    DELETED,
    CANCEL_TIMEOUT,
    DELETE_FAILED,
}

/**
 * 串行等待全部导出任务彻底结束并释放文件句柄后再执行草稿删除。
 * 若任一任务取消超时，立即中止删除以防 Windows 文件锁撕裂草稿状态。
 */
internal suspend fun cancelExportsAndDeleteDraft(
    runningJobIds: List<String>,
    cancelAndJoin: suspend (String) -> Boolean,
    deleteDraft: suspend () -> Boolean,
): DraftDeleteOutcome {
    for (jobId in runningJobIds) {
        if (!cancelAndJoin(jobId)) {
            return DraftDeleteOutcome.CANCEL_TIMEOUT
        }
    }
    return if (deleteDraft()) DraftDeleteOutcome.DELETED else DraftDeleteOutcome.DELETE_FAILED
}

/** 同项目优先展示正在运行的导出任务，否则展示最新完成/失败任务。 */
internal fun latestExportJobFor(jobs: List<ExportJob>, projectId: String): ExportJob? {
    val matching = jobs.filter { it.projectId == projectId }
    return matching.firstOrNull { it.phase == ExportPhase.RUNNING } ?: matching.lastOrNull()
}

/**
 * 双列带 16:9 画面预览的剪辑草稿卡：
 * - 复用 `appleCardSurface` 单层精致材质与 Skia 柔光投影，悬停平滑高亮描边与封面微放大
 * - 首帧通过 `ThumbnailCache.peek` 同步出图防闪白，空草稿隐藏冗余的 `0 段 / 0 秒` 角标
 * - 右下角操作收口为紧凑「更多」菜单图标，防止 980px 窄窗与多语言标题截断
 */
@Composable
internal fun EditingProjectCard(
    entry: ClipProjectEntry,
    exporting: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    previewBitmap: ImageBitmap? = null,
    allowDiskPreview: Boolean = true,
    exportJob: ExportJob? = null,
    recordingsRootOverride: File? = null,
    projectsRootKey: String? = null,
    previewRefreshVersion: Int = 0,
    onNavigateToExports: () -> Unit = { onNavRequested?.invoke(NavItem.EXPORT) },
    onNavigateToQueue: () -> Unit = { onNavRequested?.invoke(NavItem.CONVERSION) },
) {
    val es = LocalAppStrings.current.editing
    val isDark = AppleColors.isDark
    val isWindowResizing = LocalIsWindowResizing.current

    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    var cardFocused by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }

    val recordingsRoot = recordingsRootOverride ?: remember(projectsRootKey) { RecordingStorage.root() }
    val resolvedRootKey = projectsRootKey ?: remember(recordingsRoot) {
        MediaScreenCache.rootKeyFor(EditingStorage.projectsRoot(recordingsRoot))
    }
    val tabActive = LocalTabActive.current
    val previewKey = MediaScreenCache.editingPreviewKey(resolvedRootKey, entry)
    val hasEnabledSegment = remember(entry.project.segments) { entry.project.segments.any { !it.disabled } }
    val peekedPath = remember(previewKey, previewRefreshVersion) {
        MediaScreenCache.editingPreviewPathsByKey[previewKey]
    }
    val peekedBitmap = remember(previewKey, previewBitmap, peekedPath) {
        previewBitmap ?: peekedPath?.let(ThumbnailCache::peek)
    }
    // 按项目 ID 保留已加载封面，仅在完全未拿过图时才显示加载态，避免重刷时先闪回空白
    var loadedPreview by remember(entry.id) { mutableStateOf(peekedBitmap) }
    var previewLoading by remember(entry.id) {
        mutableStateOf(peekedBitmap == null && allowDiskPreview && hasEnabledSegment)
    }

    LaunchedEffect(previewKey, previewBitmap, allowDiskPreview, hasEnabledSegment, tabActive, previewRefreshVersion) {
        if (previewBitmap != null) {
            loadedPreview = previewBitmap
            previewLoading = false
            return@LaunchedEffect
        }
        if (!allowDiskPreview || !hasEnabledSegment) {
            loadedPreview = null
            previewLoading = false
            return@LaunchedEffect
        }
        val cachedPath = MediaScreenCache.editingPreviewPathsByKey[previewKey]
        val cachedHit = cachedPath?.let(ThumbnailCache::peek)
        if (cachedHit != null) {
            loadedPreview = cachedHit
            previewLoading = false
        } else if (loadedPreview == null) {
            previewLoading = true
        }
        // 阶段 2 底层预热期间不拉起 ffmpeg 抽帧子进程，等用户真正切入剪辑专区再按需抽帧或做轻量磁盘校验
        if (!tabActive) {
            return@LaunchedEffect
        }
        if (cachedPath != null) {
            val verified = withContext(Dispatchers.IO) { ThumbnailCache.load(File(cachedPath)) }
            if (verified != null) {
                loadedPreview = verified
                previewLoading = false
                return@LaunchedEffect
            }
            MediaScreenCache.editingPreviewPathsByKey.remove(previewKey, cachedPath)
        }
        val resolved = withContext(Dispatchers.IO) {
            val projectDir = EditingStorage.projects(recordingsRoot).dirOf(entry.id)
            resolveProjectPreview(recordingsRoot, projectDir, entry.project)
        }
        resolved.second?.let { path ->
            MediaScreenCache.editingPreviewPathsByKey[previewKey] = path
        }
        loadedPreview = resolved.first
        previewLoading = false
    }

    val isRunningExport = exporting || exportJob?.phase == ExportPhase.RUNNING
    val exportProgress = (exportJob?.progress ?: 0f).coerceIn(0f, 1f)

    Box(modifier = modifier) {
        ContextMenuArea(
            items = {
                buildList {
                    add(ContextMenuItem(es.menuOpenEditor) { onOpen() })
                    add(ContextMenuItem(es.menuRename) { onRename() })
                    if (isRunningExport) {
                        add(ContextMenuItem(es.menuGoToQueue) { onNavigateToQueue() })
                    } else if (exportJob?.phase == ExportPhase.COMPLETED) {
                        add(ContextMenuItem(es.menuGoToExports) { onNavigateToExports() })
                    }
                    add(ContextMenuItem(if (isRunningExport) es.menuCancelExportAndDelete else es.menuDeleteDraft) { onDelete() })
                }
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("editing-project-card:${entry.id}")
                    .desktopPressScale(cardInteraction, targetScale = 0.988f)
                    .luminous3dCard(
                        shape = AppDimens.RadiusCard,
                        accentColor = if (isRunningExport) StatusColors.Live else AppleColors.Accent,
                        selected = cardFocused || menuExpanded,
                        allowMotion = !isWindowResizing,
                        idleBreathEnabled = false,
                    )
                    .onFocusChanged { cardFocused = it.isFocused }
                    .hoverable(cardInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = cardInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onOpen,
                    ),
            ) {
                ProjectCardCover(
                    es = es,
                    entry = entry,
                    bitmap = loadedPreview,
                    previewLoading = previewLoading,
                    cardHovered = cardHovered && !isWindowResizing,
                    isDark = isDark,
                    isRunningExport = isRunningExport,
                    exportJob = exportJob,
                    exportProgress = exportProgress,
                    onNavigateToExports = onNavigateToExports,
                    onNavigateToQueue = onNavigateToQueue,
                )

                // 底部草稿名称、段数/更新时间一体化等宽元信息与紧凑更多菜单（去除生硬横线切割）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 13.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        AppTooltip(entry.project.name) {
                            Text(
                                text = entry.project.name,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        val segCount = entry.project.segments.count { !it.disabled }
                        val metaText = if (segCount > 0) {
                            "${es.segmentCountBadge(segCount)} · ${es.updatedAtLabel(Format.formatShortDate(entry.updatedAtMillis))}"
                        } else {
                            es.updatedAtLabel(Format.formatShortDate(entry.updatedAtMillis))
                        }
                        Text(
                            text = metaText,
                            fontSize = 12.sp,
                            color = AppleColors.LabelTertiary,
                            style = TabularNumberStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    ProjectCardMenu(
                        es = es,
                        projectId = entry.id,
                        expanded = menuExpanded,
                        isRunningExport = isRunningExport,
                        isExportCompleted = exportJob?.phase == ExportPhase.COMPLETED,
                        onExpandedChange = { menuExpanded = it },
                        onOpen = onOpen,
                        onRename = onRename,
                        onDelete = onDelete,
                        onNavigateToExports = onNavigateToExports,
                        onNavigateToQueue = onNavigateToQueue,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProjectCardCover(
    es: EditingStrings,
    entry: ClipProjectEntry,
    bitmap: ImageBitmap?,
    previewLoading: Boolean,
    cardHovered: Boolean,
    isDark: Boolean,
    isRunningExport: Boolean,
    exportJob: ExportJob?,
    exportProgress: Float,
    onNavigateToExports: () -> Unit,
    onNavigateToQueue: () -> Unit,
) {
    val coverSlotBg = if (isDark) AppleColors.SidebarBackground else AppleColors.SurfaceElevated
    val coverScale by animateFloatAsState(
        targetValue = if (cardHovered && bitmap != null) 1.022f else 1f,
        animationSpec = AppMotion.quickTween(200),
        label = "project_cover_scale",
    )
    val hoverCueAlpha by animateFloatAsState(
        targetValue = if (cardHovered) 1f else 0f,
        animationSpec = AppMotion.quickTween(160),
        label = "project_cover_cue_alpha",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clipToBounds()
            .background(coverSlotBg),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = coverScale
                        scaleY = coverScale
                    },
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)),
                        ),
                    ),
            )
            if (hoverCueAlpha > 0.01f) {
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .alpha(hoverCueAlpha)
                        .clip(RoundedCornerShape(999.dp))
                        .background(DarkAppColors.windowBackground.copy(alpha = 0.72f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCut,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = es.hoverOpenEditor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
        } else {
            val emptyCoverWash = if (isDark) Color.White.copy(alpha = 0.025f) else AppleColors.SidebarBackground.copy(alpha = 0.45f)
            Box(modifier = Modifier.fillMaxSize().background(emptyCoverWash))
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(AppleColors.AccentSoft)
                        .border(0.7.dp, AppleColors.Accent.copy(alpha = 0.30f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (previewLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(17.dp),
                            strokeWidth = 2.dp,
                            color = AppleColors.Accent,
                        )
                    } else {
                        Icon(
                            imageVector = if (entry.project.segments.isEmpty()) Icons.Default.ContentCut else Icons.Default.MovieCreation,
                            contentDescription = null,
                            tint = AppleColors.Accent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Text(
                    text = when {
                        entry.project.segments.isEmpty() -> es.previewAwaitMedia
                        previewLoading -> es.previewLoading
                        else -> es.previewUnavailable
                    },
                    fontSize = 12.sp,
                    color = AppleColors.LabelTertiary,
                )
            }
        }

        // 左上角导出实时状态角标
        ProjectStatusBadge(
            es = es,
            isRunningExport = isRunningExport,
            exportJob = exportJob,
            exportProgress = exportProgress,
            onNavigateToExports = onNavigateToExports,
            onNavigateToQueue = onNavigateToQueue,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(9.dp),
        )

        // 非空草稿底部左段数、右时长（空草稿不重复堆 0 段 / 0 秒，保持画布呼吸感）
        if (entry.project.segments.isNotEmpty()) {
            val badgeBg = if (bitmap != null) Color.Black.copy(alpha = 0.58f) else AppleColors.CardBackground.copy(alpha = 0.94f)
            val badgeInk = if (bitmap != null) Color.White else AppleColors.LabelPrimary
            val badgeBorder = if (bitmap == null) {
                Modifier.border(0.6.dp, AppleColors.HairlineBorder, RoundedCornerShape(6.dp))
            } else {
                Modifier
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 9.dp, vertical = if (isRunningExport) 11.dp else 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = es.segmentCountBadge(entry.project.segments.size),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = badgeInk,
                    style = TabularNumberStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeBg)
                        .then(badgeBorder)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
                Spacer(Modifier.width(8.dp))
                VideoDurationBadge(
                    text = Format.formatClock(entry.project.durationMillis),
                    onImage = bitmap != null,
                )
            }
        }

        if (isRunningExport && exportJob != null) {
            LinearProgressIndicator(
                progress = { exportProgress },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp),
                color = AppleColors.Accent,
                trackColor = AppleColors.Accent.copy(alpha = 0.18f),
            )
        }
    }
}

@Composable
private fun ProjectStatusBadge(
    es: EditingStrings,
    isRunningExport: Boolean,
    exportJob: ExportJob?,
    exportProgress: Float,
    onNavigateToExports: () -> Unit,
    onNavigateToQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val onPrimaryInk = MaterialTheme.colorScheme.onPrimary
    when {
        isRunningExport -> {
            val pctText = if (exportJob != null && exportProgress > 0f) {
                es.statusExportingPct((exportProgress * 100).toInt())
            } else {
                es.statusExporting
            }
            AppTooltip(es.statusExportingTooltip, modifier = modifier) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(AppleColors.Accent)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Button, onClick = onNavigateToQueue)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(11.dp),
                        strokeWidth = 1.8.dp,
                        color = onPrimaryInk,
                    )
                    Text(
                        text = pctText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = onPrimaryInk,
                        style = TabularNumberStyle,
                        maxLines = 1,
                    )
                }
            }
        }
        exportJob?.phase == ExportPhase.COMPLETED -> {
            AppTooltip(es.statusExportCompletedTooltip, modifier = modifier) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(DarkAppColors.windowBackground.copy(alpha = 0.85f))
                        .border(0.65.dp, StatusColors.Live.copy(alpha = 0.60f), RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Button, onClick = onNavigateToExports)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = StatusColors.Live,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = es.statusExportCompleted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
        }
        exportJob?.phase == ExportPhase.FAILED -> {
            AppTooltip(es.statusExportFailedTooltip(exportJob.message), modifier = modifier) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(AppleColors.SystemRed.copy(alpha = 0.92f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = es.statusExportFailed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProjectCardMenu(
    es: EditingStrings,
    projectId: String,
    expanded: Boolean,
    isRunningExport: Boolean,
    isExportCompleted: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onNavigateToExports: () -> Unit,
    onNavigateToQueue: () -> Unit,
) {
    val isDark = AppleColors.isDark
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val buttonShape = RoundedCornerShape(8.dp)

    Box {
        AppTooltip(es.actionMoreTooltip) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .testTag("editing-project-more:$projectId")
                    .clip(buttonShape)
                    .background(if (expanded) AppleColors.AccentSoft.copy(alpha = 0.55f) else Color.Transparent)
                    .cursorRevealGlass(
                        shape = buttonShape,
                        fillPeakAlpha = if (isDark) 0.15f else 0.08f,
                        borderPeakAlpha = if (isDark) 0.50f else 0.36f,
                        minRadiusDp = 28.dp,
                        maxRadiusDp = 42.dp,
                    )
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = { onExpandedChange(!expanded) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.MoreHoriz,
                    contentDescription = es.actionMoreTooltip,
                    tint = if (hovered || expanded) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        val menuShape = RoundedCornerShape(12.dp)
        val menuBorder = if (isDark) Color.White.copy(alpha = 0.13f) else AppleColors.HairlineBorderLight
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            shape = menuShape,
            containerColor = AppleColors.PopoverSurface,
            tonalElevation = 0.dp,
            shadowElevation = if (isDark) 16.dp else 10.dp,
            border = BorderStroke(0.8.dp, menuBorder),
            modifier = Modifier.widthIn(min = 168.dp),
        ) {
            DropdownMenuItem(
                text = { Text(es.menuOpenEditor, fontSize = 12.5.sp, color = AppleColors.LabelPrimary) },
                leadingIcon = { Icon(Icons.Default.ContentCut, null, Modifier.size(15.dp), tint = AppleColors.LabelSecondary) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                onClick = {
                    onExpandedChange(false)
                    onOpen()
                },
            )
            DropdownMenuItem(
                text = { Text(es.menuRename, fontSize = 12.5.sp, color = AppleColors.LabelPrimary) },
                leadingIcon = { Icon(Icons.Default.Edit, null, Modifier.size(15.dp), tint = AppleColors.LabelSecondary) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                onClick = {
                    onExpandedChange(false)
                    onRename()
                },
            )
            if (isRunningExport) {
                DropdownMenuItem(
                    text = { Text(es.menuGoToQueue, fontSize = 12.5.sp, color = AppleColors.LabelPrimary) },
                    leadingIcon = { Icon(Icons.Default.Autorenew, null, Modifier.size(15.dp), tint = AppleColors.Accent) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    onClick = {
                        onExpandedChange(false)
                        onNavigateToQueue()
                    },
                )
            } else if (isExportCompleted) {
                DropdownMenuItem(
                    text = { Text(es.menuGoToExports, fontSize = 12.5.sp, color = AppleColors.LabelPrimary) },
                    leadingIcon = { Icon(Icons.Default.CheckCircle, null, Modifier.size(15.dp), tint = AppleColors.Accent) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    onClick = {
                        onExpandedChange(false)
                        onNavigateToExports()
                    },
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                thickness = 0.6.dp,
                color = AppleColors.HairlineBorder.copy(alpha = 0.7f),
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = if (isRunningExport) es.menuCancelExportAndDelete else es.menuDeleteDraft,
                        fontSize = 12.5.sp,
                        color = AppleColors.DangerText,
                    )
                },
                leadingIcon = { Icon(Icons.Default.DeleteOutline, null, Modifier.size(15.dp), tint = AppleColors.DangerText) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                onClick = {
                    onExpandedChange(false)
                    onDelete()
                },
            )
        }
    }
}

private suspend fun resolveProjectPreview(
    recordingsRoot: File,
    projectDir: File,
    project: ClipProject,
): Pair<ImageBitmap?, String?> = withContext(Dispatchers.IO) {
    val first = project.segments.firstOrNull { !it.disabled }
        ?: project.segments.firstOrNull()
        ?: return@withContext null to null
    when (first) {
        is ClipSegment.Still -> {
            val file = RecordingStorage.resolveRelative(projectDir, first.source.ref)?.takeIf { it.isFile }
                ?: return@withContext null to null
            ThumbnailCache.load(file) to file.absolutePath
        }
        is ClipSegment.Video -> {
            val coverCache = CoverFrameCache(File(projectDir, ".cache/covers"))
            val coverFile = when (first.source.kind) {
                ClipSourceKind.SESSION -> {
                    val sessionDir = RecordingStorage.resolveRelative(recordingsRoot, first.source.ref)
                        ?: return@withContext null to null
                    val existingCover = RecordingStorage.coverJpgIn(sessionDir).takeIf { it.isFile && it.length() > 0L }
                    existingCover ?: run {
                        val video = RecordingStorage.bestVideoIn(sessionDir)
                            ?: RecordingStorage.segments(sessionDir).firstOrNull()
                            ?: return@withContext null to null
                        val desiredOffset = (first.inMillis / 1000L).toInt().coerceAtLeast(1)
                        coverCache.frameFor(video = video, offsetSeconds = desiredOffset)
                            ?: coverCache.frameFor(video = video, offsetSeconds = 0)
                    }
                }
                ClipSourceKind.FILE -> {
                    val video = RecordingStorage.resolveRelative(projectDir, first.source.ref)
                        ?.takeIf { it.isFile && it.length() > 0L }
                        ?: return@withContext null to null
                    val desiredOffset = (first.inMillis / 1000L).toInt().coerceAtLeast(1)
                    coverCache.frameFor(video = video, offsetSeconds = desiredOffset)
                        ?: coverCache.frameFor(video = video, offsetSeconds = 0)
                }
            }
            val validFile = coverFile?.takeIf { it.isFile && it.length() > 0L }
            (validFile?.let(ThumbnailCache::load) to validFile?.absolutePath)
        }
    }
}

@Composable
private fun NewProjectDialog(
    es: EditingStrings,
    cancelLabel: String,
    defaultName: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val submit = {
        if (!busy) onCreate(name.trim().ifBlank { defaultName })
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = es.newDialogTitle,
        width = 420.dp,
        showCloseButton = false,
        dismissOnClickOutside = !busy,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = submit,
                enabled = !busy,
            ) { Text(if (busy) es.newDialogCreating else es.newDialogConfirm) }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss, enabled = !busy) { Text(cancelLabel) }
        },
    ) {
        DesktopTextField(
            value = name,
            onValueChange = { name = it.take(ClipProject.MAX_NAME_LENGTH) },
            label = es.newFieldLabel,
            placeholder = defaultName,
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            fieldModifier = Modifier.focusRequester(focusRequester),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RenameProjectDialog(
    es: EditingStrings,
    cancelLabel: String,
    initial: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var fieldValue by remember(initial) {
        mutableStateOf(TextFieldValue(text = initial, selection = TextRange(0, initial.length)))
    }
    val focusRequester = remember { FocusRequester() }
    val trimmed = fieldValue.text.trim()
    val canSave = !busy && trimmed.isNotEmpty() && cleanProjectName(trimmed) != initial
    val submit = {
        if (canSave) onConfirm(trimmed)
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = es.renameDialogTitle,
        width = 420.dp,
        showCloseButton = false,
        dismissOnClickOutside = !busy,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = submit,
                enabled = canSave,
            ) { Text(es.renameDialogConfirm) }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss, enabled = !busy) { Text(cancelLabel) }
        },
    ) {
        DesktopTextField(
            value = fieldValue,
            onValueChange = { next ->
                val clamped = next.text.take(ClipProject.MAX_NAME_LENGTH)
                fieldValue = if (clamped.length == next.text.length) {
                    next
                } else {
                    next.copy(
                        text = clamped,
                        selection = TextRange(
                            next.selection.start.coerceAtMost(clamped.length),
                            next.selection.end.coerceAtMost(clamped.length),
                        ),
                    )
                }
            },
            label = es.renameFieldLabel,
            placeholder = initial,
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            fieldModifier = Modifier.focusRequester(focusRequester),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
