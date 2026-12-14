package app.gatolana.mobile.solana.squads

import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.ProposalLifecycleModel
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.SubmissionState

/**
 * Decoded Squads v4 `Proposal` on-chain account.
 */
data class DecodedProposalAccount(
    val multisig: String,
    val transactionIndex: ULong,
    val status: ProposalStatus,
    val rawStatusVariant: Int,
    val isExecuting: Boolean,
    val statusTimestampSec: Long?,
    val bump: Int,
    val approved: List<String>,
    val rejected: List<String>,
    val cancelled: List<String>,
    val bytesRead: Int,
) {
    fun hasApproved(wallet: String?): Boolean = wallet != null && approved.contains(wallet)

    fun hasRejected(wallet: String?): Boolean = wallet != null && rejected.contains(wallet)

    fun hasCancelled(wallet: String?): Boolean = wallet != null && cancelled.contains(wallet)

    fun hasVoted(wallet: String?): Boolean =
        hasApproved(wallet) || hasRejected(wallet) || hasCancelled(wallet)

    fun derivedProposalPda(
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = SquadsPda.getProposalPda(
        multisigPda = multisig,
        transactionIndex = transactionIndex,
        programId = programId,
    )
}

/**
 * Pure Kotlin Borsh decoder for Squads v4 `Proposal` account data.
 *
 * Exact byte layout (verified against @sqds/multisig v2.1.4):
 * - `[0..8)`  8B Anchor discriminator (`1a5ebdbb74883521`)
 * - `[8..40)` 32B `multisig`
 * - `[40..48)` `u64` `transactionIndex`
 * - `[48..)`  `ProposalStatus` Rust Borsh enum:
 *     - `0` = `Draft { timestamp: i64 }`
 *     - `1` = `Active { timestamp: i64 }`
 *     - `2` = `Rejected { timestamp: i64 }`
 *     - `3` = `Approved { timestamp: i64 }`
 *     - `4` = `Executing` (unit variant — 0 extra bytes, NO timestamp)
 *     - `5` = `Executed { timestamp: i64 }`
 *     - `6` = `Cancelled { timestamp: i64 }`
 * - `u8` `bump`
 * - `Vec<Pubkey>` `approved`
 * - `Vec<Pubkey>` `rejected`
 * - `Vec<Pubkey>` `cancelled`
 */
object ProposalAccountDecoder {
    private const val VARIANT_DRAFT = 0
    private const val VARIANT_ACTIVE = 1
    private const val VARIANT_REJECTED = 2
    private const val VARIANT_APPROVED = 3
    private const val VARIANT_EXECUTING = 4
    private const val VARIANT_EXECUTED = 5
    private const val VARIANT_CANCELLED = 6

    fun decode(data: ByteArray, offset: Int = 0): DecodedProposalAccount {
        val reader = BorshReader(data, offset)
        reader.expectDiscriminator(SquadsConstants.PROPOSAL_DISCRIMINATOR, "Proposal")

        val multisig = reader.readPubkey()
        val transactionIndex = reader.readU64()

        val statusVariant = reader.readU8()
        val status: ProposalStatus
        val statusTimestampSec: Long?
        var isExecuting = false

        when (statusVariant) {
            VARIANT_DRAFT -> {
                status = ProposalStatus.DRAFT
                statusTimestampSec = reader.readI64()
            }
            VARIANT_ACTIVE -> {
                status = ProposalStatus.ACTIVE
                statusTimestampSec = reader.readI64()
            }
            VARIANT_REJECTED -> {
                status = ProposalStatus.REJECTED
                statusTimestampSec = reader.readI64()
            }
            VARIANT_APPROVED -> {
                status = ProposalStatus.APPROVED
                statusTimestampSec = reader.readI64()
            }
            VARIANT_EXECUTING -> {
                // Intermediate CPI re-entrancy guard variant with no payload.
                status = ProposalStatus.UNKNOWN
                statusTimestampSec = null
                isExecuting = true
            }
            VARIANT_EXECUTED -> {
                status = ProposalStatus.EXECUTED
                statusTimestampSec = reader.readI64()
            }
            VARIANT_CANCELLED -> {
                status = ProposalStatus.CANCELLED
                statusTimestampSec = reader.readI64()
            }
            else -> throw IllegalArgumentException(
                "Unknown Squads ProposalStatus variant $statusVariant at offset ${reader.offset - 1}"
            )
        }

        val bump = reader.readU8()
        val approved = reader.readPubkeyVec()
        val rejected = reader.readPubkeyVec()
        val cancelled = reader.readPubkeyVec()

        return DecodedProposalAccount(
            multisig = multisig,
            transactionIndex = transactionIndex,
            status = status,
            rawStatusVariant = statusVariant,
            isExecuting = isExecuting,
            statusTimestampSec = statusTimestampSec,
            bump = bump,
            approved = approved,
            rejected = rejected,
            cancelled = cancelled,
            bytesRead = reader.offset - offset,
        )
    }
}

/**
 * Evaluates independent Squads v4 proposal lifecycle dimensions per Amendment v1.1 Section 3.
 *
 * Key Squads v4 rule enforced here:
 * - A proposal that reached `APPROVED` BEFORE `staleTransactionIndex` advanced CAN STILL EXECUTE.
 *   Staleness prevents activating/voting on `DRAFT` or `ACTIVE` proposals, NOT executing an
 *   already-`APPROVED` proposal.
 * - `ProposalStatus`, `ExecutionState`, `SubmissionState`, `MemberPermissions`, `isStale`, and
 *   `hasVoted` remain completely independent fields in [ProposalLifecycleModel].
 */
object ProposalLifecycleEvaluator {
    fun evaluate(
        multisig: DecodedMultisigAccount,
        proposal: DecodedProposalAccount,
        memberWallet: String?,
        nowEpochSec: Long,
        submissionState: SubmissionState = SubmissionState.IDLE,
    ): ProposalLifecycleModel {
        val isStale = multisig.isTransactionStale(proposal.transactionIndex)
        val memberPermissions = multisig.memberPermissionsOf(memberWallet)
        val hasVoted = proposal.hasVoted(memberWallet)

        val unlockTimestampSec: Long? = if (
            proposal.status == ProposalStatus.APPROVED &&
            multisig.timeLockSeconds > 0L &&
            proposal.statusTimestampSec != null
        ) {
            proposal.statusTimestampSec + multisig.timeLockSeconds
        } else {
            null
        }

        val executionState: ExecutionState = when (proposal.status) {
            ProposalStatus.EXECUTED -> ExecutionState.EXECUTED
            ProposalStatus.REJECTED,
            ProposalStatus.CANCELLED,
            ProposalStatus.UNKNOWN -> ExecutionState.UNAVAILABLE
            ProposalStatus.DRAFT,
            ProposalStatus.ACTIVE -> {
                if (isStale) {
                    // Squads v4 rejects votes/activation once transactionIndex <= staleTransactionIndex.
                    ExecutionState.UNAVAILABLE
                } else {
                    ExecutionState.NOT_APPROVED
                }
            }
            ProposalStatus.APPROVED -> {
                // Squads v4 allows executing an already-approved proposal even when isStale == true.
                if (unlockTimestampSec != null && nowEpochSec < unlockTimestampSec) {
                    ExecutionState.TIMELOCK_PENDING
                } else {
                    ExecutionState.EXECUTABLE
                }
            }
        }

        return ProposalLifecycleModel(
            proposalStatus = proposal.status,
            executionState = executionState,
            submissionState = submissionState,
            memberPermissions = memberPermissions,
            isStale = isStale,
            hasVoted = hasVoted,
            threshold = multisig.threshold,
            approvalsCount = proposal.approved.size,
            rejectionsCount = proposal.rejected.size,
            cancellationsCount = proposal.cancelled.size,
            timeLockSeconds = multisig.timeLockSeconds,
            unlockTimestampSec = unlockTimestampSec,
        )
    }

    fun canMemberApprove(lifecycle: ProposalLifecycleModel): Boolean =
        lifecycle.proposalStatus == ProposalStatus.ACTIVE &&
            !lifecycle.isStale &&
            lifecycle.memberPermissions.canVote &&
            !lifecycle.hasVoted

    fun canMemberReject(lifecycle: ProposalLifecycleModel): Boolean =
        lifecycle.proposalStatus == ProposalStatus.ACTIVE &&
            !lifecycle.isStale &&
            lifecycle.memberPermissions.canVote &&
            !lifecycle.hasVoted

    fun canMemberExecute(lifecycle: ProposalLifecycleModel): Boolean =
        lifecycle.executionState == ExecutionState.EXECUTABLE &&
            lifecycle.memberPermissions.canExecute

    /**
     * Exact Master Plan §2.2 rule for combining `proposalApprove` + `vaultTransactionExecute`
     * into a single atomic Solana transaction:
     * 1. Proposal is ACTIVE and not stale.
     * 2. Connected member has both Vote and Execute permissions and has not already voted.
     * 3. This vote meets or exceeds `multisig.threshold`.
     * 4. `multisig.timeLockSeconds == 0L`.
     * 5. Combined serialized transaction size (when known) is <= 1,232 bytes.
     */
    fun canCombineApproveAndExecute(
        multisig: DecodedMultisigAccount,
        proposal: DecodedProposalAccount,
        memberWallet: String?,
        estimatedCombinedTxBytes: Int? = null,
    ): Boolean {
        if (proposal.status != ProposalStatus.ACTIVE) return false
        if (multisig.isTransactionStale(proposal.transactionIndex)) return false
        if (multisig.timeLockSeconds != 0L) return false
        val perms = multisig.memberPermissionsOf(memberWallet)
        if (!perms.canVote || !perms.canExecute) return false
        if (proposal.hasVoted(memberWallet)) return false
        if (proposal.approved.size + 1 < multisig.threshold) return false
        if (estimatedCombinedTxBytes != null && estimatedCombinedTxBytes > SquadsConstants.MAX_SOLANA_TX_SIZE_BYTES) {
            return false
        }
        return true
    }
}
