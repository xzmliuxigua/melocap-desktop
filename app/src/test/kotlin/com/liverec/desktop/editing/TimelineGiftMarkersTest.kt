package com.liverec.desktop.editing

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.screens.editorExportSegmentsForRange
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineGiftMarkersTest {
    private val biliDir = File("C:/fake/bilibili")
    private val douyuDir = File("C:/fake/douyu")

    private fun video(ref: String, start: Long, end: Long) = ClipSegment.Video(
        source = ClipSource.session(ref),
        range = ClipRange(start, end),
    )

    private fun gift(at: Long, name: String = "礼物", price: Int = 10) = DanmakuItem(
        atMillis = at,
        text = name,
        user = "观众",
        uid = at + 1L,
        kind = DanmakuKind.GIFT,
        price = price,
    )

    @Test
    fun `单场裁剪段按入点偏移并丢弃区间外事件`() {
        val segments = listOf(video("bili", 10_000L, 20_000L))
        val items = listOf(gift(9_999L), gift(12_500L), gift(20_000L))

        val markers = projectGiftMarkers(
            segments = segments,
            totalDurationMillis = 10_000L,
            sessionDirOf = { biliDir },
            reader = { items },
            platformOf = { PlatformId.BILIBILI },
        )

        assertEquals(1, markers.size)
        assertEquals(2_500L, markers.single().atMillis)
        assertEquals(10_000L, markers.single().clipEndMs)
    }

    @Test
    fun `完整弹幕投影按倍速跳过已删中间分段并衔接下一场`() {
        val first = gift(3_000L, "首段礼物").copy(holdMillis = 6_000L)
        val last = gift(11_000L, "末段礼物")
        val next = gift(2_000L, "下一场礼物")
        val material = ClipMaterial(
            listOf(
                MaterialPart(File(biliDir, "seg_000.flv"), 0L, 4_000L),
                MaterialPart(File(biliDir, "seg_001.flv"), 7_000L, 7_000L),
                MaterialPart(File(biliDir, "seg_002.flv"), 10_000L, 16_000L),
            ),
        )
        val projected = projectDanmakuItems(
            segments = listOf(
                ClipSegment.Still(ClipSource.file("media/title.png"), 1_000L),
                video("bili", 2_000L, 14_000L).copy(speed = 2f),
                video("douyu", 0L, 4_000L).copy(speed = 2f),
            ),
            sessionDirOf = { source -> if (source.ref == "bili") biliDir else douyuDir },
            reader = { dir ->
                if (dir == biliDir) listOf(first, gift(7_000L, "已删分段礼物"), last) else listOf(next)
            },
            materialOf = { source -> if (source.ref == "bili") material else null },
        )

        assertEquals(
            listOf(first.copy(atMillis = 1_500L), last.copy(atMillis = 2_500L), next.copy(atMillis = 5_000L)),
            projected,
        )
    }

    @Test
    fun `礼物高光按有效分段压缩空洞并对齐后续片段`() {
        val tailDir = File(biliDir, "tail")
        val material = ClipMaterial(
            listOf(
                MaterialPart(File(biliDir, "seg_000.flv"), 0L, 4_000L),
                MaterialPart(File(biliDir, "seg_002.flv"), 10_000L, 16_000L),
            ),
        )
        val markers = projectGiftMarkers(
            segments = listOf(
                ClipSegment.Still(ClipSource.file("media/title.png"), 1_000L),
                video("bili", 2_000L, 14_000L).copy(speed = 2f),
                video("bili", 4_000L, 10_000L).copy(speed = 2f),
                video("bili-tail", 0L, 2_000L),
            ),
            totalDurationMillis = 6_000L,
            sessionDirOf = { source -> if (source.ref == "bili") biliDir else tailDir },
            reader = { dir ->
                if (dir == biliDir) {
                    listOf(gift(3_000L, "首段礼物"), gift(7_000L, "已删分段礼物"), gift(11_000L, "末段礼物"))
                } else {
                    listOf(gift(1_000L, "下一场礼物"))
                }
            },
            platformOf = { PlatformId.BILIBILI },
            mergeWindowMs = 0L,
            preRollMs = 500L,
            postRollMs = 1_000L,
            materialOf = { source -> if (source.ref == "bili") material else null },
        )

        assertEquals(listOf(1_500L, 2_500L, 5_000L), markers.map { it.atMillis })
        assertEquals(listOf(1_000L, 2_000L, 4_500L), markers.map { it.clipStartMs })
        assertEquals(listOf(2_500L, 3_500L, 6_000L), markers.map { it.clipEndMs })
        assertEquals(listOf(1, 1, 1), markers.map { it.eventCount })
        assertEquals(30.0, markers.sumOf { it.totalYuan }, 0.001)
    }

    @Test
    fun `多场混剪只保留B站高能不把斗鱼礼物误标`() {
        val segments = listOf(
            video("bili", 0L, 10_000L),
            video("douyu", 0L, 10_000L),
        )
        val markers = projectGiftMarkers(
            segments = segments,
            totalDurationMillis = 20_000L,
            sessionDirOf = { source -> if (source.ref == "bili") biliDir else douyuDir },
            reader = { dir -> if (dir == biliDir) listOf(gift(2_000L, "旧录像礼物")) else listOf(gift(4_000L, "斗鱼普通礼物", 500)) },
            platformOf = { dir -> if (dir == biliDir) PlatformId.BILIBILI else PlatformId.DOUYU },
        )

        assertEquals(1, markers.size)
        assertEquals(2_000L, markers.single().atMillis)
        assertTrue(markers.single().title.contains("旧录像礼物"))
    }

    @Test
    fun `跨段拼接的八秒窗口聚合并把推荐范围夹紧到项目时长`() {
        val segments = listOf(
            video("bili", 0L, 5_000L),
            video("bili", 10_000L, 15_000L),
        )
        val sourceItems = listOf(gift(4_000L), gift(12_500L), gift(14_000L))
        val markers = projectGiftMarkers(
            segments = segments,
            totalDurationMillis = 10_000L,
            sessionDirOf = { biliDir },
            reader = { sourceItems },
            platformOf = { PlatformId.BILIBILI },
            preRollMs = 1_000L,
            postRollMs = 2_000L,
        )

        val marker = markers.single()
        // 源事件经片段偏移后为 4s、7.5s、9s；三者处于同一 8 秒高能窗口。
        assertEquals(4_000L, marker.atMillis)
        assertEquals(3, marker.eventCount)
        assertEquals(30.0, marker.totalYuan, 0.001)
        assertEquals(3_000L, marker.clipStartMs)
        assertEquals(10_000L, marker.clipEndMs)
    }

    @Test
    fun `高光推荐区间只创建导出片段快照不改原草稿`() {
        val segments = listOf(
            video("bili", 0L, 10_000L),
            video("bili", 100_000L, 110_000L),
            video("bili", 200_000L, 210_000L),
        )
        val original = segments.toList()
        val markers = projectGiftMarkers(
            segments = segments,
            totalDurationMillis = 30_000L,
            sessionDirOf = { biliDir },
            reader = { listOf(gift(105_000L)) },
            platformOf = { PlatformId.BILIBILI },
            preRollMs = 2_000L,
            postRollMs = 3_000L,
        )
        val marker = markers.single()

        val exportSegments = editorExportSegmentsForRange(segments, marker.clipStartMs, marker.clipEndMs)

        assertEquals(13_000L, marker.clipStartMs)
        assertEquals(18_000L, marker.clipEndMs)
        assertEquals(1, exportSegments.size)
        assertEquals(5_000L, exportSegments.sumOf { it.durationMillis })
        assertEquals(ClipRange(103_000L, 108_000L), (exportSegments.single() as ClipSegment.Video).range)
        assertEquals(original, segments)
    }

    @Test
    fun `大航海和醒目留言也进入B站高能窗口`() {
        val member = DanmakuItem(
            atMillis = 1_000L,
            text = "舰长",
            user = "观众甲",
            uid = 1L,
            kind = DanmakuKind.MEMBER,
            gift = GiftMeta(sourcePlatform = "bilibili", totalCoin = 199_000, guardLevel = 3),
        )
        val superChat = DanmakuItem(
            atMillis = 2_000L,
            text = "支持主播",
            user = "观众乙",
            uid = 2L,
            kind = DanmakuKind.SUPER_CHAT,
            price = 50,
            gift = GiftMeta(sourcePlatform = "bilibili", totalCoin = 50_000),
        )

        val marker = projectGiftMarkers(
            segments = listOf(video("bili", 0L, 5_000L)),
            totalDurationMillis = 5_000L,
            sessionDirOf = { biliDir },
            reader = { listOf(member, superChat) },
            platformOf = { PlatformId.BILIBILI },
        ).single()

        assertTrue(marker.hasMember)
        assertTrue(marker.hasSuperChat)
        assertEquals(2, marker.eventCount)
        assertEquals(249.0, marker.totalYuan, 0.001)
    }

    @Test
    fun `旧B站礼物补来源并纳入识别但显式非B站礼物排除`() {
        val legacyGift = gift(1_000L)
        val explicitOther = gift(2_000L).copy(gift = GiftMeta(sourcePlatform = "douyu", totalCoin = 50_000))
        val markers = projectGiftMarkers(
            segments = listOf(video("bili", 0L, 5_000L)),
            totalDurationMillis = 5_000L,
            sessionDirOf = { biliDir },
            reader = { listOf(legacyGift, explicitOther) },
            platformOf = { PlatformId.BILIBILI },
        )

        assertEquals(1, markers.size)
        assertEquals(1_000L, markers.single().atMillis)
    }
}
