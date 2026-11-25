package com.liverec.desktop.translate

import org.junit.Assert.*
import org.junit.Test

class SubtitleInstallGuidanceTest {
    @Test fun unavailableDependencyShowsBuiltInSettingsGuidanceWithoutTranslatorExe() {
        val guidance = subtitleInstallGuidance(false)!!
        assertEquals("", guidance.downloadUrl)
        assertFalse(guidance.message.contains("LiveTranslator.exe"))
        assertFalse(guidance.message.contains("西瓜翻译"))
        assertTrue(guidance.message.contains("设置 → 语音字幕"))
    }

    @Test fun availableDependencyReturnsNull() {
        assertNull(subtitleInstallGuidance(true))
    }
}
