package com.liverec.desktop.ui.components
import com.liverec.desktop.platform.localizedName

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.platform.BrowserCookieLoginClient
import com.liverec.desktop.platform.BrowserLoginController
import com.liverec.desktop.platform.BrowserLoginErrorKind
import com.liverec.desktop.platform.BrowserLoginResult
import com.liverec.desktop.platform.BrowserLoginStage
import com.liverec.desktop.platform.PlatformAuthRegistry
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface BrowserLoginUiState {
    data class Launching(val browserName: String) : BrowserLoginUiState
    data class Waiting(val browserName: String, val manualNotReady: Boolean = false) : BrowserLoginUiState
    data object Verifying : BrowserLoginUiState
    data class Failed(val message: String, val retryable: Boolean, val noBrowser: Boolean = false) : BrowserLoginUiState
}

internal fun localizedBrowserLoginFailure(
    language: AppLanguage,
    failure: BrowserLoginResult.Failed,
): String {
    val browser = failure.browserName?.takeIf { it.isNotBlank() } ?: "Edge / Chrome"
    val detail = failure.detail?.takeIf { it.isNotBlank() }
    return when (failure.kind) {
        BrowserLoginErrorKind.LAUNCH_FAILED ->
            if (detail != null) {
                I18nCatalog.format(language, "启动 {0} 失败：{1}", browser, detail)
            } else {
                I18nCatalog.format(language, "启动 {0} 失败，请重试或改用手动粘贴 Cookie。", browser)
            }
        BrowserLoginErrorKind.DEBUG_CHANNEL_TIMEOUT ->
            I18nCatalog.format(language, "{0} 登录窗口调试通道启动超时，请重试或改用手动粘贴 Cookie。", browser)
        BrowserLoginErrorKind.PAGE_ATTACH_FAILED ->
            I18nCatalog.tr(language, "未能连接到独立登录标签页，请重试。")
        BrowserLoginErrorKind.PAGE_LOAD_FAILED ->
            if (detail != null) {
                I18nCatalog.format(language, "官方登录页加载失败（{0}），请检查网络后重试。", detail)
            } else {
                I18nCatalog.tr(language, "官方登录页加载失败，请检查网络后重试。")
            }
        BrowserLoginErrorKind.UNEXPECTED_ERROR ->
            if (detail != null) {
                I18nCatalog.format(language, "独立登录窗口异常中断：{0}", detail)
            } else {
                I18nCatalog.tr(language, "独立登录窗口异常中断，请重试或改用手动粘贴 Cookie。")
            }
    }
}

/**
 * 抖音 / 小红书等需要官方网页环境签名的平台「窗口扫码登录」弹窗。
 *
 * 拉起独立隔离 Edge/Chrome 官方登录窗口，由用户手机扫码登录；
 * 登录成功后自动回收凭据并关闭登录窗口，全程无需手动 F12 复制 Cookie。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlatformBrowserLoginDialog(
    platform: PlatformId,
    onDismissRequest: () -> Unit,
    onSuccess: (String) -> Unit,
    onSwitchToManualCookie: (() -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val ms = LocalAppStrings.current.monitor
    val platformName = platform.localizedName(ms)
    val spec = remember(platform) { PlatformAuthRegistry.specOf(platform) }
    val loginSpec = spec?.browserLoginSpec
    val client = remember(platform) { BrowserCookieLoginClient() }
    val scope = rememberCoroutineScope()

    var attempt by remember(platform) { mutableIntStateOf(0) }
    val controller = remember(platform, attempt) { BrowserLoginController() }
    var uiState by remember(platform, attempt) {
        mutableStateOf<BrowserLoginUiState>(BrowserLoginUiState.Launching("Edge / Chrome"))
    }

    LaunchedEffect(platform, attempt, loginSpec, controller) {
        if (loginSpec == null) {
            uiState = BrowserLoginUiState.Failed(
                I18nCatalog.tr(language, "该平台暂不支持窗口扫码登录，请改用手动粘贴 Cookie。"),
                retryable = false,
            )
            return@LaunchedEffect
        }

        uiState = BrowserLoginUiState.Launching("Edge / Chrome")
        try {
            val result = client.login(
                spec = loginSpec,
                controller = controller,
                onStageChanged = { stage, detail ->
                    withContext(Dispatchers.Main.immediate) {
                        when (stage) {
                            BrowserLoginStage.LAUNCHING -> {
                                uiState = BrowserLoginUiState.Launching(detail.ifBlank { "Edge / Chrome" })
                            }
                            BrowserLoginStage.WAITING_FOR_LOGIN -> {
                                val currentBrowser = (uiState as? BrowserLoginUiState.Waiting)?.browserName
                                    ?: (uiState as? BrowserLoginUiState.Launching)?.browserName
                                    ?: "Edge / Chrome"
                                if (detail == BrowserCookieLoginClient.MANUAL_NOT_READY_TOKEN) {
                                    uiState = BrowserLoginUiState.Waiting(currentBrowser, manualNotReady = true)
                                } else {
                                    uiState = BrowserLoginUiState.Waiting(
                                        browserName = detail.ifBlank { currentBrowser },
                                        manualNotReady = false,
                                    )
                                }
                            }
                            BrowserLoginStage.VERIFYING -> {
                                uiState = BrowserLoginUiState.Verifying
                            }
                        }
                    }
                },
            )

            when (result) {
                is BrowserLoginResult.Success -> onSuccess(result.cookie)
                BrowserLoginResult.Cancelled -> {
                    uiState = BrowserLoginUiState.Failed(
                        I18nCatalog.tr(language, "登录窗口已关闭，未检测到登录凭据；可点击「重新打开」继续登录。"),
                        retryable = true,
                    )
                }
                BrowserLoginResult.NoBrowser -> {
                    uiState = BrowserLoginUiState.Failed(
                        I18nCatalog.tr(
                            language,
                            "未检测到本机 Microsoft Edge 或 Google Chrome，请改用网页登录后手动粘贴 Cookie。",
                        ),
                        retryable = false,
                        noBrowser = true,
                    )
                }
                is BrowserLoginResult.Failed -> {
                    uiState = BrowserLoginUiState.Failed(
                        localizedBrowserLoginFailure(language, result),
                        retryable = true,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            uiState = BrowserLoginUiState.Failed(
                I18nCatalog.tr(language, "独立登录窗口启动异常"),
                retryable = true,
            )
        }
    }

    val failedState = uiState as? BrowserLoginUiState.Failed

    DesktopModalDialog(
        onDismissRequest = onDismissRequest,
        title = tr("{0} 扫码登录", platformName),
        subtitle = tr("将打开独立官方登录窗口，手机扫码完成后自动保存凭据并关窗"),
        width = 480.dp,
        dismissOnClickOutside = false,
        extraFooterStart = if (onSwitchToManualCookie != null) {
            {
                DesktopGhostButton(
                    hoverWash = true,
                    onClick = onSwitchToManualCookie,
                ) {
                    Text(tr("改用手动粘贴 Cookie"))
                }
            }
        } else {
            null
        },
        confirmButton = when {
            failedState?.retryable == true -> {
                {
                    DesktopPrimaryButton(onClick = { attempt += 1 }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(tr("重新打开"))
                    }
                }
            }
            failedState?.noBrowser == true && spec != null -> {
                {
                    DesktopPrimaryButton(onClick = { DesktopUtils.openUrl(spec.webLoginUrl) }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(tr("打开网页登录"))
                    }
                }
            }
            else -> null
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismissRequest) {
                Text(if (failedState != null) tr("关闭") else tr("取消"))
            }
        },
    ) {
        val cardShape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val current = uiState) {
                is BrowserLoginUiState.Launching -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(AppleColors.SurfaceElevated)
                            .border(0.8.dp, AppleColors.HairlineBorder, cardShape)
                            .padding(horizontal = 20.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = AppleColors.Accent, strokeWidth = 2.2.dp)
                        Text(
                            text = tr("正在启动独立登录窗口（{0}）…", current.browserName),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelPrimary,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = tr("窗口使用独立临时隔离环境，不读取也不会影响你日常浏览器的账号与历史记录"),
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            color = AppleColors.LabelSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                is BrowserLoginUiState.Waiting -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(AppleColors.SurfaceElevated)
                            .border(0.8.dp, AppleColors.Accent.copy(alpha = 0.28f), cardShape)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(AppleColors.AccentSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.QrCodeScanner,
                                contentDescription = null,
                                tint = AppleColors.Accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = tr("等待在独立窗口中完成 {0} 登录…", platformName),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelPrimary,
                            )
                            Text(
                                text = tr("正在通过 {0} 监听登录状态，扫码确认后自动保存并关闭窗口", current.browserName),
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                    }

                    val stepGuide = when (platform) {
                        PlatformId.DOUYIN -> tr(
                            "1. 在弹出的抖音官方窗口中点击右上角「登录」或直接扫描登录二维码\n2. 打开手机「抖音」App 扫一扫并确认登录\n3. 登录完成后本弹窗将自动回收凭据并关闭窗口",
                        )
                        PlatformId.XIAOHONGSHU -> tr(
                            "1. 在弹出的小红书官方窗口中打开手机「小红书」App 扫码登录\n2. 如出现官方验证，直接在窗口内正常完成即可\n3. 登录完成后本弹窗将自动回收凭据并关闭窗口",
                        )
                        else -> tr(
                            "1. 在弹出的官方窗口中完成账号扫码登录\n2. 登录成功后软件将自动回收凭据并关闭窗口",
                        )
                    }
                    Text(
                        text = stepGuide,
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                        color = AppleColors.LabelSecondary,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    )

                    if (current.manualNotReady) {
                        Text(
                            text = tr("暂未检测到登录态，请先在官方窗口完成扫码登录并等待页面跳转后再试"),
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = AppleColors.WarningText,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        )
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DesktopTonalButton(
                            onClick = { scope.launch { controller.bringWindowToFront() } },
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInBrowser,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(tr("显示登录窗口"))
                        }
                        DesktopSecondaryButton(
                            onClick = { controller.requestManualCheck() },
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(tr("我已登录，立即读取"))
                        }
                    }
                }

                BrowserLoginUiState.Verifying -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(AppleColors.SurfaceElevated)
                            .border(0.8.dp, StatusColors.Live.copy(alpha = 0.35f), cardShape)
                            .padding(horizontal = 20.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = StatusColors.Live, strokeWidth = 2.2.dp)
                        Text(
                            text = tr("已检测到登录成功，正在保存凭据并关闭登录窗口…"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.SuccessText,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                is BrowserLoginUiState.Failed -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(AppleColors.SurfaceElevated)
                            .border(0.8.dp, StatusColors.Error.copy(alpha = 0.30f), cardShape)
                            .padding(horizontal = 18.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = AppleColors.WarningText,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = current.message,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = AppleColors.LabelPrimary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
