package app.gatolana.mobile.browser

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.util.Locale

data class ExternalBrowserOption(
    val packageName: String,
    val appLabel: String,
)

/**
 * Manages Android default browser (`ROLE_BROWSER`) detection, request intents,
 * external browser discovery, and loop-safe external browser handoff.
 */
object DefaultBrowserManager {

    const val EXTRA_GATOLANA_BYPASS_ROUTER = "app.gatolana.mobile.EXTRA_GATOLANA_BYPASS_ROUTER"
    const val EXTRA_GATOLANA_FROM_ROUTER = "app.gatolana.mobile.EXTRA_GATOLANA_FROM_ROUTER"
    const val EXTRA_OPEN_BROWSER_URL = "app.gatolana.mobile.EXTRA_OPEN_BROWSER_URL"

    private const val PROBE_HTTPS_URL = "https://example.com"
    private const val ANDROID_SYSTEM_PACKAGE = "android"
    private const val KNOWN_SELF_PACKAGE = "app.gatolana.mobile"

    /**
     * Returns true when Gatolana currently holds Android's browser role (API 29+)
     * or is the default `https://` handler on API 26-28.
     */
    fun isDefaultBrowser(context: Context): Boolean {
        val selfPackage = context.packageName
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            if (roleManager != null &&
                runCatching { roleManager.isRoleAvailable(RoleManager.ROLE_BROWSER) }.getOrDefault(false)
            ) {
                return runCatching { roleManager.isRoleHeld(RoleManager.ROLE_BROWSER) }.getOrDefault(false)
            }
        }
        val probe = buildHttpsProbeIntent()
        val resolved = resolveDefaultActivity(context.packageManager, probe)
        return resolved?.activityInfo?.packageName == selfPackage
    }

    /**
     * Returns true when the platform exposes Android's `RoleManager.ROLE_BROWSER` role request UI.
     */
    fun isBrowserRoleAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
        return runCatching { roleManager.isRoleAvailable(RoleManager.ROLE_BROWSER) }.getOrDefault(false)
    }

    /**
     * Builds the system intent to request setting Gatolana as the default browser:
     * uses `RoleManager.createRequestRoleIntent(ROLE_BROWSER)` when available, falling back
     * to `Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS`.
     */
    fun buildRequestDefaultBrowserIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            if (roleManager != null &&
                runCatching { roleManager.isRoleAvailable(RoleManager.ROLE_BROWSER) }.getOrDefault(false)
            ) {
                val roleIntent = runCatching {
                    roleManager.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
                }.getOrNull()
                if (roleIntent != null) {
                    return roleIntent
                }
            }
        }
        return Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
    }

    /**
     * Builds the system intent to open Gatolana's Android open-by-default / app link settings,
     * with clean fallbacks for API levels or OEMs without the direct screen.
     */
    fun buildAppLinkSettingsIntent(context: Context): Intent {
        val packageUri = Uri.parse("package:${context.packageName}")
        val pm = context.packageManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val openByDefault = Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, packageUri)
            if (canResolveActivity(pm, openByDefault)) {
                return openByDefault
            }
        }

        val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
        if (canResolveActivity(pm, appDetails)) {
            return appDetails
        }

        return Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
    }

    /**
     * Queries all installed `https://` browsable handlers excluding Gatolana itself
     * and the Android system resolver, deduplicated by package name.
     */
    fun listExternalBrowsers(context: Context): List<ExternalBrowserOption> {
        val pm = context.packageManager
        val selfPackage = context.packageName
        val probe = buildHttpsProbeIntent()
        val resolved = queryAllActivities(pm, probe)

        val rawOptions = resolved.mapNotNull { info ->
            val ai = info.activityInfo ?: return@mapNotNull null
            if (!ai.exported || !ai.isEnabled) return@mapNotNull null
            val pkg = ai.packageName?.trim().orEmpty()
            if (pkg.isEmpty()) return@mapNotNull null
            if (pkg == KNOWN_SELF_PACKAGE && selfPackage == KNOWN_SELF_PACKAGE) return@mapNotNull null
            val label = runCatching { info.loadLabel(pm)?.toString()?.trim() }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: pkg
            ExternalBrowserOption(packageName = pkg, appLabel = label)
        }

        return filterExternalBrowserOptions(
            candidates = rawOptions,
            selfPackage = selfPackage,
        )
    }

    /**
     * Picks the target external browser package: returns [preferredPackage] only when it is
     * currently installed and is not Gatolana itself; otherwise returns the first installed
     * external browser, or null if none exist.
     */
    fun pickTargetExternalBrowser(
        context: Context,
        preferredPackage: String?,
    ): String? {
        return pickTargetExternalBrowser(
            installedBrowsers = listExternalBrowsers(context),
            preferredPackage = preferredPackage,
            selfPackage = context.packageName,
        )
    }

    /**
     * Opens an HTTP(S) URL in an explicit non-self external browser, tagging the intent with
     * [EXTRA_GATOLANA_BYPASS_ROUTER] and [Intent.FLAG_ACTIVITY_NEW_TASK].
     *
     * Never dispatches to `context.packageName` and never falls back to an implicit browser
     * intent, returning `false` safely when no external browser is available.
     */
    fun openInExternalBrowser(
        context: Context,
        url: String,
        preferredPackage: String? = null,
    ): Boolean {
        val cleanUrl = url.trim()
        if (!isHttpOrHttpsUrl(cleanUrl)) return false
        val parsedUri = runCatching { Uri.parse(cleanUrl) }.getOrNull() ?: return false
        val scheme = parsedUri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") return false

        val selfPackage = context.packageName
        val installed = listExternalBrowsers(context)
        val primaryTarget = pickTargetExternalBrowser(
            installedBrowsers = installed,
            preferredPackage = preferredPackage,
            selfPackage = selfPackage,
        ) ?: return false

        val orderedTargets = buildList {
            add(primaryTarget)
            installed.forEach { option ->
                if (option.packageName != primaryTarget) {
                    add(option.packageName)
                }
            }
        }

        for (targetPkg in orderedTargets) {
            if (!isEligibleExternalPackage(targetPkg, selfPackage)) continue
            if (targetPkg == KNOWN_SELF_PACKAGE && selfPackage == KNOWN_SELF_PACKAGE) continue

            val externalIntent = Intent(Intent.ACTION_VIEW, parsedUri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                setPackage(targetPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(EXTRA_GATOLANA_BYPASS_ROUTER, true)
            }
            val launched = runCatching {
                context.startActivity(externalIntent)
                true
            }.getOrDefault(false)
            if (launched) {
                return true
            }
        }

        return false
    }

    /**
     * Pure-Kotlin helper verifying that a candidate package is non-blank, not the caller's own
     * package, and not the Android system resolver package.
     */
    fun isEligibleExternalPackage(
        packageName: String?,
        selfPackage: String = KNOWN_SELF_PACKAGE,
    ): Boolean {
        val candidate = packageName?.trim().orEmpty()
        if (candidate.isEmpty()) return false
        val normalizedSelf = selfPackage.trim()
        if (candidate == normalizedSelf) return false
        if (candidate == ANDROID_SYSTEM_PACKAGE) return false
        return true
    }

    /**
     * Pure-Kotlin filter & deduplicator for external browser options (preserves first non-blank
     * label per package and strips self and system packages).
     */
    fun filterExternalBrowserOptions(
        candidates: List<ExternalBrowserOption>,
        selfPackage: String = KNOWN_SELF_PACKAGE,
    ): List<ExternalBrowserOption> {
        val seen = LinkedHashMap<String, ExternalBrowserOption>()
        for (option in candidates) {
            val pkg = option.packageName.trim()
            if (!isEligibleExternalPackage(pkg, selfPackage)) continue
            val label = option.appLabel.trim().ifEmpty { pkg }
            if (!seen.containsKey(pkg)) {
                seen[pkg] = ExternalBrowserOption(packageName = pkg, appLabel = label)
            }
        }
        return seen.values.toList()
    }

    /**
     * Pure-Kotlin target external browser selector suitable for both runtime and JVM unit tests.
     */
    fun pickTargetExternalBrowser(
        installedBrowsers: List<ExternalBrowserOption>,
        preferredPackage: String?,
        selfPackage: String = KNOWN_SELF_PACKAGE,
    ): String? {
        val eligible = filterExternalBrowserOptions(installedBrowsers, selfPackage)
        if (eligible.isEmpty()) return null

        val preferred = preferredPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (preferred != null && isEligibleExternalPackage(preferred, selfPackage)) {
            val matched = eligible.firstOrNull { it.packageName == preferred }
            if (matched != null) return matched.packageName
        }

        return eligible.first().packageName
    }

    /**
     * Pure-Kotlin check ensuring only HTTP(S) URLs are dispatched to external browsers.
     */
    fun isHttpOrHttpsUrl(url: String?): Boolean {
        val clean = url?.trim().orEmpty()
        if (clean.isEmpty()) return false
        return clean.startsWith("https://", ignoreCase = true) ||
            clean.startsWith("http://", ignoreCase = true)
    }

    private fun buildHttpsProbeIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(PROBE_HTTPS_URL)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }

    private fun canResolveActivity(pm: PackageManager, intent: Intent): Boolean =
        resolveDefaultActivity(pm, intent) != null

    private fun resolveDefaultActivity(pm: PackageManager, intent: Intent): ResolveInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrNull()
    }

    private fun queryAllActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            }
        }.getOrDefault(emptyList())
    }
}
