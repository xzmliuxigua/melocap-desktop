package com.liverec.desktop.postprocess

import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.player.MediaProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BundledFfmpegResolutionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `explicit executable custom path takes priority over bundled tools`() {
        val custom = createTool(tempFolder.newFolder("自定义 工具"), "ffmpeg.exe", executable = true)
        val bundledDir = tempFolder.newFolder("bundled")
        createTool(bundledDir, "ffmpeg.exe")

        assertEquals(
            custom.absolutePath,
            FFmpegEngine.resolveFfmpegPath(custom.absolutePath, listOf(bundledDir), emptyList()),
        )
    }

    @Test
    fun `bare ffmpeg falls back to bundled executable`() {
        val bundledDir = tempFolder.newFolder("bundled")
        val bundled = createTool(bundledDir, "ffmpeg.exe")

        assertEquals(
            bundled.absolutePath,
            FFmpegEngine.resolveFfmpegPath("ffmpeg", listOf(bundledDir), emptyList()),
        )
    }

    @Test
    fun `removed custom path falls back to bundled executable`() {
        val removed = File(tempFolder.root, "uninstalled/bin/ffmpeg.exe")
        val bundledDir = tempFolder.newFolder("bundled")
        val bundled = createTool(bundledDir, "ffmpeg.exe")
        assertFalse(removed.exists())

        assertEquals(
            bundled.absolutePath,
            FFmpegEngine.resolveFfmpegPath(removed.absolutePath, listOf(bundledDir), emptyList()),
        )
    }

    @Test
    fun `configured directory is not treated as an executable`() {
        val configuredDir = tempFolder.newFolder("not-a-file.exe")
        val bundledDir = tempFolder.newFolder("bundled")
        val bundled = createTool(bundledDir, "ffmpeg.exe")

        assertEquals(
            bundled.absolutePath,
            FFmpegEngine.resolveFfmpegPath(configuredDir.absolutePath, listOf(bundledDir), emptyList()),
        )
    }

    @Test
    fun `bundled directory order is preserved ahead of system candidates`() {
        val firstDir = tempFolder.newFolder("first-bundle")
        val first = createTool(firstDir, "ffmpeg.exe")
        val secondDir = tempFolder.newFolder("second-bundle")
        createTool(secondDir, "ffmpeg.exe")
        val system = createTool(tempFolder.newFolder("system-bin"), "ffmpeg.exe")

        assertEquals(
            first.absolutePath,
            FFmpegEngine.resolveFfmpegPath("", listOf(firstDir, secondDir), listOf(system)),
        )
    }

    @Test
    fun `system candidates skip missing paths and directories while preserving order`() {
        val missing = File(tempFolder.root, "missing.exe")
        val directory = tempFolder.newFolder("directory.exe")
        val first = createTool(tempFolder.newFolder("first-system"), "ffmpeg.exe")
        val second = createTool(tempFolder.newFolder("second-system"), "ffmpeg.exe")

        assertEquals(
            first.absolutePath,
            FFmpegEngine.resolveFfmpegPath("", emptyList(), listOf(missing, directory, first, second)),
        )
    }

    @Test
    fun `missing ffmpeg candidates fall back to PATH command`() {
        val bundledDir = tempFolder.newFolder("bundled")
        createDirectory(bundledDir, "ffmpeg.exe")

        assertEquals("ffmpeg", FFmpegEngine.resolveFfmpegPath("", listOf(bundledDir), emptyList()))
    }

    @Test
    fun `extensionless bundled ffmpeg is only selected on non Windows hosts`() {
        val bundledDir = tempFolder.newFolder("bundled")
        val bundled = createTool(bundledDir, "ffmpeg")
        val expected = if (System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) {
            "ffmpeg"
        } else {
            bundled.absolutePath
        }

        assertEquals(expected, FFmpegEngine.resolveFfmpegPath("", listOf(bundledDir), emptyList()))
    }

    @Test
    fun `ffprobe and MediaProbe prefer sibling exe over extensionless and bundled probes`() {
        val customDir = tempFolder.newFolder("custom")
        val custom = createTool(customDir, "ffmpeg.exe")
        val sibling = createTool(customDir, "ffprobe.exe")
        createTool(customDir, "ffprobe")
        val bundledDir = tempFolder.newFolder("bundled")
        createTool(bundledDir, "ffprobe.exe")

        assertEquals(
            sibling.absolutePath,
            FFmpegEngine.resolveFfprobePath(custom.absolutePath, listOf(bundledDir)),
        )
        assertEquals(sibling.absolutePath, FFmpegEngine.resolveFfprobePath(custom.absolutePath))
        assertEquals(sibling.absolutePath, MediaProbe.resolveFfprobe(custom.absolutePath))
    }

    @Test
    fun `extensionless sibling probe takes priority over bundled exe`() {
        val customDir = tempFolder.newFolder("custom")
        val custom = createTool(customDir, "ffmpeg.exe")
        val sibling = createTool(customDir, "ffprobe")
        val bundledDir = tempFolder.newFolder("bundled")
        createTool(bundledDir, "ffprobe.exe")

        assertEquals(
            sibling.absolutePath,
            FFmpegEngine.resolveFfprobePath(custom.absolutePath, listOf(bundledDir)),
        )
        assertEquals(sibling.absolutePath, MediaProbe.resolveFfprobe(custom.absolutePath))
    }

    @Test
    fun `bare ffmpeg resolves bundled probe through both public entry points`() {
        val bundledDir = tempFolder.newFolder("bundled")
        val probe = createTool(bundledDir, "ffprobe.exe")

        assertEquals(probe.absolutePath, FFmpegEngine.resolveFfprobePath("ffmpeg", listOf(bundledDir)))
        withSystemProperties("jpackage.app-path" to File(bundledDir, "launcher.exe").absolutePath) {
            assertEquals(probe.absolutePath, FFmpegEngine.resolveFfprobePath("ffmpeg"))
            assertEquals(probe.absolutePath, MediaProbe.resolveFfprobe("ffmpeg"))
        }
    }

    @Test
    fun `missing sibling probe falls back to bundled directories`() {
        val custom = createTool(tempFolder.newFolder("custom"), "ffmpeg.exe")
        val bundledDir = tempFolder.newFolder("bundled")
        val probe = createTool(bundledDir, "ffprobe.exe")

        assertEquals(
            probe.absolutePath,
            FFmpegEngine.resolveFfprobePath(custom.absolutePath, listOf(bundledDir)),
        )
    }

    @Test
    fun `bundled probe lookup skips directories and preserves directory priority`() {
        val firstDir = tempFolder.newFolder("first-bundle")
        createDirectory(firstDir, "ffprobe.exe")
        val first = createTool(firstDir, "ffprobe")
        val secondDir = tempFolder.newFolder("second-bundle")
        createTool(secondDir, "ffprobe.exe")

        assertEquals(
            first.absolutePath,
            FFmpegEngine.resolveFfprobePath("ffmpeg", listOf(firstDir, secondDir)),
        )
    }

    @Test
    fun `missing probe candidates fall back to PATH command`() {
        val customDir = tempFolder.newFolder("custom")
        createDirectory(customDir, "ffprobe.exe")
        val custom = File(customDir, "ffmpeg.exe")

        assertEquals("ffprobe", FFmpegEngine.resolveFfprobePath(custom.absolutePath, emptyList()))
        assertEquals("ffprobe", FFmpegEngine.resolveFfprobePath("ffmpeg", emptyList()))
    }

    @Test
    fun `bundled discovery prioritizes launcher and resources with deduplicated directories`() {
        val installDir = tempFolder.newFolder("安装 目录")
        val appDir = createDirectory(installDir, "app")
        val binDir = createDirectory(installDir, "bin")
        val resourcesDir = createDirectory(appDir, "resources")
        val workingDir = tempFolder.newFolder("working")
        val workingBin = createDirectory(workingDir, "bin")

        withSystemProperties(
            "jpackage.app-path" to File(installDir, "launcher.exe").absolutePath,
            "compose.application.resources.dir" to resourcesDir.absolutePath,
            "user.dir" to workingDir.absolutePath,
        ) {
            val dirs = FFmpegEngine.discoverBundledToolDirs()

            assertEquals(listOf(installDir, appDir, binDir, resourcesDir), dirs.take(4))
            assertEquals(dirs.size, dirs.distinct().size)
            assertTrue(dirs.all { it.isDirectory })
            assertTrue(dirs.indexOf(workingDir) > dirs.indexOf(resourcesDir))
            assertEquals(dirs.indexOf(workingDir) + 1, dirs.indexOf(workingBin))
        }
    }

    @Test
    fun `bundled discovery excludes nonexistent directories`() {
        val installDir = tempFolder.newFolder("installed")
        val missingResources = File(installDir, "missing/resources")
        val missingWorkingDir = File(installDir, "missing/working")

        withSystemProperties(
            "jpackage.app-path" to File(installDir, "launcher.exe").absolutePath,
            "compose.application.resources.dir" to missingResources.absolutePath,
            "user.dir" to missingWorkingDir.absolutePath,
        ) {
            val dirs = FFmpegEngine.discoverBundledToolDirs()

            assertEquals(installDir, dirs.first())
            assertTrue(dirs.all { it.isDirectory })
            assertFalse(File(installDir, "app") in dirs)
            assertFalse(File(installDir, "bin") in dirs)
            assertFalse(missingResources in dirs)
            assertFalse(missingWorkingDir in dirs)
        }
    }

    @Test
    fun `default ffmpeg path discovers the packaged bin directory`() {
        val installDir = tempFolder.newFolder("installed")
        val binDir = createDirectory(installDir, "bin")
        val bundled = createTool(binDir, "ffmpeg.exe")

        withSystemProperties("jpackage.app-path" to File(installDir, "launcher.exe").absolutePath) {
            assertEquals(bundled.absolutePath, FFmpegEngine.resolveFfmpegPath())
            assertEquals(bundled.absolutePath, MonitorConfig.defaultFfmpegPath())
        }
    }

    private fun createTool(directory: File, name: String, executable: Boolean = false): File =
        File(directory, name).apply {
            assertTrue("创建临时工具文件失败：$absolutePath", createNewFile())
            if (executable) {
                assertTrue("设置临时工具执行权限失败：$absolutePath", setExecutable(true))
                assertTrue("临时工具应可执行：$absolutePath", canExecute())
            }
        }

    private fun createDirectory(parent: File, name: String): File = File(parent, name).apply {
        assertTrue("创建临时目录失败：$absolutePath", mkdir())
    }

    private fun withSystemProperties(vararg properties: Pair<String, String>, block: () -> Unit) {
        val previous = properties.associate { (key, _) -> key to System.getProperty(key) }
        try {
            properties.forEach { (key, value) -> System.setProperty(key, value) }
            block()
        } finally {
            previous.forEach { (key, value) ->
                if (value == null) System.clearProperty(key) else System.setProperty(key, value)
            }
        }
    }
}
