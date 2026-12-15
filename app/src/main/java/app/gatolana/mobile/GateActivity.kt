package app.gatolana.mobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.browser.DefaultBrowserManager
import app.gatolana.mobile.browser.DomainRiskLabel
import app.gatolana.mobile.browser.DomainStatusBadge
import app.gatolana.mobile.browser.SuspiciousWebsiteInfo
import app.gatolana.mobile.browser.SuspiciousWebsiteSheet
import app.gatolana.mobile.browser.TokenIdentityMismatchCard
import app.gatolana.mobile.data.ApiResult
import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.ConfirmationOutcome
import app.gatolana.mobile.data.GateIntentParser
import app.gatolana.mobile.data.GateInvocationSource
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
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.TokenReviewResponse
import app.gatolana.mobile.data.wireName
import app.gatolana.mobile.security.DomainAnalysisResult
import app.gatolana.mobile.security.DomainTrustLabel
import app.gatolana.mobile.security.FakeTokenDetector
import app.gatolana.mobile.security.LocalDomainAnalyzer
import app.gatolana.mobile.security.RouteDestination
import app.gatolana.mobile.security.RoutedUrlDecision
import app.gatolana.mobile.security.UnifiedUrlRouter
import app.gatolana.mobile.security.UrlClassification
import app.gatolana.mobile.solana.review.AssetChangeAnalyzer
import app.gatolana.mobile.solana.review.InstructionResolver
import app.gatolana.mobile.solana.review.MintPermissionSnapshot
import app.gatolana.mobile.solana.review.PermissionAnalyzer
import app.gatolana.mobile.solana.review.ResolvedAccountKey
import app.gatolana.mobile.solana.squads.SquadsAddressTableLookup
import app.gatolana.mobile.solana.squads.SquadsCompiledInstruction
import app.gatolana.mobile.solana.wire.DecodedWireEnvelope
import app.gatolana.mobile.solana.wire.VersionedMessageDecoder
import app.gatolana.mobile.ui.components.GatolanaSymbolCanvas
import app.gatolana.mobile.ui.components.NonMintAccountInfo
import app.gatolana.mobile.ui.components.TokenResultSheet
import app.gatolana.mobile.ui.theme.SunlitPalette
import app.gatolana.mobile.ui.theme.SunlitTheme
import app.gatolana.mobile.wallet.IndependentVerificationGate
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import app.gatolana.mobile.wallet.SeekerConnectWalletBridge
import com.funkatronics.encoders.Base58
import com.solanamobile.seekerconnect.SeekerConnect
import com.solanamobile.seekerconnect.SeekerConnectConfig
import com.solanamobile.seekerconnect.SeekerConnectException
import com.solanamobile.seekerconnect.SeekerConnectPresenter
import com.solanamobile.seekerconnect.SeekerSignAndSendOptions
import com.solanamobile.seekerconnect.android.MwaSeekerLink
import com.solanamobile.seekerconnect.android.SharedPreferencesAuthorizationCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

object GateHandoffContract {
    const val ACTION_OPEN_FROM_GATE = "app.gatolana.mobile.ACTION_OPEN_FROM_GATE"
    const val EXTRA_RAW_INPUT = "extra_raw_input"
    const val EXTRA_ROUTE_TYPE = "extra_route_type"
    const val EXTRA_MULTISIG_PDA = "extra_multisig_pda"
    const val EXTRA_TX_INDEX = "extra_tx_index"
    const val EXTRA_CLUSTER = "extra_cluster"
    const val EXTRA_MINT = "extra_mint"
    const val EXTRA_ORIGINAL_URL = "extra_original_url"
    const val EXTRA_APPROVED_DECISION_KEY = "app.gatolana.mobile.EXTRA_APPROVED_DECISION_KEY"
    const val EXTRA_APPROVED_HANDOFF_NONCE = "app.gatolana.mobile.EXTRA_APPROVED_HANDOFF_NONCE"

    const val ROUTE_PROPOSAL = "proposal"
    const val ROUTE_TOKEN = "token"
    const val ROUTE_SOLANA_PAY = "solana_pay"
    const val ROUTE_RAW_TX = "raw_tx"

    private const val GATOLANA_WORKER_HOST = "gatolana-worker.hiehie3829.workers.dev"
    private const val APPROVED_NONCE_TTL_MS = 60_000L
    private const val MAX_APPROVED_NONCES = 32

    private data class ApprovedNavigationEntry(
        val url: String,
        val decisionKey: String,
        val createdAtMs: Long,
    )

    private val approvedNavLock = Any()
    private val approvedNavigations = LinkedHashMap<String, ApprovedNavigationEntry>()

    /**
     * Registers an in-process, single-use random nonce authorizing [MainActivity] to bypass
     * re-prompting for a user-approved URL from [GateActivity]. Prevents external apps from
     * forging deterministic decision keys via exported [MainActivity] intents.
     */
    fun registerApprovedNavigation(url: String, decisionKey: String): String {
        val cleanUrl = url.trim()
        val cleanKey = decisionKey.trim()
        val now = System.currentTimeMillis()
        val nonce = UUID.randomUUID().toString()
        synchronized(approvedNavLock) {
            pruneExpiredApprovedNavigationsLocked(now)
            while (approvedNavigations.size >= MAX_APPROVED_NONCES) {
                val oldestKey = approvedNavigations.keys.firstOrNull() ?: break
                approvedNavigations.remove(oldestKey)
            }
            approvedNavigations[nonce] = ApprovedNavigationEntry(
                url = cleanUrl,
                decisionKey = cleanKey,
                createdAtMs = now,
            )
        }
        return nonce
    }

    /**
     * Consumes and validates a one-time [nonce] previously created by [registerApprovedNavigation].
     * Returns the approved decision key only if the nonce exists, is unexpired, and matches [url].
     */
    fun consumeApprovedDecisionKey(nonce: String?, url: String): String? {
        val cleanNonce = nonce?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val cleanUrl = url.trim()
        val now = System.currentTimeMillis()
        val entry = synchronized(approvedNavLock) {
            pruneExpiredApprovedNavigationsLocked(now)
            approvedNavigations.remove(cleanNonce)
        } ?: return null
        if (now - entry.createdAtMs > APPROVED_NONCE_TTL_MS) return null
        if (!entry.url.equals(cleanUrl, ignoreCase = false)) return null
        return entry.decisionKey.takeIf { it.isNotBlank() }
    }

    private fun pruneExpiredApprovedNavigationsLocked(now: Long) {
        val iter = approvedNavigations.entries.iterator()
        while (iter.hasNext()) {
            val next = iter.next()
            if (now - next.value.createdAtMs > APPROVED_NONCE_TTL_MS) {
                iter.remove()
            }
        }
    }

    fun extractInvocationSource(intent: Intent?): GateInvocationSource {
        if (intent == null) return GateInvocationSource.DEEP_LINK
        val fromRouter = runCatching {
            intent.getBooleanExtra(DefaultBrowserManager.EXTRA_GATOLANA_FROM_ROUTER, false)
        }.getOrDefault(false)
        return when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> GateInvocationSource.PROCESS_TEXT
            Intent.ACTION_SEND -> GateInvocationSource.SHARE_SEND
            Intent.ACTION_VIEW -> {
                when (intent.data?.scheme?.lowercase()) {
                    "http", "https" -> {
                        val host = intent.data?.host?.lowercase()
                        val path = intent.data?.path?.lowercase().orEmpty()
                        val isGatolanaAppLink = host == GATOLANA_WORKER_HOST && (
                            path.startsWith("/proposal") ||
                                path.startsWith("/token") ||
                                path.startsWith("/review")
                            )
                        if (isGatolanaAppLink) {
                            GateInvocationSource.DEEP_LINK
                        } else {
                            GateInvocationSource.LINK_CLICK
                        }
                    }
                    "solana" -> GateInvocationSource.SOLANA_URI
                    "gatolana" -> GateInvocationSource.DEEP_LINK
                    else -> if (fromRouter) GateInvocationSource.LINK_CLICK else GateInvocationSource.DEEP_LINK
                }
            }
            else -> if (fromRouter) GateInvocationSource.LINK_CLICK else GateInvocationSource.DEEP_LINK
        }
    }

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

    fun buildMainBrowserHandoffIntent(
        context: Context,
        url: String,
        approvedDecisionKey: String? = null,
        isCustomTab: Boolean = false,
    ): Intent = Intent(context, MainActivity::class.java).apply {
        action = BrowserRouterActivity.ACTION_OPEN_BROWSER_URL
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_SINGLE_TOP or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_NO_ANIMATION
        putExtra(DefaultBrowserManager.EXTRA_OPEN_BROWSER_URL, url)
        putExtra(DefaultBrowserManager.EXTRA_GATOLANA_FROM_ROUTER, true)
        putExtra(DefaultBrowserManager.EXTRA_GATOLANA_BYPASS_ROUTER, true)
        if (isCustomTab) {
            putExtra(BrowserRouterActivity.EXTRA_IS_CUSTOM_TAB, true)
        }
        approvedDecisionKey?.takeIf { it.isNotBlank() }?.let { key ->
            val nonce = registerApprovedNavigation(url = url, decisionKey = key)
            putExtra(EXTRA_APPROVED_HANDOFF_NONCE, nonce)
        }
    }

    fun buildMainActivityHandoffIntent(
        context: Context,
        target: GateTarget,
        resolvedMintOverride: String? = null,
    ): Intent {
        return Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_FROM_GATE
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(EXTRA_RAW_INPUT, target.rawInput)
            target.originalUrl?.let { putExtra(EXTRA_ORIGINAL_URL, it) }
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
                    putExtra(EXTRA_RAW_INPUT, target.mint)
                }
                is GateTarget.PoolUrlTarget -> {
                    val effectiveMint = resolvedMintOverride ?: target.poolAddress
                    putExtra(EXTRA_ROUTE_TYPE, ROUTE_TOKEN)
                    putExtra(EXTRA_MINT, effectiveMint)
                    putExtra(EXTRA_CLUSTER, target.cluster.wireName())
                    putExtra(EXTRA_RAW_INPUT, resolvedMintOverride ?: target.originalUrl)
                }
                is GateTarget.SolanaPayRequest -> {
                    putExtra(EXTRA_ROUTE_TYPE, ROUTE_SOLANA_PAY)
                    putExtra(EXTRA_CLUSTER, target.cluster.wireName())
                }
                is GateTarget.RawTransactionReview -> {
                    putExtra(EXTRA_ROUTE_TYPE, ROUTE_RAW_TX)
                    putExtra(EXTRA_CLUSTER, target.cluster.wireName())
                }
                else -> Unit
            }
        }
    }
}

private data class DecodedRawTxPreview(
    val target: GateTarget.RawTransactionReview,
    val txBytes: ByteArray,
    val txVersionLabel: String,
    val feePayer: String?,
    val instructionCount: Int,
    val programLabels: List<String>,
    val assetChanges: List<AssetChangeItem>,
    val permissionChanges: List<PermissionItem>,
    val existingTokenPermissions: List<PermissionItem>,
    val warnings: List<String>,
    val exceedsPacketLimit: Boolean,
)

private data class GateSigningStatus(
    val state: SubmissionState = SubmissionState.IDLE,
    val message: String? = null,
    val signature: String? = null,
    val cluster: SolanaCluster = SolanaCluster.DEVNET,
)

private sealed interface GateSheetState {
    data class Loading(val statusLabel: String) : GateSheetState
    data class TokenReady(
        val review: TokenReviewResponse,
        val sourcePlatform: String? = null,
        val resolvedFromPool: String? = null,
    ) : GateSheetState
    data class NonMintAccountReady(
        val info: NonMintAccountInfo,
        val sourcePlatform: String? = null,
    ) : GateSheetState
    data class ProposalReady(
        val target: GateTarget.SquadsProposal,
        val preview: NormalizedReviewModel?,
        val previewError: String?,
    ) : GateSheetState
    data class SolanaPayReady(
        val target: GateTarget.SolanaPayRequest,
        val tokenReview: TokenReviewResponse?,
        val solPriceUsd: Double?,
    ) : GateSheetState
    data class RawTxReady(
        val preview: DecodedRawTxPreview,
    ) : GateSheetState
    data class WebsiteReady(
        val target: GateTarget.WebsiteCheck,
        val analysis: DomainAnalysisResult,
    ) : GateSheetState
    data class Error(
        val title: String,
        val message: String,
    ) : GateSheetState
}

private data class ActiveGateContext(
    val requestToken: Long,
    val invocationSource: GateInvocationSource,
    val rawPayload: String?,
    val routedDecision: RoutedUrlDecision?,
    val parsedTarget: GateTarget,
    val isSecurityWarning: Boolean,
    val isCustomTab: Boolean = false,
)

/**
 * Translucent Mobile Gate bottom-sheet Activity (zero background services).
 * Uses `launchMode="singleTop"` with `taskAffinity=""` and `autoRemoveFromRecents="true"`
 * so external `NEW_TASK` links never pull MainActivity behind the sheet, and
 * `finish()` / `finishAndRemoveTask()` returns directly to the calling app.
 */
class GateActivity : ComponentActivity() {

    companion object {
        private const val TAG = "GateActivity"
        private const val COLD_START_BOUNCE_WINDOW_MS = 5_500L
        private const val STALE_MWA_RETRY_DELAY_MS = 450L
    }

    private val proxyApiClient by lazy { ProxyApiClient() }
    private val rpcClient by lazy { SolanaRpcClient() }
    private val verificationGate by lazy { IndependentVerificationGate(rpcClient) }

    private var activeLoadJob: Job? = null
    private var activeSigningJob: Job? = null
    private var activeRequestToken: Long = 0L
    private var isDismissingOrHandingOff: Boolean = false
    private var activeGateContext by mutableStateOf<ActiveGateContext?>(null)
    private var activeSheetState by mutableStateOf<GateSheetState>(GateSheetState.Loading("Checking input…"))
    private var activeSigningStatus by mutableStateOf(GateSigningStatus())

    private val json by lazy {
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }
    }

    private val mwaIdentity by lazy {
        SeekerConnectWalletBridge.buildDappIdentity(BuildConfig.DAPP_IDENTITY_URI)
    }

    private val mwaLink by lazy { MwaSeekerLink(application) }

    private val devnetAuthCache by lazy {
        SharedPreferencesAuthorizationCache(application, SeekerConnectWalletBridge.AUTH_CACHE_DEVNET)
    }

    private val mainnetAuthCache by lazy {
        SharedPreferencesAuthorizationCache(application, SeekerConnectWalletBridge.AUTH_CACHE_MAINNET)
    }

    private val devnetSeekerConnect by lazy {
        SeekerConnect(
            SeekerConnectConfig(
                identity = mwaIdentity,
                chain = "solana:devnet",
            ),
            mwaLink,
            devnetAuthCache,
            SeekerConnectPresenter.None,
        )
    }

    private val mainnetSeekerConnect by lazy {
        SeekerConnect(
            SeekerConnectConfig(
                identity = mwaIdentity,
                chain = "solana:mainnet",
            ),
            mwaLink,
            mainnetAuthCache,
            SeekerConnectPresenter.None,
        )
    }

    private fun seekerClientFor(cluster: SolanaCluster): SeekerConnect<ComponentActivity> = when (cluster) {
        SolanaCluster.DEVNET -> devnetSeekerConnect
        SolanaCluster.MAINNET_BETA -> mainnetSeekerConnect
    }

    private fun authCacheFor(cluster: SolanaCluster): SharedPreferencesAuthorizationCache = when (cluster) {
        SolanaCluster.DEVNET -> devnetAuthCache
        SolanaCluster.MAINNET_BETA -> mainnetAuthCache
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    dismissAndFinish()
                }
            },
        )
        applyIncomingIntent(intent)
        installGateContent()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (isFinishing || isDestroyed) return
        setIntent(intent)
        applyIncomingIntent(intent)
    }

    override fun onDestroy() {
        cancelActiveJobs()
        super.onDestroy()
    }

    private fun applyIncomingIntent(incomingIntent: Intent?) {
        isDismissingOrHandingOff = false
        cancelActiveJobs()
        val invocationSource = GateHandoffContract.extractInvocationSource(incomingIntent)
        val rawPayload = GateHandoffContract.extractIncomingPayload(incomingIntent)
        val routedDecision = rawPayload?.let { UnifiedUrlRouter.route(it, invocationSource) }
        val parsedTarget = routedDecision?.parsedTarget ?: GateIntentParser.parse(rawPayload, invocationSource)
        val isSecurityWarning = parsedTarget is GateTarget.WebsiteCheck && (
            routedDecision?.destination == RouteDestination.SECURITY_WARNING ||
                parsedTarget.classification == UrlClassification.BLOCKLISTED ||
                parsedTarget.classification == UrlClassification.SUSPICIOUS
            )
        val isCustomTab = runCatching {
            incomingIntent?.getBooleanExtra(BrowserRouterActivity.EXTRA_IS_CUSTOM_TAB, false) == true
        }.getOrDefault(false)

        val requestToken = ++activeRequestToken
        activeSigningStatus = GateSigningStatus(cluster = clusterOf(parsedTarget))
        activeGateContext = ActiveGateContext(
            requestToken = requestToken,
            invocationSource = invocationSource,
            rawPayload = rawPayload,
            routedDecision = routedDecision,
            parsedTarget = parsedTarget,
            isSecurityWarning = isSecurityWarning,
            isCustomTab = isCustomTab,
        )

        if (!isSecurityWarning) {
            startTargetLoad(parsedTarget, requestToken)
        }
    }

    private fun startTargetLoad(
        target: GateTarget,
        requestToken: Long = activeRequestToken,
    ) {
        activeLoadJob?.cancel()
        activeLoadJob = null
        activeSheetState = GateSheetState.Loading(loadingCaptionFor(target))
        activeLoadJob = lifecycleScope.launch {
            try {
                val result = loadTargetPreview(target)
                if (isActive &&
                    !isDismissingOrHandingOff &&
                    !isFinishing &&
                    !isDestroyed &&
                    requestToken == activeRequestToken
                ) {
                    activeSheetState = result
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    private fun cancelActiveLoad() {
        activeRequestToken++
        activeLoadJob?.cancel()
        activeLoadJob = null
    }

    private fun cancelActiveJobs() {
        cancelActiveLoad()
        activeSigningJob?.cancel()
        activeSigningJob = null
    }

    private fun dismissAndFinish() {
        if (isDismissingOrHandingOff || isFinishing || isDestroyed) return
        isDismissingOrHandingOff = true
        cancelActiveJobs()
        finishWithoutAnimation()
    }

    private fun finishWithoutAnimation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        if (!isFinishing) {
            if (isTaskRoot) {
                finishAndRemoveTask()
            } else {
                finish()
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun installGateContent() {
        setContent {
            SunlitTheme {
                val gateContext = activeGateContext
                if (gateContext == null) {
                    LaunchedEffect(Unit) {
                        finishWithoutAnimation()
                    }
                    return@SunlitTheme
                }

                val invocationSource = gateContext.invocationSource
                val routedDecision = gateContext.routedDecision
                val parsedTarget = gateContext.parsedTarget

                key(gateContext.requestToken) {
                    // 1. Security warnings (BLOCKLISTED / SUSPICIOUS) render SuspiciousWebsiteSheet
                    if (gateContext.isSecurityWarning) {
                        // Transparent fail-safe backdrop in GateActivity's own window so any tap
                        // closes the Activity immediately if the Dialog ever detaches early.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { dismissAndFinish() },
                        )
                        val websiteTarget = parsedTarget as GateTarget.WebsiteCheck
                        val analysis = websiteTarget.analysis
                            ?: routedDecision?.domainAnalysis
                            ?: LocalDomainAnalyzer.analyze(websiteTarget.url)
                        val riskLabel = analysis.trustLabel.toDomainRiskLabel()
                        val suspiciousInfo = SuspiciousWebsiteInfo(
                            host = analysis.normalizedHost.ifBlank { websiteTarget.host },
                            url = websiteTarget.url,
                            domainLabel = riskLabel,
                            headline = if (riskLabel == DomainRiskLabel.BLOCKLISTED) {
                                "Blocklisted website"
                            } else {
                                "Suspicious website"
                            },
                            reasons = analysis.reasons.ifEmpty { listOf(analysis.summary) },
                            matchedKnownDomain = analysis.resemblesKnownDomain,
                            simulationOnly = false,
                        )
                        SuspiciousWebsiteSheet(
                            info = suspiciousInfo,
                            onGoBack = { dismissAndFinish() },
                            onProceedAnyway = if (riskLabel == DomainRiskLabel.SUSPICIOUS) {
                                { continueToApprovedWebsite(websiteTarget.url, routedDecision) }
                            } else {
                                null
                            },
                            onDismiss = { dismissAndFinish() },
                        )
                    } else {
                        val sheetState = activeSheetState
                        val signingStatus = activeSigningStatus

                        // 2. Token, Pool, and Account inspections render shared TokenResultSheet
                        if (parsedTarget is GateTarget.TokenInspection || parsedTarget is GateTarget.PoolUrlTarget) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { dismissAndFinish() },
                            )
                            val httpOriginalUrl = parsedTarget.originalUrl?.takeIf {
                                DefaultBrowserManager.isHttpOrHttpsUrl(it)
                            }
                            val initialAddress = when (parsedTarget) {
                                is GateTarget.TokenInspection -> parsedTarget.mint
                                is GateTarget.PoolUrlTarget -> parsedTarget.poolAddress
                                else -> null
                            }
                            val effectiveMint = when (sheetState) {
                                is GateSheetState.TokenReady -> sheetState.review.mint
                                is GateSheetState.NonMintAccountReady -> sheetState.info.address
                                else -> initialAddress
                            }
                            val effectiveCluster = when (sheetState) {
                                is GateSheetState.TokenReady -> sheetState.review.cluster
                                is GateSheetState.NonMintAccountReady -> sheetState.info.cluster
                                else -> clusterOf(parsedTarget)
                            }
                            val sourceLabel = when (sheetState) {
                                is GateSheetState.TokenReady -> sheetState.sourcePlatform
                                is GateSheetState.NonMintAccountReady -> sheetState.sourcePlatform
                                else -> (parsedTarget as? GateTarget.TokenInspection)?.sourcePlatform
                                    ?: (parsedTarget as? GateTarget.PoolUrlTarget)?.dex
                            }

                            TokenResultSheet(
                                isLoading = sheetState is GateSheetState.Loading,
                                mint = effectiveMint,
                                cluster = effectiveCluster,
                                tokenReview = (sheetState as? GateSheetState.TokenReady)?.review,
                                error = (sheetState as? GateSheetState.Error)?.let { "${it.title}: ${it.message}" },
                                originalUrl = httpOriginalUrl,
                                onDismiss = { dismissAndFinish() },
                                onScanAgain = null,
                                onRetry = {
                                    startTargetLoad(
                                        target = parsedTarget,
                                        requestToken = gateContext.requestToken,
                                    )
                                },
                                onOpenUrl = { url -> openUrlInGatolanaBrowser(url) },
                                onContinueToWebsite = if (httpOriginalUrl != null) {
                                    { continueToApprovedWebsite(httpOriginalUrl, routedDecision) }
                                } else {
                                    null
                                },
                                onGoBack = { dismissAndFinish() },
                                isNonMintAccount = sheetState is GateSheetState.NonMintAccountReady,
                                nonMintAccountInfo = (sheetState as? GateSheetState.NonMintAccountReady)?.info,
                                sourceLabel = sourceLabel,
                                resolvedFromPool = (sheetState as? GateSheetState.TokenReady)?.resolvedFromPool,
                            )
                        } else {
                            // 3. Squads proposals, Solana Pay, raw transactions, and general checks
                            // rendered directly inside GateActivity's own translucent window (zero nested Dialog).
                            GateModalBottomSheet(
                                target = parsedTarget,
                                invocationSource = invocationSource,
                                state = sheetState,
                                signingStatus = signingStatus,
                                onContinueToWebsite = { url ->
                                    continueToApprovedWebsite(url, routedDecision)
                                },
                                onOpenInApp = { resolvedMint ->
                                    openTargetInMainApp(
                                        target = parsedTarget,
                                        resolvedMintOverride = resolvedMint,
                                    )
                                },
                                onContinueToWallet = {
                                    val tokenForSigning = gateContext.requestToken
                                    when (val current = sheetState) {
                                        is GateSheetState.RawTxReady -> {
                                            activeSigningJob?.cancel()
                                            activeSigningJob = lifecycleScope.launch {
                                                val finalStatus = submitRawTransactionViaMwa(
                                                    cluster = current.preview.target.cluster,
                                                    unsignedTxBytes = current.preview.txBytes,
                                                    onStateChange = { next ->
                                                        if (isActive &&
                                                            !isDismissingOrHandingOff &&
                                                            !isFinishing &&
                                                            !isDestroyed &&
                                                            tokenForSigning == activeRequestToken
                                                        ) {
                                                            activeSigningStatus = next
                                                        }
                                                    },
                                                )
                                                if (isActive &&
                                                    !isDismissingOrHandingOff &&
                                                    !isFinishing &&
                                                    !isDestroyed &&
                                                    tokenForSigning == activeRequestToken
                                                ) {
                                                    activeSigningStatus = finalStatus
                                                }
                                            }
                                        }
                                        is GateSheetState.SolanaPayReady -> {
                                            val pay = current.target
                                            val lamports = if (pay.splTokenMint == null) {
                                                parseSolAmountToLamports(pay.amount)
                                            } else {
                                                null
                                            }
                                            if (lamports != null && lamports > 0L) {
                                                activeSigningJob?.cancel()
                                                activeSigningJob = lifecycleScope.launch {
                                                    val finalStatus = submitSolanaPayTransferViaMwa(
                                                        target = pay,
                                                        lamports = lamports,
                                                        onStateChange = { next ->
                                                            if (isActive &&
                                                                !isDismissingOrHandingOff &&
                                                                !isFinishing &&
                                                                !isDestroyed &&
                                                                tokenForSigning == activeRequestToken
                                                            ) {
                                                                activeSigningStatus = next
                                                            }
                                                        },
                                                    )
                                                    if (isActive &&
                                                        !isDismissingOrHandingOff &&
                                                        !isFinishing &&
                                                        !isDestroyed &&
                                                        tokenForSigning == activeRequestToken
                                                    ) {
                                                        activeSigningStatus = finalStatus
                                                    }
                                                }
                                            } else {
                                                // Hand off SPL or amount-less solana: URI to external wallet if present, else Gatolana app
                                                if (!isDismissingOrHandingOff && !isFinishing && !isDestroyed) {
                                                    isDismissingOrHandingOff = true
                                                    cancelActiveJobs()
                                                    try {
                                                        val openedExternal = pay.originalUrl?.let { openExternalSolanaUri(it) } == true
                                                        if (!openedExternal) {
                                                            runCatching {
                                                                startActivity(
                                                                    GateHandoffContract.buildMainActivityHandoffIntent(
                                                                        context = this@GateActivity,
                                                                        target = parsedTarget,
                                                                    ),
                                                                )
                                                            }.onFailure { err ->
                                                                Log.w(TAG, "Failed to hand off Solana Pay target to MainActivity", err)
                                                            }
                                                        }
                                                    } finally {
                                                        finishWithoutAnimation()
                                                    }
                                                }
                                            }
                                        }
                                        else -> {
                                            openTargetInMainApp(
                                                target = parsedTarget,
                                                resolvedMintOverride = null,
                                            )
                                        }
                                    }
                                },
                                onOpenExternalUrl = { url ->
                                    openUrlInGatolanaBrowser(url)
                                },
                                onDismiss = { dismissAndFinish() },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun openTargetInMainApp(
        target: GateTarget,
        resolvedMintOverride: String?,
    ) {
        if (isDismissingOrHandingOff || isFinishing || isDestroyed) return
        isDismissingOrHandingOff = true
        cancelActiveJobs()
        try {
            runCatching {
                startActivity(
                    GateHandoffContract.buildMainActivityHandoffIntent(
                        context = this,
                        target = target,
                        resolvedMintOverride = resolvedMintOverride,
                    ),
                )
            }.onFailure { err ->
                Log.w(TAG, "Failed to hand off Gate target to MainActivity", err)
            }
        } finally {
            finishWithoutAnimation()
        }
    }

    private fun loadingCaptionFor(target: GateTarget): String = when (target) {
        is GateTarget.PoolUrlTarget -> "Resolving pool & loading token data…"
        is GateTarget.TokenInspection -> if (target.verifyAccountType) {
            "Checking account on-chain…"
        } else {
            "Loading market & token data…"
        }
        is GateTarget.SquadsProposal -> "Loading proposal on-chain…"
        is GateTarget.SolanaPayRequest -> "Checking payment request…"
        is GateTarget.RawTransactionReview -> "Decoding transaction…"
        is GateTarget.WebsiteCheck -> "Checking website domain…"
        else -> "Checking input…"
    }

    private suspend fun loadTargetPreview(target: GateTarget): GateSheetState = withContext(Dispatchers.IO) {
        when (target) {
            is GateTarget.TokenInspection -> loadTokenReview(
                mint = target.mint,
                cluster = target.cluster,
                sourcePlatform = target.sourcePlatform,
                resolvedFromPool = null,
                verifyAccountType = target.verifyAccountType,
            )

            is GateTarget.PoolUrlTarget -> resolvePoolToTokenReview(target)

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
                val solPriceUsd = if (target.splTokenMint == null) {
                    when (val mkt = proxyApiClient.getMarketTokens(listOf(LocalSolanaPrimitives.WRAPPED_SOL_MINT))) {
                        is ApiResult.Success -> mkt.data.tokens[LocalSolanaPrimitives.WRAPPED_SOL_MINT]?.referencePriceUsd
                        is ApiResult.Failure -> null
                    }
                } else {
                    null
                }
                GateSheetState.SolanaPayReady(
                    target = target,
                    tokenReview = tokenPreview,
                    solPriceUsd = solPriceUsd,
                )
            }

            is GateTarget.RawTransactionReview -> analyzeRawTransaction(target)

            is GateTarget.WebsiteCheck -> {
                val analysis = target.analysis ?: LocalDomainAnalyzer.analyze(target.url)
                GateSheetState.WebsiteReady(
                    target = target,
                    analysis = analysis,
                )
            }

            is GateTarget.Unsupported -> GateSheetState.Error(
                title = "Unsupported link or input",
                message = target.reason,
            )

            else -> GateSheetState.Error(
                title = "Unsupported input",
                message = "Could not inspect this payload.",
            )
        }
    }

    private suspend fun loadTokenReview(
        mint: String,
        cluster: SolanaCluster,
        sourcePlatform: String?,
        resolvedFromPool: String?,
        verifyAccountType: Boolean = false,
    ): GateSheetState {
        if (verifyAccountType) {
            val accountCheck = runCatching { rpcClient.getAccountInfo(cluster, mint) }
            if (accountCheck.isSuccess) {
                val acc = accountCheck.getOrNull()
                val isRealMint = acc != null && isMintAccount(acc.owner, acc.data)
                if (!isRealMint) {
                    val solBalanceUi = acc?.let {
                        IndependentVerificationGate.formatUnits(it.lamports.coerceAtLeast(0L).toULong(), 9)
                    }
                    val solPriceUsd = if (solBalanceUi != null) {
                        when (val mkt = proxyApiClient.getMarketTokens(listOf(LocalSolanaPrimitives.WRAPPED_SOL_MINT))) {
                            is ApiResult.Success -> mkt.data.tokens[LocalSolanaPrimitives.WRAPPED_SOL_MINT]?.referencePriceUsd
                            is ApiResult.Failure -> null
                        }
                    } else {
                        null
                    }
                    val solUsdValue = if (solBalanceUi != null && solPriceUsd != null && solPriceUsd > 0.0) {
                        solBalanceUi.toDoubleOrNull()?.times(solPriceUsd)
                    } else {
                        null
                    }
                    val ownerLabel = when {
                        acc == null -> "Wallet / unfunded account"
                        acc.executable -> "Program account"
                        acc.owner == LocalSolanaPrimitives.SYSTEM_PROGRAM_ID -> "Wallet (System)"
                        acc.owner == LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID -> "SPL Token account (non-mint)"
                        acc.owner == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> "Token-2022 account (non-mint)"
                        else -> "Non-mint account"
                    }
                    val accountNote = when {
                        acc == null ->
                            "No SPL or Token-2022 mint found at this address on ${cluster.wireName()}. Displayed as a wallet or unfunded account, not a token mint."
                        acc.executable ->
                            "Verified on-chain as an executable Solana program, not a token mint."
                        acc.owner == LocalSolanaPrimitives.SYSTEM_PROGRAM_ID ->
                            "Verified on-chain as a System wallet account, not a token mint."
                        else ->
                            "Verified on-chain as a non-mint Solana account. Token market metrics and mint permissions do not apply."
                    }
                    return GateSheetState.NonMintAccountReady(
                        info = NonMintAccountInfo(
                            address = mint,
                            cluster = cluster,
                            ownerProgramId = acc?.owner ?: LocalSolanaPrimitives.SYSTEM_PROGRAM_ID,
                            ownerLabel = ownerLabel,
                            solBalanceUi = solBalanceUi,
                            solUsdValue = solUsdValue,
                            isExecutable = acc?.executable == true,
                            dataLengthBytes = acc?.data?.size,
                            accountNote = accountNote,
                        ),
                        sourcePlatform = sourcePlatform,
                    )
                }
            }
        }

        return when (val res = proxyApiClient.reviewToken(mint, cluster)) {
            is ApiResult.Success -> GateSheetState.TokenReady(
                review = res.data,
                sourcePlatform = sourcePlatform,
                resolvedFromPool = resolvedFromPool,
            )
            is ApiResult.Failure -> {
                val onChainFallback = fetchLocalMintFallback(mint, cluster, res.error.message)
                if (onChainFallback != null) {
                    GateSheetState.TokenReady(
                        review = onChainFallback,
                        sourcePlatform = sourcePlatform,
                        resolvedFromPool = resolvedFromPool,
                    )
                } else {
                    GateSheetState.Error(
                        title = "Token review unavailable",
                        message = res.error.message,
                    )
                }
            }
        }
    }

    /**
     * Resolves a DexScreener or GeckoTerminal pool URL via Worker `/v1/market/resolve-pool`,
     * with direct on-chain mint detection and pool-search fallback so pool links work reliably.
     */
    private suspend fun resolvePoolToTokenReview(poolTarget: GateTarget.PoolUrlTarget): GateSheetState {
        val platformLabel = when (poolTarget.dex.lowercase()) {
            "dexscreener" -> "dexscreener.com"
            "geckoterminal" -> "geckoterminal.com"
            "raydium" -> "raydium.io"
            "axiom" -> "axiom.trade"
            "photon" -> "photon-sol.tinyastro.io"
            "gmgn" -> "gmgn.ai"
            else -> poolTarget.dex
        }

        // Primary path: shared ProxyApiClient /v1/market/resolve-pool (returns full TokenReviewResponse in 1 hop)
        when (
            val apiRes = proxyApiClient.resolvePoolUrl(
                dex = poolTarget.dex,
                pool = poolTarget.poolAddress,
                originalUrl = poolTarget.originalUrl,
            )
        ) {
            is ApiResult.Success -> {
                val data = apiRes.data
                val embedded = data.resolvedTokenReview
                if (embedded != null && GateIntentParser.isValidSolanaPublicKey(embedded.mint)) {
                    return GateSheetState.TokenReady(
                        review = embedded,
                        sourcePlatform = platformLabel,
                        resolvedFromPool = poolTarget.poolAddress,
                    )
                }
                val mint = data.resolvedMint
                if (mint != null && GateIntentParser.isValidSolanaPublicKey(mint)) {
                    return loadTokenReview(
                        mint = mint,
                        cluster = poolTarget.cluster,
                        sourcePlatform = platformLabel,
                        resolvedFromPool = poolTarget.poolAddress,
                    )
                }
            }
            is ApiResult.Failure -> Unit
        }

        val baseUrl = proxyApiClient.resolvedBaseUrl
        val encodedPool = URLEncoder.encode(poolTarget.poolAddress, Charsets.UTF_8.name())
        val encodedDex = URLEncoder.encode(poolTarget.dex, Charsets.UTF_8.name())

        // Secondary query without url param in case query params caused strict URL validation rejection
        val body = httpGetString("$baseUrl/v1/market/resolve-pool?dex=$encodedDex&pool=$encodedPool")
        if (body != null) {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            if (root != null) {
                val embeddedReview = extractEmbeddedTokenReview(root)
                if (embeddedReview != null) {
                    return GateSheetState.TokenReady(
                        review = embeddedReview,
                        sourcePlatform = platformLabel,
                        resolvedFromPool = poolTarget.poolAddress,
                    )
                }
                val resolvedMint = extractResolvedMintFromJson(root)
                if (resolvedMint != null && GateIntentParser.isValidSolanaPublicKey(resolvedMint)) {
                    return loadTokenReview(
                        mint = resolvedMint,
                        cluster = poolTarget.cluster,
                        sourcePlatform = platformLabel,
                        resolvedFromPool = poolTarget.poolAddress,
                    )
                }
            }
        }

        // Fallback A: Some dexscreener.com/solana/<addr> links point directly to a token mint
        val directMintCheck = runCatching {
            val acc = rpcClient.getAccountInfo(poolTarget.cluster, poolTarget.poolAddress)
            if (acc != null && isMintAccount(acc.owner, acc.data)) {
                poolTarget.poolAddress
            } else {
                null
            }
        }.getOrNull()
        if (directMintCheck != null) {
            return loadTokenReview(
                mint = directMintCheck,
                cluster = poolTarget.cluster,
                sourcePlatform = platformLabel,
                resolvedFromPool = null,
            )
        }

        // Fallback B: Try /v1/market/pools/search?query=<poolAddress>
        val searchBody = httpGetString("$baseUrl/v1/market/pools/search?query=$encodedPool")
        if (searchBody != null) {
            val searchRoot = runCatching { json.parseToJsonElement(searchBody).jsonObject }.getOrNull()
            val searchMint = searchRoot?.let { extractResolvedMintFromJson(it) }
            if (searchMint != null && GateIntentParser.isValidSolanaPublicKey(searchMint)) {
                return loadTokenReview(
                    mint = searchMint,
                    cluster = poolTarget.cluster,
                    sourcePlatform = platformLabel,
                    resolvedFromPool = poolTarget.poolAddress,
                )
            }
        }

        return GateSheetState.Error(
            title = "Pool not resolved",
            message = "Could not resolve pool ${truncateShort(poolTarget.poolAddress)} to a Solana token mint. You can cancel or continue to the website.",
        )
    }

    private fun isMintAccount(owner: String, data: ByteArray): Boolean {
        val isTokenProgram = owner == LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID ||
            owner == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID
        if (!isTokenProgram) return false
        if (data.size == 82) return true
        return data.size > 166 && (data[165].toInt() and 0xFF) == 1
    }

    private fun extractEmbeddedTokenReview(root: JsonObject): TokenReviewResponse? {
        val candidates = listOfNotNull(
            root["tokenReview"] as? JsonObject,
            root["review"] as? JsonObject,
            root.takeIf { it.containsKey("tokenProgram") && it.containsKey("marketQuality") && it.containsKey("mint") },
        )
        for (obj in candidates) {
            val decoded = runCatching {
                json.decodeFromString<TokenReviewResponse>(obj.toString())
            }.getOrNull()
            if (decoded != null && GateIntentParser.isValidSolanaPublicKey(decoded.mint)) {
                return decoded
            }
        }
        return null
    }

    private fun extractResolvedMintFromJson(obj: JsonObject): String? {
        val preferredKeys = listOf("baseTokenMint", "baseMint", "tokenMint", "mint", "base_token_mint", "base_mint")
        for (key in preferredKeys) {
            val value = (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!value.isNullOrBlank() && GateIntentParser.isValidSolanaPublicKey(value)) {
                return value
            }
        }
        val nestedContainers = listOf("pool", "token", "data", "result", "baseToken")
        for (containerKey in nestedContainers) {
            val child = obj[containerKey] as? JsonObject ?: continue
            val nested = extractResolvedMintFromJson(child)
            if (nested != null) return nested
        }
        return null
    }

    private fun httpGetString(urlStr: String): String? {
        return runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 12_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Gatolana-Android/${BuildConfig.VERSION_NAME}")
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    /**
     * Locally decodes Legacy or Versioned v0 wire transactions (`gatolana://review-tx`),
     * resolves Address Lookup Tables, and analyzes asset changes, permission changes,
     * and existing Token-2022 mint permissions before signing.
     */
    private suspend fun analyzeRawTransaction(target: GateTarget.RawTransactionReview): GateSheetState {
        val txBytes = runCatching { Base64.getDecoder().decode(target.transactionBase64) }.getOrNull()
            ?: return GateSheetState.Error("Invalid transaction", "Could not decode base64 transaction bytes.")

        val exceedsLimit = txBytes.size > LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES
        val envelope = runCatching { VersionedMessageDecoder.decodeAnyWireTransaction(txBytes) }
            .getOrElse { err ->
                return GateSheetState.Error(
                    title = "Invalid Solana transaction",
                    message = err.message ?: "Wire transaction could not be decoded.",
                )
            }

        val warnings = mutableListOf<String>()
        if (exceedsLimit) {
            warnings.add("Transaction size (${txBytes.size} bytes) exceeds 1,232-byte Solana packet limit.")
        }

        val txVersionLabel: String
        val staticAccounts: List<ResolvedAccountKey>
        val compiledInstructions: List<SquadsCompiledInstruction>
        val altLookups: List<SquadsAddressTableLookup>

        when (envelope) {
            is DecodedWireEnvelope.Legacy -> {
                txVersionLabel = "Legacy"
                val msg = envelope.transaction.message
                val hdr = msg.header
                val writableSigners = hdr.numRequiredSignatures - hdr.numReadonlySignedAccounts
                val nonSignerStart = hdr.numRequiredSignatures
                val writableNonSigners = (msg.accountKeys.size - nonSignerStart) - hdr.numReadonlyUnsignedAccounts
                staticAccounts = msg.accountKeys.mapIndexed { idx, key ->
                    val isSigner = idx < hdr.numRequiredSignatures
                    val isWritable = if (isSigner) {
                        idx < writableSigners
                    } else {
                        (idx - nonSignerStart) < writableNonSigners
                    }
                    ResolvedAccountKey(pubkey = key, isSigner = isSigner, isWritable = isWritable)
                }
                compiledInstructions = msg.instructions.map { ix ->
                    SquadsCompiledInstruction(
                        programIdIndex = ix.programIdIndex,
                        accountIndexes = ix.accountKeyIndexes,
                        data = ix.data,
                    )
                }
                altLookups = emptyList()
            }

            is DecodedWireEnvelope.VersionedV0 -> {
                txVersionLabel = "Versioned v0"
                val msg = envelope.transaction.message
                val hdr = msg.header
                val writableSigners = hdr.numRequiredSignatures - hdr.numReadonlySignedAccounts
                val nonSignerStart = hdr.numRequiredSignatures
                val writableNonSigners = (msg.staticAccountKeys.size - nonSignerStart) - hdr.numReadonlyUnsignedAccounts
                staticAccounts = msg.staticAccountKeys.mapIndexed { idx, key ->
                    val isSigner = idx < hdr.numRequiredSignatures
                    val isWritable = if (isSigner) {
                        idx < writableSigners
                    } else {
                        (idx - nonSignerStart) < writableNonSigners
                    }
                    ResolvedAccountKey(pubkey = key, isSigner = isSigner, isWritable = isWritable)
                }
                compiledInstructions = msg.compiledInstructions.map { ix ->
                    SquadsCompiledInstruction(
                        programIdIndex = ix.programIdIndex,
                        accountIndexes = ix.accountKeyIndexes,
                        data = ix.data,
                    )
                }
                altLookups = msg.addressTableLookups.map { alt ->
                    SquadsAddressTableLookup(
                        accountKey = alt.accountKey,
                        writableIndexes = alt.writableIndexes,
                        readonlyIndexes = alt.readonlyIndexes,
                    )
                }
            }
        }

        // Resolve ALT tables from RPC if present
        val lookupTablesByKey = LinkedHashMap<String, List<String>>()
        if (altLookups.isNotEmpty()) {
            val altKeys = altLookups.map { it.accountKey }.distinct()
            val altAccounts = runCatching { rpcClient.getMultipleAccounts(target.cluster, altKeys) }.getOrNull()
            altKeys.forEachIndexed { i, key ->
                val data = altAccounts?.getOrNull(i)?.data
                if (data != null) {
                    runCatching { InstructionResolver.parseAddressLookupTableAddresses(data) }
                        .getOrNull()
                        ?.let { lookupTablesByKey[key] = it }
                }
            }
        }

        val (resolvedMeta, resolvedInstructions) = InstructionResolver.resolveCompiledInstructions(
            staticAccounts = staticAccounts,
            instructions = compiledInstructions,
            addressTableLookups = altLookups,
            lookupTablesByKey = lookupTablesByKey,
        )
        warnings.addAll(resolvedMeta.warnings)

        val feePayer = staticAccounts.firstOrNull()?.pubkey

        // First-pass asset analysis to discover referenced mints
        val initialAssets = AssetChangeAnalyzer.analyze(
            instructions = resolvedInstructions,
            vaultPda = feePayer.orEmpty(),
            cluster = target.cluster,
        )
        val referencedMints = initialAssets.referencedMints
            .filter { GateIntentParser.isValidSolanaPublicKey(it) }
            .toList()

        // Fetch CoinGecko market quality for referenced mints
        val marketByMint = LinkedHashMap<String, MarketQualityInfo>()
        if (referencedMints.isNotEmpty()) {
            when (val mktRes = proxyApiClient.getMarketTokens(referencedMints)) {
                is ApiResult.Success -> marketByMint.putAll(mktRes.data.tokens)
                is ApiResult.Failure -> Unit
            }
        }

        // Fetch on-chain Mint accounts for Token-2022 / SPL existing permissions
        val mintSnapshots = mutableListOf<MintPermissionSnapshot>()
        val nonNativeMints = referencedMints.filter { it != LocalSolanaPrimitives.WRAPPED_SOL_MINT }
        if (nonNativeMints.isNotEmpty()) {
            val mintAccounts = runCatching { rpcClient.getMultipleAccounts(target.cluster, nonNativeMints) }.getOrNull()
            nonNativeMints.forEachIndexed { idx, mintAddr ->
                val acc = mintAccounts?.getOrNull(idx) ?: return@forEachIndexed
                val program = when (acc.owner) {
                    LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> "token-2022"
                    LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID -> "spl-token"
                    else -> return@forEachIndexed
                }
                runCatching {
                    MintPermissionSnapshot.fromRawMintAccountBytes(mintAddr, program, acc.data)
                }.getOrNull()?.let { mintSnapshots.add(it) }
            }
        }

        val assetResult = AssetChangeAnalyzer.analyze(
            instructions = resolvedInstructions,
            vaultPda = feePayer.orEmpty(),
            cluster = target.cluster,
            marketQualityByMint = marketByMint,
        )
        val permResult = PermissionAnalyzer.analyze(
            instructions = resolvedInstructions,
            mintSnapshots = mintSnapshots,
        )

        warnings.addAll(assetResult.warnings)
        warnings.addAll(permResult.warnings)

        val unknownPrograms = resolvedInstructions.filter { it.programLabel == "Unknown Program" }
        if (unknownPrograms.isNotEmpty()) {
            warnings.add("${unknownPrograms.size} instruction(s) call unrecognized program(s).")
        }

        return GateSheetState.RawTxReady(
            DecodedRawTxPreview(
                target = target,
                txBytes = txBytes,
                txVersionLabel = txVersionLabel,
                feePayer = feePayer,
                instructionCount = resolvedInstructions.size,
                programLabels = resolvedInstructions.map { it.programLabel }.distinct(),
                assetChanges = assetResult.assetChanges,
                permissionChanges = permResult.proposalPermissionChanges,
                existingTokenPermissions = permResult.existingTokenPermissions,
                warnings = warnings.distinct(),
                exceedsPacketLimit = exceedsLimit,
            ),
        )
    }

    private suspend fun <T> executeMwaWithStaleRetry(
        cluster: SolanaCluster,
        block: suspend () -> T,
    ): T {
        val client = seekerClientFor(cluster)
        val authCache = authCacheFor(cluster)
        val hadCachedAuth = runCatching {
            client.authorization.value != null || authCache.get() != null
        }.getOrDefault(false)
        val startedAt = SystemClock.elapsedRealtime()
        return try {
            block()
        } catch (e: SeekerConnectException) {
            val elapsedMs = SystemClock.elapsedRealtime() - startedAt
            val isStaleAuthRejection = hadCachedAuth &&
                e.code == SeekerConnectException.Code.AUTHORIZATION_DECLINED
            val isFastColdStartBounce = (
                e.code == SeekerConnectException.Code.AUTHORIZATION_DECLINED ||
                    e.code == SeekerConnectException.Code.SESSION_CLOSED ||
                    e.code == SeekerConnectException.Code.ASSOCIATION_FAILED
                ) && elapsedMs < COLD_START_BOUNCE_WINDOW_MS
            if (!isStaleAuthRejection && !isFastColdStartBounce) {
                throw e
            }
            runCatching { client.disconnect() }
            runCatching { authCache.clear() }
            delay(STALE_MWA_RETRY_DELAY_MS)
            block()
        }
    }

    private suspend fun submitSolanaPayTransferViaMwa(
        target: GateTarget.SolanaPayRequest,
        lamports: Long,
        onStateChange: (GateSigningStatus) -> Unit,
    ): GateSigningStatus {
        val cluster = target.cluster
        onStateChange(GateSigningStatus(SubmissionState.AWAITING_WALLET, "Connecting wallet…", cluster = cluster))

        val client = seekerClientFor(cluster)
        val auth = try {
            executeMwaWithStaleRetry(cluster) {
                client.restore() ?: client.connect(this@GateActivity)
            }
        } catch (e: SeekerConnectException) {
            val cancelled = isUserCancellation(e.code)
            return GateSigningStatus(
                state = if (cancelled) SubmissionState.USER_CANCELLED else SubmissionState.FAILED,
                message = formatWalletError(e),
                cluster = cluster,
            )
        } catch (e: Exception) {
            return GateSigningStatus(
                state = SubmissionState.FAILED,
                message = e.message ?: "Wallet connection failed.",
                cluster = cluster,
            )
        }

        val fromWallet = auth.accounts.firstOrNull()?.address
            ?: return GateSigningStatus(
                state = SubmissionState.FAILED,
                message = "Wallet returned no signer account.",
                cluster = cluster,
            )

        val unsignedTxBytes = try {
            withContext(Dispatchers.IO) {
                val blockhash = rpcClient.getLatestBlockhash(cluster).blockhash
                LocalSolanaPrimitives.buildSystemTransferTransaction(
                    fromWallet = fromWallet,
                    toWallet = target.recipient,
                    lamports = lamports,
                    recentBlockhash = blockhash,
                )
            }
        } catch (e: Exception) {
            return GateSigningStatus(
                state = SubmissionState.FAILED,
                message = "Could not build transfer transaction: ${e.message ?: "RPC error"}",
                cluster = cluster,
            )
        }

        // Local wire verification before invoking wallet signing
        val wireError = verifyLocalSolTransferWire(
            fromWallet = fromWallet,
            toWallet = target.recipient,
            expectedLamports = lamports,
            unsignedTxBytes = unsignedTxBytes,
        )
        if (wireError != null) {
            return GateSigningStatus(
                state = SubmissionState.FAILED,
                message = "Verification refused signing: $wireError",
                cluster = cluster,
            )
        }

        return signAndConfirmViaMwa(
            cluster = cluster,
            client = client,
            supportsSignAndSend = auth.capabilities.supportsSignAndSendTransactions,
            unsignedTxBytes = unsignedTxBytes,
            onStateChange = onStateChange,
        )
    }

    private suspend fun submitRawTransactionViaMwa(
        cluster: SolanaCluster,
        unsignedTxBytes: ByteArray,
        onStateChange: (GateSigningStatus) -> Unit,
    ): GateSigningStatus {
        if (unsignedTxBytes.size > LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES) {
            return GateSigningStatus(
                state = SubmissionState.FAILED,
                message = "Transaction exceeds 1,232-byte Solana limit.",
                cluster = cluster,
            )
        }
        onStateChange(GateSigningStatus(SubmissionState.AWAITING_WALLET, "Connecting wallet…", cluster = cluster))

        val client = seekerClientFor(cluster)
        val auth = try {
            executeMwaWithStaleRetry(cluster) {
                client.restore() ?: client.connect(this@GateActivity)
            }
        } catch (e: SeekerConnectException) {
            val cancelled = isUserCancellation(e.code)
            return GateSigningStatus(
                state = if (cancelled) SubmissionState.USER_CANCELLED else SubmissionState.FAILED,
                message = formatWalletError(e),
                cluster = cluster,
            )
        } catch (e: Exception) {
            return GateSigningStatus(
                state = SubmissionState.FAILED,
                message = e.message ?: "Wallet connection failed.",
                cluster = cluster,
            )
        }

        return signAndConfirmViaMwa(
            cluster = cluster,
            client = client,
            supportsSignAndSend = auth.capabilities.supportsSignAndSendTransactions,
            unsignedTxBytes = unsignedTxBytes,
            onStateChange = onStateChange,
        )
    }

    private suspend fun signAndConfirmViaMwa(
        cluster: SolanaCluster,
        client: SeekerConnect<ComponentActivity>,
        supportsSignAndSend: Boolean,
        unsignedTxBytes: ByteArray,
        onStateChange: (GateSigningStatus) -> Unit,
    ): GateSigningStatus {
        onStateChange(GateSigningStatus(SubmissionState.AWAITING_WALLET, "Approve in wallet…", cluster = cluster))

        val signatureBase58: String = try {
            if (supportsSignAndSend) {
                val sigBytes = executeMwaWithStaleRetry(cluster) {
                    client.signAndSendTransactions(
                        host = this@GateActivity,
                        payloads = listOf(unsignedTxBytes),
                        options = SeekerSignAndSendOptions(commitment = "confirmed", skipPreflight = false),
                    ).single()
                }
                Base58.encodeToString(sigBytes)
            } else {
                val signedTx = executeMwaWithStaleRetry(cluster) {
                    client.signTransactions(
                        host = this@GateActivity,
                        payloads = listOf(unsignedTxBytes),
                    ).single()
                }
                val base64Signed = Base64.getEncoder().encodeToString(signedTx)
                withContext(Dispatchers.IO) {
                    rpcClient.sendTransaction(cluster, base64Signed)
                }
            }
        } catch (e: SeekerConnectException) {
            if (isUserCancellation(e.code)) {
                return GateSigningStatus(
                    state = SubmissionState.USER_CANCELLED,
                    message = "Signing cancelled in wallet.",
                    cluster = cluster,
                )
            }
            if (supportsSignAndSend && e.code == SeekerConnectException.Code.WALLET_ERROR) {
                try {
                    val signedTx = executeMwaWithStaleRetry(cluster) {
                        client.signTransactions(
                            host = this@GateActivity,
                            payloads = listOf(unsignedTxBytes),
                        ).single()
                    }
                    val base64Signed = Base64.getEncoder().encodeToString(signedTx)
                    withContext(Dispatchers.IO) {
                        rpcClient.sendTransaction(cluster, base64Signed)
                    }
                } catch (fallbackErr: SeekerConnectException) {
                    val cancelled = isUserCancellation(fallbackErr.code)
                    return GateSigningStatus(
                        state = if (cancelled) SubmissionState.USER_CANCELLED else SubmissionState.FAILED,
                        message = formatWalletError(fallbackErr),
                        cluster = cluster,
                    )
                } catch (fallbackErr: Exception) {
                    return GateSigningStatus(
                        state = SubmissionState.FAILED,
                        message = fallbackErr.message ?: "Failed to broadcast transaction.",
                        cluster = cluster,
                    )
                }
            } else {
                return GateSigningStatus(
                    state = SubmissionState.FAILED,
                    message = formatWalletError(e),
                    cluster = cluster,
                )
            }
        } catch (e: Exception) {
            return GateSigningStatus(
                state = SubmissionState.FAILED,
                message = e.message ?: "Transaction submission failed.",
                cluster = cluster,
            )
        }

        onStateChange(
            GateSigningStatus(
                state = SubmissionState.SUBMITTED,
                message = "Submitted · awaiting confirmation…",
                signature = signatureBase58,
                cluster = cluster,
            ),
        )

        val outcome = withContext(Dispatchers.IO) {
            rpcClient.pollConfirmation(
                cluster = cluster,
                signature = signatureBase58,
                maxAttempts = 16,
                pollDelayMs = 1_500L,
            )
        }

        return when (outcome) {
            is ConfirmationOutcome.Confirmed -> GateSigningStatus(
                state = SubmissionState.CONFIRMED,
                message = "Confirmed on-chain (slot ${outcome.slot ?: "?"}).",
                signature = outcome.signature,
                cluster = cluster,
            )
            is ConfirmationOutcome.FailedOnChain -> GateSigningStatus(
                state = SubmissionState.FAILED,
                message = "Transaction failed on-chain: ${outcome.errorJson}",
                signature = outcome.signature,
                cluster = cluster,
            )
            is ConfirmationOutcome.Unknown -> GateSigningStatus(
                state = SubmissionState.CONFIRMATION_UNKNOWN,
                message = outcome.reason,
                signature = outcome.signature,
                cluster = cluster,
            )
        }
    }

    private fun verifyLocalSolTransferWire(
        fromWallet: String,
        toWallet: String,
        expectedLamports: Long,
        unsignedTxBytes: ByteArray,
    ): String? {
        if (unsignedTxBytes.size > LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES) {
            return "Transaction exceeds 1,232-byte packet limit."
        }
        val wire = runCatching { LocalSolanaPrimitives.decodeWireTransaction(unsignedTxBytes) }.getOrNull()
            ?: return "Wire transaction could not be decoded."
        if (wire.instructions.size != 1) return "Expected 1 transfer instruction."
        val ix = wire.instructions.single()
        if (ix.programId != LocalSolanaPrimitives.SYSTEM_PROGRAM_ID) return "Unexpected program ID."
        if (ix.data.size != 12 || LocalSolanaPrimitives.readU32Le(ix.data, 0) != 2u) return "Not a System transfer."
        val lamports = LocalSolanaPrimitives.readU64Le(ix.data, 4).toLong()
        if (lamports != expectedLamports) return "Transfer amount mismatch."
        val actualFrom = ix.accountIndexes.getOrNull(0)?.let { wire.staticAccountKeys.getOrNull(it) }
        val actualTo = ix.accountIndexes.getOrNull(1)?.let { wire.staticAccountKeys.getOrNull(it) }
        if (actualFrom != fromWallet) return "Sender address mismatch."
        if (actualTo != toWallet) return "Recipient address mismatch."
        return null
    }

    private fun parseSolAmountToLamports(amountText: String?): Long? {
        val clean = amountText?.trim().orEmpty()
        if (clean.isEmpty()) return null
        return runCatching {
            BigDecimal(clean)
                .multiply(BigDecimal("1000000000"))
                .longValueExact()
        }.getOrNull()?.takeIf { it > 0L }
    }

    private fun isUserCancellation(code: SeekerConnectException.Code): Boolean = when (code) {
        SeekerConnectException.Code.CANCELLED,
        SeekerConnectException.Code.REQUEST_DECLINED -> true
        else -> false
    }

    private fun formatWalletError(e: SeekerConnectException): String = when (e.code) {
        SeekerConnectException.Code.NO_WALLET_FOUND ->
            "No MWA wallet installed. Install Phantom, Solflare, Seed Vault, or FakeWallet."
        SeekerConnectException.Code.AUTHORIZATION_DECLINED ->
            "Wallet authorization declined."
        SeekerConnectException.Code.REQUEST_DECLINED ->
            "Transaction declined in wallet."
        SeekerConnectException.Code.CANCELLED ->
            "Signing cancelled."
        SeekerConnectException.Code.ASSOCIATION_FAILED ->
            "Could not connect to wallet."
        SeekerConnectException.Code.SESSION_CLOSED ->
            "Wallet session closed before completion."
        SeekerConnectException.Code.WALLET_ERROR ->
            e.message?.takeIf { it.isNotBlank() } ?: "Wallet returned an error."
    }

    /**
     * Opens an approved URL after user confirmation in [GateActivity] cleanly inside
     * [MainActivity]'s Browser tab without looping back into [GateActivity] or
     * [BrowserRouterActivity] and without handing off to an external browser.
     */
    private fun continueToApprovedWebsite(url: String, routed: RoutedUrlDecision?) {
        if (isDismissingOrHandingOff || isFinishing || isDestroyed) return
        isDismissingOrHandingOff = true
        cancelActiveJobs()
        try {
            val cleanUrl = url.trim()
            if (!DefaultBrowserManager.isHttpOrHttpsUrl(cleanUrl)) {
                return
            }
            val decision = routed ?: UnifiedUrlRouter.route(cleanUrl, GateInvocationSource.LINK_CLICK)
            val approvedKey = decision.decisionKey
                ?: UnifiedUrlRouter.route(cleanUrl, GateInvocationSource.LINK_CLICK).decisionKey
            runCatching {
                startActivity(
                    GateHandoffContract.buildMainBrowserHandoffIntent(
                        context = this,
                        url = cleanUrl,
                        approvedDecisionKey = approvedKey,
                        isCustomTab = activeGateContext?.isCustomTab == true,
                    ),
                )
            }.onFailure { err ->
                Log.w(TAG, "Failed to hand off approved website to MainActivity", err)
            }
        } finally {
            finishWithoutAnimation()
        }
    }

    /**
     * Opens an HTTPS/HTTP attribution or explorer URL inside [MainActivity]'s Browser tab
     * without looping back through [BrowserRouterActivity] or an external browser.
     */
    private fun openUrlInGatolanaBrowser(url: String): Boolean {
        if (isDismissingOrHandingOff || isFinishing || isDestroyed) return false
        val cleanUrl = url.trim()
        if (!DefaultBrowserManager.isHttpOrHttpsUrl(cleanUrl)) return false
        val decision = UnifiedUrlRouter.route(cleanUrl, GateInvocationSource.LINK_CLICK)
        val approvedKey = decision.decisionKey.takeIf {
            decision.destination == RouteDestination.TOKEN_OR_TX_REVIEW
        }
        isDismissingOrHandingOff = true
        cancelActiveJobs()
        val started = runCatching {
            startActivity(
                GateHandoffContract.buildMainBrowserHandoffIntent(
                    context = this,
                    url = cleanUrl,
                    approvedDecisionKey = approvedKey,
                    isCustomTab = activeGateContext?.isCustomTab == true,
                ),
            )
            true
        }.onFailure { err ->
            Log.w(TAG, "Failed to open URL in MainActivity browser", err)
        }.getOrDefault(false)
        if (started) {
            finishWithoutAnimation()
            return true
        }
        isDismissingOrHandingOff = false
        return false
    }

    private fun DomainTrustLabel.toDomainRiskLabel(): DomainRiskLabel = when (this) {
        DomainTrustLabel.KNOWN_DOMAIN -> DomainRiskLabel.KNOWN_DOMAIN
        DomainTrustLabel.UNKNOWN -> DomainRiskLabel.UNKNOWN
        DomainTrustLabel.SUSPICIOUS -> DomainRiskLabel.SUSPICIOUS
        DomainTrustLabel.BLOCKLISTED -> DomainRiskLabel.BLOCKLISTED
    }

    private fun openExternalSolanaUri(solanaUri: String): Boolean {
        val parsedUri = runCatching { Uri.parse(solanaUri) }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW, parsedUri).addCategory(Intent.CATEGORY_BROWSABLE)
        val selfPackage = packageName
        val candidate = queryViewActivities(packageManager, intent)
            .firstOrNull { info ->
                val ai = info.activityInfo
                ai != null && ai.packageName != selfPackage && ai.packageName != "app.gatolana.mobile" && ai.exported
            } ?: return false

        val explicit = Intent(Intent.ACTION_VIEW, parsedUri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            setClassName(candidate.activityInfo.packageName, candidate.activityInfo.name)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { startActivity(explicit) }.isSuccess
    }

    private fun queryViewActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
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
                        severity = RiskSeverity.HIGH,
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
                        title = "Transfer fee (${formatFeePercent(decoded.transferFeeBps)})",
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
            if (decoded.defaultAccountState == 2) {
                add(
                    PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "DEFAULT_ACCOUNT_STATE_FROZEN",
                        severity = RiskSeverity.HIGH,
                        title = "Default account state frozen",
                        detail = "New token accounts start frozen.",
                        mint = mint,
                        extensionTag = LocalSolanaPrimitives.EXT_DEFAULT_ACCOUNT_STATE,
                    ),
                )
            }
            if (decoded.nonTransferable) {
                add(
                    PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "NON_TRANSFERABLE",
                        severity = RiskSeverity.HIGH,
                        title = "Non-transferable token",
                        detail = "Tokens cannot be transferred.",
                        mint = mint,
                        extensionTag = LocalSolanaPrimitives.EXT_NON_TRANSFERABLE,
                    ),
                )
            }
            if (decoded.transferHookProgramId != null) {
                add(
                    PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "TRANSFER_HOOK",
                        severity = RiskSeverity.HIGH,
                        title = "Transfer hook active",
                        detail = decoded.transferHookProgramId,
                        mint = mint,
                        extensionTag = LocalSolanaPrimitives.EXT_TRANSFER_HOOK,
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
                fetchedAtIso = OffsetDateTime.now(ZoneOffset.UTC).toString(),
                attribution = CoinGeckoAttribution(),
            ),
            warnings = listOf("Market data unavailable ($proxyError); mint permissions loaded from RPC."),
            attribution = CoinGeckoAttribution(),
        )
    }
}

private object GateColors {
    val Surface = SunlitPalette.Surface
    val SurfaceSubtle = SunlitPalette.SurfaceSubtle
    val PrimaryText = SunlitPalette.TextPrimary
    val SecondaryText = SunlitPalette.TextSecondary
    val Action = SunlitPalette.Action
    val ActionSoft = SunlitPalette.ActionSoft
    val Positive = SunlitPalette.Positive
    val PositiveSoft = SunlitPalette.PositiveSoft
    val Warning = SunlitPalette.Warning
    val WarningSoft = SunlitPalette.WarningSoft
    val Critical = SunlitPalette.Critical
    val CriticalSoft = SunlitPalette.CriticalSoft
    val Border = SunlitPalette.Border
    val BorderStrong = SunlitPalette.BorderStrong
}

private fun clusterOf(target: GateTarget): SolanaCluster = when (target) {
    is GateTarget.SquadsProposal -> target.cluster
    is GateTarget.TokenInspection -> target.cluster
    is GateTarget.PoolUrlTarget -> target.cluster
    is GateTarget.SolanaPayRequest -> target.cluster
    is GateTarget.RawTransactionReview -> target.cluster
    else -> SolanaCluster.MAINNET_BETA
}

@Composable
private fun GateModalBottomSheet(
    target: GateTarget,
    invocationSource: GateInvocationSource,
    state: GateSheetState,
    signingStatus: GateSigningStatus,
    onContinueToWebsite: (String) -> Unit,
    onOpenInApp: (resolvedMint: String?) -> Unit,
    onContinueToWallet: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 110.dp.toPx() }
    val isSigningBusy = signingStatus.state == SubmissionState.AWAITING_WALLET ||
        signingStatus.state == SubmissionState.SUBMITTED
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var exitDispatched by remember { mutableStateOf(false) }

    fun dispatchExitOnce(action: () -> Unit) {
        if (exitDispatched) return
        exitDispatched = true
        action()
    }

    val activeCluster = when (state) {
        is GateSheetState.TokenReady -> state.review.cluster
        is GateSheetState.NonMintAccountReady -> state.info.cluster
        is GateSheetState.ProposalReady -> state.target.cluster
        is GateSheetState.SolanaPayReady -> state.target.cluster
        is GateSheetState.RawTxReady -> state.preview.target.cluster
        else -> clusterOf(target)
    }

    val headerTitle = when (state) {
        is GateSheetState.TokenReady -> {
            val sym = state.review.marketQuality.symbol?.takeIf { it.isNotBlank() }
            val name = state.review.marketQuality.name?.takeIf { it.isNotBlank() && !it.equals(sym, ignoreCase = true) }
            when {
                sym != null && name != null -> "$sym · $name"
                sym != null -> sym
                name != null -> name
                else -> "Token details"
            }
        }
        is GateSheetState.NonMintAccountReady -> "Wallet / non-mint account"
        is GateSheetState.ProposalReady -> state.preview?.headline ?: "Proposal #${state.target.transactionIndex}"
        is GateSheetState.SolanaPayReady -> state.target.label?.takeIf { it.isNotBlank() } ?: "Payment request"
        is GateSheetState.RawTxReady -> "Review transaction"
        is GateSheetState.WebsiteReady -> state.analysis.normalizedHost.ifBlank { "Website check" }
        is GateSheetState.Loading -> when (target) {
            is GateTarget.TokenInspection, is GateTarget.PoolUrlTarget -> "Token details"
            is GateTarget.SolanaPayRequest -> "Payment request"
            is GateTarget.RawTransactionReview, is GateTarget.SquadsProposal -> "Review transaction"
            is GateTarget.WebsiteCheck -> "Website check"
            else -> "Gatolana"
        }
        is GateSheetState.Error -> "Gatolana"
    }

    val headerSubAddress: String? = when (state) {
        is GateSheetState.TokenReady -> state.review.mint
        is GateSheetState.NonMintAccountReady -> state.info.address
        is GateSheetState.Loading -> when (target) {
            is GateTarget.TokenInspection -> target.mint
            is GateTarget.PoolUrlTarget -> target.poolAddress
            is GateTarget.SolanaPayRequest -> target.recipient
            is GateTarget.SquadsProposal -> target.multisigPda
            else -> null
        }
        else -> null
    }

    // Rendered directly in GateActivity's own translucent window (no nested ComponentDialog)
    // so dismiss/finish is immediate, leak-free, and never leaves a dangling empty window.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x66111827))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (!isSigningBusy) {
                    dispatchExitOnce(onDismiss)
                }
            },
    ) {
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .graphicsLayer { translationY = dragOffsetY }
                .draggable(
                    enabled = !isSigningBusy,
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        dragOffsetY = (dragOffsetY + delta).coerceAtLeast(0f)
                    },
                    onDragStopped = { velocity ->
                        if (dragOffsetY > dismissThresholdPx || velocity > 1200f) {
                            dispatchExitOnce(onDismiss)
                        } else {
                            dragOffsetY = 0f
                        }
                    },
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            color = GateColors.Surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            shadowElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(top = 12.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 2.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(GateColors.BorderStrong),
                )

                // Header row: fixed horizontal ClusterTag (never wraps vertically)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GatolanaSymbolCanvas(
                            modifier = Modifier.size(24.dp),
                            contentDescription = null,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = headerTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = GateColors.PrimaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (headerSubAddress != null) {
                                var copied by remember(headerSubAddress) { mutableStateOf(false) }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.clickable {
                                        copied = copyToClipboard(context, "Solana address", headerSubAddress)
                                    },
                                ) {
                                    Text(
                                        text = if (copied) "Copied" else truncateShort(headerSubAddress),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (copied) GateColors.Positive else GateColors.SecondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Icon(
                                        imageVector = if (copied) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy address",
                                        tint = if (copied) GateColors.Positive else GateColors.SecondaryText,
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            }
                        }
                    }
                    ClusterTag(cluster = activeCluster)
                }

                HorizontalDivider(color = GateColors.Border)

                // Body content: weight(1f, fill = false) guarantees GateActionBar is never clipped off-screen
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (state) {
                        is GateSheetState.Loading -> {
                            TokenSkeletonContent(statusLabel = state.statusLabel)
                        }

                        is GateSheetState.TokenReady -> {
                            TokenReviewCompactContent(
                                review = state.review,
                                sourcePlatform = state.sourcePlatform,
                                onOpenExternalUrl = onOpenExternalUrl,
                                onOpenDetails = if (invocationSource == GateInvocationSource.LINK_CLICK) {
                                    { dispatchExitOnce { onOpenInApp(state.review.mint) } }
                                } else {
                                    null
                                },
                            )
                        }

                        is GateSheetState.NonMintAccountReady -> {
                            GateMetricRow(
                                label = "Account type",
                                value = state.info.ownerLabel ?: "Wallet / non-mint account",
                            )
                            state.info.solBalanceUi?.let { bal ->
                                GateMetricRow(label = "SOL balance", value = "$bal SOL")
                            }
                            state.info.accountNote?.let { note ->
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = GateColors.SecondaryText,
                                )
                            }
                        }

                        is GateSheetState.ProposalReady -> {
                            ProposalPreviewContent(
                                target = state.target,
                                preview = state.preview,
                                previewError = state.previewError,
                            )
                        }

                        is GateSheetState.SolanaPayReady -> {
                            SolanaPayReviewContent(
                                target = state.target,
                                tokenReview = state.tokenReview,
                                solPriceUsd = state.solPriceUsd,
                                onOpenExternalUrl = onOpenExternalUrl,
                            )
                        }

                        is GateSheetState.RawTxReady -> {
                            RawTxReviewContent(
                                preview = state.preview,
                            )
                        }

                        is GateSheetState.WebsiteReady -> {
                            WebsiteCheckContent(
                                analysis = state.analysis,
                            )
                        }

                        is GateSheetState.Error -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = GateColors.CriticalSoft,
                                border = BorderStroke(1.dp, GateColors.Critical.copy(alpha = 0.25f)),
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
                                        tint = GateColors.Critical,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(
                                            text = state.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = GateColors.Critical,
                                        )
                                        Text(
                                            text = state.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = GateColors.PrimaryText,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Inline signing status banner when user invoked MWA signing from GateActivity
                    if (signingStatus.state != SubmissionState.IDLE) {
                        SigningStatusBanner(
                            status = signingStatus,
                            onOpenExplorer = { sig ->
                                val suffix = if (signingStatus.cluster == SolanaCluster.DEVNET) "?cluster=devnet" else ""
                                onOpenExternalUrl("https://explorer.solana.com/tx/$sig$suffix")
                            },
                        )
                    }
                }

                // Contextual bottom actions
                GateActionBar(
                    target = target,
                    invocationSource = invocationSource,
                    state = state,
                    signingStatus = signingStatus,
                    onContinueToWebsite = { url -> dispatchExitOnce { onContinueToWebsite(url) } },
                    onOpenInApp = { resolvedMint -> dispatchExitOnce { onOpenInApp(resolvedMint) } },
                    onContinueToWallet = onContinueToWallet,
                    onDismiss = { dispatchExitOnce(onDismiss) },
                )
            }
        }
    }
}

@Composable
private fun TokenSkeletonContent(statusLabel: String) {
    val transition = rememberInfiniteTransition(label = "gate_skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeleton_alpha",
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Price skeleton row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkeletonBox(width = 132.dp, height = 24.dp, alpha = alpha)
            SkeletonBox(width = 64.dp, height = 20.dp, alpha = alpha)
        }

        // 3-column Market Metrics skeleton
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = GateColors.SurfaceSubtle,
            border = BorderStroke(1.dp, GateColors.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SkeletonMetricCell("Liquidity", alpha, Modifier.weight(1f))
                SkeletonMetricCell("24h volume", alpha, Modifier.weight(1f))
                SkeletonMetricCell("Top 10 holders", alpha, Modifier.weight(1f))
            }
        }

        // 3-column Authority skeleton
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = GateColors.SurfaceSubtle,
            border = BorderStroke(1.dp, GateColors.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SkeletonMetricCell("Mint authority", alpha, Modifier.weight(1f))
                SkeletonMetricCell("Freeze authority", alpha, Modifier.weight(1f))
                SkeletonMetricCell("Transfer fee", alpha, Modifier.weight(1f))
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = GateColors.Action,
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = GateColors.SecondaryText,
            )
        }
    }
}

@Composable
private fun SkeletonBox(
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
            .background(GateColors.Border),
    )
}

@Composable
private fun SkeletonMetricCell(
    label: String,
    alpha: Float,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = GateColors.SecondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        SkeletonBox(width = 62.dp, height = 14.dp, alpha = alpha)
    }
}

@Composable
private fun TokenReviewCompactContent(
    review: TokenReviewResponse,
    sourcePlatform: String?,
    onOpenExternalUrl: (String) -> Unit,
    onOpenDetails: (() -> Unit)?,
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

    // 1. Price + 24h change row
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mq.referencePriceUsd != null) {
            Text(
                text = formatUsdPrice(mq.referencePriceUsd),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = GateColors.PrimaryText,
                maxLines = 1,
            )
        } else {
            Text(
                text = "Price unavailable",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = GateColors.Warning,
                maxLines = 1,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            mq.priceChange24hPct?.let { pct ->
                val isPositive = pct >= 0.0
                val fg = if (isPositive) GateColors.Positive else GateColors.Critical
                val bg = if (isPositive) GateColors.PositiveSoft else GateColors.CriticalSoft
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = bg,
                ) {
                    Text(
                        text = String.format(Locale.US, "%+.2f%%", pct),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = GateColors.SurfaceSubtle,
                border = BorderStroke(1.dp, GateColors.Border),
            ) {
                Text(
                    text = if (review.tokenProgram == "token-2022") "Token-2022" else "SPL",
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = GateColors.SecondaryText,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }

    // 2. Market Metrics (3-column compact strip — visible with 0 scrolling)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = GateColors.SurfaceSubtle,
        border = BorderStroke(1.dp, GateColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactStatCell(
                label = "Liquidity",
                value = mq.largestPoolLiquidityUsd?.let(::formatCompactUsd) ?: "—",
                valueColor = when {
                    mq.largestPoolLiquidityUsd == null -> GateColors.SecondaryText
                    mq.largestPoolLiquidityUsd < 10_000.0 -> GateColors.Warning
                    else -> GateColors.PrimaryText
                },
                modifier = Modifier.weight(1f),
            )
            CompactStatCell(
                label = "24h volume",
                value = mq.volume24hUsd?.let(::formatCompactUsd) ?: "—",
                valueColor = if (mq.volume24hUsd == null) GateColors.SecondaryText else GateColors.PrimaryText,
                modifier = Modifier.weight(1f),
            )
            CompactStatCell(
                label = "Top 10 holders",
                value = mq.top10HolderSharePct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—",
                valueColor = when {
                    mq.top10HolderSharePct == null -> GateColors.SecondaryText
                    mq.top10HolderSharePct >= 50.0 -> GateColors.Critical
                    mq.top10HolderSharePct >= 30.0 -> GateColors.Warning
                    else -> GateColors.PrimaryText
                },
                modifier = Modifier.weight(1f),
            )
        }
    }

    // 3. Token Authorities & Transfer Fee (3-column compact strip — visible with 0 scrolling)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = GateColors.SurfaceSubtle,
        border = BorderStroke(1.dp, GateColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactStatCell(
                label = "Mint authority",
                value = when {
                    isUnknownProgram -> "Unknown"
                    mintActive -> "Active"
                    else -> "Revoked"
                },
                valueColor = when {
                    isUnknownProgram -> GateColors.SecondaryText
                    mintActive -> GateColors.Warning
                    else -> GateColors.Positive
                },
                modifier = Modifier.weight(1f),
            )
            CompactStatCell(
                label = "Freeze authority",
                value = when {
                    isUnknownProgram -> "Unknown"
                    freezeActive -> "Active"
                    else -> "Revoked"
                },
                valueColor = when {
                    isUnknownProgram -> GateColors.SecondaryText
                    freezeActive -> GateColors.Critical
                    else -> GateColors.Positive
                },
                modifier = Modifier.weight(1f),
            )
            CompactStatCell(
                label = "Transfer fee",
                value = when {
                    isUnknownProgram -> "Unknown"
                    transferFeeBps > 0 -> formatFeePercent(transferFeeBps)
                    else -> "0%"
                },
                valueColor = when {
                    isUnknownProgram -> GateColors.SecondaryText
                    transferFeeBps >= 500 -> GateColors.Critical
                    transferFeeBps > 0 -> GateColors.Warning
                    else -> GateColors.Positive
                },
                modifier = Modifier.weight(1f),
            )
        }
    }

    // 4. Critical Token-2022 extension risks (only when detected)
    if (criticalExtensions.isNotEmpty()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = GateColors.CriticalSoft,
            border = BorderStroke(1.dp, GateColors.Critical.copy(alpha = 0.30f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = GateColors.Critical,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "Risks",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = GateColors.Critical,
                    )
                }
                criticalExtensions.forEach { perm ->
                    Text(
                        text = "• ${perm.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = GateColors.Critical,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    // 5. CoinGecko attribution + optional platform/details link
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Data by CoinGecko ↗",
            style = MaterialTheme.typography.labelSmall,
            color = GateColors.Action,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier.clickable { onOpenExternalUrl(review.attribution.url) },
        )
        if (onOpenDetails != null) {
            Text(
                text = "Token details ›",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = GateColors.Action,
                modifier = Modifier.clickable(onClick = onOpenDetails),
            )
        } else if (!sourcePlatform.isNullOrBlank()) {
            Text(
                text = sourcePlatform,
                style = MaterialTheme.typography.labelSmall,
                color = GateColors.SecondaryText,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CompactStatCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = GateColors.SecondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ProposalPreviewContent(
    target: GateTarget.SquadsProposal,
    preview: NormalizedReviewModel?,
    previewError: String?,
) {
    GateMetricRow("Multisig", truncateShort(target.multisigPda), mono = true)
    GateMetricRow("Proposal", "#${target.transactionIndex}")
    if (preview != null) {
        GateMetricRow(
            label = "Status",
            value = "${preview.lifecycle.proposalStatus} (${preview.lifecycle.approvalsCount}/${preview.lifecycle.threshold})",
            valueColor = GateColors.Positive,
        )
        Text(
            text = preview.summary,
            style = MaterialTheme.typography.bodyMedium,
            color = GateColors.PrimaryText,
        )
        if (preview.proposalPermissionChanges.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = GateColors.CriticalSoft,
                border = BorderStroke(1.dp, GateColors.Critical.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Permission changes (${preview.proposalPermissionChanges.size})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = GateColors.Critical,
                    )
                    preview.proposalPermissionChanges.take(3).forEach { perm ->
                        Text(
                            text = "• ${perm.title}",
                            style = MaterialTheme.typography.bodySmall,
                            color = GateColors.Critical,
                        )
                    }
                }
            }
        }
    } else {
        Text(
            text = previewError ?: "Open review to load on-chain Squads details.",
            style = MaterialTheme.typography.bodySmall,
            color = GateColors.Warning,
        )
    }
}

@Composable
private fun SolanaPayReviewContent(
    target: GateTarget.SolanaPayRequest,
    tokenReview: TokenReviewResponse?,
    solPriceUsd: Double?,
    onOpenExternalUrl: (String) -> Unit,
) {
    val assetSymbol = if (target.splTokenMint != null) {
        tokenReview?.marketQuality?.symbol ?: truncateShort(target.splTokenMint)
    } else {
        "SOL"
    }

    val amountNum = target.amount?.toDoubleOrNull()
    val unitPrice = if (target.splTokenMint != null) {
        tokenReview?.marketQuality?.referencePriceUsd
    } else {
        solPriceUsd
    }
    val usdEstimate = if (amountNum != null && unitPrice != null && unitPrice > 0.0) {
        amountNum * unitPrice
    } else {
        null
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = GateColors.SurfaceSubtle,
        border = BorderStroke(1.dp, GateColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GateMetricRow(
                label = "Send",
                value = target.amount?.let { "$it $assetSymbol" } ?: "Amount chosen in wallet",
            )
            GateMetricRow(
                label = "Estimated USD",
                value = usdEstimate?.let { "~${formatUsdPrice(it)}" } ?: "Price unavailable",
                valueColor = if (usdEstimate != null) GateColors.PrimaryText else GateColors.Warning,
            )
            GateMetricRow("Recipient", truncateShort(target.recipient), mono = true)
            target.splTokenMint?.let { mint ->
                GateMetricRow("Token mint", truncateShort(mint), mono = true)
            }
            target.message?.takeIf { it.isNotBlank() }?.let { msg ->
                GateMetricRow("Message", msg)
            }
            target.memo?.takeIf { it.isNotBlank() }?.let { memo ->
                GateMetricRow("Memo", memo)
            }
        }
    }

    if (tokenReview != null) {
        val payMismatch = remember(tokenReview.mint, tokenReview.marketQuality.symbol, tokenReview.marketQuality.name, tokenReview.cluster) {
            FakeTokenDetector.check(
                mint = tokenReview.mint,
                symbol = tokenReview.marketQuality.symbol,
                name = tokenReview.marketQuality.name,
                cluster = tokenReview.cluster,
                marketQuality = tokenReview.marketQuality,
            ).toMismatchInfo()
        }
        if (payMismatch != null) {
            TokenIdentityMismatchCard(info = payMismatch)
        }
    }

    if (tokenReview != null && tokenReview.existingTokenPermissions.isNotEmpty()) {
        PermissionRiskListCard(
            title = "Existing token permissions",
            items = tokenReview.existingTokenPermissions,
        )
    }

    Text(
        text = "Data by CoinGecko ↗",
        style = MaterialTheme.typography.labelSmall,
        color = GateColors.Action,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier.clickable { onOpenExternalUrl(GatolanaContract.COINGECKO_ATTRIBUTION_URL) },
    )
}

@Composable
private fun RawTxReviewContent(preview: DecodedRawTxPreview) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = GateColors.SurfaceSubtle,
        border = BorderStroke(1.dp, GateColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GateMetricRow("Format", "${preview.txVersionLabel} · ${preview.instructionCount} ix · ${preview.txBytes.size} B")
            preview.feePayer?.let { payer ->
                GateMetricRow("Fee payer", truncateShort(payer), mono = true)
            }
            GateMetricRow("Programs", preview.programLabels.joinToString(", "))
        }
    }

    // Asset changes
    if (preview.assetChanges.isNotEmpty()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = GateColors.SurfaceSubtle,
            border = BorderStroke(1.dp, GateColors.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Asset changes",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = GateColors.PrimaryText,
                )
                preview.assetChanges.forEach { change ->
                    val sym = change.symbol ?: truncateShort(change.mint)
                    val dirPrefix = when (change.direction) {
                        AssetChangeDirection.OUTGOING -> "Send"
                        AssetChangeDirection.INCOMING -> "Receive"
                        AssetChangeDirection.BURN -> "Burn"
                        AssetChangeDirection.CLOSE_ACCOUNT -> "Close"
                        AssetChangeDirection.UNKNOWN -> "Move"
                    }
                    val usdNote = change.referenceUsdValue?.let { " (~${formatUsdPrice(it)})" } ?: ""
                    GateMetricRow(
                        label = dirPrefix,
                        value = "${change.requestedAmountUi} $sym$usdNote",
                        valueColor = when (change.direction) {
                            AssetChangeDirection.INCOMING -> GateColors.Positive
                            AssetChangeDirection.BURN -> GateColors.Critical
                            else -> GateColors.PrimaryText
                        },
                    )
                }
            }
        }
    }

    // Permission changes (CRITICAL/HIGH)
    if (preview.permissionChanges.isNotEmpty()) {
        PermissionRiskListCard(
            title = "Permission changes",
            items = preview.permissionChanges,
        )
    }

    // Existing token permissions
    if (preview.existingTokenPermissions.isNotEmpty()) {
        PermissionRiskListCard(
            title = "Existing token permissions",
            items = preview.existingTokenPermissions,
        )
    }

    // Warnings
    if (preview.warnings.isNotEmpty()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = GateColors.WarningSoft,
            border = BorderStroke(1.dp, GateColors.Warning.copy(alpha = 0.30f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Risks",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = GateColors.Warning,
                )
                preview.warnings.take(4).forEach { w ->
                    Text(
                        text = "• $w",
                        style = MaterialTheme.typography.bodySmall,
                        color = GateColors.PrimaryText,
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionRiskListCard(
    title: String,
    items: List<PermissionItem>,
) {
    val hasCritical = items.any { it.severity == RiskSeverity.CRITICAL || it.severity == RiskSeverity.HIGH }
    val bg = if (hasCritical) GateColors.CriticalSoft else GateColors.WarningSoft
    val fg = if (hasCritical) GateColors.Critical else GateColors.Warning

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.30f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = fg,
            )
            items.take(5).forEach { perm ->
                Text(
                    text = "• ${perm.title}",
                    style = MaterialTheme.typography.bodySmall,
                    color = fg,
                )
            }
        }
    }
}

@Composable
private fun SigningStatusBanner(
    status: GateSigningStatus,
    onOpenExplorer: (String) -> Unit,
) {
    val (bg, fg) = when (status.state) {
        SubmissionState.CONFIRMED -> GateColors.PositiveSoft to GateColors.Positive
        SubmissionState.FAILED -> GateColors.CriticalSoft to GateColors.Critical
        SubmissionState.USER_CANCELLED, SubmissionState.CONFIRMATION_UNKNOWN -> GateColors.WarningSoft to GateColors.Warning
        else -> GateColors.ActionSoft to GateColors.Action
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.30f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (status.state == SubmissionState.AWAITING_WALLET || status.state == SubmissionState.SUBMITTED) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = fg,
                    )
                }
                Text(
                    text = status.message ?: status.state.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = fg,
                )
            }
            status.signature?.let { sig ->
                Text(
                    text = "View on Solana Explorer ↗",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = GateColors.Action,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier.clickable { onOpenExplorer(sig) },
                )
            }
        }
    }
}

@Composable
private fun GateActionBar(
    target: GateTarget,
    invocationSource: GateInvocationSource,
    state: GateSheetState,
    signingStatus: GateSigningStatus,
    onContinueToWebsite: (String) -> Unit,
    onOpenInApp: (resolvedMint: String?) -> Unit,
    onContinueToWallet: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isSigningBusy = signingStatus.state == SubmissionState.AWAITING_WALLET ||
        signingStatus.state == SubmissionState.SUBMITTED
    val isConfirmed = signingStatus.state == SubmissionState.CONFIRMED

    val httpOriginalUrl = target.originalUrl?.takeIf {
        it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
    }

    val resolvedMint = (state as? GateSheetState.TokenReady)?.review?.mint

    if (isConfirmed) {
        Button(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = GateColors.Positive),
        ) {
            Text("Done", color = Color.White, maxLines = 1)
        }
        return
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            // Blocklisted website -> Go back primary (never default to continuing)
            state is GateSheetState.WebsiteReady && state.analysis.trustLabel == DomainTrustLabel.BLOCKLISTED -> {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = GateColors.Critical),
                ) {
                    Text("Go back", color = Color.White, maxLines = 1, softWrap = false)
                }
            }

            // Website check (SUSPICIOUS / UNKNOWN / KNOWN_DOMAIN) -> Go back + Open in browser / Continue
            state is GateSheetState.WebsiteReady -> {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, GateColors.BorderStrong),
                ) {
                    Text("Go back", color = GateColors.PrimaryText, maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = { onContinueToWebsite(state.target.url) },
                    modifier = Modifier.weight(1.45f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.analysis.trustLabel == DomainTrustLabel.SUSPICIOUS) {
                            GateColors.Warning
                        } else {
                            GateColors.Action
                        },
                    ),
                ) {
                    Text("Continue to website", color = Color.White, maxLines = 1, softWrap = false)
                }
            }

            // LINK_CLICK -> Cancel + Continue to website (always available for valid http(s) links)
            invocationSource == GateInvocationSource.LINK_CLICK && httpOriginalUrl != null -> {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, GateColors.BorderStrong),
                ) {
                    Text("Cancel", color = GateColors.PrimaryText, maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = { onContinueToWebsite(httpOriginalUrl) },
                    modifier = Modifier.weight(1.45f),
                    colors = ButtonDefaults.buttonColors(containerColor = GateColors.Action),
                ) {
                    Text("Continue to website", color = Color.White, maxLines = 1, softWrap = false)
                }
            }

            // SOLANA_URI or RawTransactionReview -> Cancel + Continue to wallet
            target is GateTarget.SolanaPayRequest || target is GateTarget.RawTransactionReview -> {
                val canSign = state is GateSheetState.SolanaPayReady ||
                    (state is GateSheetState.RawTxReady && !state.preview.exceedsPacketLimit)
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !isSigningBusy,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, GateColors.BorderStrong),
                ) {
                    Text("Cancel", color = GateColors.PrimaryText, maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = onContinueToWallet,
                    enabled = canSign && !isSigningBusy,
                    modifier = Modifier.weight(1.45f),
                    colors = ButtonDefaults.buttonColors(containerColor = GateColors.Action),
                ) {
                    Text(
                        text = if (signingStatus.state == SubmissionState.FAILED ||
                            signingStatus.state == SubmissionState.USER_CANCELLED
                        ) {
                            "Retry wallet"
                        } else {
                            "Continue to wallet"
                        },
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // Squads Proposal -> Cancel + Review & sign
            target is GateTarget.SquadsProposal -> {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, GateColors.BorderStrong),
                ) {
                    Text("Cancel", color = GateColors.PrimaryText, maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = { onOpenInApp(null) },
                    modifier = Modifier.weight(1.45f),
                    colors = ButtonDefaults.buttonColors(containerColor = GateColors.Action),
                ) {
                    Text("Review & sign", color = Color.White, maxLines = 1, softWrap = false)
                }
            }

            // PROCESS_TEXT / SHARE_SEND / DEEP_LINK token inspection -> Close + Token details
            target is GateTarget.TokenInspection || target is GateTarget.PoolUrlTarget -> {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, GateColors.BorderStrong),
                ) {
                    Text("Close", color = GateColors.PrimaryText, maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = { onOpenInApp(resolvedMint) },
                    modifier = Modifier.weight(1.4f),
                    colors = ButtonDefaults.buttonColors(containerColor = GateColors.Action),
                ) {
                    Text("Token details", color = Color.White, maxLines = 1, softWrap = false)
                }
            }

            // Unsupported fallback
            else -> {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, GateColors.BorderStrong),
                ) {
                    Text("Close", color = GateColors.PrimaryText, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun ClusterTag(cluster: SolanaCluster) {
    val label = if (cluster == SolanaCluster.DEVNET) "DEVNET" else "MAINNET"
    val bg = if (cluster == SolanaCluster.DEVNET) GateColors.WarningSoft else GateColors.ActionSoft
    val fg = if (cluster == SolanaCluster.DEVNET) GateColors.Warning else GateColors.Action
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.25f)),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun GateMetricRow(
    label: String,
    value: String,
    valueColor: Color = GateColors.PrimaryText,
    mono: Boolean = false,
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
            modifier = Modifier.padding(end = 10.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun truncateShort(address: String, prefix: Int = 6, suffix: Int = 4): String {
    val trimmed = address.trim()
    if (trimmed.length <= prefix + suffix + 3) return trimmed
    return "${trimmed.take(prefix)}…${trimmed.takeLast(suffix)}"
}

private fun formatUsdPrice(value: Double): String {
    val absVal = abs(value)
    return when {
        absVal >= 1_000.0 -> String.format(Locale.US, "$%,.2f", value)
        absVal >= 1.0 -> String.format(Locale.US, "$%.2f", value)
        absVal >= 0.01 -> String.format(Locale.US, "$%.4f", value)
        absVal >= 0.0001 -> String.format(Locale.US, "$%.6f", value)
        else -> String.format(Locale.US, "$%.8f", value)
    }
}

private fun formatCompactUsd(value: Double): String {
    val absVal = abs(value)
    return when {
        absVal >= 1_000_000_000.0 -> String.format(Locale.US, "$%.2fB", value / 1_000_000_000.0)
        absVal >= 1_000_000.0 -> String.format(Locale.US, "$%.2fM", value / 1_000_000.0)
        absVal >= 1_000.0 -> String.format(Locale.US, "$%.1fK", value / 1_000.0)
        else -> String.format(Locale.US, "$%.0f", value)
    }
}

private fun formatFeePercent(bps: Int): String {
    val pct = bps / 100.0
    return if (bps % 100 == 0) {
        String.format(Locale.US, "%.0f%%", pct)
    } else {
        String.format(Locale.US, "%.2f%%", pct)
    }
}

private fun copyToClipboard(context: Context, label: String, text: String): Boolean {
    return runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
        true
    }.getOrDefault(false)
}

@Composable
private fun WebsiteCheckContent(
    analysis: DomainAnalysisResult,
) {
    val riskLabel = when (analysis.trustLabel) {
        DomainTrustLabel.KNOWN_DOMAIN -> DomainRiskLabel.KNOWN_DOMAIN
        DomainTrustLabel.UNKNOWN -> DomainRiskLabel.UNKNOWN
        DomainTrustLabel.SUSPICIOUS -> DomainRiskLabel.SUSPICIOUS
        DomainTrustLabel.BLOCKLISTED -> DomainRiskLabel.BLOCKLISTED
    }
    val cardBg = when (analysis.trustLabel) {
        DomainTrustLabel.BLOCKLISTED -> GateColors.CriticalSoft
        DomainTrustLabel.SUSPICIOUS -> GateColors.WarningSoft
        else -> GateColors.SurfaceSubtle
    }
    val cardBorder = when (analysis.trustLabel) {
        DomainTrustLabel.BLOCKLISTED -> GateColors.Critical.copy(alpha = 0.35f)
        DomainTrustLabel.SUSPICIOUS -> GateColors.Warning.copy(alpha = 0.35f)
        else -> GateColors.Border
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DomainStatusBadge(label = riskLabel)
        analysis.resemblesKnownDomain?.let { lookalike ->
            Text(
                text = "Looks like $lookalike",
                style = MaterialTheme.typography.labelSmall,
                color = GateColors.Warning,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = analysis.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = GateColors.PrimaryText,
            )
            analysis.reasons.take(4).forEach { reason ->
                Text(
                    text = "• $reason",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (analysis.trustLabel == DomainTrustLabel.BLOCKLISTED) {
                        GateColors.Critical
                    } else {
                        GateColors.SecondaryText
                    },
                )
            }
        }
    }
}

