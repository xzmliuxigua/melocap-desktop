package com.liverec.desktop.translate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
class SubtitlePartialEventTest {
    @Test fun eventSplitAcrossFlushesRetainsUtf8AndCompletion() = runBlocking {
        assertEquals("中文跨块",SubtitleProcessFixture.run("partial").cues.single().source)
    }
}
