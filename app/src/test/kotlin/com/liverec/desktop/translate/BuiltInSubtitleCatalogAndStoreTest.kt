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
        assertEquals(6, LocalAsrModelCatalog.PRESETS.size)

        assertEquals("ALIDASHSCOPE", ModelPresets.canonicalTranslationId("QWEN"))
        assertEquals("OPENAI_CUSTOM", ModelPresets.canonicalTranslationId("OPENAI_COMPAT"))
        assertEquals("HY_MT3", ModelPresets.canonicalTranslationId("hy-mt3"))
        assertEquals("HY_MT3", ModelPresets.canonicalTranslationId("HYMT3"))
        assertEquals("TRANSLATE_GEMMA", ModelPresets.canonicalTranslationId("translate-gemma"))
        assertEquals("QWEN_LOCAL", ModelPresets.canonicalTranslationId("qwen3"))
        assertEquals("ZHIPU", ModelPresets.canonicalTranslationId(""))
        assertEquals("NONE", ModelPresets.canonicalTranslationId("none"))

        assertTrue(EngineCatalog.supportsThinkingToggle("DEEPSEEK"))
        assertTrue(EngineCatalog.supportsThinkingToggle("ZHIPU"))
        assertTrue(EngineCatalog.isKeylessTranslation("MICROSOFT"))
        assertTrue(EngineCatalog.isKeylessTranslation("GOOGLE_FREE"))
        assertTrue(EngineCatalog.isOpenSourceTranslation("HY_MT3"))
        assertTrue(EngineCatalog.isOpenSourceTranslation("hy-mt3"))
        assertTrue(EngineCatalog.isOpenSourceTranslation("TRANSLATE_GEMMA"))
        assertTrue(EngineCatalog.isOpenSourceTranslation("SEED_X"))
        assertTrue(EngineCatalog.isOpenSourceTranslation("QWEN_LOCAL"))
        assertTrue(EngineCatalog.isOpenSourceTranslation("NLLB_200"))
        assertTrue(EngineCatalog.isKeyOptionalTranslation("HY_MT3"))
        assertTrue(EngineCatalog.isKeyOptionalTranslation("HYMT3"))
        assertTrue(EngineCatalog.isKeyOptionalTranslation("TRANSLATE_GEMMA"))
        assertTrue(EngineCatalog.isKeyOptionalTranslation("SEED_X"))
        assertTrue(EngineCatalog.isKeyOptionalTranslation("QWEN_LOCAL"))
        assertTrue(EngineCatalog.isKeyOptionalTranslation("NLLB_200"))
        assertEquals("translategemma:4b", EngineCatalog.defaultModelForTranslation("TRANSLATE_GEMMA"))
        assertEquals("qwen3:8b", EngineCatalog.defaultModelForTranslation("QWEN_LOCAL"))
        assertTrue(ModelPresets.forEngine("SAKURA").contains("sakura:7b"))
        assertEquals(
            "http://127.0.0.1:11434/v1/chat/completions",
            SubtitleTranslator.resolveTranslationEndpoint("TRANSLATE_GEMMA", ""),
        )
        assertEquals(
            listOf("你好", "欢迎"),
            SubtitleTranslator.parseTranslatedLines("<think>\n1. 思考过程\n</think>\n[1] 你好\n[2] 欢迎", 2),
        )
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

    @Test
    fun `importer routes flat paraformer and firered archives to built-in presets and rejects transducer joiner`() = runBlocking {
        val tmpDir = Files.createTempDirectory("subtitle-arch-routing-test").toFile()
        try {
            val rootDir = File(tmpDir, "LiveRecSubtitle")

            // 1. Flat 02_Paraformer zip imported while SenseVoice is targeted -> routes to built-in paraformer-zh (no custom 02_Paraforme)
            val pfZip = File(tmpDir, "02_Paraformer_中文工业级会议_INT8(推荐).zip")
            ZipOutputStream(pfZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("model.int8.onnx"))
                zos.write(ByteArray(32) { 2 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tokens.txt"))
                zos.write("中\n".toByteArray())
                zos.closeEntry()
            }
            val pfRes = LocalAsrArchiveImporter.importFromArchive(pfZip, rootDir, "sensevoice-small")
            assertTrue("Expected Paraformer success, got $pfRes", pfRes is ModelImportResult.Success)
            assertEquals("paraformer-zh", (pfRes as ModelImportResult.Success).modelId)
            assertTrue(LocalAsrModelCatalog.getCustomPresets(rootDir).isEmpty())
            assertTrue(LocalAsrModelCatalog.probe(rootDir, "paraformer-zh").isReady)

            // 2. Flat 07_FireRedASR zip -> routes to built-in fire-red-asr AND hyphenated fire-red-asr dir probes ready
            val frZip = File(tmpDir, "07_FireRedASR_小红书工业级中文低错率_INT8.zip")
            ZipOutputStream(frZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("encoder.int8.onnx"))
                zos.write(ByteArray(32) { 3 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("decoder.int8.onnx"))
                zos.write(ByteArray(32) { 4 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tokens.txt"))
                zos.write("红\n".toByteArray())
                zos.closeEntry()
            }
            val frRes = LocalAsrArchiveImporter.importFromArchive(frZip, rootDir, "sensevoice-small")
            assertTrue("Expected FireRed success, got $frRes", frRes is ModelImportResult.Success)
            assertEquals("fire-red-asr", (frRes as ModelImportResult.Success).modelId)
            val frProbe = LocalAsrModelCatalog.probe(rootDir, "fire-red-asr")
            assertTrue("fire-red-asr preset directory must probe ready", frProbe.isReady)

            // 3. Parakeet-TDT-v3 (NeMo Transducer with joiner + bpe.vocab) -> routes to built-in parakeet-tdt-v3
            val parakeetZip = File(tmpDir, "04_Parakeet_TDT_v3_欧美25语种极速标点_INT8.zip")
            ZipOutputStream(parakeetZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("parakeet-tdt-v3/encoder.int8.onnx"))
                zos.write(ByteArray(32) { 1 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("parakeet-tdt-v3/decoder.int8.onnx"))
                zos.write(ByteArray(16) { 2 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("parakeet-tdt-v3/joiner.int8.onnx"))
                zos.write(ByteArray(16) { 3 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("parakeet-tdt-v3/tokens.txt"))
                zos.write("<blk> 0\n".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("parakeet-tdt-v3/bpe.vocab"))
                zos.write("hello 0\n".toByteArray())
                zos.closeEntry()
            }
            val pkRes = LocalAsrArchiveImporter.importFromArchive(parakeetZip, rootDir, "sensevoice-small")
            assertTrue("Expected Parakeet success, got $pkRes", pkRes is ModelImportResult.Success)
            assertEquals("parakeet-tdt-v3", (pkRes as ModelImportResult.Success).modelId)
            val pkProbe = LocalAsrModelCatalog.probe(rootDir, "parakeet-tdt-v3")
            assertTrue("parakeet-tdt-v3 preset must probe ready", pkProbe.isReady)
            assertNotNull(pkProbe.files["joiner_file"])
            assertNotNull(pkProbe.files["bpe_vocab"])

            // 4. Zipformer Transducer with joiner.onnx -> still rejected cleanly (neither Whisper nor Parakeet)
            val zipformerZip = File(tmpDir, "09_X_ASR_中英双语流式_Zipformer_ONNX.zip")
            ZipOutputStream(zipformerZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("encoder.onnx"))
                zos.write(ByteArray(16) { 1 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("decoder.onnx"))
                zos.write(ByteArray(16) { 2 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("joiner.onnx"))
                zos.write(ByteArray(16) { 3 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tokens.txt"))
                zos.write("a\n".toByteArray())
                zos.closeEntry()
            }
            val zfRes = LocalAsrArchiveImporter.importFromArchive(zipformerZip, rootDir, "parakeet-tdt-v3")
            assertTrue("Zipformer Transducer must fail cleanly even when Parakeet targeted, got $zfRes", zfRes is ModelImportResult.Failure)
            assertTrue((zfRes as ModelImportResult.Failure).reason.contains("joiner.onnx"))
            assertTrue(zfRes.reason.contains("01～06"))

            // 5. Unlabeled/nested streaming Transducer (no bpe.vocab, no parakeet/nemo/tdt) MUST also be rejected even when Parakeet card is selected
            val unlabeledZip = File(tmpDir, "09_中英流式.zip")
            ZipOutputStream(unlabeledZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("09_X_ASR_Zipformer/onnx/encoder-epoch-99-avg-1.onnx"))
                zos.write(ByteArray(16) { 1 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("09_X_ASR_Zipformer/onnx/decoder-epoch-99-avg-1.onnx"))
                zos.write(ByteArray(16) { 2 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("09_X_ASR_Zipformer/onnx/joiner-epoch-99-avg-1.onnx"))
                zos.write(ByteArray(16) { 3 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("09_X_ASR_Zipformer/onnx/tokens.txt"))
                zos.write("a\n".toByteArray())
                zos.closeEntry()
            }
            val unlabeledRes = LocalAsrArchiveImporter.importFromArchive(unlabeledZip, rootDir, "parakeet-tdt-v3")
            assertTrue("Unlabeled streaming Transducer must be rejected, got $unlabeledRes", unlabeledRes is ModelImportResult.Failure)

            // 6. Nested Parakeet WITHOUT bpe.vocab (ModelScope fenghs layout) still detects via parent path
            val noBpePkZip = File(tmpDir, "pack.zip")
            ZipOutputStream(noBpePkZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("parakeet-tdt-v3/onnx/encoder.int8.onnx"))
                zos.write(ByteArray(16) { 1 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("parakeet-tdt-v3/onnx/decoder.int8.onnx"))
                zos.write(ByteArray(16) { 2 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("parakeet-tdt-v3/onnx/joiner.int8.onnx"))
                zos.write(ByteArray(16) { 3 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("parakeet-tdt-v3/onnx/tokens.txt"))
                zos.write("a\n".toByteArray())
                zos.closeEntry()
            }
            val noBpePkRes = LocalAsrArchiveImporter.importFromArchive(noBpePkZip, rootDir, "sensevoice-small")
            assertTrue("Nested Parakeet without bpe.vocab must succeed, got $noBpePkRes", noBpePkRes is ModelImportResult.Success)
            assertEquals("parakeet-tdt-v3", (noBpePkRes as ModelImportResult.Success).modelId)

            // 7. Targeting whisper-small and importing Turbo / renamed tiny zip must NOT overwrite whisper-small
            val smallDir = File(rootDir, "models/asr/whisper-small").apply { mkdirs() }
            val smallSentinel = File(smallDir, "small-encoder.int8.onnx").apply { writeBytes(ByteArray(24) { 9 }) }
            File(smallDir, "small-decoder.int8.onnx").writeBytes(ByteArray(16) { 9 })
            File(smallDir, "small-tokens.txt").writeText("s\n")
            val renamedTinyZip = File(tmpDir, "model.zip")
            ZipOutputStream(renamedTinyZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("tiny-encoder.int8.onnx"))
                zos.write(ByteArray(16) { 1 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tiny-decoder.int8.onnx"))
                zos.write(ByteArray(16) { 2 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tiny-tokens.txt"))
                zos.write("t\n".toByteArray())
                zos.closeEntry()
            }
            val tinyImportRes = LocalAsrArchiveImporter.importFromArchive(renamedTinyZip, rootDir, "whisper-small")
            assertTrue("Expected custom Whisper import, got $tinyImportRes", tinyImportRes is ModelImportResult.Success)
            assertTrue((tinyImportRes as ModelImportResult.Success).modelId.startsWith("custom-whisper-"))
            assertTrue("Existing whisper-small weights must stay intact", smallSentinel.isFile && smallSentinel.length() == 24L)

            // 8. Legacy pre-installed whisper-tiny / moonshine-tiny stay discoverable, usable, and deletable
            val legacyMoonDir = File(rootDir, "models/asr/moonshine-tiny").apply { mkdirs() }
            File(legacyMoonDir, "preprocess.onnx").writeBytes(ByteArray(8) { 1 })
            File(legacyMoonDir, "encode.int8.onnx").writeBytes(ByteArray(8) { 2 })
            File(legacyMoonDir, "uncached_decode.int8.onnx").writeBytes(ByteArray(8) { 3 })
            File(legacyMoonDir, "cached_decode.int8.onnx").writeBytes(ByteArray(8) { 4 })
            File(legacyMoonDir, "tokens.txt").writeText("a\n")
            assertEquals(LocalAsrArch.MOONSHINE, LocalAsrModelCatalog.getPresetById(rootDir, "moonshine-tiny").architecture)
            assertTrue(LocalAsrModelCatalog.probe(rootDir, "moonshine-tiny").isReady)
            assertTrue(LocalAsrModelCatalog.getAllPresets(rootDir).any { it.id == "moonshine-tiny" })
            assertTrue(LocalAsrModelCatalog.deleteModelFiles(rootDir, "moonshine-tiny"))
            assertFalse(LocalAsrModelCatalog.getAllPresets(rootDir).any { it.id == "moonshine-tiny" })
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `parakeet cli flags non-ascii staging and firered sil filtering work cleanly`() {
        val tmpDir = Files.createTempDirectory("中文目录_sherpa_stage").toFile()
        try {
            val pkDir = File(tmpDir, "模型/parakeet-tdt-v3").apply { mkdirs() }
            val enc = File(pkDir, "encoder.int8.onnx").apply { writeBytes(ByteArray(16) { 1 }) }
            val dec = File(pkDir, "decoder.int8.onnx").apply { writeBytes(ByteArray(16) { 2 }) }
            val join = File(pkDir, "joiner.int8.onnx").apply { writeBytes(ByteArray(16) { 3 }) }
            val tok = File(pkDir, "tokens.txt").apply { writeText("<blk> 0\n") }
            val bpe = File(pkDir, "bpe.vocab").apply { writeText("a 0\n") }
            val wav = File(tmpDir, "音频.wav").apply { writeBytes(ByteArray(64) { 4 }) }
            val exe = File(tmpDir, "引擎/sherpa-onnx-offline.exe").apply { parentFile.mkdirs(); writeBytes(ByteArray(16) { 5 }) }
            val files = mapOf(
                "encoder_file" to enc,
                "decoder_file" to dec,
                "joiner_file" to join,
                "tokens_file" to tok,
                "bpe_vocab" to bpe,
            )

            assertTrue(BuiltInSubtitleEngine.needsAsciiPathStaging(pkDir, wav, files))
            val stageDir = File(tmpDir, "work/s")
            val staged = BuiltInSubtitleEngine.stageFilesForAsciiCli(
                stageDir = stageDir,
                modelEntry = pkDir,
                wavFile = wav,
                architecture = LocalAsrArch.NEMO_TRANSDUCER,
                archFiles = files,
            )
            val cmd = BuiltInSubtitleEngine.buildLocalCliCommand(
                runtimeExe = exe,
                modelEntry = staged.modelEntry,
                wavFile = staged.wavFile,
                outPrefix = File(tmpDir, "out"),
                language = "auto",
                architecture = LocalAsrArch.NEMO_TRANSDUCER,
                archFiles = staged.archFiles,
                relativeToDir = stageDir,
            )
            assertTrue(cmd.contains("--model-type=nemo_transducer"))
            assertTrue(cmd.contains("--modeling-unit=bpe"))
            assertTrue(cmd.any { it == "--encoder=m_encoder_file.onnx" })
            assertTrue(cmd.any { it == "--decoder=m_decoder_file.onnx" })
            assertTrue(cmd.any { it == "--joiner=m_joiner_file.onnx" })
            assertTrue(cmd.any { it == "--tokens=m_tokens_file.txt" })
            assertTrue(cmd.any { it == "--bpe-vocab=m_bpe_vocab.vocab" })
            assertEquals("audio.wav", cmd.last())
            // Every CLI argument after executable path must be strictly ASCII!
            assertTrue(
                "All arguments after exe must be pure ASCII, got $cmd",
                cmd.drop(1).all { arg -> arg.all { it.code <= 0x7F } },
            )

            // FireRedASR2 <sil> silence output and "null" must not produce fake subtitle cues, and inline <sil> normalizes spaces
            val silOut = """{"lang": "", "text": "<sil>", "tokens":["<sil>"]}"""
            assertTrue(BuiltInSubtitleEngine.parseLocalAsrOutput(null, silOut).isEmpty())
            assertTrue(BuiltInSubtitleEngine.parseLocalAsrOutput(null, """{"text": "null"}""").isEmpty())
            val speechOut = """{"lang": "", "text": "<sil> 你好 <sil> 世界 <sil>"}"""
            val cues = BuiltInSubtitleEngine.parseLocalAsrOutput(null, speechOut)
            assertEquals(1, cues.size)
            assertEquals("你好 世界", cues[0].source)

            // Whisper-cli.exe and Qwen3-ASR tokenizer dir also stage cleanly to pure ASCII relative args
            val ggmlModel = File(tmpDir, "模型/ggml-small.bin").apply { parentFile.mkdirs(); writeBytes(ByteArray(32) { 6 }) }
            val whisperStage = File(tmpDir, "work/s_whisper")
            val stagedWhisper = BuiltInSubtitleEngine.stageFilesForAsciiCli(
                stageDir = whisperStage,
                modelEntry = ggmlModel,
                wavFile = wav,
                architecture = LocalAsrArch.WHISPER,
                archFiles = mapOf("whisper_ggml" to ggmlModel),
            )
            val whisperCmd = BuiltInSubtitleEngine.buildLocalCliCommand(
                runtimeExe = File(tmpDir, "引擎/whisper-cli.exe"),
                modelEntry = stagedWhisper.modelEntry,
                wavFile = stagedWhisper.wavFile,
                outPrefix = File(whisperStage, "transcript"),
                language = "auto",
                architecture = LocalAsrArch.WHISPER,
                archFiles = stagedWhisper.archFiles,
                relativeToDir = whisperStage,
            )
            assertTrue(whisperCmd.drop(1).all { arg -> arg.all { it.code <= 0x7F } })
            assertTrue(whisperCmd.contains("transcript"))

            val qwenDir = File(tmpDir, "模型/qwen3-asr").apply { mkdirs() }
            val qConv = File(qwenDir, "conv_frontend.onnx").apply { writeBytes(ByteArray(8) { 1 }) }
            val qEnc = File(qwenDir, "encoder.int8.onnx").apply { writeBytes(ByteArray(8) { 2 }) }
            val qDec = File(qwenDir, "decoder.int8.onnx").apply { writeBytes(ByteArray(8) { 3 }) }
            val qTokDir = File(qwenDir, "tokenizer").apply { mkdirs() }
            File(qTokDir, "vocab.json").writeText("{}")
            val qStage = File(tmpDir, "work/s_qwen")
            val stagedQwen = BuiltInSubtitleEngine.stageFilesForAsciiCli(
                stageDir = qStage,
                modelEntry = qwenDir,
                wavFile = wav,
                architecture = LocalAsrArch.QWEN3_ASR,
                archFiles = mapOf("conv_frontend" to qConv, "encoder" to qEnc, "decoder" to qDec, "tokenizer" to qTokDir),
            )
            assertTrue(File(qStage, "m_tokenizer/vocab.json").isFile)
            val qCmd = BuiltInSubtitleEngine.buildLocalCliCommand(
                runtimeExe = exe,
                modelEntry = stagedQwen.modelEntry,
                wavFile = stagedQwen.wavFile,
                outPrefix = File(qStage, "transcript"),
                language = "zh",
                architecture = LocalAsrArch.QWEN3_ASR,
                archFiles = stagedQwen.archFiles,
                relativeToDir = qStage,
            )
            assertTrue(qCmd.drop(1).all { arg -> arg.all { it.code <= 0x7F } })
            assertTrue(qCmd.contains("--qwen3-asr-tokenizer=m_tokenizer"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `subtitle key store shares paired siliconflow and dashscope keys strips bearer prefix and bumps revision`() {
        val tmpDir = Files.createTempDirectory("subtitle-shared-key-test").toFile()
        try {
            val keyFile = File(tmpDir, "subtitle-keys.json")
            val store = SubtitleKeyStore(keyFile)
            SubtitleKeys.init(store)
            val rev0 = SubtitleKeys.revision.value

            // Setting SiliconFlow translation key with accidental Bearer prefix -> sanitized & shared with siliconflow_asr
            assertTrue(SubtitleKeys.setTranslationKeyFor("SILICONFLOW", "  Bearer sk-sf-shared  ", syncLegacy = true))
            assertTrue(SubtitleKeys.revision.value > rev0)
            assertEquals("sk-sf-shared", SubtitleKeys.getTranslationKeyFor("SILICONFLOW"))
            assertEquals("sk-sf-shared", SubtitleKeys.getAsrKeyFor(AsrEngine.SILICONFLOW_ASR.id))
            assertTrue(SubtitleKeys.isUsingSharedAsrKey(AsrEngine.SILICONFLOW_ASR.id))
            // Unrelated ASR engine stays isolated
            assertEquals("", SubtitleKeys.getAsrKeyFor(AsrEngine.WHISPER_API.id))

            // Setting DashScope ASR key -> shared with ALIDASHSCOPE translation
            assertTrue(SubtitleKeys.setAsrKeyFor(AsrEngine.FUNASR_CLOUD.id, "Bearer sk-ali-999", syncLegacy = true))
            assertEquals("sk-ali-999", SubtitleKeys.getTranslationKeyFor("ALIDASHSCOPE"))
            assertTrue(SubtitleKeys.isUsingSharedTranslationKey("ALIDASHSCOPE"))

            // Explicit override on ASR side takes precedence without wiping translation key
            assertTrue(SubtitleKeys.setAsrKeyFor(AsrEngine.SILICONFLOW_ASR.id, "sk-sf-asr-own", syncLegacy = true))
            assertEquals("sk-sf-asr-own", SubtitleKeys.getAsrKeyFor(AsrEngine.SILICONFLOW_ASR.id))
            assertFalse(SubtitleKeys.isUsingSharedAsrKey(AsrEngine.SILICONFLOW_ASR.id))
            assertEquals("sk-sf-shared", SubtitleKeys.getTranslationKeyFor("SILICONFLOW"))

            // HTTP 401 diagnostic includes actionable guidance
            val msg401 = CloudAsrClient.formatHttpError(
                statusCode = 401,
                httpMessage = "Unauthorized",
                rawBody = """{"message":"Token is invalid."}""",
                model = "Qwen/Qwen3-ASR-1.7B",
                audioBytes = 92_000,
                durationMillis = 2_900L,
            )
            assertTrue(msg401.contains("HTTP 401"))
            assertTrue(msg401.contains("Token is invalid."))
            assertTrue(msg401.contains("设置 → 语音字幕"))
        } finally {
            SubtitleKeys.resetForTest()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `runtime supports bundled read-only discovery zip import validation and companion dll copy`() = runBlocking {
        val tmpDir = Files.createTempDirectory("subtitle-runtime-hybrid-test").toFile()
        try {
            val rootDir = File(tmpDir, "LiveRecSubtitle")
            val bundledDir = File(tmpDir, "bundled-sherpa").apply { mkdirs() }
            val bundledExe = File(bundledDir, "sherpa-onnx-offline.exe").apply { writeBytes(ByteArray(64) { 1 }) }

            // Create valid SenseVoice weights
            val svDir = File(rootDir, "models/asr/sensevoice-small").apply { mkdirs() }
            File(svDir, "model.int8.onnx").writeBytes(ByteArray(32) { 2 })
            File(svDir, "tokens.txt").writeText("a\n")

            // 1. Bundled runtime discovered read-only: READY, runtimeIsBundled=true, runtimeBytes=0, preserved on uninstall
            val bundledState = BuiltInSubtitleRuntime.inspect(
                config = MonitorConfig(subtitleModuleEnabled = true, subtitleEngineMode = "local"),
                rootDir = rootDir,
                ffmpegAvailable = { true },
                bundledRuntimeDirs = listOf(bundledDir),
            )
            assertEquals(BuiltInSubtitleStatus.READY, bundledState.status)
            assertTrue(bundledState.runtimeIsBundled)
            assertEquals(0L, bundledState.storage.runtimeBytes)
            assertEquals(bundledExe.canonicalFile, bundledState.selectedRuntime?.canonicalFile)

            val uninstallReport = BuiltInSubtitleRuntime.uninstallAndRelease(rootDir) {}
            assertTrue(uninstallReport.success)
            assertTrue("Bundled read-only runtime must never be deleted", bundledExe.isFile)

            // 2. Runtime zip import validates executable inside nested folder
            val validRtZip = File(tmpDir, "00_Windows_sherpa-onnx.zip")
            ZipOutputStream(validRtZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("sherpa-onnx-win/bin/sherpa-onnx-offline.exe"))
                zos.write(ByteArray(128) { 5 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("sherpa-onnx-win/bin/onnxruntime.dll"))
                zos.write(ByteArray(64) { 6 })
                zos.closeEntry()
            }
            val importedExe = BuiltInSubtitleRuntime.importRuntime(validRtZip, rootDir)
            assertEquals("sherpa-onnx-offline.exe", importedExe.name)
            assertTrue(File(importedExe.parentFile, "onnxruntime.dll").isFile)

            // 3. Invalid zip without supported runtime exe fails cleanly without polluting runtime/
            val badRtZip = File(tmpDir, "not-a-runtime.zip")
            ZipOutputStream(badRtZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("readme.txt"))
                zos.write("empty".toByteArray())
                zos.closeEntry()
            }
            val badErr = runCatching { BuiltInSubtitleRuntime.importRuntime(badRtZip, rootDir) }.exceptionOrNull()
            assertTrue("Expected IllegalArgumentException, got $badErr", badErr is IllegalArgumentException)

            // 4. Single .exe import automatically brings companion DLLs (including MSVC/sentencepiece) and re-import is idempotent
            val standaloneSrc = File(tmpDir, "standalone-bin").apply { mkdirs() }
            val singleExe = File(standaloneSrc, "sherpa-onnx-offline.exe").apply { writeBytes(ByteArray(96) { 7 }) }
            File(standaloneSrc, "onnxruntime.dll").writeBytes(ByteArray(48) { 8 })
            File(standaloneSrc, "ssentencepiece_core.dll").writeBytes(ByteArray(32) { 9 })
            val rootDir2 = File(tmpDir, "LiveRecSubtitle2")
            val copiedExe = BuiltInSubtitleRuntime.importRuntime(singleExe, rootDir2)
            assertTrue(copiedExe.isFile)
            assertTrue("Companion onnxruntime.dll should be copied alongside exe", File(copiedExe.parentFile, "onnxruntime.dll").isFile)
            assertTrue("Companion ssentencepiece_core.dll should be copied alongside exe", File(copiedExe.parentFile, "ssentencepiece_core.dll").isFile)
            // Idempotent re-import of already-managed exe & directory
            assertEquals(copiedExe.canonicalFile, BuiltInSubtitleRuntime.importRuntime(copiedExe, rootDir2).canonicalFile)
            assertEquals(copiedExe.canonicalFile, BuiltInSubtitleRuntime.importRuntime(copiedExe.parentFile, rootDir2).canonicalFile)

            // 5. Deeply nested archive (>3 levels) unwraps so inspectStorage() still discovers it within maxDepth(4)
            val deepZip = File(tmpDir, "deep-sherpa.zip")
            ZipOutputStream(deepZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("a/b/c/d/sherpa-onnx-offline.exe"))
                zos.write(ByteArray(64) { 4 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("a/b/c/d/onnxruntime.dll"))
                zos.write(ByteArray(32) { 5 })
                zos.closeEntry()
            }
            val rootDir3 = File(tmpDir, "LiveRecSubtitle3")
            val deepImported = BuiltInSubtitleRuntime.importRuntime(deepZip, rootDir3)
            assertTrue(deepImported.isFile)
            assertTrue(
                "inspectStorage must discover imported exe from deeply nested zip",
                BuiltInSubtitleRuntime.inspectStorage(rootDir3, bundledRuntimeDirs = emptyList()).runtimes.any {
                    it.canonicalFile == deepImported.canonicalFile
                },
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
