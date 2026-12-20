package com.xjb.linti.data.lanweb

import kotlin.math.abs

data class QrMatrix(
    val size: Int,
    val modules: BooleanArray,
) {
    fun get(x: Int, y: Int): Boolean {
        require(x in 0 until size && y in 0 until size) {
            "Coordinates ($x, $y) out of bounds for QR size $size"
        }
        return modules[y * size + x]
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrMatrix) return false
        return size == other.size && modules.contentEquals(other.modules)
    }

    override fun hashCode(): Int {
        var result = size
        result = 31 * result + modules.contentHashCode()
        return result
    }
}

object QrCodeEncoder {
    private data class VersionSpec(
        val version: Int,
        val totalDataCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val numBlocks: Int,
        val maxBytes: Int,
    ) {
        val size: Int get() = 17 + 4 * version
        val dataCodewordsPerBlock: Int get() = totalDataCodewords / numBlocks
    }

    // ISO/IEC 18004 Versions 1..6, Error Correction Level M (Byte mode)
    private val VERSION_SPECS = arrayOf(
        VersionSpec(version = 1, totalDataCodewords = 16, ecCodewordsPerBlock = 10, numBlocks = 1, maxBytes = 14),
        VersionSpec(version = 2, totalDataCodewords = 28, ecCodewordsPerBlock = 16, numBlocks = 1, maxBytes = 26),
        VersionSpec(version = 3, totalDataCodewords = 44, ecCodewordsPerBlock = 26, numBlocks = 1, maxBytes = 42),
        VersionSpec(version = 4, totalDataCodewords = 64, ecCodewordsPerBlock = 18, numBlocks = 2, maxBytes = 62),
        VersionSpec(version = 5, totalDataCodewords = 86, ecCodewordsPerBlock = 24, numBlocks = 2, maxBytes = 84),
        VersionSpec(version = 6, totalDataCodewords = 108, ecCodewordsPerBlock = 16, numBlocks = 4, maxBytes = 106),
    )

    private const val ECC_FORMAT_M = 0b00
    private const val FORMAT_MASK = 0x5412
    private const val FORMAT_GENERATOR = 0x537

    fun encode(text: String): QrMatrix {
        val payload = text.toByteArray(Charsets.UTF_8)
        val spec = VERSION_SPECS.firstOrNull { payload.size <= it.maxBytes }
            ?: throw IllegalArgumentException(
                "QR content length ${payload.size} bytes exceeds Version 6-M limit (${VERSION_SPECS.last().maxBytes} bytes)",
            )

        val dataCodewords = buildDataCodewords(payload, spec)
        val allCodewords = addEccAndInterleave(dataCodewords, spec)
        val bitStream = codewordsToBits(allCodewords)

        val size = spec.size
        val baseModules = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)
        drawFunctionPatterns(spec.version, size, baseModules, isFunction)
        placeDataBits(size, baseModules, isFunction, bitStream)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = BooleanArray(0)
        for (mask in 0..7) {
            val candidate = baseModules.copyOf()
            applyMask(size, candidate, isFunction, mask)
            drawFormatBits(size, candidate, mask)
            val penalty = computePenalty(size, candidate)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestModules = candidate
            }
        }
        // Keep bestMask referenced cleanly for debugging clarity
        check(bestMask in 0..7)
        return QrMatrix(size = size, modules = bestModules)
    }

    private fun buildDataCodewords(payload: ByteArray, spec: VersionSpec): ByteArray {
        val totalBits = spec.totalDataCodewords * 8
        val bits = ArrayList<Boolean>(totalBits)

        // Byte mode indicator: 0100
        appendBits(bits, 0b0100, 4)
        // Character count indicator (8 bits for versions 1..9)
        appendBits(bits, payload.size, 8)
        for (b in payload) {
            appendBits(bits, b.toInt() and 0xFF, 8)
        }

        // Terminator (up to 4 zero bits)
        val terminatorBits = minOf(4, totalBits - bits.size)
        appendBits(bits, 0, terminatorBits)

        // Byte boundary padding
        while (bits.size % 8 != 0) {
            bits.add(false)
        }

        // Alternating pad bytes 0xEC, 0x11
        var padByte = 0xEC
        while (bits.size < totalBits) {
            appendBits(bits, padByte, 8)
            padByte = if (padByte == 0xEC) 0x11 else 0xEC
        }

        return ByteArray(spec.totalDataCodewords) { index ->
            var value = 0
            for (bit in 0 until 8) {
                value = (value shl 1) or if (bits[index * 8 + bit]) 1 else 0
            }
            value.toByte()
        }
    }

    private fun appendBits(target: MutableList<Boolean>, value: Int, bitCount: Int) {
        for (i in bitCount - 1 downTo 0) {
            target.add(((value ushr i) and 1) != 0)
        }
    }

    private fun addEccAndInterleave(data: ByteArray, spec: VersionSpec): ByteArray {
        val blockLen = spec.dataCodewordsPerBlock
        val ecLen = spec.ecCodewordsPerBlock
        val divisor = reedSolomonDivisor(ecLen)

        val dataBlocks = Array(spec.numBlocks) { b ->
            data.copyOfRange(b * blockLen, (b + 1) * blockLen)
        }
        val ecBlocks = Array(spec.numBlocks) { b ->
            reedSolomonRemainder(dataBlocks[b], divisor)
        }

        val result = ByteArray(spec.numBlocks * (blockLen + ecLen))
        var pos = 0
        for (i in 0 until blockLen) {
            for (b in 0 until spec.numBlocks) {
                result[pos++] = dataBlocks[b][i]
            }
        }
        for (i in 0 until ecLen) {
            for (b in 0 until spec.numBlocks) {
                result[pos++] = ecBlocks[b][i]
            }
        }
        return result
    }

    private fun codewordsToBits(codewords: ByteArray): BooleanArray {
        val bits = BooleanArray(codewords.size * 8)
        for (i in codewords.indices) {
            val v = codewords[i].toInt() and 0xFF
            for (b in 0 until 8) {
                bits[i * 8 + b] = ((v ushr (7 - b)) and 1) != 0
            }
        }
        return bits
    }

    private fun reedSolomonDivisor(degree: Int): ByteArray {
        val result = ByteArray(degree)
        result[degree - 1] = 1
        var root = 1
        repeat(degree) {
            for (j in 0 until degree) {
                result[j] = gfMultiply(result[j].toInt() and 0xFF, root).toByte()
                if (j + 1 < degree) {
                    result[j] = (result[j].toInt() xor result[j + 1].toInt()).toByte()
                }
            }
            root = gfMultiply(root, 0x02)
        }
        return result
    }

    private fun reedSolomonRemainder(data: ByteArray, divisor: ByteArray): ByteArray {
        val result = ByteArray(divisor.size)
        for (b in data) {
            val factor = (b.toInt() xor result[0].toInt()) and 0xFF
            System.arraycopy(result, 1, result, 0, result.size - 1)
            result[result.size - 1] = 0
            for (i in divisor.indices) {
                result[i] = (
                    (result[i].toInt() and 0xFF) xor
                        gfMultiply(divisor[i].toInt() and 0xFF, factor)
                    ).toByte()
            }
        }
        return result
    }

    private fun gfMultiply(x: Int, y: Int): Int {
        var result = 0
        for (i in 7 downTo 0) {
            result = (result shl 1) xor ((result ushr 7) * 0x11D)
            result = result xor (((y ushr i) and 1) * x)
        }
        return result and 0xFF
    }

    private fun drawFunctionPatterns(
        version: Int,
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
    ) {
        // Timing patterns
        for (i in 0 until size) {
            setFunctionModule(size, modules, isFunction, 6, i, i % 2 == 0)
            setFunctionModule(size, modules, isFunction, i, 6, i % 2 == 0)
        }

        // Finder patterns + separators
        drawFinderPattern(size, modules, isFunction, 3, 3)
        drawFinderPattern(size, modules, isFunction, size - 4, 3)
        drawFinderPattern(size, modules, isFunction, 3, size - 4)

        // Single alignment pattern for versions 2..6 at (size - 7, size - 7)
        if (version >= 2) {
            drawAlignmentPattern(size, modules, isFunction, size - 7, size - 7)
        }

        // Reserve format info modules (drawn after masking)
        for (i in 0..5) {
            setFunctionModule(size, modules, isFunction, 8, i, false)
            setFunctionModule(size, modules, isFunction, i, 8, false)
        }
        setFunctionModule(size, modules, isFunction, 8, 7, false)
        setFunctionModule(size, modules, isFunction, 8, 8, false)
        setFunctionModule(size, modules, isFunction, 7, 8, false)
        for (i in 0..7) {
            setFunctionModule(size, modules, isFunction, size - 1 - i, 8, false)
        }
        for (i in 8..14) {
            setFunctionModule(size, modules, isFunction, 8, size - 15 + i, false)
        }

        // Always-dark module
        setFunctionModule(size, modules, isFunction, 8, size - 8, true)
    }

    private fun drawFinderPattern(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        centerX: Int,
        centerY: Int,
    ) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val x = centerX + dx
                val y = centerY + dy
                if (x !in 0 until size || y !in 0 until size) continue
                val dist = maxOf(abs(dx), abs(dy))
                val isDark = dist != 2 && dist != 4
                setFunctionModule(size, modules, isFunction, x, y, isDark)
            }
        }
    }

    private fun drawAlignmentPattern(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        centerX: Int,
        centerY: Int,
    ) {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val isDark = maxOf(abs(dx), abs(dy)) != 1
                setFunctionModule(size, modules, isFunction, centerX + dx, centerY + dy, isDark)
            }
        }
    }

    private fun setFunctionModule(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        x: Int,
        y: Int,
        isDark: Boolean,
    ) {
        val idx = y * size + x
        modules[idx] = isDark
        isFunction[idx] = true
    }

    private fun placeDataBits(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        dataBits: BooleanArray,
    ) {
        var bitIndex = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (j in 0 until 2) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    val idx = y * size + x
                    if (!isFunction[idx] && bitIndex < dataBits.size) {
                        modules[idx] = dataBits[bitIndex]
                        bitIndex++
                    }
                }
            }
            right -= 2
        }
    }

    private fun applyMask(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        mask: Int,
    ) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                if (isFunction[idx]) continue
                val invert = when (mask) {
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
                if (invert) {
                    modules[idx] = !modules[idx]
                }
            }
        }
    }

    private fun drawFormatBits(size: Int, modules: BooleanArray, mask: Int) {
        val data = (ECC_FORMAT_M shl 3) or mask
        var rem = data
        for (i in 0 until 10) {
            rem = (rem shl 1) xor ((rem ushr 9) * FORMAT_GENERATOR)
        }
        val bits = ((data shl 10) or rem) xor FORMAT_MASK

        // Copy 1 (top-left)
        for (i in 0..5) {
            modules[i * size + 8] = getBit(bits, i)
        }
        modules[7 * size + 8] = getBit(bits, 6)
        modules[8 * size + 8] = getBit(bits, 7)
        modules[8 * size + 7] = getBit(bits, 8)
        for (i in 9..14) {
            modules[8 * size + (14 - i)] = getBit(bits, i)
        }

        // Copy 2 (top-right and bottom-left)
        for (i in 0..7) {
            modules[8 * size + (size - 1 - i)] = getBit(bits, i)
        }
        for (i in 8..14) {
            modules[(size - 15 + i) * size + 8] = getBit(bits, i)
        }
        modules[(size - 8) * size + 8] = true
    }

    private fun getBit(value: Int, index: Int): Boolean = ((value ushr index) and 1) != 0

    private fun computePenalty(size: Int, modules: BooleanArray): Int {
        var score = 0

        // Rule 1 & Rule 3 across rows
        for (y in 0 until size) {
            score += lineRunPenalty(size) { i -> modules[y * size + i] }
            score += finderLikePenalty(size) { i -> modules[y * size + i] }
        }
        // Rule 1 & Rule 3 across columns
        for (x in 0 until size) {
            score += lineRunPenalty(size) { i -> modules[i * size + x] }
            score += finderLikePenalty(size) { i -> modules[i * size + x] }
        }

        // Rule 2: 2x2 blocks of identical color
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val color = modules[y * size + x]
                if (color == modules[y * size + x + 1] &&
                    color == modules[(y + 1) * size + x] &&
                    color == modules[(y + 1) * size + x + 1]
                ) {
                    score += 3
                }
            }
        }

        // Rule 4: dark module balance
        var darkCount = 0
        for (m in modules) {
            if (m) darkCount++
        }
        val total = size * size
        val k = abs(darkCount * 20 - total * 10) / total
        score += k * 10

        return score
    }

    private inline fun lineRunPenalty(length: Int, at: (Int) -> Boolean): Int {
        var penalty = 0
        var runColor = at(0)
        var runLen = 1
        for (i in 1 until length) {
            val c = at(i)
            if (c == runColor) {
                runLen++
                if (runLen == 5) {
                    penalty += 3
                } else if (runLen > 5) {
                    penalty += 1
                }
            } else {
                runColor = c
                runLen = 1
            }
        }
        return penalty
    }

    private inline fun finderLikePenalty(length: Int, at: (Int) -> Boolean): Int {
        var penalty = 0
        for (i in 0..length - 11) {
            val matchForward =
                at(i) && !at(i + 1) && at(i + 2) && at(i + 3) && at(i + 4) &&
                    !at(i + 5) && at(i + 6) && !at(i + 7) && !at(i + 8) && !at(i + 9) && !at(i + 10)
            val matchReverse =
                !at(i) && !at(i + 1) && !at(i + 2) && !at(i + 3) && at(i + 4) &&
                    !at(i + 5) && at(i + 6) && at(i + 7) && at(i + 8) && !at(i + 9) && at(i + 10)
            if (matchForward || matchReverse) {
                penalty += 40
            }
        }
        return penalty
    }
}
