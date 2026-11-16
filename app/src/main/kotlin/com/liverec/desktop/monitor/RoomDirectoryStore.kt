package com.liverec.desktop.monitor

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import org.json.JSONObject
import java.io.File

/**
 * [RoomDirectory] 的落盘。一个 JSON 文件，键是 `平台key:房间号`。
 */
class RoomDirectoryStore(private val file: File = defaultFile()) {

    fun load(): Map<String, RoomDirectory.Entry> {
        if (!file.exists()) return emptyMap()
        return try {
            val entries = JSONObject(file.readText()).optJSONObject(KEY_ENTRIES)
                ?: return emptyMap()
            val out = mutableMapOf<String, RoomDirectory.Entry>()
            entries.keys().forEach { key ->
                val obj = entries.optJSONObject(key) ?: return@forEach
                val fetchedAt = obj.optLong(KEY_FETCHED_AT, 0L)
                if (fetchedAt <= 0L) return@forEach
                val entry = RoomDirectory.Entry(
                    title = obj.optString(KEY_TITLE).takeIf { it.isNotBlank() },
                    anchorName = obj.optString(KEY_ANCHOR).takeIf { it.isNotBlank() },
                    avatarUrl = obj.optString(KEY_AVATAR).takeIf { it.isNotBlank() },
                    fetchedAtMillis = fetchedAt,
                    fromNetwork = obj.optBoolean(KEY_FROM_NETWORK, true),
                )
                out[key] = entry
            }
            AppLog.i(TAG, "载入 ${out.size} 个房间的资料")
            out
        } catch (e: Exception) {
            AppLog.w(TAG, "房间资料读不出来，按空处理：${e.message}", e)
            emptyMap()
        }
    }

    fun save(entries: Map<String, RoomDirectory.Entry>) {
        try {
            val body = JSONObject()
            entries.forEach { (key, entry) ->
                body.put(
                    key,
                    JSONObject().apply {
                        put(KEY_TITLE, entry.title)
                        put(KEY_ANCHOR, entry.anchorName)
                        put(KEY_AVATAR, entry.avatarUrl)
                        put(KEY_FETCHED_AT, entry.fetchedAtMillis)
                        put(KEY_FROM_NETWORK, entry.fromNetwork)
                    },
                )
            }
            val text = JSONObject().apply {
                put("version", SCHEMA_VERSION)
                put(KEY_ENTRIES, body)
            }.toString(2)

            AtomicFiles.writeTextAtomic(file, text)
        } catch (e: Exception) {
            AppLog.w(TAG, "房间资料写盘失败：${e.message}", e)
        }
    }

    companion object {
        const val FILE_NAME = "room_directory.json"

        private const val TAG = "RoomDirectoryStore"
        private const val SCHEMA_VERSION = 1
        private const val KEY_ENTRIES = "entries"
        private const val KEY_TITLE = "title"
        private const val KEY_ANCHOR = "anchorName"
        private const val KEY_AVATAR = "avatar"
        private const val KEY_FETCHED_AT = "fetchedAtMillis"
        private const val KEY_FROM_NETWORK = "fromNetwork"

        fun defaultFile(): File {
            val userHome = System.getProperty("user.home") ?: "."
            val dir = File(userHome, ".liverec").apply { mkdirs() }
            return File(dir, FILE_NAME)
        }
    }
}
