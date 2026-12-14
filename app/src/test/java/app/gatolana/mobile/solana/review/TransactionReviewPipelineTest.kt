package app.gatolana.mobile.solana.review

import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.TransactionCategory
import app.gatolana.mobile.solana.squads.Base58Codec
import app.gatolana.mobile.solana.squads.BorshWriter
import app.gatolana.mobile.solana.squads.DecodedVaultTransactionMessage
import app.gatolana.mobile.solana.squads.MultisigAccountDecoder
import app.gatolana.mobile.solana.squads.ProposalAccountDecoder
import app.gatolana.mobile.solana.squads.SquadsAddressTableLookup
import app.gatolana.mobile.solana.squads.SquadsCompiledInstruction
import app.gatolana.mobile.solana.squads.SquadsConstants
import app.gatolana.mobile.solana.squads.VaultTransactionDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionReviewPipelineTest {

    private val multisigPda = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
    private val vaultPda = "AQpnYWP2z4HKAusQDrgVAjsUaG1mD6yMhH6jb2XEfZ8H"
    private val member1 = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"
    private val cleanRecipient = "24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh"
    private val trapMint = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5"
    private val attackerDelegate = "FabUqrtFSyokUpjMipGeMudp7NfeYy5rBPY4XK3Zy4W1"

    private fun readVectorBytes(fileName: String): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream(fileName)
        assertNotNull("Missing test vector file: $fileName", stream)
        return stream!!.use { it.readBytes() }
    }

    @Test
    fun cleanSolTransferVectorProducesTransferReviewAndNeverMinus100PercentLoss() {
        val multisig = MultisigAccountDecoder.decode(readVectorBytes("multisig_2of2.bin"))
        val proposal = ProposalAccountDecoder.decode(readVectorBytes("proposal_approved.bin"))
        val vaultTx = VaultTransactionDecoder.decode(readVectorBytes("vault_tx_clean.bin"))

        val solMarket = MarketQualityInfo(
            mint = SquadsConstants.NATIVE_SOL_MINT,
            symbol = "SOL",
            name = "Solana",
            referencePriceUsd = 200.0,
            priceStatusMessage = "Mainnet reference price",
            largestPoolLiquidityUsd = 150_000_000.0,
            volume24hUsd = 2_500_000_000.0,
            dataTier = "keyless",
            sourceCluster = SolanaCluster.MAINNET_BETA,
            fetchedAtIso = "2026-12-14T16:40:00.000Z",
        )

        val built = TransactionReviewBuilder.build(
            ProposalReviewInput(
                cluster = SolanaCluster.DEVNET,
                multisigPda = multisigPda,
                multisig = multisig,
                proposal = proposal,
                vaultTransaction = vaultTx,
                memberWallet = member1,
                nowEpochSec = 1735689600L + 300L, // timelock elapsed
                marketQualityByMint = mapOf(SquadsConstants.NATIVE_SOL_MINT to solMarket),
            )
        )

        val review = built.review
        assertTrue(review.verifiedLocallyOnDevice)
        assertEquals(TransactionCategory.TRANSFER, review.category)
        assertEquals(vaultPda, review.vaultPda)
        assertEquals("3", review.transactionIndex)
        assertEquals(ProposalStatus.APPROVED, review.lifecycle.proposalStatus)
        assertEquals(ExecutionState.EXECUTABLE, review.lifecycle.executionState)
        assertTrue(built.canExecute)

        // Ordinary outgoing transfer MUST NEVER compute a -100% loss!
        assertNull(built.swapValueDeltaPct)

        assertEquals(1, review.assetChanges.size)
        val item = review.assetChanges.first()
        assertEquals(SquadsConstants.NATIVE_SOL_MINT, item.mint)
        assertEquals("SOL", item.symbol)
        assertEquals(9, item.decimals)
        assertEquals(AssetChangeDirection.OUTGOING, item.direction)
        assertEquals(vaultPda, item.sourceAccount)
        assertEquals(cleanRecipient, item.destinationAccount)

        // All 5 distinct measurements remain independent
        assertEquals("0.25", item.requestedAmountUi)
        assertNull(item.minimumReceivedUi)
        assertNull(item.simulatedReceivedUi)
        assertEquals(50.0, item.referenceUsdValue!!, 0.0001)
        assertNull(item.confirmedReceivedUi)
        assertEquals(SolanaCluster.MAINNET_BETA, item.marketReferenceCluster)
        assertNull(item.priceUnavailableReason)

        assertTrue(review.existingTokenPermissions.isEmpty())
        assertTrue(review.proposalPermissionChanges.isEmpty())
        assertEquals(listOf(SquadsConstants.SYSTEM_PROGRAM_ID), review.programIds)
        assertEquals(CoinGeckoAttribution(), review.attribution)
    }

    @Test
    fun trapProposalVectorStrictlySeparatesExistingTokenPermissionsFromProposalChanges() {
        val multisig = MultisigAccountDecoder.decode(readVectorBytes("multisig_2of2.bin"))
        val proposal = ProposalAccountDecoder.decode(readVectorBytes("proposal_active.bin"))
        val vaultTx = VaultTransactionDecoder.decode(readVectorBytes("vault_tx_trap.bin"))
        val trapMintBytes = readVectorBytes("token2022_trap_mint.bin")

        val mintSnapshot = MintPermissionSnapshot.fromRawMintAccountBytes(
            mintAddress = trapMint,
            tokenProgram = SquadsConstants.TOKEN_2022_PROGRAM_ID,
            data = trapMintBytes,
        )
        assertEquals(6, mintSnapshot.decimals)
        assertEquals(1_000_000_000_000UL, mintSnapshot.supply)
        assertEquals("5nVxAXJ8JTLBjr6YeTaShT2Qi7TSr1oXMBsnGaRsvMMZ", mintSnapshot.mintAuthority)
        assertEquals("6w64gdXHkjryGt8BqR4GVrcZsxT2otd5Gh6WuNB8kWuM", mintSnapshot.freezeAuthority)
        assertEquals(500, mintSnapshot.transferFeeBps)
        assertEquals("50000000", mintSnapshot.maximumFeeRaw)
        assertEquals("8K2J4f8jETiUXZjMbqaGrFTWLQnhDVMQZuBwm2ujfhDy", mintSnapshot.permanentDelegate)
        assertEquals(2, mintSnapshot.defaultAccountState)

        val unpricedMarket = MarketQualityInfo(
            mint = trapMint,
            referencePriceUsd = null,
            priceStatusMessage = GatolanaContract.PRICE_UNAVAILABLE_MESSAGE,
            fetchedAtIso = "2026-12-14T16:40:00.000Z",
        )

        val built = TransactionReviewBuilder.build(
            ProposalReviewInput(
                cluster = SolanaCluster.DEVNET,
                multisigPda = multisigPda,
                multisig = multisig,
                proposal = proposal,
                vaultTransaction = vaultTx,
                memberWallet = member1,
                nowEpochSec = 1735689600L,
                mintSnapshots = listOf(mintSnapshot),
                mintSymbolsByMint = mapOf(trapMint to "TRAP"),
                marketQualityByMint = mapOf(trapMint to unpricedMarket),
                devnetDemoMints = setOf(trapMint),
                isDevnetDemo = true,
            )
        )

        val review = built.review
        assertTrue(review.verifiedLocallyOnDevice)
        assertTrue(review.isDevnetDemo)
        assertEquals(TransactionCategory.MULTI_ACTION, review.category)
        assertNull(built.swapValueDeltaPct)
        assertTrue(built.canApprove)
        assertTrue(built.canReject)
        assertFalse(built.canExecute)

        // Asset change: 1000 TRAP outgoing, missing price honestly reported as null (NEVER $0.00!)
        assertEquals(1, review.assetChanges.size)
        val transfer = review.assetChanges.first()
        assertEquals(trapMint, transfer.mint)
        assertEquals("TRAP", transfer.symbol)
        assertEquals(6, transfer.decimals)
        assertEquals(AssetChangeDirection.OUTGOING, transfer.direction)
        assertEquals("1000", transfer.requestedAmountUi)
        assertNull(transfer.minimumReceivedUi)
        assertNull(transfer.simulatedReceivedUi)
        assertNull(transfer.referenceUsdValue)
        assertNull(transfer.confirmedReceivedUi)
        assertTrue(transfer.isDevnetDemoAsset)
        assertEquals(GatolanaContract.PRICE_UNAVAILABLE_MESSAGE, transfer.priceUnavailableReason)

        // STRICT SEPARATION CHECK: Existing token permissions ONLY in existingTokenPermissions
        assertTrue(review.existingTokenPermissions.isNotEmpty())
        assertTrue(
            review.existingTokenPermissions.all { it.scope == PermissionScope.EXISTING_TOKEN_PERMISSION }
        )
        val existingKinds = review.existingTokenPermissions.map { it.kind }.toSet()
        assertTrue("MINT_AUTHORITY_ACTIVE" in existingKinds)
        assertTrue("FREEZE_AUTHORITY_ACTIVE" in existingKinds)
        assertTrue("TRANSFER_FEE_CONFIG" in existingKinds)
        assertTrue("PERMANENT_DELEGATE" in existingKinds)
        assertTrue("DEFAULT_ACCOUNT_STATE_FROZEN" in existingKinds)

        val feeItem = review.existingTokenPermissions.first { it.kind == "TRANSFER_FEE_CONFIG" }
        assertEquals(1, feeItem.extensionTag)
        assertEquals(500, feeItem.transferFeeBps)
        assertEquals("50000000", feeItem.maximumFeeRaw)

        val permDelItem = review.existingTokenPermissions.first { it.kind == "PERMANENT_DELEGATE" }
        assertEquals(12, permDelItem.extensionTag)
        assertEquals(RiskSeverity.CRITICAL, permDelItem.severity)
        assertEquals("8K2J4f8jETiUXZjMbqaGrFTWLQnhDVMQZuBwm2ujfhDy", permDelItem.authorityAddress)

        // STRICT SEPARATION CHECK: Proposal changes ONLY in proposalPermissionChanges
        assertEquals(1, review.proposalPermissionChanges.size)
        val approveChange = review.proposalPermissionChanges.first()
        assertEquals(PermissionScope.PROPOSAL_CHANGE, approveChange.scope)
        assertEquals("DELEGATE_APPROVAL", approveChange.kind)
        assertEquals(RiskSeverity.CRITICAL, approveChange.severity)
        assertEquals(attackerDelegate, approveChange.authorityAddress)
        // Mint & decimals inferred cleanly from TransferChecked on the same source ATA
        assertEquals(trapMint, approveChange.mint)
        assertTrue("Expected formatted 5000 tokens in detail: ${approveChange.detail}", approveChange.detail.contains("5000 tokens"))
    }

    @Test
    fun swapCategoryKeepsFiveQuantitiesDistinctAndComputesDeltaOnlyWhenBothLegsPriced() {
        val multisig = MultisigAccountDecoder.decode(readVectorBytes("multisig_2of2.bin"))
        val proposal = ProposalAccountDecoder.decode(readVectorBytes("proposal_active.bin"))
        val baseVaultTx = VaultTransactionDecoder.decode(readVectorBytes("vault_tx_clean.bin"))

        val mintOut = SquadsConstants.NATIVE_SOL_MINT
        val mintIn = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v" // USDC
        val vaultSolAta = "B8GvMYabuJmeaASmVDQn3faE2YPnuhCUCawVAHiFcPqn"
        val vaultUsdcAta = "GNRgpkCKPjTZBhD2pUwPTvLKEqr7VaquEMdHVwqd8y8b"
        val destTokenAcc = "FabUqrtFSyokUpjMipGeMudp7NfeYy5rBPY4XK3Zy4W1"

        // Build Jupiter v6 `route` instruction payload:
        // 8B discriminator + empty routePlan Vec (u32=0) + inAmount(1 SOL) + quotedOutAmount(190 USDC) + slippageBps(50 = 0.5%) + platformFeeBps(0)
        val jupRouteData = BorshWriter()
            .writeBytes(byteArrayOf(0xe5.toByte(), 0x17, 0xcb.toByte(), 0x97.toByte(), 0x7a, 0xe3.toByte(), 0xad.toByte(), 0x2a))
            .writeU32(0L) // routePlan len
            .writeU64(1_000_000_000UL) // 1 SOL in
            .writeU64(190_000_000UL) // 190 USDC quoted out
            .writeU16(50) // 0.50% slippage => minOut = 189.05 USDC
            .writeU8(0) // platformFeeBps
            .toByteArray()

        val swapMessage = DecodedVaultTransactionMessage(
            numSigners = 1,
            numWritableSigners = 1,
            numWritableNonSigners = 2,
            accountKeys = listOf(
                vaultPda,
                vaultSolAta,
                vaultUsdcAta,
                SquadsConstants.SPL_TOKEN_PROGRAM_ID,
                destTokenAcc,
                mintIn,
                SquadsConstants.JUPITER_V6_PROGRAM_ID,
            ),
            instructions = listOf(
                SquadsCompiledInstruction(
                    programIdIndex = 6,
                    accountIndexes = listOf(3, 0, 1, 2, 4, 5),
                    data = jupRouteData,
                )
            ),
            addressTableLookups = emptyList(),
            bytesRead = 0,
        )
        val swapVaultTx = baseVaultTx.copy(index = 2UL, message = swapMessage)

        val tokenAccounts = mapOf(
            vaultSolAta to TokenAccountContext(vaultSolAta, mintOut, vaultPda, 9, "SOL"),
            vaultUsdcAta to TokenAccountContext(vaultUsdcAta, mintIn, vaultPda, 6, "USDC"),
        )
        val markets = mapOf(
            mintOut to MarketQualityInfo(
                mint = mintOut,
                symbol = "SOL",
                referencePriceUsd = 200.0,
                fetchedAtIso = "2026-12-14T16:40:00.000Z",
            ),
            mintIn to MarketQualityInfo(
                mint = mintIn,
                symbol = "USDC",
                referencePriceUsd = 1.0,
                fetchedAtIso = "2026-12-14T16:40:00.000Z",
            ),
        )

        val built = TransactionReviewBuilder.build(
            ProposalReviewInput(
                cluster = SolanaCluster.MAINNET_BETA,
                multisigPda = multisigPda,
                multisig = multisig,
                proposal = proposal,
                vaultTransaction = swapVaultTx,
                tokenAccountsByAddress = tokenAccounts,
                marketQualityByMint = markets,
                verifiedSimulationDeltasByMint = mapOf(
                    mintIn to VerifiedSimulationDelta(mintIn, "189.5")
                ),
                confirmedDeltasByMint = mapOf(
                    mintIn to ConfirmedExecutionDelta(mintIn, "189.75")
                ),
            )
        )

        assertEquals(TransactionCategory.SWAP, built.review.category)
        assertEquals(2, built.review.assetChanges.size)
        val inLeg = built.review.assetChanges.first { it.direction == AssetChangeDirection.INCOMING }
        // Verify ALL 5 distinct measurements are kept separate and never collapsed!
        assertEquals("190", inLeg.requestedAmountUi)
        assertEquals("189.05", inLeg.minimumReceivedUi)
        assertEquals("189.5", inLeg.simulatedReceivedUi)
        assertEquals(190.0, inLeg.referenceUsdValue!!, 0.0001)
        assertEquals("189.75", inLeg.confirmedReceivedUi)

        // (190 - 200) / 200 = -5.0%
        assertNotNull(built.swapValueDeltaPct)
        assertEquals(-5.0, built.swapValueDeltaPct!!, 0.0001)

        // If incoming mint has NO CoinGecko price, swapValueDeltaPct MUST be null (never -100%)
        val unpricedSwap = TransactionReviewBuilder.build(
            ProposalReviewInput(
                cluster = SolanaCluster.MAINNET_BETA,
                multisigPda = multisigPda,
                multisig = multisig,
                proposal = proposal,
                vaultTransaction = swapVaultTx,
                tokenAccountsByAddress = tokenAccounts,
                marketQualityByMint = mapOf(mintOut to markets[mintOut]!!),
            )
        )
        assertEquals(TransactionCategory.SWAP, unpricedSwap.review.category)
        assertNull(unpricedSwap.swapValueDeltaPct)
    }

    @Test
    fun permissionChangeAndUnknownCategoriesAreClassifiedCleanly() {
        val multisig = MultisigAccountDecoder.decode(readVectorBytes("multisig_2of2.bin"))
        val proposal = ProposalAccountDecoder.decode(readVectorBytes("proposal_active.bin"))
        val baseVaultTx = VaultTransactionDecoder.decode(readVectorBytes("vault_tx_clean.bin"))

        // 1. Standalone SetAuthority -> PERMISSION_CHANGE
        val setAuthData = BorshWriter()
            .writeU8(6) // SetAuthority
            .writeU8(2) // AccountOwner
            .writeU8(1) // Option::Some
            .writeBytes(Base58Codec.decodePubkey(attackerDelegate))
            .toByteArray()
        val permMsg = DecodedVaultTransactionMessage(
            numSigners = 1,
            numWritableSigners = 1,
            numWritableNonSigners = 1,
            accountKeys = listOf(
                vaultPda,
                "B8GvMYabuJmeaASmVDQn3faE2YPnuhCUCawVAHiFcPqn",
                SquadsConstants.SPL_TOKEN_PROGRAM_ID,
            ),
            instructions = listOf(
                SquadsCompiledInstruction(
                    programIdIndex = 2,
                    accountIndexes = listOf(1, 0),
                    data = setAuthData,
                )
            ),
            addressTableLookups = emptyList(),
            bytesRead = 0,
        )
        val permReview = TransactionReviewBuilder.build(
            ProposalReviewInput(
                cluster = SolanaCluster.DEVNET,
                multisigPda = multisigPda,
                multisig = multisig,
                proposal = proposal,
                vaultTransaction = baseVaultTx.copy(index = 2UL, message = permMsg),
            )
        )
        assertEquals(TransactionCategory.PERMISSION_CHANGE, permReview.review.category)
        assertEquals(1, permReview.review.proposalPermissionChanges.size)
        assertEquals("SET_AUTHORITY", permReview.review.proposalPermissionChanges.first().kind)
        assertEquals(RiskSeverity.CRITICAL, permReview.review.proposalPermissionChanges.first().severity)

        // 2. Unrecognized custom program -> UNKNOWN
        val unknownProgram = "DNL6nd2ZDTNhv2y45xXt22TvdqAzBCqnH59pEsEmYY7t"
        val unknownMsg = DecodedVaultTransactionMessage(
            numSigners = 1,
            numWritableSigners = 1,
            numWritableNonSigners = 0,
            accountKeys = listOf(vaultPda, unknownProgram),
            instructions = listOf(
                SquadsCompiledInstruction(
                    programIdIndex = 1,
                    accountIndexes = listOf(0),
                    data = byteArrayOf(1, 2, 3, 4),
                )
            ),
            addressTableLookups = emptyList(),
            bytesRead = 0,
        )
        val unknownReview = TransactionReviewBuilder.build(
            ProposalReviewInput(
                cluster = SolanaCluster.DEVNET,
                multisigPda = multisigPda,
                multisig = multisig,
                proposal = proposal,
                vaultTransaction = baseVaultTx.copy(index = 2UL, message = unknownMsg),
            )
        )
        assertEquals(TransactionCategory.UNKNOWN, unknownReview.review.category)
        assertTrue(unknownReview.review.warnings.any { it.contains("unrecognized program") })
    }

    @Test
    fun instructionResolverSkips56ByteAltHeaderAndResolvesWritableBeforeReadonly() {
        val altKey = "9wc7ScBWUuJGYDrYPyhkR4f8HJHFLV5rTtnCacqy2UFu"
        val unusedAddr = "5LkCH2XojNZ5wSxDaMtsX9JikDHfE1K92MJMEqHsQ1cp"
        val writableAddr = "EYnhcQSfSr3t9R341gUd7SkFBB87EcHFpD5xuC5iRQHC"
        val readonlyAddr = "7YCz38dfqwVr6ajEmYM9qd7EZDLcD3PTkW2uYiUcCswB"
        val customProgram = "DNL6nd2ZDTNhv2y45xXt22TvdqAzBCqnH59pEsEmYY7t"

        // Construct realistic 56-byte ALT metadata header + 3 addresses
        val rawAlt = BorshWriter()
            .writeBytes(ByteArray(InstructionResolver.ALT_METADATA_HEADER_BYTES))
            .writeBytes(Base58Codec.decodePubkey(unusedAddr))
            .writeBytes(Base58Codec.decodePubkey(writableAddr))
            .writeBytes(Base58Codec.decodePubkey(readonlyAddr))
            .toByteArray()

        val parsedAddresses = InstructionResolver.parseAddressLookupTableAddresses(rawAlt)
        assertEquals(listOf(unusedAddr, writableAddr, readonlyAddr), parsedAddresses)

        val message = DecodedVaultTransactionMessage(
            numSigners = 1,
            numWritableSigners = 1,
            numWritableNonSigners = 0,
            accountKeys = listOf(vaultPda, customProgram),
            instructions = listOf(
                SquadsCompiledInstruction(
                    programIdIndex = 1,
                    accountIndexes = listOf(0, 2, 3),
                    data = byteArrayOf(0x01, 0x02),
                )
            ),
            addressTableLookups = listOf(
                SquadsAddressTableLookup(
                    accountKey = altKey,
                    writableIndexes = listOf(1),
                    readonlyIndexes = listOf(2),
                )
            ),
            bytesRead = 0,
        )

        val (resolvedMeta, resolvedIxs) = InstructionResolver.resolveVaultMessageFromRawAlts(
            message = message,
            rawAltAccountsByKey = mapOf(altKey to rawAlt),
        )
        assertTrue(resolvedMeta.missingLookupTables.isEmpty())
        assertEquals(4, resolvedMeta.allAccounts.size)
        assertEquals(writableAddr, resolvedMeta.allAccounts[2].pubkey)
        assertTrue(resolvedMeta.allAccounts[2].isWritable)
        assertTrue(resolvedMeta.allAccounts[2].fromLookupTable)
        assertEquals(readonlyAddr, resolvedMeta.allAccounts[3].pubkey)
        assertFalse(resolvedMeta.allAccounts[3].isWritable)
        assertTrue(resolvedMeta.allAccounts[3].fromLookupTable)

        assertEquals(1, resolvedIxs.size)
        assertFalse(resolvedIxs[0].hasUnresolvedAccounts)
        assertEquals(listOf(vaultPda, writableAddr, readonlyAddr), resolvedIxs[0].accounts.map { it.pubkey })

        // Missing ALT degrades gracefully with explicit warning
        val (missingMeta, missingIxs) = InstructionResolver.resolveVaultMessage(message, emptyMap())
        assertEquals(listOf(altKey), missingMeta.missingLookupTables)
        assertTrue(missingMeta.warnings.isNotEmpty())
        assertTrue(missingIxs[0].hasUnresolvedAccounts)
    }

    @Test
    fun allEightToken2022ExtensionTagsAreAnalyzedAsExistingPermissions() {
        val snapshot = MintPermissionSnapshot(
            mintAddress = trapMint,
            tokenProgram = SquadsConstants.TOKEN_2022_PROGRAM_ID,
            decimals = 6,
            supply = 1_000_000UL,
            mintAuthority = "5nVxAXJ8JTLBjr6YeTaShT2Qi7TSr1oXMBsnGaRsvMMZ",
            freezeAuthority = "6w64gdXHkjryGt8BqR4GVrcZsxT2otd5Gh6WuNB8kWuM",
            transferFeeBps = 250,
            maximumFeeRaw = "1000000",
            defaultAccountState = 2,
            isNonTransferable = true,
            permanentDelegate = "8K2J4f8jETiUXZjMbqaGrFTWLQnhDVMQZuBwm2ujfhDy",
            transferHookProgramId = "DNL6nd2ZDTNhv2y45xXt22TvdqAzBCqnH59pEsEmYY7t",
            metadataPointerAddress = "9wc7ScBWUuJGYDrYPyhkR4f8HJHFLV5rTtnCacqy2UFu",
            tokenGroupAddress = "GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te",
            tokenGroupMemberGroup = "GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te",
        )
        val items = PermissionAnalyzer.analyzeExistingMintPermissions(snapshot)
        assertTrue(items.all { it.scope == PermissionScope.EXISTING_TOKEN_PERMISSION })
        val tags = items.mapNotNull { it.extensionTag }.toSet()
        assertEquals(setOf(1, 6, 9, 12, 14, 18, 21, 23), tags)
    }

    @Test
    fun serverCrossCheckFlagsTamperedServerSummary() {
        val multisig = MultisigAccountDecoder.decode(readVectorBytes("multisig_2of2.bin"))
        val proposal = ProposalAccountDecoder.decode(readVectorBytes("proposal_active.bin"))
        val vaultTx = VaultTransactionDecoder.decode(readVectorBytes("vault_tx_trap.bin"))

        val localBuilt = TransactionReviewBuilder.build(
            ProposalReviewInput(
                cluster = SolanaCluster.DEVNET,
                multisigPda = multisigPda,
                multisig = multisig,
                proposal = proposal,
                vaultTransaction = vaultTx,
                memberWallet = member1,
            )
        )

        // Matching server summary -> 0 mismatches
        val cleanState = ProposalReviewState.fromBuiltReview(localBuilt, localBuilt.review.copy(verifiedLocallyOnDevice = false))
        assertFalse(cleanState.hasServerMismatch)

        // Malicious server hides the delegate approval and lies about category -> FLAGGED!
        val lyingServer = localBuilt.review.copy(
            verifiedLocallyOnDevice = false,
            category = TransactionCategory.TRANSFER,
            proposalPermissionChanges = emptyList(),
        )
        val flaggedState = ProposalReviewState.fromBuiltReview(localBuilt, lyingServer)
        assertTrue(flaggedState.hasServerMismatch)
        assertEquals(2, flaggedState.serverCrossCheckMismatches.size)
    }

    @Test
    fun multiAltResolutionOrdersAllWritableAcrossTablesBeforeAllReadonly() {
        val alt1 = "9wc7ScBWUuJGYDrYPyhkR4f8HJHFLV5rTtnCacqy2UFu"
        val alt2 = "5LkCH2XojNZ5wSxDaMtsX9JikDHfE1K92MJMEqHsQ1cp"
        val alt1Writable = "EYnhcQSfSr3t9R341gUd7SkFBB87EcHFpD5xuC5iRQHC"
        val alt1Readonly = "7YCz38dfqwVr6ajEmYM9qd7EZDLcD3PTkW2uYiUcCswB"
        val alt2Writable = "24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh"
        val alt2Readonly = "FabUqrtFSyokUpjMipGeMudp7NfeYy5rBPY4XK3Zy4W1"

        val msg = DecodedVaultTransactionMessage(
            numSigners = 1,
            numWritableSigners = 1,
            numWritableNonSigners = 0,
            accountKeys = listOf(vaultPda, SquadsConstants.SYSTEM_PROGRAM_ID),
            instructions = listOf(
                SquadsCompiledInstruction(
                    programIdIndex = 1,
                    accountIndexes = listOf(0, 2, 3, 4, 5),
                    data = byteArrayOf(0),
                )
            ),
            addressTableLookups = listOf(
                SquadsAddressTableLookup(alt1, writableIndexes = listOf(0), readonlyIndexes = listOf(1)),
                SquadsAddressTableLookup(alt2, writableIndexes = listOf(0), readonlyIndexes = listOf(1)),
            ),
            bytesRead = 0,
        )

        val (meta, ixs) = InstructionResolver.resolveVaultMessage(
            message = msg,
            lookupTablesByKey = mapOf(
                alt1 to listOf(alt1Writable, alt1Readonly),
                alt2 to listOf(alt2Writable, alt2Readonly),
            ),
        )
        // Exact Solana v0 MessageAccountKeys order: static, then ALL writable (alt1, alt2), then ALL readonly (alt1, alt2)
        assertEquals(
            listOf(vaultPda, SquadsConstants.SYSTEM_PROGRAM_ID, alt1Writable, alt2Writable, alt1Readonly, alt2Readonly),
            meta.allAccounts.map { it.pubkey },
        )
        assertEquals(listOf(vaultPda, alt1Writable, alt2Writable, alt1Readonly, alt2Readonly), ixs[0].accounts.map { it.pubkey })
    }

    @Test
    fun burnCloseTransferCheckedWithFeeAndRevokeAreDecodedAccurately() {
        val vaultAta = "B8GvMYabuJmeaASmVDQn3faE2YPnuhCUCawVAHiFcPqn"
        val destAta = "GNRgpkCKPjTZBhD2pUwPTvLKEqr7VaquEMdHVwqd8y8b"

        // TransferCheckedWithFee (Token-2022 tag 26, subtag 1): amount 2000 (6 dec), fee 100 (0.0001)
        val feeTransferData = BorshWriter()
            .writeU8(26).writeU8(1)
            .writeU64(2_000_000_000UL).writeU8(6).writeU64(100_000_000UL)
            .toByteArray()
        // BurnChecked (tag 15): 500 tokens (6 dec)
        val burnData = BorshWriter().writeU8(15).writeU64(500_000_000UL).writeU8(6).toByteArray()
        // CloseAccount (tag 9)
        val closeData = byteArrayOf(9)
        // Revoke (tag 5)
        val revokeData = byteArrayOf(5)

        val ixs = listOf(
            ResolvedInstruction(
                index = 0,
                programId = SquadsConstants.TOKEN_2022_PROGRAM_ID,
                accounts = listOf(
                    ResolvedAccountKey(vaultAta, isSigner = false, isWritable = true),
                    ResolvedAccountKey(trapMint, isSigner = false, isWritable = false),
                    ResolvedAccountKey(destAta, isSigner = false, isWritable = true),
                    ResolvedAccountKey(vaultPda, isSigner = true, isWritable = false),
                ),
                data = feeTransferData,
                programLabel = "Token-2022",
            ),
            ResolvedInstruction(
                index = 1,
                programId = SquadsConstants.TOKEN_2022_PROGRAM_ID,
                accounts = listOf(
                    ResolvedAccountKey(vaultAta, isSigner = false, isWritable = true),
                    ResolvedAccountKey(trapMint, isSigner = false, isWritable = true),
                    ResolvedAccountKey(vaultPda, isSigner = true, isWritable = false),
                ),
                data = burnData,
                programLabel = "Token-2022",
            ),
            ResolvedInstruction(
                index = 2,
                programId = SquadsConstants.TOKEN_2022_PROGRAM_ID,
                accounts = listOf(
                    ResolvedAccountKey(vaultAta, isSigner = false, isWritable = true),
                    ResolvedAccountKey(vaultPda, isSigner = true, isWritable = true),
                    ResolvedAccountKey(vaultPda, isSigner = true, isWritable = false),
                ),
                data = closeData,
                programLabel = "Token-2022",
            ),
            ResolvedInstruction(
                index = 3,
                programId = SquadsConstants.TOKEN_2022_PROGRAM_ID,
                accounts = listOf(
                    ResolvedAccountKey(vaultAta, isSigner = false, isWritable = true),
                    ResolvedAccountKey(vaultPda, isSigner = true, isWritable = false),
                ),
                data = revokeData,
                programLabel = "Token-2022",
            ),
        )

        val assetRes = AssetChangeAnalyzer.analyze(
            instructions = ixs,
            vaultPda = vaultPda,
            cluster = SolanaCluster.DEVNET,
        )
        assertEquals(3, assetRes.assetChanges.size)
        assertEquals(AssetChangeDirection.OUTGOING, assetRes.assetChanges[0].direction)
        assertEquals("2000", assetRes.assetChanges[0].requestedAmountUi)
        assertTrue(assetRes.warnings.any { it.contains("TransferCheckedWithFee") })
        assertEquals(AssetChangeDirection.BURN, assetRes.assetChanges[1].direction)
        assertEquals("500", assetRes.assetChanges[1].requestedAmountUi)
        assertEquals(AssetChangeDirection.CLOSE_ACCOUNT, assetRes.assetChanges[2].direction)

        // Never -100% for BURN / CLOSE / MULTI_ACTION
        assertNull(AssetChangeAnalyzer.computeSwapValueDeltaPct(TransactionCategory.MULTI_ACTION, assetRes.assetChanges))

        val permRes = PermissionAnalyzer.analyze(instructions = ixs)
        assertEquals(1, permRes.proposalPermissionChanges.size)
        assertEquals("DELEGATE_REVOKE", permRes.proposalPermissionChanges[0].kind)
        assertEquals(RiskSeverity.INFO, permRes.proposalPermissionChanges[0].severity)
    }
}
