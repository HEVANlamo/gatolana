package app.gatolana.mobile.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import app.gatolana.mobile.browser.TokenIdentityMismatchCard
import app.gatolana.mobile.browser.TokenIdentityMismatchInfo
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.TokenReviewResponse
import app.gatolana.mobile.security.FakeTokenDetector
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette
import kotlinx.coroutines.delay
import java.util.Locale

private val SecondaryButtonContainer = Color(0xFFF3F4F6)
private const val SYSTEM_PROGRAM_ID = "11111111111111111111111111111111"
private const val SPL_TOKEN_PROGRAM_ID = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
private const val TOKEN_2022_PROGRAM_ID = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"

/**
 * Metadata for an on-chain Solana address that was verified NOT to be an SPL or Token-2022 mint
 * (for example, a wallet or program inspected via `solscan.io/account/<ADDRESS>`).
 */
data class NonMintAccountInfo(
    val address: String,
    val cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    val ownerProgramId: String? = null,
    val ownerLabel: String? = null,
    val solBalanceUi: String? = null,
    val solUsdValue: Double? = null,
    val isExecutable: Boolean = false,
    val dataLengthBytes: Int? = null,
    val accountNote: String? = null,
)

/**
 * Shared expanded bottom sheet presenting token market data, on-chain permissions,
 * and honest non-mint account inspection across Browser, Scan, and GateActivity.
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
    onScanAgain: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onOpenTechnicalDetails: ((TokenReviewResponse) -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
    onContinueToWebsite: (() -> Unit)? = null,
    onGoBack: (() -> Unit)? = null,
    isNonMintAccount: Boolean = false,
    nonMintAccountInfo: NonMintAccountInfo? = null,
    accountOwnerProgram: String? = null,
    accountKindLabel: String? = null,
    sourceLabel: String? = null,
    resolvedFromPool: String? = null,
    tokenMismatchOverride: TokenIdentityMismatchInfo? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    val resolvedNonMint = nonMintAccountInfo != null ||
        isNonMintAccount ||
        isVerifiedNonMintReview(tokenReview)

    val effectiveCluster = nonMintAccountInfo?.cluster ?: tokenReview?.cluster ?: cluster
    val effectiveAddress = nonMintAccountInfo?.address?.takeIf { it.isNotBlank() }
        ?: tokenReview?.mint?.takeIf { it.isNotBlank() }
        ?: mint.orEmpty()

    val symbol = tokenReview?.marketQuality?.symbol?.takeIf { it.isNotBlank() }
    val name = tokenReview?.marketQuality?.name?.takeIf {
        it.isNotBlank() && !it.equals(symbol, ignoreCase = true)
    }

    val headerTitle = when {
        resolvedNonMint -> "Wallet / non-mint account"
        symbol != null && name != null -> "$symbol · $name"
        symbol != null -> symbol
        name != null -> name
        else -> "Token details"
    }

    val hasOriginalUrl = !originalUrl.isNullOrBlank()
    val hasContinueAction = onContinueToWebsite != null || (hasOriginalUrl && onScanAgain == null)
    val isLinkMode = hasContinueAction || (onGoBack != null && onScanAgain == null)

    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnBack by rememberUpdatedState(onGoBack ?: onDismiss)
    val currentOnContinue by rememberUpdatedState(onContinueToWebsite)
    val currentOnScanAgain by rememberUpdatedState(onScanAgain)
    val currentOnRetry by rememberUpdatedState(onRetry)
    val currentOnOpenUrl by rememberUpdatedState(onOpenUrl)

    var actionDispatched by remember { mutableStateOf(false) }
    var hasEverShown by remember { mutableStateOf(false) }

    val dispatchOnce: (() -> Unit) -> Unit = { action ->
        if (!actionDispatched) {
            actionDispatched = true
            action()
        }
    }
    val handleBack: () -> Unit = {
        dispatchOnce { currentOnBack() }
    }

    // Track initial presentation so we only recover if the sheet is reused while Hidden
    LaunchedEffect(sheetState.isVisible) {
        if (sheetState.isVisible) {
            hasEverShown = true
        }
    }

    // Recover from same-frame sheet replacement or Retry while sheetState was Hidden
    LaunchedEffect(originalUrl, isLoading) {
        if (isLoading) {
            actionDispatched = false
        }
        if (hasEverShown && !actionDispatched && !sheetState.isVisible && sheetState.currentValue == SheetValue.Hidden) {
            runCatching { sheetState.show() }
        }
    }

    // Safety release if a caller unexpectedly keeps the sheet mounted after an exit callback
    LaunchedEffect(actionDispatched) {
        if (actionDispatched) {
            delay(600L)
            actionDispatched = false
        }
    }

    var copiedAddress by remember(effectiveAddress) { mutableStateOf(false) }
    var technicalExpanded by remember(effectiveAddress) { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = handleBack,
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 1. Header: Symbol / Account title + copyable address on left + single-line ClusterBadge on right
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
                    if (effectiveAddress.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.clickable {
                                copiedAddress = copyTextToClipboard(
                                    context,
                                    if (resolvedNonMint) "Account address" else "Token mint",
                                    effectiveAddress,
                                )
                            },
                        ) {
                            Text(
                                text = if (copiedAddress) "Copied" else truncateAddress(effectiveAddress, 8, 6),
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
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                    if (!sourceLabel.isNullOrBlank()) {
                        Text(
                            text = sourceLabel,
                            style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                ClusterBadge(cluster = effectiveCluster)
            }

            HorizontalDivider(color = SunlitPalette.Border)

            // 2. Scroll-safe Body (weight keeps bottom action buttons pinned and clickable on all screens)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    isLoading -> {
                        TokenSheetSkeleton()
                    }

                    resolvedNonMint -> {
                        val effectiveNonMintInfo = nonMintAccountInfo ?: NonMintAccountInfo(
                            address = effectiveAddress,
                            cluster = effectiveCluster,
                            ownerProgramId = accountOwnerProgram?.takeIf { it.isNotBlank() }
                                ?: tokenReview?.tokenProgram?.takeIf {
                                    it.isNotBlank() && !it.equals("unknown", ignoreCase = true)
                                },
                            ownerLabel = accountKindLabel?.takeIf { it.isNotBlank() },
                            accountNote = tokenReview?.warnings?.firstOrNull(),
                        )
                        NonMintAccountBody(
                            info = effectiveNonMintInfo,
                            originalUrl = originalUrl,
                            technicalExpanded = technicalExpanded,
                            onToggleTechnical = { technicalExpanded = !technicalExpanded },
                            onOpenExplorer = {
                                if (effectiveAddress.isNotBlank()) {
                                    openExternalUrlSafely(
                                        context,
                                        uriHandler,
                                        solanaExplorerAddressUrl(effectiveAddress, effectiveCluster),
                                        currentOnOpenUrl,
                                    )
                                }
                            },
                        )
                    }

                    tokenReview != null -> {
                        TokenSheetDataBody(
                            review = tokenReview,
                            originalUrl = originalUrl,
                            resolvedFromPool = resolvedFromPool,
                            tokenMismatchOverride = tokenMismatchOverride,
                            technicalExpanded = technicalExpanded,
                            onToggleTechnical = {
                                if (onOpenTechnicalDetails != null) {
                                    onOpenTechnicalDetails(tokenReview)
                                } else {
                                    technicalExpanded = !technicalExpanded
                                }
                            },
                            onOpenCoinGecko = {
                                val targetUrl = tokenReview.attribution.url.ifBlank {
                                    GatolanaContract.COINGECKO_ATTRIBUTION_URL
                                }
                                openExternalUrlSafely(context, uriHandler, targetUrl, currentOnOpenUrl)
                            },
                            onOpenExplorer = {
                                openExternalUrlSafely(
                                    context,
                                    uriHandler,
                                    solanaExplorerAddressUrl(tokenReview.mint, tokenReview.cluster),
                                    currentOnOpenUrl,
                                )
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
                                        text = error ?: "Check the address and try again.",
                                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                                    )
                                }
                            }
                        }
                        if (onRetry != null) {
                            OutlinedButton(
                                onClick = {
                                    actionDispatched = false
                                    currentOnRetry?.invoke()
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = SecondaryButtonContainer,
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
                                Text("Retry", color = SunlitPalette.TextPrimary)
                            }
                        }
                    }
                }
            }

            // Optional source URL link when in QR/Direct mode and a source URL is present
            if (!isLinkMode && !originalUrl.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            dispatchOnce {
                                openExternalUrlSafely(context, uriHandler, originalUrl, currentOnOpenUrl)
                                currentOnDismiss()
                            }
                        }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Continue to website",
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

            // 3. Bottom Action Row (High-contrast buttons, always enabled even while isLoading == true)
            if (isLinkMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = handleBack,
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SecondaryButtonContainer,
                            contentColor = SunlitPalette.TextPrimary,
                        ),
                    ) {
                        Text(
                            text = "Go back",
                            style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    if (hasContinueAction) {
                        Button(
                            onClick = {
                                dispatchOnce {
                                    val continueCb = currentOnContinue
                                    if (continueCb != null) {
                                        continueCb()
                                    } else if (!originalUrl.isNullOrBlank()) {
                                        openExternalUrlSafely(context, uriHandler, originalUrl, currentOnOpenUrl)
                                        currentOnDismiss()
                                    }
                                }
                            },
                            enabled = true,
                            modifier = Modifier.weight(1.3f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SunlitPalette.Action,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(
                                text = "Continue to website",
                                style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onScanAgain != null) {
                        Button(
                            onClick = { dispatchOnce { currentOnScanAgain?.invoke() } },
                            enabled = true,
                            modifier = Modifier.weight(1.2f),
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
                                tint = Color.White,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Scan again",
                                style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = handleBack,
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SecondaryButtonContainer,
                            contentColor = SunlitPalette.TextPrimary,
                        ),
                    ) {
                        Text(
                            text = "Close",
                            style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

private fun isVerifiedNonMintReview(review: TokenReviewResponse?): Boolean {
    if (review == null) return false
    val prog = review.tokenProgram.trim().lowercase(Locale.US)
    if (prog == "non-mint" || prog == "non_mint" || prog == "wallet" || prog == "system" || prog == "program") {
        return true
    }
    if (prog == SYSTEM_PROGRAM_ID.lowercase(Locale.US)) {
        return true
    }
    return review.warnings.any { warning ->
        val lower = warning.lowercase(Locale.US)
        lower.contains("not an spl") ||
            lower.contains("not a token mint") ||
            lower.contains("non-mint account") ||
            lower.contains("wallet account")
    }
}

@Composable
private fun NonMintAccountBody(
    info: NonMintAccountInfo,
    originalUrl: String?,
    technicalExpanded: Boolean,
    onToggleTechnical: () -> Unit,
    onOpenExplorer: () -> Unit,
) {
    // Clear honest banner: never mislabel a wallet or program as a token mint
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SunlitPalette.ActionSoft,
        border = BorderStroke(1.dp, SunlitPalette.Action.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Rounded.AccountBalanceWallet,
                contentDescription = null,
                tint = SunlitPalette.Action,
                modifier = Modifier.size(18.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "Wallet / non-mint account",
                    style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.Action),
                )
                Text(
                    text = info.accountNote?.takeIf { it.isNotBlank() }
                        ?: "Verified on-chain as a non-mint Solana account. Token market metrics and mint permissions do not apply.",
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                )
            }
        }
    }

    // Account summary metrics
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SunlitPalette.SurfaceSubtle,
        border = BorderStroke(1.dp, SunlitPalette.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Account details",
                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
            )
            TabularMetricRow(
                label = "Account type",
                value = when {
                    !info.ownerLabel.isNullOrBlank() -> info.ownerLabel
                    info.isExecutable -> "Program account"
                    info.ownerProgramId == SYSTEM_PROGRAM_ID -> "Wallet (System)"
                    else -> "Non-mint account"
                },
                valueColor = SunlitPalette.TextPrimary,
            )
            info.solBalanceUi?.takeIf { it.isNotBlank() }?.let { sol ->
                val validSolUsdValue = info.solUsdValue?.takeIf { it.isFinite() && it > 0.0 }
                TabularMetricRow(
                    label = "SOL balance",
                    value = "$sol SOL",
                    valueColor = SunlitPalette.TextPrimary,
                )
                TabularMetricRow(
                    label = "Reference value",
                    value = validSolUsdValue?.let(::formatUsdPrice) ?: "Reference price unavailable",
                    valueColor = if (validSolUsdValue != null) SunlitPalette.TextPrimary else SunlitPalette.Warning,
                )
            }
            info.dataLengthBytes?.let { bytes ->
                TabularMetricRow(
                    label = "Account data",
                    value = "$bytes bytes",
                    valueColor = SunlitPalette.TextSecondary,
                )
            }
        }
    }

    // Expandable Technical details
    TechnicalDetailsExpandableHeader(
        expanded = technicalExpanded,
        onToggle = onToggleTechnical,
        trailing = null,
    )
    AnimatedVisibility(visible = technicalExpanded) {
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
                if (info.address.isNotBlank()) {
                    CopyableAddressRow(label = "Address", address = info.address, truncate = false)
                }
                info.ownerProgramId?.takeIf { it.isNotBlank() }?.let { owner ->
                    CopyableAddressRow(label = "Owner program", address = owner)
                }
                if (!originalUrl.isNullOrBlank()) {
                    Text(
                        text = "Source URL",
                        style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                    )
                    Text(
                        text = originalUrl,
                        style = SunlitMonoStyle.copy(color = SunlitPalette.TextPrimary),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenExplorer)
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Open in Solana Explorer ↗",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = SunlitPalette.Action,
                            textDecoration = TextDecoration.Underline,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun TokenSheetSkeleton() {
    val transition = rememberInfiniteTransition(label = "token_sheet_shimmer")
    val shimmerAlpha = transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "shimmer_alpha",
    )
    val alphaProvider = remember(shimmerAlpha) { { shimmerAlpha.value } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 220.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Loading on-chain details…",
            style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        // Price skeleton
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShimmerBox(width = 132.dp, height = 24.dp, alphaProvider = alphaProvider)
            ShimmerBox(width = 74.dp, height = 20.dp, alphaProvider = alphaProvider)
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
                Text(
                    text = "Market data",
                    style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
                )
                SkeletonTableRow("Liquidity", alphaProvider)
                SkeletonTableRow("24h volume", alphaProvider)
                SkeletonTableRow("Top 10 holders", alphaProvider)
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
                Text(
                    text = "Permissions",
                    style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
                )
                SkeletonTableRow("Mint authority", alphaProvider)
                SkeletonTableRow("Freeze authority", alphaProvider)
                SkeletonTableRow("Transfer fee", alphaProvider)
                SkeletonTableRow("Permanent delegate", alphaProvider)
            }
        }
    }
}

@Composable
private fun ShimmerBox(
    width: Dp,
    height: Dp,
    alphaProvider: () -> Float,
) {
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .graphicsLayer { alpha = alphaProvider() }
            .clip(RoundedCornerShape(6.dp))
            .background(SunlitPalette.Border),
    )
}

@Composable
private fun SkeletonTableRow(
    label: String,
    alphaProvider: () -> Float,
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
        ShimmerBox(width = 72.dp, height = 14.dp, alphaProvider = alphaProvider)
    }
}

@Composable
private fun TokenSheetDataBody(
    review: TokenReviewResponse,
    originalUrl: String?,
    resolvedFromPool: String?,
    tokenMismatchOverride: TokenIdentityMismatchInfo?,
    technicalExpanded: Boolean,
    onToggleTechnical: () -> Unit,
    onOpenCoinGecko: () -> Unit,
    onOpenExplorer: () -> Unit,
) {
    val mq = review.marketQuality
    val perms = review.existingTokenPermissions
    val isUnknownProgram = review.tokenProgram.equals("unknown", ignoreCase = true) && perms.isEmpty()

    val mintActive = perms.any { it.kind == "MINT_AUTHORITY_ACTIVE" }
    val freezeActive = perms.any { it.kind == "FREEZE_AUTHORITY_ACTIVE" }
    val permanentDelegateItem = perms.firstOrNull { it.kind == "PERMANENT_DELEGATE" }
    val permanentDelegateActive = permanentDelegateItem != null
    val transferFeeBps = perms.firstOrNull {
        it.kind == "TRANSFER_FEE_CONFIG" || it.transferFeeBps != null
    }?.transferFeeBps ?: 0

    val otherCriticalExtensions = perms.filter {
        it.kind in setOf(
            "TRANSFER_HOOK",
            "DEFAULT_ACCOUNT_STATE_FROZEN",
            "NON_TRANSFERABLE",
        ) || (it.severity == RiskSeverity.CRITICAL && it.kind != "PERMANENT_DELEGATE")
    }

    val tokenMismatch = tokenMismatchOverride ?: remember(
        review.mint,
        mq.symbol,
        mq.name,
        mq.largestPoolLiquidityUsd,
        mq.poolAgeDays,
        review.cluster,
    ) {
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

    // 1. Reference price + 24h change + Token Program badge (NEVER show $0.00 when null or non-positive!)
    val validReferencePrice = mq.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (validReferencePrice != null) {
            Text(
                text = formatUsdPrice(validReferencePrice),
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = SunlitPalette.TextPrimary,
                ),
                maxLines = 1,
                softWrap = false,
            )
        } else {
            Text(
                text = "Reference price unavailable",
                style = MaterialTheme.typography.titleSmall.copy(
                    color = SunlitPalette.Warning,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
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
            val isToken2022 = review.tokenProgram.contains("2022", ignoreCase = true) ||
                review.tokenProgram == TOKEN_2022_PROGRAM_ID
            SunlitPillBadge(
                text = if (isToken2022) "Token-2022" else "SPL",
                textColor = if (isToken2022) SunlitPalette.Warning else SunlitPalette.TextSecondary,
                containerColor = SunlitPalette.SurfaceSubtle,
                borderColor = SunlitPalette.Border,
            )
        }
    }

    // 2. Market data (Liquidity, 24h volume, Top 10 holders)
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
            Text(
                text = "Market data",
                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
            )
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

    // 3. Permissions (Mint authority, Freeze authority, Transfer fee, Permanent delegate)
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
            Text(
                text = "Permissions",
                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
            )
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
            TabularMetricRow(
                label = "Permanent delegate",
                value = when {
                    isUnknownProgram -> "Unknown"
                    permanentDelegateActive -> "Active"
                    else -> "None"
                },
                valueColor = when {
                    isUnknownProgram -> SunlitPalette.TextSecondary
                    permanentDelegateActive -> SunlitPalette.Critical
                    else -> SunlitPalette.Positive
                },
            )
        }
    }

    // Optional single-line critical extension alert when additional critical extensions exist
    if (otherCriticalExtensions.isNotEmpty()) {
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
                    text = "Extensions: ${otherCriticalExtensions.joinToString(", ") { it.title }}",
                    style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.Critical),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    // 4. Footer row: Expandable Technical details  |  Data by CoinGecko ↗
    TechnicalDetailsExpandableHeader(
        expanded = technicalExpanded,
        onToggle = onToggleTechnical,
        trailing = {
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
        },
    )

    // 5. Inline Expandable Technical details (raw program ID, full mint, source URL)
    AnimatedVisibility(visible = technicalExpanded) {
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
                CopyableAddressRow(label = "Mint", address = review.mint, truncate = false)
                CopyableAddressRow(
                    label = "Program ID",
                    address = resolveRawTokenProgramId(review.tokenProgram),
                )
                review.decimals?.let { dec ->
                    TabularMetricRow(
                        label = "Decimals",
                        value = dec.toString(),
                        valueColor = SunlitPalette.TextPrimary,
                    )
                }
                mq.poolAgeDays?.let { days ->
                    TabularMetricRow(
                        label = "Pool age",
                        value = formatPoolAgeDays(days),
                        valueColor = SunlitPalette.TextPrimary,
                    )
                }
                if (!resolvedFromPool.isNullOrBlank()) {
                    CopyableAddressRow(label = "Pool", address = resolvedFromPool)
                }
                if (!originalUrl.isNullOrBlank()) {
                    Text(
                        text = "Source URL",
                        style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                    )
                    Text(
                        text = originalUrl,
                        style = SunlitMonoStyle.copy(color = SunlitPalette.TextPrimary),
                    )
                }
                if (perms.isNotEmpty()) {
                    HorizontalDivider(color = SunlitPalette.Border)
                    Text(
                        text = "On-chain permissions (${perms.size})",
                        style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
                    )
                    perms.forEach { perm ->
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenExplorer)
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Open in Solana Explorer ↗",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = SunlitPalette.Action,
                            textDecoration = TextDecoration.Underline,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun TechnicalDetailsExpandableHeader(
    expanded: Boolean,
    onToggle: () -> Unit,
    trailing: (@Composable () -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 4.dp, horizontal = 2.dp),
        ) {
            Text(
                text = "Technical details",
                style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.Action),
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Collapse technical details" else "Expand technical details",
                tint = SunlitPalette.Action,
                modifier = Modifier.size(16.dp),
            )
        }
        trailing?.invoke()
    }
}

private fun resolveRawTokenProgramId(tokenProgram: String): String {
    val trimmed = tokenProgram.trim()
    return when {
        trimmed.length >= 32 -> trimmed
        trimmed.contains("2022", ignoreCase = true) -> TOKEN_2022_PROGRAM_ID
        trimmed.equals("spl", ignoreCase = true) || trimmed.contains("spl", ignoreCase = true) -> SPL_TOKEN_PROGRAM_ID
        trimmed.isBlank() -> "Unknown"
        else -> trimmed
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
