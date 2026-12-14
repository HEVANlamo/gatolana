package app.gatolana.mobile.solana.squads

/**
 * Decoded Squads v4 `VaultTransaction` on-chain account, including the full header
 * (`ephemeralSignerBumps`) and embedded [DecodedVaultTransactionMessage].
 */
data class DecodedVaultTransaction(
    val multisig: String,
    val creator: String,
    val index: ULong,
    val bump: Int,
    val vaultIndex: Int,
    val vaultBump: Int,
    val ephemeralSignerBumps: List<Int>,
    val messageOffset: Int,
    val message: DecodedVaultTransactionMessage,
    val bytesRead: Int,
) {
    fun derivedVaultPda(
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = SquadsPda.getVaultPda(
        multisigPda = multisig,
        vaultIndex = vaultIndex,
        programId = programId,
    )

    fun derivedTransactionPda(
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = SquadsPda.getTransactionPda(
        multisigPda = multisig,
        transactionIndex = index,
        programId = programId,
    )

    fun derivedProposalPda(
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = SquadsPda.getProposalPda(
        multisigPda = multisig,
        transactionIndex = index,
        programId = programId,
    )

    fun derivedEphemeralSignerPdas(
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): List<DerivedPda> {
        val txPda = derivedTransactionPda(programId).address
        return ephemeralSignerBumps.indices.map { signerIdx ->
            SquadsPda.getEphemeralSignerPda(
                transactionPda = txPda,
                ephemeralSignerIndex = signerIdx,
                programId = programId,
            )
        }
    }
}

/**
 * Pure Kotlin Borsh decoder for Squads v4 `VaultTransaction` account data.
 *
 * Exact header layout before `VaultTransactionMessage` (Amendment v1.1 / @sqds/multisig v2.1.4):
 * - `[0..8)`    8B Anchor discriminator (`a8faa264510ea2cf`)
 * - `[8..40)`   32B `multisig`
 * - `[40..72)`  32B `creator`
 * - `[72..80)`  `u64` `index`
 * - `[80]`      `u8` `bump`
 * - `[81]`      `u8` `vaultIndex`
 * - `[82]`      `u8` `vaultBump`
 * - `[83..)`    `Vec<u8>` `ephemeralSignerBumps` (`u32` len + bytes)
 * - `[87 + N..)` `VaultTransactionMessage` (decoded by [VaultMessageDecoder])
 */
object VaultTransactionDecoder {
    fun decode(data: ByteArray, offset: Int = 0): DecodedVaultTransaction {
        val reader = BorshReader(data, offset)
        reader.expectDiscriminator(
            SquadsConstants.VAULT_TRANSACTION_DISCRIMINATOR,
            "VaultTransaction",
        )

        val multisig = reader.readPubkey()
        val creator = reader.readPubkey()
        val index = reader.readU64()
        val bump = reader.readU8()
        val vaultIndex = reader.readU8()
        val vaultBump = reader.readU8()
        val ephemeralSignerBumps = reader.readU8List()

        val messageOffset = reader.offset
        val message = VaultMessageDecoder.decode(data, messageOffset)
        val totalBytesRead = (messageOffset - offset) + message.bytesRead

        return DecodedVaultTransaction(
            multisig = multisig,
            creator = creator,
            index = index,
            bump = bump,
            vaultIndex = vaultIndex,
            vaultBump = vaultBump,
            ephemeralSignerBumps = ephemeralSignerBumps,
            messageOffset = messageOffset,
            message = message,
            bytesRead = totalBytesRead,
        )
    }
}
