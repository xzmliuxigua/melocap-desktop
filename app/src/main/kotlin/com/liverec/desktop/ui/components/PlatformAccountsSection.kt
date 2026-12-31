package com.liverec.desktop.ui.components
import com.liverec.desktop.platform.localizedName

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.platform.CredentialCheck
import com.liverec.desktop.platform.PlatformAuthRegistry
import com.liverec.desktop.platform.PlatformAuthSpec
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.screens.SettingsCredentialInput
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 直播平台账号与凭据集中管理区。
 *
 * 统一从 [PlatformAuthRegistry] 驱动全部 6 个支持登录的平台，
 * 内部收口扫码登录弹窗、手动粘贴 Cookie 弹窗与按需登录态校验，避免外层设置页透传弹窗状态。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlatformAccountsSection(
    credentialRevision: Int,
    onSnackbar: (String) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val language = LocalAppLanguage.current
    val ms = LocalAppStrings.current.monitor
    val coroutineScope = rememberCoroutineScope()

    val specs = remember { PlatformAuthRegistry.entries }
    var qrDialogPlatform by remember { mutableStateOf<PlatformId?>(null) }
    var browserLoginPlatform by remember { mutableStateOf<PlatformId?>(null) }
    var manualCookiePlatform by remember { mutableStateOf<PlatformId?>(null) }
    var manualCookieText by remember { mutableStateOf("") }

    val verifyingPlatforms = remember { mutableStateMapOf<PlatformId, Boolean>() }
    val verificationResults = remember { mutableStateMapOf<PlatformId, CredentialCheck>() }
    val verifyJobs = remember { mutableMapOf<PlatformId, Job>() }
    val verifyTokens = remember { mutableMapOf<PlatformId, Int>() }

    fun invalidateVerification(platform: PlatformId) {
        verifyTokens[platform] = (verifyTokens[platform] ?: 0) + 1
        verifyJobs.remove(platform)?.cancel()
        verifyingPlatforms.remove(platform)
        verificationResults.remove(platform)
    }

    // 显式依赖 credentialRevision，使凭据变更后立即刷新各平台卡片状态
    val configuredCount = remember(credentialRevision, specs) {
        specs.count { Credentials.has(it.platform) }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .appleCardSurface(AppDimens.RadiusCard)
            .padding(horizontal = 20.dp, vertical = 18.dp)
            .testTag("settings-platform-accounts-section"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppleColors.AccentSoft)
                    .border(0.7.dp, AppleColors.Accent.copy(alpha = 0.28f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.VpnKey,
                    contentDescription = null,
                    tint = AppleColors.Accent,
                    modifier = Modifier.size(15.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = tr("直播平台登录与凭据管理"),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                Text(
                    text = tr("凭据仅保存在本机私有文件，不参与跨端配置导出"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
            DesktopStatusBadge(
                DesktopStatusModel(
                    label = tr("已配置 {0}/{1}", configuredCount, specs.size),
                    tone = if (configuredCount > 0) DesktopStatusTone.Good else DesktopStatusTone.Neutral,
                    icon = if (configuredCount > 0) Icons.Default.CheckCircle else Icons.Default.RemoveCircleOutline,
                ),
            )
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.85.dp)

        specs.forEachIndexed { index, spec ->
            if (index > 0) {
                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.75.dp)
            }
            val platform = spec.platform
            val platformName = platform.localizedName(ms)
            val masked = remember(credentialRevision, platform) { Credentials.maskedFor(platform) }
            val hasCookie = masked != null
            val verifying = verifyingPlatforms[platform] == true
            val verifyState = if (hasCookie) verificationResults[platform] else null

            PlatformAccountRow(
                spec = spec,
                platformName = platformName,
                maskedCookie = masked,
                verifying = verifying,
                verifyState = verifyState,
                language = language,
                onQrLogin = {
                    if (spec.supportsQrLogin) {
                        qrDialogPlatform = platform
                    } else if (spec.supportsBrowserLogin) {
                        browserLoginPlatform = platform
                    }
                },
                onEditCookie = {
                    manualCookieText = Credentials.cookieFor(platform) ?: ""
                    manualCookiePlatform = platform
                },
                onOpenWebLogin = { DesktopUtils.openUrl(spec.webLoginUrl) },
                onVerify = {
                    if (verifyingPlatforms[platform] == true) return@PlatformAccountRow
                    val expectedRevision = Credentials.revision.value
                    val expectedToken = (verifyTokens[platform] ?: 0) + 1
                    verifyTokens[platform] = expectedToken
                    verifyJobs.remove(platform)?.cancel()
                    verifyingPlatforms[platform] = true
                    verifyJobs[platform] = coroutineScope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                Platforms.get(platform).verifyCredential()
                            }
                            if (verifyTokens[platform] != expectedToken ||
                                Credentials.revision.value != expectedRevision
                            ) {
                                return@launch
                            }
                            verificationResults[platform] = result
                            when (result) {
                                is CredentialCheck.Valid -> {
                                    val detail = buildString {
                                        if (!result.who.isNullOrBlank()) append(result.who)
                                        if (!result.note.isNullOrBlank()) {
                                            if (isNotEmpty()) append(" · ")
                                            append(result.note)
                                        }
                                    }
                                    if (detail.isNotEmpty()) {
                                        onSnackbar(
                                            I18nCatalog.format(language, "{0} 登录有效：{1}", platformName, detail),
                                        )
                                    } else {
                                        onSnackbar(I18nCatalog.format(language, "{0} 登录态有效", platformName))
                                    }
                                }
                                CredentialCheck.NotLoggedIn -> onError(
                                    I18nCatalog.format(
                                        language,
                                        "{0} 登录态已失效，请重新登录或更新 Cookie",
                                        platformName,
                                    ),
                                )
                                CredentialCheck.NotSet -> onSnackbar(
                                    I18nCatalog.format(language, "尚未配置 {0} 登录凭据", platformName),
                                )
                                CredentialCheck.Unsupported -> onSnackbar(
                                    I18nCatalog.format(language, "{0} 暂不支持在线校验登录态", platformName),
                                )
                                is CredentialCheck.Failed -> onError(
                                    I18nCatalog.format(
                                        language,
                                        "{0} 登录态校验失败：{1}",
                                        platformName,
                                        result.reason,
                                    ),
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (verifyTokens[platform] != expectedToken ||
                                Credentials.revision.value != expectedRevision
                            ) {
                                return@launch
                            }
                            val reason = e.message ?: e.javaClass.simpleName
                            verificationResults[platform] = CredentialCheck.Failed(reason)
                            onError(
                                I18nCatalog.format(language, "{0} 登录态校验失败：{1}", platformName, reason),
                            )
                        } finally {
                            if (verifyTokens[platform] == expectedToken) {
                                verifyingPlatforms.remove(platform)
                                verifyJobs.remove(platform)
                            }
                        }
                    }
                },
                onClear = {
                    invalidateVerification(platform)
                    Credentials.clear(platform)
                    onSnackbar(I18nCatalog.format(language, "已清除 {0} 登录凭据", platformName))
                },
            )
        }
    }

    // 多平台扫码弹窗（纯 HTTP 原生扫码）
    qrDialogPlatform?.let { platform ->
        val platformName = platform.localizedName(ms)
        PlatformQrLoginDialog(
            platform = platform,
            onDismissRequest = { qrDialogPlatform = null },
            onSuccess = { cookie ->
                invalidateVerification(platform)
                Credentials.set(platform, cookie)
                qrDialogPlatform = null
                onSnackbar(I18nCatalog.format(language, "{0} 扫码登录成功！", platformName))
            },
            onSwitchToManualCookie = {
                qrDialogPlatform = null
                manualCookieText = Credentials.cookieFor(platform) ?: ""
                manualCookiePlatform = platform
            },
        )
    }

    // 独立官方窗口扫码弹窗（抖音 / 小红书，自动回传 Cookie）
    browserLoginPlatform?.let { platform ->
        val platformName = platform.localizedName(ms)
        PlatformBrowserLoginDialog(
            platform = platform,
            onDismissRequest = { browserLoginPlatform = null },
            onSuccess = { cookie ->
                invalidateVerification(platform)
                Credentials.set(platform, cookie)
                browserLoginPlatform = null
                onSnackbar(I18nCatalog.format(language, "{0} 扫码登录成功！", platformName))
            },
            onSwitchToManualCookie = {
                browserLoginPlatform = null
                manualCookieText = Credentials.cookieFor(platform) ?: ""
                manualCookiePlatform = platform
            },
        )
    }

    // 手动粘贴 Cookie 弹窗
    manualCookiePlatform?.let { platform ->
        val spec = PlatformAuthRegistry.specOf(platform)
        val platformName = platform.localizedName(ms)
        DesktopModalDialog(
            onDismissRequest = { manualCookiePlatform = null },
            title = tr("设置 {0} 凭据 / Cookie", platformName),
            width = 480.dp,
            showCloseButton = false,
            extraFooterStart = if (spec != null) {
                {
                    DesktopGhostButton(
                        hoverWash = true,
                        onClick = { DesktopUtils.openUrl(spec.webLoginUrl) },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(tr("打开网页登录"))
                    }
                }
            } else {
                null
            },
            confirmButton = {
                DesktopPrimaryButton(
                    onClick = {
                        val trimmed = manualCookieText.trim()
                        invalidateVerification(platform)
                        if (trimmed.isNotEmpty()) {
                            Credentials.set(platform, trimmed)
                            onSnackbar(I18nCatalog.format(language, "已保存 {0} 凭据", platformName))
                        } else {
                            Credentials.clear(platform)
                            onSnackbar(I18nCatalog.format(language, "已清除 {0} 登录凭据", platformName))
                        }
                        manualCookiePlatform = null
                    },
                ) {
                    Text(tr("保存"))
                }
            },
            dismissButton = {
                DesktopSecondaryButton(onClick = { manualCookiePlatform = null }) {
                    Text(tr("取消"))
                }
            },
        ) {
            Text(
                text = tr("请直接粘贴完整 Cookie 字符串："),
                fontSize = 12.sp,
                color = AppleColors.LabelSecondary,
            )
            if (spec != null) {
                Text(
                    text = tr("常用关键字段：{0}", spec.cookieFieldsHint),
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelTertiary,
                )
            }
            SettingsCredentialInput(manualCookieText, { manualCookieText = it })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlatformAccountRow(
    spec: PlatformAuthSpec,
    platformName: String,
    maskedCookie: String?,
    verifying: Boolean,
    verifyState: CredentialCheck?,
    language: AppLanguage,
    onQrLogin: () -> Unit,
    onEditCookie: () -> Unit,
    onOpenWebLogin: () -> Unit,
    onVerify: () -> Unit,
    onClear: () -> Unit,
) {
    val hasCookie = maskedCookie != null
    val statusModel = resolveAccountStatusBadge(
        spec = spec,
        maskedCookie = maskedCookie,
        verifyState = verifyState,
        language = language,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("platform-account-row-${spec.platform.key}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlatformBadge(spec.platform)
                Text(
                    text = platformName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
            }
            DesktopStatusBadge(statusModel)
        }

        Text(
            text = platformAccountDescription(spec.platform, language),
            style = MaterialTheme.typography.bodySmall,
            color = AppleColors.LabelSecondary,
        )

        val verifyDetailLine = when (verifyState) {
            is CredentialCheck.Valid -> verifyState.note?.takeIf { it.isNotBlank() }?.let { note ->
                AppleColors.SuccessText to note
            }
            CredentialCheck.NotLoggedIn ->
                AppleColors.WarningText to I18nCatalog.format(
                    language,
                    "{0} 登录态已失效，请重新登录或更新 Cookie",
                    platformName,
                )
            is CredentialCheck.Failed ->
                AppleColors.DangerText to I18nCatalog.format(
                    language,
                    "{0} 登录态校验失败：{1}",
                    platformName,
                    verifyState.reason,
                )
            else -> null
        }
        verifyDetailLine?.let { (tint, message) ->
            Text(
                text = message,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = tint,
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (spec.supportsInteractiveQrLogin) {
                val qrTooltip = if (spec.supportsBrowserLogin && !spec.supportsQrLogin) {
                    tr("打开独立官方登录窗口扫码，登录完成后自动回传凭据")
                } else {
                    tr("使用手机 App 扫描二维码快速登录")
                }
                AppTooltip(text = qrTooltip) {
                    if (!hasCookie) {
                        DesktopPrimaryButton(
                            onClick = onQrLogin,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.QrCode,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(tr("扫码登录"))
                        }
                    } else {
                        DesktopTonalButton(
                            onClick = onQrLogin,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.QrCode,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(tr("扫码登录"))
                        }
                    }
                }
            }

            if (spec.supportsManualCookie) {
                DesktopSecondaryButton(onClick = onEditCookie) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(if (hasCookie) tr("更新 Cookie") else tr("设置 Cookie"))
                }
            }

            AppTooltip(text = tr("在浏览器中打开 {0} 网页登录", platformName)) {
                DesktopSecondaryButton(onClick = onOpenWebLogin) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(tr("网页登录"))
                }
            }

            if (hasCookie) {
                DesktopSecondaryButton(
                    enabled = !verifying,
                    onClick = onVerify,
                ) {
                    if (verifying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.8.dp,
                            color = AppleColors.Accent,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(tr("验证中…"))
                    } else {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(tr("验证登录态"))
                    }
                }

                DesktopSecondaryButton(
                    danger = true,
                    onClick = onClear,
                ) {
                    Text(tr("清除凭据"))
                }
            }
        }
    }
}

private fun resolveAccountStatusBadge(
    spec: PlatformAuthSpec,
    maskedCookie: String?,
    verifyState: CredentialCheck?,
    language: AppLanguage,
): DesktopStatusModel {
    if (maskedCookie == null) {
        return if (spec.unlocksHigherQuality) {
            DesktopStatusModel(
                label = I18nCatalog.tr(language, "未登录"),
                tone = DesktopStatusTone.Neutral,
                icon = Icons.Default.RemoveCircleOutline,
            )
        } else {
            DesktopStatusModel(
                label = I18nCatalog.tr(language, "免登录可用"),
                tone = DesktopStatusTone.Neutral,
                icon = Icons.Default.Info,
            )
        }
    }

    return when (verifyState) {
        is CredentialCheck.Valid -> DesktopStatusModel(
            label = if (!verifyState.who.isNullOrBlank()) {
                I18nCatalog.format(language, "已登录 · {0}", verifyState.who)
            } else {
                I18nCatalog.tr(language, "登录有效")
            },
            tone = DesktopStatusTone.Good,
            icon = Icons.Default.CheckCircle,
        )
        CredentialCheck.NotLoggedIn -> DesktopStatusModel(
            label = I18nCatalog.tr(language, "凭据已失效"),
            tone = DesktopStatusTone.Warning,
            icon = Icons.Default.Warning,
        )
        is CredentialCheck.Failed -> DesktopStatusModel(
            label = I18nCatalog.tr(language, "验证失败"),
            tone = DesktopStatusTone.Critical,
            icon = Icons.Default.Error,
        )
        CredentialCheck.Unsupported -> DesktopStatusModel(
            label = I18nCatalog.tr(language, "暂不支持在线校验"),
            tone = DesktopStatusTone.Info,
            icon = Icons.Default.Info,
        )
        null, CredentialCheck.NotSet -> DesktopStatusModel(
            label = I18nCatalog.format(language, "已配置 ({0})", maskedCookie),
            tone = DesktopStatusTone.Good,
            icon = Icons.Default.CheckCircle,
        )
    }
}

private fun platformAccountDescription(platform: PlatformId, language: AppLanguage): String = when (platform) {
    PlatformId.BILIBILI -> I18nCatalog.tr(
        language,
        "登录后解锁原画 4K/1080P60 高码率直播流解析及大会员专属画质",
    )
    PlatformId.DOUYU -> I18nCatalog.tr(
        language,
        "登录后解锁原画 1080P60/2K60 与蓝光 8M，避免匿名 4M 限速与断流",
    )
    PlatformId.KUAISHOU -> I18nCatalog.tr(
        language,
        "登录后解锁高清直播流，降低匿名风控与弹幕鉴权失败",
    )
    PlatformId.HUYA -> I18nCatalog.tr(
        language,
        "免登录即可录制高画质；登录可选，用于降低高频请求限流",
    )
    PlatformId.DOUYIN -> I18nCatalog.tr(
        language,
        "支持窗口扫码一键登录自动获取凭据，也支持免登录拉流或手动配置 Cookie",
    )
    PlatformId.XIAOHONGSHU -> I18nCatalog.tr(
        language,
        "支持窗口扫码一键登录自动获取凭据，用于需要登录态的直播间解析",
    )
    else -> I18nCatalog.tr(language, "免登录可用")
}
