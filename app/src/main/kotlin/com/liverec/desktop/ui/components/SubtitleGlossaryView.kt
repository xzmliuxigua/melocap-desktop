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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

@Composable
internal fun SubtitleGlossaryView(
    legacyPrompt: String,
    onBack: () -> Unit,
) {
    val terms by SubtitleGlossary.entriesFlow().collectAsState()
    val language = LocalAppLanguage.current

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var editingTerm by remember { mutableStateOf<GlossaryTerm?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<Pair<SubtitleBannerTone, String>?>(null) }

    LaunchedEffect(legacyPrompt) {
        val migrated = SubtitleGlossary.migrateLegacyPromptIfEmpty(legacyPrompt)
        if (migrated > 0) {
            banner = SubtitleBannerTone.INFO to I18nCatalog.format(language, "已自动迁移旧版术语提示词共 {0} 条", migrated)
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
            title = tr("专业术语库"),
            subtitle = tr("自动注入翻译大模型提示词 · 格式与翻译软件互通"),
            onBack = onBack,
            trailing = {
                DesktopSecondaryButton(onClick = { showImportDialog = true }) {
                    Text(tr("导入导出"), fontSize = 12.sp)
                }
                DesktopPrimaryButton(
                    onClick = {
                        editingTerm = null
                        showAddDialog = true
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Icon(Icons.Default.Add, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr("添加"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            },
        )

        AppSearchField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = tr("搜索原文、译文或备注…"),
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
                text = tr("共 {0} 条术语 · 已生效 {1} 条", terms.size, activeCount),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = AppleColors.LabelSecondary,
                style = TabularNumberStyle,
            )
            if (terms.isNotEmpty()) {
                Text(
                    text = tr("清空全部"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.DangerText,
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
                        tr("术语库暂无条目。\n点击右上角「+ 添加」单条录入，或「导入导出」直接粘贴 TSV（原文\\t译文）。")
                    } else {
                        tr("没有找到匹配「{0}」的术语", searchQuery)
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
                            .alpha(if (term.enabled) 1f else 0.72f)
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
                        AppTooltip(tr("编辑术语")) {
                            IconButton(
                                onClick = { editingTerm = term },
                                modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = tr("编辑"),
                                    tint = AppleColors.LabelSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        AppTooltip(tr("删除术语")) {
                            IconButton(
                                onClick = {
                                    SubtitleGlossary.delete(term.id)
                                    banner = SubtitleBannerTone.INFO to I18nCatalog.format(language, "已删除术语「{0}」", term.source)
                                },
                                modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = tr("删除"),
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
                    banner = SubtitleBannerTone.SUCCESS to I18nCatalog.format(language, "已添加术语：{0} -> {1}", src, tgt)
                } else {
                    SubtitleGlossary.update(cur.copy(source = src, target = tgt, note = note))
                    banner = SubtitleBannerTone.SUCCESS to I18nCatalog.format(language, "已更新术语：{0} -> {1}", src, tgt)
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
                banner = SubtitleBannerTone.INFO to I18nCatalog.tr(language, "已复制全部术语表 TSV 到剪贴板")
            },
            onImportText = { raw, replaceAll ->
                val count = SubtitleGlossary.importText(raw, replaceAll = replaceAll)
                showImportDialog = false
                banner = if (count > 0) {
                    SubtitleBannerTone.SUCCESS to I18nCatalog.format(
                        language,
                        if (replaceAll) "已覆盖导入 {0} 条术语" else "已合并导入 {0} 条术语",
                        count,
                    )
                } else {
                    SubtitleBannerTone.WARNING to I18nCatalog.tr(language, "未识别到有效术语行（格式：原文\\t译文 或 原文 -> 译文）")
                }
            },
            onDismiss = { showImportDialog = false },
        )
    }

    if (showClearConfirm) {
        DesktopConfirmDialog(
            onDismissRequest = { showClearConfirm = false },
            title = tr("确认清空术语库？"),
            message = tr("将删除当前共 {0} 条专业术语配置，此操作不可撤销。", terms.size),
            confirmText = tr("确认清空"),
            danger = true,
            onConfirm = {
                SubtitleGlossary.clearAll()
                showClearConfirm = false
                banner = SubtitleBannerTone.INFO to I18nCatalog.tr(language, "已清空全部专业术语")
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

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = if (initial == null) tr("添加专业术语") else tr("编辑术语"),
        width = 440.dp,
        showCloseButton = false,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = { onSave(source.trim(), target.trim(), note.trim()) },
                enabled = source.isNotBlank() && target.isNotBlank(),
            ) {
                Text(tr("保存术语"))
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss) { Text(tr("取消")) }
        },
    ) {
        DesktopTextField(
            value = source,
            onValueChange = { source = it },
            label = tr("原文（精确匹配）"),
            placeholder = tr("例如：下饭操作 / gg"),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        DesktopTextField(
            value = target,
            onValueChange = { target = it },
            label = tr("目标译文"),
            placeholder = tr("例如：Clumsy play"),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        DesktopTextField(
            value = note,
            onValueChange = { note = it },
            label = tr("备注（可选）"),
            placeholder = tr("直播间黑话 / 角色昵称"),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ImportExportGlossaryDialog(
    currentTsv: String,
    onCopyAll: (String) -> Unit,
    onImportText: (raw: String, replaceAll: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(currentTsv) }

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("批量导入 / 导出术语"),
        subtitle = tr("支持 Tab / -> / => / = / 逗号分隔，每行一条；可直接粘贴批量导入。"),
        width = 520.dp,
        showCloseButton = false,
        confirmButton = {
            DesktopSecondaryButton(onClick = onDismiss) { Text(tr("关闭")) }
        },
    ) {
        DesktopTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = false,
            minLines = 6,
            maxLines = 10,
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = AppleColors.LabelPrimary,
            ),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopSecondaryButton(onClick = { onCopyAll(text) }) {
                Text(tr("复制全部 TSV"), fontSize = 11.5.sp)
            }
            DesktopSecondaryButton(onClick = { onImportText(text, false) }) {
                Text(tr("合并导入"), fontSize = 11.5.sp)
            }
            DesktopPrimaryButton(
                onClick = { onImportText(text, true) },
            ) {
                Text(tr("覆盖导入"), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
