package app.gatolana.mobile.solana.token2022

import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.solana.review.MintPermissionSnapshot
import app.gatolana.mobile.solana.squads.BorshReader
import app.gatolana.mobile.solana.squads.SquadsConstants
import java.util.Locale

/**
 * Exact `spl_token_2022::extension::ExtensionType` numeric tags from `docs/MASTER_PLAN.md`.
 */
object Token2022ExtensionTags {
    const val TRANSFER_FEE_CONFIG = 1
    const val DEFAULT_ACCOUNT_STATE = 6
    const val NON_TRANSFERABLE = 9
    const val PERMANENT_DELEGATE = 12
    const val TRANSFER_HOOK = 14
    const val METADATA_POINTER = 18
    const val TOKEN_GROUP = 21
    const val TOKEN_GROUP_MEMBER = 23

    const val SGT_GROUP_ADDRESS = "GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te"
}

data class TransferFeeWindow(
    val epoch: ULong,
    val maximumFee: ULong,
    val transferFeeBasisPoints: Int,
)

sealed interface Token2022Extension {
    val tag: Int
    val name: String
    val byteLength: Int

    data class TransferFeeConfig(
        override val byteLength: Int,
        val transferFeeConfigAuthority: String?,
        val withdrawWithheldAuthority: String?,
        val withheldAmount: ULong,
        val olderTransferFee: TransferFeeWindow,
        val newerTransferFee: TransferFeeWindow,
    ) : Token2022Extension {
        override val tag: Int = Token2022ExtensionTags.TRANSFER_FEE_CONFIG
        override val name: String = "TransferFeeConfig"
    }

    data class DefaultAccountState(
        override val byteLength: Int,
        val state: Int,
        val stateName: String,
    ) : Token2022Extension {
        override val tag: Int = Token2022ExtensionTags.DEFAULT_ACCOUNT_STATE
        override val name: String = "DefaultAccountState"

        val isFrozenByDefault: Boolean
            get() = state == 2
    }

    data class NonTransferable(
        override val byteLength: Int,
    ) : Token2022Extension {
        override val tag: Int = Token2022ExtensionTags.NON_TRANSFERABLE
        override val name: String = "NonTransferable"
    }

    data class PermanentDelegate(
        override val byteLength: Int,
        val delegate: String?,
    ) : Token2022Extension {
        override val tag: Int = Token2022ExtensionTags.PERMANENT_DELEGATE
        override val name: String = "PermanentDelegate"
    }

    data class TransferHook(
        override val byteLength: Int,
        val authority: String?,
        val programId: String?,
    ) : Token2022Extension {
        override val tag: Int = Token2022ExtensionTags.TRANSFER_HOOK
        override val name: String = "TransferHook"
    }

    data class MetadataPointer(
        override val byteLength: Int,
        val authority: String?,
        val metadataAddress: String?,
    ) : Token2022Extension {
        override val tag: Int = Token2022ExtensionTags.METADATA_POINTER
        override val name: String = "MetadataPointer"
    }

    data class TokenGroup(
        override val byteLength: Int,
        val updateAuthority: String?,
        val mint: String?,
        val size: ULong?,
        val maxSize: ULong?,
    ) : Token2022Extension {
        override val tag: Int = Token2022ExtensionTags.TOKEN_GROUP
        override val name: String = "TokenGroup"
    }

    data class TokenGroupMember(
        override val byteLength: Int,
        val mint: String?,
        val group: String?,
        val memberNumber: ULong?,
    ) : Token2022Extension {
        override val tag: Int = Token2022ExtensionTags.TOKEN_GROUP_MEMBER
        override val name: String = "TokenGroupMember"

        val isSgtGroupMember: Boolean
            get() = group == Token2022ExtensionTags.SGT_GROUP_ADDRESS
    }

    data class UnknownExtension(
        override val tag: Int,
        override val byteLength: Int,
        val rawData: ByteArray,
    ) : Token2022Extension {
        override val name: String = "Unknown($tag)"

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is UnknownExtension) return false
            return tag == other.tag && byteLength == other.byteLength && rawData.contentEquals(other.rawData)
        }

        override fun hashCode(): Int {
            var result = tag
            result = 31 * result + byteLength
            result = 31 * result + rawData.contentHashCode()
            return result
        }
    }
}

/**
 * Decoded SPL Mint (82B) + optional Token-2022 AccountType (offset 165) + TLV extensions (offset 166+).
 */
data class DecodedToken2022Mint(
    val mintAuthority: String?,
    val supply: ULong,
    val decimals: Int,
    val isInitialized: Boolean,
    val freezeAuthority: String?,
    val accountTypeByte: Int?,
    val extensions: List<Token2022Extension>,
) {
    val hasToken2022Extensions: Boolean
        get() = accountTypeByte == Token2022Inspector.ACCOUNT_TYPE_MINT && extensions.isNotEmpty()

    fun toMintPermissionSnapshot(
        mintAddress: String,
        tokenProgram: String = if (accountTypeByte == Token2022Inspector.ACCOUNT_TYPE_MINT) {
            SquadsConstants.TOKEN_2022_PROGRAM_ID
        } else {
            SquadsConstants.SPL_TOKEN_PROGRAM_ID
        },
    ): MintPermissionSnapshot {
        val fee = extensions.filterIsInstance<Token2022Extension.TransferFeeConfig>().firstOrNull()
        val defState = extensions.filterIsInstance<Token2022Extension.DefaultAccountState>().firstOrNull()
        val nonTransferable = extensions.any { it is Token2022Extension.NonTransferable }
        val permDelegate = extensions.filterIsInstance<Token2022Extension.PermanentDelegate>().firstOrNull()
        val hook = extensions.filterIsInstance<Token2022Extension.TransferHook>().firstOrNull()
        val metaPtr = extensions.filterIsInstance<Token2022Extension.MetadataPointer>().firstOrNull()
        val group = extensions.filterIsInstance<Token2022Extension.TokenGroup>().firstOrNull()
        val groupMember = extensions.filterIsInstance<Token2022Extension.TokenGroupMember>().firstOrNull()

        return MintPermissionSnapshot(
            mintAddress = mintAddress,
            tokenProgram = tokenProgram,
            decimals = decimals,
            supply = supply,
            isInitialized = isInitialized,
            mintAuthority = mintAuthority,
            freezeAuthority = freezeAuthority,
            transferFeeBps = fee?.newerTransferFee?.transferFeeBasisPoints,
            maximumFeeRaw = fee?.newerTransferFee?.maximumFee?.toString(),
            transferFeeConfigAuthority = fee?.transferFeeConfigAuthority,
            withdrawWithheldAuthority = fee?.withdrawWithheldAuthority,
            defaultAccountState = defState?.state,
            isNonTransferable = nonTransferable,
            permanentDelegate = permDelegate?.delegate,
            transferHookProgramId = hook?.programId,
            transferHookAuthority = hook?.authority,
            metadataPointerAddress = metaPtr?.metadataAddress,
            tokenGroupAddress = group?.mint,
            tokenGroupMemberGroup = groupMember?.group,
        )
    }

    /**
     * Emits strictly [PermissionScope.EXISTING_TOKEN_PERMISSION] items (never mixed with proposal changes).
     */
    fun toExistingPermissionItems(mintAddress: String): List<PermissionItem> {
        val items = mutableListOf<PermissionItem>()
        if (mintAuthority != null) {
            items += PermissionItem(
                scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                kind = "MINT_AUTHORITY_ACTIVE",
                severity = RiskSeverity.MEDIUM,
                title = "Mint authority active",
                detail = "Mint authority $mintAuthority can mint additional supply.",
                mint = mintAddress,
                authorityAddress = mintAuthority,
            )
        }
        if (freezeAuthority != null) {
            items += PermissionItem(
                scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                kind = "FREEZE_AUTHORITY_ACTIVE",
                severity = RiskSeverity.MEDIUM,
                title = "Freeze authority active",
                detail = "Freeze authority $freezeAuthority can freeze token accounts.",
                mint = mintAddress,
                authorityAddress = freezeAuthority,
            )
        }
        for (ext in extensions) {
            when (ext) {
                is Token2022Extension.TransferFeeConfig -> {
                    val bps = ext.newerTransferFee.transferFeeBasisPoints
                    val pct = String.format(Locale.US, "%.2f%%", bps / 100.0)
                    items += PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "TRANSFER_FEE_CONFIG",
                        severity = if (bps > 0) RiskSeverity.HIGH else RiskSeverity.INFO,
                        title = "Transfer fee: $pct",
                        detail = "Maximum fee raw ${ext.newerTransferFee.maximumFee} ($bps bps).",
                        mint = mintAddress,
                        authorityAddress = ext.transferFeeConfigAuthority,
                        extensionTag = ext.tag,
                        transferFeeBps = bps,
                        maximumFeeRaw = ext.newerTransferFee.maximumFee.toString(),
                    )
                }
                is Token2022Extension.DefaultAccountState -> {
                    items += PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = if (ext.isFrozenByDefault) "DEFAULT_ACCOUNT_STATE_FROZEN" else "DEFAULT_ACCOUNT_STATE",
                        severity = if (ext.isFrozenByDefault) RiskSeverity.HIGH else RiskSeverity.LOW,
                        title = "Default account state: ${ext.stateName}",
                        detail = if (ext.isFrozenByDefault) {
                            "New token accounts start Frozen (state 2)."
                        } else {
                            "Default account state tag ${ext.state} (${ext.stateName})."
                        },
                        mint = mintAddress,
                        extensionTag = ext.tag,
                    )
                }
                is Token2022Extension.NonTransferable -> {
                    items += PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "NON_TRANSFERABLE",
                        severity = RiskSeverity.HIGH,
                        title = "Non-transferable token",
                        detail = "Token cannot be transferred once received.",
                        mint = mintAddress,
                        extensionTag = ext.tag,
                    )
                }
                is Token2022Extension.PermanentDelegate -> if (ext.delegate != null) {
                    items += PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "PERMANENT_DELEGATE",
                        severity = RiskSeverity.CRITICAL,
                        title = "Permanent delegate active",
                        detail = "Third-party delegate ${ext.delegate} can transfer or burn holder balances.",
                        mint = mintAddress,
                        authorityAddress = ext.delegate,
                        extensionTag = ext.tag,
                    )
                }
                is Token2022Extension.TransferHook -> if (ext.programId != null) {
                    items += PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "TRANSFER_HOOK",
                        severity = RiskSeverity.HIGH,
                        title = "Transfer hook enabled",
                        detail = "Transfers invoke external program ${ext.programId}.",
                        mint = mintAddress,
                        authorityAddress = ext.programId,
                        extensionTag = ext.tag,
                    )
                }
                is Token2022Extension.MetadataPointer -> {
                    items += PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "METADATA_POINTER",
                        severity = RiskSeverity.INFO,
                        title = "Metadata pointer",
                        detail = "Metadata address: ${ext.metadataAddress ?: "none"}.",
                        mint = mintAddress,
                        authorityAddress = ext.metadataAddress,
                        extensionTag = ext.tag,
                    )
                }
                is Token2022Extension.TokenGroup -> {
                    items += PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = "TOKEN_GROUP",
                        severity = RiskSeverity.INFO,
                        title = "Token group",
                        detail = "Group mint: ${ext.mint ?: mintAddress}, size=${ext.size ?: 0}.",
                        mint = mintAddress,
                        authorityAddress = ext.updateAuthority,
                        extensionTag = ext.tag,
                    )
                }
                is Token2022Extension.TokenGroupMember -> {
                    items += PermissionItem(
                        scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                        kind = if (ext.isSgtGroupMember) "SGT_TOKEN_GROUP_MEMBER" else "TOKEN_GROUP_MEMBER",
                        severity = RiskSeverity.INFO,
                        title = if (ext.isSgtGroupMember) "Seeker Genesis Token group member" else "Token group member",
                        detail = "Group: ${ext.group ?: "unknown"}.",
                        mint = mintAddress,
                        authorityAddress = ext.group,
                        extensionTag = ext.tag,
                    )
                }
                is Token2022Extension.UnknownExtension -> Unit
            }
        }
        return items
    }
}

/**
 * Pure Kotlin SPL Mint (82B) & Token-2022 TLV Extension decoder.
 */
object Token2022Inspector {

    const val BASE_MINT_SIZE = 82
    const val ACCOUNT_TYPE_OFFSET = 165
    const val ACCOUNT_TYPE_MINT = 1
    const val TLV_START_OFFSET = 166

    fun inspectMint(data: ByteArray): DecodedToken2022Mint {
        require(data.size >= BASE_MINT_SIZE) {
            "Mint account data too short: ${data.size} bytes (expected >= $BASE_MINT_SIZE)"
        }
        val reader = BorshReader(data, 0)
        val mintAuthorityOption = reader.readU32()
        val mintAuthorityRaw = reader.readPubkey()
        val mintAuthority = if (mintAuthorityOption == 1L) mintAuthorityRaw else null

        val supply = reader.readU64()
        val decimals = reader.readU8()
        val isInitialized = reader.readU8() != 0

        val freezeAuthorityOption = reader.readU32()
        val freezeAuthorityRaw = reader.readPubkey()
        val freezeAuthority = if (freezeAuthorityOption == 1L) freezeAuthorityRaw else null

        val accountTypeByte = if (data.size > ACCOUNT_TYPE_OFFSET) {
            data[ACCOUNT_TYPE_OFFSET].toInt() and 0xFF
        } else {
            null
        }

        val extensions = mutableListOf<Token2022Extension>()
        if (data.size > TLV_START_OFFSET && accountTypeByte == ACCOUNT_TYPE_MINT) {
            val tlv = BorshReader(data, TLV_START_OFFSET)
            while (tlv.remaining >= 4) {
                val tag = tlv.readU16()
                val len = tlv.readU16()
                if (tag == 0) break // Uninitialized TLV padding sentinel
                require(len <= tlv.remaining) {
                    "Token-2022 TLV extension tag=$tag length=$len exceeds remaining ${tlv.remaining} bytes"
                }
                val payload = tlv.readBytes(len)
                extensions.add(decodeExtension(tag, payload))
            }
        }

        return DecodedToken2022Mint(
            mintAuthority = mintAuthority,
            supply = supply,
            decimals = decimals,
            isInitialized = isInitialized,
            freezeAuthority = freezeAuthority,
            accountTypeByte = accountTypeByte,
            extensions = extensions,
        )
    }

    private fun decodeExtension(tag: Int, payload: ByteArray): Token2022Extension {
        val reader = BorshReader(payload, 0)
        return when (tag) {
            Token2022ExtensionTags.TRANSFER_FEE_CONFIG -> {
                require(payload.size >= 108) {
                    "TransferFeeConfig payload too short: ${payload.size} bytes"
                }
                val configAuth = nonZeroPubkeyOrNull(reader.readPubkey())
                val withdrawAuth = nonZeroPubkeyOrNull(reader.readPubkey())
                val withheldAmount = reader.readU64()
                val older = TransferFeeWindow(
                    epoch = reader.readU64(),
                    maximumFee = reader.readU64(),
                    transferFeeBasisPoints = reader.readU16(),
                )
                val newer = TransferFeeWindow(
                    epoch = reader.readU64(),
                    maximumFee = reader.readU64(),
                    transferFeeBasisPoints = reader.readU16(),
                )
                Token2022Extension.TransferFeeConfig(
                    byteLength = payload.size,
                    transferFeeConfigAuthority = configAuth,
                    withdrawWithheldAuthority = withdrawAuth,
                    withheldAmount = withheldAmount,
                    olderTransferFee = older,
                    newerTransferFee = newer,
                )
            }

            Token2022ExtensionTags.DEFAULT_ACCOUNT_STATE -> {
                require(payload.isNotEmpty()) { "DefaultAccountState payload is empty" }
                val state = reader.readU8()
                val stateName = when (state) {
                    0 -> "Uninitialized"
                    1 -> "Initialized"
                    2 -> "Frozen"
                    else -> "Unknown($state)"
                }
                Token2022Extension.DefaultAccountState(
                    byteLength = payload.size,
                    state = state,
                    stateName = stateName,
                )
            }

            Token2022ExtensionTags.NON_TRANSFERABLE -> Token2022Extension.NonTransferable(
                byteLength = payload.size,
            )

            Token2022ExtensionTags.PERMANENT_DELEGATE -> {
                require(payload.size >= 32) {
                    "PermanentDelegate payload too short: ${payload.size} bytes"
                }
                Token2022Extension.PermanentDelegate(
                    byteLength = payload.size,
                    delegate = nonZeroPubkeyOrNull(reader.readPubkey()),
                )
            }

            Token2022ExtensionTags.TRANSFER_HOOK -> {
                require(payload.size >= 64) {
                    "TransferHook payload too short: ${payload.size} bytes"
                }
                Token2022Extension.TransferHook(
                    byteLength = payload.size,
                    authority = nonZeroPubkeyOrNull(reader.readPubkey()),
                    programId = nonZeroPubkeyOrNull(reader.readPubkey()),
                )
            }

            Token2022ExtensionTags.METADATA_POINTER -> {
                require(payload.size >= 64) {
                    "MetadataPointer payload too short: ${payload.size} bytes"
                }
                Token2022Extension.MetadataPointer(
                    byteLength = payload.size,
                    authority = nonZeroPubkeyOrNull(reader.readPubkey()),
                    metadataAddress = nonZeroPubkeyOrNull(reader.readPubkey()),
                )
            }

            Token2022ExtensionTags.TOKEN_GROUP -> {
                val updateAuthority = if (payload.size >= 32) nonZeroPubkeyOrNull(reader.readPubkey()) else null
                val mint = if (payload.size >= 64) nonZeroPubkeyOrNull(reader.readPubkey()) else null
                val size = if (payload.size >= 72) reader.readU64() else null
                val maxSize = if (payload.size >= 80) reader.readU64() else null
                Token2022Extension.TokenGroup(
                    byteLength = payload.size,
                    updateAuthority = updateAuthority,
                    mint = mint,
                    size = size,
                    maxSize = maxSize,
                )
            }

            Token2022ExtensionTags.TOKEN_GROUP_MEMBER -> {
                val mint = if (payload.size >= 32) nonZeroPubkeyOrNull(reader.readPubkey()) else null
                val group = if (payload.size >= 64) nonZeroPubkeyOrNull(reader.readPubkey()) else null
                val memberNumber = if (payload.size >= 72) reader.readU64() else null
                Token2022Extension.TokenGroupMember(
                    byteLength = payload.size,
                    mint = mint,
                    group = group,
                    memberNumber = memberNumber,
                )
            }

            else -> Token2022Extension.UnknownExtension(
                tag = tag,
                byteLength = payload.size,
                rawData = payload,
            )
        }
    }

    private fun nonZeroPubkeyOrNull(pubkey: String): String? =
        if (pubkey == SquadsConstants.SYSTEM_PROGRAM_ID) null else pubkey
}
