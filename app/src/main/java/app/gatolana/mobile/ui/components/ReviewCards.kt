package app.gatolana.mobile.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.TokenReviewResponse
import app.gatolana.mobile.data.TransactionCategory
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette
import java.util.Locale
import kotlin.math.abs

// -----------------------------------------------------------------------------
// Formatting & Platform Helpers
// -----------------------------------------------------------------------------

fun truncateAddress(address: String, prefix: Int = 6, suffix: Int = 4): String {
    val trimmed = address.trim()
    if (trimmed.length <= prefix + suffix + 3) return trimmed
    return "${trimmed.take(prefix)}...${trimmed.takeLast(suffix)}"
}

fun formatUsdPrice(value: Double): String {
    val absVal = abs(value)
    return when {
        absVal >= 1_000.0 -> String.format(Locale.US, "$%,.2f", value)
        absVal >= 1.0 -> String.format(Locale.US, "$%.2f", value)
        absVal >= 0.01 -> String.format(Locale.US, "$%.4f", value)
        absVal >= 0.0001 -> String.format(Locale.US, "$%.6f", value)
        else -> String.format(Locale.US, "$%.8f", value)
    }
}

fun formatCompactUsd(value: Double): String {
    val absVal = abs(value)
    return when {
        absVal >= 1_000_000_000.0 -> String.format(Locale.US, "$%.2fB", value / 1_000_000_000.0)
        absVal >= 1_000_000.0 -> String.format(Locale.US, "$%.2fM", value / 1_000_000.0)
        absVal >= 1_000.0 -> String.format(Locale.US, "$%.1fK", value / 1_000.0)
        else -> String.format(Locale.US, "$%.2f", value)
    }
}

fun formatPoolAgeDays(days: Double): String {
    return when {
        days < 1.0 -> {
            val hours = (days * 24.0).toInt().coerceAtLeast(1)
            "${hours}h"
        }
        days < 30.0 -> String.format(Locale.US, "%.0f days", days)
        days < 365.0 -> String.format(Locale.US, "%.1f mo", days / 30.0)
        else -> String.format(Locale.US, "%.1f yr", days / 365.0)
    }
}

fun formatBpsAsPercent(bps: Int): String {
    val pct = bps / 100.0
    return if (bps % 100 == 0) {
        String.format(Locale.US, "%.0f%%", pct)
    } else {
        String.format(Locale.US, "%.2f%%", pct)
    }
}

fun solanaExplorerTxUrl(signature: String, cluster: SolanaCluster): String {
    val suffix = if (cluster == SolanaCluster.DEVNET) "?cluster=devnet" else ""
    return "https://explorer.solana.com/tx/$signature$suffix"
}

fun solanaExplorerAddressUrl(address: String, cluster: SolanaCluster): String {
    val suffix = if (cluster == SolanaCluster.DEVNET) "?cluster=devnet" else ""
    return "https://explorer.solana.com/address/$address$suffix"
}

fun copyTextToClipboard(context: Context, label: String, text: String): Boolean {
    return runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
        true
    }.getOrDefault(false)
}

fun readClipboardText(context: Context): String? {
    return runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return null
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        clip.getItemAt(0).coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}

// -----------------------------------------------------------------------------
// Core Sunlit Building Blocks
// -----------------------------------------------------------------------------

@Composable
fun SunlitCard(
    modifier: Modifier = Modifier,
    containerColor: Color = SunlitPalette.Surface,
    borderColor: Color = SunlitPalette.Border,
    contentPaddingDp: Int = 16,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(contentPaddingDp.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
fun SunlitPillBadge(
    text: String,
    textColor: Color,
    containerColor: Color,
    borderColor: Color = textColor.copy(alpha = 0.25f),
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = textColor,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = textColor,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

@Composable
fun SunlitSectionHeader(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = SunlitPalette.Action,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(iconTint.copy(alpha = 0.10f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun ClusterBadge(
    cluster: SolanaCluster,
    modifier: Modifier = Modifier,
    isDevnetDemo: Boolean = false,
    isReferenceOnly: Boolean = false,
) {
    val label = when {
        cluster == SolanaCluster.DEVNET && isDevnetDemo -> "DEVNET DEMO"
        cluster == SolanaCluster.DEVNET -> "DEVNET"
        isReferenceOnly -> "MAINNET REF"
        else -> "MAINNET"
    }
    val (fg, bg) = when (cluster) {
        SolanaCluster.DEVNET -> SunlitPalette.Warning to SunlitPalette.WarningSoft
        SolanaCluster.MAINNET_BETA -> if (isReferenceOnly) {
            SunlitPalette.Action to SunlitPalette.ActionSoft
        } else {
            SunlitPalette.Positive to SunlitPalette.PositiveSoft
        }
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.25f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = fg,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun NetworkBadge(
    cluster: SolanaCluster,
    modifier: Modifier = Modifier,
    isDevnetDemo: Boolean = false,
    isReferenceOnly: Boolean = false,
) {
    ClusterBadge(
        cluster = cluster,
        modifier = modifier,
        isDevnetDemo = isDevnetDemo,
        isReferenceOnly = isReferenceOnly,
    )
}

@Composable
fun TransactionCategoryPill(
    category: TransactionCategory,
    modifier: Modifier = Modifier,
) {
    val (label, fg, bg, icon) = when (category) {
        TransactionCategory.TRANSFER -> Quad(
            "TRANSFER",
            SunlitPalette.Action,
            SunlitPalette.ActionSoft,
            Icons.AutoMirrored.Rounded.CallMade,
        )
        TransactionCategory.SWAP -> Quad(
            "SWAP",
            SunlitPalette.Positive,
            SunlitPalette.PositiveSoft,
            Icons.Rounded.SwapHoriz,
        )
        TransactionCategory.PERMISSION_CHANGE -> Quad(
            "PERMISSION_CHANGE",
            SunlitPalette.Critical,
            SunlitPalette.CriticalSoft,
            Icons.Rounded.Security,
        )
        TransactionCategory.MULTI_ACTION -> Quad(
            "MULTI_ACTION",
            SunlitPalette.Warning,
            SunlitPalette.WarningSoft,
            Icons.Rounded.GppMaybe,
        )
        TransactionCategory.UNKNOWN -> Quad(
            "UNKNOWN",
            SunlitPalette.TextSecondary,
            SunlitPalette.SurfaceSubtle,
            Icons.Rounded.Info,
        )
    }
    SunlitPillBadge(
        text = label,
        textColor = fg,
        containerColor = bg,
        icon = icon,
        modifier = modifier,
    )
}

@Composable
fun RiskSeverityBadge(
    severity: RiskSeverity,
    modifier: Modifier = Modifier,
) {
    val (fg, bg) = when (severity) {
        RiskSeverity.CRITICAL -> SunlitPalette.Critical to SunlitPalette.CriticalSoft
        RiskSeverity.HIGH -> SunlitPalette.Critical to SunlitPalette.CriticalSoft
        RiskSeverity.MEDIUM -> SunlitPalette.Warning to SunlitPalette.WarningSoft
        RiskSeverity.LOW -> SunlitPalette.Action to SunlitPalette.ActionSoft
        RiskSeverity.INFO -> SunlitPalette.TextSecondary to SunlitPalette.SurfaceSubtle
    }
    SunlitPillBadge(
        text = severity.name,
        textColor = fg,
        containerColor = bg,
        modifier = modifier,
    )
}

@Composable
fun ProposalStatusBadge(
    status: ProposalStatus,
    modifier: Modifier = Modifier,
) {
    val (fg, bg) = when (status) {
        ProposalStatus.ACTIVE -> SunlitPalette.Action to SunlitPalette.ActionSoft
        ProposalStatus.APPROVED, ProposalStatus.EXECUTED -> SunlitPalette.Positive to SunlitPalette.PositiveSoft
        ProposalStatus.REJECTED, ProposalStatus.CANCELLED -> SunlitPalette.Critical to SunlitPalette.CriticalSoft
        ProposalStatus.DRAFT, ProposalStatus.UNKNOWN -> SunlitPalette.TextSecondary to SunlitPalette.SurfaceSubtle
    }
    SunlitPillBadge(text = "Proposal: ${status.name}", textColor = fg, containerColor = bg, modifier = modifier)
}

@Composable
fun ExecutionStateBadge(
    state: ExecutionState,
    modifier: Modifier = Modifier,
) {
    val (fg, bg) = when (state) {
        ExecutionState.EXECUTABLE, ExecutionState.EXECUTED -> SunlitPalette.Positive to SunlitPalette.PositiveSoft
        ExecutionState.TIMELOCK_PENDING -> SunlitPalette.Warning to SunlitPalette.WarningSoft
        ExecutionState.NOT_APPROVED, ExecutionState.UNAVAILABLE -> SunlitPalette.TextSecondary to SunlitPalette.SurfaceSubtle
    }
    SunlitPillBadge(text = "Exec: ${state.name}", textColor = fg, containerColor = bg, modifier = modifier)
}

@Composable
fun SubmissionStateBadge(
    state: SubmissionState,
    modifier: Modifier = Modifier,
) {
    val (label, fg, bg) = when (state) {
        SubmissionState.IDLE -> Triple("IDLE", SunlitPalette.TextSecondary, SunlitPalette.SurfaceSubtle)
        SubmissionState.AWAITING_WALLET -> Triple("AWAITING WALLET", SunlitPalette.Action, SunlitPalette.ActionSoft)
        SubmissionState.SUBMITTED -> Triple("SUBMITTED", SunlitPalette.Action, SunlitPalette.ActionSoft)
        SubmissionState.CONFIRMED -> Triple("CONFIRMED", SunlitPalette.Positive, SunlitPalette.PositiveSoft)
        SubmissionState.USER_CANCELLED -> Triple("USER CANCELLED", SunlitPalette.Warning, SunlitPalette.WarningSoft)
        SubmissionState.CONFIRMATION_UNKNOWN -> Triple("CONFIRMATION UNKNOWN", SunlitPalette.Warning, SunlitPalette.WarningSoft)
        SubmissionState.FAILED -> Triple("FAILED", SunlitPalette.Critical, SunlitPalette.CriticalSoft)
    }
    SunlitPillBadge(text = label, textColor = fg, containerColor = bg, modifier = modifier)
}

@Composable
fun CopyableAddressRow(
    label: String,
    address: String,
    modifier: Modifier = Modifier,
    truncate: Boolean = true,
) {
    val context = LocalContext.current
    var copied by remember(address) { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable {
                copied = copyTextToClipboard(context, label, address)
            }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = SunlitPalette.TextSecondary,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (copied) "Copied" else if (truncate) truncateAddress(address, 6, 6) else address,
                style = SunlitMonoStyle.copy(
                    color = if (copied) SunlitPalette.Positive else SunlitPalette.TextPrimary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = if (copied) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                contentDescription = "Copy $label",
                tint = if (copied) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

// -----------------------------------------------------------------------------
// Block A: Asset Changes (Strictly separates the 5 values; never -100% on Transfer)
// -----------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssetChangesCard(
    category: TransactionCategory,
    assetChanges: List<AssetChangeItem>,
    modifier: Modifier = Modifier,
    isDevnetDemo: Boolean = false,
) {
    SunlitCard(modifier = modifier) {
        SunlitSectionHeader(
            title = "Asset changes",
            subtitle = when (category) {
                TransactionCategory.TRANSFER -> "Outgoing transfer"
                TransactionCategory.SWAP -> "Swap"
                TransactionCategory.PERMISSION_CHANGE -> "Authority update"
                else -> null
            },
            icon = Icons.Rounded.AccountBalanceWallet,
            iconTint = SunlitPalette.Action,
            trailing = { TransactionCategoryPill(category = category) },
        )

        if (assetChanges.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SunlitPalette.SurfaceSubtle,
                border = BorderStroke(1.dp, SunlitPalette.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "No token balance changes detected.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SunlitPalette.TextSecondary,
                    modifier = Modifier.padding(12.dp),
                )
            }
            return@SunlitCard
        }

        assetChanges.forEachIndexed { index, item ->
            if (index > 0) {
                HorizontalDivider(color = SunlitPalette.Border)
            }
            AssetChangeItemRow(item = item, category = category, parentIsDevnetDemo = isDevnetDemo)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssetChangeItemRow(
    item: AssetChangeItem,
    category: TransactionCategory,
    parentIsDevnetDemo: Boolean,
) {
    val (dirLabel, dirColor, dirBg, dirIcon) = when (item.direction) {
        AssetChangeDirection.OUTGOING -> Quad(
            if (category == TransactionCategory.TRANSFER) "Outgoing Transfer" else "Outgoing",
            SunlitPalette.TextPrimary,
            SunlitPalette.SurfaceSubtle,
            Icons.AutoMirrored.Rounded.CallMade,
        )
        AssetChangeDirection.INCOMING -> Quad(
            "Incoming",
            SunlitPalette.Positive,
            SunlitPalette.PositiveSoft,
            Icons.AutoMirrored.Rounded.CallReceived,
        )
        AssetChangeDirection.BURN -> Quad(
            "Burn",
            SunlitPalette.Critical,
            SunlitPalette.CriticalSoft,
            Icons.Rounded.LocalFireDepartment,
        )
        AssetChangeDirection.CLOSE_ACCOUNT -> Quad(
            "Close Account",
            SunlitPalette.Warning,
            SunlitPalette.WarningSoft,
            Icons.Rounded.LockOpen,
        )
        AssetChangeDirection.UNKNOWN -> Quad(
            "Movement",
            SunlitPalette.TextSecondary,
            SunlitPalette.SurfaceSubtle,
            Icons.Rounded.Info,
        )
    }

    val tokenDisplay = item.symbol?.takeIf { it.isNotBlank() } ?: truncateAddress(item.mint, 5, 4)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header row: direction + token + Devnet / Mainnet Ref badges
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
                SunlitPillBadge(
                    text = dirLabel,
                    textColor = dirColor,
                    containerColor = dirBg,
                    icon = dirIcon,
                )
                Text(
                    text = tokenDisplay,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "${item.requestedAmountUi} $tokenDisplay",
                style = MaterialTheme.typography.titleMedium.copy(
                    color = when (item.direction) {
                        AssetChangeDirection.INCOMING -> SunlitPalette.Positive
                        AssetChangeDirection.BURN -> SunlitPalette.Critical
                        else -> SunlitPalette.TextPrimary
                    },
                ),
            )
        }

        // Honest Devnet vs Mainnet Reference tagging
        if (item.isDevnetDemoAsset || parentIsDevnetDemo || item.marketReferenceCluster != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (item.isDevnetDemoAsset || parentIsDevnetDemo) {
                    SunlitPillBadge(
                        text = "Devnet Demo Asset",
                        textColor = SunlitPalette.Warning,
                        containerColor = SunlitPalette.WarningSoft,
                    )
                }
                if (item.marketReferenceCluster == SolanaCluster.MAINNET_BETA) {
                    SunlitPillBadge(
                        text = "Mainnet Reference Price",
                        textColor = SunlitPalette.Action,
                        containerColor = SunlitPalette.ActionSoft,
                    )
                }
            }
        }

        // Strict 5-value separation box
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
                FiveValueMetricRow(
                    label = "Requested",
                    value = "${item.requestedAmountUi} $tokenDisplay",
                    valueColor = SunlitPalette.TextPrimary,
                    emphasize = true,
                )
                FiveValueMetricRow(
                    label = "Minimum received",
                    value = item.minimumReceivedUi?.let { "$it $tokenDisplay" }
                        ?: "Not specified in instruction",
                    valueColor = if (item.minimumReceivedUi != null) {
                        SunlitPalette.TextPrimary
                    } else {
                        SunlitPalette.TextSecondary
                    },
                )
                FiveValueMetricRow(
                    label = "Simulated",
                    value = item.simulatedReceivedUi?.let { "$it $tokenDisplay" }
                        ?: "Not simulated (RPC delta unavailable)",
                    valueColor = if (item.simulatedReceivedUi != null) {
                        SunlitPalette.Action
                    } else {
                        SunlitPalette.TextSecondary
                    },
                )
                val referenceDisplay = item.referenceUsdValue?.let { usd ->
                    val clusterNote = if (item.marketReferenceCluster == SolanaCluster.MAINNET_BETA) {
                        " (Mainnet ref)"
                    } else {
                        ""
                    }
                    "~${formatUsdPrice(usd)}$clusterNote"
                } ?: item.priceUnavailableReason?.takeIf { it.isNotBlank() }
                    ?: GatolanaContract.PRICE_UNAVAILABLE_MESSAGE

                FiveValueMetricRow(
                    label = "CoinGecko reference",
                    value = referenceDisplay,
                    valueColor = if (item.referenceUsdValue != null) {
                        SunlitPalette.TextPrimary
                    } else {
                        SunlitPalette.Warning
                    },
                )
                FiveValueMetricRow(
                    label = "Confirmed",
                    value = item.confirmedReceivedUi?.let { "$it $tokenDisplay" }
                        ?: "Pending on-chain confirmation",
                    valueColor = if (item.confirmedReceivedUi != null) {
                        SunlitPalette.Positive
                    } else {
                        SunlitPalette.TextSecondary
                    },
                )
            }
        }

        // Addresses
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CopyableAddressRow(label = "Mint", address = item.mint)
            item.sourceAccount?.takeIf { it.isNotBlank() }?.let { src ->
                CopyableAddressRow(label = "From", address = src)
            }
            item.destinationAccount?.takeIf { it.isNotBlank() }?.let { dst ->
                CopyableAddressRow(label = "To", address = dst)
            }
        }
    }
}

@Composable
private fun FiveValueMetricRow(
    label: String,
    value: String,
    valueColor: Color,
    emphasize: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(
                color = SunlitPalette.TextSecondary,
                fontWeight = FontWeight.Medium,
            ),
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            style = if (emphasize) {
                MaterialTheme.typography.labelMedium.copy(color = valueColor)
            } else {
                MaterialTheme.typography.bodySmall.copy(
                    color = valueColor,
                    fontWeight = if (valueColor == SunlitPalette.Warning) FontWeight.Medium else FontWeight.Normal,
                )
            },
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

// -----------------------------------------------------------------------------
// Block B: Market Quality (CoinGecko) — NEVER displays $0.00 for missing price
// -----------------------------------------------------------------------------

@Composable
fun MarketQualityCard(
    marketQuality: List<MarketQualityInfo>,
    modifier: Modifier = Modifier,
    attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    onOpenUrl: ((String) -> Unit)? = null,
) {
    SunlitCard(modifier = modifier) {
        SunlitSectionHeader(
            title = "Market data",
            icon = Icons.Rounded.QueryStats,
            iconTint = SunlitPalette.Positive,
        )

        if (marketQuality.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SunlitPalette.WarningSoft,
                border = BorderStroke(1.dp, SunlitPalette.Warning.copy(alpha = 0.30f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = SunlitPalette.Warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = SunlitPalette.Warning,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
            }
            CoinGeckoAttributionBadge(
                attribution = attribution,
                onOpenUrl = onOpenUrl,
            )
            return@SunlitCard
        }

        marketQuality.forEachIndexed { index, info ->
            if (index > 0) {
                HorizontalDivider(color = SunlitPalette.Border)
            }
            MarketQualityTokenBlock(info = info, onOpenUrl = onOpenUrl)
        }

        Text(
            text = "Presence on CoinGecko provides market context only and does not guarantee token safety.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarketQualityTokenBlock(
    info: MarketQualityInfo,
    modifier: Modifier = Modifier,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val displayTitle = listOfNotNull(
        info.symbol?.takeIf { it.isNotBlank() },
        info.name?.takeIf { it.isNotBlank() },
    ).joinToString(" · ").ifBlank { truncateAddress(info.mint, 6, 4) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Token header + source cluster badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = truncateAddress(info.mint, 8, 6),
                    style = SunlitMonoStyle.copy(color = SunlitPalette.TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ClusterBadge(
                cluster = info.sourceCluster,
                isReferenceOnly = info.sourceCluster == SolanaCluster.MAINNET_BETA,
            )
        }

        // Reference Price Box (HONESTY RULE: never $0.00 when null!)
        if (info.referencePriceUsd != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SunlitPalette.SurfaceSubtle,
                border = BorderStroke(1.dp, SunlitPalette.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Reference Price",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = formatUsdPrice(info.referencePriceUsd),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                    }
                    info.priceChange24hPct?.let { pct ->
                        val positive = pct >= 0.0
                        val formatted = String.format(Locale.US, "%+.2f%% (24h)", pct)
                        SunlitPillBadge(
                            text = formatted,
                            textColor = if (positive) SunlitPalette.Positive else SunlitPalette.Critical,
                            containerColor = if (positive) SunlitPalette.PositiveSoft else SunlitPalette.CriticalSoft,
                        )
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SunlitPalette.WarningSoft,
                border = BorderStroke(1.dp, SunlitPalette.Warning.copy(alpha = 0.30f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = SunlitPalette.Warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = info.priceStatusMessage.ifBlank { GatolanaContract.PRICE_UNAVAILABLE_MESSAGE },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = SunlitPalette.Warning,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
            }
        }

        // 2x2 Metric Grid
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MarketMetricTile(
                label = "Largest Pool Liquidity",
                value = info.largestPoolLiquidityUsd?.let { formatCompactUsd(it) } ?: "Unavailable",
                highlightWarning = info.largestPoolLiquidityUsd != null && info.largestPoolLiquidityUsd < 10_000.0,
                modifier = Modifier.weight(1f),
            )
            MarketMetricTile(
                label = "Pool Age",
                value = info.poolAgeDays?.let { formatPoolAgeDays(it) } ?: "Unavailable",
                highlightWarning = info.poolAgeDays != null && info.poolAgeDays < 7.0,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MarketMetricTile(
                label = "24h Volume",
                value = info.volume24hUsd?.let { formatCompactUsd(it) } ?: "Unavailable",
                highlightWarning = false,
                modifier = Modifier.weight(1f),
            )
            MarketMetricTile(
                label = "Top 10 Holder Share",
                value = info.top10HolderSharePct?.let {
                    String.format(Locale.US, "%.1f%%", it)
                } ?: "Unavailable",
                highlightWarning = info.top10HolderSharePct != null && info.top10HolderSharePct >= 50.0,
                modifier = Modifier.weight(1f),
            )
        }

        if (info.recentTradeCount24h != null) {
            Text(
                text = "24h trades observed: ${info.recentTradeCount24h}",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            CoinGeckoAttributionBadge(
                attribution = info.attribution,
                dataTier = info.dataTier,
                onOpenUrl = onOpenUrl,
            )
        }
    }
}

@Composable
private fun MarketMetricTile(
    label: String,
    value: String,
    highlightWarning: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = if (highlightWarning) SunlitPalette.WarningSoft else SunlitPalette.SurfaceSubtle,
        border = BorderStroke(
            1.dp,
            if (highlightWarning) SunlitPalette.Warning.copy(alpha = 0.35f) else SunlitPalette.Border,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(
                    color = when {
                        highlightWarning -> SunlitPalette.Warning
                        value == "Unavailable" -> SunlitPalette.TextSecondary
                        else -> SunlitPalette.TextPrimary
                    },
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// -----------------------------------------------------------------------------
// Block C: Permission Changes — Strictly split Existing vs Proposal Changes
// -----------------------------------------------------------------------------

@Composable
fun PermissionChangesCard(
    existingTokenPermissions: List<PermissionItem>,
    proposalPermissionChanges: List<PermissionItem>,
    modifier: Modifier = Modifier,
) {
    val hasCriticalOrHigh = (existingTokenPermissions + proposalPermissionChanges).any {
        it.severity == RiskSeverity.CRITICAL || it.severity == RiskSeverity.HIGH
    }

    SunlitCard(
        modifier = modifier,
        borderColor = if (hasCriticalOrHigh) {
            SunlitPalette.Critical.copy(alpha = 0.45f)
        } else {
            SunlitPalette.Border
        },
    ) {
        SunlitSectionHeader(
            title = "Risks & permissions",
            icon = Icons.Rounded.Security,
            iconTint = if (hasCriticalOrHigh) SunlitPalette.Critical else SunlitPalette.Positive,
        )

        // Subsection 1: Changes in this transaction
        PermissionSubsection(
            heading = "Changes in this transaction",
            count = proposalPermissionChanges.size,
            emptyText = "No delegate approvals or authority changes.",
            items = proposalPermissionChanges,
        )

        HorizontalDivider(color = SunlitPalette.Border)

        // Subsection 2: Existing token permissions
        PermissionSubsection(
            heading = "Existing token permissions",
            count = existingTokenPermissions.size,
            emptyText = "No active mint/freeze authority or elevated Token-2022 extensions.",
            items = existingTokenPermissions,
        )
    }
}

@Composable
fun PermissionSubsection(
    heading: String,
    count: Int,
    emptyText: String,
    items: List<PermissionItem>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = heading,
                style = MaterialTheme.typography.titleSmall,
            )
            SunlitPillBadge(
                text = "$count",
                textColor = if (count > 0) SunlitPalette.Warning else SunlitPalette.Positive,
                containerColor = if (count > 0) SunlitPalette.WarningSoft else SunlitPalette.PositiveSoft,
            )
        }

        if (items.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = SunlitPalette.PositiveSoft,
                border = BorderStroke(1.dp, SunlitPalette.Positive.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = SunlitPalette.Positive,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = emptyText,
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Positive),
                    )
                }
            }
        } else {
            items.forEach { item ->
                PermissionItemCard(item = item)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionItemCard(
    item: PermissionItem,
    modifier: Modifier = Modifier,
) {
    val (accent, softBg, icon) = when (item.severity) {
        RiskSeverity.CRITICAL, RiskSeverity.HIGH -> Triple(
            SunlitPalette.Critical,
            SunlitPalette.CriticalSoft,
            Icons.Rounded.ErrorOutline,
        )
        RiskSeverity.MEDIUM -> Triple(
            SunlitPalette.Warning,
            SunlitPalette.WarningSoft,
            Icons.Rounded.WarningAmber,
        )
        RiskSeverity.LOW, RiskSeverity.INFO -> Triple(
            SunlitPalette.Action,
            SunlitPalette.SurfaceSubtle,
            Icons.Rounded.Info,
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = softBg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                RiskSeverityBadge(severity = item.severity)
            }

            Text(
                text = item.detail,
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
            )

            // Optional Token-2022 extension & transfer fee metadata chips
            val hasMetadataChips = item.extensionTag != null ||
                item.transferFeeBps != null ||
                !item.maximumFeeRaw.isNullOrBlank()
            if (hasMetadataChips) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item.extensionTag?.let { tag ->
                        SunlitPillBadge(
                            text = "ExtensionType #$tag",
                            textColor = SunlitPalette.TextPrimary,
                            containerColor = SunlitPalette.Surface,
                            borderColor = SunlitPalette.Border,
                        )
                    }
                    item.transferFeeBps?.let { bps ->
                        SunlitPillBadge(
                            text = "Transfer Fee: ${formatBpsAsPercent(bps)} ($bps bps)",
                            textColor = SunlitPalette.Critical,
                            containerColor = SunlitPalette.Surface,
                            borderColor = SunlitPalette.Critical.copy(alpha = 0.35f),
                        )
                    }
                    item.maximumFeeRaw?.takeIf { it.isNotBlank() }?.let { maxFee ->
                        SunlitPillBadge(
                            text = "Max fee raw: $maxFee",
                            textColor = SunlitPalette.TextSecondary,
                            containerColor = SunlitPalette.Surface,
                            borderColor = SunlitPalette.Border,
                        )
                    }
                }
            }

            item.authorityAddress?.takeIf { it.isNotBlank() }?.let { authority ->
                CopyableAddressRow(label = "Authority / Delegate", address = authority)
            }
            item.mint?.takeIf { it.isNotBlank() }?.let { mint ->
                CopyableAddressRow(label = "Mint", address = mint)
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Mainnet Token Inspection Result Card (P0 Read-Only Token Inspection)
// -----------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TokenInspectionSummaryCard(
    tokenReview: TokenReviewResponse,
    modifier: Modifier = Modifier,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    SunlitCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Token details",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ClusterBadge(cluster = tokenReview.cluster)
                SunlitPillBadge(
                    text = tokenReview.tokenProgram.uppercase(Locale.US),
                    textColor = if (tokenReview.tokenProgram.contains("2022")) {
                        SunlitPalette.Warning
                    } else {
                        SunlitPalette.Action
                    },
                    containerColor = if (tokenReview.tokenProgram.contains("2022")) {
                        SunlitPalette.WarningSoft
                    } else {
                        SunlitPalette.ActionSoft
                    },
                )
            }
        }

        CopyableAddressRow(label = "Mint Address", address = tokenReview.mint)
        tokenReview.decimals?.let { decimals ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Decimals", style = MaterialTheme.typography.bodySmall)
                Text("$decimals", style = MaterialTheme.typography.labelMedium)
            }
        }

        if (tokenReview.warnings.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = SunlitPalette.WarningSoft,
                border = BorderStroke(1.dp, SunlitPalette.Warning.copy(alpha = 0.30f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tokenReview.warnings.forEach { warning ->
                        Text(
                            text = "• $warning",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Warning),
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = SunlitPalette.Border)

        MarketQualityTokenBlock(
            info = tokenReview.marketQuality,
            onOpenUrl = onOpenUrl,
        )

        HorizontalDivider(color = SunlitPalette.Border)

        PermissionSubsection(
            heading = "Existing token permissions",
            count = tokenReview.existingTokenPermissions.size,
            emptyText = "No elevated SPL / Token-2022 mint permissions detected.",
            items = tokenReview.existingTokenPermissions,
        )
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)
