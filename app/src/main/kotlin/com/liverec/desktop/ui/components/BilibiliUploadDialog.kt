package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.BilibiliDualPublishMode
import com.liverec.desktop.data.BilibiliUploadConfig
import com.liverec.desktop.data.BilibiliUploadVersionMode
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.DanmakuBurnOptions
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import com.liverec.desktop.upload.BilibiliUploadController
import com.liverec.desktop.upload.BilibiliUploadMetadata
import com.liverec.desktop.upload.BilibiliUploader
import com.liverec.desktop.upload.SessionUploadInspection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun BilibiliUploadDialog(
    files: List<File>,
    initialMetadata: BilibiliUploadMetadata,
    sessionDir: File? = null,
    precomputedTotalBytes: Long? = null,
    onDismissRequest: () -> Unit,
    onSubmitted: (taskId: String) -> Unit = {},
) {
    val language = LocalAppLanguage.current
    val initialCfg = remember {
        MonitorHost.currentConfigOrNull()?.bilibiliUpload ?: BilibiliUploadConfig()
    }
    val initialDanmakuStyle = remember {
        MonitorHost.currentConfigOrNull()?.danmakuStyle ?: DanmakuStyleConfig()
    }

    var versionMode by remember(sessionDir, initialCfg) { mutableStateOf(initialCfg.versionMode) }
    var dualPublishMode by remember(sessionDir, initialCfg) { mutableStateOf(initialCfg.dualPublishMode) }
    var burnDisplayMode by remember(sessionDir, initialDanmakuStyle) { mutableStateOf(initialDanmakuStyle.displayMode) }
    var forceReburn by remember(sessionDir) { mutableStateOf(false) }

    val inspection by produceState<SessionUploadInspection?>(
        initialValue = null,
        key1 = sessionDir,
        key2 = burnDisplayMode,
    ) {
        value = if (sessionDir == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val styleSnapshot = initialDanmakuStyle.copy(displayMode = burnDisplayMode).sanitized()
                BilibiliUploadController.inspectSessionForUpload(
                    sessionDir = sessionDir,
                    burnOptions = DanmakuBurnOptions(displayMode = burnDisplayMode),
                    styleSnapshot = styleSnapshot,
                )
            }
        }
    }

    val resolvedStats by produceState(
        initialValue = if (precomputedTotalBytes != null) files to precomputedTotalBytes else null,
        key1 = files,
        key2 = precomputedTotalBytes,
    ) {
        if (precomputedTotalBytes != null) {
            value = files to precomputedTotalBytes
        } else {
            value = withContext(Dispatchers.IO) {
                val valid = files.filter { it.isFile && it.length() > 0L }
                valid to valid.sumOf { it.length() }
            }
        }
    }
    val validFiles = resolvedStats?.first ?: files
    val totalBytes = resolvedStats?.second ?: 0L
    val statsReady = if (sessionDir != null) inspection != null else resolvedStats != null
    val hasUploadAuth = remember {
        BilibiliUploader.extractUploadAuth(Credentials.cookieFor(PlatformId.BILIBILI)) != null
    }

    var title by remember(initialMetadata) { mutableStateOf(initialMetadata.title) }
    var copyright by remember(initialMetadata) { mutableIntStateOf(initialMetadata.copyright) }
    var source by remember(initialMetadata) { mutableStateOf(initialMetadata.source) }
    var tid by remember(initialMetadata) { mutableIntStateOf(initialMetadata.tid) }
    var tags by remember(initialMetadata) { mutableStateOf(initialMetadata.tags) }
    var desc by remember(initialMetadata) { mutableStateOf(initialMetadata.desc) }
    var line by remember(initialMetadata) { mutableStateOf(initialMetadata.line) }
    val scrollState = rememberScrollState()

    val selectedPartition = remember(tid) {
        BilibiliUploader.PRESET_PARTITIONS.firstOrNull { it.tid == tid }
            ?: BilibiliUploader.PRESET_PARTITIONS.first()
    }
    val selectedLine = remember(line) {
        BilibiliUploader.LINES.firstOrNull { it.id == line }
            ?: BilibiliUploader.LINES.first()
    }

    val hasClean = inspection?.cleanFiles?.isNotEmpty() == true
    val hasReadyDanmaku = inspection?.danmakuFile != null && !forceReburn
    val canBurnDanmaku = inspection?.hasDanmakuData == true && hasClean
    val willBurnDanmaku = versionMode.needsDanmaku && !hasReadyDanmaku && canBurnDanmaku
    val willHaveDanmaku = hasReadyDanmaku || willBurnDanmaku

    val canSubmitSession = remember(sessionDir, inspection, versionMode, forceReburn, initialCfg.fallbackToCleanOnBurnFailure) {
        if (sessionDir == null) true
        else {
            val ins = inspection ?: return@remember false
            val cleanOk = ins.cleanFiles.isNotEmpty()
            val readyDm = ins.danmakuFile != null && !forceReburn
            val burnable = ins.hasDanmakuData && cleanOk
            when (versionMode) {
                BilibiliUploadVersionMode.CLEAN_ONLY -> cleanOk
                BilibiliUploadVersionMode.DANMAKU_ONLY ->
                    readyDm || burnable || (cleanOk && initialCfg.fallbackToCleanOnBurnFailure)
                BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
                BilibiliUploadVersionMode.DUAL_CLEAN_FIRST -> cleanOk || readyDm
            }
        }
    }

    val subtitleText = if (sessionDir != null) {
        val ins = inspection
        when {
            ins == null -> tr("正在检测场次版本…")
            !hasClean && ins.danmakuFile == null -> tr("当前场次没有可上传的视频文件")
            versionMode == BilibiliUploadVersionMode.DANMAKU_ONLY && hasReadyDanmaku -> {
                val dm = ins.danmakuFile!!
                tr("{0} 个视频文件 · 共 {1}", 1, Format.formatBytes(dm.length()))
            }
            versionMode.isDual && hasReadyDanmaku && hasClean -> {
                val dmBytes = ins.danmakuFile?.length() ?: 0L
                tr("双版已就绪 · 共 {0}", Format.formatBytes(ins.cleanFiles.sumOf { it.length() } + dmBytes))
            }
            willBurnDanmaku -> tr("提交后将自动压制弹幕版并加入投稿队列")
            versionMode == BilibiliUploadVersionMode.DANMAKU_ONLY && !willHaveDanmaku ->
                if (hasClean && initialCfg.fallbackToCleanOnBurnFailure) {
                    tr("{0} 个视频文件 · 共 {1}", ins.cleanFiles.size, Format.formatBytes(ins.cleanFiles.sumOf { it.length() }))
                } else {
                    tr("当前场次暂无可压制弹幕，无法仅发布弹幕版")
                }
            else ->
                tr("{0} 个视频文件 · 共 {1}", ins.cleanFiles.size, Format.formatBytes(ins.cleanFiles.sumOf { it.length() }))
        }
    } else {
        tr("{0} 个视频文件 · 共 {1}", validFiles.size, Format.formatBytes(totalBytes))
    }

    DesktopModalDialog(
        onDismissRequest = onDismissRequest,
        title = tr("投稿到 B 站"),
        subtitle = subtitleText,
        width = 520.dp,
        confirmButton = {
            DesktopPrimaryButton(
                enabled = hasUploadAuth && statsReady && title.isNotBlank() &&
                    (if (sessionDir != null) canSubmitSession else validFiles.isNotEmpty()),
                onClick = {
                    val cleanMeta = initialMetadata.copy(
                        title = title.trim().take(80),
                        copyright = copyright,
                        source = source.trim().take(200),
                        tid = tid,
                        tags = BilibiliUploader.sanitizeTags(tags),
                        desc = desc.trim().take(2000),
                        line = line,
                    )
                    val taskId = if (sessionDir != null) {
                        BilibiliUploadController.enqueueSessionUpload(
                            sessionDir = sessionDir,
                            baseMetadata = cleanMeta,
                            versionMode = versionMode,
                            dualPublishMode = dualPublishMode,
                            burnDisplayMode = burnDisplayMode,
                            forceReburn = forceReburn,
                            fallbackToCleanOnBurnFailure = initialCfg.fallbackToCleanOnBurnFailure,
                        ).firstOrNull().orEmpty()
                    } else {
                        BilibiliUploadController.enqueue(
                            label = cleanMeta.title,
                            files = validFiles,
                            sessionDir = null,
                            metadata = cleanMeta,
                        )
                    }
                    onSubmitted(taskId)
                    onDismissRequest()
                },
            ) {
                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr("加入投稿队列"))
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismissRequest) {
                Text(tr("取消"))
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 500.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .desktopSmoothWheelScroll(scrollState, pass = PointerEventPass.Main)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!hasUploadAuth) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(AppleColors.SystemRed.copy(alpha = 0.12f))
                            .border(0.8.dp, AppleColors.SystemRed.copy(alpha = 0.35f), AppDimens.RadiusControl)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = AppleColors.DangerText,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = tr("未检测到可用的 B 站投稿凭证，请先到「系统设置 → 平台账号」重新扫码登录 B 站"),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = AppleColors.DangerText,
                        )
                    }
                }

                if (sessionDir != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("投稿版本"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                        DesktopDropdown(
                            options = BilibiliUploadVersionMode.entries,
                            selected = versionMode,
                            labelFor = { mode ->
                                when (mode) {
                                    BilibiliUploadVersionMode.CLEAN_ONLY -> I18nCatalog.tr(language, "仅纯净版")
                                    BilibiliUploadVersionMode.DANMAKU_ONLY -> I18nCatalog.tr(language, "仅弹幕版")
                                    BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST -> I18nCatalog.tr(language, "弹幕版 + 纯净版（P1 弹幕）")
                                    BilibiliUploadVersionMode.DUAL_CLEAN_FIRST -> I18nCatalog.tr(language, "纯净版 + 弹幕版（P1 纯净）")
                                }
                            },
                            onSelect = { versionMode = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (versionMode.isDual) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr("双版发布方式"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                            DesktopSegmentedControl(
                                options = BilibiliDualPublishMode.entries,
                                selected = dualPublishMode,
                                labelFor = { mode ->
                                    if (mode == BilibiliDualPublishMode.MULTI_PART) {
                                        I18nCatalog.tr(language, "同稿双 P")
                                    } else {
                                        I18nCatalog.tr(language, "分两稿发布")
                                    }
                                },
                                onSelect = { dualPublishMode = it },
                                fillWidth = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    if (versionMode.needsDanmaku) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr("弹幕压制模式"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                            DesktopSegmentedControl(
                                options = listOf(DanmakuDisplayMode.SCROLLING, DanmakuDisplayMode.CHAT_STREAM),
                                selected = burnDisplayMode,
                                labelFor = { mode ->
                                    if (mode == DanmakuDisplayMode.CHAT_STREAM) {
                                        I18nCatalog.tr(language, "右侧聊天流")
                                    } else {
                                        I18nCatalog.tr(language, "传统滚动")
                                    }
                                },
                                onSelect = { burnDisplayMode = it },
                                fillWidth = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val ins = inspection
                            val statusHint = when {
                                ins == null -> null
                                hasReadyDanmaku -> tr("检测到已有弹幕版，可直接上传")
                                canBurnDanmaku -> tr("提交后将自动压制弹幕版，完成后继续投稿")
                                ins.hasDanmakuData && !hasClean -> tr("缺少纯净版视频文件，无法压制弹幕版")
                                versionMode == BilibiliUploadVersionMode.DANMAKU_ONLY && !initialCfg.fallbackToCleanOnBurnFailure ->
                                    tr("当前场次暂无可压制弹幕，无法仅发布弹幕版")
                                hasClean -> tr("当前场次暂无可压制弹幕，将仅上传纯净版")
                                else -> tr("当前场次没有可上传的视频文件")
                            }
                            if (statusHint != null) {
                                val warnTone = !willHaveDanmaku
                                Text(
                                    text = statusHint,
                                    fontSize = 11.5.sp,
                                    color = if (warnTone) AppleColors.SystemOrange else AppleColors.LabelSecondary,
                                )
                            }
                            if (ins?.danmakuFile != null && ins.hasDanmakuData && hasClean) {
                                Row(
                                    modifier = Modifier
                                        .clip(AppDimens.RadiusControl)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable { forceReburn = !forceReburn }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Checkbox(
                                        checked = forceReburn,
                                        onCheckedChange = { forceReburn = it },
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = tr("按所选模式重新压制弹幕版"),
                                        fontSize = 12.sp,
                                        color = AppleColors.LabelPrimary,
                                    )
                                }
                            }
                        }
                    }
                }

                DesktopTextField(
                    value = title,
                    onValueChange = { title = it.take(80) },
                    label = tr("稿件标题"),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("稿件类型"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                        DesktopSegmentedControl(
                            options = listOf(BilibiliUploadMetadata.COPYRIGHT_REPRINT, BilibiliUploadMetadata.COPYRIGHT_ORIGINAL),
                            selected = copyright,
                            labelFor = { code ->
                                if (code == BilibiliUploadMetadata.COPYRIGHT_ORIGINAL) {
                                    I18nCatalog.tr(language, "自制")
                                } else {
                                    I18nCatalog.tr(language, "转载")
                                }
                            },
                            onSelect = { copyright = it },
                            fillWidth = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("投稿分区"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                        DesktopDropdown(
                            options = BilibiliUploader.PRESET_PARTITIONS,
                            selected = selectedPartition,
                            labelFor = { "${I18nCatalog.tr(language, it.name)} (${it.tid})" },
                            onSelect = { tid = it.tid },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (copyright == BilibiliUploadMetadata.COPYRIGHT_REPRINT) {
                    DesktopTextField(
                        value = source,
                        onValueChange = { source = it.take(200) },
                        label = tr("转载来源"),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                DesktopTextField(
                    value = tags,
                    onValueChange = { tags = it.take(200) },
                    label = tr("标签（逗号分隔，最多 10 个）"),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                DesktopTextField(
                    value = desc,
                    onValueChange = { desc = it.take(2000) },
                    label = tr("稿件简介"),
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("上传线路"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                    DesktopDropdown(
                        options = BilibiliUploader.LINES,
                        selected = selectedLine,
                        labelFor = { I18nCatalog.tr(language, it.label) },
                        onSelect = { line = it.id },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val summaryLine = if (sessionDir != null && inspection != null) {
                    val ins = inspection!!
                    val cleanName = if (ins.cleanFiles.size == 1) {
                        I18nCatalog.tr(language, "纯净版")
                    } else {
                        I18nCatalog.format(language, "纯净版 ({0}段)", ins.cleanFiles.size)
                    }
                    when {
                        !hasClean && ins.danmakuFile == null ->
                            tr("当前场次没有可上传的视频文件")
                        versionMode == BilibiliUploadVersionMode.CLEAN_ONLY ->
                            tr("待上传文件：{0}", ins.cleanFiles.joinToString(", ") { it.name })
                        versionMode == BilibiliUploadVersionMode.DANMAKU_ONLY ->
                            when {
                                hasReadyDanmaku -> tr("待上传文件：{0}", ins.danmakuFile!!.name)
                                willBurnDanmaku -> tr("投稿计划：压制弹幕版后单稿发布")
                                hasClean && initialCfg.fallbackToCleanOnBurnFailure ->
                                    tr("待上传文件：{0}", ins.cleanFiles.joinToString(", ") { it.name })
                                else -> tr("当前场次暂无可压制弹幕，无法仅发布弹幕版")
                            }
                        !willHaveDanmaku && hasClean ->
                            tr("待上传文件：{0}", ins.cleanFiles.joinToString(", ") { it.name })
                        dualPublishMode == BilibiliDualPublishMode.SEPARATE_ARCHIVES ->
                            if (versionMode == BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST) {
                                tr("投稿计划：分两稿发布（先【弹幕版】，后【纯净版】）")
                            } else {
                                tr("投稿计划：分两稿发布（先【纯净版】，后【弹幕版】）")
                            }
                        versionMode == BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST ->
                            tr("投稿计划：同稿双 P（P1 弹幕版 / P2 {0}）", cleanName)
                        else ->
                            tr("投稿计划：同稿双 P（P1 {0} / P2 弹幕版）", cleanName)
                    }
                } else if (validFiles.isNotEmpty()) {
                    tr("待上传文件：{0}", validFiles.joinToString(", ") { it.name })
                } else {
                    null
                }
                if (summaryLine != null) {
                    Text(
                        text = summaryLine,
                        fontSize = 11.5.sp,
                        style = TabularNumberStyle,
                        color = AppleColors.LabelSecondary,
                        maxLines = 2,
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
