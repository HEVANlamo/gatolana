package app.gatolana.mobile.security

import app.gatolana.mobile.data.RiskSeverity
import kotlinx.serialization.Serializable
import java.net.IDN
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.Instant

@Serializable
enum class MessagePayloadKind {
    SIWS_STRUCTURED,
    UTF8_READABLE,
    OPAQUE_HEX,
    OPAQUE_BINARY,
}

@Serializable
data class SiwsParsedFields(
    val domain: String,
    val address: String? = null,
    val statement: String? = null,
    val uri: String? = null,
    val version: String? = null,
    val chainId: String? = null,
    val nonce: String? = null,
    val issuedAt: String? = null,
    val expirationTime: String? = null,
    val notBefore: String? = null,
    val requestId: String? = null,
    val resources: List<String> = emptyList(),
)

@Serializable
data class MessageSafetyWarning(
    val code: String,
    val severity: RiskSeverity,
    val title: String,
    val detail: String,
)

@Serializable
data class MessageSafetyResult(
    val payloadKind: MessagePayloadKind,
    val severity: RiskSeverity,
    val isBlindSigningRisk: Boolean,
    val isDomainMismatch: Boolean,
    val byteLength: Int,
    val requestedOriginHost: String?,
    val decodedUtf8: String?,
    val hexPreview: String,
    val displayText: String,
    val siws: SiwsParsedFields? = null,
    val summary: String,
    val warnings: List<MessageSafetyWarning> = emptyList(),
)

/**
 * Pure-Kotlin analyzer for off-chain `signMessage` payloads and Sign-In With Solana (SIWS) requests.
 *
 * Detects:
 * - Non-UTF-8 or control-byte binary blobs (blind signing risk).
 * - Opaque hex strings disguised as plain text (blind signing risk).
 * - SIWS structured headers (`domain`, `address`, `statement`, `nonce`, `uri`, `chainId`, `expirationTime`).
 * - Domain mismatch where the requesting page origin differs from the SIWS `domain` or `uri` host.
 */
object MessageSafetyAnalyzer {

    private const val MAX_HEX_PREVIEW_BYTES = 64
    private const val SIWS_HEADER_SUFFIX = " wants you to sign in with your Solana account:"

    private val PURE_HEX_REGEX = Regex("""^(?:0x)?[0-9a-fA-F]{32,}$""")
    private val HEX_WITH_SPACES_REGEX = Regex("""^(?:(?:0x)?[0-9a-fA-F]{2}\s+){15,}(?:0x)?[0-9a-fA-F]{2}$""")
    private val OPAQUE_BASE64_TOKEN_REGEX = Regex("""^[A-Za-z0-9+/_-]{48,}={0,2}$""")

    private val COERCIVE_MESSAGE_PHRASES: List<String> = listOf(
        "seed phrase",
        "recovery phrase",
        "secret phrase",
        "private key",
        "unlimited approval",
        "transfer all",
    )

    private val SIWS_FIELD_PREFIXES: List<String> = listOf(
        "URI:",
        "Version:",
        "Chain ID:",
        "Nonce:",
        "Issued At:",
        "Expiration Time:",
        "Not Before:",
        "Request ID:",
        "Resources:",
    )

    @JvmOverloads
    fun analyze(
        messageBytes: ByteArray,
        requestedOrigin: String? = null,
        nowEpochSec: Long? = null,
    ): MessageSafetyResult {
        val originHost = normalizeOriginHost(requestedOrigin)
        val hexPreview = formatHexPreview(messageBytes)

        if (messageBytes.isEmpty()) {
            val warning = MessageSafetyWarning(
                code = "EMPTY_MESSAGE",
                severity = RiskSeverity.HIGH,
                title = "Empty signature payload",
                detail = "The site requested a signature over 0 bytes. Do not sign empty payloads.",
            )
            return MessageSafetyResult(
                payloadKind = MessagePayloadKind.OPAQUE_BINARY,
                severity = RiskSeverity.HIGH,
                isBlindSigningRisk = true,
                isDomainMismatch = false,
                byteLength = 0,
                requestedOriginHost = originHost,
                decodedUtf8 = null,
                hexPreview = "",
                displayText = "(empty payload)",
                summary = "Empty payload cannot be verified.",
                warnings = listOf(warning),
            )
        }

        val strictUtf8 = decodeStrictUtf8(messageBytes)
        if (strictUtf8 == null || containsSuspiciousControlChars(strictUtf8)) {
            val warnings = mutableListOf(
                MessageSafetyWarning(
                    code = "OPAQUE_BINARY_PAYLOAD",
                    severity = RiskSeverity.HIGH,
                    title = "Opaque binary payload (blind signing risk)",
                    detail = "This ${messageBytes.size}-byte payload is not readable UTF-8 text. Signing unreadable bytes can authorize hidden actions.",
                ),
            )
            if (messageBytes.size >= 64) {
                warnings.add(
                    MessageSafetyWarning(
                        code = "LARGE_BINARY_BLOB",
                        severity = RiskSeverity.HIGH,
                        title = "Payload size matches binary data or serialized message",
                        detail = "Review why this site is requesting a raw binary signature instead of a readable sign-in message.",
                    ),
                )
            }
            return MessageSafetyResult(
                payloadKind = MessagePayloadKind.OPAQUE_BINARY,
                severity = RiskSeverity.HIGH,
                isBlindSigningRisk = true,
                isDomainMismatch = false,
                byteLength = messageBytes.size,
                requestedOriginHost = originHost,
                decodedUtf8 = null,
                hexPreview = hexPreview,
                displayText = hexPreview,
                summary = "Unreadable binary payload (${messageBytes.size} bytes) — blind signing risk.",
                warnings = warnings,
            )
        }

        val trimmed = strictUtf8.trim()

        // Check for opaque hex or opaque encoded blobs presented as UTF-8 text
        if (PURE_HEX_REGEX.matches(trimmed) || HEX_WITH_SPACES_REGEX.matches(trimmed)) {
            val warning = MessageSafetyWarning(
                code = "OPAQUE_HEX_PAYLOAD",
                severity = RiskSeverity.HIGH,
                title = "Opaque hex payload (blind signing risk)",
                detail = "The message is a raw hexadecimal string without human-readable intent. You cannot verify what it authorizes.",
            )
            return MessageSafetyResult(
                payloadKind = MessagePayloadKind.OPAQUE_HEX,
                severity = RiskSeverity.HIGH,
                isBlindSigningRisk = true,
                isDomainMismatch = false,
                byteLength = messageBytes.size,
                requestedOriginHost = originHost,
                decodedUtf8 = strictUtf8,
                hexPreview = hexPreview,
                displayText = trimmed,
                summary = "Opaque hex string — blind signing risk.",
                warnings = listOf(warning),
            )
        }

        if (OPAQUE_BASE64_TOKEN_REGEX.matches(trimmed) && !trimmed.contains(' ') && !trimmed.contains('\n')) {
            val warning = MessageSafetyWarning(
                code = "OPAQUE_ENCODED_PAYLOAD",
                severity = RiskSeverity.HIGH,
                title = "Opaque encoded payload (blind signing risk)",
                detail = "The message is a single encoded token with no readable words explaining what you are signing.",
            )
            return MessageSafetyResult(
                payloadKind = MessagePayloadKind.OPAQUE_HEX,
                severity = RiskSeverity.HIGH,
                isBlindSigningRisk = true,
                isDomainMismatch = false,
                byteLength = messageBytes.size,
                requestedOriginHost = originHost,
                decodedUtf8 = strictUtf8,
                hexPreview = hexPreview,
                displayText = trimmed,
                summary = "Opaque encoded string — blind signing risk.",
                warnings = listOf(warning),
            )
        }

        // Check for Sign-In With Solana (SIWS) structured format
        val parsedSiws = parseSiwsMessage(strictUtf8)
        if (parsedSiws != null) {
            return buildSiwsResult(
                siws = parsedSiws,
                rawText = strictUtf8,
                byteLength = messageBytes.size,
                hexPreview = hexPreview,
                requestedOrigin = requestedOrigin,
                nowEpochSec = nowEpochSec,
            )
        }

        // Plain readable UTF-8 text
        val warnings = mutableListOf<MessageSafetyWarning>()
        val lowerText = strictUtf8.lowercase()
        val matchedCoercive = COERCIVE_MESSAGE_PHRASES.filter { lowerText.contains(it) }
        if (matchedCoercive.isNotEmpty()) {
            warnings.add(
                MessageSafetyWarning(
                    code = "SENSITIVE_MESSAGE_WORDING",
                    severity = RiskSeverity.MEDIUM,
                    title = "Message mentions sensitive wallet wording",
                    detail = "Message text includes: ${matchedCoercive.joinToString(", ")}. Off-chain messages cannot transfer funds by themselves, but verify the site's intent.",
                ),
            )
        }

        val severity = highestSeverity(warnings, default = RiskSeverity.INFO)
        val summary = if (warnings.isEmpty()) {
            "Readable UTF-8 message (${messageBytes.size} bytes). Verify the text matches what you expect on ${originHost ?: "this site"}."
        } else {
            "Readable UTF-8 message with caution notes. Review the text carefully before signing."
        }

        return MessageSafetyResult(
            payloadKind = MessagePayloadKind.UTF8_READABLE,
            severity = severity,
            isBlindSigningRisk = false,
            isDomainMismatch = false,
            byteLength = messageBytes.size,
            requestedOriginHost = originHost,
            decodedUtf8 = strictUtf8,
            hexPreview = hexPreview,
            displayText = strictUtf8,
            siws = null,
            summary = summary,
            warnings = warnings,
        )
    }

    @JvmOverloads
    fun analyzeText(
        messageText: String,
        requestedOrigin: String? = null,
        nowEpochSec: Long? = null,
    ): MessageSafetyResult = analyze(
        messageBytes = messageText.toByteArray(Charsets.UTF_8),
        requestedOrigin = requestedOrigin,
        nowEpochSec = nowEpochSec,
    )

    /**
     * Analyzes a structured `signIn` (SIWS) request object before forwarding to MWA.
     */
    @JvmOverloads
    fun analyzeSignIn(
        requestedOrigin: String?,
        domain: String,
        address: String? = null,
        statement: String? = null,
        uri: String? = null,
        version: String? = null,
        chainId: String? = null,
        nonce: String? = null,
        issuedAt: String? = null,
        expirationTime: String? = null,
        notBefore: String? = null,
        requestId: String? = null,
        resources: List<String> = emptyList(),
        nowEpochSec: Long? = null,
    ): MessageSafetyResult {
        val siws = SiwsParsedFields(
            domain = domain.trim(),
            address = address?.trim()?.takeIf { it.isNotEmpty() },
            statement = statement?.trim()?.takeIf { it.isNotEmpty() },
            uri = uri?.trim()?.takeIf { it.isNotEmpty() },
            version = version?.trim()?.takeIf { it.isNotEmpty() },
            chainId = chainId?.trim()?.takeIf { it.isNotEmpty() },
            nonce = nonce?.trim()?.takeIf { it.isNotEmpty() },
            issuedAt = issuedAt?.trim()?.takeIf { it.isNotEmpty() },
            expirationTime = expirationTime?.trim()?.takeIf { it.isNotEmpty() },
            notBefore = notBefore?.trim()?.takeIf { it.isNotEmpty() },
            requestId = requestId?.trim()?.takeIf { it.isNotEmpty() },
            resources = resources.map { it.trim() }.filter { it.isNotEmpty() },
        )
        val rendered = formatSiwsDisplay(siws)
        val bytes = rendered.toByteArray(Charsets.UTF_8)
        return buildSiwsResult(
            siws = siws,
            rawText = rendered,
            byteLength = bytes.size,
            hexPreview = formatHexPreview(bytes),
            requestedOrigin = requestedOrigin,
            nowEpochSec = nowEpochSec,
        )
    }

    /**
     * Parses a raw SIWS UTF-8 string into [SiwsParsedFields], or returns null if the text
     * does not follow the Sign-In With Solana format.
     */
    fun parseSiwsMessage(text: String): SiwsParsedFields? {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val firstLine = lines.firstOrNull()?.trim() ?: return null

        val headerIdx = firstLine.indexOf(SIWS_HEADER_SUFFIX, ignoreCase = true)
        if (headerIdx <= 0) return null

        val domain = firstLine.substring(0, headerIdx).trim()
        if (domain.isEmpty() || domain.any { it.isWhitespace() }) return null

        var idx = 1
        while (idx < lines.size && lines[idx].isBlank()) idx++
        val address = lines.getOrNull(idx)?.trim()?.takeIf { it.isNotEmpty() && !isSiwsFieldLine(it) }
        if (address != null) {
            idx++
        }

        // Skip blank separator lines after address
        while (idx < lines.size && lines[idx].isBlank()) idx++

        // Collect optional statement lines until the first structured SIWS field
        val statementLines = mutableListOf<String>()
        while (idx < lines.size && !isSiwsFieldLine(lines[idx].trim())) {
            statementLines.add(lines[idx])
            idx++
        }
        val statement = statementLines
            .joinToString("\n")
            .trim()
            .takeIf { it.isNotEmpty() }

        var uri: String? = null
        var version: String? = null
        var chainId: String? = null
        var nonce: String? = null
        var issuedAt: String? = null
        var expirationTime: String? = null
        var notBefore: String? = null
        var requestId: String? = null
        val resources = mutableListOf<String>()
        var inResources = false

        while (idx < lines.size) {
            val line = lines[idx].trim()
            idx++
            if (line.isEmpty()) continue

            if (inResources && line.startsWith("- ")) {
                val res = line.removePrefix("- ").trim()
                if (res.isNotEmpty()) resources.add(res)
                continue
            }
            inResources = false

            when {
                line.startsWith("URI:", ignoreCase = true) ->
                    uri = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("Version:", ignoreCase = true) ->
                    version = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("Chain ID:", ignoreCase = true) ->
                    chainId = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("Nonce:", ignoreCase = true) ->
                    nonce = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("Issued At:", ignoreCase = true) ->
                    issuedAt = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("Expiration Time:", ignoreCase = true) ->
                    expirationTime = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("Not Before:", ignoreCase = true) ->
                    notBefore = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("Request ID:", ignoreCase = true) ->
                    requestId = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.equals("Resources:", ignoreCase = true) ->
                    inResources = true
            }
        }

        return SiwsParsedFields(
            domain = domain,
            address = address,
            statement = statement,
            uri = uri,
            version = version,
            chainId = chainId,
            nonce = nonce,
            issuedAt = issuedAt,
            expirationTime = expirationTime,
            notBefore = notBefore,
            requestId = requestId,
            resources = resources,
        )
    }

    private fun buildSiwsResult(
        siws: SiwsParsedFields,
        rawText: String,
        byteLength: Int,
        hexPreview: String,
        requestedOrigin: String?,
        nowEpochSec: Long?,
    ): MessageSafetyResult {
        val originHost = normalizeOriginHost(requestedOrigin)
        val siwsDomainHost = normalizeOriginHost(siws.domain)
        val siwsUriHost = normalizeOriginHost(siws.uri)

        val warnings = mutableListOf<MessageSafetyWarning>()
        var domainMismatch = false

        if (originHost != null && siwsDomainHost != null && originHost != siwsDomainHost) {
            domainMismatch = true
            warnings.add(
                MessageSafetyWarning(
                    code = "SIWS_DOMAIN_MISMATCH",
                    severity = RiskSeverity.CRITICAL,
                    title = "Sign-in domain mismatch",
                    detail = "Active website is $originHost, but this Sign-In With Solana message claims $siwsDomainHost.",
                ),
            )
        }

        if (originHost != null && siwsUriHost != null && originHost != siwsUriHost) {
            domainMismatch = true
            warnings.add(
                MessageSafetyWarning(
                    code = "SIWS_URI_MISMATCH",
                    severity = RiskSeverity.HIGH,
                    title = "Sign-in URI mismatch",
                    detail = "Message URI points to $siwsUriHost instead of the active website $originHost.",
                ),
            )
        }

        if (siws.nonce.isNullOrBlank()) {
            warnings.add(
                MessageSafetyWarning(
                    code = "SIWS_MISSING_NONCE",
                    severity = RiskSeverity.LOW,
                    title = "Missing sign-in nonce",
                    detail = "This sign-in request does not include a nonce to guard against signature replay.",
                ),
            )
        }

        if (!siws.expirationTime.isNullOrBlank()) {
            val expEpoch = runCatching { Instant.parse(siws.expirationTime).epochSecond }.getOrNull()
            val referenceNow = nowEpochSec ?: Instant.now().epochSecond
            if (expEpoch != null && expEpoch < referenceNow) {
                warnings.add(
                    MessageSafetyWarning(
                        code = "SIWS_EXPIRED",
                        severity = RiskSeverity.MEDIUM,
                        title = "Sign-in request expired",
                        detail = "Expiration time (${siws.expirationTime}) is already in the past.",
                    ),
                )
            }
        }

        val lowerStatement = siws.statement?.lowercase().orEmpty()
        val matchedCoercive = COERCIVE_MESSAGE_PHRASES.filter { lowerStatement.contains(it) }
        if (matchedCoercive.isNotEmpty()) {
            warnings.add(
                MessageSafetyWarning(
                    code = "SIWS_SENSITIVE_STATEMENT",
                    severity = RiskSeverity.MEDIUM,
                    title = "Unusual sign-in statement wording",
                    detail = "Statement mentions: ${matchedCoercive.joinToString(", ")}.",
                ),
            )
        }

        val severity = highestSeverity(warnings, default = RiskSeverity.INFO)
        val summary = if (domainMismatch) {
            "Domain mismatch: page origin ($originHost) does not match SIWS domain (${siwsDomainHost ?: siws.domain})."
        } else {
            "Sign-In With Solana request for ${siwsDomainHost ?: siws.domain}."
        }

        return MessageSafetyResult(
            payloadKind = MessagePayloadKind.SIWS_STRUCTURED,
            severity = severity,
            isBlindSigningRisk = false,
            isDomainMismatch = domainMismatch,
            byteLength = byteLength,
            requestedOriginHost = originHost,
            decodedUtf8 = rawText,
            hexPreview = hexPreview,
            displayText = rawText,
            siws = siws,
            summary = summary,
            warnings = warnings,
        )
    }

    private fun isSiwsFieldLine(trimmedLine: String): Boolean =
        SIWS_FIELD_PREFIXES.any { trimmedLine.startsWith(it, ignoreCase = true) }

    private fun formatSiwsDisplay(siws: SiwsParsedFields): String = buildString {
        append(siws.domain).append(SIWS_HEADER_SUFFIX)
        if (!siws.address.isNullOrBlank()) {
            append('\n').append(siws.address)
        }
        if (!siws.statement.isNullOrBlank()) {
            append("\n\n").append(siws.statement)
        }
        val fields = mutableListOf<String>()
        siws.uri?.let { fields.add("URI: $it") }
        siws.version?.let { fields.add("Version: $it") }
        siws.chainId?.let { fields.add("Chain ID: $it") }
        siws.nonce?.let { fields.add("Nonce: $it") }
        siws.issuedAt?.let { fields.add("Issued At: $it") }
        siws.expirationTime?.let { fields.add("Expiration Time: $it") }
        siws.notBefore?.let { fields.add("Not Before: $it") }
        siws.requestId?.let { fields.add("Request ID: $it") }
        if (fields.isNotEmpty()) {
            append("\n\n").append(fields.joinToString("\n"))
        }
        if (siws.resources.isNotEmpty()) {
            append("\nResources:")
            for (resource in siws.resources) {
                append("\n- ").append(resource)
            }
        }
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? {
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun containsSuspiciousControlChars(text: String): Boolean {
        for (ch in text) {
            val code = ch.code
            if (code == 0x00 || code == 0x7F) return true
            if (code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t') return true
            if (code in 0x80..0x9F) return true
        }
        return false
    }

    private fun normalizeOriginHost(rawOriginOrHost: String?): String? {
        val trimmed = rawOriginOrHost?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val candidate = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val parsedHost = runCatching { URI(candidate).host }.getOrNull()
        val host = (parsedHost ?: trimmed.substringAfter("://").substringBefore('/').substringBefore(':'))
            .trim()
            .trimEnd('.')
            .lowercase()
        if (host.isEmpty()) return null
        return runCatching { IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).lowercase() }.getOrDefault(host)
    }

    private fun formatHexPreview(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val shownCount = minOf(bytes.size, MAX_HEX_PREVIEW_BYTES)
        val hex = buildString(shownCount * 2 + 2) {
            append("0x")
            for (i in 0 until shownCount) {
                val v = bytes[i].toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
        return if (bytes.size > MAX_HEX_PREVIEW_BYTES) {
            "$hex… (${bytes.size} bytes)"
        } else {
            hex
        }
    }

    private fun highestSeverity(
        warnings: List<MessageSafetyWarning>,
        default: RiskSeverity,
    ): RiskSeverity {
        if (warnings.isEmpty()) return default
        return warnings.maxByOrNull { it.severity.ordinal }?.severity ?: default
    }

    private val HEX_CHARS = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'a', 'b', 'c', 'd', 'e', 'f',
    )
}
