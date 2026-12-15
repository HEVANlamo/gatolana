package app.gatolana.mobile.wallet

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import app.gatolana.mobile.data.InstalledWalletInfo
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.WalletCapabilitiesSummary
import com.solanamobile.seekerconnect.SeekerWalletCapabilities
import com.solanamobile.seekerconnect.StoredAuthorization
import java.net.URI
import java.util.Locale

/**
 * Installed Mobile Wallet Adapter (solana-wallet://) handler discovered via Android PackageManager.
 */
data class DetectedWalletInfo(
    val packageName: String,
    val displayName: String,
) {
    fun toInstalledWalletInfo(): InstalledWalletInfo = InstalledWalletInfo(
        displayName = displayName,
        packageName = packageName,
        isPreferred = false,
    )
}

/**
 * Runtime MWA capabilities reported by the connected wallet for the active cluster.
 */
data class WalletCapabilities(
    val supportsLegacy: Boolean = true,
    val supportsV0: Boolean = true,
    val supportsSignAndSend: Boolean = true,
    val activeCluster: SolanaCluster = SolanaCluster.DEVNET,
) {
    val supportsSignTransactions: Boolean
        get() = true

    fun supportsTransactionVersion(isVersionedV0: Boolean): Boolean =
        if (isVersionedV0) supportsV0 else supportsLegacy

    fun toSummary(): WalletCapabilitiesSummary = WalletCapabilitiesSummary(
        supportsSignAndSendTransactions = supportsSignAndSend,
        supportsSignTransactions = supportsSignTransactions,
        supportsLegacyTransactions = supportsLegacy,
        supportsVersionedV0 = supportsV0,
    )
}

/**
 * Abstraction over PackageManager queries for solana-wallet:// handlers so discovery
 * and wallet label resolution remain deterministically testable on the JVM.
 */
fun interface MwaHandlerQuery {
    fun queryHandlers(): List<DetectedWalletInfo>
}

/**
 * Wallet-agnostic registry for discovering installed MWA wallets (solana-wallet:// handlers),
 * parsing MWA capability flags, and deriving display names without vendor-specific branching.
 */
class WalletRegistry(
    private val handlerQuery: MwaHandlerQuery,
) {
    constructor(context: Context) : this(
        handlerQuery = MwaHandlerQuery { queryInstalledMwaHandlers(context) },
    )

    /**
     * Returns deduplicated, deterministically sorted installed MWA wallet handlers.
     */
    fun detectInstalledWallets(): List<DetectedWalletInfo> =
        handlerQuery.queryHandlers()
            .filter { it.packageName.isNotBlank() }
            .map { info ->
                val cleanPkg = info.packageName.trim()
                val cleanName = info.displayName.trim().ifEmpty { cleanPkg }
                DetectedWalletInfo(packageName = cleanPkg, displayName = cleanName)
            }
            .distinctBy { it.packageName }
            .sortedWith(compareBy<DetectedWalletInfo>({ it.displayName.lowercase(Locale.US) }, { it.packageName }))

    /**
     * Resolves a human-readable display name for a connected MWA session using
     * installed package metadata, walletUriBase host, and account label — generically
     * across every MWA-compatible wallet.
     */
    fun resolveConnectedWalletName(
        auth: StoredAuthorization?,
        detectedWallets: List<DetectedWalletInfo> = detectInstalledWallets(),
    ): String? {
        if (auth == null) return null
        return resolveWalletDisplayName(
            walletUriBase = auth.walletUriBase,
            accountLabel = auth.accounts.firstOrNull()?.label,
            detectedWallets = detectedWallets,
        )
    }

    companion object {
        const val MWA_WALLET_SCHEME = "solana-wallet"
        const val MWA_ASSOCIATION_URI = "solana-wallet:/v1/associate/local"
        private const val FEATURE_SIGN_AND_SEND_TRANSACTION = "solana:signAndSendTransaction"
        private val GENERIC_SUBDOMAINS = setOf("www", "m", "ul", "app", "mobile", "connect", "link", "mwa")

        /**
         * Queries Android PackageManager for all installed handlers of the `solana-wallet` scheme.
         * Queries the canonical MWA 2.0 single-slash association URI first, then falls back to
         * the bare scheme URI so both path-specific and scheme-only wallet intent filters are found.
         * Uses Android's activity/application labels uniformly with no wallet-vendor hardcoding.
         */
        fun queryInstalledMwaHandlers(context: Context): List<DetectedWalletInfo> {
            return runCatching {
                val pm = context.packageManager
                val uris = listOf(
                    Uri.parse(MWA_ASSOCIATION_URI),
                    Uri.parse("$MWA_WALLET_SCHEME://"),
                )
                val byPackage = LinkedHashMap<String, DetectedWalletInfo>()
                for (uri in uris) {
                    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                    }
                    val resolved = queryIntentActivitiesCompat(pm, intent)
                    for (info in resolved) {
                        val activityInfo = info.activityInfo ?: continue
                        val pkg = activityInfo.packageName?.takeIf { it.isNotBlank() } ?: continue
                        if (pkg == context.packageName) continue
                        if (byPackage.containsKey(pkg)) continue
                        val label = runCatching { info.loadLabel(pm).toString().trim() }
                            .getOrNull()
                            ?.takeIf { it.isNotEmpty() }
                            ?: runCatching {
                                activityInfo.applicationInfo?.let { pm.getApplicationLabel(it).toString().trim() }
                            }.getOrNull()?.takeIf { it.isNotEmpty() }
                            ?: pkg
                        byPackage[pkg] = DetectedWalletInfo(
                            packageName = pkg,
                            displayName = label,
                        )
                    }
                }
                byPackage.values
                    .sortedWith(compareBy<DetectedWalletInfo>({ it.displayName.lowercase(Locale.US) }, { it.packageName }))
            }.getOrDefault(emptyList())
        }

        private fun queryIntentActivitiesCompat(
            pm: PackageManager,
            intent: Intent,
        ) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }

        /**
         * Converts MWA `SeekerWalletCapabilities` into Gatolana's normalized [WalletCapabilities].
         *
         * Follows the MWA 2.0 specification:
         * - When `capabilities == null` (not yet connected or unreported), returns optimistic defaults.
         * - When `supportedTransactionVersions` is empty, only `"legacy"` is guaranteed.
         * - When `supportedTransactionVersions` is non-empty, checks explicitly for `"legacy"` and version `0`.
         * - `supportsSignAndSend` honors both `supportsSignAndSendTransactions` and the MWA 2.0
         *   `solana:signAndSendTransaction` optional feature identifier.
         */
        fun detectCapabilities(
            capabilities: SeekerWalletCapabilities?,
            activeCluster: SolanaCluster,
        ): WalletCapabilities {
            if (capabilities == null) {
                return WalletCapabilities(
                    supportsLegacy = true,
                    supportsV0 = true,
                    supportsSignAndSend = true,
                    activeCluster = activeCluster,
                )
            }

            val versions = capabilities.supportedTransactionVersions
            val supportsLegacy: Boolean
            val supportsV0: Boolean
            if (versions.isEmpty()) {
                supportsLegacy = true
                supportsV0 = false
            } else {
                supportsLegacy = versions.any(::isLegacyVersionEntry)
                supportsV0 = versions.any(::isV0VersionEntry)
            }

            val supportsSignAndSend = capabilities.supportsSignAndSendTransactions ||
                capabilities.features.any { it.equals(FEATURE_SIGN_AND_SEND_TRANSACTION, ignoreCase = true) }

            return WalletCapabilities(
                supportsLegacy = supportsLegacy,
                supportsV0 = supportsV0,
                supportsSignAndSend = supportsSignAndSend,
                activeCluster = activeCluster,
            )
        }

        /**
         * Derives a user-facing wallet display name generically from `walletUriBase`, installed
         * `solana-wallet://` handlers, and `accountLabel`.
         */
        fun resolveWalletDisplayName(
            walletUriBase: String?,
            accountLabel: String?,
            detectedWallets: List<DetectedWalletInfo> = emptyList(),
        ): String? {
            val hostToken = extractPrimaryHostToken(walletUriBase)
            if (hostToken != null) {
                val matched = detectedWallets.firstOrNull { wallet ->
                    val normalizedName = wallet.displayName.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
                    val normalizedPkg = wallet.packageName.lowercase(Locale.US)
                    normalizedName.contains(hostToken) || normalizedPkg.contains(hostToken)
                }
                if (matched != null) {
                    return matched.displayName
                }
                return hostToken.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
                }
            }

            val cleanLabel = accountLabel?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanLabel != null) {
                return cleanLabel
            }

            if (detectedWallets.size == 1) {
                return detectedWallets.single().displayName
            }

            return null
        }

        private fun extractPrimaryHostToken(uriString: String?): String? {
            val raw = uriString?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val host = runCatching { URI(raw).host }.getOrNull()?.lowercase(Locale.US)?.trim('.') ?: return null
            if (host.isEmpty()) return null
            val labels = host.split('.').filter { it.isNotBlank() }
            if (labels.isEmpty()) return null
            val candidate = labels.firstOrNull { it !in GENERIC_SUBDOMAINS } ?: labels.first()
            return candidate.takeIf { it.isNotBlank() }
        }

        private fun isLegacyVersionEntry(entry: Any): Boolean =
            entry.toString().trim().equals("legacy", ignoreCase = true)

        private fun isV0VersionEntry(entry: Any): Boolean = when (entry) {
            is Number -> entry.toDouble() == 0.0
            else -> {
                val normalized = entry.toString().trim().lowercase(Locale.US)
                normalized == "0" || normalized == "v0"
            }
        }
    }
}
