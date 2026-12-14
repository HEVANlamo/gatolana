package app.gatolana.mobile.solana.review

import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.NormalizedReviewModel
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.TransactionCategory
import app.gatolana.mobile.solana.squads.DecodedMultisigAccount
import app.gatolana.mobile.solana.squads.DecodedProposalAccount
import app.gatolana.mobile.solana.squads.DecodedVaultTransaction
import app.gatolana.mobile.solana.squads.ProposalLifecycleEvaluator
import app.gatolana.mobile.solana.squads.SquadsConstants

/**
 * Aggregated inputs for locally reconstructing an independent Squads v4 proposal review
 * directly from on-chain account data + optional CoinGecko market quality context.
 */
data class ProposalReviewInput(
    val cluster: SolanaCluster,
    val multisigPda: String,
    val multisig: DecodedMultisigAccount,
    val proposal: DecodedProposalAccount,
    val vaultTransaction: DecodedVaultTransaction,
    val memberWallet: String? = null,
    val nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    val submissionState: SubmissionState = SubmissionState.IDLE,
    val lookupTablesByKey: Map<String, List<String>> = emptyMap(),
    val tokenAccountsByAddress: Map<String, TokenAccountContext> = emptyMap(),
    val mintSnapshots: List<MintPermissionSnapshot> = emptyList(),
    val mintSymbolsByMint: Map<String, String> = emptyMap(),
    val marketQualityByMint: Map<String, MarketQualityInfo> = emptyMap(),
    val devnetDemoMints: Set<String> = emptySet(),
    val swapExpectationsByMint: Map<String, SwapExpectation> = emptyMap(),
    val verifiedSimulationDeltasByMint: Map<String, VerifiedSimulationDelta> = emptyMap(),
    val confirmedDeltasByMint: Map<String, ConfirmedExecutionDelta> = emptyMap(),
    val isDevnetDemo: Boolean = false,
    val programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
)

/**
 * Full build output containing the frozen contract [NormalizedReviewModel], resolved instructions
 * for the Technical Details screen, and action eligibility booleans.
 */
data class BuiltTransactionReview(
    val review: NormalizedReviewModel,
    val resolvedAccounts: ResolvedMessageAccounts,
    val resolvedInstructions: List<ResolvedInstruction>,
    val canApprove: Boolean,
    val canReject: Boolean,
    val canExecute: Boolean,
    val canCombineApproveAndExecute: Boolean,
    val swapValueDeltaPct: Double?,
)

/**
 * Merges Squads account decoders, ALT resolution, asset change analysis, permission separation,
 * and market quality enrichment into a locally verified [NormalizedReviewModel].
 */
object TransactionReviewBuilder {

    fun build(input: ProposalReviewInput): BuiltTransactionReview {
        val vaultPda = input.vaultTransaction.derivedVaultPda(input.programId).address
        val proposalPda = input.proposal.derivedProposalPda(input.programId).address

        // 1. Resolve static + ALT account keys into full instructions
        val (resolvedAccounts, resolvedInstructions) = InstructionResolver.resolveVaultMessage(
            message = input.vaultTransaction.message,
            lookupTablesByKey = input.lookupTablesByKey,
        )

        // 2. Build mint decimals map from snapshots + token account contexts
        val mintDecimals = buildMap<String, Int> {
            for (snapshot in input.mintSnapshots) {
                put(snapshot.mintAddress, snapshot.decimals)
            }
            for (ctx in input.tokenAccountsByAddress.values) {
                putIfAbsent(ctx.mint, ctx.decimals)
            }
        }

        // 3. Analyze asset changes (5 measurements kept strictly separate)
        val assetAnalysis = AssetChangeAnalyzer.analyze(
            instructions = resolvedInstructions,
            vaultPda = vaultPda,
            cluster = input.cluster,
            tokenAccountsByAddress = input.tokenAccountsByAddress,
            mintDecimalsByMint = mintDecimals,
            mintSymbolsByMint = input.mintSymbolsByMint,
            marketQualityByMint = input.marketQualityByMint,
            devnetDemoMints = input.devnetDemoMints,
            swapExpectationsByMint = input.swapExpectationsByMint,
            verifiedSimulationDeltasByMint = input.verifiedSimulationDeltasByMint,
            confirmedDeltasByMint = input.confirmedDeltasByMint,
        )

        // 4. Merge explicit token account contexts with any source->mint mappings observed in
        //    TransferChecked/BurnChecked instructions so Approve/SetAuthority can resolve mint & decimals.
        val enrichedTokenAccounts = buildMap<String, TokenAccountContext> {
            putAll(input.tokenAccountsByAddress)
            for (change in assetAnalysis.assetChanges) {
                val src = change.sourceAccount ?: continue
                if (!containsKey(src) && change.mint != SquadsConstants.NATIVE_SOL_MINT && change.mint != "unknown") {
                    put(
                        src,
                        TokenAccountContext(
                            accountAddress = src,
                            mint = change.mint,
                            owner = vaultPda,
                            decimals = change.decimals,
                            symbol = change.symbol,
                        )
                    )
                }
            }
        }

        // 5. Analyze permissions (strictly separated Existing vs Proposal Changes)
        val permissionAnalysis = PermissionAnalyzer.analyze(
            instructions = resolvedInstructions,
            mintSnapshots = input.mintSnapshots,
            tokenAccountsByAddress = enrichedTokenAccounts,
            mintDecimalsByMint = mintDecimals,
        )

        // 6. Classify transaction category (Amendment v1.1 Section 4)
        val recognizedIndices = assetAnalysis.recognizedInstructionIndices +
            permissionAnalysis.recognizedInstructionIndices
        val category = classifyCategory(
            instructions = resolvedInstructions,
            assetAnalysis = assetAnalysis,
            permissionAnalysis = permissionAnalysis,
            recognizedInstructionIndices = recognizedIndices,
        )

        // 7. Compute swap value delta ONLY for genuine swaps with complete reference prices
        // (NEVER -100% for ordinary outgoing transfers!)
        val swapValueDeltaPct = AssetChangeAnalyzer.computeSwapValueDeltaPct(
            category = category,
            assetChanges = assetAnalysis.assetChanges,
        )

        // 8. Evaluate independent Squads v4 lifecycle dimensions
        val lifecycle = ProposalLifecycleEvaluator.evaluate(
            multisig = input.multisig,
            proposal = input.proposal,
            memberWallet = input.memberWallet,
            nowEpochSec = input.nowEpochSec,
            submissionState = input.submissionState,
        )

        // 9. Collect ordered MarketQuality entries for referenced mints (honest missing price rule)
        val allReferencedMints = buildSet {
            addAll(assetAnalysis.referencedMints)
            permissionAnalysis.proposalPermissionChanges.mapNotNullTo(this) { it.mint }
            input.mintSnapshots.mapTo(this) { it.mintAddress }
        }
        val marketQualityList = buildMarketQualityList(
            referencedMints = allReferencedMints,
            marketQualityByMint = input.marketQualityByMint,
        )

        // 9. Collect factual warnings
        val warnings = buildWarnings(
            input = input,
            resolvedAccounts = resolvedAccounts,
            resolvedInstructions = resolvedInstructions,
            recognizedIndices = recognizedIndices,
            assetAnalysis = assetAnalysis,
            permissionAnalysis = permissionAnalysis,
            lifecycle = lifecycle,
        )

        val programIds = resolvedInstructions
            .map { it.programId }
            .filter { !InstructionResolver.isUnresolvedPlaceholder(it) }
            .distinct()

        val headline = buildHeadline(
            category = category,
            assetChanges = assetAnalysis.assetChanges,
            proposalPermissionChanges = permissionAnalysis.proposalPermissionChanges,
        )
        val summary = buildSummary(
            category = category,
            assetChanges = assetAnalysis.assetChanges,
            proposalPermissionChanges = permissionAnalysis.proposalPermissionChanges,
            existingTokenPermissions = permissionAnalysis.existingTokenPermissions,
            programIds = programIds,
        )

        val isDevnetDemo = input.isDevnetDemo ||
            (input.cluster == SolanaCluster.DEVNET && assetAnalysis.assetChanges.any { it.isDevnetDemoAsset })

        val review = NormalizedReviewModel(
            cluster = input.cluster,
            multisigPda = input.multisigPda,
            vaultPda = vaultPda,
            proposalPda = proposalPda,
            transactionIndex = input.proposal.transactionIndex.toString(),
            category = category,
            headline = headline,
            summary = summary,
            verifiedLocallyOnDevice = true,
            lifecycle = lifecycle,
            assetChanges = assetAnalysis.assetChanges,
            marketQuality = marketQualityList,
            existingTokenPermissions = permissionAnalysis.existingTokenPermissions,
            proposalPermissionChanges = permissionAnalysis.proposalPermissionChanges,
            programIds = programIds,
            warnings = warnings,
            isDevnetDemo = isDevnetDemo,
            attribution = CoinGeckoAttribution(),
        )

        return BuiltTransactionReview(
            review = review,
            resolvedAccounts = resolvedAccounts,
            resolvedInstructions = resolvedInstructions,
            canApprove = ProposalLifecycleEvaluator.canMemberApprove(lifecycle),
            canReject = ProposalLifecycleEvaluator.canMemberReject(lifecycle),
            canExecute = ProposalLifecycleEvaluator.canMemberExecute(lifecycle),
            canCombineApproveAndExecute = ProposalLifecycleEvaluator.canCombineApproveAndExecute(
                multisig = input.multisig,
                proposal = input.proposal,
                memberWallet = input.memberWallet,
            ),
            swapValueDeltaPct = swapValueDeltaPct,
        )
    }

    /**
     * Classifies [TransactionCategory] cleanly per Amendment v1.1:
     * - Ignores non-economic boilerplate instructions (`ComputeBudget`, `SPL Memo`, ATA creation)
     *   when paired with concrete economic actions.
     * - Existing token permissions do NOT alter category; only proposal instruction changes do.
     */
    fun classifyCategory(
        instructions: List<ResolvedInstruction>,
        assetAnalysis: AssetAnalysisResult,
        permissionAnalysis: PermissionAnalysisResult,
        recognizedInstructionIndices: Set<Int>,
    ): TransactionCategory {
        val assetChanges = assetAnalysis.assetChanges
        val permissionChanges = permissionAnalysis.proposalPermissionChanges

        val hasOutgoing = assetChanges.any { it.direction == AssetChangeDirection.OUTGOING }
        val hasIncoming = assetChanges.any { it.direction == AssetChangeDirection.INCOMING }
        val distinctOutgoingMints = assetChanges
            .filter { it.direction == AssetChangeDirection.OUTGOING }
            .map { it.mint }
            .toSet()
        val distinctIncomingMints = assetChanges
            .filter { it.direction == AssetChangeDirection.INCOMING }
            .map { it.mint }
            .toSet()

        val hasDualLegSwap = hasOutgoing && hasIncoming && (distinctOutgoingMints != distinctIncomingMints)
        val hasSwap = assetAnalysis.detectedSwapInstruction || hasDualLegSwap
        val hasAssetAction = assetChanges.isNotEmpty()
        val hasPermissionChange = permissionChanges.isNotEmpty()

        val hasUnknownNonBoilerplate = instructions.any { ix ->
            ix.index !in recognizedInstructionIndices && !isBoilerplateInstruction(ix)
        }

        return when {
            hasSwap && hasPermissionChange -> TransactionCategory.MULTI_ACTION
            hasSwap && hasUnknownNonBoilerplate -> TransactionCategory.MULTI_ACTION
            hasSwap -> TransactionCategory.SWAP
            hasAssetAction && hasPermissionChange -> TransactionCategory.MULTI_ACTION
            hasPermissionChange && hasUnknownNonBoilerplate -> TransactionCategory.MULTI_ACTION
            hasPermissionChange -> TransactionCategory.PERMISSION_CHANGE
            hasAssetAction && hasUnknownNonBoilerplate -> TransactionCategory.MULTI_ACTION
            hasAssetAction -> {
                val distinctDirections = assetChanges.map { it.direction }.toSet()
                if (assetChanges.size > 1 && (distinctDirections.size > 1 || assetChanges.map { it.destinationAccount }.toSet().size > 1)) {
                    TransactionCategory.MULTI_ACTION
                } else {
                    TransactionCategory.TRANSFER
                }
            }
            else -> TransactionCategory.UNKNOWN
        }
    }

    private fun isBoilerplateInstruction(ix: ResolvedInstruction): Boolean = when (ix.programId) {
        SquadsConstants.COMPUTE_BUDGET_PROGRAM_ID,
        SquadsConstants.MEMO_PROGRAM_ID,
        SquadsConstants.MEMO_V1_PROGRAM_ID,
        SquadsConstants.ASSOCIATED_TOKEN_PROGRAM_ID -> true
        else -> false
    }

    private fun buildMarketQualityList(
        referencedMints: Set<String>,
        marketQualityByMint: Map<String, MarketQualityInfo>,
    ): List<MarketQualityInfo> {
        val result = mutableListOf<MarketQualityInfo>()
        for (mint in referencedMints) {
            val info = marketQualityByMint[mint] ?: continue
            // Enforce Missing Price Honesty Rule even if upstream omitted message
            val normalized = if (info.referencePriceUsd == null) {
                info.copy(priceStatusMessage = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE)
            } else {
                info
            }
            result.add(normalized)
        }
        return result
    }

    private fun buildWarnings(
        input: ProposalReviewInput,
        resolvedAccounts: ResolvedMessageAccounts,
        resolvedInstructions: List<ResolvedInstruction>,
        recognizedIndices: Set<Int>,
        assetAnalysis: AssetAnalysisResult,
        permissionAnalysis: PermissionAnalysisResult,
        lifecycle: app.gatolana.mobile.data.ProposalLifecycleModel,
    ): List<String> {
        val warnings = mutableListOf<String>()

        // Integrity cross-check between Proposal and VaultTransaction accounts
        if (input.proposal.multisig != input.multisigPda) {
            warnings.add("Proposal account multisig field does not match requested multisig PDA.")
        }
        if (input.vaultTransaction.multisig != input.multisigPda) {
            warnings.add("VaultTransaction multisig field does not match requested multisig PDA.")
        }
        if (input.vaultTransaction.index != input.proposal.transactionIndex) {
            warnings.add("VaultTransaction index does not match Proposal transaction index.")
        }

        warnings.addAll(resolvedAccounts.warnings)
        warnings.addAll(assetAnalysis.warnings)
        warnings.addAll(permissionAnalysis.warnings)

        val unknownPrograms = resolvedInstructions
            .filter { it.index !in recognizedIndices && !isBoilerplateInstruction(it) }
            .map { it.programId }
            .distinct()
        if (unknownPrograms.isNotEmpty()) {
            warnings.add(
                "Contains ${unknownPrograms.size} unrecognized program instruction(s); inspect Technical Details before signing."
            )
        }

        if (lifecycle.isStale) {
            if (lifecycle.proposalStatus == ProposalStatus.APPROVED &&
                lifecycle.executionState != ExecutionState.UNAVAILABLE
            ) {
                warnings.add("Proposal is stale, but was approved before staleness and remains executable per Squads v4 rules.")
            } else if (lifecycle.proposalStatus == ProposalStatus.ACTIVE ||
                lifecycle.proposalStatus == ProposalStatus.DRAFT
            ) {
                warnings.add("Proposal is stale (transactionIndex <= staleTransactionIndex) and can no longer receive votes.")
            }
        }

        if (lifecycle.executionState == ExecutionState.TIMELOCK_PENDING && lifecycle.unlockTimestampSec != null) {
            warnings.add("Time lock active (${lifecycle.timeLockSeconds}s); execution unlocks at epoch ${lifecycle.unlockTimestampSec}.")
        }

        if (input.memberWallet != null &&
            lifecycle.memberPermissions.canVote &&
            !lifecycle.memberPermissions.canExecute
        ) {
            warnings.add("Connected wallet has Vote-only permission and cannot execute this proposal.")
        }

        if (input.cluster == SolanaCluster.DEVNET && assetAnalysis.assetChanges.any { it.isDevnetDemoAsset }) {
            warnings.add("Devnet demo asset — token balances are on Solana Devnet and do not represent Mainnet value.")
        }

        return warnings.distinct()
    }

    private fun buildHeadline(
        category: TransactionCategory,
        assetChanges: List<AssetChangeItem>,
        proposalPermissionChanges: List<PermissionItem>,
    ): String {
        val primaryAsset = assetChanges.firstOrNull()
        val assetLabel = primaryAsset?.let { item ->
            val sym = item.symbol ?: InstructionResolver.abbreviateAddress(item.mint)
            "${item.requestedAmountUi} $sym"
        }

        return when (category) {
            TransactionCategory.TRANSFER -> {
                when (primaryAsset?.direction) {
                    AssetChangeDirection.OUTGOING -> "Send $assetLabel"
                    AssetChangeDirection.INCOMING -> "Receive $assetLabel"
                    AssetChangeDirection.BURN -> "Burn $assetLabel"
                    AssetChangeDirection.CLOSE_ACCOUNT -> "Close token account"
                    else -> "Asset transfer"
                }
            }
            TransactionCategory.SWAP -> {
                val outItem = assetChanges.firstOrNull { it.direction == AssetChangeDirection.OUTGOING }
                val inItem = assetChanges.firstOrNull { it.direction == AssetChangeDirection.INCOMING }
                if (outItem != null && inItem != null) {
                    val outSym = outItem.symbol ?: InstructionResolver.abbreviateAddress(outItem.mint)
                    val inSym = inItem.symbol ?: InstructionResolver.abbreviateAddress(inItem.mint)
                    "Swap ${outItem.requestedAmountUi} $outSym for $inSym"
                } else {
                    "Token swap"
                }
            }
            TransactionCategory.PERMISSION_CHANGE -> {
                proposalPermissionChanges.firstOrNull()?.title ?: "Permission change"
            }
            TransactionCategory.MULTI_ACTION -> {
                if (primaryAsset != null && proposalPermissionChanges.isNotEmpty()) {
                    "Transfer & ${proposalPermissionChanges.first().title}"
                } else {
                    "Multi-action transaction (${assetChanges.size + proposalPermissionChanges.size} actions)"
                }
            }
            TransactionCategory.UNKNOWN -> "Unrecognized program transaction"
        }
    }

    private fun buildSummary(
        category: TransactionCategory,
        assetChanges: List<AssetChangeItem>,
        proposalPermissionChanges: List<PermissionItem>,
        existingTokenPermissions: List<PermissionItem>,
        programIds: List<String>,
    ): String {
        val parts = mutableListOf<String>()
        if (assetChanges.isNotEmpty()) {
            val outgoingCount = assetChanges.count { it.direction == AssetChangeDirection.OUTGOING }
            val incomingCount = assetChanges.count { it.direction == AssetChangeDirection.INCOMING }
            val burnCount = assetChanges.count { it.direction == AssetChangeDirection.BURN }
            val closeCount = assetChanges.count { it.direction == AssetChangeDirection.CLOSE_ACCOUNT }
            val desc = buildList {
                if (outgoingCount > 0) add("$outgoingCount outgoing")
                if (incomingCount > 0) add("$incomingCount incoming")
                if (burnCount > 0) add("$burnCount burn")
                if (closeCount > 0) add("$closeCount close")
            }.joinToString(", ")
            parts.add("Asset changes: $desc.")
        }
        if (proposalPermissionChanges.isNotEmpty()) {
            parts.add(
                "Proposal changes ${proposalPermissionChanges.size} permission(s): " +
                    proposalPermissionChanges.joinToString("; ") { it.title } + "."
            )
        }
        if (existingTokenPermissions.isNotEmpty()) {
            parts.add("Referenced mint carries ${existingTokenPermissions.size} existing token permission(s).")
        }
        if (parts.isEmpty()) {
            parts.add(
                "Category $category invoking ${programIds.size} program(s); no decoded SPL or SOL transfers."
            )
        }
        return parts.joinToString(" ")
    }
}
