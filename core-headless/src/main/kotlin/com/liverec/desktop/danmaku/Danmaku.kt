package com.liverec.desktop.danmaku

import com.liverec.desktop.danmaku.bilibili.BilibiliDanmaku
import com.liverec.desktop.danmaku.douyin.DouyinDanmaku
import com.liverec.desktop.danmaku.douyu.DouyuDanmaku
import com.liverec.desktop.danmaku.huya.HuyaDanmaku
import com.liverec.desktop.danmaku.kuaishou.KuaishouDanmaku
import com.liverec.desktop.platform.PlatformId

/**
 * 弹幕种类。只做这五种，覆盖各平台的最基础能力。
 */
enum class DanmakuKind(val key: String) {
    CHAT("chat"),
    GIFT("gift"),
    SUPER_CHAT("sc"),
    MEMBER("member"),
    OTHER("other");

    companion object {
        fun fromKey(key: String): DanmakuKind = entries.firstOrNull { it.key == key } ?: OTHER
    }
}

/**
 * 一个表情包图的元数据。
 *
 * @param url 图片的绝对地址
 * @param descript 降级画文字时的文字（如 `[大笑]`）。
 *   实测 7 个样本里 `descript` 和 token 完全一致，但留着它能兜住「某天不一致」的场景
 */
data class EmoteSpec(
    val url: String,
    val descript: String,
)

/** 礼物的原始计价与展示信息；缺省字段兼容历史 JSONL 和其他平台。 */
data class GiftMeta(
    val sourcePlatform: String = "",
    val giftId: Int = 0,
    val giftName: String = "",
    val count: Int = 1,
    val coinType: String = "",
    val totalCoin: Int = 0,
    val comboId: String? = null,
    val iconUrl: String? = null,
    val guardLevel: Int = 0,
    val blindBoxName: String? = null,
    val blindBoxPriceCoin: Int = 0,
) {
    val isPaidGold: Boolean
        get() = coinType.equals("gold", ignoreCase = true) || (coinType.isEmpty() && totalCoin > 0)

    val priceYuan: Double
        get() = if (totalCoin > 0 && !coinType.equals("silver", ignoreCase = true)) totalCoin / 1000.0 else 0.0
}

/**
 * 一条统一格式的弹幕。
 *
 * ## 为什么基准是「视频放到哪儿了」，而不是「开录到现在过了多久」
 *
 * [atMillis] 的含义是：**这条弹幕应该落在视频的第几毫秒**。
 *
 * 假定录制 00:00 开录、00:05 断流了 3 秒、00:10 来了条弹幕：
 * - 墙钟偏移是 10 秒；
 * - **视频里的时间戳是 7 秒**（断流那 3 秒没有产生任何帧，视频播放到 7 秒主播就在说这句话）。
 *
 * 用墙钟的话，断流累积几十秒之后弹幕会**整体往后飘** —— 主播嘴动完了几十秒，
 * 弹幕才慢悠悠飘出来。拿 [atMillis] 对齐视频输出时间轴（`positionMillis()`），
 * 断流再多次也不会产生漂移。
 */
data class DanmakuItem(
    val atMillis: Long,
    val text: String,
    val user: String,
    val uid: Long,
    val kind: DanmakuKind = DanmakuKind.CHAT,
    val medalName: String? = null,
    val medalLevel: Int = 0,
    val price: Int = 0,
    val emotes: Map<String, EmoteSpec> = emptyMap(),
    val holdMillis: Long = 0L,
    val gift: GiftMeta? = null,
    val userFaceUrl: String? = null,
) {
    companion object {
        /** 平台报文未携带礼物价格（如斗鱼/快手）；与「明确为 0 元的免费银瓜子礼物」区分。 */
        const val PRICE_UNKNOWN = -1
    }
}

/** 统一使用金瓜子精度计价；旧记录只有整数元时回退，未知价/免费礼物为零。 */
fun DanmakuItem.effectivePriceCoin(): Long {
    val meta = gift
    return when {
        meta != null && !meta.coinType.equals("silver", ignoreCase = true) && meta.totalCoin > 0 ->
            meta.totalCoin.toLong()
        price > 0 -> price * 1000L
        else -> 0L
    }
}

fun DanmakuItem.effectivePriceYuan(): Double = effectivePriceCoin() / 1000.0

/** 新记录以明确来源为准；历史礼物以价格或会话平台兜底，不把其他平台免费礼物当 B站横幅。 */
fun DanmakuItem.isGiftBannerEvent(sessionPlatform: PlatformId? = null): Boolean {
    val meta = gift
    return when {
        meta != null -> meta.sourcePlatform.equals("bilibili", ignoreCase = true)
        kind == DanmakuKind.MEMBER -> true
        kind == DanmakuKind.GIFT -> price > 0 || sessionPlatform == PlatformId.BILIBILI
        else -> false
    }
}

fun DanmakuItem.isScrollingDanmaku(sessionPlatform: PlatformId? = null): Boolean =
    kind != DanmakuKind.SUPER_CHAT && !isGiftBannerEvent(sessionPlatform)

fun DanmakuItem.giftIconUrl(): String? = gift?.iconUrl?.takeIf { it.isNotBlank() }

/**
 * 弹幕精简去重算法：在指定滑动窗口（默认 3 秒）内将连续相同的弹幕合并折叠为一条，
 * 并标记折叠次数（例如 "666 (x15)"），既避免同屏严重遮挡，又保留了密集度信息。
 */
fun collapseDuplicateDanmaku(
    items: List<DanmakuItem>,
    windowMillis: Long = 3000L,
): List<DanmakuItem> {
    if (items.isEmpty()) return emptyList()
    val result = mutableListOf<DanmakuItem>()
    // 分组键同时包含正文与表情签名：避免纯文字「害怕」与大表情「害怕」错误折叠成纯文字或错图
    val openGroups = LinkedHashMap<Pair<String, String>, MutableList<DanmakuItem>>()

    fun emoteSignature(emotes: Map<String, EmoteSpec>): String {
        if (emotes.isEmpty()) return ""
        if (emotes.size == 1) {
            val e = emotes.entries.first()
            return "${e.key}=${e.value.url}"
        }
        return emotes.entries
            .sortedBy { it.key }
            .joinToString("\u0000") { "${it.key}=${it.value.url}" }
    }

    fun emitGroup(group: List<DanmakuItem>) {
        val first = group.first()
        val count = group.size
        result.add(
            if (count > 1) first.copy(text = "${first.text} (x$count)")
            else first,
        )
    }

    fun flushExpired(nowMillis: Long) {
        val iter = openGroups.entries.iterator()
        while (iter.hasNext()) {
            val group = iter.next().value
            if (nowMillis - group.first().atMillis > windowMillis) {
                emitGroup(group)
                iter.remove()
            }
        }
    }

    fun flushAll() {
        openGroups.values.forEach(::emitGroup)
        openGroups.clear()
    }

    for (item in items) {
        flushExpired(item.atMillis)

        // 醒目留言与付费打赏等特殊事件一律豁免折叠，原样完整呈现
        if (item.kind != DanmakuKind.CHAT) {
            flushAll()
            result.add(item)
            continue
        }

        val groupKey = item.text to emoteSignature(item.emotes)
        val existing = openGroups[groupKey]
        if (existing != null) {
            existing.add(item)
        } else {
            openGroups[groupKey] = mutableListOf(item)
        }
    }
    flushAll()
    return result
}

/**
 * 弹幕抓取客户端统一契约。每个平台各自实现。
 *
 * [run] 是挂起函数，调用方在独立的协程里起它，被取消时负责优雅断开底层连接。
 */
interface DanmakuClient {
    val id: PlatformId

    /**
     * 开始抓取。持续运行直到协程被取消、或者抛出不可恢复的异常。
     *
     * @param roomId 房间号
     * @param onItem 收到一条可用弹幕的回调。**调用方保证线程安全**（通常直接调 DanmakuStore.append）
     */
    suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit)
}

/**
 * 造一个平台的弹幕客户端。
 */
object DanmakuClients {

    fun supports(platform: PlatformId): Boolean = when (platform) {
        PlatformId.BILIBILI,
        PlatformId.HUYA,
        PlatformId.DOUYU,
        PlatformId.DOUYIN,
        PlatformId.KUAISHOU,
        -> true
        else -> false
    }

    fun create(platform: PlatformId, positionMillis: () -> Long): DanmakuClient? = when (platform) {
        PlatformId.BILIBILI -> BilibiliDanmaku(positionMillis)
        PlatformId.HUYA -> HuyaDanmaku(positionMillis)
        PlatformId.DOUYU -> DouyuDanmaku(positionMillis)
        PlatformId.DOUYIN -> DouyinDanmaku(positionMillis)
        PlatformId.KUAISHOU -> KuaishouDanmaku(positionMillis)
        else -> null
    }
}

/**
 * 确定性的不可用：房间号根本不存在、协议改动无法解析、平台明确拒绝等。
 *
 * 重试没有意义，重连循环碰到它应该**立刻放弃**，不再退避重连。
 */
class DanmakuUnavailableException(message: String) : java.io.IOException(message)
