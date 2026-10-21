package com.liverec.desktop.platform

import com.liverec.desktop.platform.bilibili.BilibiliPlatform
import com.liverec.desktop.platform.douyin.DouyinPlatform
import com.liverec.desktop.platform.douyu.DouyuPlatform
import com.liverec.desktop.platform.huya.HuyaPlatform
import com.liverec.desktop.platform.kuaishou.KuaishouPlatform

/**
 * 平台实现的注册表。
 */
object Platforms {

    private val bilibili: LivePlatform by lazy { BilibiliPlatform() }
    private val huya: LivePlatform by lazy { HuyaPlatform() }
    private val douyu: LivePlatform by lazy { DouyuPlatform() }
    private val kuaishou: LivePlatform by lazy { KuaishouPlatform() }
    private val douyin: LivePlatform by lazy { DouyinPlatform() }

    val available: List<PlatformId> = listOf(
        PlatformId.BILIBILI,
        PlatformId.HUYA,
        PlatformId.DOUYU,
        PlatformId.KUAISHOU,
        PlatformId.DOUYIN,
    )

    val retired: Set<PlatformId> = emptySet()

    fun get(id: PlatformId): LivePlatform = when (id) {
        PlatformId.BILIBILI -> bilibili
        PlatformId.HUYA -> huya
        PlatformId.DOUYU -> douyu
        PlatformId.KUAISHOU -> kuaishou
        PlatformId.DOUYIN -> douyin
    }
}
