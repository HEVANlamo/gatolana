package app.gatolana.mobile.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.QrCodeScanner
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.browser.SuspiciousWebsiteInfo
import app.gatolana.mobile.browser.SuspiciousWebsiteSheet
import app.gatolana.mobile.data.InstantTokenSheetState
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.NonMintAccountInfo
import app.gatolana.mobile.ui.components.QrScannerView
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.TokenResultSheet
import app.gatolana.mobile.ui.components.readClipboardText
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette

private val ScanSecondaryButtonContainer = Color(0xFFF3F4F6)

/**
 * UI state contract for the consumer production [ScanScreen].
 */
data class ScanUiState(
    val selectedCluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    val isQrScannerOpen: Boolean = false,
    val isCheckingInput: Boolean = false,
    val tokenSheetState: InstantTokenSheetState? = null,
    val nonMintAccountInfo: NonMintAccountInfo? = null,
    val suspiciousSiteSheet: SuspiciousWebsiteInfo? = null,
    val unsupportedInputError: String? = null,
    val statusBannerMessage: String? = null,
)

/**
 * Consumer production Scan tab:
 * - Minimal banking header ("Scan")
 * - Immediate CameraX + ZXing QR scanner trigger
 * - Single-line "Paste address, link, or transaction" field with [ Check ] button and imePadding()
 * - Opens expanded [TokenResultSheet] or review sheet immediately on decode/check with zero scrolling.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    state: ScanUiState,
    onOpenQrScanner: () -> Unit,
    onCloseQrScanner: () -> Unit,
    onQrDecoded: (String) -> Unit,
    onSubmitInput: (String) -> Unit,
    onDismissTokenSheet: () -> Unit,
    onScanAgain: () -> Unit,
    modifier: Modifier = Modifier,
    onRetryToken: ((String, SolanaCluster) -> Unit)? = null,
    onContinueToWebsite: ((String) -> Unit)? = null,
    onDismissSuspiciousSite: () -> Unit = {},
    onProceedSuspiciousSite: (() -> Unit)? = null,
    onDismissUnsupportedError: () -> Unit = {},
    onDismissBanner: () -> Unit = {},
    onOpenExternalUrl: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var inputText by rememberSaveable { mutableStateOf("") }
    var localInputError by remember { mutableStateOf<String?>(null) }

    val rawStatusBanner = state.statusBannerMessage?.trim()?.takeIf { it.isNotEmpty() }
    var dismissedBannerMessage by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(rawStatusBanner) {
        if (rawStatusBanner == null) {
            dismissedBannerMessage = null
        }
    }
    val visibleStatusBanner = rawStatusBanner?.takeIf { it != dismissedBannerMessage }

    // Immediately show full-screen CameraX + ZXing scanner when open; closes on first decoded frame
    if (state.isQrScannerOpen) {
        QrScannerView(
            onQrDecoded = { payload ->
                dismissedBannerMessage = null
                onCloseQrScanner()
                onQrDecoded(payload)
            },
            onClose = onCloseQrScanner,
            title = "Scan",
            modifier = modifier,
        )
        return
    }

    // Single active modal sheet slot (priority: SuspiciousWebsite > TokenResult > UnsupportedError)
    // Prevents stacked ModalBottomSheetDialog scrims and keys each sheet on its request identity.
    val suspiciousInfo = state.suspiciousSiteSheet
    val sheet = state.tokenSheetState?.takeIf { it.isVisible }
    val unsupportedMessage = state.unsupportedInputError?.trim()?.takeIf { it.isNotEmpty() }
    val hasActiveSheet = suspiciousInfo != null || sheet != null || unsupportedMessage != null

    LaunchedEffect(hasActiveSheet) {
        if (hasActiveSheet) {
            keyboardController?.hide()
        }
    }

    when {
        suspiciousInfo != null -> {
            key(suspiciousInfo.url, suspiciousInfo.domainLabel) {
                SuspiciousWebsiteSheet(
                    info = suspiciousInfo,
                    onGoBack = onDismissSuspiciousSite,
                    onProceedAnyway = onProceedSuspiciousSite,
                    onDismiss = onDismissSuspiciousSite,
                )
            }
        }

        sheet != null -> {
            val targetMint = sheet.mint ?: sheet.tokenReview?.mint
            key(sheet.decisionKey, targetMint, sheet.originalUrl, sheet.cluster) {
                TokenResultSheet(
                    isLoading = sheet.isLoading,
                    mint = targetMint,
                    cluster = sheet.cluster,
                    tokenReview = sheet.tokenReview,
                    error = sheet.error,
                    originalUrl = sheet.originalUrl,
                    onDismiss = onDismissTokenSheet,
                    onScanAgain = onScanAgain,
                    onRetry = if (!targetMint.isNullOrBlank() && onRetryToken != null) {
                        { onRetryToken(targetMint, sheet.cluster) }
                    } else {
                        null
                    },
                    onOpenUrl = onOpenExternalUrl,
                    onContinueToWebsite = if (!sheet.originalUrl.isNullOrBlank() && onContinueToWebsite != null) {
                        { onContinueToWebsite(sheet.originalUrl) }
                    } else {
                        null
                    },
                    onGoBack = onDismissTokenSheet,
                    isNonMintAccount = sheet.isNonMintAccount,
                    nonMintAccountInfo = state.nonMintAccountInfo,
                    accountOwnerProgram = sheet.accountOwnerProgram,
                    accountKindLabel = sheet.accountKindLabel,
                )
            }
        }

        unsupportedMessage != null -> {
            key(unsupportedMessage) {
                val errorSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ModalBottomSheet(
                    onDismissRequest = onDismissUnsupportedError,
                    sheetState = errorSheetState,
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
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = SunlitPalette.Critical,
                                    modifier = Modifier.size(22.dp),
                                )
                                Text(
                                    text = "Unable to check input",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        color = SunlitPalette.TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                )
                            }
                            IconButton(onClick = onDismissUnsupportedError) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss",
                                    tint = SunlitPalette.TextSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        HorizontalDivider(color = SunlitPalette.Border)

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SunlitPalette.CriticalSoft,
                            border = BorderStroke(1.dp, SunlitPalette.Critical.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = unsupportedMessage,
                                style = MaterialTheme.typography.bodyMedium.copy(color = SunlitPalette.TextPrimary),
                                modifier = Modifier.padding(12.dp),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = {
                                    onDismissUnsupportedError()
                                    onScanAgain()
                                },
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

                            OutlinedButton(
                                onClick = onDismissUnsupportedError,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(vertical = 12.dp),
                                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = ScanSecondaryButtonContainer,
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
    }

    val submitCurrentInput: () -> Unit = {
        val trimmed = inputText.trim()
        if (trimmed.isEmpty()) {
            localInputError = "Paste an address, link, or transaction."
        } else {
            localInputError = null
            dismissedBannerMessage = null
            keyboardController?.hide()
            onSubmitInput(trimmed)
        }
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header: "Scan" + active network badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Scan",
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ClusterBadge(cluster = state.selectedCluster)
            }

            // Optional dismissible status / error banner (48dp touch target, local + host dismiss)
            if (visibleStatusBanner != null) {
                val isErrorBanner = isScanStatusBannerError(visibleStatusBanner)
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

            // Primary QR Scanner Card
            SunlitCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(SunlitPalette.ActionSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            tint = SunlitPalette.Action,
                            modifier = Modifier.size(30.dp),
                        )
                    }

                    Text(
                        text = "Scan QR code",
                        style = MaterialTheme.typography.titleMedium.copy(color = SunlitPalette.TextPrimary),
                    )

                    Text(
                        text = "Check Solana token mints, website links, payment requests, and proposals.",
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                    )

                    Button(
                        onClick = {
                            dismissedBannerMessage = null
                            onOpenQrScanner()
                        },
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
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Open camera",
                            style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // Single-line Paste Input + [ Check ] Button
            SunlitCard {
                Text(
                    text = "Check manually",
                    style = MaterialTheme.typography.titleMedium.copy(color = SunlitPalette.TextPrimary),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = {
                            inputText = it
                            localInputError = null
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(
                                text = "Paste address, link, or transaction",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = SunlitPalette.TextSecondary,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        textStyle = SunlitMonoStyle,
                        singleLine = true,
                        isError = localInputError != null,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submitCurrentInput() }),
                        trailingIcon = {
                            if (inputText.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        inputText = ""
                                        localInputError = null
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Clear",
                                        tint = SunlitPalette.TextSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        readClipboardText(context)?.let { pasted ->
                                            inputText = pasted
                                            localInputError = null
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
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SunlitPalette.Action,
                            unfocusedBorderColor = SunlitPalette.BorderStrong,
                            focusedContainerColor = SunlitPalette.Surface,
                            unfocusedContainerColor = SunlitPalette.Surface,
                        ),
                    )

                    Button(
                        onClick = submitCurrentInput,
                        enabled = inputText.trim().isNotEmpty() && !state.isCheckingInput,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 15.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SunlitPalette.Action,
                            contentColor = Color.White,
                            disabledContainerColor = SunlitPalette.Border,
                            disabledContentColor = SunlitPalette.TextSecondary,
                        ),
                    ) {
                        if (state.isCheckingInput) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = SunlitPalette.TextSecondary,
                            )
                        } else {
                            Text(
                                text = "Check",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    color = if (inputText.trim().isNotEmpty()) Color.White else SunlitPalette.TextSecondary,
                                ),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                if (!localInputError.isNullOrBlank()) {
                    Text(
                        text = localInputError!!,
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Critical),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

private fun isScanStatusBannerError(message: String): Boolean {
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
