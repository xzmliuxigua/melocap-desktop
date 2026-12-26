package com.liverec.desktop.core

import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WindowsAutoStartTest {

    @get:Rule
    val temp = TemporaryFolder()

    private class FakeRegistryBackend : WindowsAutoStart.RegistryBackend {
        val store = linkedMapOf<Pair<String, String>, String>()

        override fun readValue(keyPath: String, valueName: String): String? =
            store[keyPath to valueName]

        override fun writeValue(keyPath: String, valueName: String, value: String) {
            store[keyPath to valueName] = value
        }

        override fun deleteValue(keyPath: String, valueName: String) {
            store.remove(keyPath to valueName)
        }
    }

    @Test
    fun `resolvePackagedExecutable accepts packaged exe and rejects dev or java launchers`() {
        val exe = File(temp.root, "MeloCap.exe").apply { writeText("stub") }
        val javaExe = File(temp.root, "java.exe").apply { writeText("stub") }
        val javawExe = File(temp.root, "javaw.exe").apply { writeText("stub") }
        val bat = File(temp.root, "run.bat").apply { writeText("stub") }

        val ok = WindowsAutoStart.resolvePackagedExecutable(exe.absolutePath, isWindows = true)
        assertTrue(ok is WindowsAutoStart.Availability.Supported)
        assertEquals(exe.canonicalPath, (ok as WindowsAutoStart.Availability.Supported).exePath)

        assertTrue(WindowsAutoStart.resolvePackagedExecutable(null, isWindows = true) is WindowsAutoStart.Availability.Unsupported)
        assertTrue(WindowsAutoStart.resolvePackagedExecutable("", isWindows = true) is WindowsAutoStart.Availability.Unsupported)
        assertTrue(WindowsAutoStart.resolvePackagedExecutable(javaExe.absolutePath, isWindows = true) is WindowsAutoStart.Availability.Unsupported)
        assertTrue(WindowsAutoStart.resolvePackagedExecutable(javawExe.absolutePath, isWindows = true) is WindowsAutoStart.Availability.Unsupported)
        assertTrue(WindowsAutoStart.resolvePackagedExecutable(bat.absolutePath, isWindows = true) is WindowsAutoStart.Availability.Unsupported)
        assertTrue(WindowsAutoStart.resolvePackagedExecutable(exe.absolutePath, isWindows = false) is WindowsAutoStart.Availability.Unsupported)
    }

    @Test
    fun `formatRunCommand quotes paths with spaces and parses back cleanly`() {
        val path = """C:\Program Files\MeloCap App\MeloCap.exe"""
        val cmd = WindowsAutoStart.formatRunCommand(path)
        assertEquals(""""C:\Program Files\MeloCap App\MeloCap.exe" --minimized""", cmd)
        assertEquals(path, WindowsAutoStart.parseRunExecutable(cmd))
        assertTrue(WindowsAutoStart.hasMinimizedArg(arrayOf("--MINIMIZED")))
        assertFalse(WindowsAutoStart.hasMinimizedArg(arrayOf("--compare-ui")))
    }

    @Test
    fun `setEnabled and syncWithConfig manage registry safely and never touch registry in dev mode`() {
        val backend = FakeRegistryBackend()
        val oldExe = WindowsAutoStart.Availability.Supported("""D:\OldDir\MeloCap.exe""")
        val newExe = WindowsAutoStart.Availability.Supported("""D:\NewDir\MeloCap.exe""")
        val devMode = WindowsAutoStart.Availability.Unsupported("dev")

        // 开启成功写入带 --minimized 的启动项
        val enabledResult = WindowsAutoStart.setEnabled(true, oldExe, backend)
        assertTrue(enabledResult.isSuccess)
        assertTrue(WindowsAutoStart.isEnabled(backend))
        assertEquals(
            """"D:\OldDir\MeloCap.exe" --minimized""",
            backend.readValue(WindowsAutoStart.RUN_REGISTRY_KEY, WindowsAutoStart.VALUE_NAME),
        )

        // 开发模式运行 syncWithConfig 与 setEnabled(false) 绝不覆盖或删除已安装版本的真实注册表项
        WindowsAutoStart.syncWithConfig(enabled = false, availability = devMode, backend = backend)
        assertTrue(WindowsAutoStart.isEnabled(backend))
        assertTrue(WindowsAutoStart.setEnabled(true, devMode, backend).isFailure)
        assertTrue(WindowsAutoStart.setEnabled(false, devMode, backend).isFailure)
        assertTrue(WindowsAutoStart.isEnabled(backend))

        // 更换安装目录后启动同步自动修正路径
        WindowsAutoStart.syncWithConfig(enabled = true, availability = newExe, backend = backend)
        assertEquals(
            """"D:\NewDir\MeloCap.exe" --minimized""",
            backend.readValue(WindowsAutoStart.RUN_REGISTRY_KEY, WindowsAutoStart.VALUE_NAME),
        )

        // 关闭后删除注册表项
        val disabledResult = WindowsAutoStart.setEnabled(false, newExe, backend)
        assertTrue(disabledResult.isSuccess)
        assertFalse(WindowsAutoStart.isEnabled(backend))
        assertNull(backend.readValue(WindowsAutoStart.RUN_REGISTRY_KEY, WindowsAutoStart.VALUE_NAME))
    }

    @Test
    fun `ConfigTransfer strips autoStartOnBoot on export and keeps local setting on import`() {
        val exported = ConfigTransfer.export(
            config = MonitorConfig(autoStartOnBoot = true),
            streamers = emptyList(),
            nowMillis = 1_700_000_000_000L,
        )
        val json = JSONObject(exported).getJSONObject("config")
        assertFalse("开机自启是本机注册表状态，不应随跨端配置导出", json.has("autoStartOnBoot"))

        val imported = checkNotNull(ConfigTransfer.parse(exported))
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(autoStartOnBoot = false), imported)
        assertFalse(applied.autoStartOnBoot)
    }
}
