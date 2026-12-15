package app.gatolana.mobile.security

import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.solana.review.ResolvedAccountKey
import app.gatolana.mobile.solana.review.ResolvedInstruction
import app.gatolana.mobile.solana.review.TokenAccountContext
import app.gatolana.mobile.solana.squads.SquadsConstants
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionEconomicImpactAnalyzerTest {

    companion object {
        private const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        private const val SOL_MINT = "So11111111111111111111111111111111111111112"
        private const val FAKE_USDC_MINT = "7xK9pQ2vR8nW4cB6tY1mL5hD3jF9sE2aU8xV4nK7mP28"
        private const val TOKEN_ACC = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        private const val OWNER = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"
        private const val DELEGATE = "Drn9xK4mV2pL8qR6sT1wY5zA3bC7dE9fG2hJ4kM8nP11"
    }

    @Test
    fun computesBalanceExposedCappedAtWalletBalanceForUnlimitedAndPartialApprovals() {
        val approveUnlimitedIx = ResolvedInstruction(
            index = 0,
            programId = SquadsConstants.SPL_TOKEN_PROGRAM_ID,
            accounts = listOf(
                ResolvedAccountKey(TOKEN_ACC, isSigner = false, isWritable = true),
                ResolvedAccountKey(DELEGATE, isSigner = false, isWritable = false),
                ResolvedAccountKey(OWNER, isSigner = true, isWritable = false),
            ),
            data = byteArrayOf(4) + LocalSolanaPrimitives.u64ToLeBytes(ULong.MAX_VALUE),
            programLabel = "SPL Token",
        )
        val marketMap = mapOf(
            USDC_MINT to MarketQualityInfo(
                mint = USDC_MINT,
                symbol = "USDC",
                name = "USD Coin",
                referencePriceUsd = 1.0,
                largestPoolLiquidityUsd = 100_000_000.0,
                fetchedAtIso = "2026-12-15T14:00:00Z",
            ),
        )
        val balMap = mapOf(
            TOKEN_ACC to TokenBalanceContext(
                mint = USDC_MINT,
                tokenAccount = TOKEN_ACC,
                balanceRaw = 4_820_000_000UL,
                decimals = 6,
                symbol = "USDC",
            ),
        )
        val acctCtx = mapOf(
            TOKEN_ACC to TokenAccountContext(
                accountAddress = TOKEN_ACC,
                mint = USDC_MINT,
                owner = OWNER,
                decimals = 6,
                symbol = "USDC",
            ),
        )

        val unlimitedResult = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            instructions = listOf(approveUnlimitedIx),
            marketByMint = marketMap,
            walletBalancesByAccount = balMap,
            tokenAccountsByAddress = acctCtx,
        )
        assertNull(unlimitedResult.estimatedValueChangeUsd)
        assertEquals(4_820.0, unlimitedResult.balanceExposedUsd!!, 0.0001)
        assertEquals("Unlimited", unlimitedResult.exposureScopeLabel)
        assertEquals(DELEGATE, unlimitedResult.delegateAddress)

        // Partial allowance (250 USDC < 4,820 USDC balance)
        val approvePartialIx = approveUnlimitedIx.copy(
            data = byteArrayOf(4) + LocalSolanaPrimitives.u64ToLeBytes(250_000_000UL),
        )
        val partialResult = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            instructions = listOf(approvePartialIx),
            marketByMint = marketMap,
            walletBalancesByAccount = balMap,
            tokenAccountsByAddress = acctCtx,
        )
        assertEquals(250.0, partialResult.balanceExposedUsd!!, 0.0001)
        assertEquals("Delegate allowance", partialResult.exposureScopeLabel)
    }

    @Test
    fun setAuthorityExposesFullAccountBalanceAndMissingPriceNeverCollapsesToZero() {
        val setAuthorityPerm = PermissionItem(
            scope = PermissionScope.PROPOSAL_CHANGE,
            kind = "SET_AUTHORITY",
            severity = RiskSeverity.CRITICAL,
            title = "Changes account owner",
            detail = "Transfers authority over USDC token account",
            mint = USDC_MINT,
            authorityAddress = DELEGATE,
        )
        val balByMint = mapOf(
            USDC_MINT to TokenBalanceContext(
                mint = USDC_MINT,
                tokenAccount = TOKEN_ACC,
                balanceRaw = 1_500_000_000UL,
                decimals = 6,
                symbol = "USDC",
            ),
        )

        val priced = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            permissionChanges = listOf(setAuthorityPerm),
            marketByMint = mapOf(
                USDC_MINT to MarketQualityInfo(
                    mint = USDC_MINT,
                    symbol = "USDC",
                    referencePriceUsd = 1.0,
                    fetchedAtIso = "2026-12-15T14:00:00Z",
                ),
            ),
            walletBalancesByMint = balByMint,
        )
        assertEquals(1_500.0, priced.balanceExposedUsd!!, 0.0001)
        assertEquals("Full account authority", priced.exposureScopeLabel)

        val unpriced = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            permissionChanges = listOf(setAuthorityPerm),
            marketByMint = emptyMap(),
            walletBalancesByMint = balByMint,
        )
        assertNull("Missing price must keep balanceExposedUsd null, never $0.00", unpriced.balanceExposedUsd)
        assertTrue(unpriced.isPriceUnavailable)
    }

    @Test
    fun computesLiquidityRatioAndFakeTokenMismatchOnSwapLegs() {
        val sendSol = AssetChangeItem(
            mint = SOL_MINT,
            symbol = "SOL",
            decimals = 9,
            direction = AssetChangeDirection.OUTGOING,
            requestedAmountUi = "2.5",
        )
        val recvFakeUsdc = AssetChangeItem(
            mint = FAKE_USDC_MINT,
            symbol = "USDC",
            decimals = 6,
            direction = AssetChangeDirection.INCOMING,
            requestedAmountUi = "425.0",
        )
        val marketMap = mapOf(
            SOL_MINT to MarketQualityInfo(
                mint = SOL_MINT,
                symbol = "SOL",
                name = "Wrapped SOL",
                referencePriceUsd = 170.0,
                largestPoolLiquidityUsd = 50_000_000.0,
                fetchedAtIso = "2026-12-15T14:00:00Z",
            ),
            FAKE_USDC_MINT to MarketQualityInfo(
                mint = FAKE_USDC_MINT,
                symbol = "USDC",
                name = "USD Coin",
                referencePriceUsd = null,
                largestPoolLiquidityUsd = 1_420.0,
                poolAgeDays = 0.25,
                fetchedAtIso = "2026-12-15T14:00:00Z",
            ),
        )

        val result = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            assetChanges = listOf(sendSol, recvFakeUsdc),
            marketByMint = marketMap,
        )

        // Incoming leg has null price -> estimatedValueChangeUsd MUST stay null (not -$425 or $0)
        assertNull(result.estimatedValueChangeUsd)
        assertTrue(result.isPriceUnavailable)
        assertTrue(result.lowLiquidityWarning)
        assertTrue(result.highPriceImpactWarning)
        assertEquals(1_420.0, result.primaryPoolLiquidityUsd!!, 0.01)
        assertTrue((result.priceImpactPct ?: 0.0) > 25.0)
        assertEquals(1, result.tokenMismatches.size)
        assertEquals(USDC_MINT, result.tokenMismatches.single().expectedMint)
        assertEquals(FAKE_USDC_MINT, result.tokenMismatches.single().receivedMint)
    }

    @Test
    fun demoRiskFixturesHeroDemoDecodesRealWireTransactionAndLocksSimulationOnly() {
        val hero = DemoRiskFixtures.unlimitedApprovalHero()
        assertTrue(hero.simulationOnly)
        assertNotNull(hero.simulationReason)
        assertEquals(4_820.0, hero.balanceExposedUsd!!, 0.0001)
        assertEquals("Unlimited", hero.exposureScopeLabel)
        assertEquals("USDC", hero.exposureTokenSymbol)
        assertTrue(hero.permissionChanges.any { it.kind == "DELEGATE_APPROVAL" })
        assertTrue(hero.technicalDetailsLines.any { it.contains("Decoded wire size:") })

        assertTrue(DemoRiskFixtures.phishingDomain().simulationOnly)
        assertTrue(DemoRiskFixtures.suspiciousConnection().simulationOnly)
        assertTrue(DemoRiskFixtures.blindSignature().simulationOnly)
        val fakeDemo = DemoRiskFixtures.fakeTokenAndPoisoning()
        assertTrue(fakeDemo.simulationOnly)
        assertNotNull(fakeDemo.tokenMismatch)
        assertNotNull(fakeDemo.addressPoisoning)
        assertTrue(DemoRiskFixtures.token2022RiskyPermissions().simulationOnly)
    }
}
