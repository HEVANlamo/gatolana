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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.History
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gatolana.mobile.data.ActiveReviewKind
import app.gatolana.mobile.data.AppDestination
import app.gatolana.mobile.data.AppUiState
import app.gatolana.mobile.data.AppViewModel
import app.gatolana.mobile.data.HistoryEntry
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.VoteAction
import app.gatolana.mobile.ui.screens.ActiveSubmissionStatus
import app.gatolana.mobile.ui.screens.ConfirmationHistoryScreen
import app.gatolana.mobile.ui.screens.ConfirmationHistoryUiState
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

    override fun onCreate(savedInstanceState: Bundle?) {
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
                GatolanaNavigationHost(
                    state = state,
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
                )
                SeekerConnectDialogs(appViewModel.walletDialogs)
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
    onSwitchWallet: () -> Unit = onConnectWallet,
    onResumeDemoSession: () -> Unit = onStartDevnetDemo,
    onQrDecoded: (String) -> Unit = onSubmitGateInput,
    onDismissTokenSheet: () -> Unit = {},
    onScanAgainFromTokenSheet: () -> Unit = { onSetQrScannerOpen(true) },
    onOpenAndroidLinkSettings: () -> Unit = {},
    onReviewDirectTransfer: (String, String?, String, SolanaCluster) -> Unit = { _, _, _, _ -> },
    onReviewSolanaUri: (String) -> Unit = onSubmitGateInput,
    onReviewRawTransaction: (String, SolanaCluster) -> Unit = { _, _ -> },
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
            label = { Text("Home", style = MaterialTheme.typography.labelSmall) },
            colors = itemColors,
        )
        NavigationBarItem(
            selected = currentDestination == AppDestination.TRANSACTION_REVIEW,
            onClick = { onSelectDestination(AppDestination.TRANSACTION_REVIEW) },
            icon = { Icon(Icons.Rounded.VerifiedUser, contentDescription = "Review") },
            label = { Text("Review", style = MaterialTheme.typography.labelSmall) },
            colors = itemColors,
        )
        NavigationBarItem(
            selected = currentDestination == AppDestination.TECHNICAL_DETAILS,
            onClick = { onSelectDestination(AppDestination.TECHNICAL_DETAILS) },
            icon = { Icon(Icons.Rounded.Code, contentDescription = "Technical") },
            label = { Text("Technical", style = MaterialTheme.typography.labelSmall) },
            colors = itemColors,
        )
        NavigationBarItem(
            selected = currentDestination == AppDestination.CONFIRMATION_HISTORY,
            onClick = { onSelectDestination(AppDestination.CONFIRMATION_HISTORY) },
            icon = { Icon(Icons.Rounded.History, contentDescription = "History") },
            label = { Text("History", style = MaterialTheme.typography.labelSmall) },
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
