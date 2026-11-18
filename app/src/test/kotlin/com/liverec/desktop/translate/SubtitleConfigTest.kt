package com.liverec.desktop.translate
import com.liverec.desktop.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class SubtitleConfigTest {
 @Test fun oldConfigKeepsAutomaticSubtitlesAndNetworkDisabled() {
   val c=ConfigCodec.decodeConfig(JSONObject())
   assertFalse(c.autoSubtitle);assertFalse(c.subtitleTranslate);assertFalse(c.subtitleAllowNetwork)
   assertEquals("follow",c.subtitleModelMode)
   assertEquals("",c.subtitleAsrModelOverride)
 }
 @Test fun followUsesTranslatorSnapshotButKeepsAsrLanguageSeparate() {
   val snapshot=TranslatorSettingsSnapshot(
     settings=SubtitleTranslatorSettings(asrEngine="generic_openai",localAsrModel="whisper-small",translationBackend="local_nmt",
       recognizeOnly=true,translationModel="opus-mt-en-zh",translationBaseUrl="",sourceLanguage="en",targetLanguage="ja",domainStyle="game_anime"),
     asrModels=listOf(SubtitleModelOption("whisper-small","Whisper Small",available=true)),
     translationModels=listOf(SubtitleModelOption("opus-mt-en-zh","Opus English-Chinese","local_nmt",true)))
   val options=MonitorConfig(subtitleLanguage="ko",subtitleTranslate=true).subtitleOptions(snapshot)
   assertEquals("ko",options.language)
   assertEquals("whisper-small",options.modelSettings!!.localAsrModel)
   assertEquals("local_nmt",options.modelSettings.translationBackend)
   assertEquals("en",options.modelSettings.sourceLanguage)
   assertEquals("ja",options.modelSettings.targetLanguage)
   assertFalse(options.modelSettings.recognizeOnly)
 }
 @Test fun explicitOverridesWinAndJobJsonContainsNoCredentials() {
   val snapshot=TranslatorSettingsSnapshot(settings=SubtitleTranslatorSettings(
     localAsrModel="sensevoice-small",translationBackend="cloud",translationModel="translator-model",
     sourceLanguage="ja",targetLanguage="zh-Hans"),
     asrModels=listOf(SubtitleModelOption("sensevoice-small","SenseVoice",available=true)),translationModels=emptyList())
   val config=MonitorConfig(subtitleModelMode="override",subtitleAsrModelOverride="whisper-tiny",
     subtitleTranslationBackendOverride="none",subtitleTranslationModelOverride="",
     subtitleSourceLanguageOverride="en",subtitleTargetLanguageOverride="fr",subtitleDomainStyleOverride="academic")
   val effective=config.subtitleOptions(snapshot).modelSettings!!
   assertEquals("whisper-tiny",effective.localAsrModel)
   assertEquals("none",effective.translationBackend)
   assertEquals("en",effective.sourceLanguage)
   assertEquals("fr",effective.targetLanguage)
   assertEquals("academic",effective.domainStyle)
   val job=JSONObject(effective.toJobJson())
   assertEquals(1,job.getInt("schema_version"))
   assertEquals("local_sensevoice",job.getString("asr_engine"))
   assertFalse(job.has("api_key"));assertFalse(job.has("custom_api_key"));assertFalse(job.has("local_asr_custom_dir"))
 }
 @Test fun overrideFieldsRoundtripAndTravelButExecutablePathStaysLocal() {
   val c=MonitorConfig(subtitleExecutablePath="E:/local/LiveTranslator.exe",subtitleModelMode="override",
     subtitleAsrModelOverride="whisper-small",subtitleTranslationBackendOverride="custom",
     subtitleTranslationModelOverride="my-model",subtitleTranslationBaseUrlOverride="https://example.invalid/v1",
     subtitleSourceLanguageOverride="ko",subtitleTargetLanguageOverride="en",subtitleDomainStyleOverride="business")
   val d=ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(c))
   assertEquals(c,d)
   val exported=JSONObject(ConfigTransfer.export(c,emptyList(),0L)).getJSONObject("config")
   assertFalse(exported.has("subtitleExecutablePath"))
   assertEquals("whisper-small",exported.getString("subtitleAsrModelOverride"))
   val local=MonitorConfig(subtitleExecutablePath="Z:/this-machine.exe")
   val merged=ConfigTransfer.applyImportedConfig(local,ConfigTransfer.parse(ConfigTransfer.export(c,emptyList(),0L))!!)
   assertEquals("Z:/this-machine.exe",merged.subtitleExecutablePath)
   assertEquals("override",merged.subtitleModelMode)
   assertEquals("https://example.invalid/v1",merged.subtitleTranslationBaseUrlOverride)
 }
 @Test fun legacyFollowWorksWithoutV2SnapshotAndOverridesRequireCapabilities() {
   val legacy=MonitorConfig(subtitleLanguage="ja").subtitleOptions(null)
   assertNull(legacy.modelSettings)
   val override=MonitorConfig(subtitleModelMode="override",subtitleAsrModelOverride="whisper-tiny").subtitleOptions(null)
   assertTrue(override.modelOverridesRequested)
 }
 @Test fun subtitleSettingsRoundtrip() {
   val c=MonitorConfig(autoSubtitle=true,subtitleProjectPath="E:/翻译",subtitlePythonPath="python.exe",subtitleLanguage="ja",subtitleTranslate=true,subtitleAllowNetwork=false,subtitleExportMode="burn")
   val d=ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(c))
   assertEquals(c.subtitleProjectPath,d.subtitleProjectPath);assertEquals("ja",d.subtitleLanguage)
   assertTrue(d.autoSubtitle);assertTrue(d.subtitleTranslate);assertFalse(d.subtitleAllowNetwork);assertEquals("burn",d.subtitleExportMode)
 }
 @Test fun executableIsLocalOnlyAndLegacyConfigStillDecodes() {
   val local=MonitorConfig(subtitleExecutablePath="E:/中文 Path/LiveTranslator.exe",subtitleLanguage="en")
   assertEquals(local,ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(local)))
   val exported=ConfigTransfer.export(local,emptyList(),0L)
   assertFalse(JSONObject(exported).getJSONObject("config").has("subtitleExecutablePath"))
   val incoming=JSONObject(exported)
   incoming.getJSONObject("config").put("subtitleExecutablePath","Z:/foreign.exe").put("subtitleLanguage","ja")
   val merged=ConfigTransfer.applyImportedConfig(local,ConfigTransfer.parse(incoming.toString())!!)
   assertEquals(local.subtitleExecutablePath,merged.subtitleExecutablePath)
   assertEquals("ja",merged.subtitleLanguage)
   val legacy=ConfigCodec.decodeConfig(JSONObject().put("subtitleProjectPath","E:/翻译").put("subtitlePythonPath","python.exe"))
   assertEquals("",legacy.subtitleExecutablePath)
   assertEquals("E:/翻译",legacy.subtitleOptions().projectPath)
   assertEquals(local.subtitleExecutablePath,local.subtitleOptions().executablePath)
 }
}
