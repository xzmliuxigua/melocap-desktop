package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.platform.PlatformId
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
    val statsReady = resolvedStats != null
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

    DesktopModalDialog(
        onDismissRequest = onDismissRequest,
        title = tr("投稿到 B 站"),
        subtitle = tr("{0} 个视频文件 · 共 {1}", validFiles.size, Format.formatBytes(totalBytes)),
        width = 520.dp,
        confirmButton = {
            DesktopPrimaryButton(
                enabled = hasUploadAuth && statsReady && validFiles.isNotEmpty() && title.isNotBlank(),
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
                    val taskId = BilibiliUploadController.enqueue(
                        label = cleanMeta.title,
                        files = validFiles,
                        sessionDir = sessionDir,
                        metadata = cleanMeta,
                    )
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
                .heightIn(max = 460.dp),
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

                if (validFiles.isNotEmpty()) {
                    Text(
                        text = tr("待上传文件：{0}", validFiles.joinToString(", ") { it.name }),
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
