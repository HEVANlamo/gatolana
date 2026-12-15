package app.gatolana.mobile.data

import androidx.activity.ComponentActivity
import app.gatolana.mobile.wallet.IndependentVerificationGate
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import app.gatolana.mobile.wallet.SeekerWalletManager
import app.gatolana.mobile.wallet.VerificationGateResult
import app.gatolana.mobile.wallet.WalletAdapterBridge
import com.solanamobile.seekerconnect.SeekerAccount
import com.solanamobile.seekerconnect.SeekerConnectException
import com.solanamobile.seekerconnect.SeekerWalletCapabilities
import com.solanamobile.seekerconnect.StoredAuthorization
import com.solanamobile.seekerconnect.WalletAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class IndependentVerificationGateAndWalletManagerTest {

    companion object {
        private const val MULTISIG_PDA = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        private const val VAULT_PDA = "AQpnYWP2z4HKAusQDrgVAjsUaG1mD6yMhH6jb2XEfZ8H"
        private const val MEMBER_0 = "CxEBhiw7fdGiV4pRPKJaDVuw7CJrDUmggxPP7HzbuQjq"
        private const val MEMBER_1 = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"
        private const val PROPOSAL_2_PDA = "49vKyWE3kpHpgVxofH2BMueYXN4ok7W4HwiXmLuUAr1A"
        private const val VAULT_TX_2_PDA = "GCMqQ9eUZikC39RBhsrxYkwyuwnJYqvjKGhKAKnNKBbV"
        private const val VAULT_TX_3_PDA = "AAmf5AatahRFckmN3AjqsfKStQYUpBDRdRTM7CZpvuBk"
        private const val TRAP_MINT = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5"
        private const val BLOCKHASH = "11111111111111111111111111111111"
    }

    private fun readVector(name: String): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream(name)
        assertNotNull("Missing test vector: $name", stream)
        return stream!!.use { it.readBytes() }
    }

    @Test
    fun localPrimitivesMatchAllNineOfficialTestVectorsByteForByte() {
        // 1. Multisig + PDA derivation
        val multisig = LocalSolanaPrimitives.decodeMultisigAccount(readVector("multisig_2of2.bin"))
        assertEquals(2, multisig.threshold)
        assertEquals(300L, multisig.timeLock)
        assertEquals(4UL, multisig.transactionIndex)
        assertEquals(1UL, multisig.staleTransactionIndex)
        assertEquals(2, multisig.members.size)
        assertEquals(7, multisig.members[0].permissionMask)
        assertEquals(6, multisig.members[1].permissionMask)
        assertEquals(MULTISIG_PDA, LocalSolanaPrimitives.deriveMultisigPda(multisig.createKey).first)
        assertEquals(VAULT_PDA, LocalSolanaPrimitives.deriveVaultPda(MULTISIG_PDA, 0).first)

        // 2-4. Proposals (Active, Approved, Rejected) + PDA derivation
        val propActive = LocalSolanaPrimitives.decodeProposalAccount(readVector("proposal_active.bin"))
        assertEquals(1, propActive.statusTag)
        assertEquals(2UL, propActive.transactionIndex)
        assertEquals(listOf(MEMBER_0), propActive.approved)
        assertEquals(PROPOSAL_2_PDA, LocalSolanaPrimitives.deriveProposalPda(MULTISIG_PDA, 2UL).first)

        val propApproved = LocalSolanaPrimitives.decodeProposalAccount(readVector("proposal_approved.bin"))
        assertEquals(3, propApproved.statusTag)
        assertEquals(listOf(MEMBER_0, MEMBER_1), propApproved.approved)

        val propRejected = LocalSolanaPrimitives.decodeProposalAccount(readVector("proposal_rejected.bin"))
        assertEquals(2, propRejected.statusTag)
        assertEquals(listOf(MEMBER_1), propRejected.rejected)

        // 5-6. VaultTransactions (clean & trap with ephemeralSignerBumps = [251])
        val vtClean = LocalSolanaPrimitives.decodeVaultTransactionAccount(readVector("vault_tx_clean.bin"))
        assertEquals(3UL, vtClean.index)
        assertEquals(emptyList<Int>(), vtClean.ephemeralSignerBumps)
        assertEquals(1, vtClean.instructions.size)
        assertEquals(VAULT_TX_3_PDA, LocalSolanaPrimitives.deriveVaultTransactionPda(MULTISIG_PDA, 3UL).first)

        val vtTrap = LocalSolanaPrimitives.decodeVaultTransactionAccount(readVector("vault_tx_trap.bin"))
        assertEquals(2UL, vtTrap.index)
        assertEquals(listOf(251), vtTrap.ephemeralSignerBumps)
        assertEquals(2, vtTrap.instructions.size)
        assertEquals(VAULT_TX_2_PDA, LocalSolanaPrimitives.deriveVaultTransactionPda(MULTISIG_PDA, 2UL).first)

        // 7. Token-2022 Trap Mint (82B + byte 165 + TLV tags 1, 12, 6)
        val mint = LocalSolanaPrimitives.decodeTokenMint(readVector("token2022_trap_mint.bin"))
        assertEquals(6, mint.decimals)
        assertEquals(1_000_000_000_000UL, mint.supply)
        assertTrue(mint.isToken2022WithExtensions)
        assertEquals(500, mint.transferFeeBps)
        assertEquals(50_000_000UL, mint.transferFeeMaximumRaw)
        assertEquals("8K2J4f8jETiUXZjMbqaGrFTWLQnhDVMQZuBwm2ujfhDy", mint.permanentDelegate)
        assertEquals(2, mint.defaultAccountState)
        assertEquals(listOf(1, 12, 6), mint.extensionTags)

        // 8-9. Wire Legacy & Versioned v0
        val legacyWire = LocalSolanaPrimitives.decodeWireTransaction(readVector("wire_legacy_tx.bin"))
        assertFalse(legacyWire.isVersionedV0)
        assertEquals(1, legacyWire.signatureCount)
        assertEquals(65, legacyWire.messageOffset)
        assertEquals(1, legacyWire.instructions.size)

        val v0Wire = LocalSolanaPrimitives.decodeWireTransaction(readVector("wire_v0_tx.bin"))
        assertTrue(v0Wire.isVersionedV0)
        assertEquals(1, v0Wire.signatureCount)
        assertEquals(65, v0Wire.messageOffset)
        assertEquals(1, v0Wire.addressTableLookups.size)
    }

    @Test
    fun combineApproveAndExecuteEnforcesAllFourRequiredConditions() {
        val baseLifecycle = ProposalLifecycleModel(
            proposalStatus = ProposalStatus.ACTIVE,
            executionState = ExecutionState.NOT_APPROVED,
            submissionState = SubmissionState.IDLE,
            memberPermissions = MemberPermissions(canInitiate = false, canVote = true, canExecute = true),
            isStale = false,
            hasVoted = false,
            threshold = 2,
            approvalsCount = 1,
            rejectionsCount = 0,
            cancellationsCount = 0,
            timeLockSeconds = 0L,
        )

        // All conditions met & <= 1232 bytes -> combine allowed
        assertTrue(IndependentVerificationGate.shouldCombineApproveAndExecute(baseLifecycle, serializedTxByteLength = 512))
        assertTrue(IndependentVerificationGate.shouldCombineApproveAndExecute(baseLifecycle, serializedTxByteLength = 1232))

        // Serialized tx > 1232 bytes -> forbidden (must use 2-step)
        assertFalse(IndependentVerificationGate.shouldCombineApproveAndExecute(baseLifecycle, serializedTxByteLength = 1233))

        // Timelock > 0 -> forbidden (must use 2-step)
        assertFalse(IndependentVerificationGate.shouldCombineApproveAndExecute(baseLifecycle.copy(timeLockSeconds = 300L), 400))

        // Vote-only member (canExecute = false) -> forbidden
        assertFalse(
            IndependentVerificationGate.shouldCombineApproveAndExecute(
                baseLifecycle.copy(memberPermissions = MemberPermissions(canVote = true, canExecute = false)),
                400,
            ),
        )

        // Threshold NOT met with this vote (0 + 1 < 2) -> forbidden
        assertFalse(IndependentVerificationGate.shouldCombineApproveAndExecute(baseLifecycle.copy(approvalsCount = 0), 400))

        // Stale proposal -> forbidden
        assertFalse(IndependentVerificationGate.shouldCombineApproveAndExecute(baseLifecycle.copy(isStale = true), 400))
    }

    @Test
    fun independentVerificationGateReconstructsTrapAndRefusesDivergentWorkerOrTamperedWire() = runBlocking {
        val rpc = createVectorBackedRpc(
            accountsByAddress = mapOf(
                MULTISIG_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("multisig_2of2.bin")),
                PROPOSAL_2_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("proposal_active.bin")),
                VAULT_TX_2_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("vault_tx_trap.bin")),
                TRAP_MINT to (LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID to readVector("token2022_trap_mint.bin")),
            ),
        )
        val gate = IndependentVerificationGate(rpc)

        // 1. Independent on-chain reconstruction separates existing permissions vs proposal changes
        val reconstructed = gate.reconstructOnChainProposal(
            cluster = SolanaCluster.DEVNET,
            multisigPda = MULTISIG_PDA,
            transactionIndex = 2UL,
            memberWallet = MEMBER_1,
        )
        val review = reconstructed.review
        assertTrue(review.verifiedLocallyOnDevice)
        assertEquals(TransactionCategory.MULTI_ACTION, review.category)
        assertEquals(1, review.assetChanges.size)
        assertEquals("1000", review.assetChanges.single().requestedAmountUi)
        assertEquals(1, review.proposalPermissionChanges.size)
        assertEquals("DELEGATE_APPROVAL", review.proposalPermissionChanges.single().kind)
        assertTrue(review.existingTokenPermissions.any { it.kind == "TRANSFER_FEE_CONFIG" && it.transferFeeBps == 500 })
        assertTrue(review.existingTokenPermissions.any { it.kind == "PERMANENT_DELEGATE" })
        assertTrue(review.existingTokenPermissions.any { it.kind == "DEFAULT_ACCOUNT_STATE_FROZEN" })

        // 2. Valid local Reject tx passes gate cleanly
        val validRejectTx = LocalSolanaPrimitives.buildLocalSquadsVoteTransaction(
            multisigPda = MULTISIG_PDA,
            proposalPda = PROPOSAL_2_PDA,
            memberWallet = MEMBER_1,
            discriminator = LocalSolanaPrimitives.IX_PROPOSAL_REJECT_DISC,
            recentBlockhash = BLOCKHASH,
        )
        val passResult = gate.verifyBeforeSigning(
            cluster = SolanaCluster.DEVNET,
            reviewedModel = review,
            memberWallet = MEMBER_1,
            requestedAction = VoteAction.REJECT,
            expectExecuteIncluded = false,
            unsignedTxBytes = validRejectTx,
        )
        assertTrue("Expected valid Reject tx to pass gate, got $passResult", passResult is VerificationGateResult.Verified)

        // 3. Tampered wire tx: User chose REJECT, but bytes contain proposalApprove -> REFUSED!
        val sneakyApproveTx = LocalSolanaPrimitives.buildLocalSquadsVoteTransaction(
            multisigPda = MULTISIG_PDA,
            proposalPda = PROPOSAL_2_PDA,
            memberWallet = MEMBER_1,
            discriminator = LocalSolanaPrimitives.IX_PROPOSAL_APPROVE_DISC,
            recentBlockhash = BLOCKHASH,
        )
        val tamperedResult = gate.verifyBeforeSigning(
            cluster = SolanaCluster.DEVNET,
            reviewedModel = review,
            memberWallet = MEMBER_1,
            requestedAction = VoteAction.REJECT,
            expectExecuteIncluded = false,
            unsignedTxBytes = sneakyApproveTx,
        )
        assertTrue(tamperedResult is VerificationGateResult.Refused)
        assertTrue((tamperedResult as VerificationGateResult.Refused).discrepancies.any { it.code == "ACTION_MISMATCH" })

        // 4. Divergent Worker review that hid the delegate approval -> REFUSED!
        val dishonestWorkerReview = review.copy(
            verifiedLocallyOnDevice = false,
            proposalPermissionChanges = emptyList(),
        )
        val divergentResult = gate.verifyBeforeSigning(
            cluster = SolanaCluster.DEVNET,
            reviewedModel = review,
            memberWallet = MEMBER_1,
            requestedAction = VoteAction.REJECT,
            expectExecuteIncluded = false,
            unsignedTxBytes = validRejectTx,
            workerReviewToCrossCheck = dishonestWorkerReview,
        )
        assertTrue(divergentResult is VerificationGateResult.Refused)
        assertTrue(
            (divergentResult as VerificationGateResult.Refused).discrepancies.any {
                it.code == "HIDDEN_PERMISSION_CHANGE"
            },
        )
    }

    @Test
    fun walletManagerTracksSubmissionStatesAndFallsBackToTwoStepWhenCombinedExceeds1232Bytes() = runBlocking {
        // Patch multisig_2of2.bin copy to timeLock = 0 so combine is eligible on-chain
        val zeroTimelockMultisig = readVector("multisig_2of2.bin").copyOf().apply {
            // timeLock u32 LE is at offset 8 + 32 + 32 + 2 = 74
            this[74] = 0
            this[75] = 0
            this[76] = 0
            this[77] = 0
        }
        val rpc = createVectorBackedRpc(
            accountsByAddress = mapOf(
                MULTISIG_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to zeroTimelockMultisig),
                PROPOSAL_2_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("proposal_active.bin")),
                VAULT_TX_2_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("vault_tx_trap.bin")),
                TRAP_MINT to (LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID to readVector("token2022_trap_mint.bin")),
            ),
            confirmationBehavior = "confirmed",
        )
        val gate = IndependentVerificationGate(rpc)
        val review = gate.reconstructOnChainProposal(
            cluster = SolanaCluster.DEVNET,
            multisigPda = MULTISIG_PDA,
            transactionIndex = 2UL,
            memberWallet = MEMBER_1,
        ).review

        // Worker returns an oversized (> 1232 bytes) combined tx -> SeekerWalletManager MUST fall back to 2-step local Approve!
        val oversizedTxBase64 = Base64.getEncoder().encodeToString(ByteArray(1300) { 1 })
        val proxyClient = ProxyApiClient(
            baseUrl = "https://worker.test",
            transport = object : ProxyHttpTransport {
                override suspend fun request(method: String, url: String, jsonBody: String?, readTimeoutMs: Int): ProxyHttpResponse {
                    return ProxyHttpResponse(
                        statusCode = 200,
                        body = """
                            {
                              "ok": true,
                              "cluster": "devnet",
                              "multisigPda": "$MULTISIG_PDA",
                              "proposalPda": "$PROPOSAL_2_PDA",
                              "transactionIndex": "2",
                              "action": "APPROVE",
                              "includesExecute": true,
                              "unsignedTransactionBase64": "$oversizedTxBase64",
                              "serializedByteLength": 1300,
                              "recentBlockhash": "$BLOCKHASH",
                              "lastValidBlockHeight": 999
                            }
                        """.trimIndent(),
                    )
                }
            },
        )

        var mwaInvokeCount = 0
        val fakeBridge = FakeWalletBridge(
            address = MEMBER_1,
            onSignAndSend = { txBytes ->
                mwaInvokeCount++
                assertTrue("Fallback Approve tx must be <= 1232 bytes", txBytes.size <= 1232)
                ByteArray(64) { 7 }
            },
        )
        val manager = SeekerWalletManager(
            bridge = fakeBridge,
            rpcClient = rpc,
            proxyApiClient = proxyClient,
            verificationGate = gate,
            confirmationMaxAttempts = 2,
            confirmationPollDelayMs = 1L,
        )
        assertTrue(manager.connect(null, SolanaCluster.DEVNET))

        val outcome = manager.submitSquadsProposalDecision(
            host = null,
            reviewedModel = review,
            action = VoteAction.APPROVE,
            allowCombinedExecute = true,
        )
        assertEquals(1, mwaInvokeCount)
        assertEquals(SubmissionState.CONFIRMED, outcome.submissionState)
        assertEquals(SubmissionState.CONFIRMED, manager.submissionState.value)
        assertFalse(outcome.combinedApproveAndExecute)
        assertTrue("Oversized combined tx must trigger explicit 2-step Execute", outcome.requiresSecondStepExecute)

        // User cancellation maps accurately to USER_CANCELLED
        val cancelManager = SeekerWalletManager(
            bridge = FakeWalletBridge(
                address = MEMBER_1,
                onSignAndSend = { throw SeekerConnectException(SeekerConnectException.Code.REQUEST_DECLINED, "User rejected") },
            ),
            rpcClient = rpc,
            proxyApiClient = proxyClient,
            verificationGate = gate,
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        cancelManager.connect(null, SolanaCluster.DEVNET)
        val cancelOutcome = cancelManager.submitSquadsProposalDecision(null, review, VoteAction.REJECT)
        assertEquals(SubmissionState.USER_CANCELLED, cancelOutcome.submissionState)
        assertEquals(SubmissionState.USER_CANCELLED, cancelManager.submissionState.value)

        // Unconfirmed RPC poll maps accurately to CONFIRMATION_UNKNOWN (never faked CONFIRMED)
        val unknownRpc = createVectorBackedRpc(
            accountsByAddress = mapOf(
                MULTISIG_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to zeroTimelockMultisig),
                PROPOSAL_2_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("proposal_active.bin")),
                VAULT_TX_2_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("vault_tx_trap.bin")),
                TRAP_MINT to (LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID to readVector("token2022_trap_mint.bin")),
            ),
            confirmationBehavior = "unknown",
        )
        val unknownManager = SeekerWalletManager(
            bridge = FakeWalletBridge(address = MEMBER_1, onSignAndSend = { ByteArray(64) { 9 } }),
            rpcClient = unknownRpc,
            proxyApiClient = proxyClient,
            verificationGate = IndependentVerificationGate(unknownRpc),
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        unknownManager.connect(null, SolanaCluster.DEVNET)
        val unknownOutcome = unknownManager.submitSquadsProposalDecision(null, review, VoteAction.REJECT)
        assertEquals(SubmissionState.CONFIRMATION_UNKNOWN, unknownOutcome.submissionState)

        // Priority C Devnet transfer fallback succeeds end-to-end
        val transferOutcome = manager.submitDevnetTransfer(
            host = null,
            recipientAddress = "24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh",
            lamports = 10_000_000L,
        )
        assertEquals(SubmissionState.CONFIRMED, transferOutcome.submissionState)
        assertNotNull(transferOutcome.signature)
    }

    @Test
    fun appViewModelNavigationAndDemoSessionStateMachineWorkCleanly() = runBlocking {
        val rpc = createVectorBackedRpc(
            accountsByAddress = mapOf(
                MULTISIG_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("multisig_2of2.bin")),
                PROPOSAL_2_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("proposal_active.bin")),
                VAULT_TX_2_PDA to (LocalSolanaPrimitives.SQUADS_V4_PROGRAM_ID to readVector("vault_tx_trap.bin")),
                TRAP_MINT to (LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID to readVector("token2022_trap_mint.bin")),
            ),
        )
        var statusPolls = 0
        val proxy = ProxyApiClient(
            baseUrl = "https://worker.test",
            transport = object : ProxyHttpTransport {
                override suspend fun request(method: String, url: String, jsonBody: String?, readTimeoutMs: Int): ProxyHttpResponse {
                    return when {
                        url.endsWith("/health") -> ProxyHttpResponse(
                            200,
                            """{"ok":true,"service":"gatolana-worker","version":"0.1.0","clusterDefault":"devnet","marketDataTier":"keyless","demoProposerConfigured":true,"timestampIso":"2026-12-14T17:00:00.000Z"}""",
                        )
                        url.contains("/v1/seeker/verify") -> ProxyHttpResponse(
                            200,
                            """{"ok":true,"wallet":"$MEMBER_1","cluster":"mainnet-beta","ownsValidSgt":false,"sgtGroupAddress":"GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te","walletConnectedViaMwa":true,"deviceRunningAppLabel":"Android","signingKeyHardwareOrigin":"Unknown","checkedAtIso":"2026-12-14T17:00:00.000Z"}""",
                        )
                        url.endsWith("/v1/demo/session") -> ProxyHttpResponse(
                            202,
                            """{"ok":true,"sessionId":"demo_42","cluster":"devnet","judgeWallet":"$MEMBER_1","demoProposerWallet":"$MEMBER_0","multisigPda":"$MULTISIG_PDA","vaultPda":"$VAULT_PDA","stage":"PROPOSALS_CREATED","ready":false,"proposals":[],"fundingSignatures":[],"createdAtIso":"2026-12-14T17:00:00.000Z","updatedAtIso":"2026-12-14T17:00:01.000Z"}""",
                        )
                        url.endsWith("/v1/demo/status/demo_42") -> {
                            statusPolls++
                            ProxyHttpResponse(
                                200,
                                """{"ok":true,"sessionId":"demo_42","cluster":"devnet","judgeWallet":"$MEMBER_1","demoProposerWallet":"$MEMBER_0","multisigPda":"$MULTISIG_PDA","vaultPda":"$VAULT_PDA","stage":"READY_FOR_JUDGE","ready":true,"proposals":[{"label":"PROPOSAL_A_TRAP","title":"Token-2022 Trap","transactionIndex":"2","proposalPda":"$PROPOSAL_2_PDA","vaultTransactionPda":"$VAULT_TX_2_PDA","qrUri":"gatolana://proposal?multisig=$MULTISIG_PDA&index=2&cluster=devnet","recommendedAction":"REJECT"}],"fundingSignatures":[],"createdAtIso":"2026-12-14T17:00:00.000Z","updatedAtIso":"2026-12-14T17:00:05.000Z"}""",
                            )
                        }
                        url.contains("/v1/review/token/") -> ProxyHttpResponse(
                            503,
                            """{"ok":false,"error":{"code":"MARKET_DATA_UNAVAILABLE","message":"Proxy offline","retryable":true}}""",
                        )
                        else -> ProxyHttpResponse(404, """{"ok":false,"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                    }
                }
            },
        )
        val history = HistoryStore(InMemoryKeyValueStorage())
        val walletManager = SeekerWalletManager(
            bridge = FakeWalletBridge(address = MEMBER_1, onSignAndSend = { ByteArray(64) { 1 } }),
            rpcClient = rpc,
            proxyApiClient = proxy,
            confirmationMaxAttempts = 1,
            confirmationPollDelayMs = 1L,
        )
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val vm = AppViewModel(
                walletManager = walletManager,
                rpcClient = rpc,
                proxyApiClient = proxy,
                historyStore = history,
                workDispatcher = Dispatchers.Unconfined,
                demoPollDelayMs = 1L,
                demoMaxPolls = 3,
                scopeOverride = testScope,
            )

            // 1. Consumer v2.2 Browser-first default destination & back stack
            assertEquals(AppDestination.BROWSER, vm.uiState.value.currentDestination)
            vm.navigateTo(AppDestination.TRANSACTION_REVIEW)
            assertEquals(AppDestination.TRANSACTION_REVIEW, vm.uiState.value.currentDestination)
            vm.navigateTo(AppDestination.TECHNICAL_DETAILS)
            assertEquals(AppDestination.TECHNICAL_DETAILS, vm.uiState.value.currentDestination)
            assertTrue(vm.navigateBack())
            assertEquals(AppDestination.TRANSACTION_REVIEW, vm.uiState.value.currentDestination)
            assertTrue(vm.navigateBack())
            assertEquals(AppDestination.BROWSER, vm.uiState.value.currentDestination)
            assertFalse(vm.navigateBack())

            // 1b. SPA token route candidate opens TokenResultSheet & Continue to website approves exact-once
            val spaPumpUrl = "https://pump.fun/coin/$TRAP_MINT"
            vm.browserFirewallController.onSpaRouteCandidate(spaPumpUrl)
            assertTrue(vm.uiState.value.tokenSheet.isVisible)
            assertEquals(TRAP_MINT, vm.uiState.value.tokenSheet.mint)
            vm.continueTokenToBrowserWebsite(spaPumpUrl)
            assertFalse(vm.uiState.value.tokenSheet.isVisible)
            assertTrue(vm.shouldAllowBrowserNavigation(spaPumpUrl))
            vm.onBrowserPageUrlChanged("https://pump.fun/")
            assertFalse(vm.shouldAllowBrowserNavigation(spaPumpUrl))
            vm.dismissTokenSheet()

            // 2. Demo session recoverable provisioning polling (PROPOSALS_CREATED -> READY_FOR_JUDGE)
            walletManager.connect(null, SolanaCluster.DEVNET)
            vm.startDevnetDemoSession()
            kotlinx.coroutines.delay(50L)
            assertTrue(statusPolls >= 1)
            assertEquals(DemoProvisionStage.READY_FOR_JUDGE, vm.uiState.value.demoSession?.stage)
            assertTrue(vm.uiState.value.demoSession?.ready == true)

            // 3. Offline token inspection fallback still verifies Token-2022 mint on-chain and never fakes $0.00
            //    (await the single transient 503 retry in ProxyApiClient before local RPC fallback completes)
            vm.handleGateInput("Check $TRAP_MINT right now")
            var waitedMs = 0L
            while (vm.uiState.value.activeTokenReview == null && waitedMs < 2_000L) {
                kotlinx.coroutines.delay(25L)
                waitedMs += 25L
            }
            val tokReview = vm.uiState.value.activeTokenReview
            assertNotNull(tokReview)
            assertEquals("token-2022", tokReview!!.tokenProgram)
            assertEquals(null, tokReview.marketQuality.referencePriceUsd)
            assertEquals(GatolanaContract.PRICE_UNAVAILABLE_MESSAGE, tokReview.marketQuality.priceStatusMessage)

            // 4. gatolana://proposal URI routes directly into TRANSACTION_REVIEW with local on-chain verification
            vm.handleGateInput("gatolana://proposal?multisig=$MULTISIG_PDA&index=2&cluster=devnet")
            assertEquals(AppDestination.TRANSACTION_REVIEW, vm.uiState.value.currentDestination)
            assertTrue(vm.uiState.value.activeReview?.verifiedLocallyOnDevice == true)
        } finally {
            testScope.cancel()
        }
    }

    private fun createVectorBackedRpc(
        accountsByAddress: Map<String, Pair<String, ByteArray>>,
        confirmationBehavior: String = "confirmed",
    ): SolanaRpcClient {
        val transport = object : RpcHttpTransport {
            override suspend fun postJson(url: String, body: String): RpcHttpResponse {
                return when {
                    body.contains("getLatestBlockhash") -> RpcHttpResponse(
                        200,
                        """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":50},"value":{"blockhash":"$BLOCKHASH","lastValidBlockHeight":500}}}""",
                    )
                    body.contains("getMultipleAccounts") -> {
                        val arrayPart = body.substringAfter("\"params\":[[").substringBefore("]")
                        val requested = arrayPart.split(",")
                            .map { it.trim().trim('"') }
                            .filter { it.isNotEmpty() }
                        val valuesJson = requested.joinToString(",") { addr ->
                            val entry = accountsByAddress[addr]
                            if (entry == null) {
                                "null"
                            } else {
                                val (owner, bytes) = entry
                                val b64 = Base64.getEncoder().encodeToString(bytes)
                                """{"data":["$b64","base64"],"executable":false,"lamports":1000000,"owner":"$owner"}"""
                            }
                        }
                        RpcHttpResponse(
                            200,
                            """{"jsonrpc":"2.0","id":2,"result":{"context":{"slot":51},"value":[$valuesJson]}}""",
                        )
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
                        RpcHttpResponse(200, """{"jsonrpc":"2.0","id":3,"result":{"context":{"slot":51},"value":$valJson}}""")
                    }
                    body.contains("getSignatureStatuses") -> {
                        val statusJson = when (confirmationBehavior) {
                            "confirmed" -> """{"slot":52,"confirmations":1,"err":null,"confirmationStatus":"confirmed"}"""
                            "failed" -> """{"slot":52,"confirmations":0,"err":{"InstructionError":[0,"Custom"]},"confirmationStatus":"confirmed"}"""
                            else -> "null"
                        }
                        RpcHttpResponse(200, """{"jsonrpc":"2.0","id":4,"result":{"context":{"slot":52},"value":[$statusJson]}}""")
                    }
                    else -> RpcHttpResponse(200, """{"jsonrpc":"2.0","id":5,"result":"5xMockBroadcastSig"}""")
                }
            }
        }
        return SolanaRpcClient(
            devnetRpcUrl = "https://devnet.mock",
            mainnetRpcUrl = "https://mainnet.mock",
            transport = transport,
        )
    }

    private class FakeWalletBridge(
        private val address: String,
        private val onSignAndSend: (ByteArray) -> ByteArray,
    ) : WalletAdapterBridge {
        private var stored: StoredAuthorization? = null

        override fun walletAvailability(cluster: SolanaCluster): WalletAvailability = WalletAvailability.OTHER

        override suspend fun restore(cluster: SolanaCluster): StoredAuthorization? = stored

        override suspend fun connect(host: ComponentActivity?, cluster: SolanaCluster): StoredAuthorization {
            val auth = StoredAuthorization(
                accounts = listOf(SeekerAccount(address = address, publicKey = ByteArray(32), label = "FakeWallet")),
                authToken = "mock-token",
                walletUriBase = null,
                chain = if (cluster == SolanaCluster.DEVNET) "solana:devnet" else "solana:mainnet",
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
        ): ByteArray = onSignAndSend(unsignedTxBytes)

        override suspend fun signTransaction(
            host: ComponentActivity?,
            cluster: SolanaCluster,
            unsignedTxBytes: ByteArray,
        ): ByteArray = unsignedTxBytes
    }
}
