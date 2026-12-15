package app.gatolana.mobile.wallet

import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.MemberPermissions
import app.gatolana.mobile.data.NormalizedReviewModel
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.ProposalLifecycleModel
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.TransactionCategory
import app.gatolana.mobile.data.VoteAction
import app.gatolana.mobile.solana.wire.DecodedLegacyTransaction
import app.gatolana.mobile.solana.wire.DecodedV0Transaction
import app.gatolana.mobile.solana.wire.DecodedWireEnvelope
import app.gatolana.mobile.solana.wire.LegacyMessageDecoder
import app.gatolana.mobile.solana.wire.VersionedMessageDecoder
import com.funkatronics.encoders.Base58
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

data class VerificationDiscrepancy(
    val code: String,
    val message: String,
)

sealed interface VerificationGateResult {
    data class Verified(
        val onChainReview: NormalizedReviewModel,
        val decodedWireTx: LocalSolanaPrimitives.DecodedWireTransaction,
        val includesExecute: Boolean,
    ) : VerificationGateResult

    data class Refused(
        val discrepancies: List<VerificationDiscrepancy>,
    ) : VerificationGateResult {
        fun summaryMessage(): String =
            discrepancies.joinToString(separator = "\n") { "[${it.code}] ${it.message}" }
    }
}

data class LocalReconstructionResult(
    val review: NormalizedReviewModel,
    val discrepanciesWithWorker: List<VerificationDiscrepancy> = emptyList(),
)

data class ReconstructedWireTransaction(
    val review: NormalizedReviewModel,
    val envelope: DecodedWireEnvelope,
    val decodedWireTx: LocalSolanaPrimitives.DecodedWireTransaction,
    val resolvedAccountKeys: List<String>,
    val requiredSigners: List<String>,
)

/**
 * Pluggable hook allowing Wave 2 integration with dedicated Squads/Review modules
 * while working 100% standalone today.
 */
interface OnChainProposalReconstructor {
    suspend fun reconstruct(
        cluster: SolanaCluster,
        multisigPda: String,
        transactionIndex: ULong,
        memberWallet: String?,
        marketQualityByMint: Map<String, MarketQualityInfo>,
        workerReviewToCrossCheck: NormalizedReviewModel?,
        nowEpochSec: Long,
    ): LocalReconstructionResult
}

/**
 * Amendment v1.1 P0 Independent Verification Gate:
 * 1. Independently fetches and decodes on-chain Squads v4 Multisig, Proposal, VaultTransaction,
 *    Address Lookup Tables, and SPL/Token-2022 mint accounts directly via SolanaRpcClient.
 * 2. Cross-checks any Worker-provided review against on-chain truth and surfaces every discrepancy.
 * 3. Decodes and validates every instruction, PDA, program ID, signer, and packet size limit
 *    (<= 1,232 bytes) in the unsigned wire transaction before MWA ever sees it.
 */
class IndependentVerificationGate(
    private val rpcClient: SolanaRpcClient,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val customReconstructor: OnChainProposalReconstructor? = null,
) {

    companion object {
        const val ASSOCIATED_TOKEN_PROGRAM_ID = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
        const val MEMO_PROGRAM_ID = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr"
        const val MEMO_V1_PROGRAM_ID = "Memo1UhkJRfHyvLMcVucJwxXeuD728EqVDDwQDxFMNo"

        fun shouldCombineApproveAndExecute(
            lifecycle: ProposalLifecycleModel,
            serializedTxByteLength: Int? = null,
        ): Boolean {
            val voteMeetsThreshold = lifecycle.proposalStatus == ProposalStatus.ACTIVE &&
                !lifecycle.hasVoted &&
                (lifecycle.approvalsCount + 1) >= lifecycle.threshold
            val canExecute = lifecycle.memberPermissions.canExecute
            val noTimelock = lifecycle.timeLockSeconds == 0L
            val notStale = !lifecycle.isStale
            val fitsPacket = serializedTxByteLength == null ||
                serializedTxByteLength <= LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES
            return voteMeetsThreshold && canExecute && noTimelock && notStale && fitsPacket
        }

        fun formatUnits(rawAmount: ULong, decimals: Int): String {
            val bd = BigDecimal(rawAmount.toString())
            if (decimals <= 0) return bd.toPlainString()
            return bd.movePointLeft(decimals)
                .stripTrailingZeros()
                .let { if (it.scale() < 0) it.setScale(0) else it }
                .toPlainString()
        }

        fun deriveAssociatedTokenAddress(
            owner: String,
            mint: String,
            tokenProgramId: String = LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
        ): String = LocalSolanaPrimitives.findProgramAddress(
            seeds = listOf(
                LocalSolanaPrimitives.decodePubkey32(owner),
                LocalSolanaPrimitives.decodePubkey32(tokenProgramId),
                LocalSolanaPrimitives.decodePubkey32(mint),
            ),
            programIdBase58 = ASSOCIATED_TOKEN_PROGRAM_ID,
        ).first

        fun calculateTransferFee(
            rawAmount: ULong,
            feeBps: Int,
            maximumFeeRaw: ULong,
        ): ULong {
            if (feeBps <= 0 || rawAmount == 0UL) return 0UL
            val amountBig = BigInteger(rawAmount.toString())
            val bpsBig = BigInteger.valueOf(feeBps.toLong())
            val basisPoints = BigInteger.valueOf(10_000L)
            val numerator = amountBig.multiply(bpsBig)
            val ceilFee = numerator.add(basisPoints.subtract(BigInteger.ONE)).divide(basisPoints)
            val maxBig = BigInteger(maximumFeeRaw.toString())
            val effective = if (ceilFee > maxBig) maxBig else ceilFee
            return effective.toString().toULong()
        }

        /**
         * Decodes an arbitrary Solana Legacy or Versioned v0 wire transaction via
         * [LegacyMessageDecoder] / [VersionedMessageDecoder].
         */
        fun decodeWireEnvelope(txBytes: ByteArray): DecodedWireEnvelope {
            require(txBytes.isNotEmpty()) { "Empty wire transaction" }
            val (sigCount, afterSigCount) = LocalSolanaPrimitives.decodeCompactU16(txBytes, 0)
            val msgOffset = afterSigCount + (sigCount * 64)
            require(msgOffset < txBytes.size) { "Truncated wire transaction message" }
            val prefix = txBytes[msgOffset].toInt() and 0xFF
            return if ((prefix and 0x80) != 0) {
                DecodedWireEnvelope.VersionedV0(VersionedMessageDecoder.decodeTransaction(txBytes))
            } else {
                DecodedWireEnvelope.Legacy(LegacyMessageDecoder.decodeTransaction(txBytes))
            }
        }

        fun toDecodedWireTransaction(
            envelope: DecodedWireEnvelope,
            byteLength: Int,
        ): LocalSolanaPrimitives.DecodedWireTransaction = when (envelope) {
            is DecodedWireEnvelope.Legacy -> {
                val tx: DecodedLegacyTransaction = envelope.transaction
                val msg = tx.message
                LocalSolanaPrimitives.DecodedWireTransaction(
                    isVersionedV0 = false,
                    signatureCount = tx.signatures.size,
                    messageOffset = tx.messageOffset,
                    numRequiredSignatures = msg.header.numRequiredSignatures,
                    numReadonlySignedAccounts = msg.header.numReadonlySignedAccounts,
                    numReadonlyUnsignedAccounts = msg.header.numReadonlyUnsignedAccounts,
                    staticAccountKeys = msg.accountKeys,
                    recentBlockhash = msg.recentBlockhash,
                    instructions = msg.instructions.map { ix ->
                        LocalSolanaPrimitives.DecodedWireInstruction(
                            programIdIndex = ix.programIdIndex,
                            programId = msg.accountKeys.getOrNull(ix.programIdIndex),
                            accountIndexes = ix.accountKeyIndexes,
                            data = ix.data,
                        )
                    },
                    addressTableLookups = emptyList(),
                    byteLength = byteLength,
                )
            }
            is DecodedWireEnvelope.VersionedV0 -> {
                val tx: DecodedV0Transaction = envelope.transaction
                val msg = tx.message
                LocalSolanaPrimitives.DecodedWireTransaction(
                    isVersionedV0 = true,
                    signatureCount = tx.signatures.size,
                    messageOffset = tx.messageOffset,
                    numRequiredSignatures = msg.header.numRequiredSignatures,
                    numReadonlySignedAccounts = msg.header.numReadonlySignedAccounts,
                    numReadonlyUnsignedAccounts = msg.header.numReadonlyUnsignedAccounts,
                    staticAccountKeys = msg.staticAccountKeys,
                    recentBlockhash = msg.recentBlockhash,
                    instructions = msg.compiledInstructions.map { ix ->
                        LocalSolanaPrimitives.DecodedWireInstruction(
                            programIdIndex = ix.programIdIndex,
                            programId = msg.staticAccountKeys.getOrNull(ix.programIdIndex),
                            accountIndexes = ix.accountKeyIndexes,
                            data = ix.data,
                        )
                    },
                    addressTableLookups = msg.addressTableLookups.map { alt ->
                        LocalSolanaPrimitives.DecodedWireAltLookup(
                            accountKey = alt.accountKey,
                            writableIndexes = alt.writableIndexes,
                            readonlyIndexes = alt.readonlyIndexes,
                        )
                    },
                    byteLength = byteLength,
                )
            }
        }
    }

    suspend fun reconstructOnChainProposal(
        cluster: SolanaCluster,
        multisigPda: String,
        transactionIndex: ULong,
        memberWallet: String? = null,
        marketQualityByMint: Map<String, MarketQualityInfo> = emptyMap(),
        workerReviewToCrossCheck: NormalizedReviewModel? = null,
    ): LocalReconstructionResult {
        val nowSec = clockEpochSec()
        if (customReconstructor != null) {
            return customReconstructor.reconstruct(
                cluster = cluster,
                multisigPda = multisigPda,
                transactionIndex = transactionIndex,
                memberWallet = memberWallet,
                marketQualityByMint = marketQualityByMint,
                workerReviewToCrossCheck = workerReviewToCrossCheck,
                nowEpochSec = nowSec,
            )
        }
        return builtInReconstruct(
            cluster = cluster,
            multisigPda = multisigPda,
            transactionIndex = transactionIndex,
            memberWallet = memberWallet,
            marketQualityByMint = marketQualityByMint,
            workerReviewToCrossCheck = workerReviewToCrossCheck,
            nowEpochSec = nowSec,
        )
    }

    /**
     * Final safety gate invoked immediately before passing ANY Squads transaction to MWA.
     * Refuses signing if:
     * - On-chain state cannot be fetched or decoded
     * - Worker review diverges from on-chain state
     * - Serialized wire transaction exceeds 1,232 bytes or fails decoding
     * - Wire transaction contains unexpected programs, wrong PDAs, wrong action discriminator,
     *   or combines execute when rules forbid combining
     */
    suspend fun verifyBeforeSigning(
        cluster: SolanaCluster,
        reviewedModel: NormalizedReviewModel,
        memberWallet: String,
        requestedAction: VoteAction,
        expectExecuteIncluded: Boolean,
        unsignedTxBytes: ByteArray,
        workerReviewToCrossCheck: NormalizedReviewModel? = null,
    ): VerificationGateResult {
        val discrepancies = ArrayList<VerificationDiscrepancy>()

        // 1. Parse transaction index & verify wire transaction packet size
        val txIndex = reviewedModel.transactionIndex.toULongOrNull()
        if (txIndex == null) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "INVALID_TX_INDEX",
                    message = "Invalid transaction index: ${reviewedModel.transactionIndex}",
                ),
            )
            return VerificationGateResult.Refused(discrepancies)
        }

        if (unsignedTxBytes.size > LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "TX_EXCEEDS_1232_BYTES",
                    message = "Serialized transaction is ${unsignedTxBytes.size} bytes (max ${LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES} bytes).",
                ),
            )
        }

        val decodedWire = try {
            LocalSolanaPrimitives.decodeWireTransaction(unsignedTxBytes)
        } catch (e: Exception) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "WIRE_DECODE_FAILED",
                    message = "Failed to locally decode wire transaction: ${e.message}",
                ),
            )
            return VerificationGateResult.Refused(discrepancies)
        }

        // 2. Independently fetch & decode live on-chain Squads accounts
        val reconstructed = try {
            reconstructOnChainProposal(
                cluster = cluster,
                multisigPda = reviewedModel.multisigPda,
                transactionIndex = txIndex,
                memberWallet = memberWallet,
                marketQualityByMint = reviewedModel.marketQuality.associateBy { it.mint },
                workerReviewToCrossCheck = workerReviewToCrossCheck,
            )
        } catch (e: Exception) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "ONCHAIN_FETCH_FAILED",
                    message = "Unable to independently verify on-chain Squads state: ${e.message}",
                ),
            )
            return VerificationGateResult.Refused(discrepancies)
        }

        discrepancies.addAll(reconstructed.discrepanciesWithWorker)
        val onChain = reconstructed.review

        // 3. Cross-check live on-chain state against what the user reviewed on screen
        discrepancies.addAll(compareReviews(expected = reviewedModel, actualOnChain = onChain))

        // 4. Verify member permissions & proposal lifecycle eligibility for requested action
        val life = onChain.lifecycle
        when (requestedAction) {
            VoteAction.APPROVE -> {
                if (!life.memberPermissions.canVote) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "NOT_VOTER",
                            message = "Connected wallet does not have Vote permission on this multisig.",
                        ),
                    )
                }
                if (life.proposalStatus != ProposalStatus.ACTIVE) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "PROPOSAL_NOT_ACTIVE",
                            message = "On-chain proposal status is ${life.proposalStatus}, not ACTIVE.",
                        ),
                    )
                }
                if (life.isStale) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "PROPOSAL_STALE",
                            message = "Proposal is stale on-chain and can no longer receive new votes.",
                        ),
                    )
                }
                if (expectExecuteIncluded && !shouldCombineApproveAndExecute(life, unsignedTxBytes.size)) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "COMBINED_EXECUTE_FORBIDDEN",
                            message = "Combined Approve + Execute is not eligible (requires threshold met with this vote, timelock == 0, canExecute == true, and tx <= 1,232 bytes).",
                        ),
                    )
                }
            }
            VoteAction.REJECT -> {
                if (expectExecuteIncluded) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "INVALID_EXECUTE_ON_REJECT",
                            message = "Reject transaction must never include vaultTransactionExecute.",
                        ),
                    )
                }
                if (!life.memberPermissions.canVote) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "NOT_VOTER",
                            message = "Connected wallet does not have Vote permission on this multisig.",
                        ),
                    )
                }
                if (life.proposalStatus != ProposalStatus.ACTIVE) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "PROPOSAL_NOT_ACTIVE",
                            message = "On-chain proposal status is ${life.proposalStatus}, not ACTIVE.",
                        ),
                    )
                }
            }
            VoteAction.CANCEL -> {
                if (expectExecuteIncluded) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "INVALID_EXECUTE_ON_CANCEL",
                            message = "Cancel transaction must never include vaultTransactionExecute.",
                        ),
                    )
                }
                if (!life.memberPermissions.canVote) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "NOT_VOTER",
                            message = "Connected wallet does not have Vote permission on this multisig.",
                        ),
                    )
                }
            }
            VoteAction.EXECUTE -> {
                if (!life.memberPermissions.canExecute) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "NOT_EXECUTOR",
                            message = "Connected wallet is vote-only and does not have Execute permission.",
                        ),
                    )
                }
                if (life.executionState != ExecutionState.EXECUTABLE) {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "NOT_EXECUTABLE",
                            message = "On-chain execution state is ${life.executionState} (not EXECUTABLE).",
                        ),
                    )
                }
            }
        }

        // 5. Verify exact wire transaction instructions against derived PDAs & requested action
        val expectedProposalPda = LocalSolanaPrimitives.deriveProposalPda(reviewedModel.multisigPda, txIndex).first
        val expectedVaultTxPda = LocalSolanaPrimitives.deriveVaultTransactionPda(reviewedModel.multisigPda, txIndex).first

        if (decodedWire.staticAccountKeys.firstOrNull() != memberWallet) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "FEE_PAYER_MISMATCH",
                    message = "Transaction fee payer ${decodedWire.staticAccountKeys.firstOrNull()} does not match connected wallet $memberWallet.",
                ),
            )
        }

        var sawExpectedVote = false
        var sawExecute = false

        for ((idx, ix) in decodedWire.instructions.withIndex()) {
            val programId = ix.programId
            if (programId == LocalSolanaPrimitives.COMPUTE_BUDGET_PROGRAM_ID) {
                continue
            }
            if (programId != LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID) {
                discrepancies.add(
                    VerificationDiscrepancy(
                        code = "UNEXPECTED_PROGRAM",
                        message = "Instruction #$idx targets unexpected program $programId instead of Squads v4.",
                    ),
                )
                continue
            }
            if (ix.data.size < 8) {
                discrepancies.add(
                    VerificationDiscrepancy(
                        code = "SHORT_SQUADS_IX",
                        message = "Squads instruction #$idx data is shorter than 8 bytes.",
                    ),
                )
                continue
            }
            val disc = ix.data.copyOfRange(0, 8)
            val resolvedAccounts = ix.accountIndexes.map { decodedWire.staticAccountKeys.getOrNull(it) }

            when {
                disc.contentEquals(LocalSolanaPrimitives.IX_PROPOSAL_APPROVE_DISC) -> {
                    if (requestedAction != VoteAction.APPROVE) {
                        discrepancies.add(
                            VerificationDiscrepancy(
                                code = "ACTION_MISMATCH",
                                message = "Wire transaction contains proposalApprove, but user requested $requestedAction.",
                            ),
                        )
                    } else {
                        sawExpectedVote = true
                        verifyVoteAccounts(
                            resolvedAccounts = resolvedAccounts,
                            expectedMultisig = reviewedModel.multisigPda,
                            expectedMember = memberWallet,
                            expectedProposal = expectedProposalPda,
                            discrepancies = discrepancies,
                        )
                    }
                }
                disc.contentEquals(LocalSolanaPrimitives.IX_PROPOSAL_REJECT_DISC) -> {
                    if (requestedAction != VoteAction.REJECT) {
                        discrepancies.add(
                            VerificationDiscrepancy(
                                code = "ACTION_MISMATCH",
                                message = "Wire transaction contains proposalReject, but user requested $requestedAction.",
                            ),
                        )
                    } else {
                        sawExpectedVote = true
                        verifyVoteAccounts(
                            resolvedAccounts = resolvedAccounts,
                            expectedMultisig = reviewedModel.multisigPda,
                            expectedMember = memberWallet,
                            expectedProposal = expectedProposalPda,
                            discrepancies = discrepancies,
                        )
                    }
                }
                disc.contentEquals(LocalSolanaPrimitives.IX_PROPOSAL_CANCEL_DISC) ||
                    disc.contentEquals(LocalSolanaPrimitives.IX_PROPOSAL_CANCEL_V2_DISC) -> {
                    if (requestedAction != VoteAction.CANCEL) {
                        discrepancies.add(
                            VerificationDiscrepancy(
                                code = "ACTION_MISMATCH",
                                message = "Wire transaction contains proposalCancel, but user requested $requestedAction.",
                            ),
                        )
                    } else {
                        sawExpectedVote = true
                        verifyVoteAccounts(
                            resolvedAccounts = resolvedAccounts,
                            expectedMultisig = reviewedModel.multisigPda,
                            expectedMember = memberWallet,
                            expectedProposal = expectedProposalPda,
                            discrepancies = discrepancies,
                        )
                    }
                }
                disc.contentEquals(LocalSolanaPrimitives.IX_VAULT_TX_EXECUTE_DISC) -> {
                    val executeAllowed = (requestedAction == VoteAction.EXECUTE) ||
                        (requestedAction == VoteAction.APPROVE && expectExecuteIncluded)
                    if (!executeAllowed) {
                        discrepancies.add(
                            VerificationDiscrepancy(
                                code = "UNEXPECTED_EXECUTE",
                                message = "Wire transaction includes vaultTransactionExecute when execute was not requested/eligible.",
                            ),
                        )
                    } else {
                        sawExecute = true
                        verifyExecuteAccounts(
                            resolvedAccounts = resolvedAccounts,
                            expectedMultisig = reviewedModel.multisigPda,
                            expectedProposal = expectedProposalPda,
                            expectedVaultTx = expectedVaultTxPda,
                            expectedMember = memberWallet,
                            discrepancies = discrepancies,
                        )
                    }
                }
                else -> {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "UNKNOWN_SQUADS_IX",
                            message = "Unrecognized Squads instruction discriminator ${LocalSolanaPrimitives.bytesToHex(disc)}.",
                        ),
                    )
                }
            }
        }

        if (requestedAction != VoteAction.EXECUTE && !sawExpectedVote) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "MISSING_VOTE_IX",
                    message = "Wire transaction is missing the required $requestedAction instruction.",
                ),
            )
        }
        if ((requestedAction == VoteAction.EXECUTE || expectExecuteIncluded) && !sawExecute) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "MISSING_EXECUTE_IX",
                    message = "Wire transaction is missing the expected vaultTransactionExecute instruction.",
                ),
            )
        }

        return if (discrepancies.isEmpty()) {
            VerificationGateResult.Verified(
                onChainReview = onChain,
                decodedWireTx = decodedWire,
                includesExecute = sawExecute,
            )
        } else {
            VerificationGateResult.Refused(discrepancies)
        }
    }

    /**
     * Verifies a Priority C Devnet SystemProgram.transfer wire transaction before MWA signing.
     */
    fun verifyDevnetTransferBeforeSigning(
        cluster: SolanaCluster,
        fromWallet: String,
        toWallet: String,
        expectedLamports: Long,
        unsignedTxBytes: ByteArray,
    ): List<VerificationDiscrepancy> {
        val discrepancies = ArrayList<VerificationDiscrepancy>()
        if (cluster != SolanaCluster.DEVNET) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "DEVNET_ONLY_TRANSFER",
                    message = "Direct transfer fallback is strictly restricted to Solana Devnet.",
                ),
            )
        }
        if (unsignedTxBytes.size > LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "TX_EXCEEDS_1232_BYTES",
                    message = "Transaction exceeds 1,232-byte Solana packet limit.",
                ),
            )
        }
        val wire = try {
            LocalSolanaPrimitives.decodeWireTransaction(unsignedTxBytes)
        } catch (e: Exception) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "WIRE_DECODE_FAILED",
                    message = "Failed to decode Devnet transfer transaction: ${e.message}",
                ),
            )
            return discrepancies
        }
        if (wire.instructions.size != 1) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "UNEXPECTED_IX_COUNT",
                    message = "Expected 1 SystemProgram.transfer instruction, found ${wire.instructions.size}.",
                ),
            )
            return discrepancies
        }
        val ix = wire.instructions.single()
        if (ix.programId != LocalSolanaPrimitives.SYSTEM_PROGRAM_ID) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "UNEXPECTED_PROGRAM",
                    message = "Expected SystemProgram, found ${ix.programId}.",
                ),
            )
        }
        if (ix.data.size != 12 || LocalSolanaPrimitives.readU32Le(ix.data, 0) != 2u) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "UNEXPECTED_SYSTEM_IX",
                    message = "Instruction is not a SystemProgram.transfer.",
                ),
            )
        } else {
            val lamports = LocalSolanaPrimitives.readU64Le(ix.data, 4).toLong()
            if (lamports != expectedLamports) {
                discrepancies.add(
                    VerificationDiscrepancy(
                        code = "AMOUNT_MISMATCH",
                        message = "Wire lamports ($lamports) differs from reviewed amount ($expectedLamports).",
                    ),
                )
            }
        }
        val actualFrom = ix.accountIndexes.getOrNull(0)?.let { wire.staticAccountKeys.getOrNull(it) }
        val actualTo = ix.accountIndexes.getOrNull(1)?.let { wire.staticAccountKeys.getOrNull(it) }
        if (actualFrom != fromWallet) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "SENDER_MISMATCH",
                    message = "Sender $actualFrom does not match connected wallet $fromWallet.",
                ),
            )
        }
        if (actualTo != toWallet) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "RECIPIENT_MISMATCH",
                    message = "Recipient $actualTo does not match reviewed recipient $toWallet.",
                ),
            )
        }
        return discrepancies
    }

    /**
     * Reconstructs a locally verified [NormalizedReviewModel] directly from raw Solana
     * wire transaction bytes (Legacy or Versioned v0) using [LegacyMessageDecoder] and
     * [VersionedMessageDecoder], resolving Address Lookup Tables and mint permissions via RPC.
     */
    suspend fun reconstructWireTransaction(
        cluster: SolanaCluster,
        unsignedTxBytes: ByteArray,
        signerWallet: String? = null,
        marketQualityByMint: Map<String, MarketQualityInfo> = emptyMap(),
    ): ReconstructedWireTransaction {
        val envelope = decodeWireEnvelope(unsignedTxBytes)
        val decodedWire = toDecodedWireTransaction(envelope, unsignedTxBytes.size)
        val resolvedKeys = ArrayList<String>(decodedWire.staticAccountKeys)

        if (envelope is DecodedWireEnvelope.VersionedV0) {
            val v0Msg = envelope.transaction.message
            if (v0Msg.addressTableLookups.isNotEmpty()) {
                val altAddresses = v0Msg.addressTableLookups.map { it.accountKey }
                val altAccounts = rpcClient.getMultipleAccounts(cluster, altAddresses)
                val tablesByKey = LinkedHashMap<String, List<String>>()
                v0Msg.addressTableLookups.forEachIndexed { idx, lookup ->
                    val altData = altAccounts.getOrNull(idx)?.data
                        ?: throw IllegalStateException("ALT account ${lookup.accountKey} not found on $cluster")
                    tablesByKey[lookup.accountKey] =
                        VersionedMessageDecoder.parseAddressLookupTableAccount(altData)
                }
                val resolvedV0 = VersionedMessageDecoder.resolveAccountKeys(v0Msg, tablesByKey)
                resolvedKeys.clear()
                resolvedKeys.addAll(resolvedV0.allAccountKeys)
            }
        }

        val requiredSigners = decodedWire.staticAccountKeys.take(decodedWire.numRequiredSignatures)
        val feePayer = decodedWire.staticAccountKeys.firstOrNull().orEmpty()
        val effectiveActor = signerWallet ?: feePayer

        val assetChanges = ArrayList<AssetChangeItem>()
        val permissionChanges = ArrayList<PermissionItem>()
        val programIds = LinkedHashSet<String>()
        val mintsToInspect = LinkedHashSet<String>()
        val warnings = ArrayList<String>()

        for (ix in decodedWire.instructions) {
            val programId = resolvedKeys.getOrNull(ix.programIdIndex) ?: ix.programId ?: "UnknownProgram"
            programIds.add(programId)
            val ixAccounts = ix.accountIndexes.mapNotNull { resolvedKeys.getOrNull(it) }

            when (programId) {
                LocalSolanaPrimitives.SYSTEM_PROGRAM_ID -> {
                    if (ix.data.size >= 4) {
                        val sysTag = LocalSolanaPrimitives.readU32Le(ix.data, 0)
                        when (sysTag) {
                            // SystemInstruction::Transfer = 2
                            2u -> if (ix.data.size >= 12) {
                                val lamports = LocalSolanaPrimitives.readU64Le(ix.data, 4)
                                val from = ixAccounts.getOrNull(0)
                                val to = ixAccounts.getOrNull(1)
                                val solAmountUi = formatUnits(lamports, 9)
                                val solMarket = marketQualityByMint[LocalSolanaPrimitives.WRAPPED_SOL_MINT]
                                val usdValue = solMarket?.referencePriceUsd?.let { price ->
                                    BigDecimal(solAmountUi).multiply(BigDecimal.valueOf(price))
                                        .setScale(4, RoundingMode.HALF_UP).toDouble()
                                }
                                val direction = if (effectiveActor.isNotBlank() && to == effectiveActor && from != effectiveActor) {
                                    AssetChangeDirection.INCOMING
                                } else {
                                    AssetChangeDirection.OUTGOING
                                }
                                assetChanges.add(
                                    AssetChangeItem(
                                        mint = LocalSolanaPrimitives.WRAPPED_SOL_MINT,
                                        symbol = "SOL",
                                        decimals = 9,
                                        direction = direction,
                                        sourceAccount = from,
                                        destinationAccount = to,
                                        requestedAmountUi = solAmountUi,
                                        referenceUsdValue = usdValue,
                                        isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                        marketReferenceCluster = if (solMarket != null) SolanaCluster.MAINNET_BETA else null,
                                        priceUnavailableReason = if (usdValue == null) GatolanaContract.PRICE_UNAVAILABLE_MESSAGE else null,
                                    ),
                                )
                            }
                            // SystemInstruction::Assign = 1 / AssignWithSeed = 10
                            1u, 10u -> {
                                val assignedOwner = if (sysTag == 1u && ix.data.size >= 36) {
                                    Base58.encodeToString(ix.data.copyOfRange(4, 36))
                                } else {
                                    null
                                }
                                permissionChanges.add(
                                    PermissionItem(
                                        scope = PermissionScope.PROPOSAL_CHANGE,
                                        kind = "ACCOUNT_ASSIGN",
                                        severity = RiskSeverity.CRITICAL,
                                        title = "Reassigns account owner program",
                                        detail = "Assigns account ${ixAccounts.getOrNull(0) ?: "unknown"} to program ${assignedOwner ?: "external program"}.",
                                        authorityAddress = assignedOwner,
                                    ),
                                )
                            }
                        }
                    }
                }

                LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
                LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> {
                    val tag = ix.data.firstOrNull()?.toInt()?.and(0xFF)
                    when (tag) {
                        // Transfer (3): u8 tag + u64 amount; accounts: [source, dest, owner]
                        3 -> if (ix.data.size >= 9) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = "unknown-spl-mint",
                                    symbol = "TOKEN",
                                    decimals = 0,
                                    direction = AssetChangeDirection.OUTGOING,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    destinationAccount = ixAccounts.getOrNull(1),
                                    requestedAmountUi = raw.toString(),
                                    isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                    priceUnavailableReason = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                                ),
                            )
                        }
                        // TransferChecked (12): u8 tag + u64 amount + u8 decimals; accounts: [source, mint, dest, owner]
                        12 -> if (ix.data.size >= 10) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            val decimals = ix.data[9].toInt() and 0xFF
                            val mint = ixAccounts.getOrNull(1) ?: "unknown-mint"
                            mintsToInspect.add(mint)
                            val uiAmount = formatUnits(raw, decimals)
                            val market = marketQualityByMint[mint]
                            val usdValue = market?.referencePriceUsd?.let { price ->
                                BigDecimal(uiAmount).multiply(BigDecimal.valueOf(price))
                                    .setScale(4, RoundingMode.HALF_UP).toDouble()
                            }
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = mint,
                                    symbol = market?.symbol,
                                    decimals = decimals,
                                    direction = AssetChangeDirection.OUTGOING,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    destinationAccount = ixAccounts.getOrNull(2),
                                    requestedAmountUi = uiAmount,
                                    referenceUsdValue = usdValue,
                                    isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                    marketReferenceCluster = if (market != null) SolanaCluster.MAINNET_BETA else null,
                                    priceUnavailableReason = if (usdValue == null) GatolanaContract.PRICE_UNAVAILABLE_MESSAGE else null,
                                ),
                            )
                        }
                        // Token-2022 TransferFeeExtension (26) -> TransferCheckedWithFee (1)
                        26 -> if (programId == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID &&
                            ix.data.size >= 19 &&
                            (ix.data[1].toInt() and 0xFF) == 1
                        ) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 2)
                            val decimals = ix.data[10].toInt() and 0xFF
                            val mint = ixAccounts.getOrNull(1) ?: "unknown-mint"
                            mintsToInspect.add(mint)
                            val uiAmount = formatUnits(raw, decimals)
                            val market = marketQualityByMint[mint]
                            val usdValue = market?.referencePriceUsd?.let { price ->
                                BigDecimal(uiAmount).multiply(BigDecimal.valueOf(price))
                                    .setScale(4, RoundingMode.HALF_UP).toDouble()
                            }
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = mint,
                                    symbol = market?.symbol,
                                    decimals = decimals,
                                    direction = AssetChangeDirection.OUTGOING,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    destinationAccount = ixAccounts.getOrNull(2),
                                    requestedAmountUi = uiAmount,
                                    referenceUsdValue = usdValue,
                                    isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                    marketReferenceCluster = if (market != null) SolanaCluster.MAINNET_BETA else null,
                                    priceUnavailableReason = if (usdValue == null) GatolanaContract.PRICE_UNAVAILABLE_MESSAGE else null,
                                ),
                            )
                        }
                        // Approve (4): u8 tag + u64 amount; accounts: [source, delegate, owner]
                        4 -> if (ix.data.size >= 9) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            val delegate = ixAccounts.getOrNull(1)
                            val spendDesc = if (raw == ULong.MAX_VALUE) {
                                "Allows another wallet to spend unlimited tokens from this account."
                            } else {
                                "Allows another wallet to spend tokens from this account."
                            }
                            permissionChanges.add(
                                PermissionItem(
                                    scope = PermissionScope.PROPOSAL_CHANGE,
                                    kind = "DELEGATE_APPROVAL",
                                    severity = RiskSeverity.CRITICAL,
                                    title = "Spender approval",
                                    detail = spendDesc,
                                    authorityAddress = delegate,
                                ),
                            )
                        }
                        // ApproveChecked (13): u8 tag + u64 amount + u8 decimals; accounts: [source, mint, delegate, owner]
                        13 -> if (ix.data.size >= 10) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            val decimals = ix.data[9].toInt() and 0xFF
                            val mint = ixAccounts.getOrNull(1)
                            val delegate = ixAccounts.getOrNull(2)
                            if (mint != null) mintsToInspect.add(mint)
                            val spendDesc = if (raw == ULong.MAX_VALUE) {
                                "Allows another wallet to spend unlimited tokens from this account."
                            } else {
                                "Allows another wallet to spend up to ${formatUnits(raw, decimals)} tokens from this account."
                            }
                            permissionChanges.add(
                                PermissionItem(
                                    scope = PermissionScope.PROPOSAL_CHANGE,
                                    kind = "DELEGATE_APPROVAL",
                                    severity = RiskSeverity.CRITICAL,
                                    title = "Spender approval",
                                    detail = spendDesc,
                                    mint = mint,
                                    authorityAddress = delegate,
                                ),
                            )
                        }
                        // SetAuthority (6): u8 tag + u8 authorityType + Option<Pubkey> newAuthority
                        6 -> if (ix.data.size >= 3) {
                            val hasNewAuth = ix.data[2].toInt() != 0
                            val newAuth = if (hasNewAuth && ix.data.size >= 35) {
                                Base58.encodeToString(ix.data.copyOfRange(3, 35))
                            } else {
                                null
                            }
                            permissionChanges.add(
                                PermissionItem(
                                    scope = PermissionScope.PROPOSAL_CHANGE,
                                    kind = "SET_AUTHORITY",
                                    severity = RiskSeverity.CRITICAL,
                                    title = if (newAuth != null) "Transfers account authority" else "Revokes account authority",
                                    detail = if (newAuth != null) {
                                        "Reassigns account control to another address."
                                    } else {
                                        "Permanently removes this authority."
                                    },
                                    authorityAddress = newAuth,
                                ),
                            )
                        }
                        // Burn (8) / BurnChecked (15)
                        8, 15 -> if (ix.data.size >= 9) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            val decimals = if (tag == 15 && ix.data.size >= 10) ix.data[9].toInt() and 0xFF else 0
                            val mint = ixAccounts.getOrNull(1) ?: "unknown-mint"
                            if (mint != "unknown-mint") mintsToInspect.add(mint)
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = mint,
                                    decimals = decimals,
                                    direction = AssetChangeDirection.BURN,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    requestedAmountUi = formatUnits(raw, decimals),
                                    isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                    priceUnavailableReason = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                                ),
                            )
                        }
                        // CloseAccount (9)
                        9 -> {
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = "account-close",
                                    decimals = 0,
                                    direction = AssetChangeDirection.CLOSE_ACCOUNT,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    destinationAccount = ixAccounts.getOrNull(1),
                                    requestedAmountUi = "0",
                                    isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                    priceUnavailableReason = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                                ),
                            )
                        }
                    }
                }
            }
        }

        val existingPermissions = ArrayList<PermissionItem>()
        val realMints = mintsToInspect.filter {
            it != LocalSolanaPrimitives.WRAPPED_SOL_MINT &&
                runCatching { LocalSolanaPrimitives.decodePubkey32(it) }.isSuccess
        }
        if (realMints.isNotEmpty()) {
            val mintAccounts = runCatching { rpcClient.getMultipleAccounts(cluster, realMints) }.getOrNull()
            realMints.forEachIndexed { idx, mintAddr ->
                val info = mintAccounts?.getOrNull(idx)
                if (info != null && info.data.size >= 82) {
                    val decodedMint = runCatching { LocalSolanaPrimitives.decodeTokenMint(info.data) }.getOrNull()
                    if (decodedMint != null) {
                        existingPermissions.addAll(extractExistingMintPermissions(mintAddr, decodedMint))
                    }
                }
            }
        }

        if (existingPermissions.any { it.kind == "PERMANENT_DELEGATE" }) {
            warnings.add("Token-2022 PermanentDelegate extension is active on a referenced mint.")
        }
        if (existingPermissions.any { it.kind == "TRANSFER_FEE_CONFIG" }) {
            warnings.add("Token-2022 TransferFeeConfig charges a transfer fee on this mint.")
        }
        if (permissionChanges.isNotEmpty()) {
            warnings.add("This transaction modifies wallet permissions or grants a token delegate.")
        }

        val category = classifyCategory(assetChanges, permissionChanges, decodedWire.instructions.size)
        val headline = buildHeadline(category, assetChanges, permissionChanges)
        val summary = buildSummary(cluster, assetChanges, permissionChanges, existingPermissions)

        val review = NormalizedReviewModel(
            cluster = cluster,
            multisigPda = feePayer.ifBlank { effectiveActor },
            vaultPda = feePayer.ifBlank { effectiveActor },
            proposalPda = feePayer.ifBlank { effectiveActor },
            transactionIndex = "0",
            category = category,
            headline = headline,
            summary = summary,
            verifiedLocallyOnDevice = true,
            lifecycle = ProposalLifecycleModel(
                proposalStatus = ProposalStatus.ACTIVE,
                executionState = ExecutionState.EXECUTABLE,
                submissionState = SubmissionState.IDLE,
                memberPermissions = MemberPermissions(
                    canInitiate = true,
                    canVote = true,
                    canExecute = true,
                ),
                isStale = false,
                hasVoted = false,
                threshold = 1,
                approvalsCount = 0,
                rejectionsCount = 0,
                cancellationsCount = 0,
                timeLockSeconds = 0L,
            ),
            assetChanges = assetChanges,
            marketQuality = marketQualityByMint.values.toList(),
            existingTokenPermissions = existingPermissions,
            proposalPermissionChanges = permissionChanges,
            programIds = programIds.toList(),
            warnings = warnings,
            isDevnetDemo = false,
            attribution = CoinGeckoAttribution(),
        )

        return ReconstructedWireTransaction(
            review = review,
            envelope = envelope,
            decodedWireTx = decodedWire,
            resolvedAccountKeys = resolvedKeys,
            requiredSigners = requiredSigners,
        )
    }

    /**
     * Independent verification gate for arbitrary non-Squads wire transactions
     * (Legacy or Versioned v0, e.g. `gatolana://review-tx`) before MWA signing.
     */
    suspend fun verifyRawTransactionBeforeSigning(
        cluster: SolanaCluster,
        reviewedModel: NormalizedReviewModel,
        signerWallet: String,
        unsignedTxBytes: ByteArray,
    ): VerificationGateResult {
        val discrepancies = ArrayList<VerificationDiscrepancy>()

        if (unsignedTxBytes.size > LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "TX_EXCEEDS_1232_BYTES",
                    message = "Serialized transaction is ${unsignedTxBytes.size} bytes (max ${LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES} bytes).",
                ),
            )
        }

        if (reviewedModel.cluster != cluster) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "CLUSTER_MISMATCH",
                    message = "Reviewed cluster ${reviewedModel.cluster} does not match signing cluster $cluster.",
                ),
            )
        }

        val reconstructed = try {
            reconstructWireTransaction(
                cluster = cluster,
                unsignedTxBytes = unsignedTxBytes,
                signerWallet = signerWallet,
                marketQualityByMint = reviewedModel.marketQuality.associateBy { it.mint },
            )
        } catch (e: Exception) {
            val code = if (e.message?.contains("ALT", ignoreCase = true) == true) {
                "ALT_RESOLUTION_FAILED"
            } else {
                "WIRE_DECODE_FAILED"
            }
            discrepancies.add(
                VerificationDiscrepancy(
                    code = code,
                    message = "Failed to verify wire transaction locally: ${e.message ?: "malformed wire bytes"}",
                ),
            )
            return VerificationGateResult.Refused(discrepancies)
        }

        if (reconstructed.decodedWireTx.instructions.isEmpty()) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "EMPTY_TRANSACTION",
                    message = "Wire transaction contains no instructions.",
                ),
            )
        }

        if (signerWallet.isBlank() || signerWallet !in reconstructed.requiredSigners) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "SIGNER_MISMATCH",
                    message = "Connected wallet $signerWallet is not a required signer in this transaction.",
                ),
            )
        }

        discrepancies.addAll(
            compareNonSquadsReview(
                expected = reviewedModel,
                actualWire = reconstructed.review,
            ),
        )

        return if (discrepancies.isEmpty()) {
            VerificationGateResult.Verified(
                onChainReview = reconstructed.review,
                decodedWireTx = reconstructed.decodedWireTx,
                includesExecute = false,
            )
        } else {
            VerificationGateResult.Refused(discrepancies)
        }
    }

    /**
     * Independent verification gate for locally constructed direct SOL, SPL Token,
     * and Token-2022 transfer transactions on both Devnet and Mainnet.
     */
    suspend fun verifyDirectTransferBeforeSigning(
        cluster: SolanaCluster,
        fromWallet: String,
        recipientAddress: String,
        expectedRawAmount: ULong,
        unsignedTxBytes: ByteArray,
        mintAddress: String? = null,
        expectedDecimals: Int = 9,
        expectedTokenProgramId: String? = null,
        expectedMemo: String? = null,
        reviewedModel: NormalizedReviewModel? = null,
    ): VerificationGateResult {
        val discrepancies = ArrayList<VerificationDiscrepancy>()
        val isNativeSol = mintAddress.isNullOrBlank() || mintAddress == LocalSolanaPrimitives.WRAPPED_SOL_MINT
        val cleanMemo = expectedMemo?.trim()?.takeIf { it.isNotEmpty() }

        if (unsignedTxBytes.size > LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "TX_EXCEEDS_1232_BYTES",
                    message = "Serialized transaction is ${unsignedTxBytes.size} bytes (max ${LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES} bytes).",
                ),
            )
        }

        val envelope = try {
            decodeWireEnvelope(unsignedTxBytes)
        } catch (e: Exception) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "WIRE_DECODE_FAILED",
                    message = "Failed to decode direct transfer transaction: ${e.message}",
                ),
            )
            return VerificationGateResult.Refused(discrepancies)
        }

        val wire = toDecodedWireTransaction(envelope, unsignedTxBytes.size)
        if (wire.addressTableLookups.isNotEmpty()) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "UNEXPECTED_ALT_IN_DIRECT_TRANSFER",
                    message = "Direct transfer transaction must not contain Address Lookup Tables.",
                ),
            )
        }

        if (wire.staticAccountKeys.firstOrNull() != fromWallet) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "FEE_PAYER_MISMATCH",
                    message = "Fee payer ${wire.staticAccountKeys.firstOrNull()} does not match connected wallet $fromWallet.",
                ),
            )
        }

        val effectiveTokenProgram = if (isNativeSol) {
            LocalSolanaPrimitives.SYSTEM_PROGRAM_ID
        } else {
            expectedTokenProgramId ?: LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID
        }

        val expectedSenderAta = if (!isNativeSol) {
            deriveAssociatedTokenAddress(fromWallet, mintAddress, effectiveTokenProgram)
        } else {
            null
        }
        val expectedRecipientAta = if (!isNativeSol) {
            deriveAssociatedTokenAddress(recipientAddress, mintAddress, effectiveTokenProgram)
        } else {
            null
        }

        var transferCount = 0
        var ataCreateCount = 0
        var memoCount = 0

        for ((idx, ix) in wire.instructions.withIndex()) {
            val programId = ix.programId
            val ixAccounts = ix.accountIndexes.map { wire.staticAccountKeys.getOrNull(it) }

            when (programId) {
                LocalSolanaPrimitives.COMPUTE_BUDGET_PROGRAM_ID -> Unit

                LocalSolanaPrimitives.SYSTEM_PROGRAM_ID -> {
                    if (!isNativeSol) {
                        discrepancies.add(
                            VerificationDiscrepancy(
                                code = "UNEXPECTED_PROGRAM",
                                message = "Instruction #$idx targets SystemProgram in a token transfer.",
                            ),
                        )
                    } else {
                        transferCount++
                        if (ix.data.size != 12 || LocalSolanaPrimitives.readU32Le(ix.data, 0) != 2u) {
                            discrepancies.add(
                                VerificationDiscrepancy(
                                    code = "UNEXPECTED_SYSTEM_IX",
                                    message = "Instruction #$idx is not SystemProgram.transfer.",
                                ),
                            )
                        } else {
                            val actualLamports = LocalSolanaPrimitives.readU64Le(ix.data, 4)
                            if (actualLamports != expectedRawAmount) {
                                discrepancies.add(
                                    VerificationDiscrepancy(
                                        code = "AMOUNT_MISMATCH",
                                        message = "Wire lamports ($actualLamports) != expected ($expectedRawAmount).",
                                    ),
                                )
                            }
                        }
                        if (ixAccounts.getOrNull(0) != fromWallet) {
                            discrepancies.add(
                                VerificationDiscrepancy(
                                    code = "SENDER_MISMATCH",
                                    message = "Sender ${ixAccounts.getOrNull(0)} != connected wallet $fromWallet.",
                                ),
                            )
                        }
                        if (ixAccounts.getOrNull(1) != recipientAddress) {
                            discrepancies.add(
                                VerificationDiscrepancy(
                                    code = "RECIPIENT_MISMATCH",
                                    message = "Recipient ${ixAccounts.getOrNull(1)} != reviewed recipient $recipientAddress.",
                                ),
                            )
                        }
                    }
                }

                ASSOCIATED_TOKEN_PROGRAM_ID -> {
                    if (isNativeSol) {
                        discrepancies.add(
                            VerificationDiscrepancy(
                                code = "UNEXPECTED_PROGRAM",
                                message = "Associated Token Program instruction is not allowed in a native SOL transfer.",
                            ),
                        )
                    } else {
                        ataCreateCount++
                        val validAtaData = ix.data.isEmpty() ||
                            (ix.data.size == 1 && (ix.data[0].toInt() == 0 || ix.data[0].toInt() == 1))
                        if (!validAtaData) {
                            discrepancies.add(
                                VerificationDiscrepancy(
                                    code = "UNEXPECTED_ATA_IX",
                                    message = "Associated Token instruction #$idx is not Create/CreateIdempotent.",
                                ),
                            )
                        }
                        if (ixAccounts.size < 6 ||
                            ixAccounts[0] != fromWallet ||
                            ixAccounts[1] != expectedRecipientAta ||
                            ixAccounts[2] != recipientAddress ||
                            ixAccounts[3] != mintAddress ||
                            ixAccounts[4] != LocalSolanaPrimitives.SYSTEM_PROGRAM_ID ||
                            ixAccounts[5] != effectiveTokenProgram
                        ) {
                            discrepancies.add(
                                VerificationDiscrepancy(
                                    code = "ATA_ACCOUNTS_MISMATCH",
                                    message = "Associated Token account creation targets unexpected accounts.",
                                ),
                            )
                        }
                    }
                }

                LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
                LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> {
                    if (isNativeSol || programId != effectiveTokenProgram) {
                        discrepancies.add(
                            VerificationDiscrepancy(
                                code = "UNEXPECTED_PROGRAM",
                                message = "Instruction #$idx targets unexpected token program $programId.",
                            ),
                        )
                    } else {
                        transferCount++
                        val tag = ix.data.firstOrNull()?.toInt()?.and(0xFF)
                        val isTransferChecked = tag == 12 && ix.data.size == 10
                        val isTransferCheckedWithFee = programId == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID &&
                            tag == 26 &&
                            ix.data.size == 19 &&
                            (ix.data[1].toInt() and 0xFF) == 1

                        if (!isTransferChecked && !isTransferCheckedWithFee) {
                            discrepancies.add(
                                VerificationDiscrepancy(
                                    code = "UNEXPECTED_TOKEN_IX",
                                    message = "Token instruction #$idx is not TransferChecked/TransferCheckedWithFee (tag=$tag).",
                                ),
                            )
                        } else {
                            val actualRaw = if (isTransferChecked) {
                                LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            } else {
                                LocalSolanaPrimitives.readU64Le(ix.data, 2)
                            }
                            val actualDecimals = if (isTransferChecked) {
                                ix.data[9].toInt() and 0xFF
                            } else {
                                ix.data[10].toInt() and 0xFF
                            }
                            if (actualRaw != expectedRawAmount) {
                                discrepancies.add(
                                    VerificationDiscrepancy(
                                        code = "AMOUNT_MISMATCH",
                                        message = "Wire token amount ($actualRaw) != expected ($expectedRawAmount).",
                                    ),
                                )
                            }
                            if (actualDecimals != expectedDecimals) {
                                discrepancies.add(
                                    VerificationDiscrepancy(
                                        code = "DECIMALS_MISMATCH",
                                        message = "Wire token decimals ($actualDecimals) != expected ($expectedDecimals).",
                                    ),
                                )
                            }
                            if (ixAccounts.getOrNull(0) != expectedSenderAta) {
                                discrepancies.add(
                                    VerificationDiscrepancy(
                                        code = "SENDER_MISMATCH",
                                        message = "Source ATA ${ixAccounts.getOrNull(0)} != expected $expectedSenderAta.",
                                    ),
                                )
                            }
                            if (ixAccounts.getOrNull(1) != mintAddress) {
                                discrepancies.add(
                                    VerificationDiscrepancy(
                                        code = "MINT_MISMATCH",
                                        message = "Token mint ${ixAccounts.getOrNull(1)} != expected $mintAddress.",
                                    ),
                                )
                            }
                            if (ixAccounts.getOrNull(2) != expectedRecipientAta) {
                                discrepancies.add(
                                    VerificationDiscrepancy(
                                        code = "RECIPIENT_MISMATCH",
                                        message = "Destination ATA ${ixAccounts.getOrNull(2)} != expected $expectedRecipientAta.",
                                    ),
                                )
                            }
                            if (ixAccounts.getOrNull(3) != fromWallet) {
                                discrepancies.add(
                                    VerificationDiscrepancy(
                                        code = "AUTHORITY_MISMATCH",
                                        message = "Token transfer authority ${ixAccounts.getOrNull(3)} != connected wallet $fromWallet.",
                                    ),
                                )
                            }
                        }
                    }
                }

                MEMO_PROGRAM_ID,
                MEMO_V1_PROGRAM_ID -> {
                    if (cleanMemo == null) {
                        discrepancies.add(
                            VerificationDiscrepancy(
                                code = "UNEXPECTED_MEMO_IX",
                                message = "Wire transaction includes an unexpected memo instruction.",
                            ),
                        )
                    } else {
                        memoCount++
                        val actualMemo = ix.data.toString(Charsets.UTF_8)
                        if (actualMemo != cleanMemo) {
                            discrepancies.add(
                                VerificationDiscrepancy(
                                    code = "MEMO_MISMATCH",
                                    message = "Wire memo differs from reviewed memo.",
                                ),
                            )
                        }
                    }
                }

                else -> {
                    discrepancies.add(
                        VerificationDiscrepancy(
                            code = "UNEXPECTED_PROGRAM",
                            message = "Instruction #$idx targets unexpected program $programId.",
                        ),
                    )
                }
            }
        }

        if (transferCount != 1) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = if (transferCount == 0) "MISSING_TRANSFER_IX" else "DUPLICATE_TRANSFER_IX",
                    message = "Expected exactly 1 transfer instruction, found $transferCount.",
                ),
            )
        }
        if (ataCreateCount > 1) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "DUPLICATE_ATA_IX",
                    message = "Expected at most 1 Associated Token creation instruction, found $ataCreateCount.",
                ),
            )
        }
        if (cleanMemo != null && memoCount != 1) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "MEMO_COUNT_MISMATCH",
                    message = "Expected 1 memo instruction, found $memoCount.",
                ),
            )
        }

        val reconstructed = runCatching {
            reconstructWireTransaction(
                cluster = cluster,
                unsignedTxBytes = unsignedTxBytes,
                signerWallet = fromWallet,
                marketQualityByMint = reviewedModel?.marketQuality?.associateBy { it.mint }.orEmpty(),
            )
        }.getOrNull()

        if (reviewedModel != null && reconstructed != null) {
            if (reviewedModel.cluster != cluster) {
                discrepancies.add(
                    VerificationDiscrepancy(
                        code = "CLUSTER_MISMATCH",
                        message = "Reviewed cluster ${reviewedModel.cluster} != signing cluster $cluster.",
                    ),
                )
            }
            discrepancies.addAll(
                compareNonSquadsReview(
                    expected = reviewedModel,
                    actualWire = reconstructed.review,
                    allowBoilerplatePrograms = true,
                ),
            )
        }

        if (reconstructed == null && discrepancies.isEmpty()) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "WIRE_RECONSTRUCT_FAILED",
                    message = "Unable to reconstruct direct transfer review from wire bytes.",
                ),
            )
        }

        return if (discrepancies.isEmpty() && reconstructed != null) {
            VerificationGateResult.Verified(
                onChainReview = reconstructed.review,
                decodedWireTx = wire,
                includesExecute = false,
            )
        } else {
            VerificationGateResult.Refused(discrepancies)
        }
    }

    /**
     * Cross-checks a user-reviewed [NormalizedReviewModel] against the locally decoded
     * non-Squads wire transaction truth (programs, permission changes, close accounts, and assets).
     */
    fun compareNonSquadsReview(
        expected: NormalizedReviewModel,
        actualWire: NormalizedReviewModel,
        allowBoilerplatePrograms: Boolean = false,
    ): List<VerificationDiscrepancy> {
        val issues = ArrayList<VerificationDiscrepancy>()
        val boilerplatePrograms = setOf(
            LocalSolanaPrimitives.COMPUTE_BUDGET_PROGRAM_ID,
            ASSOCIATED_TOKEN_PROGRAM_ID,
            MEMO_PROGRAM_ID,
            MEMO_V1_PROGRAM_ID,
        )

        if (expected.cluster != actualWire.cluster) {
            issues.add(
                VerificationDiscrepancy(
                    code = "CLUSTER_MISMATCH",
                    message = "Reviewed cluster ${expected.cluster} != wire transaction cluster ${actualWire.cluster}.",
                ),
            )
        }

        // 1. Verify no hidden programs were added in the wire bytes
        val expectedPrograms = expected.programIds.toSet()
        val hiddenPrograms = actualWire.programIds.filter { programId ->
            programId !in expectedPrograms && (!allowBoilerplatePrograms || programId !in boilerplatePrograms)
        }
        if (hiddenPrograms.isNotEmpty()) {
            issues.add(
                VerificationDiscrepancy(
                    code = "HIDDEN_PROGRAM_IN_WIRE_TX",
                    message = "Wire transaction invokes program(s) not disclosed in review: ${hiddenPrograms.joinToString()}",
                ),
            )
        }

        // 2. Verify no hidden permission changes (delegate approvals, SetAuthority, System.Assign)
        val expectedPermsByKind = expected.proposalPermissionChanges.groupBy { it.kind }
        val actualPermsByKind = actualWire.proposalPermissionChanges.groupBy { it.kind }
        for ((kind, actualList) in actualPermsByKind) {
            val expList = expectedPermsByKind[kind].orEmpty()
            if (actualList.size > expList.size) {
                issues.add(
                    VerificationDiscrepancy(
                        code = "HIDDEN_PERMISSION_CHANGE",
                        message = "Wire transaction contains ${actualList.size} $kind permission change(s), while review listed ${expList.size}.",
                    ),
                )
            } else {
                val expectedAuthorities = expList.mapNotNull { it.authorityAddress }.toSet()
                val undisclosedAuth = actualList
                    .mapNotNull { it.authorityAddress }
                    .filter { expectedAuthorities.isNotEmpty() && it !in expectedAuthorities }
                if (undisclosedAuth.isNotEmpty()) {
                    issues.add(
                        VerificationDiscrepancy(
                            code = "PERMISSION_AUTHORITY_DIVERGENCE",
                            message = "Wire transaction $kind targets undisclosed authority: ${undisclosedAuth.joinToString()}",
                        ),
                    )
                }
            }
        }

        // 3. Verify CloseAccount instructions are disclosed (either in assetChanges or proposalPermissionChanges)
        val actualCloseAccounts = actualWire.assetChanges.filter { it.direction == AssetChangeDirection.CLOSE_ACCOUNT }
        val expectedCloseAssetCount = expected.assetChanges.count { it.direction == AssetChangeDirection.CLOSE_ACCOUNT }
        val expectedClosePermCount = expected.proposalPermissionChanges.count { it.kind == "CLOSE_ACCOUNT" }
        val disclosedCloseCount = maxOf(expectedCloseAssetCount, expectedClosePermCount)
        if (actualCloseAccounts.size > disclosedCloseCount) {
            issues.add(
                VerificationDiscrepancy(
                    code = "HIDDEN_CLOSE_ACCOUNT",
                    message = "Wire transaction closes ${actualCloseAccounts.size} token account(s), while review listed $disclosedCloseCount.",
                ),
            )
        }

        // 4. Verify non-CloseAccount asset changes match in count, mint, destination, and amount
        val actualAssets = actualWire.assetChanges.filter { it.direction != AssetChangeDirection.CLOSE_ACCOUNT }
        val expectedAssets = expected.assetChanges.filter { it.direction != AssetChangeDirection.CLOSE_ACCOUNT }
        if (expectedAssets.size != actualAssets.size) {
            issues.add(
                VerificationDiscrepancy(
                    code = "ASSET_COUNT_DIVERGENCE",
                    message = "Review showed ${expectedAssets.size} asset change(s), wire transaction has ${actualAssets.size}.",
                ),
            )
        } else {
            expectedAssets.zip(actualAssets).forEachIndexed { idx, (exp, act) ->
                val mintMatches = exp.mint == act.mint
                val amountMatches = normalizeDecimal(exp.requestedAmountUi) == normalizeDecimal(act.requestedAmountUi)
                val destinationMatches = destinationsEquivalent(
                    expectedDest = exp.destinationAccount,
                    actualDest = act.destinationAccount,
                    mint = act.mint,
                )
                if (!mintMatches || !amountMatches || !destinationMatches) {
                    issues.add(
                        VerificationDiscrepancy(
                            code = "ASSET_DETAIL_DIVERGENCE",
                            message = "Asset change #$idx diverges between review (${exp.requestedAmountUi} ${exp.mint} -> ${exp.destinationAccount}) and wire (${act.requestedAmountUi} ${act.mint} -> ${act.destinationAccount}).",
                        ),
                    )
                }
            }
        }

        return issues
    }

    private fun destinationsEquivalent(
        expectedDest: String?,
        actualDest: String?,
        mint: String,
    ): Boolean {
        if (expectedDest == actualDest) return true
        if (expectedDest.isNullOrBlank() || actualDest.isNullOrBlank()) return false
        if (mint == LocalSolanaPrimitives.WRAPPED_SOL_MINT || mint == "unknown-spl-mint") return false
        val validMint = runCatching { LocalSolanaPrimitives.decodePubkey32(mint) }.isSuccess
        val validOwner = runCatching { LocalSolanaPrimitives.decodePubkey32(expectedDest) }.isSuccess
        if (!validMint || !validOwner) return false
        val splAta = runCatching {
            deriveAssociatedTokenAddress(expectedDest, mint, LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID)
        }.getOrNull()
        val token2022Ata = runCatching {
            deriveAssociatedTokenAddress(expectedDest, mint, LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID)
        }.getOrNull()
        return actualDest == splAta || actualDest == token2022Ata
    }

    private fun verifyVoteAccounts(
        resolvedAccounts: List<String?>,
        expectedMultisig: String,
        expectedMember: String,
        expectedProposal: String,
        discrepancies: MutableList<VerificationDiscrepancy>,
    ) {
        if (resolvedAccounts.size < 3) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "MISSING_VOTE_ACCOUNTS",
                    message = "Squads vote instruction requires at least 3 accounts, found ${resolvedAccounts.size}.",
                ),
            )
            return
        }
        if (resolvedAccounts[0] != expectedMultisig) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "MULTISIG_MISMATCH",
                    message = "Vote multisig account ${resolvedAccounts[0]} != reviewed $expectedMultisig.",
                ),
            )
        }
        if (resolvedAccounts[1] != expectedMember) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "MEMBER_MISMATCH",
                    message = "Vote member signer ${resolvedAccounts[1]} != connected wallet $expectedMember.",
                ),
            )
        }
        if (resolvedAccounts[2] != expectedProposal) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "PROPOSAL_PDA_MISMATCH",
                    message = "Vote proposal PDA ${resolvedAccounts[2]} != derived $expectedProposal.",
                ),
            )
        }
    }

    private fun verifyExecuteAccounts(
        resolvedAccounts: List<String?>,
        expectedMultisig: String,
        expectedProposal: String,
        expectedVaultTx: String,
        expectedMember: String,
        discrepancies: MutableList<VerificationDiscrepancy>,
    ) {
        if (resolvedAccounts.size < 4) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "MISSING_EXECUTE_ACCOUNTS",
                    message = "vaultTransactionExecute requires at least 4 accounts, found ${resolvedAccounts.size}.",
                ),
            )
            return
        }
        if (resolvedAccounts[0] != expectedMultisig) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "EXEC_MULTISIG_MISMATCH",
                    message = "Execute multisig ${resolvedAccounts[0]} != reviewed $expectedMultisig.",
                ),
            )
        }
        if (resolvedAccounts[1] != expectedProposal) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "EXEC_PROPOSAL_MISMATCH",
                    message = "Execute proposal ${resolvedAccounts[1]} != derived $expectedProposal.",
                ),
            )
        }
        if (resolvedAccounts[2] != expectedVaultTx) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "EXEC_VAULTTX_MISMATCH",
                    message = "Execute vaultTransaction ${resolvedAccounts[2]} != derived $expectedVaultTx.",
                ),
            )
        }
        if (resolvedAccounts[3] != expectedMember) {
            discrepancies.add(
                VerificationDiscrepancy(
                    code = "EXEC_MEMBER_MISMATCH",
                    message = "Execute member ${resolvedAccounts[3]} != connected wallet $expectedMember.",
                ),
            )
        }
    }

    private suspend fun builtInReconstruct(
        cluster: SolanaCluster,
        multisigPda: String,
        transactionIndex: ULong,
        memberWallet: String?,
        marketQualityByMint: Map<String, MarketQualityInfo>,
        workerReviewToCrossCheck: NormalizedReviewModel?,
        nowEpochSec: Long,
    ): LocalReconstructionResult {
        val proposalPda = LocalSolanaPrimitives.deriveProposalPda(multisigPda, transactionIndex).first
        val vaultTxPda = LocalSolanaPrimitives.deriveVaultTransactionPda(multisigPda, transactionIndex).first

        val accounts = rpcClient.getMultipleAccounts(
            cluster = cluster,
            addresses = listOf(multisigPda, proposalPda, vaultTxPda),
        )
        val multisigInfo = accounts.getOrNull(0)
            ?: throw IllegalStateException("Multisig account $multisigPda not found on $cluster")
        val proposalInfo = accounts.getOrNull(1)
            ?: throw IllegalStateException("Proposal account $proposalPda not found on $cluster")
        val vaultTxInfo = accounts.getOrNull(2)
            ?: throw IllegalStateException("VaultTransaction account $vaultTxPda not found on $cluster")

        require(multisigInfo.owner == LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID) {
            "Multisig account is owned by ${multisigInfo.owner}, not Squads v4"
        }
        require(proposalInfo.owner == LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID) {
            "Proposal account is owned by ${proposalInfo.owner}, not Squads v4"
        }
        require(vaultTxInfo.owner == LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID) {
            "VaultTransaction account is owned by ${vaultTxInfo.owner}, not Squads v4"
        }

        val multisig = LocalSolanaPrimitives.decodeMultisigAccount(multisigInfo.data)
        val proposal = LocalSolanaPrimitives.decodeProposalAccount(proposalInfo.data)
        val vaultTx = LocalSolanaPrimitives.decodeVaultTransactionAccount(vaultTxInfo.data)

        require(proposal.multisig == multisigPda) {
            "Proposal multisig mismatch (${proposal.multisig} != $multisigPda)"
        }
        require(proposal.transactionIndex == transactionIndex) {
            "Proposal transactionIndex mismatch (${proposal.transactionIndex} != $transactionIndex)"
        }
        require(vaultTx.multisig == multisigPda && vaultTx.index == transactionIndex) {
            "VaultTransaction account does not match multisig/index"
        }

        val vaultPda = LocalSolanaPrimitives.deriveVaultPda(multisigPda, vaultTx.vaultIndex).first

        // Resolve ALT keys if present
        val resolvedKeys = ArrayList<String>(vaultTx.accountKeys)
        if (vaultTx.addressTableLookups.isNotEmpty()) {
            val altAddresses = vaultTx.addressTableLookups.map { it.accountKey }
            val altAccounts = rpcClient.getMultipleAccounts(cluster, altAddresses)
            val writableResolved = ArrayList<String>()
            val readonlyResolved = ArrayList<String>()
            vaultTx.addressTableLookups.forEachIndexed { idx, lookup ->
                val altData = altAccounts.getOrNull(idx)?.data
                    ?: throw IllegalStateException("ALT account ${lookup.accountKey} not found on-chain")
                val tableKeys = LocalSolanaPrimitives.decodeAddressLookupTableAddresses(altData)
                lookup.writableIndexes.forEach { wIdx ->
                    writableResolved.add(
                        tableKeys.getOrNull(wIdx)
                            ?: throw IllegalStateException("ALT writable index $wIdx out of bounds"),
                    )
                }
                lookup.readonlyIndexes.forEach { rIdx ->
                    readonlyResolved.add(
                        tableKeys.getOrNull(rIdx)
                            ?: throw IllegalStateException("ALT readonly index $rIdx out of bounds"),
                    )
                }
            }
            resolvedKeys.addAll(writableResolved)
            resolvedKeys.addAll(readonlyResolved)
        }

        // Decode inner vault instructions into AssetChanges, ProposalPermissionChanges, and Mints to inspect
        val assetChanges = ArrayList<AssetChangeItem>()
        val proposalChanges = ArrayList<PermissionItem>()
        val programIds = LinkedHashSet<String>()
        val mintsToInspect = LinkedHashSet<String>()
        val warnings = ArrayList<String>()

        for (ix in vaultTx.instructions) {
            val programId = resolvedKeys.getOrNull(ix.programIdIndex) ?: "UnknownProgram"
            programIds.add(programId)
            val ixAccounts = ix.accountIndexes.mapNotNull { resolvedKeys.getOrNull(it) }

            when (programId) {
                LocalSolanaPrimitives.SYSTEM_PROGRAM_ID -> {
                    if (ix.data.size >= 12 && LocalSolanaPrimitives.readU32Le(ix.data, 0) == 2u) {
                        val lamports = LocalSolanaPrimitives.readU64Le(ix.data, 4)
                        val from = ixAccounts.getOrNull(0)
                        val to = ixAccounts.getOrNull(1)
                        val solAmountUi = formatUnits(lamports, 9)
                        val solMarket = marketQualityByMint[LocalSolanaPrimitives.WRAPPED_SOL_MINT]
                        val usdValue = solMarket?.referencePriceUsd?.let { price ->
                            BigDecimal(solAmountUi).multiply(BigDecimal.valueOf(price))
                                .setScale(4, RoundingMode.HALF_UP).toDouble()
                        }
                        assetChanges.add(
                            AssetChangeItem(
                                mint = LocalSolanaPrimitives.WRAPPED_SOL_MINT,
                                symbol = "SOL",
                                decimals = 9,
                                direction = if (to == vaultPda) AssetChangeDirection.INCOMING else AssetChangeDirection.OUTGOING,
                                sourceAccount = from,
                                destinationAccount = to,
                                requestedAmountUi = solAmountUi,
                                referenceUsdValue = usdValue,
                                isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                marketReferenceCluster = if (solMarket != null) SolanaCluster.MAINNET_BETA else null,
                                priceUnavailableReason = if (usdValue == null) GatolanaContract.PRICE_UNAVAILABLE_MESSAGE else null,
                            ),
                        )
                    }
                }

                LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
                LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> {
                    val tag = ix.data.firstOrNull()?.toInt()?.and(0xFF)
                    when (tag) {
                        // Transfer (3): u8 tag + u64 amount; accounts: [source, dest, owner]
                        3 -> if (ix.data.size >= 9) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = "unknown-spl-mint",
                                    symbol = "TOKEN",
                                    decimals = 0,
                                    direction = AssetChangeDirection.OUTGOING,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    destinationAccount = ixAccounts.getOrNull(1),
                                    requestedAmountUi = raw.toString(),
                                    isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                    priceUnavailableReason = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                                ),
                            )
                        }
                        // TransferChecked (12): u8 tag + u64 amount + u8 decimals; accounts: [source, mint, dest, owner]
                        12 -> if (ix.data.size >= 10) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            val decimals = ix.data[9].toInt() and 0xFF
                            val mint = ixAccounts.getOrNull(1) ?: "unknown-mint"
                            mintsToInspect.add(mint)
                            val uiAmount = formatUnits(raw, decimals)
                            val market = marketQualityByMint[mint]
                            val usdValue = market?.referencePriceUsd?.let { price ->
                                BigDecimal(uiAmount).multiply(BigDecimal.valueOf(price))
                                    .setScale(4, RoundingMode.HALF_UP).toDouble()
                            }
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = mint,
                                    symbol = market?.symbol,
                                    decimals = decimals,
                                    direction = AssetChangeDirection.OUTGOING,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    destinationAccount = ixAccounts.getOrNull(2),
                                    requestedAmountUi = uiAmount,
                                    referenceUsdValue = usdValue,
                                    isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                    marketReferenceCluster = if (market != null) SolanaCluster.MAINNET_BETA else null,
                                    priceUnavailableReason = if (usdValue == null) GatolanaContract.PRICE_UNAVAILABLE_MESSAGE else null,
                                ),
                            )
                        }
                        // Approve (4): u8 tag + u64 amount; accounts: [source, delegate, owner]
                        4 -> if (ix.data.size >= 9) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            val delegate = ixAccounts.getOrNull(1)
                            val spendDesc = if (raw == ULong.MAX_VALUE) {
                                "Allows another wallet to spend unlimited tokens from this vault."
                            } else {
                                "Allows another wallet to spend tokens from this vault."
                            }
                            proposalChanges.add(
                                PermissionItem(
                                    scope = PermissionScope.PROPOSAL_CHANGE,
                                    kind = "DELEGATE_APPROVAL",
                                    severity = RiskSeverity.CRITICAL,
                                    title = "Spender approval",
                                    detail = spendDesc,
                                    authorityAddress = delegate,
                                ),
                            )
                        }
                        // ApproveChecked (13): u8 tag + u64 amount + u8 decimals; accounts: [source, mint, delegate, owner]
                        13 -> if (ix.data.size >= 10) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            val decimals = ix.data[9].toInt() and 0xFF
                            val mint = ixAccounts.getOrNull(1)
                            val delegate = ixAccounts.getOrNull(2)
                            if (mint != null) mintsToInspect.add(mint)
                            val spendDesc = if (raw == ULong.MAX_VALUE) {
                                "Allows another wallet to spend unlimited tokens from this vault."
                            } else {
                                "Allows another wallet to spend up to ${formatUnits(raw, decimals)} tokens from this vault."
                            }
                            proposalChanges.add(
                                PermissionItem(
                                    scope = PermissionScope.PROPOSAL_CHANGE,
                                    kind = "DELEGATE_APPROVAL",
                                    severity = RiskSeverity.CRITICAL,
                                    title = "Spender approval",
                                    detail = spendDesc,
                                    mint = mint,
                                    authorityAddress = delegate,
                                ),
                            )
                        }
                        // SetAuthority (6): u8 tag + u8 authorityType + Option<Pubkey> newAuthority
                        6 -> if (ix.data.size >= 3) {
                            val hasNewAuth = ix.data[2].toInt() != 0
                            val newAuth = if (hasNewAuth && ix.data.size >= 35) {
                                com.funkatronics.encoders.Base58.encodeToString(ix.data.copyOfRange(3, 35))
                            } else {
                                null
                            }
                            proposalChanges.add(
                                PermissionItem(
                                    scope = PermissionScope.PROPOSAL_CHANGE,
                                    kind = "SET_AUTHORITY",
                                    severity = RiskSeverity.CRITICAL,
                                    title = if (newAuth != null) "Transfers account authority" else "Revokes account authority",
                                    detail = if (newAuth != null) {
                                        "Reassigns account control to another address."
                                    } else {
                                        "Permanently removes this authority."
                                    },
                                    authorityAddress = newAuth,
                                ),
                            )
                        }
                        // Burn (8) / BurnChecked (15)
                        8, 15 -> if (ix.data.size >= 9) {
                            val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                            val decimals = if (tag == 15 && ix.data.size >= 10) ix.data[9].toInt() and 0xFF else 0
                            val mint = ixAccounts.getOrNull(1) ?: "unknown-mint"
                            if (mint != "unknown-mint") mintsToInspect.add(mint)
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = mint,
                                    decimals = decimals,
                                    direction = AssetChangeDirection.BURN,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    requestedAmountUi = formatUnits(raw, decimals),
                                    isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                    priceUnavailableReason = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                                ),
                            )
                        }
                        // CloseAccount (9)
                        9 -> {
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = "account-close",
                                    decimals = 0,
                                    direction = AssetChangeDirection.CLOSE_ACCOUNT,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    destinationAccount = ixAccounts.getOrNull(1),
                                    requestedAmountUi = "0",
                                    isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                    priceUnavailableReason = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // Inspect on-chain SPL / Token-2022 mints for Existing Token Permissions
        val existingPermissions = ArrayList<PermissionItem>()
        if (mintsToInspect.isNotEmpty()) {
            val mintList = mintsToInspect.toList()
            val mintAccounts = runCatching { rpcClient.getMultipleAccounts(cluster, mintList) }.getOrNull()
            mintList.forEachIndexed { idx, mintAddr ->
                val info = mintAccounts?.getOrNull(idx)
                if (info != null && info.data.size >= 82) {
                    val decodedMint = runCatching { LocalSolanaPrimitives.decodeTokenMint(info.data) }.getOrNull()
                    if (decodedMint != null) {
                        existingPermissions.addAll(extractExistingMintPermissions(mintAddr, decodedMint))
                    }
                }
            }
        }

        val lifecycle = computeLifecycle(
            multisig = multisig,
            proposal = proposal,
            memberWallet = memberWallet,
            nowEpochSec = nowEpochSec,
        )

        val category = classifyCategory(assetChanges, proposalChanges, vaultTx.instructions.size)
        val headline = buildHeadline(category, assetChanges, proposalChanges)
        val summary = buildSummary(cluster, assetChanges, proposalChanges, existingPermissions)

        if (existingPermissions.any { it.kind == "PERMANENT_DELEGATE" }) {
            warnings.add("Token issuer can transfer or burn tokens from any wallet.")
        }
        if (existingPermissions.any { it.kind == "TRANSFER_FEE_CONFIG" }) {
            warnings.add("This token deducts a fee on every transfer.")
        }
        if (proposalChanges.isNotEmpty()) {
            warnings.add("This proposal grants spending or authority permissions.")
        }
        if (lifecycle.isStale && lifecycle.proposalStatus == ProposalStatus.ACTIVE) {
            warnings.add("Proposal has expired and can no longer receive votes.")
        }

        val review = NormalizedReviewModel(
            cluster = cluster,
            multisigPda = multisigPda,
            vaultPda = vaultPda,
            proposalPda = proposalPda,
            transactionIndex = transactionIndex.toString(),
            category = category,
            headline = headline,
            summary = summary,
            verifiedLocallyOnDevice = true,
            lifecycle = lifecycle,
            assetChanges = assetChanges,
            marketQuality = marketQualityByMint.values.toList(),
            existingTokenPermissions = existingPermissions,
            proposalPermissionChanges = proposalChanges,
            programIds = programIds.toList(),
            warnings = warnings,
            isDevnetDemo = cluster == SolanaCluster.DEVNET,
            attribution = CoinGeckoAttribution(),
        )

        val discrepancies = if (workerReviewToCrossCheck != null) {
            compareReviews(expected = workerReviewToCrossCheck, actualOnChain = review)
        } else {
            emptyList()
        }

        return LocalReconstructionResult(
            review = review,
            discrepanciesWithWorker = discrepancies,
        )
    }

    private fun extractExistingMintPermissions(
        mintAddress: String,
        mint: LocalSolanaPrimitives.DecodedTokenMint,
    ): List<PermissionItem> {
        val items = ArrayList<PermissionItem>()
        if (mint.mintAuthority != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "MINT_AUTHORITY_ACTIVE",
                    severity = RiskSeverity.MEDIUM,
                    title = "Mint authority active",
                    detail = "Issuer can mint additional token supply.",
                    mint = mintAddress,
                    authorityAddress = mint.mintAuthority,
                ),
            )
        }
        if (mint.freezeAuthority != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "FREEZE_AUTHORITY_ACTIVE",
                    severity = RiskSeverity.MEDIUM,
                    title = "Freeze authority active",
                    detail = "Issuer can freeze holder token accounts.",
                    mint = mintAddress,
                    authorityAddress = mint.freezeAuthority,
                ),
            )
        }
        if (mint.transferFeeBps != null && mint.transferFeeBps > 0) {
            val pct = if (mint.transferFeeBps % 100 == 0) {
                "${mint.transferFeeBps / 100}%"
            } else {
                String.format(java.util.Locale.US, "%.2f%%", mint.transferFeeBps / 100.0)
            }
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "TRANSFER_FEE_CONFIG",
                    severity = if (mint.transferFeeBps >= 500) RiskSeverity.HIGH else RiskSeverity.MEDIUM,
                    title = "Transfer fee ($pct)",
                    detail = "$pct fee is deducted on every transfer.",
                    mint = mintAddress,
                    extensionTag = LocalSolanaPrimitives.EXT_TRANSFER_FEE_CONFIG,
                    transferFeeBps = mint.transferFeeBps,
                    maximumFeeRaw = mint.transferFeeMaximumRaw?.toString(),
                ),
            )
        }
        if (mint.defaultAccountState == 2) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "DEFAULT_ACCOUNT_STATE_FROZEN",
                    severity = RiskSeverity.HIGH,
                    title = "Accounts start frozen",
                    detail = "New accounts for this token are frozen until thawed by the issuer.",
                    mint = mintAddress,
                    extensionTag = LocalSolanaPrimitives.EXT_DEFAULT_ACCOUNT_STATE,
                ),
            )
        }
        if (mint.nonTransferable) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "NON_TRANSFERABLE",
                    severity = RiskSeverity.MEDIUM,
                    title = "Non-transferable token",
                    detail = "Tokens cannot be sent to another wallet once received.",
                    mint = mintAddress,
                    extensionTag = LocalSolanaPrimitives.EXT_NON_TRANSFERABLE,
                ),
            )
        }
        if (mint.permanentDelegate != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "PERMANENT_DELEGATE",
                    severity = RiskSeverity.CRITICAL,
                    title = "Permanent delegate active",
                    detail = "Issuer can transfer or burn tokens from any wallet without approval.",
                    mint = mintAddress,
                    authorityAddress = mint.permanentDelegate,
                    extensionTag = LocalSolanaPrimitives.EXT_PERMANENT_DELEGATE,
                ),
            )
        }
        if (mint.transferHookProgramId != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "TRANSFER_HOOK",
                    severity = RiskSeverity.HIGH,
                    title = "External transfer hook",
                    detail = "Runs an external program on every transfer.",
                    mint = mintAddress,
                    authorityAddress = mint.transferHookProgramId,
                    extensionTag = LocalSolanaPrimitives.EXT_TRANSFER_HOOK,
                ),
            )
        }
        return items
    }

    private fun computeLifecycle(
        multisig: LocalSolanaPrimitives.DecodedMultisigAccount,
        proposal: LocalSolanaPrimitives.DecodedProposalAccount,
        memberWallet: String?,
        nowEpochSec: Long,
    ): ProposalLifecycleModel {
        val status = when (proposal.statusTag) {
            0 -> ProposalStatus.DRAFT
            1 -> ProposalStatus.ACTIVE
            2 -> ProposalStatus.REJECTED
            3, 4 -> ProposalStatus.APPROVED
            5 -> ProposalStatus.EXECUTED
            6 -> ProposalStatus.CANCELLED
            else -> ProposalStatus.UNKNOWN
        }
        val member = memberWallet?.let { w -> multisig.members.firstOrNull { it.key == w } }
        val perms = MemberPermissions(
            canInitiate = member?.canInitiate ?: false,
            canVote = member?.canVote ?: false,
            canExecute = member?.canExecute ?: false,
        )
        val isStale = proposal.transactionIndex <= multisig.staleTransactionIndex
        val hasVoted = memberWallet != null && (
            memberWallet in proposal.approved ||
                memberWallet in proposal.rejected ||
                memberWallet in proposal.cancelled
            )

        val unlockTimestampSec = if (status == ProposalStatus.APPROVED && multisig.timeLock > 0L) {
            proposal.statusTimestampSec?.plus(multisig.timeLock)
        } else {
            null
        }

        // Follow exact Squads v4 rules: proposals approved BEFORE becoming stale can STILL execute!
        val executionState = when (status) {
            ProposalStatus.EXECUTED -> ExecutionState.EXECUTED
            ProposalStatus.APPROVED -> {
                if (unlockTimestampSec != null && nowEpochSec < unlockTimestampSec) {
                    ExecutionState.TIMELOCK_PENDING
                } else {
                    ExecutionState.EXECUTABLE
                }
            }
            ProposalStatus.ACTIVE, ProposalStatus.DRAFT -> ExecutionState.NOT_APPROVED
            ProposalStatus.REJECTED, ProposalStatus.CANCELLED, ProposalStatus.UNKNOWN -> ExecutionState.UNAVAILABLE
        }

        return ProposalLifecycleModel(
            proposalStatus = status,
            executionState = executionState,
            submissionState = SubmissionState.IDLE,
            memberPermissions = perms,
            isStale = isStale,
            hasVoted = hasVoted,
            threshold = multisig.threshold,
            approvalsCount = proposal.approved.size,
            rejectionsCount = proposal.rejected.size,
            cancellationsCount = proposal.cancelled.size,
            timeLockSeconds = multisig.timeLock,
            unlockTimestampSec = unlockTimestampSec,
        )
    }

    private fun classifyCategory(
        assets: List<AssetChangeItem>,
        permissionChanges: List<PermissionItem>,
        instructionCount: Int,
    ): TransactionCategory = when {
        assets.isNotEmpty() && permissionChanges.isNotEmpty() -> TransactionCategory.MULTI_ACTION
        permissionChanges.isNotEmpty() -> TransactionCategory.PERMISSION_CHANGE
        assets.any { it.direction == AssetChangeDirection.OUTGOING } &&
            assets.any { it.direction == AssetChangeDirection.INCOMING } -> TransactionCategory.SWAP
        assets.isNotEmpty() -> TransactionCategory.TRANSFER
        instructionCount > 1 -> TransactionCategory.MULTI_ACTION
        else -> TransactionCategory.UNKNOWN
    }

    private fun buildHeadline(
        category: TransactionCategory,
        assets: List<AssetChangeItem>,
        permissionChanges: List<PermissionItem>,
    ): String = when (category) {
        TransactionCategory.TRANSFER -> {
            val first = assets.firstOrNull()
            if (first != null) {
                val tokenName = first.symbol?.takeIf { it.isNotBlank() }
                    ?: if (first.isDevnetDemoAsset) "Demo token" else "Token"
                "Send ${first.requestedAmountUi} $tokenName"
            } else {
                "Send assets"
            }
        }
        TransactionCategory.PERMISSION_CHANGE ->
            permissionChanges.firstOrNull()?.title ?: "Permission change"
        TransactionCategory.MULTI_ACTION ->
            if (permissionChanges.isNotEmpty()) {
                val permTitle = permissionChanges.first().title.lowercase()
                "Transfer & $permTitle"
            } else {
                "Multi-step transaction"
            }
        TransactionCategory.SWAP -> "Token swap"
        TransactionCategory.UNKNOWN -> "Vault proposal"
    }

    private fun buildSummary(
        cluster: SolanaCluster,
        assets: List<AssetChangeItem>,
        permissionChanges: List<PermissionItem>,
        existingPermissions: List<PermissionItem>,
    ): String {
        val parts = ArrayList<String>()
        if (assets.isNotEmpty()) {
            parts.add("${assets.size} asset movement(s)")
        }
        if (permissionChanges.isNotEmpty()) {
            parts.add("${permissionChanges.size} permission change(s) in this proposal")
        }
        if (existingPermissions.isNotEmpty()) {
            parts.add("${existingPermissions.size} existing token permission flag(s)")
        }
        val clusterLabel = if (cluster == SolanaCluster.DEVNET) "Devnet" else "Mainnet"
        return if (parts.isEmpty()) {
            "Independently verified on Solana $clusterLabel."
        } else {
            "Verified on-chain ($clusterLabel): ${parts.joinToString(" · ")}."
        }
    }

    fun compareReviews(
        expected: NormalizedReviewModel,
        actualOnChain: NormalizedReviewModel,
    ): List<VerificationDiscrepancy> {
        val issues = ArrayList<VerificationDiscrepancy>()
        if (expected.multisigPda != actualOnChain.multisigPda) {
            issues.add(
                VerificationDiscrepancy(
                    code = "REVIEW_MULTISIG_DIVERGENCE",
                    message = "Reviewed multisig ${expected.multisigPda} != on-chain ${actualOnChain.multisigPda}.",
                ),
            )
        }
        if (expected.proposalPda != actualOnChain.proposalPda) {
            issues.add(
                VerificationDiscrepancy(
                    code = "REVIEW_PROPOSAL_DIVERGENCE",
                    message = "Reviewed proposal PDA ${expected.proposalPda} != on-chain ${actualOnChain.proposalPda}.",
                ),
            )
        }
        if (expected.transactionIndex != actualOnChain.transactionIndex) {
            issues.add(
                VerificationDiscrepancy(
                    code = "REVIEW_INDEX_DIVERGENCE",
                    message = "Reviewed tx index ${expected.transactionIndex} != on-chain ${actualOnChain.transactionIndex}.",
                ),
            )
        }
        if (expected.lifecycle.proposalStatus != actualOnChain.lifecycle.proposalStatus) {
            issues.add(
                VerificationDiscrepancy(
                    code = "REVIEW_STATUS_DIVERGENCE",
                    message = "Reviewed status ${expected.lifecycle.proposalStatus} != on-chain ${actualOnChain.lifecycle.proposalStatus}.",
                ),
            )
        }
        if (expected.lifecycle.threshold != actualOnChain.lifecycle.threshold ||
            expected.lifecycle.timeLockSeconds != actualOnChain.lifecycle.timeLockSeconds
        ) {
            issues.add(
                VerificationDiscrepancy(
                    code = "REVIEW_MULTISIG_CONFIG_DIVERGENCE",
                    message = "Multisig threshold/timelock changed between review and on-chain state.",
                ),
            )
        }
        // Check that on-chain does not contain any hidden program IDs omitted by Worker/review
        val expectedPrograms = expected.programIds.toSet()
        val hiddenPrograms = actualOnChain.programIds.filterNot { it in expectedPrograms }
        if (hiddenPrograms.isNotEmpty() && expectedPrograms.isNotEmpty()) {
            issues.add(
                VerificationDiscrepancy(
                    code = "HIDDEN_PROGRAM_ONCHAIN",
                    message = "On-chain proposal invokes program(s) not shown in Worker review: ${hiddenPrograms.joinToString()}",
                ),
            )
        }
        // Check that on-chain does not contain hidden permission changes (e.g. hidden Approve / SetAuthority)
        if (actualOnChain.proposalPermissionChanges.size > expected.proposalPermissionChanges.size) {
            issues.add(
                VerificationDiscrepancy(
                    code = "HIDDEN_PERMISSION_CHANGE",
                    message = "On-chain proposal contains ${actualOnChain.proposalPermissionChanges.size} permission change(s), while review listed ${expected.proposalPermissionChanges.size}.",
                ),
            )
        }
        // Check that asset change counts, destinations, mints, and amounts match
        if (expected.assetChanges.size != actualOnChain.assetChanges.size) {
            issues.add(
                VerificationDiscrepancy(
                    code = "ASSET_COUNT_DIVERGENCE",
                    message = "Review showed ${expected.assetChanges.size} asset change(s), on-chain has ${actualOnChain.assetChanges.size}.",
                ),
            )
        } else {
            expected.assetChanges.zip(actualOnChain.assetChanges).forEachIndexed { idx, (exp, act) ->
                if (exp.mint != act.mint ||
                    exp.destinationAccount != act.destinationAccount ||
                    normalizeDecimal(exp.requestedAmountUi) != normalizeDecimal(act.requestedAmountUi)
                ) {
                    issues.add(
                        VerificationDiscrepancy(
                            code = "ASSET_DETAIL_DIVERGENCE",
                            message = "Asset change #$idx diverges between review (${exp.requestedAmountUi} ${exp.mint} -> ${exp.destinationAccount}) and on-chain (${act.requestedAmountUi} ${act.mint} -> ${act.destinationAccount}).",
                        ),
                    )
                }
            }
        }
        return issues
    }

    private fun normalizeDecimal(value: String): String =
        runCatching { BigDecimal(value).stripTrailingZeros().toPlainString() }.getOrDefault(value.trim())
}
