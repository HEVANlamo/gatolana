package app.gatolana.mobile.data

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import app.gatolana.mobile.browser.DefaultBrowserManager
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
import app.gatolana.mobile.security.RouteDestination
import app.gatolana.mobile.security.RoutedUrlDecision
import app.gatolana.mobile.security.TokenBalanceContext
import app.gatolana.mobile.security.TransactionEconomicImpactAnalyzer
import app.gatolana.mobile.security.UnifiedUrlRouter
import app.gatolana.mobile.security.UrlClassification
import app.gatolana.mobile.security.WalletExposureScanner
import app.gatolana.mobile.solana.review.ResolvedAccountKey
import app.gatolana.mobile.solana.review.ResolvedInstruction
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
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class AppDestination {
    BROWSER,
    SCAN,
    HOME_SCAN,
    CONFIRMATION_HISTORY,
    WALLET,
    SETTINGS,
    DEMO_SCENARIOS,
    TRANSACTION_REVIEW,
    TECHNICAL_DETAILS,
}

enum class ActiveReviewKind {
    SQUADS_PROPOSAL,
    DIRECT_TRANSFER,
    SOLANA_URI,
    RAW_TRANSACTION,
}

data class AppUiState(
    val currentDestination: AppDestination = AppDestination.BROWSER,
    val wallet: WalletSessionState = WalletSessionState(),
    val walletSummary: WalletConnectionSummary = WalletConnectionSummary(),
    val linkReviewStatus: LinkReviewStatus = LinkReviewStatus(),
    val isDefaultBrowser: Boolean = false,
    val dismissedDefaultBrowserBanner: Boolean = false,
    val devnetTestModeEnabled: Boolean = false,
    val submissionState: SubmissionState = SubmissionState.IDLE,
    val workerHealth: HealthResponse? = null,
    val seekerVerification: SeekerVerifyResponse? = null,
    val sgtStatus: SgtVerificationStatus? = null,
    val isLoadingSgt: Boolean = false,
    val sgtErrorMessage: String? = null,
    val skrBalanceUi: String? = null,
    val skrUsdValue: Double? = null,
    val connectedWebsites: List<String> = emptyList(),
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
    val approvedTokenDecisionKey: String? = null,
    val scanSuspiciousSiteSheet: SuspiciousWebsiteInfo? = null,
    val scanUnsupportedInputError: String? = null,
    val directTransferDraft: DirectTransferDraft? = null,
    val activeRawTransactionBase64: String? = null,
    val activeSolanaPayRequest: GateTarget.SolanaPayRequest? = null,
    val lastSigningOutcome: SigningOutcome? = null,
    val history: List<HistoryEntry> = emptyList(),
    val saveBrowsingHistory: Boolean = true,
    val recentBrowsingUrls: List<String> = emptyList(),
    val browserState: ProtectedBrowserUiState = ProtectedBrowserUiState(),
    val browserNavigationNonce: Long = 0L,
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
    private val walletExposureScanner by lazy { WalletExposureScanner(rpcClient, proxyApiClient) }

    private val backStack = ArrayDeque<AppDestination>()
    private val _uiState = MutableStateFlow(
        AppUiState(
            wallet = walletManager.walletState.value,
            walletSummary = buildWalletSummary(walletManager.walletState.value, emptyList()),
            dismissedDefaultBrowserBanner = historyStore.dismissedDefaultBrowserBanner.value,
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

    private data class BrowserNavTracker(
        val navigationEpoch: Long = 0L,
        val navigationEpochAtMs: Long = 0L,
        val pendingOutgoingUrl: String? = null,
        val pendingTargetUrl: String? = null,
        val pendingTargetConfirmedStarted: Boolean = false,
        val hasCommittedCurrentPage: Boolean = false,
        val returnedHomeFromBrowser: Boolean = false,
        val allowedSuspiciousHost: String? = null,
        val pendingProceedSuspiciousUrl: String? = null,
        val pendingProceedScanSuspiciousUrl: String? = null,
        val pendingTokenContinueUrl: String? = null,
        val approvedTokenDecisionKeys: Set<String> = emptySet(),
        val approvedDecisionCommitted: Boolean = false,
        val lastDismissedDecisionKey: String? = null,
        val lastDismissedAtMs: Long = 0L,
        val lastRecordedHistoryUrl: String? = null,
    )

    private var demoPollJob: Job? = null
    private var tokenInspectJob: Job? = null
    private val tokenInspectGeneration = AtomicLong(0L)
    private val tokenSheetSessionCounter = AtomicLong(0L)
    private var exposureScanJob: Job? = null
    private val exposureScanGeneration = AtomicLong(0L)
    private var sgtVerifyJob: Job? = null
    private val sgtVerifyGeneration = AtomicLong(0L)
    private var browserImpactJob: Job? = null
    private val browserNavLock = Any()
    private var navTracker = BrowserNavTracker()
    @Volatile
    private var lastExposureScanKey: Pair<String, SolanaCluster>? = null
    @Volatile
    private var pendingExposureScanKey: Pair<String, SolanaCluster>? = null
    private val lastExposureNetworkFailureAtMs = ConcurrentHashMap<Pair<String, SolanaCluster>, Long>()
    @Volatile
    private var lastSgtWalletAddress: String? = null
    @Volatile
    private var dismissedWalletErrorMessage: String? = null
    @Volatile
    private var dismissedControllerErrorMessage: String? = null
    @Volatile
    private var dismissedControllerEventMessage: String? = null
    private var lastRequestedVoteAction: Pair<VoteAction, Boolean>? = null

    init {
        browserFirewallController.setSpaRouteCandidateListener(::onBrowserSpaRouteCandidate)
        walletManager.walletState
            .onEach { wallet ->
                browserFirewallController.syncWalletSession()
                if (wallet.isConnecting || wallet.lastError.isNullOrBlank()) {
                    dismissedWalletErrorMessage = null
                }
                val effectiveWallet = if (!wallet.lastError.isNullOrBlank() &&
                    wallet.lastError == dismissedWalletErrorMessage
                ) {
                    wallet.copy(lastError = null)
                } else {
                    wallet
                }
                val connectedAddr = effectiveWallet.connectedAddress?.takeIf { it.isNotBlank() }
                _uiState.update { current ->
                    val prevAddr = current.wallet.connectedAddress?.takeIf { it.isNotBlank() }
                    val prevCluster = current.wallet.activeCluster
                    val walletIdentityChanged = prevAddr != connectedAddr ||
                        prevCluster != effectiveWallet.activeCluster
                    val nextExposure = when {
                        connectedAddr == null -> WalletExposureUiState(
                            isWalletConnected = false,
                            cluster = effectiveWallet.activeCluster,
                        )
                        walletIdentityChanged -> WalletExposureUiState(
                            isWalletConnected = true,
                            cluster = effectiveWallet.activeCluster,
                        )
                        else -> current.walletExposure.copy(
                            isWalletConnected = true,
                            cluster = effectiveWallet.activeCluster,
                        )
                    }
                    current.copy(
                        wallet = effectiveWallet,
                        walletSummary = buildWalletSummary(effectiveWallet, current.walletSummary.installedWallets),
                        browserState = current.browserState.copy(
                            connectedWalletAddress = connectedAddr,
                            activeCluster = effectiveWallet.activeCluster,
                        ),
                        walletExposure = nextExposure,
                    )
                }
                if (connectedAddr == null) {
                    exposureScanGeneration.incrementAndGet()
                    exposureScanJob?.cancel()
                    exposureScanJob = null
                    lastExposureScanKey = null
                    pendingExposureScanKey = null
                    lastSgtWalletAddress = null
                } else {
                    val scanKey = connectedAddr to effectiveWallet.activeCluster
                    if (_uiState.value.currentDestination == AppDestination.WALLET) {
                        if (lastExposureScanKey != scanKey) {
                            pendingExposureScanKey = scanKey
                            refreshWalletExposureInternal(userInitiated = false)
                        }
                        if (lastSgtWalletAddress != connectedAddr) {
                            launchSgtVerification(connectedAddr)
                        }
                    } else if (lastExposureScanKey != scanKey) {
                        // Defer automatic RPC scans while off the Wallet tab to prevent background RPC error spam
                        pendingExposureScanKey = scanKey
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

        historyStore.dismissedDefaultBrowserBanner
            .onEach { dismissed ->
                _uiState.update { it.copy(dismissedDefaultBrowserBanner = dismissed) }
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
            refreshDefaultBrowserStatus(ctx)
        }

        scope.launch(workDispatcher) {
            walletManager.restoreSession(SolanaCluster.DEVNET)
            launch(workDispatcher) { refreshWorkerHealth() }
            walletManager.walletState.value.connectedAddress?.takeIf { it.isNotBlank() }?.let { addr ->
                launch(workDispatcher) { resumeSavedDemoSessionIfAny(addr) }
                if (_uiState.value.currentDestination == AppDestination.WALLET) {
                    launchSgtVerification(addr)
                }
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
            val hidesTokenSheet = destination != AppDestination.HOME_SCAN &&
                destination != AppDestination.SCAN &&
                destination != AppDestination.BROWSER
            if (hidesTokenSheet) {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
            }
            val leavingReviewFlow = (current == AppDestination.TRANSACTION_REVIEW ||
                current == AppDestination.TECHNICAL_DETAILS) &&
                destination != AppDestination.TRANSACTION_REVIEW &&
                destination != AppDestination.TECHNICAL_DETAILS
            _uiState.update {
                it.copy(
                    currentDestination = destination,
                    isQrScannerOpen = false,
                    scanSuspiciousSiteSheet = null,
                    scanUnsupportedInputError = null,
                    inputBannerMessage = null,
                    reviewError = if (leavingReviewFlow) null else it.reviewError,
                    isLoadingTokenReview = if (hidesTokenSheet) false else it.isLoadingTokenReview,
                    tokenSheet = if (hidesTokenSheet) InstantTokenSheetState() else it.tokenSheet,
                )
            }
            if (destination == AppDestination.WALLET) {
                triggerDeferredWalletDataRefreshIfNeeded()
            }
        }
    }

    fun navigateBack(): Boolean {
        val snapshot = _uiState.value
        if (snapshot.isQrScannerOpen) {
            _uiState.update { it.copy(isQrScannerOpen = false) }
            return true
        }
        if (snapshot.tokenSheet.isVisible) {
            dismissTokenSheet()
            return true
        }
        if (snapshot.currentDestination == AppDestination.BROWSER &&
            snapshot.browserState.suspiciousSiteSheet != null
        ) {
            dismissSuspiciousSiteSheet()
            return true
        }
        if (snapshot.scanSuspiciousSiteSheet != null) {
            dismissScanSuspiciousSite()
            return true
        }
        if (!snapshot.scanUnsupportedInputError.isNullOrBlank()) {
            dismissScanUnsupportedError()
            return true
        }
        if (snapshot.currentDestination == AppDestination.BROWSER &&
            !snapshot.browserState.currentUrl.isNullOrBlank()
        ) {
            goBrowserHome()
            return true
        }
        val previous = backStack.removeLastOrNull() ?: return false
        val current = snapshot.currentDestination
        val hidesTokenSheet = previous != AppDestination.HOME_SCAN &&
            previous != AppDestination.SCAN &&
            previous != AppDestination.BROWSER
        if (hidesTokenSheet) {
            cancelActiveTokenInspection()
            updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
        }
        val leavingReviewFlow = (current == AppDestination.TRANSACTION_REVIEW ||
            current == AppDestination.TECHNICAL_DETAILS) &&
            previous != AppDestination.TRANSACTION_REVIEW &&
            previous != AppDestination.TECHNICAL_DETAILS
        _uiState.update {
            it.copy(
                currentDestination = previous,
                inputBannerMessage = null,
                reviewError = if (leavingReviewFlow) null else it.reviewError,
                isLoadingTokenReview = if (hidesTokenSheet) false else it.isLoadingTokenReview,
                tokenSheet = if (hidesTokenSheet) InstantTokenSheetState() else it.tokenSheet,
            )
        }
        if (previous == AppDestination.WALLET) {
            triggerDeferredWalletDataRefreshIfNeeded()
        }
        return true
    }

    fun setQrScannerOpen(open: Boolean) {
        if (open) {
            cancelActiveTokenInspection()
            updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
        }
        _uiState.update {
            it.copy(
                isQrScannerOpen = open,
                scanSuspiciousSiteSheet = if (open) null else it.scanSuspiciousSiteSheet,
                scanUnsupportedInputError = if (open) null else it.scanUnsupportedInputError,
                isLoadingTokenReview = if (open) false else it.isLoadingTokenReview,
                tokenSheet = if (open) InstantTokenSheetState() else it.tokenSheet,
            )
        }
    }

    fun dismissTokenSheet() {
        cancelActiveTokenInspection()
        val snapshot = _uiState.value
        val trackerSnapshot = readNavTracker()
        val sheet = snapshot.tokenSheet
        val dismissedUrl = trackerSnapshot.pendingTokenContinueUrl ?: sheet.originalUrl
        val dismissedDecisionKey = sheet.decisionKey
            ?: dismissedUrl?.let { UnifiedUrlRouter.route(it, GateInvocationSource.LINK_CLICK).decisionKey }
        val currentBrowserUrl = snapshot.browserState.currentUrl
        val shouldResetStaleBlankUrl = if (!currentBrowserUrl.isNullOrBlank() && !trackerSnapshot.hasCommittedCurrentPage) {
            val currentBrowserDecision = UnifiedUrlRouter.route(currentBrowserUrl, GateInvocationSource.LINK_CLICK)
            val matchesDismissed = matchesDecisionKey(currentBrowserDecision.decisionKey, dismissedDecisionKey) ||
                sameCanonicalBrowserUrl(currentBrowserUrl, dismissedUrl)
            val isUncommittedLoadingRedirect = snapshot.browserState.isLoadingPage &&
                snapshot.approvedTokenDecisionKey == null
            matchesDismissed || isUncommittedLoadingRedirect
        } else {
            false
        }
        val nowMs = System.currentTimeMillis()
        val updatedTracker = updateNavTracker { prev ->
            val nextBase = prev.copy(
                pendingTokenContinueUrl = null,
                lastDismissedDecisionKey = dismissedDecisionKey ?: prev.lastDismissedDecisionKey,
                lastDismissedAtMs = if (!dismissedDecisionKey.isNullOrBlank()) nowMs else prev.lastDismissedAtMs,
            )
            if (shouldResetStaleBlankUrl) {
                nextBase.copy(
                    navigationEpoch = prev.navigationEpoch + 1L,
                    navigationEpochAtMs = nowMs,
                    pendingOutgoingUrl = null,
                    pendingTargetUrl = null,
                    pendingTargetConfirmedStarted = false,
                    hasCommittedCurrentPage = false,
                    returnedHomeFromBrowser = true,
                    allowedSuspiciousHost = null,
                    approvedTokenDecisionKeys = emptySet(),
                    approvedDecisionCommitted = false,
                )
            } else {
                nextBase
            }
        }
        _uiState.update { current ->
            current.copy(
                browserNavigationNonce = if (shouldResetStaleBlankUrl) {
                    updatedTracker.navigationEpoch
                } else {
                    current.browserNavigationNonce
                },
                approvedTokenDecisionKey = if (shouldResetStaleBlankUrl) null else current.approvedTokenDecisionKey,
                isLoadingTokenReview = false,
                tokenSheet = InstantTokenSheetState(),
                browserState = if (shouldResetStaleBlankUrl) {
                    current.browserState.copy(
                        currentUrl = null,
                        currentHost = "",
                        domainLabel = DomainRiskLabel.UNKNOWN,
                        isLoadingPage = false,
                        approvedTokenDecisionKey = null,
                        navigationNonce = updatedTracker.navigationEpoch,
                    )
                } else {
                    current.browserState.copy(isLoadingPage = false)
                },
            )
        }
    }

    fun scanAgainFromTokenSheet() {
        cancelActiveTokenInspection()
        updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
        _uiState.update {
            it.copy(
                isLoadingTokenReview = false,
                tokenSheet = InstantTokenSheetState(),
                scanSuspiciousSiteSheet = null,
                scanUnsupportedInputError = null,
                isQrScannerOpen = true,
            )
        }
    }

    fun dismissScanSuspiciousSite() {
        updateNavTracker { it.copy(pendingProceedScanSuspiciousUrl = null) }
        _uiState.update { it.copy(scanSuspiciousSiteSheet = null) }
    }

    fun proceedScanSuspiciousSite() {
        val targetUrl = synchronized(browserNavLock) {
            val url = navTracker.pendingProceedScanSuspiciousUrl
            navTracker = navTracker.copy(pendingProceedScanSuspiciousUrl = null)
            url
        } ?: return
        val decision = UnifiedUrlRouter.route(targetUrl, GateInvocationSource.LINK_CLICK)
        if (decision.classification == UrlClassification.BLOCKLISTED ||
            !DefaultBrowserManager.isHttpOrHttpsUrl(decision.normalizedUrl)
        ) {
            _uiState.update { it.copy(scanSuspiciousSiteSheet = null) }
            return
        }
        cancelActiveTokenInspection()
        cancelPendingBrowserWalletInteraction(rejectPending = true)
        val analysis = decision.domainAnalysis
        val resolvedHost = analysis.normalizedHost.ifBlank { decision.normalizedHost }
        val canonicalHost = canonicalHostKey(resolvedHost)
        val priorUrl = _uiState.value.browserState.currentUrl
        val nowMs = System.currentTimeMillis()
        val updatedTracker = updateNavTracker { prev ->
            prev.copy(
                navigationEpoch = prev.navigationEpoch + 1L,
                navigationEpochAtMs = nowMs,
                pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, decision.normalizedUrl),
                pendingTargetUrl = decision.normalizedUrl,
                pendingTargetConfirmedStarted = false,
                hasCommittedCurrentPage = false,
                returnedHomeFromBrowser = false,
                allowedSuspiciousHost = canonicalHost.ifEmpty { null },
                pendingProceedSuspiciousUrl = null,
                pendingTokenContinueUrl = null,
                approvedTokenDecisionKeys = emptySet(),
                approvedDecisionCommitted = false,
                lastDismissedDecisionKey = null,
            )
        }
        _uiState.update { current ->
            current.copy(
                scanSuspiciousSiteSheet = null,
                scanUnsupportedInputError = null,
                isQrScannerOpen = false,
                inputBannerMessage = null,
                currentDestination = AppDestination.BROWSER,
                browserNavigationNonce = updatedTracker.navigationEpoch,
                approvedTokenDecisionKey = null,
                isLoadingTokenReview = false,
                tokenSheet = InstantTokenSheetState(),
                browserState = current.browserState.copy(
                    currentUrl = decision.normalizedUrl,
                    currentHost = resolvedHost,
                    domainLabel = analysis.trustLabel.toBrowserLabel(),
                    suspiciousSiteSheet = null,
                    pendingConnectReview = null,
                    pendingMessageReview = null,
                    pendingTransactionImpact = null,
                    statusMessage = null,
                    errorMessage = null,
                    isLoadingPage = true,
                    isProcessingWallet = false,
                    approvedTokenDecisionKey = null,
                    navigationNonce = updatedTracker.navigationEpoch,
                ),
            )
        }
    }

    fun dismissScanUnsupportedError() {
        _uiState.update { it.copy(scanUnsupportedInputError = null) }
    }

    fun clearBanner() {
        val walletErr = walletManager.walletState.value.lastError ?: _uiState.value.wallet.lastError
        if (!walletErr.isNullOrBlank()) {
            dismissedWalletErrorMessage = walletErr
        }
        walletManager.clearLastError()
        val ctrlState = browserFirewallController.uiState.value
        if (!ctrlState.lastErrorMessage.isNullOrBlank()) {
            dismissedControllerErrorMessage = ctrlState.lastErrorMessage
        }
        if (!ctrlState.lastEventMessage.isNullOrBlank()) {
            dismissedControllerEventMessage = ctrlState.lastEventMessage
        }
        browserFirewallController.clearMessages()
        _uiState.update {
            it.copy(
                inputBannerMessage = null,
                demoError = null,
                wallet = it.wallet.copy(lastError = null),
                walletExposure = it.walletExposure.copy(errorMessage = null),
                browserState = it.browserState.copy(
                    statusMessage = null,
                    errorMessage = null,
                ),
            )
        }
    }

    fun clearWalletExposureError() {
        _uiState.update {
            it.copy(walletExposure = it.walletExposure.copy(errorMessage = null))
        }
    }

    // -------------------------------------------------------------------------
    // Default Browser (ROLE_BROWSER) & Consumer Preferences
    // -------------------------------------------------------------------------

    fun refreshDefaultBrowserStatus(context: Context) {
        val isDefault = DefaultBrowserManager.isDefaultBrowser(context)
        _uiState.update { current ->
            current.copy(isDefaultBrowser = isDefault)
        }
    }

    fun dismissDefaultBrowserBanner() {
        historyStore.setDefaultBrowserBannerDismissed(true)
    }

    fun setDevnetTestModeEnabled(enabled: Boolean) {
        _uiState.update { it.copy(devnetTestModeEnabled = enabled) }
        if (enabled && _uiState.value.wallet.activeCluster != SolanaCluster.DEVNET) {
            switchCluster(SolanaCluster.DEVNET)
        }
    }

    fun disconnectConnectedWebsite(origin: String) {
        val clean = origin.trim()
        if (clean.isEmpty()) return
        _uiState.update { current ->
            current.copy(
                connectedWebsites = current.connectedWebsites.filterNot { it.equals(clean, ignoreCase = true) },
            )
        }
    }

    fun openBrowserUrlFromExternalRouter(
        url: String,
        approvedDecisionKey: String? = null,
    ) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        cancelActiveTokenInspection()
        val cleanDecisionKey = approvedDecisionKey?.trim()?.takeIf { it.isNotEmpty() }
        val decision = UnifiedUrlRouter.route(clean, GateInvocationSource.LINK_CLICK)
        val analysis = decision.domainAnalysis
        val resolvedHost = analysis.normalizedHost.ifBlank { decision.normalizedHost }
        val canonicalHost = canonicalHostKey(resolvedHost)
        val priorUrl = _uiState.value.browserState.currentUrl
        val nowMs = System.currentTimeMillis()

        cancelPendingBrowserWalletInteraction(rejectPending = true)

        when (decision.destination) {
            RouteDestination.SECURITY_WARNING -> {
                val isBlocklisted = decision.classification == UrlClassification.BLOCKLISTED
                if (!isBlocklisted &&
                    decision.classification == UrlClassification.SUSPICIOUS &&
                    isApprovedSuspiciousDecision(cleanDecisionKey, decision) &&
                    DefaultBrowserManager.isHttpOrHttpsUrl(decision.normalizedUrl)
                ) {
                    val updatedTracker = updateNavTracker { prev ->
                        prev.copy(
                            navigationEpoch = prev.navigationEpoch + 1L,
                            navigationEpochAtMs = nowMs,
                            pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, decision.normalizedUrl),
                            pendingTargetUrl = decision.normalizedUrl,
                            pendingTargetConfirmedStarted = false,
                            hasCommittedCurrentPage = false,
                            returnedHomeFromBrowser = false,
                            allowedSuspiciousHost = canonicalHost.ifEmpty { null },
                            pendingProceedSuspiciousUrl = null,
                            pendingTokenContinueUrl = null,
                            approvedTokenDecisionKeys = emptySet(),
                            approvedDecisionCommitted = false,
                            lastDismissedDecisionKey = null,
                        )
                    }
                    _uiState.update { current ->
                        current.copy(
                            currentDestination = AppDestination.BROWSER,
                            browserNavigationNonce = updatedTracker.navigationEpoch,
                            approvedTokenDecisionKey = null,
                            isQrScannerOpen = false,
                            scanSuspiciousSiteSheet = null,
                            scanUnsupportedInputError = null,
                            inputBannerMessage = null,
                            isLoadingTokenReview = false,
                            tokenSheet = InstantTokenSheetState(),
                            browserState = current.browserState.copy(
                                currentUrl = decision.normalizedUrl,
                                currentHost = resolvedHost,
                                domainLabel = analysis.trustLabel.toBrowserLabel(),
                                suspiciousSiteSheet = null,
                                pendingConnectReview = null,
                                pendingMessageReview = null,
                                pendingTransactionImpact = null,
                                statusMessage = null,
                                errorMessage = null,
                                isLoadingPage = true,
                                isProcessingWallet = false,
                                approvedTokenDecisionKey = null,
                                navigationNonce = updatedTracker.navigationEpoch,
                            ),
                        )
                    }
                    return
                }

                updateNavTracker { prev ->
                    prev.copy(
                        allowedSuspiciousHost = null,
                        pendingProceedSuspiciousUrl = if (isBlocklisted) null else decision.normalizedUrl,
                        pendingTokenContinueUrl = null,
                        approvedTokenDecisionKeys = emptySet(),
                        approvedDecisionCommitted = false,
                        lastDismissedDecisionKey = null,
                    )
                }
                _uiState.update { current ->
                    current.copy(
                        currentDestination = AppDestination.BROWSER,
                        approvedTokenDecisionKey = null,
                        isQrScannerOpen = false,
                        scanSuspiciousSiteSheet = null,
                        scanUnsupportedInputError = null,
                        inputBannerMessage = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = buildSuspiciousWebsiteInfo(
                                decision = decision,
                                fallbackHost = clean,
                            ),
                            pendingConnectReview = null,
                            pendingMessageReview = null,
                            pendingTransactionImpact = null,
                            statusMessage = null,
                            errorMessage = null,
                            isLoadingPage = false,
                            isProcessingWallet = false,
                            approvedTokenDecisionKey = null,
                        ),
                    )
                }
            }

            RouteDestination.TOKEN_OR_TX_REVIEW -> {
                val isApproved = cleanDecisionKey != null &&
                    matchesDecisionKey(cleanDecisionKey, decision.decisionKey)
                if (isApproved && DefaultBrowserManager.isHttpOrHttpsUrl(decision.normalizedUrl)) {
                    val approvedKey = decision.decisionKey ?: cleanDecisionKey
                    val approvedKeys = buildApprovedDecisionKeySet(approvedKey, cleanDecisionKey)
                    val updatedTracker = updateNavTracker { prev ->
                        prev.copy(
                            navigationEpoch = prev.navigationEpoch + 1L,
                            navigationEpochAtMs = nowMs,
                            pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, decision.normalizedUrl),
                            pendingTargetUrl = decision.normalizedUrl,
                            pendingTargetConfirmedStarted = false,
                            hasCommittedCurrentPage = false,
                            returnedHomeFromBrowser = false,
                            allowedSuspiciousHost = null,
                            pendingProceedSuspiciousUrl = null,
                            pendingTokenContinueUrl = null,
                            approvedTokenDecisionKeys = approvedKeys,
                            approvedDecisionCommitted = false,
                            lastDismissedDecisionKey = null,
                        )
                    }
                    _uiState.update { current ->
                        current.copy(
                            currentDestination = AppDestination.BROWSER,
                            browserNavigationNonce = updatedTracker.navigationEpoch,
                            approvedTokenDecisionKey = approvedKey,
                            isQrScannerOpen = false,
                            scanSuspiciousSiteSheet = null,
                            scanUnsupportedInputError = null,
                            inputBannerMessage = null,
                            isLoadingTokenReview = false,
                            tokenSheet = InstantTokenSheetState(),
                            browserState = current.browserState.copy(
                                currentUrl = decision.normalizedUrl,
                                currentHost = resolvedHost,
                                domainLabel = analysis.trustLabel.toBrowserLabel(),
                                suspiciousSiteSheet = null,
                                pendingConnectReview = null,
                                pendingMessageReview = null,
                                pendingTransactionImpact = null,
                                statusMessage = null,
                                errorMessage = null,
                                isLoadingPage = true,
                                isProcessingWallet = false,
                                approvedTokenDecisionKey = approvedKey,
                                navigationNonce = updatedTracker.navigationEpoch,
                            ),
                        )
                    }
                } else {
                    updateNavTracker { prev ->
                        prev.copy(
                            allowedSuspiciousHost = null,
                            pendingProceedSuspiciousUrl = null,
                            pendingTokenContinueUrl = null,
                            approvedTokenDecisionKeys = emptySet(),
                            approvedDecisionCommitted = false,
                            lastDismissedDecisionKey = null,
                        )
                    }
                    _uiState.update { current ->
                        current.copy(
                            currentDestination = AppDestination.BROWSER,
                            approvedTokenDecisionKey = null,
                            isQrScannerOpen = false,
                            scanSuspiciousSiteSheet = null,
                            scanUnsupportedInputError = null,
                            inputBannerMessage = null,
                            browserState = current.browserState.copy(
                                suspiciousSiteSheet = null,
                                pendingConnectReview = null,
                                pendingMessageReview = null,
                                pendingTransactionImpact = null,
                                statusMessage = null,
                                errorMessage = null,
                                isLoadingPage = false,
                                isProcessingWallet = false,
                                approvedTokenDecisionKey = null,
                            ),
                        )
                    }
                    handleBrowserTokenOrTxDecision(decision, triggeredFromSpa = false)
                }
            }

            RouteDestination.INTERNAL_DAPP_BROWSER,
            RouteDestination.EXTERNAL_OR_NORMAL_WEB -> {
                if (!DefaultBrowserManager.isHttpOrHttpsUrl(decision.normalizedUrl)) {
                    _uiState.update { current ->
                        current.copy(
                            currentDestination = AppDestination.BROWSER,
                            approvedTokenDecisionKey = null,
                            isQrScannerOpen = false,
                            scanSuspiciousSiteSheet = null,
                            scanUnsupportedInputError = null,
                            isLoadingTokenReview = false,
                            tokenSheet = InstantTokenSheetState(),
                            browserState = current.browserState.copy(
                                suspiciousSiteSheet = null,
                                statusMessage = null,
                                errorMessage = null,
                                isLoadingPage = false,
                                approvedTokenDecisionKey = null,
                            ),
                        )
                    }
                    return
                }
                val updatedTracker = updateNavTracker { prev ->
                    prev.copy(
                        navigationEpoch = prev.navigationEpoch + 1L,
                        navigationEpochAtMs = nowMs,
                        pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, decision.normalizedUrl),
                        pendingTargetUrl = decision.normalizedUrl,
                        pendingTargetConfirmedStarted = false,
                        hasCommittedCurrentPage = false,
                        returnedHomeFromBrowser = false,
                        allowedSuspiciousHost = null,
                        pendingProceedSuspiciousUrl = null,
                        pendingTokenContinueUrl = null,
                        approvedTokenDecisionKeys = emptySet(),
                        approvedDecisionCommitted = false,
                        lastDismissedDecisionKey = null,
                    )
                }
                _uiState.update { current ->
                    current.copy(
                        currentDestination = AppDestination.BROWSER,
                        browserNavigationNonce = updatedTracker.navigationEpoch,
                        approvedTokenDecisionKey = null,
                        isQrScannerOpen = false,
                        scanSuspiciousSiteSheet = null,
                        scanUnsupportedInputError = null,
                        inputBannerMessage = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                        browserState = current.browserState.copy(
                            currentUrl = decision.normalizedUrl,
                            currentHost = resolvedHost,
                            domainLabel = analysis.trustLabel.toBrowserLabel(),
                            suspiciousSiteSheet = null,
                            pendingConnectReview = null,
                            pendingMessageReview = null,
                            pendingTransactionImpact = null,
                            statusMessage = null,
                            errorMessage = null,
                            isLoadingPage = true,
                            isProcessingWallet = false,
                            approvedTokenDecisionKey = null,
                            navigationNonce = updatedTracker.navigationEpoch,
                        ),
                    )
                }
            }
        }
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
        if (_uiState.value.wallet.isConnecting) return
        dismissedWalletErrorMessage = null
        val hostRef = WeakReference(host)
        scope.launch {
            val connected = walletManager.connect(hostRef.get(), cluster)
            (applicationContext ?: hostRef.get())?.let { refreshInstalledWallets(it) }
            if (connected) {
                walletManager.walletState.value.connectedAddress?.takeIf { it.isNotBlank() }?.let { addr ->
                    launchSgtVerification(addr)
                    launch(workDispatcher) {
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
        if (_uiState.value.wallet.isConnecting) return
        dismissedWalletErrorMessage = null
        demoPollJob?.cancel()
        sgtVerifyJob?.cancel()
        sgtVerifyJob = null
        lastSgtWalletAddress = null
        val hostRef = WeakReference(host)
        scope.launch {
            _uiState.update {
                it.copy(
                    seekerVerification = null,
                    sgtStatus = null,
                    isLoadingSgt = false,
                    sgtErrorMessage = null,
                    skrBalanceUi = null,
                    skrUsdValue = null,
                    demoSession = null,
                    demoError = null,
                )
            }
            val connected = walletManager.switchWallet(hostRef.get(), cluster)
            (applicationContext ?: hostRef.get())?.let { refreshInstalledWallets(it) }
            if (connected) {
                walletManager.walletState.value.connectedAddress?.takeIf { it.isNotBlank() }?.let { addr ->
                    launchSgtVerification(addr)
                    launch(workDispatcher) {
                        resumeSavedDemoSessionIfAny(addr)
                    }
                }
            }
        }
    }

    fun disconnectWallet() {
        dismissedWalletErrorMessage = null
        demoPollJob?.cancel()
        sgtVerifyJob?.cancel()
        sgtVerifyJob = null
        sgtVerifyGeneration.incrementAndGet()
        lastSgtWalletAddress = null
        exposureScanGeneration.incrementAndGet()
        exposureScanJob?.cancel()
        exposureScanJob = null
        lastExposureScanKey = null
        pendingExposureScanKey = null
        scope.launch {
            walletManager.disconnect()
            _uiState.update {
                it.copy(
                    seekerVerification = null,
                    sgtStatus = null,
                    isLoadingSgt = false,
                    sgtErrorMessage = null,
                    skrBalanceUi = null,
                    skrUsdValue = null,
                    demoSession = null,
                    demoError = null,
                )
            }
        }
    }

    fun switchCluster(cluster: SolanaCluster) {
        if (_uiState.value.wallet.activeCluster == cluster) return
        dismissedWalletErrorMessage = null
        scope.launch(workDispatcher) {
            walletManager.switchCluster(cluster)
        }
    }

    // -------------------------------------------------------------------------
    // Worker Health & Seeker Identity (SGT 4-state / SKR read-only)
    // -------------------------------------------------------------------------

    suspend fun refreshWorkerHealth() {
        when (val res = proxyApiClient.getHealth()) {
            is ApiResult.Success -> _uiState.update { it.copy(workerHealth = res.data) }
            is ApiResult.Failure -> Unit
        }
    }

    fun refreshSgtVerification() {
        val walletAddress = _uiState.value.wallet.connectedAddress?.takeIf { it.isNotBlank() } ?: return
        launchSgtVerification(walletAddress)
    }

    private fun launchSgtVerification(walletAddress: String) {
        val cleanAddress = walletAddress.trim()
        if (cleanAddress.isEmpty()) return
        sgtVerifyJob?.cancel()
        val gen = sgtVerifyGeneration.incrementAndGet()
        sgtVerifyJob = scope.launch(workDispatcher) {
            refreshSeekerIdentityForGeneration(cleanAddress, gen)
        }
    }

    suspend fun refreshSeekerIdentity(walletAddress: String) {
        val cleanAddress = walletAddress.trim()
        if (cleanAddress.isEmpty()) return
        val gen = sgtVerifyGeneration.incrementAndGet()
        refreshSeekerIdentityForGeneration(cleanAddress, gen)
    }

    private suspend fun refreshSeekerIdentityForGeneration(walletAddress: String, generation: Long) {
        if (sgtVerifyGeneration.get() != generation) return
        _uiState.update { current ->
            if (sgtVerifyGeneration.get() != generation) return@update current
            current.copy(isLoadingSgt = true, sgtErrorMessage = null)
        }
        when (val res = proxyApiClient.verifySeeker(walletAddress)) {
            is ApiResult.Success -> {
                if (sgtVerifyGeneration.get() != generation) return
                lastSgtWalletAddress = walletAddress
                val enriched = res.data.copy(
                    walletConnectedViaMwa = _uiState.value.wallet.connectedAddress == walletAddress,
                    deviceRunningAppLabel = _uiState.value.wallet.deviceRunningAppLabel,
                )
                val status = if (enriched.ownsValidSgt) {
                    SgtVerificationStatus.VERIFIED
                } else {
                    SgtVerificationStatus.NO_SGT_FOUND
                }
                _uiState.update { current ->
                    if (sgtVerifyGeneration.get() != generation ||
                        current.wallet.connectedAddress != walletAddress
                    ) {
                        return@update current
                    }
                    current.copy(
                        seekerVerification = enriched,
                        sgtStatus = status,
                        isLoadingSgt = false,
                        sgtErrorMessage = null,
                        skrBalanceUi = current.skrBalanceUi ?: enriched.skrBalanceUi?.takeIf { it.isNotBlank() },
                    )
                }
            }
            is ApiResult.Failure -> {
                if (sgtVerifyGeneration.get() != generation) return
                val errMsg = res.error.message
                val isMainnetDataUnavailable = res.error.kind in setOf(
                    ProxyErrorKind.RPC_UNAVAILABLE,
                    ProxyErrorKind.MARKET_DATA_UNAVAILABLE,
                    ProxyErrorKind.OFFLINE,
                    ProxyErrorKind.TIMEOUT,
                ) || errMsg.contains("mainnet", ignoreCase = true) ||
                    errMsg.contains("rpc", ignoreCase = true) ||
                    errMsg.contains("unavailable", ignoreCase = true)
                val status = if (isMainnetDataUnavailable) {
                    SgtVerificationStatus.MAINNET_DATA_UNAVAILABLE
                } else {
                    SgtVerificationStatus.UNABLE_TO_VERIFY
                }
                _uiState.update { current ->
                    if (sgtVerifyGeneration.get() != generation ||
                        current.wallet.connectedAddress != walletAddress
                    ) {
                        return@update current
                    }
                    current.copy(
                        seekerVerification = null,
                        sgtStatus = status,
                        isLoadingSgt = false,
                        sgtErrorMessage = errMsg,
                    )
                }
            }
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
        _uiState.update {
            it.copy(
                isQrScannerOpen = false,
                scanSuspiciousSiteSheet = null,
                scanUnsupportedInputError = null,
            )
        }
        if (trimmed.isEmpty()) {
            cancelActiveTokenInspection()
            updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
            _uiState.update {
                it.copy(
                    isLoadingTokenReview = false,
                    tokenSheet = InstantTokenSheetState(),
                    inputBannerMessage = "Enter a token address, link, or transaction URI.",
                )
            }
            return
        }

        val invocationSource = mapInvocationSource(source)
        val routed = UnifiedUrlRouter.route(trimmed, invocationSource)
        val target = routed.parsedTarget ?: GateIntentParser.parse(trimmed, invocationSource)
        val onScanSurface = source == "QR_SCAN" ||
            _uiState.value.currentDestination == AppDestination.SCAN ||
            _uiState.value.currentDestination == AppDestination.HOME_SCAN

        // 1. Security warnings (BLOCKLISTED / SUSPICIOUS) always win
        if (routed.destination == RouteDestination.SECURITY_WARNING) {
            cancelActiveTokenInspection()
            clearApprovedTokenDecision()
            val isBlocklisted = routed.classification == UrlClassification.BLOCKLISTED
            val warningInfo = buildSuspiciousWebsiteInfo(
                decision = routed,
                fallbackHost = trimmed,
            )
            if (onScanSurface) {
                updateNavTracker { prev ->
                    prev.copy(
                        pendingProceedScanSuspiciousUrl = if (isBlocklisted) null else routed.normalizedUrl,
                        pendingTokenContinueUrl = null,
                    )
                }
                _uiState.update {
                    it.copy(
                        inputBannerMessage = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                        scanSuspiciousSiteSheet = warningInfo,
                    )
                }
            } else {
                browserFirewallController.clearMessages()
                updateNavTracker { prev ->
                    prev.copy(
                        pendingProceedSuspiciousUrl = if (isBlocklisted) null else routed.normalizedUrl,
                        pendingTokenContinueUrl = null,
                        allowedSuspiciousHost = null,
                    )
                }
                navigateTo(AppDestination.BROWSER)
                _uiState.update { current ->
                    current.copy(
                        inputBannerMessage = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = warningInfo,
                            statusMessage = null,
                            errorMessage = null,
                            isLoadingPage = false,
                        ),
                    )
                }
            }
            return
        }

        // 2. Delegate directly to the unified GateTarget produced by UnifiedUrlRouter / GateIntentParser
        when (target) {
            is GateTarget.SquadsProposal -> {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                _uiState.update {
                    it.copy(
                        inputBannerMessage = null,
                        activeSolanaPayRequest = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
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
                    decisionKey = routed.decisionKey ?: UnifiedUrlRouter.tokenDecisionKey(target),
                )
            }
            is GateTarget.RawTransactionReview -> {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                _uiState.update {
                    it.copy(
                        inputBannerMessage = null,
                        activeSolanaPayRequest = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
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
                    verifyAccountType = target.verifyAccountType,
                    decisionKey = routed.decisionKey ?: UnifiedUrlRouter.tokenDecisionKey(target),
                )
            }
            is GateTarget.SolanaPayRequest -> {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                _uiState.update {
                    it.copy(
                        inputBannerMessage = null,
                        activeSolanaPayRequest = target,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                    )
                }
                reviewSolanaUri(trimmed)
            }
            is GateTarget.WebsiteCheck -> {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                _uiState.update {
                    it.copy(
                        inputBannerMessage = null,
                        activeSolanaPayRequest = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                    )
                }
                navigateTo(AppDestination.BROWSER)
                navigateBrowserUrl(target.url)
            }
            is GateTarget.Unsupported -> {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                _uiState.update {
                    it.copy(
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                        inputBannerMessage = if (onScanSurface) null else target.reason,
                        scanUnsupportedInputError = if (onScanSurface) target.reason else null,
                    )
                }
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
                    cancelActiveTokenInspection()
                    updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                    val msg = "Unsupported input. Paste a Solana address, token link, or transaction URI."
                    _uiState.update {
                        it.copy(
                            isLoadingTokenReview = false,
                            tokenSheet = InstantTokenSheetState(),
                            inputBannerMessage = if (onScanSurface) null else msg,
                            scanUnsupportedInputError = if (onScanSurface) msg else null,
                        )
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Token Inspection & Pool URL Resolution (Sheet + Inline State Synced)
    // -------------------------------------------------------------------------

    fun retryActiveTokenSheet() {
        val sheet = _uiState.value.tokenSheet
        val poolDex = sheet.poolDex?.takeIf { it.isNotBlank() }
        val poolAddress = sheet.poolAddress?.takeIf { it.isNotBlank() }
        val originalUrl = sheet.originalUrl?.takeIf { it.isNotBlank() }
        if (poolDex != null && poolAddress != null && originalUrl != null) {
            inspectPoolUrl(
                dex = poolDex,
                pool = poolAddress,
                originalUrl = originalUrl,
                source = sheet.source ?: "BROWSER_LINK",
                decisionKey = sheet.decisionKey,
                triggeredFromBrowserSpa = sheet.triggeredFromBrowserSpa,
            )
            return
        }
        val retryMint = (sheet.mint ?: sheet.tokenReview?.mint)?.takeIf { it.isNotBlank() } ?: return
        inspectToken(
            mint = retryMint,
            cluster = sheet.cluster,
            openSheet = true,
            originalUrl = sheet.originalUrl,
            source = sheet.source ?: "MANUAL_INPUT",
            verifyAccountType = sheet.verifyAccountType,
            decisionKey = sheet.decisionKey,
            triggeredFromBrowserSpa = sheet.triggeredFromBrowserSpa,
        )
    }

    fun inspectToken(mint: String, cluster: SolanaCluster = SolanaCluster.MAINNET_BETA) {
        val cleanMint = mint.trim()
        val activeSheet = _uiState.value.tokenSheet
        // Preserve originalUrl, decisionKey, and pool/account metadata when retrying a visible failed sheet
        if (activeSheet.isVisible &&
            activeSheet.error != null &&
            activeSheet.mint == cleanMint &&
            activeSheet.cluster == cluster
        ) {
            retryActiveTokenSheet()
            return
        }
        inspectToken(
            mint = cleanMint,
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
        verifyAccountType: Boolean = false,
        decisionKey: String? = null,
        triggeredFromBrowserSpa: Boolean = false,
    ) {
        val cleanMint = mint.trim()
        if (!GateIntentParser.isValidSolanaPublicKey(cleanMint)) {
            cancelActiveTokenInspection()
            updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
            val sessionId = tokenSheetSessionCounter.incrementAndGet()
            _uiState.update { current ->
                current.copy(
                    isLoadingTokenReview = false,
                    tokenReviewError = "Invalid Solana mint address.",
                    scanSuspiciousSiteSheet = if (openSheet) null else current.scanSuspiciousSiteSheet,
                    browserState = if (openSheet) {
                        current.browserState.copy(suspiciousSiteSheet = null, isLoadingPage = false)
                    } else {
                        current.browserState
                    },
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
                            decisionKey = decisionKey,
                            triggeredFromBrowserSpa = triggeredFromBrowserSpa,
                            verifyAccountType = verifyAccountType,
                            sessionId = sessionId,
                        )
                    } else {
                        current.tokenSheet
                    },
                )
            }
            return
        }

        updateNavTracker { it.copy(pendingTokenContinueUrl = originalUrl) }
        val sessionId = tokenSheetSessionCounter.incrementAndGet()

        // Open sheet synchronously BEFORE dispatching IO work so QR scans & browser links show immediately
        _uiState.update { current ->
            current.copy(
                isLoadingTokenReview = true,
                tokenReviewError = null,
                activeTokenReview = null,
                scanSuspiciousSiteSheet = if (openSheet) null else current.scanSuspiciousSiteSheet,
                browserState = if (openSheet) {
                    current.browserState.copy(suspiciousSiteSheet = null)
                } else {
                    current.browserState
                },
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
                        isNonMintAccount = false,
                        accountOwnerProgram = null,
                        accountKindLabel = null,
                        accountSolBalanceUi = null,
                        accountExecutable = false,
                        accountDataLengthBytes = null,
                        decisionKey = decisionKey,
                        triggeredFromBrowserSpa = triggeredFromBrowserSpa,
                        verifyAccountType = verifyAccountType,
                        sessionId = sessionId,
                    )
                } else {
                    current.tokenSheet
                },
            )
        }

        tokenInspectJob?.cancel()
        val requestGeneration = tokenInspectGeneration.incrementAndGet()
        tokenInspectJob = scope.launch(workDispatcher) {
            executeTokenReviewForGeneration(
                cleanMint = cleanMint,
                cluster = cluster,
                openSheet = openSheet,
                verifyAccountType = verifyAccountType,
                decisionKey = decisionKey,
                triggeredFromBrowserSpa = triggeredFromBrowserSpa,
                requestGeneration = requestGeneration,
            )
        }
    }

    private suspend fun executeTokenReviewForGeneration(
        cleanMint: String,
        cluster: SolanaCluster,
        openSheet: Boolean,
        verifyAccountType: Boolean,
        decisionKey: String?,
        triggeredFromBrowserSpa: Boolean,
        requestGeneration: Long,
    ) {
        if (tokenInspectGeneration.get() != requestGeneration) return

        var prefetchedAccount: SolanaAccountInfo? = null
        var rpcAccountNetworkFailed = false

        // Honest on-chain account-type check for ambiguous explorer/account routes
        // (e.g., solscan.io/account/<ADDR>, explorer.solana.com/address/<ADDR>).
        if (verifyAccountType) {
            val accountResult = try {
                Result.success(rpcClient.getAccountInfo(cluster, cleanMint))
            } catch (e: CancellationException) {
                throw e
            } catch (e: SolanaRpcException) {
                rpcAccountNetworkFailed = e.isNetworkError
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (tokenInspectGeneration.get() != requestGeneration) return
            if (accountResult.isSuccess) {
                val account = accountResult.getOrNull()
                prefetchedAccount = account
                val isMint = account != null && isVerifiedTokenMintAccount(account)
                if (!isMint) {
                    val ownerProgram = account?.owner ?: LocalSolanaPrimitives.SYSTEM_PROGRAM_ID
                    val kindLabel = classifyNonMintAccountLabel(account)
                    val solBalanceUi = account?.let {
                        IndependentVerificationGate.formatUnits(it.lamports.coerceAtLeast(0L).toULong(), 9)
                    } ?: "0"
                    _uiState.update { current ->
                        if (tokenInspectGeneration.get() != requestGeneration) return@update current
                        current.copy(
                            activeTokenReview = null,
                            isLoadingTokenReview = false,
                            tokenReviewError = null,
                            tokenSheet = if (openSheet && current.tokenSheet.isVisible) {
                                current.tokenSheet.copy(
                                    isVisible = true,
                                    isLoading = false,
                                    mint = cleanMint,
                                    tokenReview = null,
                                    error = null,
                                    cluster = cluster,
                                    isNonMintAccount = true,
                                    accountOwnerProgram = ownerProgram,
                                    accountKindLabel = kindLabel,
                                    accountSolBalanceUi = solBalanceUi,
                                    accountExecutable = account?.executable ?: false,
                                    accountDataLengthBytes = account?.data?.size ?: 0,
                                    decisionKey = decisionKey,
                                    triggeredFromBrowserSpa = triggeredFromBrowserSpa,
                                )
                            } else {
                                current.tokenSheet
                            },
                        )
                    }
                    return
                }
            }
        }

        val workerResult = proxyApiClient.reviewToken(cleanMint, cluster)
        if (tokenInspectGeneration.get() != requestGeneration) return
        when (workerResult) {
            is ApiResult.Success -> {
                _uiState.update { current ->
                    if (tokenInspectGeneration.get() != requestGeneration) return@update current
                    current.copy(
                        activeTokenReview = workerResult.data,
                        isLoadingTokenReview = false,
                        tokenReviewError = null,
                        tokenSheet = if (openSheet && current.tokenSheet.isVisible) {
                            current.tokenSheet.copy(
                                isVisible = true,
                                isLoading = false,
                                mint = workerResult.data.mint,
                                tokenReview = workerResult.data,
                                error = null,
                                cluster = workerResult.data.cluster,
                                isNonMintAccount = false,
                            )
                        } else {
                            current.tokenSheet
                        },
                    )
                }
                if (tokenInspectGeneration.get() == requestGeneration) {
                    recordTokenInspection(workerResult.data)
                }
            }
            is ApiResult.Failure -> {
                // Honest local on-chain fallback if Worker is unreachable: NEVER fake $0.00!
                val fallback = buildOfflineOnChainTokenReview(
                    mint = cleanMint,
                    cluster = cluster,
                    workerErr = workerResult.error.message,
                    prefetchedAccount = prefetchedAccount,
                    skipRpcFetch = rpcAccountNetworkFailed || prefetchedAccount != null,
                )
                if (tokenInspectGeneration.get() != requestGeneration) return
                if (fallback != null) {
                    _uiState.update { current ->
                        if (tokenInspectGeneration.get() != requestGeneration) return@update current
                        current.copy(
                            activeTokenReview = fallback,
                            isLoadingTokenReview = false,
                            tokenReviewError = null,
                            tokenSheet = if (openSheet && current.tokenSheet.isVisible) {
                                current.tokenSheet.copy(
                                    isVisible = true,
                                    isLoading = false,
                                    mint = fallback.mint,
                                    tokenReview = fallback,
                                    error = null,
                                    cluster = fallback.cluster,
                                    isNonMintAccount = false,
                                )
                            } else {
                                current.tokenSheet
                            },
                        )
                    }
                    if (tokenInspectGeneration.get() == requestGeneration) {
                        recordTokenInspection(fallback)
                    }
                } else {
                    _uiState.update { current ->
                        if (tokenInspectGeneration.get() != requestGeneration) return@update current
                        current.copy(
                            isLoadingTokenReview = false,
                            tokenReviewError = workerResult.error.message,
                            tokenSheet = if (openSheet && current.tokenSheet.isVisible) {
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

    fun inspectPoolUrl(
        dex: String,
        pool: String,
        originalUrl: String,
        source: String = "LINK_CLICK",
        decisionKey: String? = null,
        triggeredFromBrowserSpa: Boolean = false,
    ) {
        updateNavTracker { it.copy(pendingTokenContinueUrl = originalUrl) }
        val sessionId = tokenSheetSessionCounter.incrementAndGet()
        // Open bottom sheet immediately with loading state before network roundtrip
        _uiState.update { current ->
            current.copy(
                isLoadingTokenReview = true,
                tokenReviewError = null,
                activeTokenReview = null,
                scanSuspiciousSiteSheet = null,
                browserState = current.browserState.copy(suspiciousSiteSheet = null),
                tokenSheet = InstantTokenSheetState(
                    isVisible = true,
                    isLoading = true,
                    mint = null,
                    originalUrl = originalUrl,
                    source = source,
                    tokenReview = null,
                    error = null,
                    cluster = SolanaCluster.MAINNET_BETA,
                    decisionKey = decisionKey,
                    triggeredFromBrowserSpa = triggeredFromBrowserSpa,
                    poolDex = dex,
                    poolAddress = pool,
                    sessionId = sessionId,
                ),
            )
        }

        tokenInspectJob?.cancel()
        val requestGeneration = tokenInspectGeneration.incrementAndGet()
        tokenInspectJob = scope.launch(workDispatcher) {
            if (!isActive || tokenInspectGeneration.get() != requestGeneration) return@launch
            when (val resolved = proxyApiClient.resolvePoolUrl(dex = dex, pool = pool, originalUrl = originalUrl)) {
                is ApiResult.Success -> {
                    if (!isActive || tokenInspectGeneration.get() != requestGeneration) return@launch
                    val data = resolved.data
                    val directReview = data.resolvedTokenReview
                    val resolvedMint = data.resolvedMint
                    when {
                        directReview != null -> {
                            _uiState.update { current ->
                                if (tokenInspectGeneration.get() != requestGeneration) return@update current
                                current.copy(
                                    activeTokenReview = directReview,
                                    isLoadingTokenReview = false,
                                    tokenReviewError = null,
                                    tokenSheet = if (current.tokenSheet.isVisible) {
                                        current.tokenSheet.copy(
                                            isVisible = true,
                                            isLoading = false,
                                            mint = directReview.mint,
                                            tokenReview = directReview,
                                            error = null,
                                            cluster = directReview.cluster,
                                            isNonMintAccount = false,
                                        )
                                    } else {
                                        current.tokenSheet
                                    },
                                )
                            }
                            if (isActive && tokenInspectGeneration.get() == requestGeneration) {
                                recordTokenInspection(directReview)
                            }
                        }
                        resolvedMint != null && GateIntentParser.isValidSolanaPublicKey(resolvedMint) -> {
                            var shouldContinue = false
                            _uiState.update { current ->
                                if (tokenInspectGeneration.get() != requestGeneration) return@update current
                                if (current.tokenSheet.isVisible) {
                                    shouldContinue = true
                                    current.copy(
                                        tokenSheet = current.tokenSheet.copy(mint = resolvedMint),
                                    )
                                } else {
                                    // Sheet was dismissed while resolving pool: clear loading flag cleanly
                                    current.copy(isLoadingTokenReview = false)
                                }
                            }
                            if (shouldContinue && isActive && tokenInspectGeneration.get() == requestGeneration) {
                                executeTokenReviewForGeneration(
                                    cleanMint = resolvedMint,
                                    cluster = SolanaCluster.MAINNET_BETA,
                                    openSheet = true,
                                    verifyAccountType = false,
                                    decisionKey = decisionKey,
                                    triggeredFromBrowserSpa = triggeredFromBrowserSpa,
                                    requestGeneration = requestGeneration,
                                )
                            }
                        }
                        else -> {
                            val msg = "Could not resolve a Solana token mint from this pool link."
                            _uiState.update { current ->
                                if (tokenInspectGeneration.get() != requestGeneration) return@update current
                                current.copy(
                                    isLoadingTokenReview = false,
                                    tokenReviewError = msg,
                                    tokenSheet = if (current.tokenSheet.isVisible) {
                                        current.tokenSheet.copy(
                                            isVisible = true,
                                            isLoading = false,
                                            error = msg,
                                        )
                                    } else {
                                        current.tokenSheet
                                    },
                                )
                            }
                        }
                    }
                }
                is ApiResult.Failure -> {
                    if (!isActive || tokenInspectGeneration.get() != requestGeneration) return@launch
                    _uiState.update { current ->
                        if (tokenInspectGeneration.get() != requestGeneration) return@update current
                        current.copy(
                            isLoadingTokenReview = false,
                            tokenReviewError = resolved.error.message,
                            tokenSheet = if (current.tokenSheet.isVisible) {
                                current.tokenSheet.copy(
                                    isVisible = true,
                                    isLoading = false,
                                    error = resolved.error.message,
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
            } catch (e: CancellationException) {
                throw e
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
        prefetchedAccount: SolanaAccountInfo? = null,
        skipRpcFetch: Boolean = false,
    ): TokenReviewResponse? {
        val account = prefetchedAccount
            ?: if (skipRpcFetch) {
                null
            } else {
                try {
                    rpcClient.getAccountInfo(cluster, mint)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            ?: return null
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
            } catch (e: CancellationException) {
                throw e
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
                markWalletExposureStaleOrRefreshIfVisible()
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
        cancelActiveTokenInspection()
        cancelPendingBrowserWalletInteraction(rejectPending = true)
        val analysis = LocalDomainAnalyzer.analyze(targetUrl)
        val priorDestination = _uiState.value.currentDestination
        if (priorDestination != AppDestination.BROWSER) {
            backStack.addLast(priorDestination)
        }
        val priorUrl = _uiState.value.browserState.currentUrl
        val nowMs = System.currentTimeMillis()
        val updatedTracker = updateNavTracker { prev ->
            prev.copy(
                navigationEpoch = prev.navigationEpoch + 1L,
                navigationEpochAtMs = nowMs,
                pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, targetUrl),
                pendingTargetUrl = targetUrl,
                pendingTargetConfirmedStarted = false,
                hasCommittedCurrentPage = false,
                returnedHomeFromBrowser = false,
                allowedSuspiciousHost = null,
                pendingProceedSuspiciousUrl = null,
                pendingTokenContinueUrl = null,
                approvedTokenDecisionKeys = emptySet(),
                approvedDecisionCommitted = false,
                lastDismissedDecisionKey = null,
            )
        }
        _uiState.update { current ->
            current.copy(
                currentDestination = AppDestination.BROWSER,
                browserNavigationNonce = updatedTracker.navigationEpoch,
                approvedTokenDecisionKey = null,
                isQrScannerOpen = false,
                scanSuspiciousSiteSheet = null,
                scanUnsupportedInputError = null,
                inputBannerMessage = null,
                isLoadingTokenReview = false,
                tokenSheet = InstantTokenSheetState(),
                browserState = current.browserState.copy(
                    currentUrl = targetUrl,
                    currentHost = analysis.normalizedHost.ifBlank { BrowserFirewallBridge.APP_ASSETS_DOMAIN },
                    domainLabel = DomainRiskLabel.KNOWN_DOMAIN,
                    suspiciousSiteSheet = null,
                    pendingConnectReview = null,
                    pendingMessageReview = null,
                    pendingTransactionImpact = null,
                    statusMessage = null,
                    errorMessage = null,
                    isLoadingPage = true,
                    isProcessingWallet = false,
                    approvedTokenDecisionKey = null,
                    navigationNonce = updatedTracker.navigationEpoch,
                ),
            )
        }
    }

    fun navigateBrowserUrl(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return
        val decision = UnifiedUrlRouter.route(trimmed, GateInvocationSource.LINK_CLICK)
        val analysis = decision.domainAnalysis
        val label = analysis.trustLabel.toBrowserLabel()
        val resolvedHost = analysis.normalizedHost.ifBlank { decision.normalizedHost }
        val targetCanonicalHost = canonicalHostKey(resolvedHost)
        val currentCanonicalHost = canonicalHostKey(_uiState.value.browserState.currentHost)
        val isCrossOrigin = currentCanonicalHost.isNotEmpty() &&
            targetCanonicalHost.isNotEmpty() &&
            currentCanonicalHost != targetCanonicalHost
        cancelPendingBrowserWalletInteraction(rejectPending = isCrossOrigin)

        val priorUrl = _uiState.value.browserState.currentUrl
        val nowMs = System.currentTimeMillis()
        val trackerSnapshot = readNavTracker()

        when (decision.destination) {
            RouteDestination.SECURITY_WARNING -> {
                val isBlocklisted = decision.classification == UrlClassification.BLOCKLISTED
                if (!isBlocklisted &&
                    decision.classification == UrlClassification.SUSPICIOUS &&
                    isAllowedSuspiciousHost(targetCanonicalHost, trackerSnapshot.allowedSuspiciousHost) &&
                    DefaultBrowserManager.isHttpOrHttpsUrl(decision.normalizedUrl)
                ) {
                    cancelActiveTokenInspection()
                    val updatedTracker = updateNavTracker { prev ->
                        prev.copy(
                            navigationEpoch = prev.navigationEpoch + 1L,
                            navigationEpochAtMs = nowMs,
                            pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, decision.normalizedUrl),
                            pendingTargetUrl = decision.normalizedUrl,
                            pendingTargetConfirmedStarted = false,
                            hasCommittedCurrentPage = false,
                            returnedHomeFromBrowser = false,
                            pendingProceedSuspiciousUrl = null,
                            pendingTokenContinueUrl = null,
                            approvedTokenDecisionKeys = emptySet(),
                            approvedDecisionCommitted = false,
                            lastDismissedDecisionKey = null,
                        )
                    }
                    _uiState.update { current ->
                        current.copy(
                            browserNavigationNonce = updatedTracker.navigationEpoch,
                            approvedTokenDecisionKey = null,
                            isLoadingTokenReview = false,
                            tokenSheet = InstantTokenSheetState(),
                            browserState = current.browserState.copy(
                                currentUrl = decision.normalizedUrl,
                                currentHost = resolvedHost,
                                domainLabel = label,
                                suspiciousSiteSheet = null,
                                statusMessage = null,
                                errorMessage = null,
                                isLoadingPage = true,
                                approvedTokenDecisionKey = null,
                                navigationNonce = updatedTracker.navigationEpoch,
                            ),
                        )
                    }
                    return
                }

                cancelActiveTokenInspection()
                updateNavTracker { prev ->
                    prev.copy(
                        allowedSuspiciousHost = null,
                        pendingProceedSuspiciousUrl = if (isBlocklisted) null else decision.normalizedUrl,
                        pendingTokenContinueUrl = null,
                        approvedTokenDecisionKeys = emptySet(),
                        approvedDecisionCommitted = false,
                        lastDismissedDecisionKey = null,
                    )
                }
                _uiState.update { current ->
                    current.copy(
                        approvedTokenDecisionKey = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = buildSuspiciousWebsiteInfo(
                                decision = decision,
                                fallbackHost = trimmed,
                            ),
                            statusMessage = null,
                            errorMessage = null,
                            isLoadingPage = false,
                            approvedTokenDecisionKey = null,
                        ),
                    )
                }
            }
            RouteDestination.TOKEN_OR_TX_REVIEW -> {
                if (matchesApprovedTokenDecision(decision.decisionKey) &&
                    DefaultBrowserManager.isHttpOrHttpsUrl(decision.normalizedUrl)
                ) {
                    cancelActiveTokenInspection()
                    val activeKey = _uiState.value.approvedTokenDecisionKey ?: decision.decisionKey
                    val updatedTracker = updateNavTracker { prev ->
                        prev.copy(
                            navigationEpoch = prev.navigationEpoch + 1L,
                            navigationEpochAtMs = nowMs,
                            pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, decision.normalizedUrl),
                            pendingTargetUrl = decision.normalizedUrl,
                            pendingTargetConfirmedStarted = false,
                            hasCommittedCurrentPage = false,
                            returnedHomeFromBrowser = false,
                            allowedSuspiciousHost = null,
                            pendingProceedSuspiciousUrl = null,
                            pendingTokenContinueUrl = null,
                            lastDismissedDecisionKey = null,
                        )
                    }
                    _uiState.update { current ->
                        current.copy(
                            browserNavigationNonce = updatedTracker.navigationEpoch,
                            approvedTokenDecisionKey = activeKey,
                            isLoadingTokenReview = false,
                            tokenSheet = InstantTokenSheetState(),
                            browserState = current.browserState.copy(
                                currentUrl = decision.normalizedUrl,
                                currentHost = resolvedHost,
                                domainLabel = label,
                                suspiciousSiteSheet = null,
                                statusMessage = null,
                                errorMessage = null,
                                isLoadingPage = true,
                                approvedTokenDecisionKey = activeKey,
                                navigationNonce = updatedTracker.navigationEpoch,
                            ),
                        )
                    }
                } else {
                    clearApprovedTokenDecision()
                    updateNavTracker { prev ->
                        prev.copy(
                            allowedSuspiciousHost = null,
                            pendingProceedSuspiciousUrl = null,
                            lastDismissedDecisionKey = null,
                        )
                    }
                    _uiState.update { current ->
                        current.copy(
                            browserState = current.browserState.copy(
                                suspiciousSiteSheet = null,
                                statusMessage = null,
                                errorMessage = null,
                                isLoadingPage = false,
                            ),
                        )
                    }
                    handleBrowserTokenOrTxDecision(decision, triggeredFromSpa = false)
                }
            }
            RouteDestination.INTERNAL_DAPP_BROWSER,
            RouteDestination.EXTERNAL_OR_NORMAL_WEB -> {
                if (!DefaultBrowserManager.isHttpOrHttpsUrl(decision.normalizedUrl)) return
                cancelActiveTokenInspection()
                val keepSuspiciousHost = isAllowedSuspiciousHost(
                    targetCanonicalHost,
                    trackerSnapshot.allowedSuspiciousHost,
                )
                val updatedTracker = updateNavTracker { prev ->
                    prev.copy(
                        navigationEpoch = prev.navigationEpoch + 1L,
                        navigationEpochAtMs = nowMs,
                        pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, decision.normalizedUrl),
                        pendingTargetUrl = decision.normalizedUrl,
                        pendingTargetConfirmedStarted = false,
                        hasCommittedCurrentPage = false,
                        returnedHomeFromBrowser = false,
                        allowedSuspiciousHost = if (keepSuspiciousHost) prev.allowedSuspiciousHost else null,
                        pendingProceedSuspiciousUrl = null,
                        pendingTokenContinueUrl = null,
                        approvedTokenDecisionKeys = emptySet(),
                        approvedDecisionCommitted = false,
                        lastDismissedDecisionKey = null,
                    )
                }
                _uiState.update { current ->
                    current.copy(
                        browserNavigationNonce = updatedTracker.navigationEpoch,
                        approvedTokenDecisionKey = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                        browserState = current.browserState.copy(
                            currentUrl = decision.normalizedUrl,
                            currentHost = resolvedHost,
                            domainLabel = label,
                            suspiciousSiteSheet = null,
                            statusMessage = null,
                            errorMessage = null,
                            isLoadingPage = true,
                            approvedTokenDecisionKey = null,
                            navigationNonce = updatedTracker.navigationEpoch,
                        ),
                    )
                }
            }
        }
    }

    fun onBrowserPageUrlChanged(url: String?) {
        val clean = url?.trim().orEmpty()
        if (clean.isEmpty() || !DefaultBrowserManager.isHttpOrHttpsUrl(clean)) return
        // Never resurrect WebView after returning to Browser Home
        if (_uiState.value.browserState.currentUrl.isNullOrBlank()) return
        val trackerSnapshot = readNavTracker()
        // Drop delayed callbacks from the outgoing page right after starting a new navigation
        if (isStaleOutgoingCallback(clean, trackerSnapshot)) return

        val decision = UnifiedUrlRouter.route(clean, GateInvocationSource.LINK_CLICK)
        val analysis = decision.domainAnalysis
        val label = if (clean == BrowserFirewallBridge.DEMO_DAPP_URL) {
            DomainRiskLabel.KNOWN_DOMAIN
        } else {
            analysis.trustLabel.toBrowserLabel()
        }
        val targetHost = canonicalHostKey(analysis.normalizedHost.ifBlank { decision.normalizedHost })

        updateNavTracker { prev ->
            val clearSuspicious = prev.allowedSuspiciousHost != null &&
                targetHost.isNotEmpty() &&
                !isAllowedSuspiciousHost(targetHost, prev.allowedSuspiciousHost) &&
                !isChallengeRedirectUrl(clean, targetHost)
            val isApprovedTarget = decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
                matchesApprovedTokenDecision(decision.decisionKey)
            prev.copy(
                pendingTargetConfirmedStarted = true,
                pendingOutgoingUrl = null,
                allowedSuspiciousHost = if (clearSuspicious) null else prev.allowedSuspiciousHost,
                approvedDecisionCommitted = prev.approvedDecisionCommitted || isApprovedTarget,
            )
        }

        // Preserve approvedTokenDecisionKey across same-host redirects (http->https, www., ?tab=,
        // Cloudflare challenges) until navigating to a different destination or bare homepage.
        val activeApprovedKey = _uiState.value.approvedTokenDecisionKey
        if (activeApprovedKey != null &&
            !shouldPreserveApprovedTokenDecisionOnRedirect(clean, decision, activeApprovedKey)
        ) {
            clearApprovedTokenDecision()
        }
        _uiState.update { current ->
            if (current.browserState.currentUrl.isNullOrBlank()) return@update current
            current.copy(
                browserState = current.browserState.copy(
                    currentUrl = clean,
                    currentHost = analysis.normalizedHost.ifBlank { current.browserState.currentHost },
                    domainLabel = label,
                ),
            )
        }
        if (clean != BrowserFirewallBridge.DEMO_DAPP_URL) {
            recordBrowserHistoryIfChanged(clean)
        }
    }

    fun onBrowserPageFinished(url: String?) {
        val clean = url?.trim().orEmpty()
        if (clean.isEmpty() || !DefaultBrowserManager.isHttpOrHttpsUrl(clean)) {
            _uiState.update { current ->
                if (current.browserState.isLoadingPage) {
                    current.copy(browserState = current.browserState.copy(isLoadingPage = false))
                } else {
                    current
                }
            }
            return
        }
        if (_uiState.value.browserState.currentUrl.isNullOrBlank()) {
            _uiState.update { current ->
                if (current.browserState.isLoadingPage) {
                    current.copy(browserState = current.browserState.copy(isLoadingPage = false))
                } else {
                    current
                }
            }
            return
        }
        val trackerSnapshot = readNavTracker()
        if (isStaleOutgoingCallback(clean, trackerSnapshot)) return

        val decision = UnifiedUrlRouter.route(clean, GateInvocationSource.LINK_CLICK)
        val activeApprovedKey = _uiState.value.approvedTokenDecisionKey
        val finishedOnApprovedToken = activeApprovedKey != null &&
            decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
            matchesApprovedTokenDecision(decision.decisionKey)
        val shouldClearApproved = activeApprovedKey != null &&
            !finishedOnApprovedToken &&
            !shouldPreserveApprovedTokenDecisionOnRedirect(clean, decision, activeApprovedKey)

        updateNavTracker { prev ->
            prev.copy(
                hasCommittedCurrentPage = true,
                pendingTargetConfirmedStarted = true,
                pendingOutgoingUrl = null,
                approvedDecisionCommitted = when {
                    shouldClearApproved -> false
                    finishedOnApprovedToken -> true
                    else -> prev.approvedDecisionCommitted
                },
                approvedTokenDecisionKeys = if (shouldClearApproved) emptySet() else prev.approvedTokenDecisionKeys,
                pendingTokenContinueUrl = if (!_uiState.value.tokenSheet.isVisible &&
                    (finishedOnApprovedToken || shouldClearApproved)
                ) {
                    null
                } else {
                    prev.pendingTokenContinueUrl
                },
            )
        }

        _uiState.update { current ->
            current.copy(
                approvedTokenDecisionKey = if (shouldClearApproved) null else current.approvedTokenDecisionKey,
                browserState = current.browserState.copy(
                    isLoadingPage = false,
                    approvedTokenDecisionKey = if (shouldClearApproved) {
                        null
                    } else {
                        current.browserState.approvedTokenDecisionKey
                    },
                ),
            )
        }
    }

    fun shouldAllowBrowserNavigation(targetUrl: String): Boolean {
        val clean = targetUrl.trim()
        if (clean.isEmpty()) return false
        val decision = UnifiedUrlRouter.route(clean, GateInvocationSource.LINK_CLICK)
        val analysis = decision.domainAnalysis
        val targetHost = canonicalHostKey(analysis.normalizedHost.ifBlank { decision.normalizedHost })
        val trackerSnapshot = readNavTracker()

        return when (decision.destination) {
            RouteDestination.SECURITY_WARNING -> {
                val isBlocklisted = decision.classification == UrlClassification.BLOCKLISTED
                if (!isBlocklisted &&
                    decision.classification == UrlClassification.SUSPICIOUS &&
                    isAllowedSuspiciousHost(targetHost, trackerSnapshot.allowedSuspiciousHost)
                ) {
                    if (!sameCanonicalBrowserUrl(clean, trackerSnapshot.pendingOutgoingUrl)) {
                        updateNavTracker { prev ->
                            prev.copy(
                                pendingTargetConfirmedStarted = true,
                                pendingOutgoingUrl = null,
                            )
                        }
                    }
                    return true
                }
                cancelActiveTokenInspection()
                updateNavTracker { prev ->
                    prev.copy(
                        allowedSuspiciousHost = null,
                        pendingProceedSuspiciousUrl = if (isBlocklisted) null else decision.normalizedUrl,
                        pendingTokenContinueUrl = null,
                        approvedTokenDecisionKeys = emptySet(),
                        approvedDecisionCommitted = false,
                    )
                }
                _uiState.update { current ->
                    current.copy(
                        approvedTokenDecisionKey = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = buildSuspiciousWebsiteInfo(
                                decision = decision,
                                fallbackHost = clean,
                            ),
                            isLoadingPage = false,
                            approvedTokenDecisionKey = null,
                        ),
                    )
                }
                false
            }
            RouteDestination.TOKEN_OR_TX_REVIEW -> {
                if (matchesApprovedTokenDecision(decision.decisionKey)) {
                    updateNavTracker { prev ->
                        prev.copy(
                            pendingTargetConfirmedStarted = true,
                            pendingOutgoingUrl = null,
                        )
                    }
                    true
                } else {
                    clearApprovedTokenDecision()
                    updateNavTracker { prev ->
                        prev.copy(
                            allowedSuspiciousHost = null,
                            pendingProceedSuspiciousUrl = null,
                        )
                    }
                    val currentSheet = _uiState.value.tokenSheet
                    if (currentSheet.isVisible &&
                        matchesDecisionKey(currentSheet.decisionKey, decision.decisionKey)
                    ) {
                        _uiState.update { current ->
                            current.copy(
                                browserState = current.browserState.copy(
                                    suspiciousSiteSheet = null,
                                    isLoadingPage = false,
                                ),
                            )
                        }
                        return false
                    }
                    _uiState.update { current ->
                        current.copy(
                            browserState = current.browserState.copy(
                                suspiciousSiteSheet = null,
                                isLoadingPage = false,
                            ),
                        )
                    }
                    handleBrowserTokenOrTxDecision(decision, triggeredFromSpa = false)
                    false
                }
            }
            RouteDestination.INTERNAL_DAPP_BROWSER,
            RouteDestination.EXTERNAL_OR_NORMAL_WEB -> {
                updateNavTracker { prev ->
                    val clearSuspicious = prev.allowedSuspiciousHost != null &&
                        targetHost.isNotEmpty() &&
                        !isAllowedSuspiciousHost(targetHost, prev.allowedSuspiciousHost) &&
                        !isChallengeRedirectUrl(clean, targetHost)
                    val confirmsStart = prev.pendingTargetUrl != null &&
                        !sameCanonicalBrowserUrl(clean, prev.pendingOutgoingUrl)
                    prev.copy(
                        allowedSuspiciousHost = if (clearSuspicious) null else prev.allowedSuspiciousHost,
                        pendingTargetConfirmedStarted = prev.pendingTargetConfirmedStarted || confirmsStart,
                        pendingOutgoingUrl = if (confirmsStart) null else prev.pendingOutgoingUrl,
                    )
                }
                // Preserve approvedTokenDecisionKey across intermediate redirects (http->https,
                // www., ?tab=, Cloudflare challenges); cleared when committed to a different page
                // or on brand-new navigateBrowserUrl() / goBrowserHome().
                true
            }
        }
    }

    fun onBrowserSpaRouteCandidate(targetUrl: String) {
        val clean = targetUrl.trim()
        if (clean.isEmpty()) return
        val stateSnapshot = _uiState.value
        if (stateSnapshot.currentDestination != AppDestination.BROWSER) return
        val trackerSnapshot = readNavTracker()
        if (trackerSnapshot.returnedHomeFromBrowser && stateSnapshot.browserState.currentUrl.isNullOrBlank()) {
            return
        }
        if (isStaleOutgoingCallback(clean, trackerSnapshot)) return

        val decision = UnifiedUrlRouter.route(clean, GateInvocationSource.LINK_CLICK)
        val targetHost = canonicalHostKey(decision.domainAnalysis.normalizedHost.ifBlank { decision.normalizedHost })
        when (decision.destination) {
            RouteDestination.SECURITY_WARNING -> {
                val isBlocklisted = decision.classification == UrlClassification.BLOCKLISTED
                if (!isBlocklisted &&
                    decision.classification == UrlClassification.SUSPICIOUS &&
                    isAllowedSuspiciousHost(targetHost, trackerSnapshot.allowedSuspiciousHost)
                ) {
                    return
                }
                cancelActiveTokenInspection()
                updateNavTracker { prev ->
                    prev.copy(
                        allowedSuspiciousHost = null,
                        pendingProceedSuspiciousUrl = if (isBlocklisted) null else decision.normalizedUrl,
                        pendingTokenContinueUrl = null,
                        approvedTokenDecisionKeys = emptySet(),
                        approvedDecisionCommitted = false,
                    )
                }
                _uiState.update { current ->
                    current.copy(
                        approvedTokenDecisionKey = null,
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = buildSuspiciousWebsiteInfo(
                                decision = decision,
                                fallbackHost = clean,
                            ),
                            isLoadingPage = false,
                            approvedTokenDecisionKey = null,
                        ),
                    )
                }
            }
            RouteDestination.TOKEN_OR_TX_REVIEW -> {
                if (matchesApprovedTokenDecision(decision.decisionKey)) {
                    return
                }
                val currentSheet = stateSnapshot.tokenSheet
                if (currentSheet.isVisible &&
                    matchesDecisionKey(currentSheet.decisionKey, decision.decisionKey)
                ) {
                    return
                }
                if (isRecentlyDismissedSpaDecision(decision.decisionKey, trackerSnapshot)) {
                    return
                }
                _uiState.update { current ->
                    current.copy(
                        browserState = current.browserState.copy(
                            suspiciousSiteSheet = null,
                            isLoadingPage = false,
                        ),
                    )
                }
                handleBrowserTokenOrTxDecision(decision, triggeredFromSpa = true)
            }
            RouteDestination.INTERNAL_DAPP_BROWSER,
            RouteDestination.EXTERNAL_OR_NORMAL_WEB -> {
                val activeApprovedKey = stateSnapshot.approvedTokenDecisionKey
                if (activeApprovedKey != null &&
                    !shouldPreserveApprovedTokenDecisionOnRedirect(clean, decision, activeApprovedKey)
                ) {
                    clearApprovedTokenDecision()
                }
            }
        }
    }

    fun continueTokenToBrowserWebsite(urlOverride: String? = null) {
        val stateSnapshot = _uiState.value
        val sheet = stateSnapshot.tokenSheet
        val trackerSnapshot = readNavTracker()
        val targetUrl = urlOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: sheet.originalUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: trackerSnapshot.pendingTokenContinueUrl?.trim()?.takeIf { it.isNotEmpty() }
        if (targetUrl == null) {
            dismissTokenSheet()
            return
        }

        cancelActiveTokenInspection()
        val decision = UnifiedUrlRouter.route(targetUrl, GateInvocationSource.LINK_CLICK)
        val analysis = decision.domainAnalysis
        val resolvedHost = analysis.normalizedHost.ifBlank { decision.normalizedHost }
        val targetCanonicalHost = canonicalHostKey(resolvedHost)
        val currentCanonicalHost = canonicalHostKey(stateSnapshot.browserState.currentHost)
        val isCrossOrigin = currentCanonicalHost.isNotEmpty() &&
            targetCanonicalHost.isNotEmpty() &&
            currentCanonicalHost != targetCanonicalHost

        if (decision.destination == RouteDestination.SECURITY_WARNING) {
            val isBlocklisted = decision.classification == UrlClassification.BLOCKLISTED
            cancelPendingBrowserWalletInteraction(rejectPending = true)
            updateNavTracker { prev ->
                prev.copy(
                    allowedSuspiciousHost = null,
                    pendingProceedSuspiciousUrl = if (isBlocklisted) null else decision.normalizedUrl,
                    pendingTokenContinueUrl = null,
                    approvedTokenDecisionKeys = emptySet(),
                    approvedDecisionCommitted = false,
                    lastDismissedDecisionKey = null,
                )
            }
            if (stateSnapshot.currentDestination != AppDestination.BROWSER) {
                backStack.addLast(stateSnapshot.currentDestination)
            }
            _uiState.update { current ->
                current.copy(
                    currentDestination = AppDestination.BROWSER,
                    approvedTokenDecisionKey = null,
                    isQrScannerOpen = false,
                    scanSuspiciousSiteSheet = null,
                    scanUnsupportedInputError = null,
                    inputBannerMessage = null,
                    isLoadingTokenReview = false,
                    tokenSheet = InstantTokenSheetState(),
                    browserState = current.browserState.copy(
                        suspiciousSiteSheet = buildSuspiciousWebsiteInfo(
                            decision = decision,
                            fallbackHost = targetUrl,
                        ),
                        statusMessage = null,
                        errorMessage = null,
                        isLoadingPage = false,
                        approvedTokenDecisionKey = null,
                    ),
                )
            }
            return
        }

        if (!DefaultBrowserManager.isHttpOrHttpsUrl(decision.normalizedUrl)) {
            dismissTokenSheet()
            return
        }

        cancelPendingBrowserWalletInteraction(rejectPending = isCrossOrigin)

        val decisionKey = decision.decisionKey ?: sheet.decisionKey
        val resolvedMintKey = sheet.mint?.takeIf { it.isNotBlank() }?.let { resolvedMint ->
            targetCanonicalHost.takeIf { it.isNotEmpty() }?.let { host ->
                "$host:token:$resolvedMint:${sheet.cluster.name}"
            }
        }
        val approvedKeys = buildApprovedDecisionKeySet(decisionKey, sheet.decisionKey, resolvedMintKey)
        val priorUrl = stateSnapshot.browserState.currentUrl
        val nowMs = System.currentTimeMillis()
        if (stateSnapshot.currentDestination != AppDestination.BROWSER) {
            backStack.addLast(stateSnapshot.currentDestination)
        }
        val updatedTracker = updateNavTracker { prev ->
            prev.copy(
                navigationEpoch = prev.navigationEpoch + 1L,
                navigationEpochAtMs = nowMs,
                pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, decision.normalizedUrl),
                pendingTargetUrl = decision.normalizedUrl,
                pendingTargetConfirmedStarted = false,
                hasCommittedCurrentPage = false,
                returnedHomeFromBrowser = false,
                allowedSuspiciousHost = null,
                pendingProceedSuspiciousUrl = null,
                pendingTokenContinueUrl = null,
                approvedTokenDecisionKeys = approvedKeys,
                approvedDecisionCommitted = false,
                lastDismissedDecisionKey = null,
            )
        }
        _uiState.update { current ->
            current.copy(
                currentDestination = AppDestination.BROWSER,
                browserNavigationNonce = updatedTracker.navigationEpoch,
                approvedTokenDecisionKey = decisionKey,
                isQrScannerOpen = false,
                scanSuspiciousSiteSheet = null,
                scanUnsupportedInputError = null,
                inputBannerMessage = null,
                isLoadingTokenReview = false,
                tokenSheet = InstantTokenSheetState(),
                browserState = current.browserState.copy(
                    currentUrl = decision.normalizedUrl,
                    currentHost = resolvedHost,
                    domainLabel = analysis.trustLabel.toBrowserLabel(),
                    suspiciousSiteSheet = null,
                    statusMessage = null,
                    errorMessage = null,
                    isLoadingPage = true,
                    approvedTokenDecisionKey = decisionKey,
                    navigationNonce = updatedTracker.navigationEpoch,
                ),
            )
        }
    }

    private fun handleBrowserTokenOrTxDecision(
        decision: RoutedUrlDecision,
        triggeredFromSpa: Boolean,
    ) {
        when (val target = decision.parsedTarget) {
            is GateTarget.TokenInspection -> {
                inspectToken(
                    mint = target.mint,
                    cluster = target.cluster,
                    openSheet = true,
                    originalUrl = target.originalUrl ?: decision.normalizedUrl,
                    source = "BROWSER_LINK",
                    verifyAccountType = target.verifyAccountType,
                    decisionKey = decision.decisionKey ?: UnifiedUrlRouter.tokenDecisionKey(target),
                    triggeredFromBrowserSpa = triggeredFromSpa,
                )
            }
            is GateTarget.PoolUrlTarget -> {
                inspectPoolUrl(
                    dex = target.dex,
                    pool = target.poolAddress,
                    originalUrl = target.originalUrl,
                    source = "BROWSER_LINK",
                    decisionKey = decision.decisionKey ?: UnifiedUrlRouter.tokenDecisionKey(target),
                    triggeredFromBrowserSpa = triggeredFromSpa,
                )
            }
            is GateTarget.SquadsProposal -> {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                _uiState.update {
                    it.copy(
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                    )
                }
                openSquadsProposal(
                    multisigPda = target.multisigPda,
                    transactionIndex = target.transactionIndex,
                    cluster = target.cluster,
                )
            }
            is GateTarget.SolanaPayRequest -> {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                _uiState.update {
                    it.copy(
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                    )
                }
                reviewSolanaUri(target.rawInput)
            }
            is GateTarget.RawTransactionReview -> {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                _uiState.update {
                    it.copy(
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                    )
                }
                reviewRawTransaction(
                    base64Tx = target.transactionBase64,
                    cluster = target.cluster,
                )
            }
            else -> {
                cancelActiveTokenInspection()
                updateNavTracker { it.copy(pendingTokenContinueUrl = null) }
                _uiState.update {
                    it.copy(
                        isLoadingTokenReview = false,
                        tokenSheet = InstantTokenSheetState(),
                    )
                }
            }
        }
    }

    private fun cancelActiveTokenInspection() {
        tokenInspectGeneration.incrementAndGet()
        tokenInspectJob?.cancel()
        tokenInspectJob = null
    }

    private fun shouldPreserveApprovedTokenDecisionOnRedirect(
        url: String,
        decision: RoutedUrlDecision,
        activeApprovedKey: String,
    ): Boolean {
        if (decision.destination == RouteDestination.SECURITY_WARNING) {
            return false
        }
        if (decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW) {
            return matchesApprovedTokenDecision(decision.decisionKey)
        }
        val trimmed = url.trim()
        if (trimmed.equals("about:blank", ignoreCase = true)) {
            return true
        }
        val host = canonicalHostKey(decision.normalizedHost)
        if (isChallengeRedirectUrl(trimmed, host)) {
            return true
        }
        val rawApprovedHost = canonicalHostKey(activeApprovedKey.substringBefore(':'))
        val fallbackTargetHost = readNavTracker().pendingTargetUrl?.let { target ->
            canonicalHostKey(LocalDomainAnalyzer.extractHostnameOnly(target))
        }.orEmpty()
        val approvedHost = if (rawApprovedHost.contains('.')) rawApprovedHost else fallbackTargetHost
        val isSameHost = approvedHost.isNotEmpty() &&
            host.isNotEmpty() &&
            (host == approvedHost || host.endsWith(".$approvedHost") || approvedHost.endsWith(".$host"))
        if (!isSameHost) {
            return false
        }
        val (path, query) = extractRawPathAndQuery(trimmed)
        val isBareRootHomepage = (path.isEmpty() || path == "/") && query.isEmpty()
        return !isBareRootHomepage
    }

    private fun clearApprovedTokenDecision() {
        updateNavTracker { prev ->
            prev.copy(
                pendingTokenContinueUrl = null,
                approvedTokenDecisionKeys = emptySet(),
                approvedDecisionCommitted = false,
            )
        }
        _uiState.update { current ->
            if (current.approvedTokenDecisionKey != null || current.browserState.approvedTokenDecisionKey != null) {
                current.copy(
                    approvedTokenDecisionKey = null,
                    browserState = current.browserState.copy(
                        approvedTokenDecisionKey = null,
                    ),
                )
            } else {
                current
            }
        }
    }

    fun goBrowserHome() {
        cancelActiveTokenInspection()
        cancelPendingBrowserWalletInteraction(rejectPending = true)
        val nowMs = System.currentTimeMillis()
        val updatedTracker = updateNavTracker { prev ->
            prev.copy(
                navigationEpoch = prev.navigationEpoch + 1L,
                navigationEpochAtMs = nowMs,
                pendingOutgoingUrl = null,
                pendingTargetUrl = null,
                pendingTargetConfirmedStarted = false,
                hasCommittedCurrentPage = false,
                returnedHomeFromBrowser = true,
                allowedSuspiciousHost = null,
                pendingProceedSuspiciousUrl = null,
                pendingTokenContinueUrl = null,
                approvedTokenDecisionKeys = emptySet(),
                approvedDecisionCommitted = false,
                lastDismissedDecisionKey = null,
            )
        }
        _uiState.update { current ->
            current.copy(
                browserNavigationNonce = updatedTracker.navigationEpoch,
                approvedTokenDecisionKey = null,
                isLoadingTokenReview = false,
                tokenSheet = InstantTokenSheetState(),
                browserState = current.browserState.copy(
                    currentUrl = null,
                    currentHost = "",
                    domainLabel = DomainRiskLabel.UNKNOWN,
                    suspiciousSiteSheet = null,
                    pendingConnectReview = null,
                    pendingMessageReview = null,
                    pendingTransactionImpact = null,
                    statusMessage = null,
                    errorMessage = null,
                    isLoadingPage = false,
                    isProcessingWallet = false,
                    approvedTokenDecisionKey = null,
                    navigationNonce = updatedTracker.navigationEpoch,
                ),
            )
        }
    }

    fun dismissSuspiciousSiteSheet() {
        updateNavTracker { it.copy(pendingProceedSuspiciousUrl = null) }
        _uiState.update { current ->
            current.copy(
                browserState = current.browserState.copy(
                    suspiciousSiteSheet = null,
                    isLoadingPage = false,
                ),
            )
        }
    }

    fun proceedSuspiciousBrowserUrl() {
        val targetUrl = synchronized(browserNavLock) {
            val url = navTracker.pendingProceedSuspiciousUrl
            navTracker = navTracker.copy(pendingProceedSuspiciousUrl = null)
            url
        } ?: return
        val decision = UnifiedUrlRouter.route(targetUrl, GateInvocationSource.LINK_CLICK)
        if (decision.classification == UrlClassification.BLOCKLISTED ||
            !DefaultBrowserManager.isHttpOrHttpsUrl(decision.normalizedUrl)
        ) {
            _uiState.update { current ->
                current.copy(
                    browserState = current.browserState.copy(
                        suspiciousSiteSheet = null,
                        isLoadingPage = false,
                    ),
                )
            }
            return
        }
        cancelActiveTokenInspection()
        val analysis = decision.domainAnalysis
        val resolvedHost = analysis.normalizedHost.ifBlank { decision.normalizedHost }
        val canonicalHost = canonicalHostKey(resolvedHost)
        val currentCanonicalHost = canonicalHostKey(_uiState.value.browserState.currentHost)
        val isCrossOrigin = currentCanonicalHost.isNotEmpty() &&
            canonicalHost.isNotEmpty() &&
            currentCanonicalHost != canonicalHost
        cancelPendingBrowserWalletInteraction(rejectPending = isCrossOrigin)

        val priorUrl = _uiState.value.browserState.currentUrl
        val nowMs = System.currentTimeMillis()
        val updatedTracker = updateNavTracker { prev ->
            prev.copy(
                navigationEpoch = prev.navigationEpoch + 1L,
                navigationEpochAtMs = nowMs,
                pendingOutgoingUrl = outgoingUrlIfDifferent(priorUrl, decision.normalizedUrl),
                pendingTargetUrl = decision.normalizedUrl,
                pendingTargetConfirmedStarted = false,
                hasCommittedCurrentPage = false,
                returnedHomeFromBrowser = false,
                allowedSuspiciousHost = canonicalHost.ifEmpty { null },
                pendingTokenContinueUrl = null,
                approvedTokenDecisionKeys = emptySet(),
                approvedDecisionCommitted = false,
                lastDismissedDecisionKey = null,
            )
        }
        _uiState.update { current ->
            current.copy(
                browserNavigationNonce = updatedTracker.navigationEpoch,
                approvedTokenDecisionKey = null,
                isLoadingTokenReview = false,
                tokenSheet = InstantTokenSheetState(),
                browserState = current.browserState.copy(
                    currentUrl = decision.normalizedUrl,
                    currentHost = resolvedHost,
                    domainLabel = analysis.trustLabel.toBrowserLabel(),
                    suspiciousSiteSheet = null,
                    statusMessage = null,
                    errorMessage = null,
                    isLoadingPage = true,
                    approvedTokenDecisionKey = null,
                    navigationNonce = updatedTracker.navigationEpoch,
                ),
            )
        }
    }

    fun clearBrowserBanner() {
        val ctrlState = browserFirewallController.uiState.value
        if (!ctrlState.lastErrorMessage.isNullOrBlank()) {
            dismissedControllerErrorMessage = ctrlState.lastErrorMessage
        }
        if (!ctrlState.lastEventMessage.isNullOrBlank()) {
            dismissedControllerEventMessage = ctrlState.lastEventMessage
        }
        browserFirewallController.clearMessages()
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
            UnifiedUrlRouter.route(host, GateInvocationSource.LINK_CLICK).domainAnalysis.trustLabel.toBrowserLabel()
        }

    fun approvePendingBrowserRequest(host: ComponentActivity) {
        dismissedControllerErrorMessage = null
        dismissedControllerEventMessage = null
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
                markWalletExposureStaleOrRefreshIfVisible()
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

        val rawError = ctrl.lastErrorMessage?.takeIf { it.isNotBlank() }
        val rawEvent = ctrl.lastEventMessage?.takeIf { it.isNotBlank() }
        if (rawError == null) {
            dismissedControllerErrorMessage = null
        }
        if (rawEvent == null) {
            dismissedControllerEventMessage = null
        }
        val effectiveError = rawError?.takeUnless { it == dismissedControllerErrorMessage }
        val effectiveStatus = if (effectiveError != null) {
            null
        } else {
            rawEvent?.takeUnless { it == dismissedControllerEventMessage }
        }

        if (pending == null) {
            browserImpactJob?.cancel()
            _uiState.update { current ->
                current.copy(
                    connectedWebsites = ctrl.connectedOrigins.toList(),
                    browserState = current.browserState.copy(
                        connectedWalletAddress = connectedWallet,
                        activeCluster = cluster,
                        isProcessingWallet = ctrl.isProcessingWallet,
                        statusMessage = effectiveStatus,
                        errorMessage = effectiveError,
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
                            statusMessage = effectiveStatus,
                            errorMessage = effectiveError,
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
                            statusMessage = effectiveStatus,
                            errorMessage = effectiveError,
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
                            statusMessage = effectiveStatus,
                            errorMessage = effectiveError,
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
                            statusMessage = effectiveStatus,
                            errorMessage = effectiveError,
                            pendingConnectReview = null,
                            pendingMessageReview = null,
                            pendingTransactionImpact = initial,
                        ),
                    )
                }
                browserImpactJob?.cancel()
                browserImpactJob = scope.launch(workDispatcher) {
                    val mints = (
                        initial.sendItems.mapNotNull { it.mint } +
                            initial.receiveItems.mapNotNull { it.mint } +
                            initial.permissionChanges.mapNotNull { it.mint } +
                            _uiState.value.walletExposure.tokenRows.map { it.mint }
                        ).distinct()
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
        val assetChanges = ArrayList<AssetChangeItem>()
        val permissionChanges = ArrayList<PermissionItem>()
        val resolvedInstructions = ArrayList<ResolvedInstruction>()
        val warnings = ArrayList<String>()
        val techLines = ArrayList<String>()
        var poisoningInfo: AddressPoisoningInfo? = null

        val knownAddresses = buildList {
            _uiState.value.wallet.connectedAddress?.let(::add)
            _uiState.value.history.mapNotNull { it.multisigPda }.forEach(::add)
        }.distinct()

        val exposureRows = _uiState.value.walletExposure.tokenRows
        val balancesByAccount = HashMap<String, TokenBalanceContext>()
        val balancesByMint = HashMap<String, TokenBalanceContext>()
        for (row in exposureRows) {
            val raw = runCatching { BigDecimal(row.balanceUi).movePointRight(6).toLong().coerceAtLeast(0L).toULong() }
                .getOrDefault(0UL)
            val ctx = TokenBalanceContext(
                mint = row.mint,
                tokenAccount = row.tokenAccount,
                balanceRaw = raw,
                decimals = 6,
                symbol = row.symbol,
            )
            balancesByAccount[row.tokenAccount] = ctx
            balancesByMint.putIfAbsent(row.mint, ctx)
        }

        techLines.add("RPC method: ${request.method.wireName}")
        techLines.add("Transactions: ${request.unsignedTransactions.size} (${request.unsignedTransactions.sumOf { it.size }} bytes)")

        var ixCounter = 0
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
                resolvedInstructions.add(
                    ResolvedInstruction(
                        index = ixCounter++,
                        programId = programId,
                        accounts = ixAccounts.map { addr ->
                            ResolvedAccountKey(pubkey = addr, isSigner = false, isWritable = true)
                        },
                        data = ix.data,
                        programLabel = programId,
                    ),
                )
                when (programId) {
                    LocalSolanaPrimitives.SYSTEM_PROGRAM_ID -> {
                        if (ix.data.size >= 12 && LocalSolanaPrimitives.readU32Le(ix.data, 0) == 2u) {
                            val lamports = LocalSolanaPrimitives.readU64Le(ix.data, 4)
                            val solUi = IndependentVerificationGate.formatUnits(lamports, 9)
                            assetChanges.add(
                                AssetChangeItem(
                                    mint = LocalSolanaPrimitives.WRAPPED_SOL_MINT,
                                    symbol = "SOL",
                                    decimals = 9,
                                    direction = AssetChangeDirection.OUTGOING,
                                    sourceAccount = ixAccounts.getOrNull(0),
                                    destinationAccount = ixAccounts.getOrNull(1),
                                    requestedAmountUi = solUi,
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
                                val delegate = if (tag == 13) ixAccounts.getOrNull(2) else ixAccounts.getOrNull(1)
                                val tokenAcct = ixAccounts.getOrNull(0)
                                val mint = if (tag == 13) ixAccounts.getOrNull(1) else tokenAcct?.let { balancesByAccount[it]?.mint }
                                val rawAmount = if (ix.data.size >= 9) LocalSolanaPrimitives.readU64Le(ix.data, 1) else 0UL
                                val isUnlimited = rawAmount == ULong.MAX_VALUE
                                permissionChanges.add(
                                    PermissionItem(
                                        scope = PermissionScope.PROPOSAL_CHANGE,
                                        kind = if (isUnlimited) "SPL_APPROVE_UNLIMITED" else "DELEGATE_APPROVAL",
                                        severity = RiskSeverity.CRITICAL,
                                        title = if (isUnlimited) "Unlimited token delegate approval" else "Token delegate approval",
                                        detail = "Delegate: ${delegate ?: "unknown"}",
                                        mint = mint,
                                        authorityAddress = delegate,
                                    ),
                                )
                            }
                            6 -> {
                                val targetAcct = ixAccounts.getOrNull(0)
                                val mint = targetAcct?.let { balancesByAccount[it]?.mint }
                                permissionChanges.add(
                                    PermissionItem(
                                        scope = PermissionScope.PROPOSAL_CHANGE,
                                        kind = "SET_AUTHORITY",
                                        severity = RiskSeverity.CRITICAL,
                                        title = "Changes account or mint authority",
                                        detail = "Target: ${targetAcct ?: "unknown"}",
                                        mint = mint,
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

        val impact = TransactionEconomicImpactAnalyzer.analyze(
            cluster = cluster,
            assetChanges = assetChanges,
            permissionChanges = permissionChanges,
            instructions = resolvedInstructions,
            marketByMint = marketByMint,
            walletBalancesByMint = balancesByMint,
            walletBalancesByAccount = balancesByAccount,
        )

        return TransactionImpactInfo(
            origin = request.trustedOrigin,
            host = request.trustedHost,
            domainLabel = domainLabel,
            cluster = cluster,
            title = if (request.broadcastAndConfirm) "Sign & send transaction" else "Sign transaction",
            isBatch = request.isBatch,
            transactionCount = request.unsignedTransactions.size,
            sendItems = impact.sendItems,
            receiveItems = impact.receiveItems,
            estimatedValueChangeUsd = impact.estimatedValueChangeUsd,
            balanceExposedUsd = impact.balanceExposedUsd,
            exposureScopeLabel = impact.exposureScopeLabel,
            exposureTokenSymbol = impact.exposureTokenSymbol,
            delegateAddress = impact.delegateAddress,
            poolLiquidityUsd = impact.primaryPoolLiquidityUsd,
            priceImpactPct = impact.priceImpactPct,
            lowLiquidityWarning = impact.lowLiquidityWarning,
            highPriceImpactWarning = impact.highPriceImpactWarning,
            tokenMismatch = impact.tokenMismatches.firstOrNull(),
            addressPoisoning = poisoningInfo,
            permissionChanges = permissionChanges,
            warnings = (warnings + impact.warnings).distinct(),
            technicalDetailsLines = techLines,
            attribution = impact.attribution,
            dataTier = _uiState.value.workerHealth?.marketDataTier,
            isProcessing = isProcessing,
            simulationOnly = request.simulationOnly,
            simulationReason = request.simulationReason,
        )
    }

    // -------------------------------------------------------------------------
    // Wallet Exposure Scanner & SPL Revoke Flow (Pillar 4)
    // -------------------------------------------------------------------------

    fun refreshWalletExposure() {
        refreshWalletExposureInternal(userInitiated = true)
    }

    private fun triggerDeferredWalletDataRefreshIfNeeded() {
        val wallet = _uiState.value.wallet
        val connectedAddr = wallet.connectedAddress?.takeIf { it.isNotBlank() } ?: return
        val scanKey = connectedAddr to wallet.activeCluster
        if (lastExposureScanKey != scanKey || pendingExposureScanKey == scanKey) {
            refreshWalletExposureInternal(userInitiated = false)
        }
        if (lastSgtWalletAddress != connectedAddr ||
            (_uiState.value.sgtStatus == null && !_uiState.value.isLoadingSgt)
        ) {
            launchSgtVerification(connectedAddr)
        }
    }

    private fun markWalletExposureStaleOrRefreshIfVisible() {
        val wallet = _uiState.value.wallet
        val connectedAddr = wallet.connectedAddress?.takeIf { it.isNotBlank() } ?: return
        val scanKey = connectedAddr to wallet.activeCluster
        lastExposureScanKey = null
        pendingExposureScanKey = scanKey
        if (_uiState.value.currentDestination == AppDestination.WALLET) {
            refreshWalletExposureInternal(userInitiated = false)
        }
    }

    private fun refreshWalletExposureInternal(userInitiated: Boolean) {
        val walletAddress = _uiState.value.wallet.connectedAddress?.takeIf { it.isNotBlank() }
        val cluster = _uiState.value.wallet.activeCluster
        if (walletAddress == null) {
            exposureScanGeneration.incrementAndGet()
            exposureScanJob?.cancel()
            exposureScanJob = null
            lastExposureScanKey = null
            pendingExposureScanKey = null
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

        val scanKey = walletAddress to cluster
        if (!userInitiated) {
            val lastFailureAt = lastExposureNetworkFailureAtMs[scanKey]
            if (lastFailureAt != null &&
                (System.currentTimeMillis() - lastFailureAt) < EXPOSURE_NETWORK_FAILURE_COOLDOWN_MS
            ) {
                return
            }
            if (isNetworkLikelyUnavailable(applicationContext)) {
                pendingExposureScanKey = scanKey
                return
            }
        } else {
            lastExposureNetworkFailureAtMs.remove(scanKey)
        }

        exposureScanJob?.cancel()
        val generation = exposureScanGeneration.incrementAndGet()
        lastExposureScanKey = scanKey
        pendingExposureScanKey = null

        exposureScanJob = scope.launch(workDispatcher) {
            if (!isActive || exposureScanGeneration.get() != generation) return@launch
            _uiState.update { current ->
                if (exposureScanGeneration.get() != generation ||
                    current.wallet.connectedAddress != walletAddress ||
                    current.wallet.activeCluster != cluster
                ) {
                    return@update current
                }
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
                val summary = walletExposureScanner.scanWallet(cluster, walletAddress)
                if (!isActive || exposureScanGeneration.get() != generation) return@launch
                lastExposureNetworkFailureAtMs.remove(scanKey)
                val rows = summary.holdings.map { holding ->
                    ExposedTokenRowUi(
                        tokenAccount = holding.tokenAccountAddress,
                        mint = holding.mint,
                        symbol = holding.symbol,
                        balanceUi = holding.balanceUi,
                        balanceUsd = holding.balanceUsd,
                        exposedUsd = holding.balanceExposedUsd,
                        isUnlimitedDelegate = holding.isUnlimitedDelegate,
                        delegateAddress = holding.delegateAddress,
                        delegatedAmountUi = holding.delegatedAmountUi,
                        hasPermanentDelegate = holding.hasPermanentDelegate,
                        permanentDelegateAddress = holding.permanentDelegateAddress,
                        isToken2022 = holding.isToken2022,
                        canRevoke = holding.canRevoke,
                    )
                }

                _uiState.update { current ->
                    if (exposureScanGeneration.get() != generation ||
                        current.wallet.connectedAddress != walletAddress ||
                        current.wallet.activeCluster != cluster
                    ) {
                        return@update current
                    }
                    current.copy(
                        skrBalanceUi = summary.skrBalanceUi ?: current.skrBalanceUi,
                        skrUsdValue = summary.skrUsdValue ?: current.skrUsdValue,
                        walletExposure = WalletExposureUiState(
                            isWalletConnected = true,
                            isLoading = false,
                            cluster = summary.cluster,
                            portfolioUsd = summary.portfolioUsd,
                            hasUnpricedAssets = summary.holdings.any { it.isPriceUnavailable && it.balanceRaw > 0UL },
                            activeDelegateCount = summary.activeDelegateCount,
                            permanentDelegateCount = summary.permanentDelegateCount,
                            balanceExposedUsd = summary.balanceExposedUsd,
                            tokenRows = rows,
                            errorMessage = null,
                            attribution = summary.attribution,
                            dataTier = summary.dataTier ?: current.workerHealth?.marketDataTier,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (exposureScanGeneration.get() != generation) return@launch
                val isNetworkFailure = e is SolanaRpcException && e.isNetworkError
                if (isNetworkFailure) {
                    lastExposureNetworkFailureAtMs[scanKey] = System.currentTimeMillis()
                    lastExposureScanKey = null
                    pendingExposureScanKey = scanKey
                }
                val showErrorOnWallet = userInitiated || _uiState.value.currentDestination == AppDestination.WALLET
                val formattedError = if (showErrorOnWallet) {
                    formatWalletRpcError("Wallet scan unavailable", e)
                } else {
                    null
                }
                _uiState.update { current ->
                    if (exposureScanGeneration.get() != generation ||
                        current.wallet.connectedAddress != walletAddress ||
                        current.wallet.activeCluster != cluster
                    ) {
                        return@update current
                    }
                    current.copy(
                        walletExposure = current.walletExposure.copy(
                            isWalletConnected = true,
                            isLoading = false,
                            errorMessage = formattedError,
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
            } catch (e: CancellationException) {
                _uiState.update { current ->
                    current.copy(
                        walletExposure = current.walletExposure.copy(
                            tokenRows = current.walletExposure.tokenRows.map {
                                if (it.tokenAccount == row.tokenAccount) it.copy(isRevoking = false) else it
                            },
                        ),
                    )
                }
                throw e
            } catch (e: Exception) {
                _uiState.update { current ->
                    current.copy(
                        inputBannerMessage = formatWalletRpcError("Could not build revoke transaction", e),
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

    // -------------------------------------------------------------------------
    // Browser State-Machine & Connectivity Helpers
    // -------------------------------------------------------------------------

    private fun readNavTracker(): BrowserNavTracker = synchronized(browserNavLock) { navTracker }

    private fun updateNavTracker(transform: (BrowserNavTracker) -> BrowserNavTracker): BrowserNavTracker =
        synchronized(browserNavLock) {
            val updated = transform(navTracker)
            navTracker = updated
            updated
        }

    private fun cancelPendingBrowserWalletInteraction(rejectPending: Boolean) {
        if (rejectPending) {
            browserImpactJob?.cancel()
            browserImpactJob = null
            if (browserFirewallController.uiState.value.pendingRequest != null) {
                browserFirewallController.rejectPendingRequest("Navigation cancelled pending wallet request.")
            }
        }
        dismissedControllerErrorMessage = null
        dismissedControllerEventMessage = null
        browserFirewallController.clearMessages()
    }

    private fun buildSuspiciousWebsiteInfo(
        decision: RoutedUrlDecision,
        fallbackHost: String,
    ): SuspiciousWebsiteInfo {
        val analysis = decision.domainAnalysis
        val isBlocklisted = decision.classification == UrlClassification.BLOCKLISTED
        return SuspiciousWebsiteInfo(
            host = analysis.normalizedHost.ifBlank { decision.normalizedHost.ifBlank { fallbackHost } },
            url = decision.normalizedUrl,
            domainLabel = if (isBlocklisted) DomainRiskLabel.BLOCKLISTED else DomainRiskLabel.SUSPICIOUS,
            headline = if (isBlocklisted) "Blocklisted website" else "Suspicious website",
            reasons = analysis.reasons.ifEmpty { listOf(analysis.summary) },
            matchedKnownDomain = analysis.resemblesKnownDomain,
        )
    }

    private fun isApprovedSuspiciousDecision(
        cleanDecisionKey: String?,
        decision: RoutedUrlDecision,
    ): Boolean {
        if (decision.classification != UrlClassification.SUSPICIOUS) return false
        val provided = cleanDecisionKey?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (UnifiedUrlRouter.isSameDecision(provided, decision.decisionKey)) return true
        val host = canonicalHostKey(decision.domainAnalysis.normalizedHost.ifBlank { decision.normalizedHost })
        if (host.isEmpty()) return false
        return provided.equals("suspicious:$host", ignoreCase = true) ||
            provided.equals("$host:suspicious", ignoreCase = true)
    }

    private fun canonicalHostKey(host: String?): String =
        host.orEmpty()
            .trim()
            .lowercase()
            .trimEnd('.')
            .removePrefix("www.")

    private fun isAllowedSuspiciousHost(candidateHost: String?, allowedHost: String?): Boolean {
        val allowed = canonicalHostKey(allowedHost)
        val candidate = canonicalHostKey(candidateHost)
        if (allowed.isEmpty() || candidate.isEmpty()) return false
        return candidate == allowed || candidate.endsWith(".$allowed")
    }

    private fun canonicalizeBrowserUrlForCompare(raw: String?): String? {
        val trimmed = raw?.trim()?.substringBefore('#')?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val schemeIdx = trimmed.indexOf("://")
        if (schemeIdx <= 0) return trimmed.trimEnd('/')
        val scheme = trimmed.substring(0, schemeIdx).lowercase()
        val afterScheme = trimmed.substring(schemeIdx + 3)
        val pathStart = afterScheme.indexOfFirst { it == '/' || it == '?' }
        val authority = if (pathStart >= 0) afterScheme.substring(0, pathStart) else afterScheme
        val rest = if (pathStart >= 0) afterScheme.substring(pathStart) else ""
        val normalizedHost = canonicalHostKey(authority)
        val normalizedRest = when {
            rest.isEmpty() || rest == "/" -> ""
            rest.startsWith("/?") -> "?" + rest.substring(2)
            !rest.contains('?') -> rest.trimEnd('/')
            else -> rest
        }
        return "$scheme://$normalizedHost$normalizedRest"
    }

    private fun sameCanonicalBrowserUrl(urlA: String?, urlB: String?): Boolean {
        val a = canonicalizeBrowserUrlForCompare(urlA) ?: return false
        val b = canonicalizeBrowserUrlForCompare(urlB) ?: return false
        return a == b
    }

    private fun outgoingUrlIfDifferent(priorUrl: String?, targetUrl: String?): String? {
        val cleanPrior = priorUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (sameCanonicalBrowserUrl(cleanPrior, targetUrl)) null else cleanPrior
    }

    private fun isStaleOutgoingCallback(url: String, tracker: BrowserNavTracker): Boolean {
        if (tracker.pendingTargetConfirmedStarted) return false
        val outgoing = tracker.pendingOutgoingUrl ?: return false
        val elapsedMs = System.currentTimeMillis() - tracker.navigationEpochAtMs
        if (elapsedMs < 0L || elapsedMs > STALE_OUTGOING_GUARD_MS) return false
        return sameCanonicalBrowserUrl(url, outgoing)
    }

    private fun isRecentlyDismissedSpaDecision(decisionKey: String?, tracker: BrowserNavTracker): Boolean {
        val dismissedKey = tracker.lastDismissedDecisionKey ?: return false
        if (!matchesDecisionKey(dismissedKey, decisionKey)) return false
        val elapsedMs = System.currentTimeMillis() - tracker.lastDismissedAtMs
        return elapsedMs in 0L..SPA_DISMISS_SUPPRESSION_MS
    }

    private fun matchesDecisionKey(keyA: String?, keyB: String?): Boolean {
        if (UnifiedUrlRouter.isSameDecision(keyA, keyB)) return true
        val a = keyA?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val b = keyB?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val partsA = a.split(':')
        val partsB = b.split(':')
        if (partsA.size == 4 && partsB.size == 4 &&
            partsA[0].equals(partsB[0], ignoreCase = true) &&
            partsA[2] == partsB[2] &&
            partsA[3].equals(partsB[3], ignoreCase = true)
        ) {
            val assetKinds = setOf("token", "account", "asset")
            if (partsA[1] in assetKinds && partsB[1] in assetKinds) {
                return true
            }
        }
        return false
    }

    private fun matchesApprovedTokenDecision(decisionKey: String?): Boolean {
        if (decisionKey.isNullOrBlank()) return false
        val activeKey = _uiState.value.approvedTokenDecisionKey
        if (matchesDecisionKey(activeKey, decisionKey)) return true
        val approvedKeys = readNavTracker().approvedTokenDecisionKeys
        return approvedKeys.any { matchesDecisionKey(it, decisionKey) }
    }

    private fun buildApprovedDecisionKeySet(vararg keys: String?): Set<String> =
        keys.mapNotNull { it?.trim()?.takeIf { value -> value.isNotEmpty() } }.toSet()

    private fun isChallengeRedirectUrl(url: String, canonicalHost: String): Boolean {
        val lowerUrl = url.lowercase()
        return canonicalHost.endsWith("cloudflare.com") ||
            lowerUrl.contains("/cdn-cgi/") ||
            lowerUrl.contains("__cf_chl") ||
            lowerUrl.contains("cf_chl_") ||
            lowerUrl.contains("cf_clearance") ||
            lowerUrl.contains("turnstile")
    }

    private fun extractRawPathAndQuery(url: String): Pair<String, String> {
        val withoutFragment = url.trim().substringBefore('#')
        val schemeIdx = withoutFragment.indexOf("://")
        val afterScheme = if (schemeIdx >= 0) withoutFragment.substring(schemeIdx + 3) else withoutFragment
        val pathStart = afterScheme.indexOfFirst { it == '/' || it == '?' }
        if (pathStart < 0) return "" to ""
        val pathAndQuery = afterScheme.substring(pathStart)
        val queryIdx = pathAndQuery.indexOf('?')
        return if (queryIdx >= 0) {
            pathAndQuery.substring(0, queryIdx) to pathAndQuery.substring(queryIdx + 1)
        } else {
            pathAndQuery to ""
        }
    }

    private fun recordBrowserHistoryIfChanged(url: String) {
        val sanitizedKey = url.substringBefore('#').substringBefore('?').trimEnd('/')
        if (sanitizedKey.isBlank()) return
        val shouldPersist = synchronized(browserNavLock) {
            if (navTracker.lastRecordedHistoryUrl == sanitizedKey) {
                false
            } else {
                navTracker = navTracker.copy(lastRecordedHistoryUrl = sanitizedKey)
                true
            }
        }
        if (shouldPersist) {
            scope.launch(workDispatcher) {
                historyStore.recordVisitedUrl(url)
            }
        }
    }

    private fun isNetworkLikelyUnavailable(context: Context?): Boolean {
        if (context == null) return false
        return runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
            val activeNetwork = cm.activeNetwork ?: return true
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return true
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(false)
    }

    private fun formatWalletRpcError(prefix: String, error: Throwable): String {
        val raw = error.message?.trim().orEmpty()
        val isConnectivityError = (error is SolanaRpcException && error.isNetworkError) ||
            raw.contains("No network connectivity", ignoreCase = true) ||
            raw.contains("Unable to resolve", ignoreCase = true) ||
            raw.contains("timed out", ignoreCase = true)
        return if (isConnectivityError) {
            "$prefix: Solana RPC is temporarily unreachable. Check your connection and retry."
        } else {
            "$prefix: ${raw.ifBlank { "RPC error" }}"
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
    // Internal Parsing, Account-Type Verification & Device Discovery Helpers
    // -------------------------------------------------------------------------

    private fun mapInvocationSource(source: String): GateInvocationSource = when (source.trim().uppercase()) {
        "LINK_CLICK", "BROWSER_LINK" -> GateInvocationSource.LINK_CLICK
        "PROCESS_TEXT" -> GateInvocationSource.PROCESS_TEXT
        "SHARE_SEND" -> GateInvocationSource.SHARE_SEND
        "SOLANA_URI" -> GateInvocationSource.SOLANA_URI
        else -> GateInvocationSource.DEEP_LINK
    }

    private fun isVerifiedTokenMintAccount(account: SolanaAccountInfo): Boolean {
        val isTokenProgram = account.owner == LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID ||
            account.owner == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID
        if (!isTokenProgram) return false
        return runCatching { LocalSolanaPrimitives.decodeTokenMint(account.data) }.getOrNull() != null
    }

    private fun classifyNonMintAccountLabel(account: SolanaAccountInfo?): String = when {
        account == null -> "Wallet / non-mint account"
        account.owner == LocalSolanaPrimitives.SYSTEM_PROGRAM_ID -> "Wallet / non-mint account"
        account.executable -> "Solana program"
        (account.owner == LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID ||
            account.owner == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID) &&
            account.data.size >= 165 -> "Token account (not a mint)"
        else -> "Program-owned account"
    }

    private fun extractFirstHttpUrl(raw: String): String? =
        Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE).find(raw)?.value

    private fun extractFirstBase58Key(raw: String): String? =
        Regex("""(?<![1-9A-HJ-NP-Za-km-z])[1-9A-HJ-NP-Za-km-z]{32,44}(?![1-9A-HJ-NP-Za-km-z])""")
            .findAll(raw)
            .map { it.value }
            .firstOrNull { GateIntentParser.isValidSolanaPublicKey(it) }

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
        private const val STALE_OUTGOING_GUARD_MS = 2_500L
        private const val SPA_DISMISS_SUPPRESSION_MS = 1_500L
        private const val EXPOSURE_NETWORK_FAILURE_COOLDOWN_MS = 20_000L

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
