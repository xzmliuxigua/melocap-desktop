package com.liverec.desktop.danmaku.douyin

import java.security.MessageDigest
import kotlin.random.Random

/**
 * 抖音的 X-Bogus 签名。纯算法，不需要 JS 引擎。
 */
internal class DouyinSigner(private val rng: () -> Double = Random.Default::nextDouble) {

    private var bogusIndex = 0
    private var envcode = 0
    private var ubcode = 0

    fun xbogus(
        protocol: Int,
        reventFlag: Boolean,
        arg3: Int,
        inSalt: String?,
        dataBytes: ByteArray?,
    ): String {
        actionValid()

        val saltMd5 = md5((inSalt ?: "").toByteArray(Charsets.UTF_8))
        val data = dataBytes ?: md5("0".repeat(32).toByteArray(Charsets.UTF_8))

        val padString = (protocol shl 6) or
            ((if (reventFlag) 1 else 0) shl 5) or
            (((rng() * 100).toInt() and 1) shl 4)

        val u = IntArray(9)
        bogusIndex += 1
        u[0] = ((arg3 shl 6) or (bogusIndex and 0x3F)) and 0xFF

        u[1] = (envcode ushr 8) and 0xFF
        u[2] = envcode and 0xFF
        u[3] = ubcode

        val saltMd5Md5 = md5(saltMd5)
        u[4] = saltMd5Md5[14].toInt() and 0xFF
        u[5] = saltMd5Md5[15].toInt() and 0xFF

        val dataMd5 = md5(data)
        u[6] = dataMd5[14].toInt() and 0xFF
        u[7] = dataMd5[15].toInt() and 0xFF

        u[8] = (rng() * 255).toInt() and 0xFF

        val buf = ByteArray(10)
        var ieor = 0
        for (i in 0 until 9) {
            buf[i] = u[i].toByte()
            ieor = ieor xor u[i]
        }
        buf[9] = ieor.toByte()

        val randomKey = (rng() * 256).toInt() and 0xFF
        val crypted = rc4(byteArrayOf(randomKey.toByte()), buf)

        val out = ByteArray(2 + crypted.size)
        out[0] = padString.toByte()
        out[1] = randomKey.toByte()
        crypted.copyInto(out, 2)
        return dyBase64(out)
    }

    private fun actionValid() {
        var ub = 0
        repeat(8) { if (rng() >= 0.5) ub = ub or 1 }
        ubcode = ub and 0x81 and 0xFF
        envcode = 1
    }
}

internal fun danmakuParamString(roomId: String, userUniqueId: String): String =
    "live_id=1,aid=6383,version_code=180800,webcast_sdk_version=1.0.14-beta.0," +
        "room_id=$roomId,sub_room_id=,sub_channel_id=,did_rule=3," +
        "user_unique_id=$userUniqueId,device_platform=web,device_type=,ac=,identity=audience"

internal fun signDanmaku(
    roomId: String,
    userUniqueId: String,
    rng: () -> Double = Random.Default::nextDouble,
): String {
    val params = danmakuParamString(roomId, userUniqueId)
    return DouyinSigner(rng).xbogus(1, false, 0, null, md5(params.toByteArray(Charsets.UTF_8)))
}

private fun md5(bytes: ByteArray): ByteArray =
    MessageDigest.getInstance("MD5").digest(bytes)

internal fun rc4(key: ByteArray, data: ByteArray): ByteArray {
    val s = IntArray(256) { it }
    var j = 0
    for (i in 0 until 256) {
        j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
        val t = s[i]; s[i] = s[j]; s[j] = t
    }

    val out = ByteArray(data.size)
    var i = 0
    j = 0
    for (n in data.indices) {
        i = (i + 1) and 0xFF
        j = (j + s[i]) and 0xFF
        val t = s[i]; s[i] = s[j]; s[j] = t
        out[n] = (data[n].toInt() xor s[(s[i] + s[j]) and 0xFF]).toByte()
    }
    return out
}

private const val LETTER1 = "Dkdpgh4ZKsQB80/Mfvw36XI1R25+WUAlEi7NLboqYTOPuzmFjJnryx9HVGcaStCe="

internal fun dyBase64(
    bytes: ByteArray,
    table: String = LETTER1,
    pad: Char = '=',
): String {
    val out = StringBuilder((bytes.size + 2) / 3 * 4)
    var i = 0
    while (i < bytes.size) {
        val c1 = bytes[i].toInt() and 0xFF
        val hasC2 = i + 1 < bytes.size
        val hasC3 = i + 2 < bytes.size
        val c2 = if (hasC2) bytes[i + 1].toInt() and 0xFF else 0
        val c3 = if (hasC3) bytes[i + 2].toInt() and 0xFF else 0
        val combined = (c1 shl 16) or (c2 shl 8) or c3

        out.append(table[(combined ushr 18) and 0x3F])
        out.append(table[(combined ushr 12) and 0x3F])
        out.append(if (hasC2) table[(combined ushr 6) and 0x3F] else pad)
        out.append(if (hasC3) table[combined and 0x3F] else pad)
        i += 3
    }
    return out.toString()
}
