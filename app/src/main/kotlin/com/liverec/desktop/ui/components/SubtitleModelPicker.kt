package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.translate.EngineCatalog
import com.liverec.desktop.translate.ModelAvailability
import com.liverec.desktop.translate.ModelCheck
import com.liverec.desktop.translate.ModelListFilter
import com.liverec.desktop.translate.ModelPresets
import com.liverec.desktop.translate.SubtitleTranslator
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun SubtitleModelPicker(
    providerId: String,
    currentModel: String,
    baseUrl: String,
    apiKey: String,
    onPickModel: (String) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val providerName = EngineCatalog.translationDisplayName(providerId)

    var searchQuery by rememberSaveable(providerId) { mutableStateOf("") }
    var modelCheck by remember(providerId) { mutableStateOf<ModelCheck?>(null) }
    var isChecking by remember(providerId) { mutableStateOf(false) }
    var lastCheckTime by rememberSaveable(providerId) { mutableStateOf("尚未检查") }
    var checkNotice by remember(providerId) { mutableStateOf<Pair<SubtitleBannerTone, String>?>(null) }
    var showDiscovered by rememberSaveable(providerId) { mutableStateOf(false) }
    var customToggle by rememberSaveable(providerId) { mutableStateOf(false) }
    var customModelText by rememberSaveable(providerId, currentModel) { mutableStateOf(currentModel) }

    val presets = remember(providerId) { ModelPresets.forEngine(providerId) }
    val q = searchQuery.trim().lowercase()
    val filteredPresets = remember(presets, q) {
        presets.filter { q.isEmpty() || it.lowercase().contains(q) }
    }
    val discoveredChatModels = remember(modelCheck, q) {
        val raw = modelCheck?.discovered.orEmpty()
        raw.filter { ModelListFilter.isChatModel(it) }
            .distinct()
            .filter { q.isEmpty() || it.lowercase().contains(q) }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SubtitleSubPageHeader(
            title = "选择模型 ($providerName)",
            subtitle = "上次可用性检查：$lastCheckTime",
            onBack = onBack,
            trailing = {
                DesktopSecondaryButton(
                    onClick = {
                        scope.launch {
                            isChecking = true
                            checkNotice = SubtitleBannerTone.INFO to "正在并发探测预设模型并拉取 /v1/models …"
                            val res = withContext(Dispatchers.IO) {
                                SubtitleTranslator.checkModels(
                                    providerId = providerId,
                                    baseUrl = baseUrl,
                                    apiKey = apiKey,
                                    candidates = presets,
                                )
                            }
                            modelCheck = res
                            val availableCount = res.probes.values.count { it.availability == ModelAvailability.AVAILABLE }
                            lastCheckTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                            checkNotice = if (res.probes.isEmpty() && res.discovered.isEmpty()) {
                                SubtitleBannerTone.ERROR to "未能完成探测：请确认已填入有效 API Key 或合法接口地址"
                            } else {
                                val chatDiscovered = res.discovered.count { ModelListFilter.isChatModel(it) }
                                if (chatDiscovered > 0) showDiscovered = true
                                SubtitleBannerTone.SUCCESS to "探测完成：$availableCount/${presets.size} 个预设可用 · /models 返回 $chatDiscovered 个对话模型"
                            }
                            isChecking = false
                        }
                    },
                    enabled = !isChecking,
                ) {
                    if (isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = AppleColors.Accent,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("检查中…", fontSize = 12.sp)
                    } else {
                        Icon(Icons.Default.Refresh, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("检查可用性", fontSize = 12.sp)
                    }
                }
            },
        )

        checkNotice?.let { (tone, msg) ->
            SubtitleNoticeBanner(text = msg, tone = tone)
        }

        AppSearchField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = "搜索模型 ID 或名称…",
            modifier = Modifier.fillMaxWidth(),
        )

        SubtitleSectionLabel("推荐预设模型 (${filteredPresets.size}) · 已自动过滤非对话模型")
        SubtitleDetailCard {
            if (filteredPresets.isEmpty()) {
                Text(
                    text = "无匹配预设，请在下方展开 /v1/models 或填写自定义模型 ID",
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                )
            } else {
                filteredPresets.forEachIndexed { idx, modelId ->
                    val probe = modelCheck?.probes?.get(modelId)
                    val isCurrent = currentModel == modelId
                    val statusTint = when (probe?.availability) {
                        ModelAvailability.AVAILABLE -> AppleColors.SystemGreen
                        ModelAvailability.RETIRED, ModelAvailability.BAD_KEY, ModelAvailability.UNREACHABLE -> AppleColors.SystemRed
                        ModelAvailability.RATE_LIMITED, ModelAvailability.NO_BALANCE -> StatusColors.Queued
                        else -> AppleColors.LabelSecondary
                    }
                    val statusText = probe?.availability?.label ?: if (idx == 0) "默认推荐" else "预设"

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onPickModel(modelId) }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = modelId,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = AppleColors.LabelPrimary,
                                )
                                if (isCurrent) {
                                    SubtitlePillBadge(text = "当前", tint = AppleColors.Accent)
                                }
                            }
                            probe?.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                                Text(
                                    text = detail,
                                    fontSize = 11.sp,
                                    color = AppleColors.LabelSecondary,
                                    maxLines = 1,
                                )
                            }
                        }
                        SubtitlePillBadge(text = statusText, tint = statusTint)
                    }
                    if (idx < filteredPresets.lastIndex) {
                        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
                    }
                }
            }
        }

        SubtitleDetailCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { showDiscovered = !showDiscovered }
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "服务商返回模型 (/v1/models · ${discoveredChatModels.size})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                Icon(
                    imageVector = if (showDiscovered) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = AppleColors.LabelSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedVisibility(visible = showDiscovered) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (discoveredChatModels.isEmpty()) {
                        Text(
                            text = "暂无列表。点击右上角「检查可用性」后会向服务商拉取实时可用对话模型。",
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    } else {
                        discoveredChatModels.forEachIndexed { idx, id ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { onPickModel(id) }
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = id,
                                    fontSize = 12.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (id == currentModel) FontWeight.Bold else FontWeight.Medium,
                                    color = if (id == currentModel) AppleColors.Accent else AppleColors.LabelPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (id == currentModel) {
                                    Icon(Icons.Default.Check, null, tint = AppleColors.Accent, modifier = Modifier.size(16.dp))
                                } else {
                                    Text("选择", fontSize = 11.5.sp, color = AppleColors.LabelSecondary)
                                }
                            }
                            if (idx < discoveredChatModels.lastIndex) {
                                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
                            }
                        }
                    }
                }
            }
        }

        SubtitleDetailCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { customToggle = !customToggle },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "手动输入自定义模型 ID",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.LabelPrimary,
                    )
                    Text(
                        text = "适合服务商刚上线的新模型或私有微调模型名称",
                        fontSize = 11.5.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }
                DesktopSwitch(
                    checked = customToggle,
                    onCheckedChange = { customToggle = it },
                )
            }
            if (customToggle) {
                OutlinedTextField(
                    value = customModelText,
                    onValueChange = { customModelText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("例如 deepseek-chat / qwen2.5:14b", fontSize = 12.5.sp, color = AppleColors.LabelTertiary) },
                    shape = AppDimens.RadiusControl,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AppleColors.Accent,
                        unfocusedBorderColor = AppleColors.HairlineBorder,
                        focusedTextColor = AppleColors.LabelPrimary,
                        unfocusedTextColor = AppleColors.LabelPrimary,
                    ),
                )
                Button(
                    onClick = {
                        val trimmed = customModelText.trim()
                        if (trimmed.isNotEmpty()) onPickModel(trimmed)
                    },
                    enabled = customModelText.isNotBlank(),
                    shape = AppDimens.RadiusControl,
                    colors = ButtonDefaults.buttonColors(containerColor = AppleColors.Accent, contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Text("使用此模型", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
