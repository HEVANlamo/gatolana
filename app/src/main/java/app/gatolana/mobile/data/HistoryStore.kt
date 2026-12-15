package app.gatolana.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
enum class HistoryEntryType {
    PROPOSAL_VOTE,
    PROPOSAL_EXECUTE,
    DEVNET_TRANSFER,
    TOKEN_INSPECTION,
}

@Serializable
data class HistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampEpochMs: Long = System.currentTimeMillis(),
    val cluster: SolanaCluster,
    val entryType: HistoryEntryType,
    val title: String,
    val subtitle: String,
    val actionTaken: String,
    val multisigPda: String? = null,
    val proposalPda: String? = null,
    val transactionIndex: String? = null,
    val mint: String? = null,
    val signature: String? = null,
    val submissionState: SubmissionState = SubmissionState.IDLE,
    val verifiedLocallyOnDevice: Boolean = false,
    val confirmedReceivedUi: String? = null,
    val errorMessage: String? = null,
) {
    fun explorerUrl(): String? {
        val clusterQuery = when (cluster) {
            SolanaCluster.DEVNET -> "?cluster=devnet"
            SolanaCluster.MAINNET_BETA -> ""
        }
        return when {
            !signature.isNullOrBlank() -> "https://explorer.solana.com/tx/$signature$clusterQuery"
            !proposalPda.isNullOrBlank() -> "https://explorer.solana.com/address/$proposalPda$clusterQuery"
            !mint.isNullOrBlank() -> "https://explorer.solana.com/address/$mint$clusterQuery"
            !multisigPda.isNullOrBlank() -> "https://explorer.solana.com/address/$multisigPda$clusterQuery"
            else -> null
        }
    }
}

interface KeyValueStorage {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}

class SharedPreferencesStorage(
    context: Context,
    prefsName: String = "gatolana_history_v1",
) : KeyValueStorage {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        prefs.edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.apply()
    }
}

class InMemoryKeyValueStorage : KeyValueStorage {
    private val map = LinkedHashMap<String, String>()

    override fun getString(key: String): String? = map[key]

    override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
}

/**
 * Persists reviewed proposals, signing decisions, confirmed signatures, token inspections,
 * and active Devnet demo session metadata locally on device (zero secrets stored).
 */
class HistoryStore(
    private val storage: KeyValueStorage,
    private val maxEntries: Int = 100,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    },
) {
    constructor(context: Context) : this(SharedPreferencesStorage(context))

    companion object {
        private const val KEY_ENTRIES = "history_entries_json"
        private const val KEY_DEMO_SESSION_ID = "last_demo_session_id"
        private const val KEY_DEMO_SESSION_WALLET = "last_demo_session_wallet"
        private const val KEY_SAVE_BROWSING_HISTORY = "save_browsing_history"
        private const val KEY_RECENT_URLS = "recent_browsing_urls_json"
        private const val KEY_REGULAR_WEBSITE_BEHAVIOR = "regular_website_behavior"
        private const val KEY_PREFERRED_EXTERNAL_BROWSER_PACKAGE = "preferred_external_browser_package"
        private const val KEY_DISMISSED_DEFAULT_BROWSER_BANNER = "dismissed_default_browser_banner"
        private const val MAX_RECENT_URLS = 40
    }

    private val lock = Any()
    private val _entries = MutableStateFlow(loadEntries())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    private val _saveBrowsingHistory = MutableStateFlow(loadSaveBrowsingHistory())
    val saveBrowsingHistory: StateFlow<Boolean> = _saveBrowsingHistory.asStateFlow()

    private val _recentUrls = MutableStateFlow(loadRecentUrls())
    val recentUrls: StateFlow<List<String>> = _recentUrls.asStateFlow()

    private val _regularWebsiteBehavior = MutableStateFlow(loadRegularWebsiteBehavior())
    val regularWebsiteBehavior: StateFlow<RegularWebsiteBehavior> = _regularWebsiteBehavior.asStateFlow()

    private val _preferredExternalBrowserPackage = MutableStateFlow(loadPreferredExternalBrowserPackage())
    val preferredExternalBrowserPackage: StateFlow<String?> = _preferredExternalBrowserPackage.asStateFlow()

    private val _dismissedDefaultBrowserBanner = MutableStateFlow(loadDismissedDefaultBrowserBanner())
    val dismissedDefaultBrowserBanner: StateFlow<Boolean> = _dismissedDefaultBrowserBanner.asStateFlow()

    fun record(entry: HistoryEntry): HistoryEntry {
        synchronized(lock) {
            val updated = (listOf(entry) + _entries.value.filterNot { it.id == entry.id })
                .sortedByDescending { it.timestampEpochMs }
                .take(maxEntries)
            persistEntries(updated)
            _entries.value = updated
            return entry
        }
    }

    fun updateSubmission(
        id: String,
        submissionState: SubmissionState,
        signature: String? = null,
        confirmedReceivedUi: String? = null,
        errorMessage: String? = null,
    ): HistoryEntry? {
        synchronized(lock) {
            var target: HistoryEntry? = null
            val updated = _entries.value.map { existing ->
                if (existing.id == id) {
                    val next = existing.copy(
                        submissionState = submissionState,
                        signature = signature ?: existing.signature,
                        confirmedReceivedUi = confirmedReceivedUi ?: existing.confirmedReceivedUi,
                        errorMessage = errorMessage,
                    )
                    target = next
                    next
                } else {
                    existing
                }
            }
            if (target != null) {
                persistEntries(updated)
                _entries.value = updated
            }
            return target
        }
    }

    fun clearHistory() {
        synchronized(lock) {
            storage.putString(KEY_ENTRIES, null)
            _entries.value = emptyList()
        }
    }

    fun isSaveBrowsingHistoryEnabled(): Boolean = _saveBrowsingHistory.value

    fun setSaveBrowsingHistory(enabled: Boolean) {
        synchronized(lock) {
            storage.putString(KEY_SAVE_BROWSING_HISTORY, enabled.toString())
            _saveBrowsingHistory.value = enabled
            if (!enabled) {
                storage.putString(KEY_RECENT_URLS, null)
                _recentUrls.value = emptyList()
            }
        }
    }

    fun recordVisitedUrl(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            if (!_saveBrowsingHistory.value) return
            // Store origin + path without sensitive query/fragment tokens to stay privacy-first
            val sanitized = sanitizeUrlForLocalHistory(clean) ?: return
            val updated = (listOf(sanitized) + _recentUrls.value.filterNot { it == sanitized })
                .take(MAX_RECENT_URLS)
            persistRecentUrls(updated)
            _recentUrls.value = updated
        }
    }

    fun clearBrowsingHistory() {
        synchronized(lock) {
            storage.putString(KEY_RECENT_URLS, null)
            _recentUrls.value = emptyList()
        }
    }

    fun getRegularWebsiteBehavior(): RegularWebsiteBehavior = _regularWebsiteBehavior.value

    fun setRegularWebsiteBehavior(behavior: RegularWebsiteBehavior) {
        synchronized(lock) {
            storage.putString(KEY_REGULAR_WEBSITE_BEHAVIOR, behavior.name)
            _regularWebsiteBehavior.value = behavior
        }
    }

    fun getPreferredExternalBrowserPackage(): String? = _preferredExternalBrowserPackage.value

    fun setPreferredExternalBrowserPackage(packageName: String?) {
        val clean = packageName?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(lock) {
            storage.putString(KEY_PREFERRED_EXTERNAL_BROWSER_PACKAGE, clean)
            _preferredExternalBrowserPackage.value = clean
        }
    }

    fun isDefaultBrowserBannerDismissed(): Boolean = _dismissedDefaultBrowserBanner.value

    fun setDefaultBrowserBannerDismissed(dismissed: Boolean) {
        synchronized(lock) {
            storage.putString(KEY_DISMISSED_DEFAULT_BROWSER_BANNER, dismissed.toString())
            _dismissedDefaultBrowserBanner.value = dismissed
        }
    }

    fun saveLastDemoSession(sessionId: String, judgeWallet: String) {
        synchronized(lock) {
            storage.putString(KEY_DEMO_SESSION_ID, sessionId)
            storage.putString(KEY_DEMO_SESSION_WALLET, judgeWallet)
        }
    }

    fun getLastDemoSession(forJudgeWallet: String): String? = synchronized(lock) {
        val savedWallet = storage.getString(KEY_DEMO_SESSION_WALLET)
        if (savedWallet == forJudgeWallet) storage.getString(KEY_DEMO_SESSION_ID) else null
    }

    fun clearLastDemoSession() {
        synchronized(lock) {
            storage.putString(KEY_DEMO_SESSION_ID, null)
            storage.putString(KEY_DEMO_SESSION_WALLET, null)
        }
    }

    private fun loadEntries(): List<HistoryEntry> {
        val raw = storage.getString(KEY_ENTRIES) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<HistoryEntry>>(raw)
                .sortedByDescending { it.timestampEpochMs }
                .take(maxEntries)
        }.getOrDefault(emptyList())
    }

    private fun persistEntries(list: List<HistoryEntry>) {
        val encoded = json.encodeToString(list)
        storage.putString(KEY_ENTRIES, encoded)
    }

    private fun loadSaveBrowsingHistory(): Boolean {
        val raw = storage.getString(KEY_SAVE_BROWSING_HISTORY) ?: return true
        return raw.toBooleanStrictOrNull() ?: true
    }

    private fun loadRegularWebsiteBehavior(): RegularWebsiteBehavior {
        val raw = storage.getString(KEY_REGULAR_WEBSITE_BEHAVIOR)
            ?: return RegularWebsiteBehavior.EXTERNAL_BROWSER
        return runCatching { RegularWebsiteBehavior.valueOf(raw) }
            .getOrDefault(RegularWebsiteBehavior.EXTERNAL_BROWSER)
    }

    private fun loadPreferredExternalBrowserPackage(): String? =
        storage.getString(KEY_PREFERRED_EXTERNAL_BROWSER_PACKAGE)?.trim()?.takeIf { it.isNotEmpty() }

    private fun loadDismissedDefaultBrowserBanner(): Boolean {
        val raw = storage.getString(KEY_DISMISSED_DEFAULT_BROWSER_BANNER) ?: return false
        return raw.toBooleanStrictOrNull() ?: false
    }

    private fun loadRecentUrls(): List<String> {
        if (!loadSaveBrowsingHistory()) return emptyList()
        val raw = storage.getString(KEY_RECENT_URLS) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<String>>(raw).take(MAX_RECENT_URLS)
        }.getOrDefault(emptyList())
    }

    private fun persistRecentUrls(urls: List<String>) {
        val encoded = json.encodeToString(urls)
        storage.putString(KEY_RECENT_URLS, encoded)
    }

    private fun sanitizeUrlForLocalHistory(raw: String): String? {
        val withoutFragment = raw.substringBefore('#').trim()
        if (!withoutFragment.startsWith("https://", ignoreCase = true) &&
            !withoutFragment.startsWith("http://", ignoreCase = true)
        ) {
            return null
        }
        // Strip query params so auth tokens or referral secrets are never persisted locally
        return withoutFragment.substringBefore('?').trimEnd('/').ifBlank { null }
    }
}
