package app.gatolana.mobile.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.wallet.MessageSignOutcome
import app.gatolana.mobile.wallet.SeekerWalletManager
import app.gatolana.mobile.wallet.SignInOutcome
import app.gatolana.mobile.wallet.SignedTransactionsOutcome
import app.gatolana.mobile.wallet.SigningOutcome
import app.gatolana.mobile.wallet.toMwaChainId
import com.solanamobile.seekerconnect.SeekerSignInPayload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64

/**
 * Wallet signing abstraction consumed by [BrowserFirewallController] so all MWA flows
 * and `simulationOnly` hard locks remain deterministically testable on the JVM.
 */
interface BrowserWalletSigner {
    fun connectedAddress(): String?
    fun activeCluster(): SolanaCluster
    suspend fun connect(host: ComponentActivity?, cluster: SolanaCluster): String?
    suspend fun disconnect()
    suspend fun signMessage(
        host: ComponentActivity?,
        messageBytes: ByteArray,
        cluster: SolanaCluster,
    ): MessageSignOutcome

    suspend fun signIn(
        host: ComponentActivity?,
        payload: SeekerSignInPayload,
        cluster: SolanaCluster,
    ): SignInOutcome

    suspend fun signTransactions(
        host: ComponentActivity?,
        unsignedTransactions: List<ByteArray>,
        cluster: SolanaCluster,
    ): SignedTransactionsOutcome

    suspend fun signAndSendTransaction(
        host: ComponentActivity?,
        unsignedTxBytes: ByteArray,
        cluster: SolanaCluster,
    ): SigningOutcome
}

class SeekerWalletManagerBrowserSigner(
    private val walletManager: SeekerWalletManager,
) : BrowserWalletSigner {
    override fun connectedAddress(): String? = walletManager.walletState.value.connectedAddress

    override fun activeCluster(): SolanaCluster = walletManager.walletState.value.activeCluster

    override suspend fun connect(host: ComponentActivity?, cluster: SolanaCluster): String? {
        val ok = walletManager.connect(host, cluster)
        return if (ok) walletManager.walletState.value.connectedAddress else null
    }

    override suspend fun disconnect() {
        walletManager.disconnect()
    }

    override suspend fun signMessage(
        host: ComponentActivity?,
        messageBytes: ByteArray,
        cluster: SolanaCluster,
    ): MessageSignOutcome = walletManager.signMessage(host, messageBytes, cluster)

    override suspend fun signIn(
        host: ComponentActivity?,
        payload: SeekerSignInPayload,
        cluster: SolanaCluster,
    ): SignInOutcome = walletManager.signIn(host, payload, cluster)

    override suspend fun signTransactions(
        host: ComponentActivity?,
        unsignedTransactions: List<ByteArray>,
        cluster: SolanaCluster,
    ): SignedTransactionsOutcome =
        walletManager.signBrowserTransactions(host, unsignedTransactions, cluster)

    override suspend fun signAndSendTransaction(
        host: ComponentActivity?,
        unsignedTxBytes: ByteArray,
        cluster: SolanaCluster,
    ): SigningOutcome = walletManager.signAndSendBrowserTransaction(host, unsignedTxBytes, cluster)
}

sealed class PendingBrowserRequest {
    abstract val requestId: String
    abstract val method: BrowserRpcMethod
    abstract val trustedOrigin: String
    abstract val trustedHost: String
    abstract val trustedUrl: String
    abstract val simulationOnly: Boolean
    abstract val simulationReason: String?

    data class ConnectRequest(
        override val requestId: String,
        override val trustedOrigin: String,
        override val trustedHost: String,
        override val trustedUrl: String,
        val onlyIfTrusted: Boolean = false,
        override val simulationOnly: Boolean = false,
        override val simulationReason: String? = null,
    ) : PendingBrowserRequest() {
        override val method: BrowserRpcMethod = BrowserRpcMethod.CONNECT
    }

    data class SignMessageRequest(
        override val requestId: String,
        override val trustedOrigin: String,
        override val trustedHost: String,
        override val trustedUrl: String,
        val messageBytes: ByteArray,
        val messagePreview: String,
        val displayEncoding: String = "utf8",
        override val simulationOnly: Boolean = false,
        override val simulationReason: String? = null,
    ) : PendingBrowserRequest() {
        override val method: BrowserRpcMethod = BrowserRpcMethod.SIGN_MESSAGE

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SignMessageRequest) return false
            return requestId == other.requestId &&
                trustedOrigin == other.trustedOrigin &&
                trustedHost == other.trustedHost &&
                trustedUrl == other.trustedUrl &&
                messageBytes.contentEquals(other.messageBytes) &&
                messagePreview == other.messagePreview &&
                displayEncoding == other.displayEncoding &&
                simulationOnly == other.simulationOnly &&
                simulationReason == other.simulationReason
        }

        override fun hashCode(): Int {
            var result = requestId.hashCode()
            result = 31 * result + trustedOrigin.hashCode()
            result = 31 * result + trustedHost.hashCode()
            result = 31 * result + trustedUrl.hashCode()
            result = 31 * result + messageBytes.contentHashCode()
            result = 31 * result + messagePreview.hashCode()
            result = 31 * result + displayEncoding.hashCode()
            result = 31 * result + simulationOnly.hashCode()
            result = 31 * result + (simulationReason?.hashCode() ?: 0)
            return result
        }
    }

    data class SignInRequest(
        override val requestId: String,
        override val trustedOrigin: String,
        override val trustedHost: String,
        override val trustedUrl: String,
        val domain: String,
        val statement: String?,
        val uri: String?,
        val chainId: String?,
        val nonce: String?,
        val issuedAt: String?,
        val expirationTime: String?,
        val notBefore: String?,
        val requestIdField: String?,
        val resources: List<String>?,
        override val simulationOnly: Boolean = false,
        override val simulationReason: String? = null,
    ) : PendingBrowserRequest() {
        override val method: BrowserRpcMethod = BrowserRpcMethod.SIGN_IN
    }

    data class SignTransactionRequest(
        override val requestId: String,
        override val method: BrowserRpcMethod,
        override val trustedOrigin: String,
        override val trustedHost: String,
        override val trustedUrl: String,
        val unsignedTransactions: List<ByteArray>,
        val broadcastAndConfirm: Boolean,
        val isBatch: Boolean,
        override val simulationOnly: Boolean = false,
        override val simulationReason: String? = null,
    ) : PendingBrowserRequest() {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SignTransactionRequest) return false
            return requestId == other.requestId &&
                method == other.method &&
                trustedOrigin == other.trustedOrigin &&
                trustedHost == other.trustedHost &&
                trustedUrl == other.trustedUrl &&
                unsignedTransactions.size == other.unsignedTransactions.size &&
                unsignedTransactions.zip(other.unsignedTransactions).all { (a, b) -> a.contentEquals(b) } &&
                broadcastAndConfirm == other.broadcastAndConfirm &&
                isBatch == other.isBatch &&
                simulationOnly == other.simulationOnly &&
                simulationReason == other.simulationReason
        }

        override fun hashCode(): Int {
            var result = requestId.hashCode()
            result = 31 * result + method.hashCode()
            result = 31 * result + trustedOrigin.hashCode()
            result = 31 * result + trustedHost.hashCode()
            result = 31 * result + trustedUrl.hashCode()
            result = 31 * result + unsignedTransactions.fold(0) { acc, bytes -> 31 * acc + bytes.contentHashCode() }
            result = 31 * result + broadcastAndConfirm.hashCode()
            result = 31 * result + isBatch.hashCode()
            result = 31 * result + simulationOnly.hashCode()
            result = 31 * result + (simulationReason?.hashCode() ?: 0)
            return result
        }
    }
}

sealed class BrowserApprovalResult {
    data class Approved(
        val method: BrowserRpcMethod,
        val detail: String,
        val signature: String? = null,
    ) : BrowserApprovalResult()

    data class Rejected(val reason: String) : BrowserApprovalResult()

    data class BlockedSimulationOnly(val reason: String) : BrowserApprovalResult()

    data class Failed(val reason: String) : BrowserApprovalResult()

    data object NoPendingRequest : BrowserApprovalResult()
}

data class BrowserFirewallUiState(
    val currentUrl: String = BrowserFirewallBridge.DEMO_DAPP_URL,
    val currentHost: String = BrowserFirewallBridge.APP_ASSETS_DOMAIN,
    val connectedAddress: String? = null,
    val activeCluster: SolanaCluster = SolanaCluster.DEVNET,
    val connectedOrigins: Set<String> = emptySet(),
    val pendingRequest: PendingBrowserRequest? = null,
    val isProcessingWallet: Boolean = false,
    val simulationOnlySession: Boolean = false,
    val lastEventMessage: String? = null,
    val lastErrorMessage: String? = null,
)

/**
 * Coordinates validated [BrowserFirewallBridge] requests with native review sheets,
 * enforces the `simulationOnly` non-executable hard guard, and invokes [BrowserWalletSigner]
 * only after explicit user approval on non-simulated sessions.
 */
class BrowserFirewallController(
    private val walletSigner: BrowserWalletSigner,
    private val simulationOnlySession: Boolean = false,
    private val simulationReasonPolicy: (BrowserBridgeRequest) -> String? = { null },
    private val onSpaRouteCandidateCallback: ((String) -> Unit)? = null,
) {
    @Volatile
    private var attachedBridge: BrowserFirewallBridge? = null

    @Volatile
    private var spaRouteCandidateListener: ((String) -> Unit)? = onSpaRouteCandidateCallback

    private val requestLock = Any()

    private val _uiState = MutableStateFlow(
        BrowserFirewallUiState(
            connectedAddress = walletSigner.connectedAddress(),
            activeCluster = walletSigner.activeCluster(),
            simulationOnlySession = simulationOnlySession,
        ),
    )
    val uiState: StateFlow<BrowserFirewallUiState> = _uiState.asStateFlow()

    fun attachBridge(bridge: BrowserFirewallBridge?) {
        attachedBridge = bridge
    }

    fun detachBridge(bridge: BrowserFirewallBridge) {
        if (attachedBridge === bridge) {
            attachedBridge = null
        }
    }

    fun setSpaRouteCandidateListener(listener: ((String) -> Unit)?) {
        spaRouteCandidateListener = listener
    }

    /**
     * Pure read-only navigation inspection hook invoked for `"__gatolana_route_check"`
     * bridge messages. Strictly isolated from wallet RPC methods and never invokes [walletSigner].
     */
    fun onSpaRouteCandidate(url: String) {
        val trusted = BrowserFirewallBridge.extractTrustedOrigin(url) ?: return
        spaRouteCandidateListener?.invoke(trusted.fullUrl)
    }

    fun onPageUrlChanged(url: String?) {
        val cleanUrl = url?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val origin = BrowserFirewallBridge.extractTrustedOrigin(cleanUrl)
        val parsedHost = origin?.host ?: BrowserFirewallBridge.extractHttpOrHttpsHost(cleanUrl)
        _uiState.update { state ->
            val nextHost = parsedHost ?: state.currentHost
            val hostChanged = parsedHost != null && !parsedHost.equals(state.currentHost, ignoreCase = true)
            if (cleanUrl == state.currentUrl && nextHost == state.currentHost) {
                state
            } else {
                state.copy(
                    currentUrl = cleanUrl,
                    currentHost = nextHost,
                    lastEventMessage = if (hostChanged) null else state.lastEventMessage,
                    lastErrorMessage = if (hostChanged) null else state.lastErrorMessage,
                )
            }
        }
    }

    fun syncWalletSession() {
        val address = walletSigner.connectedAddress()
        val cluster = walletSigner.activeCluster()
        _uiState.update { state ->
            val sessionChanged = state.connectedAddress != address || state.activeCluster != cluster
            val disconnected = address.isNullOrBlank()
            state.copy(
                connectedAddress = address,
                activeCluster = cluster,
                connectedOrigins = if (disconnected) emptySet() else state.connectedOrigins,
                lastEventMessage = if (sessionChanged) null else state.lastEventMessage,
                lastErrorMessage = if (sessionChanged) null else state.lastErrorMessage,
            )
        }
    }

    fun handleBridgeRequest(request: BrowserBridgeRequest) {
        if (request.method == BrowserRpcMethod.DISCONNECT) {
            _uiState.update { state ->
                state.copy(
                    connectedOrigins = state.connectedOrigins - request.trustedOrigin,
                    lastEventMessage = "Disconnected ${request.trustedHost}.",
                    lastErrorMessage = null,
                )
            }
            attachedBridge?.sendSuccess(request.requestId, buildJsonObject { put("disconnected", true) })
            return
        }

        val currentPending = _uiState.value.pendingRequest
        if (currentPending != null) {
            attachedBridge?.sendError(
                requestId = request.requestId,
                code = BrowserFirewallBridge.ERROR_RESOURCE_BUSY,
                message = "Another wallet review request is already pending.",
            )
            return
        }

        val policyReason = simulationReasonPolicy(request)
        val isSimulated = simulationOnlySession || policyReason != null
        val effectiveSimReason = policyReason
            ?: if (simulationOnlySession) "Read-only risk demo mode: signing is disabled." else null

        when (request.method) {
            BrowserRpcMethod.CONNECT -> {
                val onlyIfTrusted = request.params["onlyIfTrusted"]?.jsonPrimitive?.booleanOrNull ?: false
                val existingAddress = walletSigner.connectedAddress()
                val alreadyTrusted = request.trustedOrigin in _uiState.value.connectedOrigins
                if (onlyIfTrusted && !isSimulated && alreadyTrusted && !existingAddress.isNullOrBlank()) {
                    attachedBridge?.sendSuccess(
                        request.requestId,
                        buildJsonObject { put("publicKey", existingAddress) },
                    )
                    return
                }
                if (onlyIfTrusted && (!alreadyTrusted || existingAddress.isNullOrBlank())) {
                    attachedBridge?.sendError(
                        requestId = request.requestId,
                        code = BrowserFirewallBridge.ERROR_USER_REJECTED,
                        message = "Origin is not pre-authorized.",
                    )
                    return
                }
                _uiState.update {
                    it.copy(
                        pendingRequest = PendingBrowserRequest.ConnectRequest(
                            requestId = request.requestId,
                            trustedOrigin = request.trustedOrigin,
                            trustedHost = request.trustedHost,
                            trustedUrl = request.trustedUrl,
                            onlyIfTrusted = onlyIfTrusted,
                            simulationOnly = isSimulated,
                            simulationReason = effectiveSimReason,
                        ),
                        lastEventMessage = null,
                        lastErrorMessage = null,
                    )
                }
            }

            BrowserRpcMethod.SIGN_MESSAGE -> {
                val messageBase64 = request.params["messageBase64"]?.jsonPrimitive?.contentOrNull
                val messageBytes = decodeBase64Strict(messageBase64)
                if (messageBytes == null || messageBytes.isEmpty()) {
                    attachedBridge?.sendError(
                        requestId = request.requestId,
                        code = BrowserFirewallBridge.ERROR_INVALID_PARAMS,
                        message = "Missing or invalid messageBase64 payload.",
                    )
                    return
                }
                val display = request.params["display"]?.jsonPrimitive?.contentOrNull ?: "utf8"
                val preview = formatMessagePreview(messageBytes)
                _uiState.update {
                    it.copy(
                        pendingRequest = PendingBrowserRequest.SignMessageRequest(
                            requestId = request.requestId,
                            trustedOrigin = request.trustedOrigin,
                            trustedHost = request.trustedHost,
                            trustedUrl = request.trustedUrl,
                            messageBytes = messageBytes,
                            messagePreview = preview,
                            displayEncoding = display,
                            simulationOnly = isSimulated,
                            simulationReason = effectiveSimReason,
                        ),
                        lastEventMessage = null,
                        lastErrorMessage = null,
                    )
                }
            }

            BrowserRpcMethod.SIGN_IN -> {
                val domain = request.params["domain"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: request.trustedHost
                val resources = runCatching {
                    request.params["resources"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }
                }.getOrNull()
                _uiState.update {
                    it.copy(
                        pendingRequest = PendingBrowserRequest.SignInRequest(
                            requestId = request.requestId,
                            trustedOrigin = request.trustedOrigin,
                            trustedHost = request.trustedHost,
                            trustedUrl = request.trustedUrl,
                            domain = domain,
                            statement = request.params["statement"]?.jsonPrimitive?.contentOrNull,
                            uri = request.params["uri"]?.jsonPrimitive?.contentOrNull ?: request.trustedOrigin,
                            chainId = request.params["chainId"]?.jsonPrimitive?.contentOrNull
                                ?: walletSigner.activeCluster().toMwaChainId(),
                            nonce = request.params["nonce"]?.jsonPrimitive?.contentOrNull,
                            issuedAt = request.params["issuedAt"]?.jsonPrimitive?.contentOrNull,
                            expirationTime = request.params["expirationTime"]?.jsonPrimitive?.contentOrNull,
                            notBefore = request.params["notBefore"]?.jsonPrimitive?.contentOrNull,
                            requestIdField = request.params["requestId"]?.jsonPrimitive?.contentOrNull,
                            resources = resources,
                            simulationOnly = isSimulated,
                            simulationReason = effectiveSimReason,
                        ),
                        lastEventMessage = null,
                        lastErrorMessage = null,
                    )
                }
            }

            BrowserRpcMethod.SIGN_TRANSACTION,
            BrowserRpcMethod.SIGN_AND_SEND_TRANSACTION -> {
                val txBase64 = request.params["transactionBase64"]?.jsonPrimitive?.contentOrNull
                val txBytes = decodeBase64Strict(txBase64)
                if (txBytes == null || txBytes.isEmpty()) {
                    attachedBridge?.sendError(
                        requestId = request.requestId,
                        code = BrowserFirewallBridge.ERROR_INVALID_PARAMS,
                        message = "Missing or invalid transactionBase64 payload.",
                    )
                    return
                }
                _uiState.update {
                    it.copy(
                        pendingRequest = PendingBrowserRequest.SignTransactionRequest(
                            requestId = request.requestId,
                            method = request.method,
                            trustedOrigin = request.trustedOrigin,
                            trustedHost = request.trustedHost,
                            trustedUrl = request.trustedUrl,
                            unsignedTransactions = listOf(txBytes),
                            broadcastAndConfirm = request.method == BrowserRpcMethod.SIGN_AND_SEND_TRANSACTION,
                            isBatch = false,
                            simulationOnly = isSimulated,
                            simulationReason = effectiveSimReason,
                        ),
                        lastEventMessage = null,
                        lastErrorMessage = null,
                    )
                }
            }

            BrowserRpcMethod.SIGN_ALL_TRANSACTIONS -> {
                val txArray = runCatching { request.params["transactionsBase64"]?.jsonArray }.getOrNull()
                if (txArray == null || txArray.isEmpty()) {
                    attachedBridge?.sendError(
                        requestId = request.requestId,
                        code = BrowserFirewallBridge.ERROR_INVALID_PARAMS,
                        message = "Missing or empty transactionsBase64 array.",
                    )
                    return
                }
                val decodedList = ArrayList<ByteArray>(txArray.size)
                for (elem in txArray) {
                    val rawEntry = runCatching { elem.jsonPrimitive.contentOrNull }.getOrNull()
                    val bytes = decodeBase64Strict(rawEntry)
                    if (bytes == null || bytes.isEmpty()) {
                        attachedBridge?.sendError(
                            requestId = request.requestId,
                            code = BrowserFirewallBridge.ERROR_INVALID_PARAMS,
                            message = "Invalid transaction entry in transactionsBase64.",
                        )
                        return
                    }
                    decodedList.add(bytes)
                }
                _uiState.update {
                    it.copy(
                        pendingRequest = PendingBrowserRequest.SignTransactionRequest(
                            requestId = request.requestId,
                            method = request.method,
                            trustedOrigin = request.trustedOrigin,
                            trustedHost = request.trustedHost,
                            trustedUrl = request.trustedUrl,
                            unsignedTransactions = decodedList,
                            broadcastAndConfirm = false,
                            isBatch = true,
                            simulationOnly = isSimulated,
                            simulationReason = effectiveSimReason,
                        ),
                        lastEventMessage = null,
                        lastErrorMessage = null,
                    )
                }
            }

            BrowserRpcMethod.DISCONNECT -> Unit
        }
    }

    /**
     * Presents a read-only demo scenario (`simulationOnly = true`) in the review sheet.
     * Enforces `simulationOnly = true` regardless of caller flags.
     */
    fun presentSimulatedRequest(request: PendingBrowserRequest) {
        val forced = when (request) {
            is PendingBrowserRequest.ConnectRequest -> request.copy(
                simulationOnly = true,
                simulationReason = request.simulationReason ?: "Read-only demo scenario: wallet signing blocked.",
            )
            is PendingBrowserRequest.SignMessageRequest -> request.copy(
                simulationOnly = true,
                simulationReason = request.simulationReason ?: "Read-only demo scenario: wallet signing blocked.",
            )
            is PendingBrowserRequest.SignInRequest -> request.copy(
                simulationOnly = true,
                simulationReason = request.simulationReason ?: "Read-only demo scenario: wallet signing blocked.",
            )
            is PendingBrowserRequest.SignTransactionRequest -> request.copy(
                simulationOnly = true,
                simulationReason = request.simulationReason ?: "Read-only demo scenario: wallet signing blocked.",
            )
        }
        _uiState.update {
            it.copy(
                pendingRequest = forced,
                lastEventMessage = null,
                lastErrorMessage = null,
            )
        }
    }

    /**
     * Executes the pending request through [walletSigner] after user confirmation.
     *
     * HARD GUARD: If `pending.simulationOnly` or [simulationOnlySession] is true,
     * this method NEVER invokes [walletSigner] or MWA and immediately returns
     * [BrowserApprovalResult.BlockedSimulationOnly].
     */
    suspend fun approvePendingRequest(host: ComponentActivity?): BrowserApprovalResult {
        var blockedReason: String? = null
        val pending = synchronized(requestLock) {
            val state = _uiState.value
            val current = state.pendingRequest ?: return BrowserApprovalResult.NoPendingRequest
            if (state.isProcessingWallet) {
                return BrowserApprovalResult.NoPendingRequest
            }
            if (current.simulationOnly || simulationOnlySession) {
                val reason = normalizeBannerText(current.simulationReason)
                    ?: "Read-only risk demo mode: signing is locked and cannot reach MWA."
                blockedReason = reason
                _uiState.update {
                    it.copy(
                        pendingRequest = null,
                        isProcessingWallet = false,
                        lastEventMessage = null,
                        lastErrorMessage = reason,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isProcessingWallet = true,
                        lastEventMessage = null,
                        lastErrorMessage = null,
                    )
                }
            }
            current
        }

        val simBlocked = blockedReason
        if (simBlocked != null) {
            attachedBridge?.sendError(
                requestId = pending.requestId,
                code = BrowserFirewallBridge.ERROR_USER_REJECTED,
                message = simBlocked,
            )
            return BrowserApprovalResult.BlockedSimulationOnly(simBlocked)
        }

        val cluster = walletSigner.activeCluster()

        return try {
            when (pending) {
                is PendingBrowserRequest.ConnectRequest -> {
                    val address = walletSigner.connectedAddress()
                        ?.takeIf { it.isNotBlank() }
                        ?: walletSigner.connect(host, cluster)
                    if (address.isNullOrBlank()) {
                        val msg = "Wallet connection was cancelled or failed."
                        attachedBridge?.sendError(pending.requestId, BrowserFirewallBridge.ERROR_USER_REJECTED, msg)
                        _uiState.update {
                            it.copy(
                                pendingRequest = null,
                                isProcessingWallet = false,
                                lastEventMessage = null,
                                lastErrorMessage = msg,
                            )
                        }
                        BrowserApprovalResult.Failed(msg)
                    } else {
                        attachedBridge?.sendSuccess(
                            pending.requestId,
                            buildJsonObject { put("publicKey", address) },
                        )
                        _uiState.update {
                            it.copy(
                                connectedAddress = address,
                                activeCluster = cluster,
                                connectedOrigins = it.connectedOrigins + pending.trustedOrigin,
                                pendingRequest = null,
                                isProcessingWallet = false,
                                lastEventMessage = "Connected $address to ${pending.trustedHost}.",
                                lastErrorMessage = null,
                            )
                        }
                        BrowserApprovalResult.Approved(pending.method, "Connected $address")
                    }
                }

                is PendingBrowserRequest.SignMessageRequest -> {
                    val outcome = walletSigner.signMessage(host, pending.messageBytes, cluster)
                    if (outcome.succeeded && outcome.signatureBytes != null) {
                        val sigBase64 = Base64.getEncoder().encodeToString(outcome.signatureBytes)
                        attachedBridge?.sendSuccess(
                            pending.requestId,
                            buildJsonObject {
                                put("signatureBase64", sigBase64)
                                outcome.signatureBase58?.let { put("signatureBase58", it) }
                                outcome.signerAddress?.let { put("publicKey", it) }
                            },
                        )
                        _uiState.update {
                            it.copy(
                                pendingRequest = null,
                                isProcessingWallet = false,
                                lastEventMessage = "Signed message for ${pending.trustedHost}.",
                                lastErrorMessage = null,
                            )
                        }
                        BrowserApprovalResult.Approved(
                            method = pending.method,
                            detail = outcome.message,
                            signature = outcome.signatureBase58,
                        )
                    } else {
                        val code = if (outcome.cancelled) {
                            BrowserFirewallBridge.ERROR_USER_REJECTED
                        } else {
                            BrowserFirewallBridge.ERROR_UNTRUSTED_ORIGIN
                        }
                        attachedBridge?.sendError(pending.requestId, code, outcome.message)
                        _uiState.update {
                            it.copy(
                                pendingRequest = null,
                                isProcessingWallet = false,
                                lastEventMessage = null,
                                lastErrorMessage = normalizeBannerText(outcome.message),
                            )
                        }
                        if (outcome.cancelled) BrowserApprovalResult.Rejected(outcome.message)
                        else BrowserApprovalResult.Failed(outcome.message)
                    }
                }

                is PendingBrowserRequest.SignInRequest -> {
                    val payload = SeekerSignInPayload(
                        domain = pending.domain,
                        statement = pending.statement,
                        uri = pending.uri,
                        chainId = pending.chainId,
                        nonce = pending.nonce,
                        issuedAt = pending.issuedAt,
                        expirationTime = pending.expirationTime,
                        notBefore = pending.notBefore,
                        requestId = pending.requestIdField,
                        resources = pending.resources,
                    )
                    val outcome = walletSigner.signIn(host, payload, cluster)
                    if (outcome.succeeded && !outcome.address.isNullOrBlank() && outcome.signatureBytes != null) {
                        val encoder = Base64.getEncoder()
                        attachedBridge?.sendSuccess(
                            pending.requestId,
                            buildJsonObject {
                                put("address", outcome.address)
                                put("publicKeyBase64", encoder.encodeToString(outcome.publicKeyBytes ?: ByteArray(0)))
                                put("signedMessageBase64", encoder.encodeToString(outcome.signedMessageBytes ?: ByteArray(0)))
                                put("signatureBase64", encoder.encodeToString(outcome.signatureBytes))
                                outcome.signatureBase58?.let { put("signatureBase58", it) }
                            },
                        )
                        _uiState.update {
                            it.copy(
                                connectedAddress = outcome.address,
                                connectedOrigins = it.connectedOrigins + pending.trustedOrigin,
                                pendingRequest = null,
                                isProcessingWallet = false,
                                lastEventMessage = "Signed in to ${pending.trustedHost}.",
                                lastErrorMessage = null,
                            )
                        }
                        BrowserApprovalResult.Approved(
                            method = pending.method,
                            detail = outcome.message,
                            signature = outcome.signatureBase58,
                        )
                    } else {
                        val code = if (outcome.cancelled) {
                            BrowserFirewallBridge.ERROR_USER_REJECTED
                        } else {
                            BrowserFirewallBridge.ERROR_UNTRUSTED_ORIGIN
                        }
                        attachedBridge?.sendError(pending.requestId, code, outcome.message)
                        _uiState.update {
                            it.copy(
                                pendingRequest = null,
                                isProcessingWallet = false,
                                lastEventMessage = null,
                                lastErrorMessage = normalizeBannerText(outcome.message),
                            )
                        }
                        if (outcome.cancelled) BrowserApprovalResult.Rejected(outcome.message)
                        else BrowserApprovalResult.Failed(outcome.message)
                    }
                }

                is PendingBrowserRequest.SignTransactionRequest -> {
                    if (pending.broadcastAndConfirm) {
                        val txBytes = pending.unsignedTransactions.first()
                        val outcome = walletSigner.signAndSendTransaction(host, txBytes, cluster)
                        if (outcome.submissionState == SubmissionState.CONFIRMED && !outcome.signature.isNullOrBlank()) {
                            attachedBridge?.sendSuccess(
                                pending.requestId,
                                buildJsonObject {
                                    put("signature", outcome.signature)
                                    outcome.confirmedSlot?.let { put("slot", it) }
                                },
                            )
                            _uiState.update {
                                it.copy(
                                    pendingRequest = null,
                                    isProcessingWallet = false,
                                    lastEventMessage = "Confirmed tx ${outcome.signature}",
                                    lastErrorMessage = null,
                                )
                            }
                            BrowserApprovalResult.Approved(
                                method = pending.method,
                                detail = outcome.message,
                                signature = outcome.signature,
                            )
                        } else {
                            val cancelled = outcome.submissionState == SubmissionState.USER_CANCELLED
                            val code = if (cancelled) {
                                BrowserFirewallBridge.ERROR_USER_REJECTED
                            } else {
                                BrowserFirewallBridge.ERROR_UNTRUSTED_ORIGIN
                            }
                            attachedBridge?.sendError(pending.requestId, code, outcome.message)
                            _uiState.update {
                                it.copy(
                                    pendingRequest = null,
                                    isProcessingWallet = false,
                                    lastEventMessage = null,
                                    lastErrorMessage = normalizeBannerText(outcome.message),
                                )
                            }
                            if (cancelled) BrowserApprovalResult.Rejected(outcome.message)
                            else BrowserApprovalResult.Failed(outcome.message)
                        }
                    } else {
                        val outcome = walletSigner.signTransactions(
                            host = host,
                            unsignedTransactions = pending.unsignedTransactions,
                            cluster = cluster,
                        )
                        if (outcome.succeeded && outcome.signedTransactions.isNotEmpty()) {
                            val encoder = Base64.getEncoder()
                            val resultJson = if (pending.isBatch) {
                                buildJsonObject {
                                    put(
                                        "signedTransactionsBase64",
                                        buildJsonArray {
                                            outcome.signedTransactions.forEach { signedBytes ->
                                                add(JsonPrimitive(encoder.encodeToString(signedBytes)))
                                            }
                                        },
                                    )
                                }
                            } else {
                                buildJsonObject {
                                    put(
                                        "signedTransactionBase64",
                                        encoder.encodeToString(outcome.signedTransactions.first()),
                                    )
                                }
                            }
                            attachedBridge?.sendSuccess(pending.requestId, resultJson)
                            _uiState.update {
                                it.copy(
                                    pendingRequest = null,
                                    isProcessingWallet = false,
                                    lastEventMessage = "Signed transaction(s) for ${pending.trustedHost}.",
                                    lastErrorMessage = null,
                                )
                            }
                            BrowserApprovalResult.Approved(
                                method = pending.method,
                                detail = outcome.message,
                            )
                        } else {
                            val code = if (outcome.cancelled) {
                                BrowserFirewallBridge.ERROR_USER_REJECTED
                            } else {
                                BrowserFirewallBridge.ERROR_UNTRUSTED_ORIGIN
                            }
                            attachedBridge?.sendError(pending.requestId, code, outcome.message)
                            _uiState.update {
                                it.copy(
                                    pendingRequest = null,
                                    isProcessingWallet = false,
                                    lastEventMessage = null,
                                    lastErrorMessage = normalizeBannerText(outcome.message),
                                )
                            }
                            if (outcome.cancelled) BrowserApprovalResult.Rejected(outcome.message)
                            else BrowserApprovalResult.Failed(outcome.message)
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            attachedBridge?.sendError(
                pending.requestId,
                BrowserFirewallBridge.ERROR_USER_REJECTED,
                "Wallet request was cancelled.",
            )
            _uiState.update {
                it.copy(
                    pendingRequest = null,
                    isProcessingWallet = false,
                    lastEventMessage = null,
                    lastErrorMessage = null,
                )
            }
            throw e
        } catch (e: Exception) {
            val msg = normalizeBannerText(e.message) ?: "Browser wallet operation failed."
            attachedBridge?.sendError(pending.requestId, BrowserFirewallBridge.ERROR_UNTRUSTED_ORIGIN, msg)
            _uiState.update {
                it.copy(
                    pendingRequest = null,
                    isProcessingWallet = false,
                    lastEventMessage = null,
                    lastErrorMessage = msg,
                )
            }
            BrowserApprovalResult.Failed(msg)
        }
    }

    fun clearMessages() {
        _uiState.update {
            if (it.lastEventMessage == null && it.lastErrorMessage == null) {
                it
            } else {
                it.copy(
                    lastEventMessage = null,
                    lastErrorMessage = null,
                )
            }
        }
    }

    fun rejectPendingRequest(reason: String = "User rejected the request.") {
        val pendingToReject = synchronized(requestLock) {
            val state = _uiState.value
            val pending = state.pendingRequest ?: return
            if (state.isProcessingWallet) {
                return
            }
            _uiState.update {
                it.copy(
                    pendingRequest = null,
                    isProcessingWallet = false,
                    lastEventMessage = normalizeBannerText(reason),
                    lastErrorMessage = null,
                )
            }
            pending
        }
        attachedBridge?.sendError(
            requestId = pendingToReject.requestId,
            code = BrowserFirewallBridge.ERROR_USER_REJECTED,
            message = reason.ifBlank { "User rejected the request." },
        )
    }

    private fun normalizeBannerText(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        internal fun decodeBase64Strict(raw: String?): ByteArray? {
            val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return runCatching { Base64.getDecoder().decode(clean) }.getOrNull()
        }

        internal fun formatMessagePreview(bytes: ByteArray): String {
            val utf8 = bytes.toString(Charsets.UTF_8)
            val printableCount = utf8.count { ch -> !ch.isISOControl() || ch == '\n' || ch == '\r' || ch == '\t' }
            return if (utf8.isNotEmpty() && printableCount * 10 >= utf8.length * 9) {
                utf8.take(512)
            } else {
                val hex = bytes.take(64).joinToString("") { "%02x".format(it) }
                "Binary payload (${bytes.size} bytes): 0x$hex${if (bytes.size > 64) "..." else ""}"
            }
        }
    }
}

@Composable
fun rememberBrowserFirewallController(
    walletManager: SeekerWalletManager,
    simulationOnlySession: Boolean = false,
): BrowserFirewallController = remember(walletManager, simulationOnlySession) {
    BrowserFirewallController(
        walletSigner = SeekerWalletManagerBrowserSigner(walletManager),
        simulationOnlySession = simulationOnlySession,
    )
}
