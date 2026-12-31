package com.liverec.desktop.platform

import com.liverec.desktop.platform.bilibili.BilibiliPlatform
import com.liverec.desktop.platform.channels.ChannelsPlatform
import com.liverec.desktop.platform.douyin.DouyinPlatform
import com.liverec.desktop.platform.douyu.DouyuPlatform
import com.liverec.desktop.platform.huya.HuyaPlatform
import com.liverec.desktop.platform.kuaishou.KuaishouPlatform
import com.liverec.desktop.platform.missevan.MissevanPlatform
import com.liverec.desktop.platform.pocket48.Pocket48Platform
import com.liverec.desktop.platform.xiaohongshu.XiaohongshuPlatform

/**
 * 平台实现的注册表。
 */
object Platforms {

    private val bilibili: LivePlatform by lazy { BilibiliPlatform() }
    private val huya: LivePlatform by lazy { HuyaPlatform() }
    private val douyu: LivePlatform by lazy { DouyuPlatform() }
    private val kuaishou: LivePlatform by lazy { KuaishouPlatform() }
    private val douyin: LivePlatform by lazy { DouyinPlatform() }
    private val xiaohongshu: LivePlatform by lazy { XiaohongshuPlatform() }
    private val channels: LivePlatform by lazy { ChannelsPlatform() }
    private val missevan: LivePlatform by lazy { MissevanPlatform() }
    private val pocket48: LivePlatform by lazy { Pocket48Platform() }

    val available: List<PlatformId> = listOf(
        PlatformId.BILIBILI,
        PlatformId.DOUYIN,
        PlatformId.KUAISHOU,
        PlatformId.HUYA,
        PlatformId.DOUYU,
        PlatformId.XIAOHONGSHU,
        PlatformId.CHANNELS,
        PlatformId.MISSEVAN,
        PlatformId.POCKET48,
    )

    val retired: Set<PlatformId> = emptySet()

    fun get(id: PlatformId): LivePlatform = when (id) {
        PlatformId.BILIBILI -> bilibili
        PlatformId.HUYA -> huya
        PlatformId.DOUYU -> douyu
        PlatformId.KUAISHOU -> kuaishou
        PlatformId.DOUYIN -> douyin
        PlatformId.XIAOHONGSHU -> xiaohongshu
        PlatformId.CHANNELS -> channels
        PlatformId.MISSEVAN -> missevan
        PlatformId.POCKET48 -> pocket48
    }
}
