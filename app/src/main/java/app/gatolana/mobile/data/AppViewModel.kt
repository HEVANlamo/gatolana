package app.gatolana.mobile.data

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.gatolana.mobile.wallet.IndependentVerificationGate
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import app.gatolana.mobile.wallet.SeekerWalletManager
import app.gatolana.mobile.wallet.SigningOutcome
import app.gatolana.mobile.wallet.VerificationDiscrepancy
import app.gatolana.mobile.wallet.WalletSessionState
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant

enum class AppDestination {
    HOME_SCAN,
    TRANSACTION_REVIEW,
    TECHNICAL_DETAILS,
    CONFIRMATION_HISTORY,
}

data class AppUiState(
    val currentDestination: AppDestination = AppDestination.HOME_SCAN,
    val wallet: WalletSessionState = WalletSessionState(),
    val submissionState: SubmissionState = SubmissionState.IDLE,
    val workerHealth: HealthResponse? = null,
    val seekerVerification: SeekerVerifyResponse? = null,
    val demoSession: DemoSessionStatus? = null,
    val isStartingDemo: Boolean = false,
    val demoError: String? = null,
    val activeReview: NormalizedReviewModel? = null,
    val workerReviewSnapshot: NormalizedReviewModel? = null,
    val reviewDiscrepancies: List<VerificationDiscrepancy> = emptyList(),
    val isLoadingReview: Boolean = false,
    val reviewError: String? = null,
    val activeTokenReview: TokenReviewResponse? = null,
    val isLoadingTokenReview: Boolean = false,
    val tokenReviewError: String? = null,
    val activeSolanaPayRequest: GateTarget.SolanaPayRequest? = null,
    val lastSigningOutcome: SigningOutcome? = null,
    val history: List<HistoryEntry> = emptyList(),
    val isQrScannerOpen: Boolean = false,
    val inputBannerMessage: String? = null,
) {
    val canCombineApproveAndExecute: Boolean
        get() = activeReview?.let {
            IndependentVerificationGate.shouldCombineApproveAndExecute(it.lifecycle)
        } ?: false
}

/**
 * Shared Android ViewModel driving all 4 Gatolana screens:
 * - Home / Scan (wallet connection, Devnet Demo Vault, QR/paste, P0 Mainnet Token Inspection)
 * - Transaction Review (locally verified on-chain state + CoinGecko enrichment)
 * - Technical Details (PDAs, programs, lifecycle breakdown, verification discrepancies)
 * - Confirmation & History (accurate SubmissionState, signatures, Explorer links, HistoryStore)
 */
class AppViewModel(
    val walletManager: SeekerWalletManager,
    private val rpcClient: SolanaRpcClient,
    private val proxyApiClient: ProxyApiClient,
    private val historyStore: HistoryStore,
    private val verificationGate: IndependentVerificationGate = IndependentVerificationGate(rpcClient),
    private val workDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val demoPollDelayMs: Long = 2_000L,
    private val demoMaxPolls: Int = 25,
    private val scopeOverride: CoroutineScope? = null,
) : ViewModel() {

    private val scope: CoroutineScope
        get() = scopeOverride ?: viewModelScope

    val walletDialogs: SeekerConnectDialogState get() = walletManager.dialogs

    private val backStack = ArrayDeque<AppDestination>()
    private val _uiState = MutableStateFlow(
        AppUiState(
            wallet = walletManager.walletState.value,
            submissionState = walletManager.submissionState.value,
            history = historyStore.entries.value,
        ),
    )
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private var demoPollJob: Job? = null
    private var lastRequestedVoteAction: Pair<VoteAction, Boolean>? = null

    init {
        walletManager.walletState
            .onEach { wallet ->
                _uiState.update { it.copy(wallet = wallet) }
            }
            .launchIn(scope)

        walletManager.submissionState
            .onEach { subState ->
                _uiState.update { current ->
                    current.copy(
                        submissionState = subState,
                        activeReview = current.activeReview?.let { rev ->
                            rev.copy(lifecycle = rev.lifecycle.copy(submissionState = subState))
                        },
                    )
                }
            }
            .launchIn(scope)

        historyStore.entries
            .onEach { entries ->
                _uiState.update { it.copy(history = entries) }
            }
            .launchIn(scope)

        scope.launch(workDispatcher) {
            walletManager.restoreSession(SolanaCluster.DEVNET)
            refreshWorkerHealth()
            walletManager.walletState.value.connectedAddress?.let { addr ->
                refreshSeekerIdentity(addr)
                resumeSavedDemoSessionIfAny(addr)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Navigation across the 4 screens
    // -------------------------------------------------------------------------

    fun navigateTo(destination: AppDestination) {
        val current = _uiState.value.currentDestination
        if (current != destination) {
            backStack.addLast(current)
            _uiState.update { it.copy(currentDestination = destination, isQrScannerOpen = false) }
        }
    }

    fun navigateBack(): Boolean {
        if (_uiState.value.isQrScannerOpen) {
            _uiState.update { it.copy(isQrScannerOpen = false) }
            return true
        }
        val previous = backStack.removeLastOrNull() ?: return false
        _uiState.update { it.copy(currentDestination = previous) }
        return true
    }

    fun setQrScannerOpen(open: Boolean) {
        _uiState.update { it.copy(isQrScannerOpen = open) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(inputBannerMessage = null) }
    }

    // -------------------------------------------------------------------------
    // Wallet Connection (ComponentActivity host passed safely from Activity)
    // -------------------------------------------------------------------------

    fun connectWallet(host: ComponentActivity, cluster: SolanaCluster = _uiState.value.wallet.activeCluster) {
        scope.launch {
            val connected = walletManager.connect(host, cluster)
            if (connected) {
                walletManager.walletState.value.connectedAddress?.let { addr ->
                    launch(workDispatcher) {
                        refreshSeekerIdentity(addr)
                        resumeSavedDemoSessionIfAny(addr)
                    }
                }
            }
        }
    }

    fun disconnectWallet() {
        demoPollJob?.cancel()
        scope.launch {
            walletManager.disconnect()
            _uiState.update {
                it.copy(
                    seekerVerification = null,
                    demoSession = null,
                    demoError = null,
                )
            }
        }
    }

    fun switchCluster(cluster: SolanaCluster) {
        scope.launch(workDispatcher) {
            walletManager.switchCluster(cluster)
        }
    }

    // -------------------------------------------------------------------------
    // Worker Health & Seeker Identity (SGT / SKR read-only)
    // -------------------------------------------------------------------------

    suspend fun refreshWorkerHealth() {
        when (val res = proxyApiClient.getHealth()) {
            is ApiResult.Success -> _uiState.update { it.copy(workerHealth = res.data) }
            is ApiResult.Failure -> Unit
        }
    }

    suspend fun refreshSeekerIdentity(walletAddress: String) {
        when (val res = proxyApiClient.verifySeeker(walletAddress)) {
            is ApiResult.Success -> {
                val enriched = res.data.copy(
                    walletConnectedViaMwa = _uiState.value.wallet.connectedAddress == walletAddress,
                    deviceRunningAppLabel = _uiState.value.wallet.deviceRunningAppLabel,
                )
                _uiState.update { it.copy(seekerVerification = enriched) }
            }
            is ApiResult.Failure -> Unit
        }
    }

    // -------------------------------------------------------------------------
    // Per-Session Devnet Demo Vault (Recoverable State Machine)
    // -------------------------------------------------------------------------

    fun startDevnetDemoSession() {
        val judgeWallet = _uiState.value.wallet.connectedAddress
        if (judgeWallet.isNullOrBlank()) {
            _uiState.update {
                it.copy(demoError = "Connect your Devnet wallet (FakeWallet or Seed Vault) first.")
            }
            return
        }

        demoPollJob?.cancel()
        demoPollJob = scope.launch(workDispatcher) {
            _uiState.update { it.copy(isStartingDemo = true, demoError = null) }
            when (val res = proxyApiClient.createDemoSession(judgeWallet, SolanaCluster.DEVNET)) {
                is ApiResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isStartingDemo = false,
                            demoError = res.error.message,
                        )
                    }
                }
                is ApiResult.Success -> {
                    val status = res.data
                    historyStore.saveLastDemoSession(status.sessionId, judgeWallet)
                    _uiState.update { it.copy(demoSession = status) }
                    if (status.ready && status.stage == DemoProvisionStage.READY_FOR_JUDGE) {
                        _uiState.update { it.copy(isStartingDemo = false) }
                    } else if (status.stage == DemoProvisionStage.FAILED) {
                        _uiState.update {
                            it.copy(
                                isStartingDemo = false,
                                demoError = status.errorMessage ?: "Demo vault provisioning failed.",
                            )
                        }
                    } else {
                        pollDemoSessionUntilReady(status.sessionId)
                    }
                }
            }
        }
    }

    private suspend fun resumeSavedDemoSessionIfAny(judgeWallet: String) {
        val savedId = historyStore.getLastDemoSession(judgeWallet) ?: return
        when (val res = proxyApiClient.getDemoSessionStatus(savedId)) {
            is ApiResult.Success -> {
                _uiState.update { it.copy(demoSession = res.data) }
            }
            is ApiResult.Failure -> Unit
        }
    }

    fun refreshDemoSessionStatus() {
        val sessionId = _uiState.value.demoSession?.sessionId ?: return
        scope.launch(workDispatcher) {
            when (val res = proxyApiClient.getDemoSessionStatus(sessionId)) {
                is ApiResult.Success -> {
                    val status = res.data
                    _uiState.update {
                        it.copy(
                            demoSession = status,
                            isStartingDemo = !status.ready && status.stage != DemoProvisionStage.FAILED,
                            demoError = if (status.stage == DemoProvisionStage.FAILED) {
                                status.errorMessage ?: "Demo provisioning failed."
                            } else {
                                null
                            },
                        )
                    }
                }
                is ApiResult.Failure -> {
                    _uiState.update { it.copy(demoError = res.error.message) }
                }
            }
        }
    }

    fun refreshActiveReview() {
        val current = _uiState.value.activeReview ?: return
        openSquadsProposal(
            multisigPda = current.multisigPda,
            transactionIndex = current.transactionIndex,
            cluster = current.cluster,
        )
    }

    fun retryLastProposalSubmission(host: ComponentActivity) {
        val last = lastRequestedVoteAction ?: return
        submitProposalDecision(host = host, action = last.first, allowCombinedExecute = last.second)
    }

    private suspend fun pollDemoSessionUntilReady(sessionId: String) {
        repeat(demoMaxPolls) { attempt ->
            delay(demoPollDelayMs)
            when (val res = proxyApiClient.getDemoSessionStatus(sessionId)) {
                is ApiResult.Success -> {
                    val status = res.data
                    _uiState.update { it.copy(demoSession = status) }
                    if (status.ready && status.stage == DemoProvisionStage.READY_FOR_JUDGE) {
                        _uiState.update { it.copy(isStartingDemo = false, demoError = null) }
                        return
                    }
                    if (status.stage == DemoProvisionStage.FAILED) {
                        _uiState.update {
                            it.copy(
                                isStartingDemo = false,
                                demoError = status.errorMessage ?: "Demo provisioning failed.",
                            )
                        }
                        return
                    }
                }
                is ApiResult.Failure -> {
                    if (attempt == demoMaxPolls - 1) {
                        _uiState.update {
                            it.copy(
                                isStartingDemo = false,
                                demoError = "Timed out checking demo vault progress: ${res.error.message}",
                            )
                        }
                        return
                    }
                }
            }
        }
        _uiState.update {
            it.copy(
                isStartingDemo = false,
                demoError = "Demo vault is still provisioning. Tap retry to resume polling.",
            )
        }
    }

    // -------------------------------------------------------------------------
    // Unified Input Handling (QR Scan, Paste, Mobile Gate Intent Handoff)
    // -------------------------------------------------------------------------

    fun handleGateInput(rawInput: String) {
        when (val target = GateIntentParser.parse(rawInput)) {
            is GateTarget.SquadsProposal -> {
                _uiState.update { it.copy(inputBannerMessage = null, activeSolanaPayRequest = null) }
                openSquadsProposal(
                    multisigPda = target.multisigPda,
                    transactionIndex = target.transactionIndex,
                    cluster = target.cluster,
                )
            }
            is GateTarget.TokenInspection -> {
                _uiState.update { it.copy(inputBannerMessage = null, activeSolanaPayRequest = null) }
                inspectToken(mint = target.mint, cluster = target.cluster)
            }
            is GateTarget.SolanaPayRequest -> {
                _uiState.update {
                    it.copy(
                        activeSolanaPayRequest = target,
                        inputBannerMessage = "Loaded Solana payment request for review (no automatic signing).",
                    )
                }
                target.splTokenMint?.let { mint ->
                    inspectToken(mint = mint, cluster = target.cluster)
                }
            }
            is GateTarget.Unsupported -> {
                _uiState.update { it.copy(inputBannerMessage = target.reason) }
            }
        }
    }

    // -------------------------------------------------------------------------
    // P0 Mainnet Token Inspection Flow (Worker + Local On-Chain Fallback)
    // -------------------------------------------------------------------------

    fun inspectToken(mint: String, cluster: SolanaCluster = SolanaCluster.MAINNET_BETA) {
        val cleanMint = mint.trim()
        if (!GateIntentParser.isValidSolanaPublicKey(cleanMint)) {
            _uiState.update { it.copy(tokenReviewError = "Invalid Solana mint address.") }
            return
        }
        scope.launch(workDispatcher) {
            _uiState.update {
                it.copy(
                    isLoadingTokenReview = true,
                    tokenReviewError = null,
                    activeTokenReview = null,
                )
            }
            val workerResult = proxyApiClient.reviewToken(cleanMint, cluster)
            when (workerResult) {
                is ApiResult.Success -> {
                    _uiState.update {
                        it.copy(
                            activeTokenReview = workerResult.data,
                            isLoadingTokenReview = false,
                            tokenReviewError = null,
                        )
                    }
                    recordTokenInspection(workerResult.data)
                }
                is ApiResult.Failure -> {
                    // Honest local on-chain fallback if Worker is unreachable: NEVER fake $0.00!
                    val fallback = buildOfflineOnChainTokenReview(cleanMint, cluster, workerResult.error.message)
                    if (fallback != null) {
                        _uiState.update {
                            it.copy(
                                activeTokenReview = fallback,
                                isLoadingTokenReview = false,
                                tokenReviewError = null,
                            )
                        }
                        recordTokenInspection(fallback)
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoadingTokenReview = false,
                                tokenReviewError = workerResult.error.message,
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun buildOfflineOnChainTokenReview(
        mint: String,
        cluster: SolanaCluster,
        workerErr: String,
    ): TokenReviewResponse? {
        val account = runCatching { rpcClient.getAccountInfo(cluster, mint) }.getOrNull() ?: return null
        val decoded = runCatching { LocalSolanaPrimitives.decodeTokenMint(account.data) }.getOrNull() ?: return null
        val tokenProgram = when (account.owner) {
            LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> "token-2022"
            LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID -> "spl-token"
            else -> "unknown"
        }
        val existingPerms = ArrayList<PermissionItem>()
        if (decoded.mintAuthority != null) {
            existingPerms.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "MINT_AUTHORITY_ACTIVE",
                    severity = RiskSeverity.MEDIUM,
                    title = "Mint authority active",
                    detail = "Mint authority: ${decoded.mintAuthority}",
                    mint = mint,
                    authorityAddress = decoded.mintAuthority,
                ),
            )
        }
        if (decoded.freezeAuthority != null) {
            existingPerms.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "FREEZE_AUTHORITY_ACTIVE",
                    severity = RiskSeverity.MEDIUM,
                    title = "Freeze authority active",
                    detail = "Freeze authority: ${decoded.freezeAuthority}",
                    mint = mint,
                    authorityAddress = decoded.freezeAuthority,
                ),
            )
        }
        if (decoded.transferFeeBps != null && decoded.transferFeeBps > 0) {
            existingPerms.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "TRANSFER_FEE_CONFIG",
                    severity = RiskSeverity.HIGH,
                    title = "Transfer fee active (${decoded.transferFeeBps} bps)",
                    detail = "Max raw fee: ${decoded.transferFeeMaximumRaw ?: 0UL}",
                    mint = mint,
                    extensionTag = LocalSolanaPrimitives.EXT_TRANSFER_FEE_CONFIG,
                    transferFeeBps = decoded.transferFeeBps,
                    maximumFeeRaw = decoded.transferFeeMaximumRaw?.toString(),
                ),
            )
        }
        if (decoded.permanentDelegate != null) {
            existingPerms.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "PERMANENT_DELEGATE",
                    severity = RiskSeverity.CRITICAL,
                    title = "Permanent delegate active",
                    detail = "Delegate: ${decoded.permanentDelegate}",
                    mint = mint,
                    authorityAddress = decoded.permanentDelegate,
                    extensionTag = LocalSolanaPrimitives.EXT_PERMANENT_DELEGATE,
                ),
            )
        }
        if (decoded.defaultAccountState == 2) {
            existingPerms.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "DEFAULT_ACCOUNT_STATE_FROZEN",
                    severity = RiskSeverity.HIGH,
                    title = "Default account state is Frozen",
                    detail = "New token accounts start frozen.",
                    mint = mint,
                    extensionTag = LocalSolanaPrimitives.EXT_DEFAULT_ACCOUNT_STATE,
                ),
            )
        }

        return TokenReviewResponse(
            ok = true,
            mint = mint,
            cluster = cluster,
            decimals = decoded.decimals,
            tokenProgram = tokenProgram,
            existingTokenPermissions = existingPerms,
            marketQuality = MarketQualityInfo(
                mint = mint,
                referencePriceUsd = null,
                priceStatusMessage = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                dataTier = "offline-rpc",
                sourceCluster = SolanaCluster.MAINNET_BETA,
                fetchedAtIso = Instant.now().toString(),
                attribution = CoinGeckoAttribution(),
            ),
            warnings = listOf("Market data proxy unavailable ($workerErr); showing locally verified on-chain mint permissions only."),
            attribution = CoinGeckoAttribution(),
        )
    }

    private fun recordTokenInspection(response: TokenReviewResponse) {
        val priceSummary = response.marketQuality.referencePriceUsd?.let { "$${"%.6f".format(it)}" }
            ?: GatolanaContract.PRICE_UNAVAILABLE_MESSAGE
        historyStore.record(
            HistoryEntry(
                cluster = response.cluster,
                entryType = HistoryEntryType.TOKEN_INSPECTION,
                title = "Inspected ${response.marketQuality.symbol ?: response.mint.take(8)}",
                subtitle = "${response.tokenProgram} · $priceSummary",
                actionTaken = "INSPECT",
                mint = response.mint,
                submissionState = SubmissionState.IDLE,
                verifiedLocallyOnDevice = true,
            ),
        )
    }

    // -------------------------------------------------------------------------
    // Squads Proposal Independent Review & Signing
    // -------------------------------------------------------------------------

    fun openSquadsProposal(
        multisigPda: String,
        transactionIndex: String,
        cluster: SolanaCluster = SolanaCluster.DEVNET,
    ) {
        val txIdx = transactionIndex.toULongOrNull()
        if (!GateIntentParser.isValidSolanaPublicKey(multisigPda) || txIdx == null) {
            _uiState.update { it.copy(reviewError = "Invalid multisig PDA or transaction index.") }
            return
        }

        walletManager.resetSubmissionState()
        navigateTo(AppDestination.TRANSACTION_REVIEW)

        scope.launch(workDispatcher) {
            _uiState.update {
                it.copy(
                    isLoadingReview = true,
                    reviewError = null,
                    activeReview = null,
                    workerReviewSnapshot = null,
                    reviewDiscrepancies = emptyList(),
                    lastSigningOutcome = null,
                )
            }

            val memberWallet = _uiState.value.wallet.connectedAddress

            // 1. Fetch Worker enrichment (CoinGecko market quality + server summary)
            val workerReview = when (
                val res = proxyApiClient.reviewProposal(
                    ProposalReviewRequest(
                        multisigPda = multisigPda,
                        transactionIndex = txIdx.toString(),
                        cluster = cluster,
                        memberWallet = memberWallet,
                    ),
                )
            ) {
                is ApiResult.Success -> res.data.review
                is ApiResult.Failure -> null
            }

            val marketByMint = LinkedHashMap<String, MarketQualityInfo>()
            workerReview?.marketQuality?.forEach { marketByMint[it.mint] = it }

            // Ensure Mainnet SOL reference is available for Devnet SOL transfers
            if (LocalSolanaPrimitives.WRAPPED_SOL_MINT !in marketByMint) {
                val marketRes = proxyApiClient.getMarketTokens(listOf(LocalSolanaPrimitives.WRAPPED_SOL_MINT))
                if (marketRes is ApiResult.Success) {
                    marketRes.data.tokens.forEach { (k, v) -> marketByMint[k] = v }
                }
            }

            // 2. Independently reconstruct and verify on-chain Squads accounts directly via Solana RPC
            try {
                val localResult = verificationGate.reconstructOnChainProposal(
                    cluster = cluster,
                    multisigPda = multisigPda,
                    transactionIndex = txIdx,
                    memberWallet = memberWallet,
                    marketQualityByMint = marketByMint,
                    workerReviewToCrossCheck = workerReview,
                )
                _uiState.update {
                    it.copy(
                        activeReview = localResult.review,
                        workerReviewSnapshot = workerReview,
                        reviewDiscrepancies = localResult.discrepanciesWithWorker,
                        isLoadingReview = false,
                        reviewError = null,
                    )
                }
            } catch (e: Exception) {
                // If on-chain RPC is completely unreachable, show honest error (NEVER fake local verification!)
                _uiState.update {
                    it.copy(
                        activeReview = workerReview?.copy(verifiedLocallyOnDevice = false),
                        workerReviewSnapshot = workerReview,
                        isLoadingReview = false,
                        reviewError = "Independent on-chain verification failed: ${e.message ?: "RPC unavailable"}. Signing is disabled until on-chain state is verified.",
                    )
                }
            }
        }
    }

    fun submitProposalDecision(
        host: ComponentActivity,
        action: VoteAction,
        allowCombinedExecute: Boolean = true,
    ) {
        val review = _uiState.value.activeReview ?: return
        lastRequestedVoteAction = action to allowCombinedExecute
        val workerSnapshot = _uiState.value.workerReviewSnapshot
        scope.launch {
            val actionLabel = when {
                action == VoteAction.APPROVE &&
                    allowCombinedExecute &&
                    IndependentVerificationGate.shouldCombineApproveAndExecute(review.lifecycle) -> "APPROVE_AND_EXECUTE"
                else -> action.name
            }
            val entry = historyStore.record(
                HistoryEntry(
                    cluster = review.cluster,
                    entryType = if (action == VoteAction.EXECUTE) HistoryEntryType.PROPOSAL_EXECUTE else HistoryEntryType.PROPOSAL_VOTE,
                    title = review.headline,
                    subtitle = "Multisig ${review.multisigPda.take(6)}… #${review.transactionIndex}",
                    actionTaken = actionLabel,
                    multisigPda = review.multisigPda,
                    proposalPda = review.proposalPda,
                    transactionIndex = review.transactionIndex,
                    submissionState = SubmissionState.AWAITING_WALLET,
                    verifiedLocallyOnDevice = review.verifiedLocallyOnDevice,
                ),
            )

            val outcome = walletManager.submitSquadsProposalDecision(
                host = host,
                reviewedModel = review,
                action = action,
                allowCombinedExecute = allowCombinedExecute,
                workerReviewToCrossCheck = workerSnapshot,
            )

            historyStore.updateSubmission(
                id = entry.id,
                submissionState = outcome.submissionState,
                signature = outcome.signature,
                errorMessage = if (outcome.submissionState == SubmissionState.FAILED ||
                    outcome.submissionState == SubmissionState.CONFIRMATION_UNKNOWN
                ) outcome.message else null,
            )

            _uiState.update {
                it.copy(
                    lastSigningOutcome = outcome,
                    reviewDiscrepancies = if (outcome.discrepancies.isNotEmpty()) {
                        outcome.discrepancies
                    } else {
                        it.reviewDiscrepancies
                    },
                )
            }

            if (outcome.discrepancies.isEmpty()) {
                navigateTo(AppDestination.CONFIRMATION_HISTORY)
            }

            // Refresh on-chain proposal state after confirmation so Step 2 Execute is immediately updated
            if (outcome.submissionState == SubmissionState.CONFIRMED) {
                launch(workDispatcher) {
                    val txIdx = review.transactionIndex.toULongOrNull() ?: return@launch
                    runCatching {
                        verificationGate.reconstructOnChainProposal(
                            cluster = review.cluster,
                            multisigPda = review.multisigPda,
                            transactionIndex = txIdx,
                            memberWallet = _uiState.value.wallet.connectedAddress,
                            marketQualityByMint = review.marketQuality.associateBy { it.mint },
                        )
                    }.getOrNull()?.let { refreshed ->
                        _uiState.update { state ->
                            state.copy(
                                activeReview = refreshed.review.copy(
                                    lifecycle = refreshed.review.lifecycle.copy(
                                        submissionState = outcome.submissionState,
                                    ),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Priority C Fallback: Review and sign a supported Devnet SOL transfer through MWA.
     */
    fun submitDevnetTransfer(
        host: ComponentActivity,
        recipientAddress: String,
        solAmountText: String,
    ) {
        val cleanRecipient = recipientAddress.trim()
        if (!GateIntentParser.isValidSolanaPublicKey(cleanRecipient)) {
            _uiState.update { it.copy(inputBannerMessage = "Invalid Devnet recipient address.") }
            return
        }
        val lamports = runCatching {
            BigDecimal(solAmountText.trim())
                .multiply(BigDecimal("1000000000"))
                .longValueExact()
        }.getOrNull()
        if (lamports == null || lamports <= 0L) {
            _uiState.update { it.copy(inputBannerMessage = "Enter a valid positive SOL amount.") }
            return
        }

        scope.launch {
            val entry = historyStore.record(
                HistoryEntry(
                    cluster = SolanaCluster.DEVNET,
                    entryType = HistoryEntryType.DEVNET_TRANSFER,
                    title = "Devnet Transfer $solAmountText SOL",
                    subtitle = "To ${cleanRecipient.take(6)}…${cleanRecipient.takeLast(4)}",
                    actionTaken = "TRANSFER",
                    submissionState = SubmissionState.AWAITING_WALLET,
                    verifiedLocallyOnDevice = true,
                ),
            )

            val outcome = walletManager.submitDevnetTransfer(
                host = host,
                recipientAddress = cleanRecipient,
                lamports = lamports,
            )

            historyStore.updateSubmission(
                id = entry.id,
                submissionState = outcome.submissionState,
                signature = outcome.signature,
                confirmedReceivedUi = if (outcome.submissionState == SubmissionState.CONFIRMED) "$solAmountText SOL" else null,
                errorMessage = if (outcome.submissionState == SubmissionState.FAILED ||
                    outcome.submissionState == SubmissionState.CONFIRMATION_UNKNOWN
                ) outcome.message else null,
            )

            _uiState.update { it.copy(lastSigningOutcome = outcome) }
            navigateTo(AppDestination.CONFIRMATION_HISTORY)
        }
    }

    fun clearHistory() {
        historyStore.clearHistory()
    }

    companion object {
        fun factory(application: Application): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val rpcClient = SolanaRpcClient()
                    val proxyApiClient = ProxyApiClient()
                    val historyStore = HistoryStore(application)
                    val dialogs = SeekerConnectDialogState()
                    val walletManager = SeekerWalletManager(
                        application = application,
                        rpcClient = rpcClient,
                        proxyApiClient = proxyApiClient,
                        dialogs = dialogs,
                    )
                    return AppViewModel(
                        walletManager = walletManager,
                        rpcClient = rpcClient,
                        proxyApiClient = proxyApiClient,
                        historyStore = historyStore,
                        verificationGate = IndependentVerificationGate(rpcClient),
                    ) as T
                }
            }
    }
}
