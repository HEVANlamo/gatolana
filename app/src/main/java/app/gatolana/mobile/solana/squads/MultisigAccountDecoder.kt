package app.gatolana.mobile.solana.squads

import app.gatolana.mobile.data.MemberPermissions

/**
 * Squads v4 member permission bitmask flags (`Permissions { mask: u8 }`).
 */
object SquadsPermissionBits {
    const val INITIATE = 1
    const val VOTE = 2
    const val EXECUTE = 4

    fun decode(mask: Int): MemberPermissions = MemberPermissions(
        canInitiate = (mask and INITIATE) != 0,
        canVote = (mask and VOTE) != 0,
        canExecute = (mask and EXECUTE) != 0,
    )

    fun encode(permissions: MemberPermissions): Int {
        var mask = 0
        if (permissions.canInitiate) mask = mask or INITIATE
        if (permissions.canVote) mask = mask or VOTE
        if (permissions.canExecute) mask = mask or EXECUTE
        return mask
    }
}

/**
 * Decoded Squads v4 member entry (`key: Pubkey`, `permissions: Permissions`).
 */
data class MultisigMember(
    val key: String,
    val permissionMask: Int,
    val permissions: MemberPermissions,
)

/**
 * Decoded Squads v4 `Multisig` on-chain account.
 */
data class DecodedMultisigAccount(
    val createKey: String,
    val configAuthority: String,
    val threshold: Int,
    val timeLockSeconds: Long,
    val transactionIndex: ULong,
    val staleTransactionIndex: ULong,
    val rentCollector: String?,
    val bump: Int,
    val members: List<MultisigMember>,
    val bytesRead: Int,
) {
    fun memberOf(wallet: String?): MultisigMember? =
        if (wallet == null) null else members.firstOrNull { it.key == wallet }

    fun isMember(wallet: String?): Boolean = memberOf(wallet) != null

    fun memberPermissionsOf(wallet: String?): MemberPermissions =
        memberOf(wallet)?.permissions ?: MemberPermissions()

    /**
     * Exact Squads v4 staleness rule: a transaction index `<= staleTransactionIndex` is stale.
     * Note: Per Amendment v1.1, a proposal already APPROVED before becoming stale can still execute.
     */
    fun isTransactionStale(txIndex: ULong): Boolean = txIndex <= staleTransactionIndex

    fun votingMemberCount(): Int = members.count { it.permissions.canVote }

    /**
     * Squads v4 rejection cutoff: `votingMembers - threshold + 1` (minimum 1).
     */
    fun rejectionCutoff(): Int = (votingMemberCount() - threshold + 1).coerceAtLeast(1)

    fun derivedMultisigPda(
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = SquadsPda.getMultisigPda(createKey = createKey, programId = programId)
}

/**
 * Pure Kotlin Borsh decoder for Squads v4 `Multisig` account data.
 *
 * Exact byte layout (verified against @sqds/multisig v2.1.4):
 * - `[0..8)`    8B Anchor discriminator (`e07479ba44a14fec`)
 * - `[8..40)`   32B `createKey`
 * - `[40..72)`  32B `configAuthority`
 * - `[72..74)`  `u16` `threshold`
 * - `[74..78)`  `u32` `timeLock` (seconds)
 * - `[78..86)`  `u64` `transactionIndex`
 * - `[86..94)`  `u64` `staleTransactionIndex`
 * - `[94..)`    `Option<Pubkey>` `rentCollector` (`0x00` or `0x01` + 32B)
 * - `+1`        `u8` `bump`
 * - `+4 + 33*N` `Vec<Member>` (`u32` count, each: 32B `key` + `u8` `permissions.mask`)
 */
object MultisigAccountDecoder {
    private const val MEMBER_BYTE_SIZE = SquadsConstants.PUBKEY_LENGTH + 1

    fun decode(data: ByteArray, offset: Int = 0): DecodedMultisigAccount {
        val reader = BorshReader(data, offset)
        reader.expectDiscriminator(SquadsConstants.MULTISIG_DISCRIMINATOR, "Multisig")

        val createKey = reader.readPubkey()
        val configAuthority = reader.readPubkey()
        val threshold = reader.readU16()
        val timeLockSeconds = reader.readU32()
        val transactionIndex = reader.readU64()
        val staleTransactionIndex = reader.readU64()
        val rentCollector = reader.readOptionPubkey()
        val bump = reader.readU8()

        val memberCount = reader.readU32Length(minBytesPerItem = MEMBER_BYTE_SIZE)
        val members = List(memberCount) {
            val key = reader.readPubkey()
            val mask = reader.readU8()
            MultisigMember(
                key = key,
                permissionMask = mask,
                permissions = SquadsPermissionBits.decode(mask),
            )
        }

        return DecodedMultisigAccount(
            createKey = createKey,
            configAuthority = configAuthority,
            threshold = threshold,
            timeLockSeconds = timeLockSeconds,
            transactionIndex = transactionIndex,
            staleTransactionIndex = staleTransactionIndex,
            rentCollector = rentCollector,
            bump = bump,
            members = members,
            bytesRead = reader.offset - offset,
        )
    }
}
