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
}
