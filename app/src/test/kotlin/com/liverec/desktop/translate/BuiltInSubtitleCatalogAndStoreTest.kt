package com.liverec.desktop.translate

import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.EngineSlotConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SubtitleModelConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BuiltInSubtitleCatalogAndStoreTest {

    @Test
    fun `engine catalog counts canonical aliases and slot management match mobile spec`() {
        assertEquals(6, EngineCatalog.API_TRANSLATION_ENGINES.size)
        assertEquals(8, EngineCatalog.OPEN_SOURCE_TRANSLATION_ENGINES.size)
        assertEquals(4, EngineCatalog.CLOUD_ASR_ENGINES.size)
        assertEquals(8, LocalAsrModelCatalog.PRESETS.size)

        assertEquals("ALIDASHSCOPE", ModelPresets.canonicalTranslationId("QWEN"))
        assertEquals("OPENAI_CUSTOM", ModelPresets.canonicalTranslationId("OPENAI_COMPAT"))
        assertEquals("HY_MT3", ModelPresets.canonicalTranslationId("hy-mt3"))
        assertEquals("HY_MT3", ModelPresets.canonicalTranslationId("HYMT3"))
        assertEquals("ZHIPU", ModelPresets.canonicalTranslationId(""))
        assertEquals("NONE", ModelPresets.canonicalTranslationId("none"))

        assertTrue(EngineCatalog.supportsThinkingToggle("DEEPSEEK"))
        assertTrue(EngineCatalog.supportsThinkingToggle("ZHIPU"))
        assertTrue(EngineCatalog.isKeylessTranslation("MICROSOFT"))
        assertTrue(EngineCatalog.isKeylessTranslation("GOOGLE_FREE"))
        assertTrue(EngineCatalog.isOpenSourceTranslation("HY_MT3"))
        assertTrue(EngineCatalog.isOpenSourceTranslation("hy-mt3"))
        assertTrue(EngineCatalog.isKeyOptionalTranslation("HY_MT3"))
        assertTrue(EngineCatalog.isKeyOptionalTranslation("HYMT3"))
        assertFalse(ModelPresets.RECOMMENDED_COMPAT_MODELS.contains("hy-mt3:1.8b"))
        assertEquals("hy-mt3:1.8b", EngineCatalog.defaultModelForTranslation("HY_MT3"))
        assertEquals(
            listOf(
                "hy-mt3:1.8b",
                "hy-mt3:7b",
                "hy-mt3:30b-a3b",
                "hf.co/tencent/Hy-MT3-1.8B-GGUF:Q4_K_M",
                "hf.co/tencent/Hy-MT3-7B-GGUF:Q4_K_M",
            ),
            ModelPresets.forEngine("HY_MT3"),
        )
        assertEquals(
            "http://127.0.0.1:11434/v1/chat/completions",
            SubtitleTranslator.resolveTranslationEndpoint("HY_MT3", ""),
        )
        assertTrue(EngineCatalog.isOpenSourceTranslation("SAKURA"))

        // Alias slot key round-trip through ConfigCodec + offline boundary consistency
        val aliasMonitorCfg = MonitorConfig(
            subtitleModel = SubtitleModelConfig(
                enableTranslation = true,
                translationProvider = "hy-mt3",
                translationModel = "hy-mt3:7b",
                translationBaseUrl = "http://192.168.1.25:11434/v1",
                engineConfigs = mapOf(
                    "hy-mt3" to EngineSlotConfig(
                        model = "hy-mt3:7b",
                        baseUrl = "http://192.168.1.25:11434/v1",
                        thinking = false,
                    ),
                ),
            ),
        )
        val decodedAlias = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(aliasMonitorCfg))
        val resolvedAliasSlot = EngineCatalog.resolveTranslationSlot(decodedAlias.subtitleModel, "HY_MT3")
        assertEquals("hy-mt3:7b", resolvedAliasSlot.model)
        assertEquals("http://192.168.1.25:11434/v1", resolvedAliasSlot.baseUrl)
        assertTrue(BuiltInSubtitleEngine.isLocalTranslationEndpoint(decodedAlias.subtitleModel))

        // Public translationBaseUrl must NEVER be treated as local even when legacy translateApiUrl is loopback
        val mixedPublicOpts = SubtitleOptions(
            translate = true,
            allowNetwork = false,
            translateApiUrl = "http://127.0.0.1:11434/v1",
            subtitleModel = SubtitleModelConfig(
                enableTranslation = true,
                translationProvider = "HY_MT3",
                translationModel = "hy-mt3:1.8b",
                translationBaseUrl = "https://api.example.com/v1",
            ),
        )
        val effectiveMixed = BuiltInSubtitleEngine.resolveEffectiveTranslationConfig(mixedPublicOpts)
        assertFalse(BuiltInSubtitleEngine.isLocalTranslationEndpoint(effectiveMixed))

        var cfg = SubtitleModelConfig()
        cfg = EngineCatalog.applyTranslationSelection(
            cfg = cfg,
            providerId = "DEEPSEEK",
            model = "deepseek-reasoner",
            baseUrl = "https://api.deepseek.com/v1",
            thinking = true,
            activate = true,
        )
        assertEquals("DEEPSEEK", cfg.translationProvider)
        assertEquals("deepseek-reasoner", cfg.translationModel)
        assertTrue(cfg.aiDeepThinking)
        assertTrue(cfg.enableTranslation)

        cfg = EngineCatalog.applyTranslationSelection(
            cfg = cfg,
            providerId = "ZHIPU",
            model = "glm-4.5-flash",
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            thinking = false,
            activate = false,
        )
        // Inactive edit updates only that slot without hijacking current provider
        assertEquals("DEEPSEEK", cfg.translationProvider)
        assertEquals("glm-4.5-flash", EngineCatalog.resolveTranslationSlot(cfg, "ZHIPU").model)

        cfg = EngineCatalog.applyCloudAsrSelection(
            cfg = cfg,
            engine = AsrEngine.FUNASR_CLOUD,
            model = "paraformer-realtime-v2",
            endpoint = "",
            workspaceId = "ws-abc",
            appId = "",
        )
        assertEquals(AsrEngine.FUNASR_CLOUD, cfg.asrEngine)
        assertEquals("ws-abc", EngineCatalog.resolveAsrSlot(cfg, AsrEngine.FUNASR_CLOUD).workspaceId)
    }

    @Test
    fun `endpoint url policy enforces https for public hosts and permits http on local or lan hosts`() {
        val publicHttps = EndpointUrlPolicy.resolve(
            rawBaseUrl = "https://api.deepseek.com/v1/chat/completions",
            path = "/chat/completions",
            providerName = "DeepSeek",
        )
        assertEquals("https://api.deepseek.com/v1/chat/completions", publicHttps)

        val publicHttpBlocked = runCatching {
            EndpointUrlPolicy.resolve(
                rawBaseUrl = "http://api.deepseek.com/v1",
                path = "/chat/completions",
                providerName = "DeepSeek",
            )
        }
        assertTrue(publicHttpBlocked.isFailure)

        for (localUrl in listOf(
            "http://127.0.0.1:11434/v1",
            "http://localhost:8000/v1",
            "http://192.168.1.88:11434/v1",
            "http://10.0.0.5:8000/v1",
            "http://whisper-box.local:9000/v1",
        )) {
            val resolved = EndpointUrlPolicy.resolve(
                rawBaseUrl = localUrl,
                path = "/chat/completions",
                providerName = "LocalLLM",
            )
            assertTrue(resolved.startsWith("http://"))
        }
    }

    @Test
    fun `subtitle key store isolates keys per provider and asr engine and survives reload`() {
        val tmpDir = Files.createTempDirectory("subtitle-keystore-test").toFile()
        try {
            val keyFile = File(tmpDir, "subtitle-keys.json")
            val store = SubtitleKeyStore(keyFile)

            store.setTranslationKeyFor("DEEPSEEK", "sk-ds-123", syncLegacy = true)
            store.setTranslationKeyFor("ZHIPU", "zp-secret-456", syncLegacy = false)
            store.setAsrKeyFor(AsrEngine.SILICONFLOW_ASR.id, "sf-asr-789", syncLegacy = true)
            store.setAsrKeyFor(AsrEngine.WHISPER_API.id, "wh-asr-000", syncLegacy = false)

            assertEquals("sk-ds-123", store.getTranslationKeyFor("DEEPSEEK"))
            assertEquals("zp-secret-456", store.getTranslationKeyFor("ZHIPU"))
            assertEquals("sf-asr-789", store.getAsrKeyFor(AsrEngine.SILICONFLOW_ASR.id))
            assertEquals("wh-asr-000", store.getAsrKeyFor(AsrEngine.WHISPER_API.id))

            val reloaded = SubtitleKeyStore(keyFile)
            assertEquals("sk-ds-123", reloaded.getTranslationKeyFor("DEEPSEEK"))
            assertEquals("zp-secret-456", reloaded.getTranslationKeyFor("ZHIPU"))
            assertEquals("sf-asr-789", reloaded.getAsrKeyFor(AsrEngine.SILICONFLOW_ASR.id))

            reloaded.setTranslationKeyFor("DEEPSEEK", "", syncLegacy = true)
            reloaded.setAsrKeyFor(AsrEngine.SILICONFLOW_ASR.id, "", syncLegacy = true)
            val reloadedAfterClear = SubtitleKeyStore(keyFile)
            assertEquals("", reloadedAfterClear.getTranslationKeyFor("DEEPSEEK"))
            assertEquals("", reloadedAfterClear.getAsrKeyFor(AsrEngine.SILICONFLOW_ASR.id))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `glossary store supports multi-format import export prompt build and migration`() {
        val tmpDir = Files.createTempDirectory("subtitle-glossary-test").toFile()
        try {
            val store = GlossaryStore(File(tmpDir, "subtitle-glossary.json"))
            val imported = store.importText(
                """
                # comment line
                下饭操作	Clumsy play	游戏黑话
                gg -> Good Game
                carry=>带飞
                """.trimIndent(),
            )
            assertEquals(3, imported)
            assertEquals(3, store.entries.value.size)

            val firstId = store.entries.value.first().id
            store.toggle(firstId, enabled = false)
            val prompt = store.getEnabledTermsPrompt()
            assertFalse(prompt.contains("下饭操作"))
            assertTrue(prompt.contains("\"gg\" => \"Good Game\""))

            val tsv = store.exportTsv()
            assertTrue(tsv.contains("gg\tGood Game"))

            store.clearAll()
            val migrated = store.migrateLegacyPromptIfEmpty("老梗 = Old Meme")
            assertEquals(1, migrated)
            assertEquals("Old Meme", store.entries.value.single().target)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `local asr importer unpacks zip detects model rejects zip slip and protects vad weights on delete`() = runBlocking {
        val tmpDir = Files.createTempDirectory("subtitle-local-asr-test").toFile()
        try {
            val zipFile = File(tmpDir, "sensevoice-test.zip")
            ZipOutputStream(zipFile.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("sensevoice-small/model.int8.onnx"))
                zos.write(ByteArray(32) { 1 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("sensevoice-small/tokens.txt"))
                zos.write("hello\n".toByteArray())
                zos.closeEntry()
            }

            val rootDir = File(tmpDir, "LiveRecSubtitle")
            val result = LocalAsrArchiveImporter.importFromArchive(
                archiveFile = zipFile,
                rootDir = rootDir,
                targetModelId = "sensevoice-small",
            )
            assertTrue("Expected Success, got $result", result is ModelImportResult.Success)
            val probe = LocalAsrModelCatalog.probe(rootDir, "sensevoice-small")
            assertTrue(probe.isReady)
            assertNotNull(probe.files["model_file"])
            assertNotNull(probe.files["tokens_file"])

            // Shared VAD file outside specific preset directory must not be deleted
            val vadFile = File(rootDir, "models/vad/silero_vad.onnx").apply {
                parentFile.mkdirs()
                writeBytes(ByteArray(16) { 7 })
            }
            assertTrue(LocalAsrModelCatalog.deleteModelFiles(rootDir, "sensevoice-small"))
            assertFalse(LocalAsrModelCatalog.probe(rootDir, "sensevoice-small").isReady)
            assertTrue("silero_vad.onnx must be preserved", vadFile.isFile)

            // Zip slip traversal check
            val evilZip = File(tmpDir, "evil.zip")
            ZipOutputStream(evilZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("../../escaped.txt"))
                zos.write("bad".toByteArray())
                zos.closeEntry()
            }
            val evilResult = LocalAsrArchiveImporter.importFromArchive(
                archiveFile = evilZip,
                rootDir = rootDir,
                targetModelId = "sensevoice-small",
            )
            assertTrue(evilResult is ModelImportResult.Failure)
            assertFalse(File(tmpDir, "escaped.txt").exists())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `config codec and transfer preserve extended subtitle model config without leaking secrets`() {
        val original = MonitorConfig(
            subtitleModuleEnabled = true,
            subtitleRecognizeOnly = false,
            subtitleTranslate = true,
            subtitleTranslateApiKey = "SECRET_TRANSLATE_KEY",
            subtitleAsrApiKey = "SECRET_ASR_KEY",
            subtitleModel = SubtitleModelConfig(
                asrEngine = AsrEngine.SILICONFLOW_ASR,
                asrModel = "FunAudioLLM/SenseVoiceSmall",
                enableTranslation = true,
                translationProvider = "DEEPSEEK",
                translationModel = "deepseek-chat",
                targetLang = "zh-Hans",
                vadMinSilenceSec = 0.45f,
                vadMaxSpeechSec = 7,
                engineConfigs = mapOf(
                    "DEEPSEEK" to EngineSlotConfig(
                        model = "deepseek-chat",
                        baseUrl = "https://api.deepseek.com/v1",
                        thinking = false,
                    ),
                ),
            ),
        )
        val encoded = ConfigCodec.encodeConfig(original)
        val decodedConfig = ConfigCodec.decodeConfig(encoded)
        assertEquals(AsrEngine.SILICONFLOW_ASR, decodedConfig.subtitleModel.asrEngine)
        assertEquals("DEEPSEEK", decodedConfig.subtitleModel.translationProvider)
        assertEquals(0.45f, decodedConfig.subtitleModel.vadMinSilenceSec, 0.001f)
        assertEquals(7, decodedConfig.subtitleModel.vadMaxSpeechSec)

        val exportedJson = ConfigTransfer.export(original, emptyList(), System.currentTimeMillis())
        assertFalse(exportedJson.contains("SECRET_TRANSLATE_KEY"))
        assertFalse(exportedJson.contains("SECRET_ASR_KEY"))
        val importedBundle = ConfigTransfer.parse(exportedJson)!!
        val merged = ConfigTransfer.applyImportedConfig(MonitorConfig(), importedBundle)
        assertEquals("DEEPSEEK", merged.subtitleModel.translationProvider)
        assertEquals("", merged.subtitleTranslateApiKey)
        assertEquals("", merged.subtitleAsrApiKey)
    }
}
