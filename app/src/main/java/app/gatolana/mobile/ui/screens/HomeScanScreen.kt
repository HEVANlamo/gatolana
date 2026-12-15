package app.gatolana.mobile.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.DemoProposalSummary
import app.gatolana.mobile.data.DemoSessionStatus
import app.gatolana.mobile.data.HealthResponse
import app.gatolana.mobile.data.InstalledWalletInfo
import app.gatolana.mobile.data.InstantTokenSheetState
import app.gatolana.mobile.data.LinkReviewStatus
import app.gatolana.mobile.data.SeekerVerifyResponse
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.TokenReviewResponse
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.CoinGeckoAttributionFooter
import app.gatolana.mobile.ui.components.GatolanaSymbolCanvas
import app.gatolana.mobile.ui.components.QrScannerView
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitSectionHeader
import app.gatolana.mobile.ui.components.TokenResultSheet
import app.gatolana.mobile.ui.components.readClipboardText
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette

/**
 * Legacy-compatible state contract retained for [HomeScanScreen].
 * Consumer v2.2 primary destinations are Browser, Scan, History, Wallet, and Settings.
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

/**
 * Clean consumer scan and manual check fallback surface with zero promotional or demo cards.
 */
@Composable
fun HomeScanScreen(
    state: HomeScanUiState,
    onConnectWallet: () -> Unit,
    onDisconnectWallet: () -> Unit,
    onSwitchCluster: (SolanaCluster) -> Unit = {},
    onStartDevnetDemo: () -> Unit = {},
    onRefreshDemoStatus: () -> Unit = {},
    onOpenDemoProposal: (DemoProposalSummary) -> Unit = {},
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
    var gateInput by rememberSaveable { mutableStateOf("") }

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

    val sheet = state.tokenSheetState
    if (sheet?.isVisible == true) {
        TokenResultSheet(
            isLoading = sheet.isLoading,
            mint = sheet.mint ?: sheet.tokenReview?.mint,
            cluster = sheet.cluster,
            tokenReview = sheet.tokenReview,
            error = sheet.error,
            originalUrl = sheet.originalUrl,
            onDismiss = { onDismissTokenSheet?.invoke() },
            onScanAgain = {
                if (onScanAgainFromTokenSheet != null) {
                    onScanAgainFromTokenSheet()
                } else {
                    onDismissTokenSheet?.invoke()
                    onOpenQrScanner()
                }
            },
            onRetry = sheet.mint?.takeIf { it.isNotBlank() }?.let { retryMint ->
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
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
                    GatolanaSymbolCanvas(
                        modifier = Modifier.size(24.dp),
                        contentDescription = "Gatolana",
                    )
                    Text(
                        text = "Scan",
                        style = MaterialTheme.typography.headlineMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
                    label = { Text("Mint, token link, or solana: URI") },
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
                        onClick = {
                            val trimmed = gateInput.trim()
                            if (trimmed.isNotEmpty()) {
                                val handler = onSubmitGateInput ?: onQrPayloadSubmitted
                                handler(trimmed)
                            }
                        },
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
