package com.liverec.desktop.core

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 强校验 `:core-headless` 运行期 classpath 绝不混入 Compose / Skia / JNA / Swing / Android SDK。
 */
class CoreHeadlessClasspathTest {

    @Test
    fun classpathContainsNoUiOrDesktopOnlyLibraries() {
        val forbiddenPrefixes = listOf(
            "androidx.compose.",
            "org.jetbrains.skia.",
            "org.jetbrains.skiko.",
            "com.sun.jna.",
            "android.",
        )
        val probeClasses = listOf(
            "androidx.compose.runtime.Composer",
            "androidx.compose.ui.graphics.Color",
            "org.jetbrains.skia.Image",
            "org.jetbrains.skiko.SkiaLayer",
            "com.sun.jna.Native",
            "android.app.Activity",
        )
        val loader = this::class.java.classLoader
        val leaked = probeClasses.filter { name ->
            try {
                Class.forName(name, false, loader)
                true
            } catch (_: ClassNotFoundException) {
                false
            }
        }
        assertTrue("core-headless classpath 不应包含界面或平台专用库：$leaked", leaked.isEmpty())

        val cp = System.getProperty("java.class.path").orEmpty().lowercase()
        val forbiddenJarTokens = listOf("compose", "skiko", "skia", "jna", "android.jar")
        val badJars = cp.split(java.io.File.pathSeparatorChar)
            .filter { entry -> forbiddenJarTokens.any { token -> entry.substringAfterLast('\\').substringAfterLast('/').contains(token) } }
        assertTrue(
            "core-headless classpath 发现禁止的 JAR（$forbiddenPrefixes）：$badJars",
            badJars.isEmpty(),
        )
    }
}
