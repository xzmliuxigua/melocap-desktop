package com.liverec.desktop.translate

import com.liverec.desktop.data.*
import kotlinx.coroutines.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

internal fun modelCapabilities(): JSONObject = JSONObject().put("job_overrides_version",1).put("local_asr",true)
    .put("vad",true).put("ffmpeg",true).put("ffprobe",true).put("model_settings_json", """
    {"schema_version":1,"settings":{"source_language":"ja","target_language":"zh-Hans",
    "asr_engine":"local_sensevoice","local_asr_model":"sensevoice-small","translation_backend":"local_nmt",
    "recognize_only":false,"translation_model":"opus-mt-ja-zh","translation_base_url":"https://example.invalid/v1",
    "translation_base_url_redacted":false,"domain_style":"general","has_translation_key":false},
    "asr_models":[{"id":"sensevoice-small","name":"SenseVoice","available":true},{"id":"whisper-tiny","name":"Whisper Tiny","available":true}],
    "translation_models":[{"id":"opus-mt-ja-zh","name":"Opus 日中","backend":"local_nmt","available":true},
    {"id":"test-cloud","name":"test-cloud","backend":"cloud","available":true},
    {"id":"test-custom","name":"test-custom","backend":"custom","available":true}]}
    """.trimIndent())

class SubtitleModelContractTest {
    @Test fun currentSnapshotAndBackendSpecificModelAreResolvedWithoutHardcodedCatalog() {
        val snapshot=TranslatorInstallation.parseModelSettings(modelCapabilities())!!
        assertEquals("zh-Hans",snapshot.settings.targetLanguage)
        val config=MonitorConfig(subtitleModelMode="override",subtitleTranslationBackendOverride="custom")
        assertEquals("test-custom",config.effectiveSubtitleSettings(snapshot)!!.translationModel)
        assertEquals("https://example.invalid/v1",config.effectiveSubtitleSettings(snapshot)!!.translationBaseUrl)
        assertNull(TranslatorInstallation.parseModelSettings(JSONObject()))
    }
    @Test fun malformedAndSecretBearingCapabilityDataIsRejected() {
        val valid=modelCapabilities().getString("model_settings_json")
        val invalid=listOf(valid+"{}",valid.replace("\"schema_version\":1","\"schema_version\":1.0"),
            valid.replace("\"schema_version\":1","\"schema_version\":1,\"schema_version\":1"),
            valid.replace("\"domain_style\":\"general\"","\"api_key\":\"secret\",\"domain_style\":\"general\""),
            valid.replace("https://example.invalid/v1","https://u:secret@example.invalid/v1"),
            valid.replace("https://example.invalid/v1","https://example.invalid/v1?key=secret"),
            valid.replace("\"available\":true","\"available\":\"true\""),
            valid.replace("\"translation_model\":\"opus-mt-ja-zh\"","\"translation_model\":\"absent\""),
            valid.replace("\"settings\"","'settings'"))
        for(text in invalid) assertTrue("Malformed payload accepted",runCatching {
            TranslatorInstallation.parseModelSettings(JSONObject().put("job_overrides_version",1).put("model_settings_json",text))
        }.isFailure)
        assertTrue(runCatching {TranslatorInstallation.parseModelSettings(modelCapabilities().put("job_overrides_version",0))}.isFailure)
    }
    @Test fun credentialUrlCannotTravelThroughConfigOrJobJson() {
        val invalid="https://example.invalid/v1?token=secret"
        val config=MonitorConfig(subtitleModelMode="override",subtitleTranslationBaseUrlOverride=invalid)
        assertFalse(ConfigCodec.encodeConfig(config).toString().contains("secret"))
        val decoded=ConfigCodec.decodeConfig(JSONObject().put("subtitleTranslationBaseUrlOverride",invalid))
        assertEquals("",decoded.subtitleTranslationBaseUrlOverride)
        val snapshot=TranslatorInstallation.parseModelSettings(modelCapabilities())!!
        assertTrue(runCatching {config.effectiveSubtitleSettings(snapshot)!!.toJobJson()}.isFailure)
        val redacted=snapshot.copy(settings=snapshot.settings.copy(translationBackend="custom",translationModel="test-custom",translationBaseUrl="",translationBaseUrlRedacted=true))
        assertFalse(JSONObject(MonitorConfig().effectiveSubtitleSettings(redacted)!!.toJobJson()).has("translation_base_url"))
    }
    @Test fun missingModeMigratesExplicitValuesAndRestoreFollowClearsAllOverrides() {
        val old=ConfigCodec.decodeConfig(JSONObject().put("subtitleLanguage","ja"))
        assertEquals("override",old.subtitleModelMode)
        val partial=ConfigCodec.decodeConfig(JSONObject().put("subtitleAsrModelOverride","whisper-tiny"))
        assertEquals("override",partial.subtitleModelMode)
        val reset=partial.copy(subtitleLanguage="ja",subtitleTargetLanguageOverride="en").followTranslatorModels()
        assertEquals("follow",reset.subtitleModelMode)
        assertEquals("",reset.subtitleAsrModelOverride)
        assertEquals("",reset.subtitleTargetLanguageOverride)
    }
    @Test fun backendChangeUsesSavedModelAndRejectsPathCredentials() {
        val caps=modelCapabilities()
        val doc=JSONObject(caps.getString("model_settings_json"))
        doc.getJSONObject("settings").put("translation_backend","cloud").put("translation_model","test-cloud")
        doc.getJSONArray("translation_models").put(JSONObject().put("id","opus-mt-en-zh").put("name","English to Chinese")
            .put("backend","local_nmt").put("available",true).put("selected",true)
            .put("source_languages",JSONArray(listOf("en"))).put("target_languages",JSONArray(listOf("zh-Hans"))))
        val snapshot=TranslatorInstallation.parseModelSettings(caps.put("model_settings_json",doc.toString()))!!
        val config=MonitorConfig(subtitleModelMode="override",subtitleTranslationBackendOverride="local_nmt",subtitleSourceLanguageOverride="en")
        assertEquals("opus-mt-en-zh",config.effectiveSubtitleSettings(snapshot)!!.translationModel)
        for(url in listOf("https://example.invalid/proxy/sk-secret/v1","https://example.invalid/opaque-credential/v1")) {
            assertFalse(isSafeSubtitleBaseUrl(url))
            val bad=config.copy(subtitleTranslationBaseUrlOverride=url)
            assertFalse(ConfigCodec.encodeConfig(bad).toString().contains("credential"))
            assertTrue(runCatching {bad.effectiveSubtitleSettings(snapshot)}.isFailure)
        }
    }

    @Test fun recordingSnapshotIsPreparedOnceWithoutBlockingSubmissionAndFailureStaysInSubtitleQueue() = runBlocking {
        val dir=Files.createTempDirectory("model-snapshot").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val gate=CompletableDeferred<Unit>()
        var probes=0
        var config=MonitorConfig(subtitleModelMode="override",subtitleAsrModelOverride="whisper-tiny")
        val snapshot=TranslatorInstallation.parseModelSettings(modelCapabilities())!!
        val seen=mutableListOf<SubtitleOptions>()
        val queue=SubtitleTaskQueue(scope) {_,options,_-> seen+=options;SubtitleResult(listOf(SubtitleCue(0,100,"word")))}
        try {
            val session=SubtitleSessionOptions(scope,config) { captured -> probes++;gate.await();captured.subtitleOptions(snapshot) }
            val video=File(dir,"seg.flv").apply {writeText("fixture")}
            assertTrue(queue.appendSegment(dir,video,0,session))
            assertTrue(queue.appendSegment(dir,video,5000,session))
            config=config.copy(subtitleAsrModelOverride="sensevoice-small")
            gate.complete(Unit)
            withTimeout(5000) {queue.awaitIdle(dir)}
            assertEquals(1,probes)
            assertEquals(2,seen.size)
            assertEquals("whisper-tiny",seen[0].modelSettings!!.localAsrModel)
            assertEquals(seen[0],seen[1])
            assertEquals(5000L,loadCuesFor(null,dir).last().startMillis)
            val previous=File(dir,"session.srt").readText()
            val broken=SubtitleSessionOptions(scope,config) {error("snapshot unavailable")}
            assertTrue(queue.appendSegment(dir,video,10000,broken))
            withTimeout(5000) {queue.awaitIdle(dir)}
            assertEquals("失败",queue.jobs.value[dir.canonicalPath]!!.phase)
            assertEquals(previous,File(dir,"session.srt").readText())
        } finally {scope.cancel();dir.deleteRecursively()}
    }
}
