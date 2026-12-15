package app.gatolana.mobile.security

import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.SolanaCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeTokenDetectorTest {

    companion object {
        private const val CANONICAL_USDC = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        private const val CANONICAL_USDT = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB"
        private const val CANONICAL_SOL = "So11111111111111111111111111111111111111112"
        private const val CANONICAL_JUP = "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN"
        private const val CANONICAL_WIF = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"
        private const val FAKE_MINT = "7xK9pQ2vR8nW4cB6tY1mL5hD3jF9sE2aU8xV4nK7mP28"
    }

    @Test
    fun canonicalMintsPassWithoutMismatch() {
        assertEquals(19, FakeTokenDetector.CANONICAL_TOKENS.size)

        val usdc = FakeTokenDetector.check(mint = CANONICAL_USDC, symbol = "USDC", name = "USD Coin")
        assertEquals(FakeTokenVerdict.CANONICAL_MATCH, usdc.verdict)
        assertFalse(usdc.isMismatch)
        assertNull(usdc.toMismatchInfo())

        val sol = FakeTokenDetector.check(mint = CANONICAL_SOL, symbol = "wSOL", name = "Wrapped SOL")
        assertEquals(FakeTokenVerdict.CANONICAL_MATCH, sol.verdict)
        assertEquals("SOL", sol.matchedCanonical?.symbol)
    }

    @Test
    fun detectsCounterfeitUsdcUsdtSolJupAndAttachesLiquidityReasons() {
        val fakeMarket = MarketQualityInfo(
            mint = FAKE_MINT,
            symbol = "USDC",
            name = "USD Coin",
            referencePriceUsd = 0.99,
            largestPoolLiquidityUsd = 1_420.0,
            poolAgeDays = 0.25,
            sourceCluster = SolanaCluster.MAINNET_BETA,
            fetchedAtIso = "2026-12-15T14:00:00Z",
        )
        val usdcRes = FakeTokenDetector.check(
            mint = FAKE_MINT,
            symbol = "USDC",
            name = "USD Coin",
            marketQuality = fakeMarket,
        )
        assertEquals(FakeTokenVerdict.IDENTITY_MISMATCH, usdcRes.verdict)
        assertTrue(usdcRes.isMismatch)
        assertEquals(CANONICAL_USDC, usdcRes.matchedCanonical?.mint)
        val mismatch = usdcRes.toMismatchInfo()
        assertNotNull(mismatch)
        assertEquals(CANONICAL_USDC, mismatch!!.expectedMint)
        assertEquals(FAKE_MINT, mismatch.receivedMint)
        assertEquals(1_420.0, mismatch.poolLiquidityUsd!!, 0.01)
        assertTrue(mismatch.reasons.any { it.contains("Low pool liquidity") })
        assertTrue(mismatch.reasons.any { it.contains("Newly created liquidity pool") })

        val usdtRes = FakeTokenDetector.check(mint = FAKE_MINT, symbol = "USDT")
        assertEquals(FakeTokenVerdict.IDENTITY_MISMATCH, usdtRes.verdict)
        assertEquals(CANONICAL_USDT, usdtRes.matchedCanonical?.mint)

        val jupRes = FakeTokenDetector.check(mint = FAKE_MINT, symbol = "JUP", name = "Jupiter")
        assertEquals(FakeTokenVerdict.IDENTITY_MISMATCH, jupRes.verdict)
        assertEquals(CANONICAL_JUP, jupRes.matchedCanonical?.mint)
    }

    @Test
    fun detectsZeroWidthAndCyrillicGreekHomoglyphSpoofs() {
        // Zero-width space inside USDC
        val zwUsdc = FakeTokenDetector.check(
            mint = FAKE_MINT,
            symbol = "U\u200BSDC\uFEFF",
        )
        assertEquals(FakeTokenVerdict.IDENTITY_MISMATCH, zwUsdc.verdict)
        assertTrue(zwUsdc.hadHomoglyphOrZeroWidthSpoof)
        assertEquals(CANONICAL_USDC, zwUsdc.matchedCanonical?.mint)

        // Cyrillic С (U+0421) in USDС
        val cyrillicUsdc = FakeTokenDetector.check(
            mint = FAKE_MINT,
            symbol = "USD\u0421",
        )
        assertEquals(FakeTokenVerdict.IDENTITY_MISMATCH, cyrillicUsdc.verdict)
        assertTrue(cyrillicUsdc.hadHomoglyphOrZeroWidthSpoof)
        assertEquals(CANONICAL_USDC, cyrillicUsdc.matchedCanonical?.mint)

        // Greek Ο (U+039F) in SΟL
        val greekSol = FakeTokenDetector.check(
            mint = FAKE_MINT,
            symbol = "S\u039FL",
        )
        assertEquals(FakeTokenVerdict.IDENTITY_MISMATCH, greekSol.verdict)
        assertTrue(greekSol.hadHomoglyphOrZeroWidthSpoof)
        assertEquals(CANONICAL_SOL, greekSol.matchedCanonical?.mint)

        // $WIF / punctuation normalization
        val wifSpoof = FakeTokenDetector.check(
            mint = FAKE_MINT,
            symbol = "\$WIF",
        )
        assertEquals(FakeTokenVerdict.IDENTITY_MISMATCH, wifSpoof.verdict)
        assertEquals(CANONICAL_WIF, wifSpoof.matchedCanonical?.mint)
    }

    @Test
    fun customUnrecognizedTokenIsUnverifiedCustomAndDevnetIsSkipped() {
        val custom = FakeTokenDetector.check(
            mint = FAKE_MINT,
            symbol = "MYCUSTOMTOKEN",
            name = "My Custom Asset",
        )
        assertEquals(FakeTokenVerdict.UNVERIFIED_CUSTOM, custom.verdict)
        assertFalse(custom.isMismatch)
        assertNull(custom.toMismatchInfo())

        val devnet = FakeTokenDetector.check(
            mint = FAKE_MINT,
            symbol = "USDC",
            cluster = SolanaCluster.DEVNET,
        )
        assertEquals(FakeTokenVerdict.UNVERIFIED_CUSTOM, devnet.verdict)
    }
}
