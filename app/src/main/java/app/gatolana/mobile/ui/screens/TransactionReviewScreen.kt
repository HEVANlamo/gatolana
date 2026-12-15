package app.gatolana.mobile.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.data.ExecutionState
import app.gatolana.mobile.data.NormalizedReviewModel
import app.gatolana.mobile.data.ProposalLifecycleModel
import app.gatolana.mobile.data.ProposalStatus
import app.gatolana.mobile.data.SubmissionState
import app.gatolana.mobile.ui.components.AssetChangesCard
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.CopyableAddressRow
import app.gatolana.mobile.ui.components.ExecutionStateBadge
import app.gatolana.mobile.ui.components.MarketQualityCard
import app.gatolana.mobile.ui.components.PermissionChangesCard
import app.gatolana.mobile.ui.components.ProposalStatusBadge
import app.gatolana.mobile.ui.components.SubmissionStateBadge
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitPillBadge
import app.gatolana.mobile.ui.components.TransactionCategoryPill
import app.gatolana.mobile.ui.theme.SunlitPalette

/**
 * Pure UI state contract for [TransactionReviewScreen].
 * Depends solely on frozen [app.gatolana.mobile.data.Models] contracts.
 */
data class TransactionReviewUiState(
    val review: NormalizedReviewModel? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val connectedWalletAddress: String? = null,
    val canCombineApproveAndExecute: Boolean? = null,
    val localValidationWarnings: List<String> = emptyList(),
    val isSquadsProposal: Boolean? = null,
)

/**
 * Determines whether a combined approve+execute transaction is eligible according to
 * Squads v4 lifecycle rules (threshold met on this vote, timelock == 0, canExecute).
 */
fun isApproveAndExecuteEligible(lifecycle: ProposalLifecycleModel): Boolean {
    if (lifecycle.proposalStatus != ProposalStatus.ACTIVE) return false
    if (!lifecycle.memberPermissions.canVote || !lifecycle.memberPermissions.canExecute) return false
    if (lifecycle.timeLockSeconds > 0L) return false
    if (lifecycle.isStale) return false
    return (lifecycle.approvalsCount + 1) >= lifecycle.threshold
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionReviewScreen(
    state: TransactionReviewUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit = {},
    onOpenTechnicalDetails: () -> Unit,
    onReject: () -> Unit,
    onApprove: (includeExecute: Boolean) -> Unit,
    onExecuteOnly: () -> Unit = {},
    onConnectWallet: () -> Unit = {},
    onOpenUrl: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val review = state.review
    val isSquadsFlow = state.isSquadsProposal ?: (
        review != null && (review.transactionIndex != "0" || review.multisigPda != review.proposalPda)
        )

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = SunlitPalette.Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Review transaction",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = SunlitPalette.TextPrimary,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !state.isLoading) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh review",
                            tint = SunlitPalette.TextPrimary,
                        )
                    }
                    if (review != null) {
                        TextButton(onClick = onOpenTechnicalDetails) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                tint = SunlitPalette.Action,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Details",
                                style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.Action),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SunlitPalette.Surface,
                    titleContentColor = SunlitPalette.TextPrimary,
                ),
            )
        },
        bottomBar = {
            if (review != null) {
                DecisionActionBar(
                    review = review,
                    isSquadsFlow = isSquadsFlow,
                    connectedWalletAddress = state.connectedWalletAddress,
                    canCombineApproveAndExecute = state.canCombineApproveAndExecute
                        ?: (isSquadsFlow && isApproveAndExecuteEligible(review.lifecycle)),
                    onReject = onReject,
                    onApprove = onApprove,
                    onExecuteOnly = onExecuteOnly,
                    onConnectWallet = onConnectWallet,
                )
            }
        },
    ) { innerPadding ->
        when {
            state.isLoading && review == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = SunlitPalette.Action)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Verifying on-chain...",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }

            review == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SunlitCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (state.errorMessage != null) SunlitPalette.Critical else SunlitPalette.TextSecondary,
                            )
                            Text(
                                text = if (state.errorMessage != null) "Unable to load transaction" else "No transaction selected",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = state.errorMessage
                                ?: "Scan a QR code or open a transaction from Home.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SunlitPalette.TextSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onBack,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Back")
                            }
                            if (state.errorMessage != null) {
                                Button(
                                    onClick = onRefresh,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SunlitPalette.Action,
                                        contentColor = Color.White,
                                    ),
                                ) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Clean Header Summary Card: Title + Network + Approval Status
                    SunlitCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isSquadsFlow) "Proposal #${review.transactionIndex}" else "Transaction",
                                style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextSecondary),
                            )
                            ClusterBadge(
                                cluster = review.cluster,
                                isDevnetDemo = false,
                            )
                        }

                        Text(
                            text = review.headline,
                            style = MaterialTheme.typography.headlineSmall,
                        )

                        if (isSquadsFlow) {
                            val lc = review.lifecycle
                            val statusText = when (lc.proposalStatus) {
                                ProposalStatus.EXECUTED -> "Executed"
                                ProposalStatus.REJECTED -> "Rejected"
                                ProposalStatus.CANCELLED -> "Cancelled"
                                ProposalStatus.APPROVED -> "Approved (${lc.approvalsCount}/${lc.threshold})"
                                ProposalStatus.ACTIVE -> "${lc.approvalsCount} of ${lc.threshold} approvals"
                                ProposalStatus.DRAFT -> "Draft"
                                ProposalStatus.UNKNOWN -> "Unknown status"
                            }
                            val (statusFg, statusBg) = when (lc.proposalStatus) {
                                ProposalStatus.EXECUTED, ProposalStatus.APPROVED ->
                                    SunlitPalette.Positive to SunlitPalette.PositiveSoft
                                ProposalStatus.REJECTED, ProposalStatus.CANCELLED ->
                                    SunlitPalette.Critical to SunlitPalette.CriticalSoft
                                else -> SunlitPalette.Action to SunlitPalette.ActionSoft
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SunlitPillBadge(
                                    text = statusText,
                                    textColor = statusFg,
                                    containerColor = statusBg,
                                )
                                if (lc.rejectionsCount > 0) {
                                    SunlitPillBadge(
                                        text = "${lc.rejectionsCount} rejected",
                                        textColor = SunlitPalette.Critical,
                                        containerColor = SunlitPalette.CriticalSoft,
                                    )
                                }
                                if (lc.isStale) {
                                    SunlitPillBadge(
                                        text = "Expired",
                                        textColor = SunlitPalette.Warning,
                                        containerColor = SunlitPalette.WarningSoft,
                                    )
                                }
                                if (lc.timeLockSeconds > 0L) {
                                    SunlitPillBadge(
                                        text = "Timelock ${lc.timeLockSeconds}s",
                                        textColor = SunlitPalette.Warning,
                                        containerColor = SunlitPalette.WarningSoft,
                                        icon = Icons.Rounded.Schedule,
                                    )
                                }
                                if (!lc.memberPermissions.canExecute && lc.memberPermissions.canVote) {
                                    SunlitPillBadge(
                                        text = "Vote only",
                                        textColor = SunlitPalette.Warning,
                                        containerColor = SunlitPalette.WarningSoft,
                                    )
                                }
                            }
                        }
                    }

                    // Show top Risks card only for non-permission warnings (local verification / unknown program / stale)
                    val permissionAlreadyShown = review.existingTokenPermissions.isNotEmpty() ||
                        review.proposalPermissionChanges.isNotEmpty()
                    val filteredWarnings = if (permissionAlreadyShown) {
                        state.localValidationWarnings.distinct()
                    } else {
                        (state.localValidationWarnings + review.warnings).distinct()
                    }
                    if (filteredWarnings.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SunlitPalette.CriticalSoft,
                            border = BorderStroke(1.dp, SunlitPalette.Critical.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = SunlitPalette.Critical,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = "Risks (${filteredWarnings.size})",
                                        style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.Critical),
                                    )
                                }
                                filteredWarnings.forEach { warning ->
                                    Text(
                                        text = "• $warning",
                                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                                    )
                                }
                            }
                        }
                    }

                    // A. Asset Changes
                    AssetChangesCard(
                        category = review.category,
                        assetChanges = review.assetChanges,
                        isDevnetDemo = review.isDevnetDemo,
                    )

                    // Show Risks & Permissions right after Assets when proposal has permission changes or critical risks
                    val hasUrgentPermissions = review.proposalPermissionChanges.isNotEmpty() ||
                        review.existingTokenPermissions.any {
                            it.severity == app.gatolana.mobile.data.RiskSeverity.CRITICAL ||
                                it.severity == app.gatolana.mobile.data.RiskSeverity.HIGH
                        }
                    if (hasUrgentPermissions) {
                        PermissionChangesCard(
                            existingTokenPermissions = review.existingTokenPermissions,
                            proposalPermissionChanges = review.proposalPermissionChanges,
                        )
                    }

                    // B. Market Quality (CoinGecko — honest missing price, clickable attribution)
                    MarketQualityCard(
                        marketQuality = review.marketQuality,
                        attribution = review.attribution,
                        onOpenUrl = onOpenUrl,
                    )

                    // C. Permission Changes (when no urgent risks, keep below Market Data)
                    if (!hasUrgentPermissions) {
                        PermissionChangesCard(
                            existingTokenPermissions = review.existingTokenPermissions,
                            proposalPermissionChanges = review.proposalPermissionChanges,
                        )
                    }

                    // Link to Technical Details screen
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenTechnicalDetails),
                        shape = RoundedCornerShape(14.dp),
                        color = SunlitPalette.Surface,
                        border = BorderStroke(1.dp, SunlitPalette.Border),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Code,
                                    contentDescription = null,
                                    tint = SunlitPalette.Action,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column {
                                    Text(
                                        text = "Technical details",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        text = "Instructions, accounts & JSON",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = "Open Technical Details",
                                tint = SunlitPalette.Action,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun DecisionActionBar(
    review: NormalizedReviewModel,
    isSquadsFlow: Boolean,
    connectedWalletAddress: String?,
    canCombineApproveAndExecute: Boolean,
    onReject: () -> Unit,
    onApprove: (includeExecute: Boolean) -> Unit,
    onExecuteOnly: () -> Unit,
    onConnectWallet: () -> Unit,
) {
    val lc = review.lifecycle
    val isSubmitting = lc.submissionState == SubmissionState.AWAITING_WALLET ||
        lc.submissionState == SubmissionState.SUBMITTED
    val isWalletConnected = !connectedWalletAddress.isNullOrBlank()
    val canVoteNow = isWalletConnected &&
        lc.proposalStatus == ProposalStatus.ACTIVE &&
        lc.memberPermissions.canVote &&
        !lc.isStale &&
        !isSubmitting
    val canExecuteStandalone = isSquadsFlow && isWalletConnected &&
        lc.executionState == ExecutionState.EXECUTABLE &&
        lc.memberPermissions.canExecute &&
        !isSubmitting

    Surface(
        color = SunlitPalette.Surface,
        border = BorderStroke(1.dp, SunlitPalette.Border),
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Live SubmissionState indicator when non-IDLE
            if (lc.submissionState != SubmissionState.IDLE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = SunlitPalette.Action,
                            )
                        }
                        Text(
                            text = when (lc.submissionState) {
                                SubmissionState.AWAITING_WALLET -> "Waiting for wallet signature..."
                                SubmissionState.SUBMITTED -> "Submitted — awaiting confirmation..."
                                SubmissionState.CONFIRMED -> "Confirmed on chain"
                                SubmissionState.USER_CANCELLED -> "Cancelled in wallet"
                                SubmissionState.CONFIRMATION_UNKNOWN -> "Status unknown — check Explorer"
                                SubmissionState.FAILED -> "Submission failed"
                                SubmissionState.IDLE -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    SubmissionStateBadge(state = lc.submissionState)
                }
            }

            if (!isWalletConnected) {
                Button(
                    onClick = onConnectWallet,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SunlitPalette.Action,
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AccountBalanceWallet,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Connect wallet")
                }
            } else if (!isSquadsFlow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onReject,
                        enabled = !isSubmitting,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                    ) {
                        Text(
                            text = "Cancel",
                            color = SunlitPalette.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    Button(
                        onClick = { onApprove(false) },
                        enabled = !isSubmitting,
                        modifier = Modifier.weight(1.4f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SunlitPalette.Action,
                            contentColor = Color.White,
                            disabledContainerColor = SunlitPalette.Border,
                            disabledContentColor = SunlitPalette.TextSecondary,
                        ),
                    ) {
                        Text(
                            text = "Continue to wallet",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            } else {
                // Helper notice when actions are constrained by Squads v4 rules
                val constraintNote = when {
                    lc.proposalStatus == ProposalStatus.EXECUTED ->
                        "Already executed on chain."
                    lc.proposalStatus == ProposalStatus.REJECTED ->
                        "Already rejected on chain."
                    lc.proposalStatus == ProposalStatus.CANCELLED ->
                        "Cancelled."
                    lc.executionState == ExecutionState.TIMELOCK_PENDING ->
                        "Approved — unlocks in ${lc.timeLockSeconds}s."
                    lc.proposalStatus == ProposalStatus.APPROVED && !lc.memberPermissions.canExecute ->
                        "Approved. Your wallet cannot execute proposals."
                    lc.isStale && lc.executionState == ExecutionState.EXECUTABLE ->
                        "Approved before expiry — still executable."
                    lc.isStale ->
                        "Expired — can no longer receive votes."
                    !lc.memberPermissions.canVote && lc.proposalStatus == ProposalStatus.ACTIVE ->
                        "Connected wallet cannot vote on this vault."
                    else -> null
                }

                if (constraintNote != null) {
                    Text(
                        text = constraintNote,
                        style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.Warning),
                    )
                }

                // Standalone Execute button when proposal is already APPROVED & EXECUTABLE
                if (canExecuteStandalone) {
                    Button(
                        onClick = onExecuteOnly,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SunlitPalette.Positive,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Execute Proposal",
                            style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                        )
                    }
                }

                // Primary Reject / Approve (+ Execute when eligible) row
                if (lc.proposalStatus == ProposalStatus.ACTIVE || !canExecuteStandalone) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onReject,
                            enabled = canVoteNow,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 13.dp),
                            border = BorderStroke(
                                1.2.dp,
                                if (canVoteNow) SunlitPalette.Critical else SunlitPalette.Border,
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (canVoteNow) SunlitPalette.CriticalSoft else SunlitPalette.SurfaceSubtle,
                                contentColor = SunlitPalette.Critical,
                                disabledContentColor = SunlitPalette.TextSecondary,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Block,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Reject",
                                color = if (canVoteNow) SunlitPalette.Critical else SunlitPalette.TextSecondary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        Button(
                            onClick = { onApprove(canCombineApproveAndExecute) },
                            enabled = canVoteNow,
                            modifier = Modifier.weight(1.35f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 13.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SunlitPalette.Action,
                                contentColor = Color.White,
                                disabledContainerColor = SunlitPalette.Border,
                                disabledContentColor = SunlitPalette.TextSecondary,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = if (canVoteNow) Color.White else SunlitPalette.TextSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (canCombineApproveAndExecute) {
                                    "Approve & Execute"
                                } else {
                                    "Approve"
                                },
                                color = if (canVoteNow) Color.White else SunlitPalette.TextSecondary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}
