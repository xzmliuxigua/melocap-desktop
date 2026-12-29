package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.SubtitleModelConfig
import com.liverec.desktop.translate.BuiltInSubtitleRuntime
import com.liverec.desktop.translate.CloudAsrClient
import com.liverec.desktop.translate.EngineCatalog
import com.liverec.desktop.translate.LocalAsrArch
import com.liverec.desktop.translate.LocalAsrArchiveImporter
import com.liverec.desktop.translate.LocalAsrModelCatalog
import com.liverec.desktop.translate.LocalAsrProbeResult
import com.liverec.desktop.translate.ModelImportResult
import com.liverec.desktop.translate.SubtitleKeys
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.roundToInt

internal const val VAD_MIN_SILENCE_MIN_SEC = 0.10f
internal const val VAD_MIN_SILENCE_MAX_SEC = 1.50f
internal const val VAD_MAX_SPEECH_MIN_SEC = 1
internal const val VAD_MAX_SPEECH_MAX_SEC = 15

private fun normalizeVadNumericText(raw: String): String = buildString(raw.length) {
    for (ch in raw) {
        append(
            when (ch) {
                in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
                '．', '。' -> '.'
                '－' -> '-'
                else -> ch
            },
        )
    }
}

internal fun parseVadMinSilenceSec(raw: String): Float? {
    val parsed = normalizeVadNumericText(raw).trim().toFloatOrNull() ?: return null
    if (!parsed.isFinite()) return null
    val rounded = (parsed * 100f).roundToInt() / 100f
    return rounded.coerceIn(VAD_MIN_SILENCE_MIN_SEC, VAD_MIN_SILENCE_MAX_SEC)
}

internal fun parseVadMaxSpeechSec(raw: String): Int? {
    val parsed = normalizeVadNumericText(raw).trim().toIntOrNull() ?: return null
    return parsed.coerceIn(VAD_MAX_SPEECH_MIN_SEC, VAD_MAX_SPEECH_MAX_SEC)
}

private fun sanitizeVadNumericInput(raw: String, allowDecimal: Boolean): String {
    val normalized = normalizeVadNumericText(raw)
    val sb = StringBuilder(normalized.length)
    var hasDot = false
    for (ch in normalized) {
        when {
            ch in '0'..'9' -> sb.append(ch)
            allowDecimal && ch == '.' && !hasDot -> {
                if (sb.isEmpty()) sb.append('0')
                sb.append('.')
                hasDot = true
            }
        }
    }
    return sb.toString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleAsrPicker(
    modelConfig: SubtitleModelConfig,
    onSelectLocalAsr: (modelId: String) -> Unit,
    onSaveCloudAsr: (
        engine: AsrEngine,
        model: String,
        endpoint: String,
        apiKey: String,
        workspaceId: String,
        appId: String,
    ) -> Unit,
    onUpdateVad: (minSilenceSec: Float, maxSpeechSec: Int) -> Unit,
    onBack: () -> Unit,
    onRuntimeOrModelChanged: () -> Unit = {},
    initialTab: Int? = null,
) {
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    val cloudSpecs = EngineCatalog.CLOUD_ASR_ENGINES
    val rootDir = remember { BuiltInSubtitleRuntime.root() }
    val keyRevision by SubtitleKeys.revision.collectAsState()

    var localPresets by remember { mutableStateOf(LocalAsrModelCatalog.getAllPresets(rootDir)) }
    var probeMap by remember { mutableStateOf<Map<String, LocalAsrProbeResult>>(emptyMap()) }
    var storageUsage by remember { mutableStateOf<com.liverec.desktop.translate.SubtitleStorageUsage?>(null) }
    val runtimes = storageUsage?.availableRuntimes.orEmpty()
    var catalogLoaded by remember { mutableStateOf(false) }
    var asrTab by rememberSaveable(initialTab) {
        mutableIntStateOf(initialTab ?: if (modelConfig.asrEngine == AsrEngine.SENSEVOICE_LOCAL) 0 else 1)
    }

    var selectedLocalId by rememberSaveable {
        mutableStateOf(modelConfig.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID })
    }
    var selectedApiEngineName by rememberSaveable {
        mutableStateOf(
            if (modelConfig.asrEngine != AsrEngine.SENSEVOICE_LOCAL) modelConfig.asrEngine.name
            else AsrEngine.SILICONFLOW_ASR.name,
        )
    }

    var localBanner by remember { mutableStateOf<Pair<SubtitleBannerTone, String>?>(null) }
    var isImporting by remember { mutableStateOf(false) }
    var catalogSeq by remember { mutableIntStateOf(0) }

    var apiBanner by remember(selectedApiEngineName) { mutableStateOf<Pair<SubtitleBannerTone, String>?>(null) }
    var isTestingApi by remember { mutableStateOf(false) }
    var apiGuideExpanded by remember(selectedApiEngineName) { mutableStateOf(false) }

    suspend fun reloadLocalCatalog(notifyParent: Boolean = false) {
        val seq = ++catalogSeq
        val (all, probes, storage) = withContext(Dispatchers.IO) {
            val loaded = LocalAsrModelCatalog.getAllPresets(rootDir)
            val probeRes = loaded.associate { preset -> preset.id to LocalAsrModelCatalog.probe(rootDir, preset.id) }
            val st = BuiltInSubtitleRuntime.inspectStorage(rootDir)
            Triple(loaded, probeRes, st)
        }
        if (seq != catalogSeq) return
        localPresets = all
        probeMap = probes
        storageUsage = storage
        catalogLoaded = true
        if (notifyParent) onRuntimeOrModelChanged()
    }

    fun refreshLocalCatalog(notifyParent: Boolean = false) {
        scope.launch { reloadLocalCatalog(notifyParent = notifyParent) }
    }

    fun launchImportRuntimePicker() {
        val chooser = JFileChooser().apply {
            dialogTitle = I18nCatalog.tr(language, "选择离线识别引擎 (.exe / .zip / .tar.gz / 引擎目录)")
            fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
            fileFilter = FileNameExtensionFilter(
                I18nCatalog.tr(language, "离线引擎 (*.exe, *.zip, *.tar.gz, *.tar.bz2) 或引擎目录"),
                "exe", "zip", "gz", "tgz", "tar", "bz2",
            )
        }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            val chosen = chooser.selectedFile ?: return
            scope.launch {
                isImporting = true
                try {
                    val dst = withContext(Dispatchers.IO) {
                        BuiltInSubtitleRuntime.importRuntime(chosen, rootDir)
                    }
                    reloadLocalCatalog(notifyParent = true)
                    localBanner = SubtitleBannerTone.SUCCESS to I18nCatalog.format(language, "已导入离线引擎：{0}", dst.name)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    localBanner = SubtitleBannerTone.ERROR to I18nCatalog.format(language, "导入引擎失败：{0}", e.message.orEmpty())
                } finally {
                    isImporting = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshLocalCatalog()
    }

    var vadMinSilence by remember(modelConfig.vadMinSilenceSec) {
        mutableFloatStateOf(
            modelConfig.vadMinSilenceSec
                .takeIf { it.isFinite() }
                ?.coerceIn(VAD_MIN_SILENCE_MIN_SEC, VAD_MIN_SILENCE_MAX_SEC)
                ?: 0.35f,
        )
    }
    var vadMaxSpeech by remember(modelConfig.vadMaxSpeechSec) {
        mutableIntStateOf(
            modelConfig.vadMaxSpeechSec.coerceIn(VAD_MAX_SPEECH_MIN_SEC, VAD_MAX_SPEECH_MAX_SEC),
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SubtitleSubPageHeader(
            title = tr("语音识别 (ASR) 配置"),
            subtitle = tr("安装包不预装模型 · 支持 6 种本地架构按需导入与云端 API"),
            onBack = onBack,
            trailing = {
                SubtitlePillBadge(
                    text = if (modelConfig.asrEngine == AsrEngine.SENSEVOICE_LOCAL) tr("本地离线") else tr("云端 API"),
                    tint = AppleColors.SystemGreen,
                )
            },
        )

        DesktopSegmentedControl(
            options = listOf(0, 1),
            selected = asrTab,
            labelFor = { tab ->
                if (tab == 0) {
                    I18nCatalog.format(language, "本地开源模型 ({0})", localPresets.size)
                } else {
                    I18nCatalog.format(language, "云端 API ({0})", cloudSpecs.size)
                }
            },
            onSelect = { asrTab = it },
            fillWidth = true,
        )

        if (asrTab == 0) {
            val sherpaRt = runtimes.firstOrNull { BuiltInSubtitleRuntime.isSherpaRuntime(it) }
            val whisperRt = runtimes.firstOrNull { BuiltInSubtitleRuntime.isWhisperRuntime(it) }
            val activeRuntime = sherpaRt ?: whisperRt
            val runtimeIsBundled = storageUsage?.isBundledRuntime(activeRuntime) == true

            // 步骤 1：离线运行引擎（一次导入，全模型共享）
            SubtitleSectionLabel(tr("步骤 1 · 离线运行引擎（电脑版需具备一次，安装包内置时自动就绪）"))
            SubtitleDetailCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = tr("离线推理引擎"),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.LabelPrimary,
                            )
                            val rtStatusText = when {
                                !catalogLoaded -> tr("检测中…")
                                sherpaRt != null && runtimeIsBundled -> tr("随包内置已就绪")
                                sherpaRt != null -> tr("已就绪 · {0}", sherpaRt.name)
                                whisperRt != null -> tr("仅 Whisper 引擎")
                                else -> tr("未导入引擎")
                            }
                            val rtStatusTint = when {
                                !catalogLoaded -> AppleColors.LabelSecondary
                                sherpaRt != null -> AppleColors.SystemGreen
                                else -> StatusColors.Queued
                            }
                            SubtitlePillBadge(text = rtStatusText, tint = rtStatusTint)
                        }
                        Text(
                            text = when {
                                !catalogLoaded -> tr("正在扫描随包与本地离线运行引擎…")
                                sherpaRt != null -> tr("sherpa-onnx 运行时已就绪，下方导入任意 01～08 双端通用模型包即可离线生成字幕。")
                                else -> tr("网盘 01～08 仅含模型权重（与手机版通用）；电脑版需先导入 1 次 Windows 引擎包（支持直接选 .exe / 引擎目录 / .zip）。")
                            },
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (sherpaRt == null) {
                        DesktopPrimaryButton(
                            enabled = !isImporting,
                            onClick = { launchImportRuntimePicker() },
                        ) {
                            Text(tr("导入离线引擎 (.exe / .zip)"), fontSize = 12.sp)
                        }
                    } else {
                        DesktopSecondaryButton(
                            enabled = !isImporting,
                            onClick = { launchImportRuntimePicker() },
                        ) {
                            Text(tr("更新/导入离线引擎"), fontSize = 12.sp)
                        }
                    }
                    DesktopSecondaryButton(
                        onClick = { DesktopUtils.openUrl(LocalAsrModelCatalog.BACKUP_QUARK_URL) },
                    ) {
                        Text(tr("夸克网盘"), fontSize = 12.sp)
                    }
                    DesktopSecondaryButton(
                        onClick = { DesktopUtils.openUrl(LocalAsrModelCatalog.RUNTIME_RELEASE_URL) },
                    ) {
                        Text(tr("GitHub 引擎发布页"), fontSize = 12.sp)
                    }
                    DesktopGhostButton(
                        onClick = { DesktopUtils.openDirectory(BuiltInSubtitleRuntime.runtimeDir(rootDir), createIfMissing = true) },
                    ) {
                        Text(tr("打开引擎目录"), fontSize = 12.sp)
                    }
                }
            }

            SubtitleSectionLabel(tr("步骤 2 · 选择并导入离线模型（01～08 权重与手机版完全通用）"))

            SubtitleTwoColumnGrid(items = localPresets) { preset, tileMod ->
                val presetProbe = probeMap[preset.id]
                val ready = presetProbe?.isReady == true
                val probeFiles = presetProbe?.files.orEmpty()
                val hasCompatRt = catalogLoaded && BuiltInSubtitleRuntime.selectCompatibleRuntime(
                    runtimes = runtimes,
                    architecture = preset.architecture,
                    probedFiles = probeFiles,
                ) != null
                val neededRt = BuiltInSubtitleRuntime.requiredRuntimeHint(preset.architecture, probeFiles)
                val inUse = modelConfig.asrEngine == AsrEngine.SENSEVOICE_LOCAL &&
                    modelConfig.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID } == preset.id
                SubtitleEngineTile(
                    title = tr(preset.shortName),
                    miniSub = preset.supportedLangs.joinToString("/") { I18nCatalog.tr(language, it) },
                    badge = if (preset.sizeMb > 0) tr("约 {0}MB", preset.sizeMb) else tr(preset.badge),
                    brandColor = Color(preset.brandColorLong),
                    avatarLetter = preset.badgeText,
                    selected = selectedLocalId == preset.id,
                    inUse = inUse,
                    onClick = {
                        selectedLocalId = preset.id
                        localBanner = null
                    },
                    modifier = tileMod,
                    statusPill = {
                        val statusText = when {
                            !catalogLoaded -> tr("检测中…")
                            !ready -> tr("未导入")
                            hasCompatRt -> tr("已就绪")
                            runtimes.isEmpty() -> tr("缺引擎(.exe)")
                            else -> tr("缺 {0}", neededRt.removeSuffix(".exe"))
                        }
                        val statusTint = when {
                            !catalogLoaded || !ready -> AppleColors.LabelSecondary
                            hasCompatRt -> AppleColors.SystemGreen
                            else -> StatusColors.Queued
                        }
                        SubtitlePillBadge(
                            text = statusText,
                            tint = statusTint,
                        )
                    },
                )
            }

            val selectedPreset = localPresets.firstOrNull { it.id == selectedLocalId } ?: localPresets.first()
            val selectedProbe = probeMap[selectedPreset.id]
            val isReady = selectedProbe?.isReady == true
            val selectedProbeFiles = selectedProbe?.files.orEmpty()
            val requiredRuntime = BuiltInSubtitleRuntime.requiredRuntimeHint(selectedPreset.architecture, selectedProbeFiles)
            val hasCompatibleRuntime = catalogLoaded && BuiltInSubtitleRuntime.selectCompatibleRuntime(
                runtimes = runtimes,
                architecture = selectedPreset.architecture,
                probedFiles = selectedProbeFiles,
            ) != null
            val isActive = modelConfig.asrEngine == AsrEngine.SENSEVOICE_LOCAL &&
                modelConfig.asrLocalModelId.ifBlank { LocalAsrModelCatalog.DEFAULT_MODEL_ID } == selectedPreset.id

            SubtitleDetailCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SubtitleBrandAvatar(
                        text = selectedPreset.badgeText,
                        brandColor = Color(selectedPreset.brandColorLong),
                        size = 40.dp,
                        cornerRadius = 11.dp,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = tr(selectedPreset.shortName),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.LabelPrimary,
                            )
                            val detailStatusText = when {
                                !catalogLoaded -> tr("检测中…")
                                !isReady -> tr("待导入权重")
                                hasCompatibleRuntime -> tr("模型已就绪")
                                else -> tr("权重已导入 · 缺 {0}", requiredRuntime)
                            }
                            val detailStatusTint = when {
                                !catalogLoaded -> AppleColors.LabelSecondary
                                isReady && hasCompatibleRuntime -> AppleColors.SystemGreen
                                else -> StatusColors.Queued
                            }
                            SubtitlePillBadge(
                                text = detailStatusText,
                                tint = detailStatusTint,
                            )
                        }
                        val langsText = selectedPreset.supportedLangs.joinToString("/") { I18nCatalog.tr(language, it) }
                        Text(
                            text = if (selectedPreset.sizeMb > 0) {
                                tr("语种：{0} · 架构：{1} · 约 {2}MB", langsText, selectedPreset.architecture.name, selectedPreset.sizeMb)
                            } else {
                                tr("语种：{0} · 架构：{1}", langsText, selectedPreset.architecture.name)
                            },
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                            style = TabularNumberStyle,
                        )
                    }
                }

                Text(
                    text = tr(selectedPreset.description),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = AppleColors.LabelSecondary,
                )
                Text(
                    text = tr(selectedPreset.hint),
                    fontSize = 11.5.sp,
                    color = AppleColors.Accent,
                )

                HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.7f), thickness = 0.7.dp)

                SubtitleFieldHeader(label = tr("下载模型包（01～08 与手机版共用同一网盘）"))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DesktopSecondaryButton(
                        onClick = { DesktopUtils.openUrl(LocalAsrModelCatalog.BACKUP_QUARK_URL) },
                    ) {
                        Text(tr("夸克全量包"), fontSize = 12.sp)
                    }
                    DesktopSecondaryButton(
                        onClick = {
                            copyToClipboard(LocalAsrModelCatalog.BACKUP_BAIDU_PWD)
                            DesktopUtils.openUrl(LocalAsrModelCatalog.BACKUP_BAIDU_URL)
                            localBanner = SubtitleBannerTone.INFO to I18nCatalog.format(language, "已复制提取码 {0} 并打开网盘", LocalAsrModelCatalog.BACKUP_BAIDU_PWD)
                        },
                    ) {
                        Text(tr("百度盘(码:{0})", LocalAsrModelCatalog.BACKUP_BAIDU_PWD), fontSize = 12.sp)
                    }
                    if (selectedPreset.domesticDownloadUrl.isNotBlank()) {
                        DesktopGhostButton(
                            onClick = { DesktopUtils.openUrl(selectedPreset.domesticDownloadUrl) },
                        ) {
                            Text(tr("魔搭下载"), fontSize = 12.sp)
                        }
                    }
                    if (selectedPreset.mirrorUrl.isNotBlank()) {
                        DesktopGhostButton(
                            onClick = { DesktopUtils.openUrl(selectedPreset.mirrorUrl) },
                        ) {
                            Text(tr("HF 镜像"), fontSize = 12.sp)
                        }
                    }
                }

                SubtitleFieldHeader(label = tr("导入已下载的模型文件（自动识别 01～08 对应架构）"))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DesktopSecondaryButton(
                        enabled = !isImporting,
                        onClick = {
                            val chooser = JFileChooser().apply {
                                dialogTitle = I18nCatalog.tr(language, "选择离线模型压缩包 (.zip / .tar.gz / .tar.bz2)")
                                fileSelectionMode = JFileChooser.FILES_ONLY
                                fileFilter = FileNameExtensionFilter(
                                    I18nCatalog.tr(language, "模型压缩包 (*.zip, *.tar.gz, *.tgz, *.tar, *.tar.bz2)"),
                                    "zip", "gz", "tgz", "tar", "bz2",
                                )
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val chosen = chooser.selectedFile ?: return@DesktopSecondaryButton
                                scope.launch {
                                    isImporting = true
                                    try {
                                        localBanner = SubtitleBannerTone.INFO to I18nCatalog.tr(language, "正在解析压缩包权重文件…")
                                        val result = LocalAsrArchiveImporter.importFromArchive(
                                            archiveFile = chosen,
                                            rootDir = rootDir,
                                            targetModelId = selectedLocalId,
                                            onProgress = { msg -> localBanner = SubtitleBannerTone.INFO to I18nCatalog.tr(language, msg) },
                                        )
                                        when (result) {
                                            is ModelImportResult.Success -> {
                                                val (freshRts, freshPreset, freshProbe) = withContext(Dispatchers.IO) {
                                                    Triple(
                                                        BuiltInSubtitleRuntime.inspectStorage(rootDir).availableRuntimes,
                                                        LocalAsrModelCatalog.getPresetById(rootDir, result.modelId),
                                                        LocalAsrModelCatalog.probe(rootDir, result.modelId),
                                                    )
                                                }
                                                reloadLocalCatalog(notifyParent = true)
                                                selectedLocalId = result.modelId
                                                val hasRt = freshProbe.isReady && BuiltInSubtitleRuntime.selectCompatibleRuntime(
                                                    runtimes = freshRts,
                                                    architecture = freshPreset.architecture,
                                                    probedFiles = freshProbe.files,
                                                ) != null
                                                val mb = String.format(Locale.US, "%.1f", result.totalBytes / (1024f * 1024f))
                                                val localizedModelName = I18nCatalog.tr(language, result.modelName)
                                                if (hasRt) {
                                                    onSelectLocalAsr(result.modelId)
                                                    localBanner = SubtitleBannerTone.SUCCESS to I18nCatalog.format(
                                                        language,
                                                        "已导入「{0}」（{1} 个文件 / {2}MB）并自动启用",
                                                        localizedModelName,
                                                        result.fileCount,
                                                        mb,
                                                    )
                                                } else {
                                                    val needRt = BuiltInSubtitleRuntime.requiredRuntimeHint(freshPreset.architecture, freshProbe.files)
                                                    localBanner = SubtitleBannerTone.WARNING to I18nCatalog.format(
                                                        language,
                                                        "已导入「{0}」权重（{1} 个文件 / {2}MB），请在上方「步骤 1」补齐 {3} 后即可启用",
                                                        localizedModelName,
                                                        result.fileCount,
                                                        mb,
                                                        needRt,
                                                    )
                                                }
                                            }
                                            is ModelImportResult.Failure -> {
                                                localBanner = SubtitleBannerTone.ERROR to I18nCatalog.tr(language, result.reason)
                                            }
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } finally {
                                        isImporting = false
                                    }
                                }
                            }
                        },
                    ) {
                        Text(if (isImporting) tr("正在解压导入…") else tr("导入压缩包 (.zip/.tar.gz)"), fontSize = 12.sp)
                    }
                    DesktopSecondaryButton(
                        enabled = !isImporting,
                        onClick = {
                            val chooser = JFileChooser().apply {
                                dialogTitle = I18nCatalog.tr(language, "选择本地模型文件或目录")
                                fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val chosen = chooser.selectedFile ?: return@DesktopSecondaryButton
                                scope.launch {
                                    isImporting = true
                                    try {
                                        val (dst, modelUsable, hasRt, needRt) = withContext(Dispatchers.IO) {
                                            val isGgmlFile = chosen.isFile && chosen.extension.lowercase() in setOf("bin", "gguf")
                                            val copied = when {
                                                chosen.isDirectory ->
                                                    BuiltInSubtitleRuntime.importPresetModelDir(chosen, selectedPreset, rootDir)
                                                isGgmlFile && selectedPreset.architecture == LocalAsrArch.WHISPER ->
                                                    BuiltInSubtitleRuntime.importPresetModelFile(chosen, selectedPreset, rootDir)
                                                else -> BuiltInSubtitleRuntime.importModel(chosen, rootDir)
                                            }
                                            val freshRts = BuiltInSubtitleRuntime.inspectStorage(rootDir).availableRuntimes
                                            val freshProbe = LocalAsrModelCatalog.probe(rootDir, selectedPreset.id)
                                            val resolvedMatchesImported = freshProbe.isReady && (
                                                copied.isDirectory ||
                                                    freshProbe.files.values.any { it.canonicalFile == copied.canonicalFile }
                                                )
                                            val usable = resolvedMatchesImported
                                            val ok = usable && BuiltInSubtitleRuntime.selectCompatibleRuntime(
                                                runtimes = freshRts,
                                                architecture = selectedPreset.architecture,
                                                probedFiles = freshProbe.files,
                                            ) != null
                                            val req = BuiltInSubtitleRuntime.requiredRuntimeHint(
                                                architecture = selectedPreset.architecture,
                                                probedFiles = freshProbe.files,
                                            )
                                            listOf(copied, usable, ok, req)
                                        }
                                        val importedFile = dst as File
                                        val isUsable = modelUsable as Boolean
                                        val hasCompatible = hasRt as Boolean
                                        val requiredExe = needRt as String
                                        reloadLocalCatalog(notifyParent = true)
                                        localBanner = when {
                                            !isUsable -> SubtitleBannerTone.WARNING to I18nCatalog.format(
                                                language,
                                                "已复制「{0}」，但与当前「{1}」不匹配或权重尚不完整，未切换现有识别配置",
                                                importedFile.name,
                                                I18nCatalog.tr(language, selectedPreset.shortName),
                                            )
                                            hasCompatible -> {
                                                onSelectLocalAsr(selectedPreset.id)
                                                SubtitleBannerTone.SUCCESS to I18nCatalog.format(language, "已导入模型：{0} 并自动启用", importedFile.name)
                                            }
                                            else -> SubtitleBannerTone.WARNING to I18nCatalog.format(
                                                language,
                                                "已导入模型「{0}」，请在上方「步骤 1」补齐 {1} 后即可启用",
                                                importedFile.name,
                                                requiredExe,
                                            )
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        localBanner = SubtitleBannerTone.ERROR to I18nCatalog.format(language, "导入模型失败：{0}", e.message.orEmpty())
                                    } finally {
                                        isImporting = false
                                    }
                                }
                            }
                        },
                    ) {
                        Text(tr("导入模型文件/目录"), fontSize = 12.sp)
                    }
                    DesktopGhostButton(
                        onClick = { DesktopUtils.openDirectory(rootDir, createIfMissing = true) },
                    ) {
                        Text(tr("打开组件目录"), fontSize = 12.sp)
                    }
                    DesktopGhostButton(
                        onClick = {
                            refreshLocalCatalog(notifyParent = true)
                            localBanner = SubtitleBannerTone.INFO to I18nCatalog.tr(language, "已重新扫描本地引擎与 models/asr 目录")
                        },
                    ) {
                        Text(tr("刷新检测"), fontSize = 12.sp)
                    }
                }

                if (isReady) {
                    SubtitleActionPair(
                        secondaryLabel = tr("删除本地模型"),
                        secondaryDanger = true,
                        secondaryEnabled = !isImporting,
                        onSecondary = {
                            scope.launch {
                                isImporting = true
                                try {
                                    val deleted = withContext(Dispatchers.IO) {
                                        if (isActive) {
                                            SubtitleService.shutdown()
                                        }
                                        LocalAsrModelCatalog.deleteModelFiles(rootDir, selectedPreset.id)
                                    }
                                    reloadLocalCatalog(notifyParent = true)
                                    if (isActive) {
                                        selectedLocalId = LocalAsrModelCatalog.DEFAULT_MODEL_ID
                                        onSelectLocalAsr(LocalAsrModelCatalog.DEFAULT_MODEL_ID)
                                    }
                                    localBanner = if (deleted) {
                                        SubtitleBannerTone.INFO to I18nCatalog.format(language, "已删除 {0} 模型文件并释放空间", I18nCatalog.tr(language, selectedPreset.shortName))
                                    } else {
                                        SubtitleBannerTone.ERROR to I18nCatalog.tr(language, "未找到可删除的权重文件")
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } finally {
                                    isImporting = false
                                }
                            }
                        },
                        primaryLabel = when {
                            isActive && hasCompatibleRuntime -> tr("当前正在使用")
                            isActive -> tr("已选中（待补 {0}）", requiredRuntime)
                            !catalogLoaded -> tr("检测引擎中…")
                            hasCompatibleRuntime -> tr("切换并启用此模型")
                            else -> tr("需先完成步骤 1 引擎")
                        },
                        primaryEnabled = !isImporting && catalogLoaded && hasCompatibleRuntime && !isActive,
                        onPrimary = {
                            if (hasCompatibleRuntime) {
                                onSelectLocalAsr(selectedPreset.id)
                                localBanner = SubtitleBannerTone.SUCCESS to I18nCatalog.format(language, "已切换本地 ASR 模型为：{0}", I18nCatalog.tr(language, selectedPreset.shortName))
                            }
                        },
                    )
                }

                localBanner?.let { (tone, msg) ->
                    SubtitleNoticeBanner(text = msg, tone = tone)
                }
            }
        } else {
            val selectedEngine = remember(selectedApiEngineName) {
                cloudSpecs.firstOrNull { it.engine.name == selectedApiEngineName }?.engine
                    ?: AsrEngine.SILICONFLOW_ASR
            }
            val selectedSpec = EngineCatalog.findCloudAsr(selectedEngine) ?: cloudSpecs.first()
            val slot = remember(selectedEngine, modelConfig) {
                EngineCatalog.resolveAsrSlot(modelConfig, selectedEngine)
            }

            val resolvedKey = remember(selectedEngine, modelConfig.asrEngine, keyRevision) {
                SubtitleKeys.getAsrKeyFor(selectedEngine.id, modelConfig.asrEngine.id)
            }
            var draftKey by remember(selectedEngine, keyRevision) {
                mutableStateOf(resolvedKey)
            }
            var keyEdited by remember(selectedEngine, keyRevision) { mutableStateOf(false) }
            val usingSharedAsrKey = remember(selectedEngine, keyRevision) {
                SubtitleKeys.isUsingSharedAsrKey(selectedEngine.id)
            }
            val hasSharedTransPartner = remember(selectedEngine) {
                com.liverec.desktop.translate.SubtitleKeyStore.sharedPartnerProviderForAsr(selectedEngine.id) != null
            }
            fun keyToPersist(): String =
                if (usingSharedAsrKey && !keyEdited) "" else draftKey
            var draftModel by remember(selectedEngine, slot.model) {
                mutableStateOf(slot.model.ifBlank { selectedSpec.defaultModel })
            }
            var draftEndpoint by remember(selectedEngine, slot.endpoint) {
                mutableStateOf(slot.endpoint.ifBlank { selectedSpec.defaultEndpoint })
            }
            var draftAppId by remember(selectedEngine, slot.appId) {
                mutableStateOf(slot.appId)
            }
            var draftWorkspaceId by remember(selectedEngine, slot.workspaceId) {
                mutableStateOf(slot.workspaceId)
            }

            SubtitleTwoColumnGrid(items = cloudSpecs) { spec, tileMod ->
                SubtitleEngineTile(
                    title = tr(spec.shortName),
                    miniSub = tr(spec.developer),
                    badge = tr(spec.categoryBadge),
                    brandColor = Color(spec.brandColorLong),
                    avatarLetter = spec.badgeText,
                    selected = selectedEngine == spec.engine,
                    inUse = modelConfig.asrEngine == spec.engine,
                    onClick = { selectedApiEngineName = spec.engine.name },
                    modifier = tileMod,
                )
            }

            SubtitleDetailCard {
                val brandColor = Color(selectedSpec.brandColorLong)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SubtitleBrandAvatar(
                        text = selectedSpec.badgeText,
                        brandColor = brandColor,
                        size = 40.dp,
                        cornerRadius = 11.dp,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = tr(selectedSpec.name),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.LabelPrimary,
                            )
                            SubtitlePillBadge(text = tr(selectedSpec.developer), tint = brandColor)
                        }
                        Text(
                            text = tr(selectedSpec.highlight),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.Accent,
                        )
                    }
                }

                Text(
                    text = tr(selectedSpec.detailText),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = AppleColors.LabelSecondary,
                )
                Text(
                    text = tr("适用场景：{0}", tr(selectedSpec.suitableScenarios)),
                    fontSize = 12.sp,
                    color = AppleColors.LabelPrimary,
                )
                Text(
                    text = tr("资费成本：{0}", tr(selectedSpec.costDesc)),
                    fontSize = 12.sp,
                    color = AppleColors.LabelPrimary,
                )

                if (selectedEngine == AsrEngine.VOLCENGINE_ASR) {
                    SubtitleNoticeBanner(
                        text = tr("当前版本仅支持火山引擎凭据保存与连通性测试；桌面录播批处理字幕生成请改用「硅基流动 ASR」、「阿里 FunASR」或「OpenAI Whisper」。"),
                        tone = SubtitleBannerTone.WARNING,
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                if (selectedSpec.needsAppId) {
                    SubtitleLabeledField(
                        value = draftAppId,
                        onValueChange = { draftAppId = it },
                        label = tr("火山引擎 AppID"),
                        placeholder = tr("输入语音技术控制台 AppID"),
                    )
                }

                SubtitleSecretField(
                    value = draftKey,
                    onValueChange = {
                        draftKey = it
                        keyEdited = true
                    },
                    label = if (selectedSpec.needsAppId) tr("Access Token (独立保存)") else tr("ASR API Key (按引擎保存)"),
                    placeholder = if (selectedEngine == AsrEngine.WHISPER_API) tr("自建局域网 Whisper 可留空") else tr("输入 API Key…"),
                    actionLabel = if (selectedSpec.keyUrl.isNotBlank()) tr("官网获取 Key") else null,
                    onActionClick = { DesktopUtils.openUrl(selectedSpec.keyUrl) },
                )
                if (usingSharedAsrKey) {
                    Text(
                        text = tr("已自动复用「翻译大模型」中保存的同服务商 Key；如需单独指定请在此直接覆盖保存。"),
                        fontSize = 11.5.sp,
                        color = AppleColors.SuccessText,
                    )
                } else if (hasSharedTransPartner) {
                    Text(
                        text = tr("此服务商支持与「翻译大模型」共用同一把 Key，任填一处即可生效。"),
                        fontSize = 11.5.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }

                if (selectedSpec.supportsWorkspaceId) {
                    SubtitleLabeledField(
                        value = draftWorkspaceId,
                        onValueChange = { draftWorkspaceId = it },
                        label = tr("阿里云百炼 Workspace ID（仅 Qwen-Audio 需填，默认留空）"),
                        placeholder = tr("ws-xxxxxxxx（可选）"),
                    )
                }

                SubtitleFieldHeader(label = tr("识别模型预设"))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    selectedSpec.presetModels.forEach { presetModel ->
                        DesktopFilterPill(
                            selected = draftModel == presetModel,
                            onClick = { draftModel = presetModel },
                            label = presetModel,
                        )
                    }
                }

                SubtitleLabeledField(
                    value = draftModel,
                    onValueChange = { draftModel = it },
                    label = tr("模型 ID"),
                    placeholder = selectedSpec.defaultModel,
                )

                SubtitleLabeledField(
                    value = draftEndpoint,
                    onValueChange = { draftEndpoint = it },
                    label = tr("接口地址 (Endpoint)"),
                    placeholder = selectedSpec.defaultEndpoint,
                    actionLabel = tr("恢复默认"),
                    onActionClick = { draftEndpoint = selectedSpec.defaultEndpoint },
                )

                SubtitleActionPair(
                    secondaryLabel = tr("保存并启用"),
                    onSecondary = {
                        onSaveCloudAsr(
                            selectedEngine,
                            draftModel,
                            draftEndpoint,
                            keyToPersist(),
                            draftWorkspaceId,
                            draftAppId,
                        )
                        onRuntimeOrModelChanged()
                        apiBanner = SubtitleBannerTone.SUCCESS to I18nCatalog.format(language, "已保存并启用 {0}", I18nCatalog.tr(language, selectedSpec.shortName))
                    },
                    primaryLabel = tr("保存并测试连接"),
                    primaryLoading = isTestingApi,
                    onPrimary = {
                        scope.launch {
                            isTestingApi = true
                            apiBanner = SubtitleBannerTone.INFO to I18nCatalog.format(language, "正在测试 {0} 语音握手…", I18nCatalog.tr(language, selectedSpec.shortName))
                            val res = withContext(Dispatchers.IO) {
                                CloudAsrClient.testConnection(
                                    engine = selectedEngine,
                                    endpoint = draftEndpoint,
                                    apiKey = draftKey,
                                    model = draftModel,
                                    appId = draftAppId,
                                    workspaceId = draftWorkspaceId,
                                )
                            }
                            isTestingApi = false
                            res.onSuccess { msg ->
                                onSaveCloudAsr(
                                    selectedEngine,
                                    draftModel,
                                    draftEndpoint,
                                    keyToPersist(),
                                    draftWorkspaceId,
                                    draftAppId,
                                )
                                onRuntimeOrModelChanged()
                                apiBanner = SubtitleBannerTone.SUCCESS to I18nCatalog.tr(language, msg)
                            }.onFailure { err ->
                                apiBanner = SubtitleBannerTone.ERROR to I18nCatalog.tr(language, err.message ?: "连接失败")
                            }
                        }
                    },
                )

                apiBanner?.let { (tone, msg) ->
                    SubtitleNoticeBanner(text = msg, tone = tone)
                }

                if (selectedSpec.guideSteps.isNotEmpty()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl),
                        color = AppleColors.SurfaceElevated.copy(alpha = 0.45f),
                        shape = AppDimens.RadiusControl,
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { apiGuideExpanded = !apiGuideExpanded }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = tr("{0} 配置指引", tr(selectedSpec.shortName)),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.LabelPrimary,
                                )
                                Icon(
                                    imageVector = if (apiGuideExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = AppleColors.LabelSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            AnimatedVisibility(visible = apiGuideExpanded) {
                                Column(
                                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    selectedSpec.guideSteps.forEachIndexed { idx, step ->
                                        Text(
                                            text = "${idx + 1}. ${tr(step)}",
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                            color = AppleColors.LabelSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 共享底部 VAD 参数卡片
        SubtitleSectionLabel(tr("VAD 语音活动检测 & 分句参数"))
        SubtitleDetailCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("最小静音停顿切分时长"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                )
                VadEditableReadout(
                    displayText = tr("{0} 秒", String.format(Locale.US, "%.2f", vadMinSilence)),
                    initialEditText = String.format(Locale.US, "%.2f", vadMinSilence),
                    suffix = tr("秒"),
                    allowDecimal = true,
                    readoutTag = "vad-min-silence-readout",
                    inputTag = "vad-min-silence-input",
                    onCommit = { raw ->
                        val parsed = parseVadMinSilenceSec(raw) ?: return@VadEditableReadout
                        if (parsed != vadMinSilence) {
                            vadMinSilence = parsed
                            onUpdateVad(parsed, vadMaxSpeech)
                        }
                    },
                )
            }
            Slider(
                value = vadMinSilence.coerceIn(VAD_MIN_SILENCE_MIN_SEC, VAD_MIN_SILENCE_MAX_SEC),
                onValueChange = { raw ->
                    vadMinSilence = ((raw * 20f).roundToInt() / 20f)
                        .coerceIn(VAD_MIN_SILENCE_MIN_SEC, VAD_MIN_SILENCE_MAX_SEC)
                },
                onValueChangeFinished = { onUpdateVad(vadMinSilence, vadMaxSpeech) },
                valueRange = VAD_MIN_SILENCE_MIN_SEC..VAD_MIN_SILENCE_MAX_SEC,
                steps = 27,
                colors = SliderDefaults.colors(
                    thumbColor = AppleColors.Accent,
                    activeTrackColor = AppleColors.Accent,
                    inactiveTrackColor = AppleColors.SurfaceElevated,
                ),
            )
            Text(
                text = tr("越小分句越碎实时性越强；越大句子更完整，避免半截断句（范围 0.10 ~ 1.50 秒，点右上角数值可直输）"),
                fontSize = 12.sp,
                color = AppleColors.LabelSecondary,
            )

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("单句最长强制截断上限"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                )
                VadEditableReadout(
                    displayText = tr("{0} 秒", vadMaxSpeech),
                    initialEditText = vadMaxSpeech.toString(),
                    suffix = tr("秒"),
                    allowDecimal = false,
                    readoutTag = "vad-max-speech-readout",
                    inputTag = "vad-max-speech-input",
                    onCommit = { raw ->
                        val parsed = parseVadMaxSpeechSec(raw) ?: return@VadEditableReadout
                        if (parsed != vadMaxSpeech) {
                            vadMaxSpeech = parsed
                            onUpdateVad(vadMinSilence, parsed)
                        }
                    },
                )
            }
            Slider(
                value = vadMaxSpeech.coerceIn(VAD_MAX_SPEECH_MIN_SEC, VAD_MAX_SPEECH_MAX_SEC).toFloat(),
                onValueChange = {
                    vadMaxSpeech = it.roundToInt().coerceIn(VAD_MAX_SPEECH_MIN_SEC, VAD_MAX_SPEECH_MAX_SEC)
                },
                onValueChangeFinished = { onUpdateVad(vadMinSilence, vadMaxSpeech) },
                valueRange = VAD_MAX_SPEECH_MIN_SEC.toFloat()..VAD_MAX_SPEECH_MAX_SEC.toFloat(),
                steps = 13,
                colors = SliderDefaults.colors(
                    thumbColor = AppleColors.Accent,
                    activeTrackColor = AppleColors.Accent,
                    inactiveTrackColor = AppleColors.SurfaceElevated,
                ),
            )
            Text(
                text = tr("主播连续语速不停顿超过此时长也会自动切片输出，保证双语字幕节奏清晰（范围 1 ~ 15 秒，点右上角数值可直输）。"),
                fontSize = 12.sp,
                color = AppleColors.LabelSecondary,
            )
        }
    }
}

@Composable
private fun VadEditableReadout(
    displayText: String,
    initialEditText: String,
    suffix: String,
    allowDecimal: Boolean,
    readoutTag: String,
    inputTag: String,
    onCommit: (String) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var fieldValue by remember(initialEditText) {
        mutableStateOf(TextFieldValue(initialEditText, TextRange(0, initialEditText.length)))
    }
    var wasFocused by remember { mutableStateOf(false) }
    var cancelled by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(editing) {
        if (editing) {
            wasFocused = false
            cancelled = false
            fieldValue = TextFieldValue(initialEditText, TextRange(0, initialEditText.length))
            runCatching { focusRequester.requestFocus() }
        }
    }

    fun finishCommit() {
        if (!editing) return
        val raw = fieldValue.text
        editing = false
        wasFocused = false
        if (!cancelled) {
            onCommit(raw)
        }
    }

    fun cancelEdit() {
        cancelled = true
        wasFocused = false
        editing = false
    }

    if (editing) {
        val shape = RoundedCornerShape(7.dp)
        Row(
            modifier = Modifier
                .height(26.dp)
                .clip(shape)
                .background(AppleColors.CardBackground)
                .border(1.1.dp, AppleColors.Accent, shape)
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            BasicTextField(
                value = fieldValue,
                onValueChange = { next ->
                    val cleaned = sanitizeVadNumericInput(next.text, allowDecimal).take(5)
                    val selEnd = next.selection.end.coerceIn(0, cleaned.length)
                    val selStart = next.selection.start.coerceIn(0, cleaned.length)
                    fieldValue = next.copy(text = cleaned, selection = TextRange(selStart, selEnd))
                },
                singleLine = true,
                textStyle = TabularNumberStyle.copy(
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    textAlign = TextAlign.End,
                ),
                cursorBrush = SolidColor(AppleColors.Accent),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (allowDecimal) KeyboardType.Decimal else KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { finishCommit() }),
                modifier = Modifier
                    .width(46.dp)
                    .focusRequester(focusRequester)
                    .testTag(inputTag)
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            wasFocused = true
                        } else if (wasFocused && editing) {
                            finishCommit()
                        }
                    }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Enter, Key.NumPadEnter -> {
                                finishCommit()
                                true
                            }
                            Key.Escape -> {
                                cancelEdit()
                                true
                            }
                            else -> false
                        }
                    },
            )
            Text(
                text = suffix,
                fontSize = 12.sp,
                color = AppleColors.LabelSecondary,
            )
        }
    } else {
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        val shape = RoundedCornerShape(7.dp)
        Box(
            modifier = Modifier
                .clip(shape)
                .background(if (hovered) AppleColors.AccentSoft else AppleColors.SurfaceElevated.copy(alpha = 0.55f))
                .border(
                    width = 0.7.dp,
                    color = if (hovered) AppleColors.Accent.copy(alpha = 0.55f) else AppleColors.HairlineBorder,
                    shape = shape,
                )
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        wasFocused = false
                        cancelled = false
                        editing = true
                    },
                )
                .padding(horizontal = 8.dp, vertical = 3.dp)
                .testTag(readoutTag),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = displayText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = AppleColors.Accent,
                style = TabularNumberStyle,
            )
        }
    }
}
