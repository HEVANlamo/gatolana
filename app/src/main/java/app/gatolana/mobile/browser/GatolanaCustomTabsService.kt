package app.gatolana.mobile.browser

import android.net.Uri
import android.os.Bundle
import androidx.browser.customtabs.CustomTabsService
import androidx.browser.customtabs.CustomTabsSessionToken

/**
 * Minimal, honest Custom Tabs service implementation.
 *
 * Allows apps that query `android.support.customtabs.action.CustomTabsService` to discover
 * Gatolana when it is selected as the default browser, while honestly declining unsupported
 * prefetch, visual toolbar customization, postMessage channels, and file transfer APIs.
 */
class GatolanaCustomTabsService : CustomTabsService() {

    override fun warmup(flags: Long): Boolean = true

    override fun newSession(sessionToken: CustomTabsSessionToken): Boolean = true

    override fun mayLaunchUrl(
        sessionToken: CustomTabsSessionToken,
        url: Uri?,
        extras: Bundle?,
        otherLikelyBundles: List<Bundle>?,
    ): Boolean = false

    override fun extraCommand(
        commandName: String,
        args: Bundle?,
    ): Bundle? = null

    override fun updateVisuals(
        sessionToken: CustomTabsSessionToken,
        bundle: Bundle?,
    ): Boolean = false

    override fun requestPostMessageChannel(
        sessionToken: CustomTabsSessionToken,
        postMessageOrigin: Uri,
    ): Boolean = false

    override fun postMessage(
        sessionToken: CustomTabsSessionToken,
        message: String,
        extras: Bundle?,
    ): Int = RESULT_FAILURE_DISALLOWED

    override fun validateRelationship(
        sessionToken: CustomTabsSessionToken,
        relation: Int,
        origin: Uri,
        extras: Bundle?,
    ): Boolean = false

    override fun receiveFile(
        sessionToken: CustomTabsSessionToken,
        uri: Uri,
        purpose: Int,
        extras: Bundle?,
    ): Boolean = false
}
