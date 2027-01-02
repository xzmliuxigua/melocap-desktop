package com.liverec.desktop.editing

import java.util.Locale

/** 内置剪辑音效分类。 */
enum class SfxCategory(val key: String, val labelZh: String) {
    TRANSITION("transition", "转场"),
    ALERT("alert", "提示"),
    VARIETY("variety", "综艺高能"),
    IMPACT("impact", "冲击科技");

    companion object {
        fun fromKey(key: String?): SfxCategory? {
            val clean = key?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull {
                it.key.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            }
        }
    }
}

/** 单个内置程序化音效的目录条目。 */
data class BuiltInSfxItem(
    val id: String,
    val nameZh: String,
    val category: SfxCategory,
    val durationMillis: Long,
    val descriptionZh: String,
)

/**
 * 剪辑专区内置免费音效库目录（14 款全程序化 48kHz 立体声合成，零外置版权依赖、安装包零膨胀）。
 */
object BuiltInSfxCatalog {

    val all: List<BuiltInSfxItem> = listOf(
        // ── 转场 ──
        BuiltInSfxItem(
            id = "whoosh_fast",
            nameZh = "疾风转场",
            category = SfxCategory.TRANSITION,
            durationMillis = 420L,
            descriptionZh = "轻快干脆的高速扫风声，适合快切与镜头衔接",
        ),
        BuiltInSfxItem(
            id = "whoosh_deep",
            nameZh = "低沉呼啸",
            category = SfxCategory.TRANSITION,
            durationMillis = 720L,
            descriptionZh = "富有空气感与低频推进的电影感转场扫风",
        ),
        BuiltInSfxItem(
            id = "riser_sweep",
            nameZh = "高能蓄力",
            category = SfxCategory.TRANSITION,
            durationMillis = 1_200L,
            descriptionZh = "由低到高逐层推升的蓄力扫频，适合名场面高潮前奏",
        ),
        BuiltInSfxItem(
            id = "swipe_flip",
            nameZh = "翻页滑过",
            category = SfxCategory.TRANSITION,
            durationMillis = 260L,
            descriptionZh = "灵动利落的卡片翻页与划屏转场声",
        ),

        // ── 提示 ──
        BuiltInSfxItem(
            id = "ding_dong",
            nameZh = "清脆叮咚",
            category = SfxCategory.ALERT,
            durationMillis = 680L,
            descriptionZh = "经典双音阶清透叮咚，适合重点标注与标题出现",
        ),
        BuiltInSfxItem(
            id = "chime_sparkle",
            nameZh = "星光闪烁",
            category = SfxCategory.ALERT,
            durationMillis = 850L,
            descriptionZh = "清亮竖琴分解和弦，适合闪光、高光与惊喜瞬间",
        ),
        BuiltInSfxItem(
            id = "pop_bubble",
            nameZh = "气泡啵声",
            category = SfxCategory.ALERT,
            durationMillis = 180L,
            descriptionZh = "Q 弹轻快的泡泡弹出音，适合贴纸、花字与气泡字幕",
        ),
        BuiltInSfxItem(
            id = "ui_click",
            nameZh = "清脆按键",
            category = SfxCategory.ALERT,
            durationMillis = 95L,
            descriptionZh = "干净利落的机械微动点击音，适合操作演示与节拍点缀",
        ),
        BuiltInSfxItem(
            id = "alert_siren",
            nameZh = "高能警报",
            category = SfxCategory.ALERT,
            durationMillis = 900L,
            descriptionZh = "双脉冲警示音，适合整活翻车或高能预警提示",
        ),

        // ── 综艺高能 ──
        BuiltInSfxItem(
            id = "wooden_fish",
            nameZh = "功德木鱼",
            category = SfxCategory.VARIETY,
            durationMillis = 320L,
            descriptionZh = "圆润清越的木鱼敲击声，适合弹幕玩梗与名场面打卡",
        ),
        BuiltInSfxItem(
            id = "comedy_boing",
            nameZh = "弹跳滑稽",
            category = SfxCategory.VARIETY,
            durationMillis = 580L,
            descriptionZh = "俏皮弹簧颤音，适合搞笑整活与颜艺放大瞬间",
        ),
        BuiltInSfxItem(
            id = "rimshot_hit",
            nameZh = "冷笑话鼓点",
            category = SfxCategory.VARIETY,
            durationMillis = 780L,
            descriptionZh = "经典咚哒嚓三连综艺鼓点，适合抖包袱与吐槽收尾",
        ),

        // ── 冲击科技 ──
        BuiltInSfxItem(
            id = "glitch_zap",
            nameZh = "故障电弧",
            category = SfxCategory.IMPACT,
            durationMillis = 360L,
            descriptionZh = "短促犀利的电流故障切换声，适合赛博卡点与故障转场",
        ),
        BuiltInSfxItem(
            id = "impact_boom",
            nameZh = "重低音冲击",
            category = SfxCategory.IMPACT,
            durationMillis = 1_100L,
            descriptionZh = "饱满下潜的电影级低频重击，适合大字标题与震撼入场",
        ),
    )

    private val byId: Map<String, BuiltInSfxItem> = all.associateBy { it.id }

    fun findById(id: String?): BuiltInSfxItem? {
        val clean = id?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        return byId[clean]
    }

    fun byCategory(category: SfxCategory): List<BuiltInSfxItem> =
        all.filter { it.category == category }
}
