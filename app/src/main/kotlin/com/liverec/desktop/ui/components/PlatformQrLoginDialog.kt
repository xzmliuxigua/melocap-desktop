package com.liverec.desktop.ui.components
import com.liverec.desktop.platform.localizedName

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.QrCode
import com.liverec.desktop.platform.PlatformAuthRegistry
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QrLoginClient
import com.liverec.desktop.platform.QrPayload
import com.liverec.desktop.platform.QrPollState
import com.liverec.desktop.platform.QrTicket
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.monitorStringsFor
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image as SkiaImage
import kotlin.math.roundToInt

private const val TAG = "PlatformQrLoginDialog"
private const val QUIET_ZONE = 4
private val QR_SIZE = 220.dp
private const val MAX_POLL_FAILURES = 3

internal sealed interface PlatformQrUiState {
    data object Loading : PlatformQrUiState
    data class Showing(val ticket: QrTicket, val status: QrStatus) : PlatformQrUiState
    data class Failed(val message: String, val retryable: Boolean) : PlatformQrUiState
}

internal fun platformQrStatusText(
    platform: PlatformId,
    status: QrStatus,
    language: AppLanguage = AppLanguage.ZH_CN,
): String {
    val platformName = platform.localizedName(monitorStringsFor(language))
    return when (status) {
        QrStatus.Waiting -> I18nCatalog.format(
            language,
            "等待扫描中，请打开手机「{0}」App 扫一扫",
            platformName,
        )
        QrStatus.Scanned -> I18nCatalog.tr(language, "已扫描成功！请在手机端点击「确认登录」")
        QrStatus.Expired -> I18nCatalog.tr(language, "该二维码已过期，请点击下方「换一张」刷新")
    }
}

/**
 * 通用多平台原生扫码登录弹窗。
 *
 * - 同时支持文本二维码（本地 [QrCode.encode] 矢量绘制）与服务端图片字节（Skia 解码）；
 * - 取消或关闭弹窗时自动取消轮询协程，配合 [QrLoginClient] 立即中断长轮询在途连接；
 * - 底部可选提供「改用手动粘贴 Cookie」快捷切换按钮。
 */
@Composable
fun PlatformQrLoginDialog(
    platform: PlatformId,
    onDismissRequest: () -> Unit,
    onSuccess: (String) -> Unit,
    onSwitchToManualCookie: (() -> Unit)? = null,
    clientFactory: (() -> QrLoginClient)? = null,
) {
    val language = LocalAppLanguage.current
    val ms = LocalAppStrings.current.monitor
    val platformName = platform.localizedName(ms)
    val resolvedFactory = clientFactory ?: PlatformAuthRegistry.specOf(platform)?.qrClientFactory
    val login = remember(platform, resolvedFactory) { resolvedFactory?.invoke() }
    var attempt by remember(platform) { mutableIntStateOf(0) }
    var state by remember(platform) { mutableStateOf<PlatformQrUiState>(PlatformQrUiState.Loading) }

    LaunchedEffect(platform, attempt, login) {
        if (login == null) {
            state = PlatformQrUiState.Failed(
                I18nCatalog.tr(language, "该平台暂不支持应用内扫码，请改用手动粘贴 Cookie。"),
                retryable = false,
            )
            return@LaunchedEffect
        }

        state = PlatformQrUiState.Loading

        val ticket = try {
            login.generate()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "${platform.displayName} 申请二维码失败：${e.message}")
            state = PlatformQrUiState.Failed(
                I18nCatalog.format(
                    language,
                    "申请二维码失败：{0}",
                    e.message ?: I18nCatalog.tr(language, "网络异常"),
                ),
                retryable = true,
            )
            return@LaunchedEffect
        }
        state = PlatformQrUiState.Showing(ticket, QrStatus.Waiting)

        var failures = 0
        while (true) {
            delay(login.pollIntervalMillis)
            val outcome = try {
                login.poll(ticket).also { failures = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (++failures >= MAX_POLL_FAILURES) {
                    AppLog.w(TAG, "${platform.displayName} 扫码轮询连续失败 $failures 次，已停止：${e.message}")
                    state = PlatformQrUiState.Failed(
                        I18nCatalog.format(
                            language,
                            "网络轮询异常：{0}",
                            e.message ?: I18nCatalog.tr(language, "连接超时"),
                        ),
                        retryable = true,
                    )
                    return@LaunchedEffect
                }
                continue
            }

            when (val polled = outcome.state) {
                QrPollState.Waiting -> state = PlatformQrUiState.Showing(ticket, QrStatus.Waiting)
                QrPollState.Scanned -> state = PlatformQrUiState.Showing(ticket, QrStatus.Scanned)
                QrPollState.Expired -> {
                    state = PlatformQrUiState.Showing(ticket, QrStatus.Expired)
                    return@LaunchedEffect
                }
                QrPollState.Confirmed -> {
                    val cookie = outcome.cookie?.trim()
                    if (cookie.isNullOrEmpty()) {
                        AppLog.w(TAG, "${platform.displayName} 扫码确认成功，但未解析到有效凭据")
                        state = PlatformQrUiState.Failed(
                            I18nCatalog.tr(
                                language,
                                "登录确认成功，但未解析到有效凭据，请重试或改用手动粘贴 Cookie。",
                            ),
                            retryable = true,
                        )
                    } else {
                        onSuccess(cookie)
                    }
                    return@LaunchedEffect
                }
                is QrPollState.Failed -> {
                    AppLog.w(TAG, "${platform.displayName} 扫码轮询返回失败：code=${polled.code} ${polled.message}")
                    state = PlatformQrUiState.Failed(
                        I18nCatalog.format(language, "登录失败（{0}）：{1}", polled.code, polled.message),
                        retryable = true,
                    )
                    return@LaunchedEffect
                }
            }
        }
    }

    val canRetry = when (val current = state) {
        is PlatformQrUiState.Failed -> current.retryable
        is PlatformQrUiState.Showing -> current.status == QrStatus.Expired
        PlatformQrUiState.Loading -> false
    }

    DesktopModalDialog(
        onDismissRequest = onDismissRequest,
        title = tr("{0} 扫码登录", platformName),
        subtitle = tr("凭据仅保存在本机，用于解锁更高画质与稳定拉流"),
        width = 420.dp,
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
        confirmButton = if (canRetry) {
            {
                DesktopPrimaryButton(onClick = { attempt += 1 }) {
                    Text(tr("换一张"))
                }
            }
        } else {
            null
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismissRequest) {
                Text(tr("关闭"))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val qrCardShape = RoundedCornerShape(16.dp)
            when (val current = state) {
                PlatformQrUiState.Loading -> {
                    Box(
                        modifier = Modifier
                            .size(QR_SIZE)
                            .clip(qrCardShape)
                            .background(AppleColors.SurfaceElevated)
                            .border(0.8.dp, AppleColors.HairlineBorder, qrCardShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = AppleColors.Accent, strokeWidth = 2.2.dp)
                    }
                    Text(tr("正在生成登录二维码…"), fontSize = 13.sp, color = AppleColors.LabelSecondary)
                }

                is PlatformQrUiState.Showing -> {
                    val borderColor = when (current.status) {
                        QrStatus.Scanned -> StatusColors.Live.copy(alpha = 0.65f)
                        QrStatus.Expired -> StatusColors.Queued.copy(alpha = 0.55f)
                        QrStatus.Waiting -> AppleColors.HairlineBorder
                    }
                    Box(
                        modifier = Modifier
                            .shadow(6.dp, qrCardShape, ambientColor = Color.Black.copy(alpha = 0.08f))
                            .clip(qrCardShape)
                            .background(Color.White)
                            .border(1.dp, borderColor, qrCardShape)
                            .padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier.alpha(if (current.status == QrStatus.Expired) 0.28f else 1f),
                        ) {
                            QrPayloadView(current.ticket.payload)
                        }
                        if (current.status == QrStatus.Expired) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AppleColors.PopoverSurface)
                                    .border(0.8.dp, AppleColors.HairlineBorderLight, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = tr("二维码已过期"),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AppleColors.WarningText,
                                )
                            }
                        }
                    }
                    Text(
                        text = platformQrStatusText(platform, current.status, language),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = when (current.status) {
                            QrStatus.Scanned -> AppleColors.SuccessText
                            QrStatus.Expired -> AppleColors.WarningText
                            QrStatus.Waiting -> AppleColors.LabelPrimary
                        },
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = tr(
                            "1. 打开手机「{0}」App\n2. 点击「扫一扫」扫描上方二维码\n3. 在手机端确认登录后自动生效",
                            platformName,
                        ),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = AppleColors.LabelSecondary,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }

                is PlatformQrUiState.Failed -> {
                    Box(
                        modifier = Modifier
                            .size(QR_SIZE)
                            .clip(qrCardShape)
                            .background(AppleColors.SurfaceElevated)
                            .border(0.8.dp, StatusColors.Error.copy(alpha = 0.30f), qrCardShape)
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = current.message,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = AppleColors.DangerText,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QrPayloadView(payload: QrPayload) {
    when (payload) {
        is QrPayload.Text -> QrTextCanvas(payload.content)
        is QrPayload.ImageBytes -> QrImageBitmapView(payload.bytes)
    }
}

@Composable
private fun QrTextCanvas(text: String) {
    val matrix = remember(text) {
        runCatching { QrCode.encode(text) }.getOrNull()
    }

    if (matrix == null) {
        QrRenderErrorBox()
        return
    }

    Canvas(
        Modifier
            .size(QR_SIZE)
            .background(Color.White),
    ) {
        val modules = matrix.size
        val cell = size.minDimension / (modules + 2 * QUIET_ZONE)
        val origin = cell * QUIET_ZONE

        for (y in 0 until modules) {
            for (x in 0 until modules) {
                if (!matrix[x, y]) continue
                val left = (origin + x * cell).roundToInt().toFloat()
                val top = (origin + y * cell).roundToInt().toFloat()
                val right = (origin + (x + 1) * cell).roundToInt().toFloat()
                val bottom = (origin + (y + 1) * cell).roundToInt().toFloat()
                drawRect(
                    color = Color.Black,
                    topLeft = Offset(left, top),
                    size = Size(right - left, bottom - top),
                )
            }
        }
    }
}

@Composable
private fun QrImageBitmapView(bytes: ByteArray) {
    val bitmap = remember(bytes) {
        runCatching {
            SkiaImage.makeFromEncoded(bytes).use { it.toComposeImageBitmap() }
        }.getOrNull()
    }

    if (bitmap == null) {
        QrRenderErrorBox()
        return
    }

    Image(
        bitmap = bitmap,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        filterQuality = FilterQuality.None,
        modifier = Modifier
            .size(QR_SIZE)
            .background(Color.White)
            .padding(6.dp),
    )
}

@Composable
private fun QrRenderErrorBox() {
    Box(
        modifier = Modifier.size(QR_SIZE).background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        Text(tr("二维码生成失败"), color = AppleColors.DangerText, fontSize = 12.5.sp)
    }
}
