package app.gatolana.mobile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gatolana.mobile.data.AppDestination
import app.gatolana.mobile.data.AppUiState
import app.gatolana.mobile.data.AppViewModel
import app.gatolana.mobile.data.DemoRecommendedAction
import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.HistoryEntry
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.VoteAction
import com.solanamobile.seekerconnect.compose.SeekerConnectButton
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs
import java.util.Locale

/**
 * MainActivity hosting Gatolana's 4 screens:
 * 1. Home / Scan
 * 2. Transaction Review
 * 3. Technical Details
 * 4. Confirmation & History
 *
 * MWA / Seeker Connect lifecycle note:
 * AppViewModel and ComponentActivity host references are bound at the Activity level
 * (never creating MWA ActivityResultSender inside Composables after STARTED).
 */
class MainActivity : ComponentActivity() {

    private val appViewModel: AppViewModel by viewModels {
        AppViewModel.factory(application)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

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

        handleIncomingIntent(intent)

        setContent {
            GatolanaSunlitHostTheme {
                val state by appViewModel.uiState.collectAsStateWithLifecycle()
                GatolanaNavigationHost(
                    state = state,
                    onSelectDestination = appViewModel::navigateTo,
                    onConnectWallet = { appViewModel.connectWallet(this@MainActivity) },
                    onDisconnectWallet = appViewModel::disconnectWallet,
                    onSwitchCluster = appViewModel::switchCluster,
                    onStartDevnetDemo = appViewModel::startDevnetDemoSession,
                    onSubmitGateInput = appViewModel::handleGateInput,
                    onOpenProposal = { msig, idx, cluster ->
                        appViewModel.openSquadsProposal(msig, idx, cluster)
                    },
                    onInspectToken = { mint, cluster ->
                        appViewModel.inspectToken(mint, cluster)
                    },
                    onSubmitVoteDecision = { action, combine ->
                        appViewModel.submitProposalDecision(this@MainActivity, action, combine)
                    },
                    onSubmitDevnetTransfer = { recipient, solAmount ->
                        appViewModel.submitDevnetTransfer(this@MainActivity, recipient, solAmount)
                    },
                    onOpenExternalUrl = ::openExternalUrl,
                    onClearHistory = appViewModel::clearHistory,
                )
                SeekerConnectDialogs(appViewModel.walletDialogs)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        val payload = GateHandoffContract.extractIncomingPayload(incoming) ?: return
        appViewModel.handleGateInput(payload)
    }

    private fun openExternalUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }
}

private object HostSunlit {
    val Canvas = Color(0xFFF5F7FB)
    val Surface = Color(0xFFFFFFFF)
    val PrimaryText = Color(0xFF111827)
    val SecondaryText = Color(0xFF64748B)
    val Action = Color(0xFF2457E6)
    val Positive = Color(0xFF087F5B)
    val Warning = Color(0xFFA16207)
    val Critical = Color(0xFFC62828)
    val Border = Color(0xFFE2E8F0)
}

@Composable
private fun GatolanaSunlitHostTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = HostSunlit.Action,
            background = HostSunlit.Canvas,
            surface = HostSunlit.Surface,
            surfaceVariant = HostSunlit.Canvas,
            onPrimary = Color.White,
            onBackground = HostSunlit.PrimaryText,
            onSurface = HostSunlit.PrimaryText,
            onSurfaceVariant = HostSunlit.SecondaryText,
            error = HostSunlit.Critical,
            outline = HostSunlit.Border,
        ),
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GatolanaNavigationHost(
    state: AppUiState,
    onSelectDestination: (AppDestination) -> Unit,
    onConnectWallet: () -> Unit,
    onDisconnectWallet: () -> Unit,
    onSwitchCluster: (SolanaCluster) -> Unit,
    onStartDevnetDemo: () -> Unit,
    onSubmitGateInput: (String) -> Unit,
    onOpenProposal: (String, String, SolanaCluster) -> Unit,
    onInspectToken: (String, SolanaCluster) -> Unit,
    onSubmitVoteDecision: (VoteAction, Boolean) -> Unit,
    onSubmitDevnetTransfer: (String, String) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onClearHistory: () -> Unit,
    homeSlot: (@Composable () -> Unit)? = null,
    reviewSlot: (@Composable () -> Unit)? = null,
    technicalSlot: (@Composable () -> Unit)? = null,
    historySlot: (@Composable () -> Unit)? = null,
) {
    val displayCluster = when (state.currentDestination) {
        AppDestination.TRANSACTION_REVIEW, AppDestination.TECHNICAL_DETAILS ->
            state.activeReview?.cluster ?: state.wallet.activeCluster
        else -> state.wallet.activeCluster
    }

    Scaffold(
        containerColor = HostSunlit.Canvas,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = HostSunlit.Surface,
                    titleContentColor = HostSunlit.PrimaryText,
                ),
                title = {
                    Column {
                        Text(
                            text = when (state.currentDestination) {
                                AppDestination.HOME_SCAN -> "Gatolana"
                                AppDestination.TRANSACTION_REVIEW -> "Transaction Value Review"
                                AppDestination.TECHNICAL_DETAILS -> "Technical Details"
                                AppDestination.CONFIRMATION_HISTORY -> "Confirmation & History"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Your laptop proposes. Your Seeker verifies. You decide.",
                            style = MaterialTheme.typography.labelSmall,
                            color = HostSunlit.SecondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    ClusterPill(cluster = displayCluster, modifier = Modifier.padding(end = 12.dp))
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = HostSunlit.Surface) {
                NavigationBarItem(
                    selected = state.currentDestination == AppDestination.HOME_SCAN,
                    onClick = { onSelectDestination(AppDestination.HOME_SCAN) },
                    icon = { NavDot(state.currentDestination == AppDestination.HOME_SCAN, "1") },
                    label = { Text("Home") },
                )
                NavigationBarItem(
                    selected = state.currentDestination == AppDestination.TRANSACTION_REVIEW,
                    onClick = { onSelectDestination(AppDestination.TRANSACTION_REVIEW) },
                    icon = { NavDot(state.currentDestination == AppDestination.TRANSACTION_REVIEW, "2") },
                    label = { Text("Review") },
                )
                NavigationBarItem(
                    selected = state.currentDestination == AppDestination.TECHNICAL_DETAILS,
                    onClick = { onSelectDestination(AppDestination.TECHNICAL_DETAILS) },
                    icon = { NavDot(state.currentDestination == AppDestination.TECHNICAL_DETAILS, "3") },
                    label = { Text("Technical") },
                )
                NavigationBarItem(
                    selected = state.currentDestination == AppDestination.CONFIRMATION_HISTORY,
                    onClick = { onSelectDestination(AppDestination.CONFIRMATION_HISTORY) },
                    icon = { NavDot(state.currentDestination == AppDestination.CONFIRMATION_HISTORY, "4") },
                    label = { Text("History") },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(HostSunlit.Canvas)
                .padding(innerPadding),
        ) {
            when (state.currentDestination) {
                AppDestination.HOME_SCAN -> homeSlot?.invoke() ?: DefaultHomeScanScreen(
                    state = state,
                    onConnectWallet = onConnectWallet,
                    onDisconnectWallet = onDisconnectWallet,
                    onSwitchCluster = onSwitchCluster,
                    onStartDevnetDemo = onStartDevnetDemo,
                    onSubmitGateInput = onSubmitGateInput,
                    onOpenProposal = onOpenProposal,
                    onInspectToken = onInspectToken,
                    onSubmitDevnetTransfer = onSubmitDevnetTransfer,
                    onOpenExternalUrl = onOpenExternalUrl,
                )

                AppDestination.TRANSACTION_REVIEW -> reviewSlot?.invoke() ?: DefaultTransactionReviewScreen(
                    state = state,
                    onSubmitVoteDecision = onSubmitVoteDecision,
                    onOpenTechnicalDetails = { onSelectDestination(AppDestination.TECHNICAL_DETAILS) },
                    onOpenExternalUrl = onOpenExternalUrl,
                )

                AppDestination.TECHNICAL_DETAILS -> technicalSlot?.invoke() ?: DefaultTechnicalDetailsScreen(
                    state = state,
                    onOpenExternalUrl = onOpenExternalUrl,
                )

                AppDestination.CONFIRMATION_HISTORY -> historySlot?.invoke() ?: DefaultConfirmationHistoryScreen(
                    state = state,
                    onExecuteSecondStep = { onSubmitVoteDecision(VoteAction.EXECUTE, false) },
                    onOpenExternalUrl = onOpenExternalUrl,
                    onClearHistory = onClearHistory,
                )
            }
        }
    }
}

@Composable
private fun DefaultHomeScanScreen(
    state: AppUiState,
    onConnectWallet: () -> Unit,
    onDisconnectWallet: () -> Unit,
    onSwitchCluster: (SolanaCluster) -> Unit,
    onStartDevnetDemo: () -> Unit,
    onSubmitGateInput: (String) -> Unit,
    onOpenProposal: (String, String, SolanaCluster) -> Unit,
    onInspectToken: (String, SolanaCluster) -> Unit,
    onSubmitDevnetTransfer: (String, String) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var devnetRecipient by rememberSaveable { mutableStateOf("") }
    var devnetSolAmount by rememberSaveable { mutableStateOf("0.01") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Wallet Card
        SunlitCard(title = "Wallet Connection (MWA 2.0 / Seeker Connect)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onSwitchCluster(SolanaCluster.DEVNET) },
                    border = BorderStroke(
                        1.dp,
                        if (state.wallet.activeCluster == SolanaCluster.DEVNET) HostSunlit.Action else HostSunlit.Border,
                    ),
                ) {
                    Text("Devnet (Default)", color = HostSunlit.PrimaryText)
                }
                OutlinedButton(
                    onClick = { onSwitchCluster(SolanaCluster.MAINNET_BETA) },
                    border = BorderStroke(
                        1.dp,
                        if (state.wallet.activeCluster == SolanaCluster.MAINNET_BETA) HostSunlit.Action else HostSunlit.Border,
                    ),
                ) {
                    Text("Mainnet", color = HostSunlit.PrimaryText)
                }
            }

            if (!state.wallet.isConnected) {
                SeekerConnectButton(
                    onClick = onConnectWallet,
                    enabled = !state.wallet.isConnecting,
                )
                Text(
                    text = "Works with FakeWallet on Devnet and Seed Vault on Seeker.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HostSunlit.SecondaryText,
                )
            } else {
                val addr = state.wallet.connectedAddress.orEmpty()
                Text(
                    text = "Connected (${state.wallet.mwaChainId}): ${addr.take(6)}…${addr.takeLast(6)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    color = HostSunlit.Positive,
                )
                state.seekerVerification?.let { sgt ->
                    Text(
                        text = "SGT owned: ${sgt.ownsValidSgt} · MWA connected: ${sgt.walletConnectedViaMwa} · Device: ${sgt.deviceRunningAppLabel} · Key origin: ${sgt.signingKeyHardwareOrigin}",
                        style = MaterialTheme.typography.labelSmall,
                        color = HostSunlit.SecondaryText,
                    )
                }
                OutlinedButton(onClick = onDisconnectWallet) {
                    Text("Disconnect", color = HostSunlit.PrimaryText)
                }
            }
            state.wallet.lastError?.let { err ->
                Text(text = err, style = MaterialTheme.typography.bodySmall, color = HostSunlit.Critical)
            }
        }

        // 2. Per-Session Devnet Demo Vault
        SunlitCard(title = "Devnet Squads v4 Demo Vault (2-of-2)") {
            Text(
                text = "Provisions a dedicated Devnet Squads v4 multisig with your wallet as Member 2 plus Proposal A (Token-2022 trap) and Proposal B (clean SOL transfer).",
                style = MaterialTheme.typography.bodySmall,
                color = HostSunlit.SecondaryText,
            )
            Button(
                onClick = onStartDevnetDemo,
                enabled = state.wallet.isConnected && !state.isStartingDemo,
                colors = ButtonDefaults.buttonColors(containerColor = HostSunlit.Action),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.isStartingDemo) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                } else {
                    Text("Start Devnet Demo Session", color = Color.White)
                }
            }
            state.demoError?.let { err ->
                Text(text = err, style = MaterialTheme.typography.bodySmall, color = HostSunlit.Critical)
            }
            state.demoSession?.let { demo ->
                Text(
                    text = "Provisioning stage: ${demo.stage} · Ready: ${demo.ready}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (demo.ready) HostSunlit.Positive else HostSunlit.Warning,
                )
                demo.multisigPda?.let { msig ->
                    demo.proposals.forEach { prop ->
                        val isTrap = prop.recommendedAction == DemoRecommendedAction.REJECT
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = HostSunlit.Canvas,
                            border = BorderStroke(1.dp, if (isTrap) HostSunlit.Warning else HostSunlit.Border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onOpenProposal(msig, prop.transactionIndex, demo.cluster)
                                },
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${prop.title} (#${prop.transactionIndex})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = HostSunlit.PrimaryText,
                                )
                                Text(
                                    text = "Tap to verify on-chain and review",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = HostSunlit.Action,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Proposal URI / Mint Inspection Input (P0 Mainnet Token Inspection)
        SunlitCard(title = "Inspect Mint or Open Proposal URI") {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                label = { Text("Paste gatolana://proposal?..., solana:, or mint address") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onSubmitGateInput(inputText) },
                    enabled = inputText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = HostSunlit.Action),
                ) {
                    Text("Inspect / Review", color = Color.White)
                }
                OutlinedButton(
                    onClick = {
                        val usdcMainnet = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
                        inputText = usdcMainnet
                        onInspectToken(usdcMainnet, SolanaCluster.MAINNET_BETA)
                    },
                ) {
                    Text("Inspect Mainnet USDC", color = HostSunlit.PrimaryText)
                }
            }
            state.inputBannerMessage?.let { msg ->
                Text(text = msg, style = MaterialTheme.typography.bodySmall, color = HostSunlit.Warning)
            }
            if (state.isLoadingTokenReview) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            state.tokenReviewError?.let { err ->
                Text(text = err, style = MaterialTheme.typography.bodySmall, color = HostSunlit.Critical)
            }
            state.activeTokenReview?.let { tok ->
                HorizontalDivider(color = HostSunlit.Border)
                Text(
                    text = "${tok.marketQuality.symbol ?: tok.mint.take(8)} · ${tok.tokenProgram} (${tok.cluster})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = tok.marketQuality.referencePriceUsd?.let {
                        "Reference price: $${String.format(Locale.US, "%.6f", it)}"
                    } ?: GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (tok.marketQuality.referencePriceUsd != null) HostSunlit.PrimaryText else HostSunlit.Warning,
                )
                tok.marketQuality.largestPoolLiquidityUsd?.let {
                    Text(
                        text = "Largest pool liquidity: $${String.format(Locale.US, "%,.0f", it)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = HostSunlit.SecondaryText,
                    )
                }
                tok.marketQuality.volume24hUsd?.let {
                    Text(
                        text = "24h volume: $${String.format(Locale.US, "%,.0f", it)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = HostSunlit.SecondaryText,
                    )
                }
                tok.existingTokenPermissions.forEach { perm ->
                    Text(
                        text = "• ${perm.title}: ${perm.detail}",
                        style = MaterialTheme.typography.bodySmall,
                        color = severityColor(perm.severity),
                    )
                }
                CoinGeckoFooter(
                    text = tok.attribution.text,
                    url = tok.attribution.url,
                    onOpenExternalUrl = onOpenExternalUrl,
                )
            }
        }

        // 4. Priority C Devnet Transfer Fallback
        if (state.wallet.isConnected && state.wallet.activeCluster == SolanaCluster.DEVNET) {
            SunlitCard(title = "Direct Devnet SOL Transfer (MWA Fallback)") {
                val payReq = state.activeSolanaPayRequest
                OutlinedTextField(
                    value = if (devnetRecipient.isEmpty() && payReq != null) payReq.recipient else devnetRecipient,
                    onValueChange = { devnetRecipient = it },
                    label = { Text("Devnet recipient address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = devnetSolAmount,
                    onValueChange = { devnetSolAmount = it },
                    label = { Text("Amount (Devnet SOL)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        val recipient = devnetRecipient.ifBlank { payReq?.recipient.orEmpty() }
                        onSubmitDevnetTransfer(recipient, devnetSolAmount)
                    },
                    enabled = (devnetRecipient.isNotBlank() || payReq != null) && devnetSolAmount.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = HostSunlit.Action),
                ) {
                    Text("Verify & Sign Devnet Transfer", color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun DefaultTransactionReviewScreen(
    state: AppUiState,
    onSubmitVoteDecision: (VoteAction, Boolean) -> Unit,
    onOpenTechnicalDetails: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (state.isLoadingReview) {
            SunlitCard(title = "Verifying on-chain Squads accounts…") {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), color = HostSunlit.Action)
            }
            return
        }

        state.reviewError?.let { err ->
            SunlitCard(title = "Verification Alert") {
                Text(text = err, style = MaterialTheme.typography.bodySmall, color = HostSunlit.Critical)
            }
        }

        val review = state.activeReview
        if (review == null) {
            SunlitCard(title = "No proposal loaded") {
                Text(
                    text = "Open a Devnet Demo Vault proposal, scan a Desktop Companion QR code, or paste a gatolana://proposal link on Home.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HostSunlit.SecondaryText,
                )
            }
            return
        }

        if (state.reviewDiscrepancies.isNotEmpty()) {
            SunlitCard(title = "Discrepancy Detected — Signing Blocked") {
                state.reviewDiscrepancies.forEach { d ->
                    Text(
                        text = "[${d.code}] ${d.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = HostSunlit.Critical,
                    )
                }
            }
        }

        // Header summary card
        SunlitCard(title = review.headline) {
            Text(
                text = if (review.verifiedLocallyOnDevice) {
                    "Independently verified on-chain on this device"
                } else {
                    "Unverified server preview — signing disabled"
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (review.verifiedLocallyOnDevice) HostSunlit.Positive else HostSunlit.Critical,
            )
            Text(
                text = "${review.category} · ${review.lifecycle.proposalStatus} (${review.lifecycle.approvalsCount}/${review.lifecycle.threshold} approvals)",
                style = MaterialTheme.typography.bodySmall,
                color = HostSunlit.SecondaryText,
            )
            Text(text = review.summary, style = MaterialTheme.typography.bodyMedium)
            if (review.isDevnetDemo) {
                Text(
                    text = "Devnet demo asset — shown separately from Mainnet market reference data.",
                    style = MaterialTheme.typography.labelSmall,
                    color = HostSunlit.Warning,
                )
            }
        }

        // Block A: Asset Changes
        SunlitCard(title = "A. Asset Changes") {
            if (review.assetChanges.isEmpty()) {
                Text("No direct asset transfers decoded.", style = MaterialTheme.typography.bodySmall, color = HostSunlit.SecondaryText)
            } else {
                review.assetChanges.forEach { asset ->
                    Text(
                        text = "${asset.direction}: ${asset.requestedAmountUi} ${asset.symbol ?: asset.mint.take(8)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    asset.destinationAccount?.let {
                        Text(
                            text = "Destination: $it",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = HostSunlit.SecondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val usdText = asset.referenceUsdValue?.let {
                        val refTag = if (asset.marketReferenceCluster == SolanaCluster.MAINNET_BETA && asset.isDevnetDemoAsset) {
                            " (Mainnet reference)"
                        } else {
                            ""
                        }
                        "CoinGecko reference: $${String.format(Locale.US, "%.2f", it)}$refTag"
                    } ?: (asset.priceUnavailableReason ?: GatolanaContract.PRICE_UNAVAILABLE_MESSAGE)
                    Text(
                        text = usdText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (asset.referenceUsdValue != null) HostSunlit.SecondaryText else HostSunlit.Warning,
                    )
                }
            }
        }

        // Block B: Market Quality
        SunlitCard(title = "B. Market Quality") {
            if (review.marketQuality.isEmpty()) {
                Text(
                    text = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                    style = MaterialTheme.typography.bodySmall,
                    color = HostSunlit.Warning,
                )
            } else {
                review.marketQuality.forEach { mq ->
                    Text(
                        text = mq.symbol ?: mq.mint.take(8),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = mq.referencePriceUsd?.let {
                            "Reference price: $${String.format(Locale.US, "%.6f", it)} (${mq.sourceCluster})"
                        } ?: GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (mq.referencePriceUsd != null) HostSunlit.PrimaryText else HostSunlit.Warning,
                    )
                    mq.largestPoolLiquidityUsd?.let {
                        Text("Liquidity: $${String.format(Locale.US, "%,.0f", it)}", style = MaterialTheme.typography.bodySmall, color = HostSunlit.SecondaryText)
                    }
                    mq.volume24hUsd?.let {
                        Text("24h Volume: $${String.format(Locale.US, "%,.0f", it)}", style = MaterialTheme.typography.bodySmall, color = HostSunlit.SecondaryText)
                    }
                }
            }
            CoinGeckoFooter(
                text = review.attribution.text,
                url = review.attribution.url,
                onOpenExternalUrl = onOpenExternalUrl,
            )
        }

        // Block C: Permission Changes (Strictly Separated)
        SunlitCard(title = "C. Permission Changes") {
            Text(
                text = "Changes in this proposal",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (review.proposalPermissionChanges.isEmpty()) {
                Text("None", style = MaterialTheme.typography.bodySmall, color = HostSunlit.Positive)
            } else {
                review.proposalPermissionChanges.forEach { PermissionRow(it) }
            }

            HorizontalDivider(color = HostSunlit.Border)

            Text(
                text = "Existing token permissions",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (review.existingTokenPermissions.isEmpty()) {
                Text("None detected", style = MaterialTheme.typography.bodySmall, color = HostSunlit.Positive)
            } else {
                review.existingTokenPermissions.forEach { PermissionRow(it) }
            }
        }

        // User Decision Buttons
        val canSign = review.verifiedLocallyOnDevice &&
            state.reviewDiscrepancies.isEmpty() &&
            state.wallet.isConnected &&
            state.submissionState != SubmissionState.AWAITING_WALLET

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (review.lifecycle.proposalStatus == ProposalStatus.ACTIVE) {
                OutlinedButton(
                    onClick = { onSubmitVoteDecision(VoteAction.REJECT, false) },
                    enabled = canSign && review.lifecycle.memberPermissions.canVote && !review.lifecycle.isStale,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, HostSunlit.Critical),
                ) {
                    Text("Reject", color = HostSunlit.Critical)
                }
                Button(
                    onClick = { onSubmitVoteDecision(VoteAction.APPROVE, state.canCombineApproveAndExecute) },
                    enabled = canSign && review.lifecycle.memberPermissions.canVote && !review.lifecycle.isStale,
                    modifier = Modifier.weight(1.3f),
                    colors = ButtonDefaults.buttonColors(containerColor = HostSunlit.Action),
                ) {
                    Text(
                        text = if (state.canCombineApproveAndExecute) "Approve & Execute" else "Approve",
                        color = Color.White,
                    )
                }
            } else if (review.lifecycle.executionState == ExecutionState.EXECUTABLE) {
                Button(
                    onClick = { onSubmitVoteDecision(VoteAction.EXECUTE, false) },
                    enabled = canSign && review.lifecycle.memberPermissions.canExecute,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = HostSunlit.Positive),
                ) {
                    Text("Execute Approved Proposal", color = Color.White)
                }
            }
        }

        OutlinedButton(
            onClick = onOpenTechnicalDetails,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Inspect Technical Details", color = HostSunlit.PrimaryText)
        }
    }
}

@Composable
private fun DefaultTechnicalDetailsScreen(
    state: AppUiState,
    onOpenExternalUrl: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val review = state.activeReview
        if (review == null) {
            SunlitCard(title = "Technical Details") {
                Text("Load a Squads proposal to inspect on-chain PDAs, program IDs, and lifecycle state.", color = HostSunlit.SecondaryText)
            }
            return
        }

        SunlitCard(title = "Squads v4 On-Chain Accounts") {
            MonoDetail("Cluster", review.cluster.name)
            MonoDetail("Multisig PDA", review.multisigPda)
            MonoDetail("Vault PDA", review.vaultPda)
            MonoDetail("Proposal PDA", review.proposalPda)
            MonoDetail("Transaction Index", review.transactionIndex)
            MonoDetail("Locally Verified", review.verifiedLocallyOnDevice.toString())
        }

        SunlitCard(title = "Proposal Lifecycle State Dimensions") {
            val l = review.lifecycle
            MonoDetail("ProposalStatus", l.proposalStatus.name)
            MonoDetail("ExecutionState", l.executionState.name)
            MonoDetail("SubmissionState", l.submissionState.name)
            MonoDetail("Threshold", "${l.approvalsCount} / ${l.threshold} (Rejections: ${l.rejectionsCount})")
            MonoDetail("Member Permissions", "Initiate=${l.memberPermissions.canInitiate}, Vote=${l.memberPermissions.canVote}, Execute=${l.memberPermissions.canExecute}")
            MonoDetail("Is Stale", l.isStale.toString())
            MonoDetail("Has Voted", l.hasVoted.toString())
            MonoDetail("Timelock", "${l.timeLockSeconds}s")
        }

        SunlitCard(title = "Invoked Program IDs") {
            review.programIds.forEach { prog ->
                Text(text = prog, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }

        SunlitCard(title = "Recovery Guidance") {
            Text(
                text = "2-of-2 demonstrates laptop + Seeker separation clearly. For production treasuries, use 2-of-3 with an independent offline cold recovery key to prevent lockouts if either device is lost.",
                style = MaterialTheme.typography.bodySmall,
                color = HostSunlit.SecondaryText,
            )
            val clusterParam = if (review.cluster == SolanaCluster.DEVNET) "?cluster=devnet" else ""
            OutlinedButton(
                onClick = { onOpenExternalUrl("https://explorer.solana.com/address/${review.proposalPda}$clusterParam") },
            ) {
                Text("View Proposal on Solana Explorer", color = HostSunlit.PrimaryText)
            }
        }
    }
}

@Composable
private fun DefaultConfirmationHistoryScreen(
    state: AppUiState,
    onExecuteSecondStep: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        state.lastSigningOutcome?.let { outcome ->
            SunlitCard(title = "Latest Decision: ${outcome.submissionState}") {
                val color = when (outcome.submissionState) {
                    SubmissionState.CONFIRMED -> HostSunlit.Positive
                    SubmissionState.FAILED -> HostSunlit.Critical
                    SubmissionState.USER_CANCELLED, SubmissionState.CONFIRMATION_UNKNOWN -> HostSunlit.Warning
                    else -> HostSunlit.PrimaryText
                }
                Text(text = outcome.message, style = MaterialTheme.typography.bodyMedium, color = color)
                outcome.signature?.let { sig ->
                    Text(
                        text = "Signature: $sig",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val cluster = state.activeReview?.cluster ?: state.wallet.activeCluster
                    val clusterQuery = if (cluster == SolanaCluster.DEVNET) "?cluster=devnet" else ""
                    OutlinedButton(
                        onClick = { onOpenExternalUrl("https://explorer.solana.com/tx/$sig$clusterQuery") },
                    ) {
                        Text("Open in Solana Explorer", color = HostSunlit.Action)
                    }
                }
                if (outcome.requiresSecondStepExecute && outcome.submissionState == SubmissionState.CONFIRMED) {
                    Button(
                        onClick = onExecuteSecondStep,
                        colors = ButtonDefaults.buttonColors(containerColor = HostSunlit.Positive),
                    ) {
                        Text("Step 2: Execute Approved Proposal", color = Color.White)
                    }
                }
            }
        }

        SunlitCard(title = "Decision & Inspection History (${state.history.size})") {
            if (state.history.isEmpty()) {
                Text("No decisions or token inspections recorded yet.", style = MaterialTheme.typography.bodySmall, color = HostSunlit.SecondaryText)
            } else {
                state.history.forEach { entry ->
                    HistoryRow(entry = entry, onOpenExternalUrl = onOpenExternalUrl)
                    HorizontalDivider(color = HostSunlit.Border)
                }
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(onClick = onClearHistory) {
                    Text("Clear Local History", color = HostSunlit.SecondaryText)
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    onOpenExternalUrl: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${entry.actionTaken} · ${entry.submissionState}",
                style = MaterialTheme.typography.labelSmall,
                color = when (entry.submissionState) {
                    SubmissionState.CONFIRMED -> HostSunlit.Positive
                    SubmissionState.FAILED -> HostSunlit.Critical
                    SubmissionState.USER_CANCELLED, SubmissionState.CONFIRMATION_UNKNOWN -> HostSunlit.Warning
                    else -> HostSunlit.SecondaryText
                },
            )
        }
        Text(
            text = entry.subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = HostSunlit.SecondaryText,
        )
        entry.explorerUrl()?.let { url ->
            Text(
                text = "Open Explorer",
                style = MaterialTheme.typography.labelSmall,
                color = HostSunlit.Action,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable { onOpenExternalUrl(url) },
            )
        }
    }
}

@Composable
private fun SunlitCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = HostSunlit.Surface,
        border = BorderStroke(1.dp, HostSunlit.Border),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = HostSunlit.PrimaryText,
            )
            content()
        }
    }
}

@Composable
private fun ClusterPill(cluster: SolanaCluster, modifier: Modifier = Modifier) {
    val label = if (cluster == SolanaCluster.DEVNET) "DEVNET" else "MAINNET"
    val bg = if (cluster == SolanaCluster.DEVNET) Color(0xFFFEF3C7) else Color(0xFFDBEAFE)
    val fg = if (cluster == SolanaCluster.DEVNET) HostSunlit.Warning else HostSunlit.Action
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = fg,
        )
    }
}

@Composable
private fun NavDot(selected: Boolean, label: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) HostSunlit.Action else HostSunlit.Canvas,
        border = BorderStroke(1.dp, if (selected) HostSunlit.Action else HostSunlit.Border),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) Color.White else HostSunlit.SecondaryText,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun PermissionRow(item: PermissionItem) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "[${item.severity}] ${item.title}",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = severityColor(item.severity),
        )
        Text(
            text = item.detail,
            style = MaterialTheme.typography.labelSmall,
            color = HostSunlit.SecondaryText,
        )
    }
}

@Composable
private fun MonoDetail(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = HostSunlit.SecondaryText)
        Text(text = value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun CoinGeckoFooter(
    text: String,
    url: String,
    onOpenExternalUrl: (String) -> Unit,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = HostSunlit.Action,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier.clickable { onOpenExternalUrl(url) },
    )
}

private fun severityColor(severity: RiskSeverity): Color = when (severity) {
    RiskSeverity.CRITICAL -> HostSunlit.Critical
    RiskSeverity.HIGH -> HostSunlit.Warning
    RiskSeverity.MEDIUM -> HostSunlit.Warning
    RiskSeverity.LOW -> HostSunlit.SecondaryText
    RiskSeverity.INFO -> HostSunlit.SecondaryText
}
