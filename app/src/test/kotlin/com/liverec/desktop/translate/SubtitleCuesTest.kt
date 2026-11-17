package com.liverec.desktop.translate

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.io.File

class SubtitleCuesTest {
    @Test fun srtPreservesMultilineAndRejectsInvalidTimes() {
        val cues = parseSrt("\uFEFF1\r\n00:00:01,5 --> 00:00:03.250\r\n第一行\r\n第二行\r\n\r\n2\r\n00:66:00,000 --> 00:67:00,000\r\n坏时间\r\n")
        assertEquals(listOf(SubtitleCue(1500,3250,"第一行\n第二行")),cues)
        assertEquals(cues,parseSrt(formatSrt(cues)))
    }
    @Test fun segmentsAppendWithoutLosingPreviousAndPublishSrt() {
        val dir = Files.createTempDirectory("subtitle-store").toFile()
        try {
            SubtitleStore.append(dir,0,listOf(SubtitleCue(0,1000,"甲","A")))
            SubtitleStore.append(dir,5000,listOf(SubtitleCue(100,900,"乙")))
            assertEquals(listOf(SubtitleCue(0,1000,"甲","A"),SubtitleCue(5100,5900,"乙")),loadCuesFor(null,dir))
            assertTrue(File(dir,"session.srt").readText().contains("00:00:05,100"))
            assertTrue(File(dir,"session.srt").readText().contains("A"))
        } finally { dir.deleteRecursively() }
    }
    @Test fun invalidCandidateDoesNotHideValidSrt() {
        val dir=Files.createTempDirectory("subtitle-fallback").toFile()
        try {
            val video=File(dir,"v.mp4"); video.writeText("")
            File(dir,"subtitles.jsonl").writeText("broken\n{\"s\":-1,\"e\":100,\"x\":\"bad\"}")
            File(dir,"v.srt").writeText("not srt")
            File(dir,"session.srt").writeText("1\n00:00:01,000 --> 00:00:02,000\n有效\n")
            assertEquals(listOf(SubtitleCue(1000,2000,"有效")),loadCuesFor(video,dir))
        } finally { dir.deleteRecursively() }
    }
    @Test fun remapSplitsClipsRepeatsAndClosesMissingIntervals() {
        val cues=listOf(SubtitleCue(500,3500,"跨段","translated"))
        val mapped=remapCues(cues,listOf(SubtitleRange(1000,2000,0),SubtitleRange(3000,4000,1000),SubtitleRange(1000,2000,2000)))
        assertEquals(listOf(SubtitleCue(0,1000,"跨段","translated"),SubtitleCue(1000,1500,"跨段","translated"),SubtitleCue(2000,3000,"跨段","translated")),mapped)
    }
    @Test fun cueAtUsesExclusiveEndAndSupportsOverlaps() {
        val track=SubtitleTrack(listOf(SubtitleCue(0,5000,"long"),SubtitleCue(1000,2000,"short")))
        assertEquals("long",track.at(3000)?.source)
        assertNull(track.at(5000))
        assertNull(track.at(-1))
    }
}
