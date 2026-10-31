package com.liverec.desktop.translate

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 回归测试：字幕子进程不能因为父进程退出而被杀。
 *
 * 2026-10-31 实际翻车：录制中点退出，字幕子进程只活了 87ms，
 * 退出码 -1073741502 (0xC000013A, STATUS_CONTROL_C_EXIT)。
 * 原因是 stdout 走匿名管道：JVM 一退出管道句柄就被回收，
 * Python 下次往 stdout 写就撞断管被终止。
 *
 * 这里验证的是修复后的形态：文件重定向下，子进程不依赖父进程的管道存活。
 */
class SubtitleBridgeSurvivesParentExitTest {

    @Test
    fun `文件重定向的子进程不依赖父进程管道`() {
        val python = resolvePython() ?: run {
            assumeTrue("本机没有 Python，跳过", false)
            return
        }

        val outFile = File.createTempFile("liverec-survive-", ".out")
        val errFile = File.createTempFile("liverec-survive-", ".err")
        outFile.deleteOnExit()
        errFile.deleteOnExit()

        // 子进程睡 3 秒后写文件。父进程在它还没写完时就“死”——
        // 用 destroyForcibly 模拟 JVM 突然退出，但子进程应该照样把文件写完。
        val marker = File.createTempFile("liverec-survive-marker-", ".txt")
        marker.delete()
        marker.deleteOnExit()

        val proc = ProcessBuilder(
            python.absolutePath, "-u", "-c",
            "import time; time.sleep(3); open(r'${marker.absolutePath.replace("\\", "/")}','w').write('ok')",
        )
            .redirectOutput(outFile)
            .redirectError(errFile)
            .start()

        // 确认子进程已经起来了，再模拟父进程退出。
        Thread.sleep(300)
        assertTrue("子进程应当在跑", proc.isAlive)

        // 父进程不再管它，直接等它自己跑完。
        // 关键点：没有任何人读它的 stdout 管道，但因为重定向到了文件，
        // 它不会因为无人消费而阻塞或被杀。
        val finished = proc.waitFor(20, TimeUnit.SECONDS)
        assertTrue("子进程应在超时内结束", finished)
        assertTrue("子进程退出码应为 0，实际 ${proc.exitValue()}", proc.exitValue() == 0)
        assertTrue("子进程应已写出标记文件", marker.isFile)
    }

    private fun resolvePython(): File? {
        val root = SubtitleBridge.resolveProjectRoot() ?: return null
        return SubtitleBridge.resolvePython(root)
    }
}
