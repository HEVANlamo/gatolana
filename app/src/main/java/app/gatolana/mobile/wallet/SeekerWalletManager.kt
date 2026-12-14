package app.gatolana.mobile.wallet

import android.app.Application
import android.os.Build
import androidx.activity.ComponentActivity
import app.gatolana.mobile.BuildConfig
import app.gatolana.mobile.data.ApiResult
import app.gatolana.mobile.data.BuildVoteRequest
import app.gatolana.mobile.data.ConfirmationOutcome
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
import com.solanamobile.seekerconnect.StoredAuthorization
import com.solanamobile.seekerconnect.WalletAvailability
import com.solanamobile.seekerconnect.android.MwaSeekerLink
import com.solanamobile.seekerconnect.android.SharedPreferencesAuthorizationCache
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

/**
 * Abstraction over Seeker Connect / MWA 2.0 wallet operations so all signing,
 * combine-vs-2-step, verification refusal, cancellation, and confirmation flows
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
}

class SeekerConnectWalletBridge(
    application: Application,
    val dialogs: SeekerConnectDialogState,
    identityUri: String = BuildConfig.DAPP_IDENTITY_URI,
) : WalletAdapterBridge {

    private val identity = DappIdentity(
        name = "Gatolana",
        uri = identityUri.trimEnd('/'),
        icon = "favicon.png",
    )

    private val mwaLink = MwaSeekerLink(application)

    private val devnetClient = SeekerConnect(
        SeekerConnectConfig(
            identity = identity,
            chain = SolanaCluster.DEVNET.toMwaChainId(),
        ),
        mwaLink,
        SharedPreferencesAuthorizationCache(application, "gatolana_mwa_auth_devnet"),
        dialogs,
    )

    private val mainnetClient = SeekerConnect(
        SeekerConnectConfig(
            identity = identity,
            chain = SolanaCluster.MAINNET_BETA.toMwaChainId(),
        ),
        mwaLink,
        SharedPreferencesAuthorizationCache(application, "gatolana_mwa_auth_mainnet"),
        dialogs,
    )

    private fun clientFor(cluster: SolanaCluster): SeekerConnect<ComponentActivity> = when (cluster) {
        SolanaCluster.DEVNET -> devnetClient
        SolanaCluster.MAINNET_BETA -> mainnetClient
    }

    override fun walletAvailability(cluster: SolanaCluster): WalletAvailability =
        clientFor(cluster).walletAvailability()

    override suspend fun restore(cluster: SolanaCluster): StoredAuthorization? =
        clientFor(cluster).restore()

    override suspend fun connect(host: ComponentActivity?, cluster: SolanaCluster): StoredAuthorization {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA connection" }
        return clientFor(cluster).connect(activity)
    }

    override suspend fun disconnect(cluster: SolanaCluster) {
        clientFor(cluster).disconnect()
    }

    override suspend fun signAndSendTransaction(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        unsignedTxBytes: ByteArray,
    ): ByteArray {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA signing" }
        return clientFor(cluster).signAndSendTransactions(
            host = activity,
            payloads = listOf(unsignedTxBytes),
            options = SeekerSignAndSendOptions(
                commitment = "confirmed",
                skipPreflight = false,
            ),
        ).single()
    }

    override suspend fun signTransaction(
        host: ComponentActivity?,
        cluster: SolanaCluster,
        unsignedTxBytes: ByteArray,
    ): ByteArray {
        val activity = requireNotNull(host) { "ComponentActivity host is required for MWA signing" }
        return clientFor(cluster).signTransactions(
            host = activity,
            payloads = listOf(unsignedTxBytes),
        ).single()
    }
}

/**
 * Manages MWA 2.0 / Seeker Connect sessions (supporting FakeWallet, Seed Vault, Devnet & Mainnet),
 * enforces the Amendment v1.1 Independent Verification Gate before every signature,
 * executes strict combine-vs-2-step Squads rules, and tracks SubmissionState honestly.
 */
class SeekerWalletManager(
    private val bridge: WalletAdapterBridge,
    private val rpcClient: SolanaRpcClient,
    private val proxyApiClient: ProxyApiClient,
    private val verificationGate: IndependentVerificationGate = IndependentVerificationGate(rpcClient),
    val dialogs: SeekerConnectDialogState = SeekerConnectDialogState(),
    private val confirmationMaxAttempts: Int = 20,
    private val confirmationPollDelayMs: Long = 1_500L,
) {
    constructor(
        application: Application,
        rpcClient: SolanaRpcClient,
        proxyApiClient: ProxyApiClient,
        dialogs: SeekerConnectDialogState = SeekerConnectDialogState(),
    ) : this(
        bridge = SeekerConnectWalletBridge(application, dialogs),
        rpcClient = rpcClient,
        proxyApiClient = proxyApiClient,
        verificationGate = IndependentVerificationGate(rpcClient),
        dialogs = dialogs,
    )

    private val _walletState = MutableStateFlow(
        WalletSessionState(
            activeCluster = SolanaCluster.DEVNET,
            walletAvailability = runCatching { bridge.walletAvailability(SolanaCluster.DEVNET) }
                .getOrDefault(WalletAvailability.NONE),
        ),
    )
    val walletState: StateFlow<WalletSessionState> = _walletState.asStateFlow()

    private val _submissionState = MutableStateFlow(SubmissionState.IDLE)
    val submissionState: StateFlow<SubmissionState> = _submissionState.asStateFlow()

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
        _walletState.update { it.copy(isConnecting = true, lastError = null, activeCluster = cluster) }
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

    suspend fun disconnect() {
        val cluster = _walletState.value.activeCluster
        runCatching { bridge.disconnect(cluster) }
        _submissionState.value = SubmissionState.IDLE
        _walletState.update {
            it.copy(
                connectedAddress = null,
                accountLabel = null,
                walletUriBase = null,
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
                message = "Connect an MWA wallet (FakeWallet or Seed Vault) before signing.",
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

        // Build or obtain unsigned transaction bytes
        val unsignedTxBytes: ByteArray = try {
            when {
                wantsCombinedExecute -> {
                    // Request combined Approve + Execute from Worker; fall back cleanly to 2-step if >1,232B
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
                                // Oversized (> 1,232 bytes) or server could not combine -> explicit 2-step
                                requiresSecondStepExecute = true
                                buildLocalVoteTx(cluster, reviewedModel.multisigPda, txIndex, memberWallet, VoteAction.APPROVE)
                            }
                        }
                        is ApiResult.Failure -> {
                            // Worker unavailable for combined execute -> safe local Approve first (2-step)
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
                    // Amendment v1.1 P0: Prefer local Kotlin construction for APPROVE / REJECT / CANCEL!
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

        // Amendment v1.1 P0: Independent Verification Gate BEFORE MWA signing!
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

        return signBroadcastAndConfirm(
            host = host,
            cluster = cluster,
            unsignedTxBytes = unsignedTxBytes,
            combinedApproveAndExecute = effectiveCombinedExecute,
            requiresSecondStepExecute = requiresSecondStepExecute,
        )
    }

    /**
     * Priority C Fallback: Review and sign a locally constructed Devnet SOL transfer through MWA.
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

        val signatureBase58: String = try {
            if (_walletState.value.supportsSignAndSendTransactions) {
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
            if (_walletState.value.supportsSignAndSendTransactions &&
                e.code == SeekerConnectException.Code.WALLET_ERROR
            ) {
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

    private fun applyAuthorization(
        cluster: SolanaCluster,
        auth: StoredAuthorization?,
        availability: WalletAvailability,
    ) {
        val account = auth?.accounts?.firstOrNull()
        _walletState.update {
            it.copy(
                activeCluster = cluster,
                connectedAddress = account?.address,
                accountLabel = account?.label,
                walletUriBase = auth?.walletUriBase,
                walletAvailability = availability,
                supportsSignAndSendTransactions = auth?.capabilities?.supportsSignAndSendTransactions ?: true,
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
            "No MWA wallet installed. Install FakeWallet or Seed Vault to sign."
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
}
