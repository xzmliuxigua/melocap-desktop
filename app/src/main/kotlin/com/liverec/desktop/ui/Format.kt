package com.liverec.desktop.ui

import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Format {

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var digitGroups = 0
        var temp = bytes.toDouble()
        while (temp >= 1024.0 && digitGroups < units.size - 1) {
            temp /= 1024.0
            digitGroups++
        }
        return DecimalFormat("#,##0.#").format(temp) + " " + units[digitGroups]
    }

    fun formatBitrate(bps: Long): String {
        if (bps <= 0) return "0 kbps"
        val kbps = bps / 1000.0
        return if (kbps >= 1000.0) {
            val mbps = kbps / 1000.0
            DecimalFormat("#,##0.0").format(mbps) + " Mbps"
        } else {
            DecimalFormat("#,##0").format(kbps) + " kbps"
        }
    }

    fun formatDuration(millis: Long, language: AppLanguage = AppLanguage.ZH_CN): String {
        val seconds = (millis / 1000).coerceAtLeast(0L)
        return when {
            seconds >= 3600 -> I18nCatalog.format(language, "{0} 小时 {1} 分", seconds / 3600, (seconds % 3600) / 60)
            seconds >= 60 -> I18nCatalog.format(language, "{0} 分 {1} 秒", seconds / 60, seconds % 60)
            else -> I18nCatalog.format(language, "{0} 秒", seconds)
        }
    }

    fun formatClock(millis: Long): String {
        val totalSeconds = (millis / 1000).coerceAtLeast(0L)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return "%02d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
    }

    fun formatTimestamp(epochMillis: Long): String {
        if (epochMillis <= 0) return "-"
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(epochMillis))
    }

    fun formatShortDate(epochMillis: Long): String {
        if (epochMillis <= 0) return "-"
        return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMillis))
    }
}
