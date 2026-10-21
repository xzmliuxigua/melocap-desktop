package com.liverec.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.QrCode
import com.liverec.desktop.core.QrMatrix
import com.liverec.desktop.platform.bilibili.*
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

internal fun qrStatusText(status: QrStatus): String = when (status) {
    QrStatus.Waiting -> "等待扫描中，请打开哔哩哔哩手机客户端扫一扫"
    QrStatus.Scanned -> "已扫描成功！请在手机端点击「确认登录」"
    QrStatus.Expired -> "该二维码已过期，请点击下方「换一张」刷新"
}

@Composable
fun BilibiliQrDialog(
    onDismissRequest: () -> Unit,
    onSuccess: (String) -> Unit,
) {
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
            state = QrLoginUiState.Failed("申请二维码失败：${e.message ?: "网络异常"}", retryable = true)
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
                    state = QrLoginUiState.Failed("网络轮询异常：${e.message ?: "连接超时"}", retryable = true)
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
                        state = QrLoginUiState.Failed("登录确认成功，但未解析到 SESSDATA 凭据，请重试。", retryable = true)
                    } else {
                        onSuccess(cookie)
                    }
                    return@LaunchedEffect
                }
                is QrPollState.Failed -> {
                    AppLog.w(TAG, "扫码轮询返回失败：code=${polled.code} ${polled.message}")
                    state = QrLoginUiState.Failed("登录失败（${polled.code}）：${polled.message}", retryable = true)
                    return@LaunchedEffect
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("哔哩哔哩 扫码登录") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (val current = state) {
                    QrLoginUiState.Loading -> {
                        Box(
                            modifier = Modifier.size(QR_SIZE),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                        Text("正在生成登录二维码…", style = MaterialTheme.typography.bodyMedium)
                    }

                    is QrLoginUiState.Showing -> {
                        QrCanvas(current.ticket.url)
                        Text(
                            text = qrStatusText(current.status),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = "操作步骤：\n1. 打开手机「哔哩哔哩」App\n2. 点击右上角「扫一扫」\n3. 对准屏幕扫描并确认登录",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Start,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                    }

                    is QrLoginUiState.Failed -> {
                        Box(
                            modifier = Modifier.size(QR_SIZE),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = current.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            val canRetry = when (val current = state) {
                is QrLoginUiState.Failed -> current.retryable
                is QrLoginUiState.Showing -> current.status == QrStatus.Expired
                QrLoginUiState.Loading -> false
            }
            if (canRetry) {
                Button(onClick = { attempt += 1 }) {
                    Text("换一张")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text("关闭")
            }
        },
    )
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
            Text("二维码生成失败", color = Color.Red)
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
