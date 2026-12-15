package app.gatolana.mobile.ui.components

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
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.security.FakeTokenDetector
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette

data class ExposedTokenRowUi(
    val tokenAccount: String,
    val mint: String,
    val symbol: String,
    val balanceUi: String,
    val balanceUsd: Double? = null,
    val exposedUsd: Double? = null,
    val isUnlimitedDelegate: Boolean = false,
    val delegateAddress: String? = null,
    val delegatedAmountUi: String? = null,
    val hasPermanentDelegate: Boolean = false,
    val permanentDelegateAddress: String? = null,
    val isToken2022: Boolean = false,
    val canRevoke: Boolean = !delegateAddress.isNullOrBlank(),
    val isRevoking: Boolean = false,
) {
    val hasActiveDelegate: Boolean
        get() = !delegateAddress.isNullOrBlank()

    val isOfficialSkr: Boolean
        get() = mint == FakeTokenDetector.OFFICIAL_SKR_MINT
}

data class WalletExposureUiState(
    val isWalletConnected: Boolean = false,
    val isLoading: Boolean = false,
    val cluster: SolanaCluster = SolanaCluster.DEVNET,
    val portfolioUsd: Double? = null,
    val hasUnpricedAssets: Boolean = false,
    val activeDelegateCount: Int = 0,
    val permanentDelegateCount: Int = 0,
    val balanceExposedUsd: Double? = null,
    val tokenRows: List<ExposedTokenRowUi> = emptyList(),
    val errorMessage: String? = null,
    val attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    val dataTier: String? = null,
    val skrBalanceUi: String? = null,
    val skrUsdValue: Double? = null,
    val skrExposedUsd: Double? = null,
    val skrHasActiveDelegate: Boolean = false,
) {
    val skrRow: ExposedTokenRowUi?
        get() = tokenRows.firstOrNull { it.isOfficialSkr }

    val hasSkrSummary: Boolean
        get() = skrRow != null || !skrBalanceUi.isNullOrBlank()
}

@Composable
fun WalletExposureCard(
    state: WalletExposureUiState,
    onRevokeDelegate: (ExposedTokenRowUi) -> Unit,
    modifier: Modifier = Modifier,
    onReviewPermissions: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
    onDismissError: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var showPermissionsSheet by remember { mutableStateOf(false) }

    val rawErrorMessage = state.errorMessage?.trim()?.takeIf { it.isNotEmpty() }
    var dismissedErrorMessage by rememberSaveable(state.cluster, state.isWalletConnected) {
        mutableStateOf<String?>(null)
    }
    LaunchedEffect(rawErrorMessage, state.isLoading) {
        if (state.isLoading || rawErrorMessage == null) {
            dismissedErrorMessage = null
        }
    }
    val visibleErrorMessage = rawErrorMessage?.takeIf { it != dismissedErrorMessage }
    val handleRefresh: (() -> Unit)? = onRefresh?.let { refresh ->
        {
            dismissedErrorMessage = null
            refresh()
        }
    }

    val hasExposureRisk = state.activeDelegateCount > 0 ||
        state.permanentDelegateCount > 0 ||
        state.skrHasActiveDelegate ||
        (state.skrRow?.let { it.hasActiveDelegate || it.hasPermanentDelegate } == true)

    val openModal = {
        if (onReviewPermissions != null) {
            onReviewPermissions()
        } else {
            showPermissionsSheet = true
        }
    }

    if (showPermissionsSheet) {
        WalletPermissionsModalSheet(
            state = state,
            onDismiss = { showPermissionsSheet = false },
            onRevokeDelegate = onRevokeDelegate,
            onOpenUrl = onOpenUrl,
        )
    }

    SunlitCard(
        modifier = modifier,
        borderColor = if (hasExposureRisk) {
            SunlitPalette.Critical.copy(alpha = 0.40f)
        } else {
            SunlitPalette.Border
        },
    ) {
        SunlitSectionHeader(
            title = "Wallet exposure",
            icon = Icons.Rounded.Security,
            iconTint = if (hasExposureRisk) SunlitPalette.Critical else SunlitPalette.Action,
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (handleRefresh != null && state.isWalletConnected) {
                        IconButton(
                            onClick = handleRefresh,
                            enabled = !state.isLoading,
                        ) {
                            if (state.isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = SunlitPalette.Action,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh wallet exposure",
                                    tint = SunlitPalette.TextPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    ClusterBadge(cluster = state.cluster)
                }
            },
        )

        if (!state.isWalletConnected) {
            Text(
                text = "Connect a wallet to check portfolio value, active SPL delegates, and Token-2022 permissions.",
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
            )
            return@SunlitCard
        }

        if (state.isLoading && state.tokenRows.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(vertical = 4.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = SunlitPalette.Action,
                )
                Text(
                    text = "Scanning token accounts and delegates...",
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                )
            }
            return@SunlitCard
        }

        val hasNoLoadedHoldings = state.tokenRows.isEmpty() && !state.hasSkrSummary
        if (visibleErrorMessage != null) {
            WalletExposureErrorBanner(
                message = visibleErrorMessage,
                onDismiss = {
                    dismissedErrorMessage = visibleErrorMessage
                    onDismissError?.invoke()
                },
            )
        }

        // Never fall through to false $0.00 / green "No delegates" when RPC scan failed with no holdings loaded.
        if (rawErrorMessage != null && hasNoLoadedHoldings) {
            if (visibleErrorMessage == null) {
                Text(
                    text = "Wallet exposure scan did not finish. Tap Retry to check balances and delegates.",
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                )
            }
            if (handleRefresh != null) {
                OutlinedButton(
                    onClick = handleRefresh,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 11.dp),
                    border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SunlitPalette.Surface,
                        contentColor = SunlitPalette.TextPrimary,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = SunlitPalette.TextPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Retry",
                        style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                    )
                }
            }
            return@SunlitCard
        }

        // 3-Metric Summary Row: Portfolio | Active delegates | Balance exposed
        val portfolioDisplay = when {
            state.portfolioUsd != null -> formatUsdPrice(state.portfolioUsd)
            state.tokenRows.isEmpty() && !state.hasUnpricedAssets && !state.hasSkrSummary -> "$0.00"
            else -> "Price unavailable"
        }
        val exposedDisplay = when {
            state.balanceExposedUsd != null -> formatUsdPrice(state.balanceExposedUsd)
            !hasExposureRisk -> "$0.00"
            else -> "Price unavailable"
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExposureSummaryTile(
                label = "Portfolio",
                value = portfolioDisplay,
                valueColor = if (state.portfolioUsd == null && (state.tokenRows.isNotEmpty() || state.hasUnpricedAssets || state.hasSkrSummary)) {
                    SunlitPalette.Warning
                } else {
                    SunlitPalette.TextPrimary
                },
                containerColor = SunlitPalette.SurfaceSubtle,
                borderColor = SunlitPalette.Border,
                modifier = Modifier.weight(1f),
            )
            ExposureSummaryTile(
                label = "Active delegates",
                value = state.activeDelegateCount.toString(),
                valueColor = if (state.activeDelegateCount > 0) {
                    SunlitPalette.Critical
                } else {
                    SunlitPalette.Positive
                },
                containerColor = if (state.activeDelegateCount > 0) {
                    SunlitPalette.CriticalSoft
                } else {
                    SunlitPalette.SurfaceSubtle
                },
                borderColor = if (state.activeDelegateCount > 0) {
                    SunlitPalette.Critical.copy(alpha = 0.30f)
                } else {
                    SunlitPalette.Border
                },
                modifier = Modifier.weight(1f),
            )
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (hasExposureRisk) SunlitPalette.CriticalSoft else SunlitPalette.PositiveSoft,
            border = BorderStroke(
                1.dp,
                if (hasExposureRisk) SunlitPalette.Critical.copy(alpha = 0.35f) else SunlitPalette.Positive.copy(alpha = 0.25f),
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Balance exposed",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (hasExposureRisk) SunlitPalette.Critical else SunlitPalette.Positive,
                        ),
                    )
                    Text(
                        text = exposedDisplay,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            color = when {
                                hasExposureRisk && state.balanceExposedUsd == null -> SunlitPalette.Warning
                                hasExposureRisk -> SunlitPalette.Critical
                                else -> SunlitPalette.Positive
                            },
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }

                if (state.permanentDelegateCount > 0) {
                    SunlitPillBadge(
                        text = "${state.permanentDelegateCount} Token-2022",
                        textColor = SunlitPalette.Warning,
                        containerColor = SunlitPalette.WarningSoft,
                    )
                } else if (!hasExposureRisk) {
                    SunlitPillBadge(
                        text = "No delegates",
                        textColor = SunlitPalette.Positive,
                        containerColor = SunlitPalette.Surface,
                        icon = Icons.Rounded.VerifiedUser,
                    )
                }
            }
        }

        // Official SKR (Seeker) Row when present
        if (state.hasSkrSummary) {
            SkrHoldingSpotlightRow(
                skrRow = state.skrRow,
                fallbackBalanceUi = state.skrBalanceUi,
                fallbackUsdValue = state.skrUsdValue,
                fallbackExposedUsd = state.skrExposedUsd,
                fallbackHasActiveDelegate = state.skrHasActiveDelegate,
                onReviewPermissions = openModal,
            )
        }

        // Token Rows Preview (prioritize delegated accounts, then highest value; SKR already shown above)
        val otherTokenRows = remember(state.tokenRows) {
            state.tokenRows.filterNot { it.isOfficialSkr }
        }
        val previewRows = remember(otherTokenRows) {
            otherTokenRows
                .sortedWith(
                    compareByDescending<ExposedTokenRowUi> { it.hasActiveDelegate }
                        .thenByDescending { it.hasPermanentDelegate }
                        .thenByDescending { it.balanceUsd ?: -1.0 },
                )
                .take(4)
        }

        if (previewRows.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SunlitPalette.SurfaceSubtle,
                border = BorderStroke(1.dp, SunlitPalette.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    previewRows.forEachIndexed { idx, row ->
                        if (idx > 0) {
                            HorizontalDivider(color = SunlitPalette.Border)
                        }
                        ExposureTokenCompactRow(row = row)
                    }
                    if (otherTokenRows.size > previewRows.size) {
                        Text(
                            text = "+${otherTokenRows.size - previewRows.size} more token accounts",
                            style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                        )
                    }
                }
            }
        }

        // Clickable CoinGecko attribution row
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
                    .clickable {
                        val url = state.attribution.url.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_URL }
                        openExternalUrlSafely(context, uriHandler, url, onOpenUrl)
                    }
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
            if (state.hasUnpricedAssets) {
                Text(
                    text = "Some tokens unpriced",
                    style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.Warning),
                )
            }
        }

        // Action Button: [ Review permissions ]
        if (hasExposureRisk) {
            Button(
                onClick = openModal,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SunlitPalette.Action,
                    contentColor = SunlitPalette.OnAction,
                ),
            ) {
                Text(
                    text = "Review permissions",
                    style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.OnAction),
                )
            }
        } else {
            OutlinedButton(
                onClick = openModal,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = SunlitPalette.Surface,
                    contentColor = SunlitPalette.TextPrimary,
                ),
            ) {
                Text(
                    text = "Review permissions",
                    style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                )
            }
        }
    }
}

@Composable
private fun WalletExposureErrorBanner(
    message: String,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = SunlitPalette.WarningSoft,
        border = BorderStroke(1.dp, SunlitPalette.Warning.copy(alpha = 0.30f)),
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
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = SunlitPalette.Warning,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Warning),
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 6.dp),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss",
                    tint = SunlitPalette.Warning,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SkrHoldingSpotlightRow(
    skrRow: ExposedTokenRowUi?,
    fallbackBalanceUi: String?,
    fallbackUsdValue: Double?,
    fallbackExposedUsd: Double?,
    fallbackHasActiveDelegate: Boolean,
    onReviewPermissions: () -> Unit,
) {
    val balanceUi = skrRow?.balanceUi?.takeIf { it.isNotBlank() } ?: fallbackBalanceUi.orEmpty()
    val balanceUsd = skrRow?.balanceUsd ?: fallbackUsdValue
    val hasSplDelegate = skrRow?.hasActiveDelegate == true || (skrRow == null && fallbackHasActiveDelegate)
    val isUnlimitedDelegate = skrRow?.isUnlimitedDelegate == true
    val hasPermanentDelegate = skrRow?.hasPermanentDelegate == true
    val hasAnyDelegate = hasSplDelegate || hasPermanentDelegate
    val exposedUsd = skrRow?.exposedUsd ?: fallbackExposedUsd

    val containerColor = when {
        hasSplDelegate -> SunlitPalette.CriticalSoft
        hasPermanentDelegate -> SunlitPalette.WarningSoft
        else -> SunlitPalette.ActionSoft
    }
    val borderColor = when {
        hasSplDelegate -> SunlitPalette.Critical.copy(alpha = 0.35f)
        hasPermanentDelegate -> SunlitPalette.Warning.copy(alpha = 0.35f)
        else -> SunlitPalette.Action.copy(alpha = 0.25f)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (hasAnyDelegate) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onReviewPermissions)
                } else {
                    Modifier
                },
            ),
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
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "SKR",
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = SunlitPalette.TextPrimary,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (hasSplDelegate) {
                        SunlitPillBadge(
                            text = if (isUnlimitedDelegate) "Unlimited" else "Delegate",
                            textColor = SunlitPalette.Critical,
                            containerColor = SunlitPalette.Surface,
                            borderColor = SunlitPalette.Critical.copy(alpha = 0.35f),
                        )
                    } else if (hasPermanentDelegate) {
                        SunlitPillBadge(
                            text = "Permanent delegate",
                            textColor = SunlitPalette.Warning,
                            containerColor = SunlitPalette.Surface,
                            borderColor = SunlitPalette.Warning.copy(alpha = 0.35f),
                        )
                    } else {
                        SunlitPillBadge(
                            text = "Seeker",
                            textColor = SunlitPalette.Action,
                            containerColor = SunlitPalette.Surface,
                            borderColor = SunlitPalette.Action.copy(alpha = 0.25f),
                        )
                    }
                }
                Text(
                    text = if (hasAnyDelegate) "$balanceUi SKR · Seeker" else "$balanceUi SKR",
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (hasAnyDelegate) {
                    val exposedText = exposedUsd?.let(::formatUsdPrice) ?: "Price unavailable"
                    Text(
                        text = "Exposed: $exposedText",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (exposedUsd != null) SunlitPalette.Critical else SunlitPalette.Warning,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Text(
                text = balanceUsd?.let(::formatUsdPrice) ?: "Price unavailable",
                style = MaterialTheme.typography.labelMedium.copy(
                    color = if (balanceUsd != null) SunlitPalette.TextPrimary else SunlitPalette.Warning,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ExposureSummaryTile(
    label: String,
    value: String,
    valueColor: Color,
    containerColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(
                    color = valueColor,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ExposureTokenCompactRow(row: ExposedTokenRowUi) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = row.symbol.ifBlank { truncateAddress(row.mint, 4, 4) },
                    style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.hasActiveDelegate) {
                    SunlitPillBadge(
                        text = if (row.isUnlimitedDelegate) "Unlimited" else "Delegate",
                        textColor = SunlitPalette.Critical,
                        containerColor = SunlitPalette.CriticalSoft,
                    )
                } else if (row.hasPermanentDelegate) {
                    SunlitPillBadge(
                        text = "Permanent delegate",
                        textColor = SunlitPalette.Warning,
                        containerColor = SunlitPalette.WarningSoft,
                    )
                }
            }
            Text(
                text = "${row.balanceUi} ${row.symbol}",
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Text(
            text = row.balanceUsd?.let(::formatUsdPrice) ?: "Price unavailable",
            style = MaterialTheme.typography.labelMedium.copy(
                color = if (row.balanceUsd != null) SunlitPalette.TextPrimary else SunlitPalette.Warning,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}

// -----------------------------------------------------------------------------
// Permissions Modal Sheet with [ Revoke ] per Active Delegate
// -----------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletPermissionsModalSheet(
    state: WalletExposureUiState,
    onDismiss: () -> Unit,
    onRevokeDelegate: (ExposedTokenRowUi) -> Unit,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val revocableDelegates = remember(state.tokenRows) {
        state.tokenRows.filter { it.hasActiveDelegate }
    }
    val permanentDelegates = remember(state.tokenRows) {
        state.tokenRows.filter { it.hasPermanentDelegate }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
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
            // Sheet Header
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
                        text = "Wallet permissions",
                        style = MaterialTheme.typography.titleLarge.copy(color = SunlitPalette.TextPrimary),
                    )
                    Text(
                        text = "${state.activeDelegateCount} active delegate(s)",
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                    )
                }
                ClusterBadge(cluster = state.cluster)
            }

            HorizontalDivider(color = SunlitPalette.Border)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (revocableDelegates.isEmpty() && permanentDelegates.isEmpty()) {
                    val scanIncomplete = !state.errorMessage.isNullOrBlank() && state.tokenRows.isEmpty()
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (scanIncomplete) SunlitPalette.WarningSoft else SunlitPalette.PositiveSoft,
                        border = BorderStroke(
                            1.dp,
                            (if (scanIncomplete) SunlitPalette.Warning else SunlitPalette.Positive).copy(alpha = 0.25f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (scanIncomplete) Icons.Rounded.WarningAmber else Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = if (scanIncomplete) SunlitPalette.Warning else SunlitPalette.Positive,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = if (scanIncomplete) {
                                    "Permissions could not be loaded. Refresh wallet exposure to check delegates."
                                } else {
                                    "No active SPL token delegates or Token-2022 permanent delegates detected on this wallet."
                                },
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = if (scanIncomplete) SunlitPalette.Warning else SunlitPalette.Positive,
                                ),
                            )
                        }
                    }
                }

                if (revocableDelegates.isNotEmpty()) {
                    Text(
                        text = "Active SPL delegates",
                        style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                    )
                    revocableDelegates.forEach { row ->
                        DelegatePermissionCard(
                            row = row,
                            onRevoke = { onRevokeDelegate(row) },
                        )
                    }
                }

                if (permanentDelegates.isNotEmpty()) {
                    Text(
                        text = "Existing Token-2022 mint permissions",
                        style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                    )
                    permanentDelegates.forEach { row ->
                        PermanentDelegateInfoCard(row = row)
                    }
                }

                CoinGeckoAttributionBadge(
                    attribution = state.attribution,
                    dataTier = state.dataTier,
                    onOpenUrl = onOpenUrl,
                )
            }

            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = SunlitPalette.Surface,
                    contentColor = SunlitPalette.TextPrimary,
                ),
            ) {
                Text(
                    text = "Close",
                    style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                )
            }
        }
    }
}

@Composable
private fun DelegatePermissionCard(
    row: ExposedTokenRowUi,
    onRevoke: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SunlitPalette.CriticalSoft,
        border = BorderStroke(1.dp, SunlitPalette.Critical.copy(alpha = 0.35f)),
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = SunlitPalette.Critical,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "${row.symbol.ifBlank { truncateAddress(row.mint, 4, 4) }} · ${row.balanceUi}",
                        style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SunlitPillBadge(
                    text = if (row.isUnlimitedDelegate) "Unlimited" else (row.delegatedAmountUi ?: "Delegated"),
                    textColor = SunlitPalette.Critical,
                    containerColor = SunlitPalette.Surface,
                    borderColor = SunlitPalette.Critical.copy(alpha = 0.35f),
                )
            }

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
                    row.delegateAddress?.takeIf { it.isNotBlank() }?.let { delegate ->
                        CopyableAddressRow(label = "Delegate", address = delegate)
                    }
                    HorizontalDivider(color = SunlitPalette.Border)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Balance exposed",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                        )
                        Text(
                            text = row.exposedUsd?.let(::formatUsdPrice) ?: "Price unavailable",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = if (row.exposedUsd != null) SunlitPalette.Critical else SunlitPalette.Warning,
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Token account",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                        )
                        Text(
                            text = truncateAddress(row.tokenAccount, 6, 4),
                            style = SunlitMonoStyle.copy(color = SunlitPalette.TextSecondary),
                        )
                    }
                }
            }

            Button(
                onClick = onRevoke,
                enabled = row.canRevoke && !row.isRevoking,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SunlitPalette.Critical,
                    contentColor = Color.White,
                    disabledContainerColor = SunlitPalette.Border,
                    disabledContentColor = SunlitPalette.TextSecondary,
                ),
            ) {
                if (row.isRevoking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = SunlitPalette.TextSecondary,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Preparing revoke...",
                        style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextSecondary),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Block,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Revoke",
                        style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                    )
                }
            }
        }
    }
}

@Composable
private fun PermanentDelegateInfoCard(row: ExposedTokenRowUi) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SunlitPalette.WarningSoft,
        border = BorderStroke(1.dp, SunlitPalette.Warning.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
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
                Text(
                    text = "${row.symbol.ifBlank { truncateAddress(row.mint, 4, 4) }} · ${row.balanceUi}",
                    style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                SunlitPillBadge(
                    text = "Token-2022",
                    textColor = SunlitPalette.Warning,
                    containerColor = SunlitPalette.Surface,
                )
            }
            Text(
                text = "Mint-level Permanent Delegate set by the token issuer. This permission cannot be revoked by token holders.",
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
            )
            row.permanentDelegateAddress?.takeIf { it.isNotBlank() }?.let { addr ->
                CopyableAddressRow(label = "Permanent delegate", address = addr)
            }
        }
    }
}
