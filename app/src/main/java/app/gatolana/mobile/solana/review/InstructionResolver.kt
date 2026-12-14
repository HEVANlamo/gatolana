package app.gatolana.mobile.solana.review

import app.gatolana.mobile.solana.squads.Base58Codec
import app.gatolana.mobile.solana.squads.DecodedVaultTransactionMessage
import app.gatolana.mobile.solana.squads.SquadsAddressTableLookup
import app.gatolana.mobile.solana.squads.SquadsCompiledInstruction
import app.gatolana.mobile.solana.squads.SquadsConstants
import app.gatolana.mobile.solana.squads.toHexString

/**
 * Resolved account key participating in an instruction or transaction message.
 */
data class ResolvedAccountKey(
    val pubkey: String,
    val isSigner: Boolean,
    val isWritable: Boolean,
    val fromLookupTable: Boolean = false,
)

/**
 * Fully resolved instruction with program ID, resolved accounts, and raw instruction payload.
 */
data class ResolvedInstruction(
    val index: Int,
    val programId: String,
    val accounts: List<ResolvedAccountKey>,
    val data: ByteArray,
    val programLabel: String,
    val hasUnresolvedAccounts: Boolean = false,
) {
    val dataHex: String
        get() = data.toHexString()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ResolvedInstruction) return false
        return index == other.index &&
            programId == other.programId &&
            accounts == other.accounts &&
            programLabel == other.programLabel &&
            hasUnresolvedAccounts == other.hasUnresolvedAccounts &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = index
        result = 31 * result + programId.hashCode()
        result = 31 * result + accounts.hashCode()
        result = 31 * result + data.contentHashCode()
        result = 31 * result + programLabel.hashCode()
        result = 31 * result + hasUnresolvedAccounts.hashCode()
        return result
    }
}

/**
 * Resolution summary for static + Address Lookup Table (ALT) accounts.
 */
data class ResolvedMessageAccounts(
    val allAccounts: List<ResolvedAccountKey>,
    val staticCount: Int,
    val lookupWritableCount: Int,
    val lookupReadonlyCount: Int,
    val missingLookupTables: List<String>,
    val warnings: List<String>,
)

/**
 * Resolves static account keys and Solana Address Lookup Tables (skipping the 56-byte ALT header)
 * into flat indexed account tables and [ResolvedInstruction] entries.
 */
object InstructionResolver {
    /**
     * Solana Address Lookup Table on-chain account metadata header size:
     * u32 typeIndex (4) + u64 deactivationSlot (8) + u64 lastExtendedSlot (8) +
     * u8 lastExtendedSlotStartIndex (1) + u8 authorityOption (1) + 32B authority + 2B padding = 56 bytes.
     */
    const val ALT_METADATA_HEADER_BYTES = 56
    private const val UNRESOLVED_ACCOUNT_PREFIX = "unresolved:"

    /**
     * Parses raw Solana Address Lookup Table on-chain account bytes into its list of Base58 addresses.
     */
    fun parseAddressLookupTableAddresses(rawAccountData: ByteArray): List<String> {
        require(rawAccountData.size >= ALT_METADATA_HEADER_BYTES) {
            "ALT account data too short: ${rawAccountData.size} bytes (minimum $ALT_METADATA_HEADER_BYTES)"
        }
        val addressBytesLen = rawAccountData.size - ALT_METADATA_HEADER_BYTES
        require(addressBytesLen % SquadsConstants.PUBKEY_LENGTH == 0) {
            "ALT address section length $addressBytesLen is not a multiple of ${SquadsConstants.PUBKEY_LENGTH}"
        }
        val count = addressBytesLen / SquadsConstants.PUBKEY_LENGTH
        return List(count) { i ->
            val start = ALT_METADATA_HEADER_BYTES + i * SquadsConstants.PUBKEY_LENGTH
            Base58Codec.encodePubkey(
                rawAccountData.copyOfRange(start, start + SquadsConstants.PUBKEY_LENGTH)
            )
        }
    }

    /**
     * Resolves a Squads v4 [DecodedVaultTransactionMessage] using raw ALT account byte arrays.
     */
    fun resolveVaultMessageFromRawAlts(
        message: DecodedVaultTransactionMessage,
        rawAltAccountsByKey: Map<String, ByteArray>,
    ): Pair<ResolvedMessageAccounts, List<ResolvedInstruction>> {
        val parsedAlts = rawAltAccountsByKey.mapValues { (_, bytes) ->
            parseAddressLookupTableAddresses(bytes)
        }
        return resolveVaultMessage(message, parsedAlts)
    }

    /**
     * Resolves a Squads v4 [DecodedVaultTransactionMessage] using pre-parsed ALT address lists.
     *
     * Exact Solana v0 / Squads `MessageAccountKeys` ordering:
     * 1. Static `message.accountKeys`
     * 2. Writable ALT keys across all `addressTableLookups`
     * 3. Readonly ALT keys across all `addressTableLookups`
     */
    fun resolveVaultMessage(
        message: DecodedVaultTransactionMessage,
        lookupTablesByKey: Map<String, List<String>> = emptyMap(),
    ): Pair<ResolvedMessageAccounts, List<ResolvedInstruction>> {
        val staticAccounts = message.accountKeys.mapIndexed { index, pubkey ->
            ResolvedAccountKey(
                pubkey = pubkey,
                isSigner = message.isSignerIndex(index),
                isWritable = message.isStaticWritableIndex(index),
                fromLookupTable = false,
            )
        }
        return resolveCompiledInstructions(
            staticAccounts = staticAccounts,
            instructions = message.instructions,
            addressTableLookups = message.addressTableLookups,
            lookupTablesByKey = lookupTablesByKey,
        )
    }

    /**
     * Generic resolution entry point reusable for both Squads `VaultTransactionMessage` and
     * standard wire v0 / legacy messages.
     */
    fun resolveCompiledInstructions(
        staticAccounts: List<ResolvedAccountKey>,
        instructions: List<SquadsCompiledInstruction>,
        addressTableLookups: List<SquadsAddressTableLookup> = emptyList(),
        lookupTablesByKey: Map<String, List<String>> = emptyMap(),
    ): Pair<ResolvedMessageAccounts, List<ResolvedInstruction>> {
        val writableFromLookups = mutableListOf<ResolvedAccountKey>()
        val readonlyFromLookups = mutableListOf<ResolvedAccountKey>()
        val missingTables = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        for (lookup in addressTableLookups) {
            val tableAddresses = lookupTablesByKey[lookup.accountKey]
            if (tableAddresses == null) {
                missingTables.add(lookup.accountKey)
                warnings.add(
                    "Address Lookup Table ${abbreviateAddress(lookup.accountKey)} was not fetched; " +
                        "${lookup.writableIndexes.size + lookup.readonlyIndexes.size} account(s) could not be resolved."
                )
                for (wIdx in lookup.writableIndexes) {
                    writableFromLookups.add(
                        ResolvedAccountKey(
                            pubkey = "$UNRESOLVED_ACCOUNT_PREFIX${lookup.accountKey}:$wIdx",
                            isSigner = false,
                            isWritable = true,
                            fromLookupTable = true,
                        )
                    )
                }
                for (rIdx in lookup.readonlyIndexes) {
                    readonlyFromLookups.add(
                        ResolvedAccountKey(
                            pubkey = "$UNRESOLVED_ACCOUNT_PREFIX${lookup.accountKey}:$rIdx",
                            isSigner = false,
                            isWritable = false,
                            fromLookupTable = true,
                        )
                    )
                }
                continue
            }

            for (wIdx in lookup.writableIndexes) {
                val addr = tableAddresses.getOrNull(wIdx)
                if (addr == null) {
                    warnings.add(
                        "ALT ${abbreviateAddress(lookup.accountKey)} out-of-range writable index $wIdx."
                    )
                    writableFromLookups.add(
                        ResolvedAccountKey(
                            pubkey = "$UNRESOLVED_ACCOUNT_PREFIX${lookup.accountKey}:$wIdx",
                            isSigner = false,
                            isWritable = true,
                            fromLookupTable = true,
                        )
                    )
                } else {
                    writableFromLookups.add(
                        ResolvedAccountKey(
                            pubkey = addr,
                            isSigner = false,
                            isWritable = true,
                            fromLookupTable = true,
                        )
                    )
                }
            }

            for (rIdx in lookup.readonlyIndexes) {
                val addr = tableAddresses.getOrNull(rIdx)
                if (addr == null) {
                    warnings.add(
                        "ALT ${abbreviateAddress(lookup.accountKey)} out-of-range readonly index $rIdx."
                    )
                    readonlyFromLookups.add(
                        ResolvedAccountKey(
                            pubkey = "$UNRESOLVED_ACCOUNT_PREFIX${lookup.accountKey}:$rIdx",
                            isSigner = false,
                            isWritable = false,
                            fromLookupTable = true,
                        )
                    )
                } else {
                    readonlyFromLookups.add(
                        ResolvedAccountKey(
                            pubkey = addr,
                            isSigner = false,
                            isWritable = false,
                            fromLookupTable = true,
                        )
                    )
                }
            }
        }

        val allAccounts = staticAccounts + writableFromLookups + readonlyFromLookups

        val resolvedInstructions = instructions.mapIndexed { ixIndex, compiled ->
            var hasUnresolved = false
            val programAccount = allAccounts.getOrNull(compiled.programIdIndex)
            val programId = if (programAccount != null && !isUnresolvedPlaceholder(programAccount.pubkey)) {
                programAccount.pubkey
            } else {
                hasUnresolved = true
                programAccount?.pubkey ?: "${UNRESOLVED_ACCOUNT_PREFIX}program:${compiled.programIdIndex}"
            }

            val resolvedAccounts = compiled.accountIndexes.map { accIdx ->
                val acc = allAccounts.getOrNull(accIdx)
                if (acc == null) {
                    hasUnresolved = true
                    ResolvedAccountKey(
                        pubkey = "${UNRESOLVED_ACCOUNT_PREFIX}account:$accIdx",
                        isSigner = false,
                        isWritable = false,
                        fromLookupTable = accIdx >= staticAccounts.size,
                    )
                } else {
                    if (isUnresolvedPlaceholder(acc.pubkey)) {
                        hasUnresolved = true
                    }
                    acc
                }
            }

            ResolvedInstruction(
                index = ixIndex,
                programId = programId,
                accounts = resolvedAccounts,
                data = compiled.data,
                programLabel = resolveProgramLabel(programId),
                hasUnresolvedAccounts = hasUnresolved,
            )
        }

        val resolvedMeta = ResolvedMessageAccounts(
            allAccounts = allAccounts,
            staticCount = staticAccounts.size,
            lookupWritableCount = writableFromLookups.size,
            lookupReadonlyCount = readonlyFromLookups.size,
            missingLookupTables = missingTables.distinct(),
            warnings = warnings.distinct(),
        )

        return resolvedMeta to resolvedInstructions
    }

    fun isUnresolvedPlaceholder(pubkey: String): Boolean =
        pubkey.startsWith(UNRESOLVED_ACCOUNT_PREFIX)

    fun resolveProgramLabel(programId: String): String = when (programId) {
        SquadsConstants.SYSTEM_PROGRAM_ID -> "System Program"
        SquadsConstants.SPL_TOKEN_PROGRAM_ID -> "SPL Token"
        SquadsConstants.TOKEN_2022_PROGRAM_ID -> "Token-2022"
        SquadsConstants.ASSOCIATED_TOKEN_PROGRAM_ID -> "Associated Token Program"
        SquadsConstants.SQUADS_V4_PROGRAM_ID -> "Squads v4"
        SquadsConstants.COMPUTE_BUDGET_PROGRAM_ID -> "Compute Budget"
        SquadsConstants.MEMO_PROGRAM_ID,
        SquadsConstants.MEMO_V1_PROGRAM_ID -> "SPL Memo"
        SquadsConstants.JUPITER_V6_PROGRAM_ID,
        SquadsConstants.JUPITER_V4_PROGRAM_ID -> "Jupiter Aggregator"
        else -> if (isUnresolvedPlaceholder(programId)) "Unresolved Program" else "Unknown Program"
    }

    internal fun abbreviateAddress(address: String): String =
        if (address.length > 12) "${address.take(4)}...${address.takeLast(4)}" else address
}
