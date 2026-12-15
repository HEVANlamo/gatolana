package app.gatolana.mobile.wallet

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
import app.gatolana.mobile.security.ExposureKind
import app.gatolana.mobile.security.WalletExposureItem
import java.util.Base64
import java.util.Locale

data class BuiltSplRevokeTransaction(
    val instruction: LocalSolanaPrimitives.InstructionSpec,
    val unsignedTransactionBytes: ByteArray,
    val unsignedTransactionBase64: String,
    val reviewModel: NormalizedReviewModel,
    val tokenAccount: String,
    val owner: String,
    val tokenProgramId: String,
    val cluster: SolanaCluster,
    val recentBlockhash: String,
    val mint: String? = null,
    val revokedDelegate: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BuiltSplRevokeTransaction) return false
        return instruction.programId == other.instruction.programId &&
            instruction.accounts == other.instruction.accounts &&
            instruction.data.contentEquals(other.instruction.data) &&
            unsignedTransactionBytes.contentEquals(other.unsignedTransactionBytes) &&
            unsignedTransactionBase64 == other.unsignedTransactionBase64 &&
            reviewModel == other.reviewModel &&
            tokenAccount == other.tokenAccount &&
            owner == other.owner &&
            tokenProgramId == other.tokenProgramId &&
            cluster == other.cluster &&
            recentBlockhash == other.recentBlockhash &&
            mint == other.mint &&
            revokedDelegate == other.revokedDelegate
    }

    override fun hashCode(): Int {
        var result = instruction.programId.hashCode()
        result = 31 * result + instruction.accounts.hashCode()
        result = 31 * result + instruction.data.contentHashCode()
        result = 31 * result + unsignedTransactionBytes.contentHashCode()
        result = 31 * result + unsignedTransactionBase64.hashCode()
        result = 31 * result + reviewModel.hashCode()
        result = 31 * result + tokenAccount.hashCode()
        result = 31 * result + owner.hashCode()
        result = 31 * result + tokenProgramId.hashCode()
        result = 31 * result + cluster.hashCode()
        result = 31 * result + recentBlockhash.hashCode()
        result = 31 * result + (mint?.hashCode() ?: 0)
        result = 31 * result + (revokedDelegate?.hashCode() ?: 0)
        return result
    }
}

/**
 * Builds clean SPL Token and Token-2022 `Revoke` instructions (opcode `5`,
 * accounts `[tokenAccount writable, owner signer]`), compiles unsigned legacy Solana
 * transactions, and produces locally verified [NormalizedReviewModel] payloads ready for
 * review and MWA 2.0 signing via [SeekerWalletManager.signReviewedRawTransaction].
 */
object SplRevokeInstructionBuilder {

    /** `spl_token::instruction::TokenInstruction::Revoke` / `spl_token_2022` opcode `5`. */
    const val SPL_REVOKE_OPCODE: Byte = 5

    val SUPPORTED_TOKEN_PROGRAMS: Set<String> = setOf(
        LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
        LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID,
    )

    /**
     * Builds a single SPL Token or Token-2022 `Revoke` instruction:
     * - Opcode: `5` (1 byte)
     * - Account 0: `tokenAccount` (writable, non-signer)
     * - Account 1: `owner` (signer, readonly unless also fee payer)
     */
    fun buildRevokeInstruction(
        tokenAccount: String,
        owner: String,
        tokenProgramId: String = LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
    ): LocalSolanaPrimitives.InstructionSpec {
        val cleanProgram = tokenProgramId.trim()
        require(cleanProgram in SUPPORTED_TOKEN_PROGRAMS) {
            "Unsupported token program for SPL Revoke: $tokenProgramId"
        }
        val cleanTokenAccount = tokenAccount.trim()
        val cleanOwner = owner.trim()
        LocalSolanaPrimitives.decodePubkey32(cleanTokenAccount)
        LocalSolanaPrimitives.decodePubkey32(cleanOwner)

        return LocalSolanaPrimitives.InstructionSpec(
            programId = cleanProgram,
            accounts = listOf(
                LocalSolanaPrimitives.AccountMeta(
                    pubkey = cleanTokenAccount,
                    isSigner = false,
                    isWritable = true,
                ),
                LocalSolanaPrimitives.AccountMeta(
                    pubkey = cleanOwner,
                    isSigner = true,
                    isWritable = false,
                ),
            ),
            data = byteArrayOf(SPL_REVOKE_OPCODE),
        )
    }

    /**
     * Compiles a clean unsigned legacy Solana transaction containing only the SPL Token /
     * Token-2022 `Revoke` instruction.
     */
    fun buildUnsignedRevokeTransaction(
        tokenAccount: String,
        owner: String,
        recentBlockhash: String,
        tokenProgramId: String = LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
        feePayer: String = owner,
    ): ByteArray {
        val cleanFeePayer = feePayer.trim()
        val cleanBlockhash = recentBlockhash.trim()
        LocalSolanaPrimitives.decodePubkey32(cleanFeePayer)
        LocalSolanaPrimitives.decodePubkey32(cleanBlockhash)

        val ix = buildRevokeInstruction(
            tokenAccount = tokenAccount,
            owner = owner,
            tokenProgramId = tokenProgramId,
        )
        val txBytes = LocalSolanaPrimitives.compileUnsignedLegacyTransaction(
            feePayer = cleanFeePayer,
            recentBlockhash = cleanBlockhash,
            instructions = listOf(ix),
        )
        require(txBytes.size <= LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES) {
            "Revoke transaction exceeds Solana 1,232-byte packet limit (${txBytes.size} bytes)."
        }
        return txBytes
    }

    /**
     * Builds a locally verified [NormalizedReviewModel] describing the `Revoke` transaction for
     * `TransactionReviewScreen` and [IndependentVerificationGate.verifyRawTransactionBeforeSigning].
     *
     * Note: `assetChanges` is intentionally empty because SPL `Revoke` moves zero tokens and only
     * clears the account delegate permission.
     */
    fun buildRevokeReviewModel(
        cluster: SolanaCluster,
        tokenAccount: String,
        owner: String,
        tokenProgramId: String = LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
        mint: String? = null,
        tokenSymbol: String? = null,
        revokedDelegate: String? = null,
        exposedAmountUi: String? = null,
        balanceExposedUsd: Double? = null,
        marketQuality: MarketQualityInfo? = null,
        existingMintPermissions: List<PermissionItem> = emptyList(),
        attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    ): NormalizedReviewModel {
        val cleanProgram = tokenProgramId.trim()
        require(cleanProgram in SUPPORTED_TOKEN_PROGRAMS) {
            "Unsupported token program for SPL Revoke review: $tokenProgramId"
        }
        val cleanTokenAccount = tokenAccount.trim()
        val cleanOwner = owner.trim()
        val cleanSymbol = tokenSymbol?.trim()?.takeIf { it.isNotEmpty() }
        val programLabel = if (cleanProgram == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID) {
            "Token-2022"
        } else {
            "SPL Token"
        }

        val headline = if (cleanSymbol != null) {
            "Revoke $cleanSymbol delegate"
        } else {
            "Revoke token delegate"
        }

        val delegateFragment = revokedDelegate?.takeIf { it.isNotBlank() }?.let {
            " for delegate ${abbreviateAddress(it)}"
        }.orEmpty()

        val exposureFragment = when {
            balanceExposedUsd != null && balanceExposedUsd.isFinite() && balanceExposedUsd > 0.0 ->
                " (removes ${formatUsd(balanceExposedUsd)} balance exposure)"
            !exposedAmountUi.isNullOrBlank() && exposedAmountUi != "0" ->
                " (removes delegation over $exposedAmountUi ${cleanSymbol ?: "tokens"})"
            else -> ""
        }

        val detail = "Removes the active spending delegate$delegateFragment on $programLabel account " +
            "${abbreviateAddress(cleanTokenAccount)}$exposureFragment. No tokens are transferred."

        val summary = "Revokes spending permission on $programLabel account ${abbreviateAddress(cleanTokenAccount)}" +
            "$delegateFragment$exposureFragment."

        val permissionChange = PermissionItem(
            scope = PermissionScope.PROPOSAL_CHANGE,
            kind = "DELEGATE_REVOKE",
            severity = RiskSeverity.INFO,
            title = "Revoke token delegate",
            detail = detail,
            mint = mint,
            authorityAddress = revokedDelegate,
        )

        val warnings = buildList {
            if (existingMintPermissions.any { it.kind == "PERMANENT_DELEGATE" }) {
                add(
                    "Revoking an account delegate does not remove a mint-level Token-2022 permanent delegate.",
                )
            }
        }

        val sanitizedAttribution = CoinGeckoAttribution(
            text = attribution.text.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_TEXT },
            url = attribution.url.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_URL },
        )

        return NormalizedReviewModel(
            cluster = cluster,
            multisigPda = cleanOwner,
            vaultPda = cleanOwner,
            proposalPda = cleanOwner,
            transactionIndex = "0",
            category = TransactionCategory.PERMISSION_CHANGE,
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
            assetChanges = emptyList(),
            marketQuality = marketQuality?.let(::listOf) ?: emptyList(),
            existingTokenPermissions = existingMintPermissions,
            proposalPermissionChanges = listOf(permissionChange),
            programIds = listOf(cleanProgram),
            warnings = warnings,
            isDevnetDemo = false,
            attribution = sanitizedAttribution,
        )
    }

    /**
     * Builds both the unsigned legacy wire transaction and its matching [NormalizedReviewModel]
     * for review and MWA signing.
     */
    fun build(
        cluster: SolanaCluster,
        tokenAccount: String,
        owner: String,
        recentBlockhash: String,
        tokenProgramId: String = LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
        mint: String? = null,
        tokenSymbol: String? = null,
        revokedDelegate: String? = null,
        exposedAmountUi: String? = null,
        balanceExposedUsd: Double? = null,
        marketQuality: MarketQualityInfo? = null,
        existingMintPermissions: List<PermissionItem> = emptyList(),
        feePayer: String = owner,
        attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    ): BuiltSplRevokeTransaction {
        val cleanTokenAccount = tokenAccount.trim()
        val cleanOwner = owner.trim()
        val cleanProgram = tokenProgramId.trim()
        val cleanBlockhash = recentBlockhash.trim()

        val instruction = buildRevokeInstruction(
            tokenAccount = cleanTokenAccount,
            owner = cleanOwner,
            tokenProgramId = cleanProgram,
        )
        val unsignedBytes = buildUnsignedRevokeTransaction(
            tokenAccount = cleanTokenAccount,
            owner = cleanOwner,
            recentBlockhash = cleanBlockhash,
            tokenProgramId = cleanProgram,
            feePayer = feePayer,
        )
        val reviewModel = buildRevokeReviewModel(
            cluster = cluster,
            tokenAccount = cleanTokenAccount,
            owner = cleanOwner,
            tokenProgramId = cleanProgram,
            mint = mint,
            tokenSymbol = tokenSymbol,
            revokedDelegate = revokedDelegate,
            exposedAmountUi = exposedAmountUi,
            balanceExposedUsd = balanceExposedUsd,
            marketQuality = marketQuality,
            existingMintPermissions = existingMintPermissions,
            attribution = attribution,
        )

        return BuiltSplRevokeTransaction(
            instruction = instruction,
            unsignedTransactionBytes = unsignedBytes,
            unsignedTransactionBase64 = Base64.getEncoder().encodeToString(unsignedBytes),
            reviewModel = reviewModel,
            tokenAccount = cleanTokenAccount,
            owner = cleanOwner,
            tokenProgramId = cleanProgram,
            cluster = cluster,
            recentBlockhash = cleanBlockhash,
            mint = mint,
            revokedDelegate = revokedDelegate,
        )
    }

    /**
     * Builds a `Revoke` transaction directly from a revocable [WalletExposureItem].
     * Refuses mint-level Token-2022 `Permanent Delegate` entries because holders cannot revoke them.
     */
    fun buildFromExposureItem(
        item: WalletExposureItem,
        cluster: SolanaCluster,
        recentBlockhash: String,
        marketQuality: MarketQualityInfo? = null,
        feePayer: String = item.owner,
        attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    ): BuiltSplRevokeTransaction {
        require(item.canRevoke && item.kind == ExposureKind.SPL_DELEGATE) {
            "Mint-level Token-2022 permanent delegates cannot be revoked using SPL Token Revoke."
        }
        return build(
            cluster = cluster,
            tokenAccount = item.tokenAccountAddress,
            owner = item.owner,
            recentBlockhash = recentBlockhash,
            tokenProgramId = item.tokenProgramId,
            mint = item.mint,
            tokenSymbol = item.symbol,
            revokedDelegate = item.delegateAddress,
            exposedAmountUi = item.exposedAmountUi,
            balanceExposedUsd = item.balanceExposedUsd,
            marketQuality = marketQuality,
            existingMintPermissions = item.existingMintPermissions,
            feePayer = feePayer,
            attribution = attribution,
        )
    }

    /**
     * Fetches a fresh blockhash from [rpcClient] and builds the unsigned `Revoke` transaction + review.
     */
    suspend fun prepareWithLatestBlockhash(
        rpcClient: SolanaRpcClient,
        item: WalletExposureItem,
        cluster: SolanaCluster,
        marketQuality: MarketQualityInfo? = null,
        feePayer: String = item.owner,
        attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    ): BuiltSplRevokeTransaction {
        val blockhash = rpcClient.getLatestBlockhash(cluster).blockhash
        return buildFromExposureItem(
            item = item,
            cluster = cluster,
            recentBlockhash = blockhash,
            marketQuality = marketQuality,
            feePayer = feePayer,
            attribution = attribution,
        )
    }

    private fun abbreviateAddress(address: String): String =
        if (address.length > 12) "${address.take(4)}...${address.takeLast(4)}" else address

    private fun formatUsd(amountUsd: Double): String =
        String.format(Locale.US, "\$%,.2f", amountUsd)
}
