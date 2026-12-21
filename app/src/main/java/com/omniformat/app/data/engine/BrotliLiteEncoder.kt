package com.omniformat.app.data.engine

import java.io.ByteArrayOutputStream
import java.util.PriorityQueue

/**
 * 100% pure-Kotlin RFC 7932 compliant Brotli compressor (zero native `.so` dependencies).
 *
 * Implements:
 * - LSB-first Brotli bitstream (`WBITS = 16`, 65,520-byte sliding window)
 * - Hash-chain LZ77 matcher with configurable effort + 1-step lazy matching + repeat-distance coding (`IAC 0..127`)
 * - Length-limited canonical Huffman coding (`maxLen = 15` for literals/IAC/distances, `maxLen = 5` for code-length alphabet)
 * - RFC 7932 Simple Prefix Codes (1–4 symbols) and Complex Prefix Codes (5+ symbols, bijective RLE `16`/`17`)
 * - Automatic per-meta-block RFC 7932 Uncompressed Meta-Block fallback when a chunk is incompressible
 */
internal object BrotliLiteEncoder {

    private const val MAX_BACKWARD_DISTANCE = (1 shl 16) - 16 // 65,520 for WBITS = 16
    private const val PREV_TABLE_SIZE = 1 shl 16 // 65,536 (power-of-2 for fast bitmask indexing)
    private const val PREV_TABLE_MASK = PREV_TABLE_SIZE - 1
    private const val META_BLOCK_MAX_LEN = 65_536 // Fits MNIBBLES = 0 (16-bit MLEN - 1)
    private const val MIN_MATCH = 4
    private const val MAX_MATCH = 258
    private const val HASH_BITS = 15
    private const val HASH_SIZE = 1 shl HASH_BITS
    private const val HASH_MASK = HASH_SIZE - 1

    private const val NUM_LITERAL_SYMBOLS = 256
    private const val NUM_IAC_SYMBOLS = 704
    private const val NUM_DISTANCE_SYMBOLS = 64 // NPOSTFIX = 0, NDIRECT = 0

    private val CL_CODE_ORDER = intArrayOf(
        1, 2, 3, 4, 0, 5, 17, 6, 16, 7, 8, 9, 10, 11, 12, 13, 14, 15
    )

    // RFC 7932 Section 3.5 fixed prefix code for code-length code lengths (0..5), LSB-first
    private val CL_FIXED_BITS = intArrayOf(0b00, 0b0111, 0b011, 0b10, 0b01, 0b1111)
    private val CL_FIXED_LEN = intArrayOf(2, 4, 3, 2, 2, 4)

    // RFC 7932 Section 5 Insert Length base & extra bits (codes 0..23)
    private val INSERT_BASE = intArrayOf(
        0, 1, 2, 3, 4, 5, 6, 8, 10, 14, 18, 26,
        34, 50, 66, 98, 130, 194, 322, 578, 1090, 2114, 6210, 22594
    )
    private val INSERT_EXTRA = intArrayOf(
        0, 0, 0, 0, 0, 0, 1, 1, 2, 2, 3, 3,
        4, 4, 5, 5, 6, 7, 8, 9, 10, 12, 14, 24
    )

    // RFC 7932 Section 5 Copy Length base & extra bits (codes 0..23)
    private val COPY_BASE = intArrayOf(
        2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 14, 18,
        22, 30, 38, 54, 70, 102, 134, 198, 326, 582, 1094, 2118
    )
    private val COPY_EXTRA = intArrayOf(
        0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 2, 2,
        3, 3, 4, 4, 5, 5, 6, 7, 8, 9, 10, 24
    )

    /**
     * Compresses [input] into a valid RFC 7932 Brotli stream.
     *
     * @param effort Compression effort: 1 (fast), 5 (balanced/recommended), 9 (best).
     */
    fun compress(
        input: ByteArray,
        effort: Int = 5,
        onBlockProgress: ((Float) -> Unit)? = null
    ): ByteArray {
        val bw = BitWriter(maxOf(32, input.size / 2 + 64))
        // Stream header: WBITS = 16 -> single bit `0`
        bw.writeBits(0, 1)

        if (input.isEmpty()) {
            // ISLAST = 1, ISLASTEMPTY = 1
            bw.writeBits(1, 1)
            bw.writeBits(1, 1)
            onBlockProgress?.invoke(1f)
            return bw.toByteArray()
        }

        val maxChain = when {
            effort <= 2 -> 4
            effort <= 6 -> 16
            else -> 32
        }
        val useLazy = effort >= 4

        val head = IntArray(HASH_SIZE) { -1 }
        val prev = IntArray(PREV_TABLE_SIZE) { -1 }
        var lastDist = 4 // RFC 7932 initial ring buffer: [16, 15, 11, 4] -> most recent = 4

        var blockStart = 0
        while (blockStart < input.size) {
            val blockLen = minOf(META_BLOCK_MAX_LEN, input.size - blockStart)
            val isLast = (blockStart + blockLen) == input.size

            // Build LZ77 commands for this meta-block while updating shared hash chain
            val cmds = tokenizeBlock(
                data = input,
                start = blockStart,
                len = blockLen,
                head = head,
                prev = prev,
                maxChain = maxChain,
                useLazy = useLazy,
                initialLastDist = lastDist
            )

            // Try encoding as a compressed meta-block into a temporary buffer to measure exact bit cost
            val compressedTrial = encodeCompressedMetaBlockPayload(
                data = input,
                cmds = cmds.commands
            )

            // Compressed header overhead is ~21 bits; uncompressed header is ~20 bits + byte-align + blockLen bytes
            val compressedBytesApprox = (compressedTrial.bitLength + 7) / 8
            if (compressedBytesApprox + 4 < blockLen) {
                // Emit compressed meta-block header
                bw.writeBits(if (isLast) 1 else 0, 1) // ISLAST
                if (isLast) {
                    bw.writeBits(0, 1) // ISLASTEMPTY = 0
                }
                bw.writeBits(0, 2) // MNIBBLES = 0 (4 nibbles = 16 bits)
                bw.writeBits(blockLen - 1, 16) // MLEN - 1
                if (!isLast) {
                    bw.writeBits(0, 1) // ISUNCOMPRESSED = 0
                }
                bw.writeBitWriter(compressedTrial)
                lastDist = cmds.finalLastDist
            } else {
                // Fallback: RFC 7932 Uncompressed Meta-Block (ISLAST MUST be 0 when ISUNCOMPRESSED = 1)
                bw.writeBits(0, 1) // ISLAST = 0
                bw.writeBits(0, 2) // MNIBBLES = 0
                bw.writeBits(blockLen - 1, 16) // MLEN - 1
                bw.writeBits(1, 1) // ISUNCOMPRESSED = 1
                bw.alignToByte()
                bw.writeRawBytes(input, blockStart, blockLen)
                if (isLast) {
                    // Terminate stream with empty final meta-block: ISLAST = 1, ISLASTEMPTY = 1
                    bw.writeBits(1, 1)
                    bw.writeBits(1, 1)
                }
                // Note: Uncompressed meta-block does not modify the distance ring buffer (`lastDist` unchanged)
            }

            blockStart += blockLen
            onBlockProgress?.invoke((blockStart.toFloat() / input.size.toFloat()).coerceIn(0f, 1f))
        }

        return bw.toByteArray()
    }

    // ---------------------------------------------------------------- LZ77 Tokenizer

    private class Command(
        val litStart: Int,
        val litLen: Int,
        val copyLen: Int, // 0 means trailing literals only (meta-block ends right after literals)
        val distance: Int,
        val useImplicitLastDist: Boolean,
        val iacSymbol: Int,
        val insertCode: Int,
        val copyCode: Int
    )

    private class TokenizedBlock(
        val commands: ArrayList<Command>,
        val finalLastDist: Int
    )

    private fun hash4(data: ByteArray, pos: Int): Int {
        val v = (data[pos].toInt() and 0xFF) or
            ((data[pos + 1].toInt() and 0xFF) shl 8) or
            ((data[pos + 2].toInt() and 0xFF) shl 16) or
            ((data[pos + 3].toInt() and 0xFF) shl 24)
        return ((v * 0x1E35A7BD) ushr (32 - HASH_BITS)) and HASH_MASK
    }

    private fun insertHash(data: ByteArray, pos: Int, head: IntArray, prev: IntArray) {
        if (pos + 4 > data.size) return
        val h = hash4(data, pos)
        val slot = pos and PREV_TABLE_MASK
        prev[slot] = head[h]
        head[h] = pos
    }

    private fun packMatch(len: Int, dist: Int): Long =
        (len.toLong() shl 32) or (dist.toLong() and 0xFFFFFFFFL)

    private fun findBestMatchPacked(
        data: ByteArray,
        pos: Int,
        blockEnd: Int,
        head: IntArray,
        prev: IntArray,
        maxChain: Int,
        lastDist: Int
    ): Long { // high 32 bits = bestLen, low 32 bits = bestDist (zero heap allocation)
        if (pos + MIN_MATCH > blockEnd) return 0L
        val maxLen = minOf(MAX_MATCH, blockEnd - pos)
        val minPos = maxOf(0, pos - MAX_BACKWARD_DISTANCE)

        var bestLen = 0
        var bestDist = 0

        // Fast check: try repeating `lastDist` first (zero distance bits!)
        if (lastDist in 1..pos && pos - lastDist >= minPos) {
            val ref = pos - lastDist
            var len = 0
            while (len < maxLen && data[ref + len] == data[pos + len]) len++
            if (len >= MIN_MATCH) {
                bestLen = len
                bestDist = lastDist
                if (bestLen >= 64 || bestLen >= maxLen) return packMatch(bestLen, bestDist)
            }
        }

        val h = hash4(data, pos)
        var candidate = head[h]
        var chain = 0
        val b0 = data[pos]
        val b1 = data[pos + 1]
        val b2 = data[pos + 2]
        val b3 = data[pos + 3]

        while (candidate >= minPos && chain < maxChain) {
            val dist = pos - candidate
            if (dist in 1..MAX_BACKWARD_DISTANCE) {
                // Quick reject on end byte + first 4 bytes
                if (bestLen == 0 || data[candidate + bestLen] == data[pos + bestLen]) {
                    if (data[candidate] == b0 &&
                        data[candidate + 1] == b1 &&
                        data[candidate + 2] == b2 &&
                        data[candidate + 3] == b3
                    ) {
                        var len = 4
                        while (len < maxLen && data[candidate + len] == data[pos + len]) len++
                        // Prefer strictly longer match, or equal length at `lastDist`
                        if (len > bestLen || (len == bestLen && dist == lastDist && bestDist != lastDist)) {
                            bestLen = len
                            bestDist = dist
                            if (bestLen >= maxLen) break
                        }
                    }
                }
            }
            val nextCandidate = prev[candidate and PREV_TABLE_MASK]
            if (nextCandidate >= candidate) break // Stale wrapped entry
            candidate = nextCandidate
            chain++
        }

        return packMatch(bestLen, bestDist)
    }

    private fun tokenizeBlock(
        data: ByteArray,
        start: Int,
        len: Int,
        head: IntArray,
        prev: IntArray,
        maxChain: Int,
        useLazy: Boolean,
        initialLastDist: Int
    ): TokenizedBlock {
        val blockEnd = start + len
        val commands = ArrayList<Command>(maxOf(16, len / 12))
        var pos = start
        var litStart = start
        var lastDist = initialLastDist

        while (pos < blockEnd) {
            val packed = findBestMatchPacked(data, pos, blockEnd, head, prev, maxChain, lastDist)
            val matchLen = (packed ushr 32).toInt()
            val matchDist = packed.toInt()

            if (matchLen >= MIN_MATCH) {
                // Optional 1-step lazy match lookahead
                if (useLazy && matchLen < 48 && pos + 1 + MIN_MATCH <= blockEnd) {
                    insertHash(data, pos, head, prev)
                    val nextLen = (findBestMatchPacked(data, pos + 1, blockEnd, head, prev, maxChain / 2, lastDist) ushr 32).toInt()
                    if (nextLen >= matchLen + 2) {
                        // Emit current byte as literal and take better match next iteration
                        pos++
                        continue
                    }
                } else {
                    insertHash(data, pos, head, prev)
                }

                val litLen = pos - litStart
                val ic = encodeInsertCode(litLen)
                val cc = encodeCopyCode(matchLen)
                val canImplicit = (matchDist == lastDist) && ic <= 7 && cc <= 15
                val iac = combineIacSymbol(ic, cc, canImplicit)
                commands += Command(
                    litStart = litStart,
                    litLen = litLen,
                    copyLen = matchLen,
                    distance = matchDist,
                    useImplicitLastDist = canImplicit,
                    iacSymbol = iac,
                    insertCode = ic,
                    copyCode = cc
                )
                if (!canImplicit) {
                    lastDist = matchDist
                }

                // Insert remaining match positions into hash table (cap work on very long runs)
                val endPos = pos + matchLen
                val hashLimit = minOf(endPos, pos + 64)
                var p = pos + 1
                while (p < hashLimit) {
                    insertHash(data, p, head, prev)
                    p++
                }
                pos = endPos
                litStart = pos
            } else {
                insertHash(data, pos, head, prev)
                pos++
            }
        }

        // Flush trailing literals (if any) with dummy copyLen=2 (decoder terminates right after literals)
        if (litStart < blockEnd) {
            val litLen = blockEnd - litStart
            val ic = encodeInsertCode(litLen)
            val cc = 0 // copyLen = 2 (not executed because MLEN is reached after literals)
            val iac = combineIacSymbol(ic, cc, implicitLastDist = false)
            commands += Command(
                litStart = litStart,
                litLen = litLen,
                copyLen = 0,
                distance = 0,
                useImplicitLastDist = false,
                iacSymbol = iac,
                insertCode = ic,
                copyCode = cc
            )
        }

        return TokenizedBlock(commands, lastDist)
    }

    // ---------------------------------------------------------------- Meta-block Payload Encoder

    private fun encodeCompressedMetaBlockPayload(
        data: ByteArray,
        cmds: List<Command>
    ): BitWriter {
        val litFreq = IntArray(NUM_LITERAL_SYMBOLS)
        val iacFreq = IntArray(NUM_IAC_SYMBOLS)
        val distFreq = IntArray(NUM_DISTANCE_SYMBOLS)

        for (cmd in cmds) {
            iacFreq[cmd.iacSymbol]++
            for (i in cmd.litStart until cmd.litStart + cmd.litLen) {
                litFreq[data[i].toInt() and 0xFF]++
            }
            if (cmd.copyLen > 0 && !cmd.useImplicitLastDist) {
                distFreq[encodeDistanceCode(cmd.distance)]++
            }
        }

        val litTree = buildCanonicalTree(litFreq, NUM_LITERAL_SYMBOLS, maxBits = 15)
        val iacTree = buildCanonicalTree(iacFreq, NUM_IAC_SYMBOLS, maxBits = 15)
        val distTree = buildCanonicalTree(distFreq, NUM_DISTANCE_SYMBOLS, maxBits = 15)

        val bw = BitWriter(maxOf(64, cmds.size * 4))

        // Block types: NBLTYPESL = 1 (`0`), NBLTYPESI = 1 (`0`), NBLTYPESD = 1 (`0`)
        bw.writeBits(0, 1)
        bw.writeBits(0, 1)
        bw.writeBits(0, 1)

        // NPOSTFIX = 0 (2 bits), NDIRECT = 0 (4 bits)
        bw.writeBits(0, 2)
        bw.writeBits(0, 4)

        // Literal context mode for block type 0: LSB6 (`00`, 2 bits)
        bw.writeBits(0, 2)

        // NTREESL = 1 (`0`), NTREESD = 1 (`0`) -> no context maps
        bw.writeBits(0, 1)
        bw.writeBits(0, 1)

        // Write the 3 prefix codes: Literals (256), IAC (704), Distances (64)
        writePrefixCode(bw, litTree, NUM_LITERAL_SYMBOLS)
        writePrefixCode(bw, iacTree, NUM_IAC_SYMBOLS)
        writePrefixCode(bw, distTree, NUM_DISTANCE_SYMBOLS)

        // Emit command stream
        for (cmd in cmds) {
            // 1. Insert-and-Copy symbol + extra bits
            bw.writeBits(iacTree.codes[cmd.iacSymbol], iacTree.lengths[cmd.iacSymbol])
            val insExtraBits = INSERT_EXTRA[cmd.insertCode]
            if (insExtraBits > 0) {
                bw.writeBits(cmd.litLen - INSERT_BASE[cmd.insertCode], insExtraBits)
            }
            val copyExtraBits = COPY_EXTRA[cmd.copyCode]
            if (copyExtraBits > 0) {
                val effectiveCopy = if (cmd.copyLen > 0) cmd.copyLen else 2
                bw.writeBits(effectiveCopy - COPY_BASE[cmd.copyCode], copyExtraBits)
            }

            // 2. Literals
            for (i in cmd.litStart until cmd.litStart + cmd.litLen) {
                val b = data[i].toInt() and 0xFF
                bw.writeBits(litTree.codes[b], litTree.lengths[b])
            }

            // 3. Distance (omitted if trailing-literals-only OR implicit last distance)
            if (cmd.copyLen > 0 && !cmd.useImplicitLastDist) {
                val d = cmd.distance + 3
                val nbits = 31 - Integer.numberOfLeadingZeros(d) - 1
                val prefix = (d ushr nbits) and 1
                val dcode = 16 + ((nbits - 1) shl 1) + prefix
                val extra = d - ((2 + prefix) shl nbits)
                bw.writeBits(distTree.codes[dcode], distTree.lengths[dcode])
                bw.writeBits(extra, nbits)
            }
        }

        return bw
    }

    // ---------------------------------------------------------------- IAC & Distance Helpers

    private fun encodeInsertCode(len: Int): Int {
        for (i in INSERT_BASE.indices.reversed()) {
            if (len >= INSERT_BASE[i]) return i
        }
        return 0
    }

    private fun encodeCopyCode(len: Int): Int {
        for (i in COPY_BASE.indices.reversed()) {
            if (len >= COPY_BASE[i]) return i
        }
        return 0
    }

    private fun combineIacSymbol(ic: Int, cc: Int, implicitLastDist: Boolean): Int {
        val blockBase = if (implicitLastDist) {
            // ic in 0..7, cc in 0..15
            if (cc < 8) 0 else 64
        } else {
            when {
                ic < 8 && cc < 8 -> 128
                ic < 8 && cc < 16 -> 192
                ic < 16 && cc < 8 -> 256
                ic < 16 && cc < 16 -> 320
                ic < 8 -> 384
                cc < 8 -> 448
                ic < 16 -> 512
                cc < 16 -> 576
                else -> 640
            }
        }
        return blockBase + ((ic and 7) shl 3) + (cc and 7)
    }

    private fun encodeDistanceCode(distance: Int): Int {
        val d = distance + 3
        val nbits = 31 - Integer.numberOfLeadingZeros(d) - 1
        val prefix = (d ushr nbits) and 1
        return 16 + ((nbits - 1) shl 1) + prefix
    }

    // ---------------------------------------------------------------- Canonical Huffman & Prefix Code Serialization

    private class HuffmanTree(
        val lengths: IntArray,
        val codes: IntArray, // Already bit-reversed for LSB-first writing!
        val usedSymbols: IntArray
    )

    private fun buildCanonicalTree(freqs: IntArray, alphabetSize: Int, maxBits: Int): HuffmanTree {
        val lengths = IntArray(alphabetSize)
        val codes = IntArray(alphabetSize)

        val active = ArrayList<Int>(alphabetSize)
        for (sym in 0 until alphabetSize) {
            if (freqs[sym] > 0) active += sym
        }

        if (active.isEmpty()) {
            return HuffmanTree(lengths, codes, intArrayOf(0))
        }
        if (active.size == 1) {
            return HuffmanTree(lengths, codes, intArrayOf(active[0]))
        }
        if (active.size == 2) {
            val s0 = active[0]
            val s1 = active[1]
            lengths[s0] = 1
            lengths[s1] = 1
            codes[s0] = 0
            codes[s1] = 1
            return HuffmanTree(lengths, codes, intArrayOf(s0, s1))
        }
        if (active.size == 3) {
            // Sort most frequent first for simple 3-symbol tree (lengths 1, 2, 2)
            active.sortByDescending { freqs[it] }
            val s0 = active[0]
            val s1 = minOf(active[1], active[2])
            val s2 = maxOf(active[1], active[2])
            lengths[s0] = 1
            lengths[s1] = 2
            lengths[s2] = 2
            assignCanonicalCodes(lengths, codes, maxBits)
            return HuffmanTree(lengths, codes, intArrayOf(s0, s1, s2))
        }
        if (active.size == 4) {
            // Balanced 4-symbol simple tree (lengths 2, 2, 2, 2, tree_select = 0)
            active.sort()
            for (s in active) lengths[s] = 2
            assignCanonicalCodes(lengths, codes, maxBits)
            return HuffmanTree(lengths, codes, active.toIntArray())
        }

        // >= 5 symbols: build length-limited canonical Huffman lengths (<= maxBits)
        computeLengthLimitedHuffman(freqs, active, lengths, maxBits)
        assignCanonicalCodes(lengths, codes, maxBits)
        return HuffmanTree(lengths, codes, active.toIntArray())
    }

    private class HuffNode(
        val symbol: Int, // >= 0 for leaf, -1 for internal
        val weight: Long,
        val left: HuffNode? = null,
        val right: HuffNode? = null
    ) : Comparable<HuffNode> {
        override fun compareTo(other: HuffNode): Int = weight.compareTo(other.weight)
    }

    private fun computeLengthLimitedHuffman(
        freqs: IntArray,
        active: List<Int>,
        lengths: IntArray,
        maxBits: Int
    ) {
        val pq = PriorityQueue<HuffNode>(active.size)
        for (sym in active) {
            pq.add(HuffNode(symbol = sym, weight = freqs[sym].toLong()))
        }
        while (pq.size > 1) {
            val a = pq.poll()!!
            val b = pq.poll()!!
            pq.add(HuffNode(symbol = -1, weight = a.weight + b.weight, left = a, right = b))
        }
        val root = pq.poll()!!

        // Traverse tree to record raw depths
        fun assignDepth(node: HuffNode, depth: Int) {
            if (node.symbol >= 0) {
                lengths[node.symbol] = maxOf(1, depth)
            } else {
                assignDepth(node.left!!, depth + 1)
                assignDepth(node.right!!, depth + 1)
            }
        }
        assignDepth(root, 0)

        // Clamp depths > maxBits and restore exact Kraft equality: sum(2^(maxBits - len)) == 2^maxBits
        val kraftMax = 1 shl maxBits
        var kraft = 0
        var overflowed = false
        for (sym in active) {
            if (lengths[sym] > maxBits) {
                lengths[sym] = maxBits
                overflowed = true
            }
            kraft += 1 shl (maxBits - lengths[sym])
        }

        if (overflowed || kraft != kraftMax) {
            // Sort active symbols by frequency ascending so we lengthen least-frequent symbols first
            val byFreqAsc = active.sortedBy { freqs[it] }
            // Reduce Kraft sum when oversubscribed (kraft > kraftMax): lengthen a symbol with len < maxBits
            while (kraft > kraftMax) {
                var adjusted = false
                for (sym in byFreqAsc) {
                    val l = lengths[sym]
                    if (l < maxBits) {
                        lengths[sym] = l + 1
                        kraft -= 1 shl (maxBits - (l + 1))
                        adjusted = true
                        if (kraft <= kraftMax) break
                    }
                }
                if (!adjusted) break
            }
            // Increase Kraft sum if undersubscribed (kraft < kraftMax): shorten most-frequent symbol that fits
            val byFreqDesc = byFreqAsc.reversed()
            while (kraft < kraftMax) {
                var adjusted = false
                for (sym in byFreqDesc) {
                    val l = lengths[sym]
                    if (l > 1) {
                        val gain = 1 shl (maxBits - l)
                        if (kraft + gain <= kraftMax) {
                            lengths[sym] = l - 1
                            kraft += gain
                            adjusted = true
                            break
                        }
                    }
                }
                if (!adjusted) break
            }
        }
    }

    private fun assignCanonicalCodes(lengths: IntArray, codes: IntArray, maxBits: Int) {
        val blCount = IntArray(maxBits + 1)
        for (l in lengths) {
            if (l > 0) blCount[l]++
        }
        val nextCode = IntArray(maxBits + 1)
        var code = 0
        for (bits in 1..maxBits) {
            code = (code + blCount[bits - 1]) shl 1
            nextCode[bits] = code
        }
        for (sym in lengths.indices) {
            val len = lengths[sym]
            if (len > 0) {
                codes[sym] = reverseBits(nextCode[len]++, len)
            }
        }
    }

    private fun reverseBits(code: Int, bitLen: Int): Int {
        var v = code
        var r = 0
        for (i in 0 until bitLen) {
            r = (r shl 1) or (v and 1)
            v = v ushr 1
        }
        return r
    }

    private fun alphabetBits(alphabetSize: Int): Int {
        var v = alphabetSize - 1
        var bits = 0
        while (v > 0) {
            v = v ushr 1
            bits++
        }
        return bits
    }

    private fun writePrefixCode(bw: BitWriter, tree: HuffmanTree, alphabetSize: Int) {
        val used = tree.usedSymbols
        val symBits = alphabetBits(alphabetSize)

        if (used.size <= 4) {
            // Simple Prefix Code (RFC 7932 Section 3.5): H = 1 (2 bits)
            bw.writeBits(1, 2)
            bw.writeBits(used.size - 1, 2) // NSYM - 1
            when (used.size) {
                1 -> bw.writeBits(used[0], symBits)
                2 -> {
                    val a = minOf(used[0], used[1])
                    val b = maxOf(used[0], used[1])
                    bw.writeBits(a, symBits)
                    bw.writeBits(b, symBits)
                }
                3 -> {
                    // used[0] has length 1, used[1] < used[2] have length 2
                    bw.writeBits(used[0], symBits)
                    bw.writeBits(used[1], symBits)
                    bw.writeBits(used[2], symBits)
                }
                4 -> {
                    // All 4 have length 2 (tree_select = 0)
                    for (s in used) bw.writeBits(s, symBits)
                    bw.writeBits(0, 1)
                }
            }
            return
        }

        // Complex Prefix Code (RFC 7932 Section 3.5): HSKIP = 0 (2 bits `00`)
        bw.writeBits(0, 2)

        // Trim trailing zeros from lengths (decoder stops automatically as soon as Kraft space == 0)
        var lastNonZero = alphabetSize - 1
        while (lastNonZero > 0 && tree.lengths[lastNonZero] == 0) lastNonZero--

        // Run-length encode code lengths into symbols 0..17 + optional extra bits
        val clSyms = IntArray(alphabetSize * 2)
        val clExtras = IntArray(alphabetSize * 2)
        val clExtraBits = IntArray(alphabetSize * 2)
        var clCount = 0
        val clFreq = IntArray(18)

        var prevNonZero = 8 // RFC 7932 initial previous non-zero code length = 8
        var i = 0
        while (i <= lastNonZero) {
            val len = tree.lengths[i]
            if (len == 0) {
                var run = 1
                while (i + run <= lastNonZero && tree.lengths[i + run] == 0) run++
                if (run >= 3) {
                    // Bijective base-8 RLE using symbol 17
                    val digits = IntArray(8)
                    var dCount = 0
                    var m = run - 2
                    while (m > 0) {
                        digits[dCount++] = (m - 1) and 7
                        m = (m - 1) ushr 3
                    }
                    for (k in dCount - 1 downTo 0) {
                        clSyms[clCount] = 17
                        clExtras[clCount] = digits[k]
                        clExtraBits[clCount] = 3
                        clCount++
                        clFreq[17]++
                    }
                } else {
                    repeat(run) {
                        clSyms[clCount] = 0
                        clExtraBits[clCount] = 0
                        clCount++
                        clFreq[0]++
                    }
                }
                i += run
            } else {
                var run = 1
                while (i + run <= lastNonZero && tree.lengths[i + run] == len) run++
                if (len == prevNonZero && run >= 3) {
                    // Bijective base-4 RLE using symbol 16
                    val digits = IntArray(12)
                    var dCount = 0
                    var m = run - 2
                    while (m > 0) {
                        digits[dCount++] = (m - 1) and 3
                        m = (m - 1) ushr 2
                    }
                    for (k in dCount - 1 downTo 0) {
                        clSyms[clCount] = 16
                        clExtras[clCount] = digits[k]
                        clExtraBits[clCount] = 2
                        clCount++
                        clFreq[16]++
                    }
                } else {
                    // Emit first occurrence directly, then RLE any remaining >= 3 run
                    clSyms[clCount] = len
                    clExtraBits[clCount] = 0
                    clCount++
                    clFreq[len]++
                    prevNonZero = len
                    val rem = run - 1
                    if (rem >= 3) {
                        val digits = IntArray(12)
                        var dCount = 0
                        var m = rem - 2
                        while (m > 0) {
                            digits[dCount++] = (m - 1) and 3
                            m = (m - 1) ushr 2
                        }
                        for (k in dCount - 1 downTo 0) {
                            clSyms[clCount] = 16
                            clExtras[clCount] = digits[k]
                            clExtraBits[clCount] = 2
                            clCount++
                            clFreq[16]++
                        }
                    } else {
                        repeat(rem) {
                            clSyms[clCount] = len
                            clExtraBits[clCount] = 0
                            clCount++
                            clFreq[len]++
                        }
                    }
                }
                i += run
            }
        }

        // Build code-length Huffman tree (alphabet size 18, max length 5)
        val clLens = IntArray(18)
        val clCodes = IntArray(18)
        val activeCl = ArrayList<Int>(18)
        for (s in 0 until 18) {
            if (clFreq[s] > 0) activeCl += s
        }
        if (activeCl.size == 1) {
            // Pair the sole CL symbol with a dummy symbol so Kraft space reaches 0 across all Brotli decoders
            val sole = activeCl[0]
            val dummy = if (sole == 0) 1 else 0
            clLens[sole] = 1
            clLens[dummy] = 1
            assignCanonicalCodes(clLens, clCodes, maxBits = 5)
        } else {
            computeLengthLimitedHuffman(clFreq, activeCl, clLens, maxBits = 5)
            assignCanonicalCodes(clLens, clCodes, maxBits = 5)
        }

        // Write CL code lengths in RFC 7932 order using fixed prefix table; stop as soon as space == 0
        var space = 32
        for (idx in 0 until 18) {
            if (space <= 0) break
            val sym = CL_CODE_ORDER[idx]
            val l = clLens[sym]
            bw.writeBits(CL_FIXED_BITS[l], CL_FIXED_LEN[l])
            if (l != 0) {
                space -= 32 ushr l
            }
        }

        // Write encoded code lengths using the CL Huffman code
        for (k in 0 until clCount) {
            val sym = clSyms[k]
            bw.writeBits(clCodes[sym], clLens[sym])
            val eb = clExtraBits[k]
            if (eb > 0) {
                bw.writeBits(clExtras[k], eb)
            }
        }
    }

    // ---------------------------------------------------------------- LSB-first BitWriter

    private class BitWriter(initialCapacity: Int = 256) {
        private val out = ByteArrayOutputStream(initialCapacity)
        private var bitBuf: Long = 0L
        private var bitCount: Int = 0
        var bitLength: Int = 0
            private set

        fun writeBits(value: Int, count: Int) {
            if (count == 0) return
            val masked = value.toLong() and ((1L shl count) - 1L)
            bitBuf = bitBuf or (masked shl bitCount)
            bitCount += count
            bitLength += count
            while (bitCount >= 8) {
                out.write((bitBuf and 0xFFL).toInt())
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        fun alignToByte() {
            if (bitCount > 0) {
                val pad = 8 - bitCount
                out.write((bitBuf and 0xFFL).toInt())
                bitBuf = 0L
                bitCount = 0
                bitLength += pad
            }
        }

        fun writeRawBytes(src: ByteArray, offset: Int, len: Int) {
            require(bitCount == 0) { "BitWriter must be byte-aligned before writeRawBytes" }
            out.write(src, offset, len)
            bitLength += len * 8
        }

        fun writeBitWriter(other: BitWriter) {
            val fullBytes = other.out.toByteArray()
            if (bitCount == 0) {
                out.write(fullBytes)
                bitLength += fullBytes.size * 8
            } else {
                for (b in fullBytes) {
                    writeBits(b.toInt() and 0xFF, 8)
                }
            }
            if (other.bitCount > 0) {
                writeBits(other.bitBuf.toInt(), other.bitCount)
            }
        }

        fun toByteArray(): ByteArray {
            if (bitCount > 0) {
                out.write((bitBuf and 0xFFL).toInt())
                bitBuf = 0L
                bitCount = 0
            }
            return out.toByteArray()
        }
    }
}
