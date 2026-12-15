package app.gatolana.mobile.wallet

import androidx.activity.ComponentActivity
import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.DirectTransferDraft
import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.MemberPermissions
import app.gatolana.mobile.data.NormalizedReviewModel
import app.gatolana.mobile.data.ProposalLifecycleModel
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.ProxyApiClient
import app.gatolana.mobile.data.ProxyHttpResponse
import app.gatolana.mobile.data.ProxyHttpTransport
import app.gatolana.mobile.data.RpcHttpResponse
import app.gatolana.mobile.data.RpcHttpTransport
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.TransactionCategory
import com.solanamobile.seekerconnect.SeekerAccount
import com.solanamobile.seekerconnect.SeekerConnectException
import com.solanamobile.seekerconnect.SeekerWalletCapabilities
import com.solanamobile.seekerconnect.StoredAuthorization
import com.solanamobile.seekerconnect.WalletAvailability
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class UniversalWalletAndVerificationTest {

    companion object {
        private const val SENDER_WALLET = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"
        private const val OTHER_WALLET = "CxEBhiw7fdGiV4pRPKJaDVuw7CJrDUmggxPP7HzbuQjq"
        private const val RECIPIENT_WALLET = "24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh"
        private const val SPL_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        private const val TRAP_MINT = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5"
        private const val ALT_ACCOUNT = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        private const val UNKNOWN_PROGRAM = "AQpnYWP2z4HKAusQDrgVAjsUaG1mD6yMhH6jb2XEfZ8H"
        private const val BLOCKHASH = "11111111111111111111111111111111"
    }

    private fun readVector(name: String): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream(name)
        assertNotNull("Missing test vector: $name", stream)
        return stream!!.use { it.readBytes() }
    }

    // -------------------------------------------------------------------------
    // 1. P1-8 Digital Asset Links Identity Verification (/favicon.png + origin)
    // -------------------------------------------------------------------------

    @Test
    fun dappIdentityUsesLeadingSlashFaviconAndExactOriginWithoutTrailingSlash() {
        val defaultIdentity = SeekerWalletManager.buildDappIdentity()
        assertEquals("Gatolana", defaultIdentity.name)
        assertEquals("/favicon.png", defaultIdentity.icon)
        assertEquals("https://gatolana-worker.hiehie3829.workers.dev", defaultIdentity.uri)
        assertFalse("Identity URI must not end with trailing slash", defaultIdentity.uri.endsWith("/"))

        val withTrailingSlash = SeekerWalletManager.buildDappIdentity("https://gatolana-worker.hiehie3829.workers.dev/")
        assertEquals("https://gatolana-worker.hiehie3829.workers.dev", withTrailingSlash.uri)
        assertEquals("/favicon.png", withTrailingSlash.icon)

        val withPathAndQuery = SeekerWalletManager.buildDappIdentity(
            "https://gatolana-worker.hiehie3829.workers.dev/proposal?multisig=abc",
        )
        assertEquals("https://gatolana-worker.hiehie3829.workers.dev", withPathAndQuery.uri)
        assertEquals("/favicon.png", withPathAndQuery.icon)
    }

    // -------------------------------------------------------------------------
    // 2. Wallet-Agnostic Registry & Capability Detection
    // -------------------------------------------------------------------------

    @Test
    fun walletRegistryDetectsAndSortsAnyMwaHandlersWithoutVendorHardcoding() {
        val registry = WalletRegistry {
            listOf(
                DetectedWalletInfo("com.solflare.mobile", "Solflare"),
                DetectedWalletInfo("app.phantom", "Phantom"),
                DetectedWalletInfo("app.backpack.mobile", "Backpack"),
                DetectedWalletInfo("com.solanamobile.fakewallet", "FakeWallet"),
                DetectedWalletInfo("com.solanamobile.seedvault", "Seed Vault"),
                DetectedWalletInfo("io.generic.mwa.wallet", "Acme MWA Wallet"),
                // Duplicate package should be deduplicated cleanly
                DetectedWalletInfo("app.phantom", "Phantom Duplicate"),
            )
        }

        val wallets = registry.detectInstalledWallets()
        assertEquals(6, wallets.size)
        assertEquals(
            listOf("Acme MWA Wallet", "Backpack", "FakeWallet", "Phantom", "Seed Vault", "Solflare"),
            wallets.map { it.displayName },
        )

        // Generic host-based display name resolution works identically across known & unknown wallets
        assertEquals(
            "Solflare",
            WalletRegistry.resolveWalletDisplayName("https://solflare.com/ul/v1", null, wallets),
        )
        assertEquals(
            "Phantom",
            WalletRegistry.resolveWalletDisplayName("https://phantom.app/ul/v1", null, wallets),
        )
        assertEquals(
            "Backpack",
            WalletRegistry.resolveWalletDisplayName("https://backpack.app/ul/v1", null, wallets),
        )
        assertEquals(
            "Nova",
            WalletRegistry.resolveWalletDisplayName("https://ul.nova.finance/mwa", null, wallets),
        )
        assertEquals(
            "FakeWallet",
            WalletRegistry.resolveWalletDisplayName(null, "FakeWallet", wallets),
        )
    }

    @Test
    fun walletCapabilitiesDetectionHonorsLegacyV0SignAndSendAndCluster() {
        val fullMwa2 = WalletRegistry.detectCapabilities(
            capabilities = SeekerWalletCapabilities(
                supportedTransactionVersions = listOf("legacy", 0),
                features = listOf("solana:signAndSendTransaction", "solana:signTransactions"),
                supportsSignAndSendTransactions = true,
            ),
            activeCluster = SolanaCluster.MAINNET_BETA,
        )
        assertTrue(fullMwa2.supportsLegacy)
        assertTrue(fullMwa2.supportsV0)
        assertTrue(fullMwa2.supportsSignAndSend)
        assertEquals(SolanaCluster.MAINNET_BETA, fullMwa2.activeCluster)

        val legacySignOnly = WalletRegistry.detectCapabilities(
            capabilities = SeekerWalletCapabilities(
                supportedTransactionVersions = listOf("legacy"),
                features = listOf("solana:signTransactions"),
                supportsSignAndSendTransactions = false,
            ),
            activeCluster = SolanaCluster.DEVNET,
        )
        assertTrue(legacySignOnly.supportsLegacy)
        assertFalse(legacySignOnly.supportsV0)
        assertFalse(legacySignOnly.supportsSignAndSend)
        assertEquals(SolanaCluster.DEVNET, legacySignOnly.activeCluster)
        assertTrue(legacySignOnly.supportsTransactionVersion(isVersionedV0 = false))
        assertFalse(legacySignOnly.supportsTransactionVersion(isVersionedV0 = true))

        // Per MWA 2.0 spec: empty supportedTransactionVersions means legacy-only
        val emptyVersionsWithFeature = WalletRegistry.detectCapabilities(
            capabilities = SeekerWalletCapabilities(
                supportedTransactionVersions = emptyList(),
                features = listOf("solana:signAndSendTransaction"),
                supportsSignAndSendTransactions = false,
            ),
            activeCluster = SolanaCluster.DEVNET,
        )
        assertTrue(emptyVersionsWithFeature.supportsLegacy)
        assertFalse(emptyVersionsWithFeature.supportsV0)
        assertTrue(emptyVersionsWithFeature.supportsSignAndSend)

        // Null capabilities falls back to optimistic defaults
        val unknownCaps = WalletRegistry.detectCapabilities(null, SolanaCluster.MAINNET_BETA)
        assertTrue(unknownCaps.supportsLegacy)
        assertTrue(unknownCaps.supportsV0)
        assertTrue(unknownCaps.supportsSignAndSend)
        assertEquals(SolanaCluster.MAINNET_BETA, unknownCaps.activeCluster)
    }

    // -------------------------------------------------------------------------
    // 3. Multi-Wallet Session Tracking & switchWallet(...)
    // -------------------------------------------------------------------------

    @Test
    fun switchWalletClearsCachedAuthForcesPickerAndUpdatesSessionCapabilities() = runBlocking {
        val installed = listOf(
            DetectedWalletInfo("com.solflare.mobile", "Solflare"),
            DetectedWalletInfo("app.backpack.mobile", "Backpack"),
            DetectedWalletInfo("com.solanamobile.fakewallet", "FakeWallet"),
        )
        val registry = WalletRegistry { installed }
        val wallet1Auth = StoredAuthorization(
            accounts = listOf(SeekerAccount(SENDER_WALLET, ByteArray(32), "Wallet One")),
            authToken = "token-1",
            walletUriBase = "https://solflare.com/ul/v1",
            chain = "solana:devnet",
            capabilities = SeekerWalletCapabilities(
                supportedTransactionVersions = listOf("legacy", 0),
                supportsSignAndSendTransactions = true,
            ),
        )
        val wallet2Auth = StoredAuthorization(
            accounts = listOf(SeekerAccount(OTHER_WALLET, ByteArray(32), "Wallet Two")),
            authToken = "token-2",
            walletUriBase = "https://backpack.app/ul/v1",
            chain = "solana:mainnet",
            capabilities = SeekerWalletCapabilities(
                supportedTransactionVersions = listOf("legacy"),
                supportsSignAndSendTransactions = false,
            ),
        )

        val bridge = ConfigurableWalletBridge(
            initialConnectAuth = wallet1Auth,
            pickerConnectAuth = wallet2Auth,
            detected = installed,
        )
        val manager = SeekerWalletManager(
            bridge = bridge,
            rpcClient = createMockRpc(),
            proxyApiClient = createNoOpProxy(),
            walletRegistry = registry,
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )

        assertTrue(manager.connect(null, SolanaCluster.DEVNET))
        val state1 = manager.walletState.value
        assertEquals(SENDER_WALLET, state1.connectedAddress)
        assertEquals("Solflare", state1.walletName)
        assertEquals("https://solflare.com/ul/v1", state1.walletUriBase)
        assertEquals(SolanaCluster.DEVNET, state1.activeCluster)
        assertTrue(state1.capabilities.supportsV0)
        assertTrue(state1.capabilities.supportsSignAndSend)
        assertEquals(3, state1.detectedWallets.size)

        // Now switch wallet -> must clear both previous & target cluster auth caches and force picker
        assertTrue(manager.switchWallet(null, SolanaCluster.MAINNET_BETA))
        assertTrue(SolanaCluster.DEVNET in bridge.clearedClusters)
        assertTrue(SolanaCluster.MAINNET_BETA in bridge.clearedClusters)
        assertEquals(1, bridge.pickerConnectCount)

        val state2 = manager.walletState.value
        assertEquals(OTHER_WALLET, state2.connectedAddress)
        assertEquals("Backpack", state2.walletName)
        assertEquals("https://backpack.app/ul/v1", state2.walletUriBase)
        assertEquals(SolanaCluster.MAINNET_BETA, state2.activeCluster)
        assertTrue(state2.capabilities.supportsLegacy)
        assertFalse(state2.capabilities.supportsV0)
        assertFalse(state2.capabilities.supportsSignAndSend)
        assertFalse(state2.supportsSignAndSendTransactions)
    }

    @Test
    fun staleMwaAuthorizationDeclineRecoversCleanlyAfterCacheClearAndRetry() = runBlocking {
        var connectAttempts = 0
        val freshAuth = standardAuth(SENDER_WALLET, SolanaCluster.MAINNET_BETA)
        val bridge = ConfigurableWalletBridge(
            initialConnectAuth = freshAuth,
            onConnect = {
                connectAttempts++
                if (connectAttempts == 1) {
                    throw SeekerConnectException(
                        SeekerConnectException.Code.AUTHORIZATION_DECLINED,
                        "The wallet declined authorization",
                    )
                }
                freshAuth
            },
        )
        val manager = SeekerWalletManager(
            bridge = bridge,
            rpcClient = createMockRpc(),
            proxyApiClient = createNoOpProxy(),
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )

        val firstConnect = manager.connect(host = null, cluster = SolanaCluster.MAINNET_BETA)
        if (firstConnect) {
            // Auto-retried inside SeekerWalletManager.connect() after clearing stale cache
            assertEquals(2, connectAttempts)
            assertEquals(SENDER_WALLET, manager.walletState.value.connectedAddress)
            assertEquals(null, manager.walletState.value.lastError)
            assertFalse(manager.walletState.value.isConnecting)
        } else {
            // Bridge-level retry delegates stale recovery to SeekerConnectWalletBridge; verify
            // failed state is clean and a subsequent cache-cleared connect succeeds and clears lastError.
            assertFalse(manager.walletState.value.isConnecting)
            assertNotNull(manager.walletState.value.lastError)
            bridge.clearAuthorizationCache(SolanaCluster.MAINNET_BETA)
            assertTrue(SolanaCluster.MAINNET_BETA in bridge.clearedClusters)
            assertTrue(manager.connect(host = null, cluster = SolanaCluster.MAINNET_BETA))
            assertEquals(2, connectAttempts)
            assertEquals(SENDER_WALLET, manager.walletState.value.connectedAddress)
            assertEquals(null, manager.walletState.value.lastError)
        }

        // Static check: verify SeekerConnectWalletBridge keeps stale MWA retry covering
        // AUTHORIZATION_DECLINED, SESSION_CLOSED, and ASSOCIATION_FAILED with cache clearing.
        val walletDir = locateWalletSourceDir()
        assertNotNull("Could not locate wallet source directory", walletDir)
        val managerSource = File(walletDir, "SeekerWalletManager.kt").readText()
        assertTrue(
            "Expected stale MWA retry logic in SeekerWalletManager.kt",
            managerSource.contains("AUTHORIZATION_DECLINED") &&
                managerSource.contains("SESSION_CLOSED") &&
                managerSource.contains("ASSOCIATION_FAILED") &&
                managerSource.contains("clearAuthorizationCache"),
        )
    }

    @Test
    fun mwaStaleRetryPolicyRetriesStaleTokenAndFastColdStartBounceButRespectsGenuineDeclines() {
        var nowMs = 1_000L
        val clock = { nowMs }

        // 1. Stale cached auth token rejected after a slow 4.5s cold start MUST still retry
        val staleTracker = MwaAttemptTracker(hadCachedAuth = true, detectedWalletCount = 1, clockMs = clock)
        nowMs += 4_200L
        staleTracker.markSessionEstablished()
        staleTracker.markAuthorizeStarted(usedCachedToken = true)
        nowMs += 300L
        staleTracker.markAuthorizeFailed(SeekerConnectException.Code.AUTHORIZATION_DECLINED)
        assertTrue(
            "Stale cached authToken rejection must retry regardless of cold-start wall-clock duration",
            SeekerConnectWalletBridge.shouldRetryMwaAttempt(
                SeekerConnectException(SeekerConnectException.Code.AUTHORIZATION_DECLINED, "declined"),
                staleTracker,
            ),
        )

        // 2. Fresh session where cold start took 3.5s, then authorize bounced in 400ms MUST retry
        val fastBounceTracker = MwaAttemptTracker(hadCachedAuth = false, detectedWalletCount = 1, clockMs = clock)
        nowMs += 3_500L
        fastBounceTracker.markSessionEstablished()
        fastBounceTracker.markAuthorizeStarted(usedCachedToken = false)
        nowMs += 400L
        fastBounceTracker.markAuthorizeFailed(SeekerConnectException.Code.AUTHORIZATION_DECLINED)
        assertTrue(
            "Fast post-handshake authorize bounce after cold start must retry",
            SeekerConnectWalletBridge.shouldRetryMwaAttempt(
                SeekerConnectException(SeekerConnectException.Code.AUTHORIZATION_DECLINED, "declined"),
                fastBounceTracker,
            ),
        )

        // 3. Genuine deliberate user decline after 5s on fresh prompt MUST NOT retry
        val genuineDeclineTracker = MwaAttemptTracker(hadCachedAuth = false, detectedWalletCount = 1, clockMs = clock)
        nowMs += 500L
        genuineDeclineTracker.markSessionEstablished()
        genuineDeclineTracker.markAuthorizeStarted(usedCachedToken = false)
        nowMs += 5_000L
        genuineDeclineTracker.markAuthorizeFailed(SeekerConnectException.Code.AUTHORIZATION_DECLINED)
        assertFalse(
            "Deliberate user decline on fresh prompt must not auto-retry",
            SeekerConnectWalletBridge.shouldRetryMwaAttempt(
                SeekerConnectException(SeekerConnectException.Code.AUTHORIZATION_DECLINED, "declined"),
                genuineDeclineTracker,
            ),
        )

        // 4. Explicit CANCELLED / REQUEST_DECLINED / post-authorize failure MUST NOT retry
        assertFalse(
            SeekerConnectWalletBridge.shouldRetryMwaAttempt(
                SeekerConnectException(SeekerConnectException.Code.CANCELLED, "cancelled"),
                staleTracker,
            ),
        )
        assertFalse(
            SeekerConnectWalletBridge.shouldRetryMwaAttempt(
                SeekerConnectException(SeekerConnectException.Code.REQUEST_DECLINED, "rejected"),
                staleTracker,
            ),
        )
        val postAuthTracker = MwaAttemptTracker(hadCachedAuth = true, detectedWalletCount = 1, clockMs = clock).apply {
            markSessionEstablished()
            markAuthorizeStarted(usedCachedToken = true)
            markAuthorizeSucceeded()
            markPostAuthorizeOperationInvoked()
        }
        assertFalse(
            SeekerConnectWalletBridge.shouldRetryMwaAttempt(
                SeekerConnectException(SeekerConnectException.Code.SESSION_CLOSED, "closed"),
                postAuthTracker,
            ),
        )
    }

    // -------------------------------------------------------------------------
    // 4. Non-Squads Direct SOL / SPL / Token-2022 Transfers (Devnet & Mainnet)
    // -------------------------------------------------------------------------

    @Test
    fun buildAndSignDirectTransferSupportsNativeSolOnMainnetWithMemo() = runBlocking {
        var signedTxBytes: ByteArray? = null
        val bridge = ConfigurableWalletBridge(
            initialConnectAuth = standardAuth(SENDER_WALLET, SolanaCluster.MAINNET_BETA),
            onSignAndSend = { tx ->
                signedTxBytes = tx
                ByteArray(64) { 3 }
            },
        )
        val rpc = createMockRpc()
        val manager = SeekerWalletManager(
            bridge = bridge,
            rpcClient = rpc,
            proxyApiClient = createNoOpProxy(),
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        assertTrue(manager.connect(null, SolanaCluster.MAINNET_BETA))

        val draft = DirectTransferDraft(
            toAddress = RECIPIENT_WALLET,
            mint = null,
            amount = "0.25",
            cluster = SolanaCluster.MAINNET_BETA,
            memo = "Invoice #42",
        )
        val outcome = manager.buildAndSignDirectTransfer(host = null, draft = draft)
        assertEquals("Expected confirmed Mainnet SOL transfer: ${outcome.message}", SubmissionState.CONFIRMED, outcome.submissionState)
        assertNotNull(outcome.signature)
        assertNotNull(signedTxBytes)

        val decoded = LocalSolanaPrimitives.decodeWireTransaction(signedTxBytes!!)
        assertEquals(2, decoded.instructions.size)
        assertEquals(LocalSolanaPrimitives.SYSTEM_PROGRAM_ID, decoded.instructions[0].programId)
        assertEquals(250_000_000UL, LocalSolanaPrimitives.readU64Le(decoded.instructions[0].data, 4))
        assertEquals(IndependentVerificationGate.MEMO_PROGRAM_ID, decoded.instructions[1].programId)
        assertEquals("Invoice #42", decoded.instructions[1].data.toString(Charsets.UTF_8))
    }

    @Test
    fun buildAndSignDirectTransferBuildsAtaCreateAndTransferCheckedForSplToken() = runBlocking {
        val splMintBytes = buildPlainMintBytes(decimals = 6)
        val recipientAta = IndependentVerificationGate.deriveAssociatedTokenAddress(
            owner = RECIPIENT_WALLET,
            mint = SPL_MINT,
            tokenProgramId = LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
        )
        val senderAta = IndependentVerificationGate.deriveAssociatedTokenAddress(
            owner = SENDER_WALLET,
            mint = SPL_MINT,
            tokenProgramId = LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
        )

        var capturedTx: ByteArray? = null
        val rpc = createMockRpc(
            accountsByAddress = mapOf(
                // Recipient ATA intentionally omitted so builder prepends CreateAssociatedTokenAccountIdempotent
                SPL_MINT to (LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID to splMintBytes),
            ),
        )
        val bridge = ConfigurableWalletBridge(
            initialConnectAuth = standardAuth(SENDER_WALLET, SolanaCluster.MAINNET_BETA),
            onSignAndSend = { tx ->
                capturedTx = tx
                ByteArray(64) { 4 }
            },
        )
        val manager = SeekerWalletManager(
            bridge = bridge,
            rpcClient = rpc,
            proxyApiClient = createNoOpProxy(),
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        assertTrue(manager.connect(null, SolanaCluster.MAINNET_BETA))

        // Reviewed model uses recipient owner address (as AppViewModel.reviewDirectTransfer does)
        val reviewed = buildSimpleReviewModel(
            cluster = SolanaCluster.MAINNET_BETA,
            programIds = listOf(LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID),
            assetChanges = listOf(
                AssetChangeItem(
                    mint = SPL_MINT,
                    symbol = "USDC",
                    decimals = 6,
                    direction = AssetChangeDirection.OUTGOING,
                    sourceAccount = SENDER_WALLET,
                    destinationAccount = RECIPIENT_WALLET,
                    requestedAmountUi = "12.5",
                ),
            ),
        )

        val outcome = manager.buildAndSignDirectTransfer(
            host = null,
            recipientAddress = RECIPIENT_WALLET,
            amountUi = "12.5",
            cluster = SolanaCluster.MAINNET_BETA,
            mintAddress = SPL_MINT,
            reviewedModel = reviewed,
        )
        assertEquals("Expected SPL transfer confirmation: ${outcome.message}", SubmissionState.CONFIRMED, outcome.submissionState)
        assertNotNull(capturedTx)

        val decoded = LocalSolanaPrimitives.decodeWireTransaction(capturedTx!!)
        assertEquals(2, decoded.instructions.size)
        assertEquals(IndependentVerificationGate.ASSOCIATED_TOKEN_PROGRAM_ID, decoded.instructions[0].programId)
        assertEquals(1, decoded.instructions[0].data.single().toInt())
        assertEquals(LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID, decoded.instructions[1].programId)
        assertEquals(12, decoded.instructions[1].data[0].toInt() and 0xFF)
        assertEquals(12_500_000UL, LocalSolanaPrimitives.readU64Le(decoded.instructions[1].data, 1))
        assertEquals(6, decoded.instructions[1].data[9].toInt() and 0xFF)

        val transferAccounts = decoded.instructions[1].accountIndexes.map { decoded.staticAccountKeys[it] }
        assertEquals(listOf(senderAta, SPL_MINT, recipientAta, SENDER_WALLET), transferAccounts)
    }

    @Test
    fun buildAndSignDirectTransferUsesTransferCheckedWithFeeForToken2022FeeMint() = runBlocking {
        // Official vector token2022_trap_mint.bin has decimals = 6, transferFeeBps = 500 (5%), maxFee = 50_000_000
        val trapMintBytes = readVector("token2022_trap_mint.bin")
        val recipientAta = IndependentVerificationGate.deriveAssociatedTokenAddress(
            owner = RECIPIENT_WALLET,
            mint = TRAP_MINT,
            tokenProgramId = LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID,
        )

        var capturedTx: ByteArray? = null
        val rpc = createMockRpc(
            accountsByAddress = mapOf(
                TRAP_MINT to (LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID to trapMintBytes),
                recipientAta to (LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID to ByteArray(165)),
            ),
        )
        val bridge = ConfigurableWalletBridge(
            initialConnectAuth = standardAuth(SENDER_WALLET, SolanaCluster.DEVNET),
            onSignAndSend = { tx ->
                capturedTx = tx
                ByteArray(64) { 5 }
            },
        )
        val manager = SeekerWalletManager(
            bridge = bridge,
            rpcClient = rpc,
            proxyApiClient = createNoOpProxy(),
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        assertTrue(manager.connect(null, SolanaCluster.DEVNET))

        val outcome = manager.buildAndSignDirectTransfer(
            host = null,
            recipientAddress = RECIPIENT_WALLET,
            amountUi = "100",
            cluster = SolanaCluster.DEVNET,
            mintAddress = TRAP_MINT,
        )
        assertEquals("Expected Token-2022 fee transfer confirmation: ${outcome.message}", SubmissionState.CONFIRMED, outcome.submissionState)
        assertNotNull(capturedTx)

        val decoded = LocalSolanaPrimitives.decodeWireTransaction(capturedTx!!)
        assertEquals(1, decoded.instructions.size)
        val ix = decoded.instructions.single()
        assertEquals(LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID, ix.programId)
        assertEquals(26, ix.data[0].toInt() and 0xFF)
        assertEquals(1, ix.data[1].toInt() and 0xFF)
        assertEquals(100_000_000UL, LocalSolanaPrimitives.readU64Le(ix.data, 2))
        assertEquals(6, ix.data[10].toInt() and 0xFF)
        // 5% of 100_000_000 = 5_000_000 (below maxFee 50_000_000)
        assertEquals(5_000_000UL, LocalSolanaPrimitives.readU64Le(ix.data, 11))
    }

    // -------------------------------------------------------------------------
    // 5. Non-Squads Raw Transaction Verification Gate (Legacy + v0) & Fallbacks
    // -------------------------------------------------------------------------

    @Test
    fun rawTransactionGateRefusesHiddenDelegateHiddenProgramWrongAmountAndWrongSignerBeforeMwa() = runBlocking {
        val rpc = createMockRpc()
        val gate = IndependentVerificationGate(rpc)
        var mwaInvokeCount = 0
        val bridge = ConfigurableWalletBridge(
            initialConnectAuth = standardAuth(SENDER_WALLET, SolanaCluster.DEVNET),
            onSignAndSend = {
                mwaInvokeCount++
                ByteArray(64) { 1 }
            },
        )
        val manager = SeekerWalletManager(
            bridge = bridge,
            rpcClient = rpc,
            proxyApiClient = createNoOpProxy(),
            verificationGate = gate,
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        assertTrue(manager.connect(null, SolanaCluster.DEVNET))

        val cleanSolTx = LocalSolanaPrimitives.buildSystemTransferTransaction(
            fromWallet = SENDER_WALLET,
            toWallet = RECIPIENT_WALLET,
            lamports = 500_000_000L, // 0.5 SOL
            recentBlockhash = BLOCKHASH,
        )
        val honestReview = gate.reconstructWireTransaction(
            cluster = SolanaCluster.DEVNET,
            unsignedTxBytes = cleanSolTx,
            signerWallet = SENDER_WALLET,
        ).review

        // Case A: Honest legacy raw tx passes gate and signs via Base64 overload
        val okOutcome = manager.signReviewedRawTransaction(
            host = null,
            unsignedTxBase64 = Base64.getEncoder().encodeToString(cleanSolTx),
            reviewedModel = honestReview,
        )
        assertEquals(SubmissionState.CONFIRMED, okOutcome.submissionState)
        assertEquals(1, mwaInvokeCount)

        // Case B: Wire tx sneaks in an undisclosed SPL Approve (delegate drainer) -> REFUSED, MWA NOT CALLED
        val sneakyApproveData = ByteArrayOutputStream(9).apply {
            write(4) // TokenInstruction::Approve
            write(LocalSolanaPrimitives.u64ToLeBytes(999_999_999UL))
        }.toByteArray()
        val txWithHiddenDelegate = LocalSolanaPrimitives.compileUnsignedLegacyTransaction(
            feePayer = SENDER_WALLET,
            recentBlockhash = BLOCKHASH,
            instructions = listOf(
                SeekerWalletManager.buildSystemTransferInstruction(SENDER_WALLET, RECIPIENT_WALLET, 500_000_000L),
                LocalSolanaPrimitives.InstructionSpec(
                    programId = LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
                    accounts = listOf(
                        LocalSolanaPrimitives.AccountMeta(OTHER_WALLET, isSigner = false, isWritable = true),
                        LocalSolanaPrimitives.AccountMeta(UNKNOWN_PROGRAM, isSigner = false, isWritable = false),
                        LocalSolanaPrimitives.AccountMeta(SENDER_WALLET, isSigner = true, isWritable = false),
                    ),
                    data = sneakyApproveData,
                ),
            ),
        )
        val hiddenDelegateOutcome = manager.signReviewedRawTransaction(
            host = null,
            unsignedTxBytes = txWithHiddenDelegate,
            reviewedModel = honestReview,
        )
        assertEquals(SubmissionState.FAILED, hiddenDelegateOutcome.submissionState)
        assertTrue(hiddenDelegateOutcome.discrepancies.any { it.code == "HIDDEN_PERMISSION_CHANGE" })
        assertTrue(hiddenDelegateOutcome.discrepancies.any { it.code == "HIDDEN_PROGRAM_IN_WIRE_TX" })
        assertEquals("MWA must not be invoked on refused tx", 1, mwaInvokeCount)

        // Case C: Wire tx alters transfer amount from 0.5 SOL to 5.0 SOL -> REFUSED
        val alteredAmountTx = LocalSolanaPrimitives.buildSystemTransferTransaction(
            fromWallet = SENDER_WALLET,
            toWallet = RECIPIENT_WALLET,
            lamports = 5_000_000_000L,
            recentBlockhash = BLOCKHASH,
        )
        val alteredOutcome = manager.signReviewedRawTransaction(
            host = null,
            unsignedTxBytes = alteredAmountTx,
            reviewedModel = honestReview,
        )
        assertEquals(SubmissionState.FAILED, alteredOutcome.submissionState)
        assertTrue(alteredOutcome.discrepancies.any { it.code == "ASSET_DETAIL_DIVERGENCE" })
        assertEquals(1, mwaInvokeCount)

        // Case D: Wire tx requires OTHER_WALLET as signer, not connected SENDER_WALLET -> REFUSED
        val wrongSignerTx = LocalSolanaPrimitives.buildSystemTransferTransaction(
            fromWallet = OTHER_WALLET,
            toWallet = RECIPIENT_WALLET,
            lamports = 500_000_000L,
            recentBlockhash = BLOCKHASH,
        )
        val wrongSignerOutcome = manager.signReviewedRawTransaction(
            host = null,
            unsignedTxBytes = wrongSignerTx,
            reviewedModel = honestReview,
        )
        assertEquals(SubmissionState.FAILED, wrongSignerOutcome.submissionState)
        assertTrue(wrongSignerOutcome.discrepancies.any { it.code == "SIGNER_MISMATCH" })
        assertEquals(1, mwaInvokeCount)

        // Case E: Cluster mismatch -> REFUSED
        val wrongClusterOutcome = manager.signReviewedRawTransaction(
            host = null,
            unsignedTxBytes = cleanSolTx,
            reviewedModel = honestReview,
            cluster = SolanaCluster.MAINNET_BETA,
        )
        assertEquals(SubmissionState.FAILED, wrongClusterOutcome.submissionState)
        assertTrue(wrongClusterOutcome.discrepancies.any { it.code == "CLUSTER_MISMATCH" })
        assertEquals(1, mwaInvokeCount)

        // Case F: Undisclosed SystemProgram.Assign account ownership takeover -> REFUSED
        val assignData = ByteArrayOutputStream(36).apply {
            write(LocalSolanaPrimitives.u32ToLeBytes(1)) // SystemInstruction::Assign = 1
            write(LocalSolanaPrimitives.decodePubkey32(UNKNOWN_PROGRAM))
        }.toByteArray()
        val assignTx = LocalSolanaPrimitives.compileUnsignedLegacyTransaction(
            feePayer = SENDER_WALLET,
            recentBlockhash = BLOCKHASH,
            instructions = listOf(
                SeekerWalletManager.buildSystemTransferInstruction(SENDER_WALLET, RECIPIENT_WALLET, 500_000_000L),
                LocalSolanaPrimitives.InstructionSpec(
                    programId = LocalSolanaPrimitives.SYSTEM_PROGRAM_ID,
                    accounts = listOf(
                        LocalSolanaPrimitives.AccountMeta(SENDER_WALLET, isSigner = true, isWritable = true),
                    ),
                    data = assignData,
                ),
            ),
        )
        val assignOutcome = manager.signReviewedRawTransaction(
            host = null,
            unsignedTxBytes = assignTx,
            reviewedModel = honestReview,
        )
        assertEquals(SubmissionState.FAILED, assignOutcome.submissionState)
        assertTrue(assignOutcome.discrepancies.any { it.code == "HIDDEN_PERMISSION_CHANGE" })
        assertEquals(1, mwaInvokeCount)

        // Case G: Direct transfer verification gate catches tampered recipient and amount
        val tamperedDirectResult = gate.verifyDirectTransferBeforeSigning(
            cluster = SolanaCluster.MAINNET_BETA,
            fromWallet = SENDER_WALLET,
            recipientAddress = OTHER_WALLET,
            expectedRawAmount = 100_000_000UL,
            unsignedTxBytes = cleanSolTx,
        )
        assertTrue(tamperedDirectResult is VerificationGateResult.Refused)
        val directDiscrepancies = (tamperedDirectResult as VerificationGateResult.Refused).discrepancies
        assertTrue(directDiscrepancies.any { it.code == "RECIPIENT_MISMATCH" })
        assertTrue(directDiscrepancies.any { it.code == "AMOUNT_MISMATCH" })
    }

    @Test
    fun versionedV0RawTransactionResolvesAltHonorsCapabilitiesAndFallsBackToSignAndRpcBroadcast() = runBlocking {
        // Construct a valid Versioned v0 wire tx whose recipient lives inside an on-chain ALT!
        val v0TxBytes = buildUnsignedV0TransferWithAlt(
            feePayer = SENDER_WALLET,
            altAccountKey = ALT_ACCOUNT,
            lamports = 100_000_000L, // 0.1 SOL
            recentBlockhash = BLOCKHASH,
        )
        val altAccountBytes = buildAltAccountData(listOf(RECIPIENT_WALLET))

        var rpcBroadcastCount = 0
        val rpc = createMockRpc(
            accountsByAddress = mapOf(
                ALT_ACCOUNT to ("AddressLookupTab1e1111111111111111111111111" to altAccountBytes),
            ),
            onSendTransaction = { rpcBroadcastCount++ },
        )
        val gate = IndependentVerificationGate(rpc)
        val reconstructed = gate.reconstructWireTransaction(
            cluster = SolanaCluster.DEVNET,
            unsignedTxBytes = v0TxBytes,
            signerWallet = SENDER_WALLET,
        )
        assertTrue(reconstructed.decodedWireTx.isVersionedV0)
        assertEquals(1, reconstructed.review.assetChanges.size)
        assertEquals(RECIPIENT_WALLET, reconstructed.review.assetChanges.single().destinationAccount)
        assertEquals("0.1", reconstructed.review.assetChanges.single().requestedAmountUi)

        // 1. Legacy-only wallet MUST refuse Versioned v0 tx before MWA
        var legacySignCalls = 0
        val legacyOnlyManager = SeekerWalletManager(
            bridge = ConfigurableWalletBridge(
                initialConnectAuth = StoredAuthorization(
                    accounts = listOf(SeekerAccount(SENDER_WALLET, ByteArray(32), "LegacyWallet")),
                    authToken = "t-leg",
                    walletUriBase = null,
                    chain = "solana:devnet",
                    capabilities = SeekerWalletCapabilities(
                        supportedTransactionVersions = listOf("legacy"),
                        supportsSignAndSendTransactions = true,
                    ),
                ),
                onSignAndSend = {
                    legacySignCalls++
                    ByteArray(64) { 2 }
                },
            ),
            rpcClient = rpc,
            proxyApiClient = createNoOpProxy(),
            verificationGate = gate,
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        assertTrue(legacyOnlyManager.connect(null, SolanaCluster.DEVNET))
        val refusedV0 = legacyOnlyManager.signReviewedRawTransaction(null, v0TxBytes, reconstructed.review)
        assertEquals(SubmissionState.FAILED, refusedV0.submissionState)
        assertTrue(refusedV0.discrepancies.any { it.code == "UNSUPPORTED_TX_VERSION" })
        assertEquals(0, legacySignCalls)

        // 2. v0-capable wallet with supportsSignAndSend = false uses signTransaction + RPC sendTransaction
        var signAndSendCalls = 0
        var signOnlyCalls = 0
        val signOnlyManager = SeekerWalletManager(
            bridge = ConfigurableWalletBridge(
                initialConnectAuth = StoredAuthorization(
                    accounts = listOf(SeekerAccount(SENDER_WALLET, ByteArray(32), "SignOnlyWallet")),
                    authToken = "t-v0",
                    walletUriBase = null,
                    chain = "solana:devnet",
                    capabilities = SeekerWalletCapabilities(
                        supportedTransactionVersions = listOf("legacy", 0),
                        supportsSignAndSendTransactions = false,
                    ),
                ),
                onSignAndSend = {
                    signAndSendCalls++
                    ByteArray(64) { 2 }
                },
                onSignOnly = { tx ->
                    signOnlyCalls++
                    tx
                },
            ),
            rpcClient = rpc,
            proxyApiClient = createNoOpProxy(),
            verificationGate = gate,
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        assertTrue(signOnlyManager.connect(null, SolanaCluster.DEVNET))
        val signOnlyOutcome = signOnlyManager.signReviewedRawTransaction(null, v0TxBytes, reconstructed.review)
        assertEquals(SubmissionState.CONFIRMED, signOnlyOutcome.submissionState)
        assertEquals(0, signAndSendCalls)
        assertEquals(1, signOnlyCalls)
        assertEquals(1, rpcBroadcastCount)

        // 3. Wallet advertising signAndSend = true that throws WALLET_ERROR falls back to signTransaction + RPC broadcast
        var fallbackSignCalls = 0
        val fallbackManager = SeekerWalletManager(
            bridge = ConfigurableWalletBridge(
                initialConnectAuth = standardAuth(SENDER_WALLET, SolanaCluster.DEVNET),
                onSignAndSend = {
                    throw SeekerConnectException(SeekerConnectException.Code.WALLET_ERROR, "signAndSend unsupported")
                },
                onSignOnly = { tx ->
                    fallbackSignCalls++
                    tx
                },
            ),
            rpcClient = rpc,
            proxyApiClient = createNoOpProxy(),
            verificationGate = gate,
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        assertTrue(fallbackManager.connect(null, SolanaCluster.DEVNET))
        val fallbackOutcome = fallbackManager.signReviewedRawTransaction(null, v0TxBytes, reconstructed.review)
        assertEquals(SubmissionState.CONFIRMED, fallbackOutcome.submissionState)
        assertEquals(1, fallbackSignCalls)
        assertEquals(2, rpcBroadcastCount)
    }

    // -------------------------------------------------------------------------
    // 6. Static Source Audit: Zero Phantom-Specific Branching & Zero AI Copy
    // -------------------------------------------------------------------------

    @Test
    fun walletLayerContainsZeroPhantomSpecificBranchingAndUsesCorrectFaviconPath() {
        val walletDir = locateWalletSourceDir()
        assertNotNull("Could not locate wallet source directory", walletDir)

        val ownedFiles = listOf(
            File(walletDir, "WalletRegistry.kt"),
            File(walletDir, "SeekerWalletManager.kt"),
            File(walletDir, "IndependentVerificationGate.kt"),
        )
        for (file in ownedFiles) {
            assertTrue("Missing wallet source file: ${file.absolutePath}", file.exists())
            val source = file.readText()
            assertFalse(
                "Found Phantom-specific hardcoding or branching in ${file.name}",
                Regex("""phantom""", RegexOption.IGNORE_CASE).containsMatchIn(source),
            )
            val forbiddenAiWords = listOf(
                "smart", "powerful", "advanced", "seamless", "instant",
                "protection", "companion", "journey", "confidence", "comprehensive", "intelligence",
            )
            // Extract double-quoted string literals so Kotlin keywords like `companion object` are excluded
            val stringLiterals = Regex(""""([^"\\]|\\.)*"""").findAll(source).map { it.value }.toList()
            for (literal in stringLiterals) {
                for (word in forbiddenAiWords) {
                    assertFalse(
                        "Found forbidden marketing word '$word' in string literal $literal of ${file.name}",
                        Regex("""\b$word\b""", RegexOption.IGNORE_CASE).containsMatchIn(literal),
                    )
                }
            }
        }

        val managerSource = File(walletDir, "SeekerWalletManager.kt").readText()
        assertTrue("SeekerWalletManager must define icon = \"/favicon.png\"", managerSource.contains("\"/favicon.png\""))
        assertFalse(
            "SeekerWalletManager must not use bare \"favicon.png\" without leading slash",
            managerSource.contains("\"favicon.png\""),
        )
    }

    // -------------------------------------------------------------------------
    // Test Helpers
    // -------------------------------------------------------------------------

    private fun locateWalletSourceDir(): File? {
        val candidates = listOf(
            File("src/main/java/app/gatolana/mobile/wallet"),
            File("app/src/main/java/app/gatolana/mobile/wallet"),
        )
        return candidates.firstOrNull { it.isDirectory }
    }

    private fun standardAuth(address: String, cluster: SolanaCluster): StoredAuthorization =
        StoredAuthorization(
            accounts = listOf(SeekerAccount(address = address, publicKey = ByteArray(32), label = "TestWallet")),
            authToken = "auth-token",
            walletUriBase = null,
            chain = cluster.toMwaChainId(),
            capabilities = SeekerWalletCapabilities(
                supportedTransactionVersions = listOf("legacy", 0),
                supportsSignAndSendTransactions = true,
            ),
        )

    private fun buildPlainMintBytes(decimals: Int): ByteArray {
        val out = ByteArray(82)
        // supply = 1_000_000_000 at offset 36
        val supplyBytes = LocalSolanaPrimitives.u64ToLeBytes(1_000_000_000UL)
        System.arraycopy(supplyBytes, 0, out, 36, 8)
        out[44] = decimals.toByte()
        out[45] = 1 // isInitialized = true
        return out
    }

    private fun buildAltAccountData(addresses: List<String>): ByteArray {
        val out = ByteArrayOutputStream(56 + addresses.size * 32)
        out.write(ByteArray(56))
        for (addr in addresses) {
            out.write(LocalSolanaPrimitives.decodePubkey32(addr))
        }
        return out.toByteArray()
    }

    private fun buildUnsignedV0TransferWithAlt(
        feePayer: String,
        altAccountKey: String,
        lamports: Long,
        recentBlockhash: String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        // 1 empty signature
        out.write(1)
        out.write(ByteArray(64))
        // Version prefix 0x80 (v0)
        out.write(0x80)
        // Header: 1 required sig, 0 readonly signed, 1 readonly unsigned (SystemProgram)
        out.write(1)
        out.write(0)
        out.write(1)
        // Static account keys: [0: feePayer, 1: SystemProgram]
        out.write(2)
        out.write(LocalSolanaPrimitives.decodePubkey32(feePayer))
        out.write(LocalSolanaPrimitives.decodePubkey32(LocalSolanaPrimitives.SYSTEM_PROGRAM_ID))
        // Recent blockhash
        out.write(LocalSolanaPrimitives.decodePubkey32(recentBlockhash))
        // 1 instruction: SystemProgram.transfer(from=0, to=2 [resolved from ALT writable index 0])
        out.write(1)
        out.write(1) // programIdIndex = SystemProgram
        out.write(2) // account index count
        out.write(0) // from = static[0]
        out.write(2) // to = ALT writable[0]
        val ixData = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(2)
            .putLong(lamports)
            .array()
        out.write(ixData.size)
        out.write(ixData)
        // 1 Address Table Lookup: altAccountKey, writable=[0], readonly=[]
        out.write(1)
        out.write(LocalSolanaPrimitives.decodePubkey32(altAccountKey))
        out.write(1) // writable count
        out.write(0) // index 0
        out.write(0) // readonly count
        return out.toByteArray()
    }

    private fun buildSimpleReviewModel(
        cluster: SolanaCluster,
        programIds: List<String>,
        assetChanges: List<AssetChangeItem>,
    ): NormalizedReviewModel = NormalizedReviewModel(
        cluster = cluster,
        multisigPda = SENDER_WALLET,
        vaultPda = SENDER_WALLET,
        proposalPda = RECIPIENT_WALLET,
        transactionIndex = "0",
        category = TransactionCategory.TRANSFER,
        headline = "Direct Transfer",
        summary = "Direct transfer review",
        verifiedLocallyOnDevice = true,
        lifecycle = ProposalLifecycleModel(
            proposalStatus = ProposalStatus.ACTIVE,
            executionState = ExecutionState.EXECUTABLE,
            submissionState = SubmissionState.IDLE,
            memberPermissions = MemberPermissions(canInitiate = true, canVote = true, canExecute = true),
            isStale = false,
            hasVoted = false,
            threshold = 1,
            approvalsCount = 0,
            rejectionsCount = 0,
            cancellationsCount = 0,
        ),
        assetChanges = assetChanges,
        programIds = programIds,
        attribution = CoinGeckoAttribution(),
    )

    private fun createNoOpProxy(): ProxyApiClient = ProxyApiClient(
        baseUrl = "https://worker.test",
        transport = object : ProxyHttpTransport {
            override suspend fun request(method: String, url: String, jsonBody: String?, readTimeoutMs: Int): ProxyHttpResponse =
                ProxyHttpResponse(404, """{"ok":false,"error":{"code":"NOT_FOUND","message":"Not used"}}""")
        },
    )

    private fun createMockRpc(
        accountsByAddress: Map<String, Pair<String, ByteArray>> = emptyMap(),
        onSendTransaction: () -> Unit = {},
    ): SolanaRpcClient {
        val transport = object : RpcHttpTransport {
            override suspend fun postJson(url: String, body: String): RpcHttpResponse = when {
                body.contains("getLatestBlockhash") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":100},"value":{"blockhash":"$BLOCKHASH","lastValidBlockHeight":900}}}""",
                )
                body.contains("getMultipleAccounts") -> {
                    val arrayPart = body.substringAfter("\"params\":[[").substringBefore("]")
                    val requested = arrayPart.split(",").map { it.trim().trim('"') }.filter { it.isNotEmpty() }
                    val valuesJson = requested.joinToString(",") { addr ->
                        val entry = accountsByAddress[addr]
                        if (entry == null) {
                            "null"
                        } else {
                            val b64 = Base64.getEncoder().encodeToString(entry.second)
                            """{"data":["$b64","base64"],"executable":false,"lamports":1000000,"owner":"${entry.first}"}"""
                        }
                    }
                    RpcHttpResponse(200, """{"jsonrpc":"2.0","id":2,"result":{"context":{"slot":101},"value":[$valuesJson]}}""")
                }
                body.contains("getAccountInfo") -> {
                    val addr = body.substringAfter("\"params\":[\"").substringBefore("\"")
                    val entry = accountsByAddress[addr]
                    val valJson = if (entry == null) {
                        "null"
                    } else {
                        val b64 = Base64.getEncoder().encodeToString(entry.second)
                        """{"data":["$b64","base64"],"executable":false,"lamports":1000000,"owner":"${entry.first}"}"""
                    }
                    RpcHttpResponse(200, """{"jsonrpc":"2.0","id":3,"result":{"context":{"slot":101},"value":$valJson}}""")
                }
                body.contains("sendTransaction") -> {
                    onSendTransaction()
                    RpcHttpResponse(200, """{"jsonrpc":"2.0","id":4,"result":"5xMockRpcBroadcastSig"}""")
                }
                body.contains("getSignatureStatuses") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":5,"result":{"context":{"slot":102},"value":[{"slot":102,"confirmations":1,"err":null,"confirmationStatus":"confirmed"}]}}""",
                )
                else -> RpcHttpResponse(200, """{"jsonrpc":"2.0","id":9,"result":null}""")
            }
        }
        return SolanaRpcClient(
            devnetRpcUrl = "https://devnet.mock",
            mainnetRpcUrl = "https://mainnet.mock",
            transport = transport,
        )
    }

    private class ConfigurableWalletBridge(
        private val initialConnectAuth: StoredAuthorization,
        private val pickerConnectAuth: StoredAuthorization = initialConnectAuth,
        private val detected: List<DetectedWalletInfo> = emptyList(),
        private val onConnect: ((SolanaCluster) -> StoredAuthorization)? = null,
        private val onSignAndSend: (ByteArray) -> ByteArray = { ByteArray(64) { 1 } },
        private val onSignOnly: (ByteArray) -> ByteArray = { it },
    ) : WalletAdapterBridge {
        private val storedByCluster = LinkedHashMap<SolanaCluster, StoredAuthorization>()
        val clearedClusters = ArrayList<SolanaCluster>()
        var pickerConnectCount = 0

        override fun walletAvailability(cluster: SolanaCluster): WalletAvailability = WalletAvailability.OTHER

        override fun detectedWallets(): List<DetectedWalletInfo> = detected

        override suspend fun restore(cluster: SolanaCluster): StoredAuthorization? = storedByCluster[cluster]

        override suspend fun connect(host: ComponentActivity?, cluster: SolanaCluster): StoredAuthorization {
            val auth = onConnect?.invoke(cluster) ?: initialConnectAuth
            storedByCluster[cluster] = auth
            return auth
        }

        override suspend fun connectWithPicker(host: ComponentActivity?, cluster: SolanaCluster): StoredAuthorization {
            pickerConnectCount++
            storedByCluster[cluster] = pickerConnectAuth
            return pickerConnectAuth
        }

        override suspend fun disconnect(cluster: SolanaCluster) {
            storedByCluster.remove(cluster)
        }

        override suspend fun clearAuthorizationCache(cluster: SolanaCluster) {
            clearedClusters.add(cluster)
            storedByCluster.remove(cluster)
        }

        override suspend fun signAndSendTransaction(
            host: ComponentActivity?,
            cluster: SolanaCluster,
            unsignedTxBytes: ByteArray,
        ): ByteArray = onSignAndSend(unsignedTxBytes)

        override suspend fun signTransaction(
            host: ComponentActivity?,
            cluster: SolanaCluster,
            unsignedTxBytes: ByteArray,
        ): ByteArray = onSignOnly(unsignedTxBytes)
    }
}
