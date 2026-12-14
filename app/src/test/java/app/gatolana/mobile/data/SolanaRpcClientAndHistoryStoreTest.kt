package app.gatolana.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SolanaRpcClientAndHistoryStoreTest {

    // -------------------------------------------------------------------------
    // GateIntentParser tests
    // -------------------------------------------------------------------------

    @Test
    fun gateIntentParserRoutesProposalUriAndMintHighlightsProperly() {
        val proposalTarget = GateIntentParser.parse(
            "gatolana://proposal?multisig=GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB&index=2&cluster=devnet",
        )
        assertTrue(proposalTarget is GateTarget.SquadsProposal)
        val prop = proposalTarget as GateTarget.SquadsProposal
        assertEquals("GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB", prop.multisigPda)
        assertEquals("2", prop.transactionIndex)
        assertEquals(SolanaCluster.DEVNET, prop.cluster)

        // Highlighted text from Telegram / X -> P0 Mainnet Token Inspection
        val telegramHighlight = GateIntentParser.parse(
            "Check this token mint EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v before swapping!",
        )
        assertTrue(telegramHighlight is GateTarget.TokenInspection)
        val tok = telegramHighlight as GateTarget.TokenInspection
        assertEquals("EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", tok.mint)
        assertEquals(SolanaCluster.MAINNET_BETA, tok.cluster)

        // Solana Pay URI
        val solanaPay = GateIntentParser.parse(
            "solana:24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh?amount=0.25&spl-token=EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v&label=Coffee&cluster=devnet",
        )
        assertTrue(solanaPay is GateTarget.SolanaPayRequest)
        val pay = solanaPay as GateTarget.SolanaPayRequest
        assertEquals("24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh", pay.recipient)
        assertEquals("0.25", pay.amount)
        assertEquals("EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", pay.splTokenMint)
        assertEquals("Coffee", pay.label)

        // External Solana Pay transaction URL must NOT be blind-signed
        val blindSignAttempt = GateIntentParser.parse("solana:https://untrusted.example/tx")
        assertTrue(blindSignAttempt is GateTarget.Unsupported)

        // Non-Solana plain text
        val invalid = GateIntentParser.parse("hello world not a pubkey")
        assertTrue(invalid is GateTarget.Unsupported)
    }

    // -------------------------------------------------------------------------
    // HistoryStore tests
    // -------------------------------------------------------------------------

    @Test
    fun historyStorePersistsUpdatesAndFormatsExplorerUrls() {
        val backing = InMemoryKeyValueStorage()
        val store = HistoryStore(backing, maxEntries = 5)

        val e1 = store.record(
            HistoryEntry(
                id = "entry-1",
                timestampEpochMs = 1000L,
                cluster = SolanaCluster.DEVNET,
                entryType = HistoryEntryType.PROPOSAL_VOTE,
                title = "Trap Proposal",
                subtitle = "Multisig #1",
                actionTaken = "REJECT",
                proposalPda = "49vKyWE3kpHpgVxofH2BMueYXN4ok7W4HwiXmLuUAr1A",
                submissionState = SubmissionState.AWAITING_WALLET,
                verifiedLocallyOnDevice = true,
            ),
        )
        assertEquals(
            "https://explorer.solana.com/address/49vKyWE3kpHpgVxofH2BMueYXN4ok7W4HwiXmLuUAr1A?cluster=devnet",
            e1.explorerUrl(),
        )

        val updated = store.updateSubmission(
            id = "entry-1",
            submissionState = SubmissionState.CONFIRMED,
            signature = "5xMockSig1111111111111111111111111111111111111111111",
        )
        assertEquals(SubmissionState.CONFIRMED, updated?.submissionState)
        assertEquals(
            "https://explorer.solana.com/tx/5xMockSig1111111111111111111111111111111111111111111?cluster=devnet",
            updated?.explorerUrl(),
        )

        // Mainnet explorer URL omits ?cluster=devnet
        val mainnetEntry = store.record(
            HistoryEntry(
                id = "entry-2",
                timestampEpochMs = 2000L,
                cluster = SolanaCluster.MAINNET_BETA,
                entryType = HistoryEntryType.TOKEN_INSPECTION,
                title = "USDC",
                subtitle = "spl-token",
                actionTaken = "INSPECT",
                mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
            ),
        )
        assertEquals(
            "https://explorer.solana.com/address/EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
            mainnetEntry.explorerUrl(),
        )

        // Reload from persisted backing storage
        val reloaded = HistoryStore(backing, maxEntries = 5)
        assertEquals(2, reloaded.entries.value.size)
        assertEquals("entry-2", reloaded.entries.value[0].id)
        assertEquals(SubmissionState.CONFIRMED, reloaded.entries.value[1].submissionState)

        // Demo session persistence is isolated by judge wallet
        reloaded.saveLastDemoSession("demo_123", "WalletA")
        assertEquals("demo_123", reloaded.getLastDemoSession("WalletA"))
        assertNull(reloaded.getLastDemoSession("WalletB"))
    }

    // -------------------------------------------------------------------------
    // SolanaRpcClient tests
    // -------------------------------------------------------------------------

    @Test
    fun solanaRpcClientParsesAccountsBlockhashAndConfirmationOutcomes() = runBlocking {
        val sampleData = byteArrayOf(1, 2, 3, 4)
        val b64 = Base64.getEncoder().encodeToString(sampleData)
        var statusCallCount = 0

        val transport = object : RpcHttpTransport {
            override suspend fun postJson(url: String, body: String): RpcHttpResponse {
                return when {
                    body.contains("getGenesisHash") -> RpcHttpResponse(
                        200,
                        """{"jsonrpc":"2.0","id":1,"result":"${SolanaRpcClient.DEVNET_GENESIS_HASH}"}""",
                    )
                    body.contains("getLatestBlockhash") -> RpcHttpResponse(
                        200,
                        """{"jsonrpc":"2.0","id":2,"result":{"context":{"slot":100},"value":{"blockhash":"11111111111111111111111111111111","lastValidBlockHeight":200}}}""",
                    )
                    body.contains("getMultipleAccounts") -> RpcHttpResponse(
                        200,
                        """{"jsonrpc":"2.0","id":3,"result":{"context":{"slot":101},"value":[{"data":["$b64","base64"],"executable":false,"lamports":5000,"owner":"SQDS4ep65T869zMMBKyuUq6aD6EgTu8psMjkvj52pCf"},null]}}""",
                    )
                    body.contains("getSignatureStatuses") -> {
                        statusCallCount++
                        when {
                            body.contains("sig_ok") -> RpcHttpResponse(
                                200,
                                """{"jsonrpc":"2.0","id":4,"result":{"context":{"slot":102},"value":[{"slot":102,"confirmations":1,"err":null,"confirmationStatus":"confirmed"}]}}""",
                            )
                            body.contains("sig_fail") -> RpcHttpResponse(
                                200,
                                """{"jsonrpc":"2.0","id":4,"result":{"context":{"slot":102},"value":[{"slot":102,"confirmations":0,"err":{"InstructionError":[0,{"Custom":6001}]},"confirmationStatus":"confirmed"}]}}""",
                            )
                            else -> RpcHttpResponse(
                                200,
                                """{"jsonrpc":"2.0","id":4,"result":{"context":{"slot":102},"value":[null]}}""",
                            )
                        }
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

        assertEquals(SolanaRpcClient.DEVNET_GENESIS_HASH, rpc.getGenesisHash(SolanaCluster.DEVNET))
        val bh = rpc.getLatestBlockhash(SolanaCluster.DEVNET)
        assertEquals(200L, bh.lastValidBlockHeight)

        val accounts = rpc.getMultipleAccounts(SolanaCluster.DEVNET, listOf("Addr1", "Addr2"))
        assertEquals(2, accounts.size)
        assertTrue(accounts[0]!!.data.contentEquals(sampleData))
        assertNull(accounts[1])

        val confirmed = rpc.pollConfirmation(SolanaCluster.DEVNET, "sig_ok", maxAttempts = 2, pollDelayMs = 1L)
        assertTrue(confirmed is ConfirmationOutcome.Confirmed)
        assertEquals(102L, (confirmed as ConfirmationOutcome.Confirmed).slot)

        val failed = rpc.pollConfirmation(SolanaCluster.DEVNET, "sig_fail", maxAttempts = 2, pollDelayMs = 1L)
        assertTrue(failed is ConfirmationOutcome.FailedOnChain)

        val unknown = rpc.pollConfirmation(SolanaCluster.DEVNET, "sig_missing", maxAttempts = 2, pollDelayMs = 1L)
        assertTrue(unknown is ConfirmationOutcome.Unknown)
    }
}
