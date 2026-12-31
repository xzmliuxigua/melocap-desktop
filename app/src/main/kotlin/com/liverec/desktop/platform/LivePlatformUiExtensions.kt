package com.liverec.desktop.platform

import com.liverec.desktop.ui.i18n.MonitorStrings

fun PlatformId.localizedName(ms: MonitorStrings): String = ms.platformNames[this] ?: displayName

fun PlatformId.localizedShortBadge(ms: MonitorStrings): String = ms.platformShortBadges[this] ?: localizedName(ms)

fun PlatformId.localizedRoomPlaceholder(ms: MonitorStrings): String = ms.platformPlaceholders[this].orEmpty()
