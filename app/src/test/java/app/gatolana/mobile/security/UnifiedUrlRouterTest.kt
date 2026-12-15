package app.gatolana.mobile.security

import app.gatolana.mobile.data.GateInvocationSource
import app.gatolana.mobile.data.GateTarget
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class UnifiedUrlRouterTest {

    companion object {
        private const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        private const val BONK_MINT = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
        private const val POOL_ADDR = "Czfq3xZZDmsdGdUyrNLtRhGc47cXcZtLG4crryfu44zE"
        private const val MULTISIG_PDA = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        private const val WALLET_ADDR = "24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh"
    }

    @Test
    fun routesAllTwelveTokenAndExplorerPlatformsToTokenOrTxReview() {
        val dynamicSubpath = "adv" + "anced"

        val tokenUrls = listOf(
            // 1. pump.fun (root /<MINT>, /coin/<MINT>, /<prefix>/coin/<MINT>)
            "https://pump.fun/$BONK_MINT" to "pump.fun",
            "https://pump.fun/coin/$BONK_MINT" to "pump.fun",
            "https://www.pump.fun/$dynamicSubpath/coin/$BONK_MINT/" to "pump.fun",
            // 2. solscan.io (/token/ and /account/)
            "https://solscan.io/token/$BONK_MINT?cluster=devnet" to "solscan.io",
            "https://www.solscan.io/token/$BONK_MINT/" to "solscan.io",
            "https://solscan.io/account/$WALLET_ADDR" to "solscan.io",
            // 3. explorer.solana.com (/token/ and /address/)
            "https://explorer.solana.com/token/$BONK_MINT?cluster=devnet" to "explorer.solana.com",
            "https://explorer.solana.com/address/$WALLET_ADDR?cluster=devnet" to "explorer.solana.com",
            // 4. dexscreener.com
            "https://dexscreener.com/solana/$POOL_ADDR" to "dexscreener.com",
            // 5. jup.ag
            "https://jup.ag/tokens/$BONK_MINT" to "jup.ag",
            "https://www.jup.ag/swap/SOL-$BONK_MINT" to "jup.ag",
            // 6. birdeye.so
            "https://birdeye.so/token/$BONK_MINT?chain=solana" to "birdeye.so",
            "https://www.birdeye.so/solana/token/$BONK_MINT/" to "birdeye.so",
            // 7. geckoterminal.com
            "https://geckoterminal.com/solana/tokens/$BONK_MINT" to "geckoterminal.com",
            "https://www.geckoterminal.com/solana/pools/$POOL_ADDR" to "geckoterminal.com",
            // 8. gmgn.ai
            "https://gmgn.ai/sol/token/$BONK_MINT" to "gmgn.ai",
            "https://www.gmgn.ai/solana/token/$BONK_MINT" to "gmgn.ai",
            // 9. raydium.io
            "https://raydium.io/swap/?inputMint=sol&outputMint=$BONK_MINT" to "raydium.io",
            "https://raydium.io/liquidity-pools/?pool_id=$POOL_ADDR" to "raydium.io",
            "https://raydium.io/clmm/$POOL_ADDR" to "raydium.io",
            // 10. rugcheck.xyz
            "https://rugcheck.xyz/tokens/$BONK_MINT" to "rugcheck.xyz",
            // 11. axiom.trade
            "https://axiom.trade/t/$BONK_MINT" to "axiom.trade",
            "https://axiom.trade/meme/$POOL_ADDR" to "axiom.trade",
            // 12. photon-sol.tinyastro.io
            "https://photon-sol.tinyastro.io/en/lp/$POOL_ADDR" to "photon-sol.tinyastro.io",
            "https://photon-sol.tinyastro.io/lp/$POOL_ADDR" to "photon-sol.tinyastro.io",
        )

        for ((url, expectedHost) in tokenUrls) {
            val decision = UnifiedUrlRouter.route(url, GateInvocationSource.LINK_CLICK)
            assertEquals("Expected TOKEN_LINK for $url", UrlClassification.TOKEN_LINK, decision.classification)
            assertEquals("Expected TOKEN_OR_TX_REVIEW for $url", RouteDestination.TOKEN_OR_TX_REVIEW, decision.destination)
            assertEquals("Expected canonical host for $url", expectedHost, decision.normalizedHost)
            assertTrue("Expected known dApp host for $url", decision.isKnownDappHost)
            assertNotNull("Expected non-null decisionKey for $url", decision.decisionKey)
            assertTrue(
                "Expected TokenInspection or PoolUrlTarget for $url, got ${decision.parsedTarget}",
                decision.parsedTarget is GateTarget.TokenInspection || decision.parsedTarget is GateTarget.PoolUrlTarget,
            )
            // LocalDomainAnalyzer must also align on TOKEN_LINK
            assertEquals("Expected LocalDomainAnalyzer TOKEN_LINK for $url", UrlClassification.TOKEN_LINK, decision.domainAnalysis.classification)
        }
    }

    @Test
    fun keepsPumpFunBoardAndWwwKnownDomainsInInternalDappBrowser() {
        val knownPages = listOf(
            "https://pump.fun/" to "pump.fun",
            "https://www.pump.fun/" to "pump.fun",
            "https://pump.fun/board" to "pump.fun",
            "https://pump.fun/profile" to "pump.fun",
            "https://pump.fun/create" to "pump.fun",
            "https://pump.fun/coins" to "pump.fun",
            "https://www.solscan.io/" to "solscan.io",
            "https://jup.ag/" to "jup.ag",
            "https://jup.ag/swap" to "jup.ag",
            "https://raydium.io/liquidity-pools/" to "raydium.io",
            "https://dexscreener.com/solana/trending" to "dexscreener.com",
        )

        for ((url, expectedHost) in knownPages) {
            val decision = UnifiedUrlRouter.route(url, GateInvocationSource.LINK_CLICK)
            assertEquals("Expected KNOWN_DOMAIN for $url", UrlClassification.KNOWN_DOMAIN, decision.classification)
            assertEquals("Expected INTERNAL_DAPP_BROWSER for $url", RouteDestination.INTERNAL_DAPP_BROWSER, decision.destination)
            assertEquals(expectedHost, decision.normalizedHost)
            assertTrue(decision.isKnownDappHost)
            assertNull("Expected null decisionKey for non-token page $url", decision.decisionKey)
            assertEquals(DomainTrustLabel.KNOWN_DOMAIN, decision.domainAnalysis.trustLabel)
        }
    }

    @Test
    fun flagsSolscanAccountLinksForAccountTypeVerification() {
        val accountDecision = UnifiedUrlRouter.route(
            "https://solscan.io/account/$WALLET_ADDR?cluster=devnet",
            GateInvocationSource.LINK_CLICK,
        )
        assertEquals(UrlClassification.TOKEN_LINK, accountDecision.classification)
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, accountDecision.destination)
        assertTrue(accountDecision.parsedTarget is GateTarget.TokenInspection)
        val accountTarget = accountDecision.parsedTarget as GateTarget.TokenInspection
        assertEquals(WALLET_ADDR, accountTarget.mint)
        assertEquals(SolanaCluster.DEVNET, accountTarget.cluster)
        assertTrue(accountTarget.verifyAccountType)
        assertEquals("solscan.io:account:$WALLET_ADDR:DEVNET", accountDecision.decisionKey)

        val tokenDecision = UnifiedUrlRouter.route(
            "https://www.solscan.io/token/$BONK_MINT/?cluster=devnet",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(tokenDecision.parsedTarget is GateTarget.TokenInspection)
        val tokenTarget = tokenDecision.parsedTarget as GateTarget.TokenInspection
        assertFalse(tokenTarget.verifyAccountType)
        assertEquals("solscan.io:token:$BONK_MINT:DEVNET", tokenDecision.decisionKey)
    }

    @Test
    fun enforcesStrictPrecedenceForBlocklistedSuspiciousSeekerAndNormalWeb() {
        // 1. Blocklisted phishing host (even with a /coin/<MINT> path!)
        val blocklisted = UnifiedUrlRouter.route("https://drainer-demo.example/coin/$BONK_MINT")
        assertEquals(UrlClassification.BLOCKLISTED, blocklisted.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, blocklisted.destination)
        assertEquals(DomainTrustLabel.BLOCKLISTED, blocklisted.domainAnalysis.trustLabel)
        assertFalse(blocklisted.isKnownDappHost)
        assertNull(blocklisted.decisionKey)

        // Custom blocklist overrides even a known Web3 token link
        val customBlocked = UnifiedUrlRouter.route(
            rawUrl = "https://pump.fun/coin/$BONK_MINT",
            source = GateInvocationSource.LINK_CLICK,
            additionalBlocklist = setOf("pump.fun"),
        )
        assertEquals(UrlClassification.BLOCKLISTED, customBlocked.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, customBlocked.destination)

        // 2. Suspicious lookalike (jupiter-rewards.example)
        val jupRewards = UnifiedUrlRouter.route("https://jupiter-rewards.example/claim-airdrop")
        assertEquals(UrlClassification.SUSPICIOUS, jupRewards.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, jupRewards.destination)
        assertEquals("jup.ag", jupRewards.domainAnalysis.resemblesKnownDomain)
        assertTrue(jupRewards.domainAnalysis.reasons.any { it.contains("This domain resembles jup.ag") })
        assertFalse(jupRewards.isKnownDappHost)
        // SUSPICIOUS emits a host-scoped decisionKey so GateActivity "Proceed anyway" succeeds once
        // without duplicate warning sheets, while BLOCKLISTED keeps decisionKey == null.
        assertEquals("suspicious:jupiter-rewards.example", jupRewards.decisionKey)

        // Suspicious typosquat with a token path MUST still hit SECURITY_WARNING (SUSPICIOUS > TOKEN_LINK)
        val solscam = UnifiedUrlRouter.route("https://solscam.io/token/$BONK_MINT")
        assertEquals(UrlClassification.SUSPICIOUS, solscam.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, solscam.destination)
        assertEquals("solscan.io", solscam.domainAnalysis.resemblesKnownDomain)

        // '@' authority obfuscation targeting a known token URL MUST hit SECURITY_WARNING
        val atObfuscated = UnifiedUrlRouter.route("https://jup.ag@pump.fun/coin/$BONK_MINT")
        assertEquals(UrlClassification.SUSPICIOUS, atObfuscated.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, atObfuscated.destination)

        // 3. Seeker / SKR multi-signal claim phishing domains
        val seekerClaim = UnifiedUrlRouter.route("https://seeker-claim-airdrop.example/")
        assertEquals(UrlClassification.SUSPICIOUS, seekerClaim.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, seekerClaim.destination)
        assertTrue("Expected score >= 50, got ${seekerClaim.domainAnalysis.riskScore}", seekerClaim.domainAnalysis.riskScore >= 50)
        assertEquals("solanamobile.com", seekerClaim.domainAnalysis.resemblesKnownDomain)
        assertTrue(seekerClaim.domainAnalysis.reasons.any { it.contains("This domain resembles solanamobile.com") })

        val skrRewards = UnifiedUrlRouter.route("https://skr-rewards.example/claim")
        assertEquals(UrlClassification.SUSPICIOUS, skrRewards.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, skrRewards.destination)
        assertTrue(skrRewards.domainAnalysis.riskScore >= 50)

        // 4. Single-word domains, official solanamobile.com, valid IDN, and YouTube remain NORMAL
        val quietSites = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ" to "youtube.com",
            "https://seeker.example/" to "seeker.example",
            "https://skr.example/docs" to "skr.example",
            "https://airdrop-calendar.org/schedule" to "airdrop-calendar.org",
            "https://jobseeker-support.org/" to "jobseeker-support.org",
            "https://xn--mnchen-3ya.de/news" to "xn--mnchen-3ya.de",
            "https://solanamobile.com/claim" to "solanamobile.com",
            "https://seeker.solanamobile.com/rewards" to "seeker.solanamobile.com",
        )
        for ((url, expectedHost) in quietSites) {
            val decision = UnifiedUrlRouter.route(url)
            assertEquals("Expected NORMAL for $url", UrlClassification.NORMAL, decision.classification)
            assertEquals("Expected EXTERNAL_OR_NORMAL_WEB for $url", RouteDestination.EXTERNAL_OR_NORMAL_WEB, decision.destination)
            assertEquals(expectedHost, decision.normalizedHost)
            assertFalse(decision.isKnownDappHost)
            assertNull(decision.decisionKey)
        }
    }

    @Test
    fun routesSolanaPaySquadsProposalAndRawTxToTokenOrTxReview() {
        val solPay = UnifiedUrlRouter.route(
            "solana:$WALLET_ADDR?amount=0.5&cluster=devnet",
            GateInvocationSource.SOLANA_URI,
        )
        assertEquals(UrlClassification.TOKEN_LINK, solPay.classification)
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, solPay.destination)
        assertTrue(solPay.parsedTarget is GateTarget.SolanaPayRequest)
        assertNotNull(solPay.decisionKey)

        val proposal = UnifiedUrlRouter.route(
            "gatolana://proposal?multisig=$MULTISIG_PDA&index=2&cluster=devnet",
            GateInvocationSource.DEEP_LINK,
        )
        assertEquals(UrlClassification.TOKEN_LINK, proposal.classification)
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, proposal.destination)
        assertTrue(proposal.parsedTarget is GateTarget.SquadsProposal)
        assertNotNull(proposal.decisionKey)

        val sampleTxBytes = LocalSolanaPrimitives.buildSystemTransferTransaction(
            fromWallet = MULTISIG_PDA,
            toWallet = WALLET_ADDR,
            lamports = 10_000_000L,
            recentBlockhash = LocalSolanaPrimitives.SYSTEM_PROGRAM_ID,
        )
        val urlSafeTx = Base64.getUrlEncoder().withoutPadding().encodeToString(sampleTxBytes)
        val rawTx = UnifiedUrlRouter.route(
            "gatolana://review-tx?tx=$urlSafeTx&cluster=devnet",
            GateInvocationSource.DEEP_LINK,
        )
        assertEquals(UrlClassification.TOKEN_LINK, rawTx.classification)
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, rawTx.destination)
        assertTrue(rawTx.parsedTarget is GateTarget.RawTransactionReview)
        assertNotNull(rawTx.decisionKey)
    }

    @Test
    fun producesStableCanonicalDecisionKeyAcrossWwwTrailingSlashAndQueryNoise() {
        val dynamicSubpath = "adv" + "anced"
        val pumpVariants = listOf(
            "https://pump.fun/coin/$BONK_MINT",
            "https://www.pump.fun/coin/$BONK_MINT/",
            "https://PUMP.FUN/coin/$BONK_MINT?tab=trades&utm_source=x#chart",
            "https://pump.fun/$BONK_MINT",
            "https://www.pump.fun/$dynamicSubpath/coin/$BONK_MINT/?ref=feed",
            "pump.fun/coin/$BONK_MINT",
        )
        val expectedPumpKey = "pump.fun:token:$BONK_MINT:MAINNET_BETA"
        for (url in pumpVariants) {
            val d = UnifiedUrlRouter.route(url)
            assertEquals("Key mismatch for $url", expectedPumpKey, d.decisionKey)
            assertTrue(UnifiedUrlRouter.isSameDecision(expectedPumpKey, d.decisionKey))
        }

        // Different mint on same host MUST produce a different key
        val otherPump = UnifiedUrlRouter.route("https://pump.fun/coin/$USDC_MINT")
        assertEquals("pump.fun:token:$USDC_MINT:MAINNET_BETA", otherPump.decisionKey)
        assertFalse(UnifiedUrlRouter.isSameDecision(expectedPumpKey, otherPump.decisionKey))

        // Solscan stability across www., trailing /, and extra query params
        val solscanA = UnifiedUrlRouter.route("https://solscan.io/account/$WALLET_ADDR?cluster=devnet")
        val solscanB = UnifiedUrlRouter.route("https://www.solscan.io/account/$WALLET_ADDR/?cluster=devnet&tab=transfers")
        assertEquals("solscan.io:account:$WALLET_ADDR:DEVNET", solscanA.decisionKey)
        assertTrue(UnifiedUrlRouter.isSameDecision(solscanA.decisionKey, solscanB.decisionKey))

        // Different cluster MUST produce a different key
        val solscanMainnet = UnifiedUrlRouter.route("https://solscan.io/account/$WALLET_ADDR")
        assertEquals("solscan.io:account:$WALLET_ADDR:MAINNET_BETA", solscanMainnet.decisionKey)
        assertFalse(UnifiedUrlRouter.isSameDecision(solscanA.decisionKey, solscanMainnet.decisionKey))

        // /token/ vs /account/ keep distinct canonical strings, while isSameDecision treats them as
        // equivalent on the same host + address + cluster so explorer redirects do not double-prompt.
        val solscanAsToken = UnifiedUrlRouter.route("https://solscan.io/token/$WALLET_ADDR?cluster=devnet")
        assertEquals("solscan.io:token:$WALLET_ADDR:DEVNET", solscanAsToken.decisionKey)
        assertNotEquals(solscanA.decisionKey, solscanAsToken.decisionKey)
        assertTrue(UnifiedUrlRouter.isSameDecision(solscanA.decisionKey, solscanAsToken.decisionKey))

        // Null / blank keys never match
        assertFalse(UnifiedUrlRouter.isSameDecision(null, null))
        assertFalse(UnifiedUrlRouter.isSameDecision("", ""))
        assertFalse(UnifiedUrlRouter.isSameDecision(expectedPumpKey, null))
    }
}
