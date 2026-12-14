package app.gatolana.mobile.solana.squads

/**
 * Compiled instruction inside a Squads v4 `VaultTransactionMessage`.
 */
data class SquadsCompiledInstruction(
    val programIdIndex: Int,
    val accountIndexes: List<Int>,
    val data: ByteArray,
) {
    val dataHex: String
        get() = data.toHexString()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SquadsCompiledInstruction) return false
        return programIdIndex == other.programIdIndex &&
            accountIndexes == other.accountIndexes &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = programIdIndex
        result = 31 * result + accountIndexes.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/**
 * Address Lookup Table entry inside a Squads v4 `VaultTransactionMessage`.
 */
data class SquadsAddressTableLookup(
    val accountKey: String,
    val writableIndexes: List<Int>,
    val readonlyIndexes: List<Int>,
)

/**
 * Decoded Squads v4 `VaultTransactionMessage` embedded inside a `VaultTransaction` account.
 */
data class DecodedVaultTransactionMessage(
    val numSigners: Int,
    val numWritableSigners: Int,
    val numWritableNonSigners: Int,
    val accountKeys: List<String>,
    val instructions: List<SquadsCompiledInstruction>,
    val addressTableLookups: List<SquadsAddressTableLookup>,
    val bytesRead: Int,
) {
    /**
     * Matches `@sqds/multisig` `isSignerIndex`.
     */
    fun isSignerIndex(index: Int): Boolean = index in 0 until numSigners

    /**
     * Matches `@sqds/multisig` `isStaticWritableIndex`:
     * - `[0, numWritableSigners)` -> writable signer
     * - `[numWritableSigners, numSigners)` -> readonly signer
     * - `[numSigners, numSigners + numWritableNonSigners)` -> writable non-signer
     * - `[numSigners + numWritableNonSigners, accountKeys.size)` -> readonly non-signer
     */
    fun isStaticWritableIndex(index: Int): Boolean {
        if (index < 0 || index >= accountKeys.size) return false
        if (index < numWritableSigners) return true
        if (index >= numSigners) {
            val indexIntoNonSigners = index - numSigners
            return indexIntoNonSigners < numWritableNonSigners
        }
        return false
    }

    /**
     * Returns the static program ID for [instruction], or null if [instruction.programIdIndex]
     * points into an Address Lookup Table account (resolved by `InstructionResolver`).
     */
    fun staticProgramIdOf(instruction: SquadsCompiledInstruction): String? =
        accountKeys.getOrNull(instruction.programIdIndex)
}

/**
 * Pure Kotlin Borsh decoder for Squads v4 `VaultTransactionMessage`.
 *
 * Exact byte layout (verified against @sqds/multisig v2.1.4):
 * - `u8` `numSigners`
 * - `u8` `numWritableSigners`
 * - `u8` `numWritableNonSigners`
 * - `Vec<Pubkey>` `accountKeys` (`u32` len + 32B keys)
 * - `Vec<MultisigCompiledInstruction>` `instructions`:
 *     - `u8` `programIdIndex`
 *     - `Vec<u8>` `accountIndexes` (`u32` len + bytes)
 *     - `Vec<u8>` `data` (`u32` len + bytes)
 * - `Vec<MultisigMessageAddressTableLookup>` `addressTableLookups`:
 *     - 32B `accountKey`
 *     - `Vec<u8>` `writableIndexes` (`u32` len + bytes)
 *     - `Vec<u8>` `readonlyIndexes` (`u32` len + bytes)
 */
object VaultMessageDecoder {
    fun decode(data: ByteArray, offset: Int = 0): DecodedVaultTransactionMessage {
        val reader = BorshReader(data, offset)

        val numSigners = reader.readU8()
        val numWritableSigners = reader.readU8()
        val numWritableNonSigners = reader.readU8()

        val accountKeys = reader.readPubkeyVec()

        require(numWritableSigners <= numSigners) {
            "Invalid VaultTransactionMessage header: numWritableSigners ($numWritableSigners) > numSigners ($numSigners)"
        }
        require(numSigners + numWritableNonSigners <= accountKeys.size) {
            "Invalid VaultTransactionMessage header: numSigners ($numSigners) + numWritableNonSigners ($numWritableNonSigners) > accountKeys.size (${accountKeys.size})"
        }

        val instructionCount = reader.readU32Length(minBytesPerItem = 9) // u8 + u32 + u32
        val instructions = List(instructionCount) {
            val programIdIndex = reader.readU8()
            val accountIndexes = reader.readU8List()
            val ixData = reader.readByteVec()
            SquadsCompiledInstruction(
                programIdIndex = programIdIndex,
                accountIndexes = accountIndexes,
                data = ixData,
            )
        }

        val lookupCount = reader.readU32Length(minBytesPerItem = SquadsConstants.PUBKEY_LENGTH + 8)
        val addressTableLookups = List(lookupCount) {
            val accountKey = reader.readPubkey()
            val writableIndexes = reader.readU8List()
            val readonlyIndexes = reader.readU8List()
            SquadsAddressTableLookup(
                accountKey = accountKey,
                writableIndexes = writableIndexes,
                readonlyIndexes = readonlyIndexes,
            )
        }

        return DecodedVaultTransactionMessage(
            numSigners = numSigners,
            numWritableSigners = numWritableSigners,
            numWritableNonSigners = numWritableNonSigners,
            accountKeys = accountKeys,
            instructions = instructions,
            addressTableLookups = addressTableLookups,
            bytesRead = reader.offset - offset,
        )
    }
}
