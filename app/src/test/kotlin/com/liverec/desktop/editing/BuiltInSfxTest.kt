package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs

class BuiltInSfxTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `all 14 built-in sfx synthesize clean non-silent stereo PCM and valid WAV round-trip`() {
        assertTrue("至少内置 14 个剪辑音效", BuiltInSfxCatalog.all.size >= 14)
        val projectDir = tempFolder.newFolder("proj")

        for (item in BuiltInSfxCatalog.all) {
            val pcm = SfxSynthesizer.synthesizePcm16Stereo(item.id, 48_000)
            assertTrue("音效 ${item.id} 样本数应为非空偶数", pcm.isNotEmpty() && pcm.size % 2 == 0)

            var maxAbs = 0
            for (s in pcm) {
                val a = abs(s.toInt())
                if (a > maxAbs) maxAbs = a
            }
            assertTrue("音效 ${item.id} 不应静音（maxAbs=$maxAbs）", maxAbs > 1500)
            assertTrue("音效 ${item.id} 首样本应平滑防爆音", abs(pcm[0].toInt()) < 200)
            assertTrue("音效 ${item.id} 尾样本应平滑防爆音", abs(pcm[pcm.lastIndex].toInt()) < 200)

            val wav = SfxSynthesizer.encodeWavBytes(pcm, 48_000)
            assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))

            val (file1, rel1) = SfxSynthesizer.ensureMaterializedInProject(projectDir, item.id)
            assertEquals("media/sfx_${item.id}.wav", rel1)
            assertTrue(file1.isFile)
            val mtime1 = file1.lastModified()
            val (file2, rel2) = SfxSynthesizer.ensureMaterializedInProject(projectDir, item.id)
            assertEquals(file1.absolutePath, file2.absolutePath)
            assertEquals(rel1, rel2)
            assertEquals(mtime1, file2.lastModified())

            val decoded = SfxSynthesizer.readWavPcm16Stereo(file1)
            assertNotNull("WAV 解码不应为空：${item.id}", decoded)
            assertEquals(48_000, decoded!!.first)
            assertEquals(pcm.size, decoded.second.size)
        }
    }
}
