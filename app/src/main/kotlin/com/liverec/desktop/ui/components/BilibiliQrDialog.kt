package com.liverec.desktop.ui.components

import androidx.compose.runtime.Composable
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.bilibili.QrTicket
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog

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

/**
 * B站 扫码登录弹窗（保留向后兼容入口，内部委托给通用 [PlatformQrLoginDialog]）。
 */
@Composable
fun BilibiliQrDialog(
    onDismissRequest: () -> Unit,
    onSuccess: (String) -> Unit,
    onSwitchToManualCookie: (() -> Unit)? = null,
) {
    PlatformQrLoginDialog(
        platform = PlatformId.BILIBILI,
        onDismissRequest = onDismissRequest,
        onSuccess = onSuccess,
        onSwitchToManualCookie = onSwitchToManualCookie,
    )
}
