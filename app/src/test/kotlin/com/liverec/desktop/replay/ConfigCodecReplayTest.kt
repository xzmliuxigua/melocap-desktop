package com.liverec.desktop.replay

import com.liverec.desktop.data.CleanupPolicy
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.REPLAY_DURATION_INHERIT
import com.liverec.desktop.data.ReplayBufferStorageMode
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.data.effectiveReplayDurationSeconds
import com.liverec.desktop.data.formatReplayDurationLabel
import com.liverec.desktop.data.formatReplaySurgeCooldownLabel
import com.liverec.desktop.data.sanitizePerRoomReplayDurationSeconds
import com.liverec.desktop.data.sanitizeReplayDurationSeconds
import com.liverec.desktop.data.sanitizeReplaySurgeCooldownSeconds
import com.liverec.desktop.platform.PlatformId
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigCodecReplayTest {

    private fun streamer(
        autoRecord: Boolean = true,
        replayDurationSeconds: Int = REPLAY_DURATION_INHERIT,
    ) = Streamer(
        id = "s1",
        platform = PlatformId.BILIBILI,
        roomInput = "123",
        roomId = "123",
        addedAtMillis = 1L,
        autoRecord = autoRecord,
        replayDurationSeconds = replayDurationSeconds,
    )

    private fun roomJson(): JSONObject = JSONObject()
        .put("platform", "bilibili")
        .put("roomId", "123")

    private fun importedConfig(raw: JSONObject) = ConfigTransfer.parse(
        JSONObject()
            .put("kind", ConfigTransfer.KIND)
            .put("version", ConfigTransfer.FORMAT_VERSION)
            .put("config", raw)
            .put("streamers", JSONArray())
            .toString(),
    )!!

    @Test
    fun `global replay fields survive a JSON text roundtrip`() {
        val original = MonitorConfig(
            replayDurationSeconds = 150,
            replayMaxBufferBytes = 8L * CleanupPolicy.GB,
            replayHotkeyEnabled = false,
            replayHotkey = "Ctrl+Shift+F9",
        )
        val json = JSONObject(ConfigCodec.encodeConfig(original).toString())
        assertEquals(150, json.getInt("replayDurationSeconds"))
        assertEquals(8L * CleanupPolicy.GB, json.getLong("replayMaxBufferBytes"))
        assertFalse(json.getBoolean("replayHotkeyEnabled"))
        assertEquals("Ctrl+Shift+F9", json.getString("replayHotkey"))
        assertEquals(original, ConfigCodec.decodeConfig(json))
    }

    @Test
    fun `old global JSON supplies safe replay defaults`() {
        val decoded = ConfigCodec.decodeConfig(JSONObject())
        assertEquals(300, decoded.replayDurationSeconds)
        assertEquals(0L, decoded.replayMaxBufferBytes)
        assertTrue(decoded.replayHotkeyEnabled)
        assertEquals("Alt+F10", decoded.replayHotkey)
        assertEquals(MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS, decoded.replayDurationSeconds)
        assertEquals(MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES, decoded.replayMaxBufferBytes)
        assertEquals(MonitorConfig.DEFAULT_REPLAY_HOTKEY, decoded.replayHotkey)
    }

    @Test
    fun `replay duration and buffer choices match the shared API`() {
        assertEquals(30, MonitorConfig.MIN_REPLAY_DURATION_SECONDS)
        assertEquals(1200, MonitorConfig.MAX_REPLAY_DURATION_SECONDS)
        assertEquals(listOf(30, 60, 120, 180, 300, 600, 900, 1200), MonitorConfig.REPLAY_DURATION_CHOICES)
        assertEquals(
            listOf(1L * CleanupPolicy.GB, 2L * CleanupPolicy.GB, 4L * CleanupPolicy.GB, 8L * CleanupPolicy.GB, 0L),
            MonitorConfig.REPLAY_BUFFER_SIZE_CHOICES,
        )
    }

    @Test
    fun `replay duration helpers clamp boundaries but preserve room inheritance`() {
        val cases = listOf(
            Int.MIN_VALUE to 30,
            -2 to 30,
            REPLAY_DURATION_INHERIT to 30,
            0 to 30,
            29 to 30,
            30 to 30,
            150 to 150,
            1200 to 1200,
            1201 to 1200,
            Int.MAX_VALUE to 1200,
        )
        cases.forEach { (raw, expected) ->
            assertEquals("global $raw", expected, sanitizeReplayDurationSeconds(raw))
            val roomExpected = if (raw == REPLAY_DURATION_INHERIT) REPLAY_DURATION_INHERIT else expected
            assertEquals("room $raw", roomExpected, sanitizePerRoomReplayDurationSeconds(raw))
        }
        assertEquals(600, effectiveReplayDurationSeconds(REPLAY_DURATION_INHERIT, 600))
        assertEquals(150, effectiveReplayDurationSeconds(150, 600))
        assertEquals(30, effectiveReplayDurationSeconds(REPLAY_DURATION_INHERIT, Int.MIN_VALUE))
        assertEquals(1200, effectiveReplayDurationSeconds(REPLAY_DURATION_INHERIT, Int.MAX_VALUE))
        assertEquals(30, effectiveReplayDurationSeconds(0, 600))
        assertEquals(1200, effectiveReplayDurationSeconds(Int.MAX_VALUE, 600))
    }

    @Test
    fun `global replay sanitization clamps sizes and normalizes hotkeys`() {
        val low = MonitorConfig(
            replayDurationSeconds = Int.MIN_VALUE,
            replayMaxBufferBytes = Long.MIN_VALUE,
            replayHotkey = " \t ",
        ).sanitized()
        assertEquals(30, low.replayDurationSeconds)
        assertEquals(0L, low.replayMaxBufferBytes)
        assertEquals(MonitorConfig.DEFAULT_REPLAY_HOTKEY, low.replayHotkey)

        val high = ConfigCodec.decodeConfig(
            JSONObject()
                .put("replayDurationSeconds", Int.MAX_VALUE)
                .put("replayMaxBufferBytes", Long.MAX_VALUE)
                .put("replayHotkey", "  Ctrl+F8  "),
        )
        assertEquals(1200, high.replayDurationSeconds)
        assertEquals(Long.MAX_VALUE, high.replayMaxBufferBytes)
        assertEquals("Ctrl+F8", high.replayHotkey)

        val decodedLow = ConfigCodec.decodeConfig(
            JSONObject()
                .put("replayDurationSeconds", 0)
                .put("replayMaxBufferBytes", -1L)
                .put("replayHotkey", ""),
        )
        assertEquals(30, decodedLow.replayDurationSeconds)
        assertEquals(0L, decodedLow.replayMaxBufferBytes)
        assertEquals(MonitorConfig.DEFAULT_REPLAY_HOTKEY, decodedLow.replayHotkey)
        assertEquals(low, ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(low)))
        assertEquals(high, ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(high)))
    }

    @Test
    fun `zero buffer size remains unlimited through the codec`() {
        val original = MonitorConfig(replayMaxBufferBytes = 0L)
        assertEquals(original, ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(original)))
    }

    @Test
    fun `replay labels support seconds minutes and a custom inheritance label`() {
        assertEquals("跟随全局默认", formatReplayDurationLabel(REPLAY_DURATION_INHERIT))
        assertEquals("使用默认时长", formatReplayDurationLabel(REPLAY_DURATION_INHERIT, "使用默认时长"))
        assertEquals("30 秒", formatReplayDurationLabel(30))
        assertEquals("1 分钟", formatReplayDurationLabel(60))
        assertEquals("2 分 30 秒", formatReplayDurationLabel(150))
        assertEquals("5 分钟", formatReplayDurationLabel(300))
        assertEquals("20 分钟", formatReplayDurationLabel(1200))
    }

    @Test
    fun `live mode ids accept whitespace and case but reject unknown ids`() {
        LiveTriggerMode.entries.forEach { mode ->
            assertEquals(mode, LiveTriggerMode.fromId(mode.id))
            assertEquals(mode, LiveTriggerMode.fromId("  ${mode.id.uppercase()}  "))
        }
        assertNull(LiveTriggerMode.fromId(null))
        assertNull(LiveTriggerMode.fromId(""))
        assertNull(LiveTriggerMode.fromId("future_mode"))
    }

    @Test
    fun `all live modes and both room duration policies survive the codec`() {
        LiveTriggerMode.entries.forEach { mode ->
            listOf(REPLAY_DURATION_INHERIT, 30, 150, 1200).forEach { duration ->
                val original = streamer(replayDurationSeconds = duration).withLiveMode(mode)
                val json = JSONObject(ConfigCodec.encodeStreamer(original).toString())
                assertEquals(mode.id, json.getString("liveMode"))
                assertEquals(mode == LiveTriggerMode.FULL_RECORD, json.getBoolean("autoRecord"))
                assertEquals(duration, json.getInt("replayDurationSeconds"))
                assertEquals(original, ConfigCodec.decodeStreamer(json))
            }
        }
    }

    @Test
    fun `legacy room JSON derives live mode from autoRecord`() {
        listOf(true, false).forEach { autoRecord ->
            val restored = ConfigCodec.decodeStreamer(roomJson().put("autoRecord", autoRecord))!!
            assertEquals(autoRecord, restored.autoRecord)
            assertEquals(
                if (autoRecord) LiveTriggerMode.FULL_RECORD else LiveTriggerMode.WATCH_ONLY,
                restored.liveMode,
            )
            assertEquals(REPLAY_DURATION_INHERIT, restored.replayDurationSeconds)
            assertFalse(restored.isInstantReplay)
        }
        val missingBoth = ConfigCodec.decodeStreamer(roomJson())!!
        assertTrue(missingBoth.autoRecord)
        assertEquals(LiveTriggerMode.FULL_RECORD, missingBoth.liveMode)
    }

    @Test
    fun `valid live mode takes precedence over a contradictory legacy flag`() {
        LiveTriggerMode.entries.forEach { mode ->
            listOf(true, false).forEach { autoRecord ->
                val restored = ConfigCodec.decodeStreamer(
                    roomJson().put("liveMode", "  ${mode.id.uppercase()}  ").put("autoRecord", autoRecord),
                )!!
                assertEquals(mode, restored.liveMode)
                assertEquals(mode == LiveTriggerMode.FULL_RECORD, restored.autoRecord)
                assertEquals(mode == LiveTriggerMode.INSTANT_REPLAY, restored.isInstantReplay)
            }
            val missingLegacyFlag = ConfigCodec.decodeStreamer(roomJson().put("liveMode", mode.id))!!
            assertEquals(mode, missingLegacyFlag.liveMode)
            assertEquals(mode == LiveTriggerMode.FULL_RECORD, missingLegacyFlag.autoRecord)
        }
    }

    @Test
    fun `unknown or empty live mode falls back to the legacy flag`() {
        listOf("future_mode", "", "  ", JSONObject.NULL).forEach { mode ->
            listOf(true, false).forEach { autoRecord ->
                val restored = ConfigCodec.decodeStreamer(
                    roomJson().put("liveMode", mode).put("autoRecord", autoRecord),
                )!!
                assertEquals(autoRecord, restored.autoRecord)
                assertEquals(
                    if (autoRecord) LiveTriggerMode.FULL_RECORD else LiveTriggerMode.WATCH_ONLY,
                    restored.liveMode,
                )
            }
        }
    }

    @Test
    fun `instant replay encoding is safe for clients that only understand autoRecord`() {
        // 即使调用方尚未清洗旧开关，编码也绝不能让旧端误开完整录制。
        val unsanitized = streamer().copy(liveMode = LiveTriggerMode.INSTANT_REPLAY)
        assertTrue(unsanitized.autoRecord)
        val encoded = ConfigCodec.encodeStreamer(unsanitized)
        assertEquals("instant_replay", encoded.getString("liveMode"))
        assertFalse(encoded.getBoolean("autoRecord"))
        assertEquals(unsanitized.sanitized(), ConfigCodec.decodeStreamer(encoded))

        val legacyJson = JSONObject(encoded.toString()).apply { remove("liveMode") }
        val legacy = ConfigCodec.decodeStreamer(legacyJson)!!
        assertFalse(legacy.autoRecord)
        assertEquals(LiveTriggerMode.WATCH_ONLY, legacy.liveMode)
    }

    @Test
    fun `encoding uses liveMode rather than a stale legacy flag for every mode`() {
        LiveTriggerMode.entries.forEach { mode ->
            val inconsistent = streamer(autoRecord = mode != LiveTriggerMode.FULL_RECORD).copy(liveMode = mode)
            val encoded = ConfigCodec.encodeStreamer(inconsistent)
            assertEquals(mode.id, encoded.getString("liveMode"))
            assertEquals(mode == LiveTriggerMode.FULL_RECORD, encoded.getBoolean("autoRecord"))
        }
    }

    @Test
    fun `streamer sanitization preserves replay and reconciles legacy copy calls`() {
        val full = streamer()
        assertEquals(LiveTriggerMode.FULL_RECORD, full.liveMode)
        val watch = full.copy(autoRecord = false).sanitized()
        assertFalse(watch.autoRecord)
        assertEquals(LiveTriggerMode.WATCH_ONLY, watch.liveMode)
        val resumed = watch.copy(autoRecord = true).sanitized()
        assertTrue(resumed.autoRecord)
        assertEquals(LiveTriggerMode.FULL_RECORD, resumed.liveMode)
        assertEquals(LiveTriggerMode.WATCH_ONLY, streamer(autoRecord = false).liveMode)

        val replay = full.copy(liveMode = LiveTriggerMode.INSTANT_REPLAY).sanitized()
        assertTrue(replay.isInstantReplay)
        assertFalse(replay.autoRecord)
        assertEquals(replay, replay.copy(autoRecord = true).sanitized())
        assertEquals(watch, replay.withLiveMode(LiveTriggerMode.WATCH_ONLY).sanitized())
        assertEquals(full, replay.withLiveMode(LiveTriggerMode.FULL_RECORD).sanitized())
        assertEquals(replay, full.withLiveMode(LiveTriggerMode.INSTANT_REPLAY).sanitized())
    }

    @Test
    fun `room duration sanitization is applied by both the model and decoder`() {
        listOf(
            REPLAY_DURATION_INHERIT to REPLAY_DURATION_INHERIT,
            Int.MIN_VALUE to 30,
            0 to 30,
            150 to 150,
            Int.MAX_VALUE to 1200,
        ).forEach { (raw, expected) ->
            val original = streamer(replayDurationSeconds = raw).withLiveMode(LiveTriggerMode.INSTANT_REPLAY)
            val clean = original.sanitized()
            assertEquals(expected, clean.replayDurationSeconds)
            assertEquals(clean, ConfigCodec.decodeStreamer(ConfigCodec.encodeStreamer(original)))
        }
    }

    @Test
    fun `cross platform export retains replay policy but strips local hotkeys`() {
        val config = MonitorConfig(
            replayDurationSeconds = 900,
            replayMaxBufferBytes = 4L * CleanupPolicy.GB,
            replayHotkeyEnabled = false,
            replayHotkey = "Ctrl+F8",
        )
        val rooms = listOf(
            streamer(replayDurationSeconds = 150).withLiveMode(LiveTriggerMode.INSTANT_REPLAY),
            streamer().copy(id = "s2", roomInput = "456", roomId = "456").withLiveMode(LiveTriggerMode.INSTANT_REPLAY),
        )
        val exported = ConfigTransfer.export(config, rooms, 1L)
        val root = JSONObject(exported)
        assertEquals("liverec-config", root.getString("kind"))
        assertEquals(1, root.getInt("version"))
        val raw = root.getJSONObject("config")
        assertFalse(raw.has("replayHotkeyEnabled"))
        assertFalse(raw.has("replayHotkey"))
        assertEquals(900, raw.getInt("replayDurationSeconds"))
        assertEquals(4L * CleanupPolicy.GB, raw.getLong("replayMaxBufferBytes"))
        val encodedRooms = root.getJSONArray("streamers")
        for (i in 0 until encodedRooms.length()) {
            assertEquals("instant_replay", encodedRooms.getJSONObject(i).getString("liveMode"))
            assertFalse(encodedRooms.getJSONObject(i).getBoolean("autoRecord"))
        }
        val parsed = ConfigTransfer.parse(exported)!!
        assertEquals(rooms, parsed.streamers)
        val local = MonitorConfig(replayHotkeyEnabled = true, replayHotkey = "Shift+F7")
        val applied = ConfigTransfer.applyImportedConfig(local, parsed)
        assertEquals(900, applied.replayDurationSeconds)
        assertEquals(4L * CleanupPolicy.GB, applied.replayMaxBufferBytes)
        assertTrue(applied.replayHotkeyEnabled)
        assertEquals("Shift+F7", applied.replayHotkey)
    }

    @Test
    fun `import cannot replace local hotkeys even if the file explicitly includes them`() {
        listOf(true, false).forEach { enabled ->
            val local = MonitorConfig(
                replayDurationSeconds = 600,
                replayMaxBufferBytes = 8L * CleanupPolicy.GB,
                replayHotkeyEnabled = enabled,
                replayHotkey = "Ctrl+Shift+F7",
            )
            val imported = importedConfig(
                JSONObject().put("replayHotkeyEnabled", !enabled).put("replayHotkey", "Alt+F1"),
            )
            assertEquals(local, ConfigTransfer.applyImportedConfig(local, imported))
        }
    }

    @Test
    fun `partial import only applies replay fields present in the raw JSON`() {
        val local = MonitorConfig(
            replayDurationSeconds = 600,
            replayMaxBufferBytes = 8L * CleanupPolicy.GB,
            replayHotkeyEnabled = false,
            replayHotkey = "Ctrl+Shift+F7",
        )
        assertEquals(local, ConfigTransfer.applyImportedConfig(local, importedConfig(JSONObject())))
        assertEquals(
            local.copy(replayDurationSeconds = 150),
            ConfigTransfer.applyImportedConfig(local, importedConfig(JSONObject().put("replayDurationSeconds", 150))),
        )
        assertEquals(
            local.copy(replayMaxBufferBytes = 0L),
            ConfigTransfer.applyImportedConfig(local, importedConfig(JSONObject().put("replayMaxBufferBytes", 0L))),
        )
        assertEquals(
            local.copy(replayDurationSeconds = 900, replayMaxBufferBytes = 4L * CleanupPolicy.GB),
            ConfigTransfer.applyImportedConfig(
                local,
                importedConfig(JSONObject().put("replayDurationSeconds", 900).put("replayMaxBufferBytes", 4L * CleanupPolicy.GB)),
            ),
        )
        val legacyWithoutConfig = ConfigTransfer.parse("""{"streamers":[]}""")!!
        assertEquals(local, ConfigTransfer.applyImportedConfig(local, legacyWithoutConfig))
    }

    @Test
    fun `imported replay policy is sanitized without resetting absent local values`() {
        val local = MonitorConfig(replayDurationSeconds = 600, replayMaxBufferBytes = 4L * CleanupPolicy.GB)
        val low = ConfigTransfer.applyImportedConfig(
            local,
            importedConfig(JSONObject().put("replayDurationSeconds", Int.MIN_VALUE)),
        )
        assertEquals(local.copy(replayDurationSeconds = 30), low)
        val high = ConfigTransfer.applyImportedConfig(
            local,
            importedConfig(JSONObject().put("replayDurationSeconds", Int.MAX_VALUE).put("replayMaxBufferBytes", -1L)),
        )
        assertEquals(local.copy(replayDurationSeconds = 1200, replayMaxBufferBytes = 0L), high)
    }

    @Test
    fun `danmaku surge replay fields default to enabled and roundtrip through ConfigCodec`() {
        val defaults = MonitorConfig()
        assertTrue(defaults.replayAutoSaveOnDanmakuSurge)
        assertEquals(ReplaySurgeSensitivity.BALANCED, defaults.replaySurgeSensitivity)
        assertEquals(MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS, defaults.replaySurgeCooldownSeconds)
        assertEquals(60, defaults.replaySurgeCooldownSeconds)

        val custom = MonitorConfig(
            replayAutoSaveOnDanmakuSurge = false,
            replaySurgeSensitivity = ReplaySurgeSensitivity.LOW,
            replaySurgeWindowSeconds = 6,
            replaySurgeMinBurstCount = 15,
            replaySurgeMinMultiplier = 3.5,
            replaySurgeBaselineFloor = 0.45,
            replaySurgeCooldownSeconds = 180,
        )
        val encoded = JSONObject(ConfigCodec.encodeConfig(custom).toString())
        assertFalse(encoded.getBoolean("replayAutoSaveOnDanmakuSurge"))
        assertEquals(6, encoded.getInt("replaySurgeWindowSeconds"))
        assertEquals(15, encoded.getInt("replaySurgeMinBurstCount"))
        assertEquals(180, encoded.getInt("replaySurgeCooldownSeconds"))
        assertEquals(custom, ConfigCodec.decodeConfig(encoded))

        val legacy = ConfigCodec.decodeConfig(JSONObject())
        assertTrue(legacy.replayAutoSaveOnDanmakuSurge)
        assertEquals(ReplaySurgeSensitivity.BALANCED, legacy.replaySurgeSensitivity)
        assertEquals(60, legacy.replaySurgeCooldownSeconds)
    }

    @Test
    fun `danmaku surge sensitivity and cooldown sanitization handle boundary and legacy inputs`() {
        ReplaySurgeSensitivity.entries.forEach { entry ->
            assertEquals(entry, ReplaySurgeSensitivity.fromId(entry.id))
            assertEquals(entry, ReplaySurgeSensitivity.fromId(" ${entry.id.uppercase()} "))
        }
        assertEquals(ReplaySurgeSensitivity.BALANCED, ReplaySurgeSensitivity.fromId(null))
        assertEquals(ReplaySurgeSensitivity.BALANCED, ReplaySurgeSensitivity.fromId("unknown"))

        assertEquals(10, sanitizeReplaySurgeCooldownSeconds(Int.MIN_VALUE))
        assertEquals(10, sanitizeReplaySurgeCooldownSeconds(0))
        assertEquals(10, sanitizeReplaySurgeCooldownSeconds(9))
        assertEquals(10, sanitizeReplaySurgeCooldownSeconds(10))
        assertEquals(29, sanitizeReplaySurgeCooldownSeconds(29))
        assertEquals(120, sanitizeReplaySurgeCooldownSeconds(120))
        assertEquals(600, sanitizeReplaySurgeCooldownSeconds(601))
        assertEquals(600, sanitizeReplaySurgeCooldownSeconds(Int.MAX_VALUE))

        assertEquals(listOf(30, 60, 120, 180, 300, 600), MonitorConfig.REPLAY_SURGE_COOLDOWN_CHOICES)
        assertEquals("10 秒", formatReplaySurgeCooldownLabel(10))
        assertEquals("30 秒", formatReplaySurgeCooldownLabel(30))
        assertEquals("1 分钟", formatReplaySurgeCooldownLabel(60))
        assertEquals("1 分 30 秒", formatReplaySurgeCooldownLabel(90))
        assertEquals("2 分钟", formatReplaySurgeCooldownLabel(120))
        assertEquals("10 分钟", formatReplaySurgeCooldownLabel(600))

        val sanitized = ConfigCodec.decodeConfig(
            JSONObject()
                .put("replayAutoSaveOnDanmakuSurge", false)
                .put("replaySurgeSensitivity", "future_level")
                .put("replaySurgeCooldownSeconds", Int.MAX_VALUE),
        )
        assertFalse(sanitized.replayAutoSaveOnDanmakuSurge)
        assertEquals(ReplaySurgeSensitivity.BALANCED, sanitized.replaySurgeSensitivity)
        assertEquals(600, sanitized.replaySurgeCooldownSeconds)
    }

    @Test
    fun `ConfigTransfer preserves danmaku surge preferences and merges them incrementally`() {
        val source = MonitorConfig(
            replayAutoSaveOnDanmakuSurge = false,
            replaySurgeSensitivity = ReplaySurgeSensitivity.HIGH,
            replaySurgeWindowSeconds = 4,
            replaySurgeMinBurstCount = 6,
            replaySurgeMinMultiplier = 2.0,
            replaySurgeBaselineFloor = 0.25,
            replaySurgeCooldownSeconds = 300,
        )
        val exported = ConfigTransfer.export(source, emptyList(), 1L)
        val parsed = ConfigTransfer.parse(exported)!!
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(), parsed)
        assertFalse(applied.replayAutoSaveOnDanmakuSurge)
        assertEquals(4, applied.replaySurgeWindowSeconds)
        assertEquals(6, applied.replaySurgeMinBurstCount)
        assertEquals(2.0, applied.replaySurgeMinMultiplier, 1e-9)
        assertEquals(300, applied.replaySurgeCooldownSeconds)

        // 导入旧版仅有 replaySurgeSensitivity 的配置包时自动迁移为对应的 4 项阈值
        val legacyApplied = ConfigTransfer.applyImportedConfig(
            MonitorConfig(),
            importedConfig(JSONObject().put("replaySurgeSensitivity", "high").put("replaySurgeCustomEnabled", false)),
        )
        assertEquals(ReplaySurgeSensitivity.HIGH.defaultParams, legacyApplied.effectiveReplaySurgeParams())

        // 旧配置不带激增字段时，不得覆盖本地已选设置
        val localCustom = MonitorConfig(
            replayAutoSaveOnDanmakuSurge = false,
            replaySurgeSensitivity = ReplaySurgeSensitivity.LOW,
            replaySurgeCooldownSeconds = 180,
        )
        val partialApplied = ConfigTransfer.applyImportedConfig(
            localCustom,
            importedConfig(JSONObject().put("replayDurationSeconds", 120)),
        )
        assertEquals(localCustom.copy(replayDurationSeconds = 120), partialApplied)
    }

    @Test
    fun `replayBufferStorageMode roundtrips through codec and stays machine-local across ConfigTransfer`() {
        val ramConfig = MonitorConfig(
            replayDurationSeconds = 180,
            replayBufferStorageMode = ReplayBufferStorageMode.RAM,
        )
        val encoded = JSONObject(ConfigCodec.encodeConfig(ramConfig).toString())
        assertEquals("ram", encoded.getString("replayBufferStorageMode"))
        assertEquals(ramConfig, ConfigCodec.decodeConfig(encoded))
        assertEquals(ReplayBufferStorageMode.DISK, ConfigCodec.decodeConfig(JSONObject()).replayBufferStorageMode)

        val exported = ConfigTransfer.export(ramConfig, emptyList(), 1L)
        val raw = JSONObject(exported).getJSONObject("config")
        assertFalse(raw.has("replayBufferStorageMode"))

        val parsed = ConfigTransfer.parse(exported)!!
        val appliedOnDiskHost = ConfigTransfer.applyImportedConfig(
            MonitorConfig(replayBufferStorageMode = ReplayBufferStorageMode.DISK),
            parsed,
        )
        assertEquals(180, appliedOnDiskHost.replayDurationSeconds)
        assertEquals(ReplayBufferStorageMode.DISK, appliedOnDiskHost.replayBufferStorageMode)

        val explicitOverrideAttempt = ConfigTransfer.applyImportedConfig(
            MonitorConfig(replayBufferStorageMode = ReplayBufferStorageMode.RAM),
            importedConfig(JSONObject().put("replayBufferStorageMode", "disk")),
        )
        assertEquals(ReplayBufferStorageMode.RAM, explicitOverrideAttempt.replayBufferStorageMode)
    }
}
