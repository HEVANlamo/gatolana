package app.gatolana.mobile.data

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.gatolana.mobile.browser.AddressPoisoningInfo
import app.gatolana.mobile.browser.BrowserApprovalResult
import app.gatolana.mobile.browser.BrowserFirewallBridge
import app.gatolana.mobile.browser.BrowserFirewallController
import app.gatolana.mobile.browser.BrowserFirewallUiState
import app.gatolana.mobile.browser.ConnectReviewInfo
import app.gatolana.mobile.browser.DomainRiskLabel
import app.gatolana.mobile.browser.EconomicImpactLine
import app.gatolana.mobile.browser.MessageReviewInfo
import app.gatolana.mobile.browser.PendingBrowserRequest
import app.gatolana.mobile.browser.ProtectedBrowserUiState
import app.gatolana.mobile.browser.RecentBrowsingSite
import app.gatolana.mobile.browser.SeekerWalletManagerBrowserSigner
import app.gatolana.mobile.browser.SuspiciousWebsiteInfo
import app.gatolana.mobile.browser.TransactionImpactInfo
import app.gatolana.mobile.security.AddressSafetyAnalyzer
import app.gatolana.mobile.security.DomainTrustLabel
import app.gatolana.mobile.security.LocalDomainAnalyzer
import app.gatolana.mobile.security.MessageSafetyAnalyzer
import app.gatolana.mobile.security.UrlClassification
import app.gatolana.mobile.ui.components.ExposedTokenRowUi
import app.gatolana.mobile.ui.components.WalletExposureUiState
import app.gatolana.mobile.wallet.IndependentVerificationGate
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import app.gatolana.mobile.wallet.SeekerWalletManager
import app.gatolana.mobile.wallet.SigningOutcome
import app.gatolana.mobile.wallet.SplRevokeInstructionBuilder
import app.gatolana.mobile.wallet.VerificationDiscrepancy
import app.gatolana.mobile.wallet.WalletRegistry
import app.gatolana.mobile.wallet.WalletSessionState
import com.funkatronics.encoders.Base58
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
import java.math.RoundingMode
import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.util.Base64

enum class AppDestination {
    HOME_SCAN,
    BROWSER,
    DEMO_SCENARIOS,
    TRANSACTION_REVIEW,
    TECHNICAL_DETAILS,
    CONFIRMATION_HISTORY,
}

enum class ActiveReviewKind {
    SQUADS_PROPOSAL,
    DIRECT_TRANSFER,
    SOLANA_URI,
    RAW_TRANSACTION,
}

data class AppUiState(
    val currentDestination: AppDestination = AppDestination.HOME_SCAN,
    val wallet: WalletSessionState = WalletSessionState(),
    val walletSummary: WalletConnectionSummary = WalletConnectionSummary(),
    val linkReviewStatus: LinkReviewStatus = LinkReviewStatus(),
    val submissionState: SubmissionState = SubmissionState.IDLE,
    val workerHealth: HealthResponse? = null,
    val seekerVerification: SeekerVerifyResponse? = null,
    val demoSession: DemoSessionStatus? = null,
    val isStartingDemo: Boolean = false,
    val demoError: String? = null,
    val activeReview: NormalizedReviewModel? = null,
    val activeReviewKind: ActiveReviewKind = ActiveReviewKind.SQUADS_PROPOSAL,
    val workerReviewSnapshot: NormalizedReviewModel? = null,
    val reviewDiscrepancies: List<VerificationDiscrepancy> = emptyList(),
    val isLoadingReview: Boolean = false,
    val reviewError: String? = null,
    val activeTokenReview: TokenReviewResponse? = null,
    val isLoadingTokenReview: Boolean = false,
    val tokenReviewError: String? = null,
    val tokenSheet: InstantTokenSheetState = InstantTokenSheetState(),
    val directTransferDraft: DirectTransferDraft? = null,
    val activeRawTransactionBase64: String? = null,
    val activeSolanaPayRequest: GateTarget.SolanaPayRequest? = null,
    val lastSigningOutcome: SigningOutcome? = null,
    val history: List<HistoryEntry> = emptyList(),
    val saveBrowsingHistory: Boolean = true,
    val recentBrowsingUrls: List<String> = emptyList(),
    val browserState: ProtectedBrowserUiState = ProtectedBrowserUiState(),
    val walletExposure: WalletExposureUiState = WalletExposureUiState(),
    val isQrScannerOpen: Boolean = false,
    val inputBannerMessage: String? = null,
) {
    val showQrScanner: Boolean
        get() = isQrScannerOpen

    val canCombineApproveAndExecute: Boolean
        get() = activeReviewKind == ActiveReviewKind.SQUADS_PROPOSAL && (
            activeReview?.let {
                IndependentVerificationGate.shouldCombineApproveAndExecute(it.lifecycle)
            } ?: false
            )
}

/**
 * Shared Android ViewModel driving Gatolana's V2 Mobile Gate & Squads Co-Signer screens:
 * - Home / Scan (universal MWA wallet connection & switcher, Mobile Gate link review & QR sheet,
 *   direct transfer / raw tx review, and optional Devnet Demo Vault)
 * - Transaction Review (locally verified on-chain Squads proposals, Solana Pay URIs, direct transfers,
 *   and raw unsigned transactions)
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
    private val applicationContext: Context? = null,
) : ViewModel() {

    private val scope: CoroutineScope
        get() = scopeOverride ?: viewModelScope

    val walletDialogs: SeekerConnectDialogState get() = walletManager.dialogs

    val browserFirewallController: BrowserFirewallController = BrowserFirewallController(
        walletSigner = SeekerWalletManagerBrowserSigner(walletManager),
    )

    private val backStack = ArrayDeque<AppDestination>()
    private val _uiState = MutableStateFlow(
        AppUiState(
            wallet = walletManager.walletState.value,
            walletSummary = buildWalletSummary(walletManager.walletState.value, emptyList()),
            submissionState = walletManager.submissionState.value,
            history = historyStore.entries.value,
            saveBrowsingHistory = historyStore.saveBrowsingHistory.value,
            recentBrowsingUrls = historyStore.recentUrls.value,
            browserState = ProtectedBrowserUiState(
                activeCluster = walletManager.walletState.value.activeCluster,
                connectedWalletAddress = walletManager.walletState.value.connectedAddress,
                recentSites = historyStore.recentUrls.value.map(::toRecentBrowsingSite),
                saveBrowsingHistory = historyStore.saveBrowsingHistory.value,
            ),
            walletExposure = WalletExposureUiState(
                isWalletConnected = !walletManager.walletState.value.connectedAddress.isNullOrBlank(),
                cluster = walletManager.walletState.value.activeCluster,
            ),
        ),
    )
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private var demoPollJob: Job? = null
    private var tokenInspectJob: Job? = null
    private var exposureScanJob: Job? = null
    private var browserImpactJob: Job? = null
    private var lastExposureScanKey: Pair<String, SolanaCluster>? = null
    private var pendingProceedSuspiciousUrl: String? = null
    private var allowedSuspiciousUrlOnce: String? = null
    private var lastRequestedVoteAction: Pair<VoteAction, Boolean>? = null

    init {
        walletManager.walletState
            .onEach { wallet ->
                browserFirewallController.syncWalletSession()
                val connectedAddr = wallet.connectedAddress?.takeIf { it.isNotBlank() }
                _uiState.update { current ->
                    current.copy(
                        wallet = wallet,
                        walletSummary = buildWalletSummary(wallet, current.walletSummary.installedWallets),
                        browserState = current.browserState.copy(
                            connectedWalletAddress = connectedAddr,
                            activeCluster = wallet.activeCluster,
                        ),
                        walletExposure = if (connectedAddr == null) {
                            WalletExposureUiState(
                                isWalletConnected = false,
                                cluster = wallet.activeCluster,
                            )
                        } else {
                            current.walletExposure.copy(
                                isWalletConnected = true,
                                cluster = wallet.activeCluster,
                            )
                        },
                    )
                }
                if (connectedAddr == null) {
                    exposureScanJob?.cancel()
                    lastExposureScanKey = null
                } else {
                    val scanKey = connectedAddr to wallet.activeCluster
                    if (lastExposureScanKey != scanKey) {
                        lastExposureScanKey = scanKey
                        refreshWalletExposure()
                    }
                }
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

        historyStore.saveBrowsingHistory
            .onEach { enabled ->
                _uiState.update { current ->
                    current.copy(
                        saveBrowsingHistory = enabled,
                        browserState = current.browserState.copy(saveBrowsingHistory = enabled),
                    )
                }
            }
            .launchIn(scope)

        historyStore.recentUrls
            .onEach { urls ->
                val sites = urls.map(::toRecentBrowsingSite)
                _uiState.update { current ->
                    current.copy(
                        recentBrowsingUrls = urls,
                        browserState = current.browserState.copy(recentSites = sites),
                    )
                }
            }
            .launchIn(scope)

        browserFirewallController.uiState
            .onEach { ctrl ->
                handleBrowserControllerState(ctrl)
            }
            .launchIn(scope)

        applicationContext?.let { ctx ->
            refreshInstalledWallets(ctx)
            refreshLinkReviewStatus(ctx)
        }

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
    // Navigation across the 4 screens & Token Bottom Sheet
    // -------------------------------------------------------------------------

    fun navigateTo(destination: AppDestination) {
        val current = _uiState.value.currentDestination
        if (current != destination) {
            backStack.addLast(current)
            _uiState.update {
                it.copy(
                    currentDestination = destination,
                    isQrScannerOpen = false,
                    tokenSheet = if (destination != AppDestination.HOME_SCAN) {
                        it.tokenSheet.copy(isVisible = false)
                    } else {
                        it.tokenSheet
                    },
                )
            }
        }
    }

    fun navigateBack(): Boolean {
        if (_uiState.value.isQrScannerOpen) {
            _uiState.update { it.copy(isQrScannerOpen = false) }
            return true
        }
        if (_uiState.value.tokenSheet.isVisible) {
            dismissTokenSheet()
            return true
        }
        val previous = backStack.removeLastOrNull() ?: return false
        _uiState.update { it.copy(currentDestination = previous) }
        return true
    }

    fun setQrScannerOpen(open: Boolean) {
        _uiState.update {
            it.copy(
                isQrScannerOpen = open,
                tokenSheet = if (open) it.tokenSheet.copy(isVisible = false) else it.tokenSheet,
            )
        }
    }

    fun dismissTokenSheet() {
        _uiState.update { it.copy(tokenSheet = it.tokenSheet.copy(isVisible = false)) }
    }

    fun scanAgainFromTokenSheet() {
        _uiState.update {
            it.copy(
                tokenSheet = it.tokenSheet.copy(isVisible = false),
                isQrScannerOpen = true,
            )
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(inputBannerMessage = null) }
    }

    // -------------------------------------------------------------------------
    // Android Link Review Status & Open-By-Default Settings (P0-2 / P0-4)
    // -------------------------------------------------------------------------

    fun refreshLinkReviewStatus(context: Context) {
        val status = queryLinkReviewStatus(context)
        _uiState.update { it.copy(linkReviewStatus = status) }
    }

    fun openAndroidLinkSettings(context: Context): Boolean {
        val packageUri = Uri.parse("package:${context.packageName}")
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, packageUri))
            }
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
        for (intent in candidates) {
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val opened = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (opened) {
                return true
            }
        }
        _uiState.update {
            it.copy(inputBannerMessage = "Unable to open Android link settings on this device.")
        }
        return false
    }

    // -------------------------------------------------------------------------
    // Universal MWA Wallet Connection & Switching (P0-3)
    // -------------------------------------------------------------------------

    fun refreshInstalledWallets(context: Context) {
        val installed = discoverInstalledMwaWallets(context)
        _uiState.update { current ->
            current.copy(
                walletSummary = buildWalletSummary(current.wallet, installed),
            )
        }
    }

    fun connectWallet(host: ComponentActivity, cluster: SolanaCluster = _uiState.value.wallet.activeCluster) {
        scope.launch {
            val connected = walletManager.connect(host, cluster)
            refreshInstalledWallets(host)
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

    /**
     * Clears the active MWA authorization cache and opens the MWA wallet chooser
     * so the user can switch freely across Phantom, Solflare, Backpack, Seed Vault,
     * FakeWallet, or any compatible MWA wallet.
     */
    fun switchWallet(host: ComponentActivity, cluster: SolanaCluster = _uiState.value.wallet.activeCluster) {
        demoPollJob?.cancel()
        scope.launch {
            _uiState.update {
                it.copy(
                    seekerVerification = null,
                    demoSession = null,
                    demoError = null,
                )
            }
            val connected = walletManager.switchWallet(host, cluster)
            refreshInstalledWallets(host)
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
    // Per-Session Devnet Demo Vault (Idempotent Resume & State Machine — P0-1)
    // -------------------------------------------------------------------------

    fun startDevnetDemoSession() {
        val current = _uiState.value.demoSession
        val resumeId = if (current != null && !current.ready && current.stage != DemoProvisionStage.READY_FOR_JUDGE) {
            current.sessionId
        } else {
            null
        }
        startDemoSession(resumeSessionId = resumeId)
    }

    fun startDemoSession(resumeSessionId: String? = null) {
        val judgeWallet = _uiState.value.wallet.connectedAddress
        if (judgeWallet.isNullOrBlank()) {
            _uiState.update {
                it.copy(demoError = "Connect your Devnet wallet first.")
            }
            return
        }

        val effectiveResumeId = resumeSessionId?.takeIf { it.isNotBlank() }

        demoPollJob?.cancel()
        demoPollJob = scope.launch(workDispatcher) {
            _uiState.update { it.copy(isStartingDemo = true, demoError = null) }
            when (
                val res = proxyApiClient.createDemoSession(
                    judgeWallet = judgeWallet,
                    cluster = SolanaCluster.DEVNET,
                    resumeSessionId = effectiveResumeId,
                )
            ) {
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

    fun resumeDevnetDemoSession() {
        val judgeWallet = _uiState.value.wallet.connectedAddress ?: return
        val sessionId = _uiState.value.demoSession?.sessionId
            ?: historyStore.getLastDemoSession(judgeWallet)
        startDemoSession(resumeSessionId = sessionId)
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
        when (_uiState.value.activeReviewKind) {
            ActiveReviewKind.SQUADS_PROPOSAL -> {
                val current = _uiState.value.activeReview ?: return
                openSquadsProposal(
                    multisigPda = current.multisigPda,
                    transactionIndex = current.transactionIndex,
                    cluster = current.cluster,
                )
            }
            ActiveReviewKind.DIRECT_TRANSFER -> {
                val draft = _uiState.value.directTransferDraft ?: return
                reviewDirectTransfer(
                    recipient = draft.toAddress,
                    mintOrSol = draft.mint,
                    amount = draft.amount,
                    cluster = draft.cluster,
                    label = draft.label,
                    memo = draft.memo,
                )
            }
            ActiveReviewKind.SOLANA_URI -> {
                val uri = _uiState.value.activeSolanaPayRequest?.rawInput ?: return
                reviewSolanaUri(uri)
            }
            ActiveReviewKind.RAW_TRANSACTION -> {
                val rawTx = _uiState.value.activeRawTransactionBase64 ?: return
                val cluster = _uiState.value.activeReview?.cluster ?: _uiState.value.wallet.activeCluster
                reviewRawTransaction(rawTx, cluster)
            }
        }
    }

    fun retryLastProposalSubmission(host: ComponentActivity) {
        when (_uiState.value.activeReviewKind) {
            ActiveReviewKind.SQUADS_PROPOSAL -> {
                val last = lastRequestedVoteAction ?: return
                submitProposalDecision(host = host, action = last.first, allowCombinedExecute = last.second)
            }
            ActiveReviewKind.DIRECT_TRANSFER,
            ActiveReviewKind.SOLANA_URI -> {
                val draft = _uiState.value.directTransferDraft ?: return
                executeDirectTransferFromReview(host, draft)
            }
            ActiveReviewKind.RAW_TRANSACTION -> {
                submitActiveReview(host)
            }
        }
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
    // QR Decoding & Unified Mobile Gate Input Handling (P0-2 / P0-3 / P0-5)
    // -------------------------------------------------------------------------

    /**
     * P0-5: Immediately closes the QR scanner upon first decoded frame.
     * - Token mint / token platform URL / raw address -> opens [InstantTokenSheetState] right away
     *   in loading state and fetches CoinGecko + on-chain token review asynchronously.
     * - Squads Proposal QR, solana: URI, or gatolana://review-tx -> navigates directly to
     *   TransactionReviewScreen.
     */
    fun onQrDecoded(raw: String) {
        _uiState.update { it.copy(isQrScannerOpen = false) }
        handleGateInput(rawInput = raw, source = "QR_SCAN")
    }

    fun handleGateInput(rawInput: String) {
        handleGateInput(rawInput = rawInput, source = "MANUAL_INPUT")
    }

    fun handleGateInput(rawInput: String, source: String) {
        val trimmed = rawInput.trim()
        _uiState.update { it.copy(isQrScannerOpen = false) }
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(inputBannerMessage = "Enter a token address, link, or transaction URI.") }
            return
        }

        // 1. Raw unsigned transaction deep link: gatolana://review-tx?tx=<base64>&cluster=...
        parseReviewTxUri(trimmed)?.let { (base64Tx, cluster) ->
            _uiState.update {
                it.copy(
                    inputBannerMessage = null,
                    tokenSheet = it.tokenSheet.copy(isVisible = false),
                )
            }
            reviewRawTransaction(base64Tx = base64Tx, cluster = cluster)
            return
        }

        // 2. Pool URLs (DexScreener / GeckoTerminal pool) -> open token sheet immediately & resolve via Worker
        parsePoolUrlTarget(trimmed)?.let { poolTarget ->
            _uiState.update { it.copy(inputBannerMessage = null, activeSolanaPayRequest = null) }
            inspectPoolUrl(
                dex = poolTarget.dex,
                pool = poolTarget.pool,
                originalUrl = poolTarget.originalUrl,
                source = source,
            )
            return
        }

        // 3. Direct token platform URLs (Pump.fun, Solscan, Birdeye, Jupiter, GeckoTerminal token)
        parseDirectTokenPlatformUrl(trimmed)?.let { (mint, originalUrl) ->
            _uiState.update { it.copy(inputBannerMessage = null, activeSolanaPayRequest = null) }
            inspectToken(
                mint = mint,
                cluster = SolanaCluster.MAINNET_BETA,
                openSheet = true,
                originalUrl = originalUrl,
                source = source,
            )
            return
        }

        // 4. Delegate to GateIntentParser for Squads Proposals, Pool URLs, Raw TXs, solana: URIs, and Token Mints
        when (val target = GateIntentParser.parse(trimmed)) {
            is GateTarget.SquadsProposal -> {
                _uiState.update {
                    it.copy(
                        inputBannerMessage = null,
                        activeSolanaPayRequest = null,
                        tokenSheet = it.tokenSheet.copy(isVisible = false),
                    )
                }
                openSquadsProposal(
                    multisigPda = target.multisigPda,
                    transactionIndex = target.transactionIndex,
                    cluster = target.cluster,
                )
            }
            is GateTarget.PoolUrlTarget -> {
                _uiState.update { it.copy(inputBannerMessage = null, activeSolanaPayRequest = null) }
                inspectPoolUrl(
                    dex = target.dex,
                    pool = target.poolAddress,
                    originalUrl = target.originalUrl,
                    source = source,
                )
            }
            is GateTarget.RawTransactionReview -> {
                _uiState.update {
                    it.copy(
                        inputBannerMessage = null,
                        activeSolanaPayRequest = null,
                        tokenSheet = it.tokenSheet.copy(isVisible = false),
                    )
                }
                reviewRawTransaction(
                    base64Tx = target.transactionBase64,
                    cluster = target.cluster,
                )
            }
            is GateTarget.TokenInspection -> {
                _uiState.update { it.copy(inputBannerMessage = null, activeSolanaPayRequest = null) }
                inspectToken(
                    mint = target.mint,
                    cluster = target.cluster,
                    openSheet = true,
                    originalUrl = target.originalUrl ?: extractFirstHttpUrl(trimmed),
                    source = source,
                )
            }
            is GateTarget.SolanaPayRequest -> {
                _uiState.update {
                    it.copy(
                        inputBannerMessage = null,
                        activeSolanaPayRequest = target,
                        tokenSheet = it.tokenSheet.copy(isVisible = false),
                    )
                }
                reviewSolanaUri(trimmed)
            }
            is GateTarget.WebsiteCheck -> {
                _uiState.update {
                    it.copy(
                        inputBannerMessage = null,
                        activeSolanaPayRequest = null,
                        tokenSheet = it.tokenSheet.copy(isVisible = false),
                    )
                }
                navigateTo(AppDestination.BROWSER)
                navigateBrowserUrl(target.url)
            }
            is GateTarget.Unsupported -> {
                _uiState.update { it.copy(inputBannerMessage = target.reason) }
            }
            else -> {
                val fallbackMint = extractFirstBase58Key(trimmed)
                if (fallbackMint != null) {
                    inspectToken(
                        mint = fallbackMint,
                        cluster = SolanaCluster.MAINNET_BETA,
                        openSheet = true,
                        originalUrl = extractFirstHttpUrl(trimmed),
                        source = source,
                    )
                } else {
                    _uiState.update {
                        it.copy(inputBannerMessage = "Unsupported input. Paste a Solana address, token link, or transaction URI.")
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Token Inspection & Pool URL Resolution (Sheet + Inline State Synced)
    // -------------------------------------------------------------------------

    fun inspectToken(mint: String, cluster: SolanaCluster = SolanaCluster.MAINNET_BETA) {
        inspectToken(
            mint = mint,
            cluster = cluster,
            openSheet = true,
            originalUrl = null,
            source = "MANUAL_INPUT",
        )
    }

    fun inspectToken(
        mint: String,
        cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
        openSheet: Boolean = true,
        originalUrl: String? = null,
        source: String? = null,
    ) {
        val cleanMint = mint.trim()
        if (!GateIntentParser.isValidSolanaPublicKey(cleanMint)) {
            _uiState.update {
                it.copy(
                    tokenReviewError = "Invalid Solana mint address.",
                    tokenSheet = if (openSheet) {
                        InstantTokenSheetState(
                            isVisible = true,
                            isLoading = false,
                            mint = cleanMint,
                            originalUrl = originalUrl,
                            source = source,
                            tokenReview = null,
                            error = "Invalid Solana mint address.",
                            cluster = cluster,
                        )
                    } else {
                        it.tokenSheet
                    },
                )
            }
            return
        }

        // Open sheet synchronously BEFORE dispatching IO work so QR scans never drop back to Home
        _uiState.update { current ->
            current.copy(
                isLoadingTokenReview = true,
                tokenReviewError = null,
                activeTokenReview = null,
                tokenSheet = if (openSheet) {
                    InstantTokenSheetState(
                        isVisible = true,
                        isLoading = true,
                        mint = cleanMint,
                        originalUrl = originalUrl,
                        source = source,
                        tokenReview = null,
                        error = null,
                        cluster = cluster,
                    )
                } else {
                    current.tokenSheet
                },
            )
        }

        tokenInspectJob?.cancel()
        tokenInspectJob = scope.launch(workDispatcher) {
            val workerResult = proxyApiClient.reviewToken(cleanMint, cluster)
            when (workerResult) {
                is ApiResult.Success -> {
                    _uiState.update { current ->
                        current.copy(
                            activeTokenReview = workerResult.data,
                            isLoadingTokenReview = false,
                            tokenReviewError = null,
                            tokenSheet = if (openSheet) {
                                current.tokenSheet.copy(
                                    isVisible = true,
                                    isLoading = false,
                                    mint = workerResult.data.mint,
                                    tokenReview = workerResult.data,
                                    error = null,
                                    cluster = workerResult.data.cluster,
                                )
                            } else {
                                current.tokenSheet
                            },
                        )
                    }
                    recordTokenInspection(workerResult.data)
                }
                is ApiResult.Failure -> {
                    // Honest local on-chain fallback if Worker is unreachable: NEVER fake $0.00!
                    val fallback = buildOfflineOnChainTokenReview(cleanMint, cluster, workerResult.error.message)
                    if (fallback != null) {
                        _uiState.update { current ->
                            current.copy(
                                activeTokenReview = fallback,
                                isLoadingTokenReview = false,
                                tokenReviewError = null,
                                tokenSheet = if (openSheet) {
                                    current.tokenSheet.copy(
                                        isVisible = true,
                                        isLoading = false,
                                        mint = fallback.mint,
                                        tokenReview = fallback,
                                        error = null,
                                        cluster = fallback.cluster,
                                    )
                                } else {
                                    current.tokenSheet
                                },
                            )
                        }
                        recordTokenInspection(fallback)
                    } else {
                        _uiState.update { current ->
                            current.copy(
                                isLoadingTokenReview = false,
                                tokenReviewError = workerResult.error.message,
                                tokenSheet = if (openSheet) {
                                    current.tokenSheet.copy(
                                        isVisible = true,
                                        isLoading = false,
                                        tokenReview = null,
                                        error = workerResult.error.message,
                                    )
                                } else {
                                    current.tokenSheet
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    fun inspectPoolUrl(
        dex: String,
        pool: String,
        originalUrl: String,
        source: String = "LINK_CLICK",
    ) {
        // Open bottom sheet immediately with loading state before network roundtrip
        _uiState.update {
            it.copy(
                isLoadingTokenReview = true,
                tokenReviewError = null,
                activeTokenReview = null,
                tokenSheet = InstantTokenSheetState(
                    isVisible = true,
                    isLoading = true,
                    mint = null,
                    originalUrl = originalUrl,
                    source = source,
                    tokenReview = null,
                    error = null,
                    cluster = SolanaCluster.MAINNET_BETA,
                ),
            )
        }

        tokenInspectJob?.cancel()
        tokenInspectJob = scope.launch(workDispatcher) {
            when (val resolved = proxyApiClient.resolvePoolUrl(dex = dex, pool = pool, originalUrl = originalUrl)) {
                is ApiResult.Success -> {
                    val data = resolved.data
                    val directReview = data.resolvedTokenReview
                    val resolvedMint = data.resolvedMint
                    when {
                        directReview != null -> {
                            _uiState.update { current ->
                                current.copy(
                                    activeTokenReview = directReview,
                                    isLoadingTokenReview = false,
                                    tokenReviewError = null,
                                    tokenSheet = current.tokenSheet.copy(
                                        isVisible = true,
                                        isLoading = false,
                                        mint = directReview.mint,
                                        tokenReview = directReview,
                                        error = null,
                                        cluster = directReview.cluster,
                                    ),
                                )
                            }
                            recordTokenInspection(directReview)
                        }
                        resolvedMint != null && GateIntentParser.isValidSolanaPublicKey(resolvedMint) -> {
                            _uiState.update { current ->
                                current.copy(
                                    tokenSheet = current.tokenSheet.copy(mint = resolvedMint),
                                )
                            }
                            inspectToken(
                                mint = resolvedMint,
                                cluster = SolanaCluster.MAINNET_BETA,
                                openSheet = true,
                                originalUrl = originalUrl,
                                source = source,
                            )
                        }
                        else -> {
                            val msg = "Could not resolve a Solana token mint from this pool link."
                            _uiState.update { current ->
                                current.copy(
                                    isLoadingTokenReview = false,
                                    tokenReviewError = msg,
                                    tokenSheet = current.tokenSheet.copy(
                                        isVisible = true,
                                        isLoading = false,
                                        error = msg,
                                    ),
                                )
                            }
                        }
                    }
                }
                is ApiResult.Failure -> {
                    _uiState.update { current ->
                        current.copy(
                            isLoadingTokenReview = false,
                            tokenReviewError = resolved.error.message,
                            tokenSheet = current.tokenSheet.copy(
                                isVisible = true,
                                isLoading = false,
                                error = resolved.error.message,
                            ),
                        )
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Pre-Sign Transaction Review Outside Squads (P0-3 / P0-4)
    // -------------------------------------------------------------------------

    fun reviewDirectTransfer(
        recipient: String,
        mintOrSol: String? = null,
        amount: String,
        cluster: SolanaCluster = _uiState.value.wallet.activeCluster,
        label: String? = null,
        memo: String? = null,
        allowEmptyAmountPreview: Boolean = false,
    ) {
        val cleanRecipient = recipient.trim()
        if (!GateIntentParser.isValidSolanaPublicKey(cleanRecipient)) {
            _uiState.update { it.copy(inputBannerMessage = "Invalid Solana recipient address.") }
            return
        }

        val cleanMint = mintOrSol?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("SOL", ignoreCase = true)
        }
        val isNativeSol = cleanMint == null || cleanMint == LocalSolanaPrimitives.WRAPPED_SOL_MINT
        if (!isNativeSol && !GateIntentParser.isValidSolanaPublicKey(cleanMint)) {
            _uiState.update { it.copy(inputBannerMessage = "Invalid SPL token mint address.") }
            return
        }

        val cleanAmount = amount.trim()
        val parsedAmount = cleanAmount.toBigDecimalOrNull()
        if (!allowEmptyAmountPreview && (parsedAmount == null || parsedAmount <= BigDecimal.ZERO)) {
            _uiState.update { it.copy(inputBannerMessage = "Enter a valid positive amount.") }
            return
        }

        val draft = DirectTransferDraft(
            toAddress = cleanRecipient,
            mint = if (isNativeSol) null else cleanMint,
            amount = cleanAmount.ifBlank { "0" },
            cluster = cluster,
            label = label,
            memo = memo,
        )

        walletManager.resetSubmissionState()
        navigateTo(AppDestination.TRANSACTION_REVIEW)

        scope.launch(workDispatcher) {
            _uiState.update {
                it.copy(
                    activeReviewKind = ActiveReviewKind.DIRECT_TRANSFER,
                    directTransferDraft = draft,
                    activeRawTransactionBase64 = null,
                    isLoadingReview = true,
                    reviewError = null,
                    activeReview = null,
                    workerReviewSnapshot = null,
                    reviewDiscrepancies = emptyList(),
                    lastSigningOutcome = null,
                )
            }

            val assetMint = if (isNativeSol) LocalSolanaPrimitives.WRAPPED_SOL_MINT else cleanMint
            var tokenProgram = if (isNativeSol) LocalSolanaPrimitives.SYSTEM_PROGRAM_ID else LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID
            var decimals = 9
            var symbol = if (isNativeSol) "SOL" else assetMint.take(6)
            val existingPermissions = ArrayList<PermissionItem>()
            val marketList = ArrayList<MarketQualityInfo>()
            val warnings = ArrayList<String>()

            if (isNativeSol) {
                val marketRes = proxyApiClient.getMarketTokens(listOf(LocalSolanaPrimitives.WRAPPED_SOL_MINT))
                if (marketRes is ApiResult.Success) {
                    marketRes.data.tokens[LocalSolanaPrimitives.WRAPPED_SOL_MINT]?.let { marketList.add(it) }
                }
            } else {
                when (val tokRes = proxyApiClient.reviewToken(assetMint, cluster)) {
                    is ApiResult.Success -> {
                        val tr = tokRes.data
                        decimals = tr.decimals ?: 6
                        symbol = tr.marketQuality.symbol?.takeIf { it.isNotBlank() } ?: symbol
                        tokenProgram = if (tr.tokenProgram == "token-2022") {
                            LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID
                        } else {
                            LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID
                        }
                        existingPermissions.addAll(tr.existingTokenPermissions)
                        marketList.add(tr.marketQuality)
                        warnings.addAll(tr.warnings)
                    }
                    is ApiResult.Failure -> {
                        val local = buildOfflineOnChainTokenReview(assetMint, cluster, tokRes.error.message)
                        if (local != null) {
                            decimals = local.decimals ?: 6
                            tokenProgram = if (local.tokenProgram == "token-2022") {
                                LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID
                            } else {
                                LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID
                            }
                            existingPermissions.addAll(local.existingTokenPermissions)
                            marketList.add(local.marketQuality)
                            warnings.addAll(local.warnings)
                        } else {
                            warnings.add("Unable to inspect token mint on RPC: ${tokRes.error.message}")
                        }
                    }
                }
            }

            val refPrice = marketList.firstOrNull { it.mint == assetMint }?.referencePriceUsd
            val usdValue = if (refPrice != null && parsedAmount != null && parsedAmount > BigDecimal.ZERO) {
                parsedAmount.multiply(BigDecimal.valueOf(refPrice))
                    .setScale(4, RoundingMode.HALF_UP)
                    .toDouble()
            } else {
                null
            }

            if (cluster == SolanaCluster.MAINNET_BETA) {
                warnings.add("Mainnet transaction: verify recipient address and amount carefully before signing.")
            }
            if (!memo.isNullOrBlank()) {
                warnings.add("Memo attached: $memo")
            }

            val fromAddress = _uiState.value.wallet.connectedAddress
            val displayAmount = cleanAmount.ifBlank { "Unspecified" }
            val headline = if (!label.isNullOrBlank()) {
                "$label · Send $displayAmount $symbol"
            } else {
                "Send $displayAmount $symbol"
            }
            val summary = "Direct transfer to ${cleanRecipient.take(6)}…${cleanRecipient.takeLast(4)} on ${cluster.wireName()}."

            val reviewModel = NormalizedReviewModel(
                cluster = cluster,
                multisigPda = fromAddress ?: cleanRecipient,
                vaultPda = fromAddress ?: cleanRecipient,
                proposalPda = cleanRecipient,
                transactionIndex = "0",
                category = TransactionCategory.TRANSFER,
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
                assetChanges = listOf(
                    AssetChangeItem(
                        mint = assetMint,
                        symbol = symbol,
                        decimals = decimals,
                        direction = AssetChangeDirection.OUTGOING,
                        sourceAccount = fromAddress,
                        destinationAccount = cleanRecipient,
                        requestedAmountUi = displayAmount,
                        referenceUsdValue = usdValue,
                        isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                        marketReferenceCluster = if (refPrice != null) SolanaCluster.MAINNET_BETA else null,
                        priceUnavailableReason = if (usdValue == null) GatolanaContract.PRICE_UNAVAILABLE_MESSAGE else null,
                    ),
                ),
                marketQuality = marketList,
                existingTokenPermissions = existingPermissions,
                proposalPermissionChanges = emptyList(),
                programIds = listOf(tokenProgram),
                warnings = warnings,
                isDevnetDemo = false,
                attribution = CoinGeckoAttribution(),
            )

            _uiState.update {
                it.copy(
                    activeReview = reviewModel,
                    isLoadingReview = false,
                    reviewError = null,
                )
            }
        }
    }

    fun reviewSolanaUri(uri: String) {
        when (val parsed = GateIntentParser.parse(uri)) {
            is GateTarget.SolanaPayRequest -> {
                _uiState.update {
                    it.copy(
                        activeSolanaPayRequest = parsed,
                        activeReviewKind = ActiveReviewKind.SOLANA_URI,
                        inputBannerMessage = null,
                    )
                }
                reviewDirectTransfer(
                    recipient = parsed.recipient,
                    mintOrSol = parsed.splTokenMint,
                    amount = parsed.amount.orEmpty(),
                    cluster = parsed.cluster,
                    label = parsed.label ?: "Solana Pay Request",
                    memo = parsed.memo ?: parsed.message,
                    allowEmptyAmountPreview = parsed.amount == null,
                )
                _uiState.update { it.copy(activeReviewKind = ActiveReviewKind.SOLANA_URI) }
            }
            is GateTarget.Unsupported -> {
                _uiState.update { it.copy(inputBannerMessage = parsed.reason) }
            }
            else -> {
                handleGateInput(uri, source = "SOLANA_URI")
            }
        }
    }

    /**
     * Decodes a raw base64-encoded unsigned Solana transaction (Legacy or Versioned v0)
     * locally on device via [LocalSolanaPrimitives.decodeWireTransaction], resolves any
     * Address Lookup Tables & SPL/Token-2022 mints via RPC, enriches with CoinGecko market
     * data, and opens [AppDestination.TRANSACTION_REVIEW].
     */
    fun reviewRawTransaction(
        base64Tx: String,
        cluster: SolanaCluster = _uiState.value.wallet.activeCluster,
    ) {
        val cleanBase64 = base64Tx.trim().replace(" ", "+")
        val rawBytes = decodeBase64Flexible(cleanBase64)
        if (rawBytes == null || rawBytes.isEmpty()) {
            _uiState.update { it.copy(inputBannerMessage = "Invalid base64 transaction payload.") }
            return
        }

        walletManager.resetSubmissionState()
        navigateTo(AppDestination.TRANSACTION_REVIEW)

        scope.launch(workDispatcher) {
            _uiState.update {
                it.copy(
                    activeReviewKind = ActiveReviewKind.RAW_TRANSACTION,
                    activeRawTransactionBase64 = cleanBase64,
                    directTransferDraft = null,
                    isLoadingReview = true,
                    reviewError = null,
                    activeReview = null,
                    workerReviewSnapshot = null,
                    reviewDiscrepancies = emptyList(),
                    lastSigningOutcome = null,
                )
            }

            try {
                val wire = LocalSolanaPrimitives.decodeWireTransaction(rawBytes)
                val resolvedKeys = ArrayList<String>(wire.staticAccountKeys)
                val warnings = ArrayList<String>()

                if (wire.byteLength > LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES) {
                    warnings.add("Transaction size (${wire.byteLength} bytes) exceeds 1,232-byte packet limit.")
                }

                // Resolve Versioned v0 Address Lookup Tables on-chain
                if (wire.addressTableLookups.isNotEmpty()) {
                    val altAddresses = wire.addressTableLookups.map { it.accountKey }
                    val altAccounts = runCatching {
                        rpcClient.getMultipleAccounts(cluster, altAddresses)
                    }.getOrNull()
                    if (altAccounts == null) {
                        warnings.add("Could not fetch ${altAddresses.size} Address Lookup Table(s) from RPC.")
                    } else {
                        val writableKeys = ArrayList<String>()
                        val readonlyKeys = ArrayList<String>()
                        wire.addressTableLookups.forEachIndexed { idx, lookup ->
                            val data = altAccounts.getOrNull(idx)?.data
                            if (data == null) {
                                warnings.add("ALT account ${lookup.accountKey.take(8)}… not found on $cluster.")
                            } else {
                                val tableKeys = LocalSolanaPrimitives.decodeAddressLookupTableAddresses(data)
                                lookup.writableIndexes.forEach { wIdx ->
                                    tableKeys.getOrNull(wIdx)?.let(writableKeys::add)
                                }
                                lookup.readonlyIndexes.forEach { rIdx ->
                                    tableKeys.getOrNull(rIdx)?.let(readonlyKeys::add)
                                }
                            }
                        }
                        resolvedKeys.addAll(writableKeys)
                        resolvedKeys.addAll(readonlyKeys)
                    }
                }

                val feePayer = wire.staticAccountKeys.firstOrNull().orEmpty()
                val connectedWallet = _uiState.value.wallet.connectedAddress
                if (!connectedWallet.isNullOrBlank() && feePayer.isNotBlank() && feePayer != connectedWallet) {
                    warnings.add("Fee payer (${feePayer.take(6)}…${feePayer.takeLast(4)}) differs from connected wallet.")
                }

                val assetChanges = ArrayList<AssetChangeItem>()
                val permissionChanges = ArrayList<PermissionItem>()
                val existingPermissions = ArrayList<PermissionItem>()
                val programIds = LinkedHashSet<String>()
                val mintsToInspect = LinkedHashSet<String>()

                for (ix in wire.instructions) {
                    val programId = resolvedKeys.getOrNull(ix.programIdIndex)
                        ?: ix.programId
                        ?: "UnknownProgram"
                    programIds.add(programId)
                    val ixAccounts = ix.accountIndexes.mapNotNull { resolvedKeys.getOrNull(it) }

                    when (programId) {
                        LocalSolanaPrimitives.SYSTEM_PROGRAM_ID -> {
                            if (ix.data.size >= 12 && LocalSolanaPrimitives.readU32Le(ix.data, 0) == 2u) {
                                val lamports = LocalSolanaPrimitives.readU64Le(ix.data, 4)
                                val solUi = IndependentVerificationGate.formatUnits(lamports, 9)
                                mintsToInspect.add(LocalSolanaPrimitives.WRAPPED_SOL_MINT)
                                assetChanges.add(
                                    AssetChangeItem(
                                        mint = LocalSolanaPrimitives.WRAPPED_SOL_MINT,
                                        symbol = "SOL",
                                        decimals = 9,
                                        direction = AssetChangeDirection.OUTGOING,
                                        sourceAccount = ixAccounts.getOrNull(0),
                                        destinationAccount = ixAccounts.getOrNull(1),
                                        requestedAmountUi = solUi,
                                        isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                        priceUnavailableReason = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                                    ),
                                )
                            }
                        }
                        LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
                        LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> {
                            val tag = ix.data.firstOrNull()?.toInt()?.and(0xFF)
                            when (tag) {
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
                                12 -> if (ix.data.size >= 10) {
                                    val raw = LocalSolanaPrimitives.readU64Le(ix.data, 1)
                                    val dec = ix.data[9].toInt() and 0xFF
                                    val mint = ixAccounts.getOrNull(1) ?: "unknown-spl-mint"
                                    if (GateIntentParser.isValidSolanaPublicKey(mint)) {
                                        mintsToInspect.add(mint)
                                    }
                                    assetChanges.add(
                                        AssetChangeItem(
                                            mint = mint,
                                            symbol = mint.take(6),
                                            decimals = dec,
                                            direction = AssetChangeDirection.OUTGOING,
                                            sourceAccount = ixAccounts.getOrNull(0),
                                            destinationAccount = ixAccounts.getOrNull(2),
                                            requestedAmountUi = IndependentVerificationGate.formatUnits(raw, dec),
                                            isDevnetDemoAsset = cluster == SolanaCluster.DEVNET,
                                            priceUnavailableReason = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                                        ),
                                    )
                                }
                                4, 13 -> {
                                    val delegate = ixAccounts.getOrNull(1)
                                    val mint = if (tag == 13) ixAccounts.getOrNull(2) else null
                                    if (mint != null && GateIntentParser.isValidSolanaPublicKey(mint)) {
                                        mintsToInspect.add(mint)
                                    }
                                    permissionChanges.add(
                                        PermissionItem(
                                            scope = PermissionScope.PROPOSAL_CHANGE,
                                            kind = "DELEGATE_APPROVAL",
                                            severity = RiskSeverity.CRITICAL,
                                            title = "Grants token delegate approval",
                                            detail = "Delegate: ${delegate ?: "unknown"}",
                                            mint = mint,
                                            authorityAddress = delegate,
                                        ),
                                    )
                                }
                                6 -> {
                                    val newAuthority = if (ix.data.size >= 35 && ix.data[2].toInt() == 1) {
                                        com.funkatronics.encoders.Base58.encodeToString(ix.data.copyOfRange(3, 35))
                                    } else {
                                        "revoked"
                                    }
                                    permissionChanges.add(
                                        PermissionItem(
                                            scope = PermissionScope.PROPOSAL_CHANGE,
                                            kind = "SET_AUTHORITY",
                                            severity = RiskSeverity.CRITICAL,
                                            title = "Changes account or mint authority",
                                            detail = "Target: ${ixAccounts.getOrNull(0) ?: "unknown"} -> $newAuthority",
                                            authorityAddress = newAuthority,
                                        ),
                                    )
                                }
                                9 -> {
                                    permissionChanges.add(
                                        PermissionItem(
                                            scope = PermissionScope.PROPOSAL_CHANGE,
                                            kind = "CLOSE_ACCOUNT",
                                            severity = RiskSeverity.HIGH,
                                            title = "Closes token account",
                                            detail = "Rent destination: ${ixAccounts.getOrNull(1) ?: "unknown"}",
                                        ),
                                    )
                                }
                            }
                        }
                        LocalSolanaPrimitives.COMPUTE_BUDGET_PROGRAM_ID -> Unit
                        else -> {
                            warnings.add("Calls program ${programId.take(6)}…${programId.takeLast(4)}.")
                        }
                    }
                }

                // Fetch market prices & on-chain mint permissions for referenced mints
                val marketByMint = LinkedHashMap<String, MarketQualityInfo>()
                if (mintsToInspect.isNotEmpty()) {
                    val mRes = proxyApiClient.getMarketTokens(mintsToInspect.toList())
                    if (mRes is ApiResult.Success) {
                        marketByMint.putAll(mRes.data.tokens)
                    }
                    for (mint in mintsToInspect) {
                        if (mint == LocalSolanaPrimitives.WRAPPED_SOL_MINT) continue
                        val localTok = buildOfflineOnChainTokenReview(mint, cluster, "local-check")
                        if (localTok != null) {
                            existingPermissions.addAll(localTok.existingTokenPermissions)
                        }
                    }
                }

                val enrichedAssets = assetChanges.map { asset ->
                    val market = marketByMint[asset.mint]
                    val amt = asset.requestedAmountUi.toBigDecimalOrNull()
                    val usd = if (market?.referencePriceUsd != null && amt != null) {
                        amt.multiply(BigDecimal.valueOf(market.referencePriceUsd))
                            .setScale(4, RoundingMode.HALF_UP)
                            .toDouble()
                    } else {
                        null
                    }
                    asset.copy(
                        symbol = market?.symbol?.takeIf { it.isNotBlank() } ?: asset.symbol,
                        referenceUsdValue = usd,
                        marketReferenceCluster = if (market?.referencePriceUsd != null) SolanaCluster.MAINNET_BETA else null,
                        priceUnavailableReason = if (usd == null) GatolanaContract.PRICE_UNAVAILABLE_MESSAGE else null,
                    )
                }

                val category = when {
                    permissionChanges.isNotEmpty() && enrichedAssets.isNotEmpty() -> TransactionCategory.MULTI_ACTION
                    permissionChanges.isNotEmpty() -> TransactionCategory.PERMISSION_CHANGE
                    enrichedAssets.isNotEmpty() -> TransactionCategory.TRANSFER
                    else -> TransactionCategory.UNKNOWN
                }

                val txTypeLabel = if (wire.isVersionedV0) "v0" else "legacy"
                val review = NormalizedReviewModel(
                    cluster = cluster,
                    multisigPda = feePayer.ifBlank { "unknown" },
                    vaultPda = feePayer.ifBlank { "unknown" },
                    proposalPda = feePayer.ifBlank { "unknown" },
                    transactionIndex = "0",
                    category = category,
                    headline = "Unsigned $txTypeLabel transaction (${wire.instructions.size} ix)",
                    summary = "Decoded locally on device (${wire.byteLength} bytes, ${programIds.size} program(s)).",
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
                    assetChanges = enrichedAssets,
                    marketQuality = marketByMint.values.toList(),
                    existingTokenPermissions = existingPermissions,
                    proposalPermissionChanges = permissionChanges,
                    programIds = programIds.toList(),
                    warnings = warnings,
                    isDevnetDemo = false,
                    attribution = CoinGeckoAttribution(),
                )

                _uiState.update {
                    it.copy(
                        activeReview = review,
                        isLoadingReview = false,
                        reviewError = null,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        activeReview = null,
                        isLoadingReview = false,
                        reviewError = "Failed to decode transaction bytes: ${e.message ?: "malformed wire transaction"}",
                    )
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
        if (decoded.nonTransferable) {
            existingPerms.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "NON_TRANSFERABLE",
                    severity = RiskSeverity.MEDIUM,
                    title = "Non-transferable token",
                    detail = "Tokens cannot be transferred after minting.",
                    mint = mint,
                    extensionTag = LocalSolanaPrimitives.EXT_NON_TRANSFERABLE,
                ),
            )
        }
        if (decoded.transferHookProgramId != null) {
            existingPerms.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "TRANSFER_HOOK",
                    severity = RiskSeverity.HIGH,
                    title = "Transfer hook active",
                    detail = "Hook program: ${decoded.transferHookProgramId}",
                    mint = mint,
                    authorityAddress = decoded.transferHookProgramId,
                    extensionTag = LocalSolanaPrimitives.EXT_TRANSFER_HOOK,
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
                    activeReviewKind = ActiveReviewKind.SQUADS_PROPOSAL,
                    directTransferDraft = null,
                    activeRawTransactionBase64 = null,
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

    fun submitActiveReview(host: ComponentActivity) {
        when (_uiState.value.activeReviewKind) {
            ActiveReviewKind.SQUADS_PROPOSAL -> {
                submitProposalDecision(
                    host = host,
                    action = VoteAction.APPROVE,
                    allowCombinedExecute = _uiState.value.canCombineApproveAndExecute,
                )
            }
            ActiveReviewKind.DIRECT_TRANSFER,
            ActiveReviewKind.SOLANA_URI -> {
                val draft = _uiState.value.directTransferDraft ?: return
                executeDirectTransferFromReview(host, draft)
            }
            ActiveReviewKind.RAW_TRANSACTION -> {
                val rawTx = _uiState.value.activeRawTransactionBase64 ?: return
                val review = _uiState.value.activeReview ?: return
                executeRawTransactionFromReview(host, rawTx, review)
            }
        }
    }

    fun submitProposalDecision(
        host: ComponentActivity,
        action: VoteAction,
        allowCombinedExecute: Boolean = true,
    ) {
        // Route non-Squads reviews cleanly when triggered from TransactionReviewScreen action buttons
        if (_uiState.value.activeReviewKind != ActiveReviewKind.SQUADS_PROPOSAL) {
            if (action == VoteAction.REJECT || action == VoteAction.CANCEL) {
                navigateBack()
                return
            }
            submitActiveReview(host)
            return
        }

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

    private fun executeDirectTransferFromReview(
        host: ComponentActivity,
        draft: DirectTransferDraft,
    ) {
        val review = _uiState.value.activeReview
        val symbol = review?.assetChanges?.firstOrNull()?.symbol
            ?: if (draft.isNativeSol) "SOL" else draft.mint?.take(6) ?: "TOKEN"
        scope.launch {
            val entry = historyStore.record(
                HistoryEntry(
                    cluster = draft.cluster,
                    entryType = HistoryEntryType.DEVNET_TRANSFER,
                    title = "Transfer ${draft.amount} $symbol",
                    subtitle = "To ${draft.toAddress.take(6)}…${draft.toAddress.takeLast(4)}",
                    actionTaken = "TRANSFER",
                    mint = draft.mint,
                    submissionState = SubmissionState.AWAITING_WALLET,
                    verifiedLocallyOnDevice = true,
                ),
            )

            val outcome = walletManager.buildAndSignDirectTransfer(
                host = host,
                draft = draft,
                reviewedModel = review,
            )

            historyStore.updateSubmission(
                id = entry.id,
                submissionState = outcome.submissionState,
                signature = outcome.signature,
                confirmedReceivedUi = if (outcome.submissionState == SubmissionState.CONFIRMED) {
                    "${draft.amount} $symbol"
                } else {
                    null
                },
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
        }
    }

    private fun executeRawTransactionFromReview(
        host: ComponentActivity,
        rawBase64: String,
        review: NormalizedReviewModel,
    ) {
        scope.launch {
            val entry = historyStore.record(
                HistoryEntry(
                    cluster = review.cluster,
                    entryType = HistoryEntryType.DEVNET_TRANSFER,
                    title = review.headline,
                    subtitle = review.summary,
                    actionTaken = "SIGN_RAW_TX",
                    submissionState = SubmissionState.AWAITING_WALLET,
                    verifiedLocallyOnDevice = review.verifiedLocallyOnDevice,
                ),
            )

            val outcome = walletManager.signReviewedRawTransaction(
                host = host,
                unsignedTxBase64 = rawBase64,
                reviewedModel = review,
                cluster = review.cluster,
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
            if (outcome.submissionState == SubmissionState.CONFIRMED) {
                refreshWalletExposure()
            }
        }
    }

    /**
     * Review and sign a supported Devnet SOL transfer through MWA.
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

    // -------------------------------------------------------------------------
    // Embedded Web3 Browser Firewall, Demo dApp & Browsing History Privacy
    // -------------------------------------------------------------------------

    fun toggleSaveBrowsingHistory(enabled: Boolean) {
        historyStore.setSaveBrowsingHistory(enabled)
    }

    fun clearBrowsingHistory() {
        historyStore.clearBrowsingHistory()
    }

    fun openDevnetDemoDapp(url: String = BrowserFirewallBridge.DEMO_DAPP_URL) {
        val targetUrl = url.trim().ifBlank { BrowserFirewallBridge.DEMO_DAPP_URL }
        if (_uiState.value.wallet.activeCluster != SolanaCluster.DEVNET) {
            switchCluster(SolanaCluster.DEVNET)
        }
        navigateTo(AppDestination.BROWSER)
        val analysis = LocalDomainAnalyzer.analyze(targetUrl)
        _uiState.update { current ->
            current.copy(
                browserState = current.browserState.copy(
                    currentUrl = targetUrl,
                    currentHost = analysis.normalizedHost.ifBlank { BrowserFirewallBridge.APP_ASSETS_DOMAIN },
                    domainLabel = DomainRiskLabel.KNOWN_DOMAIN,
                    suspiciousSiteSheet = null,
                    errorMessage = null,
                ),
            )
        }
    }

    fun navigateBrowserUrl(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return
        val analysis = LocalDomainAnalyzer.analyze(trimmed)
        val label = analysis.trustLabel.toBrowserLabel()
        when (analysis.classification) {
            UrlClassification.BLOCKLISTED -> {
                pendingProceedSuspiciousUrl = null
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = SuspiciousWebsiteInfo(
                                host = analysis.normalizedHost.ifBlank { trimmed },
                                url = trimmed,
                                domainLabel = DomainRiskLabel.BLOCKLISTED,
                                headline = "Blocklisted website",
                                reasons = analysis.reasons.ifEmpty { listOf(analysis.summary) },
                                matchedKnownDomain = analysis.resemblesKnownDomain,
                            ),
                            errorMessage = null,
                        ),
                    )
                }
            }
            UrlClassification.SUSPICIOUS -> {
                pendingProceedSuspiciousUrl = trimmed
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = SuspiciousWebsiteInfo(
                                host = analysis.normalizedHost.ifBlank { trimmed },
                                url = trimmed,
                                domainLabel = DomainRiskLabel.SUSPICIOUS,
                                headline = "Suspicious website",
                                reasons = analysis.reasons.ifEmpty { listOf(analysis.summary) },
                                matchedKnownDomain = analysis.resemblesKnownDomain,
                            ),
                            errorMessage = null,
                        ),
                    )
                }
            }
            UrlClassification.NORMAL,
            UrlClassification.KNOWN_DOMAIN,
            UrlClassification.TOKEN_LINK -> {
                pendingProceedSuspiciousUrl = null
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            currentUrl = trimmed,
                            currentHost = analysis.normalizedHost,
                            domainLabel = label,
                            suspiciousSiteSheet = null,
                            errorMessage = null,
                        ),
                    )
                }
            }
        }
    }

    fun onBrowserPageUrlChanged(url: String?) {
        if (url.isNullOrBlank()) return
        val analysis = LocalDomainAnalyzer.analyze(url)
        val label = if (url == BrowserFirewallBridge.DEMO_DAPP_URL) {
            DomainRiskLabel.KNOWN_DOMAIN
        } else {
            analysis.trustLabel.toBrowserLabel()
        }
        _uiState.update { current ->
            current.copy(
                browserState = current.browserState.copy(
                    currentUrl = url,
                    currentHost = analysis.normalizedHost.ifBlank { current.browserState.currentHost },
                    domainLabel = label,
                ),
            )
        }
        if (url != BrowserFirewallBridge.DEMO_DAPP_URL) {
            historyStore.recordVisitedUrl(url)
        }
    }

    fun shouldAllowBrowserNavigation(targetUrl: String): Boolean {
        if (targetUrl == allowedSuspiciousUrlOnce) {
            allowedSuspiciousUrlOnce = null
            return true
        }
        val analysis = LocalDomainAnalyzer.analyze(targetUrl)
        return when (analysis.classification) {
            UrlClassification.BLOCKLISTED -> {
                pendingProceedSuspiciousUrl = null
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = SuspiciousWebsiteInfo(
                                host = analysis.normalizedHost.ifBlank { targetUrl },
                                url = targetUrl,
                                domainLabel = DomainRiskLabel.BLOCKLISTED,
                                headline = "Blocklisted website",
                                reasons = analysis.reasons.ifEmpty { listOf(analysis.summary) },
                                matchedKnownDomain = analysis.resemblesKnownDomain,
                            ),
                        ),
                    )
                }
                false
            }
            UrlClassification.SUSPICIOUS -> {
                pendingProceedSuspiciousUrl = targetUrl
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = SuspiciousWebsiteInfo(
                                host = analysis.normalizedHost.ifBlank { targetUrl },
                                url = targetUrl,
                                domainLabel = DomainRiskLabel.SUSPICIOUS,
                                headline = "Suspicious website",
                                reasons = analysis.reasons.ifEmpty { listOf(analysis.summary) },
                                matchedKnownDomain = analysis.resemblesKnownDomain,
                            ),
                        ),
                    )
                }
                false
            }
            else -> true
        }
    }

    fun goBrowserHome() {
        pendingProceedSuspiciousUrl = null
        _uiState.update { current ->
            current.copy(
                browserState = current.browserState.copy(
                    currentUrl = null,
                    currentHost = "",
                    domainLabel = DomainRiskLabel.UNKNOWN,
                    suspiciousSiteSheet = null,
                    statusMessage = null,
                    errorMessage = null,
                ),
            )
        }
    }

    fun dismissSuspiciousSiteSheet() {
        pendingProceedSuspiciousUrl = null
        _uiState.update { current ->
            current.copy(
                browserState = current.browserState.copy(suspiciousSiteSheet = null),
            )
        }
    }

    fun proceedSuspiciousBrowserUrl() {
        val targetUrl = pendingProceedSuspiciousUrl ?: return
        pendingProceedSuspiciousUrl = null
        allowedSuspiciousUrlOnce = targetUrl
        val analysis = LocalDomainAnalyzer.analyze(targetUrl)
        _uiState.update { current ->
            current.copy(
                browserState = current.browserState.copy(
                    currentUrl = targetUrl,
                    currentHost = analysis.normalizedHost,
                    domainLabel = analysis.trustLabel.toBrowserLabel(),
                    suspiciousSiteSheet = null,
                ),
            )
        }
    }

    fun clearBrowserBanner() {
        _uiState.update { current ->
            current.copy(
                browserState = current.browserState.copy(
                    statusMessage = null,
                    errorMessage = null,
                ),
            )
        }
    }

    fun classifyHostForBrowser(host: String): DomainRiskLabel =
        if (host.equals(BrowserFirewallBridge.APP_ASSETS_DOMAIN, ignoreCase = true)) {
            DomainRiskLabel.KNOWN_DOMAIN
        } else {
            LocalDomainAnalyzer.analyze(host).trustLabel.toBrowserLabel()
        }

    fun approvePendingBrowserRequest(host: ComponentActivity) {
        scope.launch {
            val activeCluster = _uiState.value.wallet.activeCluster
            val result = browserFirewallController.approvePendingRequest(host)
            if (result is BrowserApprovalResult.Approved && !result.signature.isNullOrBlank()) {
                val hostLabel = _uiState.value.browserState.currentHost.ifBlank { "dApp" }
                historyStore.record(
                    HistoryEntry(
                        cluster = activeCluster,
                        entryType = HistoryEntryType.DEVNET_TRANSFER,
                        title = "Browser ${result.method.wireName}",
                        subtitle = hostLabel,
                        actionTaken = result.method.wireName.uppercase(),
                        signature = result.signature,
                        submissionState = SubmissionState.CONFIRMED,
                        verifiedLocallyOnDevice = true,
                    ),
                )
                refreshWalletExposure()
            }
        }
    }

    fun rejectPendingBrowserRequest() {
        browserFirewallController.rejectPendingRequest()
    }

    private fun handleBrowserControllerState(ctrl: BrowserFirewallUiState) {
        val pending = ctrl.pendingRequest
        val cluster = ctrl.activeCluster
        val connectedWallet = ctrl.connectedAddress ?: _uiState.value.wallet.connectedAddress

        if (pending == null) {
            browserImpactJob?.cancel()
            _uiState.update { current ->
                current.copy(
                    browserState = current.browserState.copy(
                        connectedWalletAddress = connectedWallet,
                        activeCluster = cluster,
                        isProcessingWallet = ctrl.isProcessingWallet,
                        statusMessage = ctrl.lastEventMessage,
                        errorMessage = ctrl.lastErrorMessage,
                        pendingConnectReview = null,
                        pendingMessageReview = null,
                        pendingTransactionImpact = null,
                    ),
                )
            }
            return
        }

        val domainAnalysis = LocalDomainAnalyzer.analyze(pending.trustedOrigin)
        val domainLabel = if (pending.trustedHost.equals(BrowserFirewallBridge.APP_ASSETS_DOMAIN, ignoreCase = true)) {
            DomainRiskLabel.KNOWN_DOMAIN
        } else {
            domainAnalysis.trustLabel.toBrowserLabel()
        }

        when (pending) {
            is PendingBrowserRequest.ConnectRequest -> {
                browserImpactJob?.cancel()
                val connectInfo = ConnectReviewInfo(
                    origin = pending.trustedOrigin,
                    host = pending.trustedHost,
                    domainLabel = domainLabel,
                    walletAddress = connectedWallet,
                    cluster = cluster,
                    reasons = domainAnalysis.reasons,
                    isProcessing = ctrl.isProcessingWallet,
                    simulationOnly = pending.simulationOnly,
                    simulationReason = pending.simulationReason,
                )
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            isProcessingWallet = ctrl.isProcessingWallet,
                            pendingConnectReview = connectInfo,
                            pendingMessageReview = null,
                            pendingTransactionImpact = null,
                        ),
                    )
                }
            }

            is PendingBrowserRequest.SignMessageRequest -> {
                browserImpactJob?.cancel()
                val msgAnalysis = MessageSafetyAnalyzer.analyze(
                    messageBytes = pending.messageBytes,
                    requestedOrigin = pending.trustedOrigin,
                )
                val msgInfo = MessageReviewInfo(
                    origin = pending.trustedOrigin,
                    host = pending.trustedHost,
                    domainLabel = domainLabel,
                    isSignIn = msgAnalysis.siws != null,
                    claimedDomain = msgAnalysis.siws?.domain,
                    domainMismatch = msgAnalysis.isDomainMismatch,
                    isBlindBinaryPayload = msgAnalysis.isBlindSigningRisk,
                    displayEncoding = pending.displayEncoding,
                    messagePreview = msgAnalysis.displayText,
                    statement = msgAnalysis.siws?.statement,
                    uri = msgAnalysis.siws?.uri,
                    nonce = msgAnalysis.siws?.nonce,
                    issuedAt = msgAnalysis.siws?.issuedAt,
                    warnings = msgAnalysis.warnings.map { "${it.title}: ${it.detail}" },
                    cluster = cluster,
                    isProcessing = ctrl.isProcessingWallet,
                    simulationOnly = pending.simulationOnly,
                    simulationReason = pending.simulationReason,
                )
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            isProcessingWallet = ctrl.isProcessingWallet,
                            pendingConnectReview = null,
                            pendingMessageReview = msgInfo,
                            pendingTransactionImpact = null,
                        ),
                    )
                }
            }

            is PendingBrowserRequest.SignInRequest -> {
                browserImpactJob?.cancel()
                val domainMismatch = !pending.domain.equals(pending.trustedHost, ignoreCase = true)
                val warnings = buildList {
                    if (domainMismatch) {
                        add("Claimed SIWS domain (${pending.domain}) does not match active page host (${pending.trustedHost}).")
                    }
                    addAll(domainAnalysis.reasons)
                }
                val msgInfo = MessageReviewInfo(
                    origin = pending.trustedOrigin,
                    host = pending.trustedHost,
                    domainLabel = domainLabel,
                    isSignIn = true,
                    claimedDomain = pending.domain,
                    domainMismatch = domainMismatch,
                    isBlindBinaryPayload = false,
                    messagePreview = pending.statement ?: "Sign in to ${pending.domain}",
                    statement = pending.statement,
                    uri = pending.uri,
                    nonce = pending.nonce,
                    issuedAt = pending.issuedAt,
                    warnings = warnings,
                    cluster = cluster,
                    isProcessing = ctrl.isProcessingWallet,
                    simulationOnly = pending.simulationOnly,
                    simulationReason = pending.simulationReason,
                )
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            isProcessingWallet = ctrl.isProcessingWallet,
                            pendingConnectReview = null,
                            pendingMessageReview = msgInfo,
                            pendingTransactionImpact = null,
                        ),
                    )
                }
            }

            is PendingBrowserRequest.SignTransactionRequest -> {
                val initial = buildBrowserTransactionImpact(
                    request = pending,
                    domainLabel = domainLabel,
                    cluster = cluster,
                    isProcessing = ctrl.isProcessingWallet,
                    marketByMint = emptyMap(),
                )
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            isProcessingWallet = ctrl.isProcessingWallet,
                            pendingConnectReview = null,
                            pendingMessageReview = null,
                            pendingTransactionImpact = initial,
                        ),
                    )
                }
                browserImpactJob?.cancel()
                browserImpactJob = scope.launch(workDispatcher) {
                    val mints = initial.sendItems.mapNotNull { it.mint }.distinct()
                    if (mints.isEmpty()) return@launch
                    val mRes = proxyApiClient.getMarketTokens(mints)
                    if (mRes is ApiResult.Success) {
                        val enriched = buildBrowserTransactionImpact(
                            request = pending,
                            domainLabel = domainLabel,
                            cluster = cluster,
                            isProcessing = browserFirewallController.uiState.value.isProcessingWallet,
                            marketByMint = mRes.data.tokens,
                        )
                        _uiState.update { current ->
                            if (browserFirewallController.uiState.value.pendingRequest?.requestId == pending.requestId) {
                                current.copy(
                                    browserState = current.browserState.copy(pendingTransactionImpact = enriched),
                                )
                            } else {
                                current
                            }
                        }
                    }
                }
            }
        }
    }

    private fun buildBrowserTransactionImpact(
        request: PendingBrowserRequest.SignTransactionRequest,
        domainLabel: DomainRiskLabel,
        cluster: SolanaCluster,
        isProcessing: Boolean,
        marketByMint: Map<String, MarketQualityInfo>,
    ): TransactionImpactInfo {
        val sendItems = ArrayList<EconomicImpactLine>()
        val permissionChanges = ArrayList<PermissionItem>()
        val warnings = ArrayList<String>()
        val techLines = ArrayList<String>()
        var delegateAddress: String? = null
        var exposureScopeLabel: String? = null
        var poisoningInfo: AddressPoisoningInfo? = null

        val knownAddresses = buildList {
            _uiState.value.wallet.connectedAddress?.let(::add)
            _uiState.value.history.mapNotNull { it.multisigPda }.forEach(::add)
        }.distinct()

        techLines.add("RPC method: ${request.method.wireName}")
        techLines.add("Transactions: ${request.unsignedTransactions.size} (${request.unsignedTransactions.sumOf { it.size }} bytes)")

        for (txBytes in request.unsignedTransactions) {
            val wire = runCatching { LocalSolanaPrimitives.decodeWireTransaction(txBytes) }.getOrNull()
            if (wire == null) {
                warnings.add("Unable to decode wire transaction bytes locally.")
                continue
            }
            val keys = wire.staticAccountKeys
            for (ix in wire.instructions) {
                val programId = keys.getOrNull(ix.programIdIndex) ?: ix.programId ?: "UnknownProgram"
                val ixAccounts = ix.accountIndexes.mapNotNull { keys.getOrNull(it) }
                when (programId) {
                    LocalSolanaPrimitives.SYSTEM_PROGRAM_ID -> {
                        if (ix.data.size >= 12 && LocalSolanaPrimitives.readU32Le(ix.data, 0) == 2u) {
                            val lamports = LocalSolanaPrimitives.readU64Le(ix.data, 4)
                            val solUi = IndependentVerificationGate.formatUnits(lamports, 9)
                            val price = marketByMint[LocalSolanaPrimitives.WRAPPED_SOL_MINT]?.referencePriceUsd
                            val usd = price?.let { p ->
                                solUi.toDoubleOrNull()?.times(p)
                            }
                            sendItems.add(
                                EconomicImpactLine(
                                    symbol = "SOL",
                                    amountUi = solUi,
                                    usdValue = usd,
                                    mint = LocalSolanaPrimitives.WRAPPED_SOL_MINT,
                                    isOutgoing = true,
                                ),
                            )
                            val dest = ixAccounts.getOrNull(1)
                            if (dest != null && knownAddresses.isNotEmpty()) {
                                val addrCheck = AddressSafetyAnalyzer.analyze(dest, knownAddresses)
                                if (addrCheck.isPoisoningSuspected) {
                                    val firstMatch = addrCheck.poisoningMatches.firstOrNull()
                                    if (firstMatch != null) {
                                        poisoningInfo = AddressPoisoningInfo(
                                            suspiciousAddress = dest,
                                            matchedKnownAddress = firstMatch.matchedAddress,
                                            matchedPrefixChars = firstMatch.matchedPrefix.length,
                                            matchedSuffixChars = firstMatch.matchedSuffix.length,
                                            detail = firstMatch.explanation,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
                    LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> {
                        val tag = ix.data.firstOrNull()?.toInt()?.and(0xFF)
                        when (tag) {
                            4, 13 -> {
                                val delegate = ixAccounts.getOrNull(1)
                                val mint = if (tag == 13) ixAccounts.getOrNull(2) else null
                                val rawAmount = if (ix.data.size >= 9) LocalSolanaPrimitives.readU64Le(ix.data, 1) else 0UL
                                val isUnlimited = rawAmount == ULong.MAX_VALUE
                                delegateAddress = delegate
                                exposureScopeLabel = if (isUnlimited) "Unlimited SPL delegate approval" else "SPL delegate approval"
                                permissionChanges.add(
                                    PermissionItem(
                                        scope = PermissionScope.PROPOSAL_CHANGE,
                                        kind = "DELEGATE_APPROVAL",
                                        severity = RiskSeverity.CRITICAL,
                                        title = if (isUnlimited) "Unlimited token delegate approval" else "Token delegate approval",
                                        detail = "Delegate: ${delegate ?: "unknown"}",
                                        mint = mint,
                                        authorityAddress = delegate,
                                    ),
                                )
                            }
                            6 -> {
                                permissionChanges.add(
                                    PermissionItem(
                                        scope = PermissionScope.PROPOSAL_CHANGE,
                                        kind = "SET_AUTHORITY",
                                        severity = RiskSeverity.CRITICAL,
                                        title = "Changes account or mint authority",
                                        detail = "Target: ${ixAccounts.getOrNull(0) ?: "unknown"}",
                                    ),
                                )
                            }
                            9 -> {
                                permissionChanges.add(
                                    PermissionItem(
                                        scope = PermissionScope.PROPOSAL_CHANGE,
                                        kind = "CLOSE_ACCOUNT",
                                        severity = RiskSeverity.HIGH,
                                        title = "Closes token account",
                                        detail = "Rent destination: ${ixAccounts.getOrNull(1) ?: "unknown"}",
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

        val totalSendUsd = sendItems.mapNotNull { it.usdValue }.takeIf { it.isNotEmpty() }?.sum()

        return TransactionImpactInfo(
            origin = request.trustedOrigin,
            host = request.trustedHost,
            domainLabel = domainLabel,
            cluster = cluster,
            title = if (request.broadcastAndConfirm) "Sign & send transaction" else "Sign transaction",
            isBatch = request.isBatch,
            transactionCount = request.unsignedTransactions.size,
            sendItems = sendItems,
            estimatedValueChangeUsd = totalSendUsd?.let { -it },
            exposureScopeLabel = exposureScopeLabel,
            delegateAddress = delegateAddress,
            addressPoisoning = poisoningInfo,
            permissionChanges = permissionChanges,
            warnings = warnings,
            technicalDetailsLines = techLines,
            attribution = CoinGeckoAttribution(),
            dataTier = _uiState.value.workerHealth?.marketDataTier,
            isProcessing = isProcessing,
            simulationOnly = request.simulationOnly,
            simulationReason = request.simulationReason,
        )
    }

    // -------------------------------------------------------------------------
    // Wallet Exposure Scanner & SPL Revoke Flow (Pillar 4)
    // -------------------------------------------------------------------------

    private data class ParsedExposureTokenAccount(
        val accountAddress: String,
        val isToken2022: Boolean,
        val mint: String,
        val amount: ULong,
        val delegate: String?,
        val delegatedAmount: ULong,
    )

    fun refreshWalletExposure() {
        val walletAddress = _uiState.value.wallet.connectedAddress?.takeIf { it.isNotBlank() }
        val cluster = _uiState.value.wallet.activeCluster
        if (walletAddress == null) {
            _uiState.update {
                it.copy(
                    walletExposure = WalletExposureUiState(
                        isWalletConnected = false,
                        cluster = cluster,
                    ),
                )
            }
            return
        }

        exposureScanJob?.cancel()
        exposureScanJob = scope.launch(workDispatcher) {
            _uiState.update { current ->
                current.copy(
                    walletExposure = current.walletExposure.copy(
                        isWalletConnected = true,
                        isLoading = true,
                        cluster = cluster,
                        errorMessage = null,
                    ),
                )
            }

            try {
                val solLamports = runCatching { rpcClient.getBalanceLamports(cluster, walletAddress) }.getOrDefault(0L)
                val tokenAccounts = rpcClient.getAllOwnerTokenAccounts(cluster, walletAddress)

                val parsed = tokenAccounts.mapNotNull { acc ->
                    val data = acc.data
                    if (data.size < 165) return@mapNotNull null
                    val mint = Base58.encodeToString(data.copyOfRange(0, 32))
                    val amount = LocalSolanaPrimitives.readU64Le(data, 64)
                    val delegateOpt = LocalSolanaPrimitives.readU32Le(data, 72)
                    val hasDelegate = delegateOpt == 1u
                    val delegate = if (hasDelegate) Base58.encodeToString(data.copyOfRange(76, 108)) else null
                    val delegatedAmount = if (hasDelegate) LocalSolanaPrimitives.readU64Le(data, 121) else 0UL
                    ParsedExposureTokenAccount(
                        accountAddress = acc.address,
                        isToken2022 = acc.owner == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID,
                        mint = mint,
                        amount = amount,
                        delegate = delegate,
                        delegatedAmount = delegatedAmount,
                    )
                }

                val distinctMints = parsed.map { it.mint }.distinct()
                val decodedMints = HashMap<String, LocalSolanaPrimitives.DecodedTokenMint>()
                for (chunk in distinctMints.chunked(100)) {
                    val infos = runCatching { rpcClient.getMultipleAccounts(cluster, chunk) }.getOrNull().orEmpty()
                    chunk.forEachIndexed { idx, mintAddr ->
                        val mintBytes = infos.getOrNull(idx)?.data ?: return@forEachIndexed
                        runCatching { LocalSolanaPrimitives.decodeTokenMint(mintBytes) }.getOrNull()?.let {
                            decodedMints[mintAddr] = it
                        }
                    }
                }

                val marketByMint = HashMap<String, MarketQualityInfo>()
                val mintsToPrice = (listOf(LocalSolanaPrimitives.WRAPPED_SOL_MINT) + distinctMints).distinct()
                for (chunk in mintsToPrice.chunked(ProxyApiClient.MAX_MARKET_BATCH_SIZE)) {
                    val res = proxyApiClient.getMarketTokens(chunk)
                    if (res is ApiResult.Success) {
                        marketByMint.putAll(res.data.tokens)
                    }
                }

                var portfolioSum = 0.0
                var hasAnyPricedHolding = false
                var hasUnpricedHolding = false
                var exposedSum = 0.0
                var hasAnyPricedExposure = false
                var activeDelegateCount = 0
                var permanentDelegateCount = 0

                if (solLamports > 0L) {
                    val solPrice = marketByMint[LocalSolanaPrimitives.WRAPPED_SOL_MINT]?.referencePriceUsd
                    if (solPrice != null && solPrice > 0.0) {
                        portfolioSum += (solLamports.toDouble() / 1_000_000_000.0) * solPrice
                        hasAnyPricedHolding = true
                    } else {
                        hasUnpricedHolding = true
                    }
                }

                val rows = parsed.map { acc ->
                    val mintInfo = decodedMints[acc.mint]
                    val decimals = mintInfo?.decimals ?: 6
                    val market = marketByMint[acc.mint]
                    val priceUsd = market?.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
                    val symbol = market?.symbol?.takeIf { it.isNotBlank() } ?: acc.mint.take(6)

                    val balanceUi = IndependentVerificationGate.formatUnits(acc.amount, decimals)
                    val balanceNumeric = balanceUi.toDoubleOrNull() ?: 0.0
                    val balanceUsd = if (priceUsd != null) balanceNumeric * priceUsd else null
                    if (acc.amount > 0UL) {
                        if (balanceUsd != null) {
                            portfolioSum += balanceUsd
                            hasAnyPricedHolding = true
                        } else {
                            hasUnpricedHolding = true
                        }
                    }

                    val hasActiveSplDelegate = acc.delegate != null && acc.delegatedAmount > 0UL
                    val permDelegate = mintInfo?.permanentDelegate
                    val hasPermDelegate = !permDelegate.isNullOrBlank()
                    val isUnlimited = hasActiveSplDelegate && acc.delegatedAmount == ULong.MAX_VALUE

                    if (hasActiveSplDelegate) activeDelegateCount++
                    if (hasPermDelegate) permanentDelegateCount++

                    val splExposedRaw = if (hasActiveSplDelegate) {
                        if (acc.delegatedAmount < acc.amount) acc.delegatedAmount else acc.amount
                    } else {
                        0UL
                    }
                    val effectiveExposedRaw = if (hasPermDelegate) {
                        if (acc.amount > splExposedRaw) acc.amount else splExposedRaw
                    } else {
                        splExposedRaw
                    }

                    val exposedUi = IndependentVerificationGate.formatUnits(effectiveExposedRaw, decimals)
                    val exposedUsd = if (priceUsd != null && effectiveExposedRaw > 0UL) {
                        (exposedUi.toDoubleOrNull() ?: 0.0) * priceUsd
                    } else {
                        null
                    }
                    if (exposedUsd != null && exposedUsd > 0.0) {
                        exposedSum += exposedUsd
                        hasAnyPricedExposure = true
                    }

                    val delegatedAmountUi = when {
                        !hasActiveSplDelegate -> null
                        isUnlimited -> "Unlimited"
                        else -> IndependentVerificationGate.formatUnits(acc.delegatedAmount, decimals)
                    }

                    ExposedTokenRowUi(
                        tokenAccount = acc.accountAddress,
                        mint = acc.mint,
                        symbol = symbol,
                        balanceUi = balanceUi,
                        balanceUsd = balanceUsd,
                        exposedUsd = exposedUsd,
                        isUnlimitedDelegate = isUnlimited,
                        delegateAddress = if (hasActiveSplDelegate) acc.delegate else null,
                        delegatedAmountUi = delegatedAmountUi,
                        hasPermanentDelegate = hasPermDelegate,
                        permanentDelegateAddress = permDelegate,
                        isToken2022 = acc.isToken2022,
                        canRevoke = hasActiveSplDelegate,
                    )
                }.sortedWith(
                    compareByDescending<ExposedTokenRowUi> { it.hasActiveDelegate }
                        .thenByDescending { it.hasPermanentDelegate }
                        .thenByDescending { it.exposedUsd ?: -1.0 }
                        .thenByDescending { it.balanceUsd ?: -1.0 },
                )

                val hasRisk = activeDelegateCount > 0 || permanentDelegateCount > 0
                _uiState.update { current ->
                    current.copy(
                        walletExposure = WalletExposureUiState(
                            isWalletConnected = true,
                            isLoading = false,
                            cluster = cluster,
                            portfolioUsd = if (hasAnyPricedHolding) portfolioSum else null,
                            hasUnpricedAssets = hasUnpricedHolding,
                            activeDelegateCount = activeDelegateCount,
                            permanentDelegateCount = permanentDelegateCount,
                            balanceExposedUsd = when {
                                !hasRisk -> 0.0
                                hasAnyPricedExposure -> exposedSum
                                else -> null
                            },
                            tokenRows = rows,
                            errorMessage = null,
                            attribution = CoinGeckoAttribution(),
                            dataTier = current.workerHealth?.marketDataTier,
                        ),
                    )
                }
            } catch (e: Exception) {
                _uiState.update { current ->
                    current.copy(
                        walletExposure = current.walletExposure.copy(
                            isWalletConnected = true,
                            isLoading = false,
                            errorMessage = "Wallet scan unavailable: ${e.message ?: "RPC error"}",
                        ),
                    )
                }
            }
        }
    }

    fun revokeDelegatedToken(row: ExposedTokenRowUi) {
        val owner = _uiState.value.wallet.connectedAddress?.takeIf { it.isNotBlank() }
        if (owner == null) {
            _uiState.update { it.copy(inputBannerMessage = "Connect your wallet before revoking a delegate.") }
            return
        }
        if (!row.canRevoke || row.delegateAddress.isNullOrBlank()) {
            _uiState.update {
                it.copy(
                    inputBannerMessage = "Token-2022 permanent delegates are mint-level and cannot be revoked via SPL Revoke.",
                )
            }
            return
        }

        val cluster = _uiState.value.wallet.activeCluster
        val tokenProgramId = if (row.isToken2022) {
            LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID
        } else {
            LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID
        }

        scope.launch(workDispatcher) {
            _uiState.update { current ->
                current.copy(
                    walletExposure = current.walletExposure.copy(
                        tokenRows = current.walletExposure.tokenRows.map {
                            if (it.tokenAccount == row.tokenAccount) it.copy(isRevoking = true) else it
                        },
                    ),
                )
            }

            try {
                val blockhash = rpcClient.getLatestBlockhash(cluster).blockhash
                val built = SplRevokeInstructionBuilder.build(
                    cluster = cluster,
                    tokenAccount = row.tokenAccount,
                    owner = owner,
                    recentBlockhash = blockhash,
                    tokenProgramId = tokenProgramId,
                    mint = row.mint,
                    tokenSymbol = row.symbol,
                    revokedDelegate = row.delegateAddress,
                    exposedAmountUi = row.delegatedAmountUi ?: row.balanceUi,
                    balanceExposedUsd = row.exposedUsd,
                )
                walletManager.resetSubmissionState()
                _uiState.update { current ->
                    current.copy(
                        activeReviewKind = ActiveReviewKind.RAW_TRANSACTION,
                        activeRawTransactionBase64 = built.unsignedTransactionBase64,
                        directTransferDraft = null,
                        activeReview = built.reviewModel,
                        workerReviewSnapshot = null,
                        reviewDiscrepancies = emptyList(),
                        isLoadingReview = false,
                        reviewError = null,
                        lastSigningOutcome = null,
                        walletExposure = current.walletExposure.copy(
                            tokenRows = current.walletExposure.tokenRows.map {
                                if (it.tokenAccount == row.tokenAccount) it.copy(isRevoking = false) else it
                            },
                        ),
                    )
                }
                navigateTo(AppDestination.TRANSACTION_REVIEW)
            } catch (e: Exception) {
                _uiState.update { current ->
                    current.copy(
                        inputBannerMessage = "Could not build revoke transaction: ${e.message ?: "RPC error"}",
                        walletExposure = current.walletExposure.copy(
                            tokenRows = current.walletExposure.tokenRows.map {
                                if (it.tokenAccount == row.tokenAccount) it.copy(isRevoking = false) else it
                            },
                        ),
                    )
                }
            }
        }
    }

    private fun toRecentBrowsingSite(url: String): RecentBrowsingSite {
        val analysis = LocalDomainAnalyzer.analyze(url)
        return RecentBrowsingSite(
            host = analysis.normalizedHost.ifBlank { url },
            url = url,
            domainLabel = analysis.trustLabel.toBrowserLabel(),
        )
    }

    private fun DomainTrustLabel.toBrowserLabel(): DomainRiskLabel = when (this) {
        DomainTrustLabel.KNOWN_DOMAIN -> DomainRiskLabel.KNOWN_DOMAIN
        DomainTrustLabel.UNKNOWN -> DomainRiskLabel.UNKNOWN
        DomainTrustLabel.SUSPICIOUS -> DomainRiskLabel.SUSPICIOUS
        DomainTrustLabel.BLOCKLISTED -> DomainRiskLabel.BLOCKLISTED
    }

    // -------------------------------------------------------------------------
    // Internal Parsing & Device Discovery Helpers
    // -------------------------------------------------------------------------

    private data class PoolUrlTarget(
        val dex: String,
        val pool: String,
        val originalUrl: String,
    )

    private fun parseReviewTxUri(raw: String): Pair<String, SolanaCluster>? {
        val uriMatch = Regex("""(?:gatolana://review-tx[^\s"'<>]*|https?://[^\s"'<>]+/review\?[^\s"'<>]+)""", RegexOption.IGNORE_CASE)
            .find(raw)?.value ?: return null
        val uri = runCatching { URI(uriMatch) }.getOrNull() ?: return null
        val params = parseQueryParams(uri.rawQuery)
        val tx = params["tx"] ?: params["transaction"] ?: return null
        if (tx.isBlank()) return null
        val cluster = GateIntentParser.parseCluster(params["cluster"], default = _uiState.value.wallet.activeCluster)
        return tx to cluster
    }

    private fun parsePoolUrlTarget(raw: String): PoolUrlTarget? {
        val urlStr = extractFirstHttpUrl(raw) ?: return null
        val uri = runCatching { URI(urlStr) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.").orEmpty()
        val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotBlank() }

        return when {
            host == "dexscreener.com" && segments.size >= 2 && segments[0].equals("solana", ignoreCase = true) -> {
                PoolUrlTarget(dex = "dexscreener", pool = segments[1], originalUrl = urlStr)
            }
            host == "geckoterminal.com" && segments.size >= 3 &&
                segments[0].equals("solana", ignoreCase = true) &&
                segments[1].equals("pools", ignoreCase = true) -> {
                PoolUrlTarget(dex = "geckoterminal", pool = segments[2], originalUrl = urlStr)
            }
            else -> null
        }
    }

    private fun parseDirectTokenPlatformUrl(raw: String): Pair<String, String>? {
        val urlStr = extractFirstHttpUrl(raw) ?: return null
        val uri = runCatching { URI(urlStr) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.").orEmpty()
        val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotBlank() }

        val mintCandidate: String? = when (host) {
            "pump.fun" -> if (segments.size >= 2 && segments[0].equals("coin", ignoreCase = true)) segments[1] else null
            "solscan.io" -> if (segments.size >= 2 && segments[0].equals("token", ignoreCase = true)) segments[1] else null
            "birdeye.so" -> if (segments.size >= 2 && segments[0].equals("token", ignoreCase = true)) segments[1] else null
            "geckoterminal.com" -> if (segments.size >= 3 &&
                segments[0].equals("solana", ignoreCase = true) &&
                segments[1].equals("tokens", ignoreCase = true)
            ) {
                segments[2]
            } else {
                null
            }
            "jup.ag" -> when {
                segments.size >= 2 && segments[0].equals("tokens", ignoreCase = true) -> segments[1]
                segments.size >= 2 && segments[0].equals("swap", ignoreCase = true) -> {
                    val parts = segments[1].split('-')
                    parts.lastOrNull {
                        it != LocalSolanaPrimitives.WRAPPED_SOL_MINT && GateIntentParser.isValidSolanaPublicKey(it)
                    } ?: parts.lastOrNull { GateIntentParser.isValidSolanaPublicKey(it) }
                }
                else -> null
            }
            else -> null
        }

        val cleanMint = mintCandidate?.takeIf { GateIntentParser.isValidSolanaPublicKey(it) } ?: return null
        return cleanMint to urlStr
    }

    private fun extractFirstHttpUrl(raw: String): String? =
        Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE).find(raw)?.value

    private fun extractFirstBase58Key(raw: String): String? =
        Regex("""(?<![1-9A-HJ-NP-Za-km-z])[1-9A-HJ-NP-Za-km-z]{32,44}(?![1-9A-HJ-NP-Za-km-z])""")
            .findAll(raw)
            .map { it.value }
            .firstOrNull { GateIntentParser.isValidSolanaPublicKey(it) }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
            val key = runCatching { URLDecoder.decode(rawKey, Charsets.UTF_8.name()) }.getOrDefault(rawKey)
            val value = runCatching { URLDecoder.decode(rawVal, Charsets.UTF_8.name()) }.getOrDefault(rawVal)
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    private fun decodeBase64Flexible(raw: String): ByteArray? {
        val compact = raw.filterNot { it.isWhitespace() }
        if (compact.isEmpty()) return null
        return runCatching { Base64.getDecoder().decode(compact) }.getOrNull()
            ?: runCatching { Base64.getUrlDecoder().decode(compact) }.getOrNull()
    }

    private fun buildWalletSummary(
        wallet: WalletSessionState,
        installedWallets: List<InstalledWalletInfo>,
    ): WalletConnectionSummary {
        val effectiveInstalled = if (wallet.detectedWallets.isNotEmpty()) {
            wallet.detectedWallets.map { it.toInstalledWalletInfo() }
        } else {
            installedWallets
        }
        val detected = effectiveInstalled.map {
            app.gatolana.mobile.wallet.DetectedWalletInfo(
                packageName = it.packageName,
                displayName = it.displayName,
            )
        }
        val inferredName = wallet.walletName?.takeIf { it.isNotBlank() }
            ?: WalletRegistry.resolveWalletDisplayName(
                walletUriBase = wallet.walletUriBase,
                accountLabel = wallet.accountLabel,
                detectedWallets = detected,
            )
        return WalletConnectionSummary(
            walletName = inferredName,
            address = wallet.connectedAddress,
            cluster = wallet.activeCluster,
            capabilities = wallet.capabilities.toSummary(),
            installedWallets = effectiveInstalled,
            walletUriBase = wallet.walletUriBase,
        )
    }

    companion object {
        fun queryLinkReviewStatus(context: Context): LinkReviewStatus {
            val supported = GatolanaContract.SUPPORTED_LINK_REVIEW_DOMAINS
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                return LinkReviewStatus(
                    verifiedDomains = emptyList(),
                    unverifiedDomains = supported,
                )
            }
            return runCatching {
                val manager = context.getSystemService(DomainVerificationManager::class.java)
                val userState = manager?.getDomainVerificationUserState(context.packageName)
                val hostMap = userState?.hostToStateMap.orEmpty()
                val verified = ArrayList<String>()
                val unverified = ArrayList<String>()
                for (domain in supported) {
                    val state = hostMap[domain] ?: hostMap["www.$domain"]
                    val approved = state == DomainVerificationUserState.DOMAIN_STATE_VERIFIED ||
                        state == DomainVerificationUserState.DOMAIN_STATE_SELECTED
                    if (approved) verified.add(domain) else unverified.add(domain)
                }
                LinkReviewStatus(
                    verifiedDomains = verified,
                    unverifiedDomains = unverified,
                )
            }.getOrElse {
                LinkReviewStatus(
                    verifiedDomains = emptyList(),
                    unverifiedDomains = supported,
                )
            }
        }

        fun discoverInstalledMwaWallets(context: Context): List<InstalledWalletInfo> =
            WalletRegistry.queryInstalledMwaHandlers(context).map { it.toInstalledWalletInfo() }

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
                        applicationContext = application.applicationContext,
                    ) as T
                }
            }
    }
}
