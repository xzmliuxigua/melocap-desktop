package com.liverec.desktop.translate

import org.junit.Assert.*
import org.junit.Test

class SubtitleInstallGuidanceTest {
    @Test fun unavailableDependencyShowsOfficialDownloadAndExecutableGuidance() {
        val guidance = subtitleInstallGuidance(false)!!
        assertEquals("https://github.com/xzm9053-alt/live-translator/releases", guidance.downloadUrl)
        assertTrue(guidance.message.contains("LiveTranslator.exe"))
        assertTrue(guidance.message.contains("升级"))
    }

    @Test fun availableDependencyDoesNotTellUserToDownloadAgain() {
        assertNull(subtitleInstallGuidance(true))
    }
}
