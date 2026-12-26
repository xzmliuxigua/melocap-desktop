package com.liverec.desktop.platform

import com.liverec.desktop.platform.bilibili.BilibiliQrLoginClient
import com.liverec.desktop.platform.douyu.DouyuQrLogin
import com.liverec.desktop.platform.huya.HuyaQrLogin
import com.liverec.desktop.platform.kuaishou.KuaishouQrLogin

/**
 * 单个直播平台的认证能力规格（单一事实源）。
 *
 * - [qrClientFactory] 非空表示支持应用内原生纯 HTTP 扫码登录；
 * - [browserLoginSpec] 非空表示支持拉起独立官方窗口扫码登录并自动回传 Cookie；
 * - [supportsManualCookie] 表示支持手动粘贴 Cookie；
 * - [webLoginUrl] 用于引导用户一键打开官方网页登录页；
 * - [unlocksHigherQuality] 供 `QualityProbe` 统一判断未登录降档是否提示前往系统设置登录。
 */
data class PlatformAuthSpec(
    val platform: PlatformId,
    val qrClientFactory: (() -> QrLoginClient)? = null,
    val browserLoginSpec: BrowserLoginSpec? = null,
    val supportsManualCookie: Boolean = true,
    val webLoginUrl: String,
    val unlocksHigherQuality: Boolean,
    val cookieFieldsHint: String,
) {
    val supportsQrLogin: Boolean get() = qrClientFactory != null
    val supportsBrowserLogin: Boolean get() = browserLoginSpec != null
    val supportsInteractiveQrLogin: Boolean get() = supportsQrLogin || supportsBrowserLogin
}

/**
 * 全平台认证能力注册表（单一事实源）。
 *
 * 展示顺序：`BILIBILI` → `DOUYU` → `KUAISHOU` → `HUYA` → `DOUYIN` → `XIAOHONGSHU`。
 */
object PlatformAuthRegistry {

    val entries: List<PlatformAuthSpec> = listOf(
        PlatformAuthSpec(
            platform = PlatformId.BILIBILI,
            qrClientFactory = { BilibiliQrLoginClient() },
            supportsManualCookie = true,
            webLoginUrl = "https://passport.bilibili.com/login",
            unlocksHigherQuality = true,
            cookieFieldsHint = "SESSDATA",
        ),
        PlatformAuthSpec(
            platform = PlatformId.DOUYU,
            qrClientFactory = { DouyuQrLogin() },
            supportsManualCookie = true,
            webLoginUrl = "https://www.douyu.com/",
            unlocksHigherQuality = true,
            cookieFieldsHint = "acf_auth / acf_uid / dy_did",
        ),
        PlatformAuthSpec(
            platform = PlatformId.KUAISHOU,
            qrClientFactory = { KuaishouQrLogin() },
            supportsManualCookie = true,
            webLoginUrl = "https://live.kuaishou.com/",
            unlocksHigherQuality = true,
            cookieFieldsHint = "kuaishou.live.web_st / passToken",
        ),
        PlatformAuthSpec(
            platform = PlatformId.HUYA,
            qrClientFactory = { HuyaQrLogin() },
            supportsManualCookie = true,
            webLoginUrl = "https://www.huya.com/",
            unlocksHigherQuality = false,
            cookieFieldsHint = "yyuid / udb_biztoken / udb_passdata",
        ),
        PlatformAuthSpec(
            platform = PlatformId.DOUYIN,
            qrClientFactory = null,
            browserLoginSpec = BrowserLoginSpecs.DOUYIN,
            supportsManualCookie = true,
            webLoginUrl = "https://live.douyin.com/",
            unlocksHigherQuality = true,
            cookieFieldsHint = "sessionid / sid_tt / ttwid",
        ),
        PlatformAuthSpec(
            platform = PlatformId.XIAOHONGSHU,
            qrClientFactory = null,
            browserLoginSpec = BrowserLoginSpecs.XIAOHONGSHU,
            supportsManualCookie = true,
            webLoginUrl = "https://www.xiaohongshu.com/",
            unlocksHigherQuality = false,
            cookieFieldsHint = "web_session / a1",
        ),
    )

    private val byPlatform: Map<PlatformId, PlatformAuthSpec> = entries.associateBy { it.platform }

    val supportedPlatforms: Set<PlatformId> = entries.mapTo(LinkedHashSet()) { it.platform }

    val qrSupportedPlatforms: Set<PlatformId> =
        entries.filter { it.supportsQrLogin }.mapTo(LinkedHashSet()) { it.platform }

    val browserLoginSupportedPlatforms: Set<PlatformId> =
        entries.filter { it.supportsBrowserLogin }.mapTo(LinkedHashSet()) { it.platform }

    val interactiveQrSupportedPlatforms: Set<PlatformId> =
        entries.filter { it.supportsInteractiveQrLogin }.mapTo(LinkedHashSet()) { it.platform }

    val qualityUnlockPlatforms: Set<PlatformId> =
        entries.filter { it.unlocksHigherQuality }.mapTo(LinkedHashSet()) { it.platform }

    fun specOf(platform: PlatformId): PlatformAuthSpec? = byPlatform[platform]
}
