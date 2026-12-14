package app.gatolana.mobile.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.data.NormalizedReviewModel
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.CopyableAddressRow
import app.gatolana.mobile.ui.components.ExecutionStateBadge
import app.gatolana.mobile.ui.components.ProposalStatusBadge
import app.gatolana.mobile.ui.components.SubmissionStateBadge
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitPillBadge
import app.gatolana.mobile.ui.components.SunlitSectionHeader
import app.gatolana.mobile.ui.components.TransactionCategoryPill
import app.gatolana.mobile.ui.components.copyTextToClipboard
import app.gatolana.mobile.ui.components.truncateAddress
import app.gatolana.mobile.ui.theme.SunlitMonoStyle
import app.gatolana.mobile.ui.theme.SunlitPalette
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Pure UI models for [TechnicalDetailsScreen].
 * Depends solely on frozen [app.gatolana.mobile.data.Models] contracts.
 */
data class DecodedAccountRow(
    val address: String,
    val label: String? = null,
    val isSigner: Boolean = false,
    val isWritable: Boolean = false,
    val isFromAlt: Boolean = false,
)

data class DecodedInstructionDetail(
    val index: Int,
    val programId: String,
    val programName: String? = null,
    val instructionName: String? = null,
    val dataHex: String = "",
    val dataByteLength: Int = 0,
    val accounts: List<DecodedAccountRow> = emptyList(),
    val decodedFields: Map<String, String> = emptyMap(),
)

data class LocalValidationCheckItem(
    val name: String,
    val passed: Boolean,
    val detail: String,
)

data class TechnicalDetailsUiState(
    val review: NormalizedReviewModel? = null,
    val instructions: List<DecodedInstructionDetail> = emptyList(),
    val accountKeys: List<DecodedAccountRow> = emptyList(),
    val signers: List<String> = emptyList(),
    val validationChecks: List<LocalValidationCheckItem> = emptyList(),
    val rawJsonSummary: String? = null,
    val serializedByteLength: Int? = null,
)

private val TechnicalPrettyJson = Json {
    prettyPrint = true
    encodeDefaults = true
}

private fun knownProgramLabel(programId: String): String? = when (programId) {
    "11111111111111111111111111111111" -> "System Program"
    "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA" -> "SPL Token Program"
    "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb" -> "SPL Token-2022 Program"
    "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL" -> "Associated Token Account"
    "SQDS4ep65T869zMMBKyuUq6aD6EgTu8psMjkvj52pCf" -> "Squads v4 Multisig"
    "ComputeBudget111111111111111111111111111111" -> "Compute Budget"
    "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr" -> "SPL Memo v2"
    else -> null
}

private fun synthesizeDefaultChecks(
    review: NormalizedReviewModel,
    serializedByteLength: Int?,
): List<LocalValidationCheckItem> {
    val checks = mutableListOf<LocalValidationCheckItem>()
    checks += LocalValidationCheckItem(
        name = "Independent On-Chain Verification",
        passed = review.verifiedLocallyOnDevice,
        detail = if (review.verifiedLocallyOnDevice) {
            "Proposal accounts and instructions were decoded locally on Android from Solana RPC."
        } else {
            "Currently showing server snapshot; complete local on-chain decoding before signing."
        },
    )
    checks += LocalValidationCheckItem(
        name = "Squads v4 Proposal Freshness",
        passed = !review.lifecycle.isStale,
        detail = if (!review.lifecycle.isStale) {
            "Proposal index #${review.transactionIndex} is active (above staleTransactionIndex)."
        } else {
            "Proposal is marked stale (transactionIndex <= staleTransactionIndex). Proposals approved before becoming stale may still execute."
        },
    )
    checks += LocalValidationCheckItem(
        name = "Member Voting / Execution Authority",
        passed = review.lifecycle.memberPermissions.canVote || review.lifecycle.memberPermissions.canExecute,
        detail = "Initiate=${review.lifecycle.memberPermissions.canInitiate}, " +
            "Vote=${review.lifecycle.memberPermissions.canVote}, " +
            "Execute=${review.lifecycle.memberPermissions.canExecute}",
    )
    if (serializedByteLength != null) {
        checks += LocalValidationCheckItem(
            name = "Solana Wire Size Limit (<= 1,232 bytes)",
            passed = serializedByteLength <= 1232,
            detail = "$serializedByteLength / 1,232 serialized wire bytes.",
        )
    }
    return checks
}

private fun buildHumanSummary(
    review: NormalizedReviewModel,
    instructions: List<DecodedInstructionDetail>,
    validationChecks: List<LocalValidationCheckItem>,
): String = buildString {
    appendLine("Gatolana Technical Verification Summary")
    appendLine("Cluster: ${review.cluster.name}")
    appendLine("Category: ${review.category.name}")
    appendLine("Headline: ${review.headline}")
    appendLine("Verified Locally On Device: ${review.verifiedLocallyOnDevice}")
    appendLine("Multisig PDA: ${review.multisigPda}")
    appendLine("Vault PDA: ${review.vaultPda}")
    appendLine("Proposal PDA: ${review.proposalPda} (Index #${review.transactionIndex})")
    appendLine(
        "Squads Lifecycle: status=${review.lifecycle.proposalStatus}, " +
            "exec=${review.lifecycle.executionState}, " +
            "submission=${review.lifecycle.submissionState}, " +
            "approvals=${review.lifecycle.approvalsCount}/${review.lifecycle.threshold}, " +
            "isStale=${review.lifecycle.isStale}, hasVoted=${review.lifecycle.hasVoted}",
    )
    appendLine("Programs (${review.programIds.size}): ${review.programIds.joinToString(", ")}")
    appendLine("Decoded Instructions: ${instructions.size}")
    appendLine("Local Checks Passed: ${validationChecks.count { it.passed }}/${validationChecks.size}")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TechnicalDetailsScreen(
    state: TechnicalDetailsUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val review = state.review

    val resolvedChecks = remember(state.validationChecks, review, state.serializedByteLength) {
        if (state.validationChecks.isNotEmpty()) {
            state.validationChecks
        } else if (review != null) {
            synthesizeDefaultChecks(review, state.serializedByteLength)
        } else {
            emptyList()
        }
    }

    val resolvedAccounts = remember(state.accountKeys, state.instructions, review) {
        if (state.accountKeys.isNotEmpty()) {
            state.accountKeys
        } else if (state.instructions.isNotEmpty()) {
            state.instructions.flatMap { it.accounts }.distinctBy { it.address }
        } else if (review != null) {
            buildList {
                add(DecodedAccountRow(review.multisigPda, label = "Multisig PDA"))
                add(DecodedAccountRow(review.vaultPda, label = "Vault PDA", isWritable = true))
                add(DecodedAccountRow(review.proposalPda, label = "Proposal PDA", isWritable = true))
                review.assetChanges.forEach { asset ->
                    add(DecodedAccountRow(asset.mint, label = "Mint (${asset.symbol ?: "SPL"})"))
                    asset.sourceAccount?.let { add(DecodedAccountRow(it, label = "Source", isWritable = true)) }
                    asset.destinationAccount?.let { add(DecodedAccountRow(it, label = "Destination", isWritable = true)) }
                }
                (review.existingTokenPermissions + review.proposalPermissionChanges).forEach { perm ->
                    perm.authorityAddress?.let { add(DecodedAccountRow(it, label = "Authority (${perm.kind})")) }
                }
            }.distinctBy { it.address }
        } else {
            emptyList()
        }
    }

    val resolvedSigners = remember(state.signers, resolvedAccounts) {
        if (state.signers.isNotEmpty()) {
            state.signers
        } else {
            resolvedAccounts.filter { it.isSigner }.map { it.address }.distinct()
        }
    }

    val jsonString = remember(state.rawJsonSummary, review) {
        state.rawJsonSummary?.takeIf { it.isNotBlank() }
            ?: review?.let { runCatching { TechnicalPrettyJson.encodeToString(it) }.getOrNull() }
            ?: "{}"
    }

    var copiedJson by remember { mutableStateOf(false) }
    var copiedSummary by remember { mutableStateOf(false) }
    var jsonExpanded by rememberSaveable { mutableStateOf(true) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = SunlitPalette.Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Technical Details",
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
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SunlitPalette.Surface,
                    titleContentColor = SunlitPalette.TextPrimary,
                ),
            )
        },
    ) { innerPadding ->
        if (review == null && state.instructions.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(20.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SunlitCard {
                    Text("No Technical Payload Loaded", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Open a Squads proposal or transaction review first to inspect byte-decoded instructions, signers, and local verification checks.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SunlitPalette.TextSecondary,
                    )
                    OutlinedButton(onClick = onBack, shape = RoundedCornerShape(12.dp)) {
                        Text("Back")
                    }
                }
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Local Validation Check Status
            SunlitCard {
                SunlitSectionHeader(
                    title = "Local Validation Checks",
                    subtitle = "${resolvedChecks.count { it.passed }}/${resolvedChecks.size} checks passed on device",
                    icon = Icons.Rounded.VerifiedUser,
                    iconTint = if (resolvedChecks.all { it.passed }) SunlitPalette.Positive else SunlitPalette.Warning,
                )

                resolvedChecks.forEach { check ->
                    val fg = if (check.passed) SunlitPalette.Positive else SunlitPalette.Critical
                    val bg = if (check.passed) SunlitPalette.PositiveSoft else SunlitPalette.CriticalSoft
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = bg,
                        border = BorderStroke(1.dp, fg.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = if (check.passed) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = if (check.passed) "Passed" else "Attention required",
                                tint = fg,
                                modifier = Modifier.size(16.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = check.name,
                                    style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
                                )
                                Text(
                                    text = check.detail,
                                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                                )
                            }
                        }
                    }
                }
            }

            // 2. Squads v4 ProposalStatus / ExecutionState / MemberPermissions / isStale Details
            if (review != null) {
                val lc = review.lifecycle
                SunlitCard {
                    SunlitSectionHeader(
                        title = "Squads v4 Lifecycle & Permissions",
                        subtitle = "Independent state dimensions (Amendment v1.1)",
                        icon = Icons.Rounded.AccountTree,
                        iconTint = SunlitPalette.Action,
                        trailing = {
                            ClusterBadge(cluster = review.cluster, isDevnetDemo = review.isDevnetDemo)
                        },
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ProposalStatusBadge(status = lc.proposalStatus)
                        ExecutionStateBadge(state = lc.executionState)
                        SubmissionStateBadge(state = lc.submissionState)
                        TransactionCategoryPill(category = review.category)
                    }

                    HorizontalDivider(color = SunlitPalette.Border)

                    // MemberPermissions explicitly broken down
                    Text(
                        text = "MemberPermissions",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BooleanPermissionChip("canInitiate", lc.memberPermissions.canInitiate)
                        BooleanPermissionChip("canVote", lc.memberPermissions.canVote)
                        BooleanPermissionChip("canExecute", lc.memberPermissions.canExecute)
                    }

                    HorizontalDivider(color = SunlitPalette.Border)

                    // Key-value lifecycle properties
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SunlitPalette.SurfaceSubtle,
                        border = BorderStroke(1.dp, SunlitPalette.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            TechKeyValueRow("ProposalStatus", lc.proposalStatus.name)
                            TechKeyValueRow("ExecutionState", lc.executionState.name)
                            TechKeyValueRow("SubmissionState", lc.submissionState.name)
                            TechKeyValueRow(
                                "isStale",
                                if (lc.isStale) "true (index <= staleTransactionIndex)" else "false",
                                highlightWarning = lc.isStale,
                            )
                            TechKeyValueRow("hasVoted", lc.hasVoted.toString())
                            TechKeyValueRow("Threshold / Approvals", "${lc.approvalsCount} / ${lc.threshold}")
                            TechKeyValueRow("Rejections / Cancellations", "${lc.rejectionsCount} / ${lc.cancellationsCount}")
                            TechKeyValueRow("Timelock", "${lc.timeLockSeconds}s")
                            lc.unlockTimestampSec?.let { unlockTs ->
                                TechKeyValueRow("Unlock Timestamp (sec)", unlockTs.toString())
                            }
                            state.serializedByteLength?.let { sizeBytes ->
                                TechKeyValueRow(
                                    "Serialized Wire Size",
                                    "$sizeBytes / 1,232 bytes",
                                    highlightWarning = sizeBytes > 1232,
                                )
                            }
                        }
                    }

                    CopyableAddressRow(label = "Multisig PDA", address = review.multisigPda)
                    CopyableAddressRow(label = "Vault PDA", address = review.vaultPda)
                    CopyableAddressRow(label = "Proposal PDA", address = review.proposalPda)
                    TechKeyValueRow("Transaction Index", "#${review.transactionIndex}")
                }
            }

            // 3. Full Byte-Decoded Instructions
            SunlitCard {
                SunlitSectionHeader(
                    title = "Decoded Instructions",
                    subtitle = if (state.instructions.isNotEmpty()) {
                        "${state.instructions.size} byte-decoded instruction(s)"
                    } else {
                        "${review?.programIds?.size ?: 0} program(s) referenced in proposal"
                    },
                    icon = Icons.Rounded.Code,
                    iconTint = SunlitPalette.Action,
                )

                if (state.instructions.isNotEmpty()) {
                    state.instructions.forEach { ix ->
                        DecodedInstructionCard(instruction = ix)
                    }
                } else if (review != null && review.programIds.isNotEmpty()) {
                    review.programIds.forEachIndexed { idx, programId ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SunlitPalette.SurfaceSubtle,
                            border = BorderStroke(1.dp, SunlitPalette.Border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "Program #${idx + 1} · ${knownProgramLabel(programId) ?: "Custom Program"}",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                CopyableAddressRow(label = "Program ID", address = programId)
                            }
                        }
                    }
                } else {
                    Text(
                        text = "No instruction bytes attached to this review snapshot.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            // 4. Accounts & Signers
            SunlitCard {
                SunlitSectionHeader(
                    title = "Accounts & Signers",
                    subtitle = "${resolvedSigners.size} signer(s) · ${resolvedAccounts.size} account(s)",
                    icon = Icons.Rounded.Key,
                    iconTint = SunlitPalette.Positive,
                )

                if (resolvedSigners.isNotEmpty()) {
                    Text(
                        text = "Signers",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    resolvedSigners.forEachIndexed { index, signer ->
                        CopyableAddressRow(label = "Signer #${index + 1}", address = signer)
                    }
                    HorizontalDivider(color = SunlitPalette.Border)
                }

                if (resolvedAccounts.isEmpty()) {
                    Text(
                        text = "No resolved accounts available.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    resolvedAccounts.forEachIndexed { idx, account ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SunlitPalette.SurfaceSubtle,
                            border = BorderStroke(1.dp, SunlitPalette.Border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = account.label ?: "Account #$idx",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (account.isSigner) {
                                            SunlitPillBadge(
                                                text = "SIGNER",
                                                textColor = SunlitPalette.Action,
                                                containerColor = SunlitPalette.ActionSoft,
                                            )
                                        }
                                        if (account.isWritable) {
                                            SunlitPillBadge(
                                                text = "WRITABLE",
                                                textColor = SunlitPalette.Warning,
                                                containerColor = SunlitPalette.WarningSoft,
                                            )
                                        }
                                        if (account.isFromAlt) {
                                            SunlitPillBadge(
                                                text = "ALT",
                                                textColor = SunlitPalette.Positive,
                                                containerColor = SunlitPalette.PositiveSoft,
                                            )
                                        }
                                    }
                                }
                                CopyableAddressRow(label = "Address", address = account.address)
                            }
                        }
                    }
                }
            }

            // 5. Copyable JSON / Technical Summary
            SunlitCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { jsonExpanded = !jsonExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SunlitSectionHeader(
                        title = "Copyable JSON & Summary",
                        subtitle = "Export full decoded review state for audit",
                        icon = Icons.Rounded.DataObject,
                        iconTint = SunlitPalette.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (jsonExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "Toggle JSON view",
                        tint = SunlitPalette.TextSecondary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            copiedJson = copyTextToClipboard(context, "Gatolana Review JSON", jsonString)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SunlitPalette.Action,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(
                            imageVector = if (copiedJson) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (copiedJson) "JSON Copied" else "Copy JSON")
                    }

                    if (review != null) {
                        OutlinedButton(
                            onClick = {
                                val summary = buildHumanSummary(review, state.instructions, resolvedChecks)
                                copiedSummary = copyTextToClipboard(context, "Gatolana Summary", summary)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 10.dp),
                            border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                        ) {
                            Icon(
                                imageVector = if (copiedSummary) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                tint = if (copiedSummary) SunlitPalette.Positive else SunlitPalette.TextPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (copiedSummary) "Summary Copied" else "Copy Summary",
                                color = if (copiedSummary) SunlitPalette.Positive else SunlitPalette.TextPrimary,
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = jsonExpanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SunlitPalette.SurfaceSubtle)
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = jsonString,
                            style = SunlitMonoStyle,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DecodedInstructionCard(instruction: DecodedInstructionDetail) {
    val context = LocalContext.current
    var expanded by rememberSaveable(instruction.index) { mutableStateOf(true) }
    var copiedHex by remember(instruction.dataHex) { mutableStateOf(false) }

    val resolvedProgramName = instruction.programName?.takeIf { it.isNotBlank() }
        ?: knownProgramLabel(instruction.programId)
        ?: "Program"

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SunlitPalette.SurfaceSubtle,
        border = BorderStroke(1.dp, SunlitPalette.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "#${instruction.index + 1} · $resolvedProgramName",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (!instruction.instructionName.isNullOrBlank()) {
                        Text(
                            text = instruction.instructionName,
                            style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.Action),
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (instruction.dataByteLength > 0) {
                        SunlitPillBadge(
                            text = "${instruction.dataByteLength}B",
                            textColor = SunlitPalette.TextSecondary,
                            containerColor = SunlitPalette.Surface,
                            borderColor = SunlitPalette.Border,
                        )
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = SunlitPalette.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CopyableAddressRow(label = "Program ID", address = instruction.programId)

                    if (instruction.decodedFields.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SunlitPalette.Surface,
                            border = BorderStroke(1.dp, SunlitPalette.Border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                instruction.decodedFields.forEach { (k, v) ->
                                    TechKeyValueRow(label = k, value = v)
                                }
                            }
                        }
                    }

                    if (instruction.dataHex.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Instruction Data (Hex)",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Row(
                                    modifier = Modifier.clickable {
                                        copiedHex = copyTextToClipboard(
                                            context,
                                            "Instruction #${instruction.index + 1} Hex",
                                            instruction.dataHex,
                                        )
                                    },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = if (copiedHex) "Copied" else "Copy Hex",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = if (copiedHex) SunlitPalette.Positive else SunlitPalette.Action,
                                        ),
                                    )
                                    Icon(
                                        imageVector = if (copiedHex) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy hex",
                                        tint = if (copiedHex) SunlitPalette.Positive else SunlitPalette.Action,
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SunlitPalette.Surface)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(8.dp),
                            ) {
                                Text(
                                    text = instruction.dataHex,
                                    style = SunlitMonoStyle,
                                )
                            }
                        }
                    }

                    if (instruction.accounts.isNotEmpty()) {
                        Text(
                            text = "Accounts (${instruction.accounts.size})",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        instruction.accounts.forEachIndexed { accIdx, acc ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = acc.label ?: "[$accIdx] ${truncateAddress(acc.address, 5, 4)}",
                                    style = SunlitMonoStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (acc.isSigner) {
                                        SunlitPillBadge(
                                            text = "S",
                                            textColor = SunlitPalette.Action,
                                            containerColor = SunlitPalette.ActionSoft,
                                        )
                                    }
                                    if (acc.isWritable) {
                                        SunlitPillBadge(
                                            text = "W",
                                            textColor = SunlitPalette.Warning,
                                            containerColor = SunlitPalette.WarningSoft,
                                        )
                                    }
                                    if (acc.isFromAlt) {
                                        SunlitPillBadge(
                                            text = "ALT",
                                            textColor = SunlitPalette.Positive,
                                            containerColor = SunlitPalette.PositiveSoft,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BooleanPermissionChip(
    name: String,
    allowed: Boolean,
) {
    SunlitPillBadge(
        text = "$name: ${if (allowed) "YES" else "NO"}",
        textColor = if (allowed) SunlitPalette.Positive else SunlitPalette.TextSecondary,
        containerColor = if (allowed) SunlitPalette.PositiveSoft else SunlitPalette.SurfaceSubtle,
        icon = if (allowed) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
    )
}

@Composable
private fun TechKeyValueRow(
    label: String,
    value: String,
    highlightWarning: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = SunlitPalette.TextSecondary,
            modifier = Modifier.padding(end = 10.dp),
        )
        Text(
            text = value,
            style = SunlitMonoStyle.copy(
                fontWeight = if (highlightWarning) FontWeight.SemiBold else FontWeight.Normal,
                color = if (highlightWarning) SunlitPalette.Warning else SunlitPalette.TextPrimary,
            ),
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}
