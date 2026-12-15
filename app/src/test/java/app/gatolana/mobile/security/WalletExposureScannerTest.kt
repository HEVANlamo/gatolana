package app.gatolana.mobile.security

import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.ProxyApiClient
import app.gatolana.mobile.data.ProxyHttpResponse
import app.gatolana.mobile.data.ProxyHttpTransport
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.RpcHttpResponse
import app.gatolana.mobile.data.RpcHttpTransport
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.data.TransactionCategory
import app.gatolana.mobile.solana.squads.Base58Codec
import app.gatolana.mobile.solana.squads.BorshWriter
import app.gatolana.mobile.solana.token2022.Token2022ExtensionTags
import app.gatolana.mobile.solana.token2022.Token2022Inspector
import app.gatolana.mobile.solana.wire.LegacyMessageDecoder
import app.gatolana.mobile.wallet.IndependentVerificationGate
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import app.gatolana.mobile.wallet.SplRevokeInstructionBuilder
import app.gatolana.mobile.wallet.VerificationGateResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class WalletExposureScannerTest {

    companion object {
        private const val OWNER_WALLET = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"
        private const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        private const val PYUSD_MINT = "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo"
        private const val UNPRICED_MINT = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5"
        private const val TOKEN_ACC_USDC = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        private const val TOKEN_ACC_PYUSD = "AQpnYWP2z4HKAusQDrgVAjsUaG1mD6yMhH6jb2XEfZ8H"
        private const val TOKEN_ACC_UNPRICED = "49vKyWE3kpHpgVxofH2BMueYXN4ok7W4HwiXmLuUAr1A"
        private const val DELEGATE_A = "5nVxAXJ8JTLBjr6YeTaShT2Qi7TSr1oXMBsnGaRsvMMZ"
        private const val PERMANENT_DELEGATE = "6w64gdXHkjryGt8BqR4GVrcZsxT2otd5Gh6WuNB8kWuM"
        private const val CLOSE_AUTHORITY = "24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh"
        private const val RECENT_BLOCKHASH = "11111111111111111111111111111111"
    }

    private fun buildSplTokenAccountBytes(
        mint: String,
        owner: String,
        amount: ULong,
        delegateOption: Long = 0L,
        delegate: String? = null,
        state: Int = WalletExposureScanner.ACCOUNT_STATE_INITIALIZED,
        isNativeOption: Long = 0L,
        isNativeReserve: ULong = 0UL,
        delegatedAmount: ULong = 0UL,
        closeAuthorityOption: Long = 0L,
        closeAuthority: String? = null,
        trailingBytes: ByteArray = ByteArray(0),
    ): ByteArray {
        val writer = BorshWriter(165 + trailingBytes.size)
        writer.writeBytes(Base58Codec.decodePubkey(mint)) // 0..32
        writer.writeBytes(Base58Codec.decodePubkey(owner)) // 32..64
        writer.writeU64(amount) // 64..72
        writer.writeU32(delegateOption) // 72..76
        writer.writeBytes(delegate?.let(Base58Codec::decodePubkey) ?: ByteArray(32)) // 76..108
        writer.writeU8(state) // 108
        writer.writeU32(isNativeOption) // 109..113
        writer.writeU64(isNativeReserve) // 113..121
        writer.writeU64(delegatedAmount) // 121..129
        writer.writeU32(closeAuthorityOption) // 129..133
        writer.writeBytes(closeAuthority?.let(Base58Codec::decodePubkey) ?: ByteArray(32)) // 133..165
        if (trailingBytes.isNotEmpty()) {
            writer.writeBytes(trailingBytes)
        }
        return writer.toByteArray()
    }

    private fun buildMintBytes(
        decimals: Int,
        supply: ULong = 1_000_000_000_000UL,
        permanentDelegate: String? = null,
    ): ByteArray {
        val writer = BorshWriter(256)
        writer.writeU32(0L).writeBytes(ByteArray(32)) // mintAuthority = None
        writer.writeU64(supply)
        writer.writeU8(decimals)
        writer.writeU8(1) // isInitialized = true
        writer.writeU32(0L).writeBytes(ByteArray(32)) // freezeAuthority = None
        if (permanentDelegate != null) {
            writer.writeBytes(ByteArray(165 - 82)) // padding to byte 165
            writer.writeU8(Token2022Inspector.ACCOUNT_TYPE_MINT)
            writer.writeU16(Token2022ExtensionTags.PERMANENT_DELEGATE)
            writer.writeU16(32)
            writer.writeBytes(Base58Codec.decodePubkey(permanentDelegate))
        }
        return writer.toByteArray()
    }

    private fun encodeBase64(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    // -------------------------------------------------------------------------
    // 1. 165-byte SPL Token Account Layout Decoder Tests
    // -------------------------------------------------------------------------

    @Test
    fun decodes165ByteSplTokenAccountLayoutAndIgnoresStaleDelegateWhenOptionZero() {
        val raw = buildSplTokenAccountBytes(
            mint = USDC_MINT,
            owner = OWNER_WALLET,
            amount = 4_820_000_000UL,
            delegateOption = 1L,
            delegate = DELEGATE_A,
            state = WalletExposureScanner.ACCOUNT_STATE_INITIALIZED,
            delegatedAmount = 2_500_000_000UL,
            closeAuthorityOption = 1L,
            closeAuthority = CLOSE_AUTHORITY,
        )
        assertEquals(165, raw.size)

        val decoded = WalletExposureScanner.decodeTokenAccount(
            tokenAccountAddress = TOKEN_ACC_USDC,
            tokenProgramId = SolanaRpcClient.SPL_TOKEN_PROGRAM_ID,
            data = raw,
        )
        assertEquals(TOKEN_ACC_USDC, decoded.tokenAccountAddress)
        assertEquals(SolanaRpcClient.SPL_TOKEN_PROGRAM_ID, decoded.tokenProgramId)
        assertEquals(USDC_MINT, decoded.mint)
        assertEquals(OWNER_WALLET, decoded.owner)
        assertEquals(4_820_000_000UL, decoded.amount)
        assertEquals(1L, decoded.delegateOption)
        assertEquals(DELEGATE_A, decoded.delegate)
        assertTrue(decoded.hasDelegate)
        assertTrue(decoded.hasActiveDelegate)
        assertEquals(2_500_000_000UL, decoded.delegatedAmount)
        assertEquals(2_500_000_000UL, decoded.exposedRawAmount)
        assertEquals(CLOSE_AUTHORITY, decoded.closeAuthority)
        assertFalse(decoded.isFrozen)
        assertFalse(decoded.isUnlimitedDelegation)

        // When delegateOption == 0, stale bytes in 76..108 and 121..129 must be ignored
        val noDelegateRaw = buildSplTokenAccountBytes(
            mint = USDC_MINT,
            owner = OWNER_WALLET,
            amount = 1_000_000_000UL,
            delegateOption = 0L,
            delegate = DELEGATE_A,
            delegatedAmount = 999_000_000UL,
        )
        val noDelegate = WalletExposureScanner.decodeTokenAccount(
            tokenAccountAddress = TOKEN_ACC_USDC,
            tokenProgramId = SolanaRpcClient.SPL_TOKEN_PROGRAM_ID,
            data = noDelegateRaw,
        )
        assertFalse(noDelegate.hasDelegate)
        assertFalse(noDelegate.hasActiveDelegate)
        assertNull(noDelegate.delegate)
        assertEquals(0UL, noDelegate.delegatedAmount)
        assertEquals(0UL, noDelegate.exposedRawAmount)
    }

    @Test
    fun rejectsTruncatedAccountAndDecodesToken2022AccountWithTrailingExtensions() {
        var threw = false
        try {
            WalletExposureScanner.decodeTokenAccount(
                tokenAccountAddress = TOKEN_ACC_USDC,
                tokenProgramId = SolanaRpcClient.SPL_TOKEN_PROGRAM_ID,
                data = ByteArray(164),
            )
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Token account shorter than 165 bytes must throw IllegalArgumentException", threw)

        // Token-2022 account (> 165 bytes: AccountType=2 + TLV bytes)
        val token2022Raw = buildSplTokenAccountBytes(
            mint = PYUSD_MINT,
            owner = OWNER_WALLET,
            amount = 500_000_000UL,
            delegateOption = 1L,
            delegate = DELEGATE_A,
            delegatedAmount = ULong.MAX_VALUE,
            trailingBytes = byteArrayOf(2, 0, 0, 0, 0),
        )
        assertEquals(170, token2022Raw.size)
        val decoded = WalletExposureScanner.decodeTokenAccount(
            tokenAccountAddress = TOKEN_ACC_PYUSD,
            tokenProgramId = SolanaRpcClient.TOKEN_2022_PROGRAM_ID,
            data = token2022Raw,
        )
        assertTrue(decoded.isToken2022)
        assertTrue(decoded.isUnlimitedDelegation)
        assertEquals(500_000_000UL, decoded.exposedRawAmount)
    }

    // -------------------------------------------------------------------------
    // 2. Capped Exposure: balanceExposed = min(delegatedAmount, balance) * priceUsd
    // -------------------------------------------------------------------------

    @Test
    fun capsBalanceExposedAtMinOfDelegatedAmountAndBalance() = runBlocking {
        // Pure formula checks across all 3 regimes:
        // a) delegatedAmount < balance -> uses delegatedAmount
        assertEquals(
            250.0,
            WalletExposureScanner.computeBalanceExposedUsd(
                delegatedAmount = 250_000_000UL,
                balance = 1_000_000_000UL,
                decimals = 6,
                priceUsd = 1.0,
            )!!,
            0.0001,
        )
        // b) delegatedAmount > balance -> capped at balance
        assertEquals(
            1_000.0,
            WalletExposureScanner.computeBalanceExposedUsd(
                delegatedAmount = 5_000_000_000UL,
                balance = 1_000_000_000UL,
                decimals = 6,
                priceUsd = 1.0,
            )!!,
            0.0001,
        )
        // c) u64::MAX unlimited approval -> capped at balance (no signed-Long overflow)
        assertEquals(
            4_820.0,
            WalletExposureScanner.computeBalanceExposedUsd(
                delegatedAmount = ULong.MAX_VALUE,
                balance = 4_820_000_000UL,
                decimals = 6,
                priceUsd = 1.0,
            )!!,
            0.0001,
        )

        // End-to-end scanWallet with 2 SPL accounts:
        // Account 1: 4,820 USDC balance, u64::MAX delegate -> capped at $4,820.00
        // Account 2: 1,000 PYUSD balance, 250 PYUSD delegate -> $250.00
        val usdcAccB64 = encodeBase64(
            buildSplTokenAccountBytes(
                mint = USDC_MINT,
                owner = OWNER_WALLET,
                amount = 4_820_000_000UL,
                delegateOption = 1L,
                delegate = DELEGATE_A,
                delegatedAmount = ULong.MAX_VALUE,
            ),
        )
        val pyusdAccB64 = encodeBase64(
            buildSplTokenAccountBytes(
                mint = PYUSD_MINT,
                owner = OWNER_WALLET,
                amount = 1_000_000_000UL,
                delegateOption = 1L,
                delegate = DELEGATE_A,
                delegatedAmount = 250_000_000UL,
            ),
        )
        val usdcMintB64 = encodeBase64(buildMintBytes(decimals = 6))
        val pyusdMintB64 = encodeBase64(buildMintBytes(decimals = 6))

        val rpcTransport = object : RpcHttpTransport {
            override suspend fun postJson(url: String, body: String): RpcHttpResponse = when {
                body.contains("\"getBalance\"") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":100},"value":2000000000}}""",
                )
                body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.SPL_TOKEN_PROGRAM_ID) -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":2,"result":{"context":{"slot":100},"value":[
                        {"pubkey":"$TOKEN_ACC_USDC","account":{"data":["$usdcAccB64","base64"],"executable":false,"lamports":2039280,"owner":"${SolanaRpcClient.SPL_TOKEN_PROGRAM_ID}"}},
                        {"pubkey":"$TOKEN_ACC_PYUSD","account":{"data":["$pyusdAccB64","base64"],"executable":false,"lamports":2039280,"owner":"${SolanaRpcClient.SPL_TOKEN_PROGRAM_ID}"}}
                    ]}}""",
                )
                body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.TOKEN_2022_PROGRAM_ID) -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":3,"result":{"context":{"slot":100},"value":[]}}""",
                )
                body.contains("\"getMultipleAccounts\"") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":4,"result":{"context":{"slot":100},"value":[
                        {"data":["$usdcMintB64","base64"],"executable":false,"lamports":1461600,"owner":"${SolanaRpcClient.SPL_TOKEN_PROGRAM_ID}"},
                        {"data":["$pyusdMintB64","base64"],"executable":false,"lamports":1461600,"owner":"${SolanaRpcClient.SPL_TOKEN_PROGRAM_ID}"}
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
                    "${LocalSolanaPrimitives.WRAPPED_SOL_MINT}": {
                      "mint": "${LocalSolanaPrimitives.WRAPPED_SOL_MINT}",
                      "symbol": "SOL",
                      "name": "Solana",
                      "referencePriceUsd": 150.0,
                      "priceStatusMessage": "Reference price available",
                      "dataTier": "pro",
                      "sourceCluster": "mainnet-beta",
                      "fetchedAtIso": "2026-12-15T14:00:00Z",
                      "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" }
                    },
                    "$USDC_MINT": {
                      "mint": "$USDC_MINT",
                      "symbol": "USDC",
                      "name": "USD Coin",
                      "referencePriceUsd": 1.0,
                      "priceStatusMessage": "Reference price available",
                      "dataTier": "pro",
                      "sourceCluster": "mainnet-beta",
                      "fetchedAtIso": "2026-12-15T14:00:00Z",
                      "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" }
                    },
                    "$PYUSD_MINT": {
                      "mint": "$PYUSD_MINT",
                      "symbol": "PYUSD",
                      "name": "PayPal USD",
                      "referencePriceUsd": 1.0,
                      "priceStatusMessage": "Reference price available",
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

        val scanner = WalletExposureScanner(
            rpcClient = SolanaRpcClient(
                devnetRpcUrl = "https://devnet.test",
                mainnetRpcUrl = "https://mainnet.test",
                transport = rpcTransport,
            ),
            proxyApiClient = ProxyApiClient(baseUrl = "https://worker.test", transport = proxyTransport),
        )

        val summary = scanner.scanWallet(SolanaCluster.MAINNET_BETA, OWNER_WALLET)
        // Portfolio = 2 SOL ($300) + 4,820 USDC ($4,820) + 1,000 PYUSD ($1,000) = $6,120.00
        assertEquals(6_120.0, summary.portfolioUsd!!, 0.0001)
        assertEquals(2, summary.activeDelegateCount)
        // Balance exposed = min(u64::MAX, 4820)*$1 + min(250, 1000)*$1 = $5,070.00
        assertEquals(5_070.0, summary.balanceExposedUsd!!, 0.0001)
        assertEquals(0, summary.priceUnavailableCount)
        assertEquals(GatolanaContract.COINGECKO_ATTRIBUTION_TEXT, summary.attribution.text)

        // Highest USD exposure item is sorted first
        val first = summary.exposedItems[0]
        assertEquals(TOKEN_ACC_USDC, first.tokenAccountAddress)
        assertEquals(ExposureKind.SPL_DELEGATE, first.kind)
        assertTrue(first.canRevoke)
        assertTrue(first.isUnlimitedDelegation)
        assertEquals(4_820.0, first.balanceExposedUsd!!, 0.0001)
        assertEquals(RiskSeverity.CRITICAL, first.severity)

        val second = summary.exposedItems[1]
        assertEquals(TOKEN_ACC_PYUSD, second.tokenAccountAddress)
        assertEquals(250_000_000UL, second.exposedRawAmount)
        assertEquals(250.0, second.balanceExposedUsd!!, 0.0001)
        assertEquals(RiskSeverity.HIGH, second.severity)
    }

    // -------------------------------------------------------------------------
    // 3. Token-2022 Permanent Delegate Detection (via Token2022Inspector)
    // -------------------------------------------------------------------------

    @Test
    fun detectsToken2022PermanentDelegateAndDoesNotDoubleCountWithSplDelegate() = runBlocking {
        // Token-2022 account holds 500 PYUSD AND also has a partial 200 PYUSD SPL delegate;
        // mint itself carries Token-2022 Permanent Delegate extension (tag 12).
        val pyusdAccB64 = encodeBase64(
            buildSplTokenAccountBytes(
                mint = PYUSD_MINT,
                owner = OWNER_WALLET,
                amount = 500_000_000UL,
                delegateOption = 1L,
                delegate = DELEGATE_A,
                delegatedAmount = 200_000_000UL,
                trailingBytes = byteArrayOf(2),
            ),
        )
        val pyusdMintB64 = encodeBase64(
            buildMintBytes(
                decimals = 6,
                permanentDelegate = PERMANENT_DELEGATE,
            ),
        )

        val rpcTransport = object : RpcHttpTransport {
            override suspend fun postJson(url: String, body: String): RpcHttpResponse = when {
                body.contains("\"getBalance\"") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":200},"value":0}}""",
                )
                body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.SPL_TOKEN_PROGRAM_ID) -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":2,"result":{"context":{"slot":200},"value":[]}}""",
                )
                body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.TOKEN_2022_PROGRAM_ID) -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":3,"result":{"context":{"slot":200},"value":[
                        {"pubkey":"$TOKEN_ACC_PYUSD","account":{"data":["$pyusdAccB64","base64"],"executable":false,"lamports":2039280,"owner":"${SolanaRpcClient.TOKEN_2022_PROGRAM_ID}"}}
                    ]}}""",
                )
                body.contains("\"getMultipleAccounts\"") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":4,"result":{"context":{"slot":200},"value":[
                        {"data":["$pyusdMintB64","base64"],"executable":false,"lamports":1461600,"owner":"${SolanaRpcClient.TOKEN_2022_PROGRAM_ID}"}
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
                    "$PYUSD_MINT": {
                      "mint": "$PYUSD_MINT",
                      "symbol": "PYUSD",
                      "name": "PayPal USD",
                      "referencePriceUsd": 1.0,
                      "priceStatusMessage": "Reference price available",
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

        val scanner = WalletExposureScanner(
            rpcClient = SolanaRpcClient(
                devnetRpcUrl = "https://devnet.test",
                mainnetRpcUrl = "https://mainnet.test",
                transport = rpcTransport,
            ),
            proxyApiClient = ProxyApiClient(baseUrl = "https://worker.test", transport = proxyTransport),
        )

        val summary = scanner.scanWallet(SolanaCluster.MAINNET_BETA, OWNER_WALLET)
        assertEquals(2, summary.activeDelegateCount)
        assertEquals(1, summary.splDelegateCount)
        assertEquals(1, summary.permanentDelegateCount)
        assertEquals(1, summary.revocableDelegateCount)
        // Max exposed on the same account is $500 (never double-counted as $700)
        assertEquals(500.0, summary.balanceExposedUsd!!, 0.0001)
        assertEquals(500.0, summary.portfolioUsd!!, 0.0001)

        val permItem = summary.exposedItems.single { it.kind == ExposureKind.PERMANENT_DELEGATE }
        assertEquals(PERMANENT_DELEGATE, permItem.delegateAddress)
        assertFalse(permItem.canRevoke)
        assertEquals(RiskSeverity.CRITICAL, permItem.severity)
        assertEquals(500.0, permItem.balanceExposedUsd!!, 0.0001)

        // Attempting to build SPL Revoke from a non-revocable Permanent Delegate must fail loudly
        var refusedPermanentRevoke = false
        try {
            SplRevokeInstructionBuilder.buildFromExposureItem(
                item = permItem,
                cluster = SolanaCluster.MAINNET_BETA,
                recentBlockhash = RECENT_BLOCKHASH,
            )
        } catch (_: IllegalArgumentException) {
            refusedPermanentRevoke = true
        }
        assertTrue(refusedPermanentRevoke)
    }

    // -------------------------------------------------------------------------
    // 4. Missing CoinGecko Prices Stay Null -> "Price unavailable", Never $0.00
    // -------------------------------------------------------------------------

    @Test
    fun missingCoinGeckoPricesRemainNullAndNeverCollapseToZeroDollar() = runBlocking {
        val unpricedAccB64 = encodeBase64(
            buildSplTokenAccountBytes(
                mint = UNPRICED_MINT,
                owner = OWNER_WALLET,
                amount = 1_000_000_000UL,
                delegateOption = 1L,
                delegate = DELEGATE_A,
                delegatedAmount = ULong.MAX_VALUE,
            ),
        )
        val unpricedMintB64 = encodeBase64(buildMintBytes(decimals = 6))

        val rpcTransport = object : RpcHttpTransport {
            override suspend fun postJson(url: String, body: String): RpcHttpResponse = when {
                body.contains("\"getBalance\"") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":300},"value":0}}""",
                )
                body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.SPL_TOKEN_PROGRAM_ID) -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":2,"result":{"context":{"slot":300},"value":[
                        {"pubkey":"$TOKEN_ACC_UNPRICED","account":{"data":["$unpricedAccB64","base64"],"executable":false,"lamports":2039280,"owner":"${SolanaRpcClient.SPL_TOKEN_PROGRAM_ID}"}}
                    ]}}""",
                )
                body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.TOKEN_2022_PROGRAM_ID) -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":3,"result":{"context":{"slot":300},"value":[]}}""",
                )
                body.contains("\"getMultipleAccounts\"") -> RpcHttpResponse(
                    200,
                    """{"jsonrpc":"2.0","id":4,"result":{"context":{"slot":300},"value":[
                        {"data":["$unpricedMintB64","base64"],"executable":false,"lamports":1461600,"owner":"${SolanaRpcClient.SPL_TOKEN_PROGRAM_ID}"}
                    ]}}""",
                )
                else -> RpcHttpResponse(500, "{}")
            }
        }

        // Upstream returns referencePriceUsd = 0.0 -> ProxyApiClient sanitizes to null, never $0.00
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
                  "tier": "keyless",
                  "tokens": {
                    "$UNPRICED_MINT": {
                      "mint": "$UNPRICED_MINT",
                      "symbol": "MYST",
                      "referencePriceUsd": 0.0,
                      "priceStatusMessage": "",
                      "dataTier": "keyless",
                      "sourceCluster": "mainnet-beta",
                      "fetchedAtIso": "2026-12-15T14:00:00Z",
                      "attribution": { "text": "", "url": "" }
                    }
                  },
                  "attribution": { "text": "", "url": "" }
                }
                """.trimIndent(),
            )
        }

        val scanner = WalletExposureScanner(
            rpcClient = SolanaRpcClient(
                devnetRpcUrl = "https://devnet.test",
                mainnetRpcUrl = "https://mainnet.test",
                transport = rpcTransport,
            ),
            proxyApiClient = ProxyApiClient(baseUrl = "https://worker.test", transport = proxyTransport),
        )

        val summary = scanner.scanWallet(SolanaCluster.MAINNET_BETA, OWNER_WALLET)
        assertNull("Unpriced holdings must keep portfolioUsd == null, never $0.00", summary.portfolioUsd)
        assertNull("Unpriced exposure must keep balanceExposedUsd == null, never $0.00", summary.balanceExposedUsd)
        assertEquals(1, summary.activeDelegateCount)
        assertEquals(1, summary.priceUnavailableCount)
        assertEquals(GatolanaContract.COINGECKO_ATTRIBUTION_TEXT, summary.attribution.text)

        val item = summary.exposedItems.single()
        assertNull(item.priceUsd)
        assertNull(item.balanceUsd)
        assertNull(item.balanceExposedUsd)
        assertTrue(item.isPriceUnavailable)
        assertEquals(WalletExposureScanner.PRICE_UNAVAILABLE_LABEL, item.priceUnavailableReason)
    }

    // -------------------------------------------------------------------------
    // 5. SolanaRpcClient getTokenAccountsByOwner & getAllOwnerTokenAccounts
    // -------------------------------------------------------------------------

    @Test
    fun solanaRpcClientQueriesBothSplTokenAndToken2022AndBalanceLamports() = runBlocking {
        val splBytes = buildSplTokenAccountBytes(USDC_MINT, OWNER_WALLET, 100UL)
        val t22Bytes = buildSplTokenAccountBytes(PYUSD_MINT, OWNER_WALLET, 200UL)
        val seenBodies = mutableListOf<String>()

        val transport = object : RpcHttpTransport {
            override suspend fun postJson(url: String, body: String): RpcHttpResponse {
                seenBodies.add(body)
                return when {
                    body.contains("\"getBalance\"") -> RpcHttpResponse(
                        200,
                        """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":42},"value":123456789}}""",
                    )
                    body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.SPL_TOKEN_PROGRAM_ID) -> {
                        assertTrue(body.contains("\"encoding\":\"base64\""))
                        RpcHttpResponse(
                            200,
                            """{"jsonrpc":"2.0","id":2,"result":{"context":{"slot":42},"value":[
                                {"pubkey":"$TOKEN_ACC_USDC","account":{"data":["${encodeBase64(splBytes)}","base64"],"executable":false,"lamports":2039280,"owner":"${SolanaRpcClient.SPL_TOKEN_PROGRAM_ID}"}}
                            ]}}""",
                        )
                    }
                    body.contains("\"getTokenAccountsByOwner\"") && body.contains(SolanaRpcClient.TOKEN_2022_PROGRAM_ID) -> {
                        assertTrue(body.contains("\"encoding\":\"base64\""))
                        RpcHttpResponse(
                            200,
                            """{"jsonrpc":"2.0","id":3,"result":{"context":{"slot":42},"value":[
                                {"pubkey":"$TOKEN_ACC_PYUSD","account":{"data":["${encodeBase64(t22Bytes)}","base64"],"executable":false,"lamports":2039280,"owner":"${SolanaRpcClient.TOKEN_2022_PROGRAM_ID}"}}
                            ]}}""",
                        )
                    }
                    else -> RpcHttpResponse(500, "{}")
                }
            }
        }

        val rpc = SolanaRpcClient(
            devnetRpcUrl = "https://devnet.test",
            mainnetRpcUrl = "https://mainnet.test",
            transport = transport,
        )

        assertEquals(123456789L, rpc.getBalanceLamports(SolanaCluster.MAINNET_BETA, OWNER_WALLET))

        val allAccounts = rpc.getAllOwnerTokenAccounts(SolanaCluster.MAINNET_BETA, OWNER_WALLET)
        assertEquals(2, allAccounts.size)
        assertEquals(TOKEN_ACC_USDC, allAccounts[0].address)
        assertEquals(SolanaRpcClient.SPL_TOKEN_PROGRAM_ID, allAccounts[0].owner)
        assertTrue(allAccounts[0].data.contentEquals(splBytes))

        assertEquals(TOKEN_ACC_PYUSD, allAccounts[1].address)
        assertEquals(SolanaRpcClient.TOKEN_2022_PROGRAM_ID, allAccounts[1].owner)
        assertTrue(allAccounts[1].data.contentEquals(t22Bytes))

        assertTrue(seenBodies.any { it.contains(SolanaRpcClient.SPL_TOKEN_PROGRAM_ID) })
        assertTrue(seenBodies.any { it.contains(SolanaRpcClient.TOKEN_2022_PROGRAM_ID) })
    }

    // -------------------------------------------------------------------------
    // 6. SPL Token & Token-2022 Revoke Opcode 5 + NormalizedReviewModel + Gate
    // -------------------------------------------------------------------------

    @Test
    fun buildsSplAndToken2022RevokeOpcode5AndPassesIndependentVerificationGate() = runBlocking {
        val programs = listOf(
            LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID to TOKEN_ACC_USDC,
            LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID to TOKEN_ACC_PYUSD,
        )

        val dummyRpc = SolanaRpcClient(
            devnetRpcUrl = "https://devnet.test",
            mainnetRpcUrl = "https://mainnet.test",
            transport = object : RpcHttpTransport {
                override suspend fun postJson(url: String, body: String): RpcHttpResponse =
                    RpcHttpResponse(500, "{}")
            },
        )
        val verificationGate = IndependentVerificationGate(dummyRpc)

        for ((programId, tokenAcc) in programs) {
            val built = SplRevokeInstructionBuilder.build(
                cluster = SolanaCluster.DEVNET,
                tokenAccount = tokenAcc,
                owner = OWNER_WALLET,
                recentBlockhash = RECENT_BLOCKHASH,
                tokenProgramId = programId,
                mint = USDC_MINT,
                tokenSymbol = "USDC",
                revokedDelegate = DELEGATE_A,
                exposedAmountUi = "4820",
                balanceExposedUsd = 4_820.0,
            )

            // Verify instruction spec: opcode 5, accounts [tokenAccount writable, owner signer]
            assertEquals(programId, built.instruction.programId)
            assertEquals(1, built.instruction.data.size)
            assertEquals(5.toByte(), built.instruction.data[0])
            assertEquals(2, built.instruction.accounts.size)

            val acc0 = built.instruction.accounts[0]
            assertEquals(tokenAcc, acc0.pubkey)
            assertFalse(acc0.isSigner)
            assertTrue(acc0.isWritable)

            val acc1 = built.instruction.accounts[1]
            assertEquals(OWNER_WALLET, acc1.pubkey)
            assertTrue(acc1.isSigner)
            assertFalse(acc1.isWritable)

            // Decode compiled legacy wire bytes independently via LegacyMessageDecoder
            assertTrue(built.unsignedTransactionBytes.size <= LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES)
            val decodedLegacy = LegacyMessageDecoder.decodeTransaction(built.unsignedTransactionBytes)
            assertEquals(1, decodedLegacy.message.header.numRequiredSignatures)
            assertEquals(RECENT_BLOCKHASH, decodedLegacy.message.recentBlockhash)
            assertEquals(1, decodedLegacy.message.instructions.size)

            val wireIx = decodedLegacy.message.instructions.single()
            assertEquals(programId, decodedLegacy.message.accountKeys[wireIx.programIdIndex])
            assertTrue(byteArrayOf(5).contentEquals(wireIx.data))
            assertEquals(2, wireIx.accountKeyIndexes.size)
            assertEquals(tokenAcc, decodedLegacy.message.accountKeys[wireIx.accountKeyIndexes[0]])
            assertEquals(OWNER_WALLET, decodedLegacy.message.accountKeys[wireIx.accountKeyIndexes[1]])

            // Verify NormalizedReviewModel structure
            val review = built.reviewModel
            assertEquals(SolanaCluster.DEVNET, review.cluster)
            assertEquals(TransactionCategory.PERMISSION_CHANGE, review.category)
            assertTrue(review.verifiedLocallyOnDevice)
            assertTrue(review.assetChanges.isEmpty())
            assertEquals(listOf(programId), review.programIds)
            assertEquals(1, review.proposalPermissionChanges.size)
            assertEquals("DELEGATE_REVOKE", review.proposalPermissionChanges.single().kind)
            assertEquals(DELEGATE_A, review.proposalPermissionChanges.single().authorityAddress)
            assertNotNull(review.headline)

            // Verify IndependentVerificationGate accepts the Revoke transaction for MWA signing
            val gateResult = verificationGate.verifyRawTransactionBeforeSigning(
                cluster = SolanaCluster.DEVNET,
                reviewedModel = review,
                signerWallet = OWNER_WALLET,
                unsignedTxBytes = built.unsignedTransactionBytes,
            )
            assertTrue(
                "Revoke transaction must pass IndependentVerificationGate, got: $gateResult",
                gateResult is VerificationGateResult.Verified,
            )
        }
    }
}
