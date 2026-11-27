package com.daoyu.tingshu.tts

/**
 * Sec-MS-GEC v2 token for the Edge "Read Aloud" endpoint ("<16 hex>-<64 hex>").
 *
 * Microsoft stopped accepting the v1 token (plain SHA-256 of ticks + client token) and answers 403.
 * This is a straight port of edge-tts 7.3.1 `drm.generate_sec_ms_gec_v2` (LGPL/GPL project, protocol
 * constants only): a SHA-256 over a hidden prefix + the ticks string, plus a "CS64" checksum keyed by
 * that digest. All arithmetic is on 32-bit words held in Longs and masked.
 */
internal object EdgeDrm {
    private const val M = 0xFFFFFFFFL
    private const val WIN_EPOCH = 11644473600L

    private val INITIAL = longArrayOf(0x6A09E667L, 0xBB67AE85L, 0x3C6EF372L, 0xA54FF53AL, 0x510E527FL, 0x9B05688CL, 0x1F83D9ABL, 0x5BE0CD19L)
    private val STATE = longArrayOf(0xFD9FBEA2L, 0x91243CE7L, 0xBE499094L, 0xCD2E1E0AL, 0x6C006F49L, 0x04BD35ABL, 0xFEB0A7E4L, 0x03EFFBD2L)
    private val SCHEDULE = longArrayOf(
        0xEB24BF9EL, 0x1558691FL, 0xA0C09EE2L, 0x0CFA32BAL, 0xA622EE8CL, 0xD1DD9491L, 0xC0DD25A0L,
        0xF9E70AB6L, 0xF0C31573L, 0x7058CE4EL, 0x7188E606L, 0x00E5AB33L, 0xD258B060L, 0x72766564L,
    )
    private val K = longArrayOf(
        0x428A2F98L, 0x71374491L, 0xB5C0FBCFL, 0xE9B5DBA5L, 0x3956C25BL, 0x59F111F1L, 0x923F82A4L, 0xAB1C5ED5L,
        0xD807AA98L, 0x12835B01L, 0x243185BEL, 0x550C7DC3L, 0x72BE5D74L, 0x80DEB1FEL, 0x9BDC06A7L, 0xC19BF174L,
        0xE49B69C1L, 0xEFBE4786L, 0x0FC19DC6L, 0x240CA1CCL, 0x2DE92C6FL, 0x4A7484AAL, 0x5CB0A9DCL, 0x76F988DAL,
        0x983E5152L, 0xA831C66DL, 0xB00327C8L, 0xBF597FC7L, 0xC6E00BF3L, 0xD5A79147L, 0x06CA6351L, 0x14292967L,
        0x27B70A85L, 0x2E1B2138L, 0x4D2C6DFCL, 0x53380D13L, 0x650A7354L, 0x766A0ABBL, 0x81C2C92EL, 0x92722C85L,
        0xA2BFE8A1L, 0xA81A664BL, 0xC24B8B70L, 0xC76C51A3L, 0xD192E819L, 0xD6990624L, 0xF40E3585L, 0x106AA070L,
        0x19A4C116L, 0x1E376C08L, 0x2748774CL, 0x34B0BCB5L, 0x391C0CB3L, 0x4ED8AA4AL, 0x5B9CCA4FL, 0x682E6FF3L,
        0x748F82EEL, 0x78A5636FL, 0x84C87814L, 0x8CC70208L, 0x90BEFFFAL, 0xA4506CEBL, 0xBEF9A3F7L, 0xC67178F2L,
    )
    private const val ADJ = 0xC9DC06A7L
    private val K_BLOCK = K.copyOf().also { it[14] = ADJ }
    private const val SIGMA0_ADJ = 0x059C0B80L
    private const val SIGMA1_ADJ = 0x000B92C0L

    private val CS64 = arrayOf(
        longArrayOf(0xE82E91B1L, 0xB32700D0L), longArrayOf(0x44DE24C6L, 0x88DFF51DL), longArrayOf(0x3BEB65BCL, 0x29514038L),
        longArrayOf(0xC89C5933L, 0xB328CBDFL), longArrayOf(0x8D1EC211L, 0xD405B4D5L), longArrayOf(0x314EF5D5L, 0x26E55F3CL),
        longArrayOf(0xE92491B1L, 0x607801C6L), longArrayOf(0xF0A5B9D5L, 0x82B2C1FBL), longArrayOf(0x06064CF3L, 0xFA51A3DAL),
        longArrayOf(0xDA79FA60L, 0x207CC464L), longArrayOf(0xBED20560L, 0x3C3C74F3L), longArrayOf(0x89F9C9F8L, 0xD2D14B61L),
        longArrayOf(0x35FA38C6L, 0xBB04A2C1L), longArrayOf(0xCB49E3C6L, 0xC5626167L),
    )
    private const val CS64_FACTOR = 0x82893933L
    private const val CS64_ADJ0 = 0xF2F90B1AL
    private const val CS64_ADJ1 = 0x0B1A0000L

    private fun rol16(v: Long): Long { val x = v and M; return ((x shl 16) or (x ushr 16)) and M }
    private fun sigma0(v: Long) = ((v ushr 7) xor (v shl 25) xor (v ushr 18) xor (v shl 14) xor (v ushr 3)) and M
    private fun sigma1(v: Long) = ((v ushr 17) xor (v shl 15) xor (v ushr 19) xor (v shl 13) xor (v ushr 10)) and M
    private fun rotr(v: Long, n: Int) = ((v ushr n) or (v shl (32 - n))) and M

    /** Standard SHA-256 rounds from [first]; round constants are patched when resuming inside the first block. */
    private fun rounds(state: LongArray, w: LongArray, first: Int): LongArray {
        val k = if (first == 14) K_BLOCK else K
        var a = state[0]; var b = state[1]; var c = state[2]; var d = state[3]
        var e = state[4]; var f = state[5]; var g = state[6]; var h = state[7]
        for (i in first until 64) {
            val t1 = (h + (rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)) + (g xor (e and (f xor g))) + k[i] + w[i]) and M
            val t2 = ((rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)) + ((a and b) or (c and (a or b)))) and M
            h = g; g = f; f = e; e = (d + t1) and M; d = c; c = b; b = a; a = (t1 + t2) and M
        }
        return longArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun expand(w: LongArray, from: Int) {
        for (i in from until 64) {
            val x = w[i - 2]; val y = w[i - 15]
            val s1 = (x ushr 17) xor (x shl 15) xor (x ushr 19) xor (x shl 13) xor (x ushr 10)
            val s0 = (y ushr 7) xor (y shl 25) xor (y ushr 18) xor (y shl 14) xor (y ushr 3)
            w[i] = (s1 + w[i - 7] + s0 + w[i - 16]) and M
        }
    }

    private fun be(b: ByteArray, off: Int, n: Int): Long { var v = 0L; for (i in 0 until n) v = (v shl 8) or (b[off + i].toLong() and 0xFF); return v }

    private fun init(d: ByteArray): LongArray {
        val w = LongArray(64)
        w[14] = be(d, 0, 3)
        w[15] = be(d, 3, 4)
        for (i in 16 until 30) {
            var v = SCHEDULE[i - 16]
            if (i - 2 >= 14) v += if (i == 16) sigma1(w[i - 2]) xor SIGMA1_ADJ else sigma1(w[i - 2])
            if (i - 7 >= 14) v += w[i - 7]
            if (i - 15 >= 14) v += if (i == 29) sigma0(w[i - 15]) xor SIGMA0_ADJ else sigma0(w[i - 15])
            w[i] = v and M
        }
        w[30] = (sigma1(w[28]) + w[23] + sigma0(w[15]) + w[14] + ADJ - K[14]) and M
        expand(w, 31)
        val working = rounds(STATE, w, 14)
        return LongArray(8) { (INITIAL[it] + working[it]) and M }
    }

    internal fun sha256(data: ByteArray): ByteArray {
        require(data.size >= 7)
        val length = 57 + data.size
        val padLen = Math.floorMod(55 - length, 64)
        val padded = java.io.ByteArrayOutputStream().apply {
            write(data, 7, data.size - 7); write(0x80); write(ByteArray(padLen))
            val bits = length.toLong() * 8
            for (s in 56 downTo 0 step 8) write(((bits ushr s) and 0xFF).toInt())
        }.toByteArray()
        var state = init(data.copyOfRange(0, 7))
        var off = 0
        while (off < padded.size) {
            val w = LongArray(64)
            for (i in 0 until 16) w[i] = be(padded, off + i * 4, 4)
            expand(w, 16)
            val working = rounds(state, w, 0)
            state = LongArray(8) { (state[it] + working[it]) and M }
            off += 64
        }
        val out = ByteArray(32)
        for (i in 0 until 8) for (j in 0 until 4) out[i * 4 + j] = ((state[i] ushr (24 - 8 * j)) and 0xFF).toByte()
        return out
    }

    private fun le(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or ((b[off + 1].toLong() and 0xFF) shl 8) or ((b[off + 2].toLong() and 0xFF) shl 16) or ((b[off + 3].toLong() and 0xFF) shl 24)

    internal fun cs64(data: ByteArray, digest: ByteArray): Pair<Long, Long> {
        val keyA = le(digest, 0) or 1
        val keyB = le(digest, 4) or 1
        val factors = longArrayOf((keyA * CS64_FACTOR) and M, (keyB * CS64_FACTOR) and M)
        val terms = ArrayList<Long>()
        val offsets = ArrayList<Long>()
        CS64.forEachIndexed { i, (coef, offset) -> terms.add((coef * factors[i % 2]) and M); offsets.add(offset) }
        // words of 0x00 + data, little-endian, zero-padded to an even count
        val src = ByteArray(1) + data
        val padded = src + ByteArray(Math.floorMod(-src.size, 4))
        val words = ArrayList<Long>()
        for (i in padded.indices step 4) words.add(le(padded, i))
        if (words.size % 2 == 1) words.add(0)
        words.forEachIndexed { i, word ->
            var term = word * (if (i % 2 == 0) keyA else keyB)
            var off = rol16(word) * (if (i % 2 == 0) 0xEF0569FBL else 0xC31713DBL)
            if (i == 0) { term += CS64_ADJ0 * factors[0]; off += CS64_ADJ1 }
            terms.add(term and M); offsets.add(off and M)
        }
        var swapAcc = 0L; var swapLast = 0L; var state = 0L; var acc = 0L
        var i = 0
        while (i < terms.size) {
            val x = terms[i]; val y = terms[i + 1]
            var t = rol16((offsets[i] + x) and M)
            var q = (t * 0x76F50F34L) and M
            swapAcc += (rol16(q) * 0xC3EFEA97L + q) and M
            t = rol16((offsets[i + 1] + y) and M)
            q = (t * 0x1881CE3CL) and M
            swapLast = (rol16(q) * 0x35BD1EC9L + q) and M
            swapAcc = (swapAcc + swapLast) and M

            state = (state * keyA + x) and M
            state = (rol16(state) * 0xCF98B111L) and M
            state = (rol16(state) * 0x87085B9FL) and M
            state = (rol16(state) * 0x12CEB96DL) and M
            state = (rol16(state) * 0x257E1D83L) and M
            acc += state
            t = (state * keyB + y) and M
            t = (rol16(t) * 0xA27416F5L) and M
            t = (rol16(t) * 0xD38396FFL) and M
            state = (rol16((rol16(t) * 0x7C932B89L) and M) * 0xBFA49F69L) and M
            acc = (acc + state) and M
            i += 2
        }
        return (swapLast xor state) to (swapAcc xor acc)
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }

    /** v2 token for a Unix time in seconds (already clock-skew corrected). */
    fun token(unixSeconds: Long, clientToken: String): String {
        var s = unixSeconds + WIN_EPOCH
        s -= s % 300
        val data = "${s * 10_000_000L}$clientToken".toByteArray(Charsets.US_ASCII)
        val digest = sha256(data)
        val (c0, c1) = cs64(data, digest)
        val cs = ByteArray(8)
        for (j in 0 until 4) { cs[j] = ((c0 ushr (8 * j)) and 0xFF).toByte(); cs[4 + j] = ((c1 ushr (8 * j)) and 0xFF).toByte() }
        return "${hex(cs)}-${hex(digest)}"
    }
}
