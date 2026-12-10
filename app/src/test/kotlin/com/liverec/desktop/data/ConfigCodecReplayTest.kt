package com.liverec.desktop.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigCodecReplayTest {

    private fun importedConfig(raw: JSONObject) = ConfigTransfer.parse(
        JSONObject()
            .put("kind", ConfigTransfer.KIND)
            .put("version", ConfigTransfer.FORMAT_VERSION)
            .put("config", raw)
            .put("streamers", JSONArray())
            .toString(),
    )!!

    @Test
    fun `preset single source of truth and MonitorConfig defaults match specification`() {
        assertEquals(ReplaySurgeParams(5, 6, 2.0), ReplaySurgeSensitivity.HIGH.defaultParams)
        assertEquals(ReplaySurgeParams(5, 8, 2.5), ReplaySurgeSensitivity.BALANCED.defaultParams)
        assertEquals(ReplaySurgeParams(5, 14, 3.2), ReplaySurgeSensitivity.LOW.defaultParams)

        val defaults = MonitorConfig()
        assertEquals(0L, defaults.replayMaxBufferBytes)
        assertEquals(MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW, defaults.replayManualForwardPreSeconds)
        assertTrue(defaults.replaySurgeCustomEnabled)
        assertEquals(5, defaults.replaySurgeWindowSeconds)
        assertEquals(8, defaults.replaySurgeMinBurstCount)
        assertEquals(2.5, defaults.replaySurgeMinMultiplier, 1e-9)
        assertEquals(30, defaults.replaySurgePreSeconds)
        assertEquals(20, defaults.replaySurgePostSeconds)
        assertTrue(defaults.replaySurgeSmartExtend)
        assertEquals(60, defaults.replaySurgeMaxPostSeconds)
        assertEquals(defaults, defaults.sanitized())
    }

    @Test
    fun `effectiveReplaySurgeParams always resolves sanitized numeric fields without 3-tier presets`() {
        val configured = MonitorConfig(
            replaySurgeSensitivity = ReplaySurgeSensitivity.HIGH,
            replaySurgeCustomEnabled = false,
            replaySurgeWindowSeconds = 12,
            replaySurgeMinBurstCount = 30,
        )
        assertEquals(ReplaySurgeParams(12, 30, 2.5), configured.effectiveReplaySurgeParams())

        val clamped = configured.copy(
            replaySurgeCustomEnabled = true,
            replaySurgeWindowSeconds = 99,
            replaySurgeMinBurstCount = 1,
            replaySurgeMinMultiplier = 2.36,
        )
        assertEquals(
            ReplaySurgeParams(
                windowSeconds = 15,
                minBurstCount = 3,
                minMultiplier = 2.4,
            ),
            clamped.effectiveReplaySurgeParams(),
        )
    }

    @Test
    fun `ConfigCodec roundtrips all new surge fine-tune and post-roll fields and migrates legacy presets`() {
        val custom = MonitorConfig(
            replaySurgeSensitivity = ReplaySurgeSensitivity.HIGH,
            replaySurgeCustomEnabled = true,
            replaySurgeWindowSeconds = 10,
            replaySurgeMinBurstCount = 18,
            replaySurgeMinMultiplier = 3.6,
            replaySurgePreSeconds = 60,
            replaySurgePostSeconds = 30,
            replaySurgeSmartExtend = false,
            replaySurgeMaxPostSeconds = 120,
        )
        val json = JSONObject(ConfigCodec.encodeConfig(custom).toString())
        assertTrue(json.getBoolean("replaySurgeCustomEnabled"))
        assertEquals(10, json.getInt("replaySurgeWindowSeconds"))
        assertEquals(18, json.getInt("replaySurgeMinBurstCount"))
        assertEquals(3.6, json.getDouble("replaySurgeMinMultiplier"), 1e-9)
        assertFalse(json.has("replaySurgeBaselineFloor"))
        assertEquals(60, json.getInt("replaySurgePreSeconds"))
        assertEquals(30, json.getInt("replaySurgePostSeconds"))
        assertFalse(json.getBoolean("replaySurgeSmartExtend"))
        assertEquals(120, json.getInt("replaySurgeMaxPostSeconds"))
        assertEquals(custom, ConfigCodec.decodeConfig(json))

        // 特殊边界值：preSeconds = 0（跟随回溯时长）、postSeconds = 0（不续录）
        val zeroEdges = custom.copy(
            replaySurgePreSeconds = 0,
            replaySurgePostSeconds = 0,
            replaySurgeMaxPostSeconds = 30,
        )
        assertEquals(zeroEdges, ConfigCodec.decodeConfig(JSONObject(ConfigCodec.encodeConfig(zeroEdges).toString())))

        // 旧版本配置文件缺省新字段时回落为安全默认值。
        val legacy = ConfigCodec.decodeConfig(JSONObject())
        assertTrue(legacy.replaySurgeCustomEnabled)
        assertEquals(5, legacy.replaySurgeWindowSeconds)
        assertEquals(8, legacy.replaySurgeMinBurstCount)
        assertEquals(2.5, legacy.replaySurgeMinMultiplier, 1e-9)
        assertEquals(30, legacy.replaySurgePreSeconds)
        assertEquals(20, legacy.replaySurgePostSeconds)
        assertTrue(legacy.replaySurgeSmartExtend)
        assertEquals(60, legacy.replaySurgeMaxPostSeconds)

        // 旧配置选择了「高灵敏」但 replaySurgeCustomEnabled=false -> 自动迁移为对应 3 项数值
        val migratedHigh = ConfigCodec.decodeConfig(
            JSONObject()
                .put("replaySurgeSensitivity", "high")
                .put("replaySurgeCustomEnabled", false)
                .put("replaySurgeWindowSeconds", 5)
                .put("replaySurgeMinBurstCount", 8),
        )
        assertTrue(migratedHigh.replaySurgeCustomEnabled)
        assertEquals(ReplaySurgeSensitivity.HIGH.defaultParams, migratedHigh.effectiveReplaySurgeParams())

        // 旧配置仅存了 replaySurgeSensitivity = "low" 且缺数值字段 -> 自动迁移为高门槛数值
        val migratedLow = ConfigCodec.decodeConfig(
            JSONObject().put("replaySurgeSensitivity", "low"),
        )
        assertEquals(ReplaySurgeSensitivity.LOW.defaultParams, migratedLow.effectiveReplaySurgeParams())
    }

    @Test
    fun `sanitization clamps ranges rounds decimals handles non-finite inputs and enforces maxPost ge post`() {
        assertEquals(3, sanitizeReplaySurgeWindowSeconds(Int.MIN_VALUE))
        assertEquals(15, sanitizeReplaySurgeWindowSeconds(Int.MAX_VALUE))
        assertEquals(3, sanitizeReplaySurgeMinBurstCount(0))
        assertEquals(50, sanitizeReplaySurgeMinBurstCount(100))

        assertEquals(1.2, sanitizeReplaySurgeMinMultiplier(0.1), 1e-9)
        assertEquals(6.0, sanitizeReplaySurgeMinMultiplier(9.9), 1e-9)
        assertEquals(2.3, sanitizeReplaySurgeMinMultiplier(2.34), 1e-9)
        assertEquals(2.4, sanitizeReplaySurgeMinMultiplier(2.36), 1e-9)
        assertEquals(2.5, sanitizeReplaySurgeMinMultiplier(Double.NaN), 1e-9)
        assertEquals(2.5, sanitizeReplaySurgeMinMultiplier(Double.POSITIVE_INFINITY), 1e-9)

        assertEquals(0, sanitizeReplaySurgePreSeconds(0))
        assertEquals(5, sanitizeReplaySurgePreSeconds(-10))
        assertEquals(5, sanitizeReplaySurgePreSeconds(4))
        assertEquals(5, sanitizeReplaySurgePreSeconds(5))
        assertEquals(1200, sanitizeReplaySurgePreSeconds(9999))

        assertEquals(0, sanitizeReplaySurgePostSeconds(-5))
        assertEquals(180, sanitizeReplaySurgePostSeconds(500))

        assertEquals(10, sanitizeReplaySurgeMaxPostSeconds(5, postSeconds = 0))
        assertEquals(10, sanitizeReplaySurgeMaxPostSeconds(10, postSeconds = 0))
        assertEquals(45, sanitizeReplaySurgeMaxPostSeconds(30, postSeconds = 45))
        assertEquals(600, sanitizeReplaySurgeMaxPostSeconds(999, postSeconds = 60))

        val broken = MonitorConfig(
            replaySurgeWindowSeconds = -1,
            replaySurgeMinBurstCount = 999,
            replaySurgeMinMultiplier = Double.NaN,
            replaySurgePreSeconds = -20,
            replaySurgePostSeconds = 60,
            replaySurgeMaxPostSeconds = 30,
        ).sanitized()
        assertEquals(3, broken.replaySurgeWindowSeconds)
        assertEquals(50, broken.replaySurgeMinBurstCount)
        assertEquals(2.5, broken.replaySurgeMinMultiplier, 1e-9)
        assertEquals(5, broken.replaySurgePreSeconds)
        assertEquals(60, broken.replaySurgePostSeconds)
        assertEquals(60, broken.replaySurgeMaxPostSeconds)
    }

    @Test
    fun `dropdown choices and Chinese labels match UI contract`() {
        assertEquals(listOf(15, 30, 60, 120, 0), MonitorConfig.REPLAY_SURGE_PRE_CHOICES)
        assertEquals(
            listOf("15 秒", "30 秒", "60 秒", "2 分钟", "跟随回溯时长"),
            MonitorConfig.REPLAY_SURGE_PRE_CHOICES.map(::formatReplaySurgePreLabel),
        )

        assertEquals(listOf(0, 10, 15, 20, 30, 45, 60), MonitorConfig.REPLAY_SURGE_POST_CHOICES)
        assertEquals(
            listOf("不续录", "10 秒", "15 秒", "20 秒", "30 秒", "45 秒", "60 秒"),
            MonitorConfig.REPLAY_SURGE_POST_CHOICES.map(::formatReplaySurgePostLabel),
        )

        assertEquals(listOf(30, 45, 60, 90, 120, 180), MonitorConfig.REPLAY_SURGE_MAX_POST_CHOICES)
        assertEquals(
            listOf("30 秒", "45 秒", "60 秒", "90 秒", "2 分钟", "3 分钟"),
            MonitorConfig.REPLAY_SURGE_MAX_POST_CHOICES.map(::formatReplaySurgeMaxPostLabel),
        )
    }

    @Test
    fun `ConfigTransfer exports imports and incrementally merges new surge fields safely`() {
        val source = MonitorConfig(
            replaySurgeSensitivity = ReplaySurgeSensitivity.LOW,
            replaySurgeCustomEnabled = true,
            replaySurgeWindowSeconds = 8,
            replaySurgeMinBurstCount = 16,
            replaySurgeMinMultiplier = 4.2,
            replaySurgePreSeconds = 0,
            replaySurgePostSeconds = 45,
            replaySurgeSmartExtend = false,
            replaySurgeMaxPostSeconds = 90,
        )
        val exported = ConfigTransfer.export(source, emptyList(), 1_700_000_000_000L)
        val parsed = ConfigTransfer.parse(exported)!!
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(), parsed)
        assertEquals(source.replaySurgeCustomEnabled, applied.replaySurgeCustomEnabled)
        assertEquals(source.replaySurgeWindowSeconds, applied.replaySurgeWindowSeconds)
        assertEquals(source.replaySurgeMinBurstCount, applied.replaySurgeMinBurstCount)
        assertEquals(source.replaySurgeMinMultiplier, applied.replaySurgeMinMultiplier, 1e-9)
        assertEquals(source.replaySurgePreSeconds, applied.replaySurgePreSeconds)
        assertEquals(source.replaySurgePostSeconds, applied.replaySurgePostSeconds)
        assertEquals(source.replaySurgeSmartExtend, applied.replaySurgeSmartExtend)
        assertEquals(source.replaySurgeMaxPostSeconds, applied.replaySurgeMaxPostSeconds)

        // 增量导入：只包含 replaySurgePostSeconds 时，不覆盖其余本地字段，但仍保证 maxPostSeconds >= postSeconds。
        val local = source.copy(replaySurgePostSeconds = 20, replaySurgeMaxPostSeconds = 30)
        val partial = ConfigTransfer.applyImportedConfig(
            local,
            importedConfig(JSONObject().put("replaySurgePostSeconds", 60)),
        )
        assertEquals(60, partial.replaySurgePostSeconds)
        assertEquals(60, partial.replaySurgeMaxPostSeconds)
        assertEquals(local.replaySurgeCustomEnabled, partial.replaySurgeCustomEnabled)
        assertEquals(local.replaySurgeWindowSeconds, partial.replaySurgeWindowSeconds)
        assertEquals(local.replaySurgeMinBurstCount, partial.replaySurgeMinBurstCount)
        assertEquals(local.replaySurgePreSeconds, partial.replaySurgePreSeconds)
        assertEquals(local.replaySurgeSmartExtend, partial.replaySurgeSmartExtend)
    }

    @Test
    fun `smart replay upgrade defaults ReplayHotkeyAction and ReplayCleanupPolicy match specification`() {
        ReplayHotkeyAction.entries.forEach { action ->
            assertEquals(action, ReplayHotkeyAction.fromId(action.id))
            assertEquals(action, ReplayHotkeyAction.fromId(" ${action.id.uppercase()} "))
        }
        assertEquals(ReplayHotkeyAction.INSTANT_BACKTRACK, ReplayHotkeyAction.DEFAULT)
        assertEquals(ReplayHotkeyAction.INSTANT_BACKTRACK, ReplayHotkeyAction.fromId(null))
        assertEquals(ReplayHotkeyAction.INSTANT_BACKTRACK, ReplayHotkeyAction.fromId("unknown"))

        val defaultCleanup = ReplayCleanupPolicy()
        assertFalse(defaultCleanup.enabled)
        assertFalse(defaultCleanup.effective)
        assertEquals(15L * CleanupPolicy.GB, defaultCleanup.maxTotalBytes)
        assertEquals(14, defaultCleanup.maxAgeDays)
        assertTrue(defaultCleanup.preferKeepHighValue)
        assertEquals(
            listOf(5L * CleanupPolicy.GB, 10L * CleanupPolicy.GB, 15L * CleanupPolicy.GB, 30L * CleanupPolicy.GB, 50L * CleanupPolicy.GB, 0L),
            ReplayCleanupPolicy.MAX_BYTES_CHOICES,
        )
        assertEquals(listOf(0, 3, 7, 14, 30, 90), ReplayCleanupPolicy.MAX_AGE_DAYS_CHOICES)

        assertTrue(defaultCleanup.copy(enabled = true, maxTotalBytes = 5L * CleanupPolicy.GB, maxAgeDays = 0).effective)
        assertTrue(defaultCleanup.copy(enabled = true, maxTotalBytes = 0L, maxAgeDays = 7).effective)
        assertFalse(defaultCleanup.copy(enabled = true, maxTotalBytes = 0L, maxAgeDays = 0).effective)

        val defaults = MonitorConfig()
        assertTrue(defaults.replaySurgeSmartScoring)
        assertTrue(defaults.replaySurgeBitrateLagCompensation)
        assertEquals(12, defaults.replaySurgeQuietTailSeconds)
        assertTrue(defaults.replaySurgeAutoBookmarks)
        assertTrue(defaults.replayManualIncrementalSave)
        assertEquals(ReplayHotkeyAction.INSTANT_BACKTRACK, defaults.replayHotkeyAction)
        assertEquals(ReplayCleanupPolicy(), defaults.replayCleanup)
        assertEquals(defaults, defaults.sanitized())
    }

    @Test
    fun `ConfigCodec roundtrips smart replay fields and keeps legacy JSON defaults`() {
        val custom = MonitorConfig(
            replaySurgeSmartScoring = false,
            replaySurgeBitrateLagCompensation = false,
            replaySurgeQuietTailSeconds = 20,
            replaySurgeAutoBookmarks = false,
            replayManualIncrementalSave = false,
            replayHotkeyAction = ReplayHotkeyAction.FORWARD_CAPTURE,
            replayCleanup = ReplayCleanupPolicy(
                enabled = true,
                maxTotalBytes = 30L * CleanupPolicy.GB,
                maxAgeDays = 30,
                preferKeepHighValue = false,
            ),
        )
        val encoded = JSONObject(ConfigCodec.encodeConfig(custom).toString())
        assertFalse(encoded.getBoolean("replaySurgeSmartScoring"))
        assertFalse(encoded.getBoolean("replaySurgeBitrateLagCompensation"))
        assertEquals(20, encoded.getInt("replaySurgeQuietTailSeconds"))
        assertFalse(encoded.getBoolean("replaySurgeAutoBookmarks"))
        assertFalse(encoded.getBoolean("replayManualIncrementalSave"))
        assertEquals("forward", encoded.getString("replayHotkeyAction"))

        val cleanupJson = encoded.getJSONObject("replayCleanup")
        assertTrue(cleanupJson.getBoolean("enabled"))
        assertEquals(30L * CleanupPolicy.GB, cleanupJson.getLong("maxTotalBytes"))
        assertEquals(30, cleanupJson.getInt("maxAgeDays"))
        assertFalse(cleanupJson.getBoolean("preferKeepHighValue"))
        assertEquals(custom, ConfigCodec.decodeConfig(encoded))

        val legacy = ConfigCodec.decodeConfig(JSONObject())
        assertTrue(legacy.replaySurgeSmartScoring)
        assertTrue(legacy.replaySurgeBitrateLagCompensation)
        assertEquals(12, legacy.replaySurgeQuietTailSeconds)
        assertTrue(legacy.replaySurgeAutoBookmarks)
        assertTrue(legacy.replayManualIncrementalSave)
        assertEquals(ReplayHotkeyAction.INSTANT_BACKTRACK, legacy.replayHotkeyAction)
        assertEquals(ReplayCleanupPolicy(), legacy.replayCleanup)
    }

    @Test
    fun `quiet tail and replay cleanup sanitization and Chinese labels match specification`() {
        assertEquals(3, sanitizeReplaySurgeQuietTailSeconds(Int.MIN_VALUE))
        assertEquals(3, sanitizeReplaySurgeQuietTailSeconds(0))
        assertEquals(3, sanitizeReplaySurgeQuietTailSeconds(3))
        assertEquals(12, sanitizeReplaySurgeQuietTailSeconds(12))
        assertEquals(60, sanitizeReplaySurgeQuietTailSeconds(999))

        assertEquals(listOf(6, 8, 12, 15, 20), MonitorConfig.REPLAY_SURGE_QUIET_TAIL_CHOICES)
        assertEquals(
            listOf("6 秒", "8 秒", "12 秒", "15 秒", "20 秒"),
            MonitorConfig.REPLAY_SURGE_QUIET_TAIL_CHOICES.map(::formatReplaySurgeQuietTailLabel),
        )
        assertEquals(
            listOf("5 GB", "10 GB", "15 GB", "30 GB", "50 GB", "不限制"),
            ReplayCleanupPolicy.MAX_BYTES_CHOICES.map(::formatReplayCleanupMaxBytesLabel),
        )
        assertEquals(
            listOf("不限制", "3 天", "7 天", "14 天", "30 天", "90 天"),
            ReplayCleanupPolicy.MAX_AGE_DAYS_CHOICES.map(::formatReplayCleanupMaxAgeLabel),
        )

        val broken = MonitorConfig(
            replaySurgeQuietTailSeconds = 100,
            replayCleanup = ReplayCleanupPolicy(
                enabled = true,
                maxTotalBytes = -1024L,
                maxAgeDays = -7,
                preferKeepHighValue = false,
            ),
        ).sanitized()
        assertEquals(60, broken.replaySurgeQuietTailSeconds)
        assertEquals(0L, broken.replayCleanup.maxTotalBytes)
        assertEquals(0, broken.replayCleanup.maxAgeDays)
        assertFalse(broken.replayCleanup.effective)
        assertFalse(broken.replayCleanup.preferKeepHighValue)

        val decodedInvalid = ConfigCodec.decodeConfig(
            JSONObject()
                .put("replaySurgeQuietTailSeconds", -5)
                .put("replayHotkeyAction", "future_action")
                .put(
                    "replayCleanup",
                    JSONObject()
                        .put("enabled", true)
                        .put("maxTotalBytes", -500L)
                        .put("maxAgeDays", -10),
                ),
        )
        assertEquals(3, decodedInvalid.replaySurgeQuietTailSeconds)
        assertEquals(ReplayHotkeyAction.INSTANT_BACKTRACK, decodedInvalid.replayHotkeyAction)
        assertEquals(0L, decodedInvalid.replayCleanup.maxTotalBytes)
        assertEquals(0, decodedInvalid.replayCleanup.maxAgeDays)
    }

    @Test
    fun `ConfigTransfer exports smart replay settings strips local hotkey and never silently enables replayCleanup`() {
        val source = MonitorConfig(
            replayHotkeyEnabled = false,
            replayHotkey = "Ctrl+F9",
            replaySurgeSmartScoring = false,
            replaySurgeBitrateLagCompensation = false,
            replaySurgeQuietTailSeconds = 8,
            replaySurgeAutoBookmarks = false,
            replayManualIncrementalSave = false,
            replayHotkeyAction = ReplayHotkeyAction.FORWARD_CAPTURE,
            replayCleanup = ReplayCleanupPolicy(
                enabled = true,
                maxTotalBytes = 10L * CleanupPolicy.GB,
                maxAgeDays = 7,
                preferKeepHighValue = false,
            ),
        )
        val exported = ConfigTransfer.export(source, emptyList(), 1_700_000_000_000L)
        val rawCfg = JSONObject(exported).getJSONObject("config")
        assertFalse("本机热键字符串仍须剥离", rawCfg.has("replayHotkey"))
        assertFalse("本机热键开关仍须剥离", rawCfg.has("replayHotkeyEnabled"))
        assertEquals("forward", rawCfg.getString("replayHotkeyAction"))
        assertTrue(rawCfg.has("replayCleanup"))

        val parsed = ConfigTransfer.parse(exported)!!
        val localDisabled = MonitorConfig(
            replayHotkey = "Alt+F10",
            replayCleanup = ReplayCleanupPolicy(
                enabled = false,
                maxTotalBytes = 15L * CleanupPolicy.GB,
                maxAgeDays = 14,
                preferKeepHighValue = true,
            ),
        )
        val appliedToDisabled = ConfigTransfer.applyImportedConfig(localDisabled, parsed)
        assertFalse(appliedToDisabled.replaySurgeSmartScoring)
        assertFalse(appliedToDisabled.replaySurgeBitrateLagCompensation)
        assertEquals(8, appliedToDisabled.replaySurgeQuietTailSeconds)
        assertFalse(appliedToDisabled.replaySurgeAutoBookmarks)
        assertFalse(appliedToDisabled.replayManualIncrementalSave)
        assertEquals(ReplayHotkeyAction.FORWARD_CAPTURE, appliedToDisabled.replayHotkeyAction)
        assertEquals("Alt+F10", appliedToDisabled.replayHotkey)
        // 安全护栏：导入外部配置绝不能把本地关闭的 replayCleanup.enabled 静默翻成 true
        assertFalse(appliedToDisabled.replayCleanup.enabled)
        assertEquals(10L * CleanupPolicy.GB, appliedToDisabled.replayCleanup.maxTotalBytes)
        assertEquals(7, appliedToDisabled.replayCleanup.maxAgeDays)
        assertFalse(appliedToDisabled.replayCleanup.preferKeepHighValue)

        // 本地已开启时保留本地 enabled 状态，仅更新导入 JSON 中明确给出的子字段
        val localEnabled = localDisabled.copy(
            replayCleanup = ReplayCleanupPolicy(
                enabled = true,
                maxTotalBytes = 50L * CleanupPolicy.GB,
                maxAgeDays = 30,
                preferKeepHighValue = true,
            ),
        )
        val partialCleanup = ConfigTransfer.applyImportedConfig(
            localEnabled,
            importedConfig(
                JSONObject().put(
                    "replayCleanup",
                    JSONObject()
                        .put("enabled", false)
                        .put("maxAgeDays", 3),
                ),
            ),
        )
        assertTrue(partialCleanup.replayCleanup.enabled)
        assertEquals(50L * CleanupPolicy.GB, partialCleanup.replayCleanup.maxTotalBytes)
        assertEquals(3, partialCleanup.replayCleanup.maxAgeDays)
        assertTrue(partialCleanup.replayCleanup.preferKeepHighValue)
        assertEquals(localEnabled.replayHotkeyAction, partialCleanup.replayHotkeyAction)
        assertEquals(localEnabled.replaySurgeQuietTailSeconds, partialCleanup.replaySurgeQuietTailSeconds)
    }

    @Test
    fun `fine-grained time controls defaults bounds sanitizers and labels match contract`() {
        assertEquals(5, MonitorConfig.MIN_REPLAY_SURGE_PRE_SECONDS)
        assertEquals(1200, MonitorConfig.MAX_REPLAY_SURGE_PRE_SECONDS)
        assertEquals(0, MonitorConfig.MIN_REPLAY_SURGE_POST_SECONDS)
        assertEquals(180, MonitorConfig.MAX_REPLAY_SURGE_POST_SECONDS)
        assertEquals(10, MonitorConfig.MIN_REPLAY_SURGE_MAX_POST_SECONDS)
        assertEquals(600, MonitorConfig.MAX_REPLAY_SURGE_MAX_POST_SECONDS)
        assertEquals(3, MonitorConfig.MIN_REPLAY_SURGE_QUIET_TAIL_SECONDS)
        assertEquals(60, MonitorConfig.MAX_REPLAY_SURGE_QUIET_TAIL_SECONDS)
        assertEquals(10, MonitorConfig.MIN_REPLAY_SURGE_COOLDOWN_SECONDS)
        assertEquals(600, MonitorConfig.MAX_REPLAY_SURGE_COOLDOWN_SECONDS)
        assertEquals(5, MonitorConfig.MIN_REPLAY_MANUAL_FORWARD_PRE_SECONDS)
        assertEquals(1200, MonitorConfig.MAX_REPLAY_MANUAL_FORWARD_PRE_SECONDS)
        assertEquals(5, MonitorConfig.MIN_REPLAY_MANUAL_FORWARD_POST_SECONDS)
        assertEquals(300, MonitorConfig.MAX_REPLAY_MANUAL_FORWARD_POST_SECONDS)
        assertEquals(5, MonitorConfig.DEFAULT_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS)
        assertEquals(0, MonitorConfig.MIN_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS)
        assertEquals(30, MonitorConfig.MAX_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS)
        assertEquals(8, MonitorConfig.DEFAULT_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS)
        assertEquals(2, MonitorConfig.MIN_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS)
        assertEquals(20, MonitorConfig.MAX_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS)

        val defaults = MonitorConfig()
        assertEquals(0, defaults.replayManualForwardPreSeconds)
        assertEquals(20, defaults.replayManualForwardPostSeconds)
        assertEquals(5, defaults.replayManualIncrementalOverlapSeconds)
        assertEquals(8, defaults.replaySurgeBitrateLagMaxSeconds)
        assertEquals(defaults, defaults.sanitized())

        assertEquals(0, sanitizeReplayManualForwardPreSeconds(0))
        assertEquals(5, sanitizeReplayManualForwardPreSeconds(-10))
        assertEquals(5, sanitizeReplayManualForwardPreSeconds(4))
        assertEquals(45, sanitizeReplayManualForwardPreSeconds(45))
        assertEquals(1200, sanitizeReplayManualForwardPreSeconds(9999))

        assertEquals(5, sanitizeReplayManualForwardPostSeconds(-5))
        assertEquals(5, sanitizeReplayManualForwardPostSeconds(0))
        assertEquals(5, sanitizeReplayManualForwardPostSeconds(5))
        assertEquals(180, sanitizeReplayManualForwardPostSeconds(180))
        assertEquals(300, sanitizeReplayManualForwardPostSeconds(999))

        assertEquals(0, sanitizeReplayManualIncrementalOverlapSeconds(-5))
        assertEquals(0, sanitizeReplayManualIncrementalOverlapSeconds(0))
        assertEquals(12, sanitizeReplayManualIncrementalOverlapSeconds(12))
        assertEquals(30, sanitizeReplayManualIncrementalOverlapSeconds(99))

        assertEquals(2, sanitizeReplaySurgeBitrateLagMaxSeconds(0))
        assertEquals(2, sanitizeReplaySurgeBitrateLagMaxSeconds(2))
        assertEquals(14, sanitizeReplaySurgeBitrateLagMaxSeconds(14))
        assertEquals(20, sanitizeReplaySurgeBitrateLagMaxSeconds(99))

        val clampedAll = MonitorConfig(
            pollIntervalSeconds = 1,
            segmentMinutes = 999,
            replayDurationSeconds = 5,
            cleanup = CleanupPolicy(enabled = true, maxTotalBytes = -1L, maxAgeDays = 9999),
            replayCleanup = ReplayCleanupPolicy(enabled = true, maxTotalBytes = -1L, maxAgeDays = 9999),
            replayManualForwardPreSeconds = 2,
            replayManualForwardPostSeconds = 0,
            replayManualIncrementalOverlapSeconds = 99,
            replaySurgeBitrateLagMaxSeconds = 1,
        ).sanitized()
        assertEquals(10, clampedAll.pollIntervalSeconds)
        assertEquals(240, clampedAll.segmentMinutes)
        assertEquals(30, clampedAll.replayDurationSeconds)
        assertEquals(0L, clampedAll.cleanup.maxTotalBytes)
        assertEquals(3650, clampedAll.cleanup.maxAgeDays)
        assertEquals(0L, clampedAll.replayCleanup.maxTotalBytes)
        assertEquals(3650, clampedAll.replayCleanup.maxAgeDays)
        assertEquals(5, clampedAll.replayManualForwardPreSeconds)
        assertEquals(5, clampedAll.replayManualForwardPostSeconds)
        assertEquals(30, clampedAll.replayManualIncrementalOverlapSeconds)
        assertEquals(2, clampedAll.replaySurgeBitrateLagMaxSeconds)

        // 格式化函数覆盖预设值与任意自定义值
        assertEquals("0 秒", formatCompactSecondsLabel(-5))
        assertEquals("45 秒", formatCompactSecondsLabel(45))
        assertEquals("1 分钟", formatCompactSecondsLabel(60))
        assertEquals("1 分 30 秒", formatCompactSecondsLabel(90))
        assertEquals("2 分钟", formatCompactSecondsLabel(120))
        assertEquals("2 分 35 秒", formatCompactSecondsLabel(155))

        assertEquals("跟随回溯时长", formatReplayManualForwardPreLabel(0))
        assertEquals("5 秒", formatReplayManualForwardPreLabel(5))
        assertEquals("60 秒", formatReplayManualForwardPreLabel(60))
        assertEquals("1 分 35 秒", formatReplayManualForwardPreLabel(95))
        assertEquals("2 分钟", formatReplayManualForwardPreLabel(120))
        assertEquals("2 分 30 秒", formatReplayManualForwardPreLabel(150))

        assertEquals("5 秒", formatReplayManualForwardPostLabel(0))
        assertEquals("5 秒", formatReplayManualForwardPostLabel(5))
        assertEquals("90 秒", formatReplayManualForwardPostLabel(90))
        assertEquals("2 分 30 秒", formatReplayManualForwardPostLabel(150))
        assertEquals("5 分钟", formatReplayManualForwardPostLabel(300))

        assertEquals("1 分 35 秒", formatReplaySurgePreLabel(95))
        assertEquals("2 分 30 秒", formatReplaySurgePostLabel(150))
        assertEquals("7 分 30 秒", formatReplaySurgeMaxPostLabel(450))
        assertEquals("45 秒", formatReplaySurgeQuietTailLabel(45))
        assertEquals("45 分钟", formatSegmentMinutesLabel(45))
        assertEquals("3650 天", formatReplayCleanupMaxAgeLabel(9999))
    }

    @Test
    fun `ConfigCodec roundtrips new independent time fields and smoothly migrates legacy monitor json`() {
        val custom = MonitorConfig(
            replaySurgePreSeconds = 60,
            replaySurgePostSeconds = 0,
            replayManualForwardPreSeconds = 12,
            replayManualForwardPostSeconds = 5,
            replayManualIncrementalOverlapSeconds = 0,
            replaySurgeBitrateLagMaxSeconds = 20,
        )
        val encoded = JSONObject(ConfigCodec.encodeConfig(custom).toString())
        assertEquals(12, encoded.getInt("replayManualForwardPreSeconds"))
        assertEquals(5, encoded.getInt("replayManualForwardPostSeconds"))
        assertEquals(0, encoded.getInt("replayManualIncrementalOverlapSeconds"))
        assertEquals(20, encoded.getInt("replaySurgeBitrateLagMaxSeconds"))
        assertEquals(custom, ConfigCodec.decodeConfig(encoded))

        // 手动前瞻前留支持 0（跟随回溯时长）且不回退为旧自动字段
        val followWindow = custom.copy(
            replaySurgePreSeconds = 15,
            replayManualForwardPreSeconds = 0,
            replayManualForwardPostSeconds = 240,
            replayManualIncrementalOverlapSeconds = 15,
            replaySurgeBitrateLagMaxSeconds = 2,
        )
        assertEquals(followWindow, ConfigCodec.decodeConfig(JSONObject(ConfigCodec.encodeConfig(followWindow).toString())))

        // 旧版迁移 1：缺少手动前瞻前留字段时直接跟随回溯缓存时长 (0)，仅按旧行为迁移后录
        val migratedNormal = ConfigCodec.decodeConfig(
            JSONObject()
                .put("replaySurgePreSeconds", 60)
                .put("replaySurgePostSeconds", 45),
        )
        assertEquals(0, migratedNormal.replayManualForwardPreSeconds)
        assertEquals(45, migratedNormal.replayManualForwardPostSeconds)
        assertEquals(5, migratedNormal.replayManualIncrementalOverlapSeconds)
        assertEquals(8, migratedNormal.replaySurgeBitrateLagMaxSeconds)

        // 旧版迁移 2：旧 replaySurgePreSeconds = 0 且 replaySurgePostSeconds = 0 -> 前留 0，后录按旧行为迁移为 20
        val migratedZeroPost = ConfigCodec.decodeConfig(
            JSONObject()
                .put("replaySurgePreSeconds", 0)
                .put("replaySurgePostSeconds", 0),
        )
        assertEquals(0, migratedZeroPost.replayManualForwardPreSeconds)
        assertEquals(20, migratedZeroPost.replayManualForwardPostSeconds)

        // 旧版迁移 3：旧 replaySurgePostSeconds = 5（< 10）且缺少新字段 -> 按旧行为 max(10, oldPost) 迁移为 10，前留 0
        val migratedSmallPost = ConfigCodec.decodeConfig(
            JSONObject()
                .put("replaySurgePreSeconds", 10)
                .put("replaySurgePostSeconds", 5),
        )
        assertEquals(0, migratedSmallPost.replayManualForwardPreSeconds)
        assertEquals(10, migratedSmallPost.replayManualForwardPostSeconds)
    }

    @Test
    fun `ConfigTransfer exports imports and incrementally merges new independent time fields without breaking legacy packs`() {
        val source = MonitorConfig(
            replaySurgePreSeconds = 60,
            replaySurgePostSeconds = 30,
            replayManualForwardPreSeconds = 0,
            replayManualForwardPostSeconds = 7,
            replayManualIncrementalOverlapSeconds = 0,
            replaySurgeBitrateLagMaxSeconds = 18,
        )
        val exported = ConfigTransfer.export(source, emptyList(), 1_700_000_000_000L)
        val root = JSONObject(exported)
        assertEquals(1, root.getInt("version"))
        val rawCfg = root.getJSONObject("config")
        assertEquals(0, rawCfg.getInt("replayManualForwardPreSeconds"))
        assertEquals(7, rawCfg.getInt("replayManualForwardPostSeconds"))
        assertEquals(0, rawCfg.getInt("replayManualIncrementalOverlapSeconds"))
        assertEquals(18, rawCfg.getInt("replaySurgeBitrateLagMaxSeconds"))

        val parsed = ConfigTransfer.parse(exported)!!
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(), parsed)
        assertEquals(0, applied.replayManualForwardPreSeconds)
        assertEquals(7, applied.replayManualForwardPostSeconds)
        assertEquals(0, applied.replayManualIncrementalOverlapSeconds)
        assertEquals(18, applied.replaySurgeBitrateLagMaxSeconds)

        // 旧包仅含自动激增字段时，不得覆盖本地已独立配置的手动前瞻/重叠/滞后上限
        val local = MonitorConfig(
            replaySurgePreSeconds = 30,
            replaySurgePostSeconds = 20,
            replayManualForwardPreSeconds = 45,
            replayManualForwardPostSeconds = 12,
            replayManualIncrementalOverlapSeconds = 10,
            replaySurgeBitrateLagMaxSeconds = 16,
        )
        val legacyPartial = ConfigTransfer.applyImportedConfig(
            local,
            importedConfig(
                JSONObject()
                    .put("replaySurgePreSeconds", 120)
                    .put("replaySurgePostSeconds", 0),
            ),
        )
        assertEquals(120, legacyPartial.replaySurgePreSeconds)
        assertEquals(0, legacyPartial.replaySurgePostSeconds)
        assertEquals(45, legacyPartial.replayManualForwardPreSeconds)
        assertEquals(12, legacyPartial.replayManualForwardPostSeconds)
        assertEquals(10, legacyPartial.replayManualIncrementalOverlapSeconds)
        assertEquals(16, legacyPartial.replaySurgeBitrateLagMaxSeconds)

        // 新包显式提供单个新字段（包括 0 与边界值）时精准合并并安全清洗
        val newPartial = ConfigTransfer.applyImportedConfig(
            local,
            importedConfig(
                JSONObject()
                    .put("replayManualForwardPostSeconds", 5)
                    .put("replayManualIncrementalOverlapSeconds", 0)
                    .put("replaySurgeBitrateLagMaxSeconds", 99),
            ),
        )
        assertEquals(45, newPartial.replayManualForwardPreSeconds)
        assertEquals(5, newPartial.replayManualForwardPostSeconds)
        assertEquals(0, newPartial.replayManualIncrementalOverlapSeconds)
        assertEquals(20, newPartial.replaySurgeBitrateLagMaxSeconds)
    }

    @Test
    fun `ReplayBufferStorageMode defaults codec roundtrip and ConfigTransfer local-only guard match contract`() {
        assertEquals(ReplayBufferStorageMode.DISK, ReplayBufferStorageMode.DEFAULT)
        assertEquals("磁盘缓存", ReplayBufferStorageMode.DISK.displayName)
        assertEquals("纯内存（零写盘）", ReplayBufferStorageMode.RAM.displayName)
        ReplayBufferStorageMode.entries.forEach { mode ->
            assertEquals(mode, ReplayBufferStorageMode.fromId(mode.id))
            assertEquals(mode, ReplayBufferStorageMode.fromId("  ${mode.id.uppercase()}  "))
        }
        assertEquals(ReplayBufferStorageMode.DISK, ReplayBufferStorageMode.fromId(null))
        assertEquals(ReplayBufferStorageMode.DISK, ReplayBufferStorageMode.fromId(""))
        assertEquals(ReplayBufferStorageMode.DISK, ReplayBufferStorageMode.fromId("unknown_mode"))

        val defaults = MonitorConfig()
        assertEquals(ReplayBufferStorageMode.DISK, defaults.replayBufferStorageMode)

        val ramCfg = MonitorConfig(replayBufferStorageMode = ReplayBufferStorageMode.RAM)
        val encoded = JSONObject(ConfigCodec.encodeConfig(ramCfg).toString())
        assertEquals("ram", encoded.getString("replayBufferStorageMode"))
        assertEquals(ramCfg, ConfigCodec.decodeConfig(encoded))

        // 旧配置缺省与非法值安全回落为 DISK
        assertEquals(ReplayBufferStorageMode.DISK, ConfigCodec.decodeConfig(JSONObject()).replayBufferStorageMode)
        assertEquals(
            ReplayBufferStorageMode.DISK,
            ConfigCodec.decodeConfig(JSONObject().put("replayBufferStorageMode", "nvme_cache")).replayBufferStorageMode,
        )

        // 跨端导出剥离本机存储策略，维持 FORMAT_VERSION = 1
        val exported = ConfigTransfer.export(ramCfg, emptyList(), 1_700_000_000_000L)
        val root = JSONObject(exported)
        assertEquals(1, root.getInt("version"))
        assertFalse(root.getJSONObject("config").has("replayBufferStorageMode"))

        // 导入即使显式携带 replayBufferStorageMode 也绝不静默翻转本地存储方式
        val localDisk = MonitorConfig(replayBufferStorageMode = ReplayBufferStorageMode.DISK)
        assertEquals(
            ReplayBufferStorageMode.DISK,
            ConfigTransfer.applyImportedConfig(
                localDisk,
                importedConfig(JSONObject().put("replayBufferStorageMode", "ram")),
            ).replayBufferStorageMode,
        )
        val localRam = MonitorConfig(replayBufferStorageMode = ReplayBufferStorageMode.RAM)
        assertEquals(
            ReplayBufferStorageMode.RAM,
            ConfigTransfer.applyImportedConfig(
                localRam,
                importedConfig(JSONObject().put("replayBufferStorageMode", "disk")),
            ).replayBufferStorageMode,
        )
    }

    @Test
    fun `Streamer per-room surge policy sanitizes and roundtrips via ConfigCodec and ConfigTransfer`() {
        val globalParams = ReplaySurgeParams(5, 8, 2.5)
        val roomCustom = Streamer(
            id = "s-room-custom",
            platform = com.liverec.desktop.platform.PlatformId.BILIBILI,
            roomInput = "21452505",
            roomId = "21452505",
            liveMode = LiveTriggerMode.INSTANT_REPLAY,
            autoRecord = false,
            replayAutoSaveOnSurge = SWITCH_ON,
            replaySurgeCustomEnabled = true,
            replaySurgeWindowSeconds = 99,
            replaySurgeMinBurstCount = 1,
            replaySurgeMinMultiplier = 4.26,
        ).sanitized()

        assertEquals(SWITCH_ON, roomCustom.replayAutoSaveOnSurge)
        assertTrue(roomCustom.replaySurgeCustomEnabled)
        assertEquals(15, roomCustom.replaySurgeWindowSeconds)
        assertEquals(3, roomCustom.replaySurgeMinBurstCount)
        assertEquals(4.3, roomCustom.replaySurgeMinMultiplier, 1e-9)
        assertTrue(roomCustom.effectiveReplayAutoSaveOnSurge(globalEnabled = false))
        assertEquals(ReplaySurgeParams(15, 3, 4.3), roomCustom.effectiveReplaySurgeParams(globalParams))

        val roomInherit = Streamer(
            id = "s-room-inherit",
            platform = com.liverec.desktop.platform.PlatformId.DOUYU,
            roomInput = "12345",
            roomId = "12345",
            liveMode = LiveTriggerMode.INSTANT_REPLAY,
            autoRecord = false,
        )
        assertEquals(INHERIT_SWITCH, roomInherit.replayAutoSaveOnSurge)
        assertFalse(roomInherit.replaySurgeCustomEnabled)
        assertFalse(roomInherit.effectiveReplayAutoSaveOnSurge(globalEnabled = false))
        assertTrue(roomInherit.effectiveReplayAutoSaveOnSurge(globalEnabled = true))
        assertEquals(globalParams, roomInherit.effectiveReplaySurgeParams(globalParams))

        val exported = ConfigTransfer.export(MonitorConfig(), listOf(roomCustom, roomInherit), 1_700_000_000_000L)
        val parsed = ConfigTransfer.parse(exported)!!
        assertEquals(listOf(roomCustom, roomInherit), parsed.streamers)

        // 旧版无单房字段的 Streamer JSON 安全回退为跟随全局
        val legacyRoomJson = JSONObject()
            .put("platform", "bilibili")
            .put("roomId", "999")
        val decodedLegacy = ConfigCodec.decodeStreamer(legacyRoomJson)!!
        assertEquals(INHERIT_SWITCH, decodedLegacy.replayAutoSaveOnSurge)
        assertFalse(decodedLegacy.replaySurgeCustomEnabled)
        assertEquals(ReplaySurgeParams(), decodedLegacy.replaySurgePolicy().params)
    }

    @Test
    fun `legacy JSON with removed replaySurgeBaselineFloor decodes and imports cleanly preserving active params`() {
        val legacyGlobalJson = JSONObject()
            .put("replaySurgeWindowSeconds", 7)
            .put("replaySurgeMinBurstCount", 12)
            .put("replaySurgeMinMultiplier", 3.1)
            .put("replaySurgeBaselineFloor", 0.75)
        val decodedConfig = ConfigCodec.decodeConfig(legacyGlobalJson)
        assertEquals(7, decodedConfig.replaySurgeWindowSeconds)
        assertEquals(12, decodedConfig.replaySurgeMinBurstCount)
        assertEquals(3.1, decodedConfig.replaySurgeMinMultiplier, 1e-9)

        val imported = ConfigTransfer.applyImportedConfig(MonitorConfig(), importedConfig(legacyGlobalJson))
        assertEquals(ReplaySurgeParams(7, 12, 3.1), imported.effectiveReplaySurgeParams())

        val legacyStreamerJson = JSONObject()
            .put("platform", "bilibili")
            .put("roomId", "8888")
            .put("replaySurgeCustomEnabled", true)
            .put("replaySurgeWindowSeconds", 4)
            .put("replaySurgeMinBurstCount", 5)
            .put("replaySurgeMinMultiplier", 2.2)
            .put("replaySurgeBaselineFloor", 0.90)
        val decodedStreamer = ConfigCodec.decodeStreamer(legacyStreamerJson)!!
        assertTrue(decodedStreamer.replaySurgeCustomEnabled)
        assertEquals(ReplaySurgeParams(4, 5, 2.2), decodedStreamer.replaySurgePolicy().params)

        // 摘要文本不再包含“保底”字样
        val summary = formatReplaySurgeParamsSummary(ReplaySurgeParams(5, 8, 2.5))
        assertEquals("5 秒 ≥ 8 条 · 2.5 倍", summary)
        assertFalse(summary.contains("保底"))
    }
}
