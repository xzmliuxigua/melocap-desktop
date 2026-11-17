package com.liverec.desktop.ui.components

import androidx.compose.foundation.v2.ScrollbarAdapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SafeScrollbarAdapterTest {
    @Test fun `invalid transient metrics cannot reach scrollbar geometry`() = runBlocking {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1.0)) {
            val delegate = object : ScrollbarAdapter {
                override val contentSize = bad
                override val viewportSize = bad
                override val scrollOffset = bad
                override suspend fun scrollTo(scrollOffset: Double) { fail("invalid geometry must not scroll") }
            }
            val safe = SafeScrollbarAdapter(delegate)
            assertEquals(1.0, safe.contentSize, 0.0)
            assertEquals(1.0, safe.viewportSize, 0.0)
            assertEquals(0.0, safe.scrollOffset, 0.0)
            safe.scrollTo(Double.NaN)
        }
    }
    @Test fun `valid metrics preserve scrolling and clamp targets`() = runBlocking {
        var target = -1.0
        val safe = SafeScrollbarAdapter(object : ScrollbarAdapter {
            override val contentSize = 1000.0
            override val viewportSize = 100.0
            override val scrollOffset = 50.0
            override suspend fun scrollTo(scrollOffset: Double) { target = scrollOffset }
        })
        assertEquals(1000.0, safe.contentSize, 0.0)
        assertEquals(50.0, safe.scrollOffset, 0.0)
        safe.scrollTo(5000.0)
        assertEquals(900.0, target, 0.0)
    }
}
