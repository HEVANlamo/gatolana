package app.gatolana.mobile.data

import app.gatolana.mobile.security.DomainTrustLabel
import app.gatolana.mobile.security.UrlClassification
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder
import java.util.Base64

class GateIntentParserTest {

    companion object {
        private const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        private const val BONK_MINT = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
        private const val SOL_MINT = "So11111111111111111111111111111111111111112"
        private const val POOL_ADDR = "Czfq3xZZDmsdGdUyrNLtRhGc47cXcZtLG4crryfu44zE"
        private const val MULTISIG_PDA = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        private const val RECIPIENT = "24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh"
    }

    @Test
    fun parsesPumpFunDirectMintAndPreservesOriginalUrl() {
        val url = "https://pump.fun/coin/$BONK_MINT?ref=telegram&utm_source=chat#trades"
        val target = GateIntentParser.parse(url, GateInvocationSource.LINK_CLICK)

        assertTrue(target is GateTarget.TokenInspection)
        val token = target as GateTarget.TokenInspection
        assertEquals(BONK_MINT, token.mint)
        assertEquals(SolanaCluster.MAINNET_BETA, token.cluster)
        assertEquals(url, token.originalUrl)
        assertEquals("pump.fun", token.sourcePlatform)
        assertEquals(GateInvocationSource.LINK_CLICK, token.source)

        val wwwUrl = "https://www.pump.fun/coin/$USDC_MINT/"
        val wwwTarget = GateIntentParser.parse(wwwUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(wwwTarget is GateTarget.TokenInspection)
        assertEquals(USDC_MINT, (wwwTarget as GateTarget.TokenInspection).mint)
        assertEquals(wwwUrl, wwwTarget.originalUrl)
    }

    @Test
    fun parsesDexScreenerPoolUrlAsPoolUrlTarget() {
        val url = "https://dexscreener.com/solana/$POOL_ADDR?maker=abc123&tab=txns"
        val target = GateIntentParser.parse(url, GateInvocationSource.LINK_CLICK)

        assertTrue(target is GateTarget.PoolUrlTarget)
        val pool = target as GateTarget.PoolUrlTarget
        assertEquals("dexscreener", pool.dex)
        assertEquals(POOL_ADDR, pool.poolAddress)
        assertEquals(url, pool.originalUrl)
        assertEquals(SolanaCluster.MAINNET_BETA, pool.cluster)
        assertEquals(GateInvocationSource.LINK_CLICK, pool.source)
    }

    @Test
    fun parsesDexScreenerNonAddressSlugAsUnsupportedWithOriginalUrl() {
        val url = "https://dexscreener.com/solana/trending?rankBy=volume"
        val target = GateIntentParser.parse(url, GateInvocationSource.LINK_CLICK)

        assertTrue(target is GateTarget.Unsupported)
        assertEquals(url, target.originalUrl)
        assertEquals(GateInvocationSource.LINK_CLICK, target.source)
    }

    @Test
    fun parsesSolscanTokenUrlsWithClusterParam() {
        val mainnetUrl = "https://solscan.io/token/$BONK_MINT?tab=holders"
        val mainnetTarget = GateIntentParser.parse(mainnetUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(mainnetTarget is GateTarget.TokenInspection)
        val tokMain = mainnetTarget as GateTarget.TokenInspection
        assertEquals(BONK_MINT, tokMain.mint)
        assertEquals(SolanaCluster.MAINNET_BETA, tokMain.cluster)
        assertEquals(mainnetUrl, tokMain.originalUrl)
        assertEquals("solscan.io", tokMain.sourcePlatform)

        val devnetUrl = "https://solscan.io/token/$USDC_MINT?cluster=devnet"
        val devnetTarget = GateIntentParser.parse(devnetUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(devnetTarget is GateTarget.TokenInspection)
        assertEquals(SolanaCluster.DEVNET, (devnetTarget as GateTarget.TokenInspection).cluster)
        assertEquals(devnetUrl, devnetTarget.originalUrl)
    }

    @Test
    fun parsesBirdeyeTokenUrlsAndRejectsNonSolanaChain() {
        val url = "https://birdeye.so/token/$BONK_MINT?chain=solana&ref=x"
        val target = GateIntentParser.parse(url, GateInvocationSource.LINK_CLICK)
        assertTrue(target is GateTarget.TokenInspection)
        val tok = target as GateTarget.TokenInspection
        assertEquals(BONK_MINT, tok.mint)
        assertEquals(url, tok.originalUrl)
        assertEquals("birdeye.so", tok.sourcePlatform)

        val wwwUrl = "https://www.birdeye.so/token/$USDC_MINT?chain=solana"
        val wwwTarget = GateIntentParser.parse(wwwUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(wwwTarget is GateTarget.TokenInspection)
        assertEquals(USDC_MINT, (wwwTarget as GateTarget.TokenInspection).mint)

        val ethUrl = "https://birdeye.so/token/$BONK_MINT?chain=ethereum"
        val ethTarget = GateIntentParser.parse(ethUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(ethTarget is GateTarget.Unsupported)
        assertEquals(ethUrl, ethTarget.originalUrl)
    }

    @Test
    fun parsesJupiterSwapAndTokensUrls() {
        val swapSolToMint = "https://jup.ag/swap/SOL-$BONK_MINT?inAmount=100000000"
        val t1 = GateIntentParser.parse(swapSolToMint, GateInvocationSource.LINK_CLICK)
        assertTrue(t1 is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (t1 as GateTarget.TokenInspection).mint)
        assertEquals(swapSolToMint, t1.originalUrl)
        assertEquals("jup.ag", t1.sourcePlatform)

        val swapMintToUsdc = "https://www.jup.ag/swap/$BONK_MINT-$USDC_MINT"
        val t2 = GateIntentParser.parse(swapMintToUsdc, GateInvocationSource.LINK_CLICK)
        assertTrue(t2 is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (t2 as GateTarget.TokenInspection).mint)
        assertEquals(swapMintToUsdc, t2.originalUrl)

        val swapTwoQuotes = "https://jup.ag/swap/$SOL_MINT-$USDC_MINT"
        val t3 = GateIntentParser.parse(swapTwoQuotes, GateInvocationSource.LINK_CLICK)
        assertTrue(t3 is GateTarget.TokenInspection)
        assertEquals(USDC_MINT, (t3 as GateTarget.TokenInspection).mint)

        val tokenPage = "https://www.jup.ag/tokens/$BONK_MINT?view=chart"
        val t4 = GateIntentParser.parse(tokenPage, GateInvocationSource.LINK_CLICK)
        assertTrue(t4 is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (t4 as GateTarget.TokenInspection).mint)
        assertEquals(tokenPage, t4.originalUrl)
    }

    @Test
    fun parsesGeckoTerminalTokensAndPoolsUrls() {
        val tokenUrl = "https://geckoterminal.com/solana/tokens/$BONK_MINT?utm_medium=social"
        val tokTarget = GateIntentParser.parse(tokenUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(tokTarget is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (tokTarget as GateTarget.TokenInspection).mint)
        assertEquals(tokenUrl, tokTarget.originalUrl)
        assertEquals("geckoterminal.com", tokTarget.sourcePlatform)

        val poolUrl = "https://www.geckoterminal.com/solana/pools/$POOL_ADDR?utm_source=telegram"
        val poolTarget = GateIntentParser.parse(poolUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(poolTarget is GateTarget.PoolUrlTarget)
        val pool = poolTarget as GateTarget.PoolUrlTarget
        assertEquals("geckoterminal", pool.dex)
        assertEquals(POOL_ADDR, pool.poolAddress)
        assertEquals(poolUrl, pool.originalUrl)
    }

    @Test
    fun parsesEmbeddedPoolUrlInSharedTextWithoutMisclassifyingAsMint() {
        val shared = "Look at this chart https://dexscreener.com/solana/$POOL_ADDR?maker=1 before buying!"
        val target = GateIntentParser.parse(shared, GateInvocationSource.SHARE_SEND)

        assertTrue(target is GateTarget.PoolUrlTarget)
        val pool = target as GateTarget.PoolUrlTarget
        assertEquals("dexscreener", pool.dex)
        assertEquals(POOL_ADDR, pool.poolAddress)
        assertEquals("https://dexscreener.com/solana/$POOL_ADDR?maker=1", pool.originalUrl)
        assertEquals(GateInvocationSource.SHARE_SEND, pool.source)
    }

    @Test
    fun parsesGatolanaReviewTxDeepLinkAndAppLink() {
        val sampleTxBytes = LocalSolanaPrimitives.buildSystemTransferTransaction(
            fromWallet = MULTISIG_PDA,
            toWallet = RECIPIENT,
            lamports = 50_000_000L,
            recentBlockhash = LocalSolanaPrimitives.SYSTEM_PROGRAM_ID,
        )
        val standardB64 = Base64.getEncoder().encodeToString(sampleTxBytes)
        val urlSafeB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(sampleTxBytes)

        // 1. gatolana://review-tx with URL-safe base64
        val deepLink = "gatolana://review-tx?tx=$urlSafeB64&cluster=mainnet-beta"
        val t1 = GateIntentParser.parse(deepLink, GateInvocationSource.DEEP_LINK)
        assertTrue(t1 is GateTarget.RawTransactionReview)
        val rev1 = t1 as GateTarget.RawTransactionReview
        assertEquals(standardB64, rev1.transactionBase64)
        assertEquals(SolanaCluster.MAINNET_BETA, rev1.cluster)
        assertEquals(GateInvocationSource.DEEP_LINK, rev1.source)

        // 2. gatolana://review-tx with URL-encoded standard base64
        val encodedB64 = URLEncoder.encode(standardB64, Charsets.UTF_8.name())
        val appLink = "https://gatolana-worker.hiehie3829.workers.dev/review?tx=$encodedB64&cluster=devnet"
        val t2 = GateIntentParser.parse(appLink, GateInvocationSource.DEEP_LINK)
        assertTrue(t2 is GateTarget.RawTransactionReview)
        val rev2 = t2 as GateTarget.RawTransactionReview
        assertEquals(standardB64, rev2.transactionBase64)
        assertEquals(SolanaCluster.DEVNET, rev2.cluster)
        assertEquals(appLink, rev2.originalUrl)

        // 3. Invalid base64 rejected cleanly
        val bad = GateIntentParser.parse("gatolana://review-tx?tx=!!!not-base64!!!&cluster=devnet")
        assertTrue(bad is GateTarget.Unsupported)
    }

    @Test
    fun parsesGatolanaWorkerProposalAndTokenAppLinks() {
        val propUrl = "https://gatolana-worker.hiehie3829.workers.dev/proposal?multisig=$MULTISIG_PDA&index=4&cluster=devnet"
        val t1 = GateIntentParser.parse(propUrl, GateInvocationSource.DEEP_LINK)
        assertTrue(t1 is GateTarget.SquadsProposal)
        val prop = t1 as GateTarget.SquadsProposal
        assertEquals(MULTISIG_PDA, prop.multisigPda)
        assertEquals("4", prop.transactionIndex)
        assertEquals(SolanaCluster.DEVNET, prop.cluster)
        assertEquals(propUrl, prop.originalUrl)

        val tokUrl = "https://gatolana-worker.hiehie3829.workers.dev/token/$BONK_MINT"
        val t2 = GateIntentParser.parse(tokUrl, GateInvocationSource.DEEP_LINK)
        assertTrue(t2 is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (t2 as GateTarget.TokenInspection).mint)
        assertEquals(tokUrl, t2.originalUrl)
    }

    @Test
    fun parsesSolanaPayUrisAndRejectsBlindSignUrls() {
        val solPay = "solana:$RECIPIENT?amount=0.5&label=Demo%20Pay&message=Invoice%2042&memo=inv42&cluster=devnet"
        val t1 = GateIntentParser.parse(solPay, GateInvocationSource.SOLANA_URI)
        assertTrue(t1 is GateTarget.SolanaPayRequest)
        val pay = t1 as GateTarget.SolanaPayRequest
        assertEquals(RECIPIENT, pay.recipient)
        assertEquals("0.5", pay.amount)
        assertNull(pay.splTokenMint)
        assertEquals("Demo Pay", pay.label)
        assertEquals("Invoice 42", pay.message)
        assertEquals("inv42", pay.memo)
        assertEquals(SolanaCluster.DEVNET, pay.cluster)
        assertEquals(solPay, pay.originalUrl)
        assertEquals(GateInvocationSource.SOLANA_URI, pay.source)

        val splPay = "solana:$RECIPIENT?amount=25&spl-token=$USDC_MINT&cluster=mainnet-beta"
        val t2 = GateIntentParser.parse(splPay, GateInvocationSource.SOLANA_URI)
        assertTrue(t2 is GateTarget.SolanaPayRequest)
        val pay2 = t2 as GateTarget.SolanaPayRequest
        assertEquals(USDC_MINT, pay2.splTokenMint)
        assertEquals(SolanaCluster.MAINNET_BETA, pay2.cluster)

        val blindSign = GateIntentParser.parse("solana:https://malicious.example/tx-request")
        assertTrue(blindSign is GateTarget.Unsupported)
    }

    @Test
    fun parsesProcessTextPlainMintAndHandlesInvalidInputs() {
        val highlighted = "mint: $BONK_MINT"
        val t1 = GateIntentParser.parse(highlighted, GateInvocationSource.PROCESS_TEXT)
        assertTrue(t1 is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (t1 as GateTarget.TokenInspection).mint)
        assertNull(t1.originalUrl)
        assertEquals(GateInvocationSource.PROCESS_TEXT, t1.source)

        val empty = GateIntentParser.parse("   ")
        assertTrue(empty is GateTarget.Unsupported)
    }

    @Test
    fun parsesSixNewSolanaTokenAndPoolDomains() {
        // 1. gmgn.ai (direct mint + prefixed referral mint + non-Solana rejection)
        val gmgnUrl = "https://gmgn.ai/sol/token/$BONK_MINT"
        val gmgnTarget = GateIntentParser.parse(gmgnUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(gmgnTarget is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (gmgnTarget as GateTarget.TokenInspection).mint)
        assertEquals("gmgn.ai", gmgnTarget.sourcePlatform)

        val gmgnPrefixed = GateIntentParser.parse("https://www.gmgn.ai/sol/token/ref123_$USDC_MINT")
        assertTrue(gmgnPrefixed is GateTarget.TokenInspection)
        assertEquals(USDC_MINT, (gmgnPrefixed as GateTarget.TokenInspection).mint)

        val gmgnEth = GateIntentParser.parse("https://gmgn.ai/eth/token/0x1234567890abcdef")
        assertTrue(gmgnEth is GateTarget.Unsupported)

        // 2. raydium.io (swap outputMint, non-quote preference, pool URL)
        val raySwap = "https://raydium.io/swap/?inputMint=sol&outputMint=$BONK_MINT"
        val rayTarget = GateIntentParser.parse(raySwap, GateInvocationSource.LINK_CLICK)
        assertTrue(rayTarget is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (rayTarget as GateTarget.TokenInspection).mint)
        assertEquals("raydium.io", rayTarget.sourcePlatform)

        val rayPool = "https://v3.raydium.io/pools/$POOL_ADDR"
        val rayPoolTarget = GateIntentParser.parse(rayPool, GateInvocationSource.LINK_CLICK)
        assertTrue(rayPoolTarget is GateTarget.PoolUrlTarget)
        assertEquals("raydium", (rayPoolTarget as GateTarget.PoolUrlTarget).dex)
        assertEquals(POOL_ADDR, rayPoolTarget.poolAddress)

        // 3. rugcheck.xyz
        val rugUrl = "https://rugcheck.xyz/tokens/$BONK_MINT"
        val rugTarget = GateIntentParser.parse(rugUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(rugTarget is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (rugTarget as GateTarget.TokenInspection).mint)
        assertEquals("rugcheck.xyz", rugTarget.sourcePlatform)

        // 4. explorer.solana.com (with cluster param)
        val expDevnet = "https://explorer.solana.com/address/$USDC_MINT?cluster=devnet"
        val expTarget = GateIntentParser.parse(expDevnet, GateInvocationSource.LINK_CLICK)
        assertTrue(expTarget is GateTarget.TokenInspection)
        val expToken = expTarget as GateTarget.TokenInspection
        assertEquals(USDC_MINT, expToken.mint)
        assertEquals(SolanaCluster.DEVNET, expToken.cluster)
        assertEquals("explorer.solana.com", expToken.sourcePlatform)

        // 5. axiom.trade (/meme/<pool> and /t/<mint>)
        val axiomPool = GateIntentParser.parse("https://axiom.trade/meme/$POOL_ADDR", GateInvocationSource.LINK_CLICK)
        assertTrue(axiomPool is GateTarget.PoolUrlTarget)
        assertEquals("axiom", (axiomPool as GateTarget.PoolUrlTarget).dex)
        assertEquals(POOL_ADDR, axiomPool.poolAddress)

        val axiomToken = GateIntentParser.parse("https://axiom.trade/t/$BONK_MINT", GateInvocationSource.LINK_CLICK)
        assertTrue(axiomToken is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (axiomToken as GateTarget.TokenInspection).mint)
        assertEquals("axiom.trade", axiomToken.sourcePlatform)

        // 6. photon-sol.tinyastro.io (/en/lp/<pool> and /en/token/<mint>)
        val photonPool = GateIntentParser.parse(
            "https://photon-sol.tinyastro.io/en/lp/$POOL_ADDR",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(photonPool is GateTarget.PoolUrlTarget)
        assertEquals("photon", (photonPool as GateTarget.PoolUrlTarget).dex)
        assertEquals(POOL_ADDR, photonPool.poolAddress)

        val photonToken = GateIntentParser.parse(
            "https://photon-sol.tinyastro.io/en/token/$BONK_MINT",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(photonToken is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (photonToken as GateTarget.TokenInspection).mint)
        assertEquals("photon-sol.tinyastro.io", photonToken.sourcePlatform)
    }

    @Test
    fun parsesGeneralWebsitesIntoWebsiteCheckWithClassification() {
        val youtube = GateIntentParser.parse("https://www.youtube.com/watch?v=abc123", GateInvocationSource.LINK_CLICK)
        assertTrue(youtube is GateTarget.WebsiteCheck)
        val ytCheck = youtube as GateTarget.WebsiteCheck
        assertEquals("www.youtube.com", ytCheck.host)
        assertEquals(UrlClassification.NORMAL, ytCheck.classification)
        assertEquals(DomainTrustLabel.UNKNOWN, ytCheck.trustLabel)

        val jupHome = GateIntentParser.parse("https://jup.ag/", GateInvocationSource.LINK_CLICK)
        assertTrue(jupHome is GateTarget.WebsiteCheck)
        val jupCheck = jupHome as GateTarget.WebsiteCheck
        assertEquals("jup.ag", jupCheck.host)
        assertEquals(UrlClassification.KNOWN_DOMAIN, jupCheck.classification)
        assertEquals(DomainTrustLabel.KNOWN_DOMAIN, jupCheck.trustLabel)

        val phishing = GateIntentParser.parse("https://jupiter-rewards.example/claim", GateInvocationSource.LINK_CLICK)
        assertTrue(phishing is GateTarget.WebsiteCheck)
        val phishCheck = phishing as GateTarget.WebsiteCheck
        assertEquals("jupiter-rewards.example", phishCheck.host)
        assertEquals(UrlClassification.SUSPICIOUS, phishCheck.classification)
        assertEquals(DomainTrustLabel.SUSPICIOUS, phishCheck.trustLabel)

        val blocklisted = GateIntentParser.parse("https://drainer-demo.example/", GateInvocationSource.LINK_CLICK)
        assertTrue(blocklisted is GateTarget.WebsiteCheck)
        val blockCheck = blocklisted as GateTarget.WebsiteCheck
        assertEquals(UrlClassification.BLOCKLISTED, blockCheck.classification)
        assertEquals(DomainTrustLabel.BLOCKLISTED, blockCheck.trustLabel)

        // Embedded suspicious URL inside shared message still surfaces WebsiteCheck
        val sharedPhish = GateIntentParser.parse(
            "Claim rewards now at https://jupiter-rewards.example/airdrop for $BONK_MINT",
            GateInvocationSource.SHARE_SEND,
        )
        assertTrue(sharedPhish is GateTarget.WebsiteCheck)
        assertEquals(UrlClassification.SUSPICIOUS, (sharedPhish as GateTarget.WebsiteCheck).classification)
    }

    @Test
    fun parsesPumpFunRootMintAndThreeSegmentCoinSubpathWithoutMatchingBoardRoutes() {
        // Root /<MINT>
        val rootUrl = "https://pump.fun/$BONK_MINT"
        val rootTarget = GateIntentParser.parse(rootUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(rootTarget is GateTarget.TokenInspection)
        val rootTok = rootTarget as GateTarget.TokenInspection
        assertEquals(BONK_MINT, rootTok.mint)
        assertEquals(SolanaCluster.MAINNET_BETA, rootTok.cluster)
        assertEquals("pump.fun", rootTok.sourcePlatform)
        assertFalse(rootTok.verifyAccountType)
        assertEquals(rootUrl, rootTok.originalUrl)

        // www. root /<MINT>/ with trailing slash
        val wwwRoot = "https://WWW.PUMP.FUN/$USDC_MINT/"
        val wwwTarget = GateIntentParser.parse(wwwRoot, GateInvocationSource.LINK_CLICK)
        assertTrue(wwwTarget is GateTarget.TokenInspection)
        assertEquals(USDC_MINT, (wwwTarget as GateTarget.TokenInspection).mint)
        assertEquals("pump.fun", wwwTarget.sourcePlatform)

        // Generic 3-segment /<prefix>/coin/<MINT> (dynamically constructed prefix)
        val dynamicSegment = "adv" + "anced"
        val threeSegUrl = "https://pump.fun/$dynamicSegment/coin/$BONK_MINT/?tab=trades"
        val threeSegTarget = GateIntentParser.parse(threeSegUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(threeSegTarget is GateTarget.TokenInspection)
        val threeSegTok = threeSegTarget as GateTarget.TokenInspection
        assertEquals(BONK_MINT, threeSegTok.mint)
        assertEquals("pump.fun", threeSegTok.sourcePlatform)
        assertFalse(threeSegTok.verifyAccountType)
        assertEquals(threeSegUrl, threeSegTok.originalUrl)

        // Arbitrary 3-segment prefix
        val altThreeSeg = GateIntentParser.parse("https://www.pump.fun/pro/coin/$USDC_MINT", GateInvocationSource.LINK_CLICK)
        assertTrue(altThreeSeg is GateTarget.TokenInspection)
        assertEquals(USDC_MINT, (altThreeSeg as GateTarget.TokenInspection).mint)

        // Ordinary pump.fun routes MUST NOT match as token links
        val nonTokenRoutes = listOf(
            "https://pump.fun/",
            "https://www.pump.fun/",
            "https://pump.fun/board",
            "https://pump.fun/profile",
            "https://pump.fun/profile/$RECIPIENT",
            "https://pump.fun/create",
            "https://pump.fun/coins",
        )
        for (route in nonTokenRoutes) {
            val target = GateIntentParser.parse(route, GateInvocationSource.LINK_CLICK)
            assertTrue("Expected WebsiteCheck for $route, got $target", target is GateTarget.WebsiteCheck)
            val site = target as GateTarget.WebsiteCheck
            assertEquals(UrlClassification.KNOWN_DOMAIN, site.classification)
            assertEquals(DomainTrustLabel.KNOWN_DOMAIN, site.trustLabel)
        }
    }

    @Test
    fun distinguishesSolscanAndExplorerTokenVsAccountVerification() {
        // Solscan /token/<MINT> -> verifyAccountType = false
        val solscanTokenUrl = "https://www.solscan.io/token/$BONK_MINT/?cluster=devnet"
        val solscanToken = GateIntentParser.parse(solscanTokenUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(solscanToken is GateTarget.TokenInspection)
        val tok = solscanToken as GateTarget.TokenInspection
        assertEquals(BONK_MINT, tok.mint)
        assertEquals(SolanaCluster.DEVNET, tok.cluster)
        assertEquals("solscan.io", tok.sourcePlatform)
        assertFalse(tok.verifyAccountType)
        assertEquals(solscanTokenUrl, tok.originalUrl)

        // Solscan /account/<WALLET> -> verifyAccountType = true
        val solscanAccountUrl = "https://solscan.io/account/$RECIPIENT?cluster=mainnet-beta"
        val solscanAccount = GateIntentParser.parse(solscanAccountUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(solscanAccount is GateTarget.TokenInspection)
        val acct = solscanAccount as GateTarget.TokenInspection
        assertEquals(RECIPIENT, acct.mint)
        assertEquals(SolanaCluster.MAINNET_BETA, acct.cluster)
        assertEquals("solscan.io", acct.sourcePlatform)
        assertTrue(acct.verifyAccountType)
        assertEquals(solscanAccountUrl, acct.originalUrl)

        // Solscan /account with ?cluster=testnet preserves originalUrl and avoids mainnet mislabeling
        val solscanTestnetUrl = "https://www.solscan.io/account/$RECIPIENT?cluster=testnet"
        val solscanTestnet = GateIntentParser.parse(solscanTestnetUrl, GateInvocationSource.LINK_CLICK)
        assertTrue(solscanTestnet is GateTarget.TokenInspection)
        val testnetAcct = solscanTestnet as GateTarget.TokenInspection
        assertEquals(SolanaCluster.DEVNET, testnetAcct.cluster)
        assertTrue(testnetAcct.verifyAccountType)
        assertEquals(solscanTestnetUrl, testnetAcct.originalUrl)

        // Explorer /token/<MINT> -> verifyAccountType = false
        val explorerToken = GateIntentParser.parse(
            "https://explorer.solana.com/token/$BONK_MINT?cluster=devnet",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(explorerToken is GateTarget.TokenInspection)
        val expTok = explorerToken as GateTarget.TokenInspection
        assertEquals(BONK_MINT, expTok.mint)
        assertEquals(SolanaCluster.DEVNET, expTok.cluster)
        assertFalse(expTok.verifyAccountType)

        // Explorer /address/<WALLET> -> verifyAccountType = true
        val explorerAddr = GateIntentParser.parse(
            "https://www.explorer.solana.com/address/$RECIPIENT/?cluster=devnet",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(explorerAddr is GateTarget.TokenInspection)
        val expAddr = explorerAddr as GateTarget.TokenInspection
        assertEquals(RECIPIENT, expAddr.mint)
        assertEquals(SolanaCluster.DEVNET, expAddr.cluster)
        assertTrue(expAddr.verifyAccountType)
    }

    @Test
    fun parsesAdditionalPlatformVariantsAcrossAllTwelvePlatforms() {
        // Birdeye /solana/token/<MINT>
        val birdeyeSolPath = GateIntentParser.parse(
            "https://www.birdeye.so/solana/token/$BONK_MINT/",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(birdeyeSolPath is GateTarget.TokenInspection)
        assertEquals(BONK_MINT, (birdeyeSolPath as GateTarget.TokenInspection).mint)
        assertEquals("birdeye.so", birdeyeSolPath.sourcePlatform)

        // GMGN /solana/token/<MINT>
        val gmgnSolana = GateIntentParser.parse(
            "https://gmgn.ai/solana/token/$USDC_MINT",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(gmgnSolana is GateTarget.TokenInspection)
        assertEquals(USDC_MINT, (gmgnSolana as GateTarget.TokenInspection).mint)
        assertEquals("gmgn.ai", gmgnSolana.sourcePlatform)

        // Raydium /liquidity-pools/ and /clmm/
        val rayLiqPool = GateIntentParser.parse(
            "https://raydium.io/liquidity-pools/?pool_id=$POOL_ADDR",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(rayLiqPool is GateTarget.PoolUrlTarget)
        assertEquals("raydium", (rayLiqPool as GateTarget.PoolUrlTarget).dex)
        assertEquals(POOL_ADDR, rayLiqPool.poolAddress)

        val rayClmmPath = GateIntentParser.parse(
            "https://www.raydium.io/clmm/$POOL_ADDR/",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(rayClmmPath is GateTarget.PoolUrlTarget)
        assertEquals("raydium", (rayClmmPath as GateTarget.PoolUrlTarget).dex)
        assertEquals(POOL_ADDR, rayClmmPath.poolAddress)

        // Raydium /liquidity-pools/ index page stays WebsiteCheck KNOWN_DOMAIN
        val rayLiqIndex = GateIntentParser.parse(
            "https://raydium.io/liquidity-pools/",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(rayLiqIndex is GateTarget.WebsiteCheck)
        assertEquals(UrlClassification.KNOWN_DOMAIN, (rayLiqIndex as GateTarget.WebsiteCheck).classification)

        // Photon /lp/<POOL> without /en/ prefix
        val photonNoLang = GateIntentParser.parse(
            "https://photon-sol.tinyastro.io/lp/$POOL_ADDR/",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(photonNoLang is GateTarget.PoolUrlTarget)
        assertEquals("photon", (photonNoLang as GateTarget.PoolUrlTarget).dex)
        assertEquals(POOL_ADDR, photonNoLang.poolAddress)

        // Authority '@' obfuscation on a known host MUST fall through to SUSPICIOUS WebsiteCheck
        val obfuscated = GateIntentParser.parse(
            "https://fake.example@pump.fun/coin/$BONK_MINT",
            GateInvocationSource.LINK_CLICK,
        )
        assertTrue(obfuscated is GateTarget.WebsiteCheck)
        assertEquals(UrlClassification.SUSPICIOUS, (obfuscated as GateTarget.WebsiteCheck).classification)
    }
}
