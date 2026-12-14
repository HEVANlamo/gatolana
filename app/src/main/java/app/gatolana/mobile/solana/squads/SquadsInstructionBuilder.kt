package app.gatolana.mobile.solana.squads

import app.gatolana.mobile.data.VoteAction

/**
 * Solana instruction account metadata.
 */
data class SolanaAccountMeta(
    val pubkey: String,
    val isSigner: Boolean,
    val isWritable: Boolean,
)

/**
 * Standalone Solana instruction representation.
 */
data class SolanaInstruction(
    val programId: String,
    val accounts: List<SolanaAccountMeta>,
    val data: ByteArray,
) {
    val dataHex: String
        get() = data.toHexString()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SolanaInstruction) return false
        return programId == other.programId &&
            accounts == other.accounts &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = programId.hashCode()
        result = 31 * result + accounts.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/**
 * Output of local unsigned transaction compilation.
 */
data class UnsignedTransactionBuildResult(
    val unsignedTransactionBytes: ByteArray,
    val serializedMessageBytes: ByteArray,
    val proposalPda: String,
    val serializedByteLength: Int,
    val exceedsMaxTxSize: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UnsignedTransactionBuildResult) return false
        return proposalPda == other.proposalPda &&
            serializedByteLength == other.serializedByteLength &&
            exceedsMaxTxSize == other.exceedsMaxTxSize &&
            unsignedTransactionBytes.contentEquals(other.unsignedTransactionBytes) &&
            serializedMessageBytes.contentEquals(other.serializedMessageBytes)
    }

    override fun hashCode(): Int {
        var result = unsignedTransactionBytes.contentHashCode()
        result = 31 * result + serializedMessageBytes.contentHashCode()
        result = 31 * result + proposalPda.hashCode()
        result = 31 * result + serializedByteLength
        result = 31 * result + exceedsMaxTxSize.hashCode()
        return result
    }
}

/**
 * Result of independently verifying unsigned wire transaction bytes before forwarding to MWA.
 */
sealed class VoteTransactionValidationResult {
    data class Valid(
        val action: VoteAction,
        val multisigPda: String,
        val proposalPda: String,
        val memberWallet: String,
        val includesExecute: Boolean,
        val memo: String?,
        val instructionCount: Int,
    ) : VoteTransactionValidationResult()

    data class Invalid(val reason: String) : VoteTransactionValidationResult()
}

/**
 * Pure Kotlin Squads v4 instruction builder, legacy unsigned transaction compiler, and
 * independent transaction validator (Amendment v1.1 Section 1).
 *
 * Allows Android to:
 * 1. Locally build `proposalApprove`, `proposalReject`, `proposalCancel`, and
 *    `vaultTransactionExecute` instructions and unsigned transactions with zero server trust.
 * 2. Independently deserialize and validate any server-provided unsigned transaction bytes
 *    against the reviewed `multisigPda`, `transactionIndex`, `memberWallet`, and `VoteAction`
 *    before handing bytes to MWA / Seeker Connect.
 */
object SquadsInstructionBuilder {

    fun buildProposalApproveInstruction(
        multisigPda: String,
        transactionIndex: ULong,
        memberWallet: String,
        memo: String? = null,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): SolanaInstruction {
        val proposalPda = SquadsPda.getProposalPda(multisigPda, transactionIndex, programId).address
        val data = BorshWriter()
            .writeBytes(SquadsConstants.IX_PROPOSAL_APPROVE)
            .writeOptionString(memo)
            .toByteArray()

        return SolanaInstruction(
            programId = programId,
            accounts = listOf(
                SolanaAccountMeta(pubkey = multisigPda, isSigner = false, isWritable = false),
                SolanaAccountMeta(pubkey = memberWallet, isSigner = true, isWritable = true),
                SolanaAccountMeta(pubkey = proposalPda, isSigner = false, isWritable = true),
            ),
            data = data,
        )
    }

    fun buildProposalRejectInstruction(
        multisigPda: String,
        transactionIndex: ULong,
        memberWallet: String,
        memo: String? = null,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): SolanaInstruction {
        val proposalPda = SquadsPda.getProposalPda(multisigPda, transactionIndex, programId).address
        val data = BorshWriter()
            .writeBytes(SquadsConstants.IX_PROPOSAL_REJECT)
            .writeOptionString(memo)
            .toByteArray()

        return SolanaInstruction(
            programId = programId,
            accounts = listOf(
                SolanaAccountMeta(pubkey = multisigPda, isSigner = false, isWritable = false),
                SolanaAccountMeta(pubkey = memberWallet, isSigner = true, isWritable = true),
                SolanaAccountMeta(pubkey = proposalPda, isSigner = false, isWritable = true),
            ),
            data = data,
        )
    }

    fun buildProposalCancelInstruction(
        multisigPda: String,
        transactionIndex: ULong,
        memberWallet: String,
        memo: String? = null,
        useV2: Boolean = false,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): SolanaInstruction {
        val proposalPda = SquadsPda.getProposalPda(multisigPda, transactionIndex, programId).address
        val discriminator = if (useV2) {
            SquadsConstants.IX_PROPOSAL_CANCEL_V2
        } else {
            SquadsConstants.IX_PROPOSAL_CANCEL
        }
        val data = BorshWriter()
            .writeBytes(discriminator)
            .writeOptionString(memo)
            .toByteArray()

        val accounts = buildList {
            add(SolanaAccountMeta(pubkey = multisigPda, isSigner = false, isWritable = false))
            add(SolanaAccountMeta(pubkey = memberWallet, isSigner = true, isWritable = true))
            add(SolanaAccountMeta(pubkey = proposalPda, isSigner = false, isWritable = true))
            if (useV2) {
                add(
                    SolanaAccountMeta(
                        pubkey = SquadsConstants.SYSTEM_PROGRAM_ID,
                        isSigner = false,
                        isWritable = false,
                    )
                )
            }
        }

        return SolanaInstruction(
            programId = programId,
            accounts = accounts,
            data = data,
        )
    }

    /**
     * Builds a `vaultTransactionExecute` instruction with exact remaining accounts ordering
     * matching `@sqds/multisig` `accountsForTransactionExecute`:
     * 1. Fixed accounts: `multisig`, `proposal` (writable), `transaction`, `member` (signer).
     * 2. Remaining accounts:
     *    a. ALT table addresses (readonly non-signer).
     *    b. Static `message.accountKeys` (vault PDA and ephemeral signer PDAs stripped of signer flag).
     *    c. Per ALT lookup: writable loaded addresses, then readonly loaded addresses.
     */
    fun buildVaultTransactionExecuteInstruction(
        vaultTransaction: DecodedVaultTransaction,
        memberWallet: String,
        resolvedAltAddressesByTable: Map<String, List<String>> = emptyMap(),
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): SolanaInstruction {
        val multisigPda = vaultTransaction.multisig
        val proposalPda = vaultTransaction.derivedProposalPda(programId).address
        val transactionPda = vaultTransaction.derivedTransactionPda(programId).address
        val vaultPda = vaultTransaction.derivedVaultPda(programId).address
        val ephemeralSignerSet = vaultTransaction.derivedEphemeralSignerPdas(programId)
            .map { it.address }
            .toSet()

        val remainingAccounts = mutableListOf<SolanaAccountMeta>()
        val message = vaultTransaction.message

        // 1. Lookup table accounts themselves
        for (lookup in message.addressTableLookups) {
            remainingAccounts.add(
                SolanaAccountMeta(
                    pubkey = lookup.accountKey,
                    isSigner = false,
                    isWritable = false,
                )
            )
        }

        // 2. Static account keys in message
        for ((index, key) in message.accountKeys.withIndex()) {
            val isSigner = message.isSignerIndex(index) &&
                key != vaultPda &&
                key !in ephemeralSignerSet
            remainingAccounts.add(
                SolanaAccountMeta(
                    pubkey = key,
                    isSigner = isSigner,
                    isWritable = message.isStaticWritableIndex(index),
                )
            )
        }

        // 3. Dynamically loaded ALT accounts (per lookup: writable then readonly)
        for (lookup in message.addressTableLookups) {
            val tableAddresses = resolvedAltAddressesByTable[lookup.accountKey]
                ?: throw IllegalArgumentException(
                    "Missing Address Lookup Table addresses for ${lookup.accountKey}"
                )
            for (wIdx in lookup.writableIndexes) {
                val addr = tableAddresses.getOrNull(wIdx)
                    ?: throw IllegalArgumentException(
                        "ALT ${lookup.accountKey} missing writable index $wIdx"
                    )
                remainingAccounts.add(
                    SolanaAccountMeta(pubkey = addr, isSigner = false, isWritable = true)
                )
            }
            for (rIdx in lookup.readonlyIndexes) {
                val addr = tableAddresses.getOrNull(rIdx)
                    ?: throw IllegalArgumentException(
                        "ALT ${lookup.accountKey} missing readonly index $rIdx"
                    )
                remainingAccounts.add(
                    SolanaAccountMeta(pubkey = addr, isSigner = false, isWritable = false)
                )
            }
        }

        val fixedAccounts = listOf(
            SolanaAccountMeta(pubkey = multisigPda, isSigner = false, isWritable = false),
            SolanaAccountMeta(pubkey = proposalPda, isSigner = false, isWritable = true),
            SolanaAccountMeta(pubkey = transactionPda, isSigner = false, isWritable = false),
            SolanaAccountMeta(pubkey = memberWallet, isSigner = true, isWritable = false),
        )

        return SolanaInstruction(
            programId = programId,
            accounts = fixedAccounts + remainingAccounts,
            data = SquadsConstants.IX_VAULT_TRANSACTION_EXECUTE.copyOf(),
        )
    }

    /**
     * Compiles a list of instructions into a canonical unsigned Solana Legacy wire transaction
     * (empty 64-byte signature slots ready for MWA `signAndSendTransactions` / `signTransactions`).
     */
    fun buildUnsignedLegacyTransaction(
        feePayer: String,
        recentBlockhash: String,
        instructions: List<SolanaInstruction>,
        proposalPda: String = "",
    ): UnsignedTransactionBuildResult {
        require(instructions.isNotEmpty()) { "Transaction must contain at least one instruction" }
        val blockhashBytes = Base58Codec.decodePubkey(recentBlockhash)

        // Merge account privileges across all instructions while preserving deterministic order.
        val metaMap = LinkedHashMap<String, MutableAccountRole>()
        metaMap[feePayer] = MutableAccountRole(pubkey = feePayer, isSigner = true, isWritable = true)

        for (ix in instructions) {
            for (acc in ix.accounts) {
                val existing = metaMap[acc.pubkey]
                if (existing == null) {
                    metaMap[acc.pubkey] = MutableAccountRole(
                        pubkey = acc.pubkey,
                        isSigner = acc.isSigner,
                        isWritable = acc.isWritable,
                    )
                } else {
                    if (acc.isSigner) existing.isSigner = true
                    if (acc.isWritable) existing.isWritable = true
                }
            }
            if (!metaMap.containsKey(ix.programId)) {
                metaMap[ix.programId] = MutableAccountRole(
                    pubkey = ix.programId,
                    isSigner = false,
                    isWritable = false,
                )
            }
        }

        val writableSigners = mutableListOf<MutableAccountRole>()
        val readonlySigners = mutableListOf<MutableAccountRole>()
        val writableNonSigners = mutableListOf<MutableAccountRole>()
        val readonlyNonSigners = mutableListOf<MutableAccountRole>()

        val payerRole = metaMap.remove(feePayer)!!
        writableSigners.add(payerRole)

        for (role in metaMap.values) {
            when {
                role.isSigner && role.isWritable -> writableSigners.add(role)
                role.isSigner && !role.isWritable -> readonlySigners.add(role)
                !role.isSigner && role.isWritable -> writableNonSigners.add(role)
                else -> readonlyNonSigners.add(role)
            }
        }

        val orderedKeys = writableSigners + readonlySigners + writableNonSigners + readonlyNonSigners
        val keyIndexMap = HashMap<String, Int>(orderedKeys.size)
        orderedKeys.forEachIndexed { idx, role -> keyIndexMap[role.pubkey] = idx }

        val numRequiredSignatures = writableSigners.size + readonlySigners.size
        val numReadonlySigned = readonlySigners.size
        val numReadonlyUnsigned = readonlyNonSigners.size

        val msgWriter = BorshWriter(256)
        msgWriter.writeU8(numRequiredSignatures)
        msgWriter.writeU8(numReadonlySigned)
        msgWriter.writeU8(numReadonlyUnsigned)
        msgWriter.writeCompactU16(orderedKeys.size)
        for (role in orderedKeys) {
            msgWriter.writeBytes(Base58Codec.decodePubkey(role.pubkey))
        }
        msgWriter.writeBytes(blockhashBytes)
        msgWriter.writeCompactU16(instructions.size)

        for (ix in instructions) {
            val programIdx = keyIndexMap[ix.programId]
                ?: throw IllegalStateException("Missing compiled program index for ${ix.programId}")
            msgWriter.writeU8(programIdx)
            msgWriter.writeCompactU16(ix.accounts.size)
            for (acc in ix.accounts) {
                val accIdx = keyIndexMap[acc.pubkey]
                    ?: throw IllegalStateException("Missing compiled account index for ${acc.pubkey}")
                msgWriter.writeU8(accIdx)
            }
            msgWriter.writeCompactU16(ix.data.size)
            msgWriter.writeBytes(ix.data)
        }

        val messageBytes = msgWriter.toByteArray()
        val txWriter = BorshWriter(1 + numRequiredSignatures * SquadsConstants.SIGNATURE_LENGTH + messageBytes.size)
        txWriter.writeCompactU16(numRequiredSignatures)
        repeat(numRequiredSignatures) {
            txWriter.writeBytes(ByteArray(SquadsConstants.SIGNATURE_LENGTH))
        }
        txWriter.writeBytes(messageBytes)

        val txBytes = txWriter.toByteArray()
        return UnsignedTransactionBuildResult(
            unsignedTransactionBytes = txBytes,
            serializedMessageBytes = messageBytes,
            proposalPda = proposalPda,
            serializedByteLength = txBytes.size,
            exceedsMaxTxSize = txBytes.size > SquadsConstants.MAX_SOLANA_TX_SIZE_BYTES,
        )
    }

    /**
     * Convenience entry point to build a local unsigned Squads v4 vote (or approve+execute) transaction.
     */
    fun buildUnsignedVoteTransaction(
        multisigPda: String,
        transactionIndex: ULong,
        memberWallet: String,
        action: VoteAction,
        recentBlockhash: String,
        memo: String? = null,
        vaultTransactionForExecute: DecodedVaultTransaction? = null,
        resolvedAltAddressesByTable: Map<String, List<String>> = emptyMap(),
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): UnsignedTransactionBuildResult {
        val proposalPda = SquadsPda.getProposalPda(multisigPda, transactionIndex, programId).address
        val instructions = mutableListOf<SolanaInstruction>()

        when (action) {
            VoteAction.APPROVE -> {
                instructions.add(
                    buildProposalApproveInstruction(
                        multisigPda = multisigPda,
                        transactionIndex = transactionIndex,
                        memberWallet = memberWallet,
                        memo = memo,
                        programId = programId,
                    )
                )
                if (vaultTransactionForExecute != null) {
                    instructions.add(
                        buildVaultTransactionExecuteInstruction(
                            vaultTransaction = vaultTransactionForExecute,
                            memberWallet = memberWallet,
                            resolvedAltAddressesByTable = resolvedAltAddressesByTable,
                            programId = programId,
                        )
                    )
                }
            }
            VoteAction.REJECT -> {
                instructions.add(
                    buildProposalRejectInstruction(
                        multisigPda = multisigPda,
                        transactionIndex = transactionIndex,
                        memberWallet = memberWallet,
                        memo = memo,
                        programId = programId,
                    )
                )
            }
            VoteAction.CANCEL -> {
                instructions.add(
                    buildProposalCancelInstruction(
                        multisigPda = multisigPda,
                        transactionIndex = transactionIndex,
                        memberWallet = memberWallet,
                        memo = memo,
                        useV2 = false,
                        programId = programId,
                    )
                )
            }
            VoteAction.EXECUTE -> {
                val vaultTx = requireNotNull(vaultTransactionForExecute) {
                    "DecodedVaultTransaction is required to build a standalone EXECUTE transaction"
                }
                instructions.add(
                    buildVaultTransactionExecuteInstruction(
                        vaultTransaction = vaultTx,
                        memberWallet = memberWallet,
                        resolvedAltAddressesByTable = resolvedAltAddressesByTable,
                        programId = programId,
                    )
                )
            }
        }

        return buildUnsignedLegacyTransaction(
            feePayer = memberWallet,
            recentBlockhash = recentBlockhash,
            instructions = instructions,
            proposalPda = proposalPda,
        )
    }

    /**
     * Independently deserializes and validates raw unsigned (legacy or v0) Solana wire
     * transaction bytes before signing via MWA.
     *
     * Rejects any transaction that:
     * - fails wire decoding or has trailing garbage bytes,
     * - invokes any unexpected program outside Squads v4 and ComputeBudget,
     * - mismatches the locally derived `proposalPda`, `multisigPda`, `transactionPda`, or `memberWallet`,
     * - mismatches the user's selected [expectedAction] or unexpectedly appends `vaultTransactionExecute`.
     */
    fun validateUnsignedVoteTransaction(
        unsignedTransactionBytes: ByteArray,
        expectedMultisigPda: String,
        expectedTransactionIndex: ULong,
        expectedMemberWallet: String,
        expectedAction: VoteAction,
        expectExecute: Boolean = false,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): VoteTransactionValidationResult {
        val parsed = try {
            parseWireTransaction(unsignedTransactionBytes)
        } catch (e: Exception) {
            return VoteTransactionValidationResult.Invalid(
                "Unable to deserialize unsigned transaction: ${e.message}"
            )
        }

        val expectedProposalPda = SquadsPda.getProposalPda(
            multisigPda = expectedMultisigPda,
            transactionIndex = expectedTransactionIndex,
            programId = programId,
        ).address
        val expectedTransactionPda = SquadsPda.getTransactionPda(
            multisigPda = expectedMultisigPda,
            transactionIndex = expectedTransactionIndex,
            programId = programId,
        ).address

        if (parsed.staticKeys.isEmpty() || parsed.staticKeys[0] != expectedMemberWallet) {
            return VoteTransactionValidationResult.Invalid(
                "Fee payer mismatch: expected $expectedMemberWallet, got ${parsed.staticKeys.firstOrNull()}"
            )
        }

        val signerKeys = parsed.staticKeys.take(parsed.numRequiredSignatures).toSet()
        if (expectedMemberWallet !in signerKeys) {
            return VoteTransactionValidationResult.Invalid(
                "Member wallet $expectedMemberWallet is not listed as a required signer"
            )
        }

        var matchedVoteAction: VoteAction? = null
        var matchedMemo: String? = null
        var sawExecute = false

        for ((ixIdx, ix) in parsed.instructions.withIndex()) {
            val ixProgramId = parsed.staticKeys.getOrNull(ix.programIdIndex)
                ?: return VoteTransactionValidationResult.Invalid(
                    "Instruction $ixIdx references non-static or out-of-range program index ${ix.programIdIndex}"
                )

            if (ixProgramId == SquadsConstants.COMPUTE_BUDGET_PROGRAM_ID) {
                // Only allow SetComputeUnitLimit (2) or SetComputeUnitPrice (3)
                val cbTag = ix.data.firstOrNull()?.toInt()?.and(0xFF)
                if (cbTag != 2 && cbTag != 3) {
                    return VoteTransactionValidationResult.Invalid(
                        "Unsupported ComputeBudget instruction tag $cbTag at index $ixIdx"
                    )
                }
                continue
            }

            if (ixProgramId != programId) {
                return VoteTransactionValidationResult.Invalid(
                    "Unexpected program '$ixProgramId' in vote transaction at instruction $ixIdx"
                )
            }

            if (ix.data.size < SquadsConstants.DISCRIMINATOR_LENGTH) {
                return VoteTransactionValidationResult.Invalid(
                    "Squads instruction $ixIdx data too short (${ix.data.size} bytes)"
                )
            }

            val disc = ix.data.copyOfRange(0, SquadsConstants.DISCRIMINATOR_LENGTH)

            when {
                disc.contentEquals(SquadsConstants.IX_PROPOSAL_APPROVE) ||
                    disc.contentEquals(SquadsConstants.IX_PROPOSAL_REJECT) ||
                    disc.contentEquals(SquadsConstants.IX_PROPOSAL_CANCEL) ||
                    disc.contentEquals(SquadsConstants.IX_PROPOSAL_CANCEL_V2) -> {
                    if (matchedVoteAction != null) {
                        return VoteTransactionValidationResult.Invalid(
                            "Duplicate Squads vote instruction at index $ixIdx"
                        )
                    }
                    val ixAccountKeys = ix.accountIndexes.map { accIdx ->
                        parsed.staticKeys.getOrNull(accIdx)
                            ?: return VoteTransactionValidationResult.Invalid(
                                "Vote instruction $ixIdx references non-static or out-of-range account index $accIdx"
                            )
                    }
                    if (ixAccountKeys.size < 3) {
                        return VoteTransactionValidationResult.Invalid(
                            "Squads vote instruction $ixIdx missing required accounts (got ${ixAccountKeys.size})"
                        )
                    }
                    if (ixAccountKeys[0] != expectedMultisigPda) {
                        return VoteTransactionValidationResult.Invalid(
                            "Multisig account mismatch: expected $expectedMultisigPda, got ${ixAccountKeys[0]}"
                        )
                    }
                    if (ixAccountKeys[1] != expectedMemberWallet) {
                        return VoteTransactionValidationResult.Invalid(
                            "Member account mismatch: expected $expectedMemberWallet, got ${ixAccountKeys[1]}"
                        )
                    }
                    if (ixAccountKeys[2] != expectedProposalPda) {
                        return VoteTransactionValidationResult.Invalid(
                            "Proposal PDA mismatch: expected $expectedProposalPda, got ${ixAccountKeys[2]}"
                        )
                    }
                    if (disc.contentEquals(SquadsConstants.IX_PROPOSAL_CANCEL_V2) &&
                        (ixAccountKeys.size < 4 || ixAccountKeys[3] != SquadsConstants.SYSTEM_PROGRAM_ID)
                    ) {
                        return VoteTransactionValidationResult.Invalid(
                            "proposalCancelV2 missing SystemProgram at account index 3"
                        )
                    }
                    val voteReader = BorshReader(ix.data, SquadsConstants.DISCRIMINATOR_LENGTH)
                    matchedMemo = try {
                        val m = voteReader.readOptionString()
                        if (voteReader.remaining != 0) {
                            return VoteTransactionValidationResult.Invalid(
                                "Unexpected trailing bytes in Squads vote instruction data"
                            )
                        }
                        m
                    } catch (e: Exception) {
                        return VoteTransactionValidationResult.Invalid(
                            "Malformed ProposalVoteArgs memo: ${e.message}"
                        )
                    }
                    matchedVoteAction = when {
                        disc.contentEquals(SquadsConstants.IX_PROPOSAL_APPROVE) -> VoteAction.APPROVE
                        disc.contentEquals(SquadsConstants.IX_PROPOSAL_REJECT) -> VoteAction.REJECT
                        else -> VoteAction.CANCEL
                    }
                }
                disc.contentEquals(SquadsConstants.IX_VAULT_TRANSACTION_EXECUTE) -> {
                    if (sawExecute) {
                        return VoteTransactionValidationResult.Invalid(
                            "Duplicate vaultTransactionExecute instruction at index $ixIdx"
                        )
                    }
                    if (ix.data.size != SquadsConstants.DISCRIMINATOR_LENGTH) {
                        return VoteTransactionValidationResult.Invalid(
                            "Unexpected payload bytes in vaultTransactionExecute"
                        )
                    }
                    if (ix.accountIndexes.size < 4) {
                        return VoteTransactionValidationResult.Invalid(
                            "vaultTransactionExecute missing required accounts"
                        )
                    }
                    // Validate all account indexes are within static + ALT loaded bounds
                    val maxAccountIndex = parsed.staticKeys.size + parsed.altLoadedAccountCount
                    for (accIdx in ix.accountIndexes) {
                        if (accIdx !in 0 until maxAccountIndex) {
                            return VoteTransactionValidationResult.Invalid(
                                "vaultTransactionExecute references out-of-range account index $accIdx"
                            )
                        }
                    }
                    val fixedAccountKeys = ix.accountIndexes.take(4).map { accIdx ->
                        parsed.staticKeys.getOrNull(accIdx)
                            ?: return VoteTransactionValidationResult.Invalid(
                                "vaultTransactionExecute required account $accIdx must be a static key"
                            )
                    }
                    if (fixedAccountKeys[0] != expectedMultisigPda) {
                        return VoteTransactionValidationResult.Invalid(
                            "Execute multisig mismatch: expected $expectedMultisigPda, got ${fixedAccountKeys[0]}"
                        )
                    }
                    if (fixedAccountKeys[1] != expectedProposalPda) {
                        return VoteTransactionValidationResult.Invalid(
                            "Execute proposal mismatch: expected $expectedProposalPda, got ${fixedAccountKeys[1]}"
                        )
                    }
                    if (fixedAccountKeys[2] != expectedTransactionPda) {
                        return VoteTransactionValidationResult.Invalid(
                            "Execute transaction PDA mismatch: expected $expectedTransactionPda, got ${fixedAccountKeys[2]}"
                        )
                    }
                    if (fixedAccountKeys[3] != expectedMemberWallet) {
                        return VoteTransactionValidationResult.Invalid(
                            "Execute member mismatch: expected $expectedMemberWallet, got ${fixedAccountKeys[3]}"
                        )
                    }
                    sawExecute = true
                }
                else -> {
                    return VoteTransactionValidationResult.Invalid(
                        "Unexpected Squads instruction discriminator ${disc.toHexString()} at index $ixIdx"
                    )
                }
            }
        }

        if (expectedAction == VoteAction.EXECUTE) {
            if (!sawExecute || matchedVoteAction != null) {
                return VoteTransactionValidationResult.Invalid(
                    "Expected standalone EXECUTE transaction, got vote=$matchedVoteAction execute=$sawExecute"
                )
            }
            return VoteTransactionValidationResult.Valid(
                action = VoteAction.EXECUTE,
                multisigPda = expectedMultisigPda,
                proposalPda = expectedProposalPda,
                memberWallet = expectedMemberWallet,
                includesExecute = true,
                memo = null,
                instructionCount = parsed.instructions.size,
            )
        }

        if (matchedVoteAction != expectedAction) {
            return VoteTransactionValidationResult.Invalid(
                "Vote action mismatch: expected $expectedAction, got $matchedVoteAction"
            )
        }
        if (expectExecute != sawExecute) {
            return VoteTransactionValidationResult.Invalid(
                "Execute flag mismatch: expected includesExecute=$expectExecute, got $sawExecute"
            )
        }
        if (sawExecute && expectedAction != VoteAction.APPROVE) {
            return VoteTransactionValidationResult.Invalid(
                "vaultTransactionExecute cannot be combined with $expectedAction"
            )
        }

        return VoteTransactionValidationResult.Valid(
            action = expectedAction,
            multisigPda = expectedMultisigPda,
            proposalPda = expectedProposalPda,
            memberWallet = expectedMemberWallet,
            includesExecute = sawExecute,
            memo = matchedMemo,
            instructionCount = parsed.instructions.size,
        )
    }

    private data class MutableAccountRole(
        val pubkey: String,
        var isSigner: Boolean,
        var isWritable: Boolean,
    )

    private data class ParsedWireInstruction(
        val programIdIndex: Int,
        val accountIndexes: List<Int>,
        val data: ByteArray,
    )

    private data class ParsedWireTransaction(
        val numRequiredSignatures: Int,
        val staticKeys: List<String>,
        val instructions: List<ParsedWireInstruction>,
        val altLoadedAccountCount: Int,
    )

    private fun parseWireTransaction(bytes: ByteArray): ParsedWireTransaction {
        require(bytes.isNotEmpty()) { "Empty wire transaction" }
        var pos = 0

        val (sigCount, afterSigCount) = CompactU16Codec.decode(bytes, pos)
        pos = afterSigCount
        val sigBytesNeeded = sigCount * SquadsConstants.SIGNATURE_LENGTH
        require(pos + sigBytesNeeded <= bytes.size) { "Truncated signature array" }
        pos += sigBytesNeeded

        require(pos < bytes.size) { "Missing message payload" }
        val firstMsgByte = bytes[pos].toInt() and 0xFF
        val isVersioned = (firstMsgByte and 0x80) != 0
        if (isVersioned) {
            val version = firstMsgByte and 0x7F
            require(version == 0) { "Unsupported Solana transaction version: $version" }
            pos++
        }

        require(pos + 3 <= bytes.size) { "Truncated message header" }
        val numRequiredSignatures = bytes[pos++].toInt() and 0xFF
        pos += 2 // numReadonlySignedAccounts, numReadonlyUnsignedAccounts
        require(sigCount == numRequiredSignatures) {
            "Signature count ($sigCount) does not match header numRequiredSignatures ($numRequiredSignatures)"
        }

        val (keyCount, afterKeyCount) = CompactU16Codec.decode(bytes, pos)
        pos = afterKeyCount
        require(pos + keyCount * SquadsConstants.PUBKEY_LENGTH <= bytes.size) {
            "Truncated static account keys"
        }
        val staticKeys = List(keyCount) {
            val keySlice = bytes.copyOfRange(pos, pos + SquadsConstants.PUBKEY_LENGTH)
            pos += SquadsConstants.PUBKEY_LENGTH
            Base58Codec.encodePubkey(keySlice)
        }

        require(pos + SquadsConstants.PUBKEY_LENGTH <= bytes.size) { "Truncated recentBlockhash" }
        pos += SquadsConstants.PUBKEY_LENGTH

        val (ixCount, afterIxCount) = CompactU16Codec.decode(bytes, pos)
        pos = afterIxCount
        val instructions = List(ixCount) {
            require(pos < bytes.size) { "Truncated instruction programIdIndex" }
            val programIdIndex = bytes[pos++].toInt() and 0xFF

            val (accCount, afterAccCount) = CompactU16Codec.decode(bytes, pos)
            pos = afterAccCount
            require(pos + accCount <= bytes.size) { "Truncated instruction account indexes" }
            val accIndexes = List(accCount) { bytes[pos++].toInt() and 0xFF }

            val (dataLen, afterDataLen) = CompactU16Codec.decode(bytes, pos)
            pos = afterDataLen
            require(pos + dataLen <= bytes.size) { "Truncated instruction data" }
            val ixData = bytes.copyOfRange(pos, pos + dataLen)
            pos += dataLen

            ParsedWireInstruction(
                programIdIndex = programIdIndex,
                accountIndexes = accIndexes,
                data = ixData,
            )
        }

        var altLoadedAccountCount = 0
        if (isVersioned) {
            val (altCount, afterAltCount) = CompactU16Codec.decode(bytes, pos)
            pos = afterAltCount
            repeat(altCount) {
                require(pos + SquadsConstants.PUBKEY_LENGTH <= bytes.size) { "Truncated ALT key" }
                pos += SquadsConstants.PUBKEY_LENGTH
                val (wCount, afterW) = CompactU16Codec.decode(bytes, pos)
                pos = afterW + wCount
                require(pos <= bytes.size) { "Truncated ALT writable indexes" }
                val (rCount, afterR) = CompactU16Codec.decode(bytes, pos)
                pos = afterR + rCount
                require(pos <= bytes.size) { "Truncated ALT readonly indexes" }
                altLoadedAccountCount += wCount + rCount
            }
        }

        require(pos == bytes.size) {
            "Unexpected trailing bytes after transaction message: ${bytes.size - pos} bytes"
        }

        return ParsedWireTransaction(
            numRequiredSignatures = numRequiredSignatures,
            staticKeys = staticKeys,
            instructions = instructions,
            altLoadedAccountCount = altLoadedAccountCount,
        )
    }
}
