package com.liverec.desktop.translate
import com.liverec.desktop.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class SubtitleConfigTest {
 @Test fun oldConfigKeepsAutomaticSubtitlesAndNetworkDisabled() {
   val c=ConfigCodec.decodeConfig(JSONObject())
   assertFalse(c.autoSubtitle);assertFalse(c.subtitleTranslate);assertFalse(c.subtitleAllowNetwork)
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
