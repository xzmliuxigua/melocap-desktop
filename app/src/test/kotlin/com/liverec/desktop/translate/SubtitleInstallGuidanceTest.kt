package com.liverec.desktop.translate

import org.junit.Assert.*
import org.junit.Test

class SubtitleInstallGuidanceTest {
    @Test fun unavailableDependencyShowsOfficialDownloadAndExpectedFolderLayout() {
        val guidance = subtitleInstallGuidance(false)!!
        assertEquals("https://github.com/xzm9053-alt/live-translator/releases", guidance.downloadUrl)
        assertTrue(guidance.message.contains("tools/video_pipeline.py"))
        assertTrue(guidance.message.contains("模型"))
    }

    @Test fun availableDependencyDoesNotTellUserToDownloadAgain() {
        assertNull(subtitleInstallGuidance(true))
    }
}
