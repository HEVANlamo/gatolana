package app.gatolana.mobile

import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.DemoProposalSummary
import app.gatolana.mobile.data.DemoProvisionStage
import app.gatolana.mobile.data.DemoRecommendedAction
import app.gatolana.mobile.data.DemoSessionStatus
import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.MemberPermissions
import app.gatolana.mobile.data.NormalizedReviewModel
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.ProposalLifecycleModel
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.TransactionCategory
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class Wave0ContractAndVectorsTest {

    @Serializable
    private data class VectorManifest(
        val schemaVersion: Int,
        val generatedBy: String,
        val sdkVersions: Map<String, String>,
        val vectors: List<VectorEntry>,
    )

    @Serializable
    private data class VectorEntry(
        val name: String,
        val binFile: String,
        val expectedFile: String,
        val byteLength: Int,
        val sha256: String,
        val expectedSha256: String,
    )

    private val json = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
    }

    private fun readResourceBytes(name: String): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream(name)
        assertNotNull("Missing test-vector resource: $name", stream)
        return stream!!.use { it.readBytes() }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    @Test
    fun allTestVectorsMatchManifestHashesAndSizes() {
        val manifestBytes = readResourceBytes("manifest.json")
        val manifest = json.decodeFromString<VectorManifest>(manifestBytes.decodeToString())

        assertEquals(9, manifest.vectors.size)
        val expectedNames = setOf(
            "multisig_2of2",
            "proposal_active",
            "proposal_approved",
            "proposal_rejected",
            "vault_tx_clean",
            "vault_tx_trap",
            "token2022_trap_mint",
            "wire_legacy_tx",
            "wire_v0_tx",
        )
        assertEquals(expectedNames, manifest.vectors.map { it.name }.toSet())

        for (entry in manifest.vectors) {
            val binBytes = readResourceBytes(entry.binFile)
            assertEquals("Byte length mismatch for ${entry.binFile}", entry.byteLength, binBytes.size)
            assertEquals("SHA-256 mismatch for ${entry.binFile}", entry.sha256, sha256Hex(binBytes))

            val expectedBytes = readResourceBytes(entry.expectedFile)
            assertEquals(
                "Expected JSON SHA-256 mismatch for ${entry.expectedFile}",
                entry.expectedSha256,
                sha256Hex(expectedBytes),
            )
        }
    }

    @Test
    fun contractModelsRoundTripCleanlyWithJson() {
        val review = NormalizedReviewModel(
            cluster = SolanaCluster.DEVNET,
            multisigPda = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB",
            vaultPda = "AQpnYWP2z4HKAusQDrgVAjsUaG1mD6yMhH6jb2XEfZ8H",
            proposalPda = "GCMqQ9eUZikC39RBhsrxYkwyuwnJYqvjKGhKAKnNKBbV",
            transactionIndex = "2",
            category = TransactionCategory.MULTI_ACTION,
            headline = "Token-2022 Transfer & Delegate Approval",
            summary = "Transfers 1,000 demo tokens and grants delegate authority.",
            verifiedLocallyOnDevice = true,
            lifecycle = ProposalLifecycleModel(
                proposalStatus = ProposalStatus.ACTIVE,
                executionState = ExecutionState.NOT_APPROVED,
                submissionState = SubmissionState.IDLE,
                memberPermissions = MemberPermissions(
                    canInitiate = false,
                    canVote = true,
                    canExecute = true,
                ),
                isStale = false,
                hasVoted = false,
                threshold = 2,
                approvalsCount = 1,
                rejectionsCount = 0,
                cancellationsCount = 0,
                timeLockSeconds = 0L,
                unlockTimestampSec = null,
            ),
            assetChanges = listOf(
                AssetChangeItem(
                    mint = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5",
                    symbol = "TRAP",
                    decimals = 6,
                    direction = AssetChangeDirection.OUTGOING,
                    sourceAccount = "B8GvMYabuJmeaASmVDQn3faE2YPnuhCUCawVAHiFcPqn",
                    destinationAccount = "GNRgpkCKPjTZBhD2pUwPTvLKEqr7VaquEMdHVwqd8y8b",
                    requestedAmountUi = "1000.0",
                    minimumReceivedUi = null,
                    simulatedReceivedUi = null,
                    referenceUsdValue = null,
                    confirmedReceivedUi = null,
                    isDevnetDemoAsset = true,
                    marketReferenceCluster = null,
                    priceUnavailableReason = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                ),
            ),
            marketQuality = listOf(
                MarketQualityInfo(
                    mint = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5",
                    referencePriceUsd = null,
                    priceStatusMessage = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
                    dataTier = "keyless",
                    sourceCluster = SolanaCluster.MAINNET_BETA,
                    fetchedAtIso = "2026-12-14T16:40:00.000Z",
                    attribution = CoinGeckoAttribution(),
                ),
            ),
            existingTokenPermissions = listOf(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "TRANSFER_FEE_CONFIG",
                    severity = RiskSeverity.HIGH,
                    title = "Transfer fee active (5.00%)",
                    detail = "500 bps fee up to 50000000 raw units",
                    mint = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5",
                    extensionTag = 1,
                    transferFeeBps = 500,
                    maximumFeeRaw = "50000000",
                ),
            ),
            proposalPermissionChanges = listOf(
                PermissionItem(
                    scope = PermissionScope.PROPOSAL_CHANGE,
                    kind = "DELEGATE_APPROVAL",
                    severity = RiskSeverity.CRITICAL,
                    title = "Grants delegate approval",
                    detail = "Approves external delegate for 5000.0 tokens",
                    mint = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5",
                    authorityAddress = "FabUqrtFSyokUpjMipGeMudp7NfeYy5rBPY4XK3Zy4W1",
                ),
            ),
            programIds = listOf("TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"),
            warnings = listOf("PermanentDelegate extension active"),
            isDevnetDemo = true,
        )

        val encodedReview = json.encodeToString(review)
        val decodedReview = json.decodeFromString<NormalizedReviewModel>(encodedReview)
        assertEquals(review, decodedReview)
        assertTrue(decodedReview.verifiedLocallyOnDevice)

        val demoStatus = DemoSessionStatus(
            sessionId = "demo_01",
            cluster = SolanaCluster.DEVNET,
            judgeWallet = "JudgeWallet11111111111111111111111111111111",
            demoProposerWallet = "DemoProp111111111111111111111111111111111",
            stage = DemoProvisionStage.FIRST_VOTES_CONFIRMED,
            ready = false,
            proposals = listOf(
                DemoProposalSummary(
                    label = "PROPOSAL_A_TRAP",
                    title = "Token-2022 Trap",
                    transactionIndex = "1",
                    proposalPda = "PropA11111111111111111111111111111111111111",
                    vaultTransactionPda = "VaultTxA11111111111111111111111111111111111",
                    qrUri = "gatolana://proposal?multisig=Msig&index=1&cluster=devnet",
                    recommendedAction = DemoRecommendedAction.REJECT,
                ),
            ),
            createdAtIso = "2026-12-14T16:40:00.000Z",
            updatedAtIso = "2026-12-14T16:40:10.000Z",
        )
        val decodedStatus = json.decodeFromString<DemoSessionStatus>(json.encodeToString(demoStatus))
        assertEquals(demoStatus, decodedStatus)
        assertFalse(decodedStatus.ready)
    }
}
