package app.gatolana.mobile.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import app.gatolana.mobile.data.DemoProposalSummary
import app.gatolana.mobile.data.DemoProvisionStage
import app.gatolana.mobile.data.DemoRecommendedAction
import app.gatolana.mobile.data.DemoSessionStatus
import app.gatolana.mobile.data.InstalledWalletInfo
import app.gatolana.mobile.data.SeekerVerifyResponse
import app.gatolana.mobile.data.SgtVerificationStatus
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.CoinGeckoAttributionFooter
import app.gatolana.mobile.ui.components.ExposedTokenRowUi
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitPillBadge
import app.gatolana.mobile.ui.components.SunlitSectionHeader
import app.gatolana.mobile.ui.components.WalletExposureCard
import app.gatolana.mobile.ui.components.WalletExposureUiState
import app.gatolana.mobile.ui.components.copyTextToClipboard
import app.gatolana.mobile.ui.components.formatUsdPrice
import app.gatolana.mobile.ui.components.truncateAddress
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette
import java.net.URI

private const val OFFICIAL_SKR_MINT = "SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3"
private val WalletSecondaryButtonContainer = Color(0xFFF3F4F6)

/**
 * UI state contract for the consumer production [WalletScreen].
 */
data class WalletUiState(
    val connectedWalletAddress: String? = null,
    val walletLabel: String? = null,
    val isConnectingWallet: Boolean = false,
    val selectedCluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    val installedWallets: List<InstalledWalletInfo> = emptyList(),
    val seekerVerification: SeekerVerifyResponse? = null,
    val sgtStatus: SgtVerificationStatus? = null,
    val isLoadingSgt: Boolean = false,
    val sgtErrorMessage: String? = null,
    val skrBalanceUi: String? = null,
    val skrUsdValue: Double? = null,
    val walletExposure: WalletExposureUiState = WalletExposureUiState(),
    val connectedWebsites: List<String> = emptyList(),
    val demoSession: DemoSessionStatus? = null,
    val isStartingDemo: Boolean = false,
    val demoError: String? = null,
    val statusBannerMessage: String? = null,
    val dataTier: String? = null,
) {
    val resolvedSgtStatus: SgtVerificationStatus?
        get() {
            if (connectedWalletAddress.isNullOrBlank()) return null
            if (sgtStatus != null) return sgtStatus
            if (isLoadingSgt) return null
            val sgt = seekerVerification
            if (sgt != null) {
                return if (sgt.ownsValidSgt) {
                    SgtVerificationStatus.VERIFIED
                } else {
                    SgtVerificationStatus.NO_SGT_FOUND
                }
            }
            val err = sgtErrorMessage.orEmpty()
            return if (err.contains("mainnet", ignoreCase = true) ||
                err.contains("rpc", ignoreCase = true) ||
                err.contains("unavailable", ignoreCase = true) ||
                err.contains("network", ignoreCase = true) ||
                err.contains("connectivity", ignoreCase = true) ||
                err.contains("offline", ignoreCase = true) ||
                err.contains("timeout", ignoreCase = true) ||
                err.contains("timed out", ignoreCase = true)
            ) {
                SgtVerificationStatus.MAINNET_DATA_UNAVAILABLE
            } else {
                SgtVerificationStatus.UNABLE_TO_VERIFY
            }
        }
}

private val WALLET_SQUADS_STAGES = listOf(
    DemoProvisionStage.SESSION_CREATED to "Session created",
    DemoProvisionStage.MULTISIG_CREATED to "Squads v4 2-of-2 multisig",
    DemoProvisionStage.VAULT_FUNDED to "Vault funded on Devnet",
    DemoProvisionStage.DEMO_ASSETS_READY to "Token-2022 assets ready",
    DemoProvisionStage.PROPOSALS_CREATED to "Proposals A & B created",
    DemoProvisionStage.PROPOSALS_ACTIVATED to "Proposals activated",
    DemoProvisionStage.FIRST_VOTES_CONFIRMED to "First votes confirmed",
    DemoProvisionStage.READY_FOR_JUDGE to "Ready for review",
)

/**
 * Consumer production Wallet hub:
 * - Connected pubkey or MWA 2.0 / Seeker Connect button + Switch wallet
 * - Exact-aligned summary rows: Seeker Genesis Token (4 states), SKR balance + USD, Network switcher, Hardware origin ("Not verifiable via RPC")
 * - Embedded [WalletExposureCard] (Portfolio, Active delegates, SPL Revoke, SKR exposure, Token-2022 permanent delegate)
 * - Connected websites list with disconnect action
 * - Optional collapsed Squads Co-Signer section ("For Squads multisig proposals")
 */
@Composable
fun WalletScreen(
    state: WalletUiState,
    onConnectWallet: () -> Unit,
    onSwitchWallet: () -> Unit,
    onDisconnectWallet: () -> Unit,
    onSwitchCluster: (SolanaCluster) -> Unit,
    onRevokeDelegate: (ExposedTokenRowUi) -> Unit,
    onRefreshExposure: () -> Unit,
    modifier: Modifier = Modifier,
    onDisconnectWebsite: ((String) -> Unit)? = null,
    onRefreshSgt: (() -> Unit)? = null,
    onStartDevnetDemo: (() -> Unit)? = null,
    onResumeDemoSession: (() -> Unit)? = null,
    onRefreshDemoStatus: (() -> Unit)? = null,
    onOpenDemoProposal: ((DemoProposalSummary) -> Unit)? = null,
    onDismissBanner: () -> Unit = {},
    onOpenUrl: ((String) -> Unit)? = null,
    onDismissExposureError: (() -> Unit)? = null,
    onDismissDemoError: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val isConnected = !state.connectedWalletAddress.isNullOrBlank()
    var copiedAddress by remember(state.connectedWalletAddress) { mutableStateOf(false) }
    var squadsExpanded by rememberSaveable { mutableStateOf(false) }

    val rawStatusBanner = state.statusBannerMessage?.trim()?.takeIf { it.isNotEmpty() }
    var dismissedBannerMessage by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(rawStatusBanner) {
        if (rawStatusBanner == null) {
            dismissedBannerMessage = null
        }
    }
    val visibleStatusBanner = rawStatusBanner?.takeIf { it != dismissedBannerMessage }

    val handleConnectWallet: () -> Unit = {
        dismissedBannerMessage = null
        onConnectWallet()
    }
    val handleSwitchWallet: () -> Unit = {
        dismissedBannerMessage = null
        onSwitchWallet()
    }
    val handleDisconnectWallet: () -> Unit = {
        dismissedBannerMessage = null
        onDisconnectWallet()
    }
    val handleRevokeDelegate: (ExposedTokenRowUi) -> Unit = { row ->
        dismissedBannerMessage = null
        onRevokeDelegate(row)
    }

    // Keep Squads expanded if a session is actively running
    val effectiveSquadsExpanded = squadsExpanded || state.isStartingDemo

    // Derive SKR balance & USD value from explicit state, exposure rows, or SeekerVerifyResponse
    val skrRow = remember(state.walletExposure.tokenRows) {
        state.walletExposure.tokenRows.firstOrNull {
            it.mint == OFFICIAL_SKR_MINT || it.symbol.equals("SKR", ignoreCase = true)
        }
    }
    val effectiveSkrBalance = state.skrBalanceUi?.takeIf { it.isNotBlank() }
        ?: skrRow?.balanceUi?.takeIf { it.isNotBlank() }
        ?: state.seekerVerification?.skrBalanceUi?.takeIf { it.isNotBlank() }
    val effectiveSkrUsd = state.skrUsdValue ?: skrRow?.balanceUsd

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
            // 1. Top Header: "Wallet" + connected pubkey (7xK9...mP28) or Connect button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Wallet",
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (isConnected) {
                    val addr = state.connectedWalletAddress!!
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = SunlitPalette.Surface,
                        border = BorderStroke(1.dp, SunlitPalette.Border),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                copiedAddress = copyTextToClipboard(context, "Wallet address", addr)
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(SunlitPalette.Positive),
                            )
                            Text(
                                text = if (copiedAddress) "Copied" else truncateAddress(addr, 4, 4),
                                style = SunlitMonoStyle.copy(
                                    color = if (copiedAddress) SunlitPalette.Positive else SunlitPalette.TextPrimary,
                                    fontWeight = FontWeight.Medium,
                                ),
                                maxLines = 1,
                                softWrap = false,
                            )
                            Icon(
                                imageVector = if (copiedAddress) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                                contentDescription = "Copy wallet address",
                                tint = if (copiedAddress) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                } else {
                    ClusterBadge(cluster = state.selectedCluster)
                }
            }

            // Optional dismissible status / error banner (48dp touch target, local + host dismiss)
            if (visibleStatusBanner != null) {
                val isErrorBanner = isWalletStatusBannerError(visibleStatusBanner)
                val bannerContainer = if (isErrorBanner) SunlitPalette.CriticalSoft else SunlitPalette.ActionSoft
                val bannerAccent = if (isErrorBanner) SunlitPalette.Critical else SunlitPalette.Action
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = bannerContainer,
                    border = BorderStroke(1.dp, bannerAccent.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isErrorBanner) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = bannerAccent,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = visibleStatusBanner,
                            style = MaterialTheme.typography.bodySmall.copy(color = bannerAccent),
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 6.dp),
                        )
                        IconButton(
                            onClick = {
                                dismissedBannerMessage = visibleStatusBanner
                                onDismissBanner()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss",
                                tint = bannerAccent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // 2. Wallet Connection Card (MWA 2.0 / Seeker Connect + Switch wallet)
            SunlitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                            text = if (isConnected) {
                                state.walletLabel?.takeIf { it.isNotBlank() } ?: "Connected wallet"
                            } else {
                                "No wallet connected"
                            },
                            style = MaterialTheme.typography.titleMedium.copy(color = SunlitPalette.TextPrimary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isConnected) {
                                truncateAddress(state.connectedWalletAddress!!, 6, 4)
                            } else if (state.installedWallets.isNotEmpty()) {
                                "${state.installedWallets.size} Solana wallet(s) available"
                            } else {
                                "Connect with Mobile Wallet Adapter"
                            },
                            style = if (isConnected) {
                                SunlitMonoStyle.copy(color = SunlitPalette.TextSecondary)
                            } else {
                                MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ClusterBadge(cluster = state.selectedCluster)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isConnected) {
                        Button(
                            onClick = handleConnectWallet,
                            enabled = !state.isConnectingWallet,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SunlitPalette.Action,
                                contentColor = Color.White,
                            ),
                        ) {
                            if (state.isConnectingWallet) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Connecting...",
                                    style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.AccountBalanceWallet,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Connect wallet",
                                    style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = handleSwitchWallet,
                            enabled = !state.isConnectingWallet,
                            modifier = Modifier.weight(1.2f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 10.dp),
                            border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = WalletSecondaryButtonContainer,
                                contentColor = SunlitPalette.TextPrimary,
                            ),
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
                                maxLines = 1,
                                softWrap = false,
                            )
                        }

                        OutlinedButton(
                            onClick = handleDisconnectWallet,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 10.dp),
                            border = BorderStroke(1.dp, SunlitPalette.Border),
                        ) {
                            Text(
                                text = "Disconnect",
                                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextSecondary),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            // 3. Exact-Aligned Summary Rows: SGT, SKR balance, Network, Hardware origin
            SunlitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Account summary",
                        style = MaterialTheme.typography.titleMedium.copy(color = SunlitPalette.TextPrimary),
                    )
                    if (isConnected && onRefreshSgt != null) {
                        IconButton(
                            onClick = onRefreshSgt,
                            enabled = !state.isLoadingSgt,
                        ) {
                            if (state.isLoadingSgt) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = SunlitPalette.Action,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh account status",
                                    tint = SunlitPalette.TextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                // Row 1: Seeker Genesis Token (4 distinct states)
                val effectiveSgtStatus = state.resolvedSgtStatus
                val (sgtLabel, sgtColor) = when {
                    !isConnected -> "Connect wallet" to SunlitPalette.TextSecondary
                    state.isLoadingSgt && effectiveSgtStatus == null -> "Checking..." to SunlitPalette.TextSecondary
                    effectiveSgtStatus == SgtVerificationStatus.VERIFIED -> "Verified" to SunlitPalette.Positive
                    effectiveSgtStatus == SgtVerificationStatus.NO_SGT_FOUND -> "No SGT found" to SunlitPalette.TextSecondary
                    effectiveSgtStatus == SgtVerificationStatus.UNABLE_TO_VERIFY -> "Unable to verify" to SunlitPalette.Warning
                    effectiveSgtStatus == SgtVerificationStatus.MAINNET_DATA_UNAVAILABLE -> "Mainnet data unavailable" to SunlitPalette.Warning
                    else -> "Unable to verify" to SunlitPalette.Warning
                }
                WalletSummaryRow(
                    label = "Seeker Genesis Token",
                    value = sgtLabel,
                    valueColor = sgtColor,
                    secondaryValue = if (effectiveSgtStatus == SgtVerificationStatus.VERIFIED) {
                        state.seekerVerification?.sgtMint?.takeIf { it.isNotBlank() }?.let {
                            truncateAddress(it, 6, 4)
                        }
                    } else {
                        null
                    },
                )

                HorizontalDivider(color = SunlitPalette.Border)

                // Row 2: SKR balance + CoinGecko USD reference (never $0.00 when price missing!)
                val skrPrimary = when {
                    !isConnected -> "Connect wallet"
                    effectiveSkrBalance != null -> "$effectiveSkrBalance SKR"
                    else -> "0 SKR"
                }
                val skrSecondary = when {
                    !isConnected -> null
                    effectiveSkrUsd != null -> formatUsdPrice(effectiveSkrUsd)
                    effectiveSkrBalance != null && effectiveSkrBalance != "0" && effectiveSkrBalance != "0.0" -> {
                        "Reference price unavailable"
                    }
                    else -> null
                }
                WalletSummaryRow(
                    label = "SKR balance",
                    value = skrPrimary,
                    valueColor = if (isConnected) SunlitPalette.TextPrimary else SunlitPalette.TextSecondary,
                    secondaryValue = skrSecondary,
                    secondaryColor = if (effectiveSkrUsd != null) SunlitPalette.TextSecondary else SunlitPalette.Warning,
                )

                HorizontalDivider(color = SunlitPalette.Border)

                // Row 3: Network switcher (single-line pill badges)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Network",
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NetworkSwitchPill(
                            label = "Mainnet",
                            selected = state.selectedCluster == SolanaCluster.MAINNET_BETA,
                            activeColor = SunlitPalette.Positive,
                            activeContainer = SunlitPalette.PositiveSoft,
                            onClick = {
                                if (state.selectedCluster != SolanaCluster.MAINNET_BETA) {
                                    onSwitchCluster(SolanaCluster.MAINNET_BETA)
                                }
                            },
                        )
                        NetworkSwitchPill(
                            label = "Devnet",
                            selected = state.selectedCluster == SolanaCluster.DEVNET,
                            activeColor = SunlitPalette.Warning,
                            activeContainer = SunlitPalette.WarningSoft,
                            onClick = {
                                if (state.selectedCluster != SolanaCluster.DEVNET) {
                                    onSwitchCluster(SolanaCluster.DEVNET)
                                }
                            },
                        )
                    }
                }

                HorizontalDivider(color = SunlitPalette.Border)

                // Row 4: Hardware origin — always honest "Not verifiable via RPC" in neutral gray
                WalletSummaryRow(
                    label = "Hardware origin",
                    value = "Not verifiable via RPC",
                    valueColor = SunlitPalette.TextSecondary,
                )
            }

            // 4. Embedded WalletExposureCard (Portfolio, Active delegates, SPL Revoke, SKR exposure, Token-2022)
            WalletExposureCard(
                state = state.walletExposure,
                onRevokeDelegate = handleRevokeDelegate,
                onRefresh = onRefreshExposure,
                onOpenUrl = onOpenUrl,
                onDismissError = onDismissExposureError ?: onDismissBanner,
            )

            // 5. Connected Websites List (revoke / disconnect)
            SunlitCard {
                SunlitSectionHeader(
                    title = "Connected websites",
                    icon = Icons.Rounded.Language,
                    iconTint = SunlitPalette.Action,
                    trailing = {
                        SunlitPillBadge(
                            text = "${state.connectedWebsites.size}",
                            textColor = if (state.connectedWebsites.isNotEmpty()) SunlitPalette.Action else SunlitPalette.TextSecondary,
                            containerColor = if (state.connectedWebsites.isNotEmpty()) SunlitPalette.ActionSoft else SunlitPalette.SurfaceSubtle,
                        )
                    },
                )

                if (state.connectedWebsites.isEmpty()) {
                    Text(
                        text = "No websites are connected to your wallet in Gatolana Browser.",
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.connectedWebsites.forEachIndexed { idx, origin ->
                            if (idx > 0) {
                                HorizontalDivider(color = SunlitPalette.Border)
                            }
                            ConnectedWebsiteRow(
                                origin = origin,
                                onDisconnect = onDisconnectWebsite?.let { handler -> { handler(origin) } },
                            )
                        }
                    }
                }
            }

            // 6. Optional Collapsed Squads Co-Signer Section (subtle, never dominates UI)
            if (onStartDevnetDemo != null || state.demoSession != null) {
                SquadsCoSignerCollapsedCard(
                    isConnected = isConnected,
                    session = state.demoSession,
                    isStartingDemo = state.isStartingDemo,
                    demoError = state.demoError,
                    expanded = effectiveSquadsExpanded,
                    onToggleExpanded = { squadsExpanded = !effectiveSquadsExpanded },
                    onConnectWallet = handleConnectWallet,
                    onStartDevnetDemo = onStartDevnetDemo ?: {},
                    onResumeDemoSession = onResumeDemoSession ?: onStartDevnetDemo ?: {},
                    onRefreshDemoStatus = onRefreshDemoStatus ?: {},
                    onOpenDemoProposal = onOpenDemoProposal ?: {},
                    onDismissDemoError = onDismissDemoError,
                )
            }

            // 7. Compact CoinGecko Attribution Footer
            CoinGeckoAttributionFooter(
                attribution = state.walletExposure.attribution,
                dataTier = state.dataTier ?: state.walletExposure.dataTier,
                showSafetyDisclaimer = false,
                onOpenUrl = onOpenUrl,
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun WalletSummaryRow(
    label: String,
    value: String,
    valueColor: Color,
    secondaryValue: String? = null,
    secondaryColor: Color = SunlitPalette.TextSecondary,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 12.dp),
        )
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(
                    color = valueColor,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (!secondaryValue.isNullOrBlank()) {
                Text(
                    text = secondaryValue,
                    style = MaterialTheme.typography.labelSmall.copy(color = secondaryColor),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun NetworkSwitchPill(
    label: String,
    selected: Boolean,
    activeColor: Color,
    activeContainer: Color,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) activeContainer else SunlitPalette.SurfaceSubtle,
        border = BorderStroke(
            1.dp,
            if (selected) activeColor.copy(alpha = 0.35f) else SunlitPalette.Border,
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = !selected, onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = if (selected) activeColor else SunlitPalette.TextSecondary,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            ),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun ConnectedWebsiteRow(
    origin: String,
    onDisconnect: (() -> Unit)?,
) {
    val displayHost = remember(origin) {
        runCatching { URI(origin).host?.takeIf { it.isNotBlank() } }.getOrNull() ?: origin
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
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
                text = displayHost,
                style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (displayHost != origin) {
                Text(
                    text = origin,
                    style = SunlitMonoStyle.copy(color = SunlitPalette.TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (onDisconnect != null) {
            OutlinedButton(
                onClick = onDisconnect,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = WalletSecondaryButtonContainer,
                    contentColor = SunlitPalette.TextPrimary,
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.LinkOff,
                    contentDescription = null,
                    tint = SunlitPalette.TextPrimary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Disconnect",
                    style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextPrimary),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun SquadsCoSignerCollapsedCard(
    isConnected: Boolean,
    session: DemoSessionStatus?,
    isStartingDemo: Boolean,
    demoError: String?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onConnectWallet: () -> Unit,
    onStartDevnetDemo: () -> Unit,
    onResumeDemoSession: () -> Unit,
    onRefreshDemoStatus: () -> Unit,
    onOpenDemoProposal: (DemoProposalSummary) -> Unit,
    onDismissDemoError: (() -> Unit)? = null,
) {
    val isProvisioning = isStartingDemo ||
        (session != null && !session.ready && session.stage != DemoProvisionStage.FAILED)
    val canResumePaused = session != null && !session.ready && !isStartingDemo
    val rawDemoError = (demoError ?: session?.errorMessage)?.trim()?.takeIf { it.isNotEmpty() }
    var dismissedDemoError by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(rawDemoError, isStartingDemo) {
        if (isStartingDemo || rawDemoError == null) {
            dismissedDemoError = null
        }
    }
    val visibleDemoError = rawDemoError?.takeIf { it != dismissedDemoError }

    SunlitCard(containerColor = SunlitPalette.Surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded),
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
                    text = "Squads Co-Signer",
                    style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "For Squads multisig proposals",
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = SunlitPalette.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = SunlitPalette.Border)

                Text(
                    text = "Optional Squads v4 co-signing for independent on-chain proposal review.",
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                )

                if (!isConnected) {
                    OutlinedButton(
                        onClick = onConnectWallet,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, SunlitPalette.Action),
                    ) {
                        Text(
                            text = "Connect wallet",
                            style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.Action),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                dismissedDemoError = null
                                onStartDevnetDemo()
                            },
                            enabled = !isProvisioning,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 10.dp),
                            border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = WalletSecondaryButtonContainer,
                                contentColor = SunlitPalette.TextPrimary,
                            ),
                        ) {
                            if (isProvisioning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = SunlitPalette.Action,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Provisioning...", color = SunlitPalette.TextPrimary)
                            } else {
                                Text(
                                    text = if (session?.ready == true) "New Devnet session" else "Start Devnet session",
                                    style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }

                        if (canResumePaused) {
                            OutlinedButton(
                                onClick = {
                                    dismissedDemoError = null
                                    onResumeDemoSession()
                                },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                border = BorderStroke(1.dp, SunlitPalette.Action),
                            ) {
                                Text("Resume", color = SunlitPalette.Action)
                            }
                        }

                        if (session != null && !session.ready) {
                            OutlinedButton(
                                onClick = {
                                    dismissedDemoError = null
                                    onRefreshDemoStatus()
                                },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh status",
                                    tint = SunlitPalette.TextPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                if (visibleDemoError != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SunlitPalette.CriticalSoft,
                        border = BorderStroke(1.dp, SunlitPalette.Critical.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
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
                                text = visibleDemoError,
                                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Critical),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 6.dp),
                            )
                            IconButton(
                                onClick = {
                                    dismissedDemoError = visibleDemoError
                                    onDismissDemoError?.invoke()
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss",
                                    tint = SunlitPalette.Critical,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                if (session != null) {
                    val currentIndex = WALLET_SQUADS_STAGES.indexOfFirst { it.first == session.stage }
                    val isFailed = session.stage == DemoProvisionStage.FAILED

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SunlitPalette.SurfaceSubtle,
                        border = BorderStroke(1.dp, SunlitPalette.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            WALLET_SQUADS_STAGES.forEachIndexed { idx, (stage, caption) ->
                                val completed = !isFailed && (
                                    (currentIndex >= 0 && idx < currentIndex) ||
                                        (session.ready && stage == DemoProvisionStage.READY_FOR_JUDGE)
                                    )
                                val active = !isFailed && idx == currentIndex && !completed
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    when {
                                        completed -> Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = SunlitPalette.Positive,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        active -> CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp,
                                            color = SunlitPalette.Action,
                                        )
                                        else -> Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(SunlitPalette.BorderStrong),
                                        )
                                    }
                                    Text(
                                        text = caption,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = when {
                                                completed -> SunlitPalette.Positive
                                                active -> SunlitPalette.Action
                                                else -> SunlitPalette.TextSecondary
                                            },
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    if (session.ready && session.stage == DemoProvisionStage.READY_FOR_JUDGE && session.proposals.isNotEmpty()) {
                        session.proposals.forEach { proposal ->
                            val isTrap = proposal.recommendedAction == DemoRecommendedAction.REJECT
                            val accent = if (isTrap) SunlitPalette.Critical else SunlitPalette.Positive
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SunlitPalette.SurfaceSubtle,
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onOpenDemoProposal(proposal) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (isTrap) Icons.Rounded.WarningAmber else Icons.Rounded.VerifiedUser,
                                                contentDescription = null,
                                                tint = accent,
                                                modifier = Modifier.size(15.dp),
                                            )
                                            Text(
                                                text = if (isTrap) "Token transfer & spender approval" else "Send 0.05 SOL",
                                                style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = "Proposal #${proposal.transactionIndex}",
                                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = "Review proposal",
                                        tint = accent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun isWalletStatusBannerError(message: String): Boolean {
    val lower = message.lowercase()
    return lower.contains("error") ||
        lower.contains("failed") ||
        lower.contains("unable") ||
        lower.contains("could not") ||
        lower.contains("unavailable") ||
        lower.contains("declined") ||
        lower.contains("cancelled") ||
        lower.contains("canceled") ||
        lower.contains("timeout") ||
        lower.contains("timed out") ||
        lower.contains("no network") ||
        lower.contains("connectivity") ||
        lower.contains("rejected") ||
        lower.contains("invalid") ||
        lower.contains("denied") ||
        lower.contains("offline") ||
        lower.contains("rpc")
}
