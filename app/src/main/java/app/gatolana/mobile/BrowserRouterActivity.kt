package app.gatolana.mobile

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.browser.customtabs.CustomTabsIntent
import app.gatolana.mobile.browser.DefaultBrowserManager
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
 * - `NORMAL` / `UNKNOWN` (regular non-suspicious websites) -> directly to [MainActivity] Browser tab
 *   with zero warning sheet.
 */
class BrowserRouterActivity : ComponentActivity() {

    enum class RouterDispatchTarget {
        GATE_WARNING,
        GATE_REVIEW,
        MAIN_BROWSER,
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
         * Security warnings and token/tx reviews always take precedence; all non-suspicious
         * HTTP(S) websites open directly inside Gatolana Browser.
         */
        fun resolveDispatchTarget(
            destination: RouteDestination,
            url: String,
        ): RouterDispatchTarget = when (destination) {
            RouteDestination.SECURITY_WARNING -> RouterDispatchTarget.GATE_WARNING
            RouteDestination.TOKEN_OR_TX_REVIEW -> RouterDispatchTarget.GATE_REVIEW
            RouteDestination.INTERNAL_DAPP_BROWSER,
            RouteDestination.EXTERNAL_OR_NORMAL_WEB -> {
                if (DefaultBrowserManager.isHttpOrHttpsUrl(url)) {
                    RouterDispatchTarget.MAIN_BROWSER
                } else {
                    RouterDispatchTarget.IGNORE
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
        try {
            val rawUrl = incomingIntent?.dataString?.trim().orEmpty()
            if (rawUrl.isEmpty()) {
                return
            }

            val isCustomTab = runCatching {
                incomingIntent?.hasExtra(CustomTabsIntent.EXTRA_SESSION) == true
            }.getOrDefault(false)

            val decision = UnifiedUrlRouter.route(rawUrl)
            val effectiveUrl = decision.normalizedUrl.ifBlank { rawUrl }

            val dispatchTarget = resolveDispatchTarget(
                destination = decision.destination,
                url = effectiveUrl,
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

                RouterDispatchTarget.IGNORE -> Unit
            }
        } finally {
            finishWithoutAnimation()
        }
    }

    private fun openInGateActivity(url: String, isCustomTab: Boolean) {
        val parsedUri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val gateIntent = Intent(this, GateActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = parsedUri
            flags = Intent.FLAG_ACTIVITY_NO_ANIMATION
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
            putExtra(EXTRA_GATOLANA_BYPASS_ROUTER, true)
            if (isCustomTab) {
                putExtra(EXTRA_IS_CUSTOM_TAB, true)
            }
        }
        runCatching { startActivity(mainIntent) }
    }

    private fun finishWithoutAnimation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        if (!isFinishing) {
            finish()
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
