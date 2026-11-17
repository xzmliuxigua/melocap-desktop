package com.liverec.desktop.translate

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class TranslatorInstallationTest {
    @Test fun requiresManifestAndMatchingDigestBeforeRunningAnything() {
        val dir=Files.createTempDirectory("translator-install").toFile()
        try {
            val exe=File(dir,"LiveTranslator.exe").apply {writeText("test executable")}
            assertEquals(TranslatorStatus.UNSUPPORTED,TranslatorInstallation.inspect(exe).status)
            val sha=MessageDigest.getInstance("SHA-256").digest(exe.readBytes()).joinToString(""){"%02x".format(it)}
            val manifest=JSONObject().put("product","live-translator").put("version","v-test").put("protocol",1)
                .put("build_id","build").put("sha256",sha).put("open_settings_models",true)
            File(dir,"liverec-cli.json").writeText(manifest.toString())
            assertEquals(TranslatorStatus.VERIFIED,TranslatorInstallation.inspect(exe).status)
            exe.appendText("modified")
            assertEquals(TranslatorStatus.UNSUPPORTED,TranslatorInstallation.inspect(exe).status)
        } finally {dir.deleteRecursively()}
    }
    @Test fun explicitMissingPathNeverFallsBack() {
        assertEquals(TranslatorStatus.MISSING,TranslatorInstallation.locate(SubtitleOptions(executablePath="Z:/missing/LiveTranslator.exe")).status)
    }
}
