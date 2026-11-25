package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 专业术语表条目。 */
data class GlossaryTerm(
    val id: String = UUID.randomUUID().toString(),
    val source: String,
    val target: String,
    val enabled: Boolean = true,
    val note: String = "",
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
)

/**
 * 专业术语表持久化仓库（与 `monitor.json` 分离存在 `subtitle-glossary.json`）。
 * 支持 TSV / `->` / `=>` / `=` / `,` 批量导入导出，原子写盘。
 */
class GlossaryStore(val file: File) {

    private val lock = Any()
    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<GlossaryTerm>> = _entries.asStateFlow()

    fun add(source: String, target: String, note: String = ""): Boolean {
        val s = source.trim()
        val t = target.trim()
        if (s.isEmpty() || t.isEmpty()) return false
        synchronized(lock) {
            val current = _entries.value
            val existing = current.find { it.source.equals(s, ignoreCase = true) }
            val updated = if (existing != null) {
                current.map {
                    if (it.id == existing.id) {
                        it.copy(target = t, note = note.trim(), updatedAtEpochMs = System.currentTimeMillis())
                    } else {
                        it
                    }
                }
            } else {
                current + GlossaryTerm(
                    id = UUID.randomUUID().toString(),
                    source = s,
                    target = t,
                    note = note.trim(),
                )
            }
            _entries.value = updated
            persist(updated)
            return true
        }
    }

    fun update(term: GlossaryTerm) {
        val s = term.source.trim()
        val t = term.target.trim()
        if (s.isEmpty() || t.isEmpty()) return
        synchronized(lock) {
            val updated = _entries.value.map {
                if (it.id == term.id) {
                    term.copy(
                        source = s,
                        target = t,
                        note = term.note.trim(),
                        updatedAtEpochMs = System.currentTimeMillis(),
                    )
                } else {
                    it
                }
            }
            _entries.value = updated
            persist(updated)
        }
    }

    fun delete(id: String) {
        synchronized(lock) {
            val updated = _entries.value.filterNot { it.id == id }
            _entries.value = updated
            persist(updated)
        }
    }

    fun toggle(id: String, enabled: Boolean) {
        synchronized(lock) {
            val updated = _entries.value.map {
                if (it.id == id) it.copy(enabled = enabled, updatedAtEpochMs = System.currentTimeMillis()) else it
            }
            _entries.value = updated
            persist(updated)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            _entries.value = emptyList()
            persist(emptyList())
        }
    }

    fun importText(content: String, replaceAll: Boolean = false): Int {
        synchronized(lock) {
            val parsed = parseImportLines(content)
            if (parsed.isEmpty()) return 0
            val map = if (replaceAll) {
                linkedMapOf()
            } else {
                _entries.value.associateBy { it.source.lowercase() }.toMutableMap()
            }
            var imported = 0
            for ((src, dst, note) in parsed) {
                val key = src.lowercase()
                val existing = map[key]
                map[key] = if (existing != null) {
                    existing.copy(
                        target = dst,
                        note = note.ifBlank { existing.note },
                        updatedAtEpochMs = System.currentTimeMillis(),
                    )
                } else {
                    GlossaryTerm(
                        id = UUID.randomUUID().toString(),
                        source = src,
                        target = dst,
                        note = note,
                    )
                }
                imported++
            }
            val result = map.values.toList()
            _entries.value = result
            persist(result)
            return imported
        }
    }

    fun migrateLegacyPromptIfEmpty(legacyPrompt: String): Int {
        if (legacyPrompt.isBlank()) return 0
        synchronized(lock) {
            if (_entries.value.isNotEmpty()) return 0
            return importText(legacyPrompt)
        }
    }

    fun exportTsv(): String = _entries.value.joinToString("\n") {
        if (it.note.isNotBlank()) "${it.source}\t${it.target}\t${it.note}"
        else "${it.source}\t${it.target}"
    }

    fun getEnabledTermsPrompt(): String = buildPrompt(_entries.value)

    fun storageBytes(): Long = if (file.isFile) file.length() else 0L

    private fun load(): List<GlossaryTerm> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val raw = file.readText(Charsets.UTF_8).trim()
            if (raw.isEmpty()) return emptyList()
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val src = obj.optString("source", "").trim()
                    val dst = obj.optString("target", "").trim()
                    if (src.isEmpty() || dst.isEmpty()) continue
                    add(
                        GlossaryTerm(
                            id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                            source = src,
                            target = dst,
                            enabled = obj.optBoolean("enabled", true),
                            note = obj.optString("note", ""),
                            updatedAtEpochMs = obj.optLong("updatedAtEpochMs", System.currentTimeMillis()),
                        ),
                    )
                }
            }
        }.getOrElse { e ->
            AppLog.w(TAG, "读取 subtitle-glossary.json 失败：${e.message}")
            emptyList()
        }
    }

    private fun persist(list: List<GlossaryTerm>) {
        try {
            val arr = JSONArray()
            for (t in list) {
                arr.put(
                    JSONObject().apply {
                        put("id", t.id)
                        put("source", t.source)
                        put("target", t.target)
                        put("enabled", t.enabled)
                        put("note", t.note)
                        put("updatedAtEpochMs", t.updatedAtEpochMs)
                    },
                )
            }
            AtomicFiles.writeTextAtomic(file, arr.toString(2), Charsets.UTF_8)
        } catch (e: Exception) {
            AppLog.e(TAG, "写入 subtitle-glossary.json 失败", e)
        }
    }

    companion object {
        private const val TAG = "GlossaryStore"

        fun parseImportLines(content: String): List<Triple<String, String, String>> {
            val out = ArrayList<Triple<String, String, String>>()
            for (line in content.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) continue
                val parts = when {
                    trimmed.contains('\t') -> trimmed.split('\t')
                    trimmed.contains("->") -> trimmed.split("->")
                    trimmed.contains("=>") -> trimmed.split("=>")
                    trimmed.contains('=') -> trimmed.split('=')
                    trimmed.contains(',') -> trimmed.split(',')
                    else -> continue
                }
                if (parts.size >= 2) {
                    val src = parts[0].trim()
                    val dst = parts[1].trim()
                    val note = if (parts.size >= 3) parts[2].trim() else ""
                    if (src.isNotEmpty() && dst.isNotEmpty()) {
                        out += Triple(src, dst, note)
                    }
                }
            }
            return out
        }

        fun buildPrompt(terms: List<GlossaryTerm>): String {
            val active = terms.filter { it.enabled && it.source.isNotBlank() && it.target.isNotBlank() }
            if (active.isEmpty()) return ""
            return buildString {
                for (term in active) {
                    append("- \"").append(term.source).append("\" => \"").append(term.target).append('"')
                    if (term.note.isNotBlank()) append("（备注：${term.note}）")
                    append('\n')
                }
            }.trimEnd()
        }
    }
}

/** 进程内术语库门面，默认保存至 `~/.liverec/subtitle-glossary.json`。 */
object SubtitleGlossary {

    private const val FILE_NAME = "subtitle-glossary.json"
    private val initLock = Any()

    @Volatile
    private var store: GlossaryStore? = null

    private val emptyEntries = MutableStateFlow<List<GlossaryTerm>>(emptyList())

    fun init(glossaryFile: File? = null) {
        if (store != null) return
        synchronized(initLock) {
            if (store != null) return
            val target = glossaryFile ?: run {
                val userHome = System.getProperty("user.home") ?: "."
                val dir = File(userHome, ".liverec").apply { mkdirs() }
                File(dir, FILE_NAME)
            }
            store = GlossaryStore(target)
        }
    }

    internal fun init(store: GlossaryStore) {
        synchronized(initLock) {
            this.store = store
        }
    }

    fun entriesFlow(): StateFlow<List<GlossaryTerm>> = store?.entries ?: emptyEntries

    fun add(source: String, target: String, note: String = ""): Boolean =
        store?.add(source, target, note) == true

    fun update(term: GlossaryTerm) {
        store?.update(term)
    }

    fun delete(id: String) {
        store?.delete(id)
    }

    fun toggle(id: String, enabled: Boolean) {
        store?.toggle(id, enabled)
    }

    fun clearAll() {
        store?.clearAll()
    }

    fun importText(content: String, replaceAll: Boolean = false): Int =
        store?.importText(content, replaceAll) ?: 0

    fun migrateLegacyPromptIfEmpty(legacyPrompt: String): Int =
        store?.migrateLegacyPromptIfEmpty(legacyPrompt) ?: 0

    fun exportTsv(): String = store?.exportTsv().orEmpty()

    fun getEnabledTermsPrompt(): String = store?.getEnabledTermsPrompt().orEmpty()

    fun storageBytes(): Long = store?.storageBytes() ?: 0L

    internal fun resetForTest() {
        synchronized(initLock) {
            store = null
        }
    }
}
