package com.liverec.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.QrCode
import com.liverec.desktop.platform.bilibili.*
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val TAG = "BilibiliQrDialog"
private const val QUIET_ZONE = 4
private val QR_SIZE = 220.dp
private const val MAX_POLL_FAILURES = 3

internal sealed interface QrLoginUiState {
    data object Loading : QrLoginUiState
    data class Showing(val ticket: QrTicket, val status: QrStatus) : QrLoginUiState
    data class Failed(val message: String, val retryable: Boolean) : QrLoginUiState
}

internal enum class QrStatus { Waiting, Scanned, Expired }

internal fun qrStatusText(status: QrStatus, language: AppLanguage = AppLanguage.ZH_CN): String = when (status) {
    QrStatus.Waiting -> I18nCatalog.tr(language, "等待扫描中，请打开哔哩哔哩手机客户端扫一扫")
    QrStatus.Scanned -> I18nCatalog.tr(language, "已扫描成功！请在手机端点击「确认登录」")
    QrStatus.Expired -> I18nCatalog.tr(language, "该二维码已过期，请点击下方「换一张」刷新")
}

@Composable
fun BilibiliQrDialog(
    onDismissRequest: () -> Unit,
    onSuccess: (String) -> Unit,
) {
    val language = LocalAppLanguage.current
    val login = remember { BilibiliQrLogin() }
    var attempt by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<QrLoginUiState>(QrLoginUiState.Loading) }

    LaunchedEffect(attempt) {
        state = QrLoginUiState.Loading

        val ticket = try {
            login.generate()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "申请二维码失败：${e.message}")
            state = QrLoginUiState.Failed(
                I18nCatalog.format(language, "申请二维码失败：{0}", e.message ?: I18nCatalog.tr(language, "网络异常")),
                retryable = true,
            )
            return@LaunchedEffect
        }
        state = QrLoginUiState.Showing(ticket, QrStatus.Waiting)

        var failures = 0
        while (true) {
            delay(POLL_INTERVAL_MILLIS)
            val outcome = try {
                login.poll(ticket.key).also { failures = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (++failures >= MAX_POLL_FAILURES) {
                    AppLog.w(TAG, "轮询连续失败 $failures 次，已停止：${e.message}")
                    state = QrLoginUiState.Failed(
                        I18nCatalog.format(language, "网络轮询异常：{0}", e.message ?: I18nCatalog.tr(language, "连接超时")),
                        retryable = true,
                    )
                    return@LaunchedEffect
                }
                continue
            }

            when (val polled = outcome.state) {
                QrPollState.Waiting -> state = QrLoginUiState.Showing(ticket, QrStatus.Waiting)
                QrPollState.Scanned -> state = QrLoginUiState.Showing(ticket, QrStatus.Scanned)
                QrPollState.Expired -> {
                    state = QrLoginUiState.Showing(ticket, QrStatus.Expired)
                    return@LaunchedEffect
                }
                QrPollState.Confirmed -> {
                    val cookie = outcome.cookie
                    if (cookie == null) {
                        AppLog.w(TAG, "扫码确认了，但响应头里没有 SESSDATA")
                        state = QrLoginUiState.Failed(
                            I18nCatalog.tr(language, "登录确认成功，但未解析到 SESSDATA 凭据，请重试。"),
                            retryable = true,
                        )
                    } else {
                        onSuccess(cookie)
                    }
                    return@LaunchedEffect
                }
                is QrPollState.Failed -> {
                    AppLog.w(TAG, "扫码轮询返回失败：code=${polled.code} ${polled.message}")
                    state = QrLoginUiState.Failed(
                        I18nCatalog.format(language, "登录失败（{0}）：{1}", polled.code, polled.message),
                        retryable = true,
                    )
                    return@LaunchedEffect
                }
            }
        }
    }

    val canRetry = when (val current = state) {
        is QrLoginUiState.Failed -> current.retryable
        is QrLoginUiState.Showing -> current.status == QrStatus.Expired
        QrLoginUiState.Loading -> false
    }

    DesktopModalDialog(
        onDismissRequest = onDismissRequest,
        title = tr("哔哩哔哩 扫码登录"),
        subtitle = tr("仅本地读取 SESSDATA 用于解锁原画质与弹幕抓流"),
        width = 400.dp,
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
                QrLoginUiState.Loading -> {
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

                is QrLoginUiState.Showing -> {
                    Box(
                        modifier = Modifier
                            .shadow(6.dp, qrCardShape, ambientColor = Color.Black.copy(alpha = 0.08f))
                            .clip(qrCardShape)
                            .background(Color.White)
                            .border(0.8.dp, AppleColors.HairlineBorder, qrCardShape)
                            .padding(8.dp),
                    ) {
                        QrCanvas(current.ticket.url)
                    }
                    Text(
                        text = qrStatusText(current.status, language),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelPrimary,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = tr("1. 打开手机「哔哩哔哩」App\n2. 点击右上角「扫一扫」\n3. 对准屏幕扫描并确认登录"),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = AppleColors.LabelSecondary,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }

                is QrLoginUiState.Failed -> {
                    Box(
                        modifier = Modifier
                            .size(QR_SIZE)
                            .clip(qrCardShape)
                            .background(AppleColors.SurfaceElevated)
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = current.message,
                            fontSize = 12.5.sp,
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
private fun QrCanvas(text: String) {
    val matrix = remember(text) {
        runCatching { QrCode.encode(text) }.getOrNull()
    }

    if (matrix == null) {
        Box(
            modifier = Modifier.size(QR_SIZE).background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            Text(tr("二维码生成失败"), color = Color.Red)
        }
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
