package com.liverec.desktop.recorder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DaemonTrayLaunchSpecTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun prefersPackagedExecutableWhenAvailable() {
        val exe = temp.newFile("MeloCap.exe")
        val jsonText = DaemonRuntime.resolveUiLaunchSpecJson(
            appPathProperty = exe.absolutePath,
            currentProcessCommand = null,
            jvmInputArgs = emptyList(),
            classPath = "",
            sunJavaCommand = "",
            userDirPath = temp.root.absolutePath,
            isWindows = true,
        )
        assertNotNull(jsonText)
        val obj = JSONObject(jsonText!!)
        val cmd = obj.getJSONArray("command")
        assertEquals(1, cmd.length())
        assertEquals(exe.canonicalPath, File(cmd.getString(0)).canonicalPath)
    }

    @Test
    fun buildsJavawJarLaunchWithFallbackAndStripsAgents() {
        val binDir = temp.newFolder("jdk", "bin")
        val javaExe = File(binDir, "java.exe").apply { writeText("stub") }
        val javawExe = File(binDir, "javaw.exe").apply { writeText("stub") }
        val runtimeDir = temp.newFolder("build", "runtime")
        val runJar = File(runtimeDir, "MeloCap-12345.jar").apply { writeText("stub") }
        val composeDir = File(temp.root, "app/build/compose/jars").apply { mkdirs() }
        val uberJar = File(composeDir, "MeloCap-windows-x64-2.0.jar").apply { writeText("stub") }

        val jsonText = DaemonRuntime.resolveUiLaunchSpecJson(
            appPathProperty = null,
            currentProcessCommand = javaExe.absolutePath,
            jvmInputArgs = listOf("-Xmx768m", "-javaagent:test.jar", "-Dmelocap.libmpv=libmpv-2.dll"),
            classPath = runJar.absolutePath,
            sunJavaCommand = "${runJar.absolutePath} --minimized",
            userDirPath = temp.root.absolutePath,
            isWindows = true,
        )
        assertNotNull(jsonText)
        val obj = JSONObject(jsonText!!)
        val cmd = (0 until obj.getJSONArray("command").length()).map { obj.getJSONArray("command").getString(it) }
        val fallback = (0 until obj.getJSONArray("fallbackCommand").length()).map { obj.getJSONArray("fallbackCommand").getString(it) }

        assertEquals(javawExe.absolutePath, cmd.first())
        assertTrue(cmd.contains("-Xmx768m"))
        assertTrue(cmd.contains("-Dmelocap.libmpv=libmpv-2.dll"))
        assertFalse(cmd.any { it.startsWith("-javaagent:") })
        assertEquals(listOf("-jar", runJar.absolutePath), cmd.takeLast(2))
        assertEquals(listOf("-jar", uberJar.absolutePath), fallback.takeLast(2))
    }
}
