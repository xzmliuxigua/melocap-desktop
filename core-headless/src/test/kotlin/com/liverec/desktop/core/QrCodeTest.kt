package com.liverec.desktop.core

import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeTest {

    @Test
    fun testGenerateQrCodeBasic() {
        val content = "https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=test12345"
        val matrix = QrCode.encode(content)

        // 矩阵必须是正方形且宽度至少大于 21（Version 1 以上）
        assertTrue("QR matrix size must be >= 21", matrix.size >= 21)

        // 验证左上角寻像图形（Position Pattern 7x7 外框是黑色，即 true）
        assertTrue("Top-left finder pattern corner must be dark", matrix[0, 0])
        assertTrue("Top-left finder pattern corner must be dark", matrix[0, 6])
        assertTrue("Top-left finder pattern corner must be dark", matrix[6, 0])
        assertTrue("Top-left finder pattern corner must be dark", matrix[6, 6])

        // 寻像图形中心 (3, 3) 必须是黑色
        assertTrue("Finder pattern center must be dark", matrix[3, 3])
    }

    @Test
    fun testShortContent() {
        val matrix = QrCode.encode("LIVE-REC-PC")
        assertTrue("Matrix size must be positive", matrix.size >= 21)
    }
}
