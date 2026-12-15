package app.gatolana.mobile.ui.components

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

/**
 * Strict gatekeeping policy for the Gatolana cold-launch overlay animation.
 *
 * The launch animation plays ONLY on a fresh cold launch from the Android Launcher
 * (`savedInstanceState == null`, `ACTION_MAIN` + `CATEGORY_LAUNCHER`), with zero
 * attached link/share/QR/transaction payloads, not returning from an MWA wallet
 * session, and only when system animations are enabled (`ANIMATOR_DURATION_SCALE > 0f`).
 *
 * Every security-critical entry path (`ACTION_VIEW`, `ACTION_SEND`, `ACTION_PROCESS_TEXT`,
 * GateActivity handoffs, QR/tx extras, wallet return, config recreation, reduced motion)
 * skips the overlay immediately so review surfaces appear with zero added latency.
 */
object LaunchIntroPolicy {

    const val ACTION_MAIN = "android.intent.action.MAIN"
    const val CATEGORY_LAUNCHER = "android.intent.category.LAUNCHER"
    const val ACTION_VIEW = "android.intent.action.VIEW"
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_PROCESS_TEXT = "android.intent.action.PROCESS_TEXT"
    const val ACTION_OPEN_FROM_GATE = "app.gatolana.mobile.ACTION_OPEN_FROM_GATE"

    /**
     * Intent extra keys that represent a direct payload/review target (QR, token mint,
     * transaction, proposal, shared text, or GateActivity handoff).
     */
    val PAYLOAD_EXTRA_KEYS: Set<String> = setOf(
        "extra_raw_input",
        "extra_route_type",
        "extra_multisig_pda",
        "extra_tx_index",
        "extra_mint",
        "extra_original_url",
        "android.intent.extra.TEXT",
        "android.intent.extra.PROCESS_TEXT",
        "qr_payload",
        "tx_payload",
        "transaction",
        "payload",
        "mint",
        "proposal",
        "url",
        "uri",
    )

    /**
     * Pure-Kotlin decision function for cold-launch intro eligibility.
     */
    fun shouldPlayLaunchIntro(
        hasSavedInstanceState: Boolean,
        isMainLauncherIntent: Boolean,
        hasPayloadExtra: Boolean,
        isReturningFromWallet: Boolean,
        animatorDurationScale: Float,
    ): Boolean {
        if (hasSavedInstanceState) return false
        if (!isMainLauncherIntent) return false
        if (hasPayloadExtra) return false
        if (isReturningFromWallet) return false
        if (animatorDurationScale.isNaN() || animatorDurationScale <= 0f) return false
        return true
    }

    /**
     * Pure-Kotlin intent-field overload suitable for both runtime inspection and JVM tests.
     */
    fun shouldPlayLaunchIntro(
        hasSavedInstanceState: Boolean,
        action: String?,
        categories: Set<String>,
        dataUri: String? = null,
        extraKeys: Set<String> = emptySet(),
        hasPayloadExtra: Boolean = false,
        isReturningFromWallet: Boolean = false,
        animatorDurationScale: Float = 1f,
    ): Boolean {
        val isMainLauncher = isMainLauncherIntent(action = action, categories = categories)
        val effectiveHasPayload = hasPayloadExtra ||
            !dataUri.isNullOrBlank() ||
            containsPayloadExtraKey(extraKeys)
        return shouldPlayLaunchIntro(
            hasSavedInstanceState = hasSavedInstanceState,
            isMainLauncherIntent = isMainLauncher,
            hasPayloadExtra = effectiveHasPayload,
            isReturningFromWallet = isReturningFromWallet,
            animatorDurationScale = animatorDurationScale,
        )
    }

    /**
     * Android runtime entry point for [app.gatolana.mobile.MainActivity.onCreate].
     */
    fun shouldPlayLaunchIntro(
        context: Context,
        intent: Intent?,
        savedInstanceState: Bundle?,
        isReturningFromWallet: Boolean = false,
    ): Boolean {
        if (savedInstanceState != null || intent == null) return false
        val categories = intent.categories ?: emptySet()
        val extraKeys = extractExtraKeys(intent)
        val hasPayload = hasNonBlankPayloadExtra(intent) || !intent.dataString.isNullOrBlank()
        val durationScale = readAnimatorDurationScale(context)
        return shouldPlayLaunchIntro(
            hasSavedInstanceState = false,
            action = intent.action,
            categories = categories,
            dataUri = intent.dataString,
            extraKeys = extraKeys,
            hasPayloadExtra = hasPayload,
            isReturningFromWallet = isReturningFromWallet,
            animatorDurationScale = durationScale,
        )
    }

    fun isMainLauncherIntent(action: String?, categories: Set<String>): Boolean {
        return action == ACTION_MAIN && categories.contains(CATEGORY_LAUNCHER)
    }

    fun containsPayloadExtraKey(extraKeys: Set<String>): Boolean {
        return extraKeys.any { key -> key in PAYLOAD_EXTRA_KEYS }
    }

    fun readAnimatorDurationScale(context: Context): Float {
        return runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
    }

    private fun extractExtraKeys(intent: Intent): Set<String> {
        val extras = runCatching { intent.extras }.getOrNull() ?: return emptySet()
        return runCatching { extras.keySet()?.toSet().orEmpty() }.getOrDefault(emptySet())
    }

    private fun hasNonBlankPayloadExtra(intent: Intent): Boolean {
        val extras = runCatching { intent.extras }.getOrNull() ?: return false
        val keys = runCatching { extras.keySet().orEmpty() }.getOrDefault(emptySet())
        for (key in keys) {
            if (key in PAYLOAD_EXTRA_KEYS) {
                @Suppress("DEPRECATION")
                val value = runCatching { extras.get(key) }.getOrNull()
                if (value != null && value.toString().isNotBlank()) {
                    return true
                }
            }
        }
        return false
    }
}
