package app.gatolana.mobile.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.CoinGeckoAttributionFooter
import app.gatolana.mobile.ui.components.CopyableAddressRow
import app.gatolana.mobile.ui.components.SubmissionStateBadge
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitPillBadge
import app.gatolana.mobile.ui.components.SunlitSectionHeader
import app.gatolana.mobile.ui.components.openExternalUrlSafely
import app.gatolana.mobile.ui.components.solanaExplorerAddressUrl
import app.gatolana.mobile.ui.components.solanaExplorerTxUrl
import app.gatolana.mobile.ui.theme.SunlitPalette

/**
 * Pure UI state contracts for [ConfirmationHistoryScreen].
 * Depends solely on frozen [app.gatolana.mobile.data.Models] contracts.
 */
data class ActiveSubmissionStatus(
    val submissionState: SubmissionState = SubmissionState.IDLE,
    val title: String? = null,
    val actionLabel: String? = null,
    val cluster: SolanaCluster = SolanaCluster.DEVNET,
    val signature: String? = null,
    val proposalPda: String? = null,
    val multisigPda: String? = null,
    val confirmedReceivedUi: String? = null,
    val errorMessage: String? = null,
    val explorerUrl: String? = null,
) {
    fun resolvedExplorerUrl(): String? {
        if (!explorerUrl.isNullOrBlank()) return explorerUrl
        return when {
            !signature.isNullOrBlank() -> solanaExplorerTxUrl(signature, cluster)
            !proposalPda.isNullOrBlank() -> solanaExplorerAddressUrl(proposalPda, cluster)
            !multisigPda.isNullOrBlank() -> solanaExplorerAddressUrl(multisigPda, cluster)
            else -> null
        }
    }
}

data class ReviewHistoryItem(
    val id: String,
    val timestampLabel: String,
    val cluster: SolanaCluster,
    val title: String,
    val subtitle: String,
    val actionTaken: String,
    val multisigPda: String? = null,
    val proposalPda: String? = null,
    val transactionIndex: String? = null,
    val mint: String? = null,
    val signature: String? = null,
    val submissionState: SubmissionState = SubmissionState.IDLE,
    val verifiedLocallyOnDevice: Boolean = false,
    val confirmedReceivedUi: String? = null,
    val errorMessage: String? = null,
    val explorerUrl: String? = null,
) {
    fun resolvedExplorerUrl(): String? {
        if (!explorerUrl.isNullOrBlank()) return explorerUrl
        return when {
            !signature.isNullOrBlank() -> solanaExplorerTxUrl(signature, cluster)
            !proposalPda.isNullOrBlank() -> solanaExplorerAddressUrl(proposalPda, cluster)
            !mint.isNullOrBlank() -> solanaExplorerAddressUrl(mint, cluster)
            !multisigPda.isNullOrBlank() -> solanaExplorerAddressUrl(multisigPda, cluster)
            else -> null
        }
    }
}

data class ConfirmationHistoryUiState(
    val activeSubmission: ActiveSubmissionStatus? = null,
    val historyItems: List<ReviewHistoryItem> = emptyList(),
    val attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    val dataTier: String? = null,
)

private enum class HistoryClusterFilter(val label: String) {
    ALL("All"),
    DEVNET("Devnet"),
    MAINNET("Mainnet"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmationHistoryScreen(
    state: ConfirmationHistoryUiState,
    onBack: () -> Unit,
    onSelectHistoryItem: (ReviewHistoryItem) -> Unit = {},
    onRetrySubmission: (() -> Unit)? = null,
    onClearHistory: (() -> Unit)? = null,
    onOpenExplorerUrl: ((String) -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
    showBackButton: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var selectedFilter by rememberSaveable { mutableStateOf(HistoryClusterFilter.ALL) }

    val filteredHistory = state.historyItems.filter { item ->
        when (selectedFilter) {
            HistoryClusterFilter.ALL -> true
            HistoryClusterFilter.DEVNET -> item.cluster == SolanaCluster.DEVNET
            HistoryClusterFilter.MAINNET -> item.cluster == SolanaCluster.MAINNET_BETA
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = SunlitPalette.Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "History",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = SunlitPalette.TextPrimary,
                            )
                        }
                    }
                },
                actions = {
                    if (onClearHistory != null && state.historyItems.isNotEmpty()) {
                        TextButton(onClick = onClearHistory) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Clear history",
                                tint = SunlitPalette.TextSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Clear",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = SunlitPalette.TextSecondary,
                                ),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SunlitPalette.Surface,
                    titleContentColor = SunlitPalette.TextPrimary,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Live SubmissionState Card
            state.activeSubmission?.let { active ->
                LiveSubmissionCard(
                    active = active,
                    onRetrySubmission = onRetrySubmission,
                    onOpenExplorer = { url ->
                        openExternalUrlSafely(
                            context = context,
                            uriHandler = uriHandler,
                            url = url,
                            customHandler = onOpenExplorerUrl ?: onOpenUrl,
                        )
                    },
                )
            }

            // 2. Recent Locally Persisted Review & Decision History
            SunlitCard {
                SunlitSectionHeader(
                    title = "Activity",
                    subtitle = "${state.historyItems.size} item(s) stored locally",
                    icon = Icons.Rounded.History,
                    iconTint = SunlitPalette.Action,
                )

                // Cluster filter chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HistoryClusterFilter.entries.forEach { filter ->
                        val active = filter == selectedFilter
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) SunlitPalette.ActionSoft else SunlitPalette.SurfaceSubtle,
                            border = BorderStroke(
                                1.dp,
                                if (active) SunlitPalette.Action else SunlitPalette.Border,
                            ),
                            modifier = Modifier.clickable { selectedFilter = filter },
                        ) {
                            Text(
                                text = filter.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = if (active) SunlitPalette.Action else SunlitPalette.TextSecondary,
                                ),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                if (filteredHistory.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SunlitPalette.SurfaceSubtle,
                        border = BorderStroke(1.dp, SunlitPalette.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "No activity yet",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "Reviewed transactions and token checks appear here.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                } else {
                    filteredHistory.forEachIndexed { idx, item ->
                        if (idx > 0) {
                            HorizontalDivider(color = SunlitPalette.Border)
                        }
                        HistoryEntryRowCard(
                            item = item,
                            onSelect = { onSelectHistoryItem(item) },
                            onOpenExplorer = { url ->
                                openExternalUrlSafely(
                                    context = context,
                                    uriHandler = uriHandler,
                                    url = url,
                                    customHandler = onOpenExplorerUrl ?: onOpenUrl,
                                )
                            },
                        )
                    }
                }
            }

            // 3. Clean CoinGecko Attribution Footer
            CoinGeckoAttributionFooter(
                attribution = state.attribution,
                dataTier = state.dataTier,
                onOpenUrl = onOpenUrl ?: onOpenExplorerUrl,
            )

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun LiveSubmissionCard(
    active: ActiveSubmissionStatus,
    onRetrySubmission: (() -> Unit)?,
    onOpenExplorer: (String) -> Unit,
) {
    val (accent, softBg, icon, headline, explanation) = when (active.submissionState) {
        SubmissionState.IDLE -> SubmissionVisual(
            SunlitPalette.TextSecondary,
            SunlitPalette.SurfaceSubtle,
            Icons.Rounded.HourglassTop,
            "Ready to submit",
            "Review a transaction and continue to your connected wallet to sign.",
        )
        SubmissionState.AWAITING_WALLET -> SubmissionVisual(
            SunlitPalette.Action,
            SunlitPalette.ActionSoft,
            Icons.Rounded.HourglassTop,
            "Awaiting wallet signature",
            "Confirm the transaction in your connected wallet.",
        )
        SubmissionState.SUBMITTED -> SubmissionVisual(
            SunlitPalette.Action,
            SunlitPalette.ActionSoft,
            Icons.Rounded.HourglassTop,
            "Transaction submitted",
            "Waiting for Solana RPC confirmation.",
        )
        SubmissionState.CONFIRMED -> SubmissionVisual(
            SunlitPalette.Positive,
            SunlitPalette.PositiveSoft,
            Icons.Rounded.CheckCircle,
            "Confirmed on-chain",
            "Transaction confirmed on Solana. Verify on Explorer below.",
        )
        SubmissionState.USER_CANCELLED -> SubmissionVisual(
            SunlitPalette.Warning,
            SunlitPalette.WarningSoft,
            Icons.Rounded.WarningAmber,
            "Signing cancelled",
            "No transaction was broadcast.",
        )
        SubmissionState.CONFIRMATION_UNKNOWN -> SubmissionVisual(
            SunlitPalette.Warning,
            SunlitPalette.WarningSoft,
            Icons.Rounded.WarningAmber,
            "Status unknown",
            "Check Solana Explorer before resubmitting.",
        )
        SubmissionState.FAILED -> SubmissionVisual(
            SunlitPalette.Critical,
            SunlitPalette.CriticalSoft,
            Icons.Rounded.ErrorOutline,
            "Submission failed",
            active.errorMessage ?: "The transaction failed to sign or confirm.",
        )
    }

    val isInFlight = active.submissionState == SubmissionState.AWAITING_WALLET ||
        active.submissionState == SubmissionState.SUBMITTED

    SunlitCard(
        borderColor = accent.copy(alpha = 0.45f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            ) {
                if (isInFlight) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = accent,
                    )
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleMedium.copy(color = accent),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ClusterBadge(cluster = active.cluster)
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SubmissionStateBadge(state = active.submissionState)
            if (!active.actionLabel.isNullOrBlank()) {
                SunlitPillBadge(
                    text = active.actionLabel,
                    textColor = SunlitPalette.TextPrimary,
                    containerColor = SunlitPalette.SurfaceSubtle,
                    borderColor = SunlitPalette.Border,
                )
            }
        }

        if (!active.title.isNullOrBlank()) {
            Text(
                text = active.title,
                style = MaterialTheme.typography.titleSmall,
            )
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = softBg,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = explanation,
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                modifier = Modifier.padding(10.dp),
            )
        }

        active.signature?.takeIf { it.isNotBlank() }?.let { sig ->
            CopyableAddressRow(label = "Signature", address = sig)
        }
        active.proposalPda?.takeIf { it.isNotBlank() }?.let { pda ->
            CopyableAddressRow(label = "Proposal PDA", address = pda)
        }
        active.confirmedReceivedUi?.takeIf { it.isNotBlank() }?.let { confirmed ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Confirmed received", style = MaterialTheme.typography.bodySmall)
                Text(
                    text = confirmed,
                    style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.Positive),
                )
            }
        }

        val explorerUrl = active.resolvedExplorerUrl()
        if (!explorerUrl.isNullOrBlank()) {
            val clusterSuffixLabel = if (active.cluster == SolanaCluster.DEVNET) {
                "Solana Explorer (Devnet)"
            } else {
                "Solana Explorer (Mainnet)"
            }
            Button(
                onClick = { onOpenExplorer(explorerUrl) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SunlitPalette.Action,
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    text = "Open on $clusterSuffixLabel",
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (onRetrySubmission != null && (
                active.submissionState == SubmissionState.FAILED ||
                    active.submissionState == SubmissionState.USER_CANCELLED
                )
        ) {
            OutlinedButton(
                onClick = onRetrySubmission,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = SunlitPalette.TextPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Try again", color = SunlitPalette.TextPrimary)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryEntryRowCard(
    item: ReviewHistoryItem,
    onSelect: () -> Unit,
    onOpenExplorer: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = item.timestampLabel,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (item.subtitle.isNotBlank()) {
            Text(
                text = item.subtitle,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        val displayAction = when (item.actionTaken.uppercase()) {
            "APPROVE_AND_EXECUTE" -> "Approved & executed"
            "APPROVE" -> "Approved"
            "REJECT" -> "Rejected"
            "EXECUTE" -> "Executed"
            "INSPECT" -> "Token check"
            "TRANSFER" -> "Transfer"
            else -> item.actionTaken.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ClusterBadge(cluster = item.cluster)
            SunlitPillBadge(
                text = displayAction,
                textColor = when {
                    item.actionTaken.contains("REJECT", ignoreCase = true) -> SunlitPalette.Critical
                    item.actionTaken.contains("APPROVE", ignoreCase = true) ||
                        item.actionTaken.contains("EXECUTE", ignoreCase = true) -> SunlitPalette.Positive
                    else -> SunlitPalette.Action
                },
                containerColor = when {
                    item.actionTaken.contains("REJECT", ignoreCase = true) -> SunlitPalette.CriticalSoft
                    item.actionTaken.contains("APPROVE", ignoreCase = true) ||
                        item.actionTaken.contains("EXECUTE", ignoreCase = true) -> SunlitPalette.PositiveSoft
                    else -> SunlitPalette.ActionSoft
                },
            )
            if (item.submissionState != SubmissionState.IDLE) {
                SubmissionStateBadge(state = item.submissionState)
            }
        }

        item.signature?.takeIf { it.isNotBlank() }?.let { sig ->
            CopyableAddressRow(label = "Tx Signature", address = sig)
        }

        item.confirmedReceivedUi?.takeIf { it.isNotBlank() }?.let { confirmed ->
            Text(
                text = "Confirmed received: $confirmed",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = SunlitPalette.Positive,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }

        item.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Critical),
            )
        }

        val explorerUrl = item.resolvedExplorerUrl()
        if (!explorerUrl.isNullOrBlank()) {
            val linkText = "View on Explorer"
            TextButton(
                onClick = { onOpenExplorer(explorerUrl) },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
            ) {
                Text(
                    text = linkText,
                    style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.Action),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    tint = SunlitPalette.Action,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

private data class SubmissionVisual(
    val accent: Color,
    val softBg: Color,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val headline: String,
    val explanation: String,
)
