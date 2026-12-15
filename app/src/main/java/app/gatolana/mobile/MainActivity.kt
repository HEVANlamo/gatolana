package app.gatolana.mobile

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import app.gatolana.mobile.browser.DomainRiskLabel
import app.gatolana.mobile.browser.ProtectedBrowserScreen
import app.gatolana.mobile.data.ActiveReviewKind
import app.gatolana.mobile.data.AppDestination
import app.gatolana.mobile.data.AppUiState
import app.gatolana.mobile.data.AppViewModel
import app.gatolana.mobile.data.HistoryEntry
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.VoteAction
import app.gatolana.mobile.ui.components.ExposedTokenRowUi
import app.gatolana.mobile.ui.components.GatolanaLaunchOverlay
import app.gatolana.mobile.ui.components.GatolanaSymbolCanvas
import app.gatolana.mobile.ui.components.LaunchIntroPolicy
import app.gatolana.mobile.ui.components.WalletExposureCard
import app.gatolana.mobile.ui.screens.ActiveSubmissionStatus
import app.gatolana.mobile.ui.screens.ConfirmationHistoryScreen
import app.gatolana.mobile.ui.screens.ConfirmationHistoryUiState
import app.gatolana.mobile.ui.screens.DemoScenariosScreen
import app.gatolana.mobile.ui.screens.HomeScanScreen
import app.gatolana.mobile.ui.screens.HomeScanUiState
import app.gatolana.mobile.ui.screens.LocalValidationCheckItem
import app.gatolana.mobile.ui.screens.ReviewHistoryItem
import app.gatolana.mobile.ui.screens.TechnicalDetailsScreen
import app.gatolana.mobile.ui.screens.TechnicalDetailsUiState
import app.gatolana.mobile.ui.screens.TransactionReviewScreen
import app.gatolana.mobile.ui.screens.TransactionReviewUiState
import app.gatolana.mobile.ui.theme.SunlitPalette
import app.gatolana.mobile.ui.theme.SunlitTheme
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * MainActivity hosting Gatolana's 4 screens:
 * 1. Home / Scan (Mobile Gate, universal MWA wallet switcher, CameraX + ZXing QR scanner)
 * 2. Transaction Review (Squads v4 proposals, solana: URIs, direct transfers, raw transactions)
 * 3. Technical Details
 * 4. Confirmation & History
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

        showLaunchOverlay = LaunchIntroPolicy.shouldPlayLaunchIntro(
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
                        onOpenAndroidLinkSettings = { appViewModel.openAndroidLinkSettings(this@MainActivity) },
                        onClearBanner = appViewModel::clearBanner,
                        onSubmitGateInput = { raw -> appViewModel.handleGateInput(raw) },
                        onReviewDirectTransfer = { recipient, mintOrSol, amount, cluster ->
                            appViewModel.reviewDirectTransfer(
                                recipient = recipient,
                                mintOrSol = mintOrSol,
                                amount = amount,
                                cluster = cluster,
                            )
                        },
                        onReviewSolanaUri = appViewModel::reviewSolanaUri,
                        onReviewRawTransaction = appViewModel::reviewRawTransaction,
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
        val payload = GateHandoffContract.extractIncomingPayload(incoming) ?: return
        val source = GateHandoffContract.extractInvocationSource(incoming).name
        appViewModel.handleGateInput(payload, source = source)
    }

    /**
     * Opens an external URL in a real browser, excluding this app's package name for HTTP(S)
     * links so supported token domains never loop back into GateActivity.
     */
    private fun openExternalUrl(url: String) {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val scheme = parsed.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
            val browserIntent = buildBrowserIntentExcludingSelf(parsed)
            if (browserIntent != null) {
                val opened = runCatching {
                    startActivity(browserIntent)
                    true
                }.getOrDefault(false)
                if (opened) return
            }
        }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, parsed))
        }
    }

    private fun buildBrowserIntentExcludingSelf(targetUri: Uri): Intent? {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val candidates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                probe,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
        }
            .mapNotNull { it.activityInfo?.packageName }
            .distinct()
            .filter { it != packageName }

        if (candidates.isEmpty()) return null
        return Intent(Intent.ACTION_VIEW, targetUri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            setPackage(candidates.first())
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
    onOpenAndroidLinkSettings: () -> Unit = {},
    onReviewDirectTransfer: (String, String?, String, SolanaCluster) -> Unit = { _, _, _, _ -> },
    onReviewSolanaUri: (String) -> Unit = onSubmitGateInput,
    onReviewRawTransaction: (String, SolanaCluster) -> Unit = { _, _ -> },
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
) {
    Scaffold(
        containerColor = SunlitPalette.Canvas,
        contentWindowInsets = if (state.isQrScannerOpen) {
            WindowInsets(0, 0, 0, 0)
        } else {
            WindowInsets.safeDrawing
        },
        bottomBar = {
            if (!state.isQrScannerOpen) {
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
                AppDestination.HOME_SCAN -> {
                    val homeState = HomeScanUiState(
                        connectedWalletAddress = state.wallet.connectedAddress,
                        walletLabel = state.walletSummary.walletName ?: state.wallet.accountLabel,
                        isConnectingWallet = state.wallet.isConnecting,
                        selectedCluster = state.wallet.activeCluster,
                        seekerVerification = state.seekerVerification,
                        deviceRunningAppLabel = state.wallet.deviceRunningAppLabel,
                        demoSession = state.demoSession,
                        isStartingDemo = state.isStartingDemo,
                        demoError = state.demoError,
                        tokenInspectionResult = state.activeTokenReview,
                        isInspectingToken = state.isLoadingTokenReview,
                        tokenInspectionError = state.tokenReviewError,
                        workerHealth = state.workerHealth,
                        isQrScannerOpen = state.isQrScannerOpen,
                        statusBannerMessage = state.inputBannerMessage ?: state.wallet.lastError,
                        linkReviewStatus = state.linkReviewStatus,
                        installedWallets = state.walletSummary.installedWallets,
                        tokenSheetState = state.tokenSheet,
                    )
                    if (state.isQrScannerOpen) {
                        HomeScanScreen(
                            state = homeState,
                            onConnectWallet = onConnectWallet,
                            onDisconnectWallet = onDisconnectWallet,
                            onSwitchCluster = onSwitchCluster,
                            onStartDevnetDemo = onStartDevnetDemo,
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
                            onInspectMainnetToken = { mint ->
                                onInspectToken(mint, SolanaCluster.MAINNET_BETA)
                            },
                            onOpenQrScanner = { onSetQrScannerOpen(true) },
                            onCloseQrScanner = { onSetQrScannerOpen(false) },
                            onQrPayloadSubmitted = onQrDecoded,
                            onOpenHistory = { onSelectDestination(AppDestination.CONFIRMATION_HISTORY) },
                            onDismissBanner = onClearBanner,
                            onOpenUrl = onOpenExternalUrl,
                            onSwitchWallet = onSwitchWallet,
                            onResumeDemoSession = onResumeDemoSession,
                            onOpenAndroidLinkSettings = onOpenAndroidLinkSettings,
                            onSubmitGateInput = onSubmitGateInput,
                            onReviewDirectTransfer = onReviewDirectTransfer,
                            onDismissTokenSheet = onDismissTokenSheet,
                            onScanAgainFromTokenSheet = onScanAgainFromTokenSheet,
                        )
                    } else {
                        var exposureExpanded by rememberSaveable { mutableStateOf(true) }
                        Column(modifier = Modifier.fillMaxSize()) {
                            HomeScanScreen(
                                state = homeState,
                                onConnectWallet = onConnectWallet,
                                onDisconnectWallet = onDisconnectWallet,
                                onSwitchCluster = onSwitchCluster,
                                onStartDevnetDemo = onStartDevnetDemo,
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
                                onInspectMainnetToken = { mint ->
                                    onInspectToken(mint, SolanaCluster.MAINNET_BETA)
                                },
                                onOpenQrScanner = { onSetQrScannerOpen(true) },
                                onCloseQrScanner = { onSetQrScannerOpen(false) },
                                onQrPayloadSubmitted = onQrDecoded,
                                onOpenHistory = { onSelectDestination(AppDestination.CONFIRMATION_HISTORY) },
                                onDismissBanner = onClearBanner,
                                onOpenUrl = onOpenExternalUrl,
                                onSwitchWallet = onSwitchWallet,
                                onResumeDemoSession = onResumeDemoSession,
                                onOpenAndroidLinkSettings = onOpenAndroidLinkSettings,
                                onSubmitGateInput = onSubmitGateInput,
                                onReviewDirectTransfer = onReviewDirectTransfer,
                                onDismissTokenSheet = onDismissTokenSheet,
                                onScanAgainFromTokenSheet = onScanAgainFromTokenSheet,
                                modifier = Modifier.weight(1f),
                            )

                            HorizontalDivider(color = SunlitPalette.Border, thickness = 1.dp)

                            Surface(
                                color = SunlitPalette.Canvas,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { exposureExpanded = !exposureExpanded }
                                            .padding(vertical = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            GatolanaSymbolCanvas(
                                                modifier = Modifier.size(18.dp),
                                                contentDescription = null,
                                            )
                                            Text(
                                                text = if (exposureExpanded) "Hide exposure" else "Wallet exposure",
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    color = SunlitPalette.TextSecondary,
                                                    fontWeight = FontWeight.SemiBold,
                                                ),
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = SunlitPalette.ActionSoft,
                                                border = BorderStroke(1.dp, SunlitPalette.Action.copy(alpha = 0.25f)),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .clickable { onSelectDestination(AppDestination.DEMO_SCENARIOS) },
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.PlayArrow,
                                                        contentDescription = null,
                                                        tint = SunlitPalette.Action,
                                                        modifier = Modifier.size(13.dp),
                                                    )
                                                    Text(
                                                        text = "Demo",
                                                        style = MaterialTheme.typography.labelSmall.copy(
                                                            color = SunlitPalette.Action,
                                                            fontWeight = FontWeight.SemiBold,
                                                        ),
                                                        maxLines = 1,
                                                        softWrap = false,
                                                    )
                                                }
                                            }
                                            Icon(
                                                imageVector = if (exposureExpanded) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                                                contentDescription = if (exposureExpanded) "Collapse wallet exposure" else "Expand wallet exposure",
                                                tint = SunlitPalette.TextSecondary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }

                                    AnimatedVisibility(visible = exposureExpanded) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 260.dp)
                                                .verticalScroll(rememberScrollState()),
                                        ) {
                                            WalletExposureCard(
                                                state = state.walletExposure,
                                                onRevokeDelegate = onRevokeDelegate,
                                                onRefresh = onRefreshWalletExposure,
                                                onOpenUrl = onOpenExternalUrl,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                AppDestination.BROWSER -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        GatolanaBrandHeaderBar(
                            onOpenDemoScenarios = { onSelectDestination(AppDestination.DEMO_SCENARIOS) },
                        )
                        ProtectedBrowserScreen(
                            state = state.browserState,
                            onNavigateUrl = onNavigateBrowserUrl,
                            onOpenDemoScenarios = { onSelectDestination(AppDestination.DEMO_SCENARIOS) },
                            onToggleSaveHistory = onToggleSaveBrowsingHistory,
                            onClearBrowsingHistory = onClearBrowsingHistory,
                            controller = browserFirewallController,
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
                                onSelectDestination(AppDestination.HOME_SCAN)
                            }
                        },
                        onRetrySubmission = if (state.activeReview != null) onRetrySubmission else null,
                        onClearHistory = onClearHistory,
                        onOpenExplorerUrl = onOpenExternalUrl,
                        onOpenUrl = onOpenExternalUrl,
                    )
                }
            }
        }
    }
}

@Composable
private fun GatolanaBrandHeaderBar(
    onOpenDemoScenarios: () -> Unit,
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
                    color = SunlitPalette.ActionSoft,
                    border = BorderStroke(1.dp, SunlitPalette.Action.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpenDemoScenarios),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = SunlitPalette.Action,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Demos",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = SunlitPalette.Action,
                                fontWeight = FontWeight.SemiBold,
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
                    selected = currentDestination == AppDestination.HOME_SCAN,
                    onClick = { onSelectDestination(AppDestination.HOME_SCAN) },
                    icon = { Icon(Icons.Rounded.QrCodeScanner, contentDescription = "Home") },
                    label = { Text("Home", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = currentDestination == AppDestination.BROWSER ||
                        currentDestination == AppDestination.DEMO_SCENARIOS,
                    onClick = { onSelectDestination(AppDestination.BROWSER) },
                    icon = { Icon(Icons.Rounded.Language, contentDescription = "Browser") },
                    label = { Text("Browser", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = currentDestination == AppDestination.TRANSACTION_REVIEW ||
                        currentDestination == AppDestination.TECHNICAL_DETAILS,
                    onClick = { onSelectDestination(AppDestination.TRANSACTION_REVIEW) },
                    icon = { Icon(Icons.Rounded.VerifiedUser, contentDescription = "Review") },
                    label = { Text("Review", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = currentDestination == AppDestination.CONFIRMATION_HISTORY,
                    onClick = { onSelectDestination(AppDestination.CONFIRMATION_HISTORY) },
                    icon = { Icon(Icons.Rounded.History, contentDescription = "History") },
                    label = { Text("History", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    colors = itemColors,
                )
            }
        }
    }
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
