package app.gatolana.mobile.ui.screens

import android.os.Build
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
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.DemoProposalSummary
import app.gatolana.mobile.data.DemoProvisionStage
import app.gatolana.mobile.data.DemoRecommendedAction
import app.gatolana.mobile.data.DemoSessionStatus
import app.gatolana.mobile.data.HealthResponse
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
import app.gatolana.mobile.ui.components.TokenInspectionSummaryCard
import app.gatolana.mobile.ui.components.readClipboardText
import app.gatolana.mobile.ui.components.truncateAddress
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette

/**
 * Pure UI state contract for [HomeScanScreen].
 * Depends solely on frozen [app.gatolana.mobile.data.Models] contracts.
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
)

private val DEMO_PROVISION_ORDERED_STAGES = listOf(
    DemoProvisionStage.SESSION_CREATED to "Session created",
    DemoProvisionStage.MULTISIG_CREATED to "Squads v4 2-of-2 multisig created",
    DemoProvisionStage.VAULT_FUNDED to "Vault & fee accounts funded on Devnet",
    DemoProvisionStage.DEMO_ASSETS_READY to "Token-2022 demo assets ready",
    DemoProvisionStage.PROPOSALS_CREATED to "Proposals A & B created",
    DemoProvisionStage.PROPOSALS_ACTIVATED to "Proposals activated",
    DemoProvisionStage.FIRST_VOTES_CONFIRMED to "DemoProposer first votes confirmed",
    DemoProvisionStage.READY_FOR_JUDGE to "Ready for judge verification",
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
    modifier: Modifier = Modifier,
) {
    if (state.isQrScannerOpen) {
        QrScannerView(
            onQrDecoded = { payload ->
                onCloseQrScanner()
                onQrPayloadSubmitted(payload)
            },
            onClose = onCloseQrScanner,
            modifier = modifier,
        )
        return
    }

    val context = LocalContext.current
    var mintInput by rememberSaveable { mutableStateOf("") }
    var sgtDetailsExpanded by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = SunlitPalette.Canvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Brand Header + History Shortcut
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "Your laptop proposes. Your Seeker verifies. You decide.",
                        style = MaterialTheme.typography.bodySmall,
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
                                contentDescription = "Review History",
                                tint = SunlitPalette.TextPrimary,
                            )
                        }
                    }
                }
            }

            // Optional status banner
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

            // 2. Wallet Connect Pill + Devnet Cluster Badge + 4-Property SGT Separation
            WalletAndSgtIdentityCard(
                state = state,
                sgtExpanded = sgtDetailsExpanded,
                onToggleSgtExpanded = { sgtDetailsExpanded = !sgtDetailsExpanded },
                onConnectWallet = onConnectWallet,
                onDisconnectWallet = onDisconnectWallet,
                onSwitchCluster = onSwitchCluster,
            )

            // 3. Scan Desktop Proposal QR Action Card
            SunlitCard {
                SunlitSectionHeader(
                    title = "Scan Proposal QR",
                    subtitle = "Verify a Squads v4 proposal from Desktop QR Companion",
                    icon = Icons.Rounded.QrCodeScanner,
                    iconTint = SunlitPalette.Action,
                )
                Button(
                    onClick = onOpenQrScanner,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 13.dp),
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
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Scan QR or Paste Proposal URI",
                        style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                    )
                }
                Text(
                    text = "QR codes only transfer multisig PDA, index, and cluster. Gatolana reads on-chain accounts directly.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            // 4. Start Devnet Demo Session Card + State Machine + Proposal A & B Launchers
            DevnetDemoSessionCard(
                state = state,
                onConnectWallet = onConnectWallet,
                onStartDevnetDemo = onStartDevnetDemo,
                onRefreshDemoStatus = onRefreshDemoStatus,
                onOpenDemoProposal = onOpenDemoProposal,
            )

            // 5. P0 Mainnet Token Inspection Card (CoinGecko Market Quality)
            SunlitCard {
                SunlitSectionHeader(
                    title = "Mainnet Token Inspection",
                    subtitle = "Read-only CoinGecko market quality & SPL/Token-2022 permissions",
                    icon = Icons.Rounded.Search,
                    iconTint = SunlitPalette.Positive,
                    trailing = {
                        ClusterBadge(cluster = SolanaCluster.MAINNET_BETA)
                    },
                )

                OutlinedTextField(
                    value = mintInput,
                    onValueChange = { mintInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Mainnet Token Mint Address") },
                    placeholder = {
                        Text(
                            text = "Paste Solana SPL / Token-2022 mint...",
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
                                    mintInput = pasted
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = "Paste mint address",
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

                // Quick sample Mainnet mint buttons for fast judge testing
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Samples:",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    QuickMintChip(label = "SOL") {
                        mintInput = MAINNET_WRAPPED_SOL_MINT
                        onInspectMainnetToken(MAINNET_WRAPPED_SOL_MINT)
                    }
                    QuickMintChip(label = "USDC") {
                        mintInput = MAINNET_USDC_MINT
                        onInspectMainnetToken(MAINNET_USDC_MINT)
                    }
                }

                Button(
                    onClick = {
                        val trimmed = mintInput.trim()
                        if (trimmed.isNotEmpty()) {
                            onInspectMainnetToken(trimmed)
                        }
                    },
                    enabled = mintInput.trim().isNotEmpty() && !state.isInspectingToken,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SunlitPalette.Positive,
                        contentColor = Color.White,
                    ),
                ) {
                    if (state.isInspectingToken) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Inspecting Mainnet Token...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Inspect Token")
                    }
                }

                if (!state.tokenInspectionError.isNullOrBlank()) {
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
                                text = state.tokenInspectionError,
                                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Critical),
                            )
                        }
                    }
                }
            }

            // Inline Mainnet Token Inspection Result
            state.tokenInspectionResult?.let { tokenReview ->
                TokenInspectionSummaryCard(
                    tokenReview = tokenReview,
                    onOpenUrl = onOpenUrl,
                )
            }

            // CoinGecko Attribution Footer
            CoinGeckoAttributionFooter(
                attribution = state.tokenInspectionResult?.attribution ?: CoinGeckoAttribution(),
                dataTier = state.tokenInspectionResult?.marketQuality?.dataTier
                    ?: state.workerHealth?.marketDataTier,
                fetchedAtIso = state.tokenInspectionResult?.marketQuality?.fetchedAtIso,
                onOpenUrl = onOpenUrl,
            )

            Spacer(modifier = Modifier.height(12.dp))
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
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WalletAndSgtIdentityCard(
    state: HomeScanUiState,
    sgtExpanded: Boolean,
    onToggleSgtExpanded: () -> Unit,
    onConnectWallet: () -> Unit,
    onDisconnectWallet: () -> Unit,
    onSwitchCluster: (SolanaCluster) -> Unit,
) {
    val isConnected = !state.connectedWalletAddress.isNullOrBlank()
    val sgt = state.seekerVerification

    SunlitCard {
        // Top Wallet Connect Pill row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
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
                            state.walletLabel?.takeIf { it.isNotBlank() } ?: "Connected Wallet"
                        } else {
                            "Wallet Not Connected"
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = state.connectedWalletAddress?.let { truncateAddress(it, 6, 6) }
                            ?: "Connect FakeWallet or Seeker MWA",
                        style = if (isConnected) {
                            SunlitMonoStyle.copy(color = SunlitPalette.TextSecondary)
                        } else {
                            MaterialTheme.typography.bodySmall
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isConnected) {
                OutlinedButton(
                    onClick = onDisconnectWallet,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                ) {
                    Text(
                        text = "Disconnect",
                        style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextPrimary),
                    )
                }
            } else {
                Button(
                    onClick = onConnectWallet,
                    enabled = !state.isConnectingWallet,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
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
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = if (state.isConnectingWallet) "Connecting..." else "Connect Wallet",
                        style = MaterialTheme.typography.labelMedium.copy(color = Color.White),
                    )
                }
            }
        }

        // Cluster badge + SGT summary pill row
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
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

            // SGT pill badge
            val (sgtBadgeText, sgtFg, sgtBg) = when {
                sgt == null && !isConnected -> Triple(
                    "SGT: Connect to check",
                    SunlitPalette.TextSecondary,
                    SunlitPalette.SurfaceSubtle,
                )
                sgt == null -> Triple(
                    "SGT: Checking Mainnet...",
                    SunlitPalette.Action,
                    SunlitPalette.ActionSoft,
                )
                sgt.ownsValidSgt -> Triple(
                    "SGT Verified (Mainnet)",
                    SunlitPalette.Positive,
                    SunlitPalette.PositiveSoft,
                )
                else -> Triple(
                    "No SGT Detected",
                    SunlitPalette.TextSecondary,
                    SunlitPalette.SurfaceSubtle,
                )
            }
            SunlitPillBadge(
                text = sgtBadgeText,
                textColor = sgtFg,
                containerColor = sgtBg,
                icon = Icons.Rounded.VerifiedUser,
                modifier = Modifier.clickable(onClick = onToggleSgtExpanded),
            )

            if (!sgt?.skrBalanceUi.isNullOrBlank()) {
                SunlitPillBadge(
                    text = "SKR: ${sgt.skrBalanceUi}",
                    textColor = SunlitPalette.Action,
                    containerColor = SunlitPalette.ActionSoft,
                )
            }
        }

        // Explicit toggle for the 4 SGT / Device Identity Properties (Amendment v1.1 / Sec 2.4)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(SunlitPalette.SurfaceSubtle)
                .clickable(onClick = onToggleSgtExpanded)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Seeker & SGT Identity Separation (4 properties)",
                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
            )
            Icon(
                imageVector = if (sgtExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (sgtExpanded) "Collapse SGT properties" else "Expand SGT properties",
                tint = SunlitPalette.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }

        AnimatedVisibility(visible = sgtExpanded || isConnected) {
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
                        title = "Wallet owns valid SGT (Mainnet read-only)",
                        value = when {
                            sgt == null -> if (isConnected) "Pending Mainnet check" else "Connect wallet to verify"
                            sgt.ownsValidSgt -> "Yes — SGT mint ${sgt.sgtMint?.let { truncateAddress(it) } ?: "confirmed"}"
                            else -> "No valid SGT found in group ${truncateAddress(sgt.sgtGroupAddress)}"
                        },
                        statusColor = when {
                            sgt?.ownsValidSgt == true -> SunlitPalette.Positive
                            else -> SunlitPalette.TextSecondary
                        },
                    )
                    HorizontalDivider(color = SunlitPalette.Border)
                    SgtPropertyRow(
                        index = "2",
                        title = "Wallet connected via MWA",
                        value = when {
                            sgt != null -> if (sgt.walletConnectedViaMwa && isConnected) {
                                "Yes — active MWA / Seeker Connect session"
                            } else {
                                "No active MWA session"
                            }
                            isConnected -> "Yes — active MWA / Seeker Connect session"
                            else -> "No — disconnected"
                        },
                        statusColor = if (isConnected) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                    )
                    HorizontalDivider(color = SunlitPalette.Border)
                    SgtPropertyRow(
                        index = "3",
                        title = "Device running app",
                        value = "${state.deviceRunningAppLabel} (self-reported by Android — not RPC-verifiable)",
                        statusColor = SunlitPalette.TextPrimary,
                    )
                    HorizontalDivider(color = SunlitPalette.Border)
                    SgtPropertyRow(
                        index = "4",
                        title = "Signing key hardware origin",
                        value = sgt?.signingKeyHardwareOrigin?.takeIf { it.isNotBlank() }
                            ?: "Unknown via RPC — requires wallet hardware attestation",
                        statusColor = SunlitPalette.Warning,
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
private fun DevnetDemoSessionCard(
    state: HomeScanUiState,
    onConnectWallet: () -> Unit,
    onStartDevnetDemo: () -> Unit,
    onRefreshDemoStatus: () -> Unit,
    onOpenDemoProposal: (DemoProposalSummary) -> Unit,
) {
    val session = state.demoSession
    val isConnected = !state.connectedWalletAddress.isNullOrBlank()
    val isProvisioning = state.isStartingDemo ||
        (session != null && !session.ready && session.stage != DemoProvisionStage.FAILED)

    SunlitCard {
        SunlitSectionHeader(
            title = "Start Devnet Demo Session",
            subtitle = "Provisions a personal Squads v4 2-of-2 Demo Vault with your connected wallet",
            icon = Icons.Rounded.PlayArrow,
            iconTint = SunlitPalette.Warning,
            trailing = {
                ClusterBadge(cluster = SolanaCluster.DEVNET, isDevnetDemo = true)
            },
        )

        Text(
            text = "2-of-2 (DemoProposer + JudgeWallet) is used for demo clarity. For real production funds, use a 2-of-3 vault with an independent cold recovery key.",
            style = MaterialTheme.typography.bodySmall,
        )

        // Primary trigger button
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
                    text = "Connect Wallet to Start Devnet Demo",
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
                    contentPadding = PaddingValues(vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SunlitPalette.Action,
                        contentColor = Color.White,
                    ),
                ) {
                    if (isProvisioning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Provisioning Devnet Vault...")
                    } else {
                        Text(
                            text = if (session?.ready == true) {
                                "Restart Devnet Demo Session"
                            } else {
                                "Start Devnet Demo Session"
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                if (session != null && !session.ready) {
                    OutlinedButton(
                        onClick = onRefreshDemoStatus,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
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

        // Live Provisioning State Machine Stepper
        if (session != null) {
            HorizontalDivider(color = SunlitPalette.Border)
            DemoProvisionStepper(session = session)

            session.multisigPda?.let { msig ->
                CopyableAddressRow(label = "Multisig PDA", address = msig)
            }
            session.vaultPda?.let { vault ->
                CopyableAddressRow(label = "Vault PDA", address = vault)
            }

            // Proposal A (trap) & Proposal B (clean) Launcher Cards once READY_FOR_JUDGE
            if (session.ready && session.stage == DemoProvisionStage.READY_FOR_JUDGE && session.proposals.isNotEmpty()) {
                HorizontalDivider(color = SunlitPalette.Border)
                Text(
                    text = "Demo Proposals Ready for Review",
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
                text = "Provisioning State Machine",
                style = MaterialTheme.typography.labelMedium,
            )
            SunlitPillBadge(
                text = session.stage.name,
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
                            text = stage.name,
                            style = SunlitMonoStyle.copy(
                                fontWeight = if (active || completed) FontWeight.SemiBold else FontWeight.Normal,
                                color = when {
                                    completed -> SunlitPalette.Positive
                                    active -> SunlitPalette.Action
                                    else -> SunlitPalette.TextSecondary
                                },
                            ),
                        )
                        Text(
                            text = "· $caption",
                            style = MaterialTheme.typography.bodySmall,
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
    val tagLabel = if (isTrap) "Proposal A · Trap" else "Proposal B · Clean"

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
                        text = "Index #${proposal.transactionIndex}",
                        textColor = SunlitPalette.TextSecondary,
                        containerColor = SunlitPalette.SurfaceSubtle,
                    )
                }
                Text(
                    text = proposal.title,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = if (isTrap) {
                        "Inspect Token-2022 trap permissions & sign Reject"
                    } else {
                        "Verify clean Devnet transfer & sign Approve + Execute"
                    },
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
