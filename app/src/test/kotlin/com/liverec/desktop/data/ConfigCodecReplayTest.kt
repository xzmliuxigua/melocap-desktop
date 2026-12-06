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
        assertEquals(ReplaySurgeParams(5, 6, 2.0, 0.25), ReplaySurgeSensitivity.HIGH.defaultParams)
        assertEquals(ReplaySurgeParams(5, 8, 2.5, 0.30), ReplaySurgeSensitivity.BALANCED.defaultParams)
        assertEquals(ReplaySurgeParams(5, 14, 3.2, 0.40), ReplaySurgeSensitivity.LOW.defaultParams)

        val defaults = MonitorConfig()
        assertFalse(defaults.replaySurgeCustomEnabled)
        assertEquals(5, defaults.replaySurgeWindowSeconds)
        assertEquals(8, defaults.replaySurgeMinBurstCount)
        assertEquals(2.5, defaults.replaySurgeMinMultiplier, 1e-9)
        assertEquals(0.30, defaults.replaySurgeBaselineFloor, 1e-9)
        assertEquals(30, defaults.replaySurgePreSeconds)
        assertEquals(20, defaults.replaySurgePostSeconds)
        assertTrue(defaults.replaySurgeSmartExtend)
        assertEquals(60, defaults.replaySurgeMaxPostSeconds)
        assertEquals(defaults, defaults.sanitized())
    }

    @Test
    fun `effectiveReplaySurgeParams chooses preset or sanitized custom values`() {
        val presetHigh = MonitorConfig(
            replaySurgeSensitivity = ReplaySurgeSensitivity.HIGH,
            replaySurgeCustomEnabled = false,
            replaySurgeWindowSeconds = 12,
            replaySurgeMinBurstCount = 30,
        )
        assertEquals(ReplaySurgeSensitivity.HIGH.defaultParams, presetHigh.effectiveReplaySurgeParams())

        val custom = presetHigh.copy(
            replaySurgeCustomEnabled = true,
            replaySurgeWindowSeconds = 99,
            replaySurgeMinBurstCount = 1,
            replaySurgeMinMultiplier = 2.36,
            replaySurgeBaselineFloor = 0.556,
        )
        assertEquals(
            ReplaySurgeParams(
                windowSeconds = 15,
                minBurstCount = 3,
                minMultiplier = 2.4,
                baselineFloorRatePerSec = 0.56,
            ),
            custom.effectiveReplaySurgeParams(),
        )
    }

    @Test
    fun `ConfigCodec roundtrips all new surge fine-tune and post-roll fields and keeps legacy JSON defaults`() {
        val custom = MonitorConfig(
            replaySurgeSensitivity = ReplaySurgeSensitivity.HIGH,
            replaySurgeCustomEnabled = true,
            replaySurgeWindowSeconds = 10,
            replaySurgeMinBurstCount = 18,
            replaySurgeMinMultiplier = 3.6,
            replaySurgeBaselineFloor = 0.75,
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
        assertEquals(0.75, json.getDouble("replaySurgeBaselineFloor"), 1e-9)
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
        assertFalse(legacy.replaySurgeCustomEnabled)
        assertEquals(5, legacy.replaySurgeWindowSeconds)
        assertEquals(8, legacy.replaySurgeMinBurstCount)
        assertEquals(2.5, legacy.replaySurgeMinMultiplier, 1e-9)
        assertEquals(0.30, legacy.replaySurgeBaselineFloor, 1e-9)
        assertEquals(30, legacy.replaySurgePreSeconds)
        assertEquals(20, legacy.replaySurgePostSeconds)
        assertTrue(legacy.replaySurgeSmartExtend)
        assertEquals(60, legacy.replaySurgeMaxPostSeconds)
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

        assertEquals(0.10, sanitizeReplaySurgeBaselineFloor(-5.0), 1e-9)
        assertEquals(2.00, sanitizeReplaySurgeBaselineFloor(10.0), 1e-9)
        assertEquals(0.36, sanitizeReplaySurgeBaselineFloor(0.356), 1e-9)
        assertEquals(0.30, sanitizeReplaySurgeBaselineFloor(Double.NaN), 1e-9)

        assertEquals(0, sanitizeReplaySurgePreSeconds(0))
        assertEquals(15, sanitizeReplaySurgePreSeconds(-10))
        assertEquals(15, sanitizeReplaySurgePreSeconds(5))
        assertEquals(1200, sanitizeReplaySurgePreSeconds(9999))

        assertEquals(0, sanitizeReplaySurgePostSeconds(-5))
        assertEquals(120, sanitizeReplaySurgePostSeconds(500))

        assertEquals(20, sanitizeReplaySurgeMaxPostSeconds(10, postSeconds = 0))
        assertEquals(45, sanitizeReplaySurgeMaxPostSeconds(30, postSeconds = 45))
        assertEquals(300, sanitizeReplaySurgeMaxPostSeconds(999, postSeconds = 60))

        val broken = MonitorConfig(
            replaySurgeWindowSeconds = -1,
            replaySurgeMinBurstCount = 999,
            replaySurgeMinMultiplier = Double.NaN,
            replaySurgeBaselineFloor = Double.NEGATIVE_INFINITY,
            replaySurgePreSeconds = -20,
            replaySurgePostSeconds = 60,
            replaySurgeMaxPostSeconds = 30,
        ).sanitized()
        assertEquals(3, broken.replaySurgeWindowSeconds)
        assertEquals(50, broken.replaySurgeMinBurstCount)
        assertEquals(2.5, broken.replaySurgeMinMultiplier, 1e-9)
        assertEquals(0.30, broken.replaySurgeBaselineFloor, 1e-9)
        assertEquals(15, broken.replaySurgePreSeconds)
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
            replaySurgeBaselineFloor = 0.65,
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
        assertEquals(source.replaySurgeBaselineFloor, applied.replaySurgeBaselineFloor, 1e-9)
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
        assertEquals(4, sanitizeReplaySurgeQuietTailSeconds(Int.MIN_VALUE))
        assertEquals(4, sanitizeReplaySurgeQuietTailSeconds(0))
        assertEquals(12, sanitizeReplaySurgeQuietTailSeconds(12))
        assertEquals(30, sanitizeReplaySurgeQuietTailSeconds(999))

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
        assertEquals(30, broken.replaySurgeQuietTailSeconds)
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
        assertEquals(4, decodedInvalid.replaySurgeQuietTailSeconds)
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
}
