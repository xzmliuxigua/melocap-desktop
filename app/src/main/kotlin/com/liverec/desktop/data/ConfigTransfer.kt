package com.liverec.desktop.data

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 配置的导出与导入。
 */
internal object ConfigTransfer {

    const val KIND = "liverec-config"
    const val FORMAT_VERSION = 1
    const val MIME = "application/json"

    fun suggestedFileName(nowMillis: Long): String =
        "liverec-config-${stamp(nowMillis)}.json"

    fun export(config: MonitorConfig, streamers: List<Streamer>, nowMillis: Long): String =
        JSONObject().apply {
            put("kind", KIND)
            put("version", FORMAT_VERSION)
            put("exportedAtMillis", nowMillis)
            put("config", ConfigCodec.encodeConfig(config))
            put("streamers", ConfigCodec.encodeStreamers(streamers))
        }.toString(2)

    fun parse(text: String): ImportedConfig? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val array = root.optJSONArray("streamers") ?: return null
        return ImportedConfig(
            config = root.optJSONObject("config")?.let(ConfigCodec::decodeConfig),
            streamers = ConfigCodec.decodeStreamers(array),
            rawCount = array.length(),
            exportedAtMillis = root.optLong("exportedAtMillis", 0L),
        )
    }

    fun merge(local: List<Streamer>, incoming: List<Streamer>): MergeOutcome {
        val existing = local.mapTo(HashSet()) { it.sessionKey }
        val added = ArrayList<Streamer>()
        incoming.forEach { streamer ->
            if (existing.add(streamer.sessionKey)) added += streamer
        }
        return MergeOutcome(
            streamers = local + added,
            added = added.size,
            duplicates = incoming.size - added.size,
        )
    }

    private fun stamp(millis: Long): String =
        SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(millis))
}

internal data class ImportedConfig(
    val config: MonitorConfig?,
    val streamers: List<Streamer>,
    val rawCount: Int,
    val exportedAtMillis: Long,
) {
    val unreadableCount: Int get() = rawCount - streamers.size
}

internal data class MergeOutcome(
    val streamers: List<Streamer>,
    val added: Int,
    val duplicates: Int,
) {
    val localCount: Int get() = streamers.size - added
}
