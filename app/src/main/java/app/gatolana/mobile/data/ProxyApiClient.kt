package app.gatolana.mobile.data

import app.gatolana.mobile.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class ProxyErrorKind {
    OFFLINE,
    TIMEOUT,
    RATE_LIMITED,
    INVALID_REQUEST,
    NOT_FOUND,
    DEVNET_ONLY_VIOLATION,
    RPC_UNAVAILABLE,
    MARKET_DATA_UNAVAILABLE,
    PROVISIONING_FAILED,
    NOT_IMPLEMENTED,
    SERVER_ERROR,
    PARSE_ERROR,
    UNKNOWN,
}

data class ProxyApiError(
    val kind: ProxyErrorKind,
    val message: String,
    val httpStatus: Int? = null,
    val apiCode: String? = null,
    val retryable: Boolean = false,
)

sealed interface ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>
    data class Failure(val error: ProxyApiError) : ApiResult<Nothing>

    val isSuccess: Boolean get() = this is Success
    fun getOrNull(): T? = (this as? Success)?.data
    fun errorOrNull(): ProxyApiError? = (this as? Failure)?.error
}

data class ProxyHttpResponse(
    val statusCode: Int,
    val body: String,
)

interface ProxyHttpTransport {
    suspend fun request(
        method: String,
        url: String,
        jsonBody: String? = null,
        readTimeoutMs: Int = ProxyApiClient.DEFAULT_READ_TIMEOUT_MS,
    ): ProxyHttpResponse
}

class HttpURLConnectionProxyTransport(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val connectTimeoutMs: Int = ProxyApiClient.DEFAULT_CONNECT_TIMEOUT_MS,
) : ProxyHttpTransport {
    override suspend fun request(
        method: String,
        url: String,
        jsonBody: String?,
        readTimeoutMs: Int,
    ): ProxyHttpResponse = withContext(ioDispatcher) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs.coerceIn(1, ProxyApiClient.DEFAULT_CONNECT_TIMEOUT_MS)
            this.readTimeout = readTimeoutMs.coerceIn(1, ProxyApiClient.DEFAULT_READ_TIMEOUT_MS)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Gatolana-Android/${BuildConfig.VERSION_NAME}")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                runCatching { connection.disconnect() }
            }
        }
        try {
            if (jsonBody != null) {
                connection.outputStream.use { out ->
                    out.write(jsonBody.toByteArray(Charsets.UTF_8))
                }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            ProxyHttpResponse(statusCode = code, body = body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (coroutineContext[Job]?.isCancelled == true) {
                throw CancellationException("Proxy HTTP request cancelled", e)
            }
            throw e
        } finally {
            cancelHandle?.dispose()
            runCatching { connection.disconnect() }
        }
    }
}

/**
 * HTTP client for the Gatolana Cloudflare Worker proxy.
 * Base URL is configured via BuildConfig.GATOLANA_WORKER_BASE_URL (zero API keys in APK).
 * Enforces Amendment v1.1 market honesty: unavailable prices never collapse to $0.00.
 */
class ProxyApiClient(
    baseUrl: String = BuildConfig.GATOLANA_WORKER_BASE_URL,
    private val transport: ProxyHttpTransport = HttpURLConnectionProxyTransport(),
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    },
) {
    val resolvedBaseUrl: String = baseUrl
        .trim()
        .ifBlank { DEFAULT_WORKER_BASE_URL }
        .trimEnd('/')

    companion object {
        const val DEFAULT_WORKER_BASE_URL = "https://gatolana-worker.hiehie3829.workers.dev"
        const val MAX_MARKET_BATCH_SIZE = 30
        const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000
        const val DEFAULT_READ_TIMEOUT_MS = 8_000
        const val HEALTH_READ_TIMEOUT_MS = 4_000
        private const val TRANSIENT_RETRY_DELAY_MS = 250L
        private const val FAST_TIMEOUT_RETRY_THRESHOLD_MS = 3_000L
        private val SUPPORTED_POOL_DEXES = setOf("dexscreener", "geckoterminal")
        private val RETRYABLE_TRANSIENT_HTTP_STATUSES = setOf(502, 503, 504)
    }

    suspend fun getHealth(): ApiResult<HealthResponse> =
        execute(
            method = "GET",
            url = "$resolvedBaseUrl/health",
            readTimeoutMs = HEALTH_READ_TIMEOUT_MS,
        ) { body ->
            json.decodeFromString<HealthResponse>(body)
        }

    suspend fun createDemoSession(
        judgeWallet: String,
        cluster: SolanaCluster = SolanaCluster.DEVNET,
        resumeSessionId: String? = null,
    ): ApiResult<DemoSessionStatus> {
        val payload = json.encodeToString(
            CreateDemoSessionRequest(
                judgeWallet = judgeWallet,
                cluster = cluster,
                resumeSessionId = resumeSessionId?.takeIf { it.isNotBlank() },
            ),
        )
        return execute(
            method = "POST",
            url = "$resolvedBaseUrl/v1/demo/session",
            jsonBody = payload,
            readTimeoutMs = DEFAULT_READ_TIMEOUT_MS,
        ) { body ->
            json.decodeFromString<DemoSessionStatus>(body)
        }
    }

    suspend fun getDemoSessionStatus(sessionId: String): ApiResult<DemoSessionStatus> {
        val encodedId = encodeSegment(sessionId)
        return execute("GET", "$resolvedBaseUrl/v1/demo/status/$encodedId") { body ->
            json.decodeFromString<DemoSessionStatus>(body)
        }
    }

    suspend fun reviewToken(
        mint: String,
        cluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    ): ApiResult<TokenReviewResponse> {
        val encodedMint = encodeSegment(mint.trim())
        val clusterParam = cluster.wireName()
        return execute(
            method = "GET",
            url = "$resolvedBaseUrl/v1/review/token/$encodedMint?cluster=$clusterParam",
        ) { body ->
            sanitizeTokenReview(json.decodeFromString<TokenReviewResponse>(body))
        }
    }

    suspend fun reviewProposal(request: ProposalReviewRequest): ApiResult<ProposalReviewResponse> {
        val payload = json.encodeToString(request)
        return execute(
            method = "POST",
            url = "$resolvedBaseUrl/v1/review/proposal",
            jsonBody = payload,
        ) { body ->
            val decoded = json.decodeFromString<ProposalReviewResponse>(body)
            decoded.copy(review = sanitizeReviewModel(decoded.review))
        }
    }

    suspend fun getMarketTokens(mints: List<String>): ApiResult<MarketTokensResponse> {
        val cleaned = mints.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_MARKET_BATCH_SIZE)
        if (cleaned.isEmpty()) {
            return ApiResult.Success(
                MarketTokensResponse(
                    ok = true,
                    tier = "keyless",
                    tokens = emptyMap(),
                    attribution = CoinGeckoAttribution(),
                ),
            )
        }
        val joined = URLEncoder.encode(cleaned.joinToString(","), Charsets.UTF_8.name())
        return execute("GET", "$resolvedBaseUrl/v1/market/tokens?mints=$joined") { body ->
            val decoded = json.decodeFromString<MarketTokensResponse>(body)
            decoded.copy(
                tokens = decoded.tokens.mapValues { (_, info) -> sanitizeMarketQuality(info) },
                attribution = ensureAttribution(decoded.attribution),
            )
        }
    }

    suspend fun resolvePoolUrl(
        dex: String,
        pool: String,
        originalUrl: String? = null,
    ): ApiResult<ResolvePoolResponse> {
        val cleanDex = dex.trim().lowercase()
        val cleanPool = pool.trim()
        val cleanOriginalUrl = originalUrl?.trim()?.takeIf { it.isNotEmpty() }
        val urlDex = cleanOriginalUrl?.let(::detectWorkerSupportedPoolUrlDex)
        val supportedUrl = if (urlDex != null) cleanOriginalUrl else null
        val supportedDex = urlDex ?: cleanDex.takeIf { it in SUPPORTED_POOL_DEXES }

        if (cleanPool.isEmpty() && supportedUrl == null) {
            return ApiResult.Failure(
                ProxyApiError(
                    kind = ProxyErrorKind.INVALID_REQUEST,
                    message = "Pool address or URL is required.",
                    retryable = false,
                ),
            )
        }
        val queryParts = buildList {
            if (supportedDex != null) {
                add("dex=${URLEncoder.encode(supportedDex, Charsets.UTF_8.name())}")
            }
            if (cleanPool.isNotEmpty()) {
                add("pool=${URLEncoder.encode(cleanPool, Charsets.UTF_8.name())}")
            }
            if (supportedUrl != null) {
                add("url=${URLEncoder.encode(supportedUrl, Charsets.UTF_8.name())}")
            }
        }
        val query = queryParts.joinToString("&")
        return execute("GET", "$resolvedBaseUrl/v1/market/resolve-pool?$query") { body ->
            val decoded = json.decodeFromString<ResolvePoolResponse>(body)
            decoded.copy(
                originalUrl = decoded.originalUrl ?: originalUrl,
                tokenReview = decoded.tokenReview?.let(::sanitizeTokenReview),
                review = decoded.review?.let(::sanitizeTokenReview),
                marketQuality = decoded.marketQuality?.let(::sanitizeMarketQuality),
                attribution = ensureAttribution(decoded.attribution),
            )
        }
    }

    suspend fun buildVoteTransaction(request: BuildVoteRequest): ApiResult<BuildVoteResponse> {
        val payload = json.encodeToString(request)
        return execute(
            method = "POST",
            url = "$resolvedBaseUrl/v1/proposal/build-vote",
            jsonBody = payload,
        ) { body ->
            json.decodeFromString<BuildVoteResponse>(body)
        }
    }

    suspend fun verifySeeker(wallet: String): ApiResult<SeekerVerifyResponse> {
        val encodedWallet = URLEncoder.encode(wallet.trim(), Charsets.UTF_8.name())
        return execute("GET", "$resolvedBaseUrl/v1/seeker/verify?wallet=$encodedWallet") { body ->
            json.decodeFromString<SeekerVerifyResponse>(body)
        }
    }

    private suspend fun <T> execute(
        method: String,
        url: String,
        jsonBody: String? = null,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        decoder: (String) -> T,
    ): ApiResult<T> {
        val host = extractSafeProxyHost(url)
        val isGet = method.equals("GET", ignoreCase = true)
        val maxAttempts = 2
        var response: ProxyHttpResponse? = null

        for (attempt in 0 until maxAttempts) {
            val canRetry = attempt < maxAttempts - 1
            val startedAtMs = System.currentTimeMillis()
            val candidateResponse = try {
                transport.request(
                    method = method,
                    url = url,
                    jsonBody = jsonBody,
                    readTimeoutMs = readTimeoutMs,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: UnknownHostException) {
                if (canRetry) {
                    delay(TRANSIENT_RETRY_DELAY_MS)
                    continue
                }
                return ApiResult.Failure(
                    ProxyApiError(
                        kind = ProxyErrorKind.OFFLINE,
                        message = "Unable to resolve Gatolana Worker host ($host): ${e.message ?: "DNS lookup failed"}",
                        retryable = true,
                    ),
                )
            } catch (e: SocketTimeoutException) {
                val elapsedMs = System.currentTimeMillis() - startedAtMs
                if (canRetry && isGet && elapsedMs < FAST_TIMEOUT_RETRY_THRESHOLD_MS) {
                    delay(TRANSIENT_RETRY_DELAY_MS)
                    continue
                }
                return ApiResult.Failure(
                    ProxyApiError(
                        kind = ProxyErrorKind.TIMEOUT,
                        message = "Request to Gatolana Worker timed out ($host). Please retry.",
                        retryable = true,
                    ),
                )
            } catch (e: SSLException) {
                return ApiResult.Failure(
                    ProxyApiError(
                        kind = ProxyErrorKind.OFFLINE,
                        message = "TLS handshake failed with Gatolana Worker ($host): ${e.message ?: "TLS error"}",
                        retryable = true,
                    ),
                )
            } catch (e: ConnectException) {
                if (canRetry) {
                    delay(TRANSIENT_RETRY_DELAY_MS)
                    continue
                }
                return ApiResult.Failure(
                    ProxyApiError(
                        kind = ProxyErrorKind.OFFLINE,
                        message = "Unable to connect to Gatolana Worker ($host): ${e.message ?: "connection refused"}",
                        retryable = true,
                    ),
                )
            } catch (e: IOException) {
                if (canRetry && isGet) {
                    delay(TRANSIENT_RETRY_DELAY_MS)
                    continue
                }
                return ApiResult.Failure(
                    ProxyApiError(
                        kind = ProxyErrorKind.OFFLINE,
                        message = "Network error communicating with Gatolana Worker ($host): ${e.message ?: "connection failed"}",
                        retryable = true,
                    ),
                )
            } catch (e: Exception) {
                return ApiResult.Failure(
                    ProxyApiError(
                        kind = ProxyErrorKind.UNKNOWN,
                        message = e.message ?: "Unexpected request error",
                        retryable = false,
                    ),
                )
            }

            if (canRetry && isGet && candidateResponse.statusCode in RETRYABLE_TRANSIENT_HTTP_STATUSES) {
                delay(TRANSIENT_RETRY_DELAY_MS)
                continue
            }

            response = candidateResponse
            break
        }

        val finalResponse = response ?: return ApiResult.Failure(
            ProxyApiError(
                kind = ProxyErrorKind.OFFLINE,
                message = "No response received from Gatolana Worker ($host).",
                retryable = true,
            ),
        )

        if (finalResponse.statusCode !in 200..299) {
            return ApiResult.Failure(mapHttpError(finalResponse.statusCode, finalResponse.body))
        }

        return try {
            ApiResult.Success(decoder(finalResponse.body))
        } catch (e: Exception) {
            ApiResult.Failure(
                ProxyApiError(
                    kind = ProxyErrorKind.PARSE_ERROR,
                    message = "Failed to parse Worker response: ${e.message ?: "malformed JSON"}",
                    httpStatus = finalResponse.statusCode,
                    retryable = false,
                ),
            )
        }
    }

    private fun detectWorkerSupportedPoolUrlDex(rawUrl: String): String? {
        val parsed = runCatching { URL(rawUrl) }.getOrNull() ?: return null
        val scheme = parsed.protocol?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = parsed.host?.lowercase()?.removePrefix("www.") ?: return null
        val segments = parsed.path
            .orEmpty()
            .split('/')
            .filter { it.isNotBlank() }
        return when {
            host == "dexscreener.com" &&
                segments.size == 2 &&
                segments[0].equals("solana", ignoreCase = true) -> "dexscreener"
            host == "geckoterminal.com" &&
                segments.size == 3 &&
                segments[0].equals("solana", ignoreCase = true) &&
                segments[1].equals("pools", ignoreCase = true) -> "geckoterminal"
            else -> null
        }
    }

    private fun extractSafeProxyHost(url: String): String =
        runCatching { URL(url).host?.takeIf { it.isNotBlank() } }.getOrNull() ?: "worker"

    private fun mapHttpError(statusCode: Int, body: String): ProxyApiError {
        val envelope = runCatching { json.decodeFromString<ApiErrorResponse>(body) }.getOrNull()
        val apiCode = envelope?.error?.code
        val apiMsg = envelope?.error?.message
        val retryable = envelope?.error?.retryable ?: (statusCode == 429 || statusCode >= 500)

        val kind = when (apiCode) {
            "RATE_LIMITED" -> ProxyErrorKind.RATE_LIMITED
            "INVALID_REQUEST" -> ProxyErrorKind.INVALID_REQUEST
            "NOT_FOUND" -> ProxyErrorKind.NOT_FOUND
            "DEVNET_ONLY_VIOLATION" -> ProxyErrorKind.DEVNET_ONLY_VIOLATION
            "RPC_UNAVAILABLE" -> ProxyErrorKind.RPC_UNAVAILABLE
            "MARKET_DATA_UNAVAILABLE" -> ProxyErrorKind.MARKET_DATA_UNAVAILABLE
            "PROVISIONING_FAILED" -> ProxyErrorKind.PROVISIONING_FAILED
            "NOT_IMPLEMENTED" -> ProxyErrorKind.NOT_IMPLEMENTED
            else -> when (statusCode) {
                400, 422 -> ProxyErrorKind.INVALID_REQUEST
                404 -> ProxyErrorKind.NOT_FOUND
                429 -> ProxyErrorKind.RATE_LIMITED
                in 500..599 -> ProxyErrorKind.SERVER_ERROR
                else -> ProxyErrorKind.UNKNOWN
            }
        }

        val fallbackMessage = when (kind) {
            ProxyErrorKind.RATE_LIMITED -> "Rate limit reached. Wait a moment and try again."
            ProxyErrorKind.NOT_FOUND -> "Requested resource was not found."
            ProxyErrorKind.SERVER_ERROR -> "Gatolana Worker returned HTTP $statusCode."
            else -> "Worker request failed (HTTP $statusCode)."
        }

        return ProxyApiError(
            kind = kind,
            message = apiMsg?.takeIf { it.isNotBlank() } ?: fallbackMessage,
            httpStatus = statusCode,
            apiCode = apiCode,
            retryable = retryable,
        )
    }

    private fun sanitizeTokenReview(response: TokenReviewResponse): TokenReviewResponse =
        response.copy(
            marketQuality = sanitizeMarketQuality(response.marketQuality),
            attribution = ensureAttribution(response.attribution),
        )

    private fun sanitizeReviewModel(model: NormalizedReviewModel): NormalizedReviewModel {
        val cleanMarket = model.marketQuality.map(::sanitizeMarketQuality)
        val cleanAssets = model.assetChanges.map { asset ->
            if (asset.referenceUsdValue == null) {
                asset.copy(
                    priceUnavailableReason = asset.priceUnavailableReason
                        ?.takeIf { it.isNotBlank() }
                        ?: GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                )
            } else {
                asset
            }
        }
        return model.copy(
            // Server-supplied review is NEVER marked verified locally until Android independently verifies on-chain.
            verifiedLocallyOnDevice = false,
            assetChanges = cleanAssets,
            marketQuality = cleanMarket,
            attribution = ensureAttribution(model.attribution),
        )
    }

    private fun sanitizeMarketQuality(info: MarketQualityInfo): MarketQualityInfo {
        val validPrice = info.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
        val honestStatus = if (validPrice == null) {
            GatolanaContract.PRICE_UNAVAILABLE_MESSAGE
        } else {
            info.priceStatusMessage.takeIf { it.isNotBlank() } ?: "Reference price available"
        }
        return info.copy(
            referencePriceUsd = validPrice,
            priceStatusMessage = honestStatus,
            attribution = ensureAttribution(info.attribution),
        )
    }

    private fun ensureAttribution(attribution: CoinGeckoAttribution): CoinGeckoAttribution =
        CoinGeckoAttribution(
            text = attribution.text.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_TEXT },
            url = attribution.url.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_URL },
        )

    private fun encodeSegment(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}

fun SolanaCluster.wireName(): String = when (this) {
    SolanaCluster.DEVNET -> "devnet"
    SolanaCluster.MAINNET_BETA -> "mainnet-beta"
}
