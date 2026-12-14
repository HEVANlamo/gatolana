package app.gatolana.mobile.data

import com.funkatronics.encoders.Base58
import java.net.URI
import java.net.URLDecoder

sealed interface GateTarget {
    val rawInput: String

    data class SquadsProposal(
        val multisigPda: String,
        val transactionIndex: String,
        val cluster: SolanaCluster,
        override val rawInput: String,
    ) : GateTarget {
        fun toCanonicalUri(): String =
            "gatolana://proposal?multisig=$multisigPda&index=$transactionIndex&cluster=${cluster.wireName()}"
    }

    data class TokenInspection(
        val mint: String,
        val cluster: SolanaCluster,
        override val rawInput: String,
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
    ) : GateTarget

    data class Unsupported(
        override val rawInput: String,
        val reason: String,
    ) : GateTarget
}

/**
 * Pure-Kotlin parser for QR payloads, ACTION_PROCESS_TEXT selections (X/Telegram),
 * ACTION_SEND shared text, gatolana:// URIs, and solana: URIs.
 *
 * Security rule (Amendment v1.1): QR/deep-link proposal payloads carry ONLY proposal identifiers
 * (multisigPda, transactionIndex, cluster). Amounts, recipients, and permissions are ALWAYS
 * reconstructed locally from on-chain account state — never trusted from URI parameters.
 */
object GateIntentParser {

    private val GATOLANA_URI_REGEX = Regex("""gatolana://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val SOLANA_URI_REGEX = Regex("""solana:[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val HTTPS_PROPOSAL_REGEX = Regex("""https?://[^\s"'<>]+/proposal\?[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val BASE58_CANDIDATE_REGEX = Regex("""(?<![1-9A-HJ-NP-Za-km-z])[1-9A-HJ-NP-Za-km-z]{32,44}(?![1-9A-HJ-NP-Za-km-z])""")

    fun parse(rawInput: String?): GateTarget {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return GateTarget.Unsupported(
                rawInput = "",
                reason = "No Solana address, proposal URI, or QR content was provided.",
            )
        }

        // 1. Check for embedded or direct gatolana:// URI
        GATOLANA_URI_REGEX.find(trimmed)?.value?.let { uriStr ->
            parseGatolanaUri(uriStr, trimmed)?.let { return it }
        }

        // 2. Check for Desktop Companion HTTPS proposal link
        HTTPS_PROPOSAL_REGEX.find(trimmed)?.value?.let { urlStr ->
            parseProposalQueryUri(urlStr, trimmed)?.let { return it }
        }

        // 3. Check for solana: URI (Solana Pay)
        SOLANA_URI_REGEX.find(trimmed)?.value?.let { solanaUri ->
            parseSolanaUri(solanaUri, trimmed)?.let { return it }
        }

        // 4. Direct or embedded 32-byte Base58 Solana mint/pubkey -> P0 Mainnet Token Inspection
        val candidate = BASE58_CANDIDATE_REGEX.findAll(trimmed)
            .map { it.value }
            .firstOrNull { isValidSolanaPublicKey(it) }

        if (candidate != null) {
            return GateTarget.TokenInspection(
                mint = candidate,
                cluster = SolanaCluster.MAINNET_BETA,
                rawInput = trimmed,
            )
        }

        return GateTarget.Unsupported(
            rawInput = trimmed,
            reason = "Could not find a valid Solana mint address, solana: URI, or gatolana://proposal link.",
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

    private fun parseGatolanaUri(uriStr: String, originalInput: String): GateTarget? {
        val uri = runCatching { URI(uriStr) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        val pathSegment = uri.path?.trim('/')?.lowercase().orEmpty()
        val query = parseQueryParams(uri.rawQuery)

        return when {
            host == "proposal" || pathSegment == "proposal" -> {
                val multisig = query["multisig"] ?: query["multisigPda"] ?: return GateTarget.Unsupported(
                    rawInput = originalInput,
                    reason = "Proposal URI is missing a valid multisig parameter.",
                )
                val indexStr = query["index"] ?: query["transactionIndex"] ?: return GateTarget.Unsupported(
                    rawInput = originalInput,
                    reason = "Proposal URI is missing a transaction index.",
                )
                if (!isValidSolanaPublicKey(multisig)) {
                    return GateTarget.Unsupported(
                        rawInput = originalInput,
                        reason = "Proposal URI contains an invalid multisig public key.",
                    )
                }
                val parsedIndex = indexStr.toULongOrNull() ?: return GateTarget.Unsupported(
                    rawInput = originalInput,
                    reason = "Proposal URI contains an invalid unsigned transaction index.",
                )
                val cluster = parseCluster(query["cluster"], default = SolanaCluster.DEVNET)
                GateTarget.SquadsProposal(
                    multisigPda = multisig,
                    transactionIndex = parsedIndex.toString(),
                    cluster = cluster,
                    rawInput = originalInput,
                )
            }

            host == "token" || pathSegment.startsWith("token") -> {
                val mint = query["mint"]
                    ?: uri.path?.trim('/')?.removePrefix("token/")?.takeIf { it.isNotBlank() }
                    ?: return GateTarget.Unsupported(
                        rawInput = originalInput,
                        reason = "Token URI is missing a mint address.",
                    )
                if (!isValidSolanaPublicKey(mint)) {
                    return GateTarget.Unsupported(
                        rawInput = originalInput,
                        reason = "Token URI contains an invalid Solana mint address.",
                    )
                }
                val cluster = parseCluster(query["cluster"], default = SolanaCluster.MAINNET_BETA)
                GateTarget.TokenInspection(
                    mint = mint,
                    cluster = cluster,
                    rawInput = originalInput,
                )
            }

            else -> GateTarget.Unsupported(
                rawInput = originalInput,
                reason = "Unsupported gatolana:// route: ${host.ifBlank { pathSegment }}",
            )
        }
    }

    private fun parseProposalQueryUri(urlStr: String, originalInput: String): GateTarget? {
        val uri = runCatching { URI(urlStr) }.getOrNull() ?: return null
        val query = parseQueryParams(uri.rawQuery)
        val multisig = query["multisig"] ?: query["multisigPda"] ?: return null
        val indexStr = query["index"] ?: query["transactionIndex"] ?: return null
        if (!isValidSolanaPublicKey(multisig) || indexStr.toULongOrNull() == null) return null
        return GateTarget.SquadsProposal(
            multisigPda = multisig,
            transactionIndex = indexStr.toULong().toString(),
            cluster = parseCluster(query["cluster"], default = SolanaCluster.DEVNET),
            rawInput = originalInput,
        )
    }

    private fun parseSolanaUri(solanaUri: String, originalInput: String): GateTarget? {
        val afterScheme = solanaUri.substringAfter(':', missingDelimiterValue = "").trim()
        if (afterScheme.isEmpty()) return null

        // Non-interactive Solana Pay HTTPS transaction request URLs are not blind-signed.
        if (afterScheme.startsWith("https://", ignoreCase = true) ||
            afterScheme.startsWith("http://", ignoreCase = true)
        ) {
            return GateTarget.Unsupported(
                rawInput = originalInput,
                reason = "External Solana Pay transaction request URLs cannot be blind-signed. Inspect a Squads proposal or mint address instead.",
            )
        }

        val recipientPart = afterScheme.substringBefore('?').trimEnd('/')
        val rawQuery = afterScheme.substringAfter('?', missingDelimiterValue = "")
        if (!isValidSolanaPublicKey(recipientPart)) {
            return GateTarget.Unsupported(
                rawInput = originalInput,
                reason = "solana: URI does not contain a valid 32-byte Solana recipient address.",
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
        )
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
}
