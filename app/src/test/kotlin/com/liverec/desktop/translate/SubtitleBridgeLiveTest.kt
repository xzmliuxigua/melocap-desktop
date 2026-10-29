package com.liverec.desktop.translate

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 真实跑一次子进程的集成测试。
 *
 * 为什么要有这个而不是只测解析器：解析器再对，资源没打进 jar、
 * 路径拼错、Python 找不到，产品上就是「点了没反应」。那些错误都在
 * 编译期看不出来。
 *
 * 依赖外部环境（本机的西瓜翻译目录与视频），缺一样就跳过而不是报错
 * —— CI 上不应因为没装翻译器就红。
 */
class SubtitleBridgeLiveTest {

    @Test
    fun `能找到翻译项目与 Python`() {
        val root = SubtitleBridge.resolveProjectRoot()
        assumeTrue("本机没有西瓜翻译目录，跳过", root != null)
        val python = SubtitleBridge.resolvePython(root!!)
        assertTrue("Python 解释器应当存在", python != null && python.isFile)
    }

    @Test
    fun `桥接脚本能从资源里落盘`() {
        val script = SubtitleBridge.materializeScript()
        assertTrue("桥接脚本应能从 classpath 取出", script != null && script.isFile)
        val text = script!!.readText(Charsets.UTF_8)
        assertTrue("脚本内容不应为空", text.contains("run_pipeline"))
    }

    @Test
    fun `真实跑完一条短视频并产出 srt`() {
        val root = SubtitleBridge.resolveProjectRoot()
        assumeTrue("本机没有西瓜翻译目录，跳过", root != null)

        val video = findShortVideo()
        assumeTrue("没找到可用的测试视频，跳过", video != null)

        val events = mutableListOf<SubtitleBridgeEvent>()
        val outcome = SubtitleBridge.run(video!!, burn = false, mode = "both") { events += it }

        assertTrue("不应报错：${outcome.error}", outcome.error == null)
        assertTrue("应产出 srt", outcome.srt != null && outcome.srt!!.isFile)
        assertTrue("应有至少一句字幕", outcome.cues > 0)
        assertTrue("应收到进度事件", events.any { it is SubtitleBridgeEvent.Progress })
        assertTrue("应收到 srt 落盘事件", events.any { it is SubtitleBridgeEvent.SrtWritten })

        val srt = outcome.srt!!.readText(Charsets.UTF_8)
        assertTrue("srt 应含时间轴：$srt", srt.contains("-->"))
    }

    /** 从导出目录里挑最小的那条：跑得快。 */
    private fun findShortVideo(): File? {
        val dir = File("E:/LiveRecExport")
        if (!dir.isDirectory) return null
        return dir.listFiles { f -> f.isFile && f.extension.lowercase() in setOf("mp4", "mkv") }
            ?.minByOrNull { it.length() }
            ?.takeIf { it.length() > 0 }
    }
}
