package app.gatolana.mobile.solana.squads

import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * Shared constants for Squads v4 and core Solana programs.
 */
object SquadsConstants {
    const val SQUADS_V4_PROGRAM_ID = "SQDS4ep65T869zMMBKyuUq6aD6EgTu8psMjkvj52pCf"
    const val SYSTEM_PROGRAM_ID = "11111111111111111111111111111111"
    const val SPL_TOKEN_PROGRAM_ID = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    const val TOKEN_2022_PROGRAM_ID = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
    const val ASSOCIATED_TOKEN_PROGRAM_ID = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
    const val COMPUTE_BUDGET_PROGRAM_ID = "ComputeBudget111111111111111111111111111111"
    const val MEMO_PROGRAM_ID = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr"
    const val MEMO_V1_PROGRAM_ID = "Memo1UhkJRfHyvLMcVucJwxXeuD728EqVDDwQDxFMNo"
    const val JUPITER_V6_PROGRAM_ID = "JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4"
    const val JUPITER_V4_PROGRAM_ID = "JUP4Fb2cqiRUcaTHdrPC8h2gNsA2ETXiPDD33WcGuJB"
    const val NATIVE_SOL_MINT = "So11111111111111111111111111111111111111112"

    const val MAX_SOLANA_TX_SIZE_BYTES = 1232
    const val PUBKEY_LENGTH = 32
    const val SIGNATURE_LENGTH = 64
    const val DISCRIMINATOR_LENGTH = 8

    // Exact 8-byte Anchor account discriminators from @sqds/multisig v2.1.4
    val MULTISIG_DISCRIMINATOR = byteArrayOf(
        0xe0.toByte(), 0x74, 0x79, 0xba.toByte(), 0x44, 0xa1.toByte(), 0x4f, 0xec.toByte(),
    )
    val PROPOSAL_DISCRIMINATOR = byteArrayOf(
        0x1a, 0x5e, 0xbd.toByte(), 0xbb.toByte(), 0x74, 0x88.toByte(), 0x35, 0x21,
    )
    val VAULT_TRANSACTION_DISCRIMINATOR = byteArrayOf(
        0xa8.toByte(), 0xfa.toByte(), 0xa2.toByte(), 0x64, 0x51, 0x0e, 0xa2.toByte(), 0xcf.toByte(),
    )

    // Exact 8-byte Anchor instruction discriminators from @sqds/multisig v2.1.4
    val IX_PROPOSAL_APPROVE = byteArrayOf(
        0x90.toByte(), 0x25, 0xa4.toByte(), 0x88.toByte(), 0xbc.toByte(), 0xd8.toByte(), 0x2a, 0xf8.toByte(),
    )
    val IX_PROPOSAL_REJECT = byteArrayOf(
        0xf3.toByte(), 0x3e, 0x86.toByte(), 0x9c.toByte(), 0xe6.toByte(), 0x6a, 0xf6.toByte(), 0x87.toByte(),
    )
    val IX_PROPOSAL_CANCEL = byteArrayOf(
        0x1b, 0x2a, 0x7f, 0xed.toByte(), 0x26, 0xa3.toByte(), 0x54, 0xcb.toByte(),
    )
    val IX_PROPOSAL_CANCEL_V2 = byteArrayOf(
        0xcd.toByte(), 0x29, 0xc2.toByte(), 0x3d, 0xdc.toByte(), 0x8b.toByte(), 0x10, 0xf7.toByte(),
    )
    val IX_VAULT_TRANSACTION_EXECUTE = byteArrayOf(
        0xc2.toByte(), 0x08, 0xa1.toByte(), 0x57, 0x99.toByte(), 0xa4.toByte(), 0x19, 0xab.toByte(),
    )
}

/**
 * Pure Kotlin canonical Bitcoin/Solana Base58 encoder/decoder.
 */
object Base58Codec {
    private const val ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private val INDEXES = IntArray(128) { -1 }.apply {
        for (i in ALPHABET.indices) {
            this[ALPHABET[i].code] = i
        }
    }

    fun encode(input: ByteArray): String {
        if (input.isEmpty()) return ""
        var zeros = 0
        while (zeros < input.size && input[zeros].toInt() == 0) {
            zeros++
        }
        val copy = input.copyOf()
        val encoded = CharArray(copy.size * 2)
        var outputStart = encoded.size
        var inputStart = zeros
        while (inputStart < copy.size) {
            val mod = divmod(copy, inputStart, 256, 58)
            if (copy[inputStart].toInt() == 0) {
                inputStart++
            }
            encoded[--outputStart] = ALPHABET[mod]
        }
        while (outputStart < encoded.size && encoded[outputStart] == '1') {
            outputStart++
        }
        repeat(zeros) {
            encoded[--outputStart] = '1'
        }
        return String(encoded, outputStart, encoded.size - outputStart)
    }

    fun decode(input: String): ByteArray {
        if (input.isEmpty()) return ByteArray(0)
        val input58 = ByteArray(input.length)
        for (i in input.indices) {
            val c = input[i]
            val digit = if (c.code < 128) INDEXES[c.code] else -1
            require(digit >= 0) { "Invalid Base58 character '$c' at index $i" }
            input58[i] = digit.toByte()
        }
        var zeros = 0
        while (zeros < input58.size && input58[zeros].toInt() == 0) {
            zeros++
        }
        val decoded = ByteArray(input.length)
        var outputStart = decoded.size
        var inputStart = zeros
        while (inputStart < input58.size) {
            val mod = divmod(input58, inputStart, 58, 256)
            if (input58[inputStart].toInt() == 0) {
                inputStart++
            }
            decoded[--outputStart] = mod.toByte()
        }
        while (outputStart < decoded.size && decoded[outputStart].toInt() == 0) {
            outputStart++
        }
        val tailLen = decoded.size - outputStart
        val result = ByteArray(zeros + tailLen)
        System.arraycopy(decoded, outputStart, result, zeros, tailLen)
        return result
    }

    fun decodePubkey(base58: String): ByteArray {
        val bytes = decode(base58)
        require(bytes.size == SquadsConstants.PUBKEY_LENGTH) {
            "Expected 32-byte Solana public key for '$base58', got ${bytes.size} bytes"
        }
        return bytes
    }

    fun encodePubkey(bytes: ByteArray): String {
        require(bytes.size == SquadsConstants.PUBKEY_LENGTH) {
            "Expected 32-byte Solana public key, got ${bytes.size} bytes"
        }
        return encode(bytes)
    }

    fun isValidPubkey(base58: String): Boolean {
        if (base58.length !in 32..44) return false
        return try {
            decode(base58).size == SquadsConstants.PUBKEY_LENGTH
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun divmod(number: ByteArray, firstDigit: Int, base: Int, divisor: Int): Int {
        var remainder = 0
        for (i in firstDigit until number.size) {
            val digit = number[i].toInt() and 0xFF
            val temp = remainder * base + digit
            number[i] = (temp / divisor).toByte()
            remainder = temp % divisor
        }
        return remainder
    }
}

/**
 * Self-contained Solana wire short_vec (Compact-u16) codec for local transaction building/validation.
 */
object CompactU16Codec {
    fun encode(value: Int): ByteArray {
        require(value in 0..0xFFFF) { "CompactU16 out of range: $value" }
        val out = ByteArrayOutputStream(3)
        var rem = value
        while (true) {
            var elem = rem and 0x7F
            rem = rem ushr 7
            if (rem == 0) {
                out.write(elem)
                break
            } else {
                elem = elem or 0x80
                out.write(elem)
            }
        }
        return out.toByteArray()
    }

    /**
     * Decodes a canonical Solana Compact-u16 at [offset], returning (value, nextOffset).
     */
    fun decode(data: ByteArray, offset: Int): Pair<Int, Int> {
        require(offset in 0 until data.size) {
            "CompactU16 offset $offset out of bounds for buffer size ${data.size}"
        }
        var pos = offset
        val b0 = data[pos++].toInt() and 0xFF
        if ((b0 and 0x80) == 0) {
            return b0 to pos
        }
        require(pos < data.size) { "Truncated 2-byte CompactU16 at offset $offset" }
        val b1 = data[pos++].toInt() and 0xFF
        if ((b1 and 0x80) == 0) {
            require(b1 != 0) { "Non-canonical 2-byte CompactU16 at offset $offset" }
            val value = (b0 and 0x7F) or (b1 shl 7)
            return value to pos
        }
        require(pos < data.size) { "Truncated 3-byte CompactU16 at offset $offset" }
        val b2 = data[pos++].toInt() and 0xFF
        require((b2 and 0xFC) == 0 && b2 != 0) {
            "Invalid or non-canonical 3-byte CompactU16 byte 0x${b2.toString(16)} at offset $offset"
        }
        val value = (b0 and 0x7F) or ((b1 and 0x7F) shl 7) or (b2 shl 14)
        return value to pos
    }
}

/**
 * Bounds-checked little-endian Borsh binary reader for Squads/Anchor accounts.
 */
class BorshReader(
    private val data: ByteArray,
    initialOffset: Int = 0,
) {
    init {
        require(initialOffset in 0..data.size) {
            "Initial offset $initialOffset out of bounds for size ${data.size}"
        }
    }

    var offset: Int = initialOffset
        private set

    val remaining: Int
        get() = data.size - offset

    fun ensureRemaining(needed: Int) {
        require(needed >= 0 && needed <= remaining) {
            "Unexpected EOF at offset $offset: need $needed bytes, only $remaining remaining"
        }
    }

    fun readBytes(length: Int): ByteArray {
        ensureRemaining(length)
        val slice = data.copyOfRange(offset, offset + length)
        offset += length
        return slice
    }

    fun expectDiscriminator(expected: ByteArray, accountLabel: String) {
        val actual = readBytes(expected.size)
        require(actual.contentEquals(expected)) {
            "Invalid $accountLabel discriminator: expected ${expected.toHexString()}, got ${actual.toHexString()}"
        }
    }

    fun readU8(): Int {
        ensureRemaining(1)
        return data[offset++].toInt() and 0xFF
    }

    fun readU16(): Int {
        ensureRemaining(2)
        val b0 = data[offset++].toInt() and 0xFF
        val b1 = data[offset++].toInt() and 0xFF
        return b0 or (b1 shl 8)
    }

    fun readU32(): Long {
        ensureRemaining(4)
        val b0 = data[offset++].toLong() and 0xFFL
        val b1 = data[offset++].toLong() and 0xFFL
        val b2 = data[offset++].toLong() and 0xFFL
        val b3 = data[offset++].toLong() and 0xFFL
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    fun readU32Length(minBytesPerItem: Int = 1): Int {
        val len = readU32()
        require(len <= Int.MAX_VALUE.toLong()) { "Borsh vector length overflow: $len" }
        val intLen = len.toInt()
        if (minBytesPerItem > 0) {
            val maxPossible = remaining / minBytesPerItem
            require(intLen <= maxPossible) {
                "Borsh vector length $intLen exceeds remaining buffer capacity ($remaining bytes)"
            }
        }
        return intLen
    }

    fun readI64(): Long {
        ensureRemaining(8)
        var value = 0L
        for (i in 0 until 8) {
            value = value or ((data[offset++].toLong() and 0xFFL) shl (i * 8))
        }
        return value
    }

    fun readU64(): ULong {
        ensureRemaining(8)
        var value = 0UL
        for (i in 0 until 8) {
            value = value or ((data[offset++].toULong() and 0xFFUL) shl (i * 8))
        }
        return value
    }

    fun readPubkeyBytes(): ByteArray = readBytes(SquadsConstants.PUBKEY_LENGTH)

    fun readPubkey(): String = Base58Codec.encodePubkey(readPubkeyBytes())

    fun readByteVec(): ByteArray {
        val length = readU32Length(minBytesPerItem = 1)
        return readBytes(length)
    }

    fun readU8List(): List<Int> {
        val bytes = readByteVec()
        return List(bytes.size) { bytes[it].toInt() and 0xFF }
    }

    fun readPubkeyVec(): List<String> {
        val count = readU32Length(minBytesPerItem = SquadsConstants.PUBKEY_LENGTH)
        return List(count) { readPubkey() }
    }

    fun readOptionPubkey(): String? {
        return when (val tag = readU8()) {
            0 -> null
            1 -> readPubkey()
            else -> throw IllegalArgumentException("Invalid Borsh Option<Pubkey> tag: $tag at offset ${offset - 1}")
        }
    }

    fun readString(): String {
        val byteLen = readU32Length(minBytesPerItem = 1)
        return readBytes(byteLen).decodeToString()
    }

    fun readOptionString(): String? {
        return when (val tag = readU8()) {
            0 -> null
            1 -> readString()
            else -> throw IllegalArgumentException("Invalid Borsh Option<String> tag: $tag at offset ${offset - 1}")
        }
    }
}

/**
 * Little-endian Borsh + Solana wire writer for local instruction & message serialization.
 */
class BorshWriter(initialCapacity: Int = 128) {
    private val out = ByteArrayOutputStream(initialCapacity)

    fun writeBytes(bytes: ByteArray): BorshWriter {
        out.write(bytes)
        return this
    }

    fun writeU8(value: Int): BorshWriter {
        require(value in 0..0xFF) { "u8 out of range: $value" }
        out.write(value)
        return this
    }

    fun writeU16(value: Int): BorshWriter {
        require(value in 0..0xFFFF) { "u16 out of range: $value" }
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        return this
    }

    fun writeU32(value: Long): BorshWriter {
        require(value in 0L..0xFFFF_FFFFL) { "u32 out of range: $value" }
        out.write((value and 0xFFL).toInt())
        out.write(((value ushr 8) and 0xFFL).toInt())
        out.write(((value ushr 16) and 0xFFL).toInt())
        out.write(((value ushr 24) and 0xFFL).toInt())
        return this
    }

    fun writeU64(value: ULong): BorshWriter {
        for (i in 0 until 8) {
            out.write(((value shr (i * 8)) and 0xFFUL).toInt())
        }
        return this
    }

    fun writeString(value: String): BorshWriter {
        val utf8 = value.encodeToByteArray()
        writeU32(utf8.size.toLong())
        writeBytes(utf8)
        return this
    }

    fun writeOptionString(value: String?): BorshWriter {
        if (value == null) {
            writeU8(0)
        } else {
            writeU8(1)
            writeString(value)
        }
        return this
    }

    fun writeCompactU16(value: Int): BorshWriter {
        writeBytes(CompactU16Codec.encode(value))
        return this
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

internal fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }

internal fun sha256(vararg chunks: ByteArray): ByteArray {
    val md = MessageDigest.getInstance("SHA-256")
    for (chunk in chunks) {
        md.update(chunk)
    }
    return md.digest()
}
