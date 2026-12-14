package app.gatolana.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.data.ApiResult
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.GateIntentParser
import app.gatolana.mobile.data.GateTarget
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.NormalizedReviewModel
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.ProxyApiClient
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.data.TokenReviewResponse
import app.gatolana.mobile.data.wireName
import app.gatolana.mobile.wallet.IndependentVerificationGate
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.Locale

object GateHandoffContract {
    const val ACTION_OPEN_FROM_GATE = "app.gatolana.mobile.ACTION_OPEN_FROM_GATE"
    const val EXTRA_RAW_INPUT = "extra_raw_input"
    const val EXTRA_ROUTE_TYPE = "extra_route_type"
    const val EXTRA_MULTISIG_PDA = "extra_multisig_pda"
    const val EXTRA_TX_INDEX = "extra_tx_index"
    const val EXTRA_CLUSTER = "extra_cluster"
    const val EXTRA_MINT = "extra_mint"

    const val ROUTE_PROPOSAL = "proposal"
    const val ROUTE_TOKEN = "token"
    const val ROUTE_SOLANA_PAY = "solana_pay"

    fun extractIncomingPayload(intent: Intent?): String? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_PROCESS_TEXT ->
                intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            Intent.ACTION_SEND ->
                intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            Intent.ACTION_VIEW ->
                intent.dataString
            ACTION_OPEN_FROM_GATE ->
                intent.getStringExtra(EXTRA_RAW_INPUT)
            else ->
                intent.getStringExtra(EXTRA_RAW_INPUT) ?: intent.dataString
        }?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun buildMainActivityHandoffIntent(context: Context, target: GateTarget): Intent {
        return Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_FROM_GATE
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_RAW_INPUT, target.rawInput)
            when (target) {
                is GateTarget.SquadsProposal -> {
                    putExtra(EXTRA_ROUTE_TYPE, ROUTE_PROPOSAL)
                    putExtra(EXTRA_MULTISIG_PDA, target.multisigPda)
                    putExtra(EXTRA_TX_INDEX, target.transactionIndex)
                    putExtra(EXTRA_CLUSTER, target.cluster.wireName())
                    putExtra(EXTRA_RAW_INPUT, target.toCanonicalUri())
                }
                is GateTarget.TokenInspection -> {
                    putExtra(EXTRA_ROUTE_TYPE, ROUTE_TOKEN)
                    putExtra(EXTRA_MINT, target.mint)
                    putExtra(EXTRA_CLUSTER, target.cluster.wireName())
                }
                is GateTarget.SolanaPayRequest -> {
                    putExtra(EXTRA_ROUTE_TYPE, ROUTE_SOLANA_PAY)
                    putExtra(EXTRA_CLUSTER, target.cluster.wireName())
                }
                is GateTarget.Unsupported -> Unit
            }
        }
    }
}

private sealed interface GateSheetState {
    data object Loading : GateSheetState
    data class TokenReady(val review: TokenReviewResponse) : GateSheetState
    data class ProposalReady(
        val target: GateTarget.SquadsProposal,
        val preview: NormalizedReviewModel?,
        val previewError: String?,
    ) : GateSheetState
    data class SolanaPayReady(
        val target: GateTarget.SolanaPayRequest,
        val tokenReview: TokenReviewResponse?,
    ) : GateSheetState
    data class Error(val title: String, val message: String) : GateSheetState
}

/**
 * Lightweight translucent Mobile Gate review sheet (ZERO background services).
 * Handles:
 * - ACTION_PROCESS_TEXT (highlighting a Solana mint or proposal URI in X / Telegram / Chrome)
 * - ACTION_SEND (sharing text containing a mint or proposal link)
 * - solana: and gatolana:// deep links
 *
 * Mint addresses route directly into P0 Mainnet Token Inspection.
 * gatolana://proposal?... links independently preview on-chain state and route into Squads Review.
 */
class GateActivity : ComponentActivity() {

    private val proxyApiClient by lazy { ProxyApiClient() }
    private val rpcClient by lazy { SolanaRpcClient() }
    private val verificationGate by lazy { IndependentVerificationGate(rpcClient) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        renderForIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        renderForIntent(intent)
    }

    private fun renderForIntent(incomingIntent: Intent?) {
        val rawPayload = GateHandoffContract.extractIncomingPayload(incomingIntent)
        val parsedTarget = GateIntentParser.parse(rawPayload)

        setContent {
            GateSunlitTheme {
                var sheetState by remember(rawPayload) { mutableStateOf<GateSheetState>(GateSheetState.Loading) }

                LaunchedEffect(parsedTarget) {
                    sheetState = loadTargetPreview(parsedTarget)
                }

                GateSheetOverlay(
                    target = parsedTarget,
                    state = sheetState,
                    onOpenInApp = {
                        startActivity(GateHandoffContract.buildMainActivityHandoffIntent(this@GateActivity, parsedTarget))
                        finish()
                    },
                    onOpenExternalUrl = { url ->
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    },
                    onDismiss = { finish() },
                )
            }
        }
    }

    private suspend fun loadTargetPreview(target: GateTarget): GateSheetState = withContext(Dispatchers.IO) {
        when (target) {
            is GateTarget.TokenInspection -> {
                when (val res = proxyApiClient.reviewToken(target.mint, target.cluster)) {
                    is ApiResult.Success -> GateSheetState.TokenReady(res.data)
                    is ApiResult.Failure -> {
                        val onChainFallback = fetchLocalMintFallback(target.mint, target.cluster, res.error.message)
                        if (onChainFallback != null) {
                            GateSheetState.TokenReady(onChainFallback)
                        } else {
                            GateSheetState.Error(
                                title = "Token inspection unavailable",
                                message = res.error.message,
                            )
                        }
                    }
                }
            }

            is GateTarget.SquadsProposal -> {
                val txIdx = target.transactionIndex.toULongOrNull()
                if (txIdx == null) {
                    GateSheetState.Error("Invalid proposal", "Invalid transaction index: ${target.transactionIndex}")
                } else {
                    val previewResult = runCatching {
                        verificationGate.reconstructOnChainProposal(
                            cluster = target.cluster,
                            multisigPda = target.multisigPda,
                            transactionIndex = txIdx,
                        ).review
                    }
                    GateSheetState.ProposalReady(
                        target = target,
                        preview = previewResult.getOrNull(),
                        previewError = previewResult.exceptionOrNull()?.message,
                    )
                }
            }

            is GateTarget.SolanaPayRequest -> {
                val tokenPreview = target.splTokenMint?.let { mint ->
                    when (val res = proxyApiClient.reviewToken(mint, target.cluster)) {
                        is ApiResult.Success -> res.data
                        is ApiResult.Failure -> fetchLocalMintFallback(mint, target.cluster, res.error.message)
                    }
                }
                GateSheetState.SolanaPayReady(target = target, tokenReview = tokenPreview)
            }

            is GateTarget.Unsupported -> GateSheetState.Error(
                title = "Unsupported selection",
                message = target.reason,
            )
        }
    }

    private suspend fun fetchLocalMintFallback(
        mint: String,
        cluster: SolanaCluster,
        proxyError: String,
    ): TokenReviewResponse? {
        val acc = runCatching { rpcClient.getAccountInfo(cluster, mint) }.getOrNull() ?: return null
        val decoded = runCatching { LocalSolanaPrimitives.decodeTokenMint(acc.data) }.getOrNull() ?: return null
        val tokenProgram = when (acc.owner) {
            LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> "token-2022"
            LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID -> "spl-token"
            else -> "unknown"
        }
        val perms = buildList {
            if (decoded.mintAuthority != null) {
                add(
                    PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "MINT_AUTHORITY_ACTIVE",
                        severity = RiskSeverity.MEDIUM,
                        title = "Mint authority active",
                        detail = decoded.mintAuthority,
                        mint = mint,
                    ),
                )
            }
            if (decoded.freezeAuthority != null) {
                add(
                    PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "FREEZE_AUTHORITY_ACTIVE",
                        severity = RiskSeverity.MEDIUM,
                        title = "Freeze authority active",
                        detail = decoded.freezeAuthority,
                        mint = mint,
                    ),
                )
            }
            if (decoded.transferFeeBps != null && decoded.transferFeeBps > 0) {
                add(
                    PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "TRANSFER_FEE_CONFIG",
                        severity = RiskSeverity.HIGH,
                        title = "Transfer fee active (${String.format(Locale.US, "%.2f%%", decoded.transferFeeBps / 100.0)})",
                        detail = "${decoded.transferFeeBps} bps",
                        mint = mint,
                        extensionTag = LocalSolanaPrimitives.EXT_TRANSFER_FEE_CONFIG,
                        transferFeeBps = decoded.transferFeeBps,
                    ),
                )
            }
            if (decoded.permanentDelegate != null) {
                add(
                    PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "PERMANENT_DELEGATE",
                        severity = RiskSeverity.CRITICAL,
                        title = "Permanent delegate active",
                        detail = decoded.permanentDelegate,
                        mint = mint,
                        extensionTag = LocalSolanaPrimitives.EXT_PERMANENT_DELEGATE,
                    ),
                )
            }
        }
        return TokenReviewResponse(
            ok = true,
            mint = mint,
            cluster = cluster,
            decimals = decoded.decimals,
            tokenProgram = tokenProgram,
            existingTokenPermissions = perms,
            marketQuality = MarketQualityInfo(
                mint = mint,
                referencePriceUsd = null,
                priceStatusMessage = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                dataTier = "offline-rpc",
                sourceCluster = SolanaCluster.MAINNET_BETA,
                fetchedAtIso = Instant.now().toString(),
                attribution = CoinGeckoAttribution(),
            ),
            warnings = listOf("Worker market proxy unavailable ($proxyError); verified mint permissions directly via RPC."),
            attribution = CoinGeckoAttribution(),
        )
    }
}

private object GateColors {
    val Canvas = Color(0xFFF5F7FB)
    val Surface = Color(0xFFFFFFFF)
    val PrimaryText = Color(0xFF111827)
    val SecondaryText = Color(0xFF64748B)
    val Action = Color(0xFF2457E6)
    val Positive = Color(0xFF087F5B)
    val Warning = Color(0xFFA16207)
    val Critical = Color(0xFFC62828)
    val Border = Color(0xFFE2E8F0)
}

@Composable
private fun GateSunlitTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = GateColors.Action,
            background = GateColors.Canvas,
            surface = GateColors.Surface,
            onPrimary = Color.White,
            onBackground = GateColors.PrimaryText,
            onSurface = GateColors.PrimaryText,
            error = GateColors.Critical,
            outline = GateColors.Border,
        ),
        content = content,
    )
}

@Composable
private fun GateSheetOverlay(
    target: GateTarget,
    state: GateSheetState,
    onOpenInApp: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x66111827))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = GateColors.Surface,
            border = BorderStroke(1.dp, GateColors.Border),
            shadowElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Gatolana Gate",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = GateColors.PrimaryText,
                        )
                        Text(
                            text = "Independent pre-sign inspection · No background service",
                            style = MaterialTheme.typography.labelSmall,
                            color = GateColors.SecondaryText,
                        )
                    }
                    ClusterTag(
                        cluster = when (target) {
                            is GateTarget.SquadsProposal -> target.cluster
                            is GateTarget.TokenInspection -> target.cluster
                            is GateTarget.SolanaPayRequest -> target.cluster
                            is GateTarget.Unsupported -> SolanaCluster.MAINNET_BETA
                        },
                    )
                }

                HorizontalDivider(color = GateColors.Border)

                when (state) {
                    is GateSheetState.Loading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp,
                                color = GateColors.Action,
                            )
                            Text(
                                text = "Fetching on-chain & market verification…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = GateColors.SecondaryText,
                            )
                        }
                    }

                    is GateSheetState.TokenReady -> {
                        val r = state.review
                        Text(
                            text = "${r.marketQuality.symbol ?: "Token"} (${r.tokenProgram})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = GateColors.PrimaryText,
                        )
                        Text(
                            text = r.mint,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = GateColors.SecondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        GateMetricRow(
                            label = "Reference price",
                            value = r.marketQuality.referencePriceUsd?.let {
                                "$${String.format(Locale.US, "%.6f", it)}"
                            } ?: GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                            valueColor = if (r.marketQuality.referencePriceUsd != null) {
                                GateColors.PrimaryText
                            } else {
                                GateColors.Warning
                            },
                        )
                        r.marketQuality.largestPoolLiquidityUsd?.let {
                            GateMetricRow("Largest pool liquidity", "$${String.format(Locale.US, "%,.0f", it)}")
                        }
                        r.marketQuality.volume24hUsd?.let {
                            GateMetricRow("24h volume", "$${String.format(Locale.US, "%,.0f", it)}")
                        }
                        r.marketQuality.poolAgeDays?.let {
                            GateMetricRow("Pool age", "${String.format(Locale.US, "%.1f", it)} days")
                        }
                        r.marketQuality.top10HolderSharePct?.let {
                            GateMetricRow("Top 10 holder share", "${String.format(Locale.US, "%.1f%%", it)}")
                        }

                        if (r.existingTokenPermissions.isNotEmpty()) {
                            Text(
                                text = "Existing token permissions",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = GateColors.PrimaryText,
                            )
                            r.existingTokenPermissions.forEach { perm ->
                                val tint = when (perm.severity) {
                                    RiskSeverity.CRITICAL -> GateColors.Critical
                                    RiskSeverity.HIGH -> GateColors.Warning
                                    else -> GateColors.SecondaryText
                                }
                                Text(
                                    text = "• ${perm.title}: ${perm.detail}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tint,
                                )
                            }
                        } else {
                            Text(
                                text = "No risky mint or Token-2022 extension permissions detected.",
                                style = MaterialTheme.typography.bodySmall,
                                color = GateColors.Positive,
                            )
                        }

                        Text(
                            text = r.attribution.text,
                            style = MaterialTheme.typography.labelSmall,
                            color = GateColors.Action,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier.clickable { onOpenExternalUrl(r.attribution.url) },
                        )
                    }

                    is GateSheetState.ProposalReady -> {
                        val preview = state.preview
                        Text(
                            text = preview?.headline ?: "Squads v4 Proposal #${state.target.transactionIndex}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = GateColors.PrimaryText,
                        )
                        Text(
                            text = "Multisig: ${state.target.multisigPda}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = GateColors.SecondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (preview != null) {
                            Text(
                                text = "Verified locally on-chain · Status: ${preview.lifecycle.proposalStatus} (${preview.lifecycle.approvalsCount}/${preview.lifecycle.threshold})",
                                style = MaterialTheme.typography.bodySmall,
                                color = GateColors.Positive,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = preview.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = GateColors.PrimaryText,
                            )
                            if (preview.proposalPermissionChanges.isNotEmpty()) {
                                Text(
                                    text = "Warning: ${preview.proposalPermissionChanges.size} permission change(s) inside this proposal.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = GateColors.Critical,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        } else {
                            Text(
                                text = state.previewError ?: "Open in Gatolana to load full on-chain Squads review.",
                                style = MaterialTheme.typography.bodySmall,
                                color = GateColors.Warning,
                            )
                        }
                    }

                    is GateSheetState.SolanaPayReady -> {
                        Text(
                            text = state.target.label ?: "Solana Payment Request",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = GateColors.PrimaryText,
                        )
                        GateMetricRow("Recipient", state.target.recipient)
                        state.target.amount?.let { GateMetricRow("Requested amount", it) }
                        state.target.splTokenMint?.let { GateMetricRow("SPL Mint", it) }
                        Text(
                            text = "Gatolana never blind-signs URI requests. Open full review to verify before signing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = GateColors.SecondaryText,
                        )
                    }

                    is GateSheetState.Error -> {
                        Text(
                            text = state.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = GateColors.Critical,
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = GateColors.SecondaryText,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, GateColors.Border),
                    ) {
                        Text("Dismiss", color = GateColors.PrimaryText)
                    }
                    if (target !is GateTarget.Unsupported) {
                        Button(
                            onClick = onOpenInApp,
                            modifier = Modifier.weight(1.4f),
                            colors = ButtonDefaults.buttonColors(containerColor = GateColors.Action),
                        ) {
                            Text(
                                text = when (target) {
                                    is GateTarget.SquadsProposal -> "Review & Sign"
                                    is GateTarget.TokenInspection -> "Open in Gatolana"
                                    is GateTarget.SolanaPayRequest -> "Review Request"
                                    is GateTarget.Unsupported -> "Open"
                                },
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClusterTag(cluster: SolanaCluster) {
    val label = if (cluster == SolanaCluster.DEVNET) "DEVNET" else "MAINNET"
    val bg = if (cluster == SolanaCluster.DEVNET) Color(0xFFFEF3C7) else Color(0xFFDBEAFE)
    val fg = if (cluster == SolanaCluster.DEVNET) GateColors.Warning else GateColors.Action
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = fg,
        )
    }
}

@Composable
private fun GateMetricRow(
    label: String,
    value: String,
    valueColor: Color = GateColors.PrimaryText,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = GateColors.SecondaryText,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
