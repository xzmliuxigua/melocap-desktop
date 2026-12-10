package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.RoomGroup
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.applyRoomGroupOrder
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.groupSessions
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.typographyCaptureName
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.swing.SwingUtilities

class DraggableCardGridTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `筛选视图下拖拽只重排可见子集槽位不打乱隐藏卡片顺序`() {
        val all = listOf("a", "b_hidden", "c", "d_hidden", "e")
        val visible = listOf("a", "c", "e")
        val next = reorderIdsByVisibleSubset(
            allIds = all,
            visibleIds = visible,
            fromVisibleIndex = 0,
            toVisibleIndex = 2,
        )
        assertEquals(listOf("c", "b_hidden", "e", "d_hidden", "a"), next)
        assertEquals(next, applyVisibleSubsetOrder(all, listOf("c", "e", "a")))
    }

    @Test
    fun `网格换位检测在进入目标内部滞回区后触发且忽略当前槽位`() {
        val bounds = mapOf<Any, Rect>(
            "a" to Rect(Offset(0f, 0f), Size(200f, 100f)),
            "b" to Rect(Offset(212f, 0f), Size(200f, 100f)),
        )
        val keys = listOf<Any>("a", "b")
        // 停留在自己槽位内不触发
        assertNull(findGridSwapTargetIndex(Offset(100f, 50f), bounds, keys, currentIndex = 0))
        // 刚擦到目标最外缘 10px（仍在 12% 滞回保护带内）不触发抖动
        assertNull(findGridSwapTargetIndex(Offset(220f, 50f), bounds, keys, currentIndex = 0))
        // 进入目标卡片中心区立即触发换位
        assertEquals(1, findGridSwapTargetIndex(Offset(312f, 50f), bounds, keys, currentIndex = 0))
    }

    @Test
    fun `边缘自动滚动在顶底区域平滑增速且中部为零`() {
        assertEquals(0f, computeAutoScrollDeltaPx(200f, 500f, edgeZonePx = 60f, maxSpeedPxPerFrame = 15f), 0.01f)
        val top = computeAutoScrollDeltaPx(15f, 500f, edgeZonePx = 60f, maxSpeedPxPerFrame = 16f)
        assertTrue("顶部边缘应向上负向滚动: $top", top < -10f && top >= -16f)
        val bottom = computeAutoScrollDeltaPx(485f, 500f, edgeZonePx = 60f, maxSpeedPxPerFrame = 16f)
        assertTrue("底部边缘应向下正向滚动: $bottom", bottom > 10f && bottom <= 16f)
    }

    @Test
    fun `MonitorStore reorderStreamers 持久化主播卡片顺序且保留缺席条目`() = runBlocking {
        val file = File(tmp.newFolder("store"), "config.json")
        val store = MonitorStore(file)
        val s1 = Streamer(id = "id1", platform = PlatformId.BILIBILI, roomInput = "1", roomId = "1", displayName = "一号")
        val s2 = Streamer(id = "id2", platform = PlatformId.DOUYIN, roomInput = "2", roomId = "2", displayName = "二号")
        val s3 = Streamer(id = "id3", platform = PlatformId.HUYA, roomInput = "3", roomId = "3", displayName = "三号")
        store.mergeIn(listOf(s1, s2, s3))

        store.reorderStreamers(listOf("id3", "id1"))
        store.flush()

        val reloaded = MonitorStore(file)
        assertEquals(listOf("id3", "id1", "id2"), reloaded.streamers.value.map { it.id })
    }

    @Test
    fun `applyRoomGroupOrder 尊重保存顺序且新录制房间自动置顶`() {
        fun sess(roomId: String, startedAt: Long) = SessionSummary(
            dir = File("/tmp/bili_$roomId/$startedAt"),
            platformKey = PlatformId.BILIBILI.key,
            roomId = roomId,
            startedAtMillis = startedAt,
            lastModifiedMillis = startedAt,
            segmentCount = 1,
            totalBytes = 100L,
            occupiedBytes = 100L,
            meta = SessionMeta(platform = PlatformId.BILIBILI, roomId = roomId, startedAtMillis = startedAt),
        )
        val raw = groupSessions(listOf(sess("1", 1000), sess("2", 2000), sess("3", 3000)))
        assertEquals(listOf("bilibili:3", "bilibili:2", "bilibili:1"), raw.map(RoomGroup::key))

        val reordered = applyRoomGroupOrder(raw, listOf("bilibili:1", "bilibili:2"))
        // 新房间 3 不在旧保存列表里，应保持排最前；1 与 2 按用户拖拽顺序排列
        assertEquals(listOf("bilibili:3", "bilibili:1", "bilibili:2"), reordered.map(RoomGroup::key))

        val cfg = MonitorConfig(libraryRoomOrder = listOf("bilibili:1", "bilibili:2"))
        val decoded = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(cfg))
        assertEquals(listOf("bilibili:1", "bilibili:2"), decoded.libraryRoomOrder)

        val exportedJson = ConfigTransfer.export(cfg, emptyList(), nowMillis = 1234L)
        val imported = ConfigTransfer.parse(exportedJson)!!
        val localWithOrder = MonitorConfig(libraryRoomOrder = listOf("local:9"))
        val applied = ConfigTransfer.applyImportedConfig(localWithOrder, imported)
        assertEquals(listOf("local:9"), applied.libraryRoomOrder)
    }

    @Test
    fun `DraggableCardGrid 支持真实鼠标拖拽换位、短按点击及 Esc 取消`() {
        SwingUtilities.invokeAndWait {
            val scale = 1f
            val committed = mutableListOf<List<String>>()
            var clickedA = 0
            var clickedB = 0
            TypographyScene(IntSize(620, 420), scale) {
                LiveRecDesktopTheme(isDark = true) {
                    var items by remember { mutableStateOf(listOf("A", "B", "C", "D")) }
                    val gridState = rememberLazyGridState()
                    DraggableCardGrid(
                        items = items,
                        key = { it },
                        columns = 2,
                        gridState = gridState,
                        onReorderCommit = { next ->
                            committed += next
                            items = next
                        },
                        itemBorderColor = { Color(0xFF4CAF50) },
                        modifier = Modifier.fillMaxSize().padding(12.dp),
                    ) { item, _, _, _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .background(Color(0xFF222834), RoundedCornerShape(18.dp))
                                .clickable {
                                    if (item == "A") clickedA++
                                    if (item == "B") clickedB++
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("卡片 $item", color = Color.White)
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                // 1. 短按卡片 A：应触发点击且绝不误触发重排
                scene.pointerTap(Offset(150f, 85f))
                assertEquals(1, clickedA)
                assertEquals(0, committed.size)

                // 2. 从卡片 A 拖到右侧卡片 B 再按 Esc 取消：不提交、不误触点击
                scene.pointerDown(Offset(150f, 85f))
                scene.pointerMove(Offset(195f, 85f))
                scene.pointerMove(Offset(440f, 85f))
                scene.press(Key.Escape)
                scene.pointerUp(Offset(440f, 85f))
                assertEquals(1, clickedA)
                assertEquals(0, clickedB)
                assertEquals(0, committed.size)

                // 3. 从卡片 A 左键拖拽到卡片 B 中心并松手：触发换位提交且不触发卡片点击
                scene.pointerDown(Offset(150f, 85f))
                scene.pointerMove(Offset(195f, 85f))
                scene.pointerMove(Offset(440f, 85f))
                scene.pointerUp(Offset(440f, 85f))
                assertEquals(1, committed.size)
                assertEquals(listOf("B", "A", "C", "D"), committed.single())
                assertEquals(1, clickedA)
                assertEquals(0, clickedB)
            }
        }
    }

    @Test
    fun `拖拽期间列表动态增删或移出拖拽卡片时状态正确对账`() {
        SwingUtilities.invokeAndWait {
            val committed = mutableListOf<List<String>>()
            var itemsState by mutableStateOf(listOf("A", "B", "C"))
            TypographyScene(IntSize(620, 420), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    val gridState = rememberLazyGridState()
                    DraggableCardGrid(
                        items = itemsState,
                        key = { it },
                        columns = 2,
                        gridState = gridState,
                        onReorderCommit = { next ->
                            committed += next
                            itemsState = next
                        },
                        itemBorderColor = { Color(0xFF4CAF50) },
                        modifier = Modifier.fillMaxSize().padding(12.dp),
                    ) { item, _, _, _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .background(Color(0xFF222834), RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("卡片 $item", color = Color.White)
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                // 1. 拖起 A 后，异步删掉 B 并新增 D，再松手回原位/或提交：不得把已消失的 B 保留进结果且包含 D
                scene.pointerDown(Offset(150f, 85f))
                scene.pointerMove(Offset(195f, 85f))
                itemsState = listOf("A", "C", "D")
                Snapshot.sendApplyNotifications()
                scene.render()
                scene.render()
                // 将 A 拖向新位置 D（第 2 行左侧）并松手
                scene.pointerMove(Offset(150f, 250f))
                scene.pointerUp(Offset(150f, 250f))
                assertEquals(1, committed.size)
                assertFalse("已消失卡片 B 不得保留在提交结果中", "B" in committed.single())
                assertTrue("新增卡片 D 应保留在提交结果中", "D" in committed.single())

                // 2. 再次拖起当前首位卡片后，上游将其直接移出列表：应自动取消拖拽而不提交
                val firstKey = itemsState.first()
                scene.pointerDown(Offset(150f, 85f))
                scene.pointerMove(Offset(195f, 85f))
                itemsState = itemsState.filterNot { it == firstKey }
                Snapshot.sendApplyNotifications()
                scene.render()
                scene.render()
                scene.pointerMove(Offset(440f, 85f))
                scene.pointerUp(Offset(440f, 85f))
                assertEquals(1, committed.size)
            }
        }
    }

    @Test
    fun `VideoDurationBadge 与 MediaListItem 醒目呈现视频时长`() {
        forEachTypographyAppearance(480, 220, { dark ->
            LiveRecDesktopTheme(dark) {
                Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                    Box(modifier = Modifier.fillMaxWidth().height(80.dp).background(Color(0xFF1E222B))) {
                        VideoDurationBadge(
                            text = "01:23:45",
                            onImage = true,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                        )
                    }
                    MediaListItem(
                        title = "主播示例场次",
                        description = "测试描述",
                        metadata = "01-02 20:00 · 512 MB",
                        thumbnail = null,
                        thumbnailLoading = false,
                        onPlay = {},
                        onDetail = {},
                        onRetryThumbnail = {},
                        durationLabel = "02:34:56",
                    )
                }
            }
        }) { scene, dark, scale ->
            val texts = scene.semanticsNodes().flatMap {
                it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
            }
            assertTrue("封面时长应存在", "01:23:45" in texts)
            assertTrue("列表缩略图时长应存在", "02:34:56" in texts)
            scene.capture(typographyCaptureName("video-duration-badges", dark, scale))
        }
    }
}
