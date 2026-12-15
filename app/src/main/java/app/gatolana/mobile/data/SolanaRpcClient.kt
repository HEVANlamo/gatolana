package app.gatolana.mobile.data

import app.gatolana.mobile.BuildConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong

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
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs.coerceIn(1, SolanaRpcClient.DEFAULT_CONNECT_TIMEOUT_MS)
                readTimeout = readTimeoutMs.coerceIn(1, SolanaRpcClient.DEFAULT_READ_TIMEOUT_MS)
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            try {
                connection.outputStream.use { out ->
                    out.write(body.toByteArray(Charsets.UTF_8))
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                RpcHttpResponse(statusCode = code, body = responseBody)
            } catch (e: UnknownHostException) {
                throw SolanaRpcException(
                    message = "No network connectivity to Solana RPC",
                    isNetworkError = true,
                    cause = e,
                )
            } catch (e: SocketTimeoutException) {
                throw SolanaRpcException(
                    message = "Solana RPC request timed out",
                    isNetworkError = true,
                    cause = e,
                )
            } catch (e: IOException) {
                throw SolanaRpcException(
                    message = "Solana RPC network error: ${e.message ?: "I/O failure"}",
                    isNetworkError = true,
                    cause = e,
                )
            } finally {
                connection.disconnect()
            }
        }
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
) {
    private val requestId = AtomicLong(1L)

    companion object {
        const val DEVNET_GENESIS_HASH = "EtWTRABZaYq6iMfeYKouRu166VU2xqa1wcaWoxPkrZBG"
        const val MAINNET_GENESIS_HASH = "5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d"
        const val SPL_TOKEN_PROGRAM_ID = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        const val TOKEN_2022_PROGRAM_ID = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
        const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000
        const val DEFAULT_READ_TIMEOUT_MS = 8_000
    }

    fun endpointFor(cluster: SolanaCluster): String = endpointsFor(cluster).first()

    private fun endpointsFor(cluster: SolanaCluster): List<String> {
        val raw = when (cluster) {
            SolanaCluster.DEVNET -> devnetRpcUrl
            SolanaCluster.MAINNET_BETA -> mainnetRpcUrl
        }
        return raw.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .ifEmpty { listOf(raw) }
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

        val endpoints = endpointsFor(cluster)
        var lastError: SolanaRpcException? = null

        for ((index, endpoint) in endpoints.withIndex()) {
            val hasFallback = index < endpoints.lastIndex
            val response = try {
                transport.postJson(endpoint, payload)
            } catch (e: SolanaRpcException) {
                lastError = e
                if (e.isNetworkError && hasFallback) {
                    continue
                }
                throw e
            }

            if (response.statusCode !in 200..299) {
                val httpError = SolanaRpcException(
                    code = response.statusCode,
                    message = "Solana RPC HTTP ${response.statusCode} for $method",
                )
                lastError = httpError
                val retryableStatus = response.statusCode == 408 ||
                    response.statusCode == 429 ||
                    response.statusCode in 500..599
                if (retryableStatus && hasFallback) {
                    continue
                }
                throw httpError
            }

            val root = try {
                json.parseToJsonElement(response.body).jsonObject
            } catch (e: Exception) {
                throw SolanaRpcException(message = "Malformed JSON from Solana RPC ($method)", cause = e)
            }
            val errorObj = root["error"]
            if (errorObj != null && errorObj !is JsonNull) {
                val err = errorObj.jsonObject
                val code = err["code"]?.jsonPrimitive?.intOrNull
                val message = err["message"]?.jsonPrimitive?.contentOrNull ?: errorObj.toString()
                throw SolanaRpcException(code = code, message = "Solana RPC error ($method): $message")
            }
            return root["result"]
                ?: throw SolanaRpcException(message = "Missing result field in Solana RPC response ($method)")
        }

        throw lastError ?: SolanaRpcException(
            message = "No Solana RPC endpoint available for $method",
            isNetworkError = true,
        )
    }
}
