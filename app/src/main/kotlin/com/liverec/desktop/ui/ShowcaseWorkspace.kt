package com.liverec.desktop.ui

import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipProjectStore
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object ShowcaseWorkspace {
    private const val PREPARED_FILE = ".melocap-ui-showcase-v1"

    val enabled: Boolean
        get() = System.getProperty("liverec.showcase") == "true"

    fun prepareIfEnabled(): Boolean {
        if (!enabled) return false

        val previewVideos = File(System.getProperty("liverec.showcase.assets", ""))
        val landscape = File(previewVideos, "ridge-broll.mp4")
        val feature = File(previewVideos, "ridge-original.mp4")
        check(landscape.isFile && feature.isFile) {
            "预览视频缺失，请先从桌面启动「打开 UI 体验.bat」：${previewVideos.absolutePath}"
        }

        val base = File(System.getProperty("user.home") ?: ".")
        val recordings = RecordingStorage.root()
        val ready = File(base, ".liverec/$PREPARED_FILE")
        if (ready.isFile) return true

        val now = System.currentTimeMillis()
        val streamerDirectory = File(recordings, "晚安星野").apply { mkdirs() }
        val newSession = File(streamerDirectory, "20261212_213000").apply { mkdirs() }
        val recentSession = File(streamerDirectory, "20261213_201500").apply { mkdirs() }
        copyMissing(feature, RecordingStorage.mp4In(newSession))
        copyMissing(landscape, RecordingStorage.mp4In(recentSession))
        copyMissing(feature, File(newSession, "seg_000.flv"))
        copyMissing(landscape, File(recentSession, "seg_000.flv"))
        SessionMetaStore.write(
            newSession,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "21452505",
                startedAtMillis = now - 9_800_000L,
                firstTagAtMillis = now - 9_700_000L,
                roomTitle = "午后高能对局 · 精彩集锦",
                anchorName = "晚安星野",
                displayName = "晚安星野",
                qualityLabel = "原画",
                endedAtMillis = now - 4_400_000L,
                segmentCount = 1,
                totalBytes = feature.length(),
                cleanEnd = true,
                videoDurationMillis = 72_000L,
            ),
        )
        SessionMetaStore.write(
            recentSession,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "21452505",
                startedAtMillis = now - 72_000L,
                firstTagAtMillis = now - 71_000L,
                roomTitle = "山海之间 · 周末旅行手记",
                anchorName = "晚安星野",
                displayName = "晚安星野",
                qualityLabel = "1080P",
                endedAtMillis = now,
                segmentCount = 1,
                totalBytes = landscape.length(),
                cleanEnd = true,
                videoDurationMillis = 12_000L,
            ),
        )
        SessionMarkerStore.write(
            newSession,
            listOf(
                SessionMarker(positionMillis = 8_400L, label = "精彩开场", source = MarkerSource.LIVE),
                SessionMarker(positionMillis = 34_200L, label = "高能片段", source = MarkerSource.LIVE),
                SessionMarker(positionMillis = 59_600L, label = "关键回放", source = MarkerSource.PLAYBACK),
            ),
        )

        val editingRoot = EditingStorage.root(recordings)
        val projectStore = EditingStorage.projects(recordings)
        if (projectStore.list().none { it.project.name == "山海旅记 · 精选剪辑" }) {
            val projectId = projectStore.create("山海旅记 · 精选剪辑", now)
            if (projectId != null) {
                val mediaDirectory = File(projectStore.dirOf(projectId), "media").apply { mkdirs() }
                copyMissing(feature, File(mediaDirectory, "午后航拍.mp4"))
                projectStore.write(
                    projectId,
                    ClipProject(
                        name = "山海旅记 · 精选剪辑",
                        segments = listOf(
                            ClipSegment.Video(
                                source = ClipSource.file("media/午后航拍.mp4"),
                                range = ClipRange(1_500L, 48_000L),
                            ),
                            ClipSegment.Video(
                                source = ClipSource.file("media/午后航拍.mp4"),
                                range = ClipRange(49_500L, 71_000L),
                            ),
                        ),
                        createdAtMillis = now - 4_500_000L,
                        updatedAtMillis = now,
                    ),
                )
            }
        }
        editingRoot.mkdirs()

        val exports = ExportLibrary.root(recordings)
        exports.mkdirs()
        copyMissing(landscape, File(exports, "山海旅记 · 旅行精选.mp4"))
        copyMissing(feature, File(exports, "星夜回放 · 精彩片段.mp4"))

        ready.parentFile?.mkdirs()
        ready.writeText("isolated local UI showcase")
        return true
    }

    fun videoSource(name: String): File {
        val root = File(System.getProperty("liverec.showcase.assets", ""))
        return File(root, name)
    }

    fun portraitSession(): File = File(RecordingStorage.root(), "晚安星野/20261212_213000")

    fun landscapeSession(): File = File(RecordingStorage.root(), "晚安星野/20261213_201500")

    fun completedConvertOutput(): File = File(ExportLibrary.root(RecordingStorage.root()), "山海旅记 · 旅行精选.mp4")

    private fun copyMissing(source: File, destination: File) {
        if (!destination.isFile) {
            destination.parentFile?.mkdirs()
            Files.copy(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
