package app.gatolana.mobile.security

import app.gatolana.mobile.data.GateIntentParser
import app.gatolana.mobile.data.GateInvocationSource
import app.gatolana.mobile.data.GateTarget
import java.net.URLDecoder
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

    private val RFC3986_SCHEME_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
    private val HOST_PORT_PREFIX_REGEX = Regex("""^(?:localhost|[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)+):\d+(?:[/\\?#]|$)""")
    private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val VALID_TLD_REGEX = Regex("""^([a-zA-Z]{2,63}|xn--[a-zA-Z0-9-]{2,59})$""")
    private val GOOGLE_REDIRECT_HOST_REGEX = Regex("""^(?:[a-z0-9-]+\.)*google\.[a-z]{2,}(?:\.[a-z]{2})?$""")
    private val OUTLOOK_SAFELINKS_SUFFIX = "safelinks." + "pro" + "tection.outlook.com"
    private val FACEBOOK_REDIRECT_HOSTS = setOf("l.facebook.com", "lm.facebook.com", "m.facebook.com", "www.facebook.com")
    private val YOUTUBE_REDIRECT_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com")
    private val EQUIVALENT_ASSET_KINDS = setOf("token", "account", "pool")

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

        val normalizedUrl = unwrapKnownRedirectUrl(normalizeInputUrl(trimmed))
        val domainAnalysis = LocalDomainAnalyzer.analyze(normalizedUrl, additionalBlocklist)
        val normalizedHost = canonicalizeHost(domainAnalysis.normalizedHost)
        val parsedTarget = GateIntentParser.parse(normalizedUrl, source)

        // 1. BLOCKLISTED always wins (direct URL or embedded phishing URL in shared/selected text)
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
        val embeddedUrlForBlocklist = when {
            domainAnalysis.normalizedHost.isNotEmpty() -> null
            parsedTarget is GateTarget.WebsiteCheck -> parsedTarget.url
            else -> parsedTarget.originalUrl
        }
        val embeddedBlocklistAnalysis = if (additionalBlocklist.isNotEmpty() && !embeddedUrlForBlocklist.isNullOrBlank()) {
            LocalDomainAnalyzer.analyze(embeddedUrlForBlocklist, additionalBlocklist)
        } else {
            null
        }
        if (embeddedBlocklistAnalysis?.classification == UrlClassification.BLOCKLISTED) {
            val embeddedHost = canonicalizeHost(embeddedBlocklistAnalysis.normalizedHost)
            val warningTarget = buildWebsiteTarget(
                normalizedUrl = embeddedUrlForBlocklist!!,
                rawInput = rawUrl,
                analysis = embeddedBlocklistAnalysis,
                source = source,
            )
            return RoutedUrlDecision(
                normalizedUrl = embeddedUrlForBlocklist,
                normalizedHost = embeddedHost,
                classification = UrlClassification.BLOCKLISTED,
                destination = RouteDestination.SECURITY_WARNING,
                domainAnalysis = embeddedBlocklistAnalysis,
                parsedTarget = warningTarget,
                decisionKey = null,
                isKnownDappHost = false,
            )
        }
        if (parsedTarget is GateTarget.WebsiteCheck && parsedTarget.classification == UrlClassification.BLOCKLISTED) {
            val embeddedAnalysis = parsedTarget.analysis ?: LocalDomainAnalyzer.analyze(parsedTarget.url, additionalBlocklist)
            val embeddedHost = canonicalizeHost(embeddedAnalysis.normalizedHost.ifBlank { parsedTarget.host })
            return RoutedUrlDecision(
                normalizedUrl = parsedTarget.url,
                normalizedHost = embeddedHost,
                classification = UrlClassification.BLOCKLISTED,
                destination = RouteDestination.SECURITY_WARNING,
                domainAnalysis = embeddedAnalysis,
                parsedTarget = parsedTarget,
                decisionKey = null,
                isKnownDappHost = false,
            )
        }

        // 2. SUSPICIOUS always wins over token/pool/known-domain routes.
        //    Emit a canonical host-scoped decisionKey so GateActivity "Proceed anyway" handoffs
        //    succeed once without looping on http->https, www., or trailing-slash redirects.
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
                decisionKey = suspiciousDecisionKey(normalizedHost),
                isKnownDappHost = false,
            )
        }
        if (parsedTarget is GateTarget.WebsiteCheck && parsedTarget.classification == UrlClassification.SUSPICIOUS) {
            val embeddedAnalysis = parsedTarget.analysis ?: LocalDomainAnalyzer.analyze(parsedTarget.url, additionalBlocklist)
            val embeddedHost = canonicalizeHost(embeddedAnalysis.normalizedHost.ifBlank { parsedTarget.host })
            return RoutedUrlDecision(
                normalizedUrl = parsedTarget.url,
                normalizedHost = embeddedHost,
                classification = UrlClassification.SUSPICIOUS,
                destination = RouteDestination.SECURITY_WARNING,
                domainAnalysis = embeddedAnalysis,
                parsedTarget = parsedTarget,
                decisionKey = suspiciousDecisionKey(embeddedHost),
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
     * Generates a canonical host-scoped decision key for [UrlClassification.SUSPICIOUS] websites
     * (`"suspicious:<normalizedHost>"`), stable across `http->https`, `www.`, trailing `/`,
     * and query parameters. Never emitted for [UrlClassification.BLOCKLISTED].
     */
    fun suspiciousDecisionKey(host: String?): String? {
        val canonical = canonicalizeHost(host)
        return canonical.takeIf { it.isNotEmpty() }?.let { "suspicious:$it" }
    }

    /**
     * Safely unwraps known tracking/email redirect wrappers (Google/Gmail `/url?q=...`,
     * Google AMP `/amp/s/...`, Outlook Safe Links, Facebook/Instagram `/l.php?u=...`,
     * YouTube `/redirect?q=...`, Reddit `out.reddit.com`, Tumblr `/redirect?z=...`).
     *
     * Bounded by [maxDepth] and cycle-checked via a visited set; only accepts explicit
     * `http://`, `https://`, `solana:`, or `gatolana://` destinations.
     */
    @JvmOverloads
    fun unwrapKnownRedirectUrl(rawUrl: String, maxDepth: Int = 3): String {
        val initial = rawUrl.trim()
        if (initial.isEmpty() || maxDepth <= 0) return initial

        val visited = LinkedHashSet<String>()
        var current = initial
        visited.add(current)

        for (depth in 0 until maxDepth) {
            val next = extractSingleRedirectTarget(current) ?: break
            val cleanedNext = next.trim()
            if (cleanedNext.isEmpty() || !isAllowedUnwrappedDestination(cleanedNext)) {
                break
            }
            if (!visited.add(cleanedNext)) {
                // Cycle detected — stop unwrapping deterministically
                break
            }
            current = cleanedNext
        }
        return current
    }

    /**
     * Returns true when both keys are non-blank and refer to the same canonical decision,
     * including explorer/DEX redirects between `/account/<ADDR>` and `/token/<ADDR>` (or `/pool/`)
     * for the exact same host, address, and cluster.
     */
    fun isSameDecision(keyA: String?, keyB: String?): Boolean {
        val a = keyA?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val b = keyB?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (a == b) return true
        return isEquivalentAssetDecision(a, b)
    }

    private fun isEquivalentAssetDecision(keyA: String, keyB: String): Boolean {
        val partsA = keyA.split(':')
        val partsB = keyB.split(':')
        if (partsA.size != 4 || partsB.size != 4) return false
        return partsA[0] == partsB[0] &&
            partsA[1] in EQUIVALENT_ASSET_KINDS &&
            partsB[1] in EQUIVALENT_ASSET_KINDS &&
            partsA[2] == partsB[2] &&
            partsA[3] == partsB[3]
    }

    private fun extractSingleRedirectTarget(url: String): String? {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return null
        }
        val withoutScheme = url.substringAfter("://", missingDelimiterValue = "")
        if (withoutScheme.isEmpty()) return null
        val withoutFragment = withoutScheme.substringBefore('#')
        val queryIdx = withoutFragment.indexOf('?')
        val authorityAndPath = if (queryIdx >= 0) withoutFragment.substring(0, queryIdx) else withoutFragment
        val rawQuery = if (queryIdx >= 0) withoutFragment.substring(queryIdx + 1) else null

        val slashIdx = authorityAndPath.indexOfFirst { it == '/' || it == '\\' }
        val rawAuthority = if (slashIdx >= 0) authorityAndPath.substring(0, slashIdx) else authorityAndPath
        val rawPath = if (slashIdx >= 0) authorityAndPath.substring(slashIdx).replace('\\', '/') else ""
        // Never unwrap URLs carrying '@' userinfo obfuscation
        if (rawAuthority.contains('@')) return null

        val host = rawAuthority.substringBefore(':').trim().trimEnd('.').lowercase()
        if (host.isEmpty()) return null

        val normalizedPath = rawPath.lowercase().trimEnd('/')
        val queryParams = parseQueryParams(rawQuery)

        // 1. Google / Gmail redirectors (/url?q=..., /url?url=..., /amp/s/...)
        if (GOOGLE_REDIRECT_HOST_REGEX.matches(host)) {
            if (normalizedPath == "/url") {
                val target = queryValue(queryParams, "q") ?: queryValue(queryParams, "url")
                return decodeRedirectParam(target)
            }
            if (rawPath.startsWith("/amp/s/", ignoreCase = true)) {
                val ampRest = rawPath.substring("/amp/s/".length).trimStart('/')
                if (ampRest.isNotEmpty()) {
                    val rebuilt = if (rawQuery.isNullOrBlank()) "https://$ampRest" else "https://$ampRest?$rawQuery"
                    return rebuilt
                }
            }
            return null
        }

        // 2. YouTube outbound redirect (/redirect?q=...)
        if (host in YOUTUBE_REDIRECT_HOSTS && normalizedPath == "/redirect") {
            return decodeRedirectParam(queryValue(queryParams, "q"))
        }

        // 3. Facebook outbound redirect (/l.php?u=...)
        if (host in FACEBOOK_REDIRECT_HOSTS && normalizedPath == "/l.php") {
            return decodeRedirectParam(queryValue(queryParams, "u"))
        }

        // 4. Instagram outbound redirect (l.instagram.com/?u=...)
        if (host == "l.instagram.com" && (normalizedPath.isEmpty() || normalizedPath == "/l.php")) {
            return decodeRedirectParam(queryValue(queryParams, "u"))
        }

        // 5. Reddit outbound redirect (out.reddit.com/?url=...)
        if (host == "out.reddit.com") {
            return decodeRedirectParam(queryValue(queryParams, "url"))
        }

        // 6. Microsoft / Outlook Safe Links
        if (host == OUTLOOK_SAFELINKS_SUFFIX || host.endsWith(".$OUTLOOK_SAFELINKS_SUFFIX")) {
            return decodeRedirectParam(queryValue(queryParams, "url"))
        }

        // 7. Tumblr outbound redirect (t.umblr.com/redirect?z=...)
        if (host == "t.umblr.com" && normalizedPath == "/redirect") {
            return decodeRedirectParam(queryValue(queryParams, "z"))
        }

        return null
    }

    private fun decodeRedirectParam(rawParam: String?): String? {
        val trimmed = rawParam?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // Handle single double-encoding (e.g. "https%3A%2F%2F...") cleanly
        return if (
            trimmed.startsWith("https%3a%2f%2f", ignoreCase = true) ||
            trimmed.startsWith("http%3a%2f%2f", ignoreCase = true)
        ) {
            runCatching { URLDecoder.decode(trimmed, Charsets.UTF_8.name()) }.getOrDefault(trimmed).trim()
        } else {
            trimmed
        }
    }

    private fun isAllowedUnwrappedDestination(candidate: String): Boolean {
        val lower = candidate.lowercase()
        return when {
            lower.startsWith("http://") || lower.startsWith("https://") ->
                !LocalDomainAnalyzer.extractHostnameOnly(candidate).isNullOrBlank()
            lower.startsWith("solana:") || lower.startsWith("gatolana://") -> true
            else -> false
        }
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
            val key = runCatching { URLDecoder.decode(rawKey, Charsets.UTF_8.name()) }.getOrDefault(rawKey)
            val value = runCatching { URLDecoder.decode(rawVal, Charsets.UTF_8.name()) }.getOrDefault(rawVal)
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    private fun queryValue(query: Map<String, String>, key: String): String? =
        query[key] ?: query.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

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
        if (trimmed.startsWith("//")) {
            return "https:$trimmed"
        }
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            return "http://" + trimmed.substring(7)
        }
        if (trimmed.startsWith("https://", ignoreCase = true)) {
            return "https://" + trimmed.substring(8)
        }
        if (RFC3986_SCHEME_REGEX.containsMatchIn(trimmed) && !HOST_PORT_PREFIX_REGEX.containsMatchIn(trimmed)) {
            return trimmed
        }
        // Treat schemeless host/path inputs (e.g. "pump.fun/coin/<MINT>" or "jup.ag") as HTTPS URLs
        // only when the authority has a real TLD or IPv4 host (never promoting "1.5" or "v1.0.2").
        if (trimmed.none { it.isWhitespace() } &&
            trimmed.contains('.') &&
            !GateIntentParser.isValidSolanaPublicKey(trimmed) &&
            hasValidSchemelessHost(trimmed)
        ) {
            return "https://$trimmed"
        }
        return trimmed
    }

    private fun hasValidSchemelessHost(candidate: String): Boolean {
        val boundaryIdx = candidate.indexOfFirst { it == '/' || it == '\\' || it == '?' || it == '#' }
        val authority = if (boundaryIdx >= 0) candidate.substring(0, boundaryIdx) else candidate
        val hostPort = authority.substringAfterLast('@')
        val host = hostPort.substringBefore(':').trim().trimEnd('.')
        if (host.isEmpty() || !host.contains('.')) return false
        if (IPV4_REGEX.matches(host)) {
            return host.split('.').all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }
        }
        val tld = host.substringAfterLast('.')
        return VALID_TLD_REGEX.matches(tld)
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
