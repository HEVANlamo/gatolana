package app.gatolana.mobile.browser

import android.content.Context
import android.content.ContextWrapper
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gatolana.mobile.data.ApiResult
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.GateIntentParser
import app.gatolana.mobile.data.GateInvocationSource
import app.gatolana.mobile.data.GateTarget
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.ProxyApiClient
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.data.TokenReviewResponse
import app.gatolana.mobile.data.wireName
import app.gatolana.mobile.security.DomainTrustLabel
import app.gatolana.mobile.security.RouteDestination
import app.gatolana.mobile.security.RoutedUrlDecision
import app.gatolana.mobile.security.UnifiedUrlRouter
import app.gatolana.mobile.security.UrlClassification
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.GatolanaSymbolCanvas
import app.gatolana.mobile.ui.components.NonMintAccountInfo
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitSectionHeader
import app.gatolana.mobile.ui.components.TokenResultSheet
import app.gatolana.mobile.ui.theme.SunlitPalette
import app.gatolana.mobile.wallet.IndependentVerificationGate
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import app.gatolana.mobile.wallet.toMwaChainId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.URLEncoder
import java.time.OffsetDateTime
import java.time.ZoneOffset

data class QuickDappShortcut(
    val label: String,
    val url: String,
    val host: String,
    val isDemo: Boolean = false,
)

/**
 * Consumer production quick-access shortcuts (Jupiter, Pump.fun, Raydium only).
 * Demo/test flows live exclusively inside Settings.
 */
val DEFAULT_BROWSER_SHORTCUTS: List<QuickDappShortcut> = listOf(
    QuickDappShortcut(
        label = "Jupiter",
        url = "https://jup.ag",
        host = "jup.ag",
    ),
    QuickDappShortcut(
        label = "Pump.fun",
        url = "https://pump.fun",
        host = "pump.fun",
    ),
    QuickDappShortcut(
        label = "Raydium",
        url = "https://raydium.io",
        host = "raydium.io",
    ),
)

data class RecentBrowsingSite(
    val host: String,
    val url: String,
    val title: String? = null,
    val domainLabel: DomainRiskLabel = DomainRiskLabel.UNKNOWN,
    val visitedAtEpochMs: Long = 0L,
)

data class ProtectedBrowserUiState(
    val currentUrl: String? = null,
    val currentHost: String = "",
    val domainLabel: DomainRiskLabel = DomainRiskLabel.UNKNOWN,
    val activeCluster: SolanaCluster = SolanaCluster.DEVNET,
    val connectedWalletAddress: String? = null,
    val recentSites: List<RecentBrowsingSite> = emptyList(),
    val saveBrowsingHistory: Boolean = true,
    val suspiciousSiteSheet: SuspiciousWebsiteInfo? = null,
    val pendingConnectReview: ConnectReviewInfo? = null,
    val pendingMessageReview: MessageReviewInfo? = null,
    val pendingTransactionImpact: TransactionImpactInfo? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val isLoadingPage: Boolean = false,
    val isProcessingWallet: Boolean = false,
    val approvedTokenDecisionKey: String? = null,
)

private data class LocalBrowserTokenSheet(
    val decisionKey: String,
    val targetUrl: String,
    val target: GateTarget,
    val isLoading: Boolean = true,
    val mint: String? = null,
    val cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    val tokenReview: TokenReviewResponse? = null,
    val nonMintAccountInfo: NonMintAccountInfo? = null,
    val resolvedFromPool: String? = null,
    val sourceLabel: String? = null,
    val error: String? = null,
    val triggeredFromSpa: Boolean = false,
)

@OptIn(ExperimentalLayoutApi::class)
@Suppress("UNUSED_PARAMETER")
@Composable
fun ProtectedBrowserScreen(
    state: ProtectedBrowserUiState,
    onNavigateUrl: (String) -> Unit,
    onOpenDemoScenarios: () -> Unit = {},
    onToggleSaveHistory: (Boolean) -> Unit = {},
    onClearBrowsingHistory: () -> Unit = {},
    modifier: Modifier = Modifier,
    controller: BrowserFirewallController? = null,
    shortcuts: List<QuickDappShortcut> = DEFAULT_BROWSER_SHORTCUTS,
    onGoHome: () -> Unit = {},
    onPageUrlChanged: ((String?) -> Unit)? = null,
    onApprovePendingRequest: (() -> Unit)? = null,
    onRejectPendingRequest: (() -> Unit)? = null,
    onDismissSuspiciousSite: () -> Unit = {},
    onProceedSuspiciousSite: (() -> Unit)? = null,
    onDismissBanner: () -> Unit = {},
    onOpenExternalUrl: ((String) -> Unit)? = null,
    onClassifyHost: ((String) -> DomainRiskLabel)? = null,
    shouldAllowNavigation: ((String) -> Boolean)? = null,
    onOpenSettings: (() -> Unit)? = null,
    isDefaultBrowser: Boolean = true,
    dismissedDefaultBrowserBanner: Boolean = false,
    onRequestDefaultBrowser: (() -> Unit)? = null,
    onDismissDefaultBrowserBanner: (() -> Unit)? = null,
    onPageFinished: ((String?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val hostActivity = remember(context) { context.findComponentActivity() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val coroutineScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val proxyApiClient = remember { ProxyApiClient() }
    val rpcClient = remember { SolanaRpcClient() }

    val controllerState = controller?.uiState?.collectAsStateWithLifecycle()?.value

    // Optional standalone default-browser tracking (only shown when explicitly wired by standalone hosts)
    var liveIsDefaultBrowser by remember { mutableStateOf(isDefaultBrowser) }
    var localDismissedDefaultBanner by rememberSaveable { mutableStateOf(dismissedDefaultBrowserBanner) }
    val defaultBrowserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        liveIsDefaultBrowser = DefaultBrowserManager.isDefaultBrowser(context)
    }

    LaunchedEffect(isDefaultBrowser, dismissedDefaultBrowserBanner) {
        liveIsDefaultBrowser = isDefaultBrowser
        if (dismissedDefaultBrowserBanner) {
            localDismissedDefaultBanner = true
        }
    }

    DisposableEffect(lifecycleOwner, onRequestDefaultBrowser) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && onRequestDefaultBrowser != null) {
                liveIsDefaultBrowser = DefaultBrowserManager.isDefaultBrowser(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeUrl = state.currentUrl?.takeIf { it.isNotBlank() }
    val activeHost = remember(activeUrl, state.currentHost) {
        state.currentHost.takeIf { it.isNotBlank() }
            ?: BrowserFirewallBridge.extractTrustedOrigin(activeUrl)?.host
            ?: extractHttpHost(activeUrl).orEmpty()
    }
    val effectiveCluster = controllerState?.activeCluster ?: state.activeCluster
    val effectiveWallet = controllerState?.connectedAddress ?: state.connectedWalletAddress
    val effectiveDomainLabel = remember(activeHost, state.domainLabel, activeUrl) {
        if (activeUrl == null) {
            DomainRiskLabel.UNKNOWN
        } else if (state.currentHost.isNotBlank()) {
            state.domainLabel
        } else {
            onClassifyHost?.invoke(activeHost) ?: classifyUrlViaUnifiedRouter(activeUrl)
        }
    }

    val productionShortcuts = remember(shortcuts) {
        shortcuts.filterNot { it.isDemo }.ifEmpty { DEFAULT_BROWSER_SHORTCUTS }
    }

    var addressInput by rememberSaveable(activeUrl) {
        mutableStateOf(
            when {
                activeUrl == null -> ""
                activeUrl == BrowserFirewallBridge.DEMO_DAPP_URL -> "Demo dApp (Devnet)"
                else -> activeUrl
            },
        )
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewInstanceKey by remember { mutableIntStateOf(0) }
    var lastLoadedUrl by remember { mutableStateOf<String?>(null) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var isWebLoading by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var isSlowLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var inputError by remember { mutableStateOf<String?>(null) }

    // Exact-once token decision key and inline TokenResultSheet fallback state
    var localApprovedTokenDecisionKey by remember { mutableStateOf<String?>(null) }
    val effectiveApprovedTokenKey = state.approvedTokenDecisionKey ?: localApprovedTokenDecisionKey
    val latestStateApprovedTokenKey by rememberUpdatedState(state.approvedTokenDecisionKey)
    var revertingSpaDecisionKey by remember { mutableStateOf<String?>(null) }
    var localTokenSheet by remember { mutableStateOf<LocalBrowserTokenSheet?>(null) }
    var localSuspiciousSheet by remember { mutableStateOf<SuspiciousWebsiteInfo?>(null) }
    var localTokenJob by remember { mutableStateOf<Job?>(null) }

    val handleNavigateBackOrHome: () -> Unit = {
        val view = webViewRef
        // If still loading, errored, or no real prior page exists, exit immediately to Browser Home
        // instead of bouncing back into a stuck redirect or spinning indefinitely.
        if (!isWebLoading && pageError == null && hasNavigableBackHistory(view)) {
            isSlowLoading = false
            view?.goBack()
        } else {
            view?.stopLoading()
            pageError = null
            isSlowLoading = false
            isWebLoading = false
            pageProgress = 0
            lastLoadedUrl = null
            localApprovedTokenDecisionKey = null
            revertingSpaDecisionKey = null
            onGoHome()
        }
    }

    val retryActivePage: () -> Unit = {
        val targetUrl = activeUrl
        if (targetUrl != null) {
            pageError = null
            isSlowLoading = false
            isWebLoading = true
            pageProgress = 12
            val view = webViewRef
            if (view == null) {
                lastLoadedUrl = null
                webViewInstanceKey += 1
            } else {
                lastLoadedUrl = targetUrl
                view.stopLoading()
                view.loadUrl(targetUrl)
            }
        }
    }

    val launchLocalTokenInspection: (RoutedUrlDecision, Boolean) -> Unit = { decision, fromSpa ->
        val target = decision.parsedTarget
        val key = decision.decisionKey ?: target?.let { UnifiedUrlRouter.tokenDecisionKey(it) }
        if (target != null && key != null && (target is GateTarget.TokenInspection || target is GateTarget.PoolUrlTarget)) {
            if (!UnifiedUrlRouter.isSameDecision(localTokenSheet?.decisionKey, key)) {
                localTokenJob?.cancel()
                val initialMint = when (target) {
                    is GateTarget.TokenInspection -> target.mint
                    is GateTarget.PoolUrlTarget -> target.poolAddress
                    else -> null
                }
                val initialCluster = when (target) {
                    is GateTarget.TokenInspection -> target.cluster
                    is GateTarget.PoolUrlTarget -> target.cluster
                    else -> SolanaCluster.MAINNET_BETA
                }
                val sourceLabel = when (target) {
                    is GateTarget.TokenInspection -> target.sourcePlatform
                    is GateTarget.PoolUrlTarget -> target.dex
                    else -> null
                }
                localTokenSheet = LocalBrowserTokenSheet(
                    decisionKey = key,
                    targetUrl = decision.normalizedUrl,
                    target = target,
                    isLoading = true,
                    mint = initialMint,
                    cluster = initialCluster,
                    sourceLabel = sourceLabel,
                    triggeredFromSpa = fromSpa,
                )
                localTokenJob = coroutineScope.launch {
                    val loaded = loadBrowserTokenSheetData(
                        target = target,
                        proxyApiClient = proxyApiClient,
                        rpcClient = rpcClient,
                    )
                    if (UnifiedUrlRouter.isSameDecision(localTokenSheet?.decisionKey, key)) {
                        localTokenSheet = localTokenSheet?.copy(
                            isLoading = false,
                            mint = loaded.resolvedMint ?: localTokenSheet?.mint,
                            cluster = loaded.cluster,
                            tokenReview = loaded.tokenReview,
                            nonMintAccountInfo = loaded.nonMintAccountInfo,
                            resolvedFromPool = loaded.resolvedFromPool,
                            error = loaded.error,
                        )
                    }
                }
            }
        }
    }

    val handleSpaOrHistoryRouteCandidate: (WebView, String, Boolean) -> Unit = { view, candidateUrl, fromVisitedHistory ->
        val clean = candidateUrl.trim()
        if (clean.isNotEmpty() && DefaultBrowserManager.isHttpOrHttpsUrl(clean)) {
            val decision = UnifiedUrlRouter.route(clean, GateInvocationSource.LINK_CLICK)
            when (decision.destination) {
                RouteDestination.TOKEN_OR_TX_REVIEW -> {
                    val decisionKey = decision.decisionKey
                    val currentApprovedKey = latestStateApprovedTokenKey ?: localApprovedTokenDecisionKey
                    if (!UnifiedUrlRouter.isSameDecision(decisionKey, currentApprovedKey)) {
                        view.stopLoading()
                        val currentWebKey = view.url?.let { currentUrlStr ->
                            UnifiedUrlRouter.route(currentUrlStr, GateInvocationSource.LINK_CLICK).decisionKey
                        }
                        if ((fromVisitedHistory || UnifiedUrlRouter.isSameDecision(currentWebKey, decisionKey)) &&
                            UnifiedUrlRouter.isSameDecision(currentWebKey, decisionKey) &&
                            hasNavigableBackHistory(view) &&
                            revertingSpaDecisionKey != decisionKey
                        ) {
                            revertingSpaDecisionKey = decisionKey
                            view.goBack()
                        }
                        if (controller != null) {
                            controller.onSpaRouteCandidate(decision.normalizedUrl)
                        } else {
                            launchLocalTokenInspection(decision, true)
                        }
                    } else {
                        revertingSpaDecisionKey = null
                        val isCommittedNavigation = fromVisitedHistory ||
                            view.url.equals(decision.normalizedUrl, ignoreCase = true)
                        if (isCommittedNavigation) {
                            lastLoadedUrl = decision.normalizedUrl
                            canGoBack = hasNavigableBackHistory(view)
                            controller?.onPageUrlChanged(decision.normalizedUrl)
                            onPageUrlChanged?.invoke(decision.normalizedUrl)
                            addressInput = if (decision.normalizedUrl == BrowserFirewallBridge.DEMO_DAPP_URL) {
                                "Demo dApp (Devnet)"
                            } else {
                                decision.normalizedUrl
                            }
                        }
                    }
                }

                RouteDestination.SECURITY_WARNING -> {
                    localApprovedTokenDecisionKey = null
                    view.stopLoading()
                    val currentWebHost = view.url?.let { currentUrlStr ->
                        UnifiedUrlRouter.route(currentUrlStr, GateInvocationSource.LINK_CLICK).normalizedHost
                    }
                    if (currentWebHost == decision.normalizedHost && hasNavigableBackHistory(view)) {
                        view.goBack()
                    }
                    if (controller != null) {
                        controller.onSpaRouteCandidate(decision.normalizedUrl)
                    } else {
                        val analysis = decision.domainAnalysis
                        val isBlocklisted = decision.classification == UrlClassification.BLOCKLISTED
                        localSuspiciousSheet = SuspiciousWebsiteInfo(
                            host = analysis.normalizedHost.ifBlank { decision.normalizedHost },
                            url = decision.normalizedUrl,
                            domainLabel = if (isBlocklisted) DomainRiskLabel.BLOCKLISTED else DomainRiskLabel.SUSPICIOUS,
                            headline = if (isBlocklisted) "Blocklisted website" else "Suspicious website",
                            reasons = analysis.reasons.ifEmpty { listOf(analysis.summary) },
                            matchedKnownDomain = analysis.resemblesKnownDomain,
                        )
                    }
                }

                RouteDestination.INTERNAL_DAPP_BROWSER,
                RouteDestination.EXTERNAL_OR_NORMAL_WEB -> {
                    val wasReverting = revertingSpaDecisionKey != null
                    if (wasReverting) {
                        revertingSpaDecisionKey = null
                    }
                    val isCommittedNavigation = fromVisitedHistory ||
                        view.url.equals(decision.normalizedUrl, ignoreCase = true)
                    if (isCommittedNavigation) {
                        if (!wasReverting && localApprovedTokenDecisionKey != null) {
                            localApprovedTokenDecisionKey = null
                            controller?.onSpaRouteCandidate(decision.normalizedUrl)
                        }
                        lastLoadedUrl = decision.normalizedUrl
                        canGoBack = hasNavigableBackHistory(view)
                        controller?.onPageUrlChanged(decision.normalizedUrl)
                        onPageUrlChanged?.invoke(decision.normalizedUrl)
                        addressInput = if (decision.normalizedUrl == BrowserFirewallBridge.DEMO_DAPP_URL) {
                            "Demo dApp (Devnet)"
                        } else {
                            decision.normalizedUrl
                        }
                    } else if (!wasReverting && localApprovedTokenDecisionKey != null) {
                        localApprovedTokenDecisionKey = null
                        controller?.onSpaRouteCandidate(decision.normalizedUrl)
                    }
                }
            }
        }
    }

    val submitAddress: (String) -> Unit = { raw ->
        keyboardController?.hide()
        val normalized = normalizeBrowserInput(raw)
        if (normalized == null) {
            inputError = "Enter a valid HTTPS website address."
        } else {
            inputError = null
            if (controller == null) {
                val decision = UnifiedUrlRouter.route(normalized, GateInvocationSource.LINK_CLICK)
                if (decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
                    !UnifiedUrlRouter.isSameDecision(decision.decisionKey, effectiveApprovedTokenKey) &&
                    (decision.parsedTarget is GateTarget.TokenInspection || decision.parsedTarget is GateTarget.PoolUrlTarget)
                ) {
                    launchLocalTokenInspection(decision, false)
                } else {
                    onNavigateUrl(normalized)
                }
            } else {
                onNavigateUrl(normalized)
            }
        }
    }

    // Keep WebView synchronized when state.currentUrl updates externally (e.g., Continue to website or router handoff)
    LaunchedEffect(activeUrl, webViewRef) {
        if (activeUrl == null) {
            localApprovedTokenDecisionKey = null
            revertingSpaDecisionKey = null
            lastLoadedUrl = null
            pageError = null
            isWebLoading = false
            isSlowLoading = false
            pageProgress = 0
            canGoBack = false
            return@LaunchedEffect
        }
        val activeDecision = UnifiedUrlRouter.route(activeUrl, GateInvocationSource.LINK_CLICK)
        if (activeDecision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
            activeDecision.decisionKey != null
        ) {
            localApprovedTokenDecisionKey = activeDecision.decisionKey
            revertingSpaDecisionKey = null
        } else {
            localApprovedTokenDecisionKey = null
            revertingSpaDecisionKey = null
        }
        val view = webViewRef ?: return@LaunchedEffect
        val currentWebUrl = runCatching { view.url }.getOrNull()
        if (!sameBrowserUrl(activeUrl, lastLoadedUrl) && !sameBrowserUrl(activeUrl, currentWebUrl)) {
            pageError = null
            isWebLoading = true
            isSlowLoading = false
            pageProgress = 12
            lastLoadedUrl = activeUrl
            view.loadUrl(activeUrl)
        }
    }

    // Surface a non-blocking slow-load notice if a page stays in loading state past 6 seconds
    LaunchedEffect(isWebLoading, activeUrl) {
        if (!isWebLoading || activeUrl == null) {
            isSlowLoading = false
            return@LaunchedEffect
        }
        isSlowLoading = false
        delay(6_000L)
        if (isWebLoading && pageError == null) {
            isSlowLoading = true
        }
    }

    // Resolve active firewall review sheets (caller-enriched sheets take precedence over raw controller fallback)
    val fallbackRequest = controllerState?.pendingRequest
    val resolvedConnectReview = state.pendingConnectReview
        ?: (fallbackRequest as? PendingBrowserRequest.ConnectRequest)?.let { req ->
            ConnectReviewInfo(
                origin = req.trustedOrigin,
                host = req.trustedHost,
                domainLabel = onClassifyHost?.invoke(req.trustedHost)
                    ?: classifyUrlViaUnifiedRouter(req.trustedOrigin),
                walletAddress = effectiveWallet,
                cluster = effectiveCluster,
                isProcessing = controllerState?.isProcessingWallet ?: state.isProcessingWallet,
                simulationOnly = req.simulationOnly,
                simulationReason = req.simulationReason,
            )
        }

    val resolvedMessageReview = state.pendingMessageReview
        ?: when (fallbackRequest) {
            is PendingBrowserRequest.SignMessageRequest -> {
                val isBinary = fallbackRequest.messagePreview.startsWith("Binary payload")
                MessageReviewInfo(
                    origin = fallbackRequest.trustedOrigin,
                    host = fallbackRequest.trustedHost,
                    domainLabel = onClassifyHost?.invoke(fallbackRequest.trustedHost)
                        ?: classifyUrlViaUnifiedRouter(fallbackRequest.trustedOrigin),
                    isSignIn = false,
                    isBlindBinaryPayload = isBinary,
                    displayEncoding = fallbackRequest.displayEncoding,
                    messagePreview = fallbackRequest.messagePreview,
                    cluster = effectiveCluster,
                    isProcessing = controllerState?.isProcessingWallet ?: state.isProcessingWallet,
                    simulationOnly = fallbackRequest.simulationOnly,
                    simulationReason = fallbackRequest.simulationReason,
                )
            }
            is PendingBrowserRequest.SignInRequest -> {
                val mismatch = !fallbackRequest.domain.equals(fallbackRequest.trustedHost, ignoreCase = true)
                MessageReviewInfo(
                    origin = fallbackRequest.trustedOrigin,
                    host = fallbackRequest.trustedHost,
                    domainLabel = onClassifyHost?.invoke(fallbackRequest.trustedHost)
                        ?: classifyUrlViaUnifiedRouter(fallbackRequest.trustedOrigin),
                    isSignIn = true,
                    claimedDomain = fallbackRequest.domain,
                    domainMismatch = mismatch,
                    messagePreview = fallbackRequest.statement ?: "Sign in to ${fallbackRequest.domain}",
                    statement = fallbackRequest.statement,
                    uri = fallbackRequest.uri,
                    nonce = fallbackRequest.nonce,
                    issuedAt = fallbackRequest.issuedAt,
                    cluster = effectiveCluster,
                    isProcessing = controllerState?.isProcessingWallet ?: state.isProcessingWallet,
                    simulationOnly = fallbackRequest.simulationOnly,
                    simulationReason = fallbackRequest.simulationReason,
                )
            }
            else -> null
        }

    val resolvedTransactionImpact = state.pendingTransactionImpact
        ?: (fallbackRequest as? PendingBrowserRequest.SignTransactionRequest)?.let { req ->
            TransactionImpactInfo(
                origin = req.trustedOrigin,
                host = req.trustedHost,
                domainLabel = onClassifyHost?.invoke(req.trustedHost)
                    ?: classifyUrlViaUnifiedRouter(req.trustedOrigin),
                cluster = effectiveCluster,
                title = if (req.broadcastAndConfirm) "Sign & send transaction" else "Sign transaction",
                isBatch = req.isBatch,
                transactionCount = req.unsignedTransactions.size,
                technicalDetailsLines = listOf(
                    "RPC method: ${req.method.wireName}",
                    "Payload size: ${req.unsignedTransactions.sumOf { it.size }} bytes",
                ),
                isProcessing = controllerState?.isProcessingWallet ?: state.isProcessingWallet,
                simulationOnly = req.simulationOnly,
                simulationReason = req.simulationReason,
            )
        }

    val handleApprove: () -> Unit = {
        if (onApprovePendingRequest != null) {
            onApprovePendingRequest()
        } else if (controller != null) {
            coroutineScope.launch {
                controller.approvePendingRequest(hostActivity)
            }
        }
    }

    val handleReject: () -> Unit = {
        if (onRejectPendingRequest != null) {
            onRejectPendingRequest()
        } else {
            controller?.rejectPendingRequest()
        }
    }

    // Active Inline TokenResultSheet (when ProtectedBrowserScreen handles token interception directly)
    localTokenSheet?.let { sheet ->
        val dismissLocalTokenSheet: () -> Unit = {
            localTokenJob?.cancel()
            val pendingKey = sheet.decisionKey
            val wasSpa = sheet.triggeredFromSpa
            localTokenSheet = null
            val view = webViewRef
            if (view != null && wasSpa) {
                val currentKey = view.url?.let { UnifiedUrlRouter.route(it, GateInvocationSource.LINK_CLICK).decisionKey }
                if (UnifiedUrlRouter.isSameDecision(currentKey, pendingKey) && view.canGoBack()) {
                    revertingSpaDecisionKey = pendingKey
                    view.goBack()
                }
            }
        }
        TokenResultSheet(
            isLoading = sheet.isLoading,
            mint = sheet.mint ?: sheet.tokenReview?.mint,
            cluster = sheet.cluster,
            tokenReview = sheet.tokenReview,
            error = sheet.error,
            originalUrl = sheet.targetUrl,
            onDismiss = dismissLocalTokenSheet,
            onGoBack = dismissLocalTokenSheet,
            onScanAgain = null,
            onRetry = {
                val decision = UnifiedUrlRouter.route(sheet.targetUrl, GateInvocationSource.LINK_CLICK)
                localTokenSheet = null
                launchLocalTokenInspection(decision, sheet.triggeredFromSpa)
            },
            onOpenUrl = onOpenExternalUrl,
            onContinueToWebsite = {
                localTokenJob?.cancel()
                localApprovedTokenDecisionKey = sheet.decisionKey
                revertingSpaDecisionKey = null
                val targetUrl = sheet.targetUrl
                localTokenSheet = null
                val view = webViewRef
                if (view != null && activeUrl == targetUrl) {
                    pageError = null
                    isWebLoading = true
                    isSlowLoading = false
                    pageProgress = 12
                    lastLoadedUrl = targetUrl
                    view.loadUrl(targetUrl)
                } else {
                    lastLoadedUrl = null
                    onNavigateUrl(targetUrl)
                }
            },
            isNonMintAccount = sheet.nonMintAccountInfo != null,
            nonMintAccountInfo = sheet.nonMintAccountInfo,
            sourceLabel = sheet.sourceLabel,
            resolvedFromPool = sheet.resolvedFromPool,
        )
    }

    // Active Modal Review Sheets
    val activeSuspiciousSheet = state.suspiciousSiteSheet ?: localSuspiciousSheet
    activeSuspiciousSheet?.let { suspiciousInfo ->
        val isLocal = state.suspiciousSiteSheet == null
        SuspiciousWebsiteSheet(
            info = suspiciousInfo,
            onGoBack = {
                if (isLocal) {
                    localSuspiciousSheet = null
                } else {
                    onDismissSuspiciousSite()
                }
                if (hasNavigableBackHistory(webViewRef)) {
                    webViewRef?.goBack()
                }
            },
            onProceedAnyway = if (isLocal && suspiciousInfo.domainLabel == DomainRiskLabel.SUSPICIOUS) {
                {
                    val targetUrl = suspiciousInfo.url
                    localSuspiciousSheet = null
                    onNavigateUrl(targetUrl)
                }
            } else {
                onProceedSuspiciousSite
            },
            onDismiss = {
                if (isLocal) {
                    localSuspiciousSheet = null
                } else {
                    onDismissSuspiciousSite()
                }
            },
        )
    }

    resolvedConnectReview?.let { connectInfo ->
        ConnectReviewSheet(
            info = connectInfo,
            onReject = handleReject,
            onApprove = handleApprove,
        )
    }

    resolvedMessageReview?.let { messageInfo ->
        MessageReviewSheet(
            info = messageInfo,
            onReject = handleReject,
            onApprove = handleApprove,
        )
    }

    resolvedTransactionImpact?.let { txInfo ->
        TransactionImpactSheet(
            info = txInfo,
            onReject = handleReject,
            onApprove = handleApprove,
            onOpenUrl = onOpenExternalUrl,
        )
    }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        color = SunlitPalette.Canvas,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Optional built-in production brand header (only shown when host does not render its own)
            if (onOpenSettings != null) {
                BrowserBrandHeader(onOpenSettings = onOpenSettings)
            }

            // Optional compact dismissible default-browser strip on Browser Home (standalone hosts)
            if (activeUrl == null &&
                !liveIsDefaultBrowser &&
                !localDismissedDefaultBanner &&
                (onRequestDefaultBrowser != null || onDismissDefaultBrowserBanner != null)
            ) {
                CompactDefaultBrowserStrip(
                    onSetDefaultBrowser = {
                        if (onRequestDefaultBrowser != null) {
                            onRequestDefaultBrowser()
                        } else {
                            val roleIntent = DefaultBrowserManager.buildRequestDefaultBrowserIntent(context)
                            runCatching { defaultBrowserLauncher.launch(roleIntent) }
                        }
                    },
                    onDismiss = {
                        localDismissedDefaultBanner = true
                        onDismissDefaultBrowserBanner?.invoke()
                    },
                )
            }

            // Top Banking-Style Browser Address & Status Chrome Bar
            Surface(
                color = SunlitPalette.Surface,
                border = BorderStroke(1.dp, SunlitPalette.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (activeUrl != null) {
                            IconButton(
                                onClick = handleNavigateBackOrHome,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = if (canGoBack && !isWebLoading && pageError == null) {
                                        Icons.AutoMirrored.Rounded.ArrowBack
                                    } else {
                                        Icons.Rounded.Home
                                    },
                                    contentDescription = if (canGoBack && !isWebLoading && pageError == null) "Back" else "Browser home",
                                    tint = SunlitPalette.TextPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            if (canGoBack && !isWebLoading && pageError == null) {
                                IconButton(
                                    onClick = {
                                        webViewRef?.stopLoading()
                                        pageError = null
                                        isSlowLoading = false
                                        isWebLoading = false
                                        pageProgress = 0
                                        lastLoadedUrl = null
                                        localApprovedTokenDecisionKey = null
                                        revertingSpaDecisionKey = null
                                        onGoHome()
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Home,
                                        contentDescription = "Browser home",
                                        tint = SunlitPalette.TextSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = addressInput,
                            onValueChange = {
                                addressInput = it
                                inputError = null
                            },
                            modifier = Modifier.weight(1f),
                            placeholder = {
                                Text(
                                    text = "Search or enter website",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = SunlitPalette.TextSecondary,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = SunlitPalette.TextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            trailingIcon = {
                                if (addressInput.isNotBlank()) {
                                    IconButton(
                                        onClick = {
                                            addressInput = ""
                                            inputError = null
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Clear",
                                            tint = SunlitPalette.TextSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = SunlitPalette.TextPrimary),
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go,
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = { submitAddress(addressInput) },
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = SunlitPalette.Action,
                                unfocusedBorderColor = SunlitPalette.BorderStrong,
                                focusedContainerColor = SunlitPalette.SurfaceSubtle,
                                unfocusedContainerColor = SunlitPalette.SurfaceSubtle,
                            ),
                        )

                        if (activeUrl != null) {
                            IconButton(
                                onClick = {
                                    val view = webViewRef
                                    val currentWebUrl = view?.url
                                    if (pageError != null ||
                                        view == null ||
                                        currentWebUrl.isNullOrBlank() ||
                                        currentWebUrl == "about:blank"
                                    ) {
                                        retryActivePage()
                                    } else {
                                        pageError = null
                                        isSlowLoading = false
                                        isWebLoading = true
                                        pageProgress = 12
                                        view.reload()
                                    }
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Reload",
                                    tint = SunlitPalette.TextPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    // Active Site Domain Status + Cluster Badge Row (only shown when browsing a site)
                    if (activeUrl != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                            ) {
                                DomainStatusBadge(label = effectiveDomainLabel)
                                Text(
                                    text = if (activeUrl == BrowserFirewallBridge.DEMO_DAPP_URL) {
                                        "demo_dapp.html"
                                    } else {
                                        activeHost
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ClusterBadge(cluster = effectiveCluster)
                        }
                    }

                    if (!inputError.isNullOrBlank()) {
                        Text(
                            text = inputError!!,
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Critical),
                        )
                    }
                }
            }

            if ((isWebLoading || state.isLoadingPage) && pageError == null) {
                LinearProgressIndicator(
                    progress = { (pageProgress.coerceIn(5, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = SunlitPalette.Action,
                    trackColor = SunlitPalette.Border,
                )
            }

            if (activeUrl != null && isSlowLoading && pageError == null) {
                SlowPageLoadStrip(
                    canGoBack = canGoBack,
                    onRetry = retryActivePage,
                    onBackOrHome = handleNavigateBackOrHome,
                )
            }

            // Optional status / error notice
            val rawBannerText = state.errorMessage
                ?: controllerState?.lastErrorMessage
                ?: state.statusMessage
                ?: controllerState?.lastEventMessage
            var dismissedBannerText by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(rawBannerText) {
                if (rawBannerText.isNullOrBlank()) {
                    dismissedBannerText = null
                } else if (dismissedBannerText != null && dismissedBannerText != rawBannerText) {
                    dismissedBannerText = null
                }
            }
            val bannerText = rawBannerText?.takeUnless { it == dismissedBannerText }
            val bannerIsError = !state.errorMessage.isNullOrBlank() || !controllerState?.lastErrorMessage.isNullOrBlank()
            if (!bannerText.isNullOrBlank()) {
                Surface(
                    color = if (bannerIsError) SunlitPalette.CriticalSoft else SunlitPalette.ActionSoft,
                    border = BorderStroke(
                        1.dp,
                        if (bannerIsError) SunlitPalette.Critical.copy(alpha = 0.25f) else SunlitPalette.Action.copy(alpha = 0.25f),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = if (bannerIsError) SunlitPalette.Critical else SunlitPalette.Action,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                dismissedBannerText = bannerText
                                controller?.clearMessages()
                                onDismissBanner()
                            },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss",
                                tint = if (bannerIsError) SunlitPalette.Critical else SunlitPalette.Action,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }

            // Main Body: Production Browser Home OR Hardened Embedded WebView
            if (activeUrl == null) {
                BrowserStartPageContent(
                    shortcuts = productionShortcuts,
                    recentSites = state.recentSites,
                    saveBrowsingHistory = state.saveBrowsingHistory,
                    onSelectShortcut = { shortcut -> onNavigateUrl(shortcut.url) },
                    onSelectRecent = { site ->
                        if (controller == null) {
                            val decision = UnifiedUrlRouter.route(site.url, GateInvocationSource.LINK_CLICK)
                            if (decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
                                !UnifiedUrlRouter.isSameDecision(decision.decisionKey, effectiveApprovedTokenKey) &&
                                (decision.parsedTarget is GateTarget.TokenInspection || decision.parsedTarget is GateTarget.PoolUrlTarget)
                            ) {
                                launchLocalTokenInspection(decision, false)
                            } else {
                                onNavigateUrl(site.url)
                            }
                        } else {
                            onNavigateUrl(site.url)
                        }
                    },
                    onClearBrowsingHistory = onClearBrowsingHistory,
                    modifier = Modifier.weight(1f),
                )
            } else {
                val latestController by rememberUpdatedState(controller)
                val latestWalletAddress by rememberUpdatedState(state.connectedWalletAddress)
                val latestCluster by rememberUpdatedState(state.activeCluster)
                val latestOnPageUrlChanged by rememberUpdatedState(onPageUrlChanged)
                val latestOnPageFinished by rememberUpdatedState(onPageFinished)
                val latestShouldAllowNavigation by rememberUpdatedState(shouldAllowNavigation)
                val latestHandleSpaOrHistory by rememberUpdatedState(handleSpaOrHistoryRouteCandidate)
                val latestLaunchLocalToken by rememberUpdatedState(launchLocalTokenInspection)

                DisposableEffect(controller, webViewInstanceKey) {
                    onDispose {
                        controller?.attachBridge(null)
                        webViewRef?.stopLoading()
                        webViewRef?.destroy()
                        webViewRef = null
                        lastLoadedUrl = null
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    key(webViewInstanceKey) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                val webView = WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                }
                                val assetLoader = BrowserFirewallBridge.createAssetLoader(ctx)
                                val bridge = BrowserFirewallBridge(
                                    webView = webView,
                                    onValidatedRequest = { bridgeRequest ->
                                        latestController?.handleBridgeRequest(bridgeRequest)
                                    },
                                    onSpaRouteCandidate = { candidateUrl ->
                                        latestHandleSpaOrHistory(webView, candidateUrl, false)
                                    },
                                )
                                BrowserFirewallBridge.configureHardenedWebView(webView, bridge)
                                latestController?.attachBridge(bridge)

                                webView.webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        if (pageError != null) return
                                        if (newProgress > 0) {
                                            pageProgress = newProgress
                                        }
                                        if (newProgress >= 100) {
                                            isWebLoading = false
                                            isSlowLoading = false
                                        } else if (newProgress > 0) {
                                            isWebLoading = true
                                        }
                                    }
                                }
                                webView.webViewClient = BrowserFirewallBridge.createHardenedWebViewClient(
                                    assetLoader = assetLoader,
                                    initialPublicKeyProvider = {
                                        latestController?.uiState?.value?.connectedAddress ?: latestWalletAddress
                                    },
                                    initialChainProvider = {
                                        (latestController?.uiState?.value?.activeCluster ?: latestCluster).toMwaChainId()
                                    },
                                    onUrlChanged = { url ->
                                        if (!url.isNullOrBlank() && DefaultBrowserManager.isHttpOrHttpsUrl(url)) {
                                            val urlDecision = UnifiedUrlRouter.route(url, GateInvocationSource.LINK_CLICK)
                                            val currentApprovedKey = latestStateApprovedTokenKey ?: localApprovedTokenDecisionKey
                                            val isBlockedUnapprovedToken =
                                                urlDecision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
                                                    !UnifiedUrlRouter.isSameDecision(
                                                        urlDecision.decisionKey,
                                                        currentApprovedKey,
                                                    )
                                            if (!isBlockedUnapprovedToken) {
                                                lastLoadedUrl = url
                                                canGoBack = hasNavigableBackHistory(webView)
                                                latestController?.onPageUrlChanged(url)
                                                latestOnPageUrlChanged?.invoke(url)
                                                addressInput = if (url == BrowserFirewallBridge.DEMO_DAPP_URL) {
                                                    "Demo dApp (Devnet)"
                                                } else {
                                                    url
                                                }
                                            }
                                        }
                                    },
                                    shouldAllowNavigation = { targetUrl ->
                                        val isAllowedWebScheme = DefaultBrowserManager.isHttpOrHttpsUrl(targetUrl)
                                        if (!isAllowedWebScheme) {
                                            false
                                        } else {
                                            val decision = UnifiedUrlRouter.route(targetUrl, GateInvocationSource.LINK_CLICK)
                                            val currentApprovedKey = latestStateApprovedTokenKey ?: localApprovedTokenDecisionKey
                                            val allowed = if (decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW) {
                                                val allowCb = latestShouldAllowNavigation
                                                if (UnifiedUrlRouter.isSameDecision(decision.decisionKey, currentApprovedKey)) {
                                                    true
                                                } else if (allowCb != null) {
                                                    val cbAllowed = allowCb.invoke(targetUrl)
                                                    if (cbAllowed && decision.decisionKey != null) {
                                                        localApprovedTokenDecisionKey = decision.decisionKey
                                                    }
                                                    cbAllowed
                                                } else {
                                                    latestLaunchLocalToken(decision, false)
                                                    false
                                                }
                                            } else {
                                                if (decision.destination == RouteDestination.INTERNAL_DAPP_BROWSER ||
                                                    decision.destination == RouteDestination.EXTERNAL_OR_NORMAL_WEB
                                                ) {
                                                    localApprovedTokenDecisionKey = null
                                                }
                                                latestShouldAllowNavigation?.invoke(targetUrl) ?: true
                                            }
                                            if (allowed) {
                                                pageError = null
                                                isSlowLoading = false
                                                isWebLoading = true
                                                pageProgress = 12
                                            }
                                            allowed
                                        }
                                    },
                                    onVisitedHistoryUpdated = { url, _ ->
                                        if (!url.isNullOrBlank()) {
                                            latestHandleSpaOrHistory(webView, url, true)
                                        }
                                    },
                                    onPageFinishedCallback = { url ->
                                        isWebLoading = false
                                        isSlowLoading = false
                                        pageProgress = 100
                                        canGoBack = hasNavigableBackHistory(webView)
                                        if (!url.isNullOrBlank() && DefaultBrowserManager.isHttpOrHttpsUrl(url)) {
                                            val finishedDecision = UnifiedUrlRouter.route(url, GateInvocationSource.LINK_CLICK)
                                            if (finishedDecision.destination != RouteDestination.TOKEN_OR_TX_REVIEW) {
                                                localApprovedTokenDecisionKey = null
                                                revertingSpaDecisionKey = null
                                            }
                                        }
                                        latestOnPageFinished?.invoke(url)
                                    },
                                    onPageError = { _, errorCode, description ->
                                        isWebLoading = false
                                        isSlowLoading = false
                                        pageProgress = 0
                                        pageError = formatWebPageError(errorCode, description)
                                    },
                                    onRenderProcessGoneCallback = {
                                        webViewRef = null
                                        isWebLoading = false
                                        isSlowLoading = false
                                        pageProgress = 0
                                        pageError = "Web page renderer stopped unexpectedly. Tap Retry to reload."
                                    },
                                )
                                val initialDecision = UnifiedUrlRouter.route(activeUrl, GateInvocationSource.LINK_CLICK)
                                if (initialDecision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
                                    initialDecision.decisionKey != null
                                ) {
                                    localApprovedTokenDecisionKey = initialDecision.decisionKey
                                }
                                pageError = null
                                isSlowLoading = false
                                isWebLoading = true
                                pageProgress = 12
                                webViewRef = webView
                                lastLoadedUrl = activeUrl
                                webView.loadUrl(activeUrl)
                                webView
                            },
                            update = { view ->
                                canGoBack = hasNavigableBackHistory(view)
                            },
                        )
                    }

                    val activeError = pageError
                    if (activeError != null) {
                        BrowserPageErrorOverlay(
                            host = activeHost,
                            errorMessage = activeError,
                            onRetry = retryActivePage,
                            onGoBack = handleNavigateBackOrHome,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserBrandHeader(
    onOpenSettings: () -> Unit,
) {
    Surface(
        color = SunlitPalette.Surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    GatolanaSymbolCanvas(
                        modifier = Modifier.size(24.dp),
                        contentDescription = "Gatolana",
                    )
                    Text(
                        text = "Gatolana",
                        style = MaterialTheme.typography.titleMedium.copy(
                            color = SunlitPalette.TextPrimary,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = SunlitPalette.SurfaceSubtle,
                    border = BorderStroke(1.dp, SunlitPalette.Border),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpenSettings),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Settings",
                            tint = SunlitPalette.TextPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "Settings",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = SunlitPalette.TextPrimary,
                                fontWeight = FontWeight.Medium,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            HorizontalDivider(color = SunlitPalette.Border, thickness = 1.dp)
        }
    }
}

@Composable
private fun CompactDefaultBrowserStrip(
    onSetDefaultBrowser: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        color = SunlitPalette.ActionSoft,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSetDefaultBrowser)
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Language,
                        contentDescription = null,
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Set as default browser",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = SunlitPalette.Action,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            HorizontalDivider(color = SunlitPalette.Action.copy(alpha = 0.20f), thickness = 1.dp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrowserStartPageContent(
    shortcuts: List<QuickDappShortcut>,
    recentSites: List<RecentBrowsingSite>,
    saveBrowsingHistory: Boolean,
    onSelectShortcut: (QuickDappShortcut) -> Unit,
    onSelectRecent: (RecentBrowsingSite) -> Unit,
    onClearBrowsingHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Production Quick Access Pills (Jupiter, Pump.fun, Raydium only — zero demo shortcuts)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            shortcuts.forEach { shortcut ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = SunlitPalette.Surface,
                    border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onSelectShortcut(shortcut) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = shortcut.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                color = SunlitPalette.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        // Recent Sites
        SunlitCard {
            SunlitSectionHeader(
                title = "Recent",
                icon = Icons.Rounded.History,
                iconTint = SunlitPalette.TextSecondary,
                trailing = {
                    if (recentSites.isNotEmpty()) {
                        TextButton(
                            onClick = onClearBrowsingHistory,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = SunlitPalette.TextSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Clear",
                                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextSecondary),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                },
            )

            when {
                !saveBrowsingHistory && recentSites.isEmpty() -> {
                    Text(
                        text = "Browsing history is off.",
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                    )
                }
                recentSites.isEmpty() -> {
                    Text(
                        text = "No recent websites.",
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                    )
                }
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        recentSites.forEachIndexed { index, site ->
                            if (index > 0) {
                                HorizontalDivider(color = SunlitPalette.Border)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onSelectRecent(site) }
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = site.title?.takeIf { it.isNotBlank() } ?: site.host,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = SunlitPalette.TextPrimary,
                                            fontWeight = FontWeight.Medium,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!site.title.isNullOrBlank() && !site.title.equals(site.host, ignoreCase = true)) {
                                        Text(
                                            text = site.host,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                color = SunlitPalette.TextSecondary,
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                DomainStatusBadge(label = site.domainLabel)
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class LoadedBrowserTokenData(
    val resolvedMint: String? = null,
    val cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    val tokenReview: TokenReviewResponse? = null,
    val nonMintAccountInfo: NonMintAccountInfo? = null,
    val resolvedFromPool: String? = null,
    val error: String? = null,
)

private suspend fun loadBrowserTokenSheetData(
    target: GateTarget,
    proxyApiClient: ProxyApiClient,
    rpcClient: SolanaRpcClient,
): LoadedBrowserTokenData = withContext(Dispatchers.IO) {
    when (target) {
        is GateTarget.TokenInspection -> loadBrowserMintOrAccount(
            mint = target.mint,
            cluster = target.cluster,
            verifyAccountType = target.verifyAccountType,
            resolvedFromPool = null,
            proxyApiClient = proxyApiClient,
            rpcClient = rpcClient,
        )

        is GateTarget.PoolUrlTarget -> {
            when (val res = proxyApiClient.resolvePoolUrl(target.dex, target.poolAddress, target.originalUrl)) {
                is ApiResult.Success -> {
                    val embedded = res.data.resolvedTokenReview
                    if (embedded != null && GateIntentParser.isValidSolanaPublicKey(embedded.mint)) {
                        LoadedBrowserTokenData(
                            resolvedMint = embedded.mint,
                            cluster = embedded.cluster,
                            tokenReview = embedded,
                            resolvedFromPool = target.poolAddress,
                        )
                    } else {
                        val mint = res.data.resolvedMint
                        if (mint != null && GateIntentParser.isValidSolanaPublicKey(mint)) {
                            loadBrowserMintOrAccount(
                                mint = mint,
                                cluster = target.cluster,
                                verifyAccountType = false,
                                resolvedFromPool = target.poolAddress,
                                proxyApiClient = proxyApiClient,
                                rpcClient = rpcClient,
                            )
                        } else {
                            LoadedBrowserTokenData(
                                cluster = target.cluster,
                                error = "Could not resolve pool to a Solana token mint.",
                            )
                        }
                    }
                }
                is ApiResult.Failure -> {
                    val directAcc = runCatching { rpcClient.getAccountInfo(target.cluster, target.poolAddress) }.getOrNull()
                    if (directAcc != null && isBrowserMintAccount(directAcc.owner, directAcc.data)) {
                        loadBrowserMintOrAccount(
                            mint = target.poolAddress,
                            cluster = target.cluster,
                            verifyAccountType = false,
                            resolvedFromPool = null,
                            proxyApiClient = proxyApiClient,
                            rpcClient = rpcClient,
                        )
                    } else {
                        LoadedBrowserTokenData(
                            cluster = target.cluster,
                            error = res.error.message,
                        )
                    }
                }
            }
        }

        else -> LoadedBrowserTokenData(error = "Unsupported token link.")
    }
}

private suspend fun loadBrowserMintOrAccount(
    mint: String,
    cluster: SolanaCluster,
    verifyAccountType: Boolean,
    resolvedFromPool: String?,
    proxyApiClient: ProxyApiClient,
    rpcClient: SolanaRpcClient,
): LoadedBrowserTokenData {
    if (verifyAccountType) {
        val accRes = runCatching { rpcClient.getAccountInfo(cluster, mint) }
        if (accRes.isSuccess) {
            val acc = accRes.getOrNull()
            val isRealMint = acc != null && isBrowserMintAccount(acc.owner, acc.data)
            if (!isRealMint) {
                val solBalanceUi = acc?.let {
                    IndependentVerificationGate.formatUnits(it.lamports.coerceAtLeast(0L).toULong(), 9)
                }
                val solPriceUsd = if (solBalanceUi != null) {
                    when (val mkt = proxyApiClient.getMarketTokens(listOf(LocalSolanaPrimitives.WRAPPED_SOL_MINT))) {
                        is ApiResult.Success -> mkt.data.tokens[LocalSolanaPrimitives.WRAPPED_SOL_MINT]?.referencePriceUsd
                        is ApiResult.Failure -> null
                    }
                } else {
                    null
                }
                val ownerLabel = when {
                    acc == null -> "Wallet / unfunded account"
                    acc.executable -> "Program account"
                    acc.owner == LocalSolanaPrimitives.SYSTEM_PROGRAM_ID -> "Wallet (System)"
                    acc.owner == LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID -> "SPL Token account (non-mint)"
                    acc.owner == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> "Token-2022 account (non-mint)"
                    else -> "Non-mint account"
                }
                return LoadedBrowserTokenData(
                    resolvedMint = mint,
                    cluster = cluster,
                    nonMintAccountInfo = NonMintAccountInfo(
                        address = mint,
                        cluster = cluster,
                        ownerProgramId = acc?.owner ?: LocalSolanaPrimitives.SYSTEM_PROGRAM_ID,
                        ownerLabel = ownerLabel,
                        solBalanceUi = solBalanceUi,
                        solUsdValue = solBalanceUi?.toDoubleOrNull()?.let { amt ->
                            solPriceUsd?.takeIf { it > 0.0 }?.times(amt)
                        },
                        isExecutable = acc?.executable == true,
                        dataLengthBytes = acc?.data?.size,
                        accountNote = "Verified on-chain as a non-mint account on ${cluster.wireName()}. Token market metrics and mint permissions do not apply.",
                    ),
                )
            }
        }
    }

    return when (val res = proxyApiClient.reviewToken(mint, cluster)) {
        is ApiResult.Success -> LoadedBrowserTokenData(
            resolvedMint = res.data.mint,
            cluster = res.data.cluster,
            tokenReview = res.data,
            resolvedFromPool = resolvedFromPool,
        )
        is ApiResult.Failure -> {
            val acc = runCatching { rpcClient.getAccountInfo(cluster, mint) }.getOrNull()
            val decoded = acc?.let { runCatching { LocalSolanaPrimitives.decodeTokenMint(it.data) }.getOrNull() }
            if (acc != null && decoded != null) {
                val program = when (acc.owner) {
                    LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> "token-2022"
                    LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID -> "spl-token"
                    else -> "unknown"
                }
                val perms = buildList {
                    decoded.mintAuthority?.let {
                        add(
                            PermissionItem(
                                scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                                kind = "MINT_AUTHORITY_ACTIVE",
                                severity = RiskSeverity.MEDIUM,
                                title = "Mint authority active",
                                detail = it,
                                mint = mint,
                            ),
                        )
                    }
                    decoded.freezeAuthority?.let {
                        add(
                            PermissionItem(
                                scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                                kind = "FREEZE_AUTHORITY_ACTIVE",
                                severity = RiskSeverity.HIGH,
                                title = "Freeze authority active",
                                detail = it,
                                mint = mint,
                            ),
                        )
                    }
                    if (decoded.transferFeeBps != null && decoded.transferFeeBps > 0) {
                        add(
                            PermissionItem(
                                scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                                kind = "TRANSFER_FEE_CONFIG",
                                severity = RiskSeverity.HIGH,
                                title = "Transfer fee (${decoded.transferFeeBps} bps)",
                                detail = "${decoded.transferFeeBps} bps",
                                mint = mint,
                                transferFeeBps = decoded.transferFeeBps,
                            ),
                        )
                    }
                    decoded.permanentDelegate?.let {
                        add(
                            PermissionItem(
                                scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                                kind = "PERMANENT_DELEGATE",
                                severity = RiskSeverity.CRITICAL,
                                title = "Permanent delegate active",
                                detail = it,
                                mint = mint,
                            ),
                        )
                    }
                }
                LoadedBrowserTokenData(
                    resolvedMint = mint,
                    cluster = cluster,
                    tokenReview = TokenReviewResponse(
                        ok = true,
                        mint = mint,
                        cluster = cluster,
                        decimals = decoded.decimals,
                        tokenProgram = program,
                        existingTokenPermissions = perms,
                        marketQuality = MarketQualityInfo(
                            mint = mint,
                            referencePriceUsd = null,
                            priceStatusMessage = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                            dataTier = "offline-rpc",
                            sourceCluster = SolanaCluster.MAINNET_BETA,
                            fetchedAtIso = OffsetDateTime.now(ZoneOffset.UTC).toString(),
                            attribution = CoinGeckoAttribution(),
                        ),
                        warnings = listOf("Market data unavailable; mint permissions loaded from RPC."),
                        attribution = CoinGeckoAttribution(),
                    ),
                    resolvedFromPool = resolvedFromPool,
                )
            } else {
                LoadedBrowserTokenData(
                    resolvedMint = mint,
                    cluster = cluster,
                    error = res.error.message,
                )
            }
        }
    }
}

private fun isBrowserMintAccount(owner: String, data: ByteArray): Boolean {
    val isTokenProgram = owner == LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID ||
        owner == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID
    if (!isTokenProgram) return false
    if (data.size == 82) return true
    return data.size > 166 && (data[165].toInt() and 0xFF) == 1
}

private fun classifyUrlViaUnifiedRouter(urlOrHost: String): DomainRiskLabel {
    val clean = urlOrHost.trim()
    if (clean.isEmpty()) return DomainRiskLabel.UNKNOWN
    if (clean.equals(BrowserFirewallBridge.APP_ASSETS_DOMAIN, ignoreCase = true) ||
        clean.equals(BrowserFirewallBridge.DEMO_DAPP_URL, ignoreCase = true)
    ) {
        return DomainRiskLabel.KNOWN_DOMAIN
    }
    val decision = UnifiedUrlRouter.route(clean, GateInvocationSource.LINK_CLICK)
    return when (decision.domainAnalysis.trustLabel) {
        DomainTrustLabel.KNOWN_DOMAIN -> DomainRiskLabel.KNOWN_DOMAIN
        DomainTrustLabel.UNKNOWN -> DomainRiskLabel.UNKNOWN
        DomainTrustLabel.SUSPICIOUS -> DomainRiskLabel.SUSPICIOUS
        DomainTrustLabel.BLOCKLISTED -> DomainRiskLabel.BLOCKLISTED
    }
}

internal fun normalizeBrowserInput(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val lower = trimmed.lowercase()
    if (
        lower.startsWith("javascript:") ||
        lower.startsWith("file:") ||
        lower.startsWith("content:") ||
        lower.startsWith("data:") ||
        lower.startsWith("intent:")
    ) {
        return null
    }
    if (trimmed.equals("Demo dApp (Devnet)", ignoreCase = true)) {
        return BrowserFirewallBridge.DEMO_DAPP_URL
    }
    if (lower.startsWith("https://")) {
        return if (BrowserFirewallBridge.extractTrustedOrigin(trimmed) != null) trimmed else null
    }
    if (lower.startsWith("http://")) {
        val upgraded = "https://" + trimmed.removePrefix("http://").removePrefix("HTTP://")
        return if (BrowserFirewallBridge.extractTrustedOrigin(upgraded) != null) upgraded else null
    }
    if (trimmed.contains(" ") || !trimmed.contains(".")) {
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        return "https://duckduckgo.com/?q=$encoded"
    }
    val candidate = "https://$trimmed"
    return if (BrowserFirewallBridge.extractTrustedOrigin(candidate) != null) candidate else null
}

@Composable
private fun SlowPageLoadStrip(
    canGoBack: Boolean,
    onRetry: () -> Unit,
    onBackOrHome: () -> Unit,
) {
    Surface(
        color = SunlitPalette.WarningSoft,
        border = BorderStroke(1.dp, SunlitPalette.Warning.copy(alpha = 0.25f)),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Page is taking longer than usual",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = SunlitPalette.Warning,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onRetry,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "Retry",
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = SunlitPalette.Action,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            TextButton(
                onClick = onBackOrHome,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (canGoBack) "Go back" else "Open Home",
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = SunlitPalette.TextPrimary,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun BrowserPageErrorOverlay(
    host: String,
    errorMessage: String,
    onRetry: () -> Unit,
    onGoBack: () -> Unit,
) {
    Surface(
        color = SunlitPalette.Canvas,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            SunlitCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = SunlitPalette.Critical,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "Unable to load page",
                        style = MaterialTheme.typography.titleMedium.copy(
                            color = SunlitPalette.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }

                if (host.isNotBlank()) {
                    Text(
                        text = host,
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = SunlitPalette.TextSecondary,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = SunlitPalette.TextSecondary,
                    ),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onGoBack,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = "Go back",
                            style = MaterialTheme.typography.labelLarge.copy(
                                color = SunlitPalette.TextPrimary,
                                fontWeight = FontWeight.Medium,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    Button(
                        onClick = onRetry,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SunlitPalette.Action,
                            contentColor = SunlitPalette.OnAction,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelLarge.copy(
                                color = SunlitPalette.OnAction,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

private fun formatWebPageError(errorCode: Int, description: String): String {
    val clean = description.trim()
    return when {
        clean.contains("ERR_NAME_NOT_RESOLVED", ignoreCase = true) ->
            "Website address could not be found. Check the URL or your network connection."
        clean.contains("ERR_INTERNET_DISCONNECTED", ignoreCase = true) ||
            clean.contains("ERR_NETWORK_CHANGED", ignoreCase = true) ->
            "No internet connection. Reconnect and tap Retry."
        clean.contains("ERR_CONNECTION_TIMED_OUT", ignoreCase = true) ||
            clean.contains("ERR_TIMED_OUT", ignoreCase = true) ->
            "The website took too long to respond. Tap Retry to try again."
        clean.contains("ERR_CONNECTION_REFUSED", ignoreCase = true) ||
            clean.contains("ERR_CONNECTION_RESET", ignoreCase = true) ||
            clean.contains("ERR_CONNECTION_CLOSED", ignoreCase = true) ->
            "Connection to the website was interrupted. Tap Retry to try again."
        clean.isNotEmpty() -> clean
        errorCode != 0 -> "Unable to load this website (error $errorCode)."
        else -> "Unable to load this website."
    }
}

private fun sameBrowserUrl(a: String?, b: String?): Boolean {
    if (a.isNullOrBlank() || b.isNullOrBlank()) return false
    val normA = a.trim().trimEnd('/')
    val normB = b.trim().trimEnd('/')
    return normA.equals(normB, ignoreCase = true)
}

private fun hasNavigableBackHistory(view: WebView?): Boolean {
    if (view == null || !view.canGoBack()) return false
    val history = runCatching { view.copyBackForwardList() }.getOrNull() ?: return false
    val prevIndex = history.currentIndex - 1
    if (prevIndex < 0) return false
    val prevUrl = history.getItemAtIndex(prevIndex)?.url
    return !prevUrl.isNullOrBlank() && prevUrl != "about:blank"
}

private fun extractHttpHost(url: String?): String? {
    val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching { URI(raw).host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } }.getOrNull()
}

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}
