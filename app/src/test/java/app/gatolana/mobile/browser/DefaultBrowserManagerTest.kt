package app.gatolana.mobile.browser

import app.gatolana.mobile.BrowserRouterActivity
import app.gatolana.mobile.BrowserRouterActivity.RouterDispatchTarget
import app.gatolana.mobile.data.HistoryStore
import app.gatolana.mobile.data.InMemoryKeyValueStorage
import app.gatolana.mobile.data.RegularWebsiteBehavior
import app.gatolana.mobile.security.RouteDestination
import app.gatolana.mobile.security.UnifiedUrlRouter
import app.gatolana.mobile.security.UrlClassification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
