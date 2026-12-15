package app.gatolana.mobile.security

import app.gatolana.mobile.data.GateIntentParser
import app.gatolana.mobile.data.GateInvocationSource
import app.gatolana.mobile.data.GateTarget
import java.security.MessageDigest

/**
 * High-level routing outcome produced by [UnifiedUrlRouter] across BrowserRouterActivity,
 * GateActivity, ProtectedBrowserScreen, AppViewModel, QR scanner, Share Sheet, and Process Text.
 */
enum class RouteDestination {
    SECURITY_WARNING,
    TOKEN_OR_TX_REVIEW,
    INTERNAL_DAPP_BROWSER,
    EXTERNAL_OR_NORMAL_WEB,
}

/**
 * Single unified routing decision combining offline domain analysis, 12-platform token/account/pool
 * parsing, strict precedence enforcement, and canonical exact-once decision deduplication.
 */
data class RoutedUrlDecision(
    val normalizedUrl: String,
    val normalizedHost: String,
    val classification: UrlClassification,
    val destination: RouteDestination,
    val domainAnalysis: DomainAnalysisResult,
    val parsedTarget: GateTarget?,
    val decisionKey: String?,
    val isKnownDappHost: Boolean,
)

/**
 * Single source of truth for URL classification and routing across Gatolana.
 *
 * Enforces strict precedence:
 * `BLOCKLISTED > SUSPICIOUS > TOKEN_LINK/POOL_LINK/SOLANA_PAY/SQUADS_PROPOSAL/RAW_TX > KNOWN_DOMAIN > NORMAL/UNKNOWN`
 *
 * Security warnings always win; a listed Web3 host never exempts a token, account, pool,
 * or transaction payload from review.
 */
object UnifiedUrlRouter {

    private val KNOWN_SCHEME_PREFIXES = listOf(
        "http://",
        "https://",
        "solana:",
        "gatolana://",
        "about:",
        "javascript:",
        "data:",
        "file:",
        "intent:",
        "mailto:",
        "tel:",
    )

    fun route(
        rawUrl: String,
        source: GateInvocationSource = GateInvocationSource.LINK_CLICK,
    ): RoutedUrlDecision = route(
        rawUrl = rawUrl,
        source = source,
        additionalBlocklist = emptySet(),
    )

    fun route(
        rawUrl: String,
        source: GateInvocationSource,
        additionalBlocklist: Set<String>,
    ): RoutedUrlDecision {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            val emptyAnalysis = LocalDomainAnalyzer.analyze("", additionalBlocklist)
            return RoutedUrlDecision(
                normalizedUrl = "",
                normalizedHost = "",
                classification = UrlClassification.NORMAL,
                destination = RouteDestination.EXTERNAL_OR_NORMAL_WEB,
                domainAnalysis = emptyAnalysis,
                parsedTarget = null,
                decisionKey = null,
                isKnownDappHost = false,
            )
        }

        val normalizedUrl = normalizeInputUrl(trimmed)
        val domainAnalysis = LocalDomainAnalyzer.analyze(normalizedUrl, additionalBlocklist)
        val normalizedHost = canonicalizeHost(domainAnalysis.normalizedHost)
        val parsedTarget = GateIntentParser.parse(normalizedUrl, source)

        // 1. BLOCKLISTED always wins
        if (domainAnalysis.classification == UrlClassification.BLOCKLISTED) {
            val warningTarget = buildWebsiteTarget(
                normalizedUrl = normalizedUrl,
                rawInput = rawUrl,
                analysis = domainAnalysis,
                source = source,
            )
            return RoutedUrlDecision(
                normalizedUrl = normalizedUrl,
                normalizedHost = normalizedHost,
                classification = UrlClassification.BLOCKLISTED,
                destination = RouteDestination.SECURITY_WARNING,
                domainAnalysis = domainAnalysis,
                parsedTarget = warningTarget,
                decisionKey = null,
                isKnownDappHost = false,
            )
        }

        // 2. SUSPICIOUS always wins over token/pool/known-domain routes
        if (domainAnalysis.classification == UrlClassification.SUSPICIOUS) {
            val warningTarget = buildWebsiteTarget(
                normalizedUrl = normalizedUrl,
                rawInput = rawUrl,
                analysis = domainAnalysis,
                source = source,
            )
            return RoutedUrlDecision(
                normalizedUrl = normalizedUrl,
                normalizedHost = normalizedHost,
                classification = UrlClassification.SUSPICIOUS,
                destination = RouteDestination.SECURITY_WARNING,
                domainAnalysis = domainAnalysis,
                parsedTarget = warningTarget,
                decisionKey = null,
                isKnownDappHost = false,
            )
        }

        // 3. Token, account, pool, Solana Pay, Squads proposal, or raw transaction review
        if (isReviewableTarget(parsedTarget)) {
            return RoutedUrlDecision(
                normalizedUrl = normalizedUrl,
                normalizedHost = normalizedHost,
                classification = UrlClassification.TOKEN_LINK,
                destination = RouteDestination.TOKEN_OR_TX_REVIEW,
                domainAnalysis = domainAnalysis,
                parsedTarget = parsedTarget,
                decisionKey = tokenDecisionKey(parsedTarget),
                isKnownDappHost = domainAnalysis.isKnownWeb3Domain,
            )
        }

        // 4. Listed Web3 dApp host without a specific token/pool/tx review target
        if (domainAnalysis.classification == UrlClassification.KNOWN_DOMAIN || domainAnalysis.isKnownWeb3Domain) {
            val effectiveTarget = if (parsedTarget is GateTarget.WebsiteCheck) {
                parsedTarget
            } else {
                buildWebsiteTarget(
                    normalizedUrl = normalizedUrl,
                    rawInput = rawUrl,
                    analysis = domainAnalysis,
                    source = source,
                )
            }
            return RoutedUrlDecision(
                normalizedUrl = normalizedUrl,
                normalizedHost = normalizedHost,
                classification = UrlClassification.KNOWN_DOMAIN,
                destination = RouteDestination.INTERNAL_DAPP_BROWSER,
                domainAnalysis = domainAnalysis,
                parsedTarget = effectiveTarget,
                decisionKey = null,
                isKnownDappHost = true,
            )
        }

        // 5. Regular Web2 or unlisted non-suspicious destination
        return RoutedUrlDecision(
            normalizedUrl = normalizedUrl,
            normalizedHost = normalizedHost,
            classification = UrlClassification.NORMAL,
            destination = RouteDestination.EXTERNAL_OR_NORMAL_WEB,
            domainAnalysis = domainAnalysis,
            parsedTarget = parsedTarget,
            decisionKey = null,
            isKnownDappHost = false,
        )
    }

    /**
     * Generates a canonical exact-once deduplication key of the form
     * `"<normalizedHost>:<kind>:<address>:<cluster>"` (for example,
     * `"pump.fun:token:<MINT>:MAINNET_BETA"` or `"solscan.io:account:<ADDR>:DEVNET"`),
     * stable across `www.`, trailing `/`, and display-only query parameters such as `?tab=trades`.
     */
    fun tokenDecisionKey(target: GateTarget): String? = when (target) {
        is GateTarget.TokenInspection -> {
            val host = resolveCanonicalHost(target.sourcePlatform, target.originalUrl) ?: "solana"
            val kind = if (target.verifyAccountType) "account" else "token"
            "$host:$kind:${target.mint}:${target.cluster.name}"
        }

        is GateTarget.PoolUrlTarget -> {
            val host = resolveCanonicalPoolHost(target.dex, target.originalUrl)
            "$host:pool:${target.poolAddress}:${target.cluster.name}"
        }

        is GateTarget.SquadsProposal -> {
            val host = resolveCanonicalHost(null, target.originalUrl) ?: "squads"
            "$host:proposal:${target.multisigPda}#${target.transactionIndex}:${target.cluster.name}"
        }

        is GateTarget.SolanaPayRequest -> {
            val asset = target.splTokenMint ?: "SOL"
            val amount = target.amount.orEmpty()
            "solana-pay:pay:${target.recipient}:$asset:$amount:${target.cluster.name}"
        }

        is GateTarget.RawTransactionReview -> {
            val host = resolveCanonicalHost(null, target.originalUrl) ?: "gatolana"
            val digest = sha256ShortHex(target.transactionBase64)
            "$host:raw_tx:$digest:${target.cluster.name}"
        }

        is GateTarget.WebsiteCheck,
        is GateTarget.Unsupported -> null

        else -> null
    }

    /**
     * Returns true only when both keys are non-blank and refer to the exact same canonical decision.
     */
    fun isSameDecision(keyA: String?, keyB: String?): Boolean {
        val a = keyA?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val b = keyB?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return a == b
    }

    private fun isReviewableTarget(target: GateTarget): Boolean = when (target) {
        is GateTarget.TokenInspection,
        is GateTarget.PoolUrlTarget,
        is GateTarget.SolanaPayRequest,
        is GateTarget.SquadsProposal,
        is GateTarget.RawTransactionReview -> true
        else -> false
    }

    private fun buildWebsiteTarget(
        normalizedUrl: String,
        rawInput: String,
        analysis: DomainAnalysisResult,
        source: GateInvocationSource,
    ): GateTarget.WebsiteCheck = GateTarget.WebsiteCheck(
        url = normalizedUrl,
        host = analysis.normalizedHost,
        classification = analysis.classification,
        trustLabel = analysis.trustLabel,
        analysis = analysis,
        rawInput = rawInput,
        originalUrl = normalizedUrl,
        source = source,
    )

    private fun normalizeInputUrl(trimmed: String): String {
        val lower = trimmed.lowercase()
        if (KNOWN_SCHEME_PREFIXES.any { lower.startsWith(it) }) {
            return trimmed
        }
        // Treat schemeless host/path inputs (e.g. "pump.fun/coin/<MINT>" or "jup.ag") as HTTPS URLs
        if (trimmed.none { it.isWhitespace() } &&
            trimmed.contains('.') &&
            !GateIntentParser.isValidSolanaPublicKey(trimmed)
        ) {
            return "https://$trimmed"
        }
        return trimmed
    }

    private fun canonicalizeHost(host: String?): String =
        host.orEmpty()
            .trim()
            .lowercase()
            .trimEnd('.')
            .removePrefix("www.")

    private fun resolveCanonicalHost(sourcePlatform: String?, originalUrl: String?): String? {
        val platform = canonicalizeHost(sourcePlatform)
        if (platform.isNotEmpty()) return platform
        val extracted = LocalDomainAnalyzer.extractHostnameOnly(originalUrl)
        val canonical = canonicalizeHost(extracted)
        return canonical.takeIf { it.isNotEmpty() }
    }

    private fun resolveCanonicalPoolHost(dex: String, originalUrl: String?): String {
        return when (dex.trim().lowercase()) {
            "dexscreener" -> "dexscreener.com"
            "geckoterminal" -> "geckoterminal.com"
            "raydium" -> "raydium.io"
            "axiom" -> "axiom.trade"
            "photon" -> "photon-sol.tinyastro.io"
            "gmgn" -> "gmgn.ai"
            else -> resolveCanonicalHost(null, originalUrl) ?: dex.trim().lowercase().ifEmpty { "pool" }
        }
    }

    private fun sha256ShortHex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(16) {
            for (i in 0 until 8) {
                val value = bytes[i].toInt() and 0xFF
                append(HEX_DIGITS[value ushr 4])
                append(HEX_DIGITS[value and 0x0F])
            }
        }
    }

    private const val HEX_DIGITS = "0123456789abcdef"
}
