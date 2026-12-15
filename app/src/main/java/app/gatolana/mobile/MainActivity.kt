package app.gatolana.mobile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.gatolana.mobile.browser.BrowserFirewallController
import app.gatolana.mobile.browser.DefaultBrowserManager
import app.gatolana.mobile.browser.DomainRiskLabel
import app.gatolana.mobile.browser.ProtectedBrowserScreen
import app.gatolana.mobile.browser.QuickDappShortcut
import app.gatolana.mobile.data.ActiveReviewKind
import app.gatolana.mobile.data.AppDestination
import app.gatolana.mobile.data.AppUiState
import app.gatolana.mobile.data.AppViewModel
import app.gatolana.mobile.data.GateIntentParser
import app.gatolana.mobile.data.GateInvocationSource
import app.gatolana.mobile.data.HistoryEntry
import app.gatolana.mobile.data.InstantTokenSheetState
import app.gatolana.mobile.data.SgtVerificationStatus
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.VoteAction
import app.gatolana.mobile.security.RouteDestination
import app.gatolana.mobile.security.UnifiedUrlRouter
import app.gatolana.mobile.ui.components.ExposedTokenRowUi
import app.gatolana.mobile.ui.components.GatolanaLaunchOverlay
import app.gatolana.mobile.ui.components.GatolanaSymbolCanvas
import app.gatolana.mobile.ui.components.LaunchIntroPolicy
import app.gatolana.mobile.ui.components.NonMintAccountInfo
import app.gatolana.mobile.ui.components.TokenResultSheet
import app.gatolana.mobile.ui.screens.ActiveSubmissionStatus
import app.gatolana.mobile.ui.screens.ConfirmationHistoryScreen
import app.gatolana.mobile.ui.screens.ConfirmationHistoryUiState
import app.gatolana.mobile.ui.screens.DemoScenariosScreen
import app.gatolana.mobile.ui.screens.LocalValidationCheckItem
import app.gatolana.mobile.ui.screens.ReviewHistoryItem
import app.gatolana.mobile.ui.screens.ScanScreen
import app.gatolana.mobile.ui.screens.ScanUiState
import app.gatolana.mobile.ui.screens.SettingsScreen
import app.gatolana.mobile.ui.screens.SettingsUiState
import app.gatolana.mobile.ui.screens.TechnicalDetailsScreen
import app.gatolana.mobile.ui.screens.TechnicalDetailsUiState
import app.gatolana.mobile.ui.screens.TransactionReviewScreen
import app.gatolana.mobile.ui.screens.TransactionReviewUiState
import app.gatolana.mobile.ui.screens.WalletScreen
import app.gatolana.mobile.ui.screens.WalletUiState
import app.gatolana.mobile.ui.theme.SunlitPalette
import app.gatolana.mobile.ui.theme.SunlitTheme
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val PRODUCTION_BROWSER_SHORTCUTS: List<QuickDappShortcut> = listOf(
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

/**
 * MainActivity hosting Gatolana's consumer v2.2 navigation:
 * - 4 primary tabs: Browser (default) | Scan | History | Wallet
 * - Secondary routes: Settings (default browser, regular website routing, privacy, network,
 *   and Developer Tools / Test Scenarios), Transaction Review, and Technical Details.
 *
 * MWA / Seeker Connect lifecycle note:
 * AppViewModel and ComponentActivity host references are bound at the Activity level before
 * STARTED (never creating MWA ActivityResultSender inside Composables after STARTED).
 */
class MainActivity : ComponentActivity() {

    private val appViewModel: AppViewModel by viewModels {
        AppViewModel.factory(application)
    }

    private var showLaunchOverlay by mutableStateOf(false)
    private var isCustomTabSession by mutableStateOf(false)

    private val backPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (isCustomTabSession) {
                val current = appViewModel.uiState.value
                val hasOpenModal = current.isQrScannerOpen ||
                    current.tokenSheet.isVisible ||
                    current.scanSuspiciousSiteSheet != null ||
                    !current.scanUnsupportedInputError.isNullOrBlank() ||
                    current.browserState.suspiciousSiteSheet != null
                if (hasOpenModal && appViewModel.navigateBack()) {
                    return
                }
                if (current.currentDestination == AppDestination.BROWSER) {
                    exitCustomTabSession()
                    return
                }
            }
            if (!appViewModel.navigateBack()) {
                try {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                } finally {
                    isEnabled = true
                }
            }
        }
    }

    private val requestDefaultBrowserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshSystemStatusAsync()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )

        val launchedFromHistory = isLaunchedFromHistory(intent)
        val shouldHandleLaunchIntent = savedInstanceState == null && !launchedFromHistory
        val hasExternalBrowserHandoff = shouldHandleLaunchIntent && hasExternalBrowserHandoff(intent)
        val animatorDurationScale = LaunchIntroPolicy.readAnimatorDurationScale(this)

        showLaunchOverlay = !hasExternalBrowserHandoff &&
            !launchedFromHistory &&
            animatorDurationScale > 0f &&
            animatorDurationScale <= 2f &&
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                context = this,
                intent = intent,
                savedInstanceState = savedInstanceState,
            )

        onBackPressedDispatcher.addCallback(this, backPressedCallback)

        if (shouldHandleLaunchIntent) {
            handleIncomingIntent(intent)
        }

        setContent {
            SunlitTheme {
                val state by appViewModel.uiState.collectAsStateWithLifecycle()
                val hasActiveLinkOrSheet = !state.browserState.currentUrl.isNullOrBlank() ||
                    state.tokenSheet.isVisible ||
                    state.browserState.suspiciousSiteSheet != null ||
                    state.scanSuspiciousSiteSheet != null

                LaunchedEffect(showLaunchOverlay) {
                    if (showLaunchOverlay) {
                        delay(2_200L)
                        showLaunchOverlay = false
                    }
                }
                LaunchedEffect(hasActiveLinkOrSheet) {
                    if (hasActiveLinkOrSheet && showLaunchOverlay) {
                        showLaunchOverlay = false
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    GatolanaNavigationHost(
                        state = state,
                        browserFirewallController = appViewModel.browserFirewallController,
                        onSelectDestination = { destination ->
                            if (destination != AppDestination.BROWSER) {
                                isCustomTabSession = false
                            }
                            appViewModel.navigateTo(destination)
                        },
                        onNavigateBack = { appViewModel.navigateBack() },
                        onConnectWallet = { appViewModel.connectWallet(this@MainActivity) },
                        onSwitchWallet = { appViewModel.switchWallet(this@MainActivity) },
                        onDisconnectWallet = appViewModel::disconnectWallet,
                        onSwitchCluster = appViewModel::switchCluster,
                        onStartDevnetDemo = appViewModel::startDevnetDemoSession,
                        onResumeDemoSession = appViewModel::resumeDevnetDemoSession,
                        onRefreshDemoStatus = appViewModel::refreshDemoSessionStatus,
                        onSetQrScannerOpen = appViewModel::setQrScannerOpen,
                        onQrDecoded = appViewModel::onQrDecoded,
                        onDismissTokenSheet = appViewModel::dismissTokenSheet,
                        onScanAgainFromTokenSheet = appViewModel::scanAgainFromTokenSheet,
                        onContinueTokenToWebsite = appViewModel::continueTokenToBrowserWebsite,
                        onRetryTokenSheet = appViewModel::retryActiveTokenSheet,
                        onRequestDefaultBrowser = ::launchRequestDefaultBrowser,
                        onRefreshDefaultBrowserStatus = ::refreshSystemStatusAsync,
                        onDismissDefaultBrowserBanner = appViewModel::dismissDefaultBrowserBanner,
                        onToggleDevnetTestMode = appViewModel::setDevnetTestModeEnabled,
                        onOpenAndroidLinkSettings = { appViewModel.openAndroidLinkSettings(this@MainActivity) },
                        onClearBanner = appViewModel::clearBanner,
                        onDismissExposureError = appViewModel::clearWalletExposureError,
                        onSubmitGateInput = { raw -> appViewModel.handleGateInput(raw) },
                        onDismissScanSuspiciousSite = appViewModel::dismissScanSuspiciousSite,
                        onProceedScanSuspiciousSite = appViewModel::proceedScanSuspiciousSite,
                        onDismissScanUnsupportedError = appViewModel::dismissScanUnsupportedError,
                        onOpenProposal = { msig, idx, cluster ->
                            appViewModel.openSquadsProposal(msig, idx, cluster)
                        },
                        onRefreshReview = appViewModel::refreshActiveReview,
                        onInspectToken = { mint, cluster ->
                            appViewModel.inspectToken(mint, cluster)
                        },
                        onSubmitVoteDecision = { action, combine ->
                            appViewModel.submitProposalDecision(this@MainActivity, action, combine)
                        },
                        onRetrySubmission = { appViewModel.retryLastProposalSubmission(this@MainActivity) },
                        onOpenExternalUrl = ::openExternalUrl,
                        onClearHistory = appViewModel::clearHistory,
                        onNavigateBrowserUrl = appViewModel::navigateBrowserUrl,
                        onBrowserGoHome = {
                            isCustomTabSession = false
                            appViewModel.goBrowserHome()
                        },
                        onBrowserPageUrlChanged = appViewModel::onBrowserPageUrlChanged,
                        onBrowserPageFinished = appViewModel::onBrowserPageFinished,
                        onApproveBrowserRequest = { appViewModel.approvePendingBrowserRequest(this@MainActivity) },
                        onRejectBrowserRequest = appViewModel::rejectPendingBrowserRequest,
                        onDismissSuspiciousSite = appViewModel::dismissSuspiciousSiteSheet,
                        onProceedSuspiciousSite = appViewModel::proceedSuspiciousBrowserUrl,
                        onClearBrowserBanner = appViewModel::clearBrowserBanner,
                        onClassifyBrowserHost = appViewModel::classifyHostForBrowser,
                        shouldAllowBrowserNavigation = appViewModel::shouldAllowBrowserNavigation,
                        onToggleSaveBrowsingHistory = appViewModel::toggleSaveBrowsingHistory,
                        onClearBrowsingHistory = appViewModel::clearBrowsingHistory,
                        onOpenDevnetDemoDapp = appViewModel::openDevnetDemoDapp,
                        onRefreshWalletExposure = appViewModel::refreshWalletExposure,
                        onRevokeDelegate = appViewModel::revokeDelegatedToken,
                        onDisconnectWebsite = appViewModel::disconnectConnectedWebsite,
                        onRefreshSgt = appViewModel::refreshSgtVerification,
                        isCustomTabSession = isCustomTabSession,
                        onCloseCustomTab = ::exitCustomTabSession,
                    )
                    GatolanaLaunchOverlay(
                        visible = showLaunchOverlay && !hasActiveLinkOrSheet,
                        onFinished = { showLaunchOverlay = false },
                    )
                    SeekerConnectDialogs(appViewModel.walletDialogs)
                }
            }
        }

        // Run RoleManager / PackageManager queries off the critical pre-setContent path
        refreshSystemStatusAsync()
    }

    override fun onResume() {
        super.onResume()
        backPressedCallback.isEnabled = true
        refreshSystemStatusAsync()
    }

    override fun onPause() {
        super.onPause()
        showLaunchOverlay = false
    }

    override fun onStop() {
        super.onStop()
        showLaunchOverlay = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        backPressedCallback.isEnabled = true
        showLaunchOverlay = false
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun refreshSystemStatusAsync() {
        val appContext = applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            appViewModel.refreshDefaultBrowserStatus(appContext)
            appViewModel.refreshLinkReviewStatus(appContext)
            appViewModel.refreshInstalledWallets(appContext)
        }
    }

    private fun exitCustomTabSession() {
        isCustomTabSession = false
        appViewModel.goBrowserHome()
        moveTaskToBack(true)
    }

    private fun isLaunchedFromHistory(incoming: Intent?): Boolean {
        val flags = incoming?.flags ?: return false
        return (flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
    }

    private fun clearConsumedIntent() {
        setIntent(
            Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
            },
        )
    }

    private fun hasExternalBrowserHandoff(incoming: Intent?): Boolean {
        if (incoming == null || isLaunchedFromHistory(incoming)) return false
        if (incoming.action == BrowserRouterActivity.ACTION_OPEN_BROWSER_URL) return true
        if (incoming.action == GateHandoffContract.ACTION_OPEN_FROM_GATE) return true
        val hasBrowserUrl = runCatching {
            !incoming.getStringExtra(DefaultBrowserManager.EXTRA_OPEN_BROWSER_URL).isNullOrBlank()
        }.getOrDefault(false)
        if (hasBrowserUrl) return true
        return runCatching {
            incoming.getBooleanExtra(DefaultBrowserManager.EXTRA_GATOLANA_FROM_ROUTER, false) ||
                incoming.getBooleanExtra(DefaultBrowserManager.EXTRA_GATOLANA_BYPASS_ROUTER, false)
        }.getOrDefault(false)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null || isLaunchedFromHistory(incoming)) return

        val browserUrl = runCatching {
            incoming.getStringExtra(DefaultBrowserManager.EXTRA_OPEN_BROWSER_URL)
        }.getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (browserUrl != null) {
            showLaunchOverlay = false
            val handoffNonce = runCatching {
                incoming.getStringExtra(GateHandoffContract.EXTRA_APPROVED_HANDOFF_NONCE)
            }.getOrNull()
            val approvedKey = GateHandoffContract.consumeApprovedDecisionKey(
                nonce = handoffNonce,
                url = browserUrl,
            )
            isCustomTabSession = runCatching {
                incoming.getBooleanExtra(BrowserRouterActivity.EXTRA_IS_CUSTOM_TAB, false)
            }.getOrDefault(false)
            clearConsumedIntent()
            appViewModel.openBrowserUrlFromExternalRouter(
                url = browserUrl,
                approvedDecisionKey = approvedKey,
            )
            return
        }

        if (incoming.action == GateHandoffContract.ACTION_OPEN_FROM_GATE) {
            showLaunchOverlay = false
            isCustomTabSession = false
            val routeType = runCatching {
                incoming.getStringExtra(GateHandoffContract.EXTRA_ROUTE_TYPE)
            }.getOrNull()
            val clusterWire = runCatching {
                incoming.getStringExtra(GateHandoffContract.EXTRA_CLUSTER)
            }.getOrNull()
            val parsedCluster = when (clusterWire?.trim()?.lowercase()) {
                "devnet" -> SolanaCluster.DEVNET
                "mainnet-beta", "mainnet" -> SolanaCluster.MAINNET_BETA
                else -> null
            }
            val originalUrl = runCatching {
                incoming.getStringExtra(GateHandoffContract.EXTRA_ORIGINAL_URL)
            }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            val mint = runCatching {
                incoming.getStringExtra(GateHandoffContract.EXTRA_MINT)
            }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            val multisigPda = runCatching {
                incoming.getStringExtra(GateHandoffContract.EXTRA_MULTISIG_PDA)
            }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            val txIndex = runCatching {
                incoming.getStringExtra(GateHandoffContract.EXTRA_TX_INDEX)
            }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            val payload = runCatching {
                GateHandoffContract.extractIncomingPayload(incoming)
            }.getOrNull()
            val source = GateHandoffContract.extractInvocationSource(incoming).name
            clearConsumedIntent()

            when {
                routeType == GateHandoffContract.ROUTE_TOKEN &&
                    mint != null &&
                    GateIntentParser.isValidSolanaPublicKey(mint) -> {
                    val decisionKey = originalUrl?.let {
                        UnifiedUrlRouter.route(it, GateInvocationSource.LINK_CLICK).decisionKey
                    }
                    appViewModel.inspectToken(
                        mint = mint,
                        cluster = parsedCluster ?: SolanaCluster.MAINNET_BETA,
                        openSheet = true,
                        originalUrl = originalUrl,
                        source = source,
                        decisionKey = decisionKey,
                    )
                }

                routeType == GateHandoffContract.ROUTE_PROPOSAL &&
                    multisigPda != null &&
                    txIndex != null -> {
                    appViewModel.openSquadsProposal(
                        multisigPda = multisigPda,
                        transactionIndex = txIndex,
                        cluster = parsedCluster ?: SolanaCluster.DEVNET,
                    )
                }

                payload != null -> {
                    appViewModel.handleGateInput(payload, source = source)
                }
            }
            return
        }

        val payload = runCatching {
            GateHandoffContract.extractIncomingPayload(incoming)
        }.getOrNull() ?: return
        showLaunchOverlay = false
        isCustomTabSession = false
        val source = GateHandoffContract.extractInvocationSource(incoming).name
        clearConsumedIntent()
        appViewModel.handleGateInput(payload, source = source)
    }

    private fun launchRequestDefaultBrowser() {
        val roleIntent = DefaultBrowserManager.buildRequestDefaultBrowserIntent(this)
        runCatching {
            requestDefaultBrowserLauncher.launch(roleIntent)
        }.onFailure {
            runCatching {
                startActivity(DefaultBrowserManager.buildAppLinkSettingsIntent(this))
            }
        }
    }

    /**
     * Opens an HTTP(S) URL cleanly inside Gatolana Browser tab, or dispatches non-HTTP schemes
     * via Android `ACTION_VIEW`.
     */
    private fun openExternalUrl(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        if (DefaultBrowserManager.isHttpOrHttpsUrl(clean)) {
            val decision = UnifiedUrlRouter.route(clean)
            val approvedKey = decision.decisionKey.takeIf {
                decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW
            }
            appViewModel.openBrowserUrlFromExternalRouter(
                url = clean,
                approvedDecisionKey = approvedKey,
            )
            return
        }
        val parsed = runCatching { Uri.parse(clean) }.getOrNull() ?: return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, parsed))
        }
    }
}

@Composable
fun GatolanaNavigationHost(
    state: AppUiState,
    onSelectDestination: (AppDestination) -> Unit,
    onNavigateBack: () -> Unit,
    onConnectWallet: () -> Unit,
    onDisconnectWallet: () -> Unit,
    onSwitchCluster: (SolanaCluster) -> Unit,
    onStartDevnetDemo: () -> Unit,
    onRefreshDemoStatus: () -> Unit,
    onSetQrScannerOpen: (Boolean) -> Unit,
    onClearBanner: () -> Unit,
    onSubmitGateInput: (String) -> Unit,
    onOpenProposal: (String, String, SolanaCluster) -> Unit,
    onRefreshReview: () -> Unit,
    onInspectToken: (String, SolanaCluster) -> Unit,
    onSubmitVoteDecision: (VoteAction, Boolean) -> Unit,
    onRetrySubmission: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onClearHistory: () -> Unit,
    browserFirewallController: BrowserFirewallController? = null,
    onSwitchWallet: () -> Unit = onConnectWallet,
    onResumeDemoSession: () -> Unit = onStartDevnetDemo,
    onQrDecoded: (String) -> Unit = onSubmitGateInput,
    onDismissTokenSheet: () -> Unit = {},
    onScanAgainFromTokenSheet: () -> Unit = { onSetQrScannerOpen(true) },
    onContinueTokenToWebsite: (String?) -> Unit = {},
    onRetryTokenSheet: (() -> Unit)? = null,
    onRequestDefaultBrowser: () -> Unit = {},
    onRefreshDefaultBrowserStatus: () -> Unit = {},
    onDismissDefaultBrowserBanner: () -> Unit = {},
    onToggleDevnetTestMode: (Boolean) -> Unit = {},
    onOpenAndroidLinkSettings: () -> Unit = {},
    onDismissScanSuspiciousSite: () -> Unit = {},
    onProceedScanSuspiciousSite: () -> Unit = {},
    onDismissScanUnsupportedError: () -> Unit = {},
    onNavigateBrowserUrl: (String) -> Unit = {},
    onBrowserGoHome: () -> Unit = {},
    onBrowserPageUrlChanged: (String?) -> Unit = {},
    onBrowserPageFinished: (String?) -> Unit = {},
    onApproveBrowserRequest: () -> Unit = {},
    onRejectBrowserRequest: () -> Unit = {},
    onDismissSuspiciousSite: () -> Unit = {},
    onProceedSuspiciousSite: () -> Unit = {},
    onClearBrowserBanner: () -> Unit = {},
    onClassifyBrowserHost: ((String) -> DomainRiskLabel)? = null,
    shouldAllowBrowserNavigation: ((String) -> Boolean)? = null,
    onToggleSaveBrowsingHistory: (Boolean) -> Unit = {},
    onClearBrowsingHistory: () -> Unit = {},
    onOpenDevnetDemoDapp: (String) -> Unit = {},
    onRefreshWalletExposure: () -> Unit = {},
    onRevokeDelegate: (ExposedTokenRowUi) -> Unit = {},
    onDisconnectWebsite: (String) -> Unit = {},
    onRefreshSgt: () -> Unit = {},
    onDismissExposureError: (() -> Unit)? = null,
    isCustomTabSession: Boolean = false,
    onCloseCustomTab: (() -> Unit)? = null,
) {
    val hideBottomBar = state.isQrScannerOpen ||
        state.currentDestination == AppDestination.SETTINGS ||
        state.currentDestination == AppDestination.DEMO_SCENARIOS ||
        state.currentDestination == AppDestination.TRANSACTION_REVIEW ||
        state.currentDestination == AppDestination.TECHNICAL_DETAILS

    val isScanSurface = state.currentDestination == AppDestination.SCAN ||
        state.currentDestination == AppDestination.HOME_SCAN
    val hasHigherPriorityBrowserSheet = state.currentDestination == AppDestination.BROWSER && (
        state.browserState.suspiciousSiteSheet != null ||
            state.browserState.pendingConnectReview != null ||
            state.browserState.pendingMessageReview != null ||
            state.browserState.pendingTransactionImpact != null
        )

    Scaffold(
        containerColor = SunlitPalette.Canvas,
        contentWindowInsets = if (state.isQrScannerOpen) {
            WindowInsets(0, 0, 0, 0)
        } else {
            WindowInsets.safeDrawing
        },
        bottomBar = {
            if (!hideBottomBar) {
                GatolanaBottomBar(
                    currentDestination = state.currentDestination,
                    onSelectDestination = onSelectDestination,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        ) {
            // Hoisted TokenResultSheet visible across all non-Scan destinations (ScanScreen
            // renders its own TokenResultSheet with onScanAgain), mutually exclusive with
            // higher-priority Browser firewall/security sheets and keyed per session to
            // prevent SheetValue.Hidden stalls.
            if (!isScanSurface && state.tokenSheet.isVisible && !hasHigherPriorityBrowserSheet) {
                val sheet = state.tokenSheet
                val targetMint = sheet.mint ?: sheet.tokenReview?.mint
                key(sheet.sessionId, sheet.decisionKey, targetMint, sheet.originalUrl, sheet.cluster) {
                    TokenResultSheet(
                        isLoading = sheet.isLoading,
                        mint = targetMint,
                        cluster = sheet.cluster,
                        tokenReview = sheet.tokenReview,
                        error = sheet.error,
                        originalUrl = sheet.originalUrl,
                        onDismiss = onDismissTokenSheet,
                        onScanAgain = null,
                        onRetry = when {
                            onRetryTokenSheet != null &&
                                (!targetMint.isNullOrBlank() || !sheet.originalUrl.isNullOrBlank()) -> onRetryTokenSheet
                            !targetMint.isNullOrBlank() -> {
                                { onInspectToken(targetMint, sheet.cluster) }
                            }
                            else -> null
                        },
                        onOpenUrl = onOpenExternalUrl,
                        onContinueToWebsite = sheet.originalUrl?.takeIf { it.isNotBlank() }?.let { url ->
                            { onContinueTokenToWebsite(url) }
                        },
                        onGoBack = onDismissTokenSheet,
                        isNonMintAccount = sheet.isNonMintAccount,
                        nonMintAccountInfo = sheet.toNonMintAccountInfo(),
                    )
                }
            }

            when (state.currentDestination) {
                AppDestination.BROWSER -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        GatolanaBrandHeaderBar(
                            onOpenSettings = { onSelectDestination(AppDestination.SETTINGS) },
                            showCloseCustomTab = isCustomTabSession && !state.browserState.currentUrl.isNullOrBlank(),
                            onCloseCustomTab = onCloseCustomTab,
                        )
                        if (state.browserState.currentUrl.isNullOrBlank() &&
                            !state.isDefaultBrowser &&
                            !state.dismissedDefaultBrowserBanner
                        ) {
                            DefaultBrowserCompactStrip(
                                onSetDefaultBrowser = onRequestDefaultBrowser,
                                onDismiss = onDismissDefaultBrowserBanner,
                            )
                        }
                        ProtectedBrowserScreen(
                            state = state.browserState,
                            onNavigateUrl = onNavigateBrowserUrl,
                            onOpenDemoScenarios = { onSelectDestination(AppDestination.SETTINGS) },
                            onToggleSaveHistory = onToggleSaveBrowsingHistory,
                            onClearBrowsingHistory = onClearBrowsingHistory,
                            controller = browserFirewallController,
                            shortcuts = PRODUCTION_BROWSER_SHORTCUTS,
                            onGoHome = onBrowserGoHome,
                            onPageUrlChanged = onBrowserPageUrlChanged,
                            onPageFinished = onBrowserPageFinished,
                            onApprovePendingRequest = onApproveBrowserRequest,
                            onRejectPendingRequest = onRejectBrowserRequest,
                            onDismissSuspiciousSite = onDismissSuspiciousSite,
                            onProceedSuspiciousSite = if (
                                state.browserState.suspiciousSiteSheet?.domainLabel == DomainRiskLabel.SUSPICIOUS
                            ) {
                                onProceedSuspiciousSite
                            } else {
                                null
                            },
                            onDismissBanner = onClearBrowserBanner,
                            onOpenExternalUrl = onOpenExternalUrl,
                            onClassifyHost = onClassifyBrowserHost,
                            shouldAllowNavigation = shouldAllowBrowserNavigation,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                AppDestination.SCAN,
                AppDestination.HOME_SCAN -> {
                    val scanState = ScanUiState(
                        selectedCluster = state.wallet.activeCluster,
                        isQrScannerOpen = state.isQrScannerOpen,
                        isCheckingInput = state.isLoadingTokenReview || state.isLoadingReview,
                        tokenSheetState = state.tokenSheet,
                        nonMintAccountInfo = state.tokenSheet.toNonMintAccountInfo(),
                        suspiciousSiteSheet = state.scanSuspiciousSiteSheet,
                        unsupportedInputError = state.scanUnsupportedInputError,
                        statusBannerMessage = state.inputBannerMessage,
                    )
                    ScanScreen(
                        state = scanState,
                        onOpenQrScanner = { onSetQrScannerOpen(true) },
                        onCloseQrScanner = { onSetQrScannerOpen(false) },
                        onQrDecoded = onQrDecoded,
                        onSubmitInput = onSubmitGateInput,
                        onDismissTokenSheet = onDismissTokenSheet,
                        onScanAgain = onScanAgainFromTokenSheet,
                        onRetryToken = { mint, cluster -> onInspectToken(mint, cluster) },
                        onContinueToWebsite = { url -> onContinueTokenToWebsite(url) },
                        onDismissSuspiciousSite = onDismissScanSuspiciousSite,
                        onProceedSuspiciousSite = if (
                            state.scanSuspiciousSiteSheet?.domainLabel == DomainRiskLabel.SUSPICIOUS
                        ) {
                            onProceedScanSuspiciousSite
                        } else {
                            null
                        },
                        onDismissUnsupportedError = onDismissScanUnsupportedError,
                        onDismissBanner = onClearBanner,
                        onOpenExternalUrl = onOpenExternalUrl,
                    )
                }

                AppDestination.CONFIRMATION_HISTORY -> {
                    val historyState = ConfirmationHistoryUiState(
                        activeSubmission = buildActiveSubmissionStatus(state),
                        historyItems = state.history.map { it.toReviewHistoryItem() },
                        dataTier = state.workerHealth?.marketDataTier,
                    )
                    ConfirmationHistoryScreen(
                        state = historyState,
                        onBack = onNavigateBack,
                        onSelectHistoryItem = { item ->
                            val msig = item.multisigPda
                            val idx = item.transactionIndex
                            if (!msig.isNullOrBlank() && !idx.isNullOrBlank()) {
                                onOpenProposal(msig, idx, item.cluster)
                            } else if (!item.mint.isNullOrBlank()) {
                                onInspectToken(item.mint, item.cluster)
                                onSelectDestination(AppDestination.SCAN)
                            }
                        },
                        onRetrySubmission = if (state.activeReview != null) onRetrySubmission else null,
                        onClearHistory = onClearHistory,
                        onOpenExplorerUrl = onOpenExternalUrl,
                        onOpenUrl = onOpenExternalUrl,
                        showBackButton = false,
                    )
                }

                AppDestination.WALLET -> {
                    val walletState = WalletUiState(
                        connectedWalletAddress = state.wallet.connectedAddress,
                        walletLabel = state.walletSummary.walletName ?: state.wallet.accountLabel,
                        isConnectingWallet = state.wallet.isConnecting,
                        selectedCluster = state.wallet.activeCluster,
                        installedWallets = state.walletSummary.installedWallets,
                        seekerVerification = state.seekerVerification,
                        sgtStatus = state.sgtStatus,
                        isLoadingSgt = state.isLoadingSgt,
                        sgtErrorMessage = state.sgtErrorMessage,
                        skrBalanceUi = state.skrBalanceUi ?: state.seekerVerification?.skrBalanceUi,
                        skrUsdValue = state.skrUsdValue,
                        walletExposure = state.walletExposure,
                        connectedWebsites = state.connectedWebsites,
                        demoSession = state.demoSession,
                        isStartingDemo = state.isStartingDemo,
                        demoError = state.demoError,
                        statusBannerMessage = state.wallet.lastError ?: state.inputBannerMessage,
                        dataTier = state.workerHealth?.marketDataTier,
                    )
                    WalletScreen(
                        state = walletState,
                        onConnectWallet = onConnectWallet,
                        onSwitchWallet = onSwitchWallet,
                        onDisconnectWallet = onDisconnectWallet,
                        onSwitchCluster = onSwitchCluster,
                        onRevokeDelegate = onRevokeDelegate,
                        onRefreshExposure = onRefreshWalletExposure,
                        onDisconnectWebsite = onDisconnectWebsite,
                        onRefreshSgt = onRefreshSgt,
                        onStartDevnetDemo = onStartDevnetDemo,
                        onResumeDemoSession = onResumeDemoSession,
                        onRefreshDemoStatus = onRefreshDemoStatus,
                        onOpenDemoProposal = { proposal ->
                            val multisigPda = state.demoSession?.multisigPda.orEmpty()
                            val cluster = state.demoSession?.cluster ?: SolanaCluster.DEVNET
                            if (multisigPda.isNotBlank()) {
                                onOpenProposal(multisigPda, proposal.transactionIndex, cluster)
                            } else {
                                onSubmitGateInput(proposal.qrUri)
                            }
                        },
                        onDismissBanner = onClearBanner,
                        onOpenUrl = onOpenExternalUrl,
                        onDismissExposureError = onDismissExposureError ?: onClearBanner,
                        onDismissDemoError = onClearBanner,
                    )
                }

                AppDestination.SETTINGS -> {
                    val settingsState = SettingsUiState(
                        isDefaultBrowser = state.isDefaultBrowser,
                        saveBrowsingHistory = state.saveBrowsingHistory,
                        browsingHistoryCount = state.recentBrowsingUrls.size,
                        selectedCluster = state.wallet.activeCluster,
                        devnetTestModeEnabled = state.devnetTestModeEnabled,
                        isDebugBuild = BuildConfig.DEBUG,
                        appVersionLabel = BuildConfig.VERSION_NAME,
                    )
                    SettingsScreen(
                        state = settingsState,
                        onBack = onNavigateBack,
                        onRequestDefaultBrowser = onRequestDefaultBrowser,
                        onOpenAndroidLinkSettings = onOpenAndroidLinkSettings,
                        onToggleSaveBrowsingHistory = onToggleSaveBrowsingHistory,
                        onClearBrowsingHistory = onClearBrowsingHistory,
                        onSwitchCluster = onSwitchCluster,
                        onOpenTestScenarios = { onSelectDestination(AppDestination.DEMO_SCENARIOS) },
                        onOpenDevnetDemoDapp = onOpenDevnetDemoDapp,
                        onToggleDevnetTestMode = onToggleDevnetTestMode,
                        onRefreshDefaultBrowserStatus = onRefreshDefaultBrowserStatus,
                    )
                }

                AppDestination.DEMO_SCENARIOS -> {
                    DemoScenariosScreen(
                        onBack = onNavigateBack,
                        onOpenDevnetDemoDapp = onOpenDevnetDemoDapp,
                        onOpenUrl = onOpenExternalUrl,
                    )
                }

                AppDestination.TRANSACTION_REVIEW -> {
                    val reviewState = TransactionReviewUiState(
                        review = state.activeReview,
                        isLoading = state.isLoadingReview,
                        errorMessage = state.reviewError,
                        connectedWalletAddress = state.wallet.connectedAddress,
                        canCombineApproveAndExecute = state.canCombineApproveAndExecute,
                        localValidationWarnings = state.reviewDiscrepancies.map {
                            "[${it.code}] ${it.message}"
                        },
                        isSquadsProposal = state.activeReviewKind == ActiveReviewKind.SQUADS_PROPOSAL,
                    )
                    TransactionReviewScreen(
                        state = reviewState,
                        onBack = onNavigateBack,
                        onRefresh = onRefreshReview,
                        onOpenTechnicalDetails = { onSelectDestination(AppDestination.TECHNICAL_DETAILS) },
                        onReject = { onSubmitVoteDecision(VoteAction.REJECT, false) },
                        onApprove = { includeExecute ->
                            onSubmitVoteDecision(VoteAction.APPROVE, includeExecute)
                        },
                        onExecuteOnly = { onSubmitVoteDecision(VoteAction.EXECUTE, false) },
                        onConnectWallet = onConnectWallet,
                        onOpenUrl = onOpenExternalUrl,
                    )
                }

                AppDestination.TECHNICAL_DETAILS -> {
                    val checks = buildTechnicalValidationChecks(state)
                    val techState = TechnicalDetailsUiState(
                        review = state.activeReview,
                        validationChecks = checks,
                    )
                    TechnicalDetailsScreen(
                        state = techState,
                        onBack = onNavigateBack,
                    )
                }
            }
        }
    }
}

@Composable
private fun GatolanaBrandHeaderBar(
    onOpenSettings: () -> Unit,
    showCloseCustomTab: Boolean = false,
    onCloseCustomTab: (() -> Unit)? = null,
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
                    if (showCloseCustomTab && onCloseCustomTab != null) {
                        IconButton(
                            onClick = onCloseCustomTab,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close tab",
                                tint = SunlitPalette.TextPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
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
private fun DefaultBrowserCompactStrip(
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
                    .padding(start = 16.dp, end = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onSetDefaultBrowser)
                        .padding(vertical = 11.dp),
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
            HorizontalDivider(color = SunlitPalette.Border, thickness = 1.dp)
        }
    }
}

@Composable
private fun GatolanaBottomBar(
    currentDestination: AppDestination,
    onSelectDestination: (AppDestination) -> Unit,
) {
    Surface(color = SunlitPalette.Surface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(color = SunlitPalette.Border, thickness = 1.dp)
            NavigationBar(
                containerColor = SunlitPalette.Surface,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets(0, 0, 0, 0),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
            ) {
                val itemColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = SunlitPalette.Action,
                    selectedTextColor = SunlitPalette.Action,
                    indicatorColor = SunlitPalette.ActionSoft,
                    unselectedIconColor = SunlitPalette.TextSecondary,
                    unselectedTextColor = SunlitPalette.TextSecondary,
                )
                NavigationBarItem(
                    selected = currentDestination == AppDestination.BROWSER,
                    onClick = { onSelectDestination(AppDestination.BROWSER) },
                    icon = { Icon(Icons.Rounded.Language, contentDescription = "Browser") },
                    label = { Text("Browser", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = currentDestination == AppDestination.SCAN ||
                        currentDestination == AppDestination.HOME_SCAN,
                    onClick = { onSelectDestination(AppDestination.SCAN) },
                    icon = { Icon(Icons.Rounded.QrCodeScanner, contentDescription = "Scan") },
                    label = { Text("Scan", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = currentDestination == AppDestination.CONFIRMATION_HISTORY,
                    onClick = { onSelectDestination(AppDestination.CONFIRMATION_HISTORY) },
                    icon = { Icon(Icons.Rounded.History, contentDescription = "History") },
                    label = { Text("History", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = currentDestination == AppDestination.WALLET,
                    onClick = { onSelectDestination(AppDestination.WALLET) },
                    icon = { Icon(Icons.Rounded.AccountBalanceWallet, contentDescription = "Wallet") },
                    label = { Text("Wallet", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    colors = itemColors,
                )
            }
        }
    }
}

private fun InstantTokenSheetState.toNonMintAccountInfo(): NonMintAccountInfo? {
    if (!isNonMintAccount) return null
    val addr = mint?.takeIf { it.isNotBlank() } ?: return null
    return NonMintAccountInfo(
        address = addr,
        cluster = cluster,
        ownerProgramId = accountOwnerProgram,
        ownerLabel = accountKindLabel ?: "Wallet / non-mint account",
        solBalanceUi = accountSolBalanceUi,
        isExecutable = accountExecutable,
        dataLengthBytes = accountDataLengthBytes,
    )
}

private fun buildTechnicalValidationChecks(state: AppUiState): List<LocalValidationCheckItem> {
    val review = state.activeReview ?: return emptyList()
    val checks = mutableListOf<LocalValidationCheckItem>()
    checks += LocalValidationCheckItem(
        name = "Independent On-Chain Verification",
        passed = review.verifiedLocallyOnDevice && state.reviewDiscrepancies.isEmpty(),
        detail = when {
            !review.verifiedLocallyOnDevice ->
                "Showing unverified server snapshot; local on-chain RPC verification required before signing."
            state.reviewDiscrepancies.isNotEmpty() ->
                "${state.reviewDiscrepancies.size} discrepancy(s) detected against local verification."
            state.activeReviewKind == ActiveReviewKind.SQUADS_PROPOSAL ->
                "Squads accounts and inner instructions verified locally on device from Solana RPC."
            state.activeReviewKind == ActiveReviewKind.RAW_TRANSACTION ->
                "Wire transaction instructions decoded locally on device."
            else ->
                "Transfer parameters and token mint permissions verified locally on device."
        },
    )
    if (state.activeReviewKind == ActiveReviewKind.SQUADS_PROPOSAL) {
        checks += LocalValidationCheckItem(
            name = "Squads v4 Proposal Freshness",
            passed = !review.lifecycle.isStale,
            detail = if (!review.lifecycle.isStale) {
                "Proposal #${review.transactionIndex} is above staleTransactionIndex."
            } else {
                "Proposal is stale (transactionIndex <= staleTransactionIndex). Approved proposals may still execute."
            },
        )
        checks += LocalValidationCheckItem(
            name = "Member Voting / Execution Authority",
            passed = review.lifecycle.memberPermissions.canVote || review.lifecycle.memberPermissions.canExecute,
            detail = "Initiate=${review.lifecycle.memberPermissions.canInitiate}, " +
                "Vote=${review.lifecycle.memberPermissions.canVote}, " +
                "Execute=${review.lifecycle.memberPermissions.canExecute}",
        )
    }
    state.reviewDiscrepancies.forEach { d ->
        checks += LocalValidationCheckItem(
            name = "Discrepancy: ${d.code}",
            passed = false,
            detail = d.message,
        )
    }
    return checks
}

private fun buildActiveSubmissionStatus(state: AppUiState): ActiveSubmissionStatus? {
    val outcome = state.lastSigningOutcome
    val review = state.activeReview
    val subState = outcome?.submissionState ?: state.submissionState
    if (outcome == null && subState == SubmissionState.IDLE) return null

    return ActiveSubmissionStatus(
        submissionState = subState,
        title = review?.headline ?: "Transaction Submission",
        actionLabel = if (outcome?.combinedApproveAndExecute == true) "APPROVE & EXECUTE" else null,
        cluster = review?.cluster ?: state.wallet.activeCluster,
        signature = outcome?.signature,
        proposalPda = review?.proposalPda,
        multisigPda = review?.multisigPda,
        errorMessage = if (subState == SubmissionState.FAILED || subState == SubmissionState.CONFIRMATION_UNKNOWN) {
            outcome?.message
        } else {
            null
        },
    )
}

private val HISTORY_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM dd, HH:mm").withZone(ZoneId.systemDefault())

private fun HistoryEntry.toReviewHistoryItem(): ReviewHistoryItem = ReviewHistoryItem(
    id = id,
    timestampLabel = HISTORY_TIME_FORMATTER.format(Instant.ofEpochMilli(timestampEpochMs)),
    cluster = cluster,
    title = title,
    subtitle = subtitle,
    actionTaken = actionTaken,
    multisigPda = multisigPda,
    proposalPda = proposalPda,
    transactionIndex = transactionIndex,
    mint = mint,
    signature = signature,
    submissionState = submissionState,
    verifiedLocallyOnDevice = verifiedLocallyOnDevice,
    confirmedReceivedUi = confirmedReceivedUi,
    errorMessage = errorMessage,
    explorerUrl = explorerUrl(),
)
