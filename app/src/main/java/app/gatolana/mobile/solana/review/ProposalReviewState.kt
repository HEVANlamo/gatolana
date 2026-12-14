package app.gatolana.mobile.solana.review

import app.gatolana.mobile.data.NormalizedReviewModel
import app.gatolana.mobile.data.SolanaCluster

/**
 * Presentation / ViewModel contract for an independently reconstructed Squads v4 proposal review.
 */
sealed class ProposalReviewState {
    data object Idle : ProposalReviewState()

    data class Loading(
        val multisigPda: String,
        val transactionIndex: String,
        val cluster: SolanaCluster,
    ) : ProposalReviewState()

    data class Ready(
        val review: NormalizedReviewModel,
        val resolvedInstructions: List<ResolvedInstruction>,
        val canApprove: Boolean,
        val canReject: Boolean,
        val canExecute: Boolean,
        val canCombineApproveAndExecute: Boolean,
        val swapValueDeltaPct: Double?,
        val serverCrossCheckMismatches: List<String> = emptyList(),
    ) : ProposalReviewState() {
        val hasServerMismatch: Boolean
            get() = serverCrossCheckMismatches.isNotEmpty()
    }

    data class Error(
        val message: String,
        val retryable: Boolean = true,
    ) : ProposalReviewState()

    companion object {
        fun fromBuiltReview(
            built: BuiltTransactionReview,
            serverReview: NormalizedReviewModel? = null,
        ): Ready {
            val mismatches = if (serverReview != null) {
                crossCheckAgainstServerReview(built.review, serverReview)
            } else {
                emptyList()
            }
            return Ready(
                review = built.review,
                resolvedInstructions = built.resolvedInstructions,
                canApprove = built.canApprove,
                canReject = built.canReject,
                canExecute = built.canExecute,
                canCombineApproveAndExecute = built.canCombineApproveAndExecute,
                swapValueDeltaPct = built.swapValueDeltaPct,
                serverCrossCheckMismatches = mismatches,
            )
        }

        /**
         * Cross-checks the locally verified on-chain review against an optional Worker-provided
         * review response (Amendment v1.1 Section 1). Flags any discrepancy in identity, category,
         * asset transfer amounts/recipients, or proposal permission changes.
         */
        fun crossCheckAgainstServerReview(
            localReview: NormalizedReviewModel,
            serverReview: NormalizedReviewModel,
        ): List<String> {
            val mismatches = mutableListOf<String>()

            if (localReview.multisigPda != serverReview.multisigPda) {
                mismatches.add("Multisig PDA mismatch between on-chain decode and server response.")
            }
            if (localReview.vaultPda != serverReview.vaultPda) {
                mismatches.add("Vault PDA mismatch between on-chain decode and server response.")
            }
            if (localReview.proposalPda != serverReview.proposalPda) {
                mismatches.add("Proposal PDA mismatch between on-chain decode and server response.")
            }
            if (localReview.transactionIndex != serverReview.transactionIndex) {
                mismatches.add("Transaction index mismatch between on-chain decode and server response.")
            }
            if (localReview.category != serverReview.category) {
                mismatches.add(
                    "Category mismatch: device decoded ${localReview.category}, server reported ${serverReview.category}."
                )
            }
            if (localReview.assetChanges.size != serverReview.assetChanges.size) {
                mismatches.add(
                    "Asset change count mismatch: device decoded ${localReview.assetChanges.size}, server reported ${serverReview.assetChanges.size}."
                )
            } else {
                for (i in localReview.assetChanges.indices) {
                    val localAsset = localReview.assetChanges[i]
                    val serverAsset = serverReview.assetChanges[i]
                    if (localAsset.mint != serverAsset.mint ||
                        localAsset.requestedAmountUi != serverAsset.requestedAmountUi ||
                        localAsset.destinationAccount != serverAsset.destinationAccount ||
                        localAsset.direction != serverAsset.direction
                    ) {
                        mismatches.add(
                            "Asset change #$i diverges between on-chain decode and server summary."
                        )
                    }
                }
            }
            if (localReview.proposalPermissionChanges.size != serverReview.proposalPermissionChanges.size) {
                mismatches.add(
                    "Proposal permission change count mismatch: device decoded ${localReview.proposalPermissionChanges.size}, server reported ${serverReview.proposalPermissionChanges.size}."
                )
            }

            return mismatches
        }
    }
}
