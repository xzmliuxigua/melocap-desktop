package com.liverec.desktop.danmaku.kuaishou

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 快手 protobuf wire-format 解码与编码测试。
 *
 * 遵循与 `DouyinPbTest` 一致的测试哲学：
 * 重心在于针对网络坏输入的防护（永不抛异常、停在原地、防御溢出）。
 */
class KuaishouPbTest {

    // ───────────────────────── 正常输入：编码与解码 ─────────────────────────

    @Test
    fun `varint 字段转一圈回来`() {
        assertEquals(8888L, parseMessage(pbVarint(1, 8888L)).num(1)!!)
    }

    @Test
    fun `varint 边界值都能原样回来`() {
        val boundaryValues = listOf(
            0L,
            1L,
            127L,
            128L,
            16383L,
            16384L,
            Int.MAX_VALUE.toLong(),
            Long.MAX_VALUE,
        )
        for (v in boundaryValues) {
            val actual = parseMessage(pbVarint(2, v)).num(2)
            assertNotNull("值 $v 解不出来", actual)
            assertEquals("值 $v 编解码不一致", v, actual!!)
        }
    }

    @Test
    fun `负数按无符号语义编码`() {
        for (v in listOf(-1L, -2L, Long.MIN_VALUE)) {
            val actual = parseMessage(pbVarint(1, v)).num(1)
            assertNotNull("值 $v 解不出来", actual)
            assertEquals("负数 $v 编解码不一致", v, actual!!)
        }
    }

    @Test
    fun `字符串字段转一圈回来 含非 BMP 字符`() {
        for (s in listOf("", "test", "快手老铁666", "火箭🚀", "双击点赞❤️")) {
            assertEquals("「$s」编解码不一致", s, parseMessage(pbStr(3, s)).str(3))
        }
    }

    @Test
    fun `嵌套消息解析`() {
        val inner = pbStr(1, "innerToken") + pbVarint(2, 42L)
        val outer = parseMessage(pbBytes(10, inner))
        val innerMsg = parseMessage(outer.bytes(10)!!)

        assertEquals("innerToken", innerMsg.str(1))
        assertEquals(42L, innerMsg.num(2))
    }

    @Test
    fun `同一字段号出现多次 all 全给`() {
        val msg = parseMessage(pbVarint(5, 100L) + pbVarint(5, 200L) + pbVarint(5, 300L))
        assertEquals(3, msg.all(5).size)
        assertEquals(100L, msg.num(5))
    }

    @Test
    fun `定长整数小端读取`() {
        val f32 = byteArrayOf(0x0D) + byteArrayOf(0x78, 0x56, 0x34, 0x12) // 字段 1 / wire 5, 0x12345678
        assertEquals(0x12345678L, parseMessage(f32).num(1)!!)

        val f64 = byteArrayOf(0x11) + byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8) // 字段 2 / wire 1
        assertEquals(0x0807060504030201L, parseMessage(f64).num(2)!!)
    }

    // ───────────────────────── 坏输入：一律不许抛出异常 ─────────────────────────

    @Test
    fun `空数组不报错`() {
        assertTrue(parseMessage(ByteArray(0)).isEmpty())
    }

    @Test
    fun `只有 tag 没有值 停在原地不抛`() {
        for (wire in listOf(PbWire.VARINT, PbWire.FIXED_64, PbWire.LEN, PbWire.FIXED_32)) {
            val bareTag = byteArrayOf(((3 shl 3) or wire).toByte())
            assertTrue(parseMessage(bareTag).isEmpty())
        }
    }

    @Test
    fun `截断的 varint 停在原地不抛`() {
        // 0x80 表示还有后续字节，但流已结束
        assertTrue(parseMessage(byteArrayOf(0x08, 0x80.toByte())).isEmpty())
    }

    @Test
    fun `声明长度越界不抛`() {
        val bytes = byteArrayOf(0x12, 120) + "short".toByteArray()
        assertTrue(parseMessage(bytes).isEmpty())
    }

    @Test
    fun `声明长度接近 Int 上限 判据防溢出`() {
        // 5 字节 varint 表示接近 Int.MAX_VALUE 的长度
        val bigLenVarint = byteArrayOf(0x12, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x07)
        assertTrue(parseMessage(bigLenVarint).isEmpty())
    }

    @Test
    fun `未知 wire type 优雅终止不抛`() {
        // wire type 7 未定义
        val badWire = byteArrayOf(((2 shl 3) or 7).toByte(), 0x01)
        assertTrue(parseMessage(badWire).isEmpty())
    }

    @Test
    fun `字段号 0 视为非法立即截断`() {
        val badField = byteArrayOf(0x00, 0x01)
        assertTrue(parseMessage(badField).isEmpty())
    }
}
