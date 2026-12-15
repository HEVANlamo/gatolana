package app.gatolana.mobile.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.CoinGeckoAttributionBadge
import app.gatolana.mobile.ui.components.CopyableAddressRow
import app.gatolana.mobile.ui.components.PermissionItemCard
import app.gatolana.mobile.ui.components.RiskSeverityBadge
import app.gatolana.mobile.ui.components.SunlitPillBadge
import app.gatolana.mobile.ui.components.formatCompactUsd
import app.gatolana.mobile.ui.components.formatPoolAgeDays
import app.gatolana.mobile.ui.components.formatUsdPrice
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette
import kotlinx.coroutines.delay
import java.util.Locale

// -----------------------------------------------------------------------------
// Honest Domain Labels & Pure Review Sheet UI Models (P0.1 / P0.4 / P0.5)
// -----------------------------------------------------------------------------

enum class DomainRiskLabel(val displayLabel: String) {
    KNOWN_DOMAIN("KNOWN DOMAIN"),
    UNKNOWN("UNKNOWN"),
    SUSPICIOUS("SUSPICIOUS"),
    BLOCKLISTED("BLOCKLISTED"),
}

data class SuspiciousWebsiteInfo(
    val host: String,
    val url: String,
    val domainLabel: DomainRiskLabel = DomainRiskLabel.SUSPICIOUS,
    val headline: String = if (domainLabel == DomainRiskLabel.BLOCKLISTED) {
        "Blocklisted website"
    } else {
        "Suspicious website"
    },
    val reasons: List<String> = emptyList(),
    val matchedKnownDomain: String? = null,
    val simulationOnly: Boolean = false,
    val simulationReason: String? = null,
)

data class ConnectReviewInfo(
    val origin: String,
    val host: String,
    val domainLabel: DomainRiskLabel = DomainRiskLabel.UNKNOWN,
    val walletAddress: String? = null,
    val cluster: SolanaCluster = SolanaCluster.DEVNET,
    val reasons: List<String> = emptyList(),
    val isProcessing: Boolean = false,
    val simulationOnly: Boolean = false,
    val simulationReason: String? = null,
)

data class MessageReviewInfo(
    val origin: String,
    val host: String,
    val domainLabel: DomainRiskLabel = DomainRiskLabel.UNKNOWN,
    val isSignIn: Boolean = false,
    val claimedDomain: String? = null,
    val domainMismatch: Boolean = false,
    val isBlindBinaryPayload: Boolean = false,
    val displayEncoding: String = "utf8",
    val messagePreview: String,
    val statement: String? = null,
    val uri: String? = null,
    val nonce: String? = null,
    val issuedAt: String? = null,
    val warnings: List<String> = emptyList(),
    val cluster: SolanaCluster = SolanaCluster.DEVNET,
    val isProcessing: Boolean = false,
    val simulationOnly: Boolean = false,
    val simulationReason: String? = null,
)

data class TokenIdentityMismatchInfo(
    val claimedSymbol: String,
    val claimedName: String? = null,
    val expectedMint: String,
    val receivedMint: String,
    val poolLiquidityUsd: Double? = null,
    val poolAgeDays: Double? = null,
    val reasons: List<String> = emptyList(),
)

data class AddressPoisoningInfo(
    val suspiciousAddress: String,
    val matchedKnownAddress: String,
    val matchedPrefixChars: Int = 4,
    val matchedSuffixChars: Int = 4,
    val detail: String,
)

data class EconomicImpactLine(
    val symbol: String,
    val amountUi: String,
    val usdValue: Double? = null,
    val mint: String? = null,
    val isOutgoing: Boolean = true,
)

data class TransactionImpactInfo(
    val origin: String,
    val host: String,
    val domainLabel: DomainRiskLabel = DomainRiskLabel.UNKNOWN,
    val cluster: SolanaCluster = SolanaCluster.DEVNET,
    val title: String = "Review transaction",
    val isBatch: Boolean = false,
    val transactionCount: Int = 1,
    val sendItems: List<EconomicImpactLine> = emptyList(),
    val receiveItems: List<EconomicImpactLine> = emptyList(),
    val estimatedValueChangeUsd: Double? = null,
    val estimatedValueChangeLabel: String? = null,
    val balanceExposedUsd: Double? = null,
    val exposureScopeLabel: String? = null,
    val exposureTokenSymbol: String? = null,
    val delegateAddress: String? = null,
    val poolLiquidityUsd: Double? = null,
    val priceImpactPct: Double? = null,
    val lowLiquidityWarning: Boolean = false,
    val highPriceImpactWarning: Boolean = false,
    val tokenMismatch: TokenIdentityMismatchInfo? = null,
    val addressPoisoning: AddressPoisoningInfo? = null,
    val permissionChanges: List<PermissionItem> = emptyList(),
    val existingTokenPermissions: List<PermissionItem> = emptyList(),
    val warnings: List<String> = emptyList(),
    val technicalDetailsLines: List<String> = emptyList(),
    val attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    val dataTier: String? = null,
    val isProcessing: Boolean = false,
    val simulationOnly: Boolean = false,
    val simulationReason: String? = null,
)

// -----------------------------------------------------------------------------
// Honest Single-Line Domain Badge & Simulation Banner
// -----------------------------------------------------------------------------

@Composable
fun DomainStatusBadge(
    label: DomainRiskLabel,
    modifier: Modifier = Modifier,
) {
    val (fg, bg, icon) = when (label) {
        DomainRiskLabel.KNOWN_DOMAIN -> Triple(
            SunlitPalette.Action,
            SunlitPalette.ActionSoft,
            Icons.Rounded.Public,
        )
        DomainRiskLabel.UNKNOWN -> Triple(
            SunlitPalette.TextPrimary,
            SunlitPalette.SurfaceSubtle,
            Icons.Rounded.Info,
        )
        DomainRiskLabel.SUSPICIOUS -> Triple(
            SunlitPalette.Warning,
            SunlitPalette.WarningSoft,
            Icons.Rounded.WarningAmber,
        )
        DomainRiskLabel.BLOCKLISTED -> Triple(
            SunlitPalette.Critical,
            SunlitPalette.CriticalSoft,
            Icons.Rounded.Block,
        )
    }
    SunlitPillBadge(
        text = label.displayLabel,
        textColor = fg,
        containerColor = bg,
        borderColor = if (label == DomainRiskLabel.UNKNOWN) SunlitPalette.BorderStrong else fg.copy(alpha = 0.30f),
        icon = icon,
        modifier = modifier,
    )
}

@Composable
fun SimulationLockBanner(
    reason: String? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = SunlitPalette.ActionSoft,
        border = BorderStroke(1.dp, SunlitPalette.Action.copy(alpha = 0.30f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = SunlitPalette.Action,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "Simulation · Signing disabled",
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = SunlitPalette.Action,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!reason.isNullOrBlank()) {
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 1. SuspiciousWebsiteSheet (SUSPICIOUS / BLOCKLISTED)
// -----------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuspiciousWebsiteSheet(
    info: SuspiciousWebsiteInfo,
    onGoBack: () -> Unit,
    onProceedAnyway: (() -> Unit)? = null,
    onDismiss: () -> Unit = onGoBack,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isBlocklisted = info.domainLabel == DomainRiskLabel.BLOCKLISTED
    val accent = if (isBlocklisted) SunlitPalette.Critical else SunlitPalette.Warning
    val accentSoft = if (isBlocklisted) SunlitPalette.CriticalSoft else SunlitPalette.WarningSoft
    var detailsExpanded by remember(info.url, info.host) { mutableStateOf(false) }

    val latestOnGoBack by rememberUpdatedState(onGoBack)
    val latestOnProceedAnyway by rememberUpdatedState(onProceedAnyway)
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    var actionDispatched by remember(info.url, info.host, info.domainLabel) { mutableStateOf(false) }
    var hasEverShown by remember { mutableStateOf(false) }

    val dispatchOnce: (() -> Unit) -> Unit = { action ->
        if (!actionDispatched) {
            actionDispatched = true
            action()
        }
    }

    LaunchedEffect(sheetState.isVisible) {
        if (sheetState.isVisible) {
            hasEverShown = true
        }
    }

    LaunchedEffect(info.url, info.host, info.domainLabel) {
        actionDispatched = false
        if (hasEverShown && !sheetState.isVisible && sheetState.currentValue == SheetValue.Hidden) {
            runCatching { sheetState.show() }
        }
    }

    LaunchedEffect(actionDispatched) {
        if (actionDispatched) {
            delay(600L)
            actionDispatched = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = { dispatchOnce { latestOnDismiss() } },
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
        properties = ModalBottomSheetProperties(
            securePolicy = SecureFlagPolicy.Inherit,
            shouldDismissOnBackPress = true,
            shouldDismissOnClickOutside = true,
        ),
        containerColor = SunlitPalette.Surface,
        scrimColor = Color(0x66111827),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                width = 36.dp,
                height = 4.dp,
                color = SunlitPalette.BorderStrong,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (isBlocklisted) Icons.Rounded.ErrorOutline else Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = info.headline,
                        style = MaterialTheme.typography.titleLarge.copy(color = SunlitPalette.TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DomainStatusBadge(label = info.domainLabel)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (info.simulationOnly) {
                    SimulationLockBanner(reason = info.simulationReason)
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accentSoft,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Website host",
                            style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                        )
                        Text(
                            text = info.host,
                            style = SunlitMonoStyle.copy(
                                color = SunlitPalette.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                        if (!info.matchedKnownDomain.isNullOrBlank()) {
                            Text(
                                text = "Similar to known domain: ${info.matchedKnownDomain}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = accent,
                                    fontWeight = FontWeight.Medium,
                                ),
                            )
                        }
                    }
                }

                if (info.reasons.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SunlitPalette.SurfaceSubtle,
                        border = BorderStroke(1.dp, SunlitPalette.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Why this site was flagged",
                                style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                            )
                            info.reasons.forEach { reason ->
                                Text(
                                    text = "• $reason",
                                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                                )
                            }
                        }
                    }
                }

                ExpandableTechnicalDetailsSection(
                    expanded = detailsExpanded,
                    onToggle = { detailsExpanded = !detailsExpanded },
                ) {
                    SheetKeyValueRow("Host", info.host)
                    SheetKeyValueRow("Classification", info.domainLabel.displayLabel)
                    if (info.url.isNotBlank()) {
                        Text(
                            text = "URL",
                            style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                        )
                        Text(
                            text = info.url,
                            style = SunlitMonoStyle.copy(color = SunlitPalette.TextPrimary),
                        )
                    }
                }
            }

            // Primary action: Go back (always high contrast white on Critical or Action)
            Button(
                onClick = { dispatchOnce { latestOnGoBack() } },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 13.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isBlocklisted) SunlitPalette.Critical else SunlitPalette.Action,
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    text = "Go back",
                    style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                    maxLines = 1,
                    softWrap = false,
                )
            }

            // Never allow proceeding in simulationOnly mode; keep secondary action muted for non-blocklisted live browsing
            if (!info.simulationOnly && !isBlocklisted && onProceedAnyway != null) {
                OutlinedButton(
                    onClick = { dispatchOnce { latestOnProceedAnyway?.invoke() } },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                ) {
                    Text(
                        text = "Continue anyway",
                        style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 2. ConnectReviewSheet
// -----------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectReviewSheet(
    info: ConnectReviewInfo,
    onReject: () -> Unit,
    onApprove: () -> Unit,
) {
    val latestIsProcessing by rememberUpdatedState(info.isProcessing)
    val latestOnReject by rememberUpdatedState(onReject)
    val latestOnApprove by rememberUpdatedState(onApprove)
    var actionInFlight by remember(info.origin, info.host) { mutableStateOf(false) }
    var wasProcessing by remember(info.origin, info.host) { mutableStateOf(false) }
    var hasEverShown by remember { mutableStateOf(false) }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !(target == SheetValue.Hidden && (latestIsProcessing || actionInFlight)) },
    )
    val isRiskyDomain = info.domainLabel == DomainRiskLabel.SUSPICIOUS ||
        info.domainLabel == DomainRiskLabel.BLOCKLISTED
    var detailsExpanded by remember(info.origin, info.host) { mutableStateOf(false) }

    val dispatchDecisionOnce: (() -> Unit) -> Unit = { action ->
        if (!latestIsProcessing && !actionInFlight) {
            actionInFlight = true
            action()
        }
    }

    LaunchedEffect(sheetState.isVisible) {
        if (sheetState.isVisible) {
            hasEverShown = true
        }
    }

    LaunchedEffect(info.isProcessing) {
        if (info.isProcessing) {
            wasProcessing = true
        } else if (wasProcessing) {
            wasProcessing = false
            actionInFlight = false
        }
    }

    LaunchedEffect(actionInFlight, info.isProcessing) {
        if (actionInFlight && !info.isProcessing) {
            delay(500L)
            actionInFlight = false
        }
    }

    LaunchedEffect(info.origin, info.host) {
        actionInFlight = false
        if (hasEverShown && !sheetState.isVisible && sheetState.currentValue == SheetValue.Hidden) {
            runCatching { sheetState.show() }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (!latestIsProcessing) {
                dispatchDecisionOnce { latestOnReject() }
            }
        },
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
        properties = ModalBottomSheetProperties(
            securePolicy = SecureFlagPolicy.Inherit,
            shouldDismissOnBackPress = !info.isProcessing,
            shouldDismissOnClickOutside = !info.isProcessing,
        ),
        containerColor = SunlitPalette.Surface,
        scrimColor = Color(0x66111827),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                width = 36.dp,
                height = 4.dp,
                color = SunlitPalette.BorderStrong,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AccountBalanceWallet,
                        contentDescription = null,
                        tint = if (isRiskyDomain) SunlitPalette.Critical else SunlitPalette.Action,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "Connect wallet",
                        style = MaterialTheme.typography.titleLarge.copy(color = SunlitPalette.TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ClusterBadge(cluster = info.cluster)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (info.simulationOnly) {
                    SimulationLockBanner(reason = info.simulationReason)
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isRiskyDomain) SunlitPalette.CriticalSoft else SunlitPalette.SurfaceSubtle,
                    border = BorderStroke(
                        1.dp,
                        if (isRiskyDomain) SunlitPalette.Critical.copy(alpha = 0.30f) else SunlitPalette.Border,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = info.host,
                                style = MaterialTheme.typography.titleMedium.copy(color = SunlitPalette.TextPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                            )
                            DomainStatusBadge(label = info.domainLabel)
                        }
                        if (!info.walletAddress.isNullOrBlank()) {
                            HorizontalDivider(color = SunlitPalette.Border)
                            CopyableAddressRow(label = "Wallet", address = info.walletAddress)
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SunlitPalette.SurfaceSubtle,
                    border = BorderStroke(1.dp, SunlitPalette.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Permissions requested",
                            style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                        )
                        Text(
                            text = "• View your public wallet address and active Solana network.",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                        )
                        Text(
                            text = "• Sites cannot sign messages or move funds without a separate approval.",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                        )
                    }
                }

                if (info.reasons.isNotEmpty()) {
                    ReasonsWarningCard(
                        title = "Review notes",
                        reasons = info.reasons,
                        critical = isRiskyDomain,
                    )
                }

                ExpandableTechnicalDetailsSection(
                    expanded = detailsExpanded,
                    onToggle = { detailsExpanded = !detailsExpanded },
                ) {
                    SheetKeyValueRow("Origin", info.origin)
                    SheetKeyValueRow(
                        "Network",
                        if (info.cluster == SolanaCluster.DEVNET) "DEVNET" else "MAINNET",
                    )
                }
            }

            SheetDecisionActionBar(
                simulationOnly = info.simulationOnly,
                isProcessing = info.isProcessing,
                approveLabel = "Connect wallet",
                onReject = { dispatchDecisionOnce { latestOnReject() } },
                onApprove = { dispatchDecisionOnce { latestOnApprove() } },
            )
        }
    }
}

// -----------------------------------------------------------------------------
// 3. MessageReviewSheet (signMessage & SIWS signIn)
// -----------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageReviewSheet(
    info: MessageReviewInfo,
    onReject: () -> Unit,
    onApprove: () -> Unit,
) {
    val latestIsProcessing by rememberUpdatedState(info.isProcessing)
    val latestOnReject by rememberUpdatedState(onReject)
    val latestOnApprove by rememberUpdatedState(onApprove)
    var actionInFlight by remember(info.origin, info.messagePreview) { mutableStateOf(false) }
    var wasProcessing by remember(info.origin, info.messagePreview) { mutableStateOf(false) }
    var hasEverShown by remember { mutableStateOf(false) }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !(target == SheetValue.Hidden && (latestIsProcessing || actionInFlight)) },
    )
    val hasHighRisk = info.domainMismatch || info.isBlindBinaryPayload ||
        info.domainLabel == DomainRiskLabel.BLOCKLISTED
    var detailsExpanded by remember(info.origin, info.messagePreview) { mutableStateOf(false) }

    val dispatchDecisionOnce: (() -> Unit) -> Unit = { action ->
        if (!latestIsProcessing && !actionInFlight) {
            actionInFlight = true
            action()
        }
    }

    LaunchedEffect(sheetState.isVisible) {
        if (sheetState.isVisible) {
            hasEverShown = true
        }
    }

    LaunchedEffect(info.isProcessing) {
        if (info.isProcessing) {
            wasProcessing = true
        } else if (wasProcessing) {
            wasProcessing = false
            actionInFlight = false
        }
    }

    LaunchedEffect(actionInFlight, info.isProcessing) {
        if (actionInFlight && !info.isProcessing) {
            delay(500L)
            actionInFlight = false
        }
    }

    LaunchedEffect(info.origin, info.messagePreview) {
        actionInFlight = false
        if (hasEverShown && !sheetState.isVisible && sheetState.currentValue == SheetValue.Hidden) {
            runCatching { sheetState.show() }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (!latestIsProcessing) {
                dispatchDecisionOnce { latestOnReject() }
            }
        },
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
        properties = ModalBottomSheetProperties(
            securePolicy = SecureFlagPolicy.Inherit,
            shouldDismissOnBackPress = !info.isProcessing,
            shouldDismissOnClickOutside = !info.isProcessing,
        ),
        containerColor = SunlitPalette.Surface,
        scrimColor = Color(0x66111827),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                width = 36.dp,
                height = 4.dp,
                color = SunlitPalette.BorderStrong,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (info.isSignIn) "Sign-in request" else "Review message",
                    style = MaterialTheme.typography.titleLarge.copy(color = SunlitPalette.TextPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                ClusterBadge(cluster = info.cluster)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (info.simulationOnly) {
                    SimulationLockBanner(reason = info.simulationReason)
                }

                // Origin row
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SunlitPalette.SurfaceSubtle,
                    border = BorderStroke(1.dp, SunlitPalette.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                        ) {
                            Text(
                                text = "Requesting site",
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Text(
                                text = info.host,
                                style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        DomainStatusBadge(label = info.domainLabel)
                    }
                }

                if (info.domainMismatch) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SunlitPalette.CriticalSoft,
                        border = BorderStroke(1.dp, SunlitPalette.Critical.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = SunlitPalette.Critical,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "Domain mismatch",
                                    style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.Critical),
                                )
                            }
                            Text(
                                text = "Active website (${info.host}) does not match the domain inside this sign-in request (${info.claimedDomain ?: "unknown"}).",
                                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                            )
                        }
                    }
                }

                if (info.isBlindBinaryPayload) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SunlitPalette.CriticalSoft,
                        border = BorderStroke(1.dp, SunlitPalette.Critical.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = SunlitPalette.Critical,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "Unreadable binary payload",
                                    style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.Critical),
                                )
                                Text(
                                    text = "This message is not readable UTF-8 text. Signing opaque bytes can authorize unintended off-chain actions.",
                                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                                )
                            }
                        }
                    }
                }

                // SIWS high-level fields (domain + statement) above fold; technical URI/nonce in expandable section
                if (info.isSignIn && (!info.claimedDomain.isNullOrBlank() || !info.statement.isNullOrBlank())) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SunlitPalette.SurfaceSubtle,
                        border = BorderStroke(1.dp, SunlitPalette.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            info.claimedDomain?.takeIf { it.isNotBlank() }?.let {
                                SheetKeyValueRow("Domain", it)
                            }
                            info.statement?.takeIf { it.isNotBlank() }?.let {
                                SheetKeyValueRow("Statement", it)
                            }
                        }
                    }
                }

                // Message body preview
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SunlitPalette.SurfaceSubtle,
                    border = BorderStroke(1.dp, SunlitPalette.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (info.isBlindBinaryPayload) "Payload (${info.displayEncoding})" else "Message",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Text(
                            text = info.messagePreview,
                            style = if (info.isBlindBinaryPayload) {
                                SunlitMonoStyle.copy(color = SunlitPalette.TextPrimary)
                            } else {
                                MaterialTheme.typography.bodyMedium.copy(color = SunlitPalette.TextPrimary)
                            },
                        )
                    }
                }

                if (info.warnings.isNotEmpty()) {
                    ReasonsWarningCard(
                        title = "Warnings",
                        reasons = info.warnings,
                        critical = hasHighRisk,
                    )
                }

                ExpandableTechnicalDetailsSection(
                    expanded = detailsExpanded,
                    onToggle = { detailsExpanded = !detailsExpanded },
                ) {
                    SheetKeyValueRow("Origin", info.origin)
                    SheetKeyValueRow("Encoding", info.displayEncoding)
                    info.uri?.takeIf { it.isNotBlank() }?.let {
                        SheetKeyValueRow("URI", it)
                    }
                    info.nonce?.takeIf { it.isNotBlank() }?.let {
                        SheetKeyValueRow("Nonce", it)
                    }
                    info.issuedAt?.takeIf { it.isNotBlank() }?.let {
                        SheetKeyValueRow("Issued at", it)
                    }
                }
            }

            SheetDecisionActionBar(
                simulationOnly = info.simulationOnly,
                isProcessing = info.isProcessing,
                approveLabel = if (info.isSignIn) "Sign in" else "Sign message",
                onReject = { dispatchDecisionOnce { latestOnReject() } },
                onApprove = { dispatchDecisionOnce { latestOnApprove() } },
            )
        }
    }
}

// -----------------------------------------------------------------------------
// 4. TokenIdentityMismatchCard (Fake Token Detection — Shared Component)
// -----------------------------------------------------------------------------

@Composable
fun TokenIdentityMismatchCard(
    info: TokenIdentityMismatchInfo,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = SunlitPalette.CriticalSoft,
        border = BorderStroke(1.2.dp, SunlitPalette.Critical.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = SunlitPalette.Critical,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Token identity mismatch",
                        style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.Critical),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                RiskSeverityBadge(severity = RiskSeverity.CRITICAL)
            }

            Text(
                text = "This token uses the symbol ${info.claimedSymbol}, but its mint address does not match canonical ${info.claimedSymbol}.",
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
            )

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = SunlitPalette.Surface,
                border = BorderStroke(1.dp, SunlitPalette.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CopyableAddressRow(label = "Expected mint", address = info.expectedMint)
                    HorizontalDivider(color = SunlitPalette.Border)
                    CopyableAddressRow(label = "Received mint", address = info.receivedMint)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactMetricBox(
                    label = "Liquidity",
                    value = info.poolLiquidityUsd?.let(::formatCompactUsd) ?: "Unavailable",
                    highlight = info.poolLiquidityUsd != null && info.poolLiquidityUsd < 10_000.0,
                    modifier = Modifier.weight(1f),
                )
                CompactMetricBox(
                    label = "Pool age",
                    value = info.poolAgeDays?.let(::formatPoolAgeDays) ?: "Unavailable",
                    highlight = info.poolAgeDays != null && info.poolAgeDays < 7.0,
                    modifier = Modifier.weight(1f),
                )
            }

            if (info.reasons.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    info.reasons.forEach { reason ->
                        Text(
                            text = "• $reason",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                        )
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 5. TransactionImpactSheet (Economic Impact + Hero Demo Card + CoinGecko)
// -----------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionImpactSheet(
    info: TransactionImpactInfo,
    onReject: () -> Unit,
    onApprove: () -> Unit,
    onViewDetails: (() -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val latestIsProcessing by rememberUpdatedState(info.isProcessing)
    val latestOnReject by rememberUpdatedState(onReject)
    val latestOnApprove by rememberUpdatedState(onApprove)
    var actionInFlight by remember(info.origin, info.title, info.transactionCount) { mutableStateOf(false) }
    var wasProcessing by remember(info.origin, info.title, info.transactionCount) { mutableStateOf(false) }
    var hasEverShown by remember { mutableStateOf(false) }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !(target == SheetValue.Hidden && (latestIsProcessing || actionInFlight)) },
    )
    val uriHandler = LocalUriHandler.current
    var detailsExpanded by remember(info.origin, info.title) { mutableStateOf(false) }

    val dispatchDecisionOnce: (() -> Unit) -> Unit = { action ->
        if (!latestIsProcessing && !actionInFlight) {
            actionInFlight = true
            action()
        }
    }

    LaunchedEffect(sheetState.isVisible) {
        if (sheetState.isVisible) {
            hasEverShown = true
        }
    }

    LaunchedEffect(info.isProcessing) {
        if (info.isProcessing) {
            wasProcessing = true
        } else if (wasProcessing) {
            wasProcessing = false
            actionInFlight = false
        }
    }

    LaunchedEffect(actionInFlight, info.isProcessing) {
        if (actionInFlight && !info.isProcessing) {
            delay(500L)
            actionInFlight = false
        }
    }

    LaunchedEffect(info.origin, info.title, info.transactionCount) {
        actionInFlight = false
        if (hasEverShown && !sheetState.isVisible && sheetState.currentValue == SheetValue.Hidden) {
            runCatching { sheetState.show() }
        }
    }

    val handleViewDetails = {
        if (onViewDetails != null) {
            onViewDetails()
        } else {
            detailsExpanded = !detailsExpanded
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (!latestIsProcessing) {
                dispatchDecisionOnce { latestOnReject() }
            }
        },
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
        properties = ModalBottomSheetProperties(
            securePolicy = SecureFlagPolicy.Inherit,
            shouldDismissOnBackPress = !info.isProcessing,
            shouldDismissOnClickOutside = !info.isProcessing,
        ),
        containerColor = SunlitPalette.Surface,
        scrimColor = Color(0x66111827),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                width = 36.dp,
                height = 4.dp,
                color = SunlitPalette.BorderStrong,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header: Title + single-line ClusterBadge; host + DomainStatusBadge on second row so badges never wrap
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (info.isBatch && info.transactionCount > 1) {
                            "${info.title} (${info.transactionCount})"
                        } else {
                            info.title
                        },
                        style = MaterialTheme.typography.titleLarge.copy(color = SunlitPalette.TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                    )
                    ClusterBadge(cluster = info.cluster)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = info.host,
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                    )
                    DomainStatusBadge(label = info.domainLabel)
                }
            }

            // Scrollable Review Content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Hero Exposure Card (e.g., Simulation · Signing disabled + $4,820.00 Balance exposed + Unlimited)
                if (info.balanceExposedUsd != null || !info.exposureScopeLabel.isNullOrBlank()) {
                    HeroExposureCard(
                        info = info,
                        onViewDetails = handleViewDetails,
                    )
                } else if (info.simulationOnly) {
                    SimulationLockBanner(reason = info.simulationReason)
                }

                // Fake Token Identity Mismatch Card
                info.tokenMismatch?.let { mismatch ->
                    TokenIdentityMismatchCard(info = mismatch)
                }

                // Address Poisoning Warning Card
                info.addressPoisoning?.let { poisoning ->
                    AddressPoisoningCard(info = poisoning)
                }

                // Economic Impact Card (You send / You receive / Estimated value change / Pool liquidity / Price impact)
                EconomicImpactSummaryCard(
                    info = info,
                    onOpenCoinGecko = {
                        val targetUrl = info.attribution.url.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_URL }
                        if (onOpenUrl != null) {
                            onOpenUrl(targetUrl)
                        } else {
                            runCatching { uriHandler.openUri(targetUrl) }
                        }
                    },
                    onOpenUrl = onOpenUrl,
                )

                // Permission Changes in this transaction (strictly split from existing mint permissions)
                if (info.permissionChanges.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Changes in this transaction",
                            style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                        )
                        info.permissionChanges.forEach { item ->
                            PermissionItemCard(item = item)
                        }
                    }
                }

                // Existing Token-2022 / Mint Permissions
                if (info.existingTokenPermissions.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Existing token permissions",
                            style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                        )
                        info.existingTokenPermissions.forEach { item ->
                            PermissionItemCard(item = item)
                        }
                    }
                }

                if (info.warnings.isNotEmpty()) {
                    ReasonsWarningCard(
                        title = "Review notes",
                        reasons = info.warnings,
                        critical = info.balanceExposedUsd != null || info.tokenMismatch != null,
                    )
                }

                // Expandable technical details row
                ExpandableTechnicalDetailsSection(
                    expanded = detailsExpanded,
                    onToggle = handleViewDetails,
                ) {
                    SheetKeyValueRow("Origin", info.origin)
                    SheetKeyValueRow("Transactions", info.transactionCount.toString())
                    info.technicalDetailsLines.forEach { line ->
                        Text(
                            text = "• $line",
                            style = SunlitMonoStyle.copy(color = SunlitPalette.TextPrimary),
                        )
                    }
                }
            }

            // Sticky Decision Bar — NEVER renders or enables Approve when simulationOnly == true
            if (info.simulationOnly) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { dispatchDecisionOnce { latestOnReject() } },
                        modifier = Modifier.weight(1.25f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SunlitPalette.Critical,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Block,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Reject",
                            style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    OutlinedButton(
                        onClick = handleViewDetails,
                        modifier = Modifier.weight(1.1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                    ) {
                        Text(
                            text = "Technical details",
                            style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                SheetDecisionActionBar(
                    simulationOnly = false,
                    isProcessing = info.isProcessing,
                    approveLabel = "Approve",
                    onReject = { dispatchDecisionOnce { latestOnReject() } },
                    onApprove = { dispatchDecisionOnce { latestOnApprove() } },
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Hero Exposure Card & Economic Impact Sub-Components
// -----------------------------------------------------------------------------

@Composable
private fun HeroExposureCard(
    info: TransactionImpactInfo,
    onViewDetails: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SunlitPalette.CriticalSoft,
        border = BorderStroke(1.2.dp, SunlitPalette.Critical.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (info.simulationOnly) {
                    SunlitPillBadge(
                        text = "Simulation · Signing disabled",
                        textColor = SunlitPalette.Action,
                        containerColor = SunlitPalette.ActionSoft,
                        icon = Icons.Rounded.Lock,
                    )
                } else {
                    SunlitPillBadge(
                        text = "Permission exposure",
                        textColor = SunlitPalette.Critical,
                        containerColor = SunlitPalette.Surface,
                        icon = Icons.Rounded.Security,
                    )
                }

                info.exposureScopeLabel?.takeIf { it.isNotBlank() }?.let { scope ->
                    SunlitPillBadge(
                        text = scope,
                        textColor = SunlitPalette.Critical,
                        containerColor = SunlitPalette.Surface,
                        borderColor = SunlitPalette.Critical.copy(alpha = 0.40f),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = info.balanceExposedUsd?.let(::formatUsdPrice) ?: "Price unavailable",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        color = if (info.balanceExposedUsd != null) {
                            SunlitPalette.Critical
                        } else {
                            SunlitPalette.Warning
                        },
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = buildString {
                        append("Balance exposed")
                        if (!info.exposureTokenSymbol.isNullOrBlank()) {
                            append(" (${info.exposureTokenSymbol})")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = SunlitPalette.TextPrimary,
                        fontWeight = FontWeight.Medium,
                    ),
                )
            }

            info.delegateAddress?.takeIf { it.isNotBlank() }?.let { delegate ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SunlitPalette.Surface,
                    border = BorderStroke(1.dp, SunlitPalette.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    BoxRowPadding {
                        CopyableAddressRow(label = "Delegate", address = delegate)
                    }
                }
            }

            if (!info.simulationReason.isNullOrBlank() && info.simulationOnly) {
                Text(
                    text = info.simulationReason,
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                )
            }

            Text(
                text = "Technical details ›",
                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.Action),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onViewDetails)
                    .padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun BoxRowPadding(content: @Composable () -> Unit) {
    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
        content()
    }
}

@Composable
private fun EconomicImpactSummaryCard(
    info: TransactionImpactInfo,
    onOpenCoinGecko: () -> Unit,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SunlitPalette.SurfaceSubtle,
        border = BorderStroke(1.dp, SunlitPalette.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // You send
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "You send",
                    style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                )
                if (info.sendItems.isEmpty()) {
                    Text(
                        text = "None",
                        style = MaterialTheme.typography.bodyMedium.copy(color = SunlitPalette.TextSecondary),
                    )
                } else {
                    info.sendItems.forEach { item ->
                        ImpactLineRow(item = item)
                    }
                }
            }

            HorizontalDivider(color = SunlitPalette.Border)

            // You receive
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "You receive",
                    style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                )
                if (info.receiveItems.isEmpty()) {
                    Text(
                        text = "None",
                        style = MaterialTheme.typography.bodyMedium.copy(color = SunlitPalette.TextSecondary),
                    )
                } else {
                    info.receiveItems.forEach { item ->
                        ImpactLineRow(item = item)
                    }
                }
            }

            HorizontalDivider(color = SunlitPalette.Border)

            // Estimated value change (never fabricates $0.00 when price is missing)
            val valueChangeDisplay = when {
                !info.estimatedValueChangeLabel.isNullOrBlank() -> info.estimatedValueChangeLabel
                info.estimatedValueChangeUsd != null -> {
                    val sign = if (info.estimatedValueChangeUsd >= 0.0) "+" else "-"
                    "$sign${formatUsdPrice(kotlin.math.abs(info.estimatedValueChangeUsd))}"
                }
                else -> "Price unavailable"
            }
            val valueChangeColor = when {
                info.estimatedValueChangeUsd == null && info.estimatedValueChangeLabel.isNullOrBlank() ->
                    SunlitPalette.Warning
                (info.estimatedValueChangeUsd ?: 0.0) < 0.0 -> SunlitPalette.Critical
                (info.estimatedValueChangeUsd ?: 0.0) > 0.0 -> SunlitPalette.Positive
                else -> SunlitPalette.TextPrimary
            }
            SheetKeyValueRow(
                label = "Estimated value change",
                value = valueChangeDisplay,
                valueColor = valueChangeColor,
            )

            // Pool liquidity
            SheetKeyValueRow(
                label = "Pool liquidity",
                value = info.poolLiquidityUsd?.let(::formatCompactUsd) ?: "Unavailable",
                valueColor = when {
                    info.lowLiquidityWarning -> SunlitPalette.Warning
                    info.poolLiquidityUsd == null -> SunlitPalette.TextSecondary
                    else -> SunlitPalette.TextPrimary
                },
            )

            // Price impact
            SheetKeyValueRow(
                label = "Price impact",
                value = info.priceImpactPct?.let { String.format(Locale.US, "%.2f%%", it) } ?: "Unavailable",
                valueColor = when {
                    info.highPriceImpactWarning -> SunlitPalette.Critical
                    info.priceImpactPct == null -> SunlitPalette.TextSecondary
                    else -> SunlitPalette.TextPrimary
                },
            )

            HorizontalDivider(color = SunlitPalette.Border)

            // Clickable CoinGecko attribution
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onOpenCoinGecko)
                        .padding(vertical = 2.dp),
                ) {
                    Text(
                        text = "Data by CoinGecko",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = SunlitPalette.Action,
                            textDecoration = TextDecoration.Underline,
                        ),
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Open CoinGecko",
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(12.dp),
                    )
                }

                CoinGeckoAttributionBadge(
                    attribution = info.attribution,
                    dataTier = info.dataTier,
                    onOpenUrl = onOpenUrl,
                )
            }
        }
    }
}

@Composable
private fun ImpactLineRow(item: EconomicImpactLine) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${item.amountUi} ${item.symbol}",
            style = MaterialTheme.typography.titleMedium.copy(
                color = if (item.isOutgoing) SunlitPalette.TextPrimary else SunlitPalette.Positive,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
        )
        Text(
            text = item.usdValue?.let { "≈ ${formatUsdPrice(it)}" } ?: "Price unavailable",
            style = MaterialTheme.typography.bodySmall.copy(
                color = if (item.usdValue != null) SunlitPalette.TextSecondary else SunlitPalette.Warning,
                fontWeight = if (item.usdValue == null) FontWeight.Medium else FontWeight.Normal,
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun AddressPoisoningCard(info: AddressPoisoningInfo) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SunlitPalette.WarningSoft,
        border = BorderStroke(1.dp, SunlitPalette.Warning.copy(alpha = 0.40f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.GppMaybe,
                    contentDescription = null,
                    tint = SunlitPalette.Warning,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Possible lookalike address",
                    style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.Warning),
                )
            }
            Text(
                text = info.detail,
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = SunlitPalette.Surface,
                border = BorderStroke(1.dp, SunlitPalette.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CopyableAddressRow(label = "Recipient", address = info.suspiciousAddress)
                    HorizontalDivider(color = SunlitPalette.Border)
                    CopyableAddressRow(label = "Prior address", address = info.matchedKnownAddress)
                }
            }
        }
    }
}

@Composable
private fun ReasonsWarningCard(
    title: String,
    reasons: List<String>,
    critical: Boolean,
) {
    val accent = if (critical) SunlitPalette.Critical else SunlitPalette.Warning
    val bg = if (critical) SunlitPalette.CriticalSoft else SunlitPalette.WarningSoft
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(color = accent),
            )
            reasons.forEach { reason ->
                Text(
                    text = "• $reason",
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                )
            }
        }
    }
}

@Composable
private fun CompactMetricBox(
    label: String,
    value: String,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (highlight) SunlitPalette.WarningSoft else SunlitPalette.Surface,
        border = BorderStroke(
            1.dp,
            if (highlight) SunlitPalette.Warning.copy(alpha = 0.35f) else SunlitPalette.Border,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    color = if (highlight) SunlitPalette.Warning else SunlitPalette.TextPrimary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SheetKeyValueRow(
    label: String,
    value: String,
    valueColor: Color = SunlitPalette.TextPrimary,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
            modifier = Modifier.padding(end = 10.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                color = valueColor,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ExpandableTechnicalDetailsSection(
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SunlitPalette.SurfaceSubtle,
        border = BorderStroke(1.dp, SunlitPalette.Border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Technical details",
                        style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.Action),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = SunlitPalette.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(color = SunlitPalette.Border)
                    content()
                }
            }
        }
    }
}

/**
 * Shared bottom decision bar for browser review sheets.
 * HARD LOCK: When [simulationOnly] is true, NEVER renders or enables an Approve / Sign / Connect button.
 */
@Composable
private fun SheetDecisionActionBar(
    simulationOnly: Boolean,
    isProcessing: Boolean,
    approveLabel: String,
    onReject: () -> Unit,
    onApprove: () -> Unit,
) {
    if (simulationOnly) {
        Button(
            onClick = onReject,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(vertical = 13.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = SunlitPalette.Critical,
                contentColor = Color.White,
            ),
        ) {
            Icon(
                imageVector = Icons.Rounded.Block,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(17.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Reject",
                style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                maxLines = 1,
                softWrap = false,
            )
        }
        return
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = onReject,
            enabled = !isProcessing,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(vertical = 13.dp),
            border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
        ) {
            Text(
                text = "Reject",
                style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                maxLines = 1,
                softWrap = false,
            )
        }

        Button(
            onClick = onApprove,
            enabled = !isProcessing,
            modifier = Modifier.weight(1.35f),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(vertical = 13.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = SunlitPalette.Action,
                contentColor = Color.White,
                disabledContainerColor = SunlitPalette.Border,
                disabledContentColor = SunlitPalette.TextSecondary,
            ),
        ) {
            if (isProcessing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = SunlitPalette.TextSecondary,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Waiting for wallet",
                    style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextSecondary),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = approveLabel,
                    style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
