package app.gatolana.mobile.data

import app.gatolana.mobile.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

data class SolanaAccountInfo(
    val address: String,
    val owner: String,
    val lamports: Long,
    val executable: Boolean,
    val data: ByteArray,
    val slot: Long? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SolanaAccountInfo) return false
        return address == other.address &&
            owner == other.owner &&
            lamports == other.lamports &&
            executable == other.executable &&
            data.contentEquals(other.data) &&
            slot == other.slot
    }

    override fun hashCode(): Int {
        var result = address.hashCode()
        result = 31 * result + owner.hashCode()
        result = 31 * result + lamports.hashCode()
        result = 31 * result + executable.hashCode()
        result = 31 * result + data.contentHashCode()
        result = 31 * result + (slot?.hashCode() ?: 0)
        return result
    }
}

data class LatestBlockhashInfo(
    val blockhash: String,
    val lastValidBlockHeight: Long,
    val slot: Long? = null,
)

data class SignatureStatusInfo(
    val signature: String,
    val slot: Long?,
    val confirmations: Int?,
    val confirmationStatus: String?,
    val errJson: String?,
) {
    val isConfirmedOrFinalized: Boolean
        get() = errJson == null && (confirmationStatus == "confirmed" || confirmationStatus == "finalized")
}

sealed interface ConfirmationOutcome {
    data class Confirmed(
        val signature: String,
        val slot: Long?,
        val confirmationStatus: String,
    ) : ConfirmationOutcome

    data class FailedOnChain(
        val signature: String,
        val errorJson: String,
    ) : ConfirmationOutcome

    data class Unknown(
        val signature: String,
        val reason: String,
    ) : ConfirmationOutcome
}

data class SimulationResult(
    val succeeded: Boolean,
    val errJson: String? = null,
    val logs: List<String> = emptyList(),
    val unitsConsumed: Long? = null,
)

class SolanaRpcException(
    val code: Int? = null,
    override val message: String,
    val isNetworkError: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)

data class RpcHttpResponse(
    val statusCode: Int,
    val body: String,
)

interface RpcHttpTransport {
    suspend fun postJson(url: String, body: String): RpcHttpResponse
}

class HttpURLConnectionRpcTransport(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val connectTimeoutMs: Int = SolanaRpcClient.DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = SolanaRpcClient.DEFAULT_READ_TIMEOUT_MS,
) : RpcHttpTransport {
    override suspend fun postJson(url: String, body: String): RpcHttpResponse =
        withContext(ioDispatcher) {
            val host = extractSafeRpcHost(url)
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs.coerceIn(1, SolanaRpcClient.DEFAULT_CONNECT_TIMEOUT_MS)
                readTimeout = readTimeoutMs.coerceIn(1, SolanaRpcClient.DEFAULT_READ_TIMEOUT_MS)
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Gatolana-Android/${BuildConfig.VERSION_NAME}")
            }
            val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    runCatching { connection.disconnect() }
                }
            }
            try {
                connection.outputStream.use { out ->
                    out.write(body.toByteArray(Charsets.UTF_8))
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                RpcHttpResponse(statusCode = code, body = responseBody)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UnknownHostException) {
                if (coroutineContext[Job]?.isCancelled == true) {
                    throw CancellationException("Solana RPC request cancelled", e)
                }
                throw SolanaRpcException(
                    message = "Unable to resolve Solana RPC host ($host): ${e.message ?: "DNS lookup failed"}",
                    isNetworkError = true,
                    cause = e,
                )
            } catch (e: SocketTimeoutException) {
                if (coroutineContext[Job]?.isCancelled == true) {
                    throw CancellationException("Solana RPC request cancelled", e)
                }
                throw SolanaRpcException(
                    message = "Solana RPC request timed out ($host)",
                    isNetworkError = true,
                    cause = e,
                )
            } catch (e: SSLException) {
                if (coroutineContext[Job]?.isCancelled == true) {
                    throw CancellationException("Solana RPC request cancelled", e)
                }
                throw SolanaRpcException(
                    message = "TLS handshake failed with Solana RPC ($host): ${e.message ?: "TLS error"}",
                    isNetworkError = true,
                    cause = e,
                )
            } catch (e: ConnectException) {
                if (coroutineContext[Job]?.isCancelled == true) {
                    throw CancellationException("Solana RPC request cancelled", e)
                }
                throw SolanaRpcException(
                    message = "Unable to connect to Solana RPC ($host): ${e.message ?: "connection refused"}",
                    isNetworkError = true,
                    cause = e,
                )
            } catch (e: IOException) {
                if (coroutineContext[Job]?.isCancelled == true) {
                    throw CancellationException("Solana RPC request cancelled", e)
                }
                throw SolanaRpcException(
                    message = "Solana RPC network error ($host): ${e.message ?: "I/O failure"}",
                    isNetworkError = true,
                    cause = e,
                )
            } finally {
                cancelHandle?.dispose()
                runCatching { connection.disconnect() }
            }
        }
}

private fun extractSafeRpcHost(url: String): String =
    runCatching { URL(url).host?.takeIf { it.isNotBlank() } }.getOrNull() ?: "rpc"

private fun isTestOrLocalRpcUrl(url: String): Boolean {
    val host = runCatching { URL(url).host?.lowercase() }.getOrNull() ?: return false
    return host == "localhost" ||
        host == "127.0.0.1" ||
        host == "::1" ||
        host.endsWith(".test") ||
        host.endsWith(".mock") ||
        host.endsWith(".local") ||
        host.endsWith(".invalid") ||
        host.endsWith(".example")
}

/**
 * Direct Solana JSON-RPC client used by Android to independently fetch on-chain accounts
 * (Squads Multisig, Proposal, VaultTransaction, Address Lookup Tables, SPL / Token-2022 Mints),
 * fetch fresh blockhashes, broadcast signed transactions, and poll confirmation honestly.
 */
class SolanaRpcClient(
    private val devnetRpcUrl: String = BuildConfig.SOLANA_DEVNET_RPC_URL,
    private val mainnetRpcUrl: String = BuildConfig.SOLANA_MAINNET_RPC_URL,
    private val transport: RpcHttpTransport = HttpURLConnectionRpcTransport(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val workerBaseUrl: String = BuildConfig.GATOLANA_WORKER_BASE_URL,
) {
    private val requestId = AtomicLong(1L)
    private val endpointCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val workerRelayUnavailableUntilMs = ConcurrentHashMap<SolanaCluster, Long>()

    private data class RpcEndpointCandidate(
        val url: String,
        val isWorkerRelay: Boolean = false,
    )

    companion object {
        const val DEVNET_GENESIS_HASH = "EtWTRABZaYq6iMfeYKouRu166VU2xqa1wcaWoxPkrZBG"
        const val MAINNET_GENESIS_HASH = "5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d"
        const val SPL_TOKEN_PROGRAM_ID = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        const val TOKEN_2022_PROGRAM_ID = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
        const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000
        const val DEFAULT_READ_TIMEOUT_MS = 8_000

        internal val DEFAULT_DEVNET_FALLBACKS = listOf(
            "https://api.devnet.solana.com",
            "https://devnet.rpcpool.com",
        )
        internal val DEFAULT_MAINNET_FALLBACKS = listOf(
            "https://api.mainnet-beta.solana.com",
            "https://api.mainnet.solana.com",
            "https://solana-rpc.publicnode.com",
        )

        private const val PUBLICNODE_HOST = "solana-rpc.publicnode.com"
        private const val ENDPOINT_COOLDOWN_MS = 30_000L
        private const val WORKER_RELAY_UNAVAILABLE_COOLDOWN_MS = 300_000L
        private val TRANSIENT_RETRY_DELAYS_MS = longArrayOf(250L, 600L)
        private val RETRYABLE_JSON_RPC_ERROR_CODES = setOf(
            429,
            -32429,
            -32005, // Node is behind
            -32011, // Compute unit / rate limit
            -32012, // Unregistered or restricted method
            -32601, // Method disabled on provider
            -32603, // Internal provider error
        )
    }

    fun endpointFor(cluster: SolanaCluster): String = endpointsFor(cluster).first()

    internal fun endpointsFor(cluster: SolanaCluster, method: String? = null): List<String> =
        candidateEndpointsFor(cluster, method).map { it.url }

    private fun candidateEndpointsFor(cluster: SolanaCluster, method: String?): List<RpcEndpointCandidate> {
        val raw = when (cluster) {
            SolanaCluster.DEVNET -> devnetRpcUrl
            SolanaCluster.MAINNET_BETA -> mainnetRpcUrl
        }
        val configured = raw.split(',')
            .map { it.trim().trimEnd('/') }
            .filter { it.isNotEmpty() }
            .distinct()

        if (configured.isNotEmpty() && configured.all(::isTestOrLocalRpcUrl)) {
            return configured.map { RpcEndpointCandidate(url = it, isWorkerRelay = false) }
        }

        val builtIns = when (cluster) {
            SolanaCluster.DEVNET -> DEFAULT_DEVNET_FALLBACKS
            SolanaCluster.MAINNET_BETA -> DEFAULT_MAINNET_FALLBACKS
        }
        val combinedDirect = (configured + builtIns).distinct()
        val methodFiltered = if (method == "getTokenAccountsByOwner") {
            combinedDirect
                .filterNot { extractSafeRpcHost(it).equals(PUBLICNODE_HOST, ignoreCase = true) }
                .ifEmpty { combinedDirect }
        } else {
            combinedDirect
        }

        val now = System.currentTimeMillis()
        val (healthyDirect, cooledDirect) = methodFiltered.partition { url ->
            (endpointCooldownUntilMs[url] ?: 0L) <= now
        }
        val orderedDirect = (healthyDirect + cooledDirect).map {
            RpcEndpointCandidate(url = it, isWorkerRelay = false)
        }

        val relayBase = workerBaseUrl.trim().trimEnd('/')
        val relayUnavailableUntil = workerRelayUnavailableUntilMs[cluster] ?: 0L
        val relayCandidate = if (
            relayBase.startsWith("https://", ignoreCase = true) &&
            !isTestOrLocalRpcUrl(relayBase) &&
            relayUnavailableUntil <= now
        ) {
            val relayUrl = "$relayBase/v1/rpc/${cluster.wireName()}"
            if (orderedDirect.none { it.url == relayUrl }) {
                RpcEndpointCandidate(url = relayUrl, isWorkerRelay = true)
            } else {
                null
            }
        } else {
            null
        }

        return if (relayCandidate != null) orderedDirect + relayCandidate else orderedDirect
    }

    suspend fun getGenesisHash(cluster: SolanaCluster): String {
        val result = rpcCall(cluster, "getGenesisHash", buildJsonArray {})
        return result.jsonPrimitive.contentOrNull
            ?: throw SolanaRpcException(message = "Missing genesis hash in RPC response")
    }

    suspend fun getBalance(
        cluster: SolanaCluster,
        address: String,
        commitment: String = "confirmed",
    ): Long {
        val params = buildJsonArray {
            add(JsonPrimitive(address))
            add(buildJsonObject { put("commitment", JsonPrimitive(commitment)) })
        }
        val result = rpcCall(cluster, "getBalance", params).jsonObject
        return result["value"]?.jsonPrimitive?.longOrNull
            ?: throw SolanaRpcException(message = "Invalid getBalance response")
    }

    suspend fun getBalanceLamports(
        cluster: SolanaCluster,
        address: String,
        commitment: String = "confirmed",
    ): Long = getBalance(
        cluster = cluster,
        address = address,
        commitment = commitment,
    )

    suspend fun getTokenAccountsByOwner(
        cluster: SolanaCluster,
        owner: String,
        programId: String = SPL_TOKEN_PROGRAM_ID,
        commitment: String = "confirmed",
    ): List<SolanaAccountInfo> {
        val params = buildJsonArray {
            add(JsonPrimitive(owner))
            add(buildJsonObject { put("programId", JsonPrimitive(programId)) })
            add(
                buildJsonObject {
                    put("encoding", JsonPrimitive("base64"))
                    put("commitment", JsonPrimitive(commitment))
                },
            )
        }
        val result = rpcCall(cluster, "getTokenAccountsByOwner", params).jsonObject
        val slot = result["context"]?.jsonObject?.get("slot")?.jsonPrimitive?.longOrNull
        val values = result["value"]?.jsonArray
            ?: throw SolanaRpcException(message = "Missing value array in getTokenAccountsByOwner response")
        return values.map { elem ->
            val entry = elem.jsonObject
            val pubkey = entry["pubkey"]?.jsonPrimitive?.contentOrNull
                ?: throw SolanaRpcException(message = "Missing pubkey in getTokenAccountsByOwner entry")
            val accountObj = entry["account"]?.jsonObject
                ?: throw SolanaRpcException(message = "Missing account object for token account $pubkey")
            parseAccountInfo(pubkey, accountObj, slot)
        }
    }

    suspend fun getAllOwnerTokenAccounts(
        cluster: SolanaCluster,
        owner: String,
        commitment: String = "confirmed",
    ): List<SolanaAccountInfo> {
        val splTokenAccounts = getTokenAccountsByOwner(
            cluster = cluster,
            owner = owner,
            programId = SPL_TOKEN_PROGRAM_ID,
            commitment = commitment,
        )
        val token2022Accounts = getTokenAccountsByOwner(
            cluster = cluster,
            owner = owner,
            programId = TOKEN_2022_PROGRAM_ID,
            commitment = commitment,
        )
        return (splTokenAccounts + token2022Accounts).distinctBy { it.address }
    }

    suspend fun getLatestBlockhash(
        cluster: SolanaCluster,
        commitment: String = "confirmed",
    ): LatestBlockhashInfo {
        val params = buildJsonArray {
            add(buildJsonObject { put("commitment", JsonPrimitive(commitment)) })
        }
        val result = rpcCall(cluster, "getLatestBlockhash", params).jsonObject
        val slot = result["context"]?.jsonObject?.get("slot")?.jsonPrimitive?.longOrNull
        val value = result["value"]?.jsonObject
            ?: throw SolanaRpcException(message = "Missing value in getLatestBlockhash response")
        val blockhash = value["blockhash"]?.jsonPrimitive?.contentOrNull
            ?: throw SolanaRpcException(message = "Missing blockhash in getLatestBlockhash response")
        val lastValidBlockHeight = value["lastValidBlockHeight"]?.jsonPrimitive?.longOrNull
            ?: throw SolanaRpcException(message = "Missing lastValidBlockHeight in getLatestBlockhash response")
        return LatestBlockhashInfo(
            blockhash = blockhash,
            lastValidBlockHeight = lastValidBlockHeight,
            slot = slot,
        )
    }

    suspend fun getAccountInfo(
        cluster: SolanaCluster,
        address: String,
        commitment: String = "confirmed",
    ): SolanaAccountInfo? {
        val params = buildJsonArray {
            add(JsonPrimitive(address))
            add(
                buildJsonObject {
                    put("encoding", JsonPrimitive("base64"))
                    put("commitment", JsonPrimitive(commitment))
                },
            )
        }
        val result = rpcCall(cluster, "getAccountInfo", params).jsonObject
        val slot = result["context"]?.jsonObject?.get("slot")?.jsonPrimitive?.longOrNull
        val value = result["value"]
        if (value == null || value is JsonNull) return null
        return parseAccountInfo(address, value.jsonObject, slot)
    }

    suspend fun getMultipleAccounts(
        cluster: SolanaCluster,
        addresses: List<String>,
        commitment: String = "confirmed",
    ): List<SolanaAccountInfo?> {
        if (addresses.isEmpty()) return emptyList()
        val params = buildJsonArray {
            add(
                buildJsonArray {
                    addresses.forEach { add(JsonPrimitive(it)) }
                },
            )
            add(
                buildJsonObject {
                    put("encoding", JsonPrimitive("base64"))
                    put("commitment", JsonPrimitive(commitment))
                },
            )
        }
        val result = rpcCall(cluster, "getMultipleAccounts", params).jsonObject
        val slot = result["context"]?.jsonObject?.get("slot")?.jsonPrimitive?.longOrNull
        val values = result["value"]?.jsonArray
            ?: throw SolanaRpcException(message = "Missing value array in getMultipleAccounts response")
        return addresses.mapIndexed { idx, address ->
            val elem = values.getOrNull(idx)
            if (elem == null || elem is JsonNull) null else parseAccountInfo(address, elem.jsonObject, slot)
        }
    }

    suspend fun sendTransaction(
        cluster: SolanaCluster,
        signedTxBase64: String,
        skipPreflight: Boolean = false,
        preflightCommitment: String = "confirmed",
        maxRetries: Int? = null,
    ): String {
        val params = buildJsonArray {
            add(JsonPrimitive(signedTxBase64))
            add(
                buildJsonObject {
                    put("encoding", JsonPrimitive("base64"))
                    put("skipPreflight", JsonPrimitive(skipPreflight))
                    put("preflightCommitment", JsonPrimitive(preflightCommitment))
                    if (maxRetries != null) {
                        put("maxRetries", JsonPrimitive(maxRetries))
                    }
                },
            )
        }
        val result = rpcCall(cluster, "sendTransaction", params)
        return result.jsonPrimitive.contentOrNull
            ?: throw SolanaRpcException(message = "Missing signature in sendTransaction response")
    }

    suspend fun getSignatureStatuses(
        cluster: SolanaCluster,
        signatures: List<String>,
        searchTransactionHistory: Boolean = true,
    ): List<SignatureStatusInfo?> {
        if (signatures.isEmpty()) return emptyList()
        val params = buildJsonArray {
            add(
                buildJsonArray {
                    signatures.forEach { add(JsonPrimitive(it)) }
                },
            )
            add(
                buildJsonObject {
                    put("searchTransactionHistory", JsonPrimitive(searchTransactionHistory))
                },
            )
        }
        val result = rpcCall(cluster, "getSignatureStatuses", params).jsonObject
        val values = result["value"]?.jsonArray
            ?: throw SolanaRpcException(message = "Missing value array in getSignatureStatuses response")
        return signatures.mapIndexed { idx, sig ->
            val elem = values.getOrNull(idx)
            if (elem == null || elem is JsonNull) {
                null
            } else {
                val obj = elem.jsonObject
                val errElem = obj["err"]
                val errStr = if (errElem == null || errElem is JsonNull) null else errElem.toString()
                SignatureStatusInfo(
                    signature = sig,
                    slot = obj["slot"]?.jsonPrimitive?.longOrNull,
                    confirmations = obj["confirmations"]?.jsonPrimitive?.intOrNull,
                    confirmationStatus = obj["confirmationStatus"]?.jsonPrimitive?.contentOrNull,
                    errJson = errStr,
                )
            }
        }
    }

    suspend fun pollConfirmation(
        cluster: SolanaCluster,
        signature: String,
        maxAttempts: Int = 20,
        pollDelayMs: Long = 1_500L,
    ): ConfirmationOutcome {
        var lastError: String? = null
        repeat(maxAttempts) { attempt ->
            try {
                val status = getSignatureStatuses(cluster, listOf(signature), searchTransactionHistory = true)
                    .firstOrNull()
                if (status != null) {
                    if (status.errJson != null) {
                        return ConfirmationOutcome.FailedOnChain(
                            signature = signature,
                            errorJson = status.errJson,
                        )
                    }
                    if (status.isConfirmedOrFinalized) {
                        return ConfirmationOutcome.Confirmed(
                            signature = signature,
                            slot = status.slot,
                            confirmationStatus = status.confirmationStatus ?: "confirmed",
                        )
                    }
                }
            } catch (e: SolanaRpcException) {
                lastError = e.message
            }
            if (attempt < maxAttempts - 1) {
                delay(pollDelayMs)
            }
        }
        val reason = lastError?.let {
            "Confirmation status could not be verified ($it). Check Solana Explorer with signature."
        } ?: "Transaction was submitted, but confirmation was not observed before timeout."
        return ConfirmationOutcome.Unknown(signature = signature, reason = reason)
    }

    suspend fun simulateTransaction(
        cluster: SolanaCluster,
        txBase64: String,
        sigVerify: Boolean = false,
        replaceRecentBlockhash: Boolean = true,
    ): SimulationResult {
        val params = buildJsonArray {
            add(JsonPrimitive(txBase64))
            add(
                buildJsonObject {
                    put("encoding", JsonPrimitive("base64"))
                    put("sigVerify", JsonPrimitive(sigVerify))
                    put("replaceRecentBlockhash", JsonPrimitive(replaceRecentBlockhash))
                    put("commitment", JsonPrimitive("confirmed"))
                },
            )
        }
        val result = rpcCall(cluster, "simulateTransaction", params).jsonObject
        val value = result["value"]?.jsonObject
            ?: throw SolanaRpcException(message = "Missing value in simulateTransaction response")
        val errElem = value["err"]
        val errJson = if (errElem == null || errElem is JsonNull) null else errElem.toString()
        val logs = value["logs"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
        val units = value["unitsConsumed"]?.jsonPrimitive?.longOrNull
        return SimulationResult(
            succeeded = errJson == null,
            errJson = errJson,
            logs = logs,
            unitsConsumed = units,
        )
    }

    private fun parseAccountInfo(
        address: String,
        obj: JsonObject,
        slot: Long?,
    ): SolanaAccountInfo {
        val owner = obj["owner"]?.jsonPrimitive?.contentOrNull
            ?: throw SolanaRpcException(message = "Missing owner for account $address")
        val lamports = obj["lamports"]?.jsonPrimitive?.longOrNull ?: 0L
        val executable = obj["executable"]?.jsonPrimitive?.booleanOrNull ?: false
        val dataElement = obj["data"]
        val rawBase64 = when (dataElement) {
            is JsonArray -> dataElement.firstOrNull()?.jsonPrimitive?.contentOrNull.orEmpty()
            is JsonPrimitive -> dataElement.contentOrNull.orEmpty()
            else -> ""
        }
        val decodedBytes = if (rawBase64.isEmpty()) {
            ByteArray(0)
        } else {
            try {
                Base64.getDecoder().decode(rawBase64)
            } catch (e: IllegalArgumentException) {
                throw SolanaRpcException(message = "Invalid base64 account data for $address", cause = e)
            }
        }
        return SolanaAccountInfo(
            address = address,
            owner = owner,
            lamports = lamports,
            executable = executable,
            data = decodedBytes,
            slot = slot,
        )
    }

    private suspend fun rpcCall(
        cluster: SolanaCluster,
        method: String,
        params: JsonArray,
    ): JsonElement {
        val id = requestId.getAndIncrement()
        val payload = buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("id", JsonPrimitive(id))
            put("method", JsonPrimitive(method))
            put("params", params)
        }.toString()

        val candidates = candidateEndpointsFor(cluster, method)
        val directEndpointCount = candidates.count { !it.isWorkerRelay }
        val directFailures = mutableListOf<SolanaRpcException>()
        val diagnosticSummary = mutableListOf<String>()
        var relayFailure: SolanaRpcException? = null

        for ((index, candidate) in candidates.withIndex()) {
            val endpoint = candidate.url
            val host = extractSafeRpcHost(endpoint)
            val hasMoreEndpoints = index < candidates.lastIndex
            val maxAttempts = when {
                candidate.isWorkerRelay -> 1
                directEndpointCount <= 1 && !hasMoreEndpoints -> TRANSIENT_RETRY_DELAYS_MS.size + 1
                else -> 2
            }

            var attempt = 0
            while (attempt < maxAttempts) {
                val response = try {
                    transport.postJson(endpoint, payload)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SolanaRpcException) {
                    val canRetrySameEndpoint = !candidate.isWorkerRelay &&
                        attempt < maxAttempts - 1 &&
                        e.isNetworkError &&
                        e.cause !is SSLException &&
                        (e.cause !is SocketTimeoutException || !hasMoreEndpoints)
                    if (canRetrySameEndpoint) {
                        delay(retryDelayForAttempt(attempt))
                        attempt++
                        continue
                    }
                    if (candidate.isWorkerRelay) {
                        relayFailure = e
                    } else {
                        markEndpointCooldown(endpoint)
                        directFailures.add(e)
                        diagnosticSummary.add("$host: ${shortRpcDiagnostic(e)}")
                    }
                    break
                } catch (e: IOException) {
                    val mapped = mapRawTransportIoException(host, e)
                    val canRetrySameEndpoint = !candidate.isWorkerRelay &&
                        attempt < maxAttempts - 1 &&
                        e !is SSLException &&
                        (e !is SocketTimeoutException || !hasMoreEndpoints)
                    if (canRetrySameEndpoint) {
                        delay(retryDelayForAttempt(attempt))
                        attempt++
                        continue
                    }
                    if (candidate.isWorkerRelay) {
                        relayFailure = mapped
                    } else {
                        markEndpointCooldown(endpoint)
                        directFailures.add(mapped)
                        diagnosticSummary.add("$host: ${shortRpcDiagnostic(mapped)}")
                    }
                    break
                }

                if (response.statusCode !in 200..299) {
                    if (candidate.isWorkerRelay && response.statusCode in setOf(404, 405, 501)) {
                        workerRelayUnavailableUntilMs[cluster] =
                            System.currentTimeMillis() + WORKER_RELAY_UNAVAILABLE_COOLDOWN_MS
                        break
                    }

                    val httpError = SolanaRpcException(
                        code = response.statusCode,
                        message = "Solana RPC HTTP ${response.statusCode} ($host, $method)",
                    )
                    val isRetryableSameEndpointHttp = response.statusCode == 408 ||
                        response.statusCode == 429 ||
                        response.statusCode in 500..599
                    val isFailoverHttp = isRetryableSameEndpointHttp ||
                        response.statusCode == 401 ||
                        response.statusCode == 403

                    if (!candidate.isWorkerRelay &&
                        isRetryableSameEndpointHttp &&
                        !hasMoreEndpoints &&
                        attempt < maxAttempts - 1
                    ) {
                        delay(retryDelayForAttempt(attempt))
                        attempt++
                        continue
                    }

                    if (candidate.isWorkerRelay) {
                        relayFailure = httpError
                        break
                    }

                    if (isFailoverHttp) {
                        markEndpointCooldown(endpoint)
                        directFailures.add(httpError)
                        diagnosticSummary.add("$host: HTTP ${response.statusCode}")
                        break
                    }

                    throw httpError
                }

                val root = try {
                    json.parseToJsonElement(response.body).jsonObject
                } catch (e: Exception) {
                    val parseError = SolanaRpcException(
                        message = "Malformed JSON from Solana RPC ($host, $method)",
                        cause = e,
                    )
                    if (candidate.isWorkerRelay) {
                        relayFailure = parseError
                    } else {
                        markEndpointCooldown(endpoint)
                        directFailures.add(parseError)
                        diagnosticSummary.add("$host: malformed JSON")
                    }
                    break
                }

                val errorObj = root["error"]
                if (errorObj != null && errorObj !is JsonNull) {
                    val err = errorObj as? JsonObject
                    val code = err?.get("code")?.jsonPrimitive?.intOrNull
                    val message = err?.get("message")?.jsonPrimitive?.contentOrNull
                        ?: (errorObj as? JsonPrimitive)?.contentOrNull
                        ?: errorObj.toString()
                    val rpcErr = SolanaRpcException(
                        code = code,
                        message = "Solana RPC error ($method): $message",
                    )
                    if (isProviderFailoverRpcError(code, message)) {
                        if (!candidate.isWorkerRelay &&
                            !hasMoreEndpoints &&
                            attempt < maxAttempts - 1
                        ) {
                            delay(retryDelayForAttempt(attempt))
                            attempt++
                            continue
                        }
                        if (candidate.isWorkerRelay) {
                            relayFailure = rpcErr
                        } else {
                            markEndpointCooldown(endpoint)
                            directFailures.add(rpcErr)
                            diagnosticSummary.add("$host: RPC ${code ?: "error"}")
                        }
                        break
                    }
                    throw rpcErr
                }

                val result = root["result"]
                if (result == null) {
                    val missingResultErr = SolanaRpcException(
                        message = "Missing result field in Solana RPC response ($host, $method)",
                    )
                    if (candidate.isWorkerRelay) {
                        relayFailure = missingResultErr
                    } else {
                        markEndpointCooldown(endpoint)
                        directFailures.add(missingResultErr)
                        diagnosticSummary.add("$host: missing result")
                    }
                    break
                }

                if (!candidate.isWorkerRelay) {
                    endpointCooldownUntilMs.remove(endpoint)
                }
                return result
            }
        }

        if (directFailures.size == 1) {
            throw directFailures.first()
        }
        if (directFailures.size > 1) {
            val primary = directFailures.first()
            val allNetworkErrors = directFailures.all { it.isNetworkError }
            val summary = diagnosticSummary.distinct().joinToString("; ")
            throw SolanaRpcException(
                code = primary.code,
                message = "Solana RPC failed for $method ($summary)",
                isNetworkError = allNetworkErrors,
                cause = primary.cause,
            )
        }
        throw relayFailure ?: SolanaRpcException(
            message = "No Solana RPC endpoint available for $method",
            isNetworkError = true,
        )
    }

    private fun retryDelayForAttempt(attempt: Int): Long =
        TRANSIENT_RETRY_DELAYS_MS[attempt.coerceIn(0, TRANSIENT_RETRY_DELAYS_MS.lastIndex)]

    private fun markEndpointCooldown(endpoint: String) {
        endpointCooldownUntilMs[endpoint] = System.currentTimeMillis() + ENDPOINT_COOLDOWN_MS
    }

    private fun mapRawTransportIoException(host: String, e: IOException): SolanaRpcException =
        when (e) {
            is UnknownHostException -> SolanaRpcException(
                message = "Unable to resolve Solana RPC host ($host): ${e.message ?: "DNS lookup failed"}",
                isNetworkError = true,
                cause = e,
            )
            is SocketTimeoutException -> SolanaRpcException(
                message = "Solana RPC request timed out ($host)",
                isNetworkError = true,
                cause = e,
            )
            is SSLException -> SolanaRpcException(
                message = "TLS handshake failed with Solana RPC ($host): ${e.message ?: "TLS error"}",
                isNetworkError = true,
                cause = e,
            )
            is ConnectException -> SolanaRpcException(
                message = "Unable to connect to Solana RPC ($host): ${e.message ?: "connection refused"}",
                isNetworkError = true,
                cause = e,
            )
            else -> SolanaRpcException(
                message = "Solana RPC network error ($host): ${e.message ?: "I/O failure"}",
                isNetworkError = true,
                cause = e,
            )
        }

    private fun isProviderFailoverRpcError(code: Int?, message: String): Boolean {
        if (code != null && code in RETRYABLE_JSON_RPC_ERROR_CODES) return true
        val lower = message.lowercase()
        return lower.contains("too many requests") ||
            lower.contains("rate limit") ||
            lower.contains("rate-limit") ||
            lower.contains("node is behind") ||
            lower.contains("request blocked") ||
            lower.contains("temporarily unavailable") ||
            lower.contains("service unavailable") ||
            lower.contains("gateway timeout") ||
            lower.contains("try again") ||
            lower.contains("access forbidden") ||
            lower.contains("api key")
    }

    private fun shortRpcDiagnostic(error: SolanaRpcException): String = when {
        error.cause is UnknownHostException -> "DNS lookup failed"
        error.cause is SocketTimeoutException -> "timed out"
        error.cause is SSLException -> "TLS handshake failed"
        error.cause is ConnectException -> "connection refused"
        error.cause is IOException -> "network I/O error"
        error.code != null && error.message.startsWith("Solana RPC HTTP ") -> "HTTP ${error.code}"
        error.message.startsWith("Malformed JSON") -> "malformed JSON"
        error.code != null -> "RPC ${error.code}"
        else -> error.message.take(80)
    }
}
