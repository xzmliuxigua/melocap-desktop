package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.MonitorConfig
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 语音识别 (ASR) 与翻译接口的 API Key 存储（支持按引擎独立持久化）。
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
        val trimmed = raw.trim()
        if (asrKey == trimmed) return false
        asrKey = trimmed
        writeToDisk()
        return true
    }

    fun setTranslationKey(raw: String): Boolean {
        val trimmed = raw.trim()
        if (translationKey == trimmed) return false
        translationKey = trimmed
        writeToDisk()
        return true
    }

    fun getTranslationKeyFor(providerId: String, legacyActiveProvider: String = ""): String {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        perProviderKeys[canonical]?.let { return it }
        if (perProviderKeys.isEmpty() &&
            legacyActiveProvider.isNotBlank() &&
            canonical == ModelPresets.canonicalTranslationId(legacyActiveProvider) &&
            !EngineCatalog.isKeylessTranslation(canonical)
        ) {
            return translationKey
        }
        return ""
    }

    fun setTranslationKeyFor(providerId: String, raw: String, syncLegacy: Boolean = true): Boolean {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        val trimmed = raw.trim()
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

    fun getAsrKeyFor(engineId: String, legacyActiveEngineId: String = ""): String {
        val canonical = engineId.trim().lowercase()
        if (canonical.isEmpty()) return ""
        perAsrKeys[canonical]?.let { return it }
        if (perAsrKeys.isEmpty() &&
            legacyActiveEngineId.isNotBlank() &&
            canonical == legacyActiveEngineId.trim().lowercase() &&
            canonical != AsrEngine.SENSEVOICE_LOCAL.id
        ) {
            return asrKey
        }
        return ""
    }

    fun setAsrKeyFor(engineId: String, raw: String, syncLegacy: Boolean = true): Boolean {
        val canonical = engineId.trim().lowercase()
        if (canonical.isEmpty()) return false
        val trimmed = raw.trim()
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
        val oldAsrKey = config.subtitleAsrApiKey.trim()
        if (oldAsrKey.isNotEmpty() && getAsrKeyFor(config.subtitleModel.asrEngine.id, config.subtitleModel.asrEngine.id).isBlank()) {
            val targetAsr = if (config.subtitleEngineMode == "cloud" && config.subtitleModel.asrEngine == AsrEngine.SENSEVOICE_LOCAL) {
                AsrEngine.WHISPER_API.id
            } else {
                config.subtitleModel.asrEngine.id
            }
            setAsrKeyFor(targetAsr, oldAsrKey, syncLegacy = true)
        }
        val oldTrKey = config.subtitleTranslateApiKey.trim()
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
            asrKey = json.optString("asrKey", "").trim()
            translationKey = json.optString("translationKey", "").trim()

            perProviderKeys.clear()
            json.optJSONObject("translationKeys")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    perProviderKeys[ModelPresets.canonicalTranslationId(rawKey)] = obj.optString(rawKey, "").trim()
                }
            }

            perAsrKeys.clear()
            json.optJSONObject("asrKeys")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    perAsrKeys[rawKey.trim().lowercase()] = obj.optString(rawKey, "").trim()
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
    }
}

/** 进程内字幕 Key 门面，默认保存至 `~/.liverec/subtitle-keys.json`。 */
object SubtitleKeys {

    private const val FILE_NAME = "subtitle-keys.json"
    private val initLock = Any()

    @Volatile
    private var store: SubtitleKeyStore? = null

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
        }
    }

    internal fun init(store: SubtitleKeyStore) {
        synchronized(initLock) {
            this.store = store
        }
    }

    fun getAsrKey(): String = store?.getAsrKey().orEmpty()

    fun getTranslationKey(): String = store?.getTranslationKey().orEmpty()

    fun setAsrKey(key: String): Boolean = store?.setAsrKey(key) == true

    fun setTranslationKey(key: String): Boolean = store?.setTranslationKey(key) == true

    fun getTranslationKeyFor(providerId: String, legacyActiveProvider: String = ""): String =
        store?.getTranslationKeyFor(providerId, legacyActiveProvider).orEmpty()

    fun setTranslationKeyFor(providerId: String, key: String, syncLegacy: Boolean = true): Boolean =
        store?.setTranslationKeyFor(providerId, key, syncLegacy) == true

    fun getAsrKeyFor(engineId: String, legacyActiveEngineId: String = ""): String =
        store?.getAsrKeyFor(engineId, legacyActiveEngineId).orEmpty()

    fun setAsrKeyFor(engineId: String, key: String, syncLegacy: Boolean = true): Boolean =
        store?.setAsrKeyFor(engineId, key, syncLegacy) == true

    fun migrateFromLegacyConfig(config: MonitorConfig) {
        store?.migrateFromLegacyConfig(config)
    }

    internal fun resetForTest() {
        synchronized(initLock) {
            store = null
        }
    }
}
