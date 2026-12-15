package app.gatolana.mobile

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.browser.customtabs.CustomTabsIntent
import app.gatolana.mobile.browser.DefaultBrowserManager
import app.gatolana.mobile.data.HistoryStore
import app.gatolana.mobile.data.RegularWebsiteBehavior
import app.gatolana.mobile.security.RouteDestination
import app.gatolana.mobile.security.UnifiedUrlRouter

/**
 * Translucent, zero-UI external link router and Android `ROLE_BROWSER` entry point.
 *
 * All incoming `http`/`https` `ACTION_VIEW` intents (including Custom Tabs requests carrying
 * [CustomTabsIntent.EXTRA_SESSION]) flow through [UnifiedUrlRouter.route] first:
 * - `BLOCKLISTED` / `SUSPICIOUS` -> [GateActivity] translucent warning sheet over the calling app.
 * - `TOKEN_LINK` / `POOL_LINK` / `SOLANA_PAY` / `SQUADS_PROPOSAL` / `RAW_TX` -> [GateActivity] review sheet.
 * - `KNOWN_DOMAIN` (listed Solana Web3 dApp) -> [MainActivity] Browser tab.
 * - `NORMAL` / `UNKNOWN` -> silent handoff to user's preferred non-self external browser when
 *   [RegularWebsiteBehavior.EXTERNAL_BROWSER] is active (falling back to [MainActivity] if no
 *   external browser exists), or straight to [MainActivity] Browser tab when
 *   [RegularWebsiteBehavior.INSIDE_GATOLANA] is selected.
 */
class BrowserRouterActivity : ComponentActivity() {

    enum class RouterDispatchTarget {
        GATE_WARNING,
        GATE_REVIEW,
        MAIN_BROWSER,
        EXTERNAL_BROWSER,
        IGNORE,
    }

    companion object {
        const val ACTION_OPEN_BROWSER_URL = "app.gatolana.mobile.ACTION_OPEN_BROWSER_URL"
        const val EXTRA_OPEN_BROWSER_URL = DefaultBrowserManager.EXTRA_OPEN_BROWSER_URL
        const val EXTRA_GATOLANA_FROM_ROUTER = DefaultBrowserManager.EXTRA_GATOLANA_FROM_ROUTER
        const val EXTRA_GATOLANA_BYPASS_ROUTER = DefaultBrowserManager.EXTRA_GATOLANA_BYPASS_ROUTER
        const val EXTRA_IS_CUSTOM_TAB = "app.gatolana.mobile.EXTRA_IS_CUSTOM_TAB"

        /**
         * Pure-Kotlin dispatch selector used by [BrowserRouterActivity] and covered by JVM tests.
         * Security warnings and token/tx reviews always take precedence over user browser
         * preferences or bypass flags.
         */
        fun resolveDispatchTarget(
            destination: RouteDestination,
            url: String,
            regularWebsiteBehavior: RegularWebsiteBehavior,
            hasExternalBrowser: Boolean,
            bypassExternalHandoff: Boolean = false,
        ): RouterDispatchTarget = when (destination) {
            RouteDestination.SECURITY_WARNING -> RouterDispatchTarget.GATE_WARNING
            RouteDestination.TOKEN_OR_TX_REVIEW -> RouterDispatchTarget.GATE_REVIEW
            RouteDestination.INTERNAL_DAPP_BROWSER -> {
                if (DefaultBrowserManager.isHttpOrHttpsUrl(url)) {
                    RouterDispatchTarget.MAIN_BROWSER
                } else {
                    RouterDispatchTarget.IGNORE
                }
            }
            RouteDestination.EXTERNAL_OR_NORMAL_WEB -> {
                if (!DefaultBrowserManager.isHttpOrHttpsUrl(url)) {
                    RouterDispatchTarget.IGNORE
                } else {
                    when (regularWebsiteBehavior) {
                        RegularWebsiteBehavior.EXTERNAL_BROWSER -> {
                            if (!bypassExternalHandoff && hasExternalBrowser) {
                                RouterDispatchTarget.EXTERNAL_BROWSER
                            } else {
                                RouterDispatchTarget.MAIN_BROWSER
                            }
                        }
                        RegularWebsiteBehavior.INSIDE_GATOLANA -> RouterDispatchTarget.MAIN_BROWSER
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        routeIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeIncomingIntent(intent)
    }

    private fun routeIncomingIntent(incomingIntent: Intent?) {
        val rawUrl = incomingIntent?.dataString?.trim().orEmpty()
        if (rawUrl.isEmpty()) {
            finishWithoutAnimation()
            return
        }

        val isCustomTab = runCatching {
            incomingIntent?.hasExtra(CustomTabsIntent.EXTRA_SESSION) == true
        }.getOrDefault(false)

        val bypassExternalHandoff = runCatching {
            incomingIntent?.getBooleanExtra(EXTRA_GATOLANA_BYPASS_ROUTER, false) == true
        }.getOrDefault(false)

        val decision = UnifiedUrlRouter.route(rawUrl)
        val effectiveUrl = decision.normalizedUrl.ifBlank { rawUrl }

        val historyStore = HistoryStore(applicationContext)
        val behavior = historyStore.getRegularWebsiteBehavior()
        val preferredExternalBrowser = historyStore.getPreferredExternalBrowserPackage()
        val externalTargetPackage = if (decision.destination == RouteDestination.EXTERNAL_OR_NORMAL_WEB &&
            behavior == RegularWebsiteBehavior.EXTERNAL_BROWSER &&
            !bypassExternalHandoff
        ) {
            DefaultBrowserManager.pickTargetExternalBrowser(this, preferredExternalBrowser)
        } else {
            null
        }

        val dispatchTarget = resolveDispatchTarget(
            destination = decision.destination,
            url = effectiveUrl,
            regularWebsiteBehavior = behavior,
            hasExternalBrowser = externalTargetPackage != null,
            bypassExternalHandoff = bypassExternalHandoff,
        )

        when (dispatchTarget) {
            RouterDispatchTarget.GATE_WARNING -> {
                openInGateActivity(url = effectiveUrl, isCustomTab = isCustomTab)
            }

            RouterDispatchTarget.GATE_REVIEW -> {
                openInGateActivity(url = rawUrl, isCustomTab = isCustomTab)
            }

            RouterDispatchTarget.MAIN_BROWSER -> {
                openInGatolanaBrowser(url = effectiveUrl, isCustomTab = isCustomTab)
            }

            RouterDispatchTarget.EXTERNAL_BROWSER -> {
                val openedExternally = DefaultBrowserManager.openInExternalBrowser(
                    context = this,
                    url = effectiveUrl,
                    preferredPackage = externalTargetPackage ?: preferredExternalBrowser,
                )
                if (!openedExternally) {
                    openInGatolanaBrowser(url = effectiveUrl, isCustomTab = isCustomTab)
                }
            }

            RouterDispatchTarget.IGNORE -> Unit
        }

        finishWithoutAnimation()
    }

    private fun openInGateActivity(url: String, isCustomTab: Boolean) {
        val parsedUri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val gateIntent = Intent(this, GateActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = parsedUri
            putExtra(EXTRA_GATOLANA_FROM_ROUTER, true)
            if (isCustomTab) {
                putExtra(EXTRA_IS_CUSTOM_TAB, true)
            }
        }
        runCatching { startActivity(gateIntent) }
    }

    private fun openInGatolanaBrowser(url: String, isCustomTab: Boolean) {
        if (!DefaultBrowserManager.isHttpOrHttpsUrl(url)) return
        val mainIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_OPEN_BROWSER_URL
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_BROWSER_URL, url)
            putExtra(EXTRA_GATOLANA_FROM_ROUTER, true)
            if (isCustomTab) {
                putExtra(EXTRA_IS_CUSTOM_TAB, true)
            }
        }
        runCatching { startActivity(mainIntent) }
    }

    private fun finishWithoutAnimation() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
