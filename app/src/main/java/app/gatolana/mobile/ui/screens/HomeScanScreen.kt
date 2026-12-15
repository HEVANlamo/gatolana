package app.gatolana.mobile.ui.screens

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.DemoProposalSummary
import app.gatolana.mobile.data.DemoProvisionStage
import app.gatolana.mobile.data.DemoRecommendedAction
import app.gatolana.mobile.data.DemoSessionStatus
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.HealthResponse
import app.gatolana.mobile.data.InstalledWalletInfo
import app.gatolana.mobile.data.InstantTokenSheetState
import app.gatolana.mobile.data.LinkReviewStatus
import app.gatolana.mobile.data.SeekerVerifyResponse
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.TokenReviewResponse
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.CoinGeckoAttributionFooter
import app.gatolana.mobile.ui.components.CopyableAddressRow
import app.gatolana.mobile.ui.components.QrScannerView
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitPillBadge
import app.gatolana.mobile.ui.components.SunlitSectionHeader
import app.gatolana.mobile.ui.components.TokenResultSheet
import app.gatolana.mobile.ui.components.copyTextToClipboard
import app.gatolana.mobile.ui.components.readClipboardText
import app.gatolana.mobile.ui.components.truncateAddress
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette
import java.net.URLEncoder

/**
 * UI state contract for [HomeScanScreen].
 */
data class HomeScanUiState(
    val connectedWalletAddress: String? = null,
    val walletLabel: String? = null,
    val isConnectingWallet: Boolean = false,
    val selectedCluster: SolanaCluster = SolanaCluster.DEVNET,
    val seekerVerification: SeekerVerifyResponse? = null,
    val deviceRunningAppLabel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    val demoSession: DemoSessionStatus? = null,
    val isStartingDemo: Boolean = false,
    val demoError: String? = null,
    val tokenInspectionResult: TokenReviewResponse? = null,
    val isInspectingToken: Boolean = false,
    val tokenInspectionError: String? = null,
    val workerHealth: HealthResponse? = null,
    val isQrScannerOpen: Boolean = false,
    val statusBannerMessage: String? = null,
    val linkReviewStatus: LinkReviewStatus? = null,
    val installedWallets: List<InstalledWalletInfo> = emptyList(),
    val tokenSheetState: InstantTokenSheetState? = null,
)

private val DEMO_PROVISION_ORDERED_STAGES = listOf(
    DemoProvisionStage.SESSION_CREATED to "Session created",
    DemoProvisionStage.MULTISIG_CREATED to "Squads v4 2-of-2 multisig",
    DemoProvisionStage.VAULT_FUNDED to "Vault funded on Devnet",
    DemoProvisionStage.DEMO_ASSETS_READY to "Token-2022 assets ready",
    DemoProvisionStage.PROPOSALS_CREATED to "Proposals A & B created",
    DemoProvisionStage.PROPOSALS_ACTIVATED to "Proposals activated",
    DemoProvisionStage.FIRST_VOTES_CONFIRMED to "First votes confirmed",
    DemoProvisionStage.READY_FOR_JUDGE to "Ready for review",
)

private val LINK_REVIEW_PLATFORMS = listOf(
    "pump.fun" to "Pump.fun",
    "dexscreener.com" to "DexScreener",
    "solscan.io" to "Solscan",
    "birdeye.so" to "Birdeye",
    "jup.ag" to "Jupiter",
    "geckoterminal.com" to "GeckoTerminal",
)

private const val MAINNET_WRAPPED_SOL_MINT = "So11111111111111111111111111111111111111112"
private const val MAINNET_USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"

@Composable
fun HomeScanScreen(
    state: HomeScanUiState,
    onConnectWallet: () -> Unit,
    onDisconnectWallet: () -> Unit,
    onSwitchCluster: (SolanaCluster) -> Unit = {},
    onStartDevnetDemo: () -> Unit,
    onRefreshDemoStatus: () -> Unit = {},
    onOpenDemoProposal: (DemoProposalSummary) -> Unit,
    onInspectMainnetToken: (String) -> Unit,
    onOpenQrScanner: () -> Unit,
    onCloseQrScanner: () -> Unit,
    onQrPayloadSubmitted: (String) -> Unit,
    onOpenHistory: (() -> Unit)? = null,
    onDismissBanner: () -> Unit = {},
    onOpenUrl: ((String) -> Unit)? = null,
    onSwitchWallet: (() -> Unit)? = null,
    onResumeDemoSession: (() -> Unit)? = null,
    onOpenAndroidLinkSettings: (() -> Unit)? = null,
    onSubmitGateInput: ((String) -> Unit)? = null,
    onReviewDirectTransfer: ((recipient: String, mintOrSol: String?, amount: String, cluster: SolanaCluster) -> Unit)? = null,
    onDismissTokenSheet: (() -> Unit)? = null,
    onScanAgainFromTokenSheet: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Local fallback bottom-sheet visibility when caller does not supply state.tokenSheetState
    var localSheetVisible by rememberSaveable { mutableStateOf(false) }
    var localSheetMint by rememberSaveable { mutableStateOf<String?>(null) }

    // Automatically surface the token sheet when loading begins or a new result/error arrives
    LaunchedEffect(state.isInspectingToken, state.tokenInspectionResult, state.tokenInspectionError) {
        if (state.tokenSheetState == null && state.isInspectingToken) {
            localSheetVisible = true
        }
    }

    if (state.isQrScannerOpen) {
        QrScannerView(
            onQrDecoded = { payload ->
                onCloseQrScanner()
                if (state.tokenSheetState == null && looksLikeTokenPayload(payload)) {
                    localSheetMint = payload.trim()
                    localSheetVisible = true
                }
                onQrPayloadSubmitted(payload)
            },
            onClose = onCloseQrScanner,
            modifier = modifier,
        )
        return
    }

    // Local DomainVerificationManager status fallback when caller doesn't pass state.linkReviewStatus
    var localLinkStatus by remember { mutableStateOf(queryLocalLinkReviewStatus(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                localLinkStatus = queryLocalLinkReviewStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val effectiveLinkStatus = state.linkReviewStatus ?: localLinkStatus

    var gateInput by rememberSaveable { mutableStateOf("") }
    var sgtDetailsExpanded by rememberSaveable { mutableStateOf(false) }
    var transferFormExpanded by rememberSaveable { mutableStateOf(false) }
    var squadsExpanded by rememberSaveable { mutableStateOf(false) }

    var transferRecipient by rememberSaveable { mutableStateOf("") }
    var transferAmount by rememberSaveable { mutableStateOf("") }
    var transferSplMint by rememberSaveable { mutableStateOf("") }
    var transferFormError by remember { mutableStateOf<String?>(null) }

    var showLinkReviewInfoDialog by remember { mutableStateOf(false) }
    var showSquadsInfoDialog by remember { mutableStateOf(false) }

    // Keep Squads section visible once a demo session is running or provisioned
    val isSquadsVisible = squadsExpanded ||
        state.demoSession != null ||
        state.isStartingDemo ||
        !state.demoError.isNullOrBlank()

    val submitInput: (String) -> Unit = { raw ->
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) {
            if (state.tokenSheetState == null && looksLikeTokenPayload(trimmed)) {
                localSheetMint = trimmed
                localSheetVisible = true
            }
            val handler = onSubmitGateInput ?: onQrPayloadSubmitted
            handler(trimmed)
        }
    }

    if (showLinkReviewInfoDialog) {
        AlertDialog(
            onDismissRequest = { showLinkReviewInfoDialog = false },
            containerColor = SunlitPalette.Surface,
            title = { Text("Link review", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    text = "Enable supported token domains in Android Open by default settings so tapping links on Pump.fun, DexScreener, Solscan, Birdeye, Jupiter, or GeckoTerminal opens a token review sheet before your browser. Some apps using in-app tabs require selecting Open in app.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { showLinkReviewInfoDialog = false }) {
                    Text("Close", color = SunlitPalette.Action)
                }
            },
        )
    }

    if (showSquadsInfoDialog) {
        AlertDialog(
            onDismissRequest = { showSquadsInfoDialog = false },
            containerColor = SunlitPalette.Surface,
            title = { Text("Squads Co-Signer", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    text = "Optional Squads v4 2-of-2 co-signing for independent proposal review. The Devnet demo provisions a 2-of-2 vault for clarity; for production funds use a 2-of-3 vault with a separate recovery key.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { showSquadsInfoDialog = false }) {
                    Text("Close", color = SunlitPalette.Action)
                }
            },
        )
    }

    // Expanded Token Bottom Sheet (P0-5)
    val externalSheet = state.tokenSheetState
    val showSheet = externalSheet?.isVisible ?: localSheetVisible
    if (showSheet) {
        val sheetIsLoading = externalSheet?.isLoading ?: state.isInspectingToken
        val sheetReview = externalSheet?.tokenReview ?: state.tokenInspectionResult
        val sheetError = externalSheet?.error ?: state.tokenInspectionError
        val sheetMint = externalSheet?.mint ?: sheetReview?.mint ?: localSheetMint
        val sheetCluster = externalSheet?.cluster ?: sheetReview?.cluster ?: SolanaCluster.MAINNET_BETA
        val sheetOriginalUrl = externalSheet?.originalUrl

        TokenResultSheet(
            isLoading = sheetIsLoading,
            mint = sheetMint,
            cluster = sheetCluster,
            tokenReview = sheetReview,
            error = sheetError,
            originalUrl = sheetOriginalUrl,
            onDismiss = {
                localSheetVisible = false
                onDismissTokenSheet?.invoke()
            },
            onScanAgain = {
                localSheetVisible = false
                if (onScanAgainFromTokenSheet != null) {
                    onScanAgainFromTokenSheet()
                } else {
                    onDismissTokenSheet?.invoke()
                    onOpenQrScanner()
                }
            },
            onRetry = sheetMint?.takeIf { it.isNotBlank() }?.let { retryMint ->
                { onInspectMainnetToken(retryMint) }
            },
            onOpenUrl = onOpenUrl,
        )
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = SunlitPalette.Canvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Minimal Banking Header (App Name + History Shortcut — NO tagline)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(SunlitPalette.Action),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = "Gatolana",
                        style = MaterialTheme.typography.headlineMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (onOpenHistory != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SunlitPalette.Surface,
                        border = BorderStroke(1.dp, SunlitPalette.Border),
                    ) {
                        IconButton(onClick = onOpenHistory) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = "History",
                                tint = SunlitPalette.TextPrimary,
                            )
                        }
                    }
                }
            }

            // Optional dismissible status banner
            if (!state.statusBannerMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SunlitPalette.ActionSoft,
                    border = BorderStroke(1.dp, SunlitPalette.Action.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = state.statusBannerMessage,
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Action),
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onDismissBanner,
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
                }
            }

            // 2. Top Card: Connected Wallet + Switcher (No Vault creation required)
            WalletSwitcherCard(
                state = state,
                sgtExpanded = sgtDetailsExpanded,
                onToggleSgtExpanded = { sgtDetailsExpanded = !sgtDetailsExpanded },
                onConnectWallet = onConnectWallet,
                onSwitchWallet = onSwitchWallet ?: {
                    onDisconnectWallet()
                    onConnectWallet()
                },
                onDisconnectWallet = onDisconnectWallet,
                onSwitchCluster = onSwitchCluster,
            )

            // 3. Main Section: Mobile Gate — Link Review Readiness (6 platforms)
            LinkReviewReadinessCard(
                linkStatus = effectiveLinkStatus,
                onOpenInfo = { showLinkReviewInfoDialog = true },
                onOpenSettings = {
                    if (onOpenAndroidLinkSettings != null) {
                        onOpenAndroidLinkSettings()
                    } else {
                        openAndroidLinkSettingsFallback(context)
                    }
                },
            )

            // 4. Main Section: Mobile Gate — Scan QR + Quick Mint / Token URL / solana: Input
            SunlitCard {
                SunlitSectionHeader(
                    title = "Token details",
                    icon = Icons.Rounded.Search,
                    iconTint = SunlitPalette.Action,
                    trailing = {
                        ClusterBadge(cluster = SolanaCluster.MAINNET_BETA)
                    },
                )

                OutlinedTextField(
                    value = gateInput,
                    onValueChange = { gateInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Mint, token URL, or solana: URI") },
                    placeholder = {
                        Text(
                            text = "Paste address or link",
                            style = SunlitMonoStyle.copy(color = SunlitPalette.TextSecondary),
                        )
                    },
                    textStyle = SunlitMonoStyle,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    trailingIcon = {
                        IconButton(
                            onClick = {
                                readClipboardText(context)?.let { pasted ->
                                    gateInput = pasted
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = "Paste",
                                tint = SunlitPalette.Action,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SunlitPalette.Action,
                        unfocusedBorderColor = SunlitPalette.BorderStrong,
                        focusedContainerColor = SunlitPalette.Surface,
                        unfocusedContainerColor = SunlitPalette.Surface,
                    ),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QuickMintChip(label = "SOL") {
                        gateInput = MAINNET_WRAPPED_SOL_MINT
                        if (state.tokenSheetState == null) {
                            localSheetMint = MAINNET_WRAPPED_SOL_MINT
                            localSheetVisible = true
                        }
                        onInspectMainnetToken(MAINNET_WRAPPED_SOL_MINT)
                    }
                    QuickMintChip(label = "USDC") {
                        gateInput = MAINNET_USDC_MINT
                        if (state.tokenSheetState == null) {
                            localSheetMint = MAINNET_USDC_MINT
                            localSheetVisible = true
                        }
                        onInspectMainnetToken(MAINNET_USDC_MINT)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onOpenQrScanner,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SunlitPalette.Action,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Scan QR",
                            style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                        )
                    }

                    OutlinedButton(
                        onClick = { submitInput(gateInput) },
                        enabled = gateInput.trim().isNotEmpty() && !state.isInspectingToken,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (gateInput.trim().isNotEmpty()) SunlitPalette.Action else SunlitPalette.BorderStrong,
                        ),
                    ) {
                        if (state.isInspectingToken) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = SunlitPalette.Action,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Loading", color = SunlitPalette.Action)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = if (gateInput.trim().isNotEmpty()) SunlitPalette.Action else SunlitPalette.TextSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Check",
                                color = if (gateInput.trim().isNotEmpty()) SunlitPalette.Action else SunlitPalette.TextSecondary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // 5. Main Section: Review Transaction (Standard MWA transfer — no Squads required)
            SunlitCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { transferFormExpanded = !transferFormExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SunlitSectionHeader(
                        title = "Review transaction",
                        icon = Icons.AutoMirrored.Rounded.Send,
                        iconTint = SunlitPalette.Positive,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ClusterBadge(cluster = state.selectedCluster)
                        Icon(
                            imageVector = if (transferFormExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (transferFormExpanded) "Collapse" else "Expand",
                            tint = SunlitPalette.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                if (!transferFormExpanded) {
                    OutlinedButton(
                        onClick = { transferFormExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 11.dp),
                        border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                    ) {
                        Text(
                            text = "Review transaction",
                            style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                        )
                    }
                }

                AnimatedVisibility(visible = transferFormExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = transferRecipient,
                            onValueChange = {
                                transferRecipient = it
                                transferFormError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Recipient address") },
                            textStyle = SunlitMonoStyle,
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        readClipboardText(context)?.let {
                                            transferRecipient = it
                                            transferFormError = null
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentPaste,
                                        contentDescription = "Paste recipient",
                                        tint = SunlitPalette.Action,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = SunlitPalette.Action,
                                unfocusedBorderColor = SunlitPalette.BorderStrong,
                                focusedContainerColor = SunlitPalette.Surface,
                                unfocusedContainerColor = SunlitPalette.Surface,
                            ),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = transferAmount,
                                onValueChange = {
                                    transferAmount = it
                                    transferFormError = null
                                },
                                modifier = Modifier.weight(1f),
                                label = { Text("Amount") },
                                placeholder = { Text("0.01") },
                                textStyle = SunlitMonoStyle,
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = SunlitPalette.Action,
                                    unfocusedBorderColor = SunlitPalette.BorderStrong,
                                    focusedContainerColor = SunlitPalette.Surface,
                                    unfocusedContainerColor = SunlitPalette.Surface,
                                ),
                            )

                            OutlinedTextField(
                                value = transferSplMint,
                                onValueChange = {
                                    transferSplMint = it
                                    transferFormError = null
                                },
                                modifier = Modifier.weight(1.3f),
                                label = { Text("SPL mint (optional)") },
                                placeholder = { Text("SOL") },
                                textStyle = SunlitMonoStyle,
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = SunlitPalette.Action,
                                    unfocusedBorderColor = SunlitPalette.BorderStrong,
                                    focusedContainerColor = SunlitPalette.Surface,
                                    unfocusedContainerColor = SunlitPalette.Surface,
                                ),
                            )
                        }

                        if (!transferFormError.isNullOrBlank()) {
                            Text(
                                text = transferFormError!!,
                                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Critical),
                            )
                        }

                        Button(
                            onClick = {
                                val recipient = transferRecipient.trim()
                                val amount = transferAmount.trim()
                                val mint = transferSplMint.trim().takeIf { it.isNotEmpty() }
                                if (recipient.length < 32) {
                                    transferFormError = "Enter a valid Solana recipient address."
                                    return@Button
                                }
                                if (amount.toBigDecimalOrNull() == null || amount.toBigDecimal() <= java.math.BigDecimal.ZERO) {
                                    transferFormError = "Enter a valid amount."
                                    return@Button
                                }
                                if (onReviewDirectTransfer != null) {
                                    onReviewDirectTransfer(recipient, mint, amount, state.selectedCluster)
                                } else {
                                    val uri = buildSolanaPayUri(
                                        recipient = recipient,
                                        amount = amount,
                                        splMint = mint,
                                        cluster = state.selectedCluster,
                                    )
                                    val handler = onSubmitGateInput ?: onQrPayloadSubmitted
                                    handler(uri)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SunlitPalette.Positive,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(
                                text = "Review transaction",
                                style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                            )
                        }
                    }
                }
            }

            // 6. Secondary Collapsible Section: Squads Co-Signer (Optional 2-of-2)
            SquadsCoSignerSectionCard(
                state = state,
                expanded = isSquadsVisible,
                onToggleExpanded = { squadsExpanded = !isSquadsVisible },
                onOpenInfo = { showSquadsInfoDialog = true },
                onConnectWallet = onConnectWallet,
                onStartDevnetDemo = onStartDevnetDemo,
                onResumeDemoSession = onResumeDemoSession ?: onStartDevnetDemo,
                onRefreshDemoStatus = onRefreshDemoStatus,
                onOpenDemoProposal = onOpenDemoProposal,
            )

            // 7. Compact CoinGecko Attribution Footer
            CoinGeckoAttributionFooter(
                attribution = state.tokenInspectionResult?.attribution ?: CoinGeckoAttribution(),
                dataTier = state.tokenInspectionResult?.marketQuality?.dataTier
                    ?: state.workerHealth?.marketDataTier,
                fetchedAtIso = state.tokenInspectionResult?.marketQuality?.fetchedAtIso,
                showSafetyDisclaimer = false,
                onOpenUrl = onOpenUrl,
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun QuickMintChip(
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = SunlitPalette.SurfaceSubtle,
        border = BorderStroke(1.dp, SunlitPalette.Border),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.Action),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkReviewReadinessCard(
    linkStatus: LinkReviewStatus,
    onOpenInfo: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val verifiedSet = remember(linkStatus.verifiedDomains) {
        linkStatus.verifiedDomains.map { it.lowercase() }.toSet()
    }
    val verifiedCount = LINK_REVIEW_PLATFORMS.count { (domain, _) -> domain in verifiedSet }

    SunlitCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(SunlitPalette.ActionSoft, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null,
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = "Link review",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(
                    onClick = onOpenInfo,
                    modifier = Modifier.size(22.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "Link review info",
                        tint = SunlitPalette.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            SunlitPillBadge(
                text = "$verifiedCount/${LINK_REVIEW_PLATFORMS.size} active",
                textColor = if (verifiedCount == LINK_REVIEW_PLATFORMS.size) {
                    SunlitPalette.Positive
                } else {
                    SunlitPalette.TextSecondary
                },
                containerColor = if (verifiedCount == LINK_REVIEW_PLATFORMS.size) {
                    SunlitPalette.PositiveSoft
                } else {
                    SunlitPalette.SurfaceSubtle
                },
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            LINK_REVIEW_PLATFORMS.forEach { (domain, display) ->
                val enabled = domain in verifiedSet
                SunlitPillBadge(
                    text = display,
                    textColor = if (enabled) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                    containerColor = if (enabled) SunlitPalette.PositiveSoft else SunlitPalette.SurfaceSubtle,
                    borderColor = if (enabled) SunlitPalette.Positive.copy(alpha = 0.25f) else SunlitPalette.Border,
                    icon = if (enabled) Icons.Rounded.CheckCircle else null,
                )
            }
        }

        OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(vertical = 10.dp),
            border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
        ) {
            Text(
                text = "Open Android link settings",
                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WalletSwitcherCard(
    state: HomeScanUiState,
    sgtExpanded: Boolean,
    onToggleSgtExpanded: () -> Unit,
    onConnectWallet: () -> Unit,
    onSwitchWallet: () -> Unit,
    onDisconnectWallet: () -> Unit,
    onSwitchCluster: (SolanaCluster) -> Unit,
) {
    val context = LocalContext.current
    val isConnected = !state.connectedWalletAddress.isNullOrBlank()
    val sgt = state.seekerVerification
    var copiedAddress by remember(state.connectedWalletAddress) { mutableStateOf(false) }

    SunlitCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (isConnected) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                        ),
                )
                Column {
                    Text(
                        text = if (isConnected) {
                            state.walletLabel?.takeIf { it.isNotBlank() } ?: "Connected"
                        } else {
                            "Wallet"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isConnected) {
                        val addr = state.connectedWalletAddress
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.clickable {
                                copiedAddress = copyTextToClipboard(context, "Wallet address", addr)
                            },
                        ) {
                            Text(
                                text = if (copiedAddress) "Copied" else truncateAddress(addr, 6, 4),
                                style = SunlitMonoStyle.copy(
                                    color = if (copiedAddress) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = if (copiedAddress) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                                contentDescription = "Copy address",
                                tint = if (copiedAddress) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    } else {
                        Text(
                            text = if (state.installedWallets.isNotEmpty()) {
                                "${state.installedWallets.size} MWA wallet(s) available"
                            } else {
                                "Not connected"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            ClusterBadge(
                cluster = state.selectedCluster,
                modifier = Modifier.clickable {
                    val next = if (state.selectedCluster == SolanaCluster.DEVNET) {
                        SolanaCluster.MAINNET_BETA
                    } else {
                        SolanaCluster.DEVNET
                    }
                    onSwitchCluster(next)
                },
            )
        }

        // Action row: Connect wallet OR Switch wallet + Disconnect
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!isConnected) {
                Button(
                    onClick = onConnectWallet,
                    enabled = !state.isConnectingWallet,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SunlitPalette.Action,
                        contentColor = Color.White,
                    ),
                ) {
                    if (state.isConnectingWallet) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AccountBalanceWallet,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = if (state.isConnectingWallet) "Connecting..." else "Connect wallet",
                        style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                    )
                }
            } else {
                OutlinedButton(
                    onClick = onSwitchWallet,
                    enabled = !state.isConnectingWallet,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 9.dp),
                    border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = null,
                        tint = SunlitPalette.TextPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Switch wallet",
                        style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
                    )
                }

                OutlinedButton(
                    onClick = onDisconnectWallet,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                    border = BorderStroke(1.dp, SunlitPalette.Border),
                ) {
                    Text(
                        text = "Disconnect",
                        style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextSecondary),
                    )
                }
            }
        }

        // Compact collapsible Signing key & SGT identity row (collapsed by default)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(SunlitPalette.SurfaceSubtle)
                .clickable(onClick = onToggleSgtExpanded)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "Signing key",
                    style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
                )
                if (sgt?.ownsValidSgt == true) {
                    SunlitPillBadge(
                        text = "SGT",
                        textColor = SunlitPalette.Positive,
                        containerColor = SunlitPalette.PositiveSoft,
                        icon = Icons.Rounded.VerifiedUser,
                    )
                }
                val skrBalance = sgt?.skrBalanceUi?.takeIf { it.isNotBlank() }
                if (skrBalance != null) {
                    SunlitPillBadge(
                        text = "SKR $skrBalance",
                        textColor = SunlitPalette.Action,
                        containerColor = SunlitPalette.ActionSoft,
                    )
                }
            }
            Icon(
                imageVector = if (sgtExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (sgtExpanded) "Collapse" else "Expand",
                tint = SunlitPalette.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }

        AnimatedVisibility(visible = sgtExpanded) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SunlitPalette.SurfaceSubtle,
                border = BorderStroke(1.dp, SunlitPalette.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SgtPropertyRow(
                        index = "1",
                        title = "SGT (Mainnet read-only)",
                        value = when {
                            sgt == null -> if (isConnected) "Checking..." else "Connect wallet"
                            sgt.ownsValidSgt -> "Verified (${sgt.sgtMint?.let { truncateAddress(it) } ?: "valid"})"
                            else -> "None detected"
                        },
                        statusColor = if (sgt?.ownsValidSgt == true) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                    )
                    HorizontalDivider(color = SunlitPalette.Border)
                    SgtPropertyRow(
                        index = "2",
                        title = "MWA session",
                        value = if (isConnected) "Connected" else "Disconnected",
                        statusColor = if (isConnected) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                    )
                    HorizontalDivider(color = SunlitPalette.Border)
                    SgtPropertyRow(
                        index = "3",
                        title = "Device",
                        value = "${state.deviceRunningAppLabel} (self-reported)",
                        statusColor = SunlitPalette.TextPrimary,
                    )
                    HorizontalDivider(color = SunlitPalette.Border)
                    // P1-7: Neutral gray TextSecondary (#64748B), never Warning amber
                    val hardwareOriginDisplay = sgt?.signingKeyHardwareOrigin
                        ?.takeIf { it.isNotBlank() && !it.contains("Unknown via RPC", ignoreCase = true) }
                        ?: "Not verifiable via RPC"
                    SgtPropertyRow(
                        index = "4",
                        title = "Hardware origin",
                        value = hardwareOriginDisplay,
                        statusColor = SunlitPalette.TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun SgtPropertyRow(
    index: String,
    title: String,
    value: String,
    statusColor: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(SunlitPalette.Surface)
                .padding(1.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = index,
                style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.Action),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall.copy(color = statusColor),
            )
        }
    }
}

@Composable
private fun SquadsCoSignerSectionCard(
    state: HomeScanUiState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onOpenInfo: () -> Unit,
    onConnectWallet: () -> Unit,
    onStartDevnetDemo: () -> Unit,
    onResumeDemoSession: () -> Unit,
    onRefreshDemoStatus: () -> Unit,
    onOpenDemoProposal: (DemoProposalSummary) -> Unit,
) {
    val session = state.demoSession
    val isConnected = !state.connectedWalletAddress.isNullOrBlank()
    val isProvisioning = state.isStartingDemo ||
        (session != null && !session.ready && session.stage != DemoProvisionStage.FAILED)
    val canResumePaused = session != null && !session.ready && !state.isStartingDemo

    SunlitCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(SunlitPalette.SurfaceSubtle, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = SunlitPalette.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Squads Co-Signer",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        IconButton(
                            onClick = onOpenInfo,
                            modifier = Modifier.size(20.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = "Squads info",
                                tint = SunlitPalette.TextSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                    Text(
                        text = "Optional 2-of-2",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ClusterBadge(cluster = SolanaCluster.DEVNET, isDevnetDemo = true)
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = SunlitPalette.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = SunlitPalette.Border)

                if (!isConnected) {
                    OutlinedButton(
                        onClick = onConnectWallet,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, SunlitPalette.Action),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccountBalanceWallet,
                            contentDescription = null,
                            tint = SunlitPalette.Action,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Connect wallet",
                            color = SunlitPalette.Action,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onStartDevnetDemo,
                            enabled = !isProvisioning,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 11.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SunlitPalette.Action,
                                contentColor = Color.White,
                            ),
                        ) {
                            if (isProvisioning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Provisioning...")
                            } else {
                                Text(
                                    text = if (session?.ready == true) {
                                        "New Devnet demo"
                                    } else {
                                        "Start Devnet demo"
                                    },
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }

                        if (canResumePaused) {
                            OutlinedButton(
                                onClick = onResumeDemoSession,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                                border = BorderStroke(1.dp, SunlitPalette.Action),
                            ) {
                                Text(
                                    text = "Resume",
                                    color = SunlitPalette.Action,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }

                        if (session != null && !session.ready) {
                            OutlinedButton(
                                onClick = onRefreshDemoStatus,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 11.dp),
                                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh status",
                                    tint = SunlitPalette.TextPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                // Error callout
                val demoErrorMessage = state.demoError ?: session?.errorMessage
                if (!demoErrorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SunlitPalette.CriticalSoft,
                        border = BorderStroke(1.dp, SunlitPalette.Critical.copy(alpha = 0.30f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = SunlitPalette.Critical,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = demoErrorMessage,
                                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Critical),
                            )
                        }
                    }
                }

                // Live Provisioning Stepper + Proposal A & B Launchers
                if (session != null) {
                    HorizontalDivider(color = SunlitPalette.Border)
                    DemoProvisionStepper(session = session)

                    if (session.ready && session.stage == DemoProvisionStage.READY_FOR_JUDGE && session.proposals.isNotEmpty()) {
                        HorizontalDivider(color = SunlitPalette.Border)
                        Text(
                            text = "Demo proposals",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        session.proposals.forEach { proposal ->
                            DemoProposalLauncherCard(
                                proposal = proposal,
                                onClick = { onOpenDemoProposal(proposal) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoProvisionStepper(session: DemoSessionStatus) {
    val currentIndex = DEMO_PROVISION_ORDERED_STAGES.indexOfFirst { it.first == session.stage }
    val isFailed = session.stage == DemoProvisionStage.FAILED

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Session status",
                style = MaterialTheme.typography.labelMedium,
            )
            val stageLabel = when {
                session.ready && session.stage == DemoProvisionStage.READY_FOR_JUDGE -> "Ready"
                isFailed -> "Failed"
                else -> "Setting up"
            }
            SunlitPillBadge(
                text = stageLabel,
                textColor = when {
                    session.ready && session.stage == DemoProvisionStage.READY_FOR_JUDGE -> SunlitPalette.Positive
                    isFailed -> SunlitPalette.Critical
                    else -> SunlitPalette.Action
                },
                containerColor = when {
                    session.ready && session.stage == DemoProvisionStage.READY_FOR_JUDGE -> SunlitPalette.PositiveSoft
                    isFailed -> SunlitPalette.CriticalSoft
                    else -> SunlitPalette.ActionSoft
                },
            )
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = SunlitPalette.SurfaceSubtle,
            border = BorderStroke(1.dp, SunlitPalette.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                DEMO_PROVISION_ORDERED_STAGES.forEachIndexed { idx, (stage, caption) ->
                    val completed = !isFailed && (
                        (currentIndex >= 0 && idx < currentIndex) ||
                            (session.ready && stage == DemoProvisionStage.READY_FOR_JUDGE)
                        )
                    val active = !isFailed && idx == currentIndex && !completed

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when {
                            completed -> Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Completed",
                                tint = SunlitPalette.Positive,
                                modifier = Modifier.size(15.dp),
                            )
                            active -> CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = SunlitPalette.Action,
                            )
                            else -> Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .padding(1.dp)
                                    .clip(CircleShape)
                                    .background(SunlitPalette.BorderStrong),
                            )
                        }
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = if (active || completed) FontWeight.SemiBold else FontWeight.Normal,
                                color = when {
                                    completed -> SunlitPalette.Positive
                                    active -> SunlitPalette.Action
                                    else -> SunlitPalette.TextSecondary
                                },
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoProposalLauncherCard(
    proposal: DemoProposalSummary,
    onClick: () -> Unit,
) {
    val isTrap = proposal.recommendedAction == DemoRecommendedAction.REJECT
    val accent = if (isTrap) SunlitPalette.Critical else SunlitPalette.Positive
    val softBg = if (isTrap) SunlitPalette.CriticalSoft else SunlitPalette.PositiveSoft
    val tagLabel = if (isTrap) "High risk" else "Standard"
    val displayTitle = if (isTrap) {
        "Token transfer & spender approval"
    } else {
        "Send 0.05 SOL"
    }
    val displaySubtitle = if (isTrap) {
        "Grants spender access · 5% transfer fee"
    } else {
        "No permission changes"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = SunlitPalette.Surface,
        border = BorderStroke(1.2.dp, accent.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SunlitPillBadge(
                        text = tagLabel,
                        textColor = accent,
                        containerColor = softBg,
                        icon = if (isTrap) Icons.Rounded.WarningAmber else Icons.Rounded.VerifiedUser,
                    )
                    SunlitPillBadge(
                        text = "#${proposal.transactionIndex}",
                        textColor = SunlitPalette.TextSecondary,
                        containerColor = SunlitPalette.SurfaceSubtle,
                    )
                }
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = displaySubtitle,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(softBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = "Review ${proposal.title}",
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun looksLikeTokenPayload(raw: String): Boolean {
    val trimmed = raw.trim()
    val lower = trimmed.lowercase()
    if (lower.startsWith("gatolana://")) return false
    if (lower.startsWith("solana:")) return false
    if (lower.contains("/proposal")) return false
    if (lower.contains("/review-tx")) return false
    return trimmed.length >= 32
}

private fun buildSolanaPayUri(
    recipient: String,
    amount: String,
    splMint: String?,
    cluster: SolanaCluster,
): String {
    val params = mutableListOf<String>()
    params += "amount=${URLEncoder.encode(amount, Charsets.UTF_8.name())}"
    if (!splMint.isNullOrBlank()) {
        params += "spl-token=${URLEncoder.encode(splMint, Charsets.UTF_8.name())}"
    }
    if (cluster == SolanaCluster.DEVNET) {
        params += "cluster=devnet"
    }
    return "solana:$recipient?${params.joinToString("&")}"
}

private fun queryLocalLinkReviewStatus(context: Context): LinkReviewStatus {
    val supported = GatolanaContract.SUPPORTED_LINK_REVIEW_DOMAINS
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return LinkReviewStatus(
            verifiedDomains = emptyList(),
            unverifiedDomains = supported,
        )
    }
    val manager = runCatching {
        context.getSystemService(DomainVerificationManager::class.java)
    }.getOrNull() ?: return LinkReviewStatus(
        verifiedDomains = emptyList(),
        unverifiedDomains = supported,
    )

    val userState = runCatching {
        manager.getDomainVerificationUserState(context.packageName)
    }.getOrNull() ?: return LinkReviewStatus(
        verifiedDomains = emptyList(),
        unverifiedDomains = supported,
    )

    val hostStates = userState.hostToStateMap
    val verified = mutableListOf<String>()
    val unverified = mutableListOf<String>()
    for (domain in supported) {
        val state = hostStates[domain] ?: hostStates["www.$domain"]
        val active = userState.isLinkHandlingAllowed && (
            state == DomainVerificationUserState.DOMAIN_STATE_SELECTED ||
                state == DomainVerificationUserState.DOMAIN_STATE_VERIFIED
            )
        if (active) verified += domain else unverified += domain
    }
    return LinkReviewStatus(
        verifiedDomains = verified,
        unverifiedDomains = unverified,
    )
}

private fun openAndroidLinkSettingsFallback(context: Context) {
    val packageUri = Uri.parse("package:${context.packageName}")
    val intents = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, packageUri))
        }
        add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
    }
    for (intent in intents) {
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val started = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (started) return
    }
}
