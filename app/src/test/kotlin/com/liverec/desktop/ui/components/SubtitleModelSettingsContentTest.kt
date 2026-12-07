package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SubtitleModelConfig
import com.liverec.desktop.translate.*
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.*
import org.json.JSONObject
import org.junit.Test
import javax.swing.SwingUtilities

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

    @Test
    fun `VAD 参数解析支持后端全范围 0_10至1_50秒 与 1至15秒 并安全钳位`() {
        assertEquals(0.10f, parseVadMinSilenceSec("0.01")!!, 0.0001f)
        assertEquals(0.35f, parseVadMinSilenceSec("0.35")!!, 0.0001f)
        assertEquals(1.25f, parseVadMinSilenceSec("1.25")!!, 0.0001f)
        assertEquals(1.50f, parseVadMinSilenceSec("１．５")!!, 0.0001f)
        assertEquals(0.35f, parseVadMinSilenceSec("０。３５")!!, 0.0001f)
        assertEquals(1.50f, parseVadMinSilenceSec("1.50")!!, 0.0001f)
        assertEquals(1.50f, parseVadMinSilenceSec("3.0")!!, 0.0001f)
        assertNull(parseVadMinSilenceSec(""))
        assertNull(parseVadMinSilenceSec("abc"))

        assertEquals(1, parseVadMaxSpeechSec("0"))
        assertEquals(1, parseVadMaxSpeechSec("-5"))
        assertEquals(12, parseVadMaxSpeechSec("12"))
        assertEquals(12, parseVadMaxSpeechSec("１２"))
        assertEquals(15, parseVadMaxSpeechSec("15"))
        assertEquals(15, parseVadMaxSpeechSec("99"))
        assertNull(parseVadMaxSpeechSec(""))
        assertNull(parseVadMaxSpeechSec("12.5"))
    }

    @Test
    fun `SubtitleAsrPicker 保留后端全范围 VAD 数值并支持点击就地编辑确认与 Esc 取消`() {
        val updates = mutableListOf<Pair<Float, Int>>()
        val scrollTarget = mutableStateOf(0)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(720, 760), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var cfg by remember {
                        mutableStateOf(
                            SubtitleModelConfig(
                                vadMinSilenceSec = 1.35f,
                                vadMaxSpeechSec = 14,
                            ),
                        )
                    }
                    val scroll = rememberScrollState()
                    LaunchedEffect(scrollTarget.value, scroll.maxValue) {
                        if (scrollTarget.value > 0) {
                            scroll.scrollTo(scroll.maxValue)
                        }
                    }
                    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp)) {
                        SubtitleAsrPicker(
                            modelConfig = cfg,
                            onSelectLocalAsr = {},
                            onSaveCloudAsr = { _, _, _, _, _, _ -> },
                            onUpdateVad = { minSil, maxSp ->
                                updates += minSil to maxSp
                                cfg = cfg.copy(vadMinSilenceSec = minSil, vadMaxSpeechSec = maxSp).sanitized()
                            },
                            onBack = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                // 滚到底部 VAD 参数卡片
                scrollTarget.value = 10_000
                scene.render()

                fun allTexts() = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                fun findTag(tag: String) = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == tag
                } ?: error(
                    "Missing testTag='$tag', availableTags=" +
                        scene.semanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) } +
                        ", texts=" + allTexts(),
                )
                fun clickTag(tag: String) {
                    val node = findTag(tag)
                    scene.pointerDown(node.boundsInRoot.center)
                    scene.pointerUp(node.boundsInRoot.center)
                    scene.render()
                }

                val initialTexts = allTexts()
                assertTrue("1.35 秒不应被截断为 1.00 秒，actual=$initialTexts", "1.35 秒" in initialTexts)
                assertTrue("14 秒不应被截断为 10 秒，actual=$initialTexts", "14 秒" in initialTexts)

                // 1) 点击最小静音停顿读数，直接输入 1.45 并按 Enter 提交
                clickTag("vad-min-silence-readout")
                val minInput = findTag("vad-min-silence-input")
                minInput.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("1.45"))
                scene.render()
                scene.press(Key.Enter)
                assertEquals(1, updates.size)
                assertEquals(1.45f, updates.last().first, 0.001f)
                assertEquals(14, updates.last().second)
                assertTrue("1.45 秒" in allTexts())

                // 2) 点击单句最长上限读数，输入 12 但按 Esc 取消，不触发回调且保持 14 秒
                clickTag("vad-max-speech-readout")
                val maxInputEsc = findTag("vad-max-speech-input")
                maxInputEsc.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("12"))
                scene.render()
                scene.press(Key.Escape)
                assertEquals("Esc 取消不得提交 VAD 更新", 1, updates.size)
                assertTrue("14 秒" in allTexts())

                // 3) 再次点击单句最长上限读数，输入超界值 25 并按 Enter，自动钳位至 15 秒
                clickTag("vad-max-speech-readout")
                val maxInputCommit = findTag("vad-max-speech-input")
                maxInputCommit.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("25"))
                scene.render()
                scene.press(Key.Enter)
                assertEquals(2, updates.size)
                assertEquals(15, updates.last().second)
                assertTrue("15 秒" in allTexts())
            }
        }
    }
}
