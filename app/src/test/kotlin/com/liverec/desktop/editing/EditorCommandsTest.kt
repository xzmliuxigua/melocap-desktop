package com.liverec.desktop.editing

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EditorCommandsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newCmds(): Pair<EditorCommands, File> {
        val workspace = tempFolder.newFolder("workspace")
        val host = StandaloneEditorHost(workspaceDir = workspace, ffmpegPathOverride = "ffmpeg")
        var clock = 1_700_000_000_000L
        return EditorCommands(host = host, nowProvider = { clock++ }) to workspace
    }

    @Test
    fun `full lifecycle create edit batch undo redo and delete guardrail`() {
        val (cmds, _) = newCmds()
        val created = cmds.execute("project.create", JSONObject().put("name", "AI 混剪"))
        assertTrue(created.error, created.ok)
        val pid = created.data.getString("projectId")

        // 批量原子添加主轨片段、文字、标记、画幅设置
        val batchOps = JSONArray()
            .put(JSONObject().put("action", "clip.add").put("params", JSONObject()
                .put("sourceKind", "file").put("sourceRef", "media/a.mp4").put("inMillis", 0).put("outMillis", 10_000)))
            .put(JSONObject().put("action", "clip.add").put("params", JSONObject()
                .put("sourceKind", "file").put("sourceRef", "media/b.mp4").put("inMillis", 0).put("outMillis", 8_000)))
            .put(JSONObject().put("action", "text.add").put("params", JSONObject()
                .put("text", "开场高能").put("startAtMillis", 12_000).put("durationMillis", 2_000)))
            .put(JSONObject().put("action", "marker.add").put("params", JSONObject()
                .put("atMillis", 11_000).put("label", "爆点")))
            .put(JSONObject().put("action", "canvas.set").put("params", JSONObject()
                .put("aspectRatio", "9:16").put("resolution", "1080p")))
        val batchRes = cmds.execute("batch.apply", JSONObject().put("projectId", pid).put("operations", batchOps))
        assertTrue(batchRes.error, batchRes.ok)
        assertEquals(18_000L, batchRes.data.getLong("durationMillis"))

        // 删除第 1 段，关联文字与标记自动随第 2 段左移 10s
        val removeRes = cmds.execute("clip.remove", JSONObject().put("projectId", pid).put("index", 0))
        assertTrue(removeRes.error, removeRes.ok)
        val summary = cmds.execute("project.summary", JSONObject().put("projectId", pid))
        assertTrue(summary.ok)
        assertEquals(8_000L, summary.data.getLong("durationMillis"))
        assertEquals(2_000L, summary.data.getJSONArray("textOverlays").getJSONObject(0).getLong("startAtMillis"))
        assertEquals(1_000L, summary.data.getJSONArray("markers").getJSONObject(0).getLong("atMillis"))

        // 撤销 -> 恢复 18s；重做 -> 回到 8s
        val undoRes = cmds.execute("project.undo", JSONObject().put("projectId", pid))
        assertTrue(undoRes.error, undoRes.ok)
        assertEquals(18_000L, undoRes.data.getLong("durationMillis"))
        val redoRes = cmds.execute("project.redo", JSONObject().put("projectId", pid))
        assertTrue(redoRes.error, redoRes.ok)
        assertEquals(8_000L, redoRes.data.getLong("durationMillis"))

        // 安全护栏：未传 confirm=true 拒绝删除草稿
        val deniedDelete = cmds.execute("project.delete", JSONObject().put("projectId", pid))
        assertFalse(deniedDelete.ok)
        val allowedDelete = cmds.execute("project.delete", JSONObject().put("projectId", pid).put("confirm", true))
        assertTrue(allowedDelete.ok)
    }

    @Test
    fun `batch rollback leaves project untouched when any op fails`() {
        val (cmds, _) = newCmds()
        val pid = cmds.execute("project.create", JSONObject().put("name", "原子回滚")).data.getString("projectId")
        val ops = JSONArray()
            .put(JSONObject().put("action", "clip.add").put("params", JSONObject()
                .put("sourceKind", "file").put("sourceRef", "media/ok.mp4").put("inMillis", 0).put("outMillis", 5_000)))
            .put(JSONObject().put("action", "clip.remove").put("params", JSONObject().put("index", 99)))
        val res = cmds.execute("batch.apply", JSONObject().put("projectId", pid).put("operations", ops))
        assertFalse(res.ok)
        val summary = cmds.execute("project.summary", JSONObject().put("projectId", pid))
        assertEquals(0, summary.data.getJSONArray("segments").length())
    }

    @Test
    fun `speechcut apply and undo restore both project and subtitles`() {
        val (cmds, _) = newCmds()
        val pid = cmds.execute("project.create", JSONObject().put("name", "剪口播测试")).data.getString("projectId")
        val addRes = cmds.execute("clip.add", JSONObject()
            .put("projectId", pid).put("sourceKind", "file").put("sourceRef", "media/talk.mp4")
            .put("inMillis", 0).put("outMillis", 10_000))
        assertTrue(addRes.error, addRes.ok)
        val srt = """
            1
            00:00:00,000 --> 00:00:02,000
            大家好

            2
            00:00:05,000 --> 00:00:08,000
            今天看高光
        """.trimIndent()
        val imp = cmds.execute("subtitle.import_srt", JSONObject().put("projectId", pid).put("srtText", srt))
        assertTrue(imp.error, imp.ok)
        assertEquals(2, imp.data.getInt("importedCount"))

        val listed = cmds.execute("subtitle.list", JSONObject().put("projectId", pid))
        assertEquals("cue_0", listed.data.getJSONArray("items").getJSONObject(0).getString("id"))

        val analyze = cmds.execute("speechcut.analyze", JSONObject().put("projectId", pid).put("minPauseMillis", 600))
        assertTrue(analyze.error, analyze.ok)
        assertTrue(analyze.data.getLong("estimatedRemovedMillis") > 1_000L)

        val apply = cmds.execute("speechcut.apply", JSONObject().put("projectId", pid).put("minPauseMillis", 600))
        assertTrue(apply.error, apply.ok)
        assertTrue(apply.data.getLong("newDurationMillis") < 10_000L)

        val undo = cmds.execute("project.undo", JSONObject().put("projectId", pid))
        assertTrue(undo.error, undo.ok)
        assertEquals(10_000L, undo.data.getLong("durationMillis"))
        val restoredSubs = cmds.execute("subtitle.list", JSONObject().put("projectId", pid))
        assertEquals(5_000L, restoredSubs.data.getJSONArray("items").getJSONObject(1).getLong("startMillis"))

        val redo = cmds.execute("project.redo", JSONObject().put("projectId", pid))
        assertTrue(redo.error, redo.ok)
        assertTrue(redo.data.getLong("durationMillis") < 10_000L)
        val redoSubs = cmds.execute("subtitle.list", JSONObject().put("projectId", pid))
        assertTrue(redoSubs.data.getJSONArray("items").getJSONObject(1).getLong("startMillis") < 5_000L)
    }

    @Test
    fun `path safety rejects traversal refs and outside workspace export`() {
        val (cmds, _) = newCmds()
        val pid = cmds.execute("project.create", JSONObject().put("name", "安全护栏")).data.getString("projectId")
        val traversal = cmds.execute(
            "clip.add",
            JSONObject().put("projectId", pid).put("sourceKind", "file").put("sourceRef", "../../evil.mp4")
                .put("inMillis", 0).put("outMillis", 5_000),
        )
        assertFalse(traversal.ok)
        val absRef = cmds.execute(
            "clip.add",
            JSONObject().put("projectId", pid).put("sourceKind", "file").put("sourceRef", "C:/Windows/System32/a.mp4")
                .put("inMillis", 0).put("outMillis", 5_000),
        )
        assertFalse(absRef.ok)
        val outsideFile = File(tempFolder.root, "escape.srt")
        val badExport = cmds.execute(
            "subtitle.export_srt",
            JSONObject().put("projectId", pid).put("path", outsideFile.absolutePath),
        )
        assertFalse(badExport.ok)
    }
}
