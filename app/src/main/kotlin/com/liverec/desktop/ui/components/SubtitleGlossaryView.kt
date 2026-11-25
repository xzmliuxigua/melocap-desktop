package com.liverec.desktop.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.translate.GlossaryTerm
import com.liverec.desktop.translate.SubtitleGlossary
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

@Composable
internal fun SubtitleGlossaryView(
    legacyPrompt: String,
    onBack: () -> Unit,
) {
    val terms by SubtitleGlossary.entriesFlow().collectAsState()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var editingTerm by remember { mutableStateOf<GlossaryTerm?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<Pair<SubtitleBannerTone, String>?>(null) }

    LaunchedEffect(legacyPrompt) {
        val migrated = SubtitleGlossary.migrateLegacyPromptIfEmpty(legacyPrompt)
        if (migrated > 0) {
            banner = SubtitleBannerTone.INFO to "已自动迁移旧版术语提示词共 $migrated 条"
        }
    }

    val filtered = remember(terms, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) terms
        else terms.filter {
            it.source.lowercase().contains(q) ||
                it.target.lowercase().contains(q) ||
                it.note.lowercase().contains(q)
        }
    }
    val activeCount = terms.count { it.enabled }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SubtitleSubPageHeader(
            title = "专业术语库",
            subtitle = "自动注入翻译大模型提示词 · 格式与翻译软件互通",
            onBack = onBack,
            trailing = {
                DesktopSecondaryButton(onClick = { showImportDialog = true }) {
                    Text("导入导出", fontSize = 12.sp)
                }
                Button(
                    onClick = {
                        editingTerm = null
                        showAddDialog = true
                    },
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.Accent, contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Default.Add, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("添加", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            },
        )

        AppSearchField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = "搜索原文、译文或备注…",
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "共 ${terms.size} 条术语 · 已生效 $activeCount 条",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = AppleColors.LabelSecondary,
                style = TabularNumberStyle,
            )
            if (terms.isNotEmpty()) {
                Text(
                    text = "清空全部",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.SystemRed,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { showClearConfirm = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        banner?.let { (tone, msg) ->
            SubtitleNoticeBanner(text = msg, tone = tone)
        }

        SubtitleGroupedCard {
            if (filtered.isEmpty()) {
                Text(
                    text = if (terms.isEmpty()) {
                        "术语库暂无条目。\n点击右上角「+ 添加」单条录入，或「导入导出」直接粘贴 TSV（原文\\t译文）。"
                    } else {
                        "没有找到匹配「$searchQuery」的术语"
                    },
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    color = AppleColors.LabelSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                filtered.forEachIndexed { idx, term ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (term.enabled) 1f else 0.55f)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "${term.source}  ->  ${term.target}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelPrimary,
                            )
                            if (term.note.isNotBlank()) {
                                Text(
                                    text = term.note,
                                    fontSize = 11.5.sp,
                                    color = AppleColors.LabelSecondary,
                                )
                            }
                        }
                        DesktopSwitch(
                            checked = term.enabled,
                            onCheckedChange = { enabled ->
                                SubtitleGlossary.toggle(term.id, enabled)
                            },
                        )
                        AppTooltip("编辑术语") {
                            IconButton(
                                onClick = { editingTerm = term },
                                modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "编辑",
                                    tint = AppleColors.LabelSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        AppTooltip("删除术语") {
                            IconButton(
                                onClick = {
                                    SubtitleGlossary.delete(term.id)
                                    banner = SubtitleBannerTone.INFO to "已删除术语「${term.source}」"
                                },
                                modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "删除",
                                    tint = AppleColors.SystemRed,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                    if (idx < filtered.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = AppleColors.HairlineBorder,
                            thickness = 0.8.dp,
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog || editingTerm != null) {
        TermEditDialog(
            initial = editingTerm,
            onDismiss = {
                showAddDialog = false
                editingTerm = null
            },
            onSave = { src, tgt, note ->
                val cur = editingTerm
                if (cur == null) {
                    SubtitleGlossary.add(src, tgt, note)
                    banner = SubtitleBannerTone.SUCCESS to "已添加术语：$src -> $tgt"
                } else {
                    SubtitleGlossary.update(cur.copy(source = src, target = tgt, note = note))
                    banner = SubtitleBannerTone.SUCCESS to "已更新术语：$src -> $tgt"
                }
                showAddDialog = false
                editingTerm = null
            },
        )
    }

    if (showImportDialog) {
        ImportExportGlossaryDialog(
            currentTsv = SubtitleGlossary.exportTsv(),
            onCopyAll = { tsv ->
                copyToClipboard(tsv)
                banner = SubtitleBannerTone.INFO to "已复制全部术语表 TSV 到剪贴板"
            },
            onImportText = { raw, replaceAll ->
                val count = SubtitleGlossary.importText(raw, replaceAll = replaceAll)
                showImportDialog = false
                banner = if (count > 0) {
                    SubtitleBannerTone.SUCCESS to "已${if (replaceAll) "覆盖" else "合并"}导入 $count 条术语"
                } else {
                    SubtitleBannerTone.WARNING to "未识别到有效术语行（格式：原文\\t译文 或 原文 -> 译文）"
                }
            },
            onDismiss = { showImportDialog = false },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = AppleColors.CardBackground,
            title = {
                Text("确认清空术语库？", fontWeight = FontWeight.Bold, color = AppleColors.LabelPrimary)
            },
            text = {
                Text(
                    "将删除当前共 ${terms.size} 条专业术语配置，此操作不可撤销。",
                    color = AppleColors.LabelSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        SubtitleGlossary.clearAll()
                        showClearConfirm = false
                        banner = SubtitleBannerTone.INFO to "已清空全部专业术语"
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed, contentColor = Color.White),
                    shape = AppDimens.RadiusControl,
                ) {
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("取消", color = AppleColors.LabelSecondary)
                }
            },
        )
    }
}

@Composable
private fun TermEditDialog(
    initial: GlossaryTerm?,
    onDismiss: () -> Unit,
    onSave: (source: String, target: String, note: String) -> Unit,
) {
    var source by remember { mutableStateOf(initial?.source.orEmpty()) }
    var target by remember { mutableStateOf(initial?.target.orEmpty()) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppleColors.CardBackground,
        title = {
            Text(
                text = if (initial == null) "添加专业术语" else "编辑术语",
                fontWeight = FontWeight.Bold,
                color = AppleColors.LabelPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = source,
                    onValueChange = { source = it },
                    label = { Text("原文（精确匹配）") },
                    placeholder = { Text("例如：下饭操作 / gg") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it },
                    label = { Text("目标译文") },
                    placeholder = { Text("例如：Clumsy play") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可选）") },
                    placeholder = { Text("直播间黑话 / 角色昵称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(source.trim(), target.trim(), note.trim()) },
                enabled = source.isNotBlank() && target.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = AppleColors.Accent, contentColor = Color.White),
                shape = AppDimens.RadiusControl,
            ) {
                Text("保存术语")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = AppleColors.LabelSecondary) }
        },
    )
}

@Composable
private fun ImportExportGlossaryDialog(
    currentTsv: String,
    onCopyAll: (String) -> Unit,
    onImportText: (raw: String, replaceAll: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(currentTsv) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppleColors.CardBackground,
        title = { Text("批量导入 / 导出术语", fontWeight = FontWeight.Bold, color = AppleColors.LabelPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "支持 Tab / -> / => / = / 逗号分隔，每行一条；可直接粘贴批量导入。",
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelSecondary,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 6,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = AppleColors.LabelPrimary,
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AppleColors.Accent,
                        unfocusedBorderColor = AppleColors.HairlineBorder,
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopSecondaryButton(onClick = { onCopyAll(text) }) {
                        Text("复制全部 TSV", fontSize = 11.5.sp)
                    }
                    DesktopSecondaryButton(onClick = { onImportText(text, false) }) {
                        Text("合并导入", fontSize = 11.5.sp)
                    }
                    Button(
                        onClick = { onImportText(text, true) },
                        colors = ButtonDefaults.buttonColors(containerColor = AppleColors.Accent, contentColor = Color.White),
                        shape = AppDimens.RadiusControl,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text("覆盖导入", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = AppleColors.LabelSecondary) }
        },
    )
}
