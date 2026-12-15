package app.gatolana.mobile.browser

import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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
import app.gatolana.mobile.data.SolanaAccountInfo
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.data.SolanaRpcException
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.IDN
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
    val navigationNonce: Long = 0L,
)

private data class LocalBrowserTokenSheet(
    val decisionKey: String,
    val targetUrl: String,
    val target: GateTarget,
    val attemptId: Long = 0L,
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
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    // Lazily allocate standalone network clients only if ProtectedBrowserScreen runs without a host controller
    var lazyProxyApiClient by remember { mutableStateOf<ProxyApiClient?>(null) }
    var lazyRpcClient by remember { mutableStateOf<SolanaRpcClient?>(null) }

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
    val latestActiveUrl by rememberUpdatedState(activeUrl)
    val activeHost = remember(activeUrl, state.currentHost) {
        state.currentHost.takeIf { it.isNotBlank() }
            ?: BrowserFirewallBridge.extractTrustedOrigin(activeUrl)?.host
            ?: extractHttpHost(activeUrl).orEmpty()
    }
    val latestActiveHost by rememberUpdatedState(activeHost)
    val effectiveCluster = controllerState?.activeCluster ?: state.activeCluster
    val effectiveWallet = controllerState?.connectedAddress ?: state.connectedWalletAddress
    val effectiveDomainLabel = remember(activeHost, state.currentHost, state.domainLabel, activeUrl, onClassifyHost) {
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

    var isAddressFocused by remember { mutableStateOf(false) }
    var addressInput by rememberSaveable {
        mutableStateOf(formatBrowserAddressDisplay(activeUrl))
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewBridgeRef by remember { mutableStateOf<BrowserFirewallBridge?>(null) }
    var lastCrashedWebViewRef by remember { mutableStateOf<WebView?>(null) }
    var rendererCrashed by remember { mutableStateOf(false) }
    var webViewInstanceKey by remember { mutableIntStateOf(0) }
    var lastLoadedUrl by remember { mutableStateOf<String?>(null) }
    var lastLoadedWebViewRef by remember { mutableStateOf<WebView?>(null) }
    var lastRequestedRootUrl by remember { mutableStateOf<String?>(null) }
    var localExplicitNavSeq by remember { mutableLongStateOf(0L) }
    var lastHandledExplicitNavSeq by remember { mutableLongStateOf(0L) }
    var lastHandledExternalNonce by remember { mutableLongStateOf(0L) }
    var lastHandledApprovalLoadSig by remember { mutableStateOf<String?>(null) }
    var lastApprovedNavigationAtMs by remember { mutableLongStateOf(0L) }
    var pendingApprovedNavigationUrl by remember { mutableStateOf<String?>(null) }
    val recentReportedWebUrls = remember { ArrayDeque<Pair<String, Long>>() }

    var pageProgress by remember { mutableIntStateOf(0) }
    var isWebLoading by remember { mutableStateOf(false) }
    var hasCommittedCurrentPage by remember { mutableStateOf(false) }
    var hadLoadErrorForCurrentNav by remember { mutableStateOf(false) }
    var lastErrorUrl by remember { mutableStateOf<String?>(null) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var pageErrorHost by remember { mutableStateOf<String?>(null) }
    var pageErrorUrl by remember { mutableStateOf<String?>(null) }
    var isSlowLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var inputError by remember { mutableStateOf<String?>(null) }

    // Exact-once token decision key and inline TokenResultSheet fallback state
    var localApprovedTokenDecisionKey by remember { mutableStateOf<String?>(null) }
    var localApprovedSecondaryDecisionKey by remember { mutableStateOf<String?>(null) }
    var committedApprovedTokenKey by remember { mutableStateOf<String?>(null) }
    val latestStateApprovedTokenKey by rememberUpdatedState(state.approvedTokenDecisionKey)
    var revertingSpaDecisionKey by remember { mutableStateOf<String?>(null) }
    var revertingSpaStartedAtMs by remember { mutableLongStateOf(0L) }
    var localTokenSheet by remember { mutableStateOf<LocalBrowserTokenSheet?>(null) }
    var localTokenSheetAttemptId by remember { mutableLongStateOf(0L) }
    var localSuspiciousSheet by remember { mutableStateOf<SuspiciousWebsiteInfo?>(null) }
    var localTokenJob by remember { mutableStateOf<Job?>(null) }

    val recordReportedWebUrl: (String) -> Unit = { url ->
        val canonical = canonicalizeUrlForComparison(url)
        if (canonical != null) {
            val now = System.currentTimeMillis()
            while (recentReportedWebUrls.size >= 24) {
                recentReportedWebUrls.removeFirst()
            }
            recentReportedWebUrls.addLast(canonical to now)
        }
    }

    val isRecentLaggingEcho: (String, String?) -> Boolean = { candidateUrl, currentWebUrl ->
        val canonicalCandidate = canonicalizeUrlForComparison(candidateUrl)
        if (canonicalCandidate == null) {
            false
        } else {
            val now = System.currentTimeMillis()
            val candidateReportedAt = recentReportedWebUrls.lastOrNull { (u, ts) ->
                u == canonicalCandidate && (now - ts) <= 3_000L
            }?.second
            if (candidateReportedAt == null) {
                false
            } else {
                val currentCanonical = canonicalizeUrlForComparison(currentWebUrl)
                    ?: canonicalizeUrlForComparison(lastLoadedUrl)
                when {
                    currentCanonical == null -> false
                    currentCanonical == canonicalCandidate -> true
                    else -> recentReportedWebUrls.any { (u, ts) ->
                        u == currentCanonical && ts >= candidateReportedAt
                    }
                }
            }
        }
    }

    val clearStaleControllerMessagesIfAny: () -> Unit = {
        val currentCtrl = controller?.uiState?.value
        if (currentCtrl != null && (currentCtrl.lastErrorMessage != null || currentCtrl.lastEventMessage != null)) {
            controller.clearMessages()
        }
    }

    val isDecisionApprovedOrCommitted: (String?) -> Boolean = { decisionKey ->
        val currentApprovedKey = latestStateApprovedTokenKey ?: localApprovedTokenDecisionKey
        UnifiedUrlRouter.isSameDecision(decisionKey, currentApprovedKey) ||
            UnifiedUrlRouter.isSameDecision(decisionKey, localApprovedSecondaryDecisionKey) ||
            UnifiedUrlRouter.isSameDecision(decisionKey, committedApprovedTokenKey)
    }

    // Keep address bar synced when activeUrl changes unless the user is actively typing
    LaunchedEffect(activeUrl) {
        inputError = null
        if (!isAddressFocused) {
            addressInput = formatBrowserAddressDisplay(activeUrl)
        }
    }

    // Pause / resume active WebView and flush cookies across Activity lifecycle transitions
    DisposableEffect(lifecycleOwner, webViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            val view = webViewRef ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (!rendererCrashed) {
                        runCatching { view.onResume() }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    if (!rendererCrashed) {
                        runCatching { view.onPause() }
                    }
                    runCatching { CookieManager.getInstance().flush() }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val exitToBrowserHome: () -> Unit = {
        localTokenJob?.cancel()
        localTokenSheet = null
        localSuspiciousSheet = null
        val view = webViewRef
        if (view != null && !rendererCrashed) {
            runCatching { view.stopLoading() }
        }
        pageError = null
        pageErrorHost = null
        pageErrorUrl = null
        lastErrorUrl = null
        hadLoadErrorForCurrentNav = false
        hasCommittedCurrentPage = false
        isSlowLoading = false
        isWebLoading = false
        pageProgress = 0
        canGoBack = false
        inputError = null
        lastLoadedUrl = null
        lastLoadedWebViewRef = null
        lastRequestedRootUrl = null
        lastHandledApprovalLoadSig = null
        pendingApprovedNavigationUrl = null
        recentReportedWebUrls.clear()
        localApprovedTokenDecisionKey = null
        localApprovedSecondaryDecisionKey = null
        committedApprovedTokenKey = null
        revertingSpaDecisionKey = null
        clearStaleControllerMessagesIfAny()
        onGoHome()
    }

    val handleNavigateBackOrHome: () -> Unit = {
        val view = webViewRef
        val blockedOrCurrentUrl = pageErrorUrl ?: activeUrl
        if (!rendererCrashed && hasNavigableDistinctBackHistory(view, blockedOrCurrentUrl)) {
            runCatching { view?.stopLoading() }
            pageError = null
            pageErrorHost = null
            pageErrorUrl = null
            lastErrorUrl = null
            hadLoadErrorForCurrentNav = false
            isSlowLoading = false
            isWebLoading = false
            pageProgress = 0
            inputError = null
            view?.goBack()
            canGoBack = hasNavigableDistinctBackHistory(view, null)
        } else {
            exitToBrowserHome()
        }
    }

    val retryActivePage: () -> Unit = {
        val targetUrl = pageErrorUrl?.takeIf { DefaultBrowserManager.isHttpOrHttpsUrl(it) } ?: activeUrl
        if (targetUrl != null) {
            pageError = null
            pageErrorHost = null
            pageErrorUrl = null
            lastErrorUrl = null
            hadLoadErrorForCurrentNav = false
            hasCommittedCurrentPage = false
            isSlowLoading = false
            isWebLoading = true
            pageProgress = 12
            inputError = null
            recentReportedWebUrls.clear()
            clearStaleControllerMessagesIfAny()
            val view = webViewRef
            if (view == null || rendererCrashed) {
                rendererCrashed = false
                lastLoadedUrl = null
                lastLoadedWebViewRef = null
                lastRequestedRootUrl = targetUrl
                webViewInstanceKey += 1
            } else {
                lastLoadedUrl = targetUrl
                lastLoadedWebViewRef = view
                lastRequestedRootUrl = targetUrl
                runCatching { view.stopLoading() }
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
                val attemptId = localTokenSheetAttemptId + 1L
                localTokenSheetAttemptId = attemptId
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
                    attemptId = attemptId,
                    isLoading = true,
                    mint = initialMint,
                    cluster = initialCluster,
                    sourceLabel = sourceLabel,
                    triggeredFromSpa = fromSpa,
                )
                val effectiveProxyClient = lazyProxyApiClient ?: ProxyApiClient().also { lazyProxyApiClient = it }
                val effectiveRpcClient = lazyRpcClient ?: SolanaRpcClient().also { lazyRpcClient = it }
                localTokenJob = coroutineScope.launch {
                    val loaded = loadBrowserTokenSheetData(
                        target = target,
                        proxyApiClient = effectiveProxyClient,
                        rpcClient = effectiveRpcClient,
                    )
                    if (localTokenSheet?.attemptId == attemptId &&
                        UnifiedUrlRouter.isSameDecision(localTokenSheet?.decisionKey, key)
                    ) {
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
            val now = System.currentTimeMillis()
            val activeRevertKey = revertingSpaDecisionKey?.takeIf { (now - revertingSpaStartedAtMs) <= 2_000L }
            if (activeRevertKey == null && revertingSpaDecisionKey != null) {
                revertingSpaDecisionKey = null
            }

            val decision = UnifiedUrlRouter.route(clean, GateInvocationSource.LINK_CLICK)
            when (decision.destination) {
                RouteDestination.TOKEN_OR_TX_REVIEW -> {
                    val decisionKey = decision.decisionKey
                    val parsedTarget = decision.parsedTarget
                    val isDefaultJupiterHomepageHydration = fromVisitedHistory &&
                        !hasCommittedCurrentPage &&
                        decision.normalizedHost.equals("jup.ag", ignoreCase = true) &&
                        isBareRootHomepageUrl(lastRequestedRootUrl) &&
                        parsedTarget is GateTarget.TokenInspection &&
                        parsedTarget.mint in DEFAULT_JUPITER_HOMEPAGE_MINTS

                    if (isDefaultJupiterHomepageHydration) {
                        recordReportedWebUrl(decision.normalizedUrl)
                        lastLoadedUrl = decision.normalizedUrl
                        canGoBack = hasNavigableDistinctBackHistory(view, null)
                        if (!isAddressFocused) {
                            addressInput = formatBrowserAddressDisplay(decision.normalizedUrl)
                        }
                    } else if (!isDecisionApprovedOrCommitted(decisionKey)) {
                        runCatching { view.stopLoading() }
                        isWebLoading = false
                        isSlowLoading = false
                        pageProgress = 0
                        val currentWebKey = runCatching { view.url }.getOrNull()?.let { currentUrlStr ->
                            UnifiedUrlRouter.route(currentUrlStr, GateInvocationSource.LINK_CLICK).decisionKey
                        }
                        if (UnifiedUrlRouter.isSameDecision(currentWebKey, decisionKey) &&
                            !rendererCrashed &&
                            hasNavigableDistinctBackHistory(view, decision.normalizedUrl) &&
                            activeRevertKey != decisionKey
                        ) {
                            revertingSpaDecisionKey = decisionKey
                            revertingSpaStartedAtMs = now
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
                            sameBrowserUrl(runCatching { view.url }.getOrNull(), decision.normalizedUrl)
                        if (isCommittedNavigation) {
                            recordReportedWebUrl(decision.normalizedUrl)
                            lastLoadedUrl = decision.normalizedUrl
                            canGoBack = hasNavigableDistinctBackHistory(view, null)
                            controller?.onPageUrlChanged(decision.normalizedUrl)
                            onPageUrlChanged?.invoke(decision.normalizedUrl)
                            if (!isAddressFocused) {
                                addressInput = formatBrowserAddressDisplay(decision.normalizedUrl)
                            }
                        }
                    }
                }

                RouteDestination.SECURITY_WARNING -> {
                    localApprovedTokenDecisionKey = null
                    localApprovedSecondaryDecisionKey = null
                    committedApprovedTokenKey = null
                    runCatching { view.stopLoading() }
                    isWebLoading = false
                    isSlowLoading = false
                    pageProgress = 0
                    val currentWebUrl = runCatching { view.url }.getOrNull()
                    val currentWebHost = currentWebUrl?.let { currentUrlStr ->
                        UnifiedUrlRouter.route(currentUrlStr, GateInvocationSource.LINK_CLICK).normalizedHost
                    }
                    if (currentWebHost == decision.normalizedHost &&
                        !rendererCrashed &&
                        hasNavigableDistinctBackHistory(view, currentWebUrl)
                    ) {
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
                    // Ignore delayed goBack() callbacks after the user already tapped "Continue to website"
                    val isSupersededRevertEcho = (now - lastApprovedNavigationAtMs) <= 1_500L &&
                        pendingApprovedNavigationUrl != null &&
                        !sameBrowserUrl(decision.normalizedUrl, pendingApprovedNavigationUrl)
                    if (isSupersededRevertEcho) {
                        revertingSpaDecisionKey = null
                    } else {
                        val wasReverting = activeRevertKey != null
                        if (wasReverting) {
                            revertingSpaDecisionKey = null
                        }
                        val isCommittedNavigation = fromVisitedHistory ||
                            sameBrowserUrl(runCatching { view.url }.getOrNull(), decision.normalizedUrl)
                        val activeKeyToCheck = localApprovedTokenDecisionKey ?: committedApprovedTokenKey
                        val shouldKeepApproval = activeKeyToCheck != null &&
                            shouldPreserveLocalTokenApproval(decision.normalizedUrl, decision, activeKeyToCheck)
                        if (isCommittedNavigation) {
                            if (!wasReverting && !shouldKeepApproval) {
                                if (localApprovedTokenDecisionKey != null) {
                                    localApprovedTokenDecisionKey = null
                                    localApprovedSecondaryDecisionKey = null
                                    controller?.onSpaRouteCandidate(decision.normalizedUrl)
                                }
                                committedApprovedTokenKey = null
                            }
                            recordReportedWebUrl(decision.normalizedUrl)
                            lastLoadedUrl = decision.normalizedUrl
                            canGoBack = hasNavigableDistinctBackHistory(view, null)
                            controller?.onPageUrlChanged(decision.normalizedUrl)
                            onPageUrlChanged?.invoke(decision.normalizedUrl)
                            if (!isAddressFocused) {
                                addressInput = formatBrowserAddressDisplay(decision.normalizedUrl)
                            }
                        } else if (!wasReverting && !shouldKeepApproval && localApprovedTokenDecisionKey != null) {
                            localApprovedTokenDecisionKey = null
                            localApprovedSecondaryDecisionKey = null
                            committedApprovedTokenKey = null
                            controller?.onSpaRouteCandidate(decision.normalizedUrl)
                        }
                    }
                }
            }
        }
    }

    val submitAddress: (String) -> Unit = { raw ->
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        isAddressFocused = false
        val normalized = normalizeBrowserInput(raw)
        if (normalized == null) {
            inputError = "Enter a valid website address."
        } else {
            inputError = null
            recentReportedWebUrls.clear()
            clearStaleControllerMessagesIfAny()
            if (controller == null) {
                val decision = UnifiedUrlRouter.route(normalized, GateInvocationSource.LINK_CLICK)
                if (decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
                    !isDecisionApprovedOrCommitted(decision.decisionKey) &&
                    (decision.parsedTarget is GateTarget.TokenInspection || decision.parsedTarget is GateTarget.PoolUrlTarget)
                ) {
                    launchLocalTokenInspection(decision, false)
                } else {
                    localExplicitNavSeq += 1L
                    onNavigateUrl(normalized)
                }
            } else {
                localExplicitNavSeq += 1L
                onNavigateUrl(normalized)
            }
        }
    }

    // Keep WebView synchronized when state.currentUrl updates externally (e.g., Continue to website or router handoff)
    LaunchedEffect(
        activeUrl,
        state.approvedTokenDecisionKey,
        state.navigationNonce,
        webViewRef,
        localExplicitNavSeq,
        rendererCrashed,
    ) {
        if (activeUrl == null) {
            localApprovedTokenDecisionKey = null
            localApprovedSecondaryDecisionKey = null
            committedApprovedTokenKey = null
            revertingSpaDecisionKey = null
            lastLoadedUrl = null
            lastLoadedWebViewRef = null
            lastRequestedRootUrl = null
            lastHandledApprovalLoadSig = null
            pendingApprovedNavigationUrl = null
            recentReportedWebUrls.clear()
            pageError = null
            pageErrorHost = null
            pageErrorUrl = null
            lastErrorUrl = null
            hadLoadErrorForCurrentNav = false
            hasCommittedCurrentPage = false
            rendererCrashed = false
            isWebLoading = false
            isSlowLoading = false
            pageProgress = 0
            canGoBack = false
            inputError = null
            return@LaunchedEffect
        }

        val isExplicitLocalNav = localExplicitNavSeq != lastHandledExplicitNavSeq
        val isNewExternalNonce = state.navigationNonce != 0L && state.navigationNonce != lastHandledExternalNonce
        val approvalSig = state.approvedTokenDecisionKey?.let { key ->
            "$key|${canonicalizeUrlForComparison(activeUrl).orEmpty()}"
        }
        val isNewTokenApproval = approvalSig != null && approvalSig != lastHandledApprovalLoadSig

        if (isNewTokenApproval) {
            lastApprovedNavigationAtMs = System.currentTimeMillis()
            pendingApprovedNavigationUrl = activeUrl
            revertingSpaDecisionKey = null
            recentReportedWebUrls.clear()
        }

        // If the renderer crashed previously and a new navigation / approval / explicit command arrives,
        // recreate the WebView instance immediately so the new URL loads cleanly.
        if (rendererCrashed) {
            val isNewTarget = pageErrorUrl == null || !sameBrowserUrl(activeUrl, pageErrorUrl)
            if (isNewTarget || isExplicitLocalNav || isNewExternalNonce || isNewTokenApproval) {
                rendererCrashed = false
                pageError = null
                pageErrorHost = null
                pageErrorUrl = null
                lastErrorUrl = null
                hadLoadErrorForCurrentNav = false
                hasCommittedCurrentPage = false
                lastLoadedUrl = null
                lastLoadedWebViewRef = null
                recentReportedWebUrls.clear()
                webViewInstanceKey += 1
            }
            return@LaunchedEffect
        }

        val view = webViewRef ?: return@LaunchedEffect
        val isFreshWebView = lastLoadedWebViewRef !== view
        val currentWebUrl = runCatching { view.url }.getOrNull()

        val shouldForceLoad = isFreshWebView || isExplicitLocalNav || isNewExternalNonce || isNewTokenApproval
        val isLaggingRedirectEcho = !shouldForceLoad && isRecentLaggingEcho(activeUrl, currentWebUrl)
        val shouldLoad = shouldForceLoad || (
            !isLaggingRedirectEcho &&
                !sameBrowserUrl(activeUrl, lastLoadedUrl) &&
                !sameBrowserUrl(activeUrl, currentWebUrl)
            )

        if (isExplicitLocalNav) {
            lastHandledExplicitNavSeq = localExplicitNavSeq
        }
        if (isNewExternalNonce) {
            lastHandledExternalNonce = state.navigationNonce
        }
        if (isNewTokenApproval) {
            lastHandledApprovalLoadSig = approvalSig
        }

        if (shouldLoad) {
            pageError = null
            pageErrorHost = null
            pageErrorUrl = null
            lastErrorUrl = null
            hadLoadErrorForCurrentNav = false
            hasCommittedCurrentPage = false
            isWebLoading = true
            isSlowLoading = false
            pageProgress = 12
            lastLoadedUrl = activeUrl
            lastLoadedWebViewRef = view
            lastRequestedRootUrl = activeUrl
            recentReportedWebUrls.clear()
            if (!isFreshWebView) {
                runCatching { view.stopLoading() }
            }
            view.loadUrl(activeUrl)
        }
    }

    // Surface a non-blocking slow-load notice if a page stays stalled before first paint past 6 seconds
    LaunchedEffect(isWebLoading, activeUrl, hasCommittedCurrentPage) {
        if (!isWebLoading || activeUrl == null || hasCommittedCurrentPage) {
            isSlowLoading = false
            return@LaunchedEffect
        }
        isSlowLoading = false
        delay(6_000L)
        if (isWebLoading && !hasCommittedCurrentPage && pageError == null && pageProgress < 80) {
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

    val activeSuspiciousSheet = state.suspiciousSiteSheet ?: localSuspiciousSheet
    val hasLocalOverlaySheet = activeSuspiciousSheet != null ||
        resolvedTransactionImpact != null ||
        resolvedMessageReview != null ||
        resolvedConnectReview != null ||
        localTokenSheet != null

    // Handle Android system Back cleanly when browsing a page so WebView history and instant Home exit work
    BackHandler(enabled = activeUrl != null && !hasLocalOverlaySheet) {
        handleNavigateBackOrHome()
    }

    // Single prioritized modal sheet slot so two ModalBottomSheet dialogs never stack with double scrims
    when {
        activeSuspiciousSheet != null -> {
            val suspiciousInfo = activeSuspiciousSheet
            val isLocal = state.suspiciousSiteSheet == null
            val handleDismissSuspicious: () -> Unit = {
                if (isLocal) {
                    localSuspiciousSheet = null
                } else {
                    onDismissSuspiciousSite()
                }
                isWebLoading = false
                isSlowLoading = false
                pageProgress = 0
                val view = webViewRef
                val currentWebUrl = runCatching { view?.url }.getOrNull()
                val currentHostNorm = extractHttpHost(currentWebUrl)?.removePrefix("www.")
                val suspiciousHostNorm = suspiciousInfo.host.trim().lowercase().removePrefix("www.")
                val isSittingOnSuspiciousPage = !currentHostNorm.isNullOrBlank() &&
                    suspiciousHostNorm.isNotBlank() &&
                    (currentHostNorm == suspiciousHostNorm || currentHostNorm.endsWith(".$suspiciousHostNorm"))
                val isStrandedBlankPage = activeUrl != null &&
                    !hasCommittedCurrentPage &&
                    (currentWebUrl.isNullOrBlank() || currentWebUrl == "about:blank" || isSittingOnSuspiciousPage)
                when {
                    isSittingOnSuspiciousPage &&
                        !rendererCrashed &&
                        hasNavigableDistinctBackHistory(view, currentWebUrl) -> {
                        runCatching { view?.stopLoading() }
                        view?.goBack()
                    }
                    isSittingOnSuspiciousPage || isStrandedBlankPage -> {
                        exitToBrowserHome()
                    }
                    else -> Unit
                }
            }
            val proceedAction: (() -> Unit)? = when {
                isLocal && suspiciousInfo.domainLabel == DomainRiskLabel.SUSPICIOUS -> {
                    {
                        val targetUrl = suspiciousInfo.url
                        localSuspiciousSheet = null
                        recentReportedWebUrls.clear()
                        localExplicitNavSeq += 1L
                        onNavigateUrl(targetUrl)
                    }
                }
                onProceedSuspiciousSite != null -> {
                    {
                        recentReportedWebUrls.clear()
                        localExplicitNavSeq += 1L
                        onProceedSuspiciousSite()
                    }
                }
                else -> null
            }
            key("suspicious", suspiciousInfo.url, suspiciousInfo.domainLabel) {
                SuspiciousWebsiteSheet(
                    info = suspiciousInfo,
                    onGoBack = handleDismissSuspicious,
                    onProceedAnyway = proceedAction,
                    onDismiss = handleDismissSuspicious,
                )
            }
        }

        resolvedTransactionImpact != null -> {
            val txInfo = resolvedTransactionImpact
            key("tx", txInfo.origin, txInfo.title, txInfo.transactionCount) {
                TransactionImpactSheet(
                    info = txInfo,
                    onReject = handleReject,
                    onApprove = handleApprove,
                    onOpenUrl = onOpenExternalUrl,
                )
            }
        }

        resolvedMessageReview != null -> {
            val messageInfo = resolvedMessageReview
            key("msg", messageInfo.origin, messageInfo.messagePreview) {
                MessageReviewSheet(
                    info = messageInfo,
                    onReject = handleReject,
                    onApprove = handleApprove,
                )
            }
        }

        resolvedConnectReview != null -> {
            val connectInfo = resolvedConnectReview
            key("connect", connectInfo.origin, connectInfo.host) {
                ConnectReviewSheet(
                    info = connectInfo,
                    onReject = handleReject,
                    onApprove = handleApprove,
                )
            }
        }

        localTokenSheet != null -> {
            val sheet = localTokenSheet!!
            val dismissLocalTokenSheet: () -> Unit = {
                localTokenJob?.cancel()
                val pendingKey = sheet.decisionKey
                val wasSpa = sheet.triggeredFromSpa
                val targetUrl = sheet.targetUrl
                localTokenSheet = null
                isWebLoading = false
                isSlowLoading = false
                val view = webViewRef
                val currentWebUrl = runCatching { view?.url }.getOrNull()
                if (view != null && wasSpa && !rendererCrashed) {
                    val currentKey = currentWebUrl?.let {
                        UnifiedUrlRouter.route(it, GateInvocationSource.LINK_CLICK).decisionKey
                    }
                    if (UnifiedUrlRouter.isSameDecision(currentKey, pendingKey)) {
                        if (hasNavigableDistinctBackHistory(view, targetUrl)) {
                            revertingSpaDecisionKey = pendingKey
                            revertingSpaStartedAtMs = System.currentTimeMillis()
                            view.goBack()
                        } else {
                            exitToBrowserHome()
                        }
                    }
                } else if (activeUrl != null &&
                    !hasCommittedCurrentPage &&
                    (currentWebUrl.isNullOrBlank() ||
                        currentWebUrl == "about:blank" ||
                        sameBrowserUrl(currentWebUrl, targetUrl))
                ) {
                    exitToBrowserHome()
                }
            }
            key("local_token", sheet.decisionKey, sheet.targetUrl, sheet.attemptId) {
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
                    onOpenUrl = onOpenExternalUrl?.let { openExternal ->
                        { externalUrl ->
                            localTokenJob?.cancel()
                            localTokenSheet = null
                            openExternal(externalUrl)
                        }
                    },
                    onContinueToWebsite = {
                        localTokenJob?.cancel()
                        localApprovedTokenDecisionKey = sheet.decisionKey
                        localApprovedSecondaryDecisionKey = sheet.mint
                            ?.takeIf { GateIntentParser.isValidSolanaPublicKey(it) && !sheet.resolvedFromPool.isNullOrBlank() }
                            ?.let { resolvedMint ->
                                UnifiedUrlRouter.tokenDecisionKey(
                                    GateTarget.TokenInspection(
                                        mint = resolvedMint,
                                        cluster = sheet.cluster,
                                        rawInput = sheet.targetUrl,
                                        originalUrl = sheet.targetUrl,
                                    ),
                                )
                            }
                        lastApprovedNavigationAtMs = System.currentTimeMillis()
                        pendingApprovedNavigationUrl = sheet.targetUrl
                        revertingSpaDecisionKey = null
                        recentReportedWebUrls.clear()
                        val targetUrl = sheet.targetUrl
                        localTokenSheet = null
                        val view = webViewRef
                        if (view != null && !rendererCrashed && sameBrowserUrl(activeUrl, targetUrl)) {
                            pageError = null
                            pageErrorHost = null
                            pageErrorUrl = null
                            lastErrorUrl = null
                            hadLoadErrorForCurrentNav = false
                            hasCommittedCurrentPage = false
                            isWebLoading = true
                            isSlowLoading = false
                            pageProgress = 12
                            lastLoadedUrl = targetUrl
                            lastLoadedWebViewRef = view
                            lastRequestedRootUrl = targetUrl
                            runCatching { view.stopLoading() }
                            view.loadUrl(targetUrl)
                        } else {
                            lastLoadedUrl = null
                            localExplicitNavSeq += 1L
                            onNavigateUrl(targetUrl)
                        }
                    },
                    isNonMintAccount = sheet.nonMintAccountInfo != null,
                    nonMintAccountInfo = sheet.nonMintAccountInfo,
                    sourceLabel = sheet.sourceLabel,
                    resolvedFromPool = sheet.resolvedFromPool,
                )
            }
        }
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
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (activeUrl != null) {
                            if (canGoBack && !rendererCrashed) {
                                IconButton(
                                    onClick = handleNavigateBackOrHome,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "Back",
                                        tint = SunlitPalette.TextPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                IconButton(
                                    onClick = exitToBrowserHome,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Home,
                                        contentDescription = "Browser home",
                                        tint = SunlitPalette.TextSecondary,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = exitToBrowserHome,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Home,
                                        contentDescription = "Browser home",
                                        tint = SunlitPalette.TextPrimary,
                                        modifier = Modifier.size(20.dp),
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
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { focusState ->
                                    isAddressFocused = focusState.isFocused
                                },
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
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Clear",
                                            tint = SunlitPalette.TextSecondary,
                                            modifier = Modifier.size(18.dp),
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
                                    val currentWebUrl = runCatching { view?.url }.getOrNull()
                                    if (pageError != null ||
                                        rendererCrashed ||
                                        view == null ||
                                        currentWebUrl.isNullOrBlank() ||
                                        currentWebUrl == "about:blank"
                                    ) {
                                        retryActivePage()
                                    } else {
                                        pageError = null
                                        pageErrorHost = null
                                        pageErrorUrl = null
                                        lastErrorUrl = null
                                        hadLoadErrorForCurrentNav = false
                                        hasCommittedCurrentPage = false
                                        isSlowLoading = false
                                        isWebLoading = true
                                        pageProgress = 12
                                        recentReportedWebUrls.clear()
                                        clearStaleControllerMessagesIfAny()
                                        view.reload()
                                    }
                                },
                                modifier = Modifier.size(40.dp),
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

                    val activeInputError = inputError?.takeIf { it.isNotBlank() }
                    if (activeInputError != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = activeInputError,
                                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Critical),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { inputError = null },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss input error",
                                    tint = SunlitPalette.Critical,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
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
                    canGoBack = canGoBack && !rendererCrashed,
                    onRetry = retryActivePage,
                    onBackOrHome = handleNavigateBackOrHome,
                )
            }

            // Optional status / error notice (normalizes blank strings, clears both state & controller errors cleanly)
            val stateError = state.errorMessage?.trim()?.takeIf { it.isNotEmpty() }
            val controllerError = controllerState?.lastErrorMessage?.trim()?.takeIf { it.isNotEmpty() }
            val stateStatus = state.statusMessage?.trim()?.takeIf { it.isNotEmpty() }
            val controllerStatus = controllerState?.lastEventMessage?.trim()?.takeIf { it.isNotEmpty() }
            val effectiveError = stateError ?: controllerError
            val effectiveStatus = stateStatus ?: controllerStatus

            var dismissedErrorMessage by rememberSaveable { mutableStateOf<String?>(null) }
            var dismissedStatusMessage by rememberSaveable { mutableStateOf<String?>(null) }

            LaunchedEffect(effectiveError, effectiveStatus) {
                if (effectiveError == null) {
                    dismissedErrorMessage = null
                } else if (dismissedErrorMessage != null && dismissedErrorMessage != effectiveError) {
                    dismissedErrorMessage = null
                }
                if (effectiveStatus == null) {
                    dismissedStatusMessage = null
                } else if (dismissedStatusMessage != null && dismissedStatusMessage != effectiveStatus) {
                    dismissedStatusMessage = null
                }
            }

            val visibleError = effectiveError?.takeUnless { it == dismissedErrorMessage }
            val visibleStatus = effectiveStatus?.takeUnless { it == dismissedStatusMessage }
            val bannerIsError = visibleError != null
            val bannerText = visibleError ?: visibleStatus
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = if (bannerIsError) SunlitPalette.Critical else SunlitPalette.Action,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 8.dp),
                        )
                        IconButton(
                            onClick = {
                                dismissedErrorMessage = effectiveError
                                dismissedStatusMessage = effectiveStatus
                                controller?.clearMessages()
                                onDismissBanner()
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss",
                                tint = if (bannerIsError) SunlitPalette.Critical else SunlitPalette.Action,
                                modifier = Modifier.size(18.dp),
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
                    onSelectShortcut = { shortcut ->
                        inputError = null
                        recentReportedWebUrls.clear()
                        clearStaleControllerMessagesIfAny()
                        localExplicitNavSeq += 1L
                        onNavigateUrl(shortcut.url)
                    },
                    onSelectRecent = { site ->
                        inputError = null
                        recentReportedWebUrls.clear()
                        clearStaleControllerMessagesIfAny()
                        if (controller == null) {
                            val decision = UnifiedUrlRouter.route(site.url, GateInvocationSource.LINK_CLICK)
                            if (decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
                                !isDecisionApprovedOrCommitted(decision.decisionKey) &&
                                (decision.parsedTarget is GateTarget.TokenInspection || decision.parsedTarget is GateTarget.PoolUrlTarget)
                            ) {
                                launchLocalTokenInspection(decision, false)
                            } else {
                                localExplicitNavSeq += 1L
                                onNavigateUrl(site.url)
                            }
                        } else {
                            localExplicitNavSeq += 1L
                            onNavigateUrl(site.url)
                        }
                    },
                    onClearBrowsingHistory = onClearBrowsingHistory,
                    modifier = Modifier.weight(1f),
                )
            } else {
                val latestController by rememberUpdatedState(controller)
                val latestCluster by rememberUpdatedState(state.activeCluster)
                val latestOnPageUrlChanged by rememberUpdatedState(onPageUrlChanged)
                val latestOnPageFinished by rememberUpdatedState(onPageFinished)
                val latestShouldAllowNavigation by rememberUpdatedState(shouldAllowNavigation)
                val latestHandleSpaOrHistory by rememberUpdatedState(handleSpaOrHistoryRouteCandidate)
                val latestLaunchLocalToken by rememberUpdatedState(launchLocalTokenInspection)
                val latestRecordReportedWebUrl by rememberUpdatedState(recordReportedWebUrl)
                val latestIsDecisionApproved by rememberUpdatedState(isDecisionApprovedOrCommitted)

                // Re-attach bridge cleanly if controller instance changes without destroying the live WebView
                DisposableEffect(controller, webViewBridgeRef) {
                    val currentBridge = webViewBridgeRef
                    if (controller != null && currentBridge != null) {
                        controller.attachBridge(currentBridge)
                    }
                    onDispose {
                        if (currentBridge != null && webViewBridgeRef === currentBridge) {
                            controller?.attachBridge(null)
                        }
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
                                        if (newProgress >= 100) {
                                            pageProgress = 100
                                            isWebLoading = false
                                            isSlowLoading = false
                                        } else if (isWebLoading && newProgress > 0) {
                                            pageProgress = newProgress
                                            if (newProgress >= 80) {
                                                isSlowLoading = false
                                            }
                                        }
                                    }

                                    override fun onPermissionRequest(request: PermissionRequest?) {
                                        if (request == null) return
                                        val isHttpsOrigin = request.origin?.scheme.equals("https", ignoreCase = true)
                                        val protectedMedia = request.resources?.filter {
                                            it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                                        }.orEmpty()
                                        if (isHttpsOrigin && protectedMedia.isNotEmpty()) {
                                            request.grant(protectedMedia.toTypedArray())
                                        } else {
                                            request.deny()
                                        }
                                    }

                                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                        if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                            runCatching {
                                                Log.w(
                                                    BROWSER_LOG_TAG,
                                                    "JS console error (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()}): ${consoleMessage.message()}",
                                                )
                                            }
                                        }
                                        return super.onConsoleMessage(consoleMessage)
                                    }
                                }

                                webView.webViewClient = BrowserFirewallBridge.createHardenedWebViewClient(
                                    assetLoader = assetLoader,
                                    initialPublicKeyProvider = {
                                        val ctrlState = latestController?.uiState?.value
                                        val currentOrigin = BrowserFirewallBridge.extractTrustedOrigin(
                                            runCatching { webView.url }.getOrNull() ?: latestActiveUrl,
                                        )?.origin
                                        if (ctrlState != null &&
                                            currentOrigin != null &&
                                            currentOrigin in ctrlState.connectedOrigins
                                        ) {
                                            ctrlState.connectedAddress
                                        } else {
                                            null
                                        }
                                    },
                                    initialChainProvider = {
                                        (latestController?.uiState?.value?.activeCluster ?: latestCluster).toMwaChainId()
                                    },
                                    connectedOriginsProvider = {
                                        latestController?.uiState?.value?.connectedOrigins.orEmpty()
                                    },
                                    onPageStartedCallback = { startedUrl ->
                                        pageError = null
                                        pageErrorHost = null
                                        pageErrorUrl = null
                                        lastErrorUrl = null
                                        hadLoadErrorForCurrentNav = false
                                        hasCommittedCurrentPage = false
                                        isSlowLoading = false
                                        isWebLoading = true
                                        pageProgress = 15
                                        if (!startedUrl.isNullOrBlank() &&
                                            DefaultBrowserManager.isHttpOrHttpsUrl(startedUrl)
                                        ) {
                                            latestRecordReportedWebUrl(startedUrl)
                                        }
                                    },
                                    onPageCommitVisibleCallback = { _ ->
                                        hasCommittedCurrentPage = true
                                        isSlowLoading = false
                                        canGoBack = hasNavigableDistinctBackHistory(webView, null)
                                    },
                                    onNavigationBlocked = { _ ->
                                        isWebLoading = false
                                        isSlowLoading = false
                                        pageProgress = 0
                                    },
                                    onUrlChanged = { url ->
                                        if (pageError != null &&
                                            lastErrorUrl != null &&
                                            !url.isNullOrBlank() &&
                                            !sameBrowserUrl(url, lastErrorUrl)
                                        ) {
                                            pageError = null
                                            pageErrorHost = null
                                            pageErrorUrl = null
                                            lastErrorUrl = null
                                            hadLoadErrorForCurrentNav = false
                                        }
                                        if (!url.isNullOrBlank() && DefaultBrowserManager.isHttpOrHttpsUrl(url)) {
                                            val urlDecision = UnifiedUrlRouter.route(url, GateInvocationSource.LINK_CLICK)
                                            val isDefaultJupiterHydration =
                                                urlDecision.normalizedHost.equals("jup.ag", ignoreCase = true) &&
                                                    isBareRootHomepageUrl(lastRequestedRootUrl) &&
                                                    (urlDecision.parsedTarget as? GateTarget.TokenInspection)?.mint in
                                                    DEFAULT_JUPITER_HOMEPAGE_MINTS
                                            val isBlockedUnapprovedToken =
                                                urlDecision.destination == RouteDestination.TOKEN_OR_TX_REVIEW &&
                                                    !isDefaultJupiterHydration &&
                                                    !latestIsDecisionApproved(urlDecision.decisionKey)
                                            if (!isBlockedUnapprovedToken) {
                                                latestRecordReportedWebUrl(url)
                                                lastLoadedUrl = url
                                                canGoBack = hasNavigableDistinctBackHistory(webView, null)
                                                latestController?.onPageUrlChanged(url)
                                                latestOnPageUrlChanged?.invoke(url)
                                                if (!isAddressFocused) {
                                                    addressInput = formatBrowserAddressDisplay(url)
                                                }
                                            }
                                        }
                                    },
                                    shouldAllowNavigation = { targetUrl ->
                                        val isAllowedWebScheme = DefaultBrowserManager.isHttpOrHttpsUrl(targetUrl)
                                        if (!isAllowedWebScheme) {
                                            isWebLoading = false
                                            isSlowLoading = false
                                            pageProgress = 0
                                            false
                                        } else {
                                            val decision = UnifiedUrlRouter.route(targetUrl, GateInvocationSource.LINK_CLICK)
                                            val allowed = if (decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW) {
                                                val allowCb = latestShouldAllowNavigation
                                                if (latestIsDecisionApproved(decision.decisionKey)) {
                                                    true
                                                } else if (allowCb != null) {
                                                    allowCb.invoke(targetUrl)
                                                } else {
                                                    latestLaunchLocalToken(decision, false)
                                                    false
                                                }
                                            } else {
                                                if (decision.destination == RouteDestination.INTERNAL_DAPP_BROWSER ||
                                                    decision.destination == RouteDestination.EXTERNAL_OR_NORMAL_WEB
                                                ) {
                                                    val activeKey = localApprovedTokenDecisionKey ?: committedApprovedTokenKey
                                                    if (activeKey != null &&
                                                        !shouldPreserveLocalTokenApproval(targetUrl, decision, activeKey)
                                                    ) {
                                                        localApprovedTokenDecisionKey = null
                                                        localApprovedSecondaryDecisionKey = null
                                                        committedApprovedTokenKey = null
                                                    }
                                                }
                                                latestShouldAllowNavigation?.invoke(targetUrl) ?: true
                                            }
                                            if (allowed) {
                                                pageError = null
                                                pageErrorHost = null
                                                pageErrorUrl = null
                                                lastErrorUrl = null
                                                hadLoadErrorForCurrentNav = false
                                                isSlowLoading = false
                                            } else {
                                                isWebLoading = false
                                                isSlowLoading = false
                                                pageProgress = 0
                                            }
                                            allowed
                                        }
                                    },
                                    onVisitedHistoryUpdated = { url, isReload ->
                                        if (!isReload && !url.isNullOrBlank()) {
                                            latestHandleSpaOrHistory(webView, url, true)
                                        }
                                    },
                                    onPageFinishedCallback = { url ->
                                        isWebLoading = false
                                        isSlowLoading = false
                                        pageProgress = if (hadLoadErrorForCurrentNav) 0 else 100
                                        canGoBack = hasNavigableDistinctBackHistory(webView, null)
                                        if (!hadLoadErrorForCurrentNav) {
                                            hasCommittedCurrentPage = true
                                            if (!url.isNullOrBlank() && DefaultBrowserManager.isHttpOrHttpsUrl(url)) {
                                                val finishedDecision = UnifiedUrlRouter.route(url, GateInvocationSource.LINK_CLICK)
                                                if (finishedDecision.destination == RouteDestination.TOKEN_OR_TX_REVIEW) {
                                                    if (latestIsDecisionApproved(finishedDecision.decisionKey)) {
                                                        committedApprovedTokenKey = finishedDecision.decisionKey
                                                        // Consume one-time standalone approval after commit
                                                        localApprovedTokenDecisionKey = null
                                                        localApprovedSecondaryDecisionKey = null
                                                    }
                                                } else {
                                                    val activeKey = localApprovedTokenDecisionKey ?: committedApprovedTokenKey
                                                    if (activeKey == null ||
                                                        !shouldPreserveLocalTokenApproval(url, finishedDecision, activeKey)
                                                    ) {
                                                        localApprovedTokenDecisionKey = null
                                                        localApprovedSecondaryDecisionKey = null
                                                        committedApprovedTokenKey = null
                                                    }
                                                    revertingSpaDecisionKey = null
                                                }
                                            }
                                            latestOnPageFinished?.invoke(url)
                                        }
                                    },
                                    onPageError = { failedUrl, errorCode, description ->
                                        val isAborted = description.contains("ERR_ABORTED", ignoreCase = true)
                                        val currentWebUrl = runCatching { webView.url }.getOrNull()
                                        val expectedTarget = latestActiveUrl ?: lastLoadedUrl
                                        val isStaleError = !failedUrl.isNullOrBlank() &&
                                            !currentWebUrl.isNullOrBlank() &&
                                            !sameBrowserUrl(failedUrl, currentWebUrl) &&
                                            (expectedTarget == null || !sameBrowserUrl(failedUrl, expectedTarget))
                                        if (!isAborted && !isStaleError) {
                                            hadLoadErrorForCurrentNav = true
                                            lastErrorUrl = failedUrl ?: latestActiveUrl
                                            pageErrorHost = extractHttpHost(failedUrl) ?: latestActiveHost
                                            pageErrorUrl = failedUrl ?: latestActiveUrl
                                            isWebLoading = false
                                            isSlowLoading = false
                                            pageProgress = 0
                                            pageError = formatWebPageError(errorCode, description)
                                        }
                                    },
                                    onRenderProcessGoneCallback = {
                                        lastCrashedWebViewRef = webView
                                        rendererCrashed = true
                                        isWebLoading = false
                                        isSlowLoading = false
                                        hasCommittedCurrentPage = false
                                        canGoBack = false
                                        pageProgress = 0
                                        pageErrorHost = latestActiveHost
                                        pageErrorUrl = latestActiveUrl
                                        pageError = "Web page renderer stopped unexpectedly. Tap Retry to reload."
                                    },
                                )
                                webViewBridgeRef = bridge
                                webViewRef = webView
                                webView
                            },
                            onRelease = { releasingView ->
                                runCatching { CookieManager.getInstance().flush() }
                                if (webViewRef === releasingView) {
                                    latestController?.attachBridge(null)
                                    webViewRef = null
                                    webViewBridgeRef = null
                                    lastLoadedUrl = null
                                    lastLoadedWebViewRef = null
                                }
                                if (releasingView === lastCrashedWebViewRef) {
                                    lastCrashedWebViewRef = null
                                } else {
                                    runCatching { releasingView.stopLoading() }
                                    runCatching { releasingView.onPause() }
                                    runCatching { (releasingView.parent as? ViewGroup)?.removeView(releasingView) }
                                    runCatching { releasingView.destroy() }
                                }
                            },
                            update = {},
                        )
                    }

                    val activeError = pageError
                    if (activeError != null) {
                        BrowserPageErrorOverlay(
                            host = pageErrorHost?.takeIf { it.isNotBlank() } ?: activeHost,
                            errorMessage = activeError,
                            canGoBack = canGoBack && !rendererCrashed,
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
                    .padding(end = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onSetDefaultBrowser)
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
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
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(18.dp),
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

        is GateTarget.PoolUrlTarget -> coroutineScope {
            val poolResolveDeferred = async {
                proxyApiClient.resolvePoolUrl(target.dex, target.poolAddress, target.originalUrl)
            }
            val directAccountDeferred = async {
                try {
                    Result.success(rpcClient.getAccountInfo(target.cluster, target.poolAddress))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }

            when (val res = poolResolveDeferred.await()) {
                is ApiResult.Success -> {
                    directAccountDeferred.cancel()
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
                    val directAcc = directAccountDeferred.await().getOrNull()
                    if (directAcc != null && isBrowserMintAccount(directAcc.owner, directAcc.data)) {
                        loadBrowserMintOrAccount(
                            mint = target.poolAddress,
                            cluster = target.cluster,
                            verifyAccountType = false,
                            resolvedFromPool = null,
                            proxyApiClient = proxyApiClient,
                            rpcClient = rpcClient,
                            prefetchedAccount = directAcc,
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
    prefetchedAccount: SolanaAccountInfo? = null,
): LoadedBrowserTokenData = coroutineScope {
    var cachedAccount: SolanaAccountInfo? = prefetchedAccount
    var rpcFailedWithNetworkError = false

    val reviewDeferred = async { proxyApiClient.reviewToken(mint, cluster) }

    if (verifyAccountType) {
        val accRes = try {
            Result.success(rpcClient.getAccountInfo(cluster, mint))
        } catch (e: CancellationException) {
            reviewDeferred.cancel()
            throw e
        } catch (e: Exception) {
            if (e is SolanaRpcException && e.isNetworkError) {
                rpcFailedWithNetworkError = true
            }
            Result.failure(e)
        }
        if (accRes.isSuccess) {
            val acc = accRes.getOrNull()
            cachedAccount = acc
            val isRealMint = acc != null && isBrowserMintAccount(acc.owner, acc.data)
            if (!isRealMint) {
                reviewDeferred.cancel()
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
                return@coroutineScope LoadedBrowserTokenData(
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

    when (val res = reviewDeferred.await()) {
        is ApiResult.Success -> LoadedBrowserTokenData(
            resolvedMint = res.data.mint,
            cluster = res.data.cluster,
            tokenReview = res.data,
            resolvedFromPool = resolvedFromPool,
        )
        is ApiResult.Failure -> {
            val acc = cachedAccount ?: if (!rpcFailedWithNetworkError) {
                try {
                    rpcClient.getAccountInfo(cluster, mint)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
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
        val candidate = "https://" + trimmed.substring("https://".length)
        return if (extractHttpHost(candidate) != null) candidate else null
    }
    if (lower.startsWith("http://")) {
        val candidate = "http://" + trimmed.substring("http://".length)
        return if (extractHttpHost(candidate) != null) candidate else null
    }
    if (trimmed.contains(" ") || !trimmed.contains(".")) {
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        return "https://duckduckgo.com/?q=$encoded"
    }
    val candidate = "https://$trimmed"
    return if (extractHttpHost(candidate) != null) candidate else null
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
    canGoBack: Boolean = true,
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
                            text = if (canGoBack) "Go back" else "Open Home",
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

private const val BROWSER_LOG_TAG = "ProtectedBrowserScreen"

private val DEFAULT_JUPITER_HOMEPAGE_MINTS = setOf(
    "So11111111111111111111111111111111111111112",
    "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
)

private fun formatBrowserAddressDisplay(url: String?): String = when {
    url.isNullOrBlank() -> ""
    url == BrowserFirewallBridge.DEMO_DAPP_URL -> "Demo dApp (Devnet)"
    else -> url
}

private fun isBareRootHomepageUrl(url: String?): Boolean {
    val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val schemeEnd = trimmed.indexOf("://")
    val afterScheme = if (schemeEnd > 0) trimmed.substring(schemeEnd + 3) else trimmed
    val pathStart = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
    if (pathStart == -1) return true
    val rest = afterScheme.substring(pathStart)
    return rest == "/"
}

private fun shouldPreserveLocalTokenApproval(
    url: String,
    decision: RoutedUrlDecision,
    activeApprovedKey: String,
): Boolean {
    if (decision.destination == RouteDestination.SECURITY_WARNING) {
        return false
    }
    if (decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW) {
        return UnifiedUrlRouter.isSameDecision(activeApprovedKey, decision.decisionKey)
    }
    val trimmed = url.trim()
    if (trimmed.equals("about:blank", ignoreCase = true) || trimmed.startsWith("about:blank#", ignoreCase = true)) {
        return true
    }
    val lowerUrl = trimmed.lowercase()
    val host = decision.normalizedHost.lowercase().removePrefix("www.")
    val isChallengeRedirect = host.endsWith("cloudflare.com") ||
        lowerUrl.contains("/cdn-cgi/") ||
        lowerUrl.contains("__cf_chl") ||
        lowerUrl.contains("cf_chl_") ||
        lowerUrl.contains("cf_clearance") ||
        lowerUrl.contains("turnstile")
    if (isChallengeRedirect) {
        return true
    }
    val approvedHost = activeApprovedKey.substringBefore(':').lowercase().removePrefix("www.")
    val isSameHost = approvedHost.isNotEmpty() &&
        host.isNotEmpty() &&
        (host == approvedHost || host.endsWith(".$approvedHost") || approvedHost.endsWith(".$host"))
    if (!isSameHost) {
        return false
    }
    return !isBareRootHomepageUrl(trimmed)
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

private fun canonicalizeUrlForComparison(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) {
        return trimmed.trimEnd('/')
    }
    val scheme = trimmed.substring(0, schemeEnd).lowercase()
    val afterScheme = trimmed.substring(schemeEnd + 3)
    val authorityEnd = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
    val rawAuthority = if (authorityEnd == -1) afterScheme else afterScheme.substring(0, authorityEnd)
    val authority = rawAuthority.lowercase().let { auth ->
        when {
            scheme == "https" && auth.endsWith(":443") -> auth.removeSuffix(":443")
            scheme == "http" && auth.endsWith(":80") -> auth.removeSuffix(":80")
            else -> auth
        }
    }
    val rest = if (authorityEnd == -1) "" else afterScheme.substring(authorityEnd)
    val queryOrFragIdx = rest.indexOfFirst { it == '?' || it == '#' }
    val pathPart = if (queryOrFragIdx == -1) rest else rest.substring(0, queryOrFragIdx)
    val suffixPart = if (queryOrFragIdx == -1) "" else rest.substring(queryOrFragIdx)
    val normalizedPath = pathPart.trimEnd('/')
    return "$scheme://$authority$normalizedPath$suffixPart"
}

private fun sameBrowserUrl(a: String?, b: String?): Boolean {
    val normA = canonicalizeUrlForComparison(a) ?: return false
    val normB = canonicalizeUrlForComparison(b) ?: return false
    return normA == normB
}

private fun hasNavigableDistinctBackHistory(view: WebView?, excludedUrl: String? = null): Boolean {
    if (view == null || !view.canGoBack()) return false
    val history = runCatching { view.copyBackForwardList() }.getOrNull() ?: return false
    val prevIndex = history.currentIndex - 1
    if (prevIndex < 0) return false
    val prevUrl = history.getItemAtIndex(prevIndex)?.url?.trim() ?: return false
    if (prevUrl.isEmpty() ||
        prevUrl.equals("about:blank", ignoreCase = true) ||
        prevUrl.startsWith("about:blank#", ignoreCase = true) ||
        prevUrl.equals("about:srcdoc", ignoreCase = true)
    ) {
        return false
    }
    if (!excludedUrl.isNullOrBlank() && sameBrowserUrl(prevUrl, excludedUrl)) {
        return false
    }
    return true
}

private fun extractHttpHost(url: String?): String? {
    val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val uriHost = runCatching { URI(raw).host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } }.getOrNull()
    if (uriHost != null) {
        return uriHost
    }
    val schemeEnd = raw.indexOf("://")
    if (schemeEnd <= 0) return null
    val scheme = raw.substring(0, schemeEnd).lowercase()
    if (scheme != "https" && scheme != "http") return null
    val afterScheme = raw.substring(schemeEnd + 3)
    val authorityEnd = afterScheme.indexOfFirst { it == '/' || it == '\\' || it == '?' || it == '#' }
    val authority = (if (authorityEnd == -1) afterScheme else afterScheme.substring(0, authorityEnd))
        .substringAfterLast('@')
        .trim()
    if (authority.isEmpty()) return null
    val hostOnly = if (authority.startsWith("[")) {
        val endBracket = authority.indexOf(']')
        if (endBracket <= 1) return null
        authority.substring(1, endBracket)
    } else {
        authority.substringBefore(':')
    }
    if (hostOnly.isEmpty() || hostOnly.any { it.isWhitespace() }) return null
    return runCatching { IDN.toASCII(hostOnly).trim().lowercase().takeIf { it.isNotEmpty() } }.getOrNull()
}

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}
