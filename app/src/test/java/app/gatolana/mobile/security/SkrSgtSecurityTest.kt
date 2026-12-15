package app.gatolana.mobile.security

import app.gatolana.mobile.browser.DomainRiskLabel
import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.ProxyApiClient
import app.gatolana.mobile.data.ProxyHttpResponse
import app.gatolana.mobile.data.ProxyHttpTransport
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.RpcHttpResponse
import app.gatolana.mobile.data.RpcHttpTransport
import app.gatolana.mobile.data.SeekerVerifyResponse
import app.gatolana.mobile.data.SgtVerificationStatus
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.solana.review.ResolvedAccountKey
import app.gatolana.mobile.solana.review.ResolvedInstruction
import app.gatolana.mobile.solana.review.TokenAccountContext
import app.gatolana.mobile.solana.squads.Base58Codec
import app.gatolana.mobile.solana.squads.BorshWriter
import app.gatolana.mobile.solana.squads.SquadsConstants
import app.gatolana.mobile.solana.token2022.Token2022ExtensionTags
import app.gatolana.mobile.ui.components.ExposedTokenRowUi
import app.gatolana.mobile.ui.components.WalletExposureUiState
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SkrSgtSecurityTest {

    companion object {
        private const val OFFICIAL_SKR_MINT = "SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3"
        private const val OFFICIAL_SGT_GROUP = "GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te"
        private const val FAKE_SKR_MINT = "9NHUh3TzaQ9MzoZm73NfKLWL7MxiVKgBozJuxqoBZx6t"
        private const val OWNER_WALLET = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"
        private const val SKR_TOKEN_ACCOUNT = "D9DQVYs2e5QusYnY2zK5sYQGJN2muwq4kZ5kDmMyYath"
        private const val DELEGATE_ADDR = "Drn9xK4mV2pL8qR6sT1wY5zA3bC7dE9fG2hJ4kM8nP11"
        private const val DEMO_SGT_MINT = "JBytbiAfLjpd3WCvXfVXZt76zYWQVRfAVNvH1dsYqXFX"
    }

    private fun buildSplTokenAccountBytes(
        mint: String,
        owner: String,
        amount: ULong,
        delegateOption: Long = 0L,
        delegate: String? = null,
        delegatedAmount: ULong = 0UL,
    ): ByteArray {
        val writer = BorshWriter(165)
        writer.writeBytes(Base58Codec.decodePubkey(mint))
        writer.writeBytes(Base58Codec.decodePubkey(owner))
        writer.writeU64(amount)
        writer.writeU32(delegateOption)
        writer.writeBytes(delegate?.let(Base58Codec::decodePubkey) ?: ByteArray(32))
        writer.writeU8(WalletExposureScanner.ACCOUNT_STATE_INITIALIZED)
        writer.writeU32(0L)
        writer.writeU64(0UL)
        writer.writeU64(delegatedAmount)
        writer.writeU32(0L)
        writer.writeBytes(ByteArray(32))
        return writer.toByteArray()
    }

    private fun buildMintBytes(decimals: Int): ByteArray {
        val writer = BorshWriter(82)
        writer.writeU32(0L).writeBytes(ByteArray(32))
        writer.writeU64(1_000_000_000_000UL)
        writer.writeU8(decimals)
        writer.writeU8(1)
        writer.writeU32(0L).writeBytes(ByteArray(32))
        return writer.toByteArray()
    }

    private fun encodeBase64(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    private fun buildScannerForSingleSkrAccount(
        balanceRaw: ULong,
        delegateOption: Long,
        delegate: String?,
        delegatedAmount: ULong,
        skrPriceJson: String,
    ): WalletExposureScanner {
        val skrAccB64 = encodeBase64(
            buildSplTokenAccountBytes(
                mint = OFFICIAL_SKR_MINT,
                owner = OWNER_WALLET,
                amount = balanceRaw,
                delegateOption = delegateOption,
                delegate = delegate,
                delegatedAmount = delegatedAmount,
            ),
        )
        val skrMintB64 = encodeBase64(buildMintBytes(decimals = 6))

        val rpcTransport = object : RpcHttpTransport {
            override suspend fun postJson(url: String, body: String): RpcHttpResponse = when {
                body.contains("\"getBalance\"") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":500},"value":0}}""",
                )
                body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.SPL_TOKEN_PROGRAM_ID) -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":2,"result":{"context":{"slot":500},"value":[
                        {"pubkey":"$SKR_TOKEN_ACCOUNT","account":{"data":["$skrAccB64","base64"],"executable":false,"lamports":2039280,"owner":"${SolanaRpcClient.SPL_TOKEN_PROGRAM_ID}"}}
                    ]}}""",
                )
                body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.TOKEN_2022_PROGRAM_ID) -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":3,"result":{"context":{"slot":500},"value":[]}}""",
                )
                body.contains("\"getMultipleAccounts\"") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":4,"result":{"context":{"slot":500},"value":[
                        {"data":["$skrMintB64","base64"],"executable":false,"lamports":1461600,"owner":"${SolanaRpcClient.SPL_TOKEN_PROGRAM_ID}"}
                    ]}}""",
                )
                else -> RpcHttpResponse(500, "{}")
            }
        }

        val proxyTransport = object : ProxyHttpTransport {
            override suspend fun request(
                method: String,
                url: String,
                jsonBody: String?,
                readTimeoutMs: Int,
            ): ProxyHttpResponse = ProxyHttpResponse(
                200,
                """
                {
                  "ok": true,
                  "tier": "pro",
                  "tokens": {
                    "$OFFICIAL_SKR_MINT": {
                      "mint": "$OFFICIAL_SKR_MINT",
                      "symbol": "SKR",
                      "name": "Seeker",
                      "referencePriceUsd": $skrPriceJson,
                      "priceStatusMessage": "",
                      "dataTier": "pro",
                      "sourceCluster": "mainnet-beta",
                      "fetchedAtIso": "2026-12-15T14:00:00Z",
                      "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" }
                    }
                  },
                  "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" }
                }
                """.trimIndent(),
            )
        }

        return WalletExposureScanner(
            rpcClient = SolanaRpcClient(
                devnetRpcUrl = "https://devnet.test",
                mainnetRpcUrl = "https://mainnet.test",
                transport = rpcTransport,
            ),
            proxyApiClient = ProxyApiClient(baseUrl = "https://worker.test", transport = proxyTransport),
        )
    }

    // -------------------------------------------------------------------------
    // 1. Official Constants Verification
    // -------------------------------------------------------------------------

    @Test
    fun officialSkrAndSgtConstantsMatchAcrossSecurityModules() {
        assertEquals(OFFICIAL_SKR_MINT, FakeTokenDetector.OFFICIAL_SKR_MINT)
        assertEquals(6, FakeTokenDetector.OFFICIAL_SKR_DECIMALS)
        assertEquals(OFFICIAL_SGT_GROUP, FakeTokenDetector.OFFICIAL_SGT_GROUP_ADDRESS)
        assertEquals(OFFICIAL_SKR_MINT, WalletExposureScanner.OFFICIAL_SKR_MINT)
        assertEquals(6, WalletExposureScanner.OFFICIAL_SKR_DECIMALS)
        assertEquals(OFFICIAL_SGT_GROUP, WalletExposureScanner.OFFICIAL_SGT_GROUP_ADDRESS)
        assertEquals(OFFICIAL_SKR_MINT, TransactionEconomicImpactAnalyzer.OFFICIAL_SKR_MINT)
        assertEquals(OFFICIAL_SKR_MINT, DemoRiskFixtures.OFFICIAL_SKR_MINT)
        assertEquals(OFFICIAL_SGT_GROUP, DemoRiskFixtures.OFFICIAL_SGT_GROUP_ADDRESS)
        assertEquals(OFFICIAL_SGT_GROUP, LocalSolanaPrimitives.SGT_GROUP_ADDRESS)
        assertEquals(OFFICIAL_SGT_GROUP, Token2022ExtensionTags.SGT_GROUP_ADDRESS)

        assertTrue(FakeTokenDetector.isOfficialSkrMint(OFFICIAL_SKR_MINT))
        assertFalse(FakeTokenDetector.isOfficialSkrMint(FAKE_SKR_MINT))
        assertTrue(FakeTokenDetector.isOfficialSgtGroup(OFFICIAL_SGT_GROUP))
        assertFalse(FakeTokenDetector.isOfficialSgtGroup(FAKE_SKR_MINT))
    }

    // -------------------------------------------------------------------------
    // 2. SKR Wallet Exposure: min(delegated, balance) * priceUsd
    // -------------------------------------------------------------------------

    @Test
    fun officialSkrExposureCapsAtMinOfDelegatedAmountAndBalance() = runBlocking {
        // 1,500 SKR balance @ $0.04 = $60.00; partial 500 SKR delegate -> $20.00 exposed
        val partialScanner = buildScannerForSingleSkrAccount(
            balanceRaw = 1_500_000_000UL,
            delegateOption = 1L,
            delegate = DELEGATE_ADDR,
            delegatedAmount = 500_000_000UL,
            skrPriceJson = "0.04",
        )
        val partialSummary = partialScanner.scanWallet(SolanaCluster.MAINNET_BETA, OWNER_WALLET)
        assertNotNull(partialSummary.skrHolding)
        assertTrue(partialSummary.skrHolding!!.isOfficialSkr)
        assertEquals("SKR", partialSummary.skrHolding!!.symbol)
        assertEquals("1500", partialSummary.skrBalanceUi)
        assertEquals(60.0, partialSummary.skrUsdValue!!, 0.0001)
        assertEquals(20.0, partialSummary.skrExposedUsd!!, 0.0001)
        assertTrue(partialSummary.skrHasActiveDelegate)
        assertEquals(60.0, partialSummary.portfolioUsd!!, 0.0001)
        assertEquals(20.0, partialSummary.balanceExposedUsd!!, 0.0001)
        assertEquals(RiskSeverity.HIGH, partialSummary.exposedItems.single().severity)

        // Unlimited u64::MAX delegate on 1,500 SKR @ $0.04 -> capped at $60.00 (never overstated)
        val unlimitedScanner = buildScannerForSingleSkrAccount(
            balanceRaw = 1_500_000_000UL,
            delegateOption = 1L,
            delegate = DELEGATE_ADDR,
            delegatedAmount = ULong.MAX_VALUE,
            skrPriceJson = "0.04",
        )
        val unlimitedSummary = unlimitedScanner.scanWallet(SolanaCluster.MAINNET_BETA, OWNER_WALLET)
        assertEquals("1500", unlimitedSummary.skrBalanceUi)
        assertEquals(60.0, unlimitedSummary.skrUsdValue!!, 0.0001)
        assertEquals(60.0, unlimitedSummary.skrExposedUsd!!, 0.0001)
        assertTrue(unlimitedSummary.skrHasActiveDelegate)
        assertTrue(unlimitedSummary.skrHolding!!.isUnlimitedDelegate)
        assertTrue(unlimitedSummary.skrHolding!!.canRevoke)
        assertEquals(60.0, unlimitedSummary.balanceExposedUsd!!, 0.0001)
        assertEquals(RiskSeverity.CRITICAL, unlimitedSummary.exposedItems.single().severity)

        // No delegate on 1,500 SKR @ $0.04 -> $0.00 exposed, skrHasActiveDelegate == false
        val cleanScanner = buildScannerForSingleSkrAccount(
            balanceRaw = 1_500_000_000UL,
            delegateOption = 0L,
            delegate = null,
            delegatedAmount = 0UL,
            skrPriceJson = "0.04",
        )
        val cleanSummary = cleanScanner.scanWallet(SolanaCluster.MAINNET_BETA, OWNER_WALLET)
        assertEquals("1500", cleanSummary.skrBalanceUi)
        assertEquals(60.0, cleanSummary.skrUsdValue!!, 0.0001)
        assertEquals(0.0, cleanSummary.skrExposedUsd!!, 0.0001)
        assertFalse(cleanSummary.skrHasActiveDelegate)
        assertEquals(0, cleanSummary.activeDelegateCount)

        // UI state helper identifies SKR row cleanly by official mint
        val uiState = WalletExposureUiState(
            isWalletConnected = true,
            cluster = SolanaCluster.MAINNET_BETA,
            tokenRows = listOf(
                ExposedTokenRowUi(
                    tokenAccount = SKR_TOKEN_ACCOUNT,
                    mint = OFFICIAL_SKR_MINT,
                    symbol = "SKR",
                    balanceUi = "1500",
                    balanceUsd = 60.0,
                    exposedUsd = 20.0,
                    delegateAddress = DELEGATE_ADDR,
                ),
            ),
        )
        assertTrue(uiState.hasSkrSummary)
        assertEquals(OFFICIAL_SKR_MINT, uiState.skrRow?.mint)
        assertTrue(uiState.skrRow?.isOfficialSkr == true)
    }

    // -------------------------------------------------------------------------
    // 3. Missing CoinGecko Price Honesty (null -> "Price unavailable", NEVER $0.00)
    // -------------------------------------------------------------------------

    @Test
    fun missingCoinGeckoPriceForSkrStaysNullAcrossScannerAndAnalyzer() = runBlocking {
        // Scanner: CoinGecko returns null price -> skrUsdValue & skrExposedUsd MUST stay null
        val unpricedScanner = buildScannerForSingleSkrAccount(
            balanceRaw = 1_500_000_000UL,
            delegateOption = 1L,
            delegate = DELEGATE_ADDR,
            delegatedAmount = ULong.MAX_VALUE,
            skrPriceJson = "null",
        )
        val summary = unpricedScanner.scanWallet(SolanaCluster.MAINNET_BETA, OWNER_WALLET)
        assertNotNull(summary.skrHolding)
        assertEquals("SKR", summary.skrHolding!!.symbol)
        assertEquals("1500", summary.skrBalanceUi)
        assertNull("Missing SKR price must stay null, never $0.00", summary.skrUsdValue)
        assertNull("Missing SKR exposure price must stay null, never $0.00", summary.skrExposedUsd)
        assertNull(summary.portfolioUsd)
        assertNull(summary.balanceExposedUsd)
        assertTrue(summary.skrHasActiveDelegate)
        assertEquals(1, summary.priceUnavailableCount)
        assertEquals(WalletExposureScanner.PRICE_UNAVAILABLE_LABEL, summary.exposedItems.single().priceUnavailableReason)
        assertEquals(GatolanaContract.COINGECKO_ATTRIBUTION_TEXT, summary.attribution.text)

        // Analyzer: unpriced SKR transfer stays null & surfaces "Price unavailable", never $0.00
        val unpricedTransfer = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            assetChanges = listOf(
                AssetChangeItem(
                    mint = OFFICIAL_SKR_MINT,
                    symbol = "SKR",
                    decimals = 6,
                    direction = AssetChangeDirection.OUTGOING,
                    requestedAmountUi = "250",
                ),
            ),
            marketByMint = emptyMap(),
        )
        assertNull(unpricedTransfer.estimatedValueChangeUsd)
        assertTrue(unpricedTransfer.isPriceUnavailable)
        val transferSkrImpact = unpricedTransfer.skrImpact
        assertNotNull(transferSkrImpact)
        assertEquals(SkrActionKind.TRANSFER, transferSkrImpact!!.actionKind)
        assertNull(transferSkrImpact.transferUsdValue)
        assertTrue(transferSkrImpact.isPriceUnavailable)
        assertTrue(transferSkrImpact.summaryLabel.contains(WalletExposureScanner.PRICE_UNAVAILABLE_LABEL))
        assertFalse(transferSkrImpact.summaryLabel.contains("$0.00"))
    }

    // -------------------------------------------------------------------------
    // 4. SKR Transfer vs. SKR Delegate / Authority Approval Separation
    // -------------------------------------------------------------------------

    @Test
    fun distinguishesSkrTransferFromSkrDelegateApprovalAndSetAuthority() {
        val skrMarket = mapOf(
            OFFICIAL_SKR_MINT to MarketQualityInfo(
                mint = OFFICIAL_SKR_MINT,
                symbol = "SKR",
                name = "Seeker",
                referencePriceUsd = 0.04,
                largestPoolLiquidityUsd = 5_000_000.0,
                fetchedAtIso = "2026-12-15T14:00:00Z",
            ),
        )
        val skrBalanceByAccount = mapOf(
            SKR_TOKEN_ACCOUNT to TokenBalanceContext(
                mint = OFFICIAL_SKR_MINT,
                tokenAccount = SKR_TOKEN_ACCOUNT,
                balanceRaw = 1_500_000_000UL,
                decimals = 6,
                symbol = "SKR",
                name = "Seeker",
            ),
        )
        val skrAccountCtx = mapOf(
            SKR_TOKEN_ACCOUNT to TokenAccountContext(
                accountAddress = SKR_TOKEN_ACCOUNT,
                mint = OFFICIAL_SKR_MINT,
                owner = OWNER_WALLET,
                decimals = 6,
                symbol = "SKR",
            ),
        )

        // A) Outgoing SKR transfer: 250 SKR @ $0.04 = -$10.00 immediate, zero approval exposure
        val transferResult = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            assetChanges = listOf(
                AssetChangeItem(
                    mint = OFFICIAL_SKR_MINT,
                    symbol = "SKR",
                    decimals = 6,
                    direction = AssetChangeDirection.OUTGOING,
                    requestedAmountUi = "250",
                ),
            ),
            marketByMint = skrMarket,
        )
        assertEquals(-10.0, transferResult.estimatedValueChangeUsd!!, 0.0001)
        assertNull(transferResult.balanceExposedUsd)
        assertTrue(transferResult.tokenMismatches.isEmpty())
        val transferSkr = transferResult.skrImpact
        assertNotNull(transferSkr)
        assertEquals(SkrActionKind.TRANSFER, transferSkr!!.actionKind)
        assertTrue(transferSkr.isTransfer)
        assertFalse(transferSkr.isApprovalOrAuthority)
        assertEquals("250", transferSkr.transferAmountUi)
        assertEquals(10.0, transferSkr.transferUsdValue!!, 0.0001)
        assertTrue(transferSkr.summaryLabel.contains("SKR transfer"))
        assertTrue(transferSkr.summaryLabel.contains("250 SKR"))
        assertTrue(transferSkr.summaryLabel.contains("$10.00"))

        // B) Unlimited SKR Approve: $0 immediate (null), $60.00 exposed (capped at 1,500 SKR balance)
        val unlimitedApproveIx = ResolvedInstruction(
            index = 0,
            programId = SquadsConstants.SPL_TOKEN_PROGRAM_ID,
            accounts = listOf(
                ResolvedAccountKey(SKR_TOKEN_ACCOUNT, isSigner = false, isWritable = true),
                ResolvedAccountKey(DELEGATE_ADDR, isSigner = false, isWritable = false),
                ResolvedAccountKey(OWNER_WALLET, isSigner = true, isWritable = false),
            ),
            data = byteArrayOf(4) + LocalSolanaPrimitives.u64ToLeBytes(ULong.MAX_VALUE),
            programLabel = "SPL Token",
        )
        val approvalResult = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            instructions = listOf(unlimitedApproveIx),
            marketByMint = skrMarket,
            walletBalancesByAccount = skrBalanceByAccount,
            tokenAccountsByAddress = skrAccountCtx,
        )
        assertNull(approvalResult.estimatedValueChangeUsd)
        assertEquals(60.0, approvalResult.balanceExposedUsd!!, 0.0001)
        assertEquals("SKR", approvalResult.exposureTokenSymbol)
        val approvalSkr = approvalResult.skrImpact
        assertNotNull(approvalSkr)
        assertEquals(SkrActionKind.DELEGATE_APPROVAL, approvalSkr!!.actionKind)
        assertFalse(approvalSkr.isTransfer)
        assertTrue(approvalSkr.isApprovalOrAuthority)
        assertTrue(approvalSkr.isUnlimitedApproval)
        assertEquals("1500", approvalSkr.approvalExposedAmountUi)
        assertEquals(60.0, approvalSkr.approvalExposedUsd!!, 0.0001)
        assertEquals(DELEGATE_ADDR, approvalSkr.delegateOrAuthority)
        assertTrue(approvalSkr.summaryLabel.contains("SKR delegate approval"))
        assertTrue(approvalSkr.summaryLabel.contains("1500 SKR"))
        assertTrue(approvalSkr.summaryLabel.contains("$60.00"))
        assertTrue(approvalResult.warnings.any { it.contains("not a transfer") })

        // C) Partial SKR ApproveChecked (opcode 13, 400 SKR < 1,500 SKR balance -> $16.00 exposed)
        val partialApproveCheckedIx = ResolvedInstruction(
            index = 0,
            programId = SquadsConstants.SPL_TOKEN_PROGRAM_ID,
            accounts = listOf(
                ResolvedAccountKey(SKR_TOKEN_ACCOUNT, isSigner = false, isWritable = true),
                ResolvedAccountKey(OFFICIAL_SKR_MINT, isSigner = false, isWritable = false),
                ResolvedAccountKey(DELEGATE_ADDR, isSigner = false, isWritable = false),
                ResolvedAccountKey(OWNER_WALLET, isSigner = true, isWritable = false),
            ),
            data = byteArrayOf(13) + LocalSolanaPrimitives.u64ToLeBytes(400_000_000UL) + byteArrayOf(6),
            programLabel = "SPL Token",
        )
        val partialResult = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            instructions = listOf(partialApproveCheckedIx),
            marketByMint = skrMarket,
            walletBalancesByAccount = skrBalanceByAccount,
            tokenAccountsByAddress = skrAccountCtx,
        )
        assertEquals(16.0, partialResult.balanceExposedUsd!!, 0.0001)
        assertEquals("400", partialResult.skrImpact?.approvalExposedAmountUi)
        assertFalse(partialResult.skrImpact?.isUnlimitedApproval == true)

        // D) SKR SetAuthority (opcode 6) -> AUTHORITY_CHANGE exposing full 1,500 SKR balance ($60.00)
        val setAuthorityIx = ResolvedInstruction(
            index = 0,
            programId = SquadsConstants.SPL_TOKEN_PROGRAM_ID,
            accounts = listOf(
                ResolvedAccountKey(SKR_TOKEN_ACCOUNT, isSigner = false, isWritable = true),
                ResolvedAccountKey(OWNER_WALLET, isSigner = true, isWritable = false),
            ),
            data = byteArrayOf(6, 2, 1) + Base58Codec.decodePubkey(DELEGATE_ADDR),
            programLabel = "SPL Token",
        )
        val authorityResult = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            instructions = listOf(setAuthorityIx),
            marketByMint = skrMarket,
            walletBalancesByAccount = skrBalanceByAccount,
            tokenAccountsByAddress = skrAccountCtx,
        )
        assertEquals(SkrActionKind.AUTHORITY_CHANGE, authorityResult.skrImpact?.actionKind)
        assertEquals(60.0, authorityResult.skrImpact?.approvalExposedUsd!!, 0.0001)
        assertEquals("Full account authority", authorityResult.skrImpact?.approvalScopeLabel)
        assertTrue(authorityResult.warnings.any { it.contains("authority change (not a transfer)") })

        // E) Combined SKR transfer + SKR approval -> TRANSFER_AND_APPROVAL
        val combinedResult = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            assetChanges = listOf(
                AssetChangeItem(
                    mint = OFFICIAL_SKR_MINT,
                    symbol = "SKR",
                    decimals = 6,
                    direction = AssetChangeDirection.OUTGOING,
                    requestedAmountUi = "100",
                ),
            ),
            instructions = listOf(partialApproveCheckedIx),
            marketByMint = skrMarket,
            walletBalancesByAccount = skrBalanceByAccount,
            tokenAccountsByAddress = skrAccountCtx,
        )
        assertEquals(SkrActionKind.TRANSFER_AND_APPROVAL, combinedResult.skrImpact?.actionKind)
        assertTrue(combinedResult.skrImpact?.isTransfer == true)
        assertTrue(combinedResult.skrImpact?.isApprovalOrAuthority == true)
    }

    // -------------------------------------------------------------------------
    // 5. Counterfeit SKR Detection (FakeTokenDetector.inspect -> TokenIdentityMismatch)
    // -------------------------------------------------------------------------

    @Test
    fun detectsCounterfeitSkrBySymbolNameAndSpoofCharacters() {
        // Canonical SKR passes without mismatch
        assertNull(
            FakeTokenDetector.inspect(
                mint = OFFICIAL_SKR_MINT,
                symbol = "SKR",
                name = "Seeker",
            ),
        )
        val canonicalCheck = FakeTokenDetector.check(
            mint = OFFICIAL_SKR_MINT,
            symbol = "SKR",
            name = "Seeker",
        )
        assertEquals(FakeTokenVerdict.CANONICAL_MATCH, canonicalCheck.verdict)

        // Counterfeit mint claiming symbol == "SKR"
        val symbolMismatch: TokenIdentityMismatch? = FakeTokenDetector.inspect(
            mint = FAKE_SKR_MINT,
            symbol = "SKR",
            name = "Fake Asset",
        )
        assertNotNull(symbolMismatch)
        assertEquals(OFFICIAL_SKR_MINT, symbolMismatch!!.expectedMint)
        assertEquals(FAKE_SKR_MINT, symbolMismatch.receivedMint)
        assertNotEquals(OFFICIAL_SKR_MINT, symbolMismatch.receivedMint)

        // Counterfeit mint matching Seeker / SKR by name alone
        val nameMismatch = FakeTokenDetector.inspect(
            mint = FAKE_SKR_MINT,
            symbol = "CLAIM",
            name = "Seeker Airdrop Token",
        )
        assertNotNull(nameMismatch)
        assertEquals(OFFICIAL_SKR_MINT, nameMismatch!!.expectedMint)
        assertEquals(FAKE_SKR_MINT, nameMismatch.receivedMint)

        // Zero-width and Cyrillic homoglyph SKR spoofs
        val zwSpoof = FakeTokenDetector.check(
            mint = FAKE_SKR_MINT,
            symbol = "S\u200BKR",
        )
        assertEquals(FakeTokenVerdict.IDENTITY_MISMATCH, zwSpoof.verdict)
        assertTrue(zwSpoof.hadHomoglyphOrZeroWidthSpoof)
        assertEquals(OFFICIAL_SKR_MINT, zwSpoof.matchedCanonical?.mint)

        val cyrillicSeeker = FakeTokenDetector.check(
            mint = FAKE_SKR_MINT,
            symbol = "CLAIM",
            name = "S\u0435\u0435k\u0435r Rewards",
        )
        assertEquals(FakeTokenVerdict.IDENTITY_MISMATCH, cyrillicSeeker.verdict)
        assertTrue(cyrillicSeeker.hadHomoglyphOrZeroWidthSpoof)
        assertEquals(OFFICIAL_SKR_MINT, cyrillicSeeker.matchedCanonical?.mint)

        // Analyzer emits mismatch and NEVER mistakes counterfeit SKR for official SKR
        val analyzerResult = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            assetChanges = listOf(
                AssetChangeItem(
                    mint = FAKE_SKR_MINT,
                    symbol = "SKR",
                    decimals = 6,
                    direction = AssetChangeDirection.INCOMING,
                    requestedAmountUi = "2500",
                ),
            ),
            marketByMint = mapOf(
                FAKE_SKR_MINT to MarketQualityInfo(
                    mint = FAKE_SKR_MINT,
                    symbol = "SKR",
                    name = "Seeker",
                    referencePriceUsd = null,
                    largestPoolLiquidityUsd = 890.0,
                    poolAgeDays = 0.15,
                    fetchedAtIso = "2026-12-15T14:00:00Z",
                ),
            ),
        )
        assertNull("Counterfeit SKR must never be reported as official skrImpact", analyzerResult.skrImpact)
        assertEquals(1, analyzerResult.tokenMismatches.size)
        assertEquals(OFFICIAL_SKR_MINT, analyzerResult.tokenMismatches.single().expectedMint)
        assertEquals(FAKE_SKR_MINT, analyzerResult.tokenMismatches.single().receivedMint)
    }

    // -------------------------------------------------------------------------
    // 6. SGT 4-State Security Verification & Honest Hardware Origin
    // -------------------------------------------------------------------------

    @Test
    fun resolvesAllFourSgtStatesHonestlyAndRejectsMismatchedGroup() {
        val verifiedResp = SeekerVerifyResponse(
            ok = true,
            wallet = OWNER_WALLET,
            cluster = SolanaCluster.MAINNET_BETA,
            ownsValidSgt = true,
            sgtMint = DEMO_SGT_MINT,
            sgtGroupAddress = OFFICIAL_SGT_GROUP,
            skrBalanceUi = "1500",
            walletConnectedViaMwa = true,
            deviceRunningAppLabel = "Seeker",
            signingKeyHardwareOrigin = WalletExposureScanner.HARDWARE_ORIGIN_LABEL,
            checkedAtIso = "2026-12-15T14:00:00Z",
        )
        assertEquals(
            SgtVerificationStatus.VERIFIED,
            WalletExposureScanner.resolveSgtVerificationStatus(verifiedResp),
        )
        assertEquals("Verified", WalletExposureScanner.sgtStatusDisplayLabel(SgtVerificationStatus.VERIFIED))

        val noSgtResp = verifiedResp.copy(ownsValidSgt = false, sgtMint = null)
        assertEquals(
            SgtVerificationStatus.NO_SGT_FOUND,
            WalletExposureScanner.resolveSgtVerificationStatus(noSgtResp),
        )
        assertEquals("No SGT found", WalletExposureScanner.sgtStatusDisplayLabel(SgtVerificationStatus.NO_SGT_FOUND))

        // Spoofed group address or missing sgtMint must NEVER resolve to VERIFIED
        val spoofedGroupResp = verifiedResp.copy(sgtGroupAddress = FAKE_SKR_MINT)
        assertEquals(
            SgtVerificationStatus.UNABLE_TO_VERIFY,
            WalletExposureScanner.resolveSgtVerificationStatus(spoofedGroupResp),
        )
        val missingMintResp = verifiedResp.copy(sgtMint = null)
        assertEquals(
            SgtVerificationStatus.UNABLE_TO_VERIFY,
            WalletExposureScanner.resolveSgtVerificationStatus(missingMintResp),
        )
        assertEquals(
            SgtVerificationStatus.UNABLE_TO_VERIFY,
            WalletExposureScanner.resolveSgtVerificationStatus(null, hasVerificationError = true),
        )
        assertEquals("Unable to verify", WalletExposureScanner.sgtStatusDisplayLabel(SgtVerificationStatus.UNABLE_TO_VERIFY))

        assertEquals(
            SgtVerificationStatus.MAINNET_DATA_UNAVAILABLE,
            WalletExposureScanner.resolveSgtVerificationStatus(null, mainnetDataUnavailable = true),
        )
        assertEquals(
            "Mainnet data unavailable",
            WalletExposureScanner.sgtStatusDisplayLabel(SgtVerificationStatus.MAINNET_DATA_UNAVAILABLE),
        )
        assertEquals("Not verifiable via RPC", WalletExposureScanner.HARDWARE_ORIGIN_LABEL)
    }

    // -------------------------------------------------------------------------
    // 7. Read-Only Counterfeit SKR / Fake Seeker Claim Fixtures (simulationOnly == true)
    // -------------------------------------------------------------------------

    @Test
    fun counterfeitSkrFixturesAreLockedReadOnlyAndEmitIdentityMismatch() {
        val txFixture = DemoRiskFixtures.counterfeitSkrClaim()
        assertTrue("Counterfeit SKR fixture must enforce simulationOnly = true", txFixture.simulationOnly)
        assertNotNull(txFixture.simulationReason)
        assertEquals(DomainRiskLabel.SUSPICIOUS, txFixture.domainLabel)
        assertEquals(DemoRiskFixtures.DEMO_SKR_CLAIM_HOST, txFixture.host)
        assertNull("Unpriced counterfeit SKR leg must keep estimatedValueChangeUsd == null", txFixture.estimatedValueChangeUsd)
        assertNotNull(txFixture.tokenMismatch)
        assertEquals(OFFICIAL_SKR_MINT, txFixture.tokenMismatch!!.expectedMint)
        assertEquals(DemoRiskFixtures.FAKE_SKR_MINT, txFixture.tokenMismatch!!.receivedMint)
        assertNotEquals(OFFICIAL_SKR_MINT, txFixture.tokenMismatch!!.receivedMint)
        assertTrue(txFixture.lowLiquidityWarning)

        val domainFixture = DemoRiskFixtures.fakeSeekerClaimDomain()
        assertTrue("Fake Seeker claim domain fixture must enforce simulationOnly = true", domainFixture.simulationOnly)
        assertNotNull(domainFixture.simulationReason)
        assertEquals(DomainRiskLabel.SUSPICIOUS, domainFixture.domainLabel)
        assertEquals(DemoRiskFixtures.DEMO_SKR_CLAIM_HOST, domainFixture.host)
    }
}
