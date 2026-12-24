package com.jkbms.monitor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level M, Versions 1..6).
 * Zero external dependencies — encodes up to 106 UTF-8 bytes (more than enough for
 * `jkbms://watch?code=...` deep links and 64-char pairing stream IDs).
 */
object QrEncoder {
    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val totalDataCodewords: Int,
        val eccPerBlock: Int,
        val blocksGroup1: Int,
        val dataPerBlock1: Int,
        val blocksGroup2: Int,
        val dataPerBlock2: Int,
        val alignmentCenters: IntArray,
    )

    // ECC Level M specs from ISO/IEC 18004 Table 9
    private val SPECS = listOf(
        VersionSpec(1, 21, 16, 10, 1, 16, 0, 0, intArrayOf()),
        VersionSpec(2, 25, 28, 16, 1, 28, 0, 0, intArrayOf(6, 18)),
        VersionSpec(3, 29, 44, 26, 1, 44, 0, 0, intArrayOf(6, 22)),
        VersionSpec(4, 33, 64, 18, 2, 32, 0, 0, intArrayOf(6, 26)),
        VersionSpec(5, 37, 86, 24, 2, 43, 0, 0, intArrayOf(6, 30)),
        VersionSpec(6, 41, 108, 16, 4, 27, 0, 0, intArrayOf(6, 34)),
    )

    // GF(256) with primitive polynomial 0x11D
    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfLog[x] = i
            x = x shl 1
            if (x >= 256) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            gfExp[i] = gfExp[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return gfExp[gfLog[a] + gfLog[b]]
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = gfExp[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsComputeEcc(data: IntArray, eccLen: Int): IntArray {
        val gen = rsGeneratorPoly(eccLen)
        val buf = IntArray(data.size + eccLen)
        data.copyInto(buf)
        for (i in data.indices) {
            val factor = buf[i]
            if (factor != 0) {
                for (j in 1 until gen.size) {
                    buf[i + j] = buf[i + j] xor gfMul(gen[j], factor)
                }
            }
        }
        return buf.copyOfRange(data.size, buf.size)
    }

    private fun bchFormatInfo(mask: Int): Int {
        // ECC Level M = 00
        val data = (0b00 shl 3) or mask
        var rem = data shl 10
        val poly = 0x537
        for (i in 14 downTo 10) {
            if ((rem and (1 shl i)) != 0) {
                rem = rem xor (poly shl (i - 10))
            }
        }
        return ((data shl 10) or rem) xor 0x5412
    }

    fun encode(text: String): Array<BooleanArray>? {
        val bytes = text.toByteArray(Charsets.UTF_8)
        // Byte mode header = 4 bits (0100) + 8 bits length (versions 1..9) + payload
        val neededBytes = (4 + 8 + bytes.size * 8 + 7) / 8
        val spec = SPECS.firstOrNull { it.totalDataCodewords >= neededBytes } ?: return null

        // Build bit buffer
        val bits = ArrayList<Int>(spec.totalDataCodewords * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add((value shr i) and 1)
            }
        }
        appendBits(0b0100, 4) // Byte mode
        appendBits(bytes.size, 8)
        for (b in bytes) appendBits(b.toInt() and 0xFF, 8)

        val capacityBits = spec.totalDataCodewords * 8
        val terminatorLen = minOf(4, capacityBits - bits.size)
        repeat(terminatorLen) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        val dataCodewords = IntArray(spec.totalDataCodewords)
        val byteCount = bits.size / 8
        for (i in 0 until byteCount) {
            var v = 0
            for (j in 0 until 8) v = (v shl 1) or bits[i * 8 + j]
            dataCodewords[i] = v
        }
        val pad = intArrayOf(0xEC, 0x11)
        for (i in byteCount until spec.totalDataCodewords) {
            dataCodewords[i] = pad[(i - byteCount) % 2]
        }

        // Split into RS blocks & compute ECC
        val dataBlocks = ArrayList<IntArray>()
        val eccBlocks = ArrayList<IntArray>()
        var offset = 0
        repeat(spec.blocksGroup1) {
            val blk = dataCodewords.copyOfRange(offset, offset + spec.dataPerBlock1)
            offset += spec.dataPerBlock1
            dataBlocks.add(blk)
            eccBlocks.add(rsComputeEcc(blk, spec.eccPerBlock))
        }
        repeat(spec.blocksGroup2) {
            val blk = dataCodewords.copyOfRange(offset, offset + spec.dataPerBlock2)
            offset += spec.dataPerBlock2
            dataBlocks.add(blk)
            eccBlocks.add(rsComputeEcc(blk, spec.eccPerBlock))
        }

        // Interleave data codewords then ECC codewords
        val stream = ArrayList<Int>(spec.totalDataCodewords + eccBlocks.size * spec.eccPerBlock)
        val maxDataLen = dataBlocks.maxOf { it.size }
        for (i in 0 until maxDataLen) {
            for (blk in dataBlocks) {
                if (i < blk.size) stream.add(blk[i])
            }
        }
        for (i in 0 until spec.eccPerBlock) {
            for (blk in eccBlocks) {
                stream.add(blk[i])
            }
        }

        // Base function module matrix
        val n = spec.size
        val base = Array(n) { BooleanArray(n) }
        val isFunc = Array(n) { BooleanArray(n) }

        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until n && y in 0 until n) {
                base[y][x] = dark
                isFunc[y][x] = true
            }
        }

        fun drawFinder(ox: Int, oy: Int) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val x = ox + dx
                    val y = oy + dy
                    if (x !in 0 until n || y !in 0 until n) continue
                    val inBox = dx in 0..6 && dy in 0..6
                    val dark = inBox && (
                        dx == 0 || dx == 6 || dy == 0 || dy == 6 ||
                            (dx in 2..4 && dy in 2..4)
                        )
                    setFunc(x, y, dark)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(n - 7, 0)
        drawFinder(0, n - 7)

        // Timing patterns
        for (i in 8 until n - 8) {
            setFunc(i, 6, i % 2 == 0)
            setFunc(6, i, i % 2 == 0)
        }

        // Alignment patterns
        val c = spec.alignmentCenters
        for (cy in c) {
            for (cx in c) {
                if ((cx == 6 && cy == 6) || (cx == 6 && cy == n - 7) || (cx == n - 7 && cy == 6)) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dark = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1
                        setFunc(cx + dx, cy + dy, dark)
                    }
                }
            }
        }

        // Dark module
        setFunc(8, n - 8, true)

        // Reserve format info cells
        for (i in 0..8) {
            if (!isFunc[8][i]) setFunc(i, 8, false)
            if (!isFunc[i][8]) setFunc(8, i, false)
        }
        for (i in 0..7) {
            if (!isFunc[8][n - 1 - i]) setFunc(n - 1 - i, 8, false)
        }
        for (i in 0..6) {
            if (!isFunc[n - 1 - i][8]) setFunc(8, n - 1 - i, false)
        }

        // Place data bits in upward/downward zigzag columns
        val totalBits = stream.size * 8
        var bitIdx = 0
        var upward = true
        var rightCol = n - 1
        while (rightCol >= 1) {
            if (rightCol == 6) rightCol -= 1
            for (step in 0 until n) {
                val y = if (upward) n - 1 - step else step
                for (dx in 0..1) {
                    val x = rightCol - dx
                    if (!isFunc[y][x]) {
                        val dark = if (bitIdx < totalBits) {
                            val cw = stream[bitIdx ushr 3]
                            val bit = (cw ushr (7 - (bitIdx and 7))) and 1
                            bitIdx++
                            bit == 1
                        } else {
                            false
                        }
                        base[y][x] = dark
                    }
                }
            }
            upward = !upward
            rightCol -= 2
        }

        // Try all 8 masks and choose lowest penalty score
        var bestMatrix: Array<BooleanArray>? = null
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0 until 8) {
            val mat = Array(n) { y ->
                BooleanArray(n) { x ->
                    val v = base[y][x]
                    if (isFunc[y][x]) v
                    else {
                        val invert = when (mask) {
                            0 -> (y + x) % 2 == 0
                            1 -> y % 2 == 0
                            2 -> x % 3 == 0
                            3 -> (y + x) % 3 == 0
                            4 -> (y / 2 + x / 3) % 2 == 0
                            5 -> (y * x) % 2 + (y * x) % 3 == 0
                            6 -> ((y * x) % 2 + (y * x) % 3) % 2 == 0
                            else -> ((y + x) % 2 + (y * x) % 3) % 2 == 0
                        }
                        if (invert) !v else v
                    }
                }
            }
            applyFormatBits(mat, n, bchFormatInfo(mask))
            val p = computePenalty(mat, n)
            if (p < bestPenalty) {
                bestPenalty = p
                bestMatrix = mat
            }
        }
        return bestMatrix
    }

    private fun applyFormatBits(mat: Array<BooleanArray>, n: Int, formatBits: Int) {
        for (i in 0..5) mat[i][8] = ((formatBits shr i) and 1) == 1
        mat[7][8] = ((formatBits shr 6) and 1) == 1
        mat[8][8] = ((formatBits shr 7) and 1) == 1
        mat[8][7] = ((formatBits shr 8) and 1) == 1
        for (i in 9..14) mat[8][14 - i] = ((formatBits shr i) and 1) == 1

        for (i in 0..7) mat[8][n - 1 - i] = ((formatBits shr i) and 1) == 1
        for (i in 8..14) mat[n - 15 + i][8] = ((formatBits shr i) and 1) == 1
        mat[n - 8][8] = true
    }

    private fun computePenalty(mat: Array<BooleanArray>, n: Int): Int {
        var score = 0
        // Rule 1: Runs of >= 5 same color in rows and cols
        for (y in 0 until n) {
            var run = 1
            for (x in 1 until n) {
                if (mat[y][x] == mat[y][x - 1]) {
                    run++
                } else {
                    if (run >= 5) score += 3 + (run - 5)
                    run = 1
                }
            }
            if (run >= 5) score += 3 + (run - 5)
        }
        for (x in 0 until n) {
            var run = 1
            for (y in 1 until n) {
                if (mat[y][x] == mat[y - 1][x]) {
                    run++
                } else {
                    if (run >= 5) score += 3 + (run - 5)
                    run = 1
                }
            }
            if (run >= 5) score += 3 + (run - 5)
        }
        // Rule 2: 2x2 solid blocks
        for (y in 0 until n - 1) {
            for (x in 0 until n - 1) {
                val c = mat[y][x]
                if (c == mat[y][x + 1] && c == mat[y + 1][x] && c == mat[y + 1][x + 1]) {
                    score += 3
                }
            }
        }
        // Rule 3: Finder-like 1:1:3:1:1 patterns
        fun hasFinderPattern(line: BooleanArray): Int {
            var hits = 0
            for (i in 0..n - 11) {
                val p1 = line[i] && !line[i + 1] && line[i + 2] && line[i + 3] && line[i + 4] &&
                    !line[i + 5] && line[i + 6] && !line[i + 7] && !line[i + 8] && !line[i + 9] && !line[i + 10]
                val p2 = !line[i] && !line[i + 1] && !line[i + 2] && !line[i + 3] && line[i + 4] &&
                    !line[i + 5] && line[i + 6] && line[i + 7] && line[i + 8] && !line[i + 9] && line[i + 10]
                if (p1 || p2) hits += 40
            }
            return hits
        }
        for (y in 0 until n) score += hasFinderPattern(mat[y])
        val col = BooleanArray(n)
        for (x in 0 until n) {
            for (y in 0 until n) col[y] = mat[y][x]
            score += hasFinderPattern(col)
        }
        // Rule 4: Dark/light balance
        var darkCount = 0
        for (y in 0 until n) for (x in 0 until n) if (mat[y][x]) darkCount++
        val total = n * n
        val pct = (darkCount * 100) / total
        val diff = kotlin.math.abs(pct - 50)
        score += (diff / 5) * 10
        return score
    }
}

@Composable
fun QrCodeBox(
    payload: String,
    size: Dp = 172.dp,
) {
    val matrix = remember(payload) { QrEncoder.encode(payload) }
    if (matrix != null) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White)
                .padding(10.dp),
        ) {
            Canvas(modifier = Modifier.size(size)) {
                val n = matrix.size
                val quiet = 4
                val totalModules = n + quiet * 2
                val cell = this.size.width / totalModules
                for (y in 0 until n) {
                    for (x in 0 until n) {
                        if (matrix[y][x]) {
                            drawRect(
                                color = Color(0xFF060A12),
                                topLeft = Offset((x + quiet) * cell, (y + quiet) * cell),
                                size = Size(cell + 0.4f, cell + 0.4f),
                            )
                        }
                    }
                }
            }
        }
    }
}
