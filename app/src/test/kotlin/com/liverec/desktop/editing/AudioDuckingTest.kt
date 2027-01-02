package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDuckingTest {

    @Test
    fun `preview envelope ducks during voice and smoothly releases during silence`() {
        val cfg = ClipAudioDucking(
            enabled = true,
            duckToVolume = 0.25f,
            thresholdDb = -24f,
            attackMillis = 120L,
            releaseMillis = 400L,
        )
        // [0..1000ms] 静音，[1000..3000ms] 强人声，[3000..5000ms] 静音
        val env = AudioDuckingEngine.computePreviewEnvelope(
            totalDurationMillis = 5_000L,
            ducking = cfg,
            mainVoicePeaksAtGlobalBucket = { start, _ ->
                if (start in 1_000L until 3_000L) 0.85f else 0.0f
            },
            stepMillis = 40L,
        )
        assertEquals(1.0f, env.sampleAt(200L), 0.01f)
        // 进入人声 500ms 后应已压低到接近 0.25
        assertTrue("人声中段应压低到接近 0.25，实际=${env.sampleAt(2_000L)}", env.sampleAt(2_000L) < 0.30f)
        // 人声结束后逐渐恢复到 1.0
        val midRelease = env.sampleAt(3_160L)
        val lateRelease = env.sampleAt(4_800L)
        assertTrue("释放过程应单调抬升：mid=$midRelease late=$lateRelease", lateRelease > midRelease)
        assertTrue("充分静音后应接近 1.0，实际=$lateRelease", lateRelease > 0.95f)
    }

    @Test
    fun `disabled ducking returns unity and dry-wet sidechain filter is valid`() {
        val off = ClipAudioDucking(enabled = false)
        val env = AudioDuckingEngine.computePreviewEnvelope(2_000L, off, { _, _ -> 1.0f })
        assertEquals(1.0f, env.sampleAt(1_000L), 1e-4f)

        val on = ClipAudioDucking(enabled = true, duckToVolume = 0.25f, thresholdDb = -28f, attackMillis = 100L, releaseMillis = 450L)
        val filter = AudioDuckingEngine.buildFfmpegDryWetSidechainFilter("[bgm_bus]", "[amain_sc]", "[bgm_out]", on, "0")
        assertTrue(filter.contains("asplit=2"))
        assertTrue(filter.contains("volume=0.25"))
        assertTrue(filter.contains("volume=0.75"))
        assertTrue(filter.contains("sidechaincompress="))
        assertTrue(filter.contains("amix=inputs=2:duration=first:dropout_transition=0:normalize=0[bgm_out]"))

        val json = encodeAudioDucking(on)
        assertNotNull(json)
        assertEquals(on, decodeAudioDucking(json))
    }
}
