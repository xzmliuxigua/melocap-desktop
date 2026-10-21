package com.liverec.desktop.platform.huya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class HuyaAntiCodeTest {

    @Test
    fun testRotl64BitwiseShift() {
        // 验证 64 位整数循环移位
        val original = 1234567890L
        val rotated = rotl64(original)
        assertTrue(rotated != 0L)

        // 验证高 32 位被正确保留且低 32 位循环移 8 位
        val low = original and 0xFFFFFFFFL
        val expectedLow = ((low shl 8) or (low shr 24)) and 0xFFFFFFFFL
        assertEquals(expectedLow, rotated and 0xFFFFFFFFL)
    }

    @Test
    fun testAnticodeSecretPrefixDecoding() {
        // 构造 base64 编码的 "token123_randomSuffix"
        val raw = "token123_randomSuffix"
        val encoded = java.util.Base64.getEncoder().encodeToString(raw.toByteArray())
        val prefix = anticodeSecretPrefix(encoded)
        assertEquals("token123", prefix)
    }

    @Test
    fun testBuildAnticodeQuery() {
        // 构造合法的原始 Huya FLV URL 带查询参数
        val fmRaw = java.util.Base64.getEncoder().encodeToString("secretKey_extraSuffix".toByteArray())
        val encodedFm = URLEncoder.encode(fmRaw, "UTF-8")
        val nowMillis = 1700000000000L
        val wsTimeHex = ((nowMillis / 1000) + 7200).toString(16)

        val originalUrl = "https://tx.flv.huya.com/src/123456789.flv?wsTime=$wsTimeHex&ctype=huya_live&t=102&fs=bgct&fm=$encodedFm"
        val presenterUid = 99887766L

        val query = buildAnticodeQuery(originalUrl, presenterUid, nowMillis)
        assertNotNull("Signed query must not be null", query)

        assertTrue(query!!.contains("wsSecret="))
        assertTrue(query.contains("wsTime="))
        assertTrue(query.contains("seqid="))
        assertTrue(query.contains("ctype=huya_live"))
        assertTrue(query.contains("t=102"))
        assertTrue(query.contains("u="))
    }
}
