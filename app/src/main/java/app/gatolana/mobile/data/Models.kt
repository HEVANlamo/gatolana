package app.gatolana.mobile.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Frozen Wave 0 shared API & domain contract for Gatolana Android.
 * Synchronized 1:1 with docs/API_CONTRACT.md and worker/src/types.ts.
 */
object GatolanaContract {
    const val PRICE_UNAVAILABLE_MESSAGE =
        "Reference price unavailable — unable to estimate received value"
    const val COINGECKO_ATTRIBUTION_TEXT = "Data provided by CoinGecko"
    const val COINGECKO_ATTRIBUTION_URL = "https://www.coingecko.com"

    val SUPPORTED_LINK_REVIEW_DOMAINS: List<String> = listOf(
        "pump.fun",
        "dexscreener.com",
        "solscan.io",
        "birdeye.so",
        "jup.ag",
        "geckoterminal.com",
        "gmgn.ai",
        "raydium.io",
        "rugcheck.xyz",
        "explorer.solana.com",
        "axiom.trade",
        "photon-sol.tinyastro.io",
    )
}

@Serializable
enum class SolanaCluster {
    @SerialName("devnet")
    DEVNET,

    @SerialName("mainnet-beta")
    MAINNET_BETA,
}

@Serializable
enum class ProposalStatus {
    DRAFT,
    ACTIVE,
    APPROVED,
    REJECTED,
    EXECUTED,
    CANCELLED,
    UNKNOWN,
}

@Serializable
enum class ExecutionState {
    NOT_APPROVED,
    TIMELOCK_PENDING,
    EXECUTABLE,
    EXECUTED,
    UNAVAILABLE,
}

@Serializable
enum class SubmissionState {
    IDLE,
    AWAITING_WALLET,
    SUBMITTED,
    CONFIRMED,
    USER_CANCELLED,
    FAILED,
    CONFIRMATION_UNKNOWN,
}

@Serializable
data class MemberPermissions(
    val canInitiate: Boolean = false,
    val canVote: Boolean = false,
    val canExecute: Boolean = false,
)

@Serializable
enum class TransactionCategory {
    TRANSFER,
    SWAP,
    PERMISSION_CHANGE,
    MULTI_ACTION,
    UNKNOWN,
}

@Serializable
enum class PermissionScope {
    EXISTING_TOKEN_PERMISSION,
    PROPOSAL_CHANGE,
}

@Serializable
enum class RiskSeverity {
    INFO,
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL,
}

@Serializable
enum class AssetChangeDirection {
    OUTGOING,
    INCOMING,
    BURN,
    CLOSE_ACCOUNT,
    UNKNOWN,
}

@Serializable
data class CoinGeckoAttribution(
    val text: String = GatolanaContract.COINGECKO_ATTRIBUTION_TEXT,
    val url: String = GatolanaContract.COINGECKO_ATTRIBUTION_URL,
)

@Serializable
data class AssetChangeItem(
    val mint: String,
    val symbol: String? = null,
    val decimals: Int,
    val direction: AssetChangeDirection,
    val sourceAccount: String? = null,
    val destinationAccount: String? = null,
    val requestedAmountUi: String,
    val minimumReceivedUi: String? = null,
    val simulatedReceivedUi: String? = null,
    val referenceUsdValue: Double? = null,
    val confirmedReceivedUi: String? = null,
    val isDevnetDemoAsset: Boolean = false,
    val marketReferenceCluster: SolanaCluster? = null,
    val priceUnavailableReason: String? = null,
)

@Serializable
data class PermissionItem(
    val scope: PermissionScope,
    val kind: String,
    val severity: RiskSeverity,
    val title: String,
    val detail: String,
    val mint: String? = null,
    val authorityAddress: String? = null,
    val extensionTag: Int? = null,
    val transferFeeBps: Int? = null,
    val maximumFeeRaw: String? = null,
)

@Serializable
data class MarketQualityInfo(
    val mint: String,
    val symbol: String? = null,
    val name: String? = null,
    val referencePriceUsd: Double? = null,
    val priceStatusMessage: String = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
    val priceChange24hPct: Double? = null,
    val largestPoolLiquidityUsd: Double? = null,
    val poolAgeDays: Double? = null,
    val poolCreatedAtIso: String? = null,
    val volume24hUsd: Double? = null,
    val top10HolderSharePct: Double? = null,
    val recentTradeCount24h: Int? = null,
    val dataTier: String = "keyless",
    val sourceCluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    val fetchedAtIso: String,
    val attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
)

@Serializable
data class ProposalLifecycleModel(
    val proposalStatus: ProposalStatus,
    val executionState: ExecutionState,
    val submissionState: SubmissionState = SubmissionState.IDLE,
    val memberPermissions: MemberPermissions,
    val isStale: Boolean,
    val hasVoted: Boolean,
    val threshold: Int,
    val approvalsCount: Int,
    val rejectionsCount: Int,
    val cancellationsCount: Int,
    val timeLockSeconds: Long = 0L,
    val unlockTimestampSec: Long? = null,
)

@Serializable
data class NormalizedReviewModel(
    val cluster: SolanaCluster,
    val multisigPda: String,
    val vaultPda: String,
    val proposalPda: String,
    val transactionIndex: String,
    val category: TransactionCategory,
    val headline: String,
    val summary: String,
    val verifiedLocallyOnDevice: Boolean,
    val lifecycle: ProposalLifecycleModel,
    val assetChanges: List<AssetChangeItem> = emptyList(),
    val marketQuality: List<MarketQualityInfo> = emptyList(),
    val existingTokenPermissions: List<PermissionItem> = emptyList(),
    val proposalPermissionChanges: List<PermissionItem> = emptyList(),
    val programIds: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val isDevnetDemo: Boolean = false,
    val attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
)

@Serializable
enum class DemoProvisionStage {
    SESSION_CREATED,
    MULTISIG_CREATED,
    VAULT_FUNDED,
    DEMO_ASSETS_READY,
    PROPOSALS_CREATED,
    PROPOSALS_ACTIVATED,
    FIRST_VOTES_CONFIRMED,
    READY_FOR_JUDGE,
    FAILED,
}

@Serializable
enum class DemoRecommendedAction {
    REJECT,
    APPROVE_AND_EXECUTE,
}

@Serializable
data class DemoProposalSummary(
    val label: String,
    val title: String,
    val transactionIndex: String,
    val proposalPda: String,
    val vaultTransactionPda: String,
    val qrUri: String,
    val recommendedAction: DemoRecommendedAction,
)

@Serializable
data class DemoSessionStatus(
    val ok: Boolean = true,
    val sessionId: String,
    val cluster: SolanaCluster,
    val judgeWallet: String,
    val demoProposerWallet: String,
    val multisigPda: String? = null,
    val vaultPda: String? = null,
    val stage: DemoProvisionStage,
    val ready: Boolean,
    val proposals: List<DemoProposalSummary> = emptyList(),
    val fundingSignatures: List<String> = emptyList(),
    val errorMessage: String? = null,
    val createdAtIso: String,
    val updatedAtIso: String,
)

@Serializable
data class HealthResponse(
    val ok: Boolean = true,
    val service: String,
    val version: String,
    val clusterDefault: SolanaCluster,
    val marketDataTier: String,
    val demoProposerConfigured: Boolean,
    val timestampIso: String,
)

@Serializable
data class CreateDemoSessionRequest(
    val judgeWallet: String,
    val cluster: SolanaCluster = SolanaCluster.DEVNET,
    val resumeSessionId: String? = null,
)

@Serializable
data class TokenReviewResponse(
    val ok: Boolean = true,
    val mint: String,
    val cluster: SolanaCluster,
    val decimals: Int? = null,
    val tokenProgram: String,
    val existingTokenPermissions: List<PermissionItem> = emptyList(),
    val marketQuality: MarketQualityInfo,
    val warnings: List<String> = emptyList(),
    val attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
)

@Serializable
data class ProposalReviewRequest(
    val multisigPda: String,
    val transactionIndex: String,
    val cluster: SolanaCluster,
    val memberWallet: String? = null,
)

@Serializable
data class ProposalReviewResponse(
    val ok: Boolean = true,
    val review: NormalizedReviewModel,
)

@Serializable
data class MarketTokensResponse(
    val ok: Boolean = true,
    val tier: String,
    val tokens: Map<String, MarketQualityInfo> = emptyMap(),
    val attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
)

@Serializable
enum class VoteAction {
    APPROVE,
    REJECT,
    CANCEL,
    EXECUTE,
}

@Serializable
data class BuildVoteRequest(
    val multisigPda: String,
    val transactionIndex: String,
    val memberWallet: String,
    val action: VoteAction,
    val includeExecute: Boolean = false,
    val cluster: SolanaCluster,
)

@Serializable
data class BuildVoteResponse(
    val ok: Boolean = true,
    val cluster: SolanaCluster,
    val multisigPda: String,
    val proposalPda: String,
    val transactionIndex: String,
    val action: VoteAction,
    val includesExecute: Boolean,
    val unsignedTransactionBase64: String,
    val serializedByteLength: Int,
    val recentBlockhash: String,
    val lastValidBlockHeight: Long,
)

@Serializable
data class SeekerVerifyResponse(
    val ok: Boolean = true,
    val wallet: String,
    val cluster: SolanaCluster,
    val ownsValidSgt: Boolean,
    val sgtMint: String? = null,
    val sgtGroupAddress: String,
    val skrBalanceUi: String? = null,
    val walletConnectedViaMwa: Boolean,
    val deviceRunningAppLabel: String,
    val signingKeyHardwareOrigin: String,
    val checkedAtIso: String,
)

@Serializable
data class ApiErrorBody(
    val code: String,
    val message: String,
    val retryable: Boolean = false,
    val details: Map<String, String>? = null,
)

@Serializable
data class ApiErrorResponse(
    val ok: Boolean = false,
    val error: ApiErrorBody,
)

// -----------------------------------------------------------------------------
// V2 Models: Universal Wallet Summary, Token Sheet, Direct Transfer & Link Review
// -----------------------------------------------------------------------------

@Serializable
data class WalletCapabilitiesSummary(
    val supportsSignAndSendTransactions: Boolean = true,
    val supportsSignTransactions: Boolean = true,
    val supportsLegacyTransactions: Boolean = true,
    val supportsVersionedV0: Boolean = true,
)

@Serializable
data class InstalledWalletInfo(
    val displayName: String,
    val packageName: String,
    val isPreferred: Boolean = false,
)

@Serializable
data class WalletConnectionSummary(
    val walletName: String? = null,
    val address: String? = null,
    val cluster: SolanaCluster = SolanaCluster.DEVNET,
    val capabilities: WalletCapabilitiesSummary = WalletCapabilitiesSummary(),
    val installedWallets: List<InstalledWalletInfo> = emptyList(),
    val walletUriBase: String? = null,
) {
    val isConnected: Boolean get() = !address.isNullOrBlank()
}

@Serializable
enum class RegularWebsiteBehavior {
    INSIDE_GATOLANA,
}

@Serializable
enum class SgtVerificationStatus {
    VERIFIED,
    NO_SGT_FOUND,
    UNABLE_TO_VERIFY,
    MAINNET_DATA_UNAVAILABLE,
}

data class InstantTokenSheetState(
    val isVisible: Boolean = false,
    val isLoading: Boolean = false,
    val mint: String? = null,
    val originalUrl: String? = null,
    val source: String? = null,
    val tokenReview: TokenReviewResponse? = null,
    val error: String? = null,
    val cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    val isNonMintAccount: Boolean = false,
    val accountOwnerProgram: String? = null,
    val accountKindLabel: String? = null,
    val accountSolBalanceUi: String? = null,
    val accountExecutable: Boolean = false,
    val accountDataLengthBytes: Int? = null,
    val decisionKey: String? = null,
    val triggeredFromBrowserSpa: Boolean = false,
    val verifyAccountType: Boolean = false,
    val poolDex: String? = null,
    val poolAddress: String? = null,
    val sessionId: Long = 0L,
)

@Serializable
data class DirectTransferDraft(
    val toAddress: String = "",
    val mint: String? = null,
    val amount: String = "",
    val cluster: SolanaCluster = SolanaCluster.DEVNET,
    val label: String? = null,
    val memo: String? = null,
) {
    val isNativeSol: Boolean
        get() = mint.isNullOrBlank() || mint == "So11111111111111111111111111111111111111112"
}

@Serializable
data class LinkReviewStatus(
    val verifiedDomains: List<String> = emptyList(),
    val unverifiedDomains: List<String> = GatolanaContract.SUPPORTED_LINK_REVIEW_DOMAINS,
) {
    val isAllVerified: Boolean
        get() = unverifiedDomains.isEmpty() && verifiedDomains.isNotEmpty()
    val verifiedCount: Int get() = verifiedDomains.size
    val totalCount: Int get() = verifiedDomains.size + unverifiedDomains.size
}

@Serializable
data class ResolvePoolResponse(
    val ok: Boolean = true,
    val dex: String? = null,
    val pool: String? = null,
    val poolAddress: String? = null,
    val resolvedBy: String? = null,
    val originalUrl: String? = null,
    val mint: String? = null,
    val baseTokenMint: String? = null,
    val quoteMint: String? = null,
    val quoteTokenMint: String? = null,
    val quoteSymbol: String? = null,
    val poolName: String? = null,
    val symbol: String? = null,
    val name: String? = null,
    val cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    val decimals: Int? = null,
    val tokenProgram: String? = null,
    val existingTokenPermissions: List<PermissionItem> = emptyList(),
    val warnings: List<String> = emptyList(),
    val tokenReview: TokenReviewResponse? = null,
    val review: TokenReviewResponse? = null,
    val marketQuality: MarketQualityInfo? = null,
    val attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
) {
    val resolvedMint: String?
        get() = mint?.takeIf { it.isNotBlank() }
            ?: baseTokenMint?.takeIf { it.isNotBlank() }
            ?: tokenReview?.mint?.takeIf { it.isNotBlank() }
            ?: review?.mint?.takeIf { it.isNotBlank() }
            ?: marketQuality?.mint?.takeIf { it.isNotBlank() }

    val resolvedTokenReview: TokenReviewResponse?
        get() {
            if (tokenReview != null) return tokenReview
            if (review != null) return review
            val m = resolvedMint ?: return null
            val mq = marketQuality ?: return null
            return TokenReviewResponse(
                ok = ok,
                mint = m,
                cluster = cluster,
                decimals = decimals,
                tokenProgram = tokenProgram?.takeIf { it.isNotBlank() } ?: "unknown",
                existingTokenPermissions = existingTokenPermissions,
                marketQuality = mq,
                warnings = warnings,
                attribution = attribution,
            )
        }
}
