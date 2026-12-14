package app.gatolana.mobile.data

import app.gatolana.mobile.BuildConfig
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ProxyApiClientTest {

    private class FakeTransport(
        private val handler: (method: String, url: String, body: String?) -> ProxyHttpResponse,
    ) : ProxyHttpTransport {
        val recordedCalls = mutableListOf<Triple<String, String, String?>>()

        override suspend fun request(
            method: String,
            url: String,
            jsonBody: String?,
            readTimeoutMs: Int,
        ): ProxyHttpResponse {
            recordedCalls.add(Triple(method, url, jsonBody))
            return handler(method, url, jsonBody)
        }
    }

    @Test
    fun buildConfigExposesGatolanaWorkerBaseUrl() {
        assertTrue(BuildConfig.GATOLANA_WORKER_BASE_URL.startsWith("https://"))
        assertEquals(BuildConfig.GATOLANA_WORKER_BASE_URL, BuildConfig.WORKER_BASE_URL)
        val client = ProxyApiClient(baseUrl = "https://example.workers.dev///")
        assertEquals("https://example.workers.dev", client.resolvedBaseUrl)
    }

    @Test
    fun reviewTokenNeverFakesZeroDollarWhenPriceUnavailable() = runBlocking {
        val transport = FakeTransport { _, _, _ ->
            ProxyHttpResponse(
                statusCode = 200,
                body = """
                    {
                      "ok": true,
                      "mint": "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5",
                      "cluster": "mainnet-beta",
                      "decimals": 6,
                      "tokenProgram": "token-2022",
                      "existingTokenPermissions": [],
                      "marketQuality": {
                        "mint": "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5",
                        "referencePriceUsd": 0.0,
                        "priceStatusMessage": "",
                        "dataTier": "keyless",
                        "sourceCluster": "mainnet-beta",
                        "fetchedAtIso": "2026-12-14T16:40:00.000Z",
                        "attribution": { "text": "", "url": "" }
                      },
                      "warnings": [],
                      "attribution": { "text": "", "url": "" }
                    }
                """.trimIndent(),
            )
        }
        val client = ProxyApiClient("https://worker.test", transport)
        val result = client.reviewToken("AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5", SolanaCluster.MAINNET_BETA)

        assertTrue(result is ApiResult.Success)
        val data = (result as ApiResult.Success).data
        assertNull("Unavailable or 0.0 price must be coerced to null, never $0.00", data.marketQuality.referencePriceUsd)
        assertEquals(GatolanaContract.PRICE_UNAVAILABLE_MESSAGE, data.marketQuality.priceStatusMessage)
        assertEquals(GatolanaContract.COINGECKO_ATTRIBUTION_TEXT, data.attribution.text)
        assertEquals(GatolanaContract.COINGECKO_ATTRIBUTION_URL, data.attribution.url)
        assertEquals(
            "https://worker.test/v1/review/token/AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5?cluster=mainnet-beta",
            transport.recordedCalls.single().second,
        )
    }

    @Test
    fun reviewProposalAlwaysForcesVerifiedLocallyFalseForServerPayload() = runBlocking {
        val transport = FakeTransport { _, _, _ ->
            ProxyHttpResponse(
                statusCode = 200,
                body = """
                    {
                      "ok": true,
                      "review": {
                        "cluster": "devnet",
                        "multisigPda": "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB",
                        "vaultPda": "AQpnYWP2z4HKAusQDrgVAjsUaG1mD6yMhH6jb2XEfZ8H",
                        "proposalPda": "49vKyWE3kpHpgVxofH2BMueYXN4ok7W4HwiXmLuUAr1A",
                        "transactionIndex": "2",
                        "category": "TRANSFER",
                        "headline": "Server Claimed Clean",
                        "summary": "Claimed clean",
                        "verifiedLocallyOnDevice": true,
                        "lifecycle": {
                          "proposalStatus": "ACTIVE",
                          "executionState": "NOT_APPROVED",
                          "submissionState": "IDLE",
                          "memberPermissions": { "canInitiate": false, "canVote": true, "canExecute": true },
                          "isStale": false,
                          "hasVoted": false,
                          "threshold": 2,
                          "approvalsCount": 1,
                          "rejectionsCount": 0,
                          "cancellationsCount": 0,
                          "timeLockSeconds": 0
                        },
                        "assetChanges": [],
                        "marketQuality": [],
                        "existingTokenPermissions": [],
                        "proposalPermissionChanges": [],
                        "programIds": [],
                        "warnings": [],
                        "isDevnetDemo": true,
                        "attribution": {
                          "text": "Data provided by CoinGecko",
                          "url": "https://www.coingecko.com"
                        }
                      }
                    }
                """.trimIndent(),
            )
        }
        val client = ProxyApiClient("https://worker.test", transport)
        val res = client.reviewProposal(
            ProposalReviewRequest(
                multisigPda = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB",
                transactionIndex = "2",
                cluster = SolanaCluster.DEVNET,
            ),
        )
        assertTrue(res is ApiResult.Success)
        assertFalse(
            "Server-provided review must NEVER be treated as verifiedLocallyOnDevice",
            (res as ApiResult.Success).data.review.verifiedLocallyOnDevice,
        )
    }

    @Test
    fun mapsOfflineTimeoutRateLimitAndEnvelopeErrorsAccurately() = runBlocking {
        val offlineClient = ProxyApiClient(
            "https://worker.test",
            FakeTransport { _, _, _ -> throw UnknownHostException("offline") },
        )
        val offlineRes = offlineClient.getHealth()
        assertEquals(ProxyErrorKind.OFFLINE, offlineRes.errorOrNull()?.kind)
        assertTrue(offlineRes.errorOrNull()!!.retryable)

        val timeoutClient = ProxyApiClient(
            "https://worker.test",
            FakeTransport { _, _, _ -> throw SocketTimeoutException("timeout") },
        )
        assertEquals(ProxyErrorKind.TIMEOUT, timeoutClient.getHealth().errorOrNull()?.kind)

        val rateLimitedClient = ProxyApiClient(
            "https://worker.test",
            FakeTransport { _, _, _ ->
                ProxyHttpResponse(
                    statusCode = 429,
                    body = """{"ok":false,"error":{"code":"RATE_LIMITED","message":"Slow down","retryable":true}}""",
                )
            },
        )
        val rlErr = rateLimitedClient.createDemoSession("Judge11111111111111111111111111111111111111").errorOrNull()
        assertNotNull(rlErr)
        assertEquals(ProxyErrorKind.RATE_LIMITED, rlErr!!.kind)
        assertEquals("Slow down", rlErr.message)
        assertEquals(429, rlErr.httpStatus)
        assertTrue(rlErr.retryable)

        val devnetOnlyClient = ProxyApiClient(
            "https://worker.test",
            FakeTransport { _, _, _ ->
                ProxyHttpResponse(
                    statusCode = 400,
                    body = """{"ok":false,"error":{"code":"DEVNET_ONLY_VIOLATION","message":"Devnet only","retryable":false}}""",
                )
            },
        )
        val dvErr = devnetOnlyClient.createDemoSession("Judge11111111111111111111111111111111111111", SolanaCluster.MAINNET_BETA).errorOrNull()
        assertEquals(ProxyErrorKind.DEVNET_ONLY_VIOLATION, dvErr?.kind)
        assertFalse(dvErr!!.retryable)
    }

    @Test
    fun realHttpUrlConnectionTransportRoundTripsAgainstLocalServer() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/health") { exchange ->
            val payload = """
                {
                  "ok": true,
                  "service": "gatolana-worker",
                  "version": "0.1.0",
                  "clusterDefault": "devnet",
                  "marketDataTier": "pro",
                  "demoProposerConfigured": true,
                  "timestampIso": "2026-12-14T17:00:00.000Z"
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.createContext("/v1/seeker/verify") { exchange ->
            val payload = """
                {
                  "ok": true,
                  "wallet": "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz",
                  "cluster": "mainnet-beta",
                  "ownsValidSgt": true,
                  "sgtMint": "SGTMint111111111111111111111111111111111111",
                  "sgtGroupAddress": "GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te",
                  "skrBalanceUi": "150.5",
                  "walletConnectedViaMwa": true,
                  "deviceRunningAppLabel": "Reported only by Android client",
                  "signingKeyHardwareOrigin": "Unknown via RPC",
                  "checkedAtIso": "2026-12-14T17:00:00.000Z"
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val client = ProxyApiClient(baseUrl = baseUrl, transport = HttpURLConnectionProxyTransport())

            val health = client.getHealth()
            assertTrue(health is ApiResult.Success)
            assertEquals("pro", (health as ApiResult.Success).data.marketDataTier)

            val seeker = client.verifySeeker("CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz")
            assertTrue(seeker is ApiResult.Success)
            assertTrue((seeker as ApiResult.Success).data.ownsValidSgt)
            assertEquals("150.5", seeker.data.skrBalanceUi)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun getMarketTokensCapsBatchAt30AndSanitizesMissingPrices() = runBlocking {
        val transport = FakeTransport { _, url, _ ->
            val queryMints = url.substringAfter("mints=").split("%2C")
            assertEquals(30, queryMints.size)
            ProxyHttpResponse(
                statusCode = 200,
                body = """
                    {
                      "ok": true,
                      "tier": "keyless",
                      "tokens": {
                        "mint1": {
                          "mint": "mint1",
                          "referencePriceUsd": null,
                          "priceStatusMessage": "",
                          "dataTier": "keyless",
                          "sourceCluster": "mainnet-beta",
                          "fetchedAtIso": "2026-12-14T17:00:00.000Z",
                          "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" }
                        }
                      },
                      "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" }
                    }
                """.trimIndent(),
            )
        }
        val client = ProxyApiClient("https://worker.test", transport)
        val mints = (1..40).map { "mint$it" }
        val res = client.getMarketTokens(mints)
        assertTrue(res is ApiResult.Success)
        val token1 = (res as ApiResult.Success).data.tokens["mint1"]
        assertNotNull(token1)
        assertNull(token1!!.referencePriceUsd)
        assertEquals(GatolanaContract.PRICE_UNAVAILABLE_MESSAGE, token1.priceStatusMessage)
    }
}
