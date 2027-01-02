package com.liverec.desktop.editing

import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.danmaku.densityBuckets
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.translate.formatSrt
import com.liverec.desktop.translate.parseSrt
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 统一剪辑命令执行结果（供 CLI、MCP、自动化脚本与单测共用）。
 */
data class EditorCommandResult(
    val ok: Boolean,
    val data: JSONObject = JSONObject(),
    val error: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("ok", ok)
        .apply {
            if (ok) put("data", data)
            if (error != null) put("error", error)
        }

    companion object {
        fun success(data: JSONObject = JSONObject()): EditorCommandResult = EditorCommandResult(true, data)
        fun fail(message: String): EditorCommandResult = EditorCommandResult(false, error = message)
    }
}

/**
 * 剪辑工作台统一无界面命令层（一套逻辑同时驱动 CLI、MCP 与未来 AI 编排）。
 *
 * 安全护栏：
 * 1. 所有修改操作在落盘前自动保存回滚快照（`<projectDir>/snapshots/undo/`），随时可跨进程撤销/重做；
 * 2. 永不删除或改写用户的原始录播文件；
 * 3. `export.run` 默认拒绝覆盖 `films/` 之外的已有文件，除非显式传 `overwrite: true`；
 * 4. `batch.apply` 在单个快照事务内执行多条命令，任意一步失败则整批回滚不写盘；
 * 5. 每次写盘成功后自动通过 [EditorReloadIpc] 通知正在打开的工作台无感热刷新。
 */
class EditorCommands(
    private val host: EditorHost = EditorHostRegistry.current(),
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val store: ClipProjectStore get() = host.projectsStore()

    fun execute(action: String, params: JSONObject = JSONObject()): EditorCommandResult {
        val normalized = action.trim().lowercase()
        return try {
            when (normalized) {
                // ── 工程与历史 ──
                "tools.list" -> EditorCommandResult.success(JSONObject().put("commands", commandCatalog()))
                "project.list" -> handleProjectList()
                "project.create" -> handleProjectCreate(params)
                "project.get" -> handleProjectGet(params)
                "project.summary" -> handleProjectSummary(params)
                "project.rename" -> handleProjectRename(params)
                "project.delete" -> handleProjectDelete(params)
                "project.snapshots" -> handleProjectSnapshots(params)
                "project.undo" -> handleProjectUndo(params)
                "project.redo" -> handleProjectRedo(params)

                // ── 画幅与草稿状态 ──
                "canvas.set" -> mutateProject(params) { proj, p -> applyCanvasSet(proj, p) }
                "editor_state.set" -> mutateProject(params) { proj, p -> applyEditorStateSet(proj, p) }

                // ── 素材 ──
                "media.list" -> handleMediaList(params)
                "media.import" -> handleMediaImport(params)

                // ── 主轨片段 ──
                "clip.add" -> mutateProject(params) { proj, p -> applyClipAdd(proj, p) }
                "clip.insert_at" -> mutateProject(params) { proj, p -> applyClipAdd(proj, p, requireInsertAt = true) }
                "clip.remove" -> mutateProject(params) { proj, p -> applyClipRemove(proj, p) }
                "clip.move" -> mutateProject(params) { proj, p -> applyClipMove(proj, p) }
                "clip.split" -> mutateProject(params) { proj, p -> applyClipSplit(proj, p) }
                "clip.trim" -> mutateProject(params) { proj, p -> applyClipTrim(proj, p) }
                "clip.trim_to_playhead" -> mutateProject(params) { proj, p -> applyClipTrimToPlayhead(proj, p) }
                "clip.duplicate" -> mutateProject(params) { proj, p -> applyClipDuplicate(proj, p) }
                "clip.set_speed" -> mutateProject(params) { proj, p -> applyClipUpdate(proj, p, "speed") }
                "clip.set_reverse" -> mutateProject(params) { proj, p -> applyClipUpdate(proj, p, "reverse") }
                "clip.set_volume" -> mutateProject(params) { proj, p -> applyClipUpdate(proj, p, "volume") }
                "clip.set_mute" -> mutateProject(params) { proj, p -> applyClipUpdate(proj, p, "mute") }
                "clip.set_disable" -> mutateProject(params) { proj, p -> applyClipUpdate(proj, p, "disable") }
                "clip.set_fades" -> mutateProject(params) { proj, p -> applyClipUpdate(proj, p, "fades") }
                "clip.set_transform" -> mutateProject(params) { proj, p -> applyClipUpdate(proj, p, "transform") }
                "clip.set_color" -> mutateProject(params) { proj, p -> applyClipUpdate(proj, p, "color") }
                "clip.set_transition" -> mutateProject(params) { proj, p -> applyClipUpdate(proj, p, "transition") }

                // ── 关联轨道与标记 ──
                "audio.add" -> mutateProject(params) { proj, p -> applyAudioAdd(proj, p) }
                "audio.update" -> mutateProject(params) { proj, p -> applyAudioUpdate(proj, p) }
                "audio.remove" -> mutateProject(params) { proj, p -> applyAudioRemove(proj, p) }
                "text.add" -> mutateProject(params) { proj, p -> applyTextAdd(proj, p) }
                "text.update" -> mutateProject(params) { proj, p -> applyTextUpdate(proj, p) }
                "text.remove" -> mutateProject(params) { proj, p -> applyTextRemove(proj, p) }
                "pip.add" -> mutateProject(params) { proj, p -> applyPipAdd(proj, p) }
                "pip.update" -> mutateProject(params) { proj, p -> applyPipUpdate(proj, p) }
                "pip.remove" -> mutateProject(params) { proj, p -> applyPipRemove(proj, p) }
                "marker.add" -> mutateProject(params) { proj, p -> applyMarkerAdd(proj, p) }
                "marker.update" -> mutateProject(params) { proj, p -> applyMarkerUpdate(proj, p) }
                "marker.remove" -> mutateProject(params) { proj, p -> applyMarkerRemove(proj, p) }
                "anchor.bind_all" -> mutateProject(params) { proj, _ -> bindAllConnectedClips(proj) to JSONObject().put("bound", true) }
                "anchor.clear_all" -> mutateProject(params) { proj, _ -> clearAllConnectedAnchors(proj) to JSONObject().put("cleared", true) }

                // ── 弹幕分析 ──
                "danmaku.density" -> handleDanmakuDensity(params)
                "danmaku.peaks" -> handleDanmakuPeaks(params)
                "danmaku.gifts" -> handleDanmakuGifts(params)

                // ── 字幕编辑 ──
                "subtitle.list" -> handleSubtitleList(params)
                "subtitle.import_srt" -> handleSubtitleImportSrt(params)
                "subtitle.export_srt" -> handleSubtitleExportSrt(params)
                "subtitle.add" -> handleSubtitleMutate(params, "add")
                "subtitle.update" -> handleSubtitleMutate(params, "update")
                "subtitle.split" -> handleSubtitleMutate(params, "split")
                "subtitle.merge" -> handleSubtitleMutate(params, "merge")
                "subtitle.delete" -> handleSubtitleMutate(params, "delete")
                "subtitle.shift" -> handleSubtitleMutate(params, "shift")

                // ── 智能剪口播 ──
                "speechcut.analyze" -> handleSpeechCut(params, apply = false)
                "speechcut.apply" -> handleSpeechCut(params, apply = true)

                // ── 批量原子编辑 ──
                "batch.apply" -> handleBatchApply(params)

                // ── 导出与成片库 ──
                "export.plan" -> handleExportPlan(params)
                "export.run" -> handleExportRun(params)
                "film.list" -> handleFilmList()

                else -> EditorCommandResult.fail("未知命令：$action")
            }
        } catch (e: IllegalArgumentException) {
            EditorCommandResult.fail(e.message ?: "参数不合法")
        } catch (e: Exception) {
            EditorCommandResult.fail("执行失败（$action）：${e.message ?: e::class.simpleName}")
        }
    }

    // ───────────────────── 工程与快照 ─────────────────────

    private fun handleProjectList(): EditorCommandResult {
        val arr = JSONArray()
        for (entry in store.list()) {
            arr.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("name", entry.project.name)
                    .put("durationMillis", entry.project.durationMillis)
                    .put("segmentCount", entry.project.segments.size)
                    .put("audioCount", entry.project.audioSegments.size)
                    .put("textCount", entry.project.textOverlays.size)
                    .put("pipCount", entry.project.pipOverlays.size)
                    .put("markerCount", entry.project.markers.size)
                    .put("updatedAtMillis", entry.updatedAtMillis),
            )
        }
        return EditorCommandResult.success(
            JSONObject()
                .put("editingRoot", host.editingRoot().absolutePath)
                .put("projects", arr),
        )
    }

    private fun handleProjectCreate(params: JSONObject): EditorCommandResult {
        val name = params.optString("name", "").trim().ifBlank { "未命名剪辑" }
        val id = store.create(name, nowProvider()) ?: return EditorCommandResult.fail("创建草稿失败")
        val proj = store.read(id)
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), id)
        return EditorCommandResult.success(
            JSONObject()
                .put("projectId", id)
                .put("name", proj?.name ?: name)
                .put("projectDir", host.projectDir(id).absolutePath),
        )
    }

    private fun handleProjectGet(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val proj = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        return EditorCommandResult.success(
            JSONObject()
                .put("projectId", id)
                .put("project", JSONObject(encodeClipProject(proj))),
        )
    }

    private fun handleProjectSummary(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val proj = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val projectDir = host.projectDir(id)
        val cues = loadProjectSubtitles(projectDir)
        val spans = buildSegmentSpans(proj.segments)
        val segArr = JSONArray()
        for ((idx, span) in spans.withIndex()) {
            val s = span.segment
            segArr.put(
                JSONObject()
                    .put("index", idx)
                    .put("id", s.id)
                    .put("type", if (s is ClipSegment.Video) "video" else "still")
                    .put("sourceKind", s.source.kind.key)
                    .put("sourceRef", s.source.ref)
                    .put("startMillis", span.startMillis)
                    .put("endMillis", span.endMillis)
                    .put("durationMillis", span.durationMillis)
                    .put("disabled", s.disabled)
                    .apply {
                        if (s is ClipSegment.Video) {
                            put("inMillis", s.inMillis)
                            put("outMillis", s.outMillis)
                            put("speed", s.speed.toDouble())
                            put("reversed", s.reversed)
                            put("muted", s.muted)
                            put("volume", s.volume.toDouble())
                        }
                        val trOut = when (s) {
                            is ClipSegment.Video -> s.transitionOut
                            is ClipSegment.Still -> s.transitionOut
                        }
                        trOut?.let {
                            put("transitionOut", JSONObject().put("type", it.type.id).put("durationMillis", it.durationMillis))
                        }
                    },
            )
        }
        val audioArr = JSONArray()
        for (a in proj.audioSegments) {
            audioArr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("sourceRef", a.source.ref)
                    .put("startAtMillis", a.startAtMillis)
                    .put("durationMillis", a.durationMillis)
                    .put("muted", a.muted)
                    .put("disabled", a.disabled)
                    .apply { a.anchorSegmentId?.let { put("anchorSegmentId", it).put("anchorOffsetMillis", a.anchorOffsetMillis) } },
            )
        }
        val textArr = JSONArray()
        for (t in proj.textOverlays) {
            textArr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("text", t.text)
                    .put("startAtMillis", t.startAtMillis)
                    .put("durationMillis", t.durationMillis)
                    .put("disabled", t.disabled)
                    .apply { t.anchorSegmentId?.let { put("anchorSegmentId", it).put("anchorOffsetMillis", t.anchorOffsetMillis) } },
            )
        }
        val pipArr = JSONArray()
        for (p in proj.pipOverlays) {
            pipArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("sourceRef", p.source.ref)
                    .put("startAtMillis", p.startAtMillis)
                    .put("durationMillis", p.durationMillis)
                    .put("disabled", p.disabled)
                    .apply { p.anchorSegmentId?.let { put("anchorSegmentId", it).put("anchorOffsetMillis", p.anchorOffsetMillis) } },
            )
        }
        val markerArr = JSONArray()
        for (m in proj.markers) {
            markerArr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("atMillis", m.atMillis)
                    .put("label", m.label)
                    .apply { m.anchorSegmentId?.let { put("anchorSegmentId", it).put("anchorOffsetMillis", m.anchorOffsetMillis) } },
            )
        }
        return EditorCommandResult.success(
            JSONObject()
                .put("projectId", id)
                .put("name", proj.name)
                .put("durationMillis", proj.durationMillis)
                .put("connectedClipsFollow", proj.editorState.connectedClipsFollow)
                .put("subtitleCount", cues.size)
                .put("undoCount", undoSnapshotDir(id).listFiles()?.count { it.extension == "json" } ?: 0)
                .put("redoCount", redoSnapshotDir(id).listFiles()?.count { it.extension == "json" } ?: 0)
                .put("canvas", JSONObject()
                    .put("aspectRatio", proj.canvasSettings.aspectRatio.id)
                    .put("resolution", proj.canvasSettings.resolution.id)
                    .put("fps", proj.canvasSettings.fps.id)
                    .put("quality", proj.canvasSettings.quality.id))
                .put("segments", segArr)
                .put("audioSegments", audioArr)
                .put("textOverlays", textArr)
                .put("pipOverlays", pipArr)
                .put("markers", markerArr),
        )
    }

    private fun handleProjectRename(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val newName = cleanProjectName(params.optString("name", ""))
        if (newName.isBlank()) return EditorCommandResult.fail("新名称不能为空")
        return mutateProject(params) { proj, _ ->
            proj.copy(name = newName) to JSONObject().put("projectId", id).put("name", newName)
        }
    }

    private fun handleProjectDelete(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        if (!params.optBoolean("confirm", false)) {
            return EditorCommandResult.fail("删除草稿需显式传入 confirm=true（安全护栏：不会删原录像）")
        }
        val deleted = store.delete(id)
        if (!deleted) return EditorCommandResult.fail("草稿不存在或删除失败：$id")
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), null)
        return EditorCommandResult.success(JSONObject().put("deleted", true).put("projectId", id))
    }

    private fun handleProjectSnapshots(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val undo = listSnapshots(undoSnapshotDir(id)).map { it.nameWithoutExtension }
        val redo = listSnapshots(redoSnapshotDir(id)).map { it.nameWithoutExtension }
        return EditorCommandResult.success(
            JSONObject()
                .put("projectId", id)
                .put("undoSnapshots", JSONArray(undo))
                .put("redoSnapshots", JSONArray(redo)),
        )
    }

    private fun handleProjectUndo(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val current = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val undoDir = undoSnapshotDir(id)
        val latest = listSnapshots(undoDir).lastOrNull() ?: return EditorCommandResult.fail("没有可撤销的快照")
        val restored = decodeClipProject(runCatching { latest.readText(Charsets.UTF_8) }.getOrNull())
            ?: return EditorCommandResult.fail("撤销快照已损坏")
        val subBackup = File(undoDir, "${latest.nameWithoutExtension}.subtitles.jsonl")
        val curSub = projectSubtitlesFile(host.projectDir(id))
        val redoStem = writeSnapshot(
            dir = redoSnapshotDir(id),
            project = current,
            subtitlesFile = curSub.takeIf { subBackup.isFile && it.isFile },
        ) ?: return EditorCommandResult.fail("保存重做快照失败，已取消撤销")
        val saved = store.write(id, restored.copy(updatedAtMillis = nowProvider()))
        if (!saved) {
            removeSnapshotByStem(redoSnapshotDir(id), redoStem)
            return EditorCommandResult.fail("写回撤销状态失败")
        }
        if (subBackup.isFile) {
            val backupText = runCatching { subBackup.readText(Charsets.UTF_8) }.getOrNull()
            if (backupText != null) {
                runCatching { AtomicFiles.writeTextAtomic(curSub, backupText) }
            }
            runCatching { subBackup.delete() }
        }
        runCatching { latest.delete() }
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), id)
        return EditorCommandResult.success(
            JSONObject()
                .put("projectId", id)
                .put("restored", true)
                .put("durationMillis", restored.durationMillis)
                .put("segmentCount", restored.segments.size),
        )
    }

    private fun handleProjectRedo(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val current = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val redoDir = redoSnapshotDir(id)
        val latest = listSnapshots(redoDir).lastOrNull() ?: return EditorCommandResult.fail("没有可重做的快照")
        val restored = decodeClipProject(runCatching { latest.readText(Charsets.UTF_8) }.getOrNull())
            ?: return EditorCommandResult.fail("重做快照已损坏")
        val subBackup = File(redoDir, "${latest.nameWithoutExtension}.subtitles.jsonl")
        val curSub = projectSubtitlesFile(host.projectDir(id))
        val undoStem = writeSnapshot(
            dir = undoSnapshotDir(id),
            project = current,
            subtitlesFile = curSub.takeIf { subBackup.isFile && it.isFile },
        ) ?: return EditorCommandResult.fail("保存撤销快照失败，已取消重做")
        val saved = store.write(id, restored.copy(updatedAtMillis = nowProvider()))
        if (!saved) {
            removeSnapshotByStem(undoSnapshotDir(id), undoStem)
            return EditorCommandResult.fail("写回重做状态失败")
        }
        if (subBackup.isFile) {
            val backupText = runCatching { subBackup.readText(Charsets.UTF_8) }.getOrNull()
            if (backupText != null) {
                runCatching { AtomicFiles.writeTextAtomic(curSub, backupText) }
            }
            runCatching { subBackup.delete() }
        }
        runCatching { latest.delete() }
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), id)
        return EditorCommandResult.success(
            JSONObject()
                .put("projectId", id)
                .put("restored", true)
                .put("durationMillis", restored.durationMillis)
                .put("segmentCount", restored.segments.size),
        )
    }

    // ───────────────────── 素材管理 ─────────────────────

    private fun handleMediaList(params: JSONObject): EditorCommandResult {
        val id = params.optString("projectId", "").trim().takeIf { it.isNotEmpty() }
        val sessionsArr = JSONArray()
        val recRoot = host.recordingsRoot()
        if (recRoot.isDirectory) {
            for (s in RecordingStorage.sessions(recRoot)) {
                val rel = runCatching {
                    recRoot.toPath().toAbsolutePath().normalize()
                        .relativize(s.dir.toPath().toAbsolutePath().normalize()).toString().replace('\\', '/')
                }.getOrElse { s.dir.name }
                sessionsArr.put(
                    JSONObject()
                        .put("kind", ClipSourceKind.SESSION.key)
                        .put("ref", rel)
                        .put("platform", s.platformKey)
                        .put("roomId", s.roomId)
                        .put("segmentCount", s.segmentCount)
                        .put("totalBytes", s.totalBytes),
                )
            }
        }
        val importedArr = JSONArray()
        if (id != null && isValidProjectId(id)) {
            val mediaDir = mediaDirOf(host.projectDir(id))
            mediaDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(COPYING_SUFFIX) }
                ?.sortedBy { it.name }
                ?.forEach { f ->
                    importedArr.put(
                        JSONObject()
                            .put("kind", ClipSourceKind.FILE.key)
                            .put("ref", "media/${f.name}")
                            .put("displayName", importedDisplayName(f.name))
                            .put("sizeBytes", f.length()),
                    )
                }
        }
        return EditorCommandResult.success(
            JSONObject()
                .put("sessions", sessionsArr)
                .put("projectMedia", importedArr),
        )
    }

    private fun handleMediaImport(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        if (store.read(id) == null) return EditorCommandResult.fail("找不到草稿：$id")
        val pathStr = params.optString("path", "").trim()
        if (pathStr.isBlank()) return EditorCommandResult.fail("缺少素材文件路径 path")
        val src = File(pathStr)
        if (!src.isFile) return EditorCommandResult.fail("文件不存在：$pathStr")
        val projectDir = host.projectDir(id)
        val imported = runBlocking {
            importExternalMedia(projectDir, src.name, nowProvider()) { src.inputStream() }
        } ?: return EditorCommandResult.fail("导入素材失败：$pathStr")
        val relRef = "media/${imported.name}"
        val probe = runCatching { MediaProbe.probe(imported, host.resolveFfmpegPath()) }.getOrNull()
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), id)
        return EditorCommandResult.success(
            JSONObject()
                .put("kind", ClipSourceKind.FILE.key)
                .put("ref", relRef)
                .put("displayName", importedDisplayName(imported.name))
                .put("sizeBytes", imported.length())
                .put("durationMillis", probe?.durationMillis ?: 0L)
                .put("hasAudio", probe?.hasAudio ?: false)
                .put("width", probe?.width ?: 0)
                .put("height", probe?.height ?: 0),
        )
    }

    // ───────────────────── 画幅与草稿状态 ─────────────────────

    private fun applyCanvasSet(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val cs = proj.canvasSettings
        val next = cs.copy(
            aspectRatio = if (p.has("aspectRatio")) ClipAspectRatio.fromId(p.optString("aspectRatio")) else cs.aspectRatio,
            resolution = if (p.has("resolution")) ClipResolutionPreset.fromId(p.optString("resolution")) else cs.resolution,
            fps = if (p.has("fps")) ClipFpsPreset.fromId(p.optString("fps")) else cs.fps,
            quality = if (p.has("quality")) ClipExportQuality.fromId(p.optString("quality")) else cs.quality,
        )
        return proj.copy(canvasSettings = next) to JSONObject()
            .put("aspectRatio", next.aspectRatio.id)
            .put("resolution", next.resolution.id)
            .put("fps", next.fps.id)
            .put("quality", next.quality.id)
    }

    private fun applyEditorStateSet(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val st = proj.editorState
        val next = st.copy(
            markInMillis = if (p.has("markInMillis")) p.optLong("markInMillis", -1L).takeIf { it >= 0L } else st.markInMillis,
            markOutMillis = if (p.has("markOutMillis")) p.optLong("markOutMillis", -1L).takeIf { it >= 0L } else st.markOutMillis,
            exportMarkedRangeOnly = if (p.has("exportMarkedRangeOnly")) p.optBoolean("exportMarkedRangeOnly") else st.exportMarkedRangeOnly,
            mainTrackMuted = if (p.has("mainTrackMuted")) p.optBoolean("mainTrackMuted") else st.mainTrackMuted,
            mainTrackLocked = if (p.has("mainTrackLocked")) p.optBoolean("mainTrackLocked") else st.mainTrackLocked,
            subtitleTrackLocked = if (p.has("subtitleTrackLocked")) p.optBoolean("subtitleTrackLocked") else st.subtitleTrackLocked,
            showSubtitles = if (p.has("showSubtitles")) p.optBoolean("showSubtitles") else st.showSubtitles,
            showDanmaku = if (p.has("showDanmaku")) p.optBoolean("showDanmaku") else st.showDanmaku,
            showGiftHighlights = if (p.has("showGiftHighlights")) p.optBoolean("showGiftHighlights") else st.showGiftHighlights,
            burnDanmaku = if (p.has("burnDanmaku")) p.optBoolean("burnDanmaku") else st.burnDanmaku,
            includeNormalDanmaku = if (p.has("includeNormalDanmaku")) p.optBoolean("includeNormalDanmaku") else st.includeNormalDanmaku,
            includeSuperChat = if (p.has("includeSuperChat")) p.optBoolean("includeSuperChat") else st.includeSuperChat,
            burnGiftBanners = if (p.has("burnGiftBanners")) p.optBoolean("burnGiftBanners") else st.burnGiftBanners,
            connectedClipsFollow = if (p.has("connectedClipsFollow")) p.optBoolean("connectedClipsFollow") else st.connectedClipsFollow,
            subtitleMode = if (p.has("subtitleMode")) p.optString("subtitleMode", "").takeIf { it.isNotBlank() } else st.subtitleMode,
            hardwareAcceleration = if (p.has("hardwareAcceleration")) p.optString("hardwareAcceleration", "").takeIf { it.isNotBlank() } else st.hardwareAcceleration,
        )
        return proj.copy(editorState = next) to JSONObject()
            .put("connectedClipsFollow", next.connectedClipsFollow)
            .put("exportMarkedRangeOnly", next.exportMarkedRangeOnly)
            .put("mainTrackMuted", next.mainTrackMuted)
    }

    // ───────────────────── 主轨操作 ─────────────────────

    private fun applyClipAdd(
        proj: ClipProject,
        p: JSONObject,
        requireInsertAt: Boolean = false,
    ): Pair<ClipProject, JSONObject> {
        val type = p.optString("type", "video").lowercase()
        val source = parseSource(p)
        val segId = p.optString("id", "").ifBlank { UUID.randomUUID().toString() }
        val seg: ClipSegment = if (type == "still") {
            val dur = p.optLong("durationMillis", 3_000L)
            sanitizeClipSegment(ClipSegment.Still(id = segId, source = source, durationMillis = dur))
                ?: throw IllegalArgumentException("图片片段参数不合法（需 kind=file 且 ref 非空）")
        } else {
            val inMs = p.optLong("inMillis", p.optLong("inMs", 0L)).coerceAtLeast(0L)
            val explicitOut = when {
                p.has("outMillis") -> p.optLong("outMillis", -1L)
                p.has("outMs") -> p.optLong("outMs", -1L)
                p.has("durationMillis") -> inMs + p.optLong("durationMillis", 0L)
                else -> -1L
            }
            val outMs = if (explicitOut > inMs) {
                explicitOut
            } else {
                val probed = probeDurationForSource(requireProjectId(p), source)
                if (probed > inMs) probed else throw IllegalArgumentException("无法探测素材时长，请显式传入 outMillis")
            }
            sanitizeClipSegment(
                ClipSegment.Video(
                    id = segId,
                    source = source,
                    range = ClipRange(inMs, outMs),
                    volume = if (p.has("volume")) p.optDouble("volume", 1.0).toFloat() else ClipProject.DEFAULT_VOLUME,
                    muted = p.optBoolean("muted", false),
                    speed = if (p.has("speed")) p.optDouble("speed", 1.0).toFloat() else ClipProject.DEFAULT_SPEED,
                    reversed = p.optBoolean("reversed", false),
                    disabled = p.optBoolean("disabled", false),
                ),
            ) ?: throw IllegalArgumentException("视频片段参数不合法")
        }
        val insertAt = when {
            p.has("atMillis") -> p.optLong("atMillis", -1L)
            p.has("insertAtMs") -> p.optLong("insertAtMs", -1L)
            requireInsertAt -> throw IllegalArgumentException("clip.insert_at 需传入 atMillis")
            else -> -1L
        }
        val nextProject = if (insertAt >= 0L && proj.segments.isNotEmpty()) {
            val dropped = insertAtTime(proj.segments, insertAt, seg)
            remapConnectedClipsForProject(proj, dropped.segments, MainEditKind.INSERT)
        } else {
            proj.copy(segments = proj.segments + seg)
        }
        return nextProject to JSONObject()
            .put("segmentId", seg.id)
            .put("durationMillis", nextProject.durationMillis)
            .put("segmentCount", nextProject.segments.size)
    }

    private fun applyClipRemove(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val idx = resolveSegmentIndex(proj.segments, p)
        val removed = proj.segments[idx]
        val nextSegments = deleteSegment(proj.segments, idx)
        val next = remapConnectedClipsForProject(proj, nextSegments, MainEditKind.DELETE)
        return next to JSONObject()
            .put("removedSegmentId", removed.id)
            .put("durationMillis", next.durationMillis)
            .put("segmentCount", next.segments.size)
    }

    private fun applyClipMove(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val from = resolveSegmentIndex(proj.segments, p, indexKey = "fromIndex", idKey = "segmentId")
        val to = p.optInt("toIndex", -1)
        if (to !in proj.segments.indices) throw IllegalArgumentException("toIndex 越界：$to")
        val nextSegments = reorderSegments(proj.segments, from, to)
        val next = remapConnectedClipsForProject(proj, nextSegments, MainEditKind.MOVE)
        return next to JSONObject().put("fromIndex", from).put("toIndex", to)
    }

    private fun applyClipSplit(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val atMs = p.optLong("atMillis", -1L)
        if (atMs < 0L) throw IllegalArgumentException("缺少拆分时间点 atMillis")
        val hit = resolvePlayheadSegment(proj.segments, atMs)
            ?: throw IllegalArgumentException("时间点不在任何片段内：$atMs")
        val (idx, localMs) = hit
        val pair = splitSegment(proj.segments[idx], localMs)
            ?: throw IllegalArgumentException("拆分点太靠近片段边缘，无法拆分")
        val nextSegments = proj.segments.toMutableList().apply {
            removeAt(idx)
            add(idx, pair.first)
            add(idx + 1, pair.second)
        }
        val next = remapConnectedClipsForProject(proj, nextSegments, MainEditKind.SPLIT)
        return next to JSONObject()
            .put("leftId", pair.first.id)
            .put("rightId", pair.second.id)
            .put("segmentCount", next.segments.size)
    }

    private fun applyClipTrim(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val idx = resolveSegmentIndex(proj.segments, p)
        val edge = if (p.optString("edge", "right").equals("left", ignoreCase = true)) TrimEdge.LEFT else TrimEdge.RIGHT
        val delta = p.optLong("deltaMillis", 0L)
        val target = proj.segments[idx]
        val maxOut = if (target is ClipSegment.Video) {
            probeDurationForSource(requireProjectId(p), target.source).takeIf { it > 0L } ?: Long.MAX_VALUE
        } else Long.MAX_VALUE
        val resized = resizeSegment(target, edge, delta, maxOutMillis = maxOut)
        val nextSegments = proj.segments.toMutableList().apply { set(idx, resized) }
        val kind = if (edge == TrimEdge.LEFT) MainEditKind.TRIM_LEFT else MainEditKind.TRIM_RIGHT
        val next = remapConnectedClipsForProject(proj, nextSegments, kind)
        return next to JSONObject().put("segmentId", resized.id).put("durationMillis", resized.durationMillis)
    }

    private fun applyClipTrimToPlayhead(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val atMs = p.optLong("atMillis", -1L)
        val edge = if (p.optString("edge", "right").equals("left", ignoreCase = true)) TrimEdge.LEFT else TrimEdge.RIGHT
        val res = trimSegmentToPlayhead(proj.segments, atMs, edge)
            ?: throw IllegalArgumentException("无法在该位置裁剪片段：$atMs")
        val nextSegments = res.first
        val kind = if (edge == TrimEdge.LEFT) MainEditKind.TRIM_LEFT else MainEditKind.TRIM_RIGHT
        val next = remapConnectedClipsForProject(proj, nextSegments, kind)
        return next to JSONObject().put("durationMillis", next.durationMillis)
    }

    private fun applyClipDuplicate(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val idx = resolveSegmentIndex(proj.segments, p)
        val target = proj.segments[idx]
        val oldIds = proj.segments.mapTo(HashSet()) { it.id }
        val nextSegments = duplicateSegmentsByIds(proj.segments, setOf(target.id))
        val createdIds = nextSegments.map { it.id }.filterNot { it in oldIds }
        val next = remapConnectedClipsForProject(proj, nextSegments, MainEditKind.INSERT)
        return next to JSONObject()
            .put("createdSegmentIds", JSONArray(createdIds))
            .put("durationMillis", next.durationMillis)
    }

    private fun applyClipUpdate(proj: ClipProject, p: JSONObject, mode: String): Pair<ClipProject, JSONObject> {
        val idx = resolveSegmentIndex(proj.segments, p)
        val target = proj.segments[idx]
        val updated: ClipSegment = when (mode) {
            "speed" -> {
                val v = target as? ClipSegment.Video ?: throw IllegalArgumentException("图片片段不支持调速")
                v.copy(speed = sanitizeSpeed(p.optDouble("speed", v.speed.toDouble()).toFloat()))
            }
            "reverse" -> {
                val v = target as? ClipSegment.Video ?: throw IllegalArgumentException("图片片段不支持倒放")
                v.copy(reversed = if (p.has("reversed")) p.optBoolean("reversed") else !v.reversed)
            }
            "volume" -> {
                val v = target as? ClipSegment.Video ?: throw IllegalArgumentException("图片片段不支持音量")
                v.copy(volume = sanitizeVolume(p.optDouble("volume", v.volume.toDouble()).toFloat()))
            }
            "mute" -> {
                val v = target as? ClipSegment.Video ?: throw IllegalArgumentException("图片片段不支持静音")
                v.copy(muted = if (p.has("muted")) p.optBoolean("muted") else !v.muted)
            }
            "disable" -> when (target) {
                is ClipSegment.Video -> target.copy(disabled = if (p.has("disabled")) p.optBoolean("disabled") else !target.disabled)
                is ClipSegment.Still -> target.copy(disabled = if (p.has("disabled")) p.optBoolean("disabled") else !target.disabled)
            }
            "fades" -> {
                val v = target as? ClipSegment.Video ?: throw IllegalArgumentException("图片片段不支持视频淡入淡出")
                val (vIn, vOut) = sanitizeFadePair(
                    if (p.has("fadeInMillis")) p.optLong("fadeInMillis") else v.fadeInMillis,
                    if (p.has("fadeOutMillis")) p.optLong("fadeOutMillis") else v.fadeOutMillis,
                    v.durationMillis,
                )
                val (aIn, aOut) = sanitizeFadePair(
                    if (p.has("audioFadeInMillis")) p.optLong("audioFadeInMillis") else v.audioFadeInMillis,
                    if (p.has("audioFadeOutMillis")) p.optLong("audioFadeOutMillis") else v.audioFadeOutMillis,
                    v.durationMillis,
                )
                v.copy(fadeInMillis = vIn, fadeOutMillis = vOut, audioFadeInMillis = aIn, audioFadeOutMillis = aOut)
            }
            "transform" -> {
                val cur = when (target) {
                    is ClipSegment.Video -> target.transform
                    is ClipSegment.Still -> target.transform
                }
                val t = sanitizeClipTransform(
                    cur.copy(
                        scale = if (p.has("scale")) p.optDouble("scale").toFloat() else cur.scale,
                        offsetX = if (p.has("offsetX")) p.optDouble("offsetX").toFloat() else cur.offsetX,
                        offsetY = if (p.has("offsetY")) p.optDouble("offsetY").toFloat() else cur.offsetY,
                        rotationDeg = if (p.has("rotationDeg")) p.optDouble("rotationDeg").toFloat() else cur.rotationDeg,
                        flipH = if (p.has("flipH")) p.optBoolean("flipH") else cur.flipH,
                        flipV = if (p.has("flipV")) p.optBoolean("flipV") else cur.flipV,
                        opacity = if (p.has("opacity")) p.optDouble("opacity").toFloat() else cur.opacity,
                        backgroundMode = if (p.has("backgroundMode")) ClipBackgroundMode.fromId(p.optString("backgroundMode")) else cur.backgroundMode,
                    ),
                )
                when (target) {
                    is ClipSegment.Video -> target.copy(transform = t)
                    is ClipSegment.Still -> target.copy(transform = t)
                }
            }
            "color" -> {
                val cur = when (target) {
                    is ClipSegment.Video -> target.colorAdjust
                    is ClipSegment.Still -> target.colorAdjust
                }
                val c = sanitizeClipColorAdjust(
                    cur.copy(
                        brightness = if (p.has("brightness")) p.optDouble("brightness").toFloat() else cur.brightness,
                        contrast = if (p.has("contrast")) p.optDouble("contrast").toFloat() else cur.contrast,
                        saturation = if (p.has("saturation")) p.optDouble("saturation").toFloat() else cur.saturation,
                        temperature = if (p.has("temperature")) p.optDouble("temperature").toFloat() else cur.temperature,
                        sharpen = if (p.has("sharpen")) p.optDouble("sharpen").toFloat() else cur.sharpen,
                    ),
                )
                when (target) {
                    is ClipSegment.Video -> target.copy(colorAdjust = c)
                    is ClipSegment.Still -> target.copy(colorAdjust = c)
                }
            }
            "transition" -> {
                val type = ClipTransitionType.fromId(p.optString("type", "none"))
                val tr = if (type == ClipTransitionType.NONE) {
                    null
                } else {
                    sanitizeClipTransition(ClipTransition(type, p.optLong("durationMillis", DEFAULT_TRANSITION_MILLIS)))
                }
                when (target) {
                    is ClipSegment.Video -> target.copy(transitionOut = tr)
                    is ClipSegment.Still -> target.copy(transitionOut = tr)
                }
            }
            else -> target
        }
        val clean = sanitizeClipSegment(updated) ?: throw IllegalArgumentException("更新后的片段参数不合法")
        val nextSegments = proj.segments.toMutableList().apply { set(idx, clean) }
        val next = if (mode == "speed") {
            remapConnectedClipsForProject(proj, nextSegments, MainEditKind.SPEED_SCALE)
        } else {
            proj.copy(segments = nextSegments)
        }
        return next to JSONObject()
            .put("segmentId", clean.id)
            .put("durationMillis", next.durationMillis)
    }

    // ───────────────────── 关联轨道与标记 ─────────────────────

    private fun applyAudioAdd(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val source = parseSource(p)
        val inMs = p.optLong("inMillis", 0L).coerceAtLeast(0L)
        val explicitOut = if (p.has("outMillis")) p.optLong("outMillis", -1L) else if (p.has("durationMillis")) inMs + p.optLong("durationMillis") else -1L
        val outMs = if (explicitOut > inMs) {
            explicitOut
        } else {
            val probed = probeDurationForSource(requireProjectId(p), source)
            if (probed > inMs) probed else throw IllegalArgumentException("无法探测音频时长，请显式传入 outMillis")
        }
        val startAt = p.optLong("startAtMillis", 0L).coerceAtLeast(0L)
        val (anchorId, anchorOff) = if (p.optBoolean("bindAnchor", proj.editorState.connectedClipsFollow)) {
            bindAnchorAt(startAt, proj.segments)
        } else null to 0L
        val seg = sanitizeClipAudioSegment(
            ClipAudioSegment(
                id = p.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                source = source,
                range = ClipRange(inMs, outMs),
                startAtMillis = startAt,
                volume = if (p.has("volume")) p.optDouble("volume", 1.0).toFloat() else ClipProject.DEFAULT_VOLUME,
                muted = p.optBoolean("muted", false),
                fadeInMillis = p.optLong("fadeInMillis", 0L),
                fadeOutMillis = p.optLong("fadeOutMillis", 0L),
                disabled = p.optBoolean("disabled", false),
                anchorSegmentId = anchorId,
                anchorOffsetMillis = anchorOff,
            ),
        ) ?: throw IllegalArgumentException("音频片段参数不合法")
        return proj.copy(audioSegments = proj.audioSegments + seg) to JSONObject().put("audioId", seg.id)
    }

    private fun applyAudioUpdate(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val id = p.optString("audioId", p.optString("id", "")).trim()
        val cur = proj.audioSegments.firstOrNull { it.id == id } ?: throw IllegalArgumentException("找不到音频片段：$id")
        val nextStart = if (p.has("startAtMillis")) p.optLong("startAtMillis").coerceAtLeast(0L) else cur.startAtMillis
        val (anchorId, anchorOff) = when {
            p.has("bindAnchor") && !p.optBoolean("bindAnchor") -> null to 0L
            p.has("bindAnchor") && p.optBoolean("bindAnchor") -> bindAnchorAt(nextStart, proj.segments)
            p.has("startAtMillis") && cur.anchorSegmentId != null -> bindAnchorAt(nextStart, proj.segments)
            else -> cur.anchorSegmentId to cur.anchorOffsetMillis
        }
        val next = sanitizeClipAudioSegment(
            cur.copy(
                startAtMillis = nextStart,
                volume = if (p.has("volume")) p.optDouble("volume").toFloat() else cur.volume,
                muted = if (p.has("muted")) p.optBoolean("muted") else cur.muted,
                fadeInMillis = if (p.has("fadeInMillis")) p.optLong("fadeInMillis") else cur.fadeInMillis,
                fadeOutMillis = if (p.has("fadeOutMillis")) p.optLong("fadeOutMillis") else cur.fadeOutMillis,
                disabled = if (p.has("disabled")) p.optBoolean("disabled") else cur.disabled,
                anchorSegmentId = anchorId,
                anchorOffsetMillis = anchorOff,
            ),
        ) ?: throw IllegalArgumentException("音频参数不合法")
        return proj.copy(audioSegments = proj.audioSegments.map { if (it.id == id) next else it }) to JSONObject().put("audioId", id)
    }

    private fun applyAudioRemove(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val id = p.optString("audioId", p.optString("id", "")).trim()
        val next = proj.audioSegments.filterNot { it.id == id }
        if (next.size == proj.audioSegments.size) throw IllegalArgumentException("找不到音频片段：$id")
        return proj.copy(audioSegments = next) to JSONObject().put("removedAudioId", id)
    }

    private fun applyTextAdd(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val text = p.optString("text", "")
        val startAt = p.optLong("startAtMillis", 0L).coerceAtLeast(0L)
        val (anchorId, anchorOff) = if (p.optBoolean("bindAnchor", proj.editorState.connectedClipsFollow)) {
            bindAnchorAt(startAt, proj.segments)
        } else null to 0L
        val overlay = sanitizeClipTextOverlay(
            ClipTextOverlay(
                id = p.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                text = text,
                startAtMillis = startAt,
                durationMillis = p.optLong("durationMillis", DEFAULT_TEXT_OVERLAY_MILLIS),
                posX = if (p.has("posX")) p.optDouble("posX").toFloat() else 0.5f,
                posY = if (p.has("posY")) p.optDouble("posY").toFloat() else 0.16f,
                fontSize = if (p.has("fontSize")) p.optInt("fontSize") else 42,
                colorHex = p.optString("colorHex", "#FFFFFF"),
                bgAlpha = if (p.has("bgAlpha")) p.optDouble("bgAlpha").toFloat() else 0.35f,
                disabled = p.optBoolean("disabled", false),
                anchorSegmentId = anchorId,
                anchorOffsetMillis = anchorOff,
            ),
        ) ?: throw IllegalArgumentException("文字内容不能为空")
        return proj.copy(textOverlays = proj.textOverlays + overlay) to JSONObject().put("textId", overlay.id)
    }

    private fun applyTextUpdate(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val id = p.optString("textId", p.optString("id", "")).trim()
        val cur = proj.textOverlays.firstOrNull { it.id == id } ?: throw IllegalArgumentException("找不到文字叠加层：$id")
        val nextStart = if (p.has("startAtMillis")) p.optLong("startAtMillis").coerceAtLeast(0L) else cur.startAtMillis
        val (anchorId, anchorOff) = when {
            p.has("bindAnchor") && !p.optBoolean("bindAnchor") -> null to 0L
            p.has("bindAnchor") && p.optBoolean("bindAnchor") -> bindAnchorAt(nextStart, proj.segments)
            p.has("startAtMillis") && cur.anchorSegmentId != null -> bindAnchorAt(nextStart, proj.segments)
            else -> cur.anchorSegmentId to cur.anchorOffsetMillis
        }
        val next = sanitizeClipTextOverlay(
            cur.copy(
                text = if (p.has("text")) p.optString("text") else cur.text,
                startAtMillis = nextStart,
                durationMillis = if (p.has("durationMillis")) p.optLong("durationMillis") else cur.durationMillis,
                posX = if (p.has("posX")) p.optDouble("posX").toFloat() else cur.posX,
                posY = if (p.has("posY")) p.optDouble("posY").toFloat() else cur.posY,
                fontSize = if (p.has("fontSize")) p.optInt("fontSize") else cur.fontSize,
                colorHex = if (p.has("colorHex")) p.optString("colorHex") else cur.colorHex,
                bgAlpha = if (p.has("bgAlpha")) p.optDouble("bgAlpha").toFloat() else cur.bgAlpha,
                disabled = if (p.has("disabled")) p.optBoolean("disabled") else cur.disabled,
                anchorSegmentId = anchorId,
                anchorOffsetMillis = anchorOff,
            ),
        ) ?: throw IllegalArgumentException("文字内容不能为空")
        return proj.copy(textOverlays = proj.textOverlays.map { if (it.id == id) next else it }) to JSONObject().put("textId", id)
    }

    private fun applyTextRemove(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val id = p.optString("textId", p.optString("id", "")).trim()
        val next = proj.textOverlays.filterNot { it.id == id }
        if (next.size == proj.textOverlays.size) throw IllegalArgumentException("找不到文字叠加层：$id")
        return proj.copy(textOverlays = next) to JSONObject().put("removedTextId", id)
    }

    private fun applyPipAdd(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val source = parseSource(p)
        val startAt = p.optLong("startAtMillis", 0L).coerceAtLeast(0L)
        val (anchorId, anchorOff) = if (p.optBoolean("bindAnchor", proj.editorState.connectedClipsFollow)) {
            bindAnchorAt(startAt, proj.segments)
        } else null to 0L
        val overlay = sanitizeClipPipOverlay(
            ClipPipOverlay(
                id = p.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                source = source,
                startAtMillis = startAt,
                durationMillis = p.optLong("durationMillis", DEFAULT_PIP_OVERLAY_MILLIS),
                posX = if (p.has("posX")) p.optDouble("posX").toFloat() else 0.82f,
                posY = if (p.has("posY")) p.optDouble("posY").toFloat() else 0.2f,
                scale = if (p.has("scale")) p.optDouble("scale").toFloat() else 0.28f,
                opacity = if (p.has("opacity")) p.optDouble("opacity").toFloat() else 1f,
                disabled = p.optBoolean("disabled", false),
                anchorSegmentId = anchorId,
                anchorOffsetMillis = anchorOff,
            ),
        ) ?: throw IllegalArgumentException("画中画素材参数不合法")
        return proj.copy(pipOverlays = proj.pipOverlays + overlay) to JSONObject().put("pipId", overlay.id)
    }

    private fun applyPipUpdate(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val id = p.optString("pipId", p.optString("id", "")).trim()
        val cur = proj.pipOverlays.firstOrNull { it.id == id } ?: throw IllegalArgumentException("找不到画中画：$id")
        val nextStart = if (p.has("startAtMillis")) p.optLong("startAtMillis").coerceAtLeast(0L) else cur.startAtMillis
        val (anchorId, anchorOff) = when {
            p.has("bindAnchor") && !p.optBoolean("bindAnchor") -> null to 0L
            p.has("bindAnchor") && p.optBoolean("bindAnchor") -> bindAnchorAt(nextStart, proj.segments)
            p.has("startAtMillis") && cur.anchorSegmentId != null -> bindAnchorAt(nextStart, proj.segments)
            else -> cur.anchorSegmentId to cur.anchorOffsetMillis
        }
        val next = sanitizeClipPipOverlay(
            cur.copy(
                startAtMillis = nextStart,
                durationMillis = if (p.has("durationMillis")) p.optLong("durationMillis") else cur.durationMillis,
                posX = if (p.has("posX")) p.optDouble("posX").toFloat() else cur.posX,
                posY = if (p.has("posY")) p.optDouble("posY").toFloat() else cur.posY,
                scale = if (p.has("scale")) p.optDouble("scale").toFloat() else cur.scale,
                opacity = if (p.has("opacity")) p.optDouble("opacity").toFloat() else cur.opacity,
                disabled = if (p.has("disabled")) p.optBoolean("disabled") else cur.disabled,
                anchorSegmentId = anchorId,
                anchorOffsetMillis = anchorOff,
            ),
        ) ?: throw IllegalArgumentException("画中画参数不合法")
        return proj.copy(pipOverlays = proj.pipOverlays.map { if (it.id == id) next else it }) to JSONObject().put("pipId", id)
    }

    private fun applyPipRemove(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val id = p.optString("pipId", p.optString("id", "")).trim()
        val next = proj.pipOverlays.filterNot { it.id == id }
        if (next.size == proj.pipOverlays.size) throw IllegalArgumentException("找不到画中画：$id")
        return proj.copy(pipOverlays = next) to JSONObject().put("removedPipId", id)
    }

    private fun applyMarkerAdd(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val atMs = p.optLong("atMillis", 0L).coerceAtLeast(0L)
        val (anchorId, anchorOff) = if (p.optBoolean("bindAnchor", proj.editorState.connectedClipsFollow)) {
            bindAnchorAt(atMs, proj.segments)
        } else null to 0L
        val marker = sanitizeClipMarker(
            ClipMarker(
                id = p.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                atMillis = atMs,
                label = p.optString("label", ""),
                anchorSegmentId = anchorId,
                anchorOffsetMillis = anchorOff,
            ),
        )
        return proj.copy(markers = (proj.markers + marker).sortedBy { it.atMillis }) to JSONObject().put("markerId", marker.id)
    }

    private fun applyMarkerUpdate(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val id = p.optString("markerId", p.optString("id", "")).trim()
        val cur = proj.markers.firstOrNull { it.id == id } ?: throw IllegalArgumentException("找不到标记：$id")
        val nextAt = if (p.has("atMillis")) p.optLong("atMillis").coerceAtLeast(0L) else cur.atMillis
        val (anchorId, anchorOff) = if (p.has("atMillis") && cur.anchorSegmentId != null) {
            bindAnchorAt(nextAt, proj.segments)
        } else cur.anchorSegmentId to cur.anchorOffsetMillis
        val next = sanitizeClipMarker(
            cur.copy(
                atMillis = nextAt,
                label = if (p.has("label")) p.optString("label") else cur.label,
                anchorSegmentId = anchorId,
                anchorOffsetMillis = anchorOff,
            ),
        )
        return proj.copy(markers = proj.markers.map { if (it.id == id) next else it }.sortedBy { it.atMillis }) to JSONObject().put("markerId", id)
    }

    private fun applyMarkerRemove(proj: ClipProject, p: JSONObject): Pair<ClipProject, JSONObject> {
        val id = p.optString("markerId", p.optString("id", "")).trim()
        val next = proj.markers.filterNot { it.id == id }
        if (next.size == proj.markers.size) throw IllegalArgumentException("找不到标记：$id")
        return proj.copy(markers = next) to JSONObject().put("removedMarkerId", id)
    }

    // ───────────────────── 弹幕分析 ─────────────────────

    private fun handleDanmakuDensity(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val proj = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val resolver = newResolver(id)
        val targetBuckets = params.optInt("buckets", 60).coerceIn(5, 300)
        val timestamps = projectDanmakuTimestamps(
            segments = proj.segments,
            sessionDirOf = { src -> sessionDirForSource(src) },
            materialOf = { resolver.resolve(it) },
        )
        val buckets = densityBuckets(timestamps, proj.durationMillis, targetBuckets)
        val arr = JSONArray()
        for (b in buckets) {
            arr.put(
                JSONObject()
                    .put("startMillis", b.startMillis)
                    .put("endMillis", b.endMillis)
                    .put("count", b.count)
                    .put("ratio", b.ratio.toDouble()),
            )
        }
        return EditorCommandResult.success(
            JSONObject()
                .put("totalDanmaku", timestamps.size)
                .put("durationMillis", proj.durationMillis)
                .put("buckets", arr),
        )
    }

    private fun handleDanmakuPeaks(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val proj = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val resolver = newResolver(id)
        val topN = params.optInt("topN", 5).coerceIn(1, 50)
        val windowBuckets = params.optInt("buckets", 60).coerceIn(10, 300)
        val timestamps = projectDanmakuTimestamps(
            segments = proj.segments,
            sessionDirOf = { src -> sessionDirForSource(src) },
            materialOf = { resolver.resolve(it) },
        )
        val buckets = densityBuckets(timestamps, proj.durationMillis, windowBuckets)
        val peaks = buckets.sortedByDescending { it.count }.take(topN).sortedBy { it.startMillis }
        val arr = JSONArray()
        for (p in peaks) {
            arr.put(
                JSONObject()
                    .put("startMillis", p.startMillis)
                    .put("endMillis", p.endMillis)
                    .put("count", p.count)
                    .put("ratio", p.ratio.toDouble()),
            )
        }
        return EditorCommandResult.success(
            JSONObject()
                .put("totalDanmaku", timestamps.size)
                .put("peaks", arr),
        )
    }

    private fun handleDanmakuGifts(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val proj = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val resolver = newResolver(id)
        val minRmb = params.optInt("minPriceRmb", 10).coerceAtLeast(0)
        val markers = projectGiftMarkers(
            segments = proj.segments,
            totalDurationMillis = proj.durationMillis,
            sessionDirOf = { src -> sessionDirForSource(src) },
            minPriceRmb = minRmb,
            materialOf = { resolver.resolve(it) },
        )
        val arr = JSONArray()
        for (m in markers) {
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("atMillis", m.atMillis)
                    .put("endMillis", m.endMillis)
                    .put("clipStartMillis", m.clipStartMs)
                    .put("clipEndMillis", m.clipEndMs)
                    .put("totalYuan", m.totalYuan)
                    .put("eventCount", m.eventCount)
                    .put("title", m.title)
                    .put("subtitle", m.subtitle),
            )
        }
        return EditorCommandResult.success(JSONObject().put("gifts", arr))
    }

    // ───────────────────── 字幕管理 ─────────────────────

    private fun loadIndexedSubtitleItems(projectDir: File): List<EditorSubtitleItem> {
        val sorted = loadProjectSubtitles(projectDir)
            .sortedWith(compareBy({ it.startMillis }, { it.endMillis }))
        return sorted.mapIndexed { idx, cue -> EditorSubtitleItem(id = "cue_$idx", cue = cue) }
    }

    private fun handleSubtitleList(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        if (store.read(id) == null) return EditorCommandResult.fail("找不到草稿：$id")
        val items = loadIndexedSubtitleItems(host.projectDir(id))
        val limit = params.optInt("limit", 200).coerceIn(1, 2000)
        val offset = params.optInt("offset", 0).coerceAtLeast(0)
        val arr = JSONArray()
        for (item in items.drop(offset).take(limit)) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("startMillis", item.startMillis)
                    .put("endMillis", item.endMillis)
                    .put("source", item.source)
                    .put("translation", item.translation),
            )
        }
        return EditorCommandResult.success(
            JSONObject()
                .put("total", items.size)
                .put("offset", offset)
                .put("items", arr),
        )
    }

    private fun handleSubtitleImportSrt(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        if (store.read(id) == null) return EditorCommandResult.fail("找不到草稿：$id")
        val srtText = when {
            params.has("srtText") -> params.optString("srtText")
            params.has("path") -> {
                val f = File(params.optString("path"))
                if (!f.isFile) return EditorCommandResult.fail("SRT 文件不存在：${f.path}")
                f.readText(Charsets.UTF_8)
            }
            else -> return EditorCommandResult.fail("需传入 srtText 或 path")
        }
        val cues = parseSrt(srtText)
        saveProjectSubtitles(host.projectDir(id), cues)
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), id)
        return EditorCommandResult.success(JSONObject().put("importedCount", cues.size))
    }

    private fun handleSubtitleExportSrt(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        if (store.read(id) == null) return EditorCommandResult.fail("找不到草稿：$id")
        val cues = loadProjectSubtitles(host.projectDir(id))
        val srt = formatSrt(cues)
        val outPath = params.optString("path", "").trim()
        if (outPath.isNotEmpty()) {
            val outFile = File(outPath).absoluteFile
            if (!isPathAllowed(outFile, host.editingRoot(), params.optBoolean("allowOutsideWorkspace", false))) {
                return EditorCommandResult.fail("拒绝写出到工作区以外的路径（如需放行请显式传 allowOutsideWorkspace=true）：$outPath")
            }
            if (outFile.exists() && !params.optBoolean("overwrite", false)) {
                return EditorCommandResult.fail("目标文件已存在，如需覆盖请传 overwrite=true：$outPath")
            }
            AtomicFiles.writeTextAtomic(outFile, srt)
            return EditorCommandResult.success(JSONObject().put("path", outFile.absolutePath).put("count", cues.size))
        }
        return EditorCommandResult.success(JSONObject().put("count", cues.size).put("srtText", srt))
    }

    private fun handleSubtitleMutate(params: JSONObject, mode: String): EditorCommandResult {
        val id = requireProjectId(params)
        val proj = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val dir = host.projectDir(id)
        val items = loadIndexedSubtitleItems(dir)
        val (next, extra) = when (mode) {
            "add" -> {
                val (list, created) = addCueAt(
                    items = items,
                    startMillis = params.optLong("startMillis", 0L),
                    durationMillis = params.optLong("durationMillis", DEFAULT_NEW_SUBTITLE_MILLIS),
                    source = params.optString("source", "新字幕"),
                    translation = params.optString("translation", ""),
                    totalDurationMs = proj.durationMillis.takeIf { it > 0L },
                )
                list to JSONObject().put("cueId", created.id)
            }
            "update" -> {
                val cueId = params.optString("cueId", "")
                val idx = params.optInt("index", -1)
                val target = items.firstOrNull { it.id == cueId } ?: items.getOrNull(idx)
                    ?: return EditorCommandResult.fail("找不到字幕条目")
                var list = if (params.has("source") || params.has("translation")) {
                    updateCueText(
                        items,
                        target.id,
                        if (pHasNonNull(params, "source")) params.optString("source") else target.source,
                        if (pHasNonNull(params, "translation")) params.optString("translation") else target.translation,
                    )
                } else items
                if (params.has("startMillis") || params.has("endMillis")) {
                    list = updateCueTiming(
                        list,
                        target.id,
                        if (params.has("startMillis")) params.optLong("startMillis") else target.startMillis,
                        if (params.has("endMillis")) params.optLong("endMillis") else target.endMillis,
                        totalDurationMs = proj.durationMillis.takeIf { it > 0L },
                    )
                }
                list to JSONObject().put("cueId", target.id)
            }
            "split" -> {
                val cueId = params.optString("cueId", "")
                val idx = params.optInt("index", -1)
                val target = items.firstOrNull { it.id == cueId } ?: items.getOrNull(idx)
                    ?: return EditorCommandResult.fail("找不到字幕条目")
                val (list, rightId) = splitCueAt(items, target.id, params.optLong("atMillis", -1L))
                if (rightId == null) return EditorCommandResult.fail("拆分时间点不合法")
                list to JSONObject().put("rightCueId", rightId)
            }
            "merge" -> {
                val cueId = params.optString("cueId", "")
                val idx = params.optInt("index", -1)
                val target = items.firstOrNull { it.id == cueId } ?: items.getOrNull(idx)
                    ?: return EditorCommandResult.fail("找不到字幕条目")
                val (list, mergedId) = mergeWithNextCue(items, target.id)
                if (mergedId == null) return EditorCommandResult.fail("无法与下一条合并")
                list to JSONObject().put("mergedCueId", mergedId)
            }
            "delete" -> {
                val cueId = params.optString("cueId", "")
                val idx = params.optInt("index", -1)
                val target = items.firstOrNull { it.id == cueId } ?: items.getOrNull(idx)
                    ?: return EditorCommandResult.fail("找不到字幕条目")
                deleteCue(items, target.id) to JSONObject().put("deletedIndex", items.indexOfFirst { it.id == target.id })
            }
            "shift" -> {
                val delta = params.optLong("deltaMillis", 0L)
                shiftAllCues(items, delta, totalDurationMs = proj.durationMillis.takeIf { it > 0L }) to
                    JSONObject().put("deltaMillis", delta)
            }
            else -> return EditorCommandResult.fail("不支持的字幕操作：$mode")
        }
        saveProjectSubtitles(dir, unwrapSubtitleCues(next))
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), id)
        return EditorCommandResult.success(extra.put("total", next.size))
    }

    // ───────────────────── 智能剪口播 ─────────────────────

    private fun handleSpeechCut(params: JSONObject, apply: Boolean): EditorCommandResult {
        val id = requireProjectId(params)
        val proj = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val dir = host.projectDir(id)
        val cues = loadProjectSubtitles(dir)
        if (cues.isEmpty()) return EditorCommandResult.fail("当前草稿还没有字幕，请先导入或识别字幕后再剪口播")
        val customFillers = params.optJSONArray("customFillers")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        } ?: emptyList()
        val options = SpeechCutOptions(
            minPauseMillis = params.optLong("minPauseMillis", 600L),
            keepPausePaddingMillis = params.optLong("keepPausePaddingMillis", 120L),
            customFillerWords = customFillers,
            detectRepeats = params.optBoolean("detectRepeats", true),
        ).sanitized()
        val doc = buildSpeechCutDocument(cues, proj.durationMillis, options)
        val cutSilence = params.optBoolean("cutSilence", true)
        val cutFillers = params.optBoolean("cutFillers", true)
        val ranges = buildList {
            if (cutSilence) addAll(collectSilenceCutRanges(doc, options))
            if (cutFillers) addAll(collectFillerCutRanges(doc))
        }
        val merged = mergeCutRanges(ranges)
        val totalCutMs = merged.sumOf { (it.endMillis - it.startMillis).coerceAtLeast(0L) }
        if (!apply) {
            val arr = JSONArray()
            for (r in merged) {
                arr.put(JSONObject().put("startMillis", r.startMillis).put("endMillis", r.endMillis))
            }
            return EditorCommandResult.success(
                JSONObject()
                    .put("entryCount", doc.entries.size)
                    .put("cutRangeCount", merged.size)
                    .put("estimatedRemovedMillis", totalCutMs)
                    .put("cutRanges", arr),
            )
        }
        if (merged.isEmpty()) {
            return EditorCommandResult.success(
                JSONObject().put("applied", false).put("removedMillis", 0L).put("message", "未检测到可剪掉的气口或水词"),
            )
        }
        val undoStem = writeSnapshot(undoSnapshotDir(id), proj, subtitlesFile = projectSubtitlesFile(dir))
            ?: return EditorCommandResult.fail("保存撤销快照失败，已取消剪口播操作")
        val result = applySpeechCut(proj.segments, cues, doc, merged, options)
        val nextProj = remapConnectedClipsForProject(proj, result.segments, MainEditKind.DELETE)
            .copy(updatedAtMillis = nowProvider())
        if (!store.write(id, nextProj)) {
            removeSnapshotByStem(undoSnapshotDir(id), undoStem)
            return EditorCommandResult.fail("保存剪口播结果失败")
        }
        clearSnapshots(redoSnapshotDir(id))
        saveProjectSubtitles(dir, result.cues)
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), id)
        return EditorCommandResult.success(
            JSONObject()
                .put("applied", true)
                .put("removedMillis", result.removedDurationMillis)
                .put("newDurationMillis", nextProj.durationMillis)
                .put("segmentCount", nextProj.segments.size)
                .put("subtitleCount", result.cues.size),
        )
    }

    // ───────────────────── 原子批量编辑 ─────────────────────

    private fun handleBatchApply(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val initial = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val ops = params.optJSONArray("operations")
            ?: return EditorCommandResult.fail("batch.apply 缺少 operations 数组")
        if (ops.length() == 0) return EditorCommandResult.fail("operations 不能为空")
        var working = initial
        val results = JSONArray()
        for (i in 0 until ops.length()) {
            val op = ops.optJSONObject(i) ?: return EditorCommandResult.fail("operations[$i] 不是对象")
            val opAction = op.optString("action", "").trim().lowercase()
            val opParams = (op.optJSONObject("params") ?: JSONObject()).put("projectId", id)
            val pair = applyPureProjectOp(working, opAction, opParams)
                ?: return EditorCommandResult.fail("operations[$i] 不支持在批处理中执行：$opAction")
            working = pair.first
            results.put(JSONObject().put("index", i).put("action", opAction).put("result", pair.second))
        }
        val undoStem = writeSnapshot(undoSnapshotDir(id), initial)
            ?: return EditorCommandResult.fail("保存撤销快照失败，已取消批处理")
        val stamped = working.copy(updatedAtMillis = nowProvider())
        if (!store.write(id, stamped)) {
            removeSnapshotByStem(undoSnapshotDir(id), undoStem)
            return EditorCommandResult.fail("批量保存失败")
        }
        clearSnapshots(redoSnapshotDir(id))
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), id)
        return EditorCommandResult.success(
            JSONObject()
                .put("projectId", id)
                .put("appliedCount", ops.length())
                .put("durationMillis", stamped.durationMillis)
                .put("results", results),
        )
    }

    private fun applyPureProjectOp(
        proj: ClipProject,
        action: String,
        p: JSONObject,
    ): Pair<ClipProject, JSONObject>? = when (action) {
        "canvas.set" -> applyCanvasSet(proj, p)
        "editor_state.set" -> applyEditorStateSet(proj, p)
        "clip.add" -> applyClipAdd(proj, p)
        "clip.insert_at" -> applyClipAdd(proj, p, requireInsertAt = true)
        "clip.remove" -> applyClipRemove(proj, p)
        "clip.move" -> applyClipMove(proj, p)
        "clip.split" -> applyClipSplit(proj, p)
        "clip.trim" -> applyClipTrim(proj, p)
        "clip.trim_to_playhead" -> applyClipTrimToPlayhead(proj, p)
        "clip.duplicate" -> applyClipDuplicate(proj, p)
        "clip.set_speed" -> applyClipUpdate(proj, p, "speed")
        "clip.set_reverse" -> applyClipUpdate(proj, p, "reverse")
        "clip.set_volume" -> applyClipUpdate(proj, p, "volume")
        "clip.set_mute" -> applyClipUpdate(proj, p, "mute")
        "clip.set_disable" -> applyClipUpdate(proj, p, "disable")
        "clip.set_fades" -> applyClipUpdate(proj, p, "fades")
        "clip.set_transform" -> applyClipUpdate(proj, p, "transform")
        "clip.set_color" -> applyClipUpdate(proj, p, "color")
        "clip.set_transition" -> applyClipUpdate(proj, p, "transition")
        "audio.add" -> applyAudioAdd(proj, p)
        "audio.update" -> applyAudioUpdate(proj, p)
        "audio.remove" -> applyAudioRemove(proj, p)
        "text.add" -> applyTextAdd(proj, p)
        "text.update" -> applyTextUpdate(proj, p)
        "text.remove" -> applyTextRemove(proj, p)
        "pip.add" -> applyPipAdd(proj, p)
        "pip.update" -> applyPipUpdate(proj, p)
        "pip.remove" -> applyPipRemove(proj, p)
        "marker.add" -> applyMarkerAdd(proj, p)
        "marker.update" -> applyMarkerUpdate(proj, p)
        "marker.remove" -> applyMarkerRemove(proj, p)
        "anchor.bind_all" -> bindAllConnectedClips(proj) to JSONObject().put("bound", true)
        "anchor.clear_all" -> clearAllConnectedAnchors(proj) to JSONObject().put("cleared", true)
        else -> null
    }

    // ───────────────────── 导出与成片库 ─────────────────────

    private fun handleExportPlan(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val proj = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val resolver = newResolver(id)
        val plan = planExport(proj, materialOf = { resolver.resolve(it) }, includeDisabled = false, lutFileOf = { resolver.resolveLutFile(it) })
        return when (plan) {
            is ExportPlan.Blocked -> EditorCommandResult.success(
                JSONObject()
                    .put("ready", false)
                    .put("problems", JSONArray(plan.problems)),
            )
            is ExportPlan.Ready -> EditorCommandResult.success(
                JSONObject()
                    .put("ready", true)
                    .put("durationMillis", plan.filmMillis)
                    .put("sliceCount", plan.slices.size)
                    .put("audioSliceCount", plan.audioSlices.size)
                    .put("pipSliceCount", plan.pipSlices.size)
                    .put("textOverlayCount", plan.textOverlays.size)
                    .put("notes", JSONArray(plan.notes)),
            )
        }
    }

    private fun handleExportRun(params: JSONObject): EditorCommandResult {
        val id = requireProjectId(params)
        val proj = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val preview = params.optBoolean("preview", false)
        val resolver = newResolver(id)
        val plan = planExport(proj, materialOf = { resolver.resolve(it) }, includeDisabled = false, lutFileOf = { resolver.resolveLutFile(it) })
        if (plan is ExportPlan.Blocked) {
            return EditorCommandResult.fail("当前草稿无法导出：${plan.problems.joinToString("；")}")
        }
        val ready = plan as ExportPlan.Ready
        val filmsDir = host.filmsRoot().apply { mkdirs() }
        val explicitOut = params.optString("outPath", "").trim()
        val outputFile = if (explicitOut.isNotEmpty()) {
            val target = File(explicitOut).absoluteFile
            if (!isPathAllowed(target, host.editingRoot(), params.optBoolean("allowOutsideWorkspace", false))) {
                return EditorCommandResult.fail("拒绝导出到工作区以外的路径（如需放行请显式传 allowOutsideWorkspace=true）：${target.absolutePath}")
            }
            if (target.exists() && !params.optBoolean("overwrite", false)) {
                return EditorCommandResult.fail("目标输出已存在，如需覆盖请显式传入 overwrite=true：${target.absolutePath}")
            }
            target.parentFile?.mkdirs()
            target
        } else {
            val baseName = if (preview) "${proj.name}_预览" else proj.name
            nextFilmFile(filmsDir, nowProvider(), baseName)
        }
        val effectiveCanvas = if (preview) {
            proj.canvasSettings.copy(
                resolution = ClipResolutionPreset.P720,
                fps = ClipFpsPreset.FPS30,
                quality = ClipExportQuality.STANDARD,
            )
        } else {
            proj.canvasSettings
        }
        val cues = loadProjectSubtitles(host.projectDir(id)).takeIf { it.isNotEmpty() }
        val subMode = params.optString("subtitleMode", proj.editorState.subtitleMode ?: "soft")
        val hw = params.optString("hardwareAcceleration", proj.editorState.hardwareAcceleration ?: "auto")
        val outcome = runBlocking {
            FilmExporter.export(
                plan = ready,
                output = outputFile,
                ffmpegBin = host.resolveFfmpegPath(),
                hardwareAcceleration = hw,
                subtitleMode = subMode,
                explicitSubtitles = cues,
                canvasSettings = effectiveCanvas,
            )
        }
        return when (outcome) {
            is FilmOutcome.Done -> {
                host.onFilmExported(outcome.output)
                EditorCommandResult.success(
                    JSONObject()
                        .put("output", outcome.output.absolutePath)
                        .put("preview", preview)
                        .put("sizeBytes", outcome.output.length())
                        .put("notes", JSONArray(outcome.notes)),
                )
            }
            is FilmOutcome.Failed -> EditorCommandResult.fail(outcome.reason)
            else -> EditorCommandResult.fail("导出被取消")
        }
    }

    private fun handleFilmList(): EditorCommandResult {
        val dir = host.filmsRoot()
        val arr = JSONArray()
        for (film in listFilms(dir)) {
            arr.put(
                JSONObject()
                    .put("name", film.file.name)
                    .put("path", film.file.absolutePath)
                    .put("sizeBytes", film.sizeBytes)
                    .put("createdAtMillis", film.createdAtMillis),
            )
        }
        return EditorCommandResult.success(JSONObject().put("filmsRoot", dir.absolutePath).put("films", arr))
    }

    // ───────────────────── 内部工具与快照 ─────────────────────

    private fun mutateProject(
        params: JSONObject,
        block: (ClipProject, JSONObject) -> Pair<ClipProject, JSONObject>,
    ): EditorCommandResult {
        val id = requireProjectId(params)
        val current = store.read(id) ?: return EditorCommandResult.fail("找不到草稿：$id")
        val (updated, data) = block(current, params)
        val undoStem = writeSnapshot(undoSnapshotDir(id), current)
            ?: return EditorCommandResult.fail("保存撤销快照失败，已取消修改：$id")
        val stamped = updated.copy(updatedAtMillis = nowProvider())
        if (!store.write(id, stamped)) {
            removeSnapshotByStem(undoSnapshotDir(id), undoStem)
            return EditorCommandResult.fail("写入草稿失败：$id")
        }
        clearSnapshots(redoSnapshotDir(id))
        EditorReloadIpc.notifyProjectChanged(host.editingRoot(), id)
        return EditorCommandResult.success(data.put("projectId", id))
    }

    private fun requireProjectId(params: JSONObject): String {
        val id = params.optString("projectId", params.optString("id", "")).trim()
        if (!isValidProjectId(id)) {
            throw IllegalArgumentException("projectId 不合法或缺失：$id")
        }
        return id
    }

    private fun isValidProjectId(id: String): Boolean = PROJECT_ID_REGEX.matches(id)

    private fun parseSource(p: JSONObject): ClipSource {
        val kindStr = p.optString("sourceKind", p.optString("kind", ClipSourceKind.FILE.key)).trim()
        val kind = ClipSourceKind.entries.firstOrNull {
            it.key.equals(kindStr, ignoreCase = true) || it.name.equals(kindStr, ignoreCase = true)
        } ?: throw IllegalArgumentException("不支持的素材类型：$kindStr（可选 session / file）")
        val ref = p.optString("sourceRef", p.optString("ref", "")).trim().replace('\\', '/')
        if (ref.isEmpty()) throw IllegalArgumentException("缺少素材引用 sourceRef")
        if (ref.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(ref) ||
            ref.split('/').any { it == ".." }
        ) {
            throw IllegalArgumentException("素材引用必须为相对路径且禁止包含 ..：$ref")
        }
        return ClipSource(kind, ref)
    }

    private fun resolveSegmentIndex(
        segments: List<ClipSegment>,
        p: JSONObject,
        indexKey: String = "index",
        idKey: String = "segmentId",
    ): Int {
        val segId = p.optString(idKey, "").trim()
        if (segId.isNotEmpty()) {
            val found = segments.indexOfFirst { it.id == segId }
            if (found >= 0) return found
            throw IllegalArgumentException("找不到片段：$segId")
        }
        val idx = p.optInt(indexKey, -1)
        if (idx in segments.indices) return idx
        throw IllegalArgumentException("需传入有效的 $idKey 或 $indexKey")
    }

    private fun newResolver(projectId: String): ClipMaterialResolver =
        ClipMaterialResolver(
            recordingsRoot = host.recordingsRoot(),
            projectDir = host.projectDir(projectId),
            ffmpegPathProvider = { host.resolveFfmpegPath() },
        )

    private fun sessionDirForSource(source: ClipSource): File? {
        if (source.kind != ClipSourceKind.SESSION) return null
        val recRoot = host.recordingsRoot().canonicalFile.toPath()
        val candidate = runCatching {
            File(host.recordingsRoot(), source.ref).canonicalFile
        }.getOrNull() ?: return null
        return candidate.takeIf { it.isDirectory && it.toPath().startsWith(recRoot) }
    }

    private fun probeDurationForSource(projectId: String, source: ClipSource): Long {
        val mat = runCatching { newResolver(projectId).resolve(source) }.getOrNull() ?: return 0L
        return mat.parts.maxOfOrNull { it.endMillis }?.takeIf { it in 1 until Long.MAX_VALUE } ?: 0L
    }

    private fun undoSnapshotDir(projectId: String): File = File(host.projectDir(projectId), "snapshots/undo")
    private fun redoSnapshotDir(projectId: String): File = File(host.projectDir(projectId), "snapshots/redo")

    private fun listSnapshots(dir: File): List<File> =
        dir.listFiles()?.filter { it.isFile && it.extension == "json" }?.sortedBy { it.name } ?: emptyList()

    private fun isPathAllowed(target: File, root: File, allowOutside: Boolean): Boolean {
        if (allowOutside) return true
        val rootPath = runCatching { root.canonicalFile.toPath() }.getOrNull() ?: return false
        val targetPath = runCatching { target.canonicalFile.toPath() }.getOrNull() ?: return false
        return targetPath.startsWith(rootPath)
    }

    private fun writeSnapshot(dir: File, project: ClipProject, subtitlesFile: File? = null): String? {
        if (!dir.exists() && !dir.mkdirs()) return null
        val stem = String.format("%013d_%s", nowProvider(), UUID.randomUUID().toString().take(6))
        val ok = runCatching {
            AtomicFiles.writeTextAtomic(File(dir, "$stem.json"), encodeClipProject(project))
        }.isSuccess
        if (!ok) return null
        if (subtitlesFile != null) {
            writeSnapshotSubtitles(File(dir, "$stem.subtitles.jsonl"), subtitlesFile)
        }
        val all = listSnapshots(dir)
        if (all.size > MAX_SNAPSHOTS) {
            all.take(all.size - MAX_SNAPSHOTS).forEach {
                runCatching { it.delete() }
                runCatching { File(dir, "${it.nameWithoutExtension}.subtitles.jsonl").delete() }
            }
        }
        return stem
    }

    private fun removeSnapshotByStem(dir: File, stem: String) {
        runCatching { File(dir, "$stem.json").delete() }
        runCatching { File(dir, "$stem.subtitles.jsonl").delete() }
    }

    private fun writeSnapshotSubtitles(target: File, source: File) {
        if (!source.isFile) return
        runCatching { AtomicFiles.writeTextAtomic(target, source.readText(Charsets.UTF_8)) }
    }

    private fun clearSnapshots(dir: File) {
        dir.listFiles()?.forEach {
            if (it.isFile && (it.extension == "json" || it.name.endsWith(".subtitles.jsonl"))) {
                runCatching { it.delete() }
            }
        }
    }

    private fun pHasNonNull(obj: JSONObject, key: String): Boolean = obj.has(key) && !obj.isNull(key)

    companion object {
        private const val MAX_SNAPSHOTS = 30
        private val PROJECT_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")

        fun commandCatalog(): JSONArray = JSONArray(
            listOf(
                "project.list", "project.create", "project.get", "project.summary", "project.rename", "project.delete",
                "project.snapshots", "project.undo", "project.redo",
                "canvas.set", "editor_state.set", "media.list", "media.import",
                "clip.add", "clip.insert_at", "clip.remove", "clip.move", "clip.split", "clip.trim", "clip.trim_to_playhead",
                "clip.duplicate", "clip.set_speed", "clip.set_reverse", "clip.set_volume", "clip.set_mute", "clip.set_disable",
                "clip.set_fades", "clip.set_transform", "clip.set_color", "clip.set_transition",
                "audio.add", "audio.update", "audio.remove",
                "text.add", "text.update", "text.remove",
                "pip.add", "pip.update", "pip.remove",
                "marker.add", "marker.update", "marker.remove",
                "anchor.bind_all", "anchor.clear_all",
                "danmaku.density", "danmaku.peaks", "danmaku.gifts",
                "subtitle.list", "subtitle.import_srt", "subtitle.export_srt",
                "subtitle.add", "subtitle.update", "subtitle.split", "subtitle.merge", "subtitle.delete", "subtitle.shift",
                "speechcut.analyze", "speechcut.apply",
                "batch.apply", "export.plan", "export.run", "film.list",
            ),
        )
    }
}
