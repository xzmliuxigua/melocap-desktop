package com.liverec.desktop.ui

import com.liverec.desktop.translate.SubtitleJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibrarySubtitleStatusTest {

    enum class SubtitleUiState {
        GENERATING,
        GENERATED,
        NOT_GENERATED,
    }

    private fun resolveSubtitleState(
        hasSrtFile: Boolean,
        activeJob: SubtitleJob?,
    ): SubtitleUiState {
        return when {
            activeJob != null && !activeJob.finished -> SubtitleUiState.GENERATING
            hasSrtFile -> SubtitleUiState.GENERATED
            else -> SubtitleUiState.NOT_GENERATED
        }
    }

    @Test
    fun `when job is active and not finished state is GENERATING`() {
        val job = SubtitleJob(
            video = File("dummy.mp4"),
            stage = "识别中",
            fraction = 0.45f,
            finished = false,
        )
        val state = resolveSubtitleState(hasSrtFile = false, activeJob = job)
        assertEquals(SubtitleUiState.GENERATING, state)
    }

    @Test
    fun `when srt file exists and no active job state is GENERATED`() {
        val state = resolveSubtitleState(hasSrtFile = true, activeJob = null)
        assertEquals(SubtitleUiState.GENERATED, state)
    }

    @Test
    fun `when no srt and no job state is NOT_GENERATED`() {
        val state = resolveSubtitleState(hasSrtFile = false, activeJob = null)
        assertEquals(SubtitleUiState.NOT_GENERATED, state)
    }
}
