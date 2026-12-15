package app.gatolana.mobile.browser

import android.webkit.JavascriptInterface
import androidx.activity.ComponentActivity
import app.gatolana.mobile.data.ProxyApiClient
import app.gatolana.mobile.data.ProxyHttpResponse
import app.gatolana.mobile.data.ProxyHttpTransport
import app.gatolana.mobile.data.RpcHttpResponse
import app.gatolana.mobile.data.RpcHttpTransport
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.wallet.MessageSignOutcome
import app.gatolana.mobile.wallet.SeekerWalletManager
import app.gatolana.mobile.wallet.SignInOutcome
import app.gatolana.mobile.wallet.SignedTransactionsOutcome
import app.gatolana.mobile.wallet.SigningOutcome
import app.gatolana.mobile.wallet.WalletAdapterBridge
import com.solanamobile.seekerconnect.SeekerAccount
import com.solanamobile.seekerconnect.SeekerConnectException
import com.solanamobile.seekerconnect.SeekerSignInPayload
import com.solanamobile.seekerconnect.SeekerSignInResult
import com.solanamobile.seekerconnect.SeekerWalletCapabilities
import com.solanamobile.seekerconnect.StoredAuthorization
import com.solanamobile.seekerconnect.WalletAvailability
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class BrowserFirewallTest {

    companion object {
        private const val TEST_WALLET = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"
        private const val DEMO_URL = "https://appassets.androidplatform.net/assets/demo_dapp.html"
        private val json = Json { ignoreUnknownKeys = true }
    }

    @Test
    fun sanitizeMobileUserAgentStripsWebViewTokenAndPreservesMobileChromeTokens() {
        val webViewUa =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/124.0.6367.82 Mobile Safari/537.36"
        val sanitized = BrowserFirewallBridge.sanitizeMobileUserAgent(webViewUa)

        assertFalse(sanitized.contains("; wv)"))
        assertFalse(sanitized.contains("; wv"))
        assertTrue(sanitized.contains("Mozilla/5.0 (Linux; Android 14; Pixel 8)"))
        assertTrue(sanitized.contains("AppleWebKit/537.36"))
        assertTrue(sanitized.contains("Chrome/124.0.6367.82"))
        assertTrue(sanitized.contains("Mobile Safari/537.36"))

        val webViewUaWithBuild =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP1A.240305.019; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/124.0.6367.82 Mobile Safari/537.36"
        val sanitizedWithBuild = BrowserFirewallBridge.sanitizeMobileUserAgent(webViewUaWithBuild)

        assertFalse(sanitizedWithBuild.contains("; wv)"))
        assertTrue(sanitizedWithBuild.contains("Android 14"))
        assertTrue(sanitizedWithBuild.contains("Chrome/124.0.6367.82"))
        assertTrue(sanitizedWithBuild.contains("Mobile Safari/537.36"))

        val chromeMobileUa =
            "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.6367.82 Mobile Safari/537.36"
        assertEquals(chromeMobileUa, BrowserFirewallBridge.sanitizeMobileUserAgent(chromeMobileUa))
    }

    @Test
    fun sanitizeMobileUserAgentStripsVersion4AndAllWebViewTokensWithoutDoubleSpaces() {
        val variants = listOf(
            "Mozilla/5.0 (Linux; Android 15; Seeker; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.200 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP1A.240305.019; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/124.0.6367.82 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 14; wv; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/124.0.6367.82 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/124.0.6367.82 Mobile Safari/537.36",
        )

        for (rawUa in variants) {
            val sanitized = BrowserFirewallBridge.sanitizeMobileUserAgent(rawUa)
            assertFalse("Expected 'wv' removed from: $sanitized", Regex("""\bwv\b""", RegexOption.IGNORE_CASE).containsMatchIn(sanitized))
            assertFalse("Expected 'Version/4.0' removed from: $sanitized", sanitized.contains("Version/4.0", ignoreCase = true))
            assertFalse("Expected no double spaces in: $sanitized", sanitized.contains("  "))
            assertTrue("Expected Chrome token preserved in: $sanitized", sanitized.contains("Chrome/"))
            assertTrue("Expected Mobile Safari preserved in: $sanitized", sanitized.contains("Mobile Safari/537.36"))
        }

        assertEquals("", BrowserFirewallBridge.sanitizeMobileUserAgent("   "))
    }

    @Test
    fun errorBannerClearRemovesRpcErrorAndDoesNotResurrectOnNavigationOrWalletSync() = runBlocking {
        val rpcErrorText = "No network connectivity to Solana RPC"
        val walletSigner = RecordingBrowserWalletSigner(
            connectedWallet = TEST_WALLET,
            signAndSendFailureMessage = rpcErrorText,
        )
        val host = FakeWebViewHost(currentUrl = DEMO_URL)
        val controller = BrowserFirewallController(walletSigner = walletSigner)
        val bridge = BrowserFirewallBridge(host) { controller.handleBridgeRequest(it) }
        controller.attachBridge(bridge)

        // First trigger a normal event message (connect)
        bridge.postMessage("""{"id":"err-c1","method":"connect","params":{}}""")
        assertTrue(controller.approvePendingRequest(null) is BrowserApprovalResult.Approved)
        assertNotNull(controller.uiState.value.lastEventMessage)

        // Next trigger a failing signAndSendTransaction that sets lastErrorMessage
        val tx1 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        bridge.postMessage("""{"id":"err-s1","method":"signAndSendTransaction","params":{"transactionBase64":"$tx1"}}""")
        val failOutcome = controller.approvePendingRequest(null)
        assertTrue(failOutcome is BrowserApprovalResult.Failed)
        assertEquals(rpcErrorText, controller.uiState.value.lastErrorMessage)

        // Clearing messages (X button / navigation reset) must clear both error & event messages
        controller.clearMessages()
        assertNull(controller.uiState.value.lastErrorMessage)
        assertNull(controller.uiState.value.lastEventMessage)

        // Subsequent WebView URL updates and wallet session syncs must NEVER resurrect the dismissed error
        controller.onPageUrlChanged("https://pump.fun/")
        controller.syncWalletSession()
        assertNull(controller.uiState.value.lastErrorMessage)
        assertNull(controller.uiState.value.lastEventMessage)
    }

    @Test
    fun bridgeExposesExactlyOneJavascriptInterfaceMethod() {
        val annotated = BrowserFirewallBridge::class.java.declaredMethods
            .filter { it.isAnnotationPresent(JavascriptInterface::class.java) }
        assertEquals(1, annotated.size)
        assertEquals("postMessage", annotated.single().name)
    }

    @Test
    fun bridgeWhitelistAcceptsAllowedMethodsAndRejectsDisallowedMethods() {
        val host = FakeWebViewHost(currentUrl = DEMO_URL)
        val forwarded = ArrayList<BrowserBridgeRequest>()
        val bridge = BrowserFirewallBridge(host) { forwarded.add(it) }

        val allowed = listOf(
            "connect",
            "disconnect",
            "signMessage",
            "signIn",
            "signTransaction",
            "signAllTransactions",
            "signAndSendTransaction",
        )
        allowed.forEachIndexed { idx, method ->
            bridge.postMessage(
                """{"id":"ok-$idx","method":"$method","params":{}}""",
            )
        }
        assertEquals(allowed.size, forwarded.size)
        assertEquals(allowed, forwarded.map { it.method.wireName })
        assertTrue(host.dispatchedResponses.isEmpty())

        val disallowed = listOf(
            "eth_sendTransaction",
            "personal_sign",
            "eval",
            "readHistory",
            "CONNECT",
            "",
        )
        disallowed.forEachIndexed { idx, method ->
            bridge.postMessage(
                """{"id":"bad-$idx","method":"$method","params":{}}""",
            )
        }
        assertEquals(allowed.size, forwarded.size)
        assertEquals(disallowed.size, host.dispatchedResponses.size)
        host.dispatchedResponses.forEachIndexed { idx, raw ->
            val parsed = json.parseToJsonElement(raw).jsonObject
            assertEquals("bad-$idx", parsed["id"]?.jsonPrimitive?.content)
            assertEquals(
                BrowserFirewallBridge.ERROR_METHOD_NOT_FOUND,
                parsed["error"]?.jsonObject?.get("code")?.jsonPrimitive?.int,
            )
        }
    }

    @Test
    fun bridgeIgnoresSpoofedJsOriginAndEnforcesWebViewUrl() {
        val realPhishingUrl = "https://phishing-airdrop.example/claim?ref=1"
        val host = FakeWebViewHost(currentUrl = realPhishingUrl)
        val forwarded = ArrayList<BrowserBridgeRequest>()
        val bridge = BrowserFirewallBridge(host) { forwarded.add(it) }

        bridge.postMessage(
            """
            {
              "id": "spoof-1",
              "method": "connect",
              "origin": "https://jup.ag",
              "params": { "origin": "https://raydium.io" }
            }
            """.trimIndent(),
        )

        assertEquals(1, forwarded.size)
        val req = forwarded.single()
        assertEquals("https://phishing-airdrop.example", req.trustedOrigin)
        assertEquals("phishing-airdrop.example", req.trustedHost)
        assertEquals(realPhishingUrl, req.trustedUrl)
        assertEquals("https://jup.ag", req.jsReportedOrigin)
        assertTrue(host.dispatchedResponses.isEmpty())
    }

    @Test
    fun bridgeRejectsNonHttpsOrNullActiveWebViewUrls() {
        val unsafeUrls = listOf<String?>(
            null,
            "",
            "about:blank",
            "http://insecure.example/dapp",
            "file:///android_asset/demo_dapp.html",
            "content://app.gatolana.mobile/provider",
            "javascript:alert(1)",
            "data:text/html,<h1>hi</h1>",
        )

        unsafeUrls.forEachIndexed { idx, unsafeUrl ->
            val host = FakeWebViewHost(currentUrl = unsafeUrl)
            val forwarded = ArrayList<BrowserBridgeRequest>()
            val bridge = BrowserFirewallBridge(host) { forwarded.add(it) }

            bridge.postMessage("""{"id":"unsafe-$idx","method":"connect","params":{}}""")

            assertTrue("Expected no forwarded requests for $unsafeUrl", forwarded.isEmpty())
            assertEquals(1, host.dispatchedResponses.size)
            val errorObj = json.parseToJsonElement(host.dispatchedResponses.single())
                .jsonObject["error"]!!.jsonObject
            assertEquals(BrowserFirewallBridge.ERROR_UNTRUSTED_ORIGIN, errorObj["code"]?.jsonPrimitive?.int)
        }
    }

    @Test
    fun simulationOnlyHardLockNeverInvokesWalletSigner() = runBlocking {
        val walletSigner = RecordingBrowserWalletSigner(connectedWallet = TEST_WALLET)
        val host = FakeWebViewHost(currentUrl = "https://jupiter-rewards.example/claim")
        val controller = BrowserFirewallController(
            walletSigner = walletSigner,
            simulationOnlySession = true,
        )
        val bridge = BrowserFirewallBridge(host) { controller.handleBridgeRequest(it) }
        controller.attachBridge(bridge)

        val txBase64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        val msgBase64 = Base64.getEncoder().encodeToString("Approve claim".toByteArray())

        val requests = listOf(
            """{"id":"sim-1","method":"connect","params":{}}""",
            """{"id":"sim-2","method":"signMessage","params":{"messageBase64":"$msgBase64"}}""",
            """{"id":"sim-3","method":"signIn","params":{"domain":"jup.ag","statement":"Sign in"}}""",
            """{"id":"sim-4","method":"signTransaction","params":{"transactionBase64":"$txBase64"}}""",
            """{"id":"sim-5","method":"signAndSendTransaction","params":{"transactionBase64":"$txBase64"}}""",
        )

        requests.forEach { payload ->
            bridge.postMessage(payload)
            val pending = controller.uiState.value.pendingRequest
            assertNotNull(pending)
            assertTrue(pending!!.simulationOnly)

            val result = controller.approvePendingRequest(host = null)
            assertTrue(result is BrowserApprovalResult.BlockedSimulationOnly)
            assertNull(controller.uiState.value.pendingRequest)
        }

        assertEquals(0, walletSigner.totalCalls)
        assertEquals(requests.size, host.dispatchedResponses.size)
    }

    @Test
    fun simulationOnlyPerRequestPolicyAndDemoHelperLockWallet() = runBlocking {
        val walletSigner = RecordingBrowserWalletSigner(connectedWallet = TEST_WALLET)
        val host = FakeWebViewHost(currentUrl = DEMO_URL)
        val controller = BrowserFirewallController(
            walletSigner = walletSigner,
            simulationOnlySession = false,
            simulationReasonPolicy = { req ->
                if (req.trustedHost.endsWith(".example")) "Simulated risk fixture" else null
            },
        )
        val bridge = BrowserFirewallBridge(host) { controller.handleBridgeRequest(it) }
        controller.attachBridge(bridge)

        controller.presentSimulatedRequest(
            PendingBrowserRequest.SignTransactionRequest(
                requestId = "hero-demo",
                method = BrowserRpcMethod.SIGN_AND_SEND_TRANSACTION,
                trustedOrigin = "https://jupiter-rewards.example",
                trustedHost = "jupiter-rewards.example",
                trustedUrl = "https://jupiter-rewards.example/approve",
                unsignedTransactions = listOf(byteArrayOf(9, 8, 7)),
                broadcastAndConfirm = true,
                isBatch = false,
                simulationOnly = false, // Must be forced true by presentSimulatedRequest
            ),
        )
        val pending = controller.uiState.value.pendingRequest
        assertNotNull(pending)
        assertTrue(pending!!.simulationOnly)

        val result = controller.approvePendingRequest(host = null)
        assertTrue(result is BrowserApprovalResult.BlockedSimulationOnly)
        assertEquals(0, walletSigner.totalCalls)
    }

    @Test
    fun controllerExecutesConnectSignMessageSignInAndTransactionsWhenApproved() = runBlocking {
        val walletSigner = RecordingBrowserWalletSigner(connectedWallet = TEST_WALLET)
        val host = FakeWebViewHost(currentUrl = DEMO_URL)
        val controller = BrowserFirewallController(walletSigner = walletSigner)
        val bridge = BrowserFirewallBridge(host) { controller.handleBridgeRequest(it) }
        controller.attachBridge(bridge)

        // 1. connect
        bridge.postMessage("""{"id":"c-1","method":"connect","params":{}}""")
        val connectOutcome = controller.approvePendingRequest(null)
        assertTrue(connectOutcome is BrowserApprovalResult.Approved)
        assertTrue("https://appassets.androidplatform.net" in controller.uiState.value.connectedOrigins)

        // 2. signMessage
        val msgB64 = Base64.getEncoder().encodeToString("Hello Gatolana".toByteArray())
        bridge.postMessage("""{"id":"m-1","method":"signMessage","params":{"messageBase64":"$msgB64"}}""")
        val msgOutcome = controller.approvePendingRequest(null)
        assertTrue(msgOutcome is BrowserApprovalResult.Approved)
        assertEquals(1, walletSigner.signMessageCalls)

        // 3. signIn
        bridge.postMessage("""{"id":"si-1","method":"signIn","params":{"statement":"Verify account"}}""")
        val signInOutcome = controller.approvePendingRequest(null)
        assertTrue(signInOutcome is BrowserApprovalResult.Approved)
        assertEquals(1, walletSigner.signInCalls)

        // 4. signAllTransactions
        val tx1 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        val tx2 = Base64.getEncoder().encodeToString(byteArrayOf(4, 5, 6))
        bridge.postMessage("""{"id":"txs-1","method":"signAllTransactions","params":{"transactionsBase64":["$tx1","$tx2"]}}""")
        val txsOutcome = controller.approvePendingRequest(null)
        assertTrue(txsOutcome is BrowserApprovalResult.Approved)
        assertEquals(1, walletSigner.signTransactionsCalls)

        // 5. signAndSendTransaction
        bridge.postMessage("""{"id":"send-1","method":"signAndSendTransaction","params":{"transactionBase64":"$tx1"}}""")
        val sendOutcome = controller.approvePendingRequest(null)
        assertTrue(sendOutcome is BrowserApprovalResult.Approved)
        assertEquals(1, walletSigner.signAndSendCalls)

        // 6. User rejection returns 4001 and skips wallet signer
        bridge.postMessage("""{"id":"rej-1","method":"signTransaction","params":{"transactionBase64":"$tx1"}}""")
        controller.rejectPendingRequest("Rejected in test")
        assertNull(controller.uiState.value.pendingRequest)
        assertEquals(1, walletSigner.signTransactionsCalls)

        val responses = host.dispatchedResponses.map { json.parseToJsonElement(it).jsonObject }
        assertEquals(6, responses.size)
        assertEquals(TEST_WALLET, responses[0]["result"]?.jsonObject?.get("publicKey")?.jsonPrimitive?.content)
        assertNotNull(responses[1]["result"]?.jsonObject?.get("signatureBase64")?.jsonPrimitive?.content)
        assertEquals(TEST_WALLET, responses[2]["result"]?.jsonObject?.get("address")?.jsonPrimitive?.content)
        assertEquals(2, responses[3]["result"]?.jsonObject?.get("signedTransactionsBase64")?.jsonArray?.size)
        assertEquals("5ConfirmedTestSignature", responses[4]["result"]?.jsonObject?.get("signature")?.jsonPrimitive?.content)
        assertEquals(BrowserFirewallBridge.ERROR_USER_REJECTED, responses[5]["error"]?.jsonObject?.get("code")?.jsonPrimitive?.int)
    }

    @Test
    fun seekerWalletManagerSignMessageAndSignInNormalizeSignaturesAndCancellations() = runBlocking {
        val messageBytes = "Gatolana test message".toByteArray()
        val expectedSig = ByteArray(64) { (it + 7).toByte() }
        // MWA 2.0 spec returns message || signature(64B)
        val mwaCombinedPayload = messageBytes + expectedSig

        val fakeBridge = TestWalletAdapterBridge(
            address = TEST_WALLET,
            signedMessageResponse = mwaCombinedPayload,
        )
        val manager = SeekerWalletManager(
            bridge = fakeBridge,
            rpcClient = SolanaRpcClient(
                transport = object : RpcHttpTransport {
                    override suspend fun postJson(url: String, body: String): RpcHttpResponse =
                        RpcHttpResponse(200, """{"jsonrpc":"2.0","id":1,"result":null}""")
                },
            ),
            proxyApiClient = ProxyApiClient(
                baseUrl = "https://gatolana-worker.hiehie3829.workers.dev",
                transport = object : ProxyHttpTransport {
                    override suspend fun request(
                        method: String,
                        url: String,
                        jsonBody: String?,
                        readTimeoutMs: Int,
                    ): ProxyHttpResponse = ProxyHttpResponse(200, "{}")
                },
            ),
        )

        assertTrue(manager.connect(host = null, cluster = SolanaCluster.DEVNET))

        val msgResult = manager.signMessage(host = null, messageBytes = messageBytes)
        assertTrue(msgResult.succeeded)
        assertFalse(msgResult.cancelled)
        assertArrayEquals(expectedSig, msgResult.signatureBytes)
        assertEquals(TEST_WALLET, msgResult.signerAddress)
        assertFalse(msgResult.signatureBase58.isNullOrBlank())

        val signInResult = manager.signIn(
            host = null,
            payload = SeekerSignInPayload(domain = "appassets.androidplatform.net", statement = "Demo"),
        )
        assertTrue(signInResult.succeeded)
        assertEquals(TEST_WALLET, signInResult.address)
        assertArrayEquals(expectedSig, signInResult.signatureBytes)

        // Cancellation handling
        fakeBridge.throwOnSignMessage = SeekerConnectException(SeekerConnectException.Code.CANCELLED, "User cancelled")
        val cancelledResult = manager.signMessage(host = null, messageBytes = messageBytes)
        assertFalse(cancelledResult.succeeded)
        assertTrue(cancelledResult.cancelled)
    }

    private class FakeWebViewHost(
        var currentUrl: String?,
    ) : BrowserWebViewHost {
        val dispatchedResponses = ArrayList<String>()

        override fun readCurrentUrlOnMainThread(onResult: (String?) -> Unit) {
            onResult(currentUrl)
        }

        override fun dispatchResponseOnMainThread(responseJson: String) {
            dispatchedResponses.add(responseJson)
        }
    }

    private class RecordingBrowserWalletSigner(
        private var connectedWallet: String?,
        private var cluster: SolanaCluster = SolanaCluster.DEVNET,
        private val signAndSendFailureMessage: String? = null,
    ) : BrowserWalletSigner {
        var connectCalls = 0
        var disconnectCalls = 0
        var signMessageCalls = 0
        var signInCalls = 0
        var signTransactionsCalls = 0
        var signAndSendCalls = 0

        val totalCalls: Int
            get() = connectCalls + disconnectCalls + signMessageCalls + signInCalls + signTransactionsCalls + signAndSendCalls

        override fun connectedAddress(): String? = connectedWallet
        override fun activeCluster(): SolanaCluster = cluster

        override suspend fun connect(host: ComponentActivity?, cluster: SolanaCluster): String? {
            connectCalls++
            return connectedWallet
        }

        override suspend fun disconnect() {
            disconnectCalls++
            connectedWallet = null
        }

        override suspend fun signMessage(
            host: ComponentActivity?,
            messageBytes: ByteArray,
            cluster: SolanaCluster,
        ): MessageSignOutcome {
            signMessageCalls++
            val sig = ByteArray(64) { 42 }
            return MessageSignOutcome(
                succeeded = true,
                signatureBytes = sig,
                signatureBase58 = "MockMessageSig58",
                signerAddress = connectedWallet,
                message = "Signed",
            )
        }

        override suspend fun signIn(
            host: ComponentActivity?,
            payload: SeekerSignInPayload,
            cluster: SolanaCluster,
        ): SignInOutcome {
            signInCalls++
            val sig = ByteArray(64) { 21 }
            return SignInOutcome(
                succeeded = true,
                address = connectedWallet,
                publicKeyBytes = ByteArray(32) { 1 },
                signedMessageBytes = "SIWS".toByteArray(),
                signatureBytes = sig,
                signatureBase58 = "MockSignInSig58",
                message = "Signed in",
            )
        }

        override suspend fun signTransactions(
            host: ComponentActivity?,
            unsignedTransactions: List<ByteArray>,
            cluster: SolanaCluster,
        ): SignedTransactionsOutcome {
            signTransactionsCalls++
            return SignedTransactionsOutcome(
                succeeded = true,
                signedTransactions = unsignedTransactions,
                message = "Signed ${unsignedTransactions.size} tx(s)",
            )
        }

        override suspend fun signAndSendTransaction(
            host: ComponentActivity?,
            unsignedTxBytes: ByteArray,
            cluster: SolanaCluster,
        ): SigningOutcome {
            signAndSendCalls++
            val failure = signAndSendFailureMessage
            if (failure != null) {
                return SigningOutcome(
                    submissionState = SubmissionState.FAILED,
                    signature = null,
                    confirmedSlot = null,
                    message = failure,
                )
            }
            return SigningOutcome(
                submissionState = SubmissionState.CONFIRMED,
                signature = "5ConfirmedTestSignature",
                confirmedSlot = 123456L,
                message = "Confirmed",
            )
        }
    }

    private class TestWalletAdapterBridge(
        private val address: String,
        private val signedMessageResponse: ByteArray,
    ) : WalletAdapterBridge {
        private var stored: StoredAuthorization? = null
        var throwOnSignMessage: SeekerConnectException? = null

        override fun walletAvailability(cluster: SolanaCluster): WalletAvailability = WalletAvailability.OTHER
        override suspend fun restore(cluster: SolanaCluster): StoredAuthorization? = stored

        override suspend fun connect(host: ComponentActivity?, cluster: SolanaCluster): StoredAuthorization {
            val auth = StoredAuthorization(
                accounts = listOf(SeekerAccount(address = address, publicKey = ByteArray(32) { 1 }, label = "FakeWallet")),
                authToken = "auth-token",
                walletUriBase = null,
                chain = "solana:devnet",
                capabilities = SeekerWalletCapabilities(supportsSignAndSendTransactions = true),
            )
            stored = auth
            return auth
        }

        override suspend fun disconnect(cluster: SolanaCluster) {
            stored = null
        }

        override suspend fun signAndSendTransaction(
            host: ComponentActivity?,
            cluster: SolanaCluster,
            unsignedTxBytes: ByteArray,
        ): ByteArray = ByteArray(64) { 1 }

        override suspend fun signTransaction(
            host: ComponentActivity?,
            cluster: SolanaCluster,
            unsignedTxBytes: ByteArray,
        ): ByteArray = unsignedTxBytes

        override suspend fun signMessage(
            host: ComponentActivity?,
            cluster: SolanaCluster,
            address: String,
            messageBytes: ByteArray,
        ): ByteArray {
            throwOnSignMessage?.let { throw it }
            return signedMessageResponse
        }

        override suspend fun signIn(
            host: ComponentActivity?,
            cluster: SolanaCluster,
            payload: SeekerSignInPayload,
        ): SeekerSignInResult {
            val sig = ByteArray(64) { (it + 7).toByte() }
            return SeekerSignInResult(
                address = address,
                publicKey = ByteArray(32) { 1 },
                signedMessage = "SIWS message".toByteArray(),
                signature = sig,
            )
        }
    }
}
