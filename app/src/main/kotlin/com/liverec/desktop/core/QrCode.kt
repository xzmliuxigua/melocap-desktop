package com.liverec.desktop.core

import kotlin.math.abs

/**
 * 一个二维码的点阵。
 */
class QrMatrix(val size: Int, private val modules: BooleanArray) {
    /** `true` 表示黑点。 */
    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

/**
 * QR 编码器：纯 Kotlin 实现，零第三方依赖。
 */
object QrCode {

    const val MIN_VERSION = 1
    const val MAX_VERSION = 10

    private val DATA_CODEWORDS = intArrayOf(0, 16, 28, 44, 64, 86, 108, 124, 154, 182, 216)

    private val ECC_BLOCKS = arrayOf(
        intArrayOf(0, 0, 0, 0, 0),
        intArrayOf(10, 1, 16, 0, 0),
        intArrayOf(16, 1, 28, 0, 0),
        intArrayOf(26, 1, 44, 0, 0),
        intArrayOf(18, 2, 32, 0, 0),
        intArrayOf(24, 2, 43, 0, 0),
        intArrayOf(16, 4, 27, 0, 0),
        intArrayOf(18, 4, 31, 0, 0),
        intArrayOf(22, 2, 38, 2, 39),
        intArrayOf(22, 3, 36, 2, 37),
        intArrayOf(26, 4, 43, 1, 44),
    )

    private val ALIGNMENT = arrayOf(
        intArrayOf(),
        intArrayOf(),
        intArrayOf(6, 18),
        intArrayOf(6, 22),
        intArrayOf(6, 26),
        intArrayOf(6, 30),
        intArrayOf(6, 34),
        intArrayOf(6, 22, 38),
        intArrayOf(6, 24, 42),
        intArrayOf(6, 26, 46),
        intArrayOf(6, 28, 50),
    )

    fun capacityBytes(version: Int): Int {
        require(version in MIN_VERSION..MAX_VERSION) { "版本越界：$version" }
        val headerBits = if (version <= 9) 12 else 20
        return (DATA_CODEWORDS[version] * 8 - headerBits) / 8
    }

    fun versionFor(byteCount: Int): Int {
        for (v in MIN_VERSION..MAX_VERSION) {
            if (byteCount <= capacityBytes(v)) return v
        }
        throw IllegalArgumentException("内容太长：$byteCount 字节，M 档最多 ${capacityBytes(MAX_VERSION)} 字节")
    }

    fun encode(text: String, mask: Int? = null): QrMatrix {
        require(mask == null || mask in 0..7) { "掩码只能是 0~7，收到 $mask" }

        val data = text.toByteArray(Charsets.UTF_8)
        val version = versionFor(data.size)
        val size = version * 4 + 17
        val codewords = interleave(withPadding(data, version), version)

        if (mask != null) return build(version, size, codewords, mask)

        var best: QrMatrix? = null
        var bestScore = Int.MAX_VALUE
        for (candidate in 0..7) {
            val matrix = build(version, size, codewords, candidate)
            val score = penalty(matrix, size)
            if (score < bestScore) {
                bestScore = score
                best = matrix
            }
        }
        return best!!
    }

    private fun withPadding(data: ByteArray, version: Int): IntArray {
        val capacity = DATA_CODEWORDS[version]
        val countBits = if (version <= 9) 8 else 16

        val bits = BooleanArray(capacity * 8)
        var at = 0

        fun put(value: Int, width: Int) {
            for (i in width - 1 downTo 0) {
                bits[at++] = (value ushr i) and 1 == 1
            }
        }

        put(0b0100, 4)
        put(data.size, countBits)
        data.forEach { put(it.toInt() and 0xFF, 8) }

        repeat(minOf(4, capacity * 8 - at)) { bits[at++] = false }
        while (at % 8 != 0) bits[at++] = false

        val out = IntArray(capacity)
        for (i in out.indices) {
            var value = 0
            for (b in 0 until 8) if (bits[i * 8 + b]) value = value or (1 shl (7 - b))
            out[i] = if (i * 8 < at) value else if ((i - at / 8) % 2 == 0) 0xEC else 0x11
        }
        return out
    }

    private fun interleave(data: IntArray, version: Int): IntArray {
        val spec = ECC_BLOCKS[version]
        val ecLen = spec[0]
        val g1Count = spec[1]
        val g1Len = spec[2]
        val g2Count = spec[3]
        val g2Len = spec[4]

        val blocks = ArrayList<IntArray>(g1Count + g2Count)
        var at = 0
        repeat(g1Count) {
            blocks += data.copyOfRange(at, at + g1Len)
            at += g1Len
        }
        repeat(g2Count) {
            blocks += data.copyOfRange(at, at + g2Len)
            at += g2Len
        }

        val divisor = rsDivisor(ecLen)
        val ecc = blocks.map { rsRemainder(it, divisor) }

        val out = ArrayList<Int>(data.size + ecLen * blocks.size)
        val maxData = blocks.maxOf { it.size }
        for (i in 0 until maxData) {
            blocks.forEach { if (i < it.size) out += it[i] }
        }
        for (i in 0 until ecLen) {
            ecc.forEach { out += it[i] }
        }
        return out.toIntArray()
    }

    private val EXP = IntArray(512)
    private val LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            EXP[i] = x
            LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) EXP[i] = EXP[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

    private fun rsDivisor(degree: Int): IntArray {
        val result = IntArray(degree)
        result[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in 0 until degree) {
                result[j] = gfMul(result[j], root)
                if (j + 1 < degree) result[j] = result[j] xor result[j + 1]
            }
            root = gfMul(root, 0x02)
        }
        return result
    }

    private fun rsRemainder(data: IntArray, divisor: IntArray): IntArray {
        val result = IntArray(divisor.size)
        for (b in data) {
            val factor = b xor result[0]
            System.arraycopy(result, 1, result, 0, result.size - 1)
            result[result.size - 1] = 0
            for (i in result.indices) result[i] = result[i] xor gfMul(divisor[i], factor)
        }
        return result
    }

    private fun build(version: Int, size: Int, codewords: IntArray, mask: Int): QrMatrix {
        val modules = BooleanArray(size * size)
        val reserved = BooleanArray(size * size)

        fun set(x: Int, y: Int, dark: Boolean) {
            if (x < 0 || y < 0 || x >= size || y >= size) return
            modules[y * size + x] = dark
            reserved[y * size + x] = true
        }

        fun finder(cx: Int, cy: Int) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val inRing = dx in 0..6 && dy in 0..6
                    val dark = inRing && (
                        dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx in 2..4 && dy in 2..4)
                    )
                    set(cx + dx, cy + dy, dark)
                }
            }
        }
        finder(0, 0)
        finder(size - 7, 0)
        finder(0, size - 7)

        for (i in 8 until size - 8) {
            set(i, 6, i % 2 == 0)
            set(6, i, i % 2 == 0)
        }

        val centers = ALIGNMENT[version]
        for (cy in centers) {
            for (cx in centers) {
                val overlapsFinder = (cx == 6 && cy == 6) ||
                    (cx == 6 && cy == size - 7) ||
                    (cx == size - 7 && cy == 6)
                if (overlapsFinder) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        set(cx + dx, cy + dy, maxOf(abs(dx), abs(dy)) != 1)
                    }
                }
            }
        }

        drawFormatBits(size, mask = 0, set = ::set)
        if (version >= 7) drawVersionBits(version, size, set = ::set)

        var index = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val upward = (right + 1) and 2 == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!reserved[y * size + x] && index < codewords.size * 8) {
                        val bit = (codewords[index ushr 3] ushr (7 - (index and 7))) and 1 == 1
                        modules[y * size + x] = bit
                        index++
                    }
                }
            }
            right -= 2
        }

        for (y in 0 until size) {
            for (x in 0 until size) {
                if (reserved[y * size + x]) continue
                if (maskAt(mask, x, y)) modules[y * size + x] = !modules[y * size + x]
            }
        }

        drawFormatBits(size, mask, set = ::set)
        return QrMatrix(size, modules)
    }

    private fun maskAt(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (y / 2 + x / 3) % 2 == 0
        5 -> x * y % 2 + x * y % 3 == 0
        6 -> (x * y % 2 + x * y % 3) % 2 == 0
        7 -> ((x + y) % 2 + x * y % 3) % 2 == 0
        else -> throw IllegalArgumentException("掩码越界：$mask")
    }

    private fun drawFormatBits(size: Int, mask: Int, set: (Int, Int, Boolean) -> Unit) {
        val data = (0b00 shl 3) or mask
        var rem = data
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        val bits = ((data shl 10) or rem) xor 0x5412

        fun bit(i: Int) = (bits ushr i) and 1 == 1

        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6))
        set(8, 8, bit(7))
        set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))

        for (i in 0..7) set(size - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, size - 15 + i, bit(i))

        set(8, size - 8, true)
    }

    private fun drawVersionBits(version: Int, size: Int, set: (Int, Int, Boolean) -> Unit) {
        var rem = version
        repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
        val bits = (version shl 12) or rem

        for (i in 0 until 18) {
            val bit = (bits ushr i) and 1 == 1
            val a = size - 11 + i % 3
            val b = i / 3
            set(a, b, bit)
            set(b, a, bit)
        }
    }

    private val FINDER_LIKE = arrayOf(
        booleanArrayOf(true, false, true, true, true, false, true, false, false, false, false),
        booleanArrayOf(false, false, false, false, true, false, true, true, true, false, true),
    )

    private fun penalty(m: QrMatrix, size: Int): Int {
        var score = 0
        for (i in 0 until size) {
            var run = 1
            for (j in 1 until size) {
                run = if (m[i, j] == m[i, j - 1]) run + 1 else 1
                if (run == 5) score += 3 else if (run > 5) score += 1
            }
            run = 1
            for (j in 1 until size) {
                run = if (m[j, i] == m[j - 1, i]) run + 1 else 1
                if (run == 5) score += 3 else if (run > 5) score += 1
            }

            for (start in 0..size - 11) {
                for (pattern in FINDER_LIKE) {
                    var hit = true
                    for (k in 0 until 11) {
                        if (m[start + k, i] != pattern[k]) {
                            hit = false
                            break
                        }
                    }
                    if (hit) score += 40
                }
                for (pattern in FINDER_LIKE) {
                    var hit = true
                    for (k in 0 until 11) {
                        if (m[i, start + k] != pattern[k]) {
                            hit = false
                            break
                        }
                    }
                    if (hit) score += 40
                }
            }
        }

        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = m[x, y]
                if (c == m[x + 1, y] && c == m[x, y + 1] && c == m[x + 1, y + 1]) score += 3
            }
        }

        var dark = 0
        for (y in 0 until size) for (x in 0 until size) if (m[x, y]) dark++
        val total = size * size
        val k = (abs(dark * 20 - total * 10) + total - 1) / total - 1
        score += k * 10

        return score
    }
}
