package app.gatolana.mobile.solana.squads

import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.MemberPermissions
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.SubmissionState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SquadsDecodersVectorTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun readVectorBytes(fileName: String): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream(fileName)
        assertNotNull("Missing test vector file: $fileName", stream)
        return stream!!.use { it.readBytes() }
    }

    private fun readVectorText(fileName: String): String =
        readVectorBytes(fileName).decodeToString()

    @Serializable
    private data class ExpectedMember(
        val key: String,
        val permissionMask: Int,
        val canInitiate: Boolean,
        val canVote: Boolean,
        val canExecute: Boolean,
    )

    @Serializable
    private data class ExpectedMultisig(
        val discriminatorHex: String,
        val multisigPdaDerived: String,
        val createKey: String,
        val configAuthority: String,
        val threshold: Int,
        val timeLock: Long,
        val transactionIndex: String,
        val staleTransactionIndex: String,
        val rentCollector: String? = null,
        val bump: Int,
        val members: List<ExpectedMember>,
    )

    @Serializable
    private data class ExpectedProposal(
        val discriminatorHex: String,
        val proposalPdaDerived: String,
        val multisig: String,
        val transactionIndex: String,
        val status: String,
        val statusTimestampSec: Long,
        val bump: Int,
        val approved: List<String>,
        val rejected: List<String>,
        val cancelled: List<String>,
    )

    @Serializable
    private data class ExpectedCompiledIx(
        val programIdIndex: Int,
        val programId: String,
        val accountIndexes: List<Int>,
        val dataHex: String,
    )

    @Serializable
    private data class ExpectedAltLookup(
        val accountKey: String,
        val writableIndexes: List<Int>,
        val readonlyIndexes: List<Int>,
    )

    @Serializable
    private data class ExpectedVaultMessage(
        val numSigners: Int,
        val numWritableSigners: Int,
        val numWritableNonSigners: Int,
        val accountKeys: List<String>,
        val instructions: List<ExpectedCompiledIx>,
        val addressTableLookups: List<ExpectedAltLookup>,
    )

    @Serializable
    private data class ExpectedVaultTx(
        val discriminatorHex: String,
        val vaultTransactionPdaDerived: String,
        val multisig: String,
        val creator: String,
        val index: String,
        val bump: Int,
        val vaultIndex: Int,
        val vaultBump: Int,
        val vaultPdaDerived: String,
        val ephemeralSignerBumps: List<Int>,
        val messageOffset: Int,
        val message: ExpectedVaultMessage,
    )

    @Test
    fun decodeMultisig2of2MatchesVectorByteForByte() {
        val bin = readVectorBytes("multisig_2of2.bin")
        val expected = json.decodeFromString<ExpectedMultisig>(readVectorText("multisig_2of2.expected.json"))

        assertEquals(expected.discriminatorHex, SquadsConstants.MULTISIG_DISCRIMINATOR.toHexString())

        val decoded = MultisigAccountDecoder.decode(bin)
        assertEquals(bin.size, decoded.bytesRead)
        assertEquals(expected.createKey, decoded.createKey)
        assertEquals(expected.configAuthority, decoded.configAuthority)
        assertEquals(expected.threshold, decoded.threshold)
        assertEquals(expected.timeLock, decoded.timeLockSeconds)
        assertEquals(expected.transactionIndex.toULong(), decoded.transactionIndex)
        assertEquals(expected.staleTransactionIndex.toULong(), decoded.staleTransactionIndex)
        assertEquals(expected.rentCollector, decoded.rentCollector)
        assertEquals(expected.bump, decoded.bump)
        assertEquals(expected.members.size, decoded.members.size)

        expected.members.forEachIndexed { idx, expMember ->
            val actual = decoded.members[idx]
            assertEquals(expMember.key, actual.key)
            assertEquals(expMember.permissionMask, actual.permissionMask)
            assertEquals(expMember.canInitiate, actual.permissions.canInitiate)
            assertEquals(expMember.canVote, actual.permissions.canVote)
            assertEquals(expMember.canExecute, actual.permissions.canExecute)
        }

        // Verify local PDA derivation matches @sqds/multisig
        val derivedMultisig = decoded.derivedMultisigPda()
        assertEquals(expected.multisigPdaDerived, derivedMultisig.address)
        assertEquals(expected.bump, derivedMultisig.bump)
    }

    @Test
    fun decodeProposalVectorsMatchExpectedJson() {
        val vectorNames = listOf("proposal_active", "proposal_approved", "proposal_rejected")
        for (name in vectorNames) {
            val bin = readVectorBytes("$name.bin")
            val expected = json.decodeFromString<ExpectedProposal>(readVectorText("$name.expected.json"))

            assertEquals(expected.discriminatorHex, SquadsConstants.PROPOSAL_DISCRIMINATOR.toHexString())

            val decoded = ProposalAccountDecoder.decode(bin)
            assertEquals("$name bytesRead", bin.size, decoded.bytesRead)
            assertEquals("$name multisig", expected.multisig, decoded.multisig)
            assertEquals("$name txIndex", expected.transactionIndex.toULong(), decoded.transactionIndex)
            assertEquals("$name status", ProposalStatus.valueOf(expected.status), decoded.status)
            assertEquals("$name timestamp", expected.statusTimestampSec, decoded.statusTimestampSec)
            assertEquals("$name bump", expected.bump, decoded.bump)
            assertEquals("$name approved", expected.approved, decoded.approved)
            assertEquals("$name rejected", expected.rejected, decoded.rejected)
            assertEquals("$name cancelled", expected.cancelled, decoded.cancelled)
            assertFalse(decoded.isExecuting)

            val derivedPda = decoded.derivedProposalPda()
            assertEquals("$name proposalPda", expected.proposalPdaDerived, derivedPda.address)
            assertEquals("$name proposalBump", expected.bump, derivedPda.bump)
        }
    }

    @Test
    fun decodeVaultTxCleanAndTrapMatchVectorsAndOffsets() {
        for (name in listOf("vault_tx_clean", "vault_tx_trap")) {
            val bin = readVectorBytes("$name.bin")
            val expected = json.decodeFromString<ExpectedVaultTx>(readVectorText("$name.expected.json"))

            assertEquals(expected.discriminatorHex, SquadsConstants.VAULT_TRANSACTION_DISCRIMINATOR.toHexString())

            val decoded = VaultTransactionDecoder.decode(bin)
            assertEquals("$name bytesRead", bin.size, decoded.bytesRead)
            assertEquals("$name multisig", expected.multisig, decoded.multisig)
            assertEquals("$name creator", expected.creator, decoded.creator)
            assertEquals("$name index", expected.index.toULong(), decoded.index)
            assertEquals("$name bump", expected.bump, decoded.bump)
            assertEquals("$name vaultIndex", expected.vaultIndex, decoded.vaultIndex)
            assertEquals("$name vaultBump", expected.vaultBump, decoded.vaultBump)
            assertEquals("$name ephemeralSignerBumps", expected.ephemeralSignerBumps, decoded.ephemeralSignerBumps)
            assertEquals("$name messageOffset", expected.messageOffset, decoded.messageOffset)

            // Verify PDA derivations
            val vaultPda = decoded.derivedVaultPda()
            assertEquals("$name vaultPda", expected.vaultPdaDerived, vaultPda.address)
            assertEquals("$name vaultBump derived", expected.vaultBump, vaultPda.bump)

            val txPda = decoded.derivedTransactionPda()
            assertEquals("$name txPda", expected.vaultTransactionPdaDerived, txPda.address)
            assertEquals("$name txBump derived", expected.bump, txPda.bump)

            // Verify embedded VaultTransactionMessage
            val msg = decoded.message
            assertEquals("$name numSigners", expected.message.numSigners, msg.numSigners)
            assertEquals("$name numWritableSigners", expected.message.numWritableSigners, msg.numWritableSigners)
            assertEquals("$name numWritableNonSigners", expected.message.numWritableNonSigners, msg.numWritableNonSigners)
            assertEquals("$name accountKeys", expected.message.accountKeys, msg.accountKeys)
            assertEquals("$name ix count", expected.message.instructions.size, msg.instructions.size)

            expected.message.instructions.forEachIndexed { idx, expIx ->
                val actualIx = msg.instructions[idx]
                assertEquals("$name ix[$idx] programIdIndex", expIx.programIdIndex, actualIx.programIdIndex)
                assertEquals("$name ix[$idx] programId", expIx.programId, msg.staticProgramIdOf(actualIx))
                assertEquals("$name ix[$idx] accountIndexes", expIx.accountIndexes, actualIx.accountIndexes)
                assertEquals("$name ix[$idx] dataHex", expIx.dataHex, actualIx.dataHex)
            }

            assertEquals("$name alt count", expected.message.addressTableLookups.size, msg.addressTableLookups.size)
        }
    }

    @Test
    fun pdaDerivationsMatchSquadsSdkReferenceVectors() {
        val programConfig = SquadsPda.getProgramConfigPda()
        assertEquals("BSTq9w3kZwNwpBXJEvTZz2G9ZTNyKBvoSeXMvwb4cNZr", programConfig.address)
        assertEquals(255, programConfig.bump)

        val multisigPda = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        val txPda2 = SquadsPda.getTransactionPda(multisigPda, 2UL)
        assertEquals("GCMqQ9eUZikC39RBhsrxYkwyuwnJYqvjKGhKAKnNKBbV", txPda2.address)
        assertEquals(255, txPda2.bump)

        val eph0 = SquadsPda.getEphemeralSignerPda(txPda2.address, 0)
        assertEquals("7xJo7Psi8CH4iTK71ZPPQ6RAVXRtbTpF3EUkgqRfidCH", eph0.address)
        assertEquals(254, eph0.bump)

        // Verify ATA derivation for Token-2022 trap mint matches vault_tx_trap accountKeys[1]
        val vaultPda = "AQpnYWP2z4HKAusQDrgVAjsUaG1mD6yMhH6jb2XEfZ8H"
        val trapMint = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5"
        val vaultAta = SquadsPda.getAssociatedTokenAddress(
            owner = vaultPda,
            mint = trapMint,
            tokenProgramId = SquadsConstants.TOKEN_2022_PROGRAM_ID,
        )
        assertEquals("B8GvMYabuJmeaASmVDQn3faE2YPnuhCUCawVAHiFcPqn", vaultAta.address)
    }

    @Test
    fun decodeMultisigWithSomeRentCollectorAndProposalExecutingUnitVariant() {
        val createKey = "5LkCH2XojNZ5wSxDaMtsX9JikDHfE1K92MJMEqHsQ1cp"
        val rentCollector = "CxEBhiw7fdGiV4pRPKJaDVuw7CJrDUmggxPP7HzbuQjq"
        val multisigBytes = BorshWriter()
            .writeBytes(SquadsConstants.MULTISIG_DISCRIMINATOR)
            .writeBytes(Base58Codec.decodePubkey(createKey))
            .writeBytes(Base58Codec.decodePubkey(SquadsConstants.SYSTEM_PROGRAM_ID))
            .writeU16(1)
            .writeU32(0L)
            .writeU64(10UL)
            .writeU64(5UL)
            .writeU8(1) // Option::Some
            .writeBytes(Base58Codec.decodePubkey(rentCollector))
            .writeU8(255)
            .writeU32(1L)
            .writeBytes(Base58Codec.decodePubkey(rentCollector))
            .writeU8(SquadsPermissionBits.VOTE)
            .toByteArray()

        val ms = MultisigAccountDecoder.decode(multisigBytes)
        assertEquals(rentCollector, ms.rentCollector)
        assertEquals(MemberPermissions(canInitiate = false, canVote = true, canExecute = false), ms.memberPermissionsOf(rentCollector))

        // ProposalStatus::Executing (variant 4) is a scalar unit variant with NO i64 timestamp!
        val multisigPda = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        val executingBytes = BorshWriter()
            .writeBytes(SquadsConstants.PROPOSAL_DISCRIMINATOR)
            .writeBytes(Base58Codec.decodePubkey(multisigPda))
            .writeU64(7UL)
            .writeU8(4) // Executing (unit)
            .writeU8(250) // bump
            .writeU32(1L)
            .writeBytes(Base58Codec.decodePubkey(rentCollector))
            .writeU32(0L)
            .writeU32(0L)
            .toByteArray()

        val prop = ProposalAccountDecoder.decode(executingBytes)
        assertEquals(executingBytes.size, prop.bytesRead)
        assertEquals(ProposalStatus.UNKNOWN, prop.status)
        assertTrue(prop.isExecuting)
        assertNull(prop.statusTimestampSec)
        assertEquals(250, prop.bump)
        assertEquals(listOf(rentCollector), prop.approved)
    }

    @Test
    fun amendmentV11LifecycleApprovedStaleProposalRemainsExecutable() {
        val multisig = MultisigAccountDecoder.decode(readVectorBytes("multisig_2of2.bin"))
        val approvedProposal = ProposalAccountDecoder.decode(readVectorBytes("proposal_approved.bin"))
        val member1 = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"

        // Force staleTransactionIndex >= proposal.transactionIndex (3 <= 3 => isStale = true!)
        val staleMultisig = multisig.copy(staleTransactionIndex = 3UL)
        val approvedTs = approvedProposal.statusTimestampSec!! // 1735689600, timeLock = 300

        // Before timelock expires: still TIMELOCK_PENDING (NOT UNAVAILABLE!)
        val pendingLifecycle = ProposalLifecycleEvaluator.evaluate(
            multisig = staleMultisig,
            proposal = approvedProposal,
            memberWallet = member1,
            nowEpochSec = approvedTs + 100L,
        )
        assertEquals(ProposalStatus.APPROVED, pendingLifecycle.proposalStatus)
        assertTrue(pendingLifecycle.isStale)
        assertEquals(ExecutionState.TIMELOCK_PENDING, pendingLifecycle.executionState)
        assertEquals(approvedTs + 300L, pendingLifecycle.unlockTimestampSec)
        assertFalse(ProposalLifecycleEvaluator.canMemberExecute(pendingLifecycle))

        // After timelock expires: EXECUTABLE even though isStale == true!
        val executableLifecycle = ProposalLifecycleEvaluator.evaluate(
            multisig = staleMultisig,
            proposal = approvedProposal,
            memberWallet = member1,
            nowEpochSec = approvedTs + 300L,
        )
        assertEquals(ProposalStatus.APPROVED, executableLifecycle.proposalStatus)
        assertTrue(executableLifecycle.isStale)
        assertEquals(ExecutionState.EXECUTABLE, executableLifecycle.executionState)
        assertTrue(ProposalLifecycleEvaluator.canMemberExecute(executableLifecycle))
    }

    @Test
    fun amendmentV11LifecycleStaleActiveProposalCannotReceiveVotesOrExecute() {
        val multisig = MultisigAccountDecoder.decode(readVectorBytes("multisig_2of2.bin"))
        val activeProposal = ProposalAccountDecoder.decode(readVectorBytes("proposal_active.bin")) // index = 2
        val member1 = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"

        // Not stale (staleTransactionIndex = 1 < 2)
        val normalActive = ProposalLifecycleEvaluator.evaluate(
            multisig = multisig,
            proposal = activeProposal,
            memberWallet = member1,
            nowEpochSec = 1735689600L,
            submissionState = SubmissionState.IDLE,
        )
        assertEquals(ProposalStatus.ACTIVE, normalActive.proposalStatus)
        assertEquals(ExecutionState.NOT_APPROVED, normalActive.executionState)
        assertFalse(normalActive.isStale)
        assertFalse(normalActive.hasVoted)
        assertTrue(ProposalLifecycleEvaluator.canMemberApprove(normalActive))
        assertTrue(ProposalLifecycleEvaluator.canMemberReject(normalActive))
        assertFalse(ProposalLifecycleEvaluator.canMemberExecute(normalActive))

        // Stale active (staleTransactionIndex = 2 >= 2)
        val staleActive = ProposalLifecycleEvaluator.evaluate(
            multisig = multisig.copy(staleTransactionIndex = 2UL),
            proposal = activeProposal,
            memberWallet = member1,
            nowEpochSec = 1735689600L,
        )
        assertEquals(ProposalStatus.ACTIVE, staleActive.proposalStatus)
        assertEquals(ExecutionState.UNAVAILABLE, staleActive.executionState)
        assertTrue(staleActive.isStale)
        assertFalse(ProposalLifecycleEvaluator.canMemberApprove(staleActive))
        assertFalse(ProposalLifecycleEvaluator.canMemberReject(staleActive))
    }

    @Test
    fun combineApproveAndExecuteEnforcesTimelockPermissionsThresholdAndSize() {
        val multisig = MultisigAccountDecoder.decode(readVectorBytes("multisig_2of2.bin"))
        val activeProposal = ProposalAccountDecoder.decode(readVectorBytes("proposal_active.bin"))
        val member0 = "CxEBhiw7fdGiV4pRPKJaDVuw7CJrDUmggxPP7HzbuQjq" // already approved
        val member1 = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz" // has Vote+Execute, hasn't voted

        // timeLock = 300 -> cannot combine
        assertFalse(
            ProposalLifecycleEvaluator.canCombineApproveAndExecute(
                multisig = multisig,
                proposal = activeProposal,
                memberWallet = member1,
                estimatedCombinedTxBytes = 500,
            )
        )

        // timeLock = 0, threshold reached (1 + 1 >= 2), size <= 1232 -> CAN combine
        val zeroTimelock = multisig.copy(timeLockSeconds = 0L)
        assertTrue(
            ProposalLifecycleEvaluator.canCombineApproveAndExecute(
                multisig = zeroTimelock,
                proposal = activeProposal,
                memberWallet = member1,
                estimatedCombinedTxBytes = 1232,
            )
        )

        // Size > 1232 -> cannot combine
        assertFalse(
            ProposalLifecycleEvaluator.canCombineApproveAndExecute(
                multisig = zeroTimelock,
                proposal = activeProposal,
                memberWallet = member1,
                estimatedCombinedTxBytes = 1233,
            )
        )

        // Already voted member -> cannot combine
        assertFalse(
            ProposalLifecycleEvaluator.canCombineApproveAndExecute(
                multisig = zeroTimelock,
                proposal = activeProposal,
                memberWallet = member0,
                estimatedCombinedTxBytes = 500,
            )
        )

        // Vote-only member (no Execute permission) -> cannot combine, cannot execute even if approved
        val voteOnlyMultisig = zeroTimelock.copy(
            members = zeroTimelock.members.map { m ->
                if (m.key == member1) {
                    m.copy(
                        permissionMask = SquadsPermissionBits.VOTE,
                        permissions = SquadsPermissionBits.decode(SquadsPermissionBits.VOTE),
                    )
                } else {
                    m
                }
            }
        )
        assertFalse(
            ProposalLifecycleEvaluator.canCombineApproveAndExecute(
                multisig = voteOnlyMultisig,
                proposal = activeProposal,
                memberWallet = member1,
                estimatedCombinedTxBytes = 400,
            )
        )
        val approvedProposal = ProposalAccountDecoder.decode(readVectorBytes("proposal_approved.bin"))
        val voteOnlyApprovedLifecycle = ProposalLifecycleEvaluator.evaluate(
            multisig = voteOnlyMultisig,
            proposal = approvedProposal,
            memberWallet = member1,
            nowEpochSec = 1735689600L,
        )
        assertEquals(ExecutionState.EXECUTABLE, voteOnlyApprovedLifecycle.executionState)
        assertFalse(voteOnlyApprovedLifecycle.memberPermissions.canExecute)
        assertFalse(ProposalLifecycleEvaluator.canMemberExecute(voteOnlyApprovedLifecycle))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidDiscriminatorThrowsOnMultisigDecode() {
        val corrupted = readVectorBytes("multisig_2of2.bin")
        corrupted[0] = (corrupted[0].toInt() xor 0xFF).toByte()
        MultisigAccountDecoder.decode(corrupted)
    }

    @Test(expected = IllegalArgumentException::class)
    fun truncatedVaultTxThrows() {
        val truncated = readVectorBytes("vault_tx_clean.bin").copyOfRange(0, 90)
        VaultTransactionDecoder.decode(truncated)
    }

    @Test
    fun base58AndCompactU16EdgeCasesRoundTripCleanly() {
        // System Program (32 zero bytes)
        val zeros = ByteArray(32)
        assertEquals(SquadsConstants.SYSTEM_PROGRAM_ID, Base58Codec.encodePubkey(zeros))
        assertTrue(zeros.contentEquals(Base58Codec.decodePubkey(SquadsConstants.SYSTEM_PROGRAM_ID)))

        // All 0xFF 32 bytes
        val maxBytes = ByteArray(32) { 0xFF.toByte() }
        val encodedMax = Base58Codec.encodePubkey(maxBytes)
        assertTrue(maxBytes.contentEquals(Base58Codec.decodePubkey(encodedMax)))

        // CompactU16 boundary values
        for (v in listOf(0, 1, 127, 128, 255, 16383, 16384, 65535)) {
            val encoded = CompactU16Codec.encode(v)
            val (decoded, nextOffset) = CompactU16Codec.decode(encoded, 0)
            assertEquals("CompactU16 value $v", v, decoded)
            assertEquals("CompactU16 byte length for $v", encoded.size, nextOffset)
        }

        // Non-canonical 2-byte CompactU16 (0x80, 0x00) must throw
        var threw = false
        try {
            CompactU16Codec.decode(byteArrayOf(0x80.toByte(), 0x00), 0)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected non-canonical CompactU16 to throw", threw)
    }

    @Test
    fun decodeAllRemainingProposalStatusVariantsDraftExecutedCancelled() {
        val multisigPda = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        val cases = listOf(
            Triple(0, ProposalStatus.DRAFT, 1735689600L),
            Triple(5, ProposalStatus.EXECUTED, 1735689900L),
            Triple(6, ProposalStatus.CANCELLED, 1735690200L),
        )
        for ((variant, expectedStatus, ts) in cases) {
            val buf = BorshWriter()
                .writeBytes(SquadsConstants.PROPOSAL_DISCRIMINATOR)
                .writeBytes(Base58Codec.decodePubkey(multisigPda))
                .writeU64(9UL)
                .writeU8(variant)
                .writeU64(ts.toULong())
                .writeU8(253)
                .writeU32(0L)
                .writeU32(0L)
                .writeU32(0L)
                .toByteArray()
            val decoded = ProposalAccountDecoder.decode(buf)
            assertEquals(expectedStatus, decoded.status)
            assertEquals(ts, decoded.statusTimestampSec)
            assertEquals(buf.size, decoded.bytesRead)
        }

        // Verify Executed -> ExecutionState.EXECUTED, Cancelled -> UNAVAILABLE
        val multisig = MultisigAccountDecoder.decode(readVectorBytes("multisig_2of2.bin"))
        val executedProp = ProposalAccountDecoder.decode(
            BorshWriter()
                .writeBytes(SquadsConstants.PROPOSAL_DISCRIMINATOR)
                .writeBytes(Base58Codec.decodePubkey(multisigPda))
                .writeU64(9UL)
                .writeU8(5)
                .writeU64(1735689900UL)
                .writeU8(253)
                .writeU32(0L)
                .writeU32(0L)
                .writeU32(0L)
                .toByteArray()
        )
        val execLifecycle = ProposalLifecycleEvaluator.evaluate(multisig, executedProp, null, 1735690000L)
        assertEquals(ExecutionState.EXECUTED, execLifecycle.executionState)
    }
}
