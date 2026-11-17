package com.liverec.desktop.analysis

import com.liverec.desktop.data.*
import org.junit.Assert.*
import org.junit.Test

class MultimodalHighlightTest {
    @Test fun `short and beyond-end highlights never throw`() {
        assertTrue(parseHighlights("""[{"start":10,"end":20}]""", 1000).isEmpty())
        assertEquals(500L, parseHighlights("""[{"start":0,"end":2}]""", 500).single().endMillis)
    }
    @Test fun `frame times are bounded deterministic and sample the entire recording`() {
        val times = chooseFrameTimes(3600000L, listOf(120000L,120000L), 8)
        assertEquals(8, times.size)
        assertEquals(times.sorted().distinct(), times)
        assertTrue(times.all { it in 0 until 3600000L })
        assertTrue(times.any { it >= 3000000L })
        assertTrue(chooseFrameTimes(0, emptyList(), 8).isEmpty())
    }
    @Test fun `vision payload carries image bytes for every supported protocol`() {
        for (protocol in AiProtocol.entries) {
            val request = AiClient.buildRequest(AiProfile(protocol=protocol,baseUrl="http://127.0.0.1/v1",model="test-model"),"test-key","说明画面", listOf(AiImage(1500,"AA==")))
            val buffer = okio.Buffer(); request.body!!.writeTo(buffer)
            val text = buffer.readUtf8()
            assertTrue(text.contains("AA=="))
            assertTrue(text.contains("1500"))
            assertTrue(text.contains("image" ) || text.contains("inlineData"))
        }
    }
    @Test fun `subtitle lines retain all content and timing`() {
        val cue = parseHighlightSrt("1\n00:00:01,000 --> 00:00:03,500\n原文\n译文\n").single()
        assertEquals(1000L, cue.startMillis); assertEquals(3500L, cue.endMillis)
        assertEquals("原文 译文", cue.source)
    }
}
