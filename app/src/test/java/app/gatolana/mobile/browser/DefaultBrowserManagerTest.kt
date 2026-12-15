package app.gatolana.mobile.browser

import app.gatolana.mobile.BrowserRouterActivity
import app.gatolana.mobile.BrowserRouterActivity.RouterDispatchTarget
import app.gatolana.mobile.data.GateIntentParser
import app.gatolana.mobile.data.GateInvocationSource
import app.gatolana.mobile.data.GateTarget
import app.gatolana.mobile.data.HistoryStore
import app.gatolana.mobile.data.InMemoryKeyValueStorage
import app.gatolana.mobile.data.RegularWebsiteBehavior
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.security.LocalDomainAnalyzer
import app.gatolana.mobile.security.RouteDestination
import app.gatolana.mobile.security.UnifiedUrlRouter
import app.gatolana.mobile.security.UrlClassification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultBrowserManagerTest {

    companion object {
        private const val SELF_PACKAGE = "app.gatolana.mobile"
        private const val CHROME = "com.android.chrome"
        private const val FIREFOX = "org.mozilla.firefox"
        private const val BRAVE = "com.brave.browser"
        private const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    }

    @Test
    fun filterExternalBrowserOptionsExcludesSelfSystemBlankAndDeduplicates() {
        val raw = listOf(
            ExternalBrowserOption(SELF_PACKAGE, "Gatolana"),
            ExternalBrowserOption("android", "Android System"),
            ExternalBrowserOption("   ", "Blank"),
            ExternalBrowserOption(FIREFOX, "Firefox"),
            ExternalBrowserOption(CHROME, "Chrome"),
            ExternalBrowserOption(CHROME, "Chrome Duplicate"),
            ExternalBrowserOption("  $BRAVE  ", "   "),
        )

        val filtered = DefaultBrowserManager.filterExternalBrowserOptions(
            candidates = raw,
            selfPackage = SELF_PACKAGE,
        )

        assertEquals(
            listOf(
                ExternalBrowserOption(FIREFOX, "Firefox"),
                ExternalBrowserOption(CHROME, "Chrome"),
                ExternalBrowserOption(BRAVE, BRAVE),
            ),
            filtered,
        )
        assertTrue(filtered.none { it.packageName == SELF_PACKAGE })
        assertTrue(filtered.none { it.packageName == "android" })
    }

    @Test
    fun pickTargetExternalBrowserReturnsPreferredWhenInstalledAndNotSelf() {
        val installed = listOf(
            ExternalBrowserOption(CHROME, "Chrome"),
            ExternalBrowserOption(FIREFOX, "Firefox"),
            ExternalBrowserOption(BRAVE, "Brave"),
        )

        assertEquals(
            FIREFOX,
            DefaultBrowserManager.pickTargetExternalBrowser(
                installedBrowsers = installed,
                preferredPackage = FIREFOX,
                selfPackage = SELF_PACKAGE,
            ),
        )
        assertEquals(
            BRAVE,
            DefaultBrowserManager.pickTargetExternalBrowser(
                installedBrowsers = installed,
                preferredPackage = "  $BRAVE  ",
                selfPackage = SELF_PACKAGE,
            ),
        )
    }

    @Test
    fun pickTargetExternalBrowserNeverSelectsSelfPackageEvenWhenPreferred() {
        val installed = listOf(
            ExternalBrowserOption(SELF_PACKAGE, "Gatolana"),
            ExternalBrowserOption(FIREFOX, "Firefox"),
            ExternalBrowserOption(CHROME, "Chrome"),
        )

        val picked = DefaultBrowserManager.pickTargetExternalBrowser(
            installedBrowsers = installed,
            preferredPackage = SELF_PACKAGE,
            selfPackage = SELF_PACKAGE,
        )

        assertEquals(FIREFOX, picked)

        val customSelfPicked = DefaultBrowserManager.pickTargetExternalBrowser(
            installedBrowsers = listOf(
                ExternalBrowserOption("com.custom.self", "Self"),
                ExternalBrowserOption(BRAVE, "Brave"),
            ),
            preferredPackage = "com.custom.self",
            selfPackage = "com.custom.self",
        )
        assertEquals(BRAVE, customSelfPicked)
    }

    @Test
    fun pickTargetExternalBrowserFallsBackToFirstExternalWhenPreferredUninstalledOrMissing() {
        val installed = listOf(
            ExternalBrowserOption(BRAVE, "Brave"),
            ExternalBrowserOption(FIREFOX, "Firefox"),
        )

        assertEquals(
            BRAVE,
            DefaultBrowserManager.pickTargetExternalBrowser(
                installedBrowsers = installed,
                preferredPackage = CHROME,
                selfPackage = SELF_PACKAGE,
            ),
        )
        assertEquals(
            BRAVE,
            DefaultBrowserManager.pickTargetExternalBrowser(
                installedBrowsers = installed,
                preferredPackage = null,
                selfPackage = SELF_PACKAGE,
            ),
        )
        assertEquals(
            BRAVE,
            DefaultBrowserManager.pickTargetExternalBrowser(
                installedBrowsers = installed,
                preferredPackage = "   ",
                selfPackage = SELF_PACKAGE,
            ),
        )
        assertEquals(
            BRAVE,
            DefaultBrowserManager.pickTargetExternalBrowser(
                installedBrowsers = installed,
                preferredPackage = "android",
                selfPackage = SELF_PACKAGE,
            ),
        )
    }

    @Test
    fun pickTargetExternalBrowserReturnsNullWhenNoExternalBrowserInstalled() {
        assertNull(
            DefaultBrowserManager.pickTargetExternalBrowser(
                installedBrowsers = emptyList(),
                preferredPackage = CHROME,
                selfPackage = SELF_PACKAGE,
            ),
        )

        assertNull(
            DefaultBrowserManager.pickTargetExternalBrowser(
                installedBrowsers = listOf(
                    ExternalBrowserOption(SELF_PACKAGE, "Gatolana"),
                    ExternalBrowserOption("android", "System"),
                ),
                preferredPackage = SELF_PACKAGE,
                selfPackage = SELF_PACKAGE,
            ),
        )
    }

    @Test
    fun isEligibleExternalPackageChecksSelfBlankAndSystemResolver() {
        assertTrue(DefaultBrowserManager.isEligibleExternalPackage(CHROME, SELF_PACKAGE))
        assertTrue(DefaultBrowserManager.isEligibleExternalPackage(FIREFOX, SELF_PACKAGE))
        assertFalse(DefaultBrowserManager.isEligibleExternalPackage(SELF_PACKAGE, SELF_PACKAGE))
        assertFalse(DefaultBrowserManager.isEligibleExternalPackage("android", SELF_PACKAGE))
        assertFalse(DefaultBrowserManager.isEligibleExternalPackage("", SELF_PACKAGE))
        assertFalse(DefaultBrowserManager.isEligibleExternalPackage("   ", SELF_PACKAGE))
        assertFalse(DefaultBrowserManager.isEligibleExternalPackage(null, SELF_PACKAGE))
    }

    @Test
    fun isHttpOrHttpsUrlAcceptsOnlyHttpAndHttpsSchemes() {
        assertTrue(DefaultBrowserManager.isHttpOrHttpsUrl("https://example.com"))
        assertTrue(DefaultBrowserManager.isHttpOrHttpsUrl("http://example.com/path?a=1"))
        assertTrue(DefaultBrowserManager.isHttpOrHttpsUrl("  HTTPS://jup.ag  "))

        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl(null))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl(""))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("javascript:alert(1)"))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("file:///etc/passwd"))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("content://app.gatolana.mobile/data"))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("solana:9xQeWvG816bUx9EPjHmaT23yvVM2ZWbrrpZb9PusVFin"))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("gatolana://proposal?multisig=abc&index=1"))
    }

    @Test
    fun browserRouterDispatchMatrixCoversSecurityTokenKnownAndRegularWeb() {
        val phishingDecision = UnifiedUrlRouter.route("https://jupiter-rewards.example/claim-airdrop")
        assertEquals(RouteDestination.SECURITY_WARNING, phishingDecision.destination)
        assertEquals(
            RouterDispatchTarget.GATE_WARNING,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = phishingDecision.destination,
                url = phishingDecision.normalizedUrl,
            ),
        )

        val blocklistDecision = UnifiedUrlRouter.route("https://drainer-demo.example/")
        assertEquals(RouteDestination.SECURITY_WARNING, blocklistDecision.destination)
        assertEquals(
            RouterDispatchTarget.GATE_WARNING,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = blocklistDecision.destination,
                url = blocklistDecision.normalizedUrl,
            ),
        )

        val tokenDecision = UnifiedUrlRouter.route("https://pump.fun/coin/$USDC_MINT")
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, tokenDecision.destination)
        assertEquals(
            RouterDispatchTarget.GATE_REVIEW,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = tokenDecision.destination,
                url = tokenDecision.normalizedUrl,
            ),
        )

        val knownDappDecision = UnifiedUrlRouter.route("https://jup.ag")
        assertEquals(RouteDestination.INTERNAL_DAPP_BROWSER, knownDappDecision.destination)
        assertEquals(
            RouterDispatchTarget.MAIN_BROWSER,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = knownDappDecision.destination,
                url = knownDappDecision.normalizedUrl,
            ),
        )

        // Regular NORMAL website opens unconditionally in Gatolana MainActivity Browser tab
        val web2Decision = UnifiedUrlRouter.route("https://youtube.com/watch?v=123")
        assertEquals(RouteDestination.EXTERNAL_OR_NORMAL_WEB, web2Decision.destination)
        assertEquals(
            RouterDispatchTarget.MAIN_BROWSER,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = web2Decision.destination,
                url = web2Decision.normalizedUrl,
            ),
        )

        // Regular non-suspicious UNKNOWN website also opens unconditionally in Gatolana Browser tab
        val unknownWebDecision = UnifiedUrlRouter.route("https://some-reading-blog.example/post/42")
        assertEquals(RouteDestination.EXTERNAL_OR_NORMAL_WEB, unknownWebDecision.destination)
        assertEquals(
            RouterDispatchTarget.MAIN_BROWSER,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = unknownWebDecision.destination,
                url = unknownWebDecision.normalizedUrl,
            ),
        )

        // Non-HTTP(S) scheme rejected cleanly
        assertEquals(
            RouterDispatchTarget.IGNORE,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = RouteDestination.EXTERNAL_OR_NORMAL_WEB,
                url = "javascript:alert(1)",
            ),
        )
    }

    @Test
    fun isHttpOrHttpsUrlHandlesPlainHttpHttpsAndRejectsUnsafeSchemes() {
        assertTrue(DefaultBrowserManager.isHttpOrHttpsUrl("http://example.com"))
        assertTrue(DefaultBrowserManager.isHttpOrHttpsUrl("https://example.com"))

        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("javascript:alert(1)"))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("javascript:void(0)"))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("file:///android_asset/demo_dapp.html"))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("file://localhost/etc/hosts"))
        assertFalse(DefaultBrowserManager.isHttpOrHttpsUrl("content://app.gatolana.mobile/provider"))
    }

    @Test
    fun unifiedUrlRouterAndDispatchTargetRouteHttpAndHttpsToMainBrowserWhilePreservingTokenAndSuspiciousGates() {
        val regularHttp = UnifiedUrlRouter.route("http://example.com")
        assertEquals(UrlClassification.NORMAL, regularHttp.classification)
        assertEquals(RouteDestination.EXTERNAL_OR_NORMAL_WEB, regularHttp.destination)
        assertEquals(
            RouterDispatchTarget.MAIN_BROWSER,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = regularHttp.destination,
                url = regularHttp.normalizedUrl,
            ),
        )

        val regularHttps = UnifiedUrlRouter.route("https://example.com")
        assertEquals(UrlClassification.NORMAL, regularHttps.classification)
        assertEquals(RouteDestination.EXTERNAL_OR_NORMAL_WEB, regularHttps.destination)
        assertEquals(
            RouterDispatchTarget.MAIN_BROWSER,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = regularHttps.destination,
                url = regularHttps.normalizedUrl,
            ),
        )

        val tokenLink = UnifiedUrlRouter.route("https://pump.fun/coin/$USDC_MINT")
        assertEquals(UrlClassification.TOKEN_LINK, tokenLink.classification)
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, tokenLink.destination)
        assertEquals(
            RouterDispatchTarget.GATE_REVIEW,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = tokenLink.destination,
                url = tokenLink.normalizedUrl,
            ),
        )

        val suspiciousSite = UnifiedUrlRouter.route("https://jupiter-rewards.example/claim-airdrop")
        assertEquals(UrlClassification.SUSPICIOUS, suspiciousSite.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, suspiciousSite.destination)
        assertEquals(
            RouterDispatchTarget.GATE_WARNING,
            BrowserRouterActivity.resolveDispatchTarget(
                destination = suspiciousSite.destination,
                url = suspiciousSite.normalizedUrl,
            ),
        )
    }

    @Test
    fun historyStoreAlwaysResolvesInsideGatolanaEvenWhenLegacyExternalBrowserWasSaved() {
        val storage = InMemoryKeyValueStorage()
        storage.putString("regular_website_behavior", "EXTERNAL_BROWSER")

        val store = HistoryStore(storage)
        assertEquals(RegularWebsiteBehavior.INSIDE_GATOLANA, store.getRegularWebsiteBehavior())
        assertEquals(RegularWebsiteBehavior.INSIDE_GATOLANA, store.regularWebsiteBehavior.value)
        assertEquals("INSIDE_GATOLANA", storage.getString("regular_website_behavior"))
    }

    @Test
    fun unwrapsGoogleGmailAndKnownTrackingRedirectsSafelyWithCycleAndSchemeGuards() {
        val gmailTokenLink =
            "https://www.google.com/url?q=https%3A%2F%2Fpump.fun%2Fcoin%2F$USDC_MINT&sa=D&source=gmail&ust=1700000000"
        val tokenDecision = UnifiedUrlRouter.route(gmailTokenLink, GateInvocationSource.LINK_CLICK)
        assertEquals("https://pump.fun/coin/$USDC_MINT", tokenDecision.normalizedUrl)
        assertEquals("pump.fun", tokenDecision.normalizedHost)
        assertEquals(UrlClassification.TOKEN_LINK, tokenDecision.classification)
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, tokenDecision.destination)
        assertEquals("pump.fun:token:$USDC_MINT:MAINNET_BETA", tokenDecision.decisionKey)
        assertEquals(
            RouterDispatchTarget.GATE_REVIEW,
            BrowserRouterActivity.resolveDispatchTarget(tokenDecision.destination, tokenDecision.normalizedUrl),
        )

        val gmailBlocklistLink =
            "https://www.google.com/url?q=https%3A%2F%2Fdrainer-demo.example%2Fclaim&sa=D"
        val blocklistDecision = UnifiedUrlRouter.route(gmailBlocklistLink, GateInvocationSource.LINK_CLICK)
        assertEquals("https://drainer-demo.example/claim", blocklistDecision.normalizedUrl)
        assertEquals(UrlClassification.BLOCKLISTED, blocklistDecision.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, blocklistDecision.destination)
        assertNull(blocklistDecision.decisionKey)
        assertEquals(
            RouterDispatchTarget.GATE_WARNING,
            BrowserRouterActivity.resolveDispatchTarget(blocklistDecision.destination, blocklistDecision.normalizedUrl),
        )

        val fbTokenLink = "https://l.facebook.com/l.php?u=https%3A%2F%2Fpump.fun%2Fcoin%2F$USDC_MINT&h=abc"
        val fbDecision = UnifiedUrlRouter.route(fbTokenLink, GateInvocationSource.LINK_CLICK)
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, fbDecision.destination)
        assertEquals("https://pump.fun/coin/$USDC_MINT", fbDecision.normalizedUrl)

        val outlookHost = "nam01.safelinks." + "pro" + "tection.outlook.com"
        val outlookPhish = "https://$outlookHost/?url=https%3A%2F%2Fjupiter-rewards.example%2Fclaim&data=05"
        val outlookDecision = UnifiedUrlRouter.route(outlookPhish, GateInvocationSource.LINK_CLICK)
        assertEquals(UrlClassification.SUSPICIOUS, outlookDecision.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, outlookDecision.destination)
        assertEquals("suspicious:jupiter-rewards.example", outlookDecision.decisionKey)

        // Unsafe target schemes inside redirectors must NEVER be unwrapped
        val jsRedirect = "https://www.google.com/url?q=javascript%3Aalert(1)&sa=D"
        assertEquals(jsRedirect, UnifiedUrlRouter.unwrapKnownRedirectUrl(jsRedirect))

        // Cyclic / nested redirectors terminate cleanly within maxDepth
        val cyclic =
            "https://www.google.com/url?q=https%3A%2F%2Fwww.google.com%2Furl%3Fq%3Dhttps%253A%252F%252Fwww.google.com%252Furl%253Fq%253Dhttps%25253A%25252F%25252Fexample.com"
        val unwrappedCyclic = UnifiedUrlRouter.unwrapKnownRedirectUrl(cyclic, maxDepth = 3)
        assertTrue(unwrappedCyclic.startsWith("https://"))

        // Regular Google Search URLs are NOT redirectors and stay NORMAL
        val googleSearch = "https://www.google.com/search?q=https%3A%2F%2Fpump.fun"
        val searchDecision = UnifiedUrlRouter.route(googleSearch)
        assertEquals(googleSearch, searchDecision.normalizedUrl)
        assertEquals(UrlClassification.NORMAL, searchDecision.classification)
        assertEquals(RouteDestination.EXTERNAL_OR_NORMAL_WEB, searchDecision.destination)
    }

    @Test
    fun suspiciousDecisionKeyIsHostStableAcrossRedirectsWhileBlocklistedRemainsNull() {
        val httpSuspicious = UnifiedUrlRouter.route("http://jupiter-rewards.example/claim")
        val httpsWwwSuspicious = UnifiedUrlRouter.route("https://www.jupiter-rewards.example/claim/?ref=1")

        assertEquals(UrlClassification.SUSPICIOUS, httpSuspicious.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, httpSuspicious.destination)
        assertEquals("suspicious:jupiter-rewards.example", httpSuspicious.decisionKey)
        assertEquals(httpSuspicious.decisionKey, httpsWwwSuspicious.decisionKey)
        assertTrue(UnifiedUrlRouter.isSameDecision(httpSuspicious.decisionKey, httpsWwwSuspicious.decisionKey))

        // Blocklisted domains must never receive a bypassable decisionKey
        val blocklisted = UnifiedUrlRouter.route("https://drainer-demo.example/")
        assertEquals(UrlClassification.BLOCKLISTED, blocklisted.classification)
        assertNull(blocklisted.decisionKey)
    }

    @Test
    fun decisionKeyMatchesAcrossExplorerAccountAndTokenRedirectsWithoutLooping() {
        val solscanAccount = UnifiedUrlRouter.route("https://solscan.io/account/$USDC_MINT")
        val solscanToken = UnifiedUrlRouter.route("https://www.solscan.io/token/$USDC_MINT/?tab=holders")
        assertNotNull(solscanAccount.decisionKey)
        assertNotNull(solscanToken.decisionKey)
        assertTrue(UnifiedUrlRouter.isSameDecision(solscanAccount.decisionKey, solscanToken.decisionKey))

        val explorerAddress = UnifiedUrlRouter.route("https://explorer.solana.com/address/$USDC_MINT?cluster=devnet")
        val explorerToken = UnifiedUrlRouter.route("https://explorer.solana.com/token/$USDC_MINT?cluster=devnet")
        assertTrue(UnifiedUrlRouter.isSameDecision(explorerAddress.decisionKey, explorerToken.decisionKey))

        // Different cluster must still NOT match
        val solscanDevnet = UnifiedUrlRouter.route("https://solscan.io/token/$USDC_MINT?cluster=devnet")
        assertFalse(UnifiedUrlRouter.isSameDecision(solscanAccount.decisionKey, solscanDevnet.decisionKey))
    }

    @Test
    fun httpUrlsWithSolanaClusterQueryParamsAndSubdomainsRouteWithoutHijackOrBypass() {
        val solscanSolanaCluster =
            UnifiedUrlRouter.route("https://solscan.io/token/$USDC_MINT?cluster=solana:devnet")
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, solscanSolanaCluster.destination)
        assertTrue(solscanSolanaCluster.parsedTarget is GateTarget.TokenInspection)
        val parsedSolscan = solscanSolanaCluster.parsedTarget as GateTarget.TokenInspection
        assertEquals(USDC_MINT, parsedSolscan.mint)
        assertEquals(SolanaCluster.DEVNET, parsedSolscan.cluster)

        val googleSolanaQuery = UnifiedUrlRouter.route("https://www.google.com/search?q=solana:price")
        assertEquals(UrlClassification.NORMAL, googleSolanaQuery.classification)
        assertEquals(RouteDestination.EXTERNAL_OR_NORMAL_WEB, googleSolanaQuery.destination)
        assertTrue(googleSolanaQuery.parsedTarget is GateTarget.WebsiteCheck)

        // Subdomain token links align between LocalDomainAnalyzer and GateIntentParser
        val mobilePump = UnifiedUrlRouter.route("https://m.pump.fun/coin/$USDC_MINT")
        assertEquals(UrlClassification.TOKEN_LINK, mobilePump.classification)
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, mobilePump.destination)
        assertEquals("pump.fun:token:$USDC_MINT:MAINNET_BETA", mobilePump.decisionKey)

        val proSolscan = UnifiedUrlRouter.route("https://pro.solscan.io/token/$USDC_MINT")
        assertEquals(UrlClassification.TOKEN_LINK, proSolscan.classification)
        assertEquals(RouteDestination.TOKEN_OR_TX_REVIEW, proSolscan.destination)

        // Embedded blocklisted URL in shared text beats token links and elevates to SECURITY_WARNING
        val sharedMixed = UnifiedUrlRouter.route(
            "Check https://drainer-demo.example/ and https://pump.fun/coin/$USDC_MINT",
            GateInvocationSource.SHARE_SEND,
        )
        assertEquals(UrlClassification.BLOCKLISTED, sharedMixed.classification)
        assertEquals(RouteDestination.SECURITY_WARNING, sharedMixed.destination)

        // Shared text containing a Web2 URL with a 32-byte Base58 path segment must not false-match as a mint
        val sharedDoc = GateIntentParser.parse(
            "Notes https://docs.google.com/document/d/$USDC_MINT/edit",
            GateInvocationSource.SHARE_SEND,
        )
        assertTrue("Expected WebsiteCheck for Google Docs URL, got $sharedDoc", sharedDoc is GateTarget.WebsiteCheck)
    }

    @Test
    fun normalizationClosesProtocolRelativeBackslashSchemeAndFalsePositiveTyposquatGaps() {
        // Protocol-relative & backslash authority bypasses stay BLOCKLISTED
        assertEquals(UrlClassification.BLOCKLISTED, UnifiedUrlRouter.route("//drainer-demo.example/").classification)
        assertEquals(UrlClassification.BLOCKLISTED, UnifiedUrlRouter.route("https://drainer-demo.example\\foo").classification)
        assertEquals(UrlClassification.BLOCKLISTED, UnifiedUrlRouter.route("https://drainer-demo.example\\@jup.ag").classification)
        assertEquals(UrlClassification.BLOCKLISTED, LocalDomainAnalyzer.analyze("drainer-demo.example/r?u=https://jup.ag").classification)
        assertEquals(UrlClassification.BLOCKLISTED, LocalDomainAnalyzer.analyze("ftp://drainer-demo.example/").classification)

        // Unlisted schemes and numeric strings are never mangled into https:// URLs
        val marketDecision = UnifiedUrlRouter.route("market://details?id=com.example.app")
        assertEquals("market://details?id=com.example.app", marketDecision.normalizedUrl)
        assertEquals(
            RouterDispatchTarget.IGNORE,
            BrowserRouterActivity.resolveDispatchTarget(marketDecision.destination, marketDecision.normalizedUrl),
        )
        assertEquals("1.5", UnifiedUrlRouter.route("1.5").normalizedUrl)

        // IPv6 literals extract host cleanly
        assertEquals("2001:db8::1", LocalDomainAnalyzer.extractHostnameOnly("https://[2001:db8::1]:8443/path"))

        // Legitimate Solana ecosystem & short/English Web2 domains must NOT false-positive as SUSPICIOUS
        val benignDomains = listOf(
            "https://solana.fm/",
            "https://solana.com/",
            "https://gm.ai/",
            "https://gen.ai/",
            "https://ora.so/",
            "https://cup.ag/",
            "https://jump.fun/",
            "https://meter.com/",
            "https://radium.com/",
            "https://amino.com/",
            "https://legal-site.example/disclaimer",
        )
        for (url in benignDomains) {
            val analysis = LocalDomainAnalyzer.analyze(url)
            assertEquals("Expected NORMAL for $url (signals=${analysis.signals})", UrlClassification.NORMAL, analysis.classification)
            assertFalse("Must not show warning sheet for $url", analysis.shouldShowWarningSheet)
        }

        // Genuine typosquats (including multi-part ccTLDs like .co.kr and doubled-char short typos) stay SUSPICIOUS
        assertEquals(UrlClassification.SUSPICIOUS, LocalDomainAnalyzer.analyze("https://rayduim.co.kr/swap").classification)
        assertEquals(UrlClassification.SUSPICIOUS, LocalDomainAnalyzer.analyze("https://jupp.ag/").classification)
        assertEquals(UrlClassification.SUSPICIOUS, LocalDomainAnalyzer.analyze("https://solscam.io/token/$USDC_MINT").classification)
    }
}
