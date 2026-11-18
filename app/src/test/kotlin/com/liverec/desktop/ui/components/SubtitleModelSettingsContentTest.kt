package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.translate.*
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.*
import org.json.JSONObject
import org.junit.Test

class SubtitleModelSettingsContentTest {
    private val snapshot=TranslatorSettingsSnapshot(
        settings=SubtitleTranslatorSettings(localAsrModel="sensevoice-small",translationBackend="local_nmt",
            translationModel="opus-mt-ja-zh",sourceLanguage="ja",targetLanguage="zh-Hans"),
        asrModels=listOf(SubtitleModelOption("sensevoice-small","SenseVoice",available=true),SubtitleModelOption("whisper-tiny","Whisper Tiny",available=true)),
        translationModels=listOf(SubtitleModelOption("opus-mt-ja-zh","Opus 日中","local_nmt",true)),
        jobOverridesVersion=1)

    @Test fun copySaveAndRestoreFollowUseOnlyRecordingConfig() {
        var config=MonitorConfig()
        val copied=config.copyTranslatorModels(snapshot)
        assertEquals("override",copied.subtitleModelMode)
        assertEquals("sensevoice-small",copied.subtitleAsrModelOverride)
        assertEquals("local_nmt",copied.subtitleTranslationBackendOverride)
        val changed=copied.copy(subtitleAsrModelOverride="whisper-tiny")
        assertEquals("whisper-tiny",changed.subtitleAsrModelOverride)
        val restored=changed.followTranslatorModels()
        assertEquals("follow",restored.subtitleModelMode)
        assertTrue(listOf(restored.subtitleAsrModelOverride,restored.subtitleTranslationBackendOverride,
            restored.subtitleTranslationModelOverride,restored.subtitleTargetLanguageOverride).all(String::isEmpty))
    }

    @Test fun settingsContentShowsSnapshotAndCredentialBoundary() {
        assertFalse(snapshot.settings.hasTranslationKey)
        assertFalse(snapshot.settings.toString().contains("api_key"))
        val job=JSONObject( MonitorConfig().copyTranslatorModels(snapshot).effectiveSubtitleSettings(snapshot)!!.toJobJson())
        assertFalse(job.has("api_key"))
        assertFalse(job.has("custom_api_key"))
    }
}
