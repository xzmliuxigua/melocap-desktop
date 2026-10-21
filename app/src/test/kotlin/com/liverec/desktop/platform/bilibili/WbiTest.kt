package com.liverec.desktop.platform.bilibili

import com.liverec.desktop.danmaku.bilibili.Wbi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WbiTest {

    @Test
    fun testWbiMixinKeyComputation() {
        // 标准测试 key 对（各 32 位十六进制字符串）
        val imgKey = "653657f524a547ac981ded72ea1727bc"
        val subKey = "897c9b813b2849d4bc5a3d7636e1c944"

        val mixin = Wbi.mixinKey(imgKey, subKey)
        assertEquals(32, mixin.length)
        // 验证计算结果确定性
        val mixin2 = Wbi.mixinKey(imgKey, subKey)
        assertEquals(mixin, mixin2)
    }

    @Test
    fun testWbiSignedQuery() {
        val imgKey = "653657f524a547ac981ded72ea1727bc"
        val subKey = "897c9b813b2849d4bc5a3d7636e1c944"
        val params = mapOf(
            "id" to "21452505",
            "type" to "live",
        )
        val wts = 1700000000L

        val signed = Wbi.signedQuery(params, imgKey, subKey, wts)

        assertTrue(signed.contains("id=21452505"))
        assertTrue(signed.contains("type=live"))
        assertTrue(signed.contains("wts=1700000000"))
        assertTrue(signed.contains("w_rid="))

        // w_rid 必须是 32 位 MD5 十六进制字符串
        val wRid = signed.substringAfter("w_rid=")
        assertEquals(32, wRid.length)
        assertTrue(wRid.all { it.isDigit() || it in 'a'..'f' })
    }
}
