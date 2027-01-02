package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs

class LutAndAudioEnhanceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `all 8 built-in presets generate valid 3D LUTs with trilinear linearity and cube round-trip`() {
        assertEquals(8, LutPresets.all.size)
        val idLut = LutPresets.identityLut(9)
        val idSample = LutPresets.sampleTrilinear(idLut, 0.25f, 0.55f, 0.80f, intensity = 1f)
        assertEquals(0.25f, idSample[0], 1e-4f)
        assertEquals(0.55f, idSample[1], 1e-4f)
        assertEquals(0.80f, idSample[2], 1e-4f)

        for (preset in LutPresets.all) {
            val lut = LutPresets.generatePresetLut(preset.id, size = 9)
            assertNotNull(lut)
            // 验证预设确实改变了色彩且通道全部位于 [0, 1]
            var diffSum = 0f
            for (v in lut!!.rgb) {
                assertTrue(v in 0f..1f)
            }
            val s1 = LutPresets.sampleTrilinear(lut, 0.35f, 0.50f, 0.65f, intensity = 1f)
            val sHalf = LutPresets.sampleTrilinear(lut, 0.35f, 0.50f, 0.65f, intensity = 0.5f)
            val blendedLut = LutPresets.blendWithIdentity(lut, 0.5f)
            val sBlended = LutPresets.sampleTrilinear(blendedLut, 0.35f, 0.50f, 0.65f, intensity = 1f)
            for (c in 0..2) {
                diffSum += abs(s1[c] - floatArrayOf(0.35f, 0.50f, 0.65f)[c])
                assertEquals("线性混合应等价于强度三线性插值", sHalf[c], sBlended[c], 1e-3f)
            }
            assertTrue("预设 ${preset.id} 应对中灰产生明显色彩风格变化", diffSum > 0.02f)
        }

        // .cube 往返读写
        val cubeFile = tempFolder.newFile("kodak.cube")
        val kodak = LutPresets.generatePresetLut("film_kodak", size = 9)!!
        LutPresets.writeCubeFile(kodak, cubeFile, intensity = 0.7f)
        val parsed = LutPresets.parseCubeFile(cubeFile)
        assertNotNull(parsed)
        assertEquals(9, parsed!!.size)
        val expected = LutPresets.sampleTrilinear(kodak, 0.4f, 0.6f, 0.2f, intensity = 0.7f)
        val actual = LutPresets.sampleTrilinear(parsed, 0.4f, 0.6f, 0.2f, intensity = 1.0f)
        for (c in 0..2) {
            assertEquals(expected[c], actual[c], 1e-3f)
        }

        // Skia LUT 纹理尺寸与 SkSL 着色器滤镜构建
        val (texW, texBytes) = LutPresets.buildSkiaLutTextureBytes(kodak)
        assertEquals(81, texW)
        assertEquals(81 * 9 * 4, texBytes.size)
        assertTrue("Skia 运行时应支持 3D LUT SkSL 着色器", LutPresets.isSkiaLutSupported())
        val imgFilter = LutPresets.createSkiaLutImageFilter(kodak, 0.8f)
        assertNotNull("应成功创建 Skia 3D LUT ImageFilter", imgFilter)
        imgFilter?.close()
    }

    @Test
    fun `audio enhance filters align export vs live preview and append 48kHz resample after loudnorm`() {
        val enhance = ClipAudioEnhance(
            denoise = VocalDenoiseLevel.MEDIUM,
            vocalEnhance = true,
            loudness = LoudnessTarget.LUFS_14,
        )
        val exportSteps = AudioEnhanceFilters.buildExportFilterSteps(enhance)
        val previewSteps = AudioEnhanceFilters.buildLivePreviewFilterSteps(enhance)

        assertTrue(exportSteps.any { it.startsWith("afftdn=") })
        assertTrue(exportSteps.any { it.startsWith("acompressor=") })
        val loudnormIdx = exportSteps.indexOfFirst { it.startsWith("loudnorm=I=-14") }
        assertTrue("导出链应包含 loudnorm=-14", loudnormIdx >= 0)
        assertEquals("loudnorm 后必须立刻接 aresample=48000 防 192kHz 升频错位", "aresample=48000", exportSteps[loudnormIdx + 1])
        assertTrue(exportSteps[loudnormIdx + 2].startsWith("aformat="))

        // 实时预览降噪与人声增强一致，响度用低延迟 dynaudnorm 代理
        assertTrue(previewSteps.any { it.startsWith("afftdn=") })
        assertTrue(previewSteps.any { it.startsWith("dynaudnorm=") })
        assertTrue(AudioEnhanceFilters.buildMpvLavfiSpec(enhance).contains("dynaudnorm="))

        val encoded = encodeAudioEnhance(enhance)
        assertNotNull(encoded)
        assertEquals(enhance, decodeAudioEnhance(encoded))
    }
}
