package com.xjb.linti.data.lanweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class QrCodeEncoderTest {

    // ISO/IEC 18004 Table C.1 format bits for ECC Level M (0b00), masks 0..7
    private val eccMFormatTable = intArrayOf(
        0x5412,
        0x5125,
        0x5E7C,
        0x5B4B,
        0x45F9,
        0x40CE,
        0x4F97,
        0x4AA0,
    )

    private data class VersionLayout(
        val version: Int,
        val totalDataCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val numBlocks: Int,
    ) {
        val size: Int get() = 17 + 4 * version
        val dataPerBlock: Int get() = totalDataCodewords / numBlocks
    }

    private val layouts = listOf(
        VersionLayout(1, 16, 10, 1),
        VersionLayout(2, 28, 16, 1),
        VersionLayout(3, 44, 26, 1),
        VersionLayout(4, 64, 18, 2),
        VersionLayout(5, 86, 24, 2),
        VersionLayout(6, 108, 16, 4),
    )

    @Test
    fun selectsExpectedVersionSizesForVersions1Through6() {
        val samples = listOf(
            "a".repeat(14) to 21,
            "a".repeat(15) to 25,
            "a".repeat(26) to 25,
            "a".repeat(27) to 29,
            "a".repeat(42) to 29,
            "a".repeat(43) to 33,
            "a".repeat(62) to 33,
            "a".repeat(63) to 37,
            "a".repeat(84) to 37,
            "a".repeat(85) to 41,
            "a".repeat(106) to 41,
        )
        for ((text, expectedSize) in samples) {
            val matrix = QrCodeEncoder.encode(text)
            assertEquals("Unexpected size for length ${text.length}", expectedSize, matrix.size)
            assertEquals(expectedSize * expectedSize, matrix.modules.size)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPayloadExceedingVersion6MCapacity() {
        QrCodeEncoder.encode("x".repeat(107))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUtf8PayloadExceeding106Bytes() {
        // Each Chinese character is 3 bytes in UTF-8 -> 36 chars = 108 bytes
        QrCodeEncoder.encode("题".repeat(36))
    }

    @Test
    fun structuralPatternsAndFormatBitsAreValidForAllVersions() {
        val inputs = listOf(
            "hi",
            "http://10.0.0.1:8088",
            "http://192.168.1.5:8088/auth/qr?t=1234",
            "http://192.168.1.5:8088/auth/qr?t=0123456789abcdef01234567",
            "http://192.168.100.123:8088/auth/qr?t=0123456789abcdef0123456789abcdef",
            "x".repeat(106),
        )
        for ((idx, text) in inputs.withIndex()) {
            val matrix = QrCodeEncoder.encode(text)
            val layout = layouts[idx]
            assertEquals(layout.size, matrix.size)

            verifyFinder(matrix, 3, 3)
            verifyFinder(matrix, matrix.size - 4, 3)
            verifyFinder(matrix, 3, matrix.size - 4)

            // Timing patterns
            for (i in 8 until matrix.size - 8) {
                assertEquals(i % 2 == 0, matrix.get(i, 6))
                assertEquals(i % 2 == 0, matrix.get(6, i))
            }

            // Always-dark module
            assertTrue(matrix.get(8, matrix.size - 8))

            // Alignment pattern for V2..V6
            if (layout.version >= 2) {
                val c = matrix.size - 7
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val expected = maxOf(abs(dx), abs(dy)) != 1
                        assertEquals(expected, matrix.get(c + dx, c + dy))
                    }
                }
            }

            // Format copies match and are valid ECC-M codewords
            val fmt1 = readFormatCopy1(matrix)
            val fmt2 = readFormatCopy2(matrix)
            assertEquals(fmt1, fmt2)
            assertTrue("Format bits 0x${fmt1.toString(16)} not in ECC-M table", eccMFormatTable.contains(fmt1))
        }
    }

    @Test
    fun roundTripsEncodedPayloadAndValidatesReedSolomonAcrossAllVersions() {
        val inputs = listOf(
            "OK",
            "http://192.168.1.2:8088",
            "http://192.168.1.5:8088/auth/qr?t=abcdef01",
            "http://192.168.1.5:8088/auth/qr?t=0123456789abcdef0123456789",
            "http://192.168.100.123:8088/auth/qr?t=0123456789abcdef0123456789abcdef",
            "临题局域网:" + "0123456789abcdef".repeat(5),
        )
        for (text in inputs) {
            val matrix = QrCodeEncoder.encode(text)
            val decoded = decodeMatrix(matrix)
            assertEquals("Round-trip mismatch for '$text'", text, decoded)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun getRejectsOutOfBoundsCoordinates() {
        val matrix = QrCodeEncoder.encode("test")
        assertFalse(matrix.get(matrix.size, 0))
    }

    private fun verifyFinder(matrix: QrMatrix, cx: Int, cy: Int) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val x = cx + dx
                val y = cy + dy
                if (x !in 0 until matrix.size || y !in 0 until matrix.size) continue
                val dist = maxOf(abs(dx), abs(dy))
                val expectedDark = dist != 2 && dist != 4
                assertEquals("Finder mismatch at ($x,$y)", expectedDark, matrix.get(x, y))
            }
        }
    }

    private fun readFormatCopy1(matrix: QrMatrix): Int {
        var bits = 0
        for (i in 0..5) {
            if (matrix.get(8, i)) bits = bits or (1 shl i)
        }
        if (matrix.get(8, 7)) bits = bits or (1 shl 6)
        if (matrix.get(8, 8)) bits = bits or (1 shl 7)
        if (matrix.get(7, 8)) bits = bits or (1 shl 8)
        for (i in 9..14) {
            if (matrix.get(14 - i, 8)) bits = bits or (1 shl i)
        }
        return bits
    }

    private fun readFormatCopy2(matrix: QrMatrix): Int {
        var bits = 0
        val s = matrix.size
        for (i in 0..7) {
            if (matrix.get(s - 1 - i, 8)) bits = bits or (1 shl i)
        }
        for (i in 8..14) {
            if (matrix.get(8, s - 15 + i)) bits = bits or (1 shl i)
        }
        return bits
    }

    private fun decodeMatrix(matrix: QrMatrix): String {
        val layout = layouts.first { it.size == matrix.size }
        val fmt = readFormatCopy1(matrix)
        val mask = eccMFormatTable.indexOf(fmt)
        assertTrue("Invalid format mask", mask in 0..7)

        val isFunction = buildFunctionMask(layout.version, matrix.size)
        val bits = ArrayList<Boolean>()
        var right = matrix.size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until matrix.size) {
                for (j in 0 until 2) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) matrix.size - 1 - vert else vert
                    if (!isFunction[y * matrix.size + x]) {
                        val raw = matrix.get(x, y)
                        val masked = raw xor isMasked(mask, x, y)
                        bits.add(masked)
                    }
                }
            }
            right -= 2
        }

        val totalCodewords = layout.numBlocks * (layout.dataPerBlock + layout.ecCodewordsPerBlock)
        val rawCodewords = ByteArray(totalCodewords) { idx ->
            var v = 0
            for (b in 0 until 8) {
                v = (v shl 1) or if (bits[idx * 8 + b]) 1 else 0
            }
            v.toByte()
        }

        // De-interleave data and EC blocks
        val dataBlocks = Array(layout.numBlocks) { ByteArray(layout.dataPerBlock) }
        val ecBlocks = Array(layout.numBlocks) { ByteArray(layout.ecCodewordsPerBlock) }
        var pos = 0
        for (i in 0 until layout.dataPerBlock) {
            for (b in 0 until layout.numBlocks) {
                dataBlocks[b][i] = rawCodewords[pos++]
            }
        }
        for (i in 0 until layout.ecCodewordsPerBlock) {
            for (b in 0 until layout.numBlocks) {
                ecBlocks[b][i] = rawCodewords[pos++]
            }
        }

        // Verify Reed-Solomon syndromes == 0 for every block
        for (b in 0 until layout.numBlocks) {
            val codeword = ByteArray(layout.dataPerBlock + layout.ecCodewordsPerBlock)
            System.arraycopy(dataBlocks[b], 0, codeword, 0, layout.dataPerBlock)
            System.arraycopy(ecBlocks[b], 0, codeword, layout.dataPerBlock, layout.ecCodewordsPerBlock)
            var root = 1
            for (s in 0 until layout.ecCodewordsPerBlock) {
                var acc = 0
                for (byte in codeword) {
                    acc = gfMultiply(acc, root) xor (byte.toInt() and 0xFF)
                }
                assertEquals("RS syndrome $s non-zero in block $b", 0, acc)
                root = gfMultiply(root, 0x02)
            }
        }

        // Concatenate data blocks and decode Byte mode
        val dataBytes = ByteArray(layout.totalDataCodewords)
        var dPos = 0
        for (b in 0 until layout.numBlocks) {
            System.arraycopy(dataBlocks[b], 0, dataBytes, dPos, layout.dataPerBlock)
            dPos += layout.dataPerBlock
        }

        var bitCursor = 0
        fun readBits(count: Int): Int {
            var v = 0
            repeat(count) {
                val byteIdx = bitCursor / 8
                val bitIdx = 7 - (bitCursor % 8)
                v = (v shl 1) or (((dataBytes[byteIdx].toInt() and 0xFF) ushr bitIdx) and 1)
                bitCursor++
            }
            return v
        }

        assertEquals("Expected byte mode 0100", 0b0100, readBits(4))
        val byteLen = readBits(8)
        val payload = ByteArray(byteLen) { readBits(8).toByte() }
        return payload.toString(Charsets.UTF_8)
    }

    private fun buildFunctionMask(version: Int, size: Int): BooleanArray {
        val f = BooleanArray(size * size)
        fun mark(x: Int, y: Int) {
            f[y * size + x] = true
        }
        for (i in 0 until size) {
            mark(6, i)
            mark(i, 6)
        }
        fun markFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val x = cx + dx
                    val y = cy + dy
                    if (x in 0 until size && y in 0 until size) mark(x, y)
                }
            }
        }
        markFinder(3, 3)
        markFinder(size - 4, 3)
        markFinder(3, size - 4)
        if (version >= 2) {
            val c = size - 7
            for (dy in -2..2) {
                for (dx in -2..2) mark(c + dx, c + dy)
            }
        }
        for (i in 0..5) {
            mark(8, i)
            mark(i, 8)
        }
        mark(8, 7)
        mark(8, 8)
        mark(7, 8)
        for (i in 0..7) mark(size - 1 - i, 8)
        for (i in 8..14) mark(8, size - 15 + i)
        mark(8, size - 8)
        return f
    }

    private fun isMasked(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> ((y / 2) + (x / 3)) % 2 == 0
        5 -> ((x * y) % 2) + ((x * y) % 3) == 0
        6 -> (((x * y) % 2) + ((x * y) % 3)) % 2 == 0
        7 -> (((x + y) % 2) + ((x * y) % 3)) % 2 == 0
        else -> false
    }

    private fun gfMultiply(x: Int, y: Int): Int {
        var result = 0
        for (i in 7 downTo 0) {
            result = (result shl 1) xor ((result ushr 7) * 0x11D)
            result = result xor (((y ushr i) and 1) * x)
        }
        return result and 0xFF
    }
}
