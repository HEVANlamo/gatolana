package app.gatolana.mobile.solana.review

import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.solana.squads.Base58Codec
import app.gatolana.mobile.solana.squads.BorshReader
import app.gatolana.mobile.solana.squads.SquadsConstants
import java.util.Locale

/**
 * Wait-free snapshot of on-chain SPL / Token-2022 Mint permissions and extensions.
 * Matches exact `spl_token_2022::extension::ExtensionType` numeric tags (`1, 6, 9, 12, 14, 18, 21, 23`)
 * so it integrates directly with Agent 1's `Token2022Inspector` or raw on-chain Mint bytes.
 */
data class MintPermissionSnapshot(
    val mintAddress: String,
    val tokenProgram: String,
    val decimals: Int,
    val supply: ULong,
    val isInitialized: Boolean = true,
    val mintAuthority: String? = null,
    val freezeAuthority: String? = null,
    // ExtensionType tag 1: TransferFeeConfig
    val transferFeeBps: Int? = null,
    val maximumFeeRaw: String? = null,
    val transferFeeConfigAuthority: String? = null,
    val withdrawWithheldAuthority: String? = null,
    // ExtensionType tag 6: DefaultAccountState (0=Uninitialized, 1=Initialized, 2=Frozen)
    val defaultAccountState: Int? = null,
    // ExtensionType tag 9: NonTransferable
    val isNonTransferable: Boolean = false,
    // ExtensionType tag 12: PermanentDelegate
    val permanentDelegate: String? = null,
    // ExtensionType tag 14: TransferHook
    val transferHookProgramId: String? = null,
    val transferHookAuthority: String? = null,
    // ExtensionType tag 18: MetadataPointer
    val metadataPointerAddress: String? = null,
    // ExtensionType tag 21: TokenGroup
    val tokenGroupAddress: String? = null,
    // ExtensionType tag 23: TokenGroupMember
    val tokenGroupMemberGroup: String? = null,
) {
    companion object {
        private const val BASE_MINT_SIZE = 82
        private const val ACCOUNT_TYPE_OFFSET = 165
        private const val ACCOUNT_TYPE_MINT = 1
        private const val TLV_START_OFFSET = 166

        const val TAG_TRANSFER_FEE_CONFIG = 1
        const val TAG_DEFAULT_ACCOUNT_STATE = 6
        const val TAG_NON_TRANSFERABLE = 9
        const val TAG_PERMANENT_DELEGATE = 12
        const val TAG_TRANSFER_HOOK = 14
        const val TAG_METADATA_POINTER = 18
        const val TAG_TOKEN_GROUP = 21
        const val TAG_TOKEN_GROUP_MEMBER = 23

        const val ACCOUNT_STATE_FROZEN = 2

        /**
         * Convenience adapter that parses raw on-chain SPL Mint / Token-2022 Mint account bytes
         * (82B Mint + byte 165 AccountType + TLV entries) directly into a [MintPermissionSnapshot].
         */
        fun fromRawMintAccountBytes(
            mintAddress: String,
            tokenProgram: String,
            data: ByteArray,
        ): MintPermissionSnapshot {
            require(data.size >= BASE_MINT_SIZE) {
                "Mint account data too short: ${data.size} bytes (expected >= $BASE_MINT_SIZE)"
            }
            val reader = BorshReader(data, 0)
            val mintAuthOpt = reader.readU32()
            val mintAuthKey = reader.readPubkey()
            val mintAuthority = if (mintAuthOpt == 1L) mintAuthKey else null

            val supply = reader.readU64()
            val decimals = reader.readU8()
            val isInitialized = reader.readU8() != 0

            val freezeAuthOpt = reader.readU32()
            val freezeAuthKey = reader.readPubkey()
            val freezeAuthority = if (freezeAuthOpt == 1L) freezeAuthKey else null

            var transferFeeBps: Int? = null
            var maximumFeeRaw: String? = null
            var transferFeeConfigAuthority: String? = null
            var withdrawWithheldAuthority: String? = null
            var defaultAccountState: Int? = null
            var isNonTransferable = false
            var permanentDelegate: String? = null
            var transferHookProgramId: String? = null
            var transferHookAuthority: String? = null
            var metadataPointerAddress: String? = null
            var tokenGroupAddress: String? = null
            var tokenGroupMemberGroup: String? = null

            if (data.size > TLV_START_OFFSET && (data[ACCOUNT_TYPE_OFFSET].toInt() and 0xFF) == ACCOUNT_TYPE_MINT) {
                val tlv = BorshReader(data, TLV_START_OFFSET)
                while (tlv.remaining >= 4) {
                    val extTag = tlv.readU16()
                    val extLen = tlv.readU16()
                    if (extTag == 0) break
                    if (extLen > tlv.remaining) break
                    val payload = tlv.readBytes(extLen)
                    val pReader = BorshReader(payload, 0)

                    when (extTag) {
                        TAG_TRANSFER_FEE_CONFIG -> if (payload.size >= 108) {
                            transferFeeConfigAuthority = nonZeroPubkeyOrNull(pReader.readPubkey())
                            withdrawWithheldAuthority = nonZeroPubkeyOrNull(pReader.readPubkey())
                            pReader.readU64() // withheldAmount
                            // olderTransferFee: epoch(u64) + maximumFee(u64) + bps(u16)
                            pReader.readU64()
                            pReader.readU64()
                            pReader.readU16()
                            // newerTransferFee: epoch(u64) + maximumFee(u64) + bps(u16)
                            pReader.readU64()
                            val newerMaxFee = pReader.readU64()
                            val newerBps = pReader.readU16()
                            transferFeeBps = newerBps
                            maximumFeeRaw = newerMaxFee.toString()
                        }

                        TAG_DEFAULT_ACCOUNT_STATE -> if (payload.isNotEmpty()) {
                            defaultAccountState = pReader.readU8()
                        }

                        TAG_NON_TRANSFERABLE -> {
                            isNonTransferable = true
                        }

                        TAG_PERMANENT_DELEGATE -> if (payload.size >= 32) {
                            permanentDelegate = nonZeroPubkeyOrNull(pReader.readPubkey())
                        }

                        TAG_TRANSFER_HOOK -> if (payload.size >= 64) {
                            transferHookAuthority = nonZeroPubkeyOrNull(pReader.readPubkey())
                            transferHookProgramId = nonZeroPubkeyOrNull(pReader.readPubkey())
                        }

                        TAG_METADATA_POINTER -> if (payload.size >= 64) {
                            pReader.readPubkey() // authority
                            metadataPointerAddress = nonZeroPubkeyOrNull(pReader.readPubkey())
                        }

                        TAG_TOKEN_GROUP -> if (payload.size >= 64) {
                            pReader.readPubkey() // updateAuthority
                            tokenGroupAddress = nonZeroPubkeyOrNull(pReader.readPubkey())
                        }

                        TAG_TOKEN_GROUP_MEMBER -> if (payload.size >= 64) {
                            pReader.readPubkey() // mint
                            tokenGroupMemberGroup = nonZeroPubkeyOrNull(pReader.readPubkey())
                        }
                    }
                }
            }

            return MintPermissionSnapshot(
                mintAddress = mintAddress,
                tokenProgram = tokenProgram,
                decimals = decimals,
                supply = supply,
                isInitialized = isInitialized,
                mintAuthority = mintAuthority,
                freezeAuthority = freezeAuthority,
                transferFeeBps = transferFeeBps,
                maximumFeeRaw = maximumFeeRaw,
                transferFeeConfigAuthority = transferFeeConfigAuthority,
                withdrawWithheldAuthority = withdrawWithheldAuthority,
                defaultAccountState = defaultAccountState,
                isNonTransferable = isNonTransferable,
                permanentDelegate = permanentDelegate,
                transferHookProgramId = transferHookProgramId,
                transferHookAuthority = transferHookAuthority,
                metadataPointerAddress = metadataPointerAddress,
                tokenGroupAddress = tokenGroupAddress,
                tokenGroupMemberGroup = tokenGroupMemberGroup,
            )
        }

        private fun nonZeroPubkeyOrNull(pubkey: String): String? =
            if (pubkey == SquadsConstants.SYSTEM_PROGRAM_ID) null else pubkey
    }
}

/**
 * Strictly separated permission analysis result (Amendment v1.1 Section 4):
 * - [existingTokenPermissions]: Every item has `scope == PermissionScope.EXISTING_TOKEN_PERMISSION`.
 * - [proposalPermissionChanges]: Every item has `scope == PermissionScope.PROPOSAL_CHANGE`.
 */
data class PermissionAnalysisResult(
    val existingTokenPermissions: List<PermissionItem>,
    val proposalPermissionChanges: List<PermissionItem>,
    val recognizedInstructionIndices: Set<Int>,
    val warnings: List<String>,
)

/**
 * Analyzes both:
 * 1. **Changes in this proposal** (`Approve`, `ApproveChecked`, `Revoke`, `SetAuthority`,
 *    `FreezeAccount`, `ThawAccount`, System `Assign`, Squads config instructions).
 * 2. **Existing token permissions** on referenced SPL / Token-2022 mints (Mint/Freeze authority,
 *    TransferFeeConfig [1], DefaultAccountState [6], NonTransferable [9], PermanentDelegate [12],
 *    TransferHook [14], MetadataPointer [18], TokenGroup [21], TokenGroupMember [23]).
 *
 * The two lists are never mixed.
 */
object PermissionAnalyzer {
    // SPL Token / Token-2022 instruction tags (u8)
    private const val SPL_APPROVE = 4
    private const val SPL_REVOKE = 5
    private const val SPL_SET_AUTHORITY = 6
    private const val SPL_FREEZE_ACCOUNT = 10
    private const val SPL_THAW_ACCOUNT = 11
    private const val SPL_APPROVE_CHECKED = 13

    // System Program permission-changing tags (u32 LE)
    private const val SYS_ASSIGN = 1L
    private const val SYS_ASSIGN_WITH_SEED = 10L

    fun analyze(
        instructions: List<ResolvedInstruction>,
        mintSnapshots: List<MintPermissionSnapshot> = emptyList(),
        tokenAccountsByAddress: Map<String, TokenAccountContext> = emptyMap(),
        mintDecimalsByMint: Map<String, Int> = emptyMap(),
    ): PermissionAnalysisResult {
        val proposalChanges = mutableListOf<PermissionItem>()
        val recognized = mutableSetOf<Int>()
        val warnings = mutableListOf<String>()

        for (ix in instructions) {
            when (ix.programId) {
                SquadsConstants.SPL_TOKEN_PROGRAM_ID,
                SquadsConstants.TOKEN_2022_PROGRAM_ID -> {
                    val change = decodeSplPermissionInstruction(
                        ix = ix,
                        tokenAccountsByAddress = tokenAccountsByAddress,
                        mintDecimalsByMint = mintDecimalsByMint,
                    )
                    if (change != null) {
                        recognized.add(ix.index)
                        proposalChanges.add(change)
                        if (change.severity == RiskSeverity.CRITICAL || change.severity == RiskSeverity.HIGH) {
                            warnings.add("${change.title}: ${change.detail}")
                        }
                    }
                }

                SquadsConstants.SYSTEM_PROGRAM_ID -> {
                    val change = decodeSystemPermissionInstruction(ix)
                    if (change != null) {
                        recognized.add(ix.index)
                        proposalChanges.add(change)
                        warnings.add("${change.title}: ${change.detail}")
                    }
                }

                SquadsConstants.SQUADS_V4_PROGRAM_ID -> {
                    recognized.add(ix.index)
                    val change = PermissionItem(
                        scope = PermissionScope.PROPOSAL_CHANGE,
                        kind = "SQUADS_CONFIG_CHANGE",
                        severity = RiskSeverity.CRITICAL,
                        title = "Modifies Squads multisig configuration",
                        detail = "Vault transaction invokes Squads v4 program directly.",
                    )
                    proposalChanges.add(change)
                    warnings.add("${change.title}: ${change.detail}")
                }
            }
        }

        val existingPermissions = mutableListOf<PermissionItem>()
        for (snapshot in mintSnapshots) {
            val items = analyzeExistingMintPermissions(snapshot)
            existingPermissions.addAll(items)
            for (item in items) {
                if (item.severity == RiskSeverity.CRITICAL || item.severity == RiskSeverity.HIGH) {
                    warnings.add(item.title)
                }
            }
        }

        return PermissionAnalysisResult(
            existingTokenPermissions = existingPermissions,
            proposalPermissionChanges = proposalChanges,
            recognizedInstructionIndices = recognized,
            warnings = warnings.distinct(),
        )
    }

    /**
     * Evaluates existing on-chain permissions and Token-2022 extensions on a Mint.
     * Every returned item has `scope = PermissionScope.EXISTING_TOKEN_PERMISSION`.
     */
    fun analyzeExistingMintPermissions(snapshot: MintPermissionSnapshot): List<PermissionItem> {
        val items = mutableListOf<PermissionItem>()

        if (snapshot.mintAuthority != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "MINT_AUTHORITY_ACTIVE",
                    severity = RiskSeverity.MEDIUM,
                    title = "Mint authority active",
                    detail = "Authority ${InstructionResolver.abbreviateAddress(snapshot.mintAuthority)} can mint additional token supply.",
                    mint = snapshot.mintAddress,
                    authorityAddress = snapshot.mintAuthority,
                )
            )
        }

        if (snapshot.freezeAuthority != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "FREEZE_AUTHORITY_ACTIVE",
                    severity = RiskSeverity.HIGH,
                    title = "Freeze authority active",
                    detail = "Authority ${InstructionResolver.abbreviateAddress(snapshot.freezeAuthority)} can freeze holder token accounts.",
                    mint = snapshot.mintAddress,
                    authorityAddress = snapshot.freezeAuthority,
                )
            )
        }

        if (snapshot.transferFeeBps != null && snapshot.transferFeeBps > 0) {
            val pctStr = String.format(Locale.US, "%.2f%%", snapshot.transferFeeBps / 100.0)
            val maxFeeDesc = snapshot.maximumFeeRaw?.let { " up to $it raw units" } ?: ""
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "TRANSFER_FEE_CONFIG",
                    severity = if (snapshot.transferFeeBps >= 500) RiskSeverity.HIGH else RiskSeverity.MEDIUM,
                    title = "Transfer fee active ($pctStr)",
                    detail = "${snapshot.transferFeeBps} bps transfer fee$maxFeeDesc.",
                    mint = snapshot.mintAddress,
                    authorityAddress = snapshot.transferFeeConfigAuthority,
                    extensionTag = MintPermissionSnapshot.TAG_TRANSFER_FEE_CONFIG,
                    transferFeeBps = snapshot.transferFeeBps,
                    maximumFeeRaw = snapshot.maximumFeeRaw,
                )
            )
        }

        if (snapshot.defaultAccountState == MintPermissionSnapshot.ACCOUNT_STATE_FROZEN) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "DEFAULT_ACCOUNT_STATE_FROZEN",
                    severity = RiskSeverity.HIGH,
                    title = "Default account state is Frozen",
                    detail = "New token accounts for this mint are created frozen until thawed by the freeze authority.",
                    mint = snapshot.mintAddress,
                    extensionTag = MintPermissionSnapshot.TAG_DEFAULT_ACCOUNT_STATE,
                )
            )
        }

        if (snapshot.isNonTransferable) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "NON_TRANSFERABLE",
                    severity = RiskSeverity.HIGH,
                    title = "Non-transferable token",
                    detail = "Tokens received cannot be transferred to another wallet.",
                    mint = snapshot.mintAddress,
                    extensionTag = MintPermissionSnapshot.TAG_NON_TRANSFERABLE,
                )
            )
        }

        if (snapshot.permanentDelegate != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "PERMANENT_DELEGATE",
                    severity = RiskSeverity.CRITICAL,
                    title = "PermanentDelegate extension active",
                    detail = "Delegate ${InstructionResolver.abbreviateAddress(snapshot.permanentDelegate)} can transfer or burn tokens from any holder account without approval.",
                    mint = snapshot.mintAddress,
                    authorityAddress = snapshot.permanentDelegate,
                    extensionTag = MintPermissionSnapshot.TAG_PERMANENT_DELEGATE,
                )
            )
        }

        if (snapshot.transferHookProgramId != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "TRANSFER_HOOK",
                    severity = RiskSeverity.HIGH,
                    title = "Transfer hook program active",
                    detail = "External program ${InstructionResolver.abbreviateAddress(snapshot.transferHookProgramId)} executes on every transfer.",
                    mint = snapshot.mintAddress,
                    authorityAddress = snapshot.transferHookProgramId,
                    extensionTag = MintPermissionSnapshot.TAG_TRANSFER_HOOK,
                )
            )
        }

        if (snapshot.metadataPointerAddress != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "METADATA_POINTER",
                    severity = RiskSeverity.INFO,
                    title = "Metadata pointer configured",
                    detail = "Metadata stored at ${InstructionResolver.abbreviateAddress(snapshot.metadataPointerAddress)}.",
                    mint = snapshot.mintAddress,
                    authorityAddress = snapshot.metadataPointerAddress,
                    extensionTag = MintPermissionSnapshot.TAG_METADATA_POINTER,
                )
            )
        }

        if (snapshot.tokenGroupAddress != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "TOKEN_GROUP",
                    severity = RiskSeverity.INFO,
                    title = "Token-2022 group mint",
                    detail = "Token group address ${InstructionResolver.abbreviateAddress(snapshot.tokenGroupAddress)}.",
                    mint = snapshot.mintAddress,
                    authorityAddress = snapshot.tokenGroupAddress,
                    extensionTag = MintPermissionSnapshot.TAG_TOKEN_GROUP,
                )
            )
        }

        if (snapshot.tokenGroupMemberGroup != null) {
            items.add(
                PermissionItem(
                    scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                    kind = "TOKEN_GROUP_MEMBER",
                    severity = RiskSeverity.INFO,
                    title = "Token-2022 group member",
                    detail = "Member of token group ${InstructionResolver.abbreviateAddress(snapshot.tokenGroupMemberGroup)}.",
                    mint = snapshot.mintAddress,
                    authorityAddress = snapshot.tokenGroupMemberGroup,
                    extensionTag = MintPermissionSnapshot.TAG_TOKEN_GROUP_MEMBER,
                )
            )
        }

        return items
    }

    private fun decodeSplPermissionInstruction(
        ix: ResolvedInstruction,
        tokenAccountsByAddress: Map<String, TokenAccountContext>,
        mintDecimalsByMint: Map<String, Int>,
    ): PermissionItem? {
        if (ix.data.isEmpty()) return null
        val reader = BorshReader(ix.data)
        val tag = reader.readU8()

        return when (tag) {
            SPL_APPROVE -> {
                if (ix.data.size < 9 || ix.accounts.size < 3) return null
                val amount = reader.readU64()
                val source = ix.accounts[0].pubkey
                val delegate = ix.accounts[1].pubkey
                val ctx = tokenAccountsByAddress[source]
                val mint = ctx?.mint
                val decimals = ctx?.decimals ?: mint?.let { mintDecimalsByMint[it] }
                val amountLabel = if (amount == ULong.MAX_VALUE) {
                    "unlimited (u64::MAX)"
                } else if (decimals != null) {
                    "${AssetChangeAnalyzer.formatRawAmountUi(amount, decimals)} tokens"
                } else {
                    "$amount raw units"
                }
                PermissionItem(
                    scope = PermissionScope.PROPOSAL_CHANGE,
                    kind = "DELEGATE_APPROVAL",
                    severity = RiskSeverity.CRITICAL,
                    title = "Grants delegate approval",
                    detail = "Approves delegate ${InstructionResolver.abbreviateAddress(delegate)} for $amountLabel on ${InstructionResolver.abbreviateAddress(source)}.",
                    mint = mint,
                    authorityAddress = delegate,
                )
            }

            SPL_APPROVE_CHECKED -> {
                if (ix.data.size < 10 || ix.accounts.size < 4) return null
                val amount = reader.readU64()
                val decimals = reader.readU8()
                val source = ix.accounts[0].pubkey
                val mint = ix.accounts[1].pubkey
                val delegate = ix.accounts[2].pubkey
                val amountLabel = if (amount == ULong.MAX_VALUE) {
                    "unlimited (u64::MAX)"
                } else {
                    "${AssetChangeAnalyzer.formatRawAmountUi(amount, decimals)} tokens"
                }
                PermissionItem(
                    scope = PermissionScope.PROPOSAL_CHANGE,
                    kind = "DELEGATE_APPROVAL",
                    severity = RiskSeverity.CRITICAL,
                    title = "Grants delegate approval",
                    detail = "Approves delegate ${InstructionResolver.abbreviateAddress(delegate)} for $amountLabel on ${InstructionResolver.abbreviateAddress(source)}.",
                    mint = mint,
                    authorityAddress = delegate,
                )
            }

            SPL_REVOKE -> {
                if (ix.accounts.size < 2) return null
                val source = ix.accounts[0].pubkey
                PermissionItem(
                    scope = PermissionScope.PROPOSAL_CHANGE,
                    kind = "DELEGATE_REVOKE",
                    severity = RiskSeverity.INFO,
                    title = "Revokes token delegate",
                    detail = "Removes any active delegate on ${InstructionResolver.abbreviateAddress(source)}.",
                    mint = tokenAccountsByAddress[source]?.mint,
                )
            }

            SPL_SET_AUTHORITY -> {
                if (ix.data.size < 3 || ix.accounts.size < 2) return null
                val authorityTypeCode = reader.readU8()
                val authorityTypeName = authorityTypeLabel(authorityTypeCode)
                val newAuthority = reader.readOptionPubkey()
                val targetAccount = ix.accounts[0].pubkey
                val isRevocation = newAuthority == null
                val title = if (isRevocation) {
                    "Revokes $authorityTypeName authority"
                } else {
                    "Transfers $authorityTypeName authority"
                }
                val detail = if (isRevocation) {
                    "Permanently clears $authorityTypeName on ${InstructionResolver.abbreviateAddress(targetAccount)}."
                } else {
                    "Reassigns $authorityTypeName on ${InstructionResolver.abbreviateAddress(targetAccount)} to ${InstructionResolver.abbreviateAddress(newAuthority)}."
                }
                PermissionItem(
                    scope = PermissionScope.PROPOSAL_CHANGE,
                    kind = "SET_AUTHORITY",
                    severity = if (isRevocation) RiskSeverity.MEDIUM else RiskSeverity.CRITICAL,
                    title = title,
                    detail = detail,
                    mint = tokenAccountsByAddress[targetAccount]?.mint,
                    authorityAddress = newAuthority,
                )
            }

            SPL_FREEZE_ACCOUNT -> {
                if (ix.accounts.size < 3) return null
                val targetAccount = ix.accounts[0].pubkey
                val mint = ix.accounts[1].pubkey
                PermissionItem(
                    scope = PermissionScope.PROPOSAL_CHANGE,
                    kind = "FREEZE_ACCOUNT",
                    severity = RiskSeverity.HIGH,
                    title = "Freezes token account",
                    detail = "Freezes token account ${InstructionResolver.abbreviateAddress(targetAccount)}.",
                    mint = mint,
                )
            }

            SPL_THAW_ACCOUNT -> {
                if (ix.accounts.size < 3) return null
                val targetAccount = ix.accounts[0].pubkey
                val mint = ix.accounts[1].pubkey
                PermissionItem(
                    scope = PermissionScope.PROPOSAL_CHANGE,
                    kind = "THAW_ACCOUNT",
                    severity = RiskSeverity.MEDIUM,
                    title = "Thaws token account",
                    detail = "Unfreezes token account ${InstructionResolver.abbreviateAddress(targetAccount)}.",
                    mint = mint,
                )
            }

            else -> null
        }
    }

    private fun decodeSystemPermissionInstruction(ix: ResolvedInstruction): PermissionItem? {
        if (ix.data.size < 4 || ix.accounts.isEmpty()) return null
        val reader = BorshReader(ix.data)
        return when (reader.readU32()) {
            SYS_ASSIGN -> {
                if (ix.data.size < 36) return null
                val newOwner = reader.readPubkey()
                val target = ix.accounts[0].pubkey
                PermissionItem(
                    scope = PermissionScope.PROPOSAL_CHANGE,
                    kind = "SYSTEM_ASSIGN_OWNER",
                    severity = RiskSeverity.CRITICAL,
                    title = "Reassigns account owner program",
                    detail = "Assigns ${InstructionResolver.abbreviateAddress(target)} to program ${InstructionResolver.abbreviateAddress(newOwner)}.",
                    authorityAddress = newOwner,
                )
            }

            SYS_ASSIGN_WITH_SEED -> {
                val target = ix.accounts[0].pubkey
                PermissionItem(
                    scope = PermissionScope.PROPOSAL_CHANGE,
                    kind = "SYSTEM_ASSIGN_OWNER",
                    severity = RiskSeverity.CRITICAL,
                    title = "Reassigns account owner program (with seed)",
                    detail = "Changes owning program of ${InstructionResolver.abbreviateAddress(target)}.",
                )
            }

            else -> null
        }
    }

    private fun authorityTypeLabel(code: Int): String = when (code) {
        0 -> "MintTokens"
        1 -> "FreezeAccount"
        2 -> "AccountOwner"
        3 -> "CloseAccount"
        4 -> "TransferFeeConfig"
        5 -> "WithheldWithdraw"
        6 -> "CloseMint"
        7 -> "InterestRate"
        8 -> "PermanentDelegate"
        9 -> "ConfidentialTransferMint"
        10 -> "TransferHookProgramId"
        11 -> "ConfidentialTransferFeeConfig"
        12 -> "MetadataPointer"
        13 -> "GroupPointer"
        14 -> "GroupMemberPointer"
        else -> "UnknownAuthority($code)"
    }
}
