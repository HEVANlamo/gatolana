package app.gatolana.mobile.security

import app.gatolana.mobile.data.RiskSeverity
import com.funkatronics.encoders.Base58
import kotlinx.serialization.Serializable
import java.net.IDN
import java.net.URI
import java.net.URLDecoder
import kotlin.math.min

/**
 * Five-tier URL classification used to keep regular Web2 browsing quiet while surfacing
 * token reviews, suspicious lookalikes, and blocklisted phishing hosts.
 */
@Serializable
enum class UrlClassification {
    NORMAL,
    KNOWN_DOMAIN,
    TOKEN_LINK,
    SUSPICIOUS,
    BLOCKLISTED,
}

/**
 * Exact four-label domain trust taxonomy.
 * Note: KNOWN DOMAIN means a listed Web3 host, never a guarantee that a request is benign.
 */
@Serializable
enum class DomainTrustLabel(val label: String) {
    KNOWN_DOMAIN("KNOWN DOMAIN"),
    UNKNOWN("UNKNOWN"),
    SUSPICIOUS("SUSPICIOUS"),
    BLOCKLISTED("BLOCKLISTED"),
}

@Serializable
data class DomainSignal(
    val code: String,
    val severity: RiskSeverity,
    val title: String,
    val detail: String,
    val scoreImpact: Int,
)

@Serializable
data class DomainAnalysisResult(
    val inputUrl: String,
    val normalizedHost: String,
    val unicodeHost: String,
    val classification: UrlClassification,
    val trustLabel: DomainTrustLabel,
    val riskScore: Int,
    val shouldShowWarningSheet: Boolean,
    val resemblesKnownDomain: String? = null,
    val isPunycode: Boolean = false,
    val isKnownWeb3Domain: Boolean = false,
    val isTokenLink: Boolean = false,
    val summary: String,
    val reasons: List<String> = emptyList(),
    val signals: List<DomainSignal> = emptyList(),
)

/**
 * Pure-Kotlin, offline-first domain and URL classifier.
 *
 * Design invariants:
 * - Runs 100% locally in sub-millisecond time without network calls.
 * - Exposes [extractHostnameOnly] so optional remote checks never receive path/query secrets.
 * - Never equates KNOWN DOMAIN with guaranteed safety.
 * - Never spams regular Web2 sites (YouTube, Facebook, news, docs).
 * - Multi-signal scoring: a single word like "airdrop" or valid IDN punycode alone does not
 *   mark a domain as malicious.
 */
object LocalDomainAnalyzer {

    private const val SUSPICIOUS_SCORE_THRESHOLD = 50

    /**
     * Listed Solana Web3 hosts recognized locally.
     * Being listed here identifies the domain as KNOWN DOMAIN; wallet actions still require review.
     */
    val KNOWN_WEB3_DOMAINS: Set<String> = linkedSetOf(
        "jup.ag",
        "pump.fun",
        "raydium.io",
        "dexscreener.com",
        "solscan.io",
        "birdeye.so",
        "geckoterminal.com",
        "gmgn.ai",
        "rugcheck.xyz",
        "explorer.solana.com",
        "orca.so",
        "kamino.finance",
        "meteora.ag",
        "axiom.trade",
        "photon-sol.tinyastro.io",
    )

    /**
     * Common Web2 / internal hosts that should always open normally without warning banners.
     */
    private val WEB2_QUIET_DOMAINS: Set<String> = setOf(
        "youtube.com",
        "youtu.be",
        "facebook.com",
        "fb.com",
        "instagram.com",
        "x.com",
        "twitter.com",
        "google.com",
        "wikipedia.org",
        "github.com",
        "reddit.com",
        "nytimes.com",
        "bbc.com",
        "bbc.co.uk",
        "reuters.com",
        "cnn.com",
        "apnews.com",
        "bloomberg.com",
        "theguardian.com",
        "linkedin.com",
        "apple.com",
        "android.com",
        "microsoft.com",
        "amazon.com",
        "netflix.com",
        "spotify.com",
        "t.me",
        "telegram.org",
        "discord.com",
        "medium.com",
        "substack.com",
        "news.ycombinator.com",
        "appassets.androidplatform.net",
        "gatolana-worker.hiehie3829.workers.dev",
    )

    /**
     * Legitimate Solana ecosystem domains that should not trigger brand/typosquat warnings
     * (kept separate from [KNOWN_WEB3_DOMAINS] to preserve the exact 15-domain dApp taxonomy).
     */
    private val LEGITIMATE_ECOSYSTEM_DOMAINS: Set<String> = setOf(
        "solana.com",
        "solana.fm",
        "solanabeach.io",
        "solanamobile.com",
        "phantom.app",
        "solflare.com",
        "magiceden.io",
    )

    /**
     * Built-in controlled blocklist entries (RFC 2606 non-routable demo fixtures + local blocklist).
     * Additional entries can be supplied via [analyze] without modifying code.
     */
    val DEFAULT_BLOCKLIST: Set<String> = setOf(
        "drainer-demo.example",
        "solana-drainer-demo.invalid",
        "phishing-demo.invalid",
        "phantom-seed-verify.invalid",
        "solflare-restore-seed.invalid",
        "jup-claim-drainer.invalid",
    )

    private data class BrandSignature(
        val canonicalDomain: String,
        val primaryLabel: String,
        val aliases: Set<String>,
        val requiresContextForShortAlias: Boolean = false,
    )

    private val BRAND_SIGNATURES: List<BrandSignature> = listOf(
        BrandSignature("jup.ag", "jup", setOf("jupiter", "jup", "jupag"), requiresContextForShortAlias = false),
        BrandSignature("pump.fun", "pump", setOf("pumpfun", "pump"), requiresContextForShortAlias = true),
        BrandSignature("raydium.io", "raydium", setOf("raydium")),
        BrandSignature("dexscreener.com", "dexscreener", setOf("dexscreener")),
        BrandSignature("solscan.io", "solscan", setOf("solscan")),
        BrandSignature("birdeye.so", "birdeye", setOf("birdeye")),
        BrandSignature("geckoterminal.com", "geckoterminal", setOf("geckoterminal")),
        BrandSignature("gmgn.ai", "gmgn", setOf("gmgn")),
        BrandSignature("rugcheck.xyz", "rugcheck", setOf("rugcheck")),
        BrandSignature("explorer.solana.com", "solana", setOf("solana"), requiresContextForShortAlias = true),
        BrandSignature("orca.so", "orca", setOf("orca"), requiresContextForShortAlias = true),
        BrandSignature("kamino.finance", "kamino", setOf("kamino")),
        BrandSignature("meteora.ag", "meteora", setOf("meteora")),
        BrandSignature("axiom.trade", "axiom", setOf("axiom"), requiresContextForShortAlias = true),
        BrandSignature("photon-sol.tinyastro.io", "tinyastro", setOf("tinyastro", "photon-sol", "photonsol")),
        BrandSignature("phantom.app", "phantom", setOf("phantom")),
        BrandSignature("solflare.com", "solflare", setOf("solflare")),
        BrandSignature("magiceden.io", "magiceden", setOf("magiceden")),
        BrandSignature(
            canonicalDomain = "solanamobile.com",
            primaryLabel = "solanamobile",
            aliases = setOf("seeker", "skr", "solanamobile", "seekergenesis", "skrtoken"),
            requiresContextForShortAlias = true,
        ),
    )

    private val EXPLICIT_SUBSTRING_BRAND_ALIASES: Set<String> = setOf(
        "pumpfun",
        "solanamobile",
        "seekergenesis",
        "skrtoken",
        "solana",
    )

    private val DECEPTIVE_HOST_KEYWORDS: Set<String> = setOf(
        "airdrop",
        "claim",
        "claimairdrop",
        "claimrewards",
        "airdropclaim",
        "claimdrop",
        "reward",
        "rewards",
        "bonus",
        "giveaway",
        "free",
        "verify",
        "validate",
        "eligibility",
        "allocation",
        "presale",
        "earn",
        "mintnow",
        "connect",
        "wallet",
        "support",
        "helpdesk",
        "official",
        "drop",
    )

    private val HIGH_RISK_CREDENTIAL_KEYWORDS: Set<String> = setOf(
        "seed",
        "mnemonic",
        "passphrase",
        "privatekey",
        "recover",
        "recovery",
        "restore",
        "rectify",
        "drainer",
        "syncwallet",
        "seedphrase",
    )

    private val DECEPTIVE_PATH_KEYWORDS: Set<String> = setOf(
        "airdrop",
        "claim",
        "reward",
        "rewards",
        "bonus",
        "connect-wallet",
        "verify-wallet",
        "verify-seed",
        "restore-wallet",
        "free-mint",
        "eligibility",
    )

    private val HIGH_ABUSE_TLDS: Set<String> = setOf(
        "tk", "ml", "ga", "cf", "gq",
        "top", "click", "cfd", "buzz", "rest",
        "zip", "mov", "xyz", "vip", "icu", "pw",
    )

    private val MULTIPART_PUBLIC_SUFFIXES: Set<String> = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "ltd.uk", "net.uk",
        "com.au", "net.au", "org.au", "gov.au", "edu.au",
        "co.jp", "ne.jp", "or.jp", "go.jp", "ac.jp",
        "co.kr", "or.kr", "go.kr", "ne.kr",
        "co.nz", "org.nz", "net.nz", "govt.nz",
        "co.in", "org.in", "net.in", "gov.in",
        "co.za", "org.za", "co.id", "co.th", "co.il",
        "com.br", "com.sg", "com.vn", "com.cn", "com.hk", "com.tw",
        "com.mx", "com.ar", "com.tr", "com.my", "com.ph", "com.ng",
        "com.ua", "com.pl", "com.co", "com.pe", "com.eg", "com.sa",
    )

    private val CONFUSABLE_CHAR_MAP: Map<Char, Char> = mapOf(
        // Cyrillic lookalikes
        '\u0430' to 'a', // а
        '\u0435' to 'e', // е
        '\u043E' to 'o', // о
        '\u0440' to 'p', // р
        '\u0441' to 'c', // с
        '\u0445' to 'x', // х
        '\u0443' to 'y', // у
        '\u0456' to 'i', // і
        '\u0458' to 'j', // ј
        '\u0455' to 's', // ѕ
        '\u0501' to 'd', // ԁ
        '\u0475' to 'v', // ѵ
        '\u051D' to 'w', // ԝ
        '\u04CF' to 'l', // ӏ
        '\u043A' to 'k', // к
        '\u043C' to 'm', // м
        '\u0442' to 't', // т
        '\u043D' to 'h', // н
        '\u0432' to 'b', // в
        // Greek lookalikes
        '\u03B1' to 'a', // α
        '\u03B5' to 'e', // ε
        '\u03BF' to 'o', // ο
        '\u03C1' to 'p', // ρ
        '\u03B9' to 'i', // ι
        '\u03BA' to 'k', // κ
        '\u03BD' to 'v', // ν
        '\u03C4' to 't', // τ
        '\u03C5' to 'u', // υ
        '\u03C7' to 'x', // χ
        '\u03B2' to 'b', // β
        '\u03BC' to 'm', // μ
    )

    private val LEET_CHAR_MAP: Map<Char, Char> = mapOf(
        '0' to 'o',
        '1' to 'l',
        '3' to 'e',
        '4' to 'a',
        '5' to 's',
        '7' to 't',
    )

    private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val SCHEME_HIERARCHICAL_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://""")
    private val RFC3986_SCHEME_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
    private val HOST_PORT_PREFIX_REGEX = Regex("""^(?:localhost|[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)+):\d+(?:[/\\?#]|$)""")
    private val NETWORK_HOST_SCHEMES: Set<String> = setOf("http", "https", "ftp", "ftps", "ws", "wss")

    private data class ParsedUrlParts(
        val rawInput: String,
        val scheme: String,
        val rawHost: String,
        val asciiHost: String,
        val unicodeHost: String,
        val userInfo: String?,
        val pathSegments: List<String>,
        val rawPath: String,
        val rawQuery: String?,
    )

    fun defaultTrustLabelFor(classification: UrlClassification): DomainTrustLabel = when (classification) {
        UrlClassification.KNOWN_DOMAIN, UrlClassification.TOKEN_LINK -> DomainTrustLabel.KNOWN_DOMAIN
        UrlClassification.NORMAL -> DomainTrustLabel.UNKNOWN
        UrlClassification.SUSPICIOUS -> DomainTrustLabel.SUSPICIOUS
        UrlClassification.BLOCKLISTED -> DomainTrustLabel.BLOCKLISTED
    }

    /**
     * Privacy helper: returns ONLY the normalized ASCII hostname (never path, query, or fragment)
     * so optional remote reputation endpoints cannot see session tokens or browsing paths.
     */
    fun extractHostnameOnly(urlOrHost: String?): String? =
        parseUrlParts(urlOrHost)?.asciiHost?.takeIf { it.isNotBlank() }

    /**
     * Analyzes a URL or hostname completely locally and returns its 5-tier [UrlClassification],
     * exact 4-value [DomainTrustLabel], and concrete multi-signal reasons.
     */
    @JvmOverloads
    fun analyze(
        urlOrHost: String,
        additionalBlocklist: Set<String> = emptySet(),
    ): DomainAnalysisResult {
        val parts = parseUrlParts(urlOrHost)
            ?: return DomainAnalysisResult(
                inputUrl = urlOrHost,
                normalizedHost = "",
                unicodeHost = "",
                classification = UrlClassification.NORMAL,
                trustLabel = DomainTrustLabel.UNKNOWN,
                riskScore = 0,
                shouldShowWarningSheet = false,
                summary = "Unable to extract a domain from this input.",
            )

        val asciiHost = parts.asciiHost
        val unicodeHost = parts.unicodeHost
        val isPunycode = asciiHost.split('.').any { it.startsWith("xn--") }

        // 1. Blocklist check (always wins)
        val mergedBlocklist = if (additionalBlocklist.isEmpty()) {
            DEFAULT_BLOCKLIST
        } else {
            DEFAULT_BLOCKLIST + additionalBlocklist.map { normalizeHostToken(it) }
        }
        val matchedBlocklist = findMatchingDomain(asciiHost, mergedBlocklist)
        if (matchedBlocklist != null) {
            val signal = DomainSignal(
                code = "BLOCKLIST_MATCH",
                severity = RiskSeverity.CRITICAL,
                title = "Blocklisted phishing domain",
                detail = "$asciiHost matches a known phishing or drainer blocklist entry ($matchedBlocklist).",
                scoreImpact = 100,
            )
            return DomainAnalysisResult(
                inputUrl = urlOrHost,
                normalizedHost = asciiHost,
                unicodeHost = unicodeHost,
                classification = UrlClassification.BLOCKLISTED,
                trustLabel = DomainTrustLabel.BLOCKLISTED,
                riskScore = 100,
                shouldShowWarningSheet = true,
                isPunycode = isPunycode,
                summary = "Blocklisted domain. Go back and do not connect your wallet.",
                reasons = listOf("This domain is on the local phishing blocklist ($matchedBlocklist)."),
                signals = listOf(signal),
            )
        }

        // 2. Credential / '@' authority obfuscation check (applies even if host looks known/Web2)
        val hasUserInfoObfuscation = !parts.userInfo.isNullOrBlank()

        // 3. Known Web3 domain check (without authority obfuscation)
        val matchedKnownWeb3 = if (!hasUserInfoObfuscation) {
            findMatchingKnownWeb3Domain(asciiHost)
        } else {
            null
        }
        if (matchedKnownWeb3 != null) {
            val isTokenLink = isSupportedTokenLink(matchedKnownWeb3, parts.pathSegments, parseQueryParams(parts.rawQuery))
            val classification = if (isTokenLink) UrlClassification.TOKEN_LINK else UrlClassification.KNOWN_DOMAIN
            val summary = if (isTokenLink) {
                "Listed Web3 domain ($matchedKnownWeb3) linking to a Solana token or pool. Review market and permission details before acting."
            } else {
                "Listed Web3 domain ($matchedKnownWeb3). Being listed does not guarantee a request is benign — review every wallet prompt."
            }
            return DomainAnalysisResult(
                inputUrl = urlOrHost,
                normalizedHost = asciiHost,
                unicodeHost = unicodeHost,
                classification = classification,
                trustLabel = DomainTrustLabel.KNOWN_DOMAIN,
                riskScore = 0,
                shouldShowWarningSheet = false,
                isPunycode = isPunycode,
                isKnownWeb3Domain = true,
                isTokenLink = isTokenLink,
                summary = summary,
                reasons = emptyList(),
                signals = emptyList(),
            )
        }

        // 4. Regular Web2 & legitimate ecosystem quiet pass-through (never spam YouTube, Facebook, news, solana.fm, etc.)
        if (!hasUserInfoObfuscation && (
                findMatchingDomain(asciiHost, WEB2_QUIET_DOMAINS) != null ||
                    findMatchingDomain(asciiHost, LEGITIMATE_ECOSYSTEM_DOMAINS) != null
                )
        ) {
            return DomainAnalysisResult(
                inputUrl = urlOrHost,
                normalizedHost = asciiHost,
                unicodeHost = unicodeHost,
                classification = UrlClassification.NORMAL,
                trustLabel = DomainTrustLabel.UNKNOWN,
                riskScore = 0,
                shouldShowWarningSheet = false,
                isPunycode = isPunycode,
                summary = "Regular website. No warning prompt required.",
            )
        }

        // 5. Honest multi-signal scoring for unknown domains
        val signals = mutableListOf<DomainSignal>()
        var resemblesDomain: String? = null

        if (hasUserInfoObfuscation) {
            signals.add(
                DomainSignal(
                    code = "AUTHORITY_AT_OBFUSCATION",
                    severity = RiskSeverity.HIGH,
                    title = "URL uses '@' authority obfuscation",
                    detail = "Text before '@' (${parts.userInfo}) can disguise the actual destination host $asciiHost.",
                    scoreImpact = 60,
                ),
            )
        }

        // 5a. Punycode / IDN + homoglyph & mixed-script check (never calls every IDN malicious)
        val hasMixedScript = hasMixedScriptConfusableLabel(unicodeHost)
        val homoglyphTarget = detectHomoglyphKnownDomain(asciiHost, unicodeHost)
        if (homoglyphTarget != null) {
            resemblesDomain = homoglyphTarget
            signals.add(
                DomainSignal(
                    code = "IDN_HOMOGLYPH_IMPERSONATION",
                    severity = RiskSeverity.CRITICAL,
                    title = "Lookalike internationalized domain",
                    detail = "This domain resembles $homoglyphTarget using lookalike non-ASCII characters.",
                    scoreImpact = 65,
                ),
            )
        } else if (hasMixedScript) {
            signals.add(
                DomainSignal(
                    code = "IDN_MIXED_SCRIPT",
                    severity = RiskSeverity.HIGH,
                    title = "Mixed-script domain label",
                    detail = "Domain mixes Latin with Cyrillic or Greek characters in the same label.",
                    scoreImpact = 45,
                ),
            )
        }

        if (isPunycode) {
            signals.add(
                DomainSignal(
                    code = "IDN_PUNYCODE",
                    severity = RiskSeverity.INFO,
                    title = "Internationalized (punycode) domain",
                    detail = "Uses punycode ($asciiHost -> $unicodeHost). Internationalized domains are not malicious on their own.",
                    scoreImpact = if (hasMixedScript || homoglyphTarget != null) 15 else 10,
                ),
            )
        }

        // 5b. Subdomain embedding of a known Web3 domain (e.g. jup.ag.evil.example)
        if (resemblesDomain == null) {
            val embeddedDomain = detectEmbeddedKnownDomainInSubdomain(asciiHost)
            if (embeddedDomain != null) {
                resemblesDomain = embeddedDomain
                signals.add(
                    DomainSignal(
                        code = "SUBDOMAIN_BRAND_EMBED",
                        severity = RiskSeverity.HIGH,
                        title = "Known domain embedded in subdomain",
                        detail = "This domain resembles $embeddedDomain by placing it as a subdomain on an unrelated host.",
                        scoreImpact = 60,
                    ),
                )
            }
        }

        // 5c. Host keyword analysis (deceptive claim/airdrop vs high-risk seed/recovery wording)
        val hostTokens = extractHostTokens(asciiHost)
        val matchedHighRiskKeywords = hostTokens.filter { it in HIGH_RISK_CREDENTIAL_KEYWORDS }.distinct()
        val matchedDeceptiveKeywords = hostTokens.filter { it in DECEPTIVE_HOST_KEYWORDS }.distinct()

        if (matchedHighRiskKeywords.isNotEmpty()) {
            signals.add(
                DomainSignal(
                    code = "CREDENTIAL_LURE_KEYWORDS",
                    severity = RiskSeverity.HIGH,
                    title = "Wallet recovery or drainer wording in host",
                    detail = "Host contains sensitive wallet-lure terms: ${matchedHighRiskKeywords.joinToString(", ")}.",
                    scoreImpact = 55,
                ),
            )
        }

        if (matchedDeceptiveKeywords.size >= 2) {
            signals.add(
                DomainSignal(
                    code = "DECEPTIVE_CLAIM_COMBO",
                    severity = RiskSeverity.MEDIUM,
                    title = "Multiple claim or airdrop terms in host",
                    detail = "Host combines reward/claim terms (${matchedDeceptiveKeywords.joinToString(", ")}) commonly used in phishing links.",
                    scoreImpact = 40,
                ),
            )
        } else if (matchedDeceptiveKeywords.size == 1) {
            signals.add(
                DomainSignal(
                    code = "SINGLE_CLAIM_KEYWORD",
                    severity = RiskSeverity.INFO,
                    title = "Claim or reward term in host",
                    detail = "Host includes '${matchedDeceptiveKeywords.first()}'. A single term alone is not proof of phishing.",
                    scoreImpact = 20,
                ),
            )
        }

        // 5d. Path lure cues (computed before brand check as multi-signal context; scored only with other cues)
        // Match against tokenized path segments so benign words like "/disclaimer" never trigger "claim".
        val normalizedPathSegments = parts.pathSegments
            .map { decodeUrlSegment(it).lowercase().replace('_', '-') }
            .filter { it.isNotEmpty() }
        val pathTokens = normalizedPathSegments
            .flatMap { it.split('-') }
            .filter { it.isNotEmpty() }
            .toSet()
        val pathHits = DECEPTIVE_PATH_KEYWORDS.filter { kw ->
            if (kw.contains('-')) {
                normalizedPathSegments.any { seg ->
                    seg == kw || seg.startsWith("$kw-") || seg.endsWith("-$kw") || seg.contains("-$kw-")
                }
            } else {
                kw in pathTokens
            }
        }
        val distinctPathConceptCount = pathHits
            .map { if (it == "rewards") "reward" else it }
            .distinct()
            .size

        // 5e. Typosquatting & brand-resemblance check
        val hasHostDeceptiveContext = matchedDeceptiveKeywords.isNotEmpty() || matchedHighRiskKeywords.isNotEmpty()
        val hasDeceptiveContext = hasHostDeceptiveContext || distinctPathConceptCount >= 2
        if (resemblesDomain == null) {
            val brandMatch = detectBrandResemblance(asciiHost, hostTokens, hasDeceptiveContext)
            if (brandMatch != null) {
                resemblesDomain = brandMatch.canonicalDomain
                signals.add(
                    DomainSignal(
                        code = brandMatch.code,
                        severity = if (brandMatch.scoreImpact >= 50) RiskSeverity.HIGH else RiskSeverity.MEDIUM,
                        title = "Lookalike domain",
                        detail = "This domain resembles ${brandMatch.canonicalDomain}",
                        scoreImpact = brandMatch.scoreImpact,
                    ),
                )
            }
        }

        if (pathHits.isNotEmpty() && (resemblesDomain != null || hasHostDeceptiveContext)) {
            signals.add(
                DomainSignal(
                    code = "DECEPTIVE_PATH_LURE",
                    severity = RiskSeverity.LOW,
                    title = "Claim or wallet-connect path",
                    detail = "URL path references ${pathHits.take(2).joinToString(", ")}.",
                    scoreImpact = if (distinctPathConceptCount >= 2) 15 else 10,
                ),
            )
        }

        // 5f. Raw IPv4 address host (ignore localhost / loopback)
        if (IPV4_REGEX.matches(asciiHost) && !asciiHost.startsWith("127.") && !asciiHost.startsWith("10.") && !asciiHost.startsWith("192.168.")) {
            signals.add(
                DomainSignal(
                    code = "RAW_IP_HOST",
                    severity = RiskSeverity.MEDIUM,
                    title = "Raw IP address host",
                    detail = "Website uses a raw IPv4 address ($asciiHost) instead of a registered domain.",
                    scoreImpact = if (pathHits.isNotEmpty()) 45 else 25,
                ),
            )
        }

        // 5g. High-abuse TLD (supporting signal ONLY when other risk signals exist)
        val tld = asciiHost.substringAfterLast('.', missingDelimiterValue = "")
        val baseScoreSoFar = signals.sumOf { it.scoreImpact }
        if (baseScoreSoFar >= 20 && tld in HIGH_ABUSE_TLDS) {
            signals.add(
                DomainSignal(
                    code = "HIGH_ABUSE_TLD",
                    severity = RiskSeverity.LOW,
                    title = "Frequently abused top-level domain",
                    detail = "Domain uses '.$tld' alongside other risk indicators.",
                    scoreImpact = 15,
                ),
            )
        }

        // 5h. Plaintext HTTP on a host that already shows risk cues
        if (parts.scheme == "http" && baseScoreSoFar >= 20 && asciiHost != "localhost" && !asciiHost.startsWith("127.")) {
            signals.add(
                DomainSignal(
                    code = "PLAINTEXT_HTTP",
                    severity = RiskSeverity.LOW,
                    title = "Unencrypted HTTP connection",
                    detail = "Link uses HTTP instead of HTTPS.",
                    scoreImpact = 10,
                ),
            )
        }

        val totalScore = signals.sumOf { it.scoreImpact }.coerceIn(0, 100)
        val isSuspicious = totalScore >= SUSPICIOUS_SCORE_THRESHOLD

        val classification = if (isSuspicious) UrlClassification.SUSPICIOUS else UrlClassification.NORMAL
        val trustLabel = if (isSuspicious) DomainTrustLabel.SUSPICIOUS else DomainTrustLabel.UNKNOWN
        val reasons = if (isSuspicious) {
            signals
                .sortedByDescending { it.scoreImpact }
                .map { it.detail }
                .distinct()
        } else {
            emptyList()
        }

        val summary = if (isSuspicious) {
            resemblesDomain?.let {
                "Suspicious website — this domain resembles $it."
            } ?: "Suspicious website — review the domain carefully before continuing."
        } else {
            "Unlisted website with no phishing signals detected locally."
        }

        return DomainAnalysisResult(
            inputUrl = urlOrHost,
            normalizedHost = asciiHost,
            unicodeHost = unicodeHost,
            classification = classification,
            trustLabel = trustLabel,
            riskScore = totalScore,
            shouldShowWarningSheet = isSuspicious,
            resemblesKnownDomain = resemblesDomain,
            isPunycode = isPunycode,
            isKnownWeb3Domain = false,
            isTokenLink = false,
            summary = summary,
            reasons = reasons,
            signals = signals,
        )
    }

    private data class BrandMatch(
        val canonicalDomain: String,
        val code: String,
        val scoreImpact: Int,
    )

    private fun detectBrandResemblance(
        asciiHost: String,
        hostTokens: List<String>,
        hasDeceptiveContext: Boolean,
    ): BrandMatch? {
        val registrableDomain = extractRegistrableDomain(asciiHost)
        val registrableLabel = registrableDomain.substringBefore('.')
        val registrableTld = registrableDomain.substringAfter('.', missingDelimiterValue = "")
        val leetNormalizedLabel = normalizeLeet(registrableLabel)
        val compactHostPrefix = stripPublicSuffix(asciiHost).replace("-", "").replace(".", "")

        // 1. Check label-level Damerau-Levenshtein typosquat against canonical brand primary labels.
        //    Comparing primary labels (rather than full registrable domains including TLD) prevents
        //    TLD-only differences (e.g. solana.fm vs solana.com) and unrelated short domains
        //    (gm.ai, gen.ai, ora.so, cup.ag, jump.fun) from firing false positives.
        for (brand in BRAND_SIGNATURES) {
            val canonical = brand.canonicalDomain
            if (asciiHost == canonical || asciiHost.endsWith(".$canonical")) {
                continue
            }
            val canonicalReg = extractRegistrableDomain(canonical)
            val canonicalLabel = brand.primaryLabel
            val canonicalTld = canonicalReg.substringAfter('.', missingDelimiterValue = "")
            val sameTld = registrableTld.isNotEmpty() && registrableTld == canonicalTld

            // Exact same primary label on another TLD is handled in step 2 (brand token check)
            if (leetNormalizedLabel == canonicalLabel) {
                continue
            }

            val labelDist = damerauLevenshteinDistance(leetNormalizedLabel, canonicalLabel)
            when {
                // Short labels (<= 4 chars: jup, pump, orca, gmgn)
                canonicalLabel.length <= 4 -> {
                    if (labelDist == 1 && sameTld && registrableLabel.length >= 3) {
                        val isHighConfidenceTypo = isAdjacentTransposition(leetNormalizedLabel, canonicalLabel) ||
                            isDoubledCharTypo(leetNormalizedLabel, canonicalLabel)
                        if (isHighConfidenceTypo) {
                            return BrandMatch(
                                canonicalDomain = canonical,
                                code = "TYPOSQUAT_DOMAIN",
                                scoreImpact = 55,
                            )
                        } else if (hasDeceptiveContext) {
                            return BrandMatch(
                                canonicalDomain = canonical,
                                code = "TYPOSQUAT_DOMAIN",
                                scoreImpact = 35,
                            )
                        }
                    }
                }

                // Medium distinctive labels (5..8 chars: raydium, solscan, birdeye, meteora, kamino, phantom, rugcheck, solflare)
                canonicalLabel.length in 5..8 -> {
                    if (!brand.requiresContextForShortAlias && labelDist == 1) {
                        val isTransposition = isAdjacentTransposition(leetNormalizedLabel, canonicalLabel)
                        val score = if (sameTld || hasDeceptiveContext || isTransposition) 55 else 35
                        return BrandMatch(
                            canonicalDomain = canonical,
                            code = if (sameTld) "TYPOSQUAT_DOMAIN" else "TYPOSQUAT_LABEL",
                            scoreImpact = score,
                        )
                    }
                }

                // Long distinctive labels (>= 9 chars: dexscreener, geckoterminal, tinyastro, magiceden, solanamobile)
                else -> {
                    if (!brand.requiresContextForShortAlias && labelDist in 1..2) {
                        val score = if (labelDist == 1 || sameTld || hasDeceptiveContext) 55 else 35
                        return BrandMatch(
                            canonicalDomain = canonical,
                            code = if (sameTld) "TYPOSQUAT_DOMAIN" else "TYPOSQUAT_LABEL",
                            scoreImpact = score,
                        )
                    }
                }
            }
        }

        // 2. Check brand token / alias presence inside a non-official host (e.g. jupiter-rewards.example, seeker-claim-airdrop.example)
        for (brand in BRAND_SIGNATURES) {
            if (asciiHost == brand.canonicalDomain || asciiHost.endsWith(".${brand.canonicalDomain}")) {
                continue
            }
            val matchedAlias = brand.aliases.firstOrNull { alias ->
                val allowSubstring = !brand.requiresContextForShortAlias || alias in EXPLICIT_SUBSTRING_BRAND_ALIASES
                alias in hostTokens ||
                    (allowSubstring && alias.length >= 6 && compactHostPrefix.contains(alias)) ||
                    (allowSubstring && alias.length >= 5 && normalizeLeet(registrableLabel).contains(alias))
            }
            if (matchedAlias != null) {
                if (brand.requiresContextForShortAlias) {
                    // Generic or ecosystem-wide words ("solana", "pump", "orca", "axiom", "seeker", "skr") need
                    // deceptive lure context or explicit combined form like "pumpfun" / "pump-fun"
                    val isExplicitPumpCombined = matchedAlias == "pumpfun" ||
                        registrableLabel == "pump-fun" ||
                        registrableLabel.startsWith("pump-fun-")
                    if (isExplicitPumpCombined) {
                        return BrandMatch(
                            canonicalDomain = brand.canonicalDomain,
                            code = "BRAND_TOKEN_MATCH",
                            scoreImpact = 50,
                        )
                    }
                    val isExplicitSeekerCombined = matchedAlias == "solanamobile" ||
                        matchedAlias == "seekergenesis" ||
                        matchedAlias == "skrtoken"
                    if (isExplicitSeekerCombined) {
                        return BrandMatch(
                            canonicalDomain = brand.canonicalDomain,
                            code = if (hasDeceptiveContext) "BRAND_WITH_CLAIM_CONTEXT" else "BRAND_TOKEN_MATCH",
                            scoreImpact = if (hasDeceptiveContext) 40 else 35,
                        )
                    }
                    if (hasDeceptiveContext) {
                        return BrandMatch(
                            canonicalDomain = brand.canonicalDomain,
                            code = "BRAND_WITH_CLAIM_CONTEXT",
                            scoreImpact = 35,
                        )
                    }
                } else {
                    // Distinctive brand name (e.g. jupiter, raydium, solscan, dexscreener, phantom, meteora)
                    val score = if (hasDeceptiveContext) 40 else 35
                    return BrandMatch(
                        canonicalDomain = brand.canonicalDomain,
                        code = "BRAND_TOKEN_MATCH",
                        scoreImpact = score,
                    )
                }
            }
        }

        return null
    }

    private fun detectEmbeddedKnownDomainInSubdomain(asciiHost: String): String? {
        val registrable = extractRegistrableDomain(asciiHost)
        if (asciiHost == registrable) return null
        val subdomainPrefix = asciiHost.removeSuffix(".$registrable")
        for (known in KNOWN_WEB3_DOMAINS) {
            val knownHyphen = known.replace('.', '-')
            if (subdomainPrefix == known ||
                subdomainPrefix.endsWith(".$known") ||
                subdomainPrefix.contains(known) ||
                subdomainPrefix.contains(knownHyphen)
            ) {
                return known
            }
        }
        return null
    }

    private fun detectHomoglyphKnownDomain(asciiHost: String, unicodeHost: String): String? {
        val hasNonAscii = unicodeHost.any { it.code > 127 }
        if (!hasNonAscii) return null

        val skeleton = buildString(unicodeHost.length) {
            for (ch in unicodeHost.lowercase()) {
                append(CONFUSABLE_CHAR_MAP[ch] ?: ch)
            }
        }
        if (skeleton == asciiHost) return null

        val matchedKnown = findMatchingKnownWeb3Domain(skeleton)
        if (matchedKnown != null && findMatchingKnownWeb3Domain(asciiHost) == null) {
            return matchedKnown
        }

        val skeletonReg = extractRegistrableDomain(skeleton)
        for (brand in BRAND_SIGNATURES) {
            val canonicalReg = extractRegistrableDomain(brand.canonicalDomain)
            val dist = levenshteinDistance(skeletonReg, canonicalReg)
            if (dist <= 1) {
                return brand.canonicalDomain
            }
        }
        return null
    }

    private fun hasMixedScriptConfusableLabel(unicodeHost: String): Boolean {
        for (label in unicodeHost.split('.')) {
            var hasLatin = false
            var hasCyrillicOrGreek = false
            for (ch in label) {
                if (!ch.isLetter()) continue
                val block = Character.UnicodeScript.of(ch.code)
                when (block) {
                    Character.UnicodeScript.LATIN -> hasLatin = true
                    Character.UnicodeScript.CYRILLIC,
                    Character.UnicodeScript.GREEK -> hasCyrillicOrGreek = true
                    else -> Unit
                }
            }
            if (hasLatin && hasCyrillicOrGreek) {
                return true
            }
        }
        return false
    }

    private fun findMatchingKnownWeb3Domain(asciiHost: String): String? {
        val withoutWww = asciiHost.removePrefix("www.")
        for (known in KNOWN_WEB3_DOMAINS) {
            if (asciiHost == known || asciiHost == "www.$known" || withoutWww == known) {
                return known
            }
            // Allow arbitrary subdomains only for standard 2-label known domains (e.g. station.jup.ag, v3.raydium.io)
            val labelCount = known.count { it == '.' } + 1
            if (labelCount == 2 && asciiHost.endsWith(".$known")) {
                return known
            }
            // For 3-label known hosts (explorer.solana.com, photon-sol.tinyastro.io), allow direct subdomains only
            if (labelCount >= 3 && asciiHost.endsWith(".$known")) {
                return known
            }
        }
        return null
    }

    private fun findMatchingDomain(asciiHost: String, domains: Set<String>): String? {
        val withoutWww = asciiHost.removePrefix("www.")
        for (domain in domains) {
            if (asciiHost == domain || withoutWww == domain || asciiHost.endsWith(".$domain")) {
                return domain
            }
        }
        return null
    }

    /**
     * Checks whether a known Web3 host URL directly points to a Solana token, account, or pool
     * so [analyze] can classify it as [UrlClassification.TOKEN_LINK] without circular dependencies.
     */
    private fun isSupportedTokenLink(
        matchedKnownDomain: String,
        segments: List<String>,
        query: Map<String, String>,
    ): Boolean {
        val first = segments.firstOrNull()?.lowercase().orEmpty()
        val second = segments.getOrNull(1)?.let(::decodeUrlSegment)
        val third = segments.getOrNull(2)?.let(::decodeUrlSegment)

        return when (matchedKnownDomain) {
            "pump.fun" -> {
                val coinIdx = segments.indexOfFirst { it.equals("coin", ignoreCase = true) }
                when {
                    segments.size >= 2 && first == "coin" ->
                        second != null && isValidSolanaPubkey(second)
                    segments.size >= 3 && segments[segments.size - 2].equals("coin", ignoreCase = true) ->
                        isValidSolanaPubkey(decodeUrlSegment(segments.last()))
                    coinIdx in 1 until segments.lastIndex ->
                        isValidSolanaPubkey(decodeUrlSegment(segments[coinIdx + 1]))
                    segments.size == 1 ->
                        isValidSolanaPubkey(decodeUrlSegment(segments[0]))
                    else -> false
                }
            }

            "dexscreener.com" ->
                first == "solana" && second != null && isValidSolanaPubkey(second)

            "solscan.io" ->
                (first == "token" || first == "account") && second != null && isValidSolanaPubkey(second)

            "birdeye.so" -> {
                val chain = queryValue(query, "chain")?.trim()?.lowercase()
                val solanaChainOk = chain == null || chain == "solana"
                solanaChainOk && (
                    (first == "token" && second != null && isValidSolanaPubkey(second)) ||
                        (first == "solana" && second.equals("token", ignoreCase = true) && third != null && isValidSolanaPubkey(third))
                    )
            }

            "jup.ag" -> when (first) {
                "tokens", "token" -> second != null && isValidSolanaPubkey(second)
                "swap" -> {
                    val queryMint = listOfNotNull(
                        queryValue(query, "buy"),
                        queryValue(query, "outputMint"),
                        queryValue(query, "sell"),
                        queryValue(query, "inputMint"),
                    ).any(::isValidSolanaPubkey)
                    val pathMint = segments.drop(1).any { seg ->
                        decodeUrlSegment(seg).split('-').any(::isValidSolanaPubkey)
                    }
                    queryMint || pathMint
                }
                else -> false
            }

            "geckoterminal.com" ->
                first == "solana" &&
                    (second.equals("tokens", ignoreCase = true) || second.equals("pools", ignoreCase = true)) &&
                    third != null && isValidSolanaPubkey(third)

            "gmgn.ai" -> {
                if ((first == "sol" || first == "solana") && second.equals("token", ignoreCase = true) && third != null) {
                    isValidSolanaPubkey(third) || isValidSolanaPubkey(third.substringAfterLast('_'))
                } else {
                    false
                }
            }

            "raydium.io" -> {
                val isPoolSection = first == "pools" || first == "liquidity-pools" || first == "clmm"
                val queryCandidates = listOfNotNull(
                    queryValue(query, "outputMint"),
                    queryValue(query, "inputMint"),
                    queryValue(query, "outputCurrency"),
                    queryValue(query, "inputCurrency"),
                    queryValue(query, "token"),
                    queryValue(query, "pool_id"),
                    queryValue(query, "poolId"),
                    queryValue(query, "amm_id"),
                    queryValue(query, "ammId"),
                    if (isPoolSection) queryValue(query, "id") else null,
                )
                queryCandidates.any(::isValidSolanaPubkey) ||
                    (first == "pools" && second != null && isValidSolanaPubkey(second)) ||
                    ((first == "liquidity-pools" || first == "clmm") && segments.drop(1).map(::decodeUrlSegment).any(::isValidSolanaPubkey))
            }

            "rugcheck.xyz" ->
                first == "tokens" && second != null && isValidSolanaPubkey(second)

            "explorer.solana.com" ->
                (first == "address" || first == "token") && second != null && isValidSolanaPubkey(second)

            "axiom.trade" ->
                (first == "meme" || first == "t" || first == "token") && second != null && isValidSolanaPubkey(second)

            "photon-sol.tinyastro.io" -> {
                val lpIdx = segments.indexOfFirst { it.equals("lp", ignoreCase = true) }
                val tokenIdx = segments.indexOfFirst { it.equals("token", ignoreCase = true) }
                val refIdx = segments.indexOfFirst { it.equals("r", ignoreCase = true) }
                val lpCandidate = if (lpIdx >= 0) segments.getOrNull(lpIdx + 1)?.let(::decodeUrlSegment) else null
                val tokenCandidate = if (tokenIdx >= 0) segments.getOrNull(tokenIdx + 1)?.let(::decodeUrlSegment) else null
                val refCandidate = if (refIdx >= 0 && segments.lastIndex > refIdx) segments.lastOrNull()?.let(::decodeUrlSegment) else null
                (lpCandidate != null && isValidSolanaPubkey(lpCandidate)) ||
                    (tokenCandidate != null && isValidSolanaPubkey(tokenCandidate)) ||
                    (refCandidate != null && isValidSolanaPubkey(refCandidate))
            }

            else -> false
        }
    }

    private fun queryValue(query: Map<String, String>, key: String): String? =
        query[key] ?: query.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    private fun parseUrlParts(rawInput: String?): ParsedUrlParts? {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        val candidate = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            SCHEME_HIERARCHICAL_REGEX.containsMatchIn(trimmed) -> trimmed
            RFC3986_SCHEME_REGEX.containsMatchIn(trimmed) && !HOST_PORT_PREFIX_REGEX.containsMatchIn(trimmed) ->
                return null
            else -> "https://$trimmed"
        }
        val scheme = candidate.substringBefore("://").lowercase()
        if (scheme !in NETWORK_HOST_SCHEMES) return null

        val withoutScheme = candidate.substringAfter("://")
        val withoutFragment = withoutScheme.substringBefore('#')
        val queryIdx = withoutFragment.indexOf('?')
        val authorityAndPath = if (queryIdx >= 0) withoutFragment.substring(0, queryIdx) else withoutFragment
        val rawQuery = if (queryIdx >= 0) withoutFragment.substring(queryIdx + 1) else null

        // Treat both '/' and '\' as authority/path delimiters per WHATWG URL / Chromium WebView rules
        val slashIdx = authorityAndPath.indexOfFirst { it == '/' || it == '\\' }
        val rawAuthority = if (slashIdx >= 0) authorityAndPath.substring(0, slashIdx) else authorityAndPath
        val rawPath = if (slashIdx >= 0) {
            authorityAndPath.substring(slashIdx).replace('\\', '/')
        } else {
            ""
        }

        val atIdx = rawAuthority.lastIndexOf('@')
        val userInfo = if (atIdx >= 0) rawAuthority.substring(0, atIdx).takeIf { it.isNotEmpty() } else null
        val hostPort = if (atIdx >= 0) rawAuthority.substring(atIdx + 1) else rawAuthority

        val rawHost = if (hostPort.startsWith("[")) {
            val closingIdx = hostPort.indexOf(']')
            if (closingIdx > 1) {
                hostPort.substring(1, closingIdx).trim().lowercase()
            } else {
                ""
            }
        } else {
            hostPort
                .substringBefore(':')
                .trim()
                .trimEnd('.')
                .lowercase()
        }

        if (rawHost.isEmpty() || rawHost.any { it.isWhitespace() }) return null

        val isIpv6Literal = hostPort.startsWith("[") && rawHost.contains(':')
        val asciiHost = if (isIpv6Literal) {
            rawHost
        } else {
            runCatching { IDN.toASCII(rawHost, IDN.ALLOW_UNASSIGNED).lowercase() }
                .getOrDefault(rawHost)
                .trimEnd('.')
        }
        val unicodeHost = if (isIpv6Literal) {
            rawHost
        } else {
            runCatching { IDN.toUnicode(asciiHost).lowercase() }
                .getOrDefault(rawHost)
                .trimEnd('.')
        }

        val uriPathSegments = runCatching { URI(candidate).rawPath }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?.split('/')
            ?.filter { it.isNotBlank() }
            ?: rawPath.split('/').filter { it.isNotBlank() }

        return ParsedUrlParts(
            rawInput = trimmed,
            scheme = scheme,
            rawHost = rawHost,
            asciiHost = asciiHost,
            unicodeHost = unicodeHost,
            userInfo = userInfo,
            pathSegments = uriPathSegments,
            rawPath = rawPath,
            rawQuery = rawQuery,
        )
    }

    private fun normalizeHostToken(host: String): String {
        val cleaned = host.trim().lowercase().removePrefix("https://").removePrefix("http://")
            .substringBefore('/').substringBefore('\\').substringBefore(':').trimEnd('.')
        return runCatching { IDN.toASCII(cleaned, IDN.ALLOW_UNASSIGNED).lowercase() }.getOrDefault(cleaned)
    }

    private fun stripPublicSuffix(asciiHost: String): String {
        val labels = asciiHost.split('.').filter { it.isNotBlank() }
        if (labels.size <= 1) return asciiHost
        if (labels.size >= 3) {
            val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
            if (lastTwo in MULTIPART_PUBLIC_SUFFIXES) {
                return labels.dropLast(2).joinToString(".")
            }
        }
        return labels.dropLast(1).joinToString(".")
    }

    private fun extractRegistrableDomain(asciiHost: String): String {
        val labels = asciiHost.split('.').filter { it.isNotBlank() }
        if (labels.size <= 2) return asciiHost
        val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
        return if (lastTwo in MULTIPART_PUBLIC_SUFFIXES && labels.size >= 3) {
            "${labels[labels.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    private fun extractHostTokens(asciiHost: String): List<String> {
        val withoutPublicSuffix = stripPublicSuffix(asciiHost)
        return withoutPublicSuffix
            .split('.', '-', '_')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
    }

    private fun normalizeLeet(input: String): String = buildString(input.length) {
        for (ch in input) {
            append(LEET_CHAR_MAP[ch] ?: ch)
        }
    }

    private fun isValidSolanaPubkey(value: String): Boolean {
        val s = value.trim()
        if (s.length !in 32..44) return false
        return try {
            Base58.decode(s).size == 32
        } catch (_: Exception) {
            false
        }
    }

    private fun decodeUrlSegment(segment: String): String =
        runCatching { URLDecoder.decode(segment, Charsets.UTF_8.name()) }.getOrDefault(segment).trim()

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
            val key = decodeUrlSegment(rawKey)
            val value = decodeUrlSegment(rawVal)
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    private fun isAdjacentTransposition(a: String, b: String): Boolean {
        if (a.length != b.length || a.length < 2) return false
        var firstDiff = -1
        for (i in a.indices) {
            if (a[i] != b[i]) {
                if (firstDiff == -1) {
                    firstDiff = i
                } else if (i == firstDiff + 1 && a[firstDiff] == b[i] && a[i] == b[firstDiff]) {
                    // Check remaining characters all match
                    return a.substring(i + 1) == b.substring(i + 1)
                } else {
                    return false
                }
            }
        }
        return false
    }

    private fun isDoubledCharTypo(candidate: String, canonical: String): Boolean {
        if (candidate.length != canonical.length + 1) return false
        var i = 0
        var j = 0
        var inserted = false
        while (i < candidate.length && j < canonical.length) {
            if (candidate[i] == canonical[j]) {
                i++
                j++
            } else if (!inserted && i > 0 && candidate[i] == candidate[i - 1]) {
                inserted = true
                i++
            } else {
                return false
            }
        }
        if (j == canonical.length && i == candidate.length - 1 && !inserted) {
            return candidate[i] == candidate[i - 1]
        }
        return inserted && i == candidate.length && j == canonical.length
    }

    internal fun damerauLevenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length

        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j

        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var best = min(
                    min(d[i - 1][j] + 1, d[i][j - 1] + 1),
                    d[i - 1][j - 1] + cost,
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = min(best, d[i - 2][j - 2] + cost)
                }
                d[i][j] = best
            }
        }
        return d[a.length][b.length]
    }

    internal fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length

        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost,
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }
}
