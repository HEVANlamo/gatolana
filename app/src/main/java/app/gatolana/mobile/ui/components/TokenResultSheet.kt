package app.gatolana.mobile.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.browser.TokenIdentityMismatchCard
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.TokenReviewResponse
import app.gatolana.mobile.security.FakeTokenDetector
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette
import java.util.Locale

/**
 * Expanded bottom sheet presenting token market data and on-chain permissions
 * above the fold with zero scrolling required.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TokenResultSheet(
    isLoading: Boolean,
    mint: String?,
    cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    tokenReview: TokenReviewResponse? = null,
    error: String? = null,
    originalUrl: String? = null,
    onDismiss: () -> Unit,
    onScanAgain: () -> Unit,
    onRetry: (() -> Unit)? = null,
    onOpenTechnicalDetails: ((TokenReviewResponse) -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    val effectiveCluster = tokenReview?.cluster ?: cluster
    val effectiveMint = tokenReview?.mint?.takeIf { it.isNotBlank() } ?: mint.orEmpty()
    val symbol = tokenReview?.marketQuality?.symbol?.takeIf { it.isNotBlank() }
    val name = tokenReview?.marketQuality?.name?.takeIf {
        it.isNotBlank() && !it.equals(symbol, ignoreCase = true)
    }
    val headerTitle = when {
        symbol != null && name != null -> "$symbol · $name"
        symbol != null -> symbol
        name != null -> name
        isLoading -> "Token details"
        error != null -> "Token details"
        else -> "Token details"
    }

    var copiedMint by remember(effectiveMint) { mutableStateOf(false) }
    var showTechnicalDialog by remember { mutableStateOf(false) }

    if (showTechnicalDialog && tokenReview != null) {
        TokenTechnicalDetailsDialog(
            review = tokenReview,
            onDismiss = { showTechnicalDialog = false },
            onOpenUrl = { url ->
                openExternalUrlSafely(context, uriHandler, url, onOpenUrl)
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 1. Header: Symbol + Mint copy row on left (weighted) + single-line ClusterBadge on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = SunlitPalette.TextPrimary,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (effectiveMint.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.clickable {
                                copiedMint = copyTextToClipboard(context, "Token mint", effectiveMint)
                            },
                        ) {
                            Text(
                                text = if (copiedMint) "Copied" else truncateAddress(effectiveMint, 8, 6),
                                style = SunlitMonoStyle.copy(
                                    color = if (copiedMint) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = if (copiedMint) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                                contentDescription = "Copy mint address",
                                tint = if (copiedMint) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
                ClusterBadge(cluster = effectiveCluster)
            }

            HorizontalDivider(color = SunlitPalette.Border)

            // 2. Body: Shimmer skeleton while loading, Error card on failure, or Zero-scroll data rows
            when {
                isLoading -> {
                    TokenSheetSkeleton()
                }

                tokenReview != null -> {
                    TokenSheetDataBody(
                        review = tokenReview,
                        onOpenTechnicalDetails = {
                            if (onOpenTechnicalDetails != null) {
                                onOpenTechnicalDetails(tokenReview)
                            } else {
                                showTechnicalDialog = true
                            }
                        },
                        onOpenCoinGecko = {
                            val targetUrl = tokenReview.attribution.url.ifBlank {
                                GatolanaContract.COINGECKO_ATTRIBUTION_URL
                            }
                            openExternalUrlSafely(context, uriHandler, targetUrl, onOpenUrl)
                        },
                    )
                }

                else -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SunlitPalette.CriticalSoft,
                        border = BorderStroke(1.dp, SunlitPalette.Critical.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = SunlitPalette.Critical,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "Unable to load token data",
                                    style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.Critical),
                                )
                                Text(
                                    text = error ?: "Check the mint address and try again.",
                                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                                )
                            }
                        }
                    }
                    if (onRetry != null) {
                        OutlinedButton(
                            onClick = onRetry,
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
                            Text("Retry", color = SunlitPalette.TextPrimary)
                        }
                    }
                }
            }

            // Optional source URL action if opened from a web link
            if (!originalUrl.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            openExternalUrlSafely(context, uriHandler, originalUrl, onOpenUrl)
                        }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Open link in browser",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = SunlitPalette.Action,
                            textDecoration = TextDecoration.Underline,
                        ),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }

            // 3. Bottom Action Row: Scan again + Close (×)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onScanAgain,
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
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Scan again",
                        style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                    )
                }

                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = SunlitPalette.TextPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TokenSheetSkeleton() {
    val transition = rememberInfiniteTransition(label = "token_sheet_shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "shimmer_alpha",
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Price skeleton
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShimmerBox(width = 124.dp, height = 24.dp, alpha = alpha)
            ShimmerBox(width = 74.dp, height = 20.dp, alpha = alpha)
        }

        // Market data tabular skeleton
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = SunlitPalette.SurfaceSubtle,
            border = BorderStroke(1.dp, SunlitPalette.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SkeletonTableRow("Liquidity", alpha)
                SkeletonTableRow("24h volume", alpha)
                SkeletonTableRow("Top 10 holders", alpha)
            }
        }

        // Permissions tabular skeleton
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = SunlitPalette.SurfaceSubtle,
            border = BorderStroke(1.dp, SunlitPalette.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SkeletonTableRow("Mint authority", alpha)
                SkeletonTableRow("Freeze authority", alpha)
                SkeletonTableRow("Transfer fee", alpha)
            }
        }
    }
}

@Composable
private fun ShimmerBox(
    width: Dp,
    height: Dp,
    alpha: Float,
) {
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .alpha(alpha)
            .clip(RoundedCornerShape(6.dp))
            .background(SunlitPalette.Border),
    )
}

@Composable
private fun SkeletonTableRow(
    label: String,
    alpha: Float,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
        )
        ShimmerBox(width = 72.dp, height = 14.dp, alpha = alpha)
    }
}

@Composable
private fun TokenSheetDataBody(
    review: TokenReviewResponse,
    onOpenTechnicalDetails: () -> Unit,
    onOpenCoinGecko: () -> Unit,
) {
    val mq = review.marketQuality
    val perms = review.existingTokenPermissions
    val isUnknownProgram = review.tokenProgram.equals("unknown", ignoreCase = true) && perms.isEmpty()

    val mintActive = perms.any { it.kind == "MINT_AUTHORITY_ACTIVE" }
    val freezeActive = perms.any { it.kind == "FREEZE_AUTHORITY_ACTIVE" }
    val transferFeeBps = perms.firstOrNull {
        it.kind == "TRANSFER_FEE_CONFIG" || it.transferFeeBps != null
    }?.transferFeeBps ?: 0

    val criticalExtensions = perms.filter {
        it.kind in setOf(
            "PERMANENT_DELEGATE",
            "TRANSFER_HOOK",
            "DEFAULT_ACCOUNT_STATE_FROZEN",
            "NON_TRANSFERABLE",
        ) || it.severity == RiskSeverity.CRITICAL
    }

    val tokenMismatch = remember(review.mint, mq.symbol, mq.name, mq.largestPoolLiquidityUsd, mq.poolAgeDays, review.cluster) {
        FakeTokenDetector.check(
            mint = review.mint,
            symbol = mq.symbol,
            name = mq.name,
            cluster = review.cluster,
            marketQuality = mq,
        ).toMismatchInfo()
    }

    if (tokenMismatch != null) {
        TokenIdentityMismatchCard(info = tokenMismatch)
    }

    // 1. Price + 24h change row (NEVER show $0.00 when null!)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mq.referencePriceUsd != null) {
            Text(
                text = formatUsdPrice(mq.referencePriceUsd),
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = SunlitPalette.TextPrimary,
                ),
                maxLines = 1,
                softWrap = false,
            )
        } else {
            Text(
                text = "Price unavailable",
                style = MaterialTheme.typography.titleSmall.copy(
                    color = SunlitPalette.Warning,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            mq.priceChange24hPct?.let { pct ->
                val isPositive = pct >= 0.0
                SunlitPillBadge(
                    text = String.format(Locale.US, "%+.2f%%", pct),
                    textColor = if (isPositive) SunlitPalette.Positive else SunlitPalette.Critical,
                    containerColor = if (isPositive) SunlitPalette.PositiveSoft else SunlitPalette.CriticalSoft,
                )
            }
            SunlitPillBadge(
                text = if (review.tokenProgram.contains("2022", ignoreCase = true)) {
                    "Token-2022"
                } else {
                    "SPL"
                },
                textColor = if (review.tokenProgram.contains("2022", ignoreCase = true)) {
                    SunlitPalette.Warning
                } else {
                    SunlitPalette.TextSecondary
                },
                containerColor = SunlitPalette.SurfaceSubtle,
                borderColor = SunlitPalette.Border,
            )
        }
    }

    // 2. Tabular Market Data Card (Liquidity, 24h volume, Top 10 holders)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SunlitPalette.SurfaceSubtle,
        border = BorderStroke(1.dp, SunlitPalette.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TabularMetricRow(
                label = "Liquidity",
                value = mq.largestPoolLiquidityUsd?.let(::formatCompactUsd) ?: "Unavailable",
                valueColor = when {
                    mq.largestPoolLiquidityUsd == null -> SunlitPalette.TextSecondary
                    mq.largestPoolLiquidityUsd < 10_000.0 -> SunlitPalette.Warning
                    else -> SunlitPalette.TextPrimary
                },
            )
            TabularMetricRow(
                label = "24h volume",
                value = mq.volume24hUsd?.let(::formatCompactUsd) ?: "Unavailable",
                valueColor = if (mq.volume24hUsd == null) SunlitPalette.TextSecondary else SunlitPalette.TextPrimary,
            )
            TabularMetricRow(
                label = "Top 10 holders",
                value = mq.top10HolderSharePct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "Unavailable",
                valueColor = when {
                    mq.top10HolderSharePct == null -> SunlitPalette.TextSecondary
                    mq.top10HolderSharePct >= 50.0 -> SunlitPalette.Critical
                    mq.top10HolderSharePct >= 30.0 -> SunlitPalette.Warning
                    else -> SunlitPalette.TextPrimary
                },
            )
        }
    }

    // 3. Compact Permissions Card (Mint authority, Freeze authority, Transfer fee)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SunlitPalette.SurfaceSubtle,
        border = BorderStroke(1.dp, SunlitPalette.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TabularMetricRow(
                label = "Mint authority",
                value = when {
                    isUnknownProgram -> "Unknown"
                    mintActive -> "Active"
                    else -> "Revoked"
                },
                valueColor = when {
                    isUnknownProgram -> SunlitPalette.TextSecondary
                    mintActive -> SunlitPalette.Warning
                    else -> SunlitPalette.Positive
                },
            )
            TabularMetricRow(
                label = "Freeze authority",
                value = when {
                    isUnknownProgram -> "Unknown"
                    freezeActive -> "Active"
                    else -> "Revoked"
                },
                valueColor = when {
                    isUnknownProgram -> SunlitPalette.TextSecondary
                    freezeActive -> SunlitPalette.Warning
                    else -> SunlitPalette.Positive
                },
            )
            TabularMetricRow(
                label = "Transfer fee",
                value = when {
                    isUnknownProgram -> "Unknown"
                    transferFeeBps > 0 -> "${formatBpsAsPercent(transferFeeBps)} ($transferFeeBps bps)"
                    else -> "0%"
                },
                valueColor = when {
                    isUnknownProgram -> SunlitPalette.TextSecondary
                    transferFeeBps > 0 -> SunlitPalette.Critical
                    else -> SunlitPalette.Positive
                },
            )
        }
    }

    // Optional single-line critical extension flag (only when present)
    if (criticalExtensions.isNotEmpty()) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = SunlitPalette.CriticalSoft,
            border = BorderStroke(1.dp, SunlitPalette.Critical.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = SunlitPalette.Critical,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "Risks: ${criticalExtensions.joinToString(", ") { it.title }}",
                    style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.Critical),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    // 4. Footer links row: Technical details ›  |  Data by CoinGecko ↗
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Technical details ›",
            style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.Action),
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onOpenTechnicalDetails)
                .padding(vertical = 4.dp, horizontal = 2.dp),
        )

        Text(
            text = "Data by CoinGecko ↗",
            style = MaterialTheme.typography.labelSmall.copy(
                color = SunlitPalette.TextSecondary,
                textDecoration = TextDecoration.Underline,
            ),
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onOpenCoinGecko)
                .padding(vertical = 4.dp, horizontal = 2.dp),
        )
    }
}

@Composable
private fun TabularMetricRow(
    label: String,
    value: String,
    valueColor: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    }
}

@Composable
private fun TokenTechnicalDetailsDialog(
    review: TokenReviewResponse,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunlitPalette.Surface,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Technical details",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                ClusterBadge(cluster = review.cluster)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CopyableAddressRow(label = "Mint", address = review.mint)
                TabularMetricRow(
                    label = "Token program",
                    value = review.tokenProgram,
                    valueColor = SunlitPalette.TextPrimary,
                )
                review.decimals?.let { dec ->
                    TabularMetricRow(
                        label = "Decimals",
                        value = dec.toString(),
                        valueColor = SunlitPalette.TextPrimary,
                    )
                }
                review.marketQuality.poolAgeDays?.let { days ->
                    TabularMetricRow(
                        label = "Pool age",
                        value = formatPoolAgeDays(days),
                        valueColor = SunlitPalette.TextPrimary,
                    )
                }
                if (review.existingTokenPermissions.isNotEmpty()) {
                    HorizontalDivider(color = SunlitPalette.Border)
                    Text(
                        text = "Detected permissions (${review.existingTokenPermissions.size})",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    review.existingTokenPermissions.forEach { perm ->
                        Text(
                            text = "• ${perm.title}: ${perm.detail}",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                        )
                    }
                }
                if (review.warnings.isNotEmpty()) {
                    HorizontalDivider(color = SunlitPalette.Border)
                    review.warnings.forEach { warn ->
                        Text(
                            text = "• $warn",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Warning),
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onOpenUrl(solanaExplorerAddressUrl(review.mint, review.cluster))
                },
            ) {
                Text("Explorer ↗", color = SunlitPalette.Action)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = SunlitPalette.TextPrimary)
            }
        },
    )
}
