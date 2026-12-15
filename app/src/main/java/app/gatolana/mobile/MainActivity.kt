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
import androidx.compose.runtime.getValue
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
import app.gatolana.mobile.browser.BrowserFirewallController
import app.gatolana.mobile.browser.DefaultBrowserManager
import app.gatolana.mobile.browser.DomainRiskLabel
import app.gatolana.mobile.browser.ProtectedBrowserScreen
import app.gatolana.mobile.browser.QuickDappShortcut
import app.gatolana.mobile.data.ActiveReviewKind
import app.gatolana.mobile.data.AppDestination
import app.gatolana.mobile.data.AppUiState
import app.gatolana.mobile.data.AppViewModel
import app.gatolana.mobile.data.HistoryEntry
import app.gatolana.mobile.data.InstantTokenSheetState
import app.gatolana.mobile.data.RegularWebsiteBehavior
import app.gatolana.mobile.data.SgtVerificationStatus
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.VoteAction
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
import app.gatolana.mobile.ui.screens.ExternalBrowserOption as SettingsExternalBrowserOption
import app.gatolana.mobile.ui.screens.LocalValidationCheckItem
import app.gatolana.mobile.ui.screens.RegularWebsiteBehavior as SettingsRegularWebsiteBehavior
import app.gatolana.mobile.ui.screens.ReviewHistoryItem
import app.gatolana.mobile.ui.screens.ScanScreen
import app.gatolana.mobile.ui.screens.ScanUiState
import app.gatolana.mobile.ui.screens.SettingsScreen
import app.gatolana.mobile.ui.screens.SettingsUiState
import app.gatolana.mobile.ui.screens.SgtVerificationUiStatus
import app.gatolana.mobile.ui.screens.TechnicalDetailsScreen
import app.gatolana.mobile.ui.screens.TechnicalDetailsUiState
import app.gatolana.mobile.ui.screens.TransactionReviewScreen
import app.gatolana.mobile.ui.screens.TransactionReviewUiState
import app.gatolana.mobile.ui.screens.WalletScreen
import app.gatolana.mobile.ui.screens.WalletUiState
import app.gatolana.mobile.ui.theme.SunlitPalette
import app.gatolana.mobile.ui.theme.SunlitTheme
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs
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

    private val requestDefaultBrowserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            appViewModel.refreshDefaultBrowserStatus(this)
            appViewModel.refreshLinkReviewStatus(this)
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

        val hasExternalBrowserHandoff =
            intent?.action == BrowserRouterActivity.ACTION_OPEN_BROWSER_URL ||
                !intent?.getStringExtra(DefaultBrowserManager.EXTRA_OPEN_BROWSER_URL).isNullOrBlank()

        showLaunchOverlay = !hasExternalBrowserHandoff && LaunchIntroPolicy.shouldPlayLaunchIntro(
            context = this,
            intent = intent,
            savedInstanceState = savedInstanceState,
        )

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!appViewModel.navigateBack()) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            },
        )

        appViewModel.refreshDefaultBrowserStatus(this)
        appViewModel.refreshLinkReviewStatus(this)
        appViewModel.refreshInstalledWallets(this)
        handleIncomingIntent(intent)

        setContent {
            SunlitTheme {
                val state by appViewModel.uiState.collectAsStateWithLifecycle()
                Box(modifier = Modifier.fillMaxSize()) {
                    GatolanaNavigationHost(
                        state = state,
                        browserFirewallController = appViewModel.browserFirewallController,
                        onSelectDestination = appViewModel::navigateTo,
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
                        onRequestDefaultBrowser = ::launchRequestDefaultBrowser,
                        onRefreshDefaultBrowserStatus = {
                            appViewModel.refreshDefaultBrowserStatus(this@MainActivity)
                        },
                        onSelectRegularWebsiteBehavior = appViewModel::setRegularWebsiteBehavior,
                        onSelectPreferredExternalBrowser = appViewModel::setPreferredExternalBrowser,
                        onDismissDefaultBrowserBanner = appViewModel::dismissDefaultBrowserBanner,
                        onToggleDevnetTestMode = appViewModel::setDevnetTestModeEnabled,
                        onOpenAndroidLinkSettings = { appViewModel.openAndroidLinkSettings(this@MainActivity) },
                        onClearBanner = appViewModel::clearBanner,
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
                        onBrowserGoHome = appViewModel::goBrowserHome,
                        onBrowserPageUrlChanged = appViewModel::onBrowserPageUrlChanged,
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
                    )
                    SeekerConnectDialogs(appViewModel.walletDialogs)
                    GatolanaLaunchOverlay(
                        visible = showLaunchOverlay,
                        onFinished = { showLaunchOverlay = false },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        appViewModel.refreshDefaultBrowserStatus(this)
        appViewModel.refreshLinkReviewStatus(this)
        appViewModel.refreshInstalledWallets(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        showLaunchOverlay = false
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        val browserUrl = incoming?.getStringExtra(DefaultBrowserManager.EXTRA_OPEN_BROWSER_URL)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (browserUrl != null) {
            val approvedKey = incoming.getStringExtra(GateHandoffContract.EXTRA_APPROVED_DECISION_KEY)
            appViewModel.openBrowserUrlFromExternalRouter(
                url = browserUrl,
                approvedDecisionKey = approvedKey,
            )
            return
        }
        val payload = GateHandoffContract.extractIncomingPayload(incoming) ?: return
        val source = GateHandoffContract.extractInvocationSource(incoming).name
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
     * Opens an external URL in a non-self external browser via [DefaultBrowserManager],
     * respecting the user's preferred external browser and preventing recursive self-routing.
     */
    private fun openExternalUrl(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        if (DefaultBrowserManager.isHttpOrHttpsUrl(clean)) {
            val preferred = appViewModel.uiState.value.preferredExternalBrowserPackage
            if (DefaultBrowserManager.openInExternalBrowser(this, clean, preferred)) {
                return
            }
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
    onRequestDefaultBrowser: () -> Unit = {},
    onRefreshDefaultBrowserStatus: () -> Unit = {},
    onSelectRegularWebsiteBehavior: (RegularWebsiteBehavior) -> Unit = {},
    onSelectPreferredExternalBrowser: (String?) -> Unit = {},
    onDismissDefaultBrowserBanner: () -> Unit = {},
    onToggleDevnetTestMode: (Boolean) -> Unit = {},
    onOpenAndroidLinkSettings: () -> Unit = {},
    onDismissScanSuspiciousSite: () -> Unit = {},
    onProceedScanSuspiciousSite: () -> Unit = {},
    onDismissScanUnsupportedError: () -> Unit = {},
    onNavigateBrowserUrl: (String) -> Unit = {},
    onBrowserGoHome: () -> Unit = {},
    onBrowserPageUrlChanged: (String?) -> Unit = {},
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
) {
    val hideBottomBar = state.isQrScannerOpen ||
        state.currentDestination == AppDestination.SETTINGS ||
        state.currentDestination == AppDestination.DEMO_SCENARIOS ||
        state.currentDestination == AppDestination.TRANSACTION_REVIEW ||
        state.currentDestination == AppDestination.TECHNICAL_DETAILS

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
            when (state.currentDestination) {
                AppDestination.BROWSER -> {
                    if (state.tokenSheet.isVisible) {
                        val sheet = state.tokenSheet
                        val targetMint = sheet.mint ?: sheet.tokenReview?.mint
                        TokenResultSheet(
                            isLoading = sheet.isLoading,
                            mint = targetMint,
                            cluster = sheet.cluster,
                            tokenReview = sheet.tokenReview,
                            error = sheet.error,
                            originalUrl = sheet.originalUrl,
                            onDismiss = onDismissTokenSheet,
                            onScanAgain = null,
                            onRetry = targetMint?.takeIf { it.isNotBlank() }?.let { retryMint ->
                                { onInspectToken(retryMint, sheet.cluster) }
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

                    Column(modifier = Modifier.fillMaxSize()) {
                        GatolanaBrandHeaderBar(
                            onOpenSettings = { onSelectDestination(AppDestination.SETTINGS) },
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
                        sgtStatus = state.sgtStatus?.toUiStatus(),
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
                    )
                }

                AppDestination.SETTINGS -> {
                    val settingsState = SettingsUiState(
                        isDefaultBrowser = state.isDefaultBrowser,
                        regularWebsiteBehavior = state.regularWebsiteBehavior.toSettingsBehavior(),
                        externalBrowsers = state.externalBrowsers.map { option ->
                            SettingsExternalBrowserOption(
                                packageName = option.packageName,
                                appLabel = option.appLabel,
                            )
                        },
                        preferredExternalBrowserPackage = state.preferredExternalBrowserPackage,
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
                        onSelectRegularWebsiteBehavior = { behavior ->
                            onSelectRegularWebsiteBehavior(behavior.toDataBehavior())
                        },
                        onSelectPreferredExternalBrowser = { pkg ->
                            onSelectPreferredExternalBrowser(pkg)
                        },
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
                        modifier = Modifier.size(15.dp),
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

private fun SgtVerificationStatus.toUiStatus(): SgtVerificationUiStatus = when (this) {
    SgtVerificationStatus.VERIFIED -> SgtVerificationUiStatus.VERIFIED
    SgtVerificationStatus.NO_SGT_FOUND -> SgtVerificationUiStatus.NO_SGT_FOUND
    SgtVerificationStatus.UNABLE_TO_VERIFY -> SgtVerificationUiStatus.UNABLE_TO_VERIFY
    SgtVerificationStatus.MAINNET_DATA_UNAVAILABLE -> SgtVerificationUiStatus.MAINNET_DATA_UNAVAILABLE
}

private fun RegularWebsiteBehavior.toSettingsBehavior(): SettingsRegularWebsiteBehavior = when (this) {
    RegularWebsiteBehavior.EXTERNAL_BROWSER -> SettingsRegularWebsiteBehavior.EXTERNAL_BROWSER
    RegularWebsiteBehavior.INSIDE_GATOLANA -> SettingsRegularWebsiteBehavior.INSIDE_GATOLANA
}

private fun SettingsRegularWebsiteBehavior.toDataBehavior(): RegularWebsiteBehavior = when (this) {
    SettingsRegularWebsiteBehavior.EXTERNAL_BROWSER -> RegularWebsiteBehavior.EXTERNAL_BROWSER
    SettingsRegularWebsiteBehavior.INSIDE_GATOLANA -> RegularWebsiteBehavior.INSIDE_GATOLANA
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
