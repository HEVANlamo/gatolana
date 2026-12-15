package app.gatolana.mobile.security

import app.gatolana.mobile.browser.TokenIdentityMismatchInfo
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.SolanaCluster
import java.text.Normalizer
import java.util.Locale

typealias TokenIdentityMismatch = TokenIdentityMismatchInfo

data class CanonicalTokenSpec(
    val mint: String,
    val symbol: String,
    val name: String,
    val aliases: Set<String> = emptySet(),
    val decimals: Int,
)

enum class FakeTokenVerdict {
    CANONICAL_MATCH,
    IDENTITY_MISMATCH,
    UNVERIFIED_CUSTOM,
}

data class FakeTokenCheckResult(
    val mint: String,
    val claimedSymbol: String?,
    val claimedName: String?,
    val verdict: FakeTokenVerdict,
    val matchedCanonical: CanonicalTokenSpec? = null,
    val hadHomoglyphOrZeroWidthSpoof: Boolean = false,
    val reasons: List<String> = emptyList(),
    val poolLiquidityUsd: Double? = null,
    val poolAgeDays: Double? = null,
) {
    val isMismatch: Boolean
        get() = verdict == FakeTokenVerdict.IDENTITY_MISMATCH

    fun toMismatchInfo(): TokenIdentityMismatchInfo? {
        if (verdict != FakeTokenVerdict.IDENTITY_MISMATCH || matchedCanonical == null) return null
        return TokenIdentityMismatchInfo(
            claimedSymbol = claimedSymbol?.takeIf { it.isNotBlank() } ?: matchedCanonical.symbol,
            claimedName = claimedName?.takeIf { it.isNotBlank() },
            expectedMint = matchedCanonical.mint,
            receivedMint = mint,
            poolLiquidityUsd = poolLiquidityUsd,
            poolAgeDays = poolAgeDays,
            reasons = reasons,
        )
    }
}

/**
 * Offline Canonical Mint Registry (0ms) with zero-width character stripping and
 * Cyrillic/Greek homoglyph normalization matching `worker/src/services/addressGuard.ts`.
 *
 * Shared across Link Review (`GateActivity`), QR Scan (`TokenResultSheet`), and
 * Transaction Review (`TransactionEconomicImpactAnalyzer`).
 */
object FakeTokenDetector {

    const val OFFICIAL_SKR_MINT = "SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3"
    const val OFFICIAL_SKR_DECIMALS = 6
    const val OFFICIAL_SGT_GROUP_ADDRESS = "GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te"

    private val WORD_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")
    private val SKR_IMPERSONATION_WORDS: Set<String> = setOf("skr", "seeker")

    val CANONICAL_TOKENS: List<CanonicalTokenSpec> = listOf(
        CanonicalTokenSpec(
            mint = "So11111111111111111111111111111111111111112",
            symbol = "SOL",
            name = "Wrapped SOL",
            aliases = setOf("sol", "wsol", "solana", "wrappedsol"),
            decimals = 9,
        ),
        CanonicalTokenSpec(
            mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
            symbol = "USDC",
            name = "USD Coin",
            aliases = setOf("usdc", "usdcoin", "usdcsol"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB",
            symbol = "USDT",
            name = "Tether USD",
            aliases = setOf("usdt", "tether", "tetherusd"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN",
            symbol = "JUP",
            name = "Jupiter",
            aliases = setOf("jup", "jupiter"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263",
            symbol = "BONK",
            name = "Bonk",
            aliases = setOf("bonk"),
            decimals = 5,
        ),
        CanonicalTokenSpec(
            mint = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm",
            symbol = "WIF",
            name = "dogwifhat",
            aliases = setOf("wif", "dogwifhat"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo",
            symbol = "PYUSD",
            name = "PayPal USD",
            aliases = setOf("pyusd", "paypalusd"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = OFFICIAL_SKR_MINT,
            symbol = "SKR",
            name = "Seeker",
            aliases = setOf(
                "skr",
                "seeker",
                "seekertoken",
                "skrtoken",
                "seekerskr",
                "solanaseeker",
                "solanamobileseeker",
                "solanamobileskr",
            ),
            decimals = OFFICIAL_SKR_DECIMALS,
        ),
        CanonicalTokenSpec(
            mint = "27G8MtK7VtTcCHkpASjSDdkWWYfoqT6ggEuKidVJidD4",
            symbol = "JLP",
            name = "Jupiter Perps LP",
            aliases = setOf("jlp", "jupiterperpslp"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "mSoLzYCxHdYgdzU16g5QSh3i5K3z3KZK7ytfqcJm7So",
            symbol = "mSOL",
            name = "Marinade staked SOL",
            aliases = setOf("msol", "marinadestakedsol", "marinadesol"),
            decimals = 9,
        ),
        CanonicalTokenSpec(
            mint = "J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn",
            symbol = "jitoSOL",
            name = "Jito Staked SOL",
            aliases = setOf("jitosol", "jitostakedsol"),
            decimals = 9,
        ),
        CanonicalTokenSpec(
            mint = "4k3Dyjzvzp8eMZWUXbBCjEvwSkkk59S5iCNLY3QrkX6R",
            symbol = "RAY",
            name = "Raydium",
            aliases = setOf("ray", "raydium"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "orcaEKTdK7LKz57vaAYr9QeNsVEPfiu6QeMU1kektZE",
            symbol = "ORCA",
            name = "Orca",
            aliases = setOf("orca"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "7GCihgDB8fe6KNjn2MYtkzZcRjQy3t9GHdC8uHYmW2hr",
            symbol = "POPCAT",
            name = "Popcat",
            aliases = setOf("popcat"),
            decimals = 9,
        ),
        CanonicalTokenSpec(
            mint = "9BB6NFEcjBCtnNLFko2FqVQBq8HHM13kCyYcdQbgpump",
            symbol = "FARTCOIN",
            name = "Fartcoin",
            aliases = setOf("fartcoin"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "6p6xgHyF7AeE6TZkSmFsko444wqoP15icUSqi2jfGiPN",
            symbol = "TRUMP",
            name = "OFFICIAL TRUMP",
            aliases = setOf("trump", "officialtrump"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "2zMMhcVQEXDtdE4vsFS7S7D5oUodfJHE8vd1gnBouauv",
            symbol = "PENGU",
            name = "Pudgy Penguins",
            aliases = setOf("pengu", "pudgypenguins"),
            decimals = 6,
        ),
        CanonicalTokenSpec(
            mint = "3NZ9JMVBmGAqocybic2c7LQCJScmgsAZ6vQqTDzcqmJh",
            symbol = "WBTC",
            name = "Wrapped BTC (Portal)",
            aliases = setOf("wbtc", "wrappedbtc", "wrappedbtcportal", "wrappedbitcoin"),
            decimals = 8,
        ),
        CanonicalTokenSpec(
            mint = "7vfCXTUXx5WJV5JADk17DUJ4ksgau7utNKj4b963voxs",
            symbol = "WETH",
            name = "Wrapped Ether (Portal)",
            aliases = setOf("weth", "wrappedether", "wrappedetherportal", "wrappedeth"),
            decimals = 8,
        ),
    )

    private val CANONICAL_BY_MINT: Map<String, CanonicalTokenSpec> =
        CANONICAL_TOKENS.associateBy { it.mint }

    val OFFICIAL_SKR_SPEC: CanonicalTokenSpec =
        CANONICAL_BY_MINT.getValue(OFFICIAL_SKR_MINT)

    private val ZERO_WIDTH_OR_FORMAT_CHARS: Set<Char> = setOf(
        '\u200B', // ZERO WIDTH SPACE
        '\u200C', // ZERO WIDTH NON-JOINER
        '\u200D', // ZERO WIDTH JOINER
        '\u200E', // LEFT-TO-RIGHT MARK
        '\u200F', // RIGHT-TO-LEFT MARK
        '\u2060', // WORD JOINER
        '\uFEFF', // ZERO WIDTH NO-BREAK SPACE / BOM
        '\u00AD', // SOFT HYPHEN
    )

    private val HOMOGLYPH_MAP: Map<Char, Char> = mapOf(
        // Cyrillic lookalikes
        '\u0430' to 'a', '\u0410' to 'a', // а А
        '\u0432' to 'b', '\u0412' to 'b', // в В
        '\u0441' to 'c', '\u0421' to 'c', // с С
        '\u0435' to 'e', '\u0415' to 'e', // е Е
        '\u0451' to 'e', '\u0401' to 'e', // ё Ё
        '\u043D' to 'h', '\u041D' to 'h', // н Н
        '\u0456' to 'i', '\u0406' to 'i', // і І
        '\u0458' to 'j', '\u0408' to 'j', // ј Ј
        '\u043A' to 'k', '\u041A' to 'k', // к К
        '\u043C' to 'm', '\u041C' to 'm', // м М
        '\u043E' to 'o', '\u041E' to 'o', // о О
        '\u0440' to 'p', '\u0420' to 'p', // р Р
        '\u0455' to 's', '\u0405' to 's', // ѕ Ѕ
        '\u0442' to 't', '\u0422' to 't', // т Т
        '\u0443' to 'y', '\u0423' to 'y', // у У
        '\u0445' to 'x', '\u0425' to 'x', // х Х
        // Greek lookalikes
        '\u03B1' to 'a', '\u0391' to 'a', // α Α
        '\u03B2' to 'b', '\u0392' to 'b', // β Β
        '\u03B5' to 'e', '\u0395' to 'e', // ε Ε
        '\u03B6' to 'z', '\u0396' to 'z', // ζ Ζ
        '\u03B7' to 'h', '\u0397' to 'h', // η Η
        '\u03B9' to 'i', '\u0399' to 'i', // ι Ι
        '\u03BA' to 'k', '\u039A' to 'k', // κ Κ
        '\u03BC' to 'm', '\u039C' to 'm', // μ Μ
        '\u03BD' to 'v', '\u039D' to 'n', // ν Ν
        '\u03BF' to 'o', '\u039F' to 'o', // ο Ο
        '\u03C1' to 'p', '\u03A1' to 'p', // ρ Ρ
        '\u03C4' to 't', '\u03A4' to 't', // τ Τ
        '\u03C5' to 'u', '\u03A5' to 'y', // υ Υ
        '\u03C7' to 'x', '\u03A7' to 'x', // χ Χ
        // Numeric lookalikes
        '0' to 'o',
        '1' to 'l',
        '3' to 'e',
        '4' to 'a',
        '5' to 's',
    )

    fun canonicalForMint(mint: String): CanonicalTokenSpec? =
        CANONICAL_BY_MINT[mint.trim()]

    fun isOfficialSkrMint(mint: String?): Boolean =
        mint?.trim() == OFFICIAL_SKR_MINT

    fun isOfficialSgtGroup(groupAddress: String?): Boolean =
        groupAddress?.trim() == OFFICIAL_SGT_GROUP_ADDRESS

    private fun tokenizeNormalizedWords(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        val stripped = StringBuilder(nfkc.length)
        for (ch in nfkc) {
            if (ch !in ZERO_WIDTH_OR_FORMAT_CHARS) stripped.append(ch)
        }
        return stripped
            .toString()
            .split(WORD_SPLIT_REGEX)
            .mapNotNull { token -> normalizeLabel(token).takeIf { it.isNotEmpty() } }
    }

    /**
     * Inspects a token mint against the canonical registry and returns a [TokenIdentityMismatch]
     * when metadata spoofs a canonical asset (including counterfeit SKR / Seeker tokens whose
     * mint does not equal [OFFICIAL_SKR_MINT]), or `null` otherwise.
     */
    fun inspect(
        mint: String,
        symbol: String? = null,
        name: String? = null,
        cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
        marketQuality: MarketQualityInfo? = null,
    ): TokenIdentityMismatch? = check(
        mint = mint,
        symbol = symbol,
        name = name,
        cluster = cluster,
        marketQuality = marketQuality,
    ).toMismatchInfo()

    fun normalizeLabel(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        val sb = StringBuilder(nfkc.length)
        for (ch in nfkc) {
            if (ch in ZERO_WIDTH_OR_FORMAT_CHARS) continue
            val mapped = HOMOGLYPH_MAP[ch] ?: ch.lowercaseChar()
            if (mapped in 'a'..'z' || mapped in '0'..'9') {
                sb.append(mapped)
            }
        }
        return sb.toString()
    }

    fun containsSpoofCharacters(raw: String?): Boolean {
        if (raw.isNullOrEmpty()) return false
        return raw.any { ch ->
            ch in ZERO_WIDTH_OR_FORMAT_CHARS ||
                HOMOGLYPH_MAP.containsKey(ch) ||
                Normalizer.normalize(ch.toString(), Normalizer.Form.NFKC) != ch.toString()
        }
    }

    fun check(
        mint: String,
        symbol: String? = null,
        name: String? = null,
        cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
        marketQuality: MarketQualityInfo? = null,
    ): FakeTokenCheckResult {
        val cleanMint = mint.trim()
        val liquidityUsd = marketQuality?.largestPoolLiquidityUsd
        val poolAgeDays = marketQuality?.poolAgeDays

        val canonicalByMint = CANONICAL_BY_MINT[cleanMint]
        if (canonicalByMint != null) {
            return FakeTokenCheckResult(
                mint = cleanMint,
                claimedSymbol = symbol ?: canonicalByMint.symbol,
                claimedName = name ?: canonicalByMint.name,
                verdict = FakeTokenVerdict.CANONICAL_MATCH,
                matchedCanonical = canonicalByMint,
                poolLiquidityUsd = liquidityUsd,
                poolAgeDays = poolAgeDays,
            )
        }

        if (cluster == SolanaCluster.DEVNET) {
            return FakeTokenCheckResult(
                mint = cleanMint,
                claimedSymbol = symbol,
                claimedName = name,
                verdict = FakeTokenVerdict.UNVERIFIED_CUSTOM,
                poolLiquidityUsd = liquidityUsd,
                poolAgeDays = poolAgeDays,
            )
        }

        val normSymbol = normalizeLabel(symbol)
        val normName = normalizeLabel(name)
        val matched = CANONICAL_TOKENS.firstOrNull { entry ->
            (normSymbol.isNotEmpty() && normSymbol in entry.aliases) ||
                (normName.isNotEmpty() && normName in entry.aliases)
        } ?: run {
            val symbolWords = tokenizeNormalizedWords(symbol)
            val nameWords = tokenizeNormalizedWords(name)
            val matchesSkrOrSeeker = symbolWords.any { it in SKR_IMPERSONATION_WORDS } ||
                nameWords.any { it in SKR_IMPERSONATION_WORDS }
            if (matchesSkrOrSeeker) OFFICIAL_SKR_SPEC else null
        }

        if (matched == null) {
            return FakeTokenCheckResult(
                mint = cleanMint,
                claimedSymbol = symbol,
                claimedName = name,
                verdict = FakeTokenVerdict.UNVERIFIED_CUSTOM,
                poolLiquidityUsd = liquidityUsd,
                poolAgeDays = poolAgeDays,
            )
        }

        val spoofChars = containsSpoofCharacters(symbol) || containsSpoofCharacters(name)
        val reasons = buildList {
            add(
                "Token metadata matches ${matched.symbol}, but mint address does not match the canonical ${matched.symbol} mint (${matched.mint}).",
            )
            if (spoofChars) {
                add("Label contains zero-width or lookalike characters.")
            }
            if (liquidityUsd != null && liquidityUsd < 25_000.0) {
                add("Low pool liquidity (${formatCompactUsd(liquidityUsd)}) compared to canonical ${matched.symbol}.")
            }
            if (poolAgeDays != null && poolAgeDays < 7.0) {
                add("Newly created liquidity pool (${formatPoolAge(poolAgeDays)}).")
            }
        }

        return FakeTokenCheckResult(
            mint = cleanMint,
            claimedSymbol = symbol,
            claimedName = name,
            verdict = FakeTokenVerdict.IDENTITY_MISMATCH,
            matchedCanonical = matched,
            hadHomoglyphOrZeroWidthSpoof = spoofChars,
            reasons = reasons,
            poolLiquidityUsd = liquidityUsd,
            poolAgeDays = poolAgeDays,
        )
    }

    private fun formatCompactUsd(usd: Double): String = when {
        usd >= 1_000_000.0 -> String.format(Locale.US, "$%.2fM", usd / 1_000_000.0)
        usd >= 1_000.0 -> String.format(Locale.US, "$%.1fK", usd / 1_000.0)
        else -> String.format(Locale.US, "$%.2f", usd)
    }

    private fun formatPoolAge(days: Double): String = when {
        days < 1.0 -> "${(days * 24.0).toInt().coerceAtLeast(1)}h"
        days < 30.0 -> "${days.toInt().coerceAtLeast(1)}d"
        else -> "${(days / 30.0).toInt().coerceAtLeast(1)}mo"
    }
}
