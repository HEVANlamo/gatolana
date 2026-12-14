package app.gatolana.mobile.solana.squads

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Result of a deterministic Solana Program Derived Address (PDA) derivation.
 */
data class DerivedPda(
    val address: String,
    val addressBytes: ByteArray,
    val bump: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DerivedPda) return false
        return address == other.address &&
            bump == other.bump &&
            addressBytes.contentEquals(other.addressBytes)
    }

    override fun hashCode(): Int {
        var result = address.hashCode()
        result = 31 * result + addressBytes.contentHashCode()
        result = 31 * result + bump
        return result
    }
}

/**
 * Pure Kotlin Solana PDA & Squads v4 PDA derivations matching @sqds/multisig v2.1.4.
 */
object SquadsPda {
    private val PDA_MARKER = "ProgramDerivedAddress".encodeToByteArray()

    private val SEED_PREFIX = "multisig".encodeToByteArray()
    private val SEED_PROGRAM_CONFIG = "program_config".encodeToByteArray()
    private val SEED_MULTISIG = "multisig".encodeToByteArray()
    private val SEED_VAULT = "vault".encodeToByteArray()
    private val SEED_TRANSACTION = "transaction".encodeToByteArray()
    private val SEED_PROPOSAL = "proposal".encodeToByteArray()
    private val SEED_BATCH_TRANSACTION = "batch_transaction".encodeToByteArray()
    private val SEED_EPHEMERAL_SIGNER = "ephemeral_signer".encodeToByteArray()
    private val SEED_SPENDING_LIMIT = "spending_limit".encodeToByteArray()

    // Ed25519 prime field constants (RFC 8032): p = 2^255 - 19
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19L))
    private val D: BigInteger = BigInteger.valueOf(-121665L)
        .multiply(BigInteger.valueOf(121666L).modInverse(P))
        .mod(P)
    private val SQRT_M1: BigInteger = BigInteger.valueOf(2L)
        .modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
    private val EXP_P_MINUS_5_OVER_8: BigInteger = P.subtract(BigInteger.valueOf(5L)).shiftRight(3)

    /**
     * Checks whether a 32-byte compressed point lies on the Ed25519 twisted Edwards curve
     * (-x^2 + y^2 = 1 + d*x^2*y^2 mod p), matching @solana/web3.js / @noble/curves & RFC 8032.
     */
    fun isOnCurve(bytes: ByteArray): Boolean {
        if (bytes.size != SquadsConstants.PUBKEY_LENGTH) return false
        val signBit = (bytes[31].toInt() ushr 7) and 1

        // Convert little-endian y (with bit 255 cleared) to big-endian unsigned BigInteger
        val yBigEndian = ByteArray(32)
        for (i in 0 until 32) {
            yBigEndian[31 - i] = bytes[i]
        }
        yBigEndian[0] = (yBigEndian[0].toInt() and 0x7F).toByte()
        val y = BigInteger(1, yBigEndian)
        if (y >= P) return false

        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        if (v == BigInteger.ZERO) return false

        // RFC 8032 Section 5.1.3: x = u * v^3 * (u * v^7)^((p - 5) / 8) mod p
        val v2 = v.multiply(v).mod(P)
        val v3 = v2.multiply(v).mod(P)
        val v7 = v3.multiply(v3).mod(P).multiply(v).mod(P)
        val uv7 = u.multiply(v7).mod(P)
        var x = u.multiply(v3).mod(P)
            .multiply(uv7.modPow(EXP_P_MINUS_5_OVER_8, P))
            .mod(P)

        val vx2 = v.multiply(x).mod(P).multiply(x).mod(P)
        if (vx2 != u) {
            val negU = if (u == BigInteger.ZERO) BigInteger.ZERO else P.subtract(u)
            if (vx2 == negU) {
                x = x.multiply(SQRT_M1).mod(P)
            } else {
                return false
            }
        }

        // Non-canonical negative zero encoding
        if (x == BigInteger.ZERO && signBit == 1) {
            return false
        }
        return true
    }

    /**
     * Creates a Program Derived Address for exact [seeds] and [programId], returning null if the
     * resulting hash falls on the Ed25519 curve.
     */
    fun createProgramAddressOrNull(seeds: List<ByteArray>, programId: String): ByteArray? {
        require(seeds.size <= 16) { "Too many PDA seeds: ${seeds.size} (max 16)" }
        for ((index, seed) in seeds.withIndex()) {
            require(seed.size <= 32) { "PDA seed $index exceeds 32 bytes (${seed.size})" }
        }
        val programIdBytes = Base58Codec.decodePubkey(programId)
        val md = MessageDigest.getInstance("SHA-256")
        for (seed in seeds) {
            md.update(seed)
        }
        md.update(programIdBytes)
        md.update(PDA_MARKER)
        val candidate = md.digest()
        return if (isOnCurve(candidate)) null else candidate
    }

    /**
     * Finds the canonical PDA (highest bump 255..0 whose SHA-256 hash is off the Ed25519 curve).
     */
    fun findProgramAddress(seeds: List<ByteArray>, programId: String): DerivedPda {
        require(seeds.size <= 15) { "Too many seeds before bump: ${seeds.size} (max 15)" }
        for (bump in 255 downTo 0) {
            val candidate = createProgramAddressOrNull(seeds + byteArrayOf(bump.toByte()), programId)
            if (candidate != null) {
                return DerivedPda(
                    address = Base58Codec.encodePubkey(candidate),
                    addressBytes = candidate,
                    bump = bump,
                )
            }
        }
        throw IllegalStateException("Unable to find viable PDA bump for program $programId")
    }

    fun getProgramConfigPda(
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = findProgramAddress(
        seeds = listOf(SEED_PREFIX, SEED_PROGRAM_CONFIG),
        programId = programId,
    )

    fun getMultisigPda(
        createKey: String,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = findProgramAddress(
        seeds = listOf(SEED_PREFIX, SEED_MULTISIG, Base58Codec.decodePubkey(createKey)),
        programId = programId,
    )

    fun getVaultPda(
        multisigPda: String,
        vaultIndex: Int = 0,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda {
        require(vaultIndex in 0..255) { "Invalid Squads vault index: $vaultIndex (expected 0..255)" }
        return findProgramAddress(
            seeds = listOf(
                SEED_PREFIX,
                Base58Codec.decodePubkey(multisigPda),
                SEED_VAULT,
                byteArrayOf(vaultIndex.toByte()),
            ),
            programId = programId,
        )
    }

    fun getTransactionPda(
        multisigPda: String,
        transactionIndex: ULong,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = findProgramAddress(
        seeds = listOf(
            SEED_PREFIX,
            Base58Codec.decodePubkey(multisigPda),
            SEED_TRANSACTION,
            u64LeBytes(transactionIndex),
        ),
        programId = programId,
    )

    fun getProposalPda(
        multisigPda: String,
        transactionIndex: ULong,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = findProgramAddress(
        seeds = listOf(
            SEED_PREFIX,
            Base58Codec.decodePubkey(multisigPda),
            SEED_TRANSACTION,
            u64LeBytes(transactionIndex),
            SEED_PROPOSAL,
        ),
        programId = programId,
    )

    fun getEphemeralSignerPda(
        transactionPda: String,
        ephemeralSignerIndex: Int,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda {
        require(ephemeralSignerIndex in 0..255) {
            "Invalid ephemeral signer index: $ephemeralSignerIndex (expected 0..255)"
        }
        return findProgramAddress(
            seeds = listOf(
                SEED_PREFIX,
                Base58Codec.decodePubkey(transactionPda),
                SEED_EPHEMERAL_SIGNER,
                byteArrayOf(ephemeralSignerIndex.toByte()),
            ),
            programId = programId,
        )
    }

    fun getBatchTransactionPda(
        multisigPda: String,
        batchIndex: ULong,
        transactionIndex: Long,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda {
        require(transactionIndex in 0L..0xFFFF_FFFFL) {
            "Invalid batch transaction index: $transactionIndex"
        }
        return findProgramAddress(
            seeds = listOf(
                SEED_PREFIX,
                Base58Codec.decodePubkey(multisigPda),
                SEED_TRANSACTION,
                u64LeBytes(batchIndex),
                SEED_BATCH_TRANSACTION,
                u32LeBytes(transactionIndex),
            ),
            programId = programId,
        )
    }

    fun getSpendingLimitPda(
        multisigPda: String,
        createKey: String,
        programId: String = SquadsConstants.SQUADS_V4_PROGRAM_ID,
    ): DerivedPda = findProgramAddress(
        seeds = listOf(
            SEED_PREFIX,
            Base58Codec.decodePubkey(multisigPda),
            SEED_SPENDING_LIMIT,
            Base58Codec.decodePubkey(createKey),
        ),
        programId = programId,
    )

    fun getAssociatedTokenAddress(
        owner: String,
        mint: String,
        tokenProgramId: String = SquadsConstants.SPL_TOKEN_PROGRAM_ID,
    ): DerivedPda = findProgramAddress(
        seeds = listOf(
            Base58Codec.decodePubkey(owner),
            Base58Codec.decodePubkey(tokenProgramId),
            Base58Codec.decodePubkey(mint),
        ),
        programId = SquadsConstants.ASSOCIATED_TOKEN_PROGRAM_ID,
    )

    private fun u64LeBytes(value: ULong): ByteArray =
        BorshWriter(8).writeU64(value).toByteArray()

    private fun u32LeBytes(value: Long): ByteArray =
        BorshWriter(4).writeU32(value).toByteArray()
}
