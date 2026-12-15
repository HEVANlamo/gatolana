package app.gatolana.mobile.browser

import android.content.Context
import android.content.ContextWrapper
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitSectionHeader
import app.gatolana.mobile.ui.theme.SunlitPalette
import app.gatolana.mobile.wallet.toMwaChainId
import kotlinx.coroutines.launch
import java.net.URLEncoder

data class QuickDappShortcut(
    val label: String,
    val url: String,
    val host: String,
    val isDemo: Boolean = false,
)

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
    QuickDappShortcut(
        label = "Demo dApp",
        url = BrowserFirewallBridge.DEMO_DAPP_URL,
        host = BrowserFirewallBridge.APP_ASSETS_DOMAIN,
        isDemo = true,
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
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProtectedBrowserScreen(
    state: ProtectedBrowserUiState,
    onNavigateUrl: (String) -> Unit,
    onOpenDemoScenarios: () -> Unit,
    onToggleSaveHistory: (Boolean) -> Unit,
    onClearBrowsingHistory: () -> Unit,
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
) {
    val context = LocalContext.current
    val hostActivity = remember(context) { context.findComponentActivity() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val coroutineScope = rememberCoroutineScope()

    val controllerState = controller?.uiState?.collectAsStateWithLifecycle()?.value

    val activeUrl = state.currentUrl?.takeIf { it.isNotBlank() }
    val activeHost = remember(activeUrl, state.currentHost) {
        state.currentHost.takeIf { it.isNotBlank() }
            ?: BrowserFirewallBridge.extractTrustedOrigin(activeUrl)?.host.orEmpty()
    }
    val effectiveCluster = controllerState?.activeCluster ?: state.activeCluster
    val effectiveWallet = controllerState?.connectedAddress ?: state.connectedWalletAddress
    val effectiveDomainLabel = remember(activeHost, state.domainLabel, activeUrl) {
        if (activeUrl == null) {
            DomainRiskLabel.UNKNOWN
        } else if (state.currentHost.isNotBlank()) {
            state.domainLabel
        } else {
            onClassifyHost?.invoke(activeHost) ?: classifyBrowserHostFallback(activeHost)
        }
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
    var lastLoadedUrl by remember { mutableStateOf<String?>(null) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var isWebLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var inputError by remember { mutableStateOf<String?>(null) }

    val submitAddress: (String) -> Unit = { raw ->
        keyboardController?.hide()
        val normalized = normalizeBrowserInput(raw)
        if (normalized == null) {
            inputError = "Enter a valid HTTPS website address."
        } else {
            inputError = null
            onNavigateUrl(normalized)
        }
    }

    // Keep WebView synchronized when state.currentUrl updates externally (e.g., from Demo Scenarios)
    LaunchedEffect(activeUrl, webViewRef) {
        val view = webViewRef ?: return@LaunchedEffect
        if (activeUrl != null && activeUrl != lastLoadedUrl) {
            lastLoadedUrl = activeUrl
            view.loadUrl(activeUrl)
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
                    ?: classifyBrowserHostFallback(req.trustedHost),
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
                        ?: classifyBrowserHostFallback(fallbackRequest.trustedHost),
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
                        ?: classifyBrowserHostFallback(fallbackRequest.trustedHost),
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
                    ?: classifyBrowserHostFallback(req.trustedHost),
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

    // Active Modal Review Sheets
    state.suspiciousSiteSheet?.let { suspiciousInfo ->
        SuspiciousWebsiteSheet(
            info = suspiciousInfo,
            onGoBack = {
                onDismissSuspiciousSite()
                if (webViewRef?.canGoBack() == true) {
                    webViewRef?.goBack()
                }
            },
            onProceedAnyway = onProceedSuspiciousSite,
            onDismiss = onDismissSuspiciousSite,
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
        modifier = modifier.fillMaxSize(),
        color = SunlitPalette.Canvas,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Banking-Style Browser Chrome Bar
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
                                onClick = {
                                    if (webViewRef?.canGoBack() == true) {
                                        webViewRef?.goBack()
                                    } else {
                                        onGoHome()
                                    }
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = if (canGoBack) {
                                        Icons.AutoMirrored.Rounded.ArrowBack
                                    } else {
                                        Icons.Rounded.Home
                                    },
                                    contentDescription = if (canGoBack) "Back" else "Browser home",
                                    tint = SunlitPalette.TextPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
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
                                onClick = { webViewRef?.reload() },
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

                    // Honest Domain Status + Active Cluster Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (activeUrl != null) {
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
                        } else {
                            Text(
                                text = "Web3 browser",
                                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextSecondary),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        ClusterBadge(cluster = effectiveCluster)
                    }

                    if (!inputError.isNullOrBlank()) {
                        Text(
                            text = inputError!!,
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Critical),
                        )
                    }
                }
            }

            if (isWebLoading || state.isLoadingPage) {
                LinearProgressIndicator(
                    progress = { (pageProgress.coerceIn(5, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = SunlitPalette.Action,
                    trackColor = SunlitPalette.Border,
                )
            }

            // Optional status / error notice
            val bannerText = state.errorMessage
                ?: controllerState?.lastErrorMessage
                ?: state.statusMessage
                ?: controllerState?.lastEventMessage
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
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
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
                            onClick = onDismissBanner,
                            modifier = Modifier.size(22.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss",
                                tint = if (bannerIsError) SunlitPalette.Critical else SunlitPalette.Action,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }

            // Main Body: Start Page OR Hardened Embedded WebView
            if (activeUrl == null) {
                BrowserStartPageContent(
                    shortcuts = shortcuts,
                    recentSites = state.recentSites,
                    saveBrowsingHistory = state.saveBrowsingHistory,
                    onSelectShortcut = { shortcut -> onNavigateUrl(shortcut.url) },
                    onSelectRecent = { site -> onNavigateUrl(site.url) },
                    onOpenDemoScenarios = onOpenDemoScenarios,
                    onToggleSaveHistory = onToggleSaveHistory,
                    onClearBrowsingHistory = onClearBrowsingHistory,
                    modifier = Modifier.weight(1f),
                )
            } else {
                DisposableEffect(controller) {
                    onDispose {
                        controller?.attachBridge(null)
                        webViewRef?.stopLoading()
                        webViewRef?.destroy()
                        webViewRef = null
                        lastLoadedUrl = null
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val webView = WebView(ctx)
                            val assetLoader = BrowserFirewallBridge.createAssetLoader(ctx)
                            val bridge = BrowserFirewallBridge(webView) { bridgeRequest ->
                                controller?.handleBridgeRequest(bridgeRequest)
                            }
                            BrowserFirewallBridge.configureHardenedWebView(webView, bridge)
                            controller?.attachBridge(bridge)

                            webView.webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    pageProgress = newProgress
                                    isWebLoading = newProgress in 1..99
                                }
                            }
                            webView.webViewClient = BrowserFirewallBridge.createHardenedWebViewClient(
                                assetLoader = assetLoader,
                                initialPublicKeyProvider = {
                                    controller?.uiState?.value?.connectedAddress ?: state.connectedWalletAddress
                                },
                                initialChainProvider = {
                                    (controller?.uiState?.value?.activeCluster ?: state.activeCluster).toMwaChainId()
                                },
                                onUrlChanged = { url ->
                                    canGoBack = webView.canGoBack()
                                    controller?.onPageUrlChanged(url)
                                    onPageUrlChanged?.invoke(url)
                                    if (!url.isNullOrBlank()) {
                                        addressInput = if (url == BrowserFirewallBridge.DEMO_DAPP_URL) {
                                            "Demo dApp (Devnet)"
                                        } else {
                                            url
                                        }
                                    }
                                },
                                shouldAllowNavigation = { targetUrl ->
                                    val isHttps = BrowserFirewallBridge.extractTrustedOrigin(targetUrl) != null
                                    if (!isHttps) {
                                        false
                                    } else {
                                        shouldAllowNavigation?.invoke(targetUrl) ?: true
                                    }
                                },
                            )
                            webViewRef = webView
                            lastLoadedUrl = activeUrl
                            webView.loadUrl(activeUrl)
                            webView
                        },
                        update = { view ->
                            canGoBack = view.canGoBack()
                        },
                    )
                }
            }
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
    onOpenDemoScenarios: () -> Unit,
    onToggleSaveHistory: (Boolean) -> Unit,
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
        // 1-tap dApp Shortcuts
        SunlitCard {
            SunlitSectionHeader(
                title = "Quick access",
                icon = Icons.Rounded.Language,
                iconTint = SunlitPalette.Action,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                shortcuts.forEach { shortcut ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (shortcut.isDemo) SunlitPalette.ActionSoft else SunlitPalette.SurfaceSubtle,
                        border = BorderStroke(
                            1.dp,
                            if (shortcut.isDemo) SunlitPalette.Action.copy(alpha = 0.35f) else SunlitPalette.BorderStrong,
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onSelectShortcut(shortcut) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (shortcut.isDemo) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = SunlitPalette.Action,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                            Text(
                                text = shortcut.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    color = if (shortcut.isDemo) SunlitPalette.Action else SunlitPalette.TextPrimary,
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

        // Try demo -> Entry Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = SunlitPalette.Surface,
            border = BorderStroke(1.dp, SunlitPalette.Action.copy(alpha = 0.30f)),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenDemoScenarios),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Try demo →",
                        style = MaterialTheme.typography.titleMedium.copy(
                            color = SunlitPalette.Action,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                    Text(
                        text = "Preview 6 read-only risk checks and 1 Devnet self-transfer.",
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = "Open demo scenarios",
                    tint = SunlitPalette.Action,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Recent Sites + Privacy Controls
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
                                tint = SunlitPalette.Critical,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Clear history",
                                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.Critical),
                            )
                        }
                    }
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Save browsing history",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = SunlitPalette.TextPrimary,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                    Text(
                        text = "Stored only on this device. Full URLs are never sent off-device.",
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                    )
                }
                Switch(
                    checked = saveBrowsingHistory,
                    onCheckedChange = onToggleSaveHistory,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = SunlitPalette.Action,
                        uncheckedThumbColor = SunlitPalette.Surface,
                        uncheckedTrackColor = SunlitPalette.BorderStrong,
                    ),
                )
            }

            HorizontalDivider(color = SunlitPalette.Border)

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
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                    Text(
                                        text = site.host,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = SunlitPalette.TextSecondary,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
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

private val KNOWN_SOLANA_HOSTS: Set<String> = setOf(
    "jup.ag",
    "www.jup.ag",
    "pump.fun",
    "www.pump.fun",
    "raydium.io",
    "www.raydium.io",
    "solscan.io",
    "dexscreener.com",
    "birdeye.so",
    "geckoterminal.com",
    "explorer.solana.com",
    "orca.so",
    "magiceden.io",
    "tensor.trade",
    "marinade.finance",
    "kamino.finance",
    "drift.trade",
    "gmgn.ai",
    "rugcheck.xyz",
    "axiom.trade",
    "photon-sol.tinyastro.io",
    BrowserFirewallBridge.APP_ASSETS_DOMAIN,
)

internal fun classifyBrowserHostFallback(host: String): DomainRiskLabel {
    val clean = host.trim().lowercase()
    if (clean.isEmpty()) return DomainRiskLabel.UNKNOWN
    if (clean == "jupiter-rewards.example") return DomainRiskLabel.BLOCKLISTED
    if (clean in KNOWN_SOLANA_HOSTS) return DomainRiskLabel.KNOWN_DOMAIN
    return DomainRiskLabel.UNKNOWN
}

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}
