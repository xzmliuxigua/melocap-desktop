package com.liverec.desktop.data

import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReplayCleanupPlannerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val oneDay = 24L * 3600 * 1000
    private val now = 100L * oneDay

    private fun replayCandidate(
        path: String,
        startedAtMillis: Long = now - oneDay,
        sizeBytes: Long = 100L,
        active: Boolean = false,
        hasClips: Boolean = false,
        keepForever: Boolean = false,
        hasManualBookmarks: Boolean = false,
        referencedByEditingDraft: Boolean = false,
        highlightScore: Double = 0.0,
        manualReplayTrigger: Boolean = false,
    ) = CleanupCandidate(
        path = path,
        startedAtMillis = startedAtMillis,
        sizeBytes = sizeBytes,
        active = active,
        hasClips = hasClips,
        keepForever = keepForever,
        isInstantReplay = true,
        hasManualBookmarks = hasManualBookmarks,
        referencedByEditingDraft = referencedByEditingDraft,
        highlightScore = highlightScore,
        manualReplayTrigger = manualReplayTrigger,
    )

    private fun createArchivedReplaySession(
        rootDir: File,
        roomFolder: String,
        sessionName: String,
        startedAtMillis: Long,
        payloadBytes: Int,
        replayTrigger: String? = SessionMeta.REPLAY_TRIGGER_SURGE,
        replayPeakRatio: Double? = null,
        replayHighlightScore: Double? = null,
        cleanEnd: Boolean = true,
    ): File {
        val dir = File(File(rootDir, roomFolder), sessionName).apply { mkdirs() }
        File(dir, RecordingStorage.MP4_NAME).writeBytes(ByteArray(payloadBytes) { 0x2A })
        SessionMetaStore.writeOrThrow(
            dir,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "replay_cleanup_test_room_999",
                startedAtMillis = startedAtMillis,
                anchorName = roomFolder,
                cleanEnd = cleanEnd,
                instantReplay = true,
                totalBytes = payloadBytes.toLong(),
                replayTrigger = replayTrigger,
                replayPeakRatio = replayPeakRatio,
                replayHighlightScore = replayHighlightScore,
            ),
        )
        return dir
    }

    private fun createOrdinarySession(
        rootDir: File,
        roomFolder: String,
        sessionName: String,
        startedAtMillis: Long,
        payloadBytes: Int,
        lastModifiedMillis: Long,
    ): File {
        val dir = File(File(rootDir, roomFolder), sessionName).apply { mkdirs() }
        val seg = File(dir, "seg_000.flv").apply {
            writeBytes(ByteArray(payloadBytes) { 0x11 })
            setLastModified(lastModifiedMillis)
        }
        SessionMetaStore.writeOrThrow(
            dir,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "replay_cleanup_test_room_999",
                startedAtMillis = startedAtMillis,
                anchorName = roomFolder,
                cleanEnd = true,
                instantReplay = false,
                segmentCount = 1,
                totalBytes = payloadBytes.toLong(),
            ),
        )
        SessionMetaStore.fileIn(dir).setLastModified(lastModifiedMillis)
        dir.setLastModified(lastModifiedMillis)
        assertTrue(seg.isFile)
        return dir
    }

    @Test
    fun `planReplays ignores ordinary sessions and hard-protects active keepForever manualBookmarks and editingDraft`() {
        val ordinary = CleanupCandidate(
            path = "/rec/ordinary_old",
            startedAtMillis = now - 60 * oneDay,
            sizeBytes = 5_000L,
            active = false,
            isInstantReplay = false,
        )
        val activeReplay = replayCandidate("/rec/replay_active", startedAtMillis = now - 40 * oneDay, sizeBytes = 100L, active = true)
        val keepForeverReplay = replayCandidate("/rec/replay_forever", startedAtMillis = now - 40 * oneDay, sizeBytes = 200L, keepForever = true)
        val bookmarkedReplay = replayCandidate("/rec/replay_bookmark", startedAtMillis = now - 40 * oneDay, sizeBytes = 300L, hasManualBookmarks = true)
        val draftReplay = replayCandidate("/rec/replay_draft", startedAtMillis = now - 40 * oneDay, sizeBytes = 400L, referencedByEditingDraft = true)
        val normalReplay = replayCandidate("/rec/replay_evict", startedAtMillis = now - 40 * oneDay, sizeBytes = 500L)

        val policy = ReplayCleanupPolicy(
            enabled = true,
            maxTotalBytes = 100L,
            maxAgeDays = 7,
            preferKeepHighValue = true,
        )
        val plan = CleanupPlanner.planReplays(
            candidates = listOf(ordinary, activeReplay, keepForeverReplay, bookmarkedReplay, draftReplay, normalReplay),
            policy = policy,
            nowMillis = now,
        )

        assertEquals(listOf("/rec/replay_evict"), plan.doomed.map { it.path })
        assertEquals(1_500L, plan.totalBytes)
        assertEquals(1_000L, plan.protectedBytes)
        assertEquals(500L, plan.freedBytes)
        assertEquals(1_000L, plan.remainingBytes)
        assertFalse(plan.reachedTarget)
    }

    @Test
    fun `planReplays with preferKeepHighValue evicts low-score auto replays before high-ratio moments and manual saves`() {
        val manualOldest = replayCandidate(
            path = "/rec/manual_oldest",
            startedAtMillis = now - 10 * oneDay,
            sizeBytes = 100L,
            highlightScore = 0.0,
            manualReplayTrigger = true,
        )
        val autoHigh = replayCandidate(
            path = "/rec/auto_high",
            startedAtMillis = now - 9 * oneDay,
            sizeBytes = 100L,
            highlightScore = 5_000.0,
            manualReplayTrigger = false,
        )
        val autoMid = replayCandidate(
            path = "/rec/auto_mid",
            startedAtMillis = now - 8 * oneDay,
            sizeBytes = 100L,
            highlightScore = 4.2,
            manualReplayTrigger = false,
        )
        val autoLowOld = replayCandidate(
            path = "/rec/auto_low_old",
            startedAtMillis = now - 5 * oneDay,
            sizeBytes = 100L,
            highlightScore = 2.1,
            manualReplayTrigger = false,
        )
        val autoLowNew = replayCandidate(
            path = "/rec/auto_low_new",
            startedAtMillis = now - 2 * oneDay,
            sizeBytes = 100L,
            highlightScore = 2.1,
            manualReplayTrigger = false,
        )
        val candidates = listOf(manualOldest, autoHigh, autoMid, autoLowOld, autoLowNew)

        val valuePolicy = ReplayCleanupPolicy(
            enabled = true,
            maxTotalBytes = 200L,
            maxAgeDays = 0,
            preferKeepHighValue = true,
        )
        val valuePlan = CleanupPlanner.planReplays(candidates, valuePolicy, now)
        assertEquals(
            listOf("/rec/auto_low_old", "/rec/auto_low_new", "/rec/auto_mid"),
            valuePlan.doomed.map { it.path },
        )
        assertTrue(valuePlan.reachedTarget)
        val tighterPlan = CleanupPlanner.planReplays(candidates, valuePolicy.copy(maxTotalBytes = 100L), now)
        assertEquals(valuePlan.doomed + autoHigh, tighterPlan.doomed)

        val oldestFirstPolicy = valuePolicy.copy(preferKeepHighValue = false)
        val oldestPlan = CleanupPlanner.planReplays(candidates, oldestFirstPolicy, now)
        assertEquals(
            listOf("/rec/manual_oldest", "/rec/auto_high", "/rec/auto_mid"),
            oldestPlan.doomed.map { it.path },
        )
    }

    @Test
    fun `planReplays age round skips unknown start time and clips while ordinary plan also protects editing drafts`() {
        val zeroStart = replayCandidate("/rec/zero_start", startedAtMillis = 0L, sizeBytes = 100L)
        val withClips = replayCandidate("/rec/with_clips", startedAtMillis = now - 30 * oneDay, sizeBytes = 100L, hasClips = true)
        val expiredAuto = replayCandidate("/rec/expired", startedAtMillis = now - 30 * oneDay, sizeBytes = 100L, highlightScore = Double.NaN)

        val ageOnlyPlan = CleanupPlanner.planReplays(
            candidates = listOf(zeroStart, withClips, expiredAuto),
            policy = ReplayCleanupPolicy(enabled = true, maxTotalBytes = 0L, maxAgeDays = 7),
            nowMillis = now,
        )
        assertEquals(listOf("/rec/expired"), ageOnlyPlan.doomed.map { it.path })

        val normalDraft = CleanupCandidate(
            path = "/rec/normal_draft",
            startedAtMillis = now - 30 * oneDay,
            sizeBytes = 500L,
            active = false,
            referencedByEditingDraft = true,
        )
        val normalEvict = CleanupCandidate(
            path = "/rec/normal_evict",
            startedAtMillis = now - 20 * oneDay,
            sizeBytes = 400L,
            active = false,
        )
        val normalPlan = CleanupPlanner.plan(
            candidates = listOf(normalDraft, normalEvict),
            policy = CleanupPolicy(enabled = true, maxTotalBytes = 100L, maxAgeDays = 7),
            nowMillis = now,
        )
        assertEquals(listOf("/rec/normal_evict"), normalPlan.doomed.map { it.path })
        assertEquals(500L, normalPlan.protectedBytes)
    }

    @Test
    fun `RecordingCleaner runReplayCleanup enforces bookmark disk draft and memory draft protection while evicting pure AUTO_PEAK replays immediately`() = runBlocking {
        val sandbox = tempFolder.newFolder("replay_cleaner_protection")
        val rootDir = File(sandbox, "LiveRecRecordings").apply { mkdirs() }
        val baseTime = System.currentTimeMillis() - 60_000L

        val evictAutoPeak = createArchivedReplaySession(
            rootDir, "测试主播", "20261206_100001", baseTime + 1_000L, 4_096,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
            replayHighlightScore = 2.0,
        )
        // 纯 AUTO_PEAK 书签不阻碍淘汰
        SessionMarkerStore.write(
            evictAutoPeak,
            listOf(SessionMarker(id = "auto-1", positionMillis = 5_000L, label = "高能峰值 2.0×", source = MarkerSource.AUTO_PEAK)),
        )

        val keepManualBookmark = createArchivedReplaySession(
            rootDir, "测试主播", "20261206_100002", baseTime + 2_000L, 4_096,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
            replayHighlightScore = 1.5,
        )
        SessionMarkerStore.write(
            keepManualBookmark,
            listOf(SessionMarker(id = "auto-2", positionMillis = 4_000L, label = "高能峰值 1.5×", source = MarkerSource.AUTO_PEAK)),
        )
        // 用户重命名自动峰值书签，升级为 PLAYBACK 手动书签并获得硬保护
        val upgraded = SessionMarkerStore.rename(keepManualBookmark, "auto-2", "绝杀名场面")
        assertEquals(MarkerSource.PLAYBACK, upgraded.target?.source)

        val keepDiskDraft = createArchivedReplaySession(
            rootDir, "测试主播", "20261206_100003", baseTime + 3_000L, 4_096,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
            replayHighlightScore = 1.2,
        )
        val diskDraftRel = checkNotNull(RecordingStorage.relativePathOf(rootDir, keepDiskDraft))
        val projectStore = EditingStorage.projects(rootDir)
        val projectId = checkNotNull(projectStore.create("回放剪辑草稿", baseTime))
        assertTrue(
            projectStore.write(
                projectId,
                ClipProject(
                    name = "回放剪辑草稿",
                    segments = listOf(
                        ClipSegment.Video(
                            source = ClipSource.session(diskDraftRel),
                            range = ClipRange(0L, 10_000L),
                        ),
                    ),
                ),
            ),
        )

        val keepMemDraft = createArchivedReplaySession(
            rootDir, "测试主播", "20261206_100004", baseTime + 4_000L, 4_096,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
            replayHighlightScore = 1.0,
        )

        val keepHighValue = createArchivedReplaySession(
            rootDir, "测试主播", "20261206_100005", baseTime + 5_000L, 4_096,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
            replayHighlightScore = 9.6,
        )

        try {
            RecordingCleaner.registerEditingDraftPathsProvider { setOf(keepMemDraft.toPath()) }

            val sessions = RecordingStorage.sessions(rootDir)
            val totalReplayBytes = sessions.sumOf { it.occupiedBytes }
            val evictSize = sessions.single { it.dir.canonicalFile == evictAutoPeak.canonicalFile }.occupiedBytes
            // 仅需淘汰 1 条即可降到配额内
            val targetBytes = totalReplayBytes - evictSize + 1L

            val revisionBefore = RecordingStorage.revision.value
            val report = RecordingCleaner.runReplayCleanup(
                rootDir = rootDir,
                policy = ReplayCleanupPolicy(
                    enabled = true,
                    maxTotalBytes = targetBytes,
                    maxAgeDays = 0,
                    preferKeepHighValue = true,
                ),
            )

            assertTrue(report.ok)
            assertEquals(1, report.deletedCount)
            assertFalse("纯 AUTO_PEAK 且低热度分的刚归档回放应立即被淘汰（不受 10 分钟宽限卡死）", evictAutoPeak.exists())
            assertTrue("含用户重命名升级书签的回放必须受硬保护", keepManualBookmark.isDirectory)
            assertTrue("被磁盘剪辑草稿引用的回放必须受硬保护", keepDiskDraft.isDirectory)
            assertTrue("被内存未落盘剪辑草稿引用的回放必须受硬保护", keepMemDraft.isDirectory)
            assertTrue("高倍率大名场面必须优先保留", keepHighValue.isDirectory)
            assertTrue("实际删除后必须调用 RecordingStorage.notifyChanged()", RecordingStorage.revision.value > revisionBefore)
        } finally {
            RecordingCleaner.registerEditingDraftPathsProvider { emptySet() }
        }
    }

    @Test
    fun `corrupt marker files protect replay at planning and immediately before deletion`() = runBlocking {
        val rootDir = tempFolder.newFolder("corrupt_marker_recordings", "recordings")
        val replay = createArchivedReplaySession(rootDir, "主播", "20261206_120000", now, 4_096)
        val policy = ReplayCleanupPolicy(enabled = true, maxTotalBytes = 1L, maxAgeDays = 0)
        val initialPlan = RecordingCleaner.previewReplayCleanup(rootDir, policy)
        assertEquals(listOf(replay.absolutePath), initialPlan.doomed.map { it.path })

        SessionMarkerStore.fileIn(replay).writeText("{\"markers\":")

        val preview = RecordingCleaner.previewReplayCleanup(rootDir, policy)
        assertTrue(preview.doomed.isEmpty())
        assertEquals(preview.totalBytes, preview.protectedBytes)
        assertEquals(0, RecordingCleaner.runReplayCleanup(rootDir, policy).deletedCount)
        assertEquals(0, RecordingCleaner.deleteSessions(rootDir, initialPlan.doomed).deletedCount)
        assertTrue(replay.isDirectory)
    }

    @Test
    fun `corrupt draft prevents both cleanup runs and protects stale plans`() = runBlocking {
        val rootDir = tempFolder.newFolder("corrupt_draft_recordings", "recordings")
        val oldMillis = System.currentTimeMillis() - 60 * 60_000L
        val ordinary = createOrdinarySession(rootDir, "主播", "20261206_120000", oldMillis, 4_096, oldMillis)
        val replay = createArchivedReplaySession(rootDir, "主播", "20261206_120001", oldMillis, 4_096)
        val ordinaryPolicy = CleanupPolicy(enabled = true, maxTotalBytes = 1L, maxAgeDays = 0)
        val replayPolicy = ReplayCleanupPolicy(enabled = true, maxTotalBytes = 1L, maxAgeDays = 0)
        val plannedReplay = RecordingCleaner.previewReplayCleanup(rootDir, replayPolicy).doomed
        val plannedOrdinary = RecordingCleaner.preview(rootDir, ordinaryPolicy).doomed
        assertEquals(listOf(ordinary.absolutePath), plannedOrdinary.map { it.path })
        assertEquals(listOf(replay.absolutePath), plannedReplay.map { it.path })

        val store = EditingStorage.projects(rootDir)
        val projectId = checkNotNull(store.create("损坏草稿", oldMillis))
        File(EditingStorage.projectDir(projectId, rootDir), "project.json").writeText("{")

        for (preview in listOf(RecordingCleaner.preview(rootDir, ordinaryPolicy), RecordingCleaner.previewReplayCleanup(rootDir, replayPolicy))) {
            assertTrue(preview.doomed.isEmpty())
            assertEquals(preview.totalBytes, preview.protectedBytes)
        }
        for (report in listOf(RecordingCleaner.run(rootDir, ordinaryPolicy), RecordingCleaner.runReplayCleanup(rootDir, replayPolicy))) {
            assertEquals(0, report.deletedCount)
            assertTrue(report.failures.any { "剪辑草稿" in it })
        }
        assertEquals(0, RecordingCleaner.deleteSessions(rootDir, plannedReplay + plannedOrdinary).deletedCount)
        assertTrue(ordinary.isDirectory)
        assertTrue(replay.isDirectory)
    }

    @Test
    fun `ordinary cleanup keeps newly archived replays during the ten minute grace period`() = runBlocking {
        val rootDir = tempFolder.newFolder("ordinary_cleanup_grace", "recordings")
        val replay = createArchivedReplaySession(rootDir, "主播", "20261206_120000", now, 4_096)
        val policy = CleanupPolicy(enabled = true, maxTotalBytes = 1L, maxAgeDays = 0)
        val sessions = RecordingStorage.sessions(rootDir)
        val graceMillis = 10 * 60_000L
        val lastActivity = RecordingCleaner.lastActivityMillis(replay)

        assertTrue(RecordingCleaner.candidatesFrom(sessions, emptySet(), lastActivity + graceMillis - 1).single().active)
        assertFalse(RecordingCleaner.candidatesFrom(sessions, emptySet(), lastActivity + graceMillis).single().active)
        assertTrue(RecordingCleaner.preview(rootDir, policy).doomed.isEmpty())
        assertEquals(0, RecordingCleaner.run(rootDir, policy).deletedCount)
        assertTrue(replay.isDirectory)
    }

    @Test
    fun `archived replays respect excludePaths and MediaPathLeases and stay isolated from ordinary recording cleanup`() = runBlocking {
        val sandbox = tempFolder.newFolder("replay_cleaner_isolation")
        val rootDir = File(sandbox, "LiveRecRecordings").apply { mkdirs() }
        val oldMillis = System.currentTimeMillis() - 60L * 60_000L

        val ordinaryOld = createOrdinarySession(
            rootDir, "测试主播", "20261206_090000", oldMillis, 4_096,
            lastModifiedMillis = oldMillis,
        )
        val leasedReplay = createArchivedReplaySession(
            rootDir, "测试主播", "20261206_110001", System.currentTimeMillis() - 3_000L, 4_096,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
            replayPeakRatio = 2.4,
            replayHighlightScore = null,
        )
        val justArchivedReplay = createArchivedReplaySession(
            rootDir, "测试主播", "20261206_110002", System.currentTimeMillis() - 1_000L, 4_096,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_MANUAL_FORWARD,
            replayPeakRatio = 1.5,
            replayHighlightScore = null,
        )
        val evictableReplay = createArchivedReplaySession(
            rootDir, "测试主播", "20261206_110003", System.currentTimeMillis() - 2_000L, 4_096,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
            replayPeakRatio = 2.8,
            replayHighlightScore = null,
        )

        // 验证候选属性映射：无 replayHighlightScore 时退化用 replayPeakRatio，manual_forward 视为手动触发
        val mappedCandidates = RecordingCleaner.candidatesFrom(
            sessions = RecordingStorage.sessions(rootDir),
            activePaths = emptySet(),
        ).associateBy { File(it.path).name }
        assertEquals(2.4, mappedCandidates.getValue("20261206_110001").highlightScore, 1e-9)
        assertFalse(mappedCandidates.getValue("20261206_110001").manualReplayTrigger)
        assertEquals(1.5, mappedCandidates.getValue("20261206_110002").highlightScore, 1e-9)
        assertTrue(mappedCandidates.getValue("20261206_110002").manualReplayTrigger)

        // 1. 启用独立回放配额时，普通清理传 excludeInstantReplays = true 绝不挤占/删除回放
        val ordinaryReport = RecordingCleaner.run(
            rootDir = rootDir,
            policy = CleanupPolicy(enabled = true, maxTotalBytes = 1L, maxAgeDays = 0),
            excludeInstantReplays = true,
        )
        assertEquals(1, ordinaryReport.deletedCount)
        assertFalse(ordinaryOld.exists())
        assertTrue(leasedReplay.isDirectory)
        assertTrue(justArchivedReplay.isDirectory)
        assertTrue(evictableReplay.isDirectory)

        // 2. 租约保护 + excludePaths 保护刚落盘回放；其余已完成归档回放不受 10 分钟宽限阻塞立即清理
        val lease = requireNotNull(
            MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXPORT, listOf(RecordingStorage.mp4In(leasedReplay))),
        )
        lease.use {
            val preview = RecordingCleaner.previewReplayCleanup(
                rootDir = rootDir,
                policy = ReplayCleanupPolicy(enabled = true, maxTotalBytes = 1L, maxAgeDays = 0),
                excludePaths = setOf(justArchivedReplay.toPath()),
            )
            assertEquals(listOf(evictableReplay.absolutePath), preview.doomed.map { it.path })

            val replayReport = RecordingCleaner.runReplayCleanup(
                rootDir = rootDir,
                policy = ReplayCleanupPolicy(enabled = true, maxTotalBytes = 1L, maxAgeDays = 0),
                excludePaths = setOf(justArchivedReplay.toPath()),
            )
            assertTrue(replayReport.ok)
            assertEquals(1, replayReport.deletedCount)
            assertFalse(evictableReplay.exists())
            assertTrue("租约占用中的回放必须保留", leasedReplay.isDirectory)
            assertTrue("excludePaths 中刚落盘入库的回放必须保留", justArchivedReplay.isDirectory)
        }
    }
}
