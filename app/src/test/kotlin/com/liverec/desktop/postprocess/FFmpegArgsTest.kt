package com.liverec.desktop.postprocess

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FFmpeg 只认最后一个扩展名。
 *
 * 转封装 / 硬压制都先写 `.tmp` 再重命名，而 `.tmp` 它不认识，于是报
 * `Unable to choose an output format` 并以 -22 退出 —— 表现出来就是转码队列里
 * 所有任务都「转换未成功生成目标文件」。
 *
 * 这里钉的是：**只要输出名以 .tmp 结尾，就必须显式给 -f**。
 */
class FFmpegArgsTest {

    /**
     * 取出**输出侧** `-f` 的值。
     *
     * 不能用 `indexOf("-f")`：multi-concat 命令里输入侧也有一个
     * `-f concat`，会先命中它。输出容器格式是输出路径前面
     * 最后一个 `-f`（FFmpeg 的参数作用域是到下一个输出为止）。
     */
    private fun formatOf(args: List<String>): String? {
        val outputIndex = args.lastIndex
        val i = (outputIndex - 1 downTo 0).firstOrNull { args[it] == "-f" } ?: return null
        return if (i + 1 < args.size) args[i + 1] else null
    }

    /** 输出路径是 args 的最后一项（FFmpeg 的约定）。 */
    private fun outputOf(args: List<String>): String = args.last()

    private fun assertTmpOutputHasFormat(args: List<String>, expected: String) {
        val out = outputOf(args)
        assertTrue("输出名应以 .tmp 结尾：$out", out.endsWith(".tmp"))
        assertTrue("输出名是 .tmp，FFmpeg 认不出容器，必须显式给 -f $expected；实际 args=$args", formatOf(args) == expected)
    }

    @Test
    fun `单分段转封装 mp4 要显式指定容器`() {
        assertTmpOutputHasFormat(RemuxWorker.mp4Args("in.flv", "out.mp4.tmp"), "mp4")
    }

    @Test
    fun `多分段 concat 转封装 mp4 也要显式指定容器`() {
        assertTmpOutputHasFormat(RemuxWorker.concatMp4Args("list.txt", "out.mp4.tmp"), "mp4")
    }

    @Test
    fun `软字幕 mkv 封装要显式指定容器`() {
        assertTmpOutputHasFormat(
            RemuxWorker.mkvArgs("in.mp4", "danmaku.ass", "out.mkv.tmp"),
            "matroska",
        )
    }

    @Test
    fun `无字幕的 mkv 封装也要显式指定容器`() {
        assertTmpOutputHasFormat(RemuxWorker.mkvArgs("in.mp4", null, "out.mkv.tmp"), "matroska")
    }

    @Test
    fun `弹幕硬压制要显式指定容器`() {
        assertTmpOutputHasFormat(
            DanmakuBurnWorker.burnArgs("in.mp4", "ass='x.ass'", listOf("-c:v", "libx264"), "out.mp4.tmp"),
            "mp4",
        )
    }
}
