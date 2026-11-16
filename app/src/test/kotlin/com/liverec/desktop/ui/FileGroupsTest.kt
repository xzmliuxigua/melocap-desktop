package com.liverec.desktop.ui

import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/**
 * 录播媒体库的分类规则。
 *
 * 这些规则在界面上**很难看出错** —— 二十个房间录上几十场之后才发现顺序不对。
 * 所以每一条都钉一个断言。
 */
class FileGroupsTest {

    private fun session(
        platform: PlatformId = PlatformId.BILIBILI,
        roomId: String = "100",
        startedAt: Long = 1_000L,
        occupied: Long = 100L,
        title: String? = null,
        anchor: String? = null,
        displayName: String? = null,
    ) = SessionSummary(
        dir = File("/tmp/${platform.key}_$roomId/$startedAt"),
        platformKey = platform.key,
        roomId = roomId,
        startedAtMillis = startedAt,
        lastModifiedMillis = startedAt,
        segmentCount = 1,
        totalBytes = occupied,
        occupiedBytes = occupied,
        meta = SessionMeta(
            platform = platform,
            roomId = roomId,
            startedAtMillis = startedAt,
            roomTitle = title,
            anchorName = anchor,
            displayName = displayName,
        ),
    )

    @Test
    fun `删除全库最后一场后清除房间选择且新录像不会自动进房`() {
        val groups = groupSessions(listOf(session()))
        val selected = resolveOpenRoomKey(groups.first().key, groups, loaded = true)
        assertEquals("bilibili:100", selected)
        val afterDeletion = resolveOpenRoomKey(selected, emptyList(), loaded = true)
        assertNull(afterDeletion)
        assertNull(resolveOpenRoomKey(afterDeletion, groups, loaded = true))
    }

    @Test
    fun `首次扫描未完成时保留房间选择`() {
        assertEquals("bilibili:100", resolveOpenRoomKey("bilibili:100", emptyList(), loaded = false))
    }

    @Test
    fun `直播标题已在副标题中时不重复显示`() {
        val labels = RoomLabels("主播", "B站 · 当前直播标题 · 房间 100")
        assertNull(visibleLiveTitle("当前直播标题", labels))
        assertEquals("另一场直播", visibleLiveTitle("另一场直播", labels))
    }

    @Test
    fun `刷新后仍存在的房间保持选中`() {
        val groups = groupSessions(listOf(session(), session(roomId = "200")))
        assertEquals("bilibili:100", resolveOpenRoomKey("bilibili:100", groups, loaded = true))
    }

    @Test
    fun `选中房间消失但其他房间仍存在时返回房间列表`() {
        val groups = groupSessions(listOf(session(roomId = "200")))
        assertNull(resolveOpenRoomKey("bilibili:100", groups, loaded = true))
    }

    // ---------------------------------------------------------------- 分组

    @Test
    fun `同平台同房间号归一组`() {
        val groups = groupSessions(listOf(session(roomId = "100"), session(roomId = "100", startedAt = 2_000L)))
        assertEquals(1, groups.size)
        assertEquals(2, groups[0].count)
    }

    @Test
    fun `不同平台的同一个房间号是两个主播`() {
        // 抖音和 B 站都可能有房间号 100，而它们是两个人
        val groups = groupSessions(
            listOf(session(platform = PlatformId.BILIBILI, roomId = "100"), session(platform = PlatformId.DOUYIN, roomId = "100")),
        )
        assertEquals(2, groups.size)
    }

    @Test
    fun `组间按最近一场降序`() {
        val old = session(roomId = "1", startedAt = 1_000L)
        val recent = session(roomId = "2", startedAt = 9_000L)
        val groups = groupSessions(listOf(old, recent))
        assertEquals("bilibili:2", groups[0].key)
        assertEquals("bilibili:1", groups[1].key)
    }

    @Test
    fun `组内按开始时间降序`() {
        val a = session(roomId = "1", startedAt = 1_000L)
        val b = session(roomId = "1", startedAt = 5_000L)
        val groups = groupSessions(listOf(a, b))
        assertEquals(5_000L, groups[0].sessions[0].startedAtMillis)
        assertEquals(1_000L, groups[0].sessions[1].startedAtMillis)
    }

    @Test
    fun `空列表得到空组列表而不是一个空组`() {
        assertTrue(groupSessions(emptyList()).isEmpty())
    }

    // ---------------------------------------------------------------- 计数

    @Test
    fun `平台计数的是主播数不是场次数`() {
        val sessions = listOf(
            session(roomId = "1"),
            session(roomId = "1", startedAt = 2_000L),
            session(roomId = "1", startedAt = 3_000L),
            session(roomId = "2"),
        )
        assertEquals(2, roomCountsOf(sessions)[PlatformId.BILIBILI])
        assertEquals(2, roomCountTotal(sessions))
    }

    @Test
    fun `全部的计数恒等于分组行数`() {
        val sessions = listOf(
            session(platform = PlatformId.BILIBILI, roomId = "1"),
            session(platform = PlatformId.DOUYIN, roomId = "1"),
            session(platform = PlatformId.HUYA, roomId = "9"),
        )
        assertEquals(groupSessions(sessions).size, roomCountTotal(sessions))
    }

    @Test
    fun `认不出平台的场次仍计入全部`() {
        val known = session(platform = PlatformId.BILIBILI, roomId = "1")
        val unknown = known.copy(platformKey = "some_removed_platform")
        // 它进不了任何一条平台标签，但「全部」那一档是原样返回的
        assertEquals(2, roomCountTotal(listOf(known, unknown)))
        assertNull(sessionPlatform(unknown))
    }

    // ---------------------------------------------------------------- 筛选条

    @Test
    fun `筛选条全部永远在第一个`() {
        val tabs = platformTabsOf(mapOf(PlatformId.BILIBILI to 3), totalCount = 3)
        assertNull(tabs[0].platform)
        assertEquals("全部", tabs[0].label)
        assertEquals(3, tabs[0].count)
    }

    @Test
    fun `计数为零的平台不出现`() {
        val tabs = platformTabsOf(mapOf(PlatformId.BILIBILI to 3, PlatformId.HUYA to 0), totalCount = 3)
        assertEquals(2, tabs.size)  // 全部 + B站
        assertTrue(tabs.none { it.platform == PlatformId.HUYA })
    }

    @Test
    fun `标签顺序固定不跟计数走`() {
        // 先声明的 B站计数反而小，但顺序不能变
        val tabs = platformTabsOf(
            mapOf(PlatformId.DOUYIN to 9, PlatformId.BILIBILI to 1),
            totalCount = 10,
        )
        assertEquals(PlatformId.BILIBILI, tabs[1].platform)
        assertEquals(PlatformId.DOUYIN, tabs[2].platform)
    }

    @Test
    fun `选中的平台消失后落回全部`() {
        val tabs = platformTabsOf(mapOf(PlatformId.BILIBILI to 1), totalCount = 1)
        assertNull(resolveSelectedPlatform(tabs, PlatformId.DOUYIN))
        assertEquals(PlatformId.BILIBILI, resolveSelectedPlatform(tabs, PlatformId.BILIBILI))
    }

    @Test
    fun `按平台筛选时全部原样返回`() {
        val sessions = listOf(
            session(platform = PlatformId.BILIBILI, roomId = "1"),
            session(platform = PlatformId.DOUYIN, roomId = "2"),
        )
        assertEquals(sessions, filterSessionsByPlatform(sessions, null))
        assertEquals(1, filterSessionsByPlatform(sessions, PlatformId.DOUYIN).size)
    }

    // ---------------------------------------------------------------- 按天分组

    private val zone = TimeZone.getTimeZone("Asia/Shanghai")

    @Test
    fun `自然日切分不是二十四小时`() {
        // 23:50 与次日 00:30 相差只有 40 分钟，但是两天
        val lateNight = 1_792_597_800_000L     // 2026-10-21 23:50 +08
        val earlyMorning = 1_792_600_200_000L  // 2026-10-22 00:30 +08
        val days = groupSessionsByDay(
            listOf(session(startedAt = lateNight), session(startedAt = earlyMorning)),
            zone,
        )
        assertEquals(2, days.size)
    }

    @Test
    fun `天之间倒序天内倒序`() {
        val day1a = 1_792_597_800_000L
        val day1b = day1a + 60_000L
        val day2 = 1_792_717_200_000L
        val days = groupSessionsByDay(
            listOf(session(startedAt = day1a), session(startedAt = day1b), session(startedAt = day2)),
            zone,
        )
        assertEquals(2, days.size)
        assertTrue("新的一天在前", days[0].dayStartMillis > days[1].dayStartMillis)
        assertEquals("天内新的在前", day1b, days[1].sessions[0].startedAtMillis)
    }

    @Test
    fun `今天昨天的标签`() {
        val now = 1_792_641_600_000L   // 2026-10-22 12:00 +08
        val today = dayStartOf(now, zone)
        assertEquals("今天", dayLabel(today, now, zone))
        val yesterday = Calendar.getInstance(zone).apply {
            timeInMillis = today
            add(Calendar.DAY_OF_YEAR, -1)
        }.timeInMillis
        assertEquals("昨天", dayLabel(yesterday, now, zone))
    }

    @Test
    fun `不是今年就带年份`() {
        val now = 1_792_641_600_000L
        val lastYear = 1_761_058_200_000L
        val label = dayLabel(dayStartOf(lastYear, zone), now, zone)
        assertTrue("应带年份，实际：$label", label.startsWith("2025-"))
    }

    @Test
    fun `星期几不受设备语言影响`() {
        // 2026-10-22 是周四
        val thursday = 1_792_634_400_000L
        val day = dayStartOf(thursday, zone)
        // 取「昨天」之前的一天来避开今天/昨天的短标签
        val label = dayLabel(day, thursday + 400L * 24 * 3600_000L, zone)
        assertTrue("应含中文星期四，实际：$label", label.contains("周四"))
    }

    // ---------------------------------------------------------------- 命名

    @Test
    fun `四级回退备注名优先`() {
        val labels = roomLabels("B站", displayName = "老王", anchorName = "真名主播", roomTitle = "直播标题", roomId = "100")
        assertEquals("老王", labels.main)
    }

    @Test
    fun `没备注名时主播名优先于房间标题`() {
        val labels = roomLabels("B站", null, "真名主播", "直播标题", "100")
        assertEquals("真名主播", labels.main)
    }

    @Test
    fun `全空时回退到房间号`() {
        val labels = roomLabels("B站", null, null, null, "100")
        assertEquals("100", labels.main)
    }

    @Test
    fun `副行重复的房间标题不重复显示`() {
        // 快手的 title 和 anchorName 本来就是一个字符串：
        // 主行已经是张三了，副行不能再拼一遍
        val labels = roomLabels("快手", null, "张三", "张三", "100")
        assertEquals("张三", labels.main)
        assertEquals("快手 · 房间 100", labels.sub)
    }

    @Test
    fun `副行含平台名与房间号`() {
        val labels = roomLabels("B站", "老王", null, null, "100")
        assertTrue(labels.sub.contains("B站"))
        assertTrue(labels.sub.contains("100"))
    }

    @Test
    fun `头像色块是名字的纯函数`() {
        assertEquals(avatarChipOf("张三"), avatarChipOf("张三"))
        assertTrue(avatarChipOf("张三").toneIndex in 0 until AVATAR_TONE_COUNT)
    }

    @Test
    fun `头像首字不会切出半个代理对`() {
        val chip = avatarChipOf("🌸小美")
        assertEquals("🌸", chip.glyph)
    }

    @Test
    fun `空名字的头像回退到问号`() {
        assertEquals("?", avatarChipOf("   ").glyph)
    }
}
