package app.gatolana.mobile.wallet

import android.app.Application
import android.os.Build
import androidx.activity.ComponentActivity
import app.gatolana.mobile.BuildConfig
import app.gatolana.mobile.data.ApiResult
import app.gatolana.mobile.data.BuildVoteRequest
import app.gatolana.mobile.data.ConfirmationOutcome
import app.gatolana.mobile.data.DirectTransferDraft
import app.gatolana.mobile.data.NormalizedReviewModel
import app.gatolana.mobile.data.ProxyApiClient
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.data.VoteAction
import com.funkatronics.encoders.Base58
import com.solanamobile.seekerconnect.DappIdentity
import com.solanamobile.seekerconnect.SeekerConnect
import com.solanamobile.seekerconnect.SeekerConnectConfig
import com.solanamobile.seekerconnect.SeekerConnectException
import com.solanamobile.seekerconnect.SeekerSignAndSendOptions
import com.solanamobile.seekerconnect.SeekerSignInPayload
import com.solanamobile.seekerconnect.SeekerSignInResult
import com.solanamobile.seekerconnect.StoredAuthorization
import com.solanamobile.seekerconnect.WalletAvailability
import com.solanamobile.seekerconnect.android.MwaSeekerLink
import com.solanamobile.seekerconnect.android.SharedPreferencesAuthorizationCache
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.BigInteger
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

data class WalletSessionState(
    val activeCluster: SolanaCluster = SolanaCluster.DEVNET,
    val connectedAddress: String? = null,
    val accountLabel: String? = null,
    val walletUriBase: String? = null,
    val walletAvailability: WalletAvailability = WalletAvailability.NONE,
    val supportsSignAndSendTransactions: Boolean = true,
    val isConnecting: Boolean = false,
    val deviceRunningAppLabel: String = defaultDeviceLabel(),
    val lastError: String? = null,
    val walletName: String? = null,
    val capabilities: WalletCapabilities = WalletCapabilities(
        supportsLegacy = true,
        supportsV0 = true,
        supportsSignAndSend = supportsSignAndSendTransactions,
        activeCluster = activeCluster,
    ),
    val detectedWallets: List<DetectedWalletInfo> = emptyList(),
) {
    val isConnected: Boolean get() = !connectedAddress.isNullOrBlank()
    val mwaChainId: String get() = activeCluster.toMwaChainId()

    companion object {
        fun defaultDeviceLabel(): String {
            val manufacturer = runCatching { Build.MANUFACTURER }.getOrNull().orEmpty().trim()
            val model = runCatching { Build.MODEL }.getOrNull().orEmpty().trim()
            val release = runCatching { Build.VERSION.RELEASE }.getOrNull().orEmpty().trim()
            val name = listOf(manufacturer, model).filter { it.isNotEmpty() }.joinToString(" ").ifBlank { "Android device" }
            return if (release.isNotEmpty()) "$name (Android $release)" else name
        }
    }
}

fun SolanaCluster.toMwaChainId(): String = when (this) {
    SolanaCluster.DEVNET -> "solana:devnet"
    SolanaCluster.MAINNET_BETA -> "solana:mainnet"
}

data class SigningOutcome(
    val submissionState: SubmissionState,
    val signature: String? = null,
    val combinedApproveAndExecute: Boolean = false,
    val requiresSecondStepExecute: Boolean = false,
    val confirmedSlot: Long? = null,
    val message: String,
    val discrepancies: List<VerificationDiscrepancy> = emptyList(),
)

data class MessageSignOutcome(
    val succeeded: Boolean,
    val cancelled: Boolean = false,
    val signatureBytes: ByteArray? = null,
    val signatureBase58: String? = null,
    val signerAddress: String? = null,
    val message: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MessageSignOutcome) return false
        return succeeded == other.succeeded &&
            cancelled == other.cancelled &&
            signatureBytes.contentEqualsNullable(other.signatureBytes) &&
            signatureBase58 == other.signatureBase58 &&
            signerAddress == other.signerAddress &&
            message == other.message
    }

    override fun hashCode(): Int {
        var result = succeeded.hashCode()
        result = 31 * result + cancelled.hashCode()
        result = 31 * result + (signatureBytes?.contentHashCode() ?: 0)
        result = 31 * result + (signatureBase58?.hashCode() ?: 0)
        result = 31 * result + (signerAddress?.hashCode() ?: 0)
        result = 31 * result + message.hashCode()
        return result
    }
}

data class SignInOutcome(
    val succeeded: Boolean,
    val cancelled: Boolean = false,
    val address: String? = null,
    val publicKeyBytes: ByteArray? = null,
    val signedMessageBytes: ByteArray? = null,
    val signatureBytes: ByteArray? = null,
    val signatureBase58: String? = null,
    val message: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SignInOutcome) return false
        return succeeded == other.succeeded &&
            cancelled == other.cancelled &&
            address == other.address &&
            publicKeyBytes.contentEqualsNullable(other.publicKeyBytes) &&
            signedMessageBytes.contentEqualsNullable(other.signedMessageBytes) &&
            signatureBytes.contentEqualsNullable(other.signatureBytes) &&
            signatureBase58 == other.signatureBase58 &&
            message == other.message
    }

    override fun hashCode(): Int {
        var result = succeeded.hashCode()
        result = 31 * result + cancelled.hashCode()
        result = 31 * result + (address?.hashCode() ?: 0)
        result = 31 * result + (publicKeyBytes?.contentHashCode() ?: 0)
        result = 31 * result + (signedMessageBytes?.contentHashCode() ?: 0)
        result = 31 * result + (signatureBytes?.contentHashCode() ?: 0)
        result = 31 * result + (signatureBase58?.hashCode() ?: 0)
        result = 31 * result + message.hashCode()
        return result
    }
}

data class SignedTransactionsOutcome(
    val succeeded: Boolean,
    val cancelled: Boolean = false,
    val signedTransactions: List<ByteArray> = emptyList(),
    val message: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SignedTransactionsOutcome) return false
        return succeeded == other.succeeded &&
            cancelled == other.cancelled &&
            signedTransactions.size == other.signedTransactions.size &&
            signedTransactions.zip(other.signedTransactions).all { (a, b) -> a.contentEquals(b) } &&
            message == other.message
    }

    override fun hashCode(): Int {
        var result = succeeded.hashCode()
        result = 31 * result + cancelled.hashCode()
        result = 31 * result + signedTransactions.fold(0) { acc, bytes -> 31 * acc + bytes.contentHashCode() }
        result = 31 * result + message.hashCode()
        return result
    }
}

private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean = when {
    this == null && other == null -> true
    this != null && other != null -> this.contentEquals(other)
    else -> false
}

/**
 * Abstraction over MWA 2.0 / Seeker Connect wallet operations so multi-wallet connection,
 * wallet switching, combine-vs-2-step Squads rules, direct SOL/SPL/Token-2022 transfers,
 * raw transaction signing, verification refusal, cancellation, and confirmation flows
 * are deterministically testable on the JVM.
 */
interface WalletAdapterBridge {
    fun walletAvailability(cluster: SolanaCluster): WalletAvailability
    suspend fun restore(cluster: SolanaCluster): StoredAuthorization?
    suspend fun connect(host: ComponentActivity?, cluster: SolanaCluster): StoredAuthorization
    suspend fun disconnect(cluster: SolanaCluster)
    suspend fun signAndSendTransaction(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        unsignedTxBytes: ByteArray,
    ): ByteArray

    suspend fun signTransaction(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        unsignedTxBytes: ByteArray,
    ): ByteArray

    suspend fun signTransactions(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        unsignedTxs: List<ByteArray>,
    ): List<ByteArray> = unsignedTxs.map { tx -> signTransaction(host, cluster, tx) }

    suspend fun signMessage(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        address: String,
        messageBytes: ByteArray,
    ): ByteArray {
        throw UnsupportedOperationException("signMessage is not implemented on this WalletAdapterBridge")
    }

    suspend fun signIn(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        payload: SeekerSignInPayload,
    ): SeekerSignInResult {
        throw UnsupportedOperationException("signIn is not implemented on this WalletAdapterBridge")
    }

    /**
     * Clears persisted authorization tokens and cached wallet URI bindings for [cluster].
     */
    suspend fun clearAuthorizationCache(cluster: SolanaCluster) {
        disconnect(cluster)
    }

    /**
     * Initiates a fresh MWA session forcing the OS `solana-wallet://` chooser so the user
     * can switch freely across all installed MWA wallets.
     */
    suspend fun connectWithPicker(
        host: ComponentActivity?,
        cluster: SolanaCluster,
    ): StoredAuthorization = connect(host, cluster)

    /**
     * Lists installed `solana-wallet://` handlers reported by [WalletRegistry].
     */
    fun detectedWallets(): List<DetectedWalletInfo> = emptyList()
}

class SeekerConnectWalletBridge(
    application: Application,
    val dialogs: SeekerConnectDialogState,
    identityUri: String = BuildConfig.DAPP_IDENTITY_URI,
    private val walletRegistry: WalletRegistry = WalletRegistry(application),
) : WalletAdapterBridge {

    val dappIdentity: DappIdentity = buildDappIdentity(identityUri)

    private val mwaLink = MwaSeekerLink(application)

    private val devnetAuthCache = SharedPreferencesAuthorizationCache(application, AUTH_CACHE_DEVNET)
    private val mainnetAuthCache = SharedPreferencesAuthorizationCache(application, AUTH_CACHE_MAINNET)

    private val devnetClient = SeekerConnect(
        SeekerConnectConfig(
            identity = dappIdentity,
            chain = SolanaCluster.DEVNET.toMwaChainId(),
        ),
        mwaLink,
        devnetAuthCache,
        dialogs,
    )

    private val mainnetClient = SeekerConnect(
        SeekerConnectConfig(
            identity = dappIdentity,
            chain = SolanaCluster.MAINNET_BETA.toMwaChainId(),
        ),
        mwaLink,
        mainnetAuthCache,
        dialogs,
    )

    // Uses an unroutable firstConnectWalletBaseUri sentinel so MwaSeekerLink falls through
    // to the generic `solana-wallet:/v1/associate/local` chooser even when a certified wallet
    // handles `https://connect.solanamobile.com`.
    private val devnetPickerClient = SeekerConnect(
        SeekerConnectConfig(
            identity = dappIdentity,
            chain = SolanaCluster.DEVNET.toMwaChainId(),
            firstConnectWalletBaseUri = FORCE_PICKER_SENTINEL_URI,
        ),
        mwaLink,
        devnetAuthCache,
        dialogs,
    )

    private val mainnetPickerClient = SeekerConnect(
        SeekerConnectConfig(
            identity = dappIdentity,
            chain = SolanaCluster.MAINNET_BETA.toMwaChainId(),
            firstConnectWalletBaseUri = FORCE_PICKER_SENTINEL_URI,
        ),
        mwaLink,
        mainnetAuthCache,
        dialogs,
    )

    private fun clientFor(cluster: SolanaCluster): SeekerConnect<ComponentActivity> = when (cluster) {
        SolanaCluster.DEVNET -> devnetClient
        SolanaCluster.MAINNET_BETA -> mainnetClient
    }

    private fun pickerClientFor(cluster: SolanaCluster): SeekerConnect<ComponentActivity> = when (cluster) {
        SolanaCluster.DEVNET -> devnetPickerClient
        SolanaCluster.MAINNET_BETA -> mainnetPickerClient
    }

    private fun authCacheFor(cluster: SolanaCluster): SharedPreferencesAuthorizationCache = when (cluster) {
        SolanaCluster.DEVNET -> devnetAuthCache
        SolanaCluster.MAINNET_BETA -> mainnetAuthCache
    }

    override fun walletAvailability(cluster: SolanaCluster): WalletAvailability =
        clientFor(cluster).walletAvailability()

    override fun detectedWallets(): List<DetectedWalletInfo> =
        walletRegistry.detectInstalledWallets()

    override suspend fun restore(cluster: SolanaCluster): StoredAuthorization? =
        clientFor(cluster).restore()

    private suspend fun <T> executeWithStaleMwaRetry(
        cluster: SolanaCluster,
        clearCacheBeforeRetry: Boolean,
        block: suspend () -> T,
    ): T {
        val startedAt = System.currentTimeMillis()
        return try {
            block()
        } catch (e: SeekerConnectException) {
            val elapsedMs = System.currentTimeMillis() - startedAt
            val isFastStaleBounce = elapsedMs < 1_800L && (
                e.code == SeekerConnectException.Code.AUTHORIZATION_DECLINED ||
                    e.code == SeekerConnectException.Code.SESSION_CLOSED ||
                    e.code == SeekerConnectException.Code.ASSOCIATION_FAILED
                )
            if (!isFastStaleBounce) throw e
            if (clearCacheBeforeRetry) {
                runCatching { authCacheFor(cluster).clear() }
            }
            delay(300L)
            block()
        }
    }

    override suspend fun connect(host: ComponentActivity?, cluster: SolanaCluster): StoredAuthorization {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA connection" }
        return executeWithStaleMwaRetry(cluster = cluster, clearCacheBeforeRetry = true) {
            clientFor(cluster).connect(activity)
        }
    }

    override suspend fun disconnect(cluster: SolanaCluster) {
        clientFor(cluster).disconnect()
        pickerClientFor(cluster).disconnect()
        authCacheFor(cluster).clear()
    }

    override suspend fun clearAuthorizationCache(cluster: SolanaCluster) {
        runCatching { clientFor(cluster).disconnect() }
        runCatching { pickerClientFor(cluster).disconnect() }
        runCatching { authCacheFor(cluster).clear() }
    }

    override suspend fun connectWithPicker(
        host: ComponentActivity?,
        cluster: SolanaCluster,
    ): StoredAuthorization {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA wallet switching" }
        clearAuthorizationCache(cluster)
        val auth = pickerClientFor(cluster).connect(activity)
        // Synchronize the newly selected authorization back into the cluster's primary client.
        runCatching { clientFor(cluster).restore() }
        return auth
    }

    override suspend fun signAndSendTransaction(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        unsignedTxBytes: ByteArray,
    ): ByteArray {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA signing" }
        return executeWithStaleMwaRetry(cluster = cluster, clearCacheBeforeRetry = false) {
            clientFor(cluster).signAndSendTransactions(
                host = activity,
                payloads = listOf(unsignedTxBytes),
                options = SeekerSignAndSendOptions(
                    commitment = "confirmed",
                    skipPreflight = false,
                ),
            ).single()
        }
    }

    override suspend fun signTransaction(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        unsignedTxBytes: ByteArray,
    ): ByteArray {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA signing" }
        return executeWithStaleMwaRetry(cluster = cluster, clearCacheBeforeRetry = false) {
            clientFor(cluster).signTransactions(
                host = activity,
                payloads = listOf(unsignedTxBytes),
            ).single()
        }
    }

    override suspend fun signTransactions(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        unsignedTxs: List<ByteArray>,
    ): List<ByteArray> {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA signing" }
        require(unsignedTxs.isNotEmpty()) { "At least one transaction payload is required." }
        return executeWithStaleMwaRetry(cluster = cluster, clearCacheBeforeRetry = false) {
            clientFor(cluster).signTransactions(
                host = activity,
                payloads = unsignedTxs,
            )
        }
    }

    override suspend fun signMessage(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        address: String,
        messageBytes: ByteArray,
    ): ByteArray {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA message signing" }
        val signedPayload = executeWithStaleMwaRetry(cluster = cluster, clearCacheBeforeRetry = false) {
            clientFor(cluster).signMessages(
                host = activity,
                addresses = listOf(address),
                payloads = listOf(messageBytes),
            ).single()
        }
        return SeekerWalletManager.extractDetachedSignature(messageBytes, signedPayload)
    }

    override suspend fun signIn(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        payload: SeekerSignInPayload,
    ): SeekerSignInResult {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA sign-in" }
        return executeWithStaleMwaRetry(cluster = cluster, clearCacheBeforeRetry = true) {
            clientFor(cluster).signIn(
                host = activity,
                payload = payload,
            )
        }
    }

    companion object {
        const val DAPP_IDENTITY_NAME = "Gatolana"
        const val DEFAULT_DAPP_IDENTITY_URI = "https://gatolana-worker.hiehie3829.workers.dev"
        const val DAPP_IDENTITY_ICON_RELATIVE_URI = "/favicon.png"
        const val AUTH_CACHE_DEVNET = "gatolana_mwa_auth_devnet"
        const val AUTH_CACHE_MAINNET = "gatolana_mwa_auth_mainnet"
        private const val FORCE_PICKER_SENTINEL_URI = "gatolana-wallet-picker://choose"

        /**
         * Builds the verified MWA dApp identity matching `/.well-known/assetlinks.json`:
         * - Exact origin URI with no trailing slash or path
         * - Relative icon path `/favicon.png` starting with `/`
         */
        fun buildDappIdentity(identityUri: String = BuildConfig.DAPP_IDENTITY_URI): DappIdentity {
            val normalizedOrigin = normalizeOriginUri(identityUri)
            return DappIdentity(
                name = DAPP_IDENTITY_NAME,
                uri = normalizedOrigin,
                icon = DAPP_IDENTITY_ICON_RELATIVE_URI,
            )
        }

        fun normalizeOriginUri(rawUri: String?): String {
            val candidate = rawUri?.trim().orEmpty().trimEnd('/')
            if (candidate.isEmpty()) return DEFAULT_DAPP_IDENTITY_URI
            val parsed = runCatching { URI(candidate) }.getOrNull()
            val scheme = parsed?.scheme?.takeIf { it.equals("https", ignoreCase = true) || it.equals("http", ignoreCase = true) }
            val host = parsed?.host?.takeIf { it.isNotBlank() }
            return if (scheme != null && host != null) {
                val portPart = if (parsed.port != -1) ":${parsed.port}" else ""
                "${scheme.lowercase()}://$host$portPart"
            } else {
                candidate
            }
        }
    }
}

/**
 * Manages wallet-agnostic MWA 2.0 sessions across any installed `solana-wallet://` handler,
 * tracks capabilities and active cluster, supports `switchWallet(...)` with full auth-cache reset,
 * enforces [IndependentVerificationGate] before every signature (Squads proposals, direct SOL/SPL/
 * Token-2022 transfers, and arbitrary reviewed wire transactions), and tracks [SubmissionState].
 */
class SeekerWalletManager(
    private val bridge: WalletAdapterBridge,
    private val rpcClient: SolanaRpcClient,
    private val proxyApiClient: ProxyApiClient,
    private val verificationGate: IndependentVerificationGate = IndependentVerificationGate(rpcClient),
    val dialogs: SeekerConnectDialogState = SeekerConnectDialogState(),
    private val confirmationMaxAttempts: Int = 20,
    private val confirmationPollDelayMs: Long = 1_500L,
    private val walletRegistry: WalletRegistry? = null,
) {
    constructor(
        application: Application,
        rpcClient: SolanaRpcClient,
        proxyApiClient: ProxyApiClient,
        dialogs: SeekerConnectDialogState = SeekerConnectDialogState(),
    ) : this(
        bridge = SeekerConnectWalletBridge(
            application = application,
            dialogs = dialogs,
            walletRegistry = WalletRegistry(application),
        ),
        rpcClient = rpcClient,
        proxyApiClient = proxyApiClient,
        verificationGate = IndependentVerificationGate(rpcClient),
        dialogs = dialogs,
        walletRegistry = WalletRegistry(application),
    )

    private val _walletState = MutableStateFlow(
        WalletSessionState(
            activeCluster = SolanaCluster.DEVNET,
            walletAvailability = runCatching { bridge.walletAvailability(SolanaCluster.DEVNET) }
                .getOrDefault(WalletAvailability.NONE),
            detectedWallets = queryDetectedWallets(),
        ),
    )
    val walletState: StateFlow<WalletSessionState> = _walletState.asStateFlow()

    private val _submissionState = MutableStateFlow(SubmissionState.IDLE)
    val submissionState: StateFlow<SubmissionState> = _submissionState.asStateFlow()

    fun refreshDetectedWallets(): List<DetectedWalletInfo> {
        val detected = queryDetectedWallets()
        _walletState.update { current ->
            val updatedName = if (current.isConnected) {
                WalletRegistry.resolveWalletDisplayName(
                    walletUriBase = current.walletUriBase,
                    accountLabel = current.accountLabel,
                    detectedWallets = detected,
                ) ?: current.walletName
            } else {
                current.walletName
            }
            current.copy(
                detectedWallets = detected,
                walletName = updatedName,
            )
        }
        return detected
    }

    suspend fun restoreSession(cluster: SolanaCluster = _walletState.value.activeCluster) {
        val availability = runCatching { bridge.walletAvailability(cluster) }
            .getOrDefault(WalletAvailability.NONE)
        val restored = runCatching { bridge.restore(cluster) }.getOrNull()
        applyAuthorization(cluster, restored, availability)
    }

    suspend fun switchCluster(cluster: SolanaCluster) {
        _submissionState.value = SubmissionState.IDLE
        restoreSession(cluster)
    }

    suspend fun connect(
        host: ComponentActivity?,
        cluster: SolanaCluster = _walletState.value.activeCluster,
    ): Boolean {
        _walletState.update {
            it.copy(
                isConnecting = true,
                lastError = null,
                activeCluster = cluster,
                detectedWallets = queryDetectedWallets(),
            )
        }
        return try {
            val auth = bridge.connect(host, cluster)
            val availability = runCatching { bridge.walletAvailability(cluster) }
                .getOrDefault(WalletAvailability.OTHER)
            applyAuthorization(cluster, auth, availability)
            true
        } catch (e: SeekerConnectException) {
            val errMsg = formatSeekerError(e)
            _walletState.update { it.copy(isConnecting = false, lastError = errMsg) }
            false
        } catch (e: Exception) {
            _walletState.update {
                it.copy(isConnecting = false, lastError = e.message ?: "Wallet connection failed")
            }
            false
        }
    }

    /**
     * Disconnects the active wallet session, clears cached MWA auth tokens across the
     * authorization store, and launches the MWA wallet picker so the user can choose
     * any installed `solana-wallet://` wallet.
     */
    suspend fun switchWallet(
        host: ComponentActivity?,
        cluster: SolanaCluster = _walletState.value.activeCluster,
    ): Boolean {
        val previousCluster = _walletState.value.activeCluster
        _submissionState.value = SubmissionState.IDLE
        runCatching { bridge.clearAuthorizationCache(previousCluster) }
        if (cluster != previousCluster) {
            runCatching { bridge.clearAuthorizationCache(cluster) }
        }
        val detected = queryDetectedWallets()
        _walletState.update {
            it.copy(
                activeCluster = cluster,
                connectedAddress = null,
                accountLabel = null,
                walletName = null,
                walletUriBase = null,
                capabilities = WalletCapabilities(
                    supportsLegacy = true,
                    supportsV0 = true,
                    supportsSignAndSend = true,
                    activeCluster = cluster,
                ),
                supportsSignAndSendTransactions = true,
                detectedWallets = detected,
                isConnecting = true,
                lastError = null,
            )
        }
        return try {
            val auth = bridge.connectWithPicker(host, cluster)
            val availability = runCatching { bridge.walletAvailability(cluster) }
                .getOrDefault(WalletAvailability.OTHER)
            applyAuthorization(cluster, auth, availability)
            true
        } catch (e: SeekerConnectException) {
            val errMsg = formatSeekerError(e)
            _walletState.update { it.copy(isConnecting = false, lastError = errMsg) }
            false
        } catch (e: Exception) {
            _walletState.update {
                it.copy(isConnecting = false, lastError = e.message ?: "Wallet switch failed")
            }
            false
        }
    }

    suspend fun disconnect() {
        val cluster = _walletState.value.activeCluster
        runCatching { bridge.clearAuthorizationCache(cluster) }
        _submissionState.value = SubmissionState.IDLE
        _walletState.update {
            it.copy(
                connectedAddress = null,
                accountLabel = null,
                walletName = null,
                walletUriBase = null,
                capabilities = WalletCapabilities(
                    supportsLegacy = true,
                    supportsV0 = true,
                    supportsSignAndSend = true,
                    activeCluster = cluster,
                ),
                supportsSignAndSendTransactions = true,
                detectedWallets = queryDetectedWallets(),
                isConnecting = false,
                lastError = null,
            )
        }
    }

    fun resetSubmissionState() {
        _submissionState.value = SubmissionState.IDLE
    }

    /**
     * Submits a Squads v4 proposal decision (APPROVE, REJECT, CANCEL, EXECUTE).
     *
     * Rules enforced:
     * 1. Combine APPROVE + EXECUTE ONLY if threshold is met with this vote, timelock == 0,
     *    canExecute == true, proposal is not stale, and serialized tx <= 1,232 bytes.
     *    Otherwise execute explicitly as 2 steps (Approve locally first, then Execute separately).
     * 2. Prefer local Kotlin construction for single-step APPROVE / REJECT / CANCEL.
     * 3. Run IndependentVerificationGate against live on-chain RPC state + decoded wire bytes
     *    before MWA is ever invoked; refuse signing on any discrepancy.
     */
    suspend fun submitSquadsProposalDecision(
        host: ComponentActivity?,
        reviewedModel: NormalizedReviewModel,
        action: VoteAction,
        allowCombinedExecute: Boolean = true,
        workerReviewToCrossCheck: NormalizedReviewModel? = null,
    ): SigningOutcome {
        val memberWallet = _walletState.value.connectedAddress
        if (memberWallet.isNullOrBlank()) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Connect an MWA wallet before signing.",
            )
        }

        val cluster = reviewedModel.cluster
        val txIndex = reviewedModel.transactionIndex.toULongOrNull()
        if (txIndex == null) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Invalid proposal transaction index: ${reviewedModel.transactionIndex}",
            )
        }

        val wantsCombinedExecute = action == VoteAction.APPROVE &&
            allowCombinedExecute &&
            IndependentVerificationGate.shouldCombineApproveAndExecute(reviewedModel.lifecycle)

        var effectiveCombinedExecute = false
        var requiresSecondStepExecute = false

        val unsignedTxBytes: ByteArray = try {
            when {
                wantsCombinedExecute -> {
                    val built = proxyApiClient.buildVoteTransaction(
                        BuildVoteRequest(
                            multisigPda = reviewedModel.multisigPda,
                            transactionIndex = reviewedModel.transactionIndex,
                            memberWallet = memberWallet,
                            action = VoteAction.APPROVE,
                            includeExecute = true,
                            cluster = cluster,
                        ),
                    )
                    when (built) {
                        is ApiResult.Success -> {
                            val raw = Base64.getDecoder().decode(built.data.unsignedTransactionBase64)
                            if (built.data.includesExecute &&
                                raw.size <= LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES &&
                                built.data.serializedByteLength <= LocalSolanaPrimitives.MAX_SOLANA_TX_BYTES
                            ) {
                                effectiveCombinedExecute = true
                                raw
                            } else {
                                requiresSecondStepExecute = true
                                buildLocalVoteTx(cluster, reviewedModel.multisigPda, txIndex, memberWallet, VoteAction.APPROVE)
                            }
                        }
                        is ApiResult.Failure -> {
                            requiresSecondStepExecute = true
                            buildLocalVoteTx(cluster, reviewedModel.multisigPda, txIndex, memberWallet, VoteAction.APPROVE)
                        }
                    }
                }

                action == VoteAction.EXECUTE -> {
                    val built = proxyApiClient.buildVoteTransaction(
                        BuildVoteRequest(
                            multisigPda = reviewedModel.multisigPda,
                            transactionIndex = reviewedModel.transactionIndex,
                            memberWallet = memberWallet,
                            action = VoteAction.EXECUTE,
                            includeExecute = true,
                            cluster = cluster,
                        ),
                    )
                    when (built) {
                        is ApiResult.Success -> Base64.getDecoder().decode(built.data.unsignedTransactionBase64)
                        is ApiResult.Failure -> {
                            _submissionState.value = SubmissionState.FAILED
                            return SigningOutcome(
                                submissionState = SubmissionState.FAILED,
                                message = "Could not build vaultTransactionExecute: ${built.error.message}",
                            )
                        }
                    }
                }

                else -> {
                    if (action == VoteAction.APPROVE &&
                        reviewedModel.lifecycle.memberPermissions.canExecute &&
                        (reviewedModel.lifecycle.approvalsCount + 1) >= reviewedModel.lifecycle.threshold
                    ) {
                        requiresSecondStepExecute = true
                    }
                    buildLocalVoteTx(cluster, reviewedModel.multisigPda, txIndex, memberWallet, action)
                }
            }
        } catch (e: Exception) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Failed to prepare unsigned transaction: ${e.message ?: "unknown error"}",
            )
        }

        val gateResult = verificationGate.verifyBeforeSigning(
            cluster = cluster,
            reviewedModel = reviewedModel,
            memberWallet = memberWallet,
            requestedAction = action,
            expectExecuteIncluded = effectiveCombinedExecute,
            unsignedTxBytes = unsignedTxBytes,
            workerReviewToCrossCheck = workerReviewToCrossCheck,
        )
        if (gateResult is VerificationGateResult.Refused) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Signing refused by local verification gate:\n${gateResult.summaryMessage()}",
                discrepancies = gateResult.discrepancies,
            )
        }

        val verified = gateResult as VerificationGateResult.Verified
        val versionFailure = checkTransactionVersionSupport(verified.decodedWireTx.isVersionedV0)
        if (versionFailure != null) {
            _submissionState.value = SubmissionState.FAILED
            return versionFailure
        }

        return signBroadcastAndConfirm(
            host = host,
            cluster = cluster,
            unsignedTxBytes = unsignedTxBytes,
            combinedApproveAndExecute = effectiveCombinedExecute,
            requiresSecondStepExecute = requiresSecondStepExecute,
        )
    }

    /**
     * Builds, independently verifies, signs, broadcasts, and confirms a direct non-Squads
     * SOL, SPL Token, or Token-2022 transfer on either Devnet or Mainnet.
     */
    suspend fun buildAndSignDirectTransfer(
        host: ComponentActivity?,
        draft: DirectTransferDraft,
        reviewedModel: NormalizedReviewModel? = null,
    ): SigningOutcome = buildAndSignDirectTransfer(
        host = host,
        recipientAddress = draft.toAddress,
        amountUi = draft.amount,
        cluster = draft.cluster,
        mintAddress = draft.mint,
        memo = draft.memo,
        reviewedModel = reviewedModel,
    )

    /**
     * Builds, independently verifies via [IndependentVerificationGate], and signs a direct
     * SOL, SPL Token, or Token-2022 transfer transaction on Devnet or Mainnet.
     */
    suspend fun buildAndSignDirectTransfer(
        host: ComponentActivity?,
        recipientAddress: String,
        amountUi: String,
        cluster: SolanaCluster = _walletState.value.activeCluster,
        mintAddress: String? = null,
        memo: String? = null,
        reviewedModel: NormalizedReviewModel? = null,
    ): SigningOutcome {
        val fromWallet = _walletState.value.connectedAddress
        if (fromWallet.isNullOrBlank()) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Connect an MWA wallet before sending a transfer.",
            )
        }

        val cleanRecipient = recipientAddress.trim()
        if (runCatching { LocalSolanaPrimitives.decodePubkey32(cleanRecipient) }.isFailure) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Invalid recipient Solana address.",
            )
        }

        val cleanMint = mintAddress?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("SOL", ignoreCase = true)
        }
        val isNativeSol = cleanMint == null || cleanMint == LocalSolanaPrimitives.WRAPPED_SOL_MINT
        if (!isNativeSol && runCatching { LocalSolanaPrimitives.decodePubkey32(cleanMint) }.isFailure) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Invalid token mint address.",
            )
        }

        val cleanMemo = memo?.trim()?.takeIf { it.isNotEmpty() }

        var expectedDecimals = 9
        var expectedTokenProgram = LocalSolanaPrimitives.SYSTEM_PROGRAM_ID
        val expectedRawAmount: ULong

        val unsignedTxBytes: ByteArray = try {
            val blockhash = rpcClient.getLatestBlockhash(cluster).blockhash
            if (isNativeSol) {
                expectedRawAmount = parseUiAmountToRawUnits(amountUi, decimals = 9)
                require(expectedRawAmount <= Long.MAX_VALUE.toULong()) {
                    "SOL lamports amount exceeds signed 64-bit range."
                }
                val instructions = ArrayList<LocalSolanaPrimitives.InstructionSpec>()
                instructions.add(
                    buildSystemTransferInstruction(
                        fromWallet = fromWallet,
                        toWallet = cleanRecipient,
                        lamports = expectedRawAmount.toLong(),
                    ),
                )
                if (cleanMemo != null) {
                    instructions.add(buildMemoInstruction(fromWallet, cleanMemo))
                }
                LocalSolanaPrimitives.compileUnsignedLegacyTransaction(
                    feePayer = fromWallet,
                    recentBlockhash = blockhash,
                    instructions = instructions,
                )
            } else {
                val mintInfo = rpcClient.getAccountInfo(cluster, cleanMint)
                    ?: throw IllegalStateException("Token mint $cleanMint was not found on $cluster.")
                val tokenProgramId = when (mintInfo.owner) {
                    LocalSolanaPrimitives.SPL_TOKEN_PROGRAM_ID,
                    LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID -> mintInfo.owner
                    else -> throw IllegalStateException(
                        "Account $cleanMint is owned by ${mintInfo.owner}, not SPL Token or Token-2022.",
                    )
                }
                val decodedMint = LocalSolanaPrimitives.decodeTokenMint(mintInfo.data)
                if (decodedMint.nonTransferable) {
                    throw IllegalStateException("This Token-2022 mint is non-transferable.")
                }

                expectedDecimals = decodedMint.decimals
                expectedTokenProgram = tokenProgramId
                expectedRawAmount = parseUiAmountToRawUnits(amountUi, decimals = decodedMint.decimals)

                val senderAta = IndependentVerificationGate.deriveAssociatedTokenAddress(
                    owner = fromWallet,
                    mint = cleanMint,
                    tokenProgramId = tokenProgramId,
                )
                val recipientAta = IndependentVerificationGate.deriveAssociatedTokenAddress(
                    owner = cleanRecipient,
                    mint = cleanMint,
                    tokenProgramId = tokenProgramId,
                )

                val recipientAtaInfo = runCatching { rpcClient.getAccountInfo(cluster, recipientAta) }.getOrNull()
                val instructions = ArrayList<LocalSolanaPrimitives.InstructionSpec>()
                if (recipientAtaInfo == null) {
                    instructions.add(
                        buildCreateAtaIdempotentInstruction(
                            payer = fromWallet,
                            associatedTokenAddress = recipientAta,
                            owner = cleanRecipient,
                            mint = cleanMint,
                            tokenProgramId = tokenProgramId,
                        ),
                    )
                }

                val transferFeeBps = decodedMint.transferFeeBps
                val hasActiveTransferFee = tokenProgramId == LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID &&
                    transferFeeBps != null &&
                    transferFeeBps > 0
                if (hasActiveTransferFee) {
                    val expectedFee = IndependentVerificationGate.calculateTransferFee(
                        rawAmount = expectedRawAmount,
                        feeBps = transferFeeBps,
                        maximumFeeRaw = decodedMint.transferFeeMaximumRaw ?: ULong.MAX_VALUE,
                    )
                    instructions.add(
                        buildTransferCheckedWithFeeInstruction(
                            sourceAta = senderAta,
                            mint = cleanMint,
                            destinationAta = recipientAta,
                            authority = fromWallet,
                            rawAmount = expectedRawAmount,
                            decimals = decodedMint.decimals,
                            feeRaw = expectedFee,
                        ),
                    )
                } else {
                    instructions.add(
                        buildTransferCheckedInstruction(
                            tokenProgramId = tokenProgramId,
                            sourceAta = senderAta,
                            mint = cleanMint,
                            destinationAta = recipientAta,
                            authority = fromWallet,
                            rawAmount = expectedRawAmount,
                            decimals = decodedMint.decimals,
                        ),
                    )
                }

                if (cleanMemo != null) {
                    instructions.add(buildMemoInstruction(fromWallet, cleanMemo))
                }

                LocalSolanaPrimitives.compileUnsignedLegacyTransaction(
                    feePayer = fromWallet,
                    recentBlockhash = blockhash,
                    instructions = instructions,
                )
            }
        } catch (e: Exception) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Failed to prepare transfer transaction: ${e.message ?: "unknown error"}",
            )
        }

        val gateResult = verificationGate.verifyDirectTransferBeforeSigning(
            cluster = cluster,
            fromWallet = fromWallet,
            recipientAddress = cleanRecipient,
            expectedRawAmount = expectedRawAmount,
            unsignedTxBytes = unsignedTxBytes,
            mintAddress = if (isNativeSol) null else cleanMint,
            expectedDecimals = expectedDecimals,
            expectedTokenProgramId = expectedTokenProgram,
            expectedMemo = cleanMemo,
            reviewedModel = reviewedModel,
        )
        if (gateResult is VerificationGateResult.Refused) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Signing refused by local verification gate:\n${gateResult.summaryMessage()}",
                discrepancies = gateResult.discrepancies,
            )
        }

        val verified = gateResult as VerificationGateResult.Verified
        val versionFailure = checkTransactionVersionSupport(verified.decodedWireTx.isVersionedV0)
        if (versionFailure != null) {
            _submissionState.value = SubmissionState.FAILED
            return versionFailure
        }

        return signBroadcastAndConfirm(
            host = host,
            cluster = cluster,
            unsignedTxBytes = unsignedTxBytes,
            combinedApproveAndExecute = false,
            requiresSecondStepExecute = false,
        )
    }

    /**
     * Verifies and signs an arbitrary serialized unsigned transaction (Legacy or Versioned v0,
     * e.g. from `gatolana://review-tx`) enforcing [IndependentVerificationGate] against
     * [reviewedModel] BEFORE MWA is invoked.
     */
    suspend fun signReviewedRawTransaction(
        host: ComponentActivity?,
        unsignedTxBase64: String,
        reviewedModel: NormalizedReviewModel,
        cluster: SolanaCluster = reviewedModel.cluster,
    ): SigningOutcome {
        val rawBytes = decodeBase64Flexible(unsignedTxBase64)
        if (rawBytes == null || rawBytes.isEmpty()) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Invalid base64 unsigned transaction payload.",
            )
        }
        return signReviewedRawTransaction(
            host = host,
            unsignedTxBytes = rawBytes,
            reviewedModel = reviewedModel,
            cluster = cluster,
        )
    }

    /**
     * Verifies and signs arbitrary serialized unsigned transaction bytes (Legacy or Versioned v0)
     * against [reviewedModel] via [IndependentVerificationGate] BEFORE passing to MWA.
     */
    suspend fun signReviewedRawTransaction(
        host: ComponentActivity?,
        unsignedTxBytes: ByteArray,
        reviewedModel: NormalizedReviewModel,
        cluster: SolanaCluster = reviewedModel.cluster,
    ): SigningOutcome {
        val signerWallet = _walletState.value.connectedAddress
        if (signerWallet.isNullOrBlank()) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Connect an MWA wallet before signing.",
            )
        }

        val gateResult = verificationGate.verifyRawTransactionBeforeSigning(
            cluster = cluster,
            reviewedModel = reviewedModel,
            signerWallet = signerWallet,
            unsignedTxBytes = unsignedTxBytes,
        )
        if (gateResult is VerificationGateResult.Refused) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Signing refused by local verification gate:\n${gateResult.summaryMessage()}",
                discrepancies = gateResult.discrepancies,
            )
        }

        val verified = gateResult as VerificationGateResult.Verified
        val versionFailure = checkTransactionVersionSupport(verified.decodedWireTx.isVersionedV0)
        if (versionFailure != null) {
            _submissionState.value = SubmissionState.FAILED
            return versionFailure
        }

        return signBroadcastAndConfirm(
            host = host,
            cluster = cluster,
            unsignedTxBytes = unsignedTxBytes,
            combinedApproveAndExecute = false,
            requiresSecondStepExecute = false,
        )
    }

    /**
     * Backward-compatible Devnet SOL transfer entry point retained for existing callers.
     */
    suspend fun submitDevnetTransfer(
        host: ComponentActivity?,
        recipientAddress: String,
        lamports: Long,
    ): SigningOutcome {
        val fromWallet = _walletState.value.connectedAddress
        if (fromWallet.isNullOrBlank()) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Connect an MWA wallet before sending a Devnet transfer.",
            )
        }
        val cluster = SolanaCluster.DEVNET
        val unsignedTxBytes = try {
            val blockhash = rpcClient.getLatestBlockhash(cluster).blockhash
            LocalSolanaPrimitives.buildSystemTransferTransaction(
                fromWallet = fromWallet,
                toWallet = recipientAddress,
                lamports = lamports,
                recentBlockhash = blockhash,
            )
        } catch (e: Exception) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Failed to prepare Devnet transfer: ${e.message}",
            )
        }

        val discrepancies = verificationGate.verifyDevnetTransferBeforeSigning(
            cluster = cluster,
            fromWallet = fromWallet,
            toWallet = recipientAddress,
            expectedLamports = lamports,
            unsignedTxBytes = unsignedTxBytes,
        )
        if (discrepancies.isNotEmpty()) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = discrepancies.joinToString("\n") { "[${it.code}] ${it.message}" },
                discrepancies = discrepancies,
            )
        }

        return signBroadcastAndConfirm(
            host = host,
            cluster = cluster,
            unsignedTxBytes = unsignedTxBytes,
            combinedApproveAndExecute = false,
            requiresSecondStepExecute = false,
        )
    }

    /**
     * Signs an arbitrary off-chain message via MWA 2.0 `sign_messages` and normalizes
     * the returned signed payload into a 64-byte detached Ed25519 signature.
     */
    suspend fun signMessage(
        host: ComponentActivity?,
        messageBytes: ByteArray,
        cluster: SolanaCluster = _walletState.value.activeCluster,
    ): MessageSignOutcome {
        val signerAddress = _walletState.value.connectedAddress
        if (signerAddress.isNullOrBlank()) {
            return MessageSignOutcome(
                succeeded = false,
                message = "Connect an MWA wallet before signing a message.",
            )
        }
        if (messageBytes.isEmpty()) {
            return MessageSignOutcome(
                succeeded = false,
                message = "Message payload cannot be empty.",
            )
        }
        return try {
            val rawSignature = bridge.signMessage(
                host = host,
                cluster = cluster,
                address = signerAddress,
                messageBytes = messageBytes,
            )
            val detached = extractDetachedSignature(messageBytes, rawSignature)
            val signatureBase58 = Base58.encodeToString(detached)
            MessageSignOutcome(
                succeeded = true,
                signatureBytes = detached,
                signatureBase58 = signatureBase58,
                signerAddress = signerAddress,
                message = "Message signed by $signerAddress.",
            )
        } catch (e: SeekerConnectException) {
            val cancelled = isUserCancellation(e.code)
            MessageSignOutcome(
                succeeded = false,
                cancelled = cancelled,
                message = if (cancelled) "Message signing was cancelled in the wallet." else formatSeekerError(e),
            )
        } catch (e: Exception) {
            MessageSignOutcome(
                succeeded = false,
                message = e.message ?: "Message signing failed.",
            )
        }
    }

    /**
     * Performs Sign-In With Solana (SIWS) via MWA 2.0 `signIn` and updates the active wallet
     * session state when successful.
     */
    suspend fun signIn(
        host: ComponentActivity?,
        payload: SeekerSignInPayload,
        cluster: SolanaCluster = _walletState.value.activeCluster,
    ): SignInOutcome {
        return try {
            val result = bridge.signIn(
                host = host,
                cluster = cluster,
                payload = payload,
            )
            runCatching { restoreSession(cluster) }
            if (_walletState.value.connectedAddress.isNullOrBlank() && result.address.isNotBlank()) {
                val detected = queryDetectedWallets()
                _walletState.update {
                    it.copy(
                        activeCluster = cluster,
                        connectedAddress = result.address,
                        detectedWallets = detected,
                        isConnecting = false,
                        lastError = null,
                    )
                }
            }
            val detached = extractDetachedSignature(result.signedMessage, result.signature)
            SignInOutcome(
                succeeded = true,
                address = result.address,
                publicKeyBytes = result.publicKey,
                signedMessageBytes = result.signedMessage,
                signatureBytes = detached,
                signatureBase58 = Base58.encodeToString(detached),
                message = "Signed in with Solana account ${result.address}.",
            )
        } catch (e: SeekerConnectException) {
            val cancelled = isUserCancellation(e.code)
            SignInOutcome(
                succeeded = false,
                cancelled = cancelled,
                message = if (cancelled) "Sign-in was cancelled in the wallet." else formatSeekerError(e),
            )
        } catch (e: Exception) {
            SignInOutcome(
                succeeded = false,
                message = e.message ?: "Sign-in with Solana failed.",
            )
        }
    }

    /**
     * Signs a single reviewed browser transaction via MWA 2.0 without broadcasting.
     */
    suspend fun signBrowserTransaction(
        host: ComponentActivity?,
        unsignedTxBytes: ByteArray,
        cluster: SolanaCluster = _walletState.value.activeCluster,
    ): SignedTransactionsOutcome = signBrowserTransactions(
        host = host,
        unsignedTxs = listOf(unsignedTxBytes),
        cluster = cluster,
    )

    /**
     * Signs a batch of reviewed browser transactions via MWA 2.0 without broadcasting.
     */
    suspend fun signBrowserTransactions(
        host: ComponentActivity?,
        unsignedTxs: List<ByteArray>,
        cluster: SolanaCluster = _walletState.value.activeCluster,
    ): SignedTransactionsOutcome {
        val signerAddress = _walletState.value.connectedAddress
        if (signerAddress.isNullOrBlank()) {
            return SignedTransactionsOutcome(
                succeeded = false,
                message = "Connect an MWA wallet before signing transactions.",
            )
        }
        if (unsignedTxs.isEmpty() || unsignedTxs.any { it.isEmpty() }) {
            return SignedTransactionsOutcome(
                succeeded = false,
                message = "Transaction payload cannot be empty.",
            )
        }
        return try {
            val signed = if (unsignedTxs.size == 1) {
                listOf(bridge.signTransaction(host, cluster, unsignedTxs.first()))
            } else {
                bridge.signTransactions(host, cluster, unsignedTxs)
            }
            SignedTransactionsOutcome(
                succeeded = true,
                signedTransactions = signed,
                message = "Signed ${signed.size} transaction(s).",
            )
        } catch (e: SeekerConnectException) {
            val cancelled = isUserCancellation(e.code)
            SignedTransactionsOutcome(
                succeeded = false,
                cancelled = cancelled,
                message = if (cancelled) "Signing was cancelled in the wallet." else formatSeekerError(e),
            )
        } catch (e: Exception) {
            SignedTransactionsOutcome(
                succeeded = false,
                message = e.message ?: "Transaction signing failed.",
            )
        }
    }

    /**
     * Signs, broadcasts, and confirms a reviewed browser transaction via MWA 2.0.
     */
    suspend fun signAndSendBrowserTransaction(
        host: ComponentActivity?,
        unsignedTxBytes: ByteArray,
        cluster: SolanaCluster = _walletState.value.activeCluster,
    ): SigningOutcome {
        val signerAddress = _walletState.value.connectedAddress
        if (signerAddress.isNullOrBlank()) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Connect an MWA wallet before sending a transaction.",
            )
        }
        if (unsignedTxBytes.isEmpty()) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = "Transaction payload cannot be empty.",
            )
        }
        return signBroadcastAndConfirm(
            host = host,
            cluster = cluster,
            unsignedTxBytes = unsignedTxBytes,
            combinedApproveAndExecute = false,
            requiresSecondStepExecute = false,
        )
    }

    private fun checkTransactionVersionSupport(isVersionedV0: Boolean): SigningOutcome? {
        val caps = _walletState.value.capabilities
        if (!caps.supportsTransactionVersion(isVersionedV0)) {
            val label = if (isVersionedV0) "Versioned v0" else "Legacy"
            val discrepancy = VerificationDiscrepancy(
                code = "UNSUPPORTED_TX_VERSION",
                message = "Connected wallet does not advertise support for $label transactions.",
            )
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = discrepancy.message,
                discrepancies = listOf(discrepancy),
            )
        }
        return null
    }

    private suspend fun buildLocalVoteTx(
        cluster: SolanaCluster,
        multisigPda: String,
        transactionIndex: ULong,
        memberWallet: String,
        action: VoteAction,
    ): ByteArray {
        val proposalPda = LocalSolanaPrimitives.deriveProposalPda(multisigPda, transactionIndex).first
        val discriminator = when (action) {
            VoteAction.APPROVE -> LocalSolanaPrimitives.IX_PROPOSAL_APPROVE_DISC
            VoteAction.REJECT -> LocalSolanaPrimitives.IX_PROPOSAL_REJECT_DISC
            VoteAction.CANCEL -> LocalSolanaPrimitives.IX_PROPOSAL_CANCEL_DISC
            VoteAction.EXECUTE -> throw IllegalArgumentException("EXECUTE cannot use local vote builder")
        }
        val blockhash = rpcClient.getLatestBlockhash(cluster).blockhash
        return LocalSolanaPrimitives.buildLocalSquadsVoteTransaction(
            multisigPda = multisigPda,
            proposalPda = proposalPda,
            memberWallet = memberWallet,
            discriminator = discriminator,
            recentBlockhash = blockhash,
        )
    }

    private suspend fun signBroadcastAndConfirm(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        unsignedTxBytes: ByteArray,
        combinedApproveAndExecute: Boolean,
        requiresSecondStepExecute: Boolean,
    ): SigningOutcome {
        _submissionState.value = SubmissionState.AWAITING_WALLET

        val useSignAndSend = _walletState.value.capabilities.supportsSignAndSend &&
            _walletState.value.supportsSignAndSendTransactions

        val signatureBase58: String = try {
            if (useSignAndSend) {
                val sigBytes = bridge.signAndSendTransaction(host, cluster, unsignedTxBytes)
                Base58.encodeToString(sigBytes)
            } else {
                val signedTx = bridge.signTransaction(host, cluster, unsignedTxBytes)
                val base64Signed = Base64.getEncoder().encodeToString(signedTx)
                rpcClient.sendTransaction(cluster, base64Signed)
            }
        } catch (e: SeekerConnectException) {
            if (isUserCancellation(e.code)) {
                _submissionState.value = SubmissionState.USER_CANCELLED
                return SigningOutcome(
                    submissionState = SubmissionState.USER_CANCELLED,
                    message = "Signing was cancelled in the wallet.",
                )
            }
            // Fallback to signTransaction + local RPC broadcast if wallet rejected signAndSendTransactions
            if (useSignAndSend && e.code == SeekerConnectException.Code.WALLET_ERROR) {
                try {
                    val signedTx = bridge.signTransaction(host, cluster, unsignedTxBytes)
                    val base64Signed = Base64.getEncoder().encodeToString(signedTx)
                    rpcClient.sendTransaction(cluster, base64Signed)
                } catch (fallbackErr: SeekerConnectException) {
                    val cancelled = isUserCancellation(fallbackErr.code)
                    val nextState = if (cancelled) SubmissionState.USER_CANCELLED else SubmissionState.FAILED
                    _submissionState.value = nextState
                    return SigningOutcome(
                        submissionState = nextState,
                        message = if (cancelled) "Signing was cancelled in the wallet." else formatSeekerError(fallbackErr),
                    )
                } catch (fallbackErr: Exception) {
                    _submissionState.value = SubmissionState.FAILED
                    return SigningOutcome(
                        submissionState = SubmissionState.FAILED,
                        message = fallbackErr.message ?: "Failed to broadcast signed transaction",
                    )
                }
            } else {
                _submissionState.value = SubmissionState.FAILED
                return SigningOutcome(
                    submissionState = SubmissionState.FAILED,
                    message = formatSeekerError(e),
                )
            }
        } catch (e: Exception) {
            _submissionState.value = SubmissionState.FAILED
            return SigningOutcome(
                submissionState = SubmissionState.FAILED,
                message = e.message ?: "Transaction submission failed",
            )
        }

        _submissionState.value = SubmissionState.SUBMITTED

        return when (
            val outcome = rpcClient.pollConfirmation(
                cluster = cluster,
                signature = signatureBase58,
                maxAttempts = confirmationMaxAttempts,
                pollDelayMs = confirmationPollDelayMs,
            )
        ) {
            is ConfirmationOutcome.Confirmed -> {
                _submissionState.value = SubmissionState.CONFIRMED
                val detail = when {
                    combinedApproveAndExecute -> "Approved and executed on-chain (slot ${outcome.slot ?: "?"})."
                    requiresSecondStepExecute -> "Vote confirmed on-chain. Proceed to Step 2 (Execute) when ready."
                    else -> "Confirmed on-chain (${outcome.confirmationStatus}, slot ${outcome.slot ?: "?"})."
                }
                SigningOutcome(
                    submissionState = SubmissionState.CONFIRMED,
                    signature = outcome.signature,
                    combinedApproveAndExecute = combinedApproveAndExecute,
                    requiresSecondStepExecute = requiresSecondStepExecute,
                    confirmedSlot = outcome.slot,
                    message = detail,
                )
            }

            is ConfirmationOutcome.FailedOnChain -> {
                _submissionState.value = SubmissionState.FAILED
                SigningOutcome(
                    submissionState = SubmissionState.FAILED,
                    signature = outcome.signature,
                    combinedApproveAndExecute = combinedApproveAndExecute,
                    requiresSecondStepExecute = false,
                    message = "Transaction failed on-chain: ${outcome.errorJson}",
                )
            }

            is ConfirmationOutcome.Unknown -> {
                _submissionState.value = SubmissionState.CONFIRMATION_UNKNOWN
                SigningOutcome(
                    submissionState = SubmissionState.CONFIRMATION_UNKNOWN,
                    signature = outcome.signature,
                    combinedApproveAndExecute = combinedApproveAndExecute,
                    requiresSecondStepExecute = requiresSecondStepExecute,
                    message = outcome.reason,
                )
            }
        }
    }

    private fun queryDetectedWallets(): List<DetectedWalletInfo> =
        runCatching {
            walletRegistry?.detectInstalledWallets() ?: bridge.detectedWallets()
        }.getOrDefault(emptyList())

    private fun applyAuthorization(
        cluster: SolanaCluster,
        auth: StoredAuthorization?,
        availability: WalletAvailability,
    ) {
        val account = auth?.accounts?.firstOrNull()
        val detected = queryDetectedWallets()
        val capabilities = WalletRegistry.detectCapabilities(
            capabilities = auth?.capabilities,
            activeCluster = cluster,
        )
        val resolvedName = if (auth != null) {
            WalletRegistry.resolveWalletDisplayName(
                walletUriBase = auth.walletUriBase,
                accountLabel = account?.label,
                detectedWallets = detected,
            )
        } else {
            null
        }
        _walletState.update {
            it.copy(
                activeCluster = cluster,
                connectedAddress = account?.address,
                accountLabel = account?.label,
                walletName = resolvedName,
                walletUriBase = auth?.walletUriBase,
                walletAvailability = availability,
                supportsSignAndSendTransactions = capabilities.supportsSignAndSend,
                capabilities = capabilities,
                detectedWallets = detected,
                isConnecting = false,
                lastError = null,
            )
        }
    }

    private fun isUserCancellation(code: SeekerConnectException.Code): Boolean = when (code) {
        SeekerConnectException.Code.CANCELLED,
        SeekerConnectException.Code.REQUEST_DECLINED,
        SeekerConnectException.Code.AUTHORIZATION_DECLINED -> true
        else -> false
    }

    private fun formatSeekerError(e: SeekerConnectException): String = when (e.code) {
        SeekerConnectException.Code.NO_WALLET_FOUND ->
            "No MWA wallet installed. Install a compatible Solana wallet to sign."
        SeekerConnectException.Code.AUTHORIZATION_DECLINED ->
            "Wallet authorization was declined."
        SeekerConnectException.Code.REQUEST_DECLINED ->
            "Transaction request was declined in the wallet."
        SeekerConnectException.Code.CANCELLED ->
            "Wallet interaction was cancelled."
        SeekerConnectException.Code.ASSOCIATION_FAILED ->
            "Could not establish MWA session with wallet."
        SeekerConnectException.Code.SESSION_CLOSED ->
            "Wallet session closed before completion."
        SeekerConnectException.Code.WALLET_ERROR ->
            e.message?.takeIf { it.isNotBlank() } ?: "Wallet returned an error."
    }

    companion object {
        private val MAX_U64 = BigInteger("18446744073709551615")

        fun buildDappIdentity(identityUri: String = BuildConfig.DAPP_IDENTITY_URI): DappIdentity =
            SeekerConnectWalletBridge.buildDappIdentity(identityUri)

        /**
         * MWA `signMessages` returns `messageBytes || signature(64B)` per MWA 2.0 spec,
         * while some adapters/tests return the 64-byte detached Ed25519 signature directly.
         */
        internal fun extractDetachedSignature(
            messageBytes: ByteArray,
            signedPayload: ByteArray,
        ): ByteArray {
            if (signedPayload.size == 64) {
                return signedPayload
            }
            if (signedPayload.size == messageBytes.size + 64 &&
                signedPayload.copyOfRange(0, messageBytes.size).contentEquals(messageBytes)
            ) {
                return signedPayload.copyOfRange(messageBytes.size, signedPayload.size)
            }
            if (signedPayload.size > 64) {
                return signedPayload.copyOfRange(signedPayload.size - 64, signedPayload.size)
            }
            return signedPayload
        }

        internal fun parseUiAmountToRawUnits(amountUi: String, decimals: Int): ULong {
            val clean = amountUi.trim()
            require(clean.isNotEmpty()) { "Enter a valid positive amount." }
            val bd = clean.toBigDecimalOrNull() ?: throw IllegalArgumentException("Invalid numeric amount: $amountUi")
            require(bd > BigDecimal.ZERO) { "Transfer amount must be positive." }
            val scaled = bd.movePointRight(decimals).stripTrailingZeros()
            require(scaled.scale() <= 0) { "Amount $amountUi exceeds $decimals decimal place(s)." }
            val rawBigInt = scaled.toBigIntegerExact()
            require(rawBigInt > BigInteger.ZERO && rawBigInt <= MAX_U64) {
                "Transfer amount is out of range."
            }
            return rawBigInt.toString().toULong()
        }

        internal fun decodeBase64Flexible(raw: String): ByteArray? {
            val compact = raw.trim().replace(' ', '+').filterNot { it.isWhitespace() }
            if (compact.isEmpty()) return null
            val padded = when (compact.length % 4) {
                0 -> compact
                2 -> "$compact=="
                3 -> "$compact="
                else -> return null
            }
            val isUrlSafe = padded.contains('-') || padded.contains('_')
            return runCatching {
                if (isUrlSafe) Base64.getUrlDecoder().decode(padded) else Base64.getDecoder().decode(padded)
            }.getOrElse {
                runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull()
            }
        }

        internal fun buildSystemTransferInstruction(
            fromWallet: String,
            toWallet: String,
            lamports: Long,
        ): LocalSolanaPrimitives.InstructionSpec {
            require(lamports > 0L) { "Transfer amount must be positive" }
            val data = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(2)
                .putLong(lamports)
                .array()
            return LocalSolanaPrimitives.InstructionSpec(
                programId = LocalSolanaPrimitives.SYSTEM_PROGRAM_ID,
                accounts = listOf(
                    LocalSolanaPrimitives.AccountMeta(pubkey = fromWallet, isSigner = true, isWritable = true),
                    LocalSolanaPrimitives.AccountMeta(pubkey = toWallet, isSigner = false, isWritable = true),
                ),
                data = data,
            )
        }

        internal fun buildCreateAtaIdempotentInstruction(
            payer: String,
            associatedTokenAddress: String,
            owner: String,
            mint: String,
            tokenProgramId: String,
        ): LocalSolanaPrimitives.InstructionSpec = LocalSolanaPrimitives.InstructionSpec(
            programId = IndependentVerificationGate.ASSOCIATED_TOKEN_PROGRAM_ID,
            accounts = listOf(
                LocalSolanaPrimitives.AccountMeta(pubkey = payer, isSigner = true, isWritable = true),
                LocalSolanaPrimitives.AccountMeta(pubkey = associatedTokenAddress, isSigner = false, isWritable = true),
                LocalSolanaPrimitives.AccountMeta(pubkey = owner, isSigner = false, isWritable = false),
                LocalSolanaPrimitives.AccountMeta(pubkey = mint, isSigner = false, isWritable = false),
                LocalSolanaPrimitives.AccountMeta(pubkey = LocalSolanaPrimitives.SYSTEM_PROGRAM_ID, isSigner = false, isWritable = false),
                LocalSolanaPrimitives.AccountMeta(pubkey = tokenProgramId, isSigner = false, isWritable = false),
            ),
            data = byteArrayOf(1), // CreateIdempotent
        )

        internal fun buildTransferCheckedInstruction(
            tokenProgramId: String,
            sourceAta: String,
            mint: String,
            destinationAta: String,
            authority: String,
            rawAmount: ULong,
            decimals: Int,
        ): LocalSolanaPrimitives.InstructionSpec {
            val data = ByteArrayOutputStream(10).apply {
                write(12) // TokenInstruction::TransferChecked
                write(LocalSolanaPrimitives.u64ToLeBytes(rawAmount))
                write(decimals and 0xFF)
            }.toByteArray()
            return LocalSolanaPrimitives.InstructionSpec(
                programId = tokenProgramId,
                accounts = listOf(
                    LocalSolanaPrimitives.AccountMeta(pubkey = sourceAta, isSigner = false, isWritable = true),
                    LocalSolanaPrimitives.AccountMeta(pubkey = mint, isSigner = false, isWritable = false),
                    LocalSolanaPrimitives.AccountMeta(pubkey = destinationAta, isSigner = false, isWritable = true),
                    LocalSolanaPrimitives.AccountMeta(pubkey = authority, isSigner = true, isWritable = false),
                ),
                data = data,
            )
        }

        internal fun buildTransferCheckedWithFeeInstruction(
            sourceAta: String,
            mint: String,
            destinationAta: String,
            authority: String,
            rawAmount: ULong,
            decimals: Int,
            feeRaw: ULong,
        ): LocalSolanaPrimitives.InstructionSpec {
            val data = ByteArrayOutputStream(19).apply {
                write(26) // TokenInstruction::TransferFeeExtension
                write(1) // TransferFeeInstruction::TransferCheckedWithFee
                write(LocalSolanaPrimitives.u64ToLeBytes(rawAmount))
                write(decimals and 0xFF)
                write(LocalSolanaPrimitives.u64ToLeBytes(feeRaw))
            }.toByteArray()
            return LocalSolanaPrimitives.InstructionSpec(
                programId = LocalSolanaPrimitives.TOKEN_2022_PROGRAM_ID,
                accounts = listOf(
                    LocalSolanaPrimitives.AccountMeta(pubkey = sourceAta, isSigner = false, isWritable = true),
                    LocalSolanaPrimitives.AccountMeta(pubkey = mint, isSigner = false, isWritable = false),
                    LocalSolanaPrimitives.AccountMeta(pubkey = destinationAta, isSigner = false, isWritable = true),
                    LocalSolanaPrimitives.AccountMeta(pubkey = authority, isSigner = true, isWritable = false),
                ),
                data = data,
            )
        }

        internal fun buildMemoInstruction(
            signer: String,
            memoText: String,
        ): LocalSolanaPrimitives.InstructionSpec = LocalSolanaPrimitives.InstructionSpec(
            programId = IndependentVerificationGate.MEMO_PROGRAM_ID,
            accounts = listOf(
                LocalSolanaPrimitives.AccountMeta(pubkey = signer, isSigner = true, isWritable = false),
            ),
            data = memoText.toByteArray(Charsets.UTF_8),
        )
    }
}
