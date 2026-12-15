package app.gatolana.mobile.data

import app.gatolana.mobile.security.DomainAnalysisResult
import app.gatolana.mobile.security.DomainTrustLabel
import app.gatolana.mobile.security.LocalDomainAnalyzer
import app.gatolana.mobile.security.UnifiedUrlRouter
import app.gatolana.mobile.security.UrlClassification
import com.funkatronics.encoders.Base58
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

enum class GateInvocationSource {
    LINK_CLICK,
    PROCESS_TEXT,
    SHARE_SEND,
    SOLANA_URI,
    DEEP_LINK,
}

interface GateTarget {
    val rawInput: String
    val originalUrl: String?
        get() = null
    val source: GateInvocationSource
        get() = GateInvocationSource.DEEP_LINK

    data class SquadsProposal(
        val multisigPda: String,
        val transactionIndex: String,
        val cluster: SolanaCluster,
        override val rawInput: String,
        override val originalUrl: String? = null,
        override val source: GateInvocationSource = GateInvocationSource.DEEP_LINK,
    ) : GateTarget {
        fun toCanonicalUri(): String =
            "gatolana://proposal?multisig=$multisigPda&index=$transactionIndex&cluster=${cluster.wireName()}"
    }

    data class TokenInspection(
        val mint: String,
        val cluster: SolanaCluster,
        override val rawInput: String,
        override val originalUrl: String? = null,
        val sourcePlatform: String? = null,
        override val source: GateInvocationSource = GateInvocationSource.DEEP_LINK,
        val verifyAccountType: Boolean = false,
    ) : GateTarget

    data class PoolUrlTarget(
        val dex: String,
        val poolAddress: String,
        override val originalUrl: String,
        val cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
        override val rawInput: String = originalUrl,
        override val source: GateInvocationSource = GateInvocationSource.LINK_CLICK,
    ) : GateTarget

    data class SolanaPayRequest(
        val recipient: String,
        val amount: String? = null,
        val splTokenMint: String? = null,
        val label: String? = null,
        val message: String? = null,
        val memo: String? = null,
        val cluster: SolanaCluster = SolanaCluster.DEVNET,
        override val rawInput: String,
        override val originalUrl: String? = null,
        override val source: GateInvocationSource = GateInvocationSource.SOLANA_URI,
    ) : GateTarget

    data class RawTransactionReview(
        val transactionBase64: String,
        val cluster: SolanaCluster = SolanaCluster.DEVNET,
        override val rawInput: String,
        override val originalUrl: String? = null,
        override val source: GateInvocationSource = GateInvocationSource.DEEP_LINK,
    ) : GateTarget

    data class WebsiteCheck(
        val url: String,
        val host: String,
        val classification: UrlClassification,
        val trustLabel: DomainTrustLabel = LocalDomainAnalyzer.defaultTrustLabelFor(classification),
        val analysis: DomainAnalysisResult? = null,
        override val rawInput: String = url,
        override val originalUrl: String? = url,
        override val source: GateInvocationSource = GateInvocationSource.LINK_CLICK,
    ) : GateTarget

    data class Unsupported(
        override val rawInput: String,
        val reason: String,
        override val originalUrl: String? = null,
        override val source: GateInvocationSource = GateInvocationSource.DEEP_LINK,
    ) : GateTarget
}

typealias PoolUrlTarget = GateTarget.PoolUrlTarget

/**
 * Pure-Kotlin parser for QR payloads, supported token-platform HTTPS links,
 * ACTION_PROCESS_TEXT selections, ACTION_SEND shared text, gatolana:// URIs,
 * and solana: payment/transfer URIs.
 *
 * Security rule: QR/deep-link proposal payloads carry ONLY proposal identifiers
 * (multisigPda, transactionIndex, cluster). Amounts, recipients, and permissions are ALWAYS
 * reconstructed locally from on-chain account state — never trusted from URI parameters.
 */
object GateIntentParser {

    private val GATOLANA_URI_REGEX = Regex("""(?<=^|[\s"'<(\[])gatolana://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val SOLANA_URI_REGEX = Regex("""(?<=^|[\s"'<(\[])solana:[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val HTTPS_URL_REGEX = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val BASE58_CANDIDATE_REGEX = Regex("""(?<![1-9A-HJ-NP-Za-km-z])[1-9A-HJ-NP-Za-km-z]{32,44}(?![1-9A-HJ-NP-Za-km-z])""")

    private const val WRAPPED_SOL_MINT = "So11111111111111111111111111111111111111112"
    private const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private const val USDT_MINT = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB"
    private val COMMON_QUOTE_MINTS = setOf(WRAPPED_SOL_MINT, USDC_MINT, USDT_MINT)

    private const val GATOLANA_WORKER_HOST = "gatolana-worker.hiehie3829.workers.dev"

    private val SUPPORTED_TOKEN_PLATFORMS = listOf(
        "pump.fun",
        "dexscreener.com",
        "solscan.io",
        "birdeye.so",
        "jup.ag",
        "geckoterminal.com",
        "gmgn.ai",
        "raydium.io",
        "rugcheck.xyz",
        "explorer.solana.com",
        "axiom.trade",
        "photon-sol.tinyastro.io",
    )

    private data class ParsedHttpUrl(
        val rawUrl: String,
        val host: String,
        val pathSegments: List<String>,
        val rawPath: String,
        val rawQuery: String?,
        val hasUserInfo: Boolean = false,
    )

    @JvmOverloads
    fun parse(
        rawInput: String?,
        source: GateInvocationSource? = null,
    ): GateTarget {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return GateTarget.Unsupported(
                rawInput = "",
                reason = "No Solana address, link, or transaction payload was provided.",
                source = source ?: GateInvocationSource.DEEP_LINK,
            )
        }

        // 1. Detect direct HTTP(S) or protocol-relative URLs FIRST so query params like
        //    "?cluster=solana:devnet" or "?ref=gatolana://..." are never hijacked by URI regexes.
        val directUrl = when {
            (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) &&
                trimmed.none { it.isWhitespace() } -> trimmed
            trimmed.startsWith("//") && trimmed.none { it.isWhitespace() } -> "https:$trimmed"
            else -> null
        }

        if (directUrl != null) {
            val unwrappedDirect = UnifiedUrlRouter.unwrapKnownRedirectUrl(directUrl)
            if (unwrappedDirect.startsWith("gatolana://", ignoreCase = true)) {
                parseGatolanaUri(
                    uriStr = unwrappedDirect,
                    originalInput = trimmed,
                    source = source ?: GateInvocationSource.DEEP_LINK,
                )?.let { return it }
            }
            if (unwrappedDirect.startsWith("solana:", ignoreCase = true)) {
                parseSolanaUri(
                    solanaUri = unwrappedDirect,
                    originalInput = trimmed,
                    source = source ?: GateInvocationSource.SOLANA_URI,
                )?.let { return it }
            }

            val effectiveSource = source ?: GateInvocationSource.LINK_CLICK
            parseHttpsUrl(unwrappedDirect, trimmed, effectiveSource)?.let { return it }

            buildWebsiteCheckTarget(
                urlStr = unwrappedDirect,
                originalInput = trimmed,
                source = effectiveSource,
            )?.let { return it }

            return GateTarget.Unsupported(
                rawInput = trimmed,
                reason = "Could not find a valid Solana mint, token link, solana: URI, or gatolana:// link.",
                originalUrl = unwrappedDirect,
                source = effectiveSource,
            )
        }

        // 2. Check for direct or embedded gatolana:// URI (boundary-anchored)
        GATOLANA_URI_REGEX.find(trimmed)?.value?.let { rawMatch ->
            val uriStr = cleanEmbeddedUrl(rawMatch)
            val effectiveSource = source ?: GateInvocationSource.DEEP_LINK
            parseGatolanaUri(uriStr, trimmed, effectiveSource)?.let { return it }
        }

        // 3. Check for direct or embedded solana: URI (Solana Pay / transfer, boundary-anchored)
        SOLANA_URI_REGEX.find(trimmed)?.value?.let { rawMatch ->
            val solanaUri = cleanEmbeddedUrl(rawMatch)
            val effectiveSource = source ?: GateInvocationSource.SOLANA_URI
            parseSolanaUri(solanaUri, trimmed, effectiveSource)?.let { return it }
        }

        // 4. Embedded HTTP(S) URLs in shared/selected text:
        //    Unwrap known redirectors and enforce BLOCKLISTED > SUSPICIOUS > TOKEN_LINK precedence.
        val rawEmbeddedMatches = HTTPS_URL_REGEX.findAll(trimmed)
            .map { cleanEmbeddedUrl(it.value) }
            .filter { it.isNotEmpty() }
            .toList()
        val candidateUrls = rawEmbeddedMatches.map { UnifiedUrlRouter.unwrapKnownRedirectUrl(it) }

        val embeddedWebsiteChecks = candidateUrls
            .filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
            .mapNotNull { urlStr ->
                buildWebsiteCheckTarget(
                    urlStr = urlStr,
                    originalInput = trimmed,
                    source = source ?: GateInvocationSource.PROCESS_TEXT,
                )
            }

        // 4a. BLOCKLISTED embedded URL always wins over everything else
        embeddedWebsiteChecks.firstOrNull {
            it.classification == UrlClassification.BLOCKLISTED
        }?.let { return it }

        // 4b. SUSPICIOUS embedded URL always wins over token/pool links and Base58 scans
        embeddedWebsiteChecks.firstOrNull {
            it.classification == UrlClassification.SUSPICIOUS
        }?.let { return it }

        // 4c. Supported token/pool/app-link routes (or unwrapped gatolana:// / solana: targets)
        for (urlStr in candidateUrls) {
            val effectiveSource = source ?: GateInvocationSource.PROCESS_TEXT
            if (urlStr.startsWith("gatolana://", ignoreCase = true)) {
                parseGatolanaUri(urlStr, trimmed, source ?: GateInvocationSource.DEEP_LINK)?.let { return it }
            } else if (urlStr.startsWith("solana:", ignoreCase = true)) {
                parseSolanaUri(urlStr, trimmed, source ?: GateInvocationSource.SOLANA_URI)?.let { return it }
            } else {
                parseHttpsUrl(urlStr, trimmed, effectiveSource)?.let { return it }
            }
        }

        // 5. Direct or embedded 32-byte Base58 Solana mint/pubkey -> Mainnet Token Inspection
        //    Strip matched HTTP(S) URLs before scanning so random IDs inside Web2 URLs
        //    (e.g. Google Docs IDs or tracking parameters) are never misparsed as Solana mints.
        val textWithoutUrls = if (rawEmbeddedMatches.isEmpty()) {
            trimmed
        } else {
            HTTPS_URL_REGEX.replace(trimmed, " ")
        }
        val candidate = BASE58_CANDIDATE_REGEX.findAll(textWithoutUrls)
            .map { it.value }
            .firstOrNull { isValidSolanaPublicKey(it) }

        if (candidate != null) {
            val effectiveSource = source ?: GateInvocationSource.PROCESS_TEXT
            return GateTarget.TokenInspection(
                mint = candidate,
                cluster = SolanaCluster.MAINNET_BETA,
                rawInput = trimmed,
                originalUrl = null,
                source = effectiveSource,
            )
        }

        // 6. Fallback to embedded WebsiteCheck if shared text contained an HTTP(S) link
        embeddedWebsiteChecks.firstOrNull()?.let { return it }

        return GateTarget.Unsupported(
            rawInput = trimmed,
            reason = "Could not find a valid Solana mint, token link, solana: URI, or gatolana:// link.",
            originalUrl = null,
            source = source ?: GateInvocationSource.DEEP_LINK,
        )
    }

    fun isValidSolanaPublicKey(value: String): Boolean {
        val s = value.trim()
        if (s.length !in 32..44) return false
        return try {
            Base58.decode(s).size == 32
        } catch (_: Exception) {
            false
        }
    }

    fun parseCluster(raw: String?, default: SolanaCluster): SolanaCluster {
        return when (raw?.trim()?.lowercase()) {
            // SolanaCluster models mainnet-beta vs non-mainnet devnet; map testnet to DEVNET
            // so non-mainnet tokens are never mistaken for mainnet-beta assets while preserving originalUrl.
            "devnet", "solana:devnet", "testnet", "solana:testnet" -> SolanaCluster.DEVNET
            "mainnet", "mainnet-beta", "solana:mainnet", "solana:mainnet-beta" -> SolanaCluster.MAINNET_BETA
            else -> default
        }
    }

    /**
     * Decodes a Base64 or URL-safe Base64 transaction string (including query-param '+' -> ' ' recovery)
     * and returns canonical standard Base64 or null if invalid/empty.
     */
    fun normalizeBase64Transaction(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val recovered = trimmed.replace(' ', '+').replace("\n", "").replace("\r", "")
        val decoded = decodeFlexibleBase64(recovered) ?: return null
        if (decoded.isEmpty()) return null
        return Base64.getEncoder().encodeToString(decoded)
    }

    private fun decodeFlexibleBase64(value: String): ByteArray? {
        val isUrlSafe = value.contains('-') || value.contains('_')
        val padded = when (val rem = value.length % 4) {
            0 -> value
            2 -> "$value=="
            3 -> "$value="
            else -> return null
        }
        return runCatching {
            if (isUrlSafe) {
                Base64.getUrlDecoder().decode(padded)
            } else {
                Base64.getDecoder().decode(padded)
            }
        }.getOrElse {
            runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull()
        }
    }

    private fun cleanEmbeddedUrl(url: String): String {
        var result = url
        while (result.isNotEmpty() && result.last() in charArrayOf('.', ',', ';', ')', ']', '!')) {
            result = result.dropLast(1)
        }
        return result
    }

    private fun parseHttpUrlComponents(urlStr: String): ParsedHttpUrl? {
        val parsedUri = if (!urlStr.contains('\\')) runCatching { URI(urlStr) }.getOrNull() else null
        if (parsedUri != null && !parsedUri.host.isNullOrBlank()) {
            val rawHost = parsedUri.host
            val host = if (rawHost.startsWith("[") && rawHost.endsWith("]")) {
                rawHost.substring(1, rawHost.length - 1).lowercase()
            } else {
                rawHost.lowercase().trimEnd('.')
            }
            val rawPath = parsedUri.rawPath.orEmpty()
            val segments = rawPath.split('/').filter { it.isNotBlank() }
            return ParsedHttpUrl(
                rawUrl = urlStr,
                host = host,
                pathSegments = segments,
                rawPath = rawPath,
                rawQuery = parsedUri.rawQuery,
                hasUserInfo = !parsedUri.rawUserInfo.isNullOrBlank(),
            )
        }

        // Resilient manual fallback when query params contain unencoded characters or backslashes
        val withoutScheme = urlStr.substringAfter("://", missingDelimiterValue = "")
        if (withoutScheme.isEmpty()) return null
        val withoutFragment = withoutScheme.substringBefore('#')
        val queryIndex = withoutFragment.indexOf('?')
        val authorityAndPath = if (queryIndex >= 0) withoutFragment.substring(0, queryIndex) else withoutFragment
        val rawQuery = if (queryIndex >= 0) withoutFragment.substring(queryIndex + 1) else null

        val slashIndex = authorityAndPath.indexOfFirst { it == '/' || it == '\\' }
        val authority = if (slashIndex >= 0) authorityAndPath.substring(0, slashIndex) else authorityAndPath
        val rawPath = if (slashIndex >= 0) {
            authorityAndPath.substring(slashIndex).replace('\\', '/')
        } else {
            ""
        }
        val atIndex = authority.lastIndexOf('@')
        val hasUserInfo = atIndex >= 0 && authority.substring(0, atIndex).isNotBlank()
        val hostPort = if (atIndex >= 0) authority.substring(atIndex + 1) else authority
        val host = if (hostPort.startsWith("[")) {
            val closingIdx = hostPort.indexOf(']')
            if (closingIdx > 1) hostPort.substring(1, closingIdx).trim().lowercase() else ""
        } else {
            hostPort
                .substringBefore(':')
                .lowercase()
                .trimEnd('.')
        }
        if (host.isBlank()) return null

        val segments = rawPath.split('/').filter { it.isNotBlank() }
        return ParsedHttpUrl(
            rawUrl = urlStr,
            host = host,
            pathSegments = segments,
            rawPath = rawPath,
            rawQuery = rawQuery,
            hasUserInfo = hasUserInfo,
        )
    }

    private fun resolveSupportedPlatformHost(host: String): String {
        val normalized = host.lowercase().trimEnd('.').removePrefix("www.")
        for (platform in SUPPORTED_TOKEN_PLATFORMS) {
            if (normalized == platform || normalized.endsWith(".$platform")) {
                return platform
            }
        }
        return normalized
    }

    private fun parseHttpsUrl(
        urlStr: String,
        originalInput: String,
        source: GateInvocationSource,
    ): GateTarget? {
        val parsed = parseHttpUrlComponents(urlStr) ?: return null
        // URLs with '@' authority obfuscation must always fall through to WebsiteCheck security review.
        if (parsed.hasUserInfo) return null

        val host = parsed.host
        val canonicalHost = resolveSupportedPlatformHost(host)
        val segments = parsed.pathSegments
        val query = parseQueryParams(parsed.rawQuery)
        val cluster = parseCluster(queryValue(query, "cluster"), default = SolanaCluster.MAINNET_BETA)

        // A. Gatolana Worker HTTPS App Links & proposal links (/proposal, /token, /review)
        if (host == GATOLANA_WORKER_HOST || parsed.rawPath.equals("/proposal", ignoreCase = true)) {
            val firstSeg = segments.firstOrNull()?.lowercase().orEmpty()
            when (firstSeg) {
                "proposal" -> {
                    parseProposalFromQuery(
                        query = query,
                        originalInput = originalInput,
                        originalUrl = urlStr,
                        source = source,
                    )?.let { return it }
                    if (host == GATOLANA_WORKER_HOST) {
                        return GateTarget.Unsupported(
                            rawInput = originalInput,
                            reason = "Proposal link is missing a valid multisig or transaction index.",
                            originalUrl = urlStr,
                            source = source,
                        )
                    }
                }
                "token" -> if (host == GATOLANA_WORKER_HOST) {
                    val mint = queryValue(query, "mint") ?: segments.getOrNull(1)?.let(::decodeSegment)
                    if (mint != null && isValidSolanaPublicKey(mint)) {
                        return GateTarget.TokenInspection(
                            mint = mint,
                            cluster = cluster,
                            rawInput = originalInput,
                            originalUrl = urlStr,
                            sourcePlatform = "gatolana",
                            source = source,
                        )
                    }
                    return GateTarget.Unsupported(
                        rawInput = originalInput,
                        reason = "Token link does not contain a valid Solana mint address.",
                        originalUrl = urlStr,
                        source = source,
                    )
                }
                "review", "review-tx" -> if (host == GATOLANA_WORKER_HOST) {
                    return parseReviewTxFromQuery(
                        query = query,
                        originalInput = originalInput,
                        originalUrl = urlStr,
                        source = source,
                    )
                }
            }
        }

        // B. 12 supported token and explorer platforms (case-insensitive host, optional www., preserved cluster & originalUrl)
        return when (canonicalHost) {
            "pump.fun" -> {
                val coinIdx = segments.indexOfFirst { it.equals("coin", ignoreCase = true) }
                when {
                    // /coin/<MINT>
                    segments.size >= 2 && segments[0].equals("coin", ignoreCase = true) -> {
                        val mint = decodeSegment(segments[1])
                        if (isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "pump.fun",
                                source = source,
                                verifyAccountType = false,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Pump.fun link does not contain a valid Solana mint address.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    // /<any_segment>/coin/<MINT> (generic 3+-segment coin subpath)
                    segments.size >= 3 && segments[segments.size - 2].equals("coin", ignoreCase = true) -> {
                        val mint = decodeSegment(segments.last())
                        if (isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "pump.fun",
                                source = source,
                                verifyAccountType = false,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Pump.fun link does not contain a valid Solana mint address.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    // Deeper coin routes such as /<prefix>/coin/<MINT>/<tab>
                    coinIdx in 1 until segments.lastIndex -> {
                        val mint = decodeSegment(segments[coinIdx + 1])
                        if (isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "pump.fun",
                                source = source,
                                verifyAccountType = false,
                            )
                        } else {
                            null
                        }
                    }

                    // Root /<MINT> (exact 1 path segment AND valid 32-byte Base58 pubkey only;
                    // ordinary routes like /, /board, /profile, /create, /coins remain WebsiteCheck)
                    segments.size == 1 -> {
                        val candidate = decodeSegment(segments[0])
                        if (isValidSolanaPublicKey(candidate)) {
                            GateTarget.TokenInspection(
                                mint = candidate,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "pump.fun",
                                source = source,
                                verifyAccountType = false,
                            )
                        } else {
                            null
                        }
                    }

                    else -> null
                }
            }

            "dexscreener.com" -> {
                if (segments.size >= 2 && segments[0].equals("solana", ignoreCase = true)) {
                    val poolAddress = decodeSegment(segments[1])
                    if (isValidSolanaPublicKey(poolAddress)) {
                        GateTarget.PoolUrlTarget(
                            dex = "dexscreener",
                            poolAddress = poolAddress,
                            originalUrl = urlStr,
                            cluster = cluster,
                            rawInput = originalInput,
                            source = source,
                        )
                    } else {
                        GateTarget.Unsupported(
                            rawInput = originalInput,
                            reason = "DexScreener Solana link does not contain a valid pool or token address.",
                            originalUrl = urlStr,
                            source = source,
                        )
                    }
                } else {
                    null
                }
            }

            "solscan.io" -> {
                val first = segments.firstOrNull()?.lowercase()
                when {
                    segments.size >= 2 && first == "token" -> {
                        val mint = decodeSegment(segments[1])
                        if (isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "solscan.io",
                                source = source,
                                verifyAccountType = false,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Solscan link does not contain a valid Solana token mint.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    segments.size >= 2 && first == "account" -> {
                        val address = decodeSegment(segments[1])
                        if (isValidSolanaPublicKey(address)) {
                            GateTarget.TokenInspection(
                                mint = address,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "solscan.io",
                                source = source,
                                verifyAccountType = true,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Solscan account link does not contain a valid Solana address.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    else -> null
                }
            }

            "birdeye.so" -> {
                val chain = queryValue(query, "chain")?.trim()?.lowercase()
                when {
                    segments.size >= 2 && segments[0].equals("token", ignoreCase = true) -> {
                        if (chain != null && chain != "solana") {
                            return GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Birdeye link targets non-Solana chain '$chain'.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                        val mint = decodeSegment(segments[1])
                        if (isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "birdeye.so",
                                source = source,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Birdeye link does not contain a valid Solana token mint.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    segments.size >= 3 && segments[1].equals("token", ignoreCase = true) -> {
                        val pathChain = segments[0].lowercase()
                        if (pathChain != "solana") {
                            return GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Birdeye link targets non-Solana chain '$pathChain'.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                        if (chain != null && chain != "solana") {
                            return GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Birdeye link targets non-Solana chain '$chain'.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                        val mint = decodeSegment(segments[2])
                        if (isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "birdeye.so",
                                source = source,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Birdeye link does not contain a valid Solana token mint.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    else -> null
                }
            }

            "jup.ag" -> {
                val first = segments.firstOrNull()?.lowercase()
                when (first) {
                    "tokens", "token" -> {
                        if (segments.size < 2) {
                            null
                        } else {
                            val mint = decodeSegment(segments[1])
                            if (isValidSolanaPublicKey(mint)) {
                                GateTarget.TokenInspection(
                                    mint = mint,
                                    cluster = cluster,
                                    rawInput = originalInput,
                                    originalUrl = urlStr,
                                    sourcePlatform = "jup.ag",
                                    source = source,
                                )
                            } else {
                                GateTarget.Unsupported(
                                    rawInput = originalInput,
                                    reason = "Jupiter token link does not contain a valid Solana mint.",
                                    originalUrl = urlStr,
                                    source = source,
                                )
                            }
                        }
                    }

                    "swap" -> {
                        val hasSwapArgs = segments.size >= 2 ||
                            listOf("buy", "sell", "inputMint", "outputMint").any { queryValue(query, it) != null }
                        if (!hasSwapArgs) {
                            null
                        } else {
                            val mint = extractJupiterSwapMint(segments.drop(1), query)
                            if (mint != null) {
                                GateTarget.TokenInspection(
                                    mint = mint,
                                    cluster = cluster,
                                    rawInput = originalInput,
                                    originalUrl = urlStr,
                                    sourcePlatform = "jup.ag",
                                    source = source,
                                )
                            } else {
                                GateTarget.Unsupported(
                                    rawInput = originalInput,
                                    reason = "Could not extract a Solana mint address from this Jupiter swap link.",
                                    originalUrl = urlStr,
                                    source = source,
                                )
                            }
                        }
                    }

                    else -> null
                }
            }

            "geckoterminal.com" -> {
                if (segments.size >= 3 && segments[0].equals("solana", ignoreCase = true)) {
                    val kind = segments[1].lowercase()
                    val addr = decodeSegment(segments[2])
                    when (kind) {
                        "tokens" -> {
                            if (isValidSolanaPublicKey(addr)) {
                                GateTarget.TokenInspection(
                                    mint = addr,
                                    cluster = cluster,
                                    rawInput = originalInput,
                                    originalUrl = urlStr,
                                    sourcePlatform = "geckoterminal.com",
                                    source = source,
                                )
                            } else {
                                GateTarget.Unsupported(
                                    rawInput = originalInput,
                                    reason = "GeckoTerminal token link does not contain a valid Solana mint.",
                                    originalUrl = urlStr,
                                    source = source,
                                )
                            }
                        }

                        "pools" -> {
                            if (isValidSolanaPublicKey(addr)) {
                                GateTarget.PoolUrlTarget(
                                    dex = "geckoterminal",
                                    poolAddress = addr,
                                    originalUrl = urlStr,
                                    cluster = cluster,
                                    rawInput = originalInput,
                                    source = source,
                                )
                            } else {
                                GateTarget.Unsupported(
                                    rawInput = originalInput,
                                    reason = "GeckoTerminal pool link does not contain a valid Solana pool address.",
                                    originalUrl = urlStr,
                                    source = source,
                                )
                            }
                        }

                        else -> null
                    }
                } else {
                    null
                }
            }

            "gmgn.ai" -> {
                if (segments.size >= 3 && segments[1].equals("token", ignoreCase = true)) {
                    val chain = segments[0].lowercase()
                    if (chain != "sol" && chain != "solana") {
                        return GateTarget.Unsupported(
                            rawInput = originalInput,
                            reason = "GMGN link targets non-Solana chain '$chain'.",
                            originalUrl = urlStr,
                            source = source,
                        )
                    }
                    val rawTokenSeg = decodeSegment(segments[2])
                    val mint = when {
                        isValidSolanaPublicKey(rawTokenSeg) -> rawTokenSeg
                        isValidSolanaPublicKey(rawTokenSeg.substringAfterLast('_')) ->
                            rawTokenSeg.substringAfterLast('_')
                        else -> null
                    }
                    if (mint != null) {
                        GateTarget.TokenInspection(
                            mint = mint,
                            cluster = cluster,
                            rawInput = originalInput,
                            originalUrl = urlStr,
                            sourcePlatform = "gmgn.ai",
                            source = source,
                        )
                    } else {
                        GateTarget.Unsupported(
                            rawInput = originalInput,
                            reason = "GMGN link does not contain a valid Solana token mint.",
                            originalUrl = urlStr,
                            source = source,
                        )
                    }
                } else {
                    null
                }
            }

            "raydium.io", "v3.raydium.io" -> {
                val first = segments.firstOrNull()?.lowercase()
                val isPoolSection = first == "pools" || first == "liquidity-pools" || first == "clmm"
                val poolIdQuery = queryValue(query, "pool_id")
                    ?: queryValue(query, "poolId")
                    ?: queryValue(query, "amm_id")
                    ?: queryValue(query, "ammId")
                    ?: if (isPoolSection) queryValue(query, "id") else null
                val tokenQuery = queryValue(query, "token")
                val swapMint = extractRaydiumSwapMint(query)

                when {
                    swapMint != null -> GateTarget.TokenInspection(
                        mint = swapMint,
                        cluster = cluster,
                        rawInput = originalInput,
                        originalUrl = urlStr,
                        sourcePlatform = "raydium.io",
                        source = source,
                    )

                    tokenQuery != null && isValidSolanaPublicKey(tokenQuery) -> GateTarget.TokenInspection(
                        mint = tokenQuery,
                        cluster = cluster,
                        rawInput = originalInput,
                        originalUrl = urlStr,
                        sourcePlatform = "raydium.io",
                        source = source,
                    )

                    poolIdQuery != null && isValidSolanaPublicKey(poolIdQuery) -> GateTarget.PoolUrlTarget(
                        dex = "raydium",
                        poolAddress = poolIdQuery,
                        originalUrl = urlStr,
                        cluster = cluster,
                        rawInput = originalInput,
                        source = source,
                    )

                    first == "pools" && segments.size >= 2 -> {
                        val poolAddr = decodeSegment(segments[1])
                        if (isValidSolanaPublicKey(poolAddr)) {
                            GateTarget.PoolUrlTarget(
                                dex = "raydium",
                                poolAddress = poolAddr,
                                originalUrl = urlStr,
                                cluster = cluster,
                                rawInput = originalInput,
                                source = source,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Raydium pool link does not contain a valid Solana pool address.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    (first == "liquidity-pools" || first == "clmm") && segments.size >= 2 -> {
                        val pathPoolAddr = segments.drop(1)
                            .map(::decodeSegment)
                            .firstOrNull(::isValidSolanaPublicKey)
                        if (pathPoolAddr != null) {
                            GateTarget.PoolUrlTarget(
                                dex = "raydium",
                                poolAddress = pathPoolAddr,
                                originalUrl = urlStr,
                                cluster = cluster,
                                rawInput = originalInput,
                                source = source,
                            )
                        } else {
                            null
                        }
                    }

                    else -> null
                }
            }

            "rugcheck.xyz" -> {
                if (segments.size >= 2 && segments[0].equals("tokens", ignoreCase = true)) {
                    val mint = decodeSegment(segments[1])
                    if (isValidSolanaPublicKey(mint)) {
                        GateTarget.TokenInspection(
                            mint = mint,
                            cluster = cluster,
                            rawInput = originalInput,
                            originalUrl = urlStr,
                            sourcePlatform = "rugcheck.xyz",
                            source = source,
                        )
                    } else {
                        GateTarget.Unsupported(
                            rawInput = originalInput,
                            reason = "RugCheck link does not contain a valid Solana token mint.",
                            originalUrl = urlStr,
                            source = source,
                        )
                    }
                } else {
                    null
                }
            }

            "explorer.solana.com" -> {
                val first = segments.firstOrNull()?.lowercase()
                when {
                    segments.size >= 2 && first == "token" -> {
                        val mint = decodeSegment(segments[1])
                        if (isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "explorer.solana.com",
                                source = source,
                                verifyAccountType = false,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Solana Explorer link does not contain a valid Solana address.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    segments.size >= 2 && first == "address" -> {
                        val addr = decodeSegment(segments[1])
                        if (isValidSolanaPublicKey(addr)) {
                            GateTarget.TokenInspection(
                                mint = addr,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "explorer.solana.com",
                                source = source,
                                verifyAccountType = true,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Solana Explorer link does not contain a valid Solana address.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    else -> null
                }
            }

            "axiom.trade" -> {
                val first = segments.firstOrNull()?.lowercase()
                when (first) {
                    "meme" -> {
                        if (segments.size < 2) {
                            null
                        } else {
                            val addr = decodeSegment(segments[1])
                            if (isValidSolanaPublicKey(addr)) {
                                GateTarget.PoolUrlTarget(
                                    dex = "axiom",
                                    poolAddress = addr,
                                    originalUrl = urlStr,
                                    cluster = cluster,
                                    rawInput = originalInput,
                                    source = source,
                                )
                            } else {
                                GateTarget.Unsupported(
                                    rawInput = originalInput,
                                    reason = "Axiom link does not contain a valid Solana pool or token address.",
                                    originalUrl = urlStr,
                                    source = source,
                                )
                            }
                        }
                    }

                    "t", "token" -> {
                        if (segments.size < 2) {
                            null
                        } else {
                            val mint = decodeSegment(segments[1])
                            if (isValidSolanaPublicKey(mint)) {
                                GateTarget.TokenInspection(
                                    mint = mint,
                                    cluster = cluster,
                                    rawInput = originalInput,
                                    originalUrl = urlStr,
                                    sourcePlatform = "axiom.trade",
                                    source = source,
                                )
                            } else {
                                GateTarget.Unsupported(
                                    rawInput = originalInput,
                                    reason = "Axiom link does not contain a valid Solana token mint.",
                                    originalUrl = urlStr,
                                    source = source,
                                )
                            }
                        }
                    }

                    else -> null
                }
            }

            "photon-sol.tinyastro.io" -> {
                val lpIdx = segments.indexOfFirst { it.equals("lp", ignoreCase = true) }
                val tokenIdx = segments.indexOfFirst { it.equals("token", ignoreCase = true) }
                val refIdx = segments.indexOfFirst { it.equals("r", ignoreCase = true) }
                when {
                    lpIdx >= 0 && lpIdx + 1 < segments.size -> {
                        val poolAddr = decodeSegment(segments[lpIdx + 1])
                        if (isValidSolanaPublicKey(poolAddr)) {
                            GateTarget.PoolUrlTarget(
                                dex = "photon",
                                poolAddress = poolAddr,
                                originalUrl = urlStr,
                                cluster = cluster,
                                rawInput = originalInput,
                                source = source,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Photon LP link does not contain a valid Solana pool address.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    tokenIdx >= 0 && tokenIdx + 1 < segments.size -> {
                        val mint = decodeSegment(segments[tokenIdx + 1])
                        if (isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "photon-sol.tinyastro.io",
                                source = source,
                            )
                        } else {
                            GateTarget.Unsupported(
                                rawInput = originalInput,
                                reason = "Photon token link does not contain a valid Solana mint.",
                                originalUrl = urlStr,
                                source = source,
                            )
                        }
                    }

                    refIdx >= 0 && segments.lastIndex > refIdx -> {
                        val mint = decodeSegment(segments.last())
                        if (isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = cluster,
                                rawInput = originalInput,
                                originalUrl = urlStr,
                                sourcePlatform = "photon-sol.tinyastro.io",
                                source = source,
                            )
                        } else {
                            null
                        }
                    }

                    else -> null
                }
            }

            else -> null
        }
    }

    private fun queryValue(query: Map<String, String>, key: String): String? =
        query[key] ?: query.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    private fun buildWebsiteCheckTarget(
        urlStr: String,
        originalInput: String,
        source: GateInvocationSource,
    ): GateTarget.WebsiteCheck? {
        val analysis = LocalDomainAnalyzer.analyze(urlStr)
        if (analysis.normalizedHost.isBlank()) return null
        return GateTarget.WebsiteCheck(
            url = urlStr,
            host = analysis.normalizedHost,
            classification = analysis.classification,
            trustLabel = analysis.trustLabel,
            analysis = analysis,
            rawInput = originalInput,
            originalUrl = urlStr,
            source = source,
        )
    }

    private fun extractRaydiumSwapMint(query: Map<String, String>): String? {
        val outputParam = queryValue(query, "outputMint") ?: queryValue(query, "outputCurrency")
        val inputParam = queryValue(query, "inputMint") ?: queryValue(query, "inputCurrency")
        val candidates = listOfNotNull(outputParam, inputParam)
            .map { it.trim() }
            .filter { isValidSolanaPublicKey(it) }
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull { it !in COMMON_QUOTE_MINTS } ?: candidates.first()
    }

    private fun extractJupiterSwapMint(
        afterSwapSegments: List<String>,
        query: Map<String, String>,
    ): String? {
        // Handle query-based Jupiter swap URLs (e.g., ?sell=...&buy=<mint>)
        val buyParam = queryValue(query, "buy") ?: queryValue(query, "outputMint")
        val sellParam = queryValue(query, "sell") ?: queryValue(query, "inputMint")
        val queryCandidates = listOfNotNull(buyParam, sellParam).filter { isValidSolanaPublicKey(it) }
        if (queryCandidates.isNotEmpty()) {
            return queryCandidates.firstOrNull { it !in COMMON_QUOTE_MINTS } ?: queryCandidates.first()
        }

        val pairSegment = afterSwapSegments.firstOrNull()?.let(::decodeSegment) ?: return null
        // Jupiter swap formats: SOL-<mint>, USDC-<mint>, <inputMint>-<outputMint>, <mint>-SOL
        val parts = pairSegment.split('-').map { it.trim() }.filter { it.isNotEmpty() }
        val validPubkeys = parts.filter { isValidSolanaPublicKey(it) }
        if (validPubkeys.isNotEmpty()) {
            // Prefer the non-quote token (output leg first if both are non-quote)
            return validPubkeys.lastOrNull { it !in COMMON_QUOTE_MINTS } ?: validPubkeys.last()
        }

        // Also handle /swap/<input>/<output> two-segment variant if ever encountered
        val segmentPubkeys = afterSwapSegments.map(::decodeSegment).filter { isValidSolanaPublicKey(it) }
        if (segmentPubkeys.isNotEmpty()) {
            return segmentPubkeys.lastOrNull { it !in COMMON_QUOTE_MINTS } ?: segmentPubkeys.last()
        }

        return null
    }

    private fun parseGatolanaUri(
        uriStr: String,
        originalInput: String,
        source: GateInvocationSource,
    ): GateTarget? {
        val uri = runCatching { URI(uriStr) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        val pathSegment = uri.path?.trim('/')?.lowercase().orEmpty()
        val query = parseQueryParams(uri.rawQuery)

        return when {
            host == "proposal" || pathSegment == "proposal" -> {
                val multisig = query["multisig"] ?: query["multisigPda"] ?: return GateTarget.Unsupported(
                    rawInput = originalInput,
                    reason = "Proposal URI is missing a valid multisig parameter.",
                    source = source,
                )
                val indexStr = query["index"] ?: query["transactionIndex"] ?: return GateTarget.Unsupported(
                    rawInput = originalInput,
                    reason = "Proposal URI is missing a transaction index.",
                    source = source,
                )
                if (!isValidSolanaPublicKey(multisig)) {
                    return GateTarget.Unsupported(
                        rawInput = originalInput,
                        reason = "Proposal URI contains an invalid multisig public key.",
                        source = source,
                    )
                }
                val parsedIndex = indexStr.toULongOrNull() ?: return GateTarget.Unsupported(
                    rawInput = originalInput,
                    reason = "Proposal URI contains an invalid unsigned transaction index.",
                    source = source,
                )
                val cluster = parseCluster(query["cluster"], default = SolanaCluster.DEVNET)
                GateTarget.SquadsProposal(
                    multisigPda = multisig,
                    transactionIndex = parsedIndex.toString(),
                    cluster = cluster,
                    rawInput = originalInput,
                    source = source,
                )
            }

            host == "token" || pathSegment.startsWith("token") -> {
                val mint = query["mint"]
                    ?: uri.path?.trim('/')?.removePrefix("token/")?.takeIf { it.isNotBlank() }
                    ?: return GateTarget.Unsupported(
                        rawInput = originalInput,
                        reason = "Token URI is missing a mint address.",
                        source = source,
                    )
                if (!isValidSolanaPublicKey(mint)) {
                    return GateTarget.Unsupported(
                        rawInput = originalInput,
                        reason = "Token URI contains an invalid Solana mint address.",
                        source = source,
                    )
                }
                val cluster = parseCluster(query["cluster"], default = SolanaCluster.MAINNET_BETA)
                GateTarget.TokenInspection(
                    mint = mint,
                    cluster = cluster,
                    rawInput = originalInput,
                    sourcePlatform = "gatolana",
                    source = source,
                )
            }

            host == "review-tx" || host == "review" || pathSegment == "review-tx" || pathSegment == "review" -> {
                parseReviewTxFromQuery(
                    query = query,
                    originalInput = originalInput,
                    originalUrl = null,
                    source = source,
                )
            }

            else -> GateTarget.Unsupported(
                rawInput = originalInput,
                reason = "Unsupported gatolana:// route: ${host.ifBlank { pathSegment }}",
                source = source,
            )
        }
    }

    private fun parseProposalFromQuery(
        query: Map<String, String>,
        originalInput: String,
        originalUrl: String?,
        source: GateInvocationSource,
    ): GateTarget.SquadsProposal? {
        val multisig = query["multisig"] ?: query["multisigPda"] ?: return null
        val indexStr = query["index"] ?: query["transactionIndex"] ?: return null
        if (!isValidSolanaPublicKey(multisig) || indexStr.toULongOrNull() == null) return null
        return GateTarget.SquadsProposal(
            multisigPda = multisig,
            transactionIndex = indexStr.toULong().toString(),
            cluster = parseCluster(query["cluster"], default = SolanaCluster.DEVNET),
            rawInput = originalInput,
            originalUrl = originalUrl,
            source = source,
        )
    }

    private fun parseReviewTxFromQuery(
        query: Map<String, String>,
        originalInput: String,
        originalUrl: String?,
        source: GateInvocationSource,
    ): GateTarget {
        val rawTx = query["tx"] ?: query["transaction"] ?: return GateTarget.Unsupported(
            rawInput = originalInput,
            reason = "Transaction review link is missing a 'tx' base64 payload.",
            originalUrl = originalUrl,
            source = source,
        )
        val normalizedBase64 = normalizeBase64Transaction(rawTx) ?: return GateTarget.Unsupported(
            rawInput = originalInput,
            reason = "Transaction review link contains an invalid base64 payload.",
            originalUrl = originalUrl,
            source = source,
        )
        val cluster = parseCluster(query["cluster"], default = SolanaCluster.DEVNET)
        return GateTarget.RawTransactionReview(
            transactionBase64 = normalizedBase64,
            cluster = cluster,
            rawInput = originalInput,
            originalUrl = originalUrl,
            source = source,
        )
    }

    private fun parseSolanaUri(
        solanaUri: String,
        originalInput: String,
        source: GateInvocationSource,
    ): GateTarget? {
        val afterScheme = solanaUri.substringAfter(':', missingDelimiterValue = "").trim()
        if (afterScheme.isEmpty()) return null

        // Non-interactive Solana Pay HTTPS transaction request URLs are not blind-signed.
        if (afterScheme.startsWith("https://", ignoreCase = true) ||
            afterScheme.startsWith("http://", ignoreCase = true)
        ) {
            return GateTarget.Unsupported(
                rawInput = originalInput,
                reason = "External Solana Pay transaction request URLs cannot be blind-signed. Inspect a transaction payload or mint address instead.",
                source = source,
            )
        }

        val recipientPart = afterScheme.substringBefore('?').trimEnd('/')
        val rawQuery = afterScheme.substringAfter('?', missingDelimiterValue = "")
        if (!isValidSolanaPublicKey(recipientPart)) {
            return GateTarget.Unsupported(
                rawInput = originalInput,
                reason = "solana: URI does not contain a valid 32-byte Solana recipient address.",
                source = source,
            )
        }
        val query = parseQueryParams(rawQuery)
        val splToken = query["spl-token"]?.takeIf { isValidSolanaPublicKey(it) }
        val amount = query["amount"]?.takeIf { it.toDoubleOrNull()?.let { d -> d.isFinite() && d >= 0.0 } == true }
        val cluster = parseCluster(query["cluster"], default = SolanaCluster.DEVNET)

        return GateTarget.SolanaPayRequest(
            recipient = recipientPart,
            amount = amount,
            splTokenMint = splToken,
            label = query["label"],
            message = query["message"],
            memo = query["memo"],
            cluster = cluster,
            rawInput = originalInput,
            originalUrl = solanaUri,
            source = source,
        )
    }

    private fun decodeSegment(segment: String): String =
        runCatching { URLDecoder.decode(segment, Charsets.UTF_8.name()) }.getOrDefault(segment).trim()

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
}
