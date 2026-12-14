package app.gatolana.mobile.solana.wire

import app.gatolana.mobile.solana.squads.Base58Codec
import app.gatolana.mobile.solana.squads.SquadsConstants
import app.gatolana.mobile.solana.squads.toHexString

/**
 * Solana message header shared between legacy and v0 wire formats.
 */
data class WireMessageHeader(
    val numRequiredSignatures: Int,
    val numReadonlySignedAccounts: Int,
    val numReadonlyUnsignedAccounts: Int,
)

/**
 * Compiled instruction inside a Solana wire transaction message.
 */
data class WireCompiledInstruction(
    val programIdIndex: Int,
    val accountKeyIndexes: List<Int>,
    val data: ByteArray,
) {
    val dataHex: String
        get() = data.toHexString()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WireCompiledInstruction) return false
        return programIdIndex == other.programIdIndex &&
            accountKeyIndexes == other.accountKeyIndexes &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = programIdIndex
        result = 31 * result + accountKeyIndexes.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/**
 * Decoded Solana legacy (unversioned) wire message.
 */
data class DecodedLegacyMessage(
    val header: WireMessageHeader,
    val accountKeys: List<String>,
    val recentBlockhash: String,
    val instructions: List<WireCompiledInstruction>,
)

/**
 * Decoded full Solana legacy wire transaction (signatures + message).
 */
data class DecodedLegacyTransaction(
    val signatures: List<ByteArray>,
    val messageOffset: Int,
    val message: DecodedLegacyMessage,
) {
    val signaturesHex: List<String>
        get() = signatures.map { it.toHexString() }
}

internal class WireByteCursor(
    private val data: ByteArray,
    initialOffset: Int = 0,
) {
    init {
        require(initialOffset in 0..data.size) {
            "Wire cursor offset $initialOffset out of bounds for ${data.size} bytes"
        }
    }

    var offset: Int = initialOffset
        private set

    val remaining: Int
        get() = data.size - offset

    fun peekU8(): Int {
        require(remaining >= 1) { "Unexpected EOF peeking wire byte at offset $offset" }
        return data[offset].toInt() and 0xFF
    }

    fun readU8(): Int {
        require(remaining >= 1) { "Unexpected EOF reading u8 at offset $offset" }
        return data[offset++].toInt() and 0xFF
    }

    fun readBytes(length: Int): ByteArray {
        require(length >= 0 && length <= remaining) {
            "Unexpected EOF at offset $offset: needed $length bytes, remaining $remaining"
        }
        val slice = data.copyOfRange(offset, offset + length)
        offset += length
        return slice
    }

    fun readCompactU16(): Int {
        val decoded = CompactU16.decode(data, offset)
        offset += decoded.bytesRead
        return decoded.value
    }

    fun readPubkey(): String = Base58Codec.encodePubkey(readBytes(SquadsConstants.PUBKEY_LENGTH))

    fun readHeader(): WireMessageHeader = WireMessageHeader(
        numRequiredSignatures = readU8(),
        numReadonlySignedAccounts = readU8(),
        numReadonlyUnsignedAccounts = readU8(),
    )

    fun readAccountKeys(): List<String> {
        val count = readCompactU16()
        require(count * SquadsConstants.PUBKEY_LENGTH <= remaining) {
            "Wire account key count $count exceeds remaining $remaining bytes"
        }
        return List(count) { readPubkey() }
    }

    fun readInstructions(): List<WireCompiledInstruction> {
        val count = readCompactU16()
        require(count <= remaining) {
            "Wire instruction count $count exceeds remaining $remaining bytes"
        }
        return List(count) {
            val programIdIndex = readU8()
            val accountCount = readCompactU16()
            require(accountCount <= remaining) {
                "Instruction account index count $accountCount exceeds remaining $remaining bytes"
            }
            val accountIndexes = List(accountCount) { readU8() }
            val dataLen = readCompactU16()
            val ixData = readBytes(dataLen)
            WireCompiledInstruction(
                programIdIndex = programIdIndex,
                accountKeyIndexes = accountIndexes,
                data = ixData,
            )
        }
    }

    fun readSignatures(): List<ByteArray> {
        val count = readCompactU16()
        require(count * SquadsConstants.SIGNATURE_LENGTH <= remaining) {
            "Signature count $count exceeds remaining $remaining bytes"
        }
        return List(count) { readBytes(SquadsConstants.SIGNATURE_LENGTH) }
    }
}

/**
 * Pure Kotlin decoder for Solana legacy wire transactions and messages.
 */
object LegacyMessageDecoder {

    fun decodeMessage(data: ByteArray, startOffset: Int = 0): DecodedLegacyMessage {
        val cursor = WireByteCursor(data, startOffset)
        val firstByte = cursor.peekU8()
        require((firstByte and 0x80) == 0) {
            "Expected legacy Solana message, but found version prefix byte 0x${firstByte.toString(16)}"
        }
        val header = cursor.readHeader()
        val accountKeys = cursor.readAccountKeys()
        val recentBlockhash = cursor.readPubkey()
        val instructions = cursor.readInstructions()
        return DecodedLegacyMessage(
            header = header,
            accountKeys = accountKeys,
            recentBlockhash = recentBlockhash,
            instructions = instructions,
        )
    }

    fun decodeTransaction(data: ByteArray): DecodedLegacyTransaction {
        val cursor = WireByteCursor(data, 0)
        val signatures = cursor.readSignatures()
        val messageOffset = cursor.offset
        val message = decodeMessage(data, messageOffset)
        return DecodedLegacyTransaction(
            signatures = signatures,
            messageOffset = messageOffset,
            message = message,
        )
    }
}
