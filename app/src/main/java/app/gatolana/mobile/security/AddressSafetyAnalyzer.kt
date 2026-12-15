package app.gatolana.mobile.security

import app.gatolana.mobile.data.RiskSeverity
import com.funkatronics.encoders.Base58
import kotlinx.serialization.Serializable

@Serializable
data class KnownAddressEntry(
    val address: String,
    val label: String? = null,
    val relation: String = "known",
)

@Serializable
data class AddressPoisoningMatch(
    val matchedAddress: String,
    val matchedLabel: String? = null,
    val relation: String = "known",
    val matchedPrefix: String,
    val matchedSuffix: String,
    val exactCaseMatch: Boolean,
    val explanation: String,
)

@Serializable
data class AddressSafetyWarning(
    val code: String,
    val severity: RiskSeverity,
    val title: String,
    val detail: String,
)

@Serializable
data class AddressSafetyResult(
    val address: String,
    val isValidSolanaAddress: Boolean,
    val severity: RiskSeverity,
    val isExactKnownMatch: Boolean,
    val matchedKnownEntry: KnownAddressEntry? = null,
    val isPoisoningSuspected: Boolean,
    val poisoningMatches: List<AddressPoisoningMatch> = emptyList(),
    val summary: String,
    val warnings: List<AddressSafetyWarning> = emptyList(),
)

/**
 * Pure-Kotlin Solana address verifier and Address Poisoning detector.
 *
 * Detects lookalike vanity addresses that match the first and last 4 characters (or strong
 * prefix/suffix combinations) of a known wallet, contact, or recent counterparty while
 * differing in the middle.
 *
 * Honest labeling: an unseen valid address with no lookalike match is NOT flagged as a scam.
 */
object AddressSafetyAnalyzer {

    private const val MIN_STANDARD_EDGE_CHARS = 4

    private val SPECIAL_NON_WALLET_ADDRESSES: Map<String, String> = mapOf(
        "11111111111111111111111111111111" to "Solana System Program",
        "1nc1nerator11111111111111111111111111111111" to "Solana Incinerator (burn address)",
        "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA" to "SPL Token Program",
        "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb" to "Token-2022 Program",
        "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL" to "Associated Token Account Program",
    )

    fun isValidSolanaAddress(value: String?): Boolean {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.length !in 32..44) return false
        return try {
            Base58.decode(trimmed).size == 32
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Quick check returning true if [candidateAddress] shares the first and last 4 characters
     * (case-sensitive or case-insensitive) of [knownAddress] while differing in the middle.
     */
    fun isLikelyAddressPoisoning(
        candidateAddress: String,
        knownAddress: String,
    ): Boolean = detectPoisoningPair(
        candidate = candidateAddress.trim(),
        known = KnownAddressEntry(address = knownAddress.trim()),
    ) != null

    /**
     * Analyzes [candidateAddress] against plain [knownAddresses] (e.g., user's own wallet,
     * saved contacts, or recent transfer counterparties).
     */
    @JvmOverloads
    fun analyze(
        candidateAddress: String,
        knownAddresses: Collection<String> = emptyList(),
    ): AddressSafetyResult = analyzeWithEntries(
        candidateAddress = candidateAddress,
        knownEntries = knownAddresses
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { KnownAddressEntry(address = it) },
    )

    /**
     * Analyzes [candidateAddress] against labeled [knownEntries].
     */
    fun analyzeWithEntries(
        candidateAddress: String,
        knownEntries: Collection<KnownAddressEntry>,
    ): AddressSafetyResult {
        val candidate = candidateAddress.trim()
        val isValid = isValidSolanaAddress(candidate)

        if (!isValid) {
            val warning = AddressSafetyWarning(
                code = "INVALID_SOLANA_ADDRESS",
                severity = RiskSeverity.HIGH,
                title = "Invalid Solana address",
                detail = "Input is not a valid 32-byte Base58 Solana public key.",
            )
            return AddressSafetyResult(
                address = candidate,
                isValidSolanaAddress = false,
                severity = RiskSeverity.HIGH,
                isExactKnownMatch = false,
                isPoisoningSuspected = false,
                summary = "Invalid Solana address format.",
                warnings = listOf(warning),
            )
        }

        val warnings = mutableListOf<AddressSafetyWarning>()

        // 1. Warn if target is a known program or burn address
        val specialLabel = SPECIAL_NON_WALLET_ADDRESSES[candidate]
        if (specialLabel != null) {
            warnings.add(
                AddressSafetyWarning(
                    code = "NON_WALLET_PROGRAM_ADDRESS",
                    severity = RiskSeverity.HIGH,
                    title = "Non-wallet system or burn address",
                    detail = "This address belongs to $specialLabel. Sending funds here may permanently lose assets.",
                ),
            )
        }

        // 2. Check exact match against known entries
        val normalizedEntries = knownEntries
            .map { it.copy(address = it.address.trim()) }
            .filter { it.address.isNotEmpty() }
            .distinctBy { it.address }

        val exactMatch = normalizedEntries.firstOrNull { it.address == candidate }
        if (exactMatch != null) {
            val severity = warnings.maxByOrNull { it.severity.ordinal }?.severity ?: RiskSeverity.INFO
            val labelPart = exactMatch.label?.let { " ($it)" }.orEmpty()
            return AddressSafetyResult(
                address = candidate,
                isValidSolanaAddress = true,
                severity = severity,
                isExactKnownMatch = true,
                matchedKnownEntry = exactMatch,
                isPoisoningSuspected = false,
                summary = "Matches known address${labelPart} character for character.",
                warnings = warnings,
            )
        }

        // 3. Check Address Poisoning lookalikes against all known entries
        val poisoningMatches = normalizedEntries.mapNotNull { entry ->
            detectPoisoningPair(candidate, entry)
        }

        if (poisoningMatches.isNotEmpty()) {
            val topMatch = poisoningMatches.first()
            val severity = if (poisoningMatches.any { it.exactCaseMatch && it.matchedPrefix.length >= MIN_STANDARD_EDGE_CHARS && it.matchedSuffix.length >= MIN_STANDARD_EDGE_CHARS }) {
                RiskSeverity.CRITICAL
            } else {
                RiskSeverity.HIGH
            }
            warnings.add(
                AddressSafetyWarning(
                    code = "ADDRESS_POISONING_LOOKALIKE",
                    severity = severity,
                    title = "Possible address poisoning lookalike",
                    detail = topMatch.explanation,
                ),
            )
            return AddressSafetyResult(
                address = candidate,
                isValidSolanaAddress = true,
                severity = severity,
                isExactKnownMatch = false,
                isPoisoningSuspected = true,
                poisoningMatches = poisoningMatches,
                summary = "Lookalike address matches start and end of ${formatKnownLabel(topMatch.matchedLabel, topMatch.matchedAddress)} but differs in the middle.",
                warnings = warnings,
            )
        }

        // 4. Valid unseen address (new address != scam)
        val severity = warnings.maxByOrNull { it.severity.ordinal }?.severity ?: RiskSeverity.INFO
        val summary = if (warnings.isEmpty()) {
            "Valid Solana address. No lookalike match found against known addresses."
        } else {
            warnings.first().detail
        }

        return AddressSafetyResult(
            address = candidate,
            isValidSolanaAddress = true,
            severity = severity,
            isExactKnownMatch = false,
            isPoisoningSuspected = false,
            summary = summary,
            warnings = warnings,
        )
    }

    private fun detectPoisoningPair(
        candidate: String,
        known: KnownAddressEntry,
    ): AddressPoisoningMatch? {
        val target = known.address
        if (candidate.isEmpty() || target.isEmpty() || candidate == target) return null
        if (candidate.length < 12 || target.length < 12) return null

        val exactPrefix = commonPrefixLength(candidate, target, ignoreCase = false)
        val exactSuffix = commonSuffixLength(candidate, target, ignoreCase = false)

        if (isSuspiciousEdgeOverlap(exactPrefix, exactSuffix)) {
            val prefixStr = candidate.take(exactPrefix)
            val suffixStr = candidate.takeLast(exactSuffix)
            return AddressPoisoningMatch(
                matchedAddress = target,
                matchedLabel = known.label,
                relation = known.relation,
                matchedPrefix = prefixStr,
                matchedSuffix = suffixStr,
                exactCaseMatch = true,
                explanation = "This address starts with '$prefixStr' and ends with '$suffixStr' like ${formatKnownLabel(known.label, target)}, but differs in the middle. Verify every character before sending.",
            )
        }

        val ciPrefix = commonPrefixLength(candidate, target, ignoreCase = true)
        val ciSuffix = commonSuffixLength(candidate, target, ignoreCase = true)
        if (ciPrefix >= MIN_STANDARD_EDGE_CHARS && ciSuffix >= MIN_STANDARD_EDGE_CHARS) {
            val prefixStr = candidate.take(ciPrefix)
            val suffixStr = candidate.takeLast(ciSuffix)
            return AddressPoisoningMatch(
                matchedAddress = target,
                matchedLabel = known.label,
                relation = known.relation,
                matchedPrefix = prefixStr,
                matchedSuffix = suffixStr,
                exactCaseMatch = false,
                explanation = "This address closely resembles the start ('$prefixStr') and end ('$suffixStr') of ${formatKnownLabel(known.label, target)} (ignoring letter case) while differing in the middle.",
            )
        }

        return null
    }

    private fun isSuspiciousEdgeOverlap(prefixLen: Int, suffixLen: Int): Boolean {
        if (prefixLen >= MIN_STANDARD_EDGE_CHARS && suffixLen >= MIN_STANDARD_EDGE_CHARS) return true
        if (prefixLen >= 5 && suffixLen >= 3) return true
        if (prefixLen >= 3 && suffixLen >= 5) return true
        return false
    }

    private fun commonPrefixLength(a: String, b: String, ignoreCase: Boolean): Int {
        val max = minOf(a.length, b.length)
        var i = 0
        while (i < max && charsEqual(a[i], b[i], ignoreCase)) {
            i++
        }
        return i
    }

    private fun commonSuffixLength(a: String, b: String, ignoreCase: Boolean): Int {
        val max = minOf(a.length, b.length)
        var i = 0
        while (i < max && charsEqual(a[a.length - 1 - i], b[b.length - 1 - i], ignoreCase)) {
            i++
        }
        return i
    }

    private fun charsEqual(a: Char, b: Char, ignoreCase: Boolean): Boolean =
        if (ignoreCase) a.equals(b, ignoreCase = true) else a == b

    private fun formatKnownLabel(label: String?, address: String): String {
        val short = truncateAddress(address)
        return if (!label.isNullOrBlank()) "$label ($short)" else short
    }

    fun truncateAddress(address: String): String =
        if (address.length > 10) "${address.take(4)}…${address.takeLast(4)}" else address
}
