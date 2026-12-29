package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.MonitorConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 语音识别 (ASR) 与翻译接口的 API Key 存储（支持按引擎独立持久化，以及同服务商 ASR 与翻译自动共享回退）。
 *
 * 独立保存在用户目录 `~/.liverec/subtitle-keys.json`，与 `monitor.json` 彻底隔离，防止导出配置时泄露密钥。
 */
class SubtitleKeyStore(val file: File) {

    @Volatile
    private var asrKey: String = ""

    @Volatile
    private var translationKey: String = ""

    private val perProviderKeys = ConcurrentHashMap<String, String>()
    private val perAsrKeys = ConcurrentHashMap<String, String>()

    init {
        load()
    }

    fun getAsrKey(): String = asrKey

    fun getTranslationKey(): String = translationKey

    fun setAsrKey(raw: String): Boolean {
        val trimmed = sanitizeApiKey(raw)
        if (asrKey == trimmed) return false
        asrKey = trimmed
        writeToDisk()
        return true
    }

    fun setTranslationKey(raw: String): Boolean {
        val trimmed = sanitizeApiKey(raw)
        if (translationKey == trimmed) return false
        translationKey = trimmed
        writeToDisk()
        return true
    }

    fun getOwnTranslationKeyFor(providerId: String): String {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        return perProviderKeys[canonical].orEmpty()
    }

    fun getTranslationKeyFor(providerId: String, legacyActiveProvider: String = ""): String {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        perProviderKeys[canonical]?.takeIf { it.isNotBlank() }?.let { return it }
        TRANSLATION_TO_ASR_PAIR[canonical]?.let { pairedAsr ->
            perAsrKeys[pairedAsr]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        if (perProviderKeys.isEmpty() &&
            legacyActiveProvider.isNotBlank() &&
            canonical == ModelPresets.canonicalTranslationId(legacyActiveProvider) &&
            !EngineCatalog.isKeylessTranslation(canonical)
        ) {
            return translationKey
        }
        return ""
    }

    fun isUsingSharedTranslationKey(providerId: String): Boolean {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        if (!perProviderKeys[canonical].isNullOrBlank()) return false
        val pairedAsr = TRANSLATION_TO_ASR_PAIR[canonical] ?: return false
        return !perAsrKeys[pairedAsr].isNullOrBlank()
    }

    fun setTranslationKeyFor(providerId: String, raw: String, syncLegacy: Boolean = true): Boolean {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        val trimmed = sanitizeApiKey(raw)
        val prev = perProviderKeys[canonical]
        val legacyChanged = syncLegacy && translationKey != trimmed
        if (prev == trimmed && !legacyChanged) return false
        perProviderKeys[canonical] = trimmed
        if (syncLegacy) {
            translationKey = trimmed
        }
        writeToDisk()
        return true
    }

    fun getOwnAsrKeyFor(engineId: String): String {
        val canonical = engineId.trim().lowercase()
        if (canonical.isEmpty()) return ""
        return perAsrKeys[canonical].orEmpty()
    }

    fun getAsrKeyFor(engineId: String, legacyActiveEngineId: String = ""): String {
        val canonical = engineId.trim().lowercase()
        if (canonical.isEmpty()) return ""
        perAsrKeys[canonical]?.takeIf { it.isNotBlank() }?.let { return it }
        ASR_TO_TRANSLATION_PAIR[canonical]?.let { pairedProvider ->
            perProviderKeys[pairedProvider]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        if (perAsrKeys.isEmpty() &&
            legacyActiveEngineId.isNotBlank() &&
            canonical == legacyActiveEngineId.trim().lowercase() &&
            canonical != AsrEngine.SENSEVOICE_LOCAL.id
        ) {
            return asrKey
        }
        return ""
    }

    fun isUsingSharedAsrKey(engineId: String): Boolean {
        val canonical = engineId.trim().lowercase()
        if (canonical.isEmpty() || !perAsrKeys[canonical].isNullOrBlank()) return false
        val pairedProvider = ASR_TO_TRANSLATION_PAIR[canonical] ?: return false
        return !perProviderKeys[pairedProvider].isNullOrBlank()
    }

    fun setAsrKeyFor(engineId: String, raw: String, syncLegacy: Boolean = true): Boolean {
        val canonical = engineId.trim().lowercase()
        if (canonical.isEmpty()) return false
        val trimmed = sanitizeApiKey(raw)
        val prev = perAsrKeys[canonical]
        val legacyChanged = syncLegacy && asrKey != trimmed
        if (prev == trimmed && !legacyChanged) return false
        perAsrKeys[canonical] = trimmed
        if (syncLegacy) {
            asrKey = trimmed
        }
        writeToDisk()
        return true
    }

    fun migrateFromLegacyConfig(config: MonitorConfig) {
        val oldAsrKey = sanitizeApiKey(config.subtitleAsrApiKey)
        if (oldAsrKey.isNotEmpty() && getAsrKeyFor(config.subtitleModel.asrEngine.id, config.subtitleModel.asrEngine.id).isBlank()) {
            val targetAsr = if (config.subtitleEngineMode == "cloud" && config.subtitleModel.asrEngine == AsrEngine.SENSEVOICE_LOCAL) {
                AsrEngine.WHISPER_API.id
            } else {
                config.subtitleModel.asrEngine.id
            }
            setAsrKeyFor(targetAsr, oldAsrKey, syncLegacy = true)
        }
        val oldTrKey = sanitizeApiKey(config.subtitleTranslateApiKey)
        if (oldTrKey.isNotEmpty()) {
            val prov = ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider)
            if (getTranslationKeyFor(prov, prov).isBlank() && !EngineCatalog.isKeylessTranslation(prov)) {
                setTranslationKeyFor(prov, oldTrKey, syncLegacy = true)
            }
        }
    }

    private fun load() {
        if (!file.exists() || !file.isFile) {
            asrKey = ""
            translationKey = ""
            perProviderKeys.clear()
            perAsrKeys.clear()
            return
        }
        try {
            val text = file.readText(Charsets.UTF_8).trim()
            if (text.isEmpty()) return
            val json = JSONObject(text)
            asrKey = sanitizeApiKey(json.optString("asrKey", ""))
            translationKey = sanitizeApiKey(json.optString("translationKey", ""))

            perProviderKeys.clear()
            json.optJSONObject("translationKeys")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    perProviderKeys[ModelPresets.canonicalTranslationId(rawKey)] = sanitizeApiKey(obj.optString(rawKey, ""))
                }
            }

            perAsrKeys.clear()
            json.optJSONObject("asrKeys")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    perAsrKeys[rawKey.trim().lowercase()] = sanitizeApiKey(obj.optString(rawKey, ""))
                }
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "读取 subtitle-keys.json 失败", e)
        }
    }

    private fun writeToDisk() {
        try {
            val json = JSONObject().apply {
                put("asrKey", asrKey)
                put("translationKey", translationKey)
                if (perProviderKeys.isNotEmpty()) {
                    put(
                        "translationKeys",
                        JSONObject().apply {
                            perProviderKeys.forEach { (k, v) -> put(k, v) }
                        },
                    )
                }
                if (perAsrKeys.isNotEmpty()) {
                    put(
                        "asrKeys",
                        JSONObject().apply {
                            perAsrKeys.forEach { (k, v) -> put(k, v) }
                        },
                    )
                }
            }
            AtomicFiles.writeTextAtomic(file, json.toString(2), Charsets.UTF_8)
        } catch (e: Exception) {
            AppLog.e(TAG, "写入 subtitle-keys.json 失败", e)
        }
    }

    companion object {
        private const val TAG = "SubtitleKeyStore"

        private val TRANSLATION_TO_ASR_PAIR = mapOf(
            "SILICONFLOW" to AsrEngine.SILICONFLOW_ASR.id,
            "ALIDASHSCOPE" to AsrEngine.FUNASR_CLOUD.id,
        )

        private val ASR_TO_TRANSLATION_PAIR = mapOf(
            AsrEngine.SILICONFLOW_ASR.id to "SILICONFLOW",
            AsrEngine.FUNASR_CLOUD.id to "ALIDASHSCOPE",
        )

        /** 清理首尾空白及用户误粘贴的 `Bearer ` 前缀。 */
        fun sanitizeApiKey(raw: String): String {
            var cleaned = raw.trim()
            while (cleaned.startsWith("Bearer ", ignoreCase = true)) {
                cleaned = cleaned.substring(7).trim()
            }
            return cleaned
        }

        fun sharedPartnerProviderForAsr(engineId: String): String? =
            ASR_TO_TRANSLATION_PAIR[engineId.trim().lowercase()]

        fun sharedPartnerAsrForTranslation(providerId: String): String? =
            TRANSLATION_TO_ASR_PAIR[ModelPresets.canonicalTranslationId(providerId)]
    }
}

/** 进程内字幕 Key 门面，默认保存至 `~/.liverec/subtitle-keys.json`。 */
object SubtitleKeys {

    private const val FILE_NAME = "subtitle-keys.json"
    private val initLock = Any()
    private val _revision = MutableStateFlow(0L)

    /** 每次写入、初始化或重置 Key 时递增，供 Compose UI 自动重检就绪状态。 */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile
    private var store: SubtitleKeyStore? = null

    private fun bumpRevision() {
        _revision.update { it + 1L }
    }

    fun init(configFile: File? = null) {
        if (store != null) return
        synchronized(initLock) {
            if (store != null) return
            val target = configFile ?: run {
                val userHome = System.getProperty("user.home") ?: "."
                val dir = File(userHome, ".liverec").apply { mkdirs() }
                File(dir, FILE_NAME)
            }
            store = SubtitleKeyStore(target)
            bumpRevision()
        }
    }

    internal fun init(store: SubtitleKeyStore) {
        synchronized(initLock) {
            this.store = store
            bumpRevision()
        }
    }

    fun getAsrKey(): String = store?.getAsrKey().orEmpty()

    fun getTranslationKey(): String = store?.getTranslationKey().orEmpty()

    fun setAsrKey(key: String): Boolean {
        val changed = store?.setAsrKey(key) == true
        if (changed) bumpRevision()
        return changed
    }

    fun setTranslationKey(key: String): Boolean {
        val changed = store?.setTranslationKey(key) == true
        if (changed) bumpRevision()
        return changed
    }

    fun getOwnTranslationKeyFor(providerId: String): String =
        store?.getOwnTranslationKeyFor(providerId).orEmpty()

    fun getTranslationKeyFor(providerId: String, legacyActiveProvider: String = ""): String =
        store?.getTranslationKeyFor(providerId, legacyActiveProvider).orEmpty()

    fun isUsingSharedTranslationKey(providerId: String): Boolean =
        store?.isUsingSharedTranslationKey(providerId) == true

    fun setTranslationKeyFor(providerId: String, key: String, syncLegacy: Boolean = true): Boolean {
        val changed = store?.setTranslationKeyFor(providerId, key, syncLegacy) == true
        if (changed) bumpRevision()
        return changed
    }

    fun getOwnAsrKeyFor(engineId: String): String =
        store?.getOwnAsrKeyFor(engineId).orEmpty()

    fun getAsrKeyFor(engineId: String, legacyActiveEngineId: String = ""): String =
        store?.getAsrKeyFor(engineId, legacyActiveEngineId).orEmpty()

    fun isUsingSharedAsrKey(engineId: String): Boolean =
        store?.isUsingSharedAsrKey(engineId) == true

    fun setAsrKeyFor(engineId: String, key: String, syncLegacy: Boolean = true): Boolean {
        val changed = store?.setAsrKeyFor(engineId, key, syncLegacy) == true
        if (changed) bumpRevision()
        return changed
    }

    fun migrateFromLegacyConfig(config: MonitorConfig) {
        store?.migrateFromLegacyConfig(config)
        bumpRevision()
    }

    internal fun resetForTest() {
        synchronized(initLock) {
            store = null
            bumpRevision()
        }
    }
}
