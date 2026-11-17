package com.liverec.desktop.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UnlimitedConcurrencyConfigTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `zero survives sanitization codec import and restart`() {
        val config = MonitorConfig(maxConcurrentRecordings = 0, maxConcurrentConversions = 0,
            recordDanmakuGift = true, recordDanmakuSuperChat = false, minGiftPriceRmb = 10)
        val decoded = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(config.sanitized()))
        assertEquals(0, decoded.maxConcurrentRecordings)
        assertEquals(0, decoded.maxConcurrentConversions)
        val imported = ConfigTransfer.parse(ConfigTransfer.export(config, emptyList(), 1L))!!
        val merged = ConfigTransfer.applyImportedConfig(MonitorConfig(), imported)
        assertEquals(0, merged.maxConcurrentRecordings)
        assertEquals(0, merged.maxConcurrentConversions)
        assertTrue(merged.recordDanmakuGift)
        assertFalse(merged.recordDanmakuSuperChat)
        assertEquals(10, merged.minGiftPriceRmb)
        val file = temp.newFile("monitor.json")
        val store = MonitorStore(file)
        store.updateConfig(config)
        kotlinx.coroutines.runBlocking { store.flush() }
        val reopened = MonitorStore(file).config.value
        assertEquals(0, reopened.maxConcurrentRecordings)
        assertEquals(0, reopened.maxConcurrentConversions)
    }

    @Test fun `negative is not unlimited and positive choices remain bounded`() {
        val bad = MonitorConfig(maxConcurrentRecordings = -1, maxConcurrentConversions = -9).sanitized()
        assertEquals(MonitorConfig.DEFAULT_MAX_CONCURRENT_RECORDINGS, bad.maxConcurrentRecordings)
        assertEquals(MonitorConfig.DEFAULT_MAX_CONCURRENT_CONVERSIONS, bad.maxConcurrentConversions)
        val high = MonitorConfig(maxConcurrentRecordings = Int.MAX_VALUE, maxConcurrentConversions = Int.MAX_VALUE).sanitized()
        assertEquals(10, high.maxConcurrentRecordings)
        assertEquals(5, high.maxConcurrentConversions)
    }

    @Test fun `old and partial imported config retains absent local preferences`() {
        val defaults = ConfigCodec.decodeConfig(JSONObject())
        assertEquals(3, defaults.maxConcurrentRecordings)
        assertEquals(2, defaults.maxConcurrentConversions)
        val partial = ConfigTransfer.parse("""{"kind":"liverec-config","version":1,"config":{"maxConcurrentRecordings":0},"streamers":[]}""")!!
        val merged = ConfigTransfer.applyImportedConfig(MonitorConfig(maxConcurrentConversions = 4, recordDanmakuGift = true), partial)
        assertEquals(0, merged.maxConcurrentRecordings)
        assertEquals(4, merged.maxConcurrentConversions)
        assertTrue(merged.recordDanmakuGift)
    }
}
