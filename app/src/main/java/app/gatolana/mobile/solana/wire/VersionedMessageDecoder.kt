package app.gatolana.mobile.solana.wire

/**
 * Address Lookup Table (ALT) reference inside a Solana v0 transaction message.
 */
data class WireAddressTableLookup(
    val accountKey: String,
    val writableIndexes: List<Int>,
    val readonlyIndexes: List<Int>,
)

/**
 * Decoded Solana versioned v0 transaction message.
 */
data class DecodedV0Message(
    val version: Int,
    val versionPrefixByte: Int,
    val header: WireMessageHeader,
    val staticAccountKeys: List<String>,
    val recentBlockhash: String,
    val compiledInstructions: List<WireCompiledInstruction>,
    val addressTableLookups: List<WireAddressTableLookup>,
)

/**
 * Decoded full Solana versioned v0 wire transaction (signatures + v0 message).
 */
data class DecodedV0Transaction(
    val signatures: List<ByteArray>,
    val messageOffset: Int,
    val message: DecodedV0Message,
) {
    val signaturesHex: List<String>
        get() = signatures.map { it.toHexString() }
}

/**
 * Combined static + Address Lookup Table (ALT) account resolution for v0 messages.
 */
data class ResolvedV0Accounts(
    val allAccountKeys: List<String>,
    val writableFromAlt: List<String>,
    val readonlyFromAlt: List<String>,
)

/**
 * Discriminated union for decoding arbitrary legacy or v0 wire transactions.
 */
sealed interface DecodedWireEnvelope {
    data class Legacy(val transaction: DecodedLegacyTransaction) : DecodedWireEnvelope
    data class VersionedV0(val transaction: DecodedV0Transaction) : DecodedWireEnvelope
}

private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }

/**
 * Pure Kotlin decoder for Solana v0 wire transactions, messages, and Address Lookup Tables.
 */
object VersionedMessageDecoder {

    const val ALT_METADATA_HEADER_BYTES = 56
    private const val PUBKEY_SIZE = 32

    fun decodeMessage(data: ByteArray, startOffset: Int = 0): DecodedV0Message {
        val cursor = WireByteCursor(data, startOffset)
        val versionPrefixByte = cursor.readU8()
        require((versionPrefixByte and 0x80) != 0) {
            "Expected versioned Solana message prefix (>= 0x80), got 0x${versionPrefixByte.toString(16)}"
        }
        val version = versionPrefixByte and 0x7F
        require(version == 0) {
            "Unsupported Solana transaction message version: $version"
        }

        val header = cursor.readHeader()
        val staticAccountKeys = cursor.readAccountKeys()
        val recentBlockhash = cursor.readPubkey()
        val compiledInstructions = cursor.readInstructions()

        val lookupCount = cursor.readCompactU16()
        require(lookupCount * PUBKEY_SIZE <= cursor.remaining) {
            "Address table lookup count $lookupCount exceeds remaining ${cursor.remaining} bytes"
        }
        val addressTableLookups = List(lookupCount) {
            val accountKey = cursor.readPubkey()
            val writableCount = cursor.readCompactU16()
            require(writableCount <= cursor.remaining) {
                "ALT writable index count $writableCount exceeds remaining ${cursor.remaining} bytes"
            }
            val writableIndexes = List(writableCount) { cursor.readU8() }
            val readonlyCount = cursor.readCompactU16()
            require(readonlyCount <= cursor.remaining) {
                "ALT readonly index count $readonlyCount exceeds remaining ${cursor.remaining} bytes"
            }
            val readonlyIndexes = List(readonlyCount) { cursor.readU8() }
            WireAddressTableLookup(
                accountKey = accountKey,
                writableIndexes = writableIndexes,
                readonlyIndexes = readonlyIndexes,
            )
        }

        return DecodedV0Message(
            version = version,
            versionPrefixByte = versionPrefixByte,
            header = header,
            staticAccountKeys = staticAccountKeys,
            recentBlockhash = recentBlockhash,
            compiledInstructions = compiledInstructions,
            addressTableLookups = addressTableLookups,
        )
    }

    fun decodeTransaction(data: ByteArray): DecodedV0Transaction {
        val cursor = WireByteCursor(data, 0)
        val signatures = cursor.readSignatures()
        val messageOffset = cursor.offset
        val message = decodeMessage(data, messageOffset)
        return DecodedV0Transaction(
            signatures = signatures,
            messageOffset = messageOffset,
            message = message,
        )
    }

    /**
     * Parses raw Solana Address Lookup Table account bytes, skipping the 56-byte metadata header.
     */
    fun parseAddressLookupTableAccount(rawAltAccountData: ByteArray): List<String> {
        require(rawAltAccountData.size >= ALT_METADATA_HEADER_BYTES) {
            "ALT account data too short: ${rawAltAccountData.size} bytes (minimum $ALT_METADATA_HEADER_BYTES)"
        }
        val payloadLen = rawAltAccountData.size - ALT_METADATA_HEADER_BYTES
        require(payloadLen % PUBKEY_SIZE == 0) {
            "ALT address table length $payloadLen is not divisible by $PUBKEY_SIZE"
        }
        val count = payloadLen / PUBKEY_SIZE
        val cursor = WireByteCursor(rawAltAccountData, ALT_METADATA_HEADER_BYTES)
        return List(count) { cursor.readPubkey() }
    }

    /**
     * Resolves full Solana v0 message account order:
     * static keys -> writable ALT lookups -> readonly ALT lookups.
     */
    fun resolveAccountKeys(
        message: DecodedV0Message,
        lookupTablesByKey: Map<String, List<String>>,
    ): ResolvedV0Accounts {
        val writableFromAlt = mutableListOf<String>()
        val readonlyFromAlt = mutableListOf<String>()

        for (lookup in message.addressTableLookups) {
            val table = lookupTablesByKey[lookup.accountKey]
                ?: throw IllegalArgumentException("Missing Address Lookup Table ${lookup.accountKey}")
            for (wIdx in lookup.writableIndexes) {
                require(wIdx in table.indices) {
                    "ALT writable index $wIdx out of bounds for table ${lookup.accountKey} (size ${table.size})"
                }
                writableFromAlt.add(table[wIdx])
            }
            for (rIdx in lookup.readonlyIndexes) {
                require(rIdx in table.indices) {
                    "ALT readonly index $rIdx out of bounds for table ${lookup.accountKey} (size ${table.size})"
                }
                readonlyFromAlt.add(table[rIdx])
            }
        }

        val allKeys = buildList(message.staticAccountKeys.size + writableFromAlt.size + readonlyFromAlt.size) {
            addAll(message.staticAccountKeys)
            addAll(writableFromAlt)
            addAll(readonlyFromAlt)
        }

        return ResolvedV0Accounts(
            allAccountKeys = allKeys,
            writableFromAlt = writableFromAlt,
            readonlyFromAlt = readonlyFromAlt,
        )
    }

    fun decodeAnyWireTransaction(data: ByteArray): DecodedWireEnvelope {
        val cursor = WireByteCursor(data, 0)
        cursor.readSignatures()
        val prefix = cursor.peekU8()
        return if ((prefix and 0x80) != 0) {
            DecodedWireEnvelope.VersionedV0(decodeTransaction(data))
        } else {
            DecodedWireEnvelope.Legacy(LegacyMessageDecoder.decodeTransaction(data))
        }
    }
}
