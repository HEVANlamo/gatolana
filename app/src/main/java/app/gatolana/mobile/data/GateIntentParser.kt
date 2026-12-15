package app.gatolana.mobile.data

import app.gatolana.mobile.security.DomainAnalysisResult
import app.gatolana.mobile.security.DomainTrustLabel
import app.gatolana.mobile.security.LocalDomainAnalyzer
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

    private val GATOLANA_URI_REGEX = Regex("""gatolana://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val SOLANA_URI_REGEX = Regex("""solana:[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val HTTPS_URL_REGEX = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val BASE58_CANDIDATE_REGEX = Regex("""(?<![1-9A-HJ-NP-Za-km-z])[1-9A-HJ-NP-Za-km-z]{32,44}(?![1-9A-HJ-NP-Za-km-z])""")

    private const val WRAPPED_SOL_MINT = "So11111111111111111111111111111111111111112"
    private const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private const val USDT_MINT = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB"
    private val COMMON_QUOTE_MINTS = setOf(WRAPPED_SOL_MINT, USDC_MINT, USDT_MINT)

    private const val GATOLANA_WORKER_HOST = "gatolana-worker.hiehie3829.workers.dev"

    private data class ParsedHttpUrl(
        val rawUrl: String,
        val host: String,
        val pathSegments: List<String>,
        val rawPath: String,
        val rawQuery: String?,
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

        // 1. Check for direct or embedded gatolana:// URI
        GATOLANA_URI_REGEX.find(trimmed)?.value?.let { uriStr ->
            val effectiveSource = source ?: GateInvocationSource.DEEP_LINK
            parseGatolanaUri(uriStr, trimmed, effectiveSource)?.let { return it }
        }

        // 2. Check for direct or embedded solana: URI (Solana Pay / transfer)
        SOLANA_URI_REGEX.find(trimmed)?.value?.let { solanaUri ->
            val effectiveSource = source ?: GateInvocationSource.SOLANA_URI
            parseSolanaUri(solanaUri, trimmed, effectiveSource)?.let { return it }
        }

        // 3. Check for direct or embedded HTTP(S) URL (12 token platforms + Gatolana Worker App Links + WebsiteCheck)
        val directUrl = if (
            (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) &&
            trimmed.none { it.isWhitespace() }
        ) {
            trimmed
        } else {
            null
        }

        val candidateUrls = if (directUrl != null) {
            listOf(directUrl)
        } else {
            HTTPS_URL_REGEX.findAll(trimmed)
                .map { cleanEmbeddedUrl(it.value) }
                .filter { it.isNotEmpty() }
                .toList()
        }

        for (urlStr in candidateUrls) {
            val effectiveSource = source ?: if (directUrl != null) {
                GateInvocationSource.LINK_CLICK
            } else {
                GateInvocationSource.PROCESS_TEXT
            }
            parseHttpsUrl(urlStr, trimmed, effectiveSource)?.let { return it }
        }

        // 3b. Direct HTTP(S) URLs not matching a token/pool/app-link route become WebsiteCheck targets
        if (directUrl != null) {
            buildWebsiteCheckTarget(
                urlStr = directUrl,
                originalInput = trimmed,
                source = source ?: GateInvocationSource.LINK_CLICK,
            )?.let { return it }
        }

        // 3c. Embedded suspicious/blocklisted URLs take priority over arbitrary text tokens
        val embeddedWebsiteChecks = candidateUrls.mapNotNull { urlStr ->
            buildWebsiteCheckTarget(
                urlStr = urlStr,
                originalInput = trimmed,
                source = source ?: GateInvocationSource.PROCESS_TEXT,
            )
        }
        embeddedWebsiteChecks.firstOrNull {
            it.classification == UrlClassification.BLOCKLISTED || it.classification == UrlClassification.SUSPICIOUS
        }?.let { return it }

        // 4. Direct or embedded 32-byte Base58 Solana mint/pubkey -> Mainnet Token Inspection
        val candidate = BASE58_CANDIDATE_REGEX.findAll(trimmed)
            .map { it.value }
            .firstOrNull { isValidSolanaPublicKey(it) }

        if (candidate != null) {
            val effectiveSource = source ?: GateInvocationSource.PROCESS_TEXT
            return GateTarget.TokenInspection(
                mint = candidate,
                cluster = SolanaCluster.MAINNET_BETA,
                rawInput = trimmed,
                originalUrl = directUrl,
                source = effectiveSource,
            )
        }

        // 5. Fallback to embedded WebsiteCheck if shared text contained an HTTP(S) link
        embeddedWebsiteChecks.firstOrNull()?.let { return it }

        return GateTarget.Unsupported(
            rawInput = trimmed,
            reason = "Could not find a valid Solana mint, token link, solana: URI, or gatolana:// link.",
            originalUrl = directUrl,
            source = source ?: if (directUrl != null) GateInvocationSource.LINK_CLICK else GateInvocationSource.DEEP_LINK,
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
            "devnet", "solana:devnet" -> SolanaCluster.DEVNET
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
        val parsedUri = runCatching { URI(urlStr) }.getOrNull()
        if (parsedUri != null && !parsedUri.host.isNullOrBlank()) {
            val host = parsedUri.host.lowercase()
            val rawPath = parsedUri.rawPath.orEmpty()
            val segments = rawPath.split('/').filter { it.isNotBlank() }
            return ParsedHttpUrl(
                rawUrl = urlStr,
                host = host,
                pathSegments = segments,
                rawPath = rawPath,
                rawQuery = parsedUri.rawQuery,
            )
        }

        // Resilient manual fallback when query params contain unencoded characters
        val withoutScheme = urlStr.substringAfter("://", missingDelimiterValue = "")
        if (withoutScheme.isEmpty()) return null
        val withoutFragment = withoutScheme.substringBefore('#')
        val queryIndex = withoutFragment.indexOf('?')
        val authorityAndPath = if (queryIndex >= 0) withoutFragment.substring(0, queryIndex) else withoutFragment
        val rawQuery = if (queryIndex >= 0) withoutFragment.substring(queryIndex + 1) else null

        val slashIndex = authorityAndPath.indexOf('/')
        val authority = if (slashIndex >= 0) authorityAndPath.substring(0, slashIndex) else authorityAndPath
        val rawPath = if (slashIndex >= 0) authorityAndPath.substring(slashIndex) else ""
        val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
        if (host.isBlank()) return null

        val segments = rawPath.split('/').filter { it.isNotBlank() }
        return ParsedHttpUrl(
            rawUrl = urlStr,
            host = host,
            pathSegments = segments,
            rawPath = rawPath,
            rawQuery = rawQuery,
        )
    }

    private fun parseHttpsUrl(
        urlStr: String,
        originalInput: String,
        source: GateInvocationSource,
    ): GateTarget? {
        val parsed = parseHttpUrlComponents(urlStr) ?: return null
        val host = parsed.host
        val segments = parsed.pathSegments
        val query = parseQueryParams(parsed.rawQuery)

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
                    val mint = query["mint"] ?: segments.getOrNull(1)
                    if (mint != null && isValidSolanaPublicKey(mint)) {
                        return GateTarget.TokenInspection(
                            mint = mint,
                            cluster = parseCluster(query["cluster"], default = SolanaCluster.MAINNET_BETA),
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

        // B. 12 supported token platforms
        return when (host) {
            "pump.fun", "www.pump.fun" -> {
                if (segments.size >= 2 && segments[0].equals("coin", ignoreCase = true)) {
                    val mint = decodeSegment(segments[1])
                    if (isValidSolanaPublicKey(mint)) {
                        GateTarget.TokenInspection(
                            mint = mint,
                            cluster = SolanaCluster.MAINNET_BETA,
                            rawInput = originalInput,
                            originalUrl = urlStr,
                            sourcePlatform = "pump.fun",
                            source = source,
                        )
                    } else {
                        GateTarget.Unsupported(
                            rawInput = originalInput,
                            reason = "Pump.fun link does not contain a valid Solana mint address.",
                            originalUrl = urlStr,
                            source = source,
                        )
                    }
                } else {
                    null
                }
            }

            "dexscreener.com", "www.dexscreener.com" -> {
                if (segments.size >= 2 && segments[0].equals("solana", ignoreCase = true)) {
                    val poolAddress = decodeSegment(segments[1])
                    if (isValidSolanaPublicKey(poolAddress)) {
                        GateTarget.PoolUrlTarget(
                            dex = "dexscreener",
                            poolAddress = poolAddress,
                            originalUrl = urlStr,
                            cluster = SolanaCluster.MAINNET_BETA,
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

            "solscan.io", "www.solscan.io" -> {
                if (segments.size >= 2 && segments[0].equals("token", ignoreCase = true)) {
                    val mint = decodeSegment(segments[1])
                    if (isValidSolanaPublicKey(mint)) {
                        val cluster = parseCluster(query["cluster"], default = SolanaCluster.MAINNET_BETA)
                        GateTarget.TokenInspection(
                            mint = mint,
                            cluster = cluster,
                            rawInput = originalInput,
                            originalUrl = urlStr,
                            sourcePlatform = "solscan.io",
                            source = source,
                        )
                    } else {
                        GateTarget.Unsupported(
                            rawInput = originalInput,
                            reason = "Solscan link does not contain a valid Solana token mint.",
                            originalUrl = urlStr,
                            source = source,
                        )
                    }
                } else {
                    null
                }
            }

            "birdeye.so", "www.birdeye.so" -> {
                if (segments.size >= 2 && segments[0].equals("token", ignoreCase = true)) {
                    val chain = query["chain"]?.trim()?.lowercase()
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
                            cluster = SolanaCluster.MAINNET_BETA,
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
                } else {
                    null
                }
            }

            "jup.ag", "www.jup.ag" -> {
                val first = segments.firstOrNull()?.lowercase()
                when (first) {
                    "tokens" -> {
                        val mint = segments.getOrNull(1)?.let(::decodeSegment)
                        if (mint != null && isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = SolanaCluster.MAINNET_BETA,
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

                    "swap" -> {
                        val mint = extractJupiterSwapMint(segments.drop(1), query)
                        if (mint != null) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = SolanaCluster.MAINNET_BETA,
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

                    else -> null
                }
            }

            "geckoterminal.com", "www.geckoterminal.com" -> {
                if (segments.size >= 3 && segments[0].equals("solana", ignoreCase = true)) {
                    val kind = segments[1].lowercase()
                    val addr = decodeSegment(segments[2])
                    when (kind) {
                        "tokens" -> {
                            if (isValidSolanaPublicKey(addr)) {
                                GateTarget.TokenInspection(
                                    mint = addr,
                                    cluster = SolanaCluster.MAINNET_BETA,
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
                                    cluster = SolanaCluster.MAINNET_BETA,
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

            "gmgn.ai", "www.gmgn.ai" -> {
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
                            cluster = SolanaCluster.MAINNET_BETA,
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

            "raydium.io", "www.raydium.io", "v3.raydium.io" -> {
                val first = segments.firstOrNull()?.lowercase()
                val poolIdQuery = query["pool_id"] ?: query["poolId"]
                val tokenQuery = query["token"]
                val swapMint = extractRaydiumSwapMint(query)

                when {
                    swapMint != null -> GateTarget.TokenInspection(
                        mint = swapMint,
                        cluster = SolanaCluster.MAINNET_BETA,
                        rawInput = originalInput,
                        originalUrl = urlStr,
                        sourcePlatform = "raydium.io",
                        source = source,
                    )

                    tokenQuery != null && isValidSolanaPublicKey(tokenQuery) -> GateTarget.TokenInspection(
                        mint = tokenQuery,
                        cluster = SolanaCluster.MAINNET_BETA,
                        rawInput = originalInput,
                        originalUrl = urlStr,
                        sourcePlatform = "raydium.io",
                        source = source,
                    )

                    poolIdQuery != null && isValidSolanaPublicKey(poolIdQuery) -> GateTarget.PoolUrlTarget(
                        dex = "raydium",
                        poolAddress = poolIdQuery,
                        originalUrl = urlStr,
                        cluster = SolanaCluster.MAINNET_BETA,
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
                                cluster = SolanaCluster.MAINNET_BETA,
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

                    else -> null
                }
            }

            "rugcheck.xyz", "www.rugcheck.xyz" -> {
                if (segments.size >= 2 && segments[0].equals("tokens", ignoreCase = true)) {
                    val mint = decodeSegment(segments[1])
                    if (isValidSolanaPublicKey(mint)) {
                        GateTarget.TokenInspection(
                            mint = mint,
                            cluster = SolanaCluster.MAINNET_BETA,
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

            "explorer.solana.com", "www.explorer.solana.com" -> {
                val first = segments.firstOrNull()?.lowercase()
                if (segments.size >= 2 && (first == "address" || first == "token")) {
                    val addr = decodeSegment(segments[1])
                    if (isValidSolanaPublicKey(addr)) {
                        val cluster = parseCluster(query["cluster"], default = SolanaCluster.MAINNET_BETA)
                        GateTarget.TokenInspection(
                            mint = addr,
                            cluster = cluster,
                            rawInput = originalInput,
                            originalUrl = urlStr,
                            sourcePlatform = "explorer.solana.com",
                            source = source,
                        )
                    } else {
                        GateTarget.Unsupported(
                            rawInput = originalInput,
                            reason = "Solana Explorer link does not contain a valid Solana address.",
                            originalUrl = urlStr,
                            source = source,
                        )
                    }
                } else {
                    null
                }
            }

            "axiom.trade", "www.axiom.trade" -> {
                val first = segments.firstOrNull()?.lowercase()
                when (first) {
                    "meme" -> {
                        val addr = segments.getOrNull(1)?.let(::decodeSegment)
                        if (addr != null && isValidSolanaPublicKey(addr)) {
                            GateTarget.PoolUrlTarget(
                                dex = "axiom",
                                poolAddress = addr,
                                originalUrl = urlStr,
                                cluster = SolanaCluster.MAINNET_BETA,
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

                    "t", "token" -> {
                        val mint = segments.getOrNull(1)?.let(::decodeSegment)
                        if (mint != null && isValidSolanaPublicKey(mint)) {
                            GateTarget.TokenInspection(
                                mint = mint,
                                cluster = SolanaCluster.MAINNET_BETA,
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

                    else -> null
                }
            }

            "photon-sol.tinyastro.io", "www.photon-sol.tinyastro.io" -> {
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
                                cluster = SolanaCluster.MAINNET_BETA,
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
                                cluster = SolanaCluster.MAINNET_BETA,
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
                                cluster = SolanaCluster.MAINNET_BETA,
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
        val outputParam = query["outputMint"] ?: query["outputCurrency"]
        val inputParam = query["inputMint"] ?: query["inputCurrency"]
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
        val buyParam = query["buy"] ?: query["outputMint"]
        val sellParam = query["sell"] ?: query["inputMint"]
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
