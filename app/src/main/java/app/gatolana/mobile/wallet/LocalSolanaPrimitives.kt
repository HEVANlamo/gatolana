package app.gatolana.mobile.wallet

import com.funkatronics.encoders.Base58
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Pure-Kotlin Solana binary primitives used by the Independent Verification Gate and
 * local Squads v4 / Devnet transfer transaction builder.
 *
 * Byte layouts and discriminators are cross-verified directly against the deterministic
 * test-vectors generated from @sqds/multisig, @solana/web3.js, and @solana/spl-token.
 */
object LocalSolanaPrimitives {

    const val MAX_SOLANA_TX_BYTES = 1232

    const val SYSTEM_PROGRAM_ID = "11111111111111111111111111111111"
    const val SPL_TOKEN_PROGRAM_ID = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    const val TOKEN_2022_PROGRAM_ID = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
    const val COMPUTE_BUDGET_PROGRAM_ID = "ComputeBudget111111111111111111111111111111"
    const val SQUADS_V4_PROGRAM_ID = "SQDS4ep65T869zMMBKyuUq6aD6EgTu8psMjkvj52pCf"
    const val WRAPPED_SOL_MINT = "So11111111111111111111111111111111111111112"
    const val SGT_GROUP_ADDRESS = "GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te"

    // Account discriminators (verified against test-vectors/*.expected.json)
    val MULTISIG_ACCOUNT_DISC = hexToBytes("e07479ba44a14fec")
    val PROPOSAL_ACCOUNT_DISC = hexToBytes("1a5ebdbb74883521")
    val VAULT_TX_ACCOUNT_DISC = hexToBytes("a8faa264510ea2cf")

    // Squads v4 instruction discriminators (verified against @sqds/multisig)
    val IX_PROPOSAL_APPROVE_DISC = hexToBytes("9025a488bcd82af8")
    val IX_PROPOSAL_REJECT_DISC = hexToBytes("f33e869ce66af687")
    val IX_PROPOSAL_CANCEL_DISC = hexToBytes("1b2a7fed26a354cb")
    val IX_PROPOSAL_CANCEL_V2_DISC = hexToBytes("cd29c23ddc8b10f7")
    val IX_VAULT_TX_EXECUTE_DISC = hexToBytes("c208a15799a419ab")

    // Token-2022 ExtensionType tags (spl_token_2022::extension::ExtensionType)
    const val EXT_TRANSFER_FEE_CONFIG = 1
    const val EXT_DEFAULT_ACCOUNT_STATE = 6
    const val EXT_NON_TRANSFERABLE = 9
    const val EXT_PERMANENT_DELEGATE = 12
    const val EXT_TRANSFER_HOOK = 14
    const val EXT_METADATA_POINTER = 18
    const val EXT_TOKEN_GROUP = 21
    const val EXT_TOKEN_GROUP_MEMBER = 23

    // Address Lookup Table header size before packed 32-byte addresses
    const val ALT_ACCOUNT_HEADER_BYTES = 56

    // Ed25519 field prime p = 2^255 - 19 and curve constant d = -121665 / 121666 mod p
    private val ED25519_P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val ED25519_D = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(ED25519_P))
        .mod(ED25519_P)
    private val ED25519_EXP = ED25519_P.subtract(BigInteger.ONE).shiftRight(1)
    private val PDA_MARKER = "ProgramDerivedAddress".toByteArray(Charsets.UTF_8)

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Odd hex length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    fun u64ToLeBytes(value: ULong): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value.toLong()).array()

    fun u32ToLeBytes(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    fun decodePubkey32(base58: String): ByteArray {
        val decoded = Base58.decode(base58)
        require(decoded.size == 32) { "Expected 32-byte pubkey for $base58, got ${decoded.size}" }
        return decoded
    }

    /**
     * Exact Ed25519 point decompression check for Solana PDA derivation.
     * Returns true iff [bytes] represents a valid compressed Edwards25519 curve point.
     */
    fun isOnEd25519Curve(bytes: ByteArray): Boolean {
        if (bytes.size != 32) return false
        val signBit = (bytes[31].toInt() and 0x80) != 0
        // Little-endian 255-bit y coordinate (clear MSB sign bit)
        val yBytesBe = ByteArray(32)
        for (i in 0 until 32) {
            yBytesBe[31 - i] = bytes[i]
        }
        yBytesBe[0] = (yBytesBe[0].toInt() and 0x7F).toByte()
        val y = BigInteger(1, yBytesBe)
        if (y >= ED25519_P) return false

        val y2 = y.multiply(y).mod(ED25519_P)
        val u = y2.subtract(BigInteger.ONE).mod(ED25519_P)
        val v = ED25519_D.multiply(y2).add(BigInteger.ONE).mod(ED25519_P)
        if (v == BigInteger.ZERO) return false

        val x2 = u.multiply(v.modInverse(ED25519_P)).mod(ED25519_P)
        if (x2 == BigInteger.ZERO) {
            return !signBit
        }
        // Quadratic residue check mod p via Euler's criterion: x2^((p-1)/2) == 1 (mod p)
        val legendre = x2.modPow(ED25519_EXP, ED25519_P)
        return legendre == BigInteger.ONE
    }

    fun findProgramAddress(
        seeds: List<ByteArray>,
        programIdBase58: String,
    ): Pair<String, Int> {
        val programBytes = decodePubkey32(programIdBase58)
        for (bump in 255 downTo 0) {
            val md = MessageDigest.getInstance("SHA-256")
            for (seed in seeds) {
                require(seed.size <= 32) { "Seed exceeds 32 bytes" }
                md.update(seed)
            }
            md.update(byteArrayOf(bump.toByte()))
            md.update(programBytes)
            md.update(PDA_MARKER)
            val hash = md.digest()
            if (!isOnEd25519Curve(hash)) {
                return Base58.encodeToString(hash) to bump
            }
        }
        throw IllegalStateException("Unable to find viable PDA bump")
    }

    fun deriveMultisigPda(
        createKey: String,
        programId: String = SQUADS_V4_PROGRAM_ID,
    ): Pair<String, Int> = findProgramAddress(
        seeds = listOf(
            "multisig".toByteArray(Charsets.UTF_8),
            "multisig".toByteArray(Charsets.UTF_8),
            decodePubkey32(createKey),
        ),
        programIdBase58 = programId,
    )

    fun deriveVaultPda(
        multisigPda: String,
        vaultIndex: Int = 0,
        programId: String = SQUADS_V4_PROGRAM_ID,
    ): Pair<String, Int> = findProgramAddress(
        seeds = listOf(
            "multisig".toByteArray(Charsets.UTF_8),
            decodePubkey32(multisigPda),
            "vault".toByteArray(Charsets.UTF_8),
            byteArrayOf(vaultIndex.toByte()),
        ),
        programIdBase58 = programId,
    )

    fun deriveVaultTransactionPda(
        multisigPda: String,
        transactionIndex: ULong,
        programId: String = SQUADS_V4_PROGRAM_ID,
    ): Pair<String, Int> = findProgramAddress(
        seeds = listOf(
            "multisig".toByteArray(Charsets.UTF_8),
            decodePubkey32(multisigPda),
            "transaction".toByteArray(Charsets.UTF_8),
            u64ToLeBytes(transactionIndex),
        ),
        programIdBase58 = programId,
    )

    fun deriveProposalPda(
        multisigPda: String,
        transactionIndex: ULong,
        programId: String = SQUADS_V4_PROGRAM_ID,
    ): Pair<String, Int> = findProgramAddress(
        seeds = listOf(
            "multisig".toByteArray(Charsets.UTF_8),
            decodePubkey32(multisigPda),
            "transaction".toByteArray(Charsets.UTF_8),
            u64ToLeBytes(transactionIndex),
            "proposal".toByteArray(Charsets.UTF_8),
        ),
        programIdBase58 = programId,
    )

    // -------------------------------------------------------------------------
    // CompactU16 encoding / decoding
    // -------------------------------------------------------------------------

    fun encodeCompactU16(value: Int): ByteArray {
        require(value in 0..65535) { "CompactU16 out of range: $value" }
        val out = ByteArrayOutputStream(3)
        var rem = value
        while (true) {
            var elem = rem and 0x7F
            rem = rem ushr 7
            if (rem == 0) {
                out.write(elem)
                break
            } else {
                elem = elem or 0x80
                out.write(elem)
            }
        }
        return out.toByteArray()
    }

    fun decodeCompactU16(bytes: ByteArray, startOffset: Int): Pair<Int, Int> {
        var value = 0
        var shift = 0
        var offset = startOffset
        var count = 0
        while (true) {
            require(offset < bytes.size) { "Unexpected EOF decoding compact-u16 at $offset" }
            require(count < 3) { "Compact-u16 exceeds 3 bytes at $startOffset" }
            val b = bytes[offset++].toInt() and 0xFF
            value = value or ((b and 0x7F) shl shift)
            count++
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return value to offset
    }

    // -------------------------------------------------------------------------
    // Wire Transaction Decoder (Legacy + Versioned v0)
    // -------------------------------------------------------------------------

    data class DecodedWireInstruction(
        val programIdIndex: Int,
        val programId: String?,
        val accountIndexes: List<Int>,
        val data: ByteArray,
    )

    data class DecodedWireAltLookup(
        val accountKey: String,
        val writableIndexes: List<Int>,
        val readonlyIndexes: List<Int>,
    )

    data class DecodedWireTransaction(
        val isVersionedV0: Boolean,
        val signatureCount: Int,
        val messageOffset: Int,
        val numRequiredSignatures: Int,
        val numReadonlySignedAccounts: Int,
        val numReadonlyUnsignedAccounts: Int,
        val staticAccountKeys: List<String>,
        val recentBlockhash: String,
        val instructions: List<DecodedWireInstruction>,
        val addressTableLookups: List<DecodedWireAltLookup>,
        val byteLength: Int,
    )

    fun decodeWireTransaction(txBytes: ByteArray): DecodedWireTransaction {
        require(txBytes.isNotEmpty()) { "Empty wire transaction" }
        val (sigCount, afterSigCount) = decodeCompactU16(txBytes, 0)
        val messageOffset = afterSigCount + (sigCount * 64)
        require(messageOffset < txBytes.size) { "Truncated signatures in wire transaction" }

        var offset = messageOffset
        val firstByte = txBytes[offset].toInt() and 0xFF
        val isVersioned = (firstByte and 0x80) != 0
        if (isVersioned) {
            val version = firstByte and 0x7F
            require(version == 0) { "Unsupported Solana transaction version: $version" }
            offset += 1
        }

        require(offset + 3 <= txBytes.size) { "Truncated message header" }
        val numRequiredSignatures = txBytes[offset++].toInt() and 0xFF
        val numReadonlySignedAccounts = txBytes[offset++].toInt() and 0xFF
        val numReadonlyUnsignedAccounts = txBytes[offset++].toInt() and 0xFF

        val (keyCount, afterKeyCount) = decodeCompactU16(txBytes, offset)
        offset = afterKeyCount
        require(offset + keyCount * 32 <= txBytes.size) { "Truncated static account keys" }
        val staticKeys = ArrayList<String>(keyCount)
        repeat(keyCount) {
            val keyBytes = txBytes.copyOfRange(offset, offset + 32)
            staticKeys.add(Base58.encodeToString(keyBytes))
            offset += 32
        }

        require(offset + 32 <= txBytes.size) { "Truncated recent blockhash" }
        val recentBlockhash = Base58.encodeToString(txBytes.copyOfRange(offset, offset + 32))
        offset += 32

        val (ixCount, afterIxCount) = decodeCompactU16(txBytes, offset)
        offset = afterIxCount
        val instructions = ArrayList<DecodedWireInstruction>(ixCount)
        repeat(ixCount) {
            require(offset < txBytes.size) { "Truncated instruction programIdIndex" }
            val programIdIndex = txBytes[offset++].toInt() and 0xFF
            val (accLen, afterAccLen) = decodeCompactU16(txBytes, offset)
            offset = afterAccLen
            require(offset + accLen <= txBytes.size) { "Truncated instruction account indexes" }
            val accIndexes = List(accLen) { i -> txBytes[offset + i].toInt() and 0xFF }
            offset += accLen

            val (dataLen, afterDataLen) = decodeCompactU16(txBytes, offset)
            offset = afterDataLen
            require(offset + dataLen <= txBytes.size) { "Truncated instruction data" }
            val data = txBytes.copyOfRange(offset, offset + dataLen)
            offset += dataLen

            instructions.add(
                DecodedWireInstruction(
                    programIdIndex = programIdIndex,
                    programId = staticKeys.getOrNull(programIdIndex),
                    accountIndexes = accIndexes,
                    data = data,
                ),
            )
        }

        val altLookups = ArrayList<DecodedWireAltLookup>()
        if (isVersioned) {
            val (lookupCount, afterLookupCount) = decodeCompactU16(txBytes, offset)
            offset = afterLookupCount
            repeat(lookupCount) {
                require(offset + 32 <= txBytes.size) { "Truncated ALT lookup accountKey" }
                val altKey = Base58.encodeToString(txBytes.copyOfRange(offset, offset + 32))
                offset += 32

                val (wLen, afterWLen) = decodeCompactU16(txBytes, offset)
                offset = afterWLen
                require(offset + wLen <= txBytes.size) { "Truncated ALT writableIndexes" }
                val wIndexes = List(wLen) { i -> txBytes[offset + i].toInt() and 0xFF }
                offset += wLen

                val (rLen, afterRLen) = decodeCompactU16(txBytes, offset)
                offset = afterRLen
                require(offset + rLen <= txBytes.size) { "Truncated ALT readonlyIndexes" }
                val rIndexes = List(rLen) { i -> txBytes[offset + i].toInt() and 0xFF }
                offset += rLen

                altLookups.add(
                    DecodedWireAltLookup(
                        accountKey = altKey,
                        writableIndexes = wIndexes,
                        readonlyIndexes = rIndexes,
                    ),
                )
            }
        }

        return DecodedWireTransaction(
            isVersionedV0 = isVersioned,
            signatureCount = sigCount,
            messageOffset = messageOffset,
            numRequiredSignatures = numRequiredSignatures,
            numReadonlySignedAccounts = numReadonlySignedAccounts,
            numReadonlyUnsignedAccounts = numReadonlyUnsignedAccounts,
            staticAccountKeys = staticKeys,
            recentBlockhash = recentBlockhash,
            instructions = instructions,
            addressTableLookups = altLookups,
            byteLength = txBytes.size,
        )
    }

    // -------------------------------------------------------------------------
    // Local Legacy Transaction Builder (Squads Votes + Devnet SOL Transfer)
    // -------------------------------------------------------------------------

    data class AccountMeta(
        val pubkey: String,
        val isSigner: Boolean,
        val isWritable: Boolean,
    )

    data class InstructionSpec(
        val programId: String,
        val accounts: List<AccountMeta>,
        val data: ByteArray,
    )

    fun compileUnsignedLegacyTransaction(
        feePayer: String,
        recentBlockhash: String,
        instructions: List<InstructionSpec>,
    ): ByteArray {
        require(instructions.isNotEmpty()) { "At least one instruction is required" }
        val blockhashBytes = decodePubkey32(recentBlockhash)

        // Merge account privileges across feePayer + all instruction metas + programIds
        val signerMap = LinkedHashMap<String, Boolean>() // pubkey -> isWritable
        val nonSignerMap = LinkedHashMap<String, Boolean>() // pubkey -> isWritable

        signerMap[feePayer] = true

        for (ix in instructions) {
            for (meta in ix.accounts) {
                if (meta.isSigner) {
                    val prev = signerMap[meta.pubkey] ?: false
                    signerMap[meta.pubkey] = prev || meta.isWritable
                    nonSignerMap.remove(meta.pubkey)
                } else if (!signerMap.containsKey(meta.pubkey)) {
                    val prev = nonSignerMap[meta.pubkey] ?: false
                    nonSignerMap[meta.pubkey] = prev || meta.isWritable
                }
            }
            if (!signerMap.containsKey(ix.programId)) {
                nonSignerMap.putIfAbsent(ix.programId, false)
            }
        }

        val writableSigners = ArrayList<String>()
        val readonlySigners = ArrayList<String>()
        writableSigners.add(feePayer)
        for ((key, writable) in signerMap) {
            if (key == feePayer) continue
            if (writable) writableSigners.add(key) else readonlySigners.add(key)
        }
        val writableNonSigners = nonSignerMap.entries.filter { it.value }.map { it.key }
        val readonlyNonSigners = nonSignerMap.entries.filter { !it.value }.map { it.key }

        val accountKeys = writableSigners + readonlySigners + writableNonSigners + readonlyNonSigners
        val keyIndex = accountKeys.withIndex().associate { it.value to it.index }

        val numRequiredSignatures = writableSigners.size + readonlySigners.size
        val numReadonlySigned = readonlySigners.size
        val numReadonlyUnsigned = readonlyNonSigners.size

        val out = ByteArrayOutputStream()
        // Empty signature slots for unsigned transaction (MWA / wallet fills these)
        out.write(encodeCompactU16(numRequiredSignatures))
        repeat(numRequiredSignatures) {
            out.write(ByteArray(64))
        }
        // Header
        out.write(numRequiredSignatures)
        out.write(numReadonlySigned)
        out.write(numReadonlyUnsigned)
        // Account keys
        out.write(encodeCompactU16(accountKeys.size))
        for (key in accountKeys) {
            out.write(decodePubkey32(key))
        }
        // Recent blockhash
        out.write(blockhashBytes)
        // Compiled instructions
        out.write(encodeCompactU16(instructions.size))
        for (ix in instructions) {
            out.write(keyIndex.getValue(ix.programId))
            out.write(encodeCompactU16(ix.accounts.size))
            for (meta in ix.accounts) {
                out.write(keyIndex.getValue(meta.pubkey))
            }
            out.write(encodeCompactU16(ix.data.size))
            out.write(ix.data)
        }
        return out.toByteArray()
    }

    /**
     * Locally constructs a Squads v4 proposalApprove, proposalReject, or proposalCancel
     * unsigned legacy transaction in Kotlin (Amendment v1.1 P0).
     */
    fun buildLocalSquadsVoteTransaction(
        multisigPda: String,
        proposalPda: String,
        memberWallet: String,
        discriminator: ByteArray,
        recentBlockhash: String,
        memo: String? = null,
    ): ByteArray {
        require(discriminator.size == 8) { "Discriminator must be 8 bytes" }
        val dataOut = ByteArrayOutputStream()
        dataOut.write(discriminator)
        if (memo == null) {
            dataOut.write(0) // Option::None
        } else {
            val memoBytes = memo.toByteArray(Charsets.UTF_8)
            dataOut.write(1) // Option::Some
            dataOut.write(u32ToLeBytes(memoBytes.size))
            dataOut.write(memoBytes)
        }

        val ix = InstructionSpec(
            programId = SQUADS_V4_PROGRAM_ID,
            accounts = listOf(
                AccountMeta(pubkey = multisigPda, isSigner = false, isWritable = false),
                AccountMeta(pubkey = memberWallet, isSigner = true, isWritable = true),
                AccountMeta(pubkey = proposalPda, isSigner = false, isWritable = true),
            ),
            data = dataOut.toByteArray(),
        )
        return compileUnsignedLegacyTransaction(
            feePayer = memberWallet,
            recentBlockhash = recentBlockhash,
            instructions = listOf(ix),
        )
    }

    /**
     * Locally constructs a Priority C Devnet SystemProgram.transfer unsigned transaction.
     */
    fun buildSystemTransferTransaction(
        fromWallet: String,
        toWallet: String,
        lamports: Long,
        recentBlockhash: String,
    ): ByteArray {
        require(lamports > 0L) { "Transfer amount must be positive" }
        val data = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(2) // SystemInstruction::Transfer = 2
            .putLong(lamports)
            .array()

        val ix = InstructionSpec(
            programId = SYSTEM_PROGRAM_ID,
            accounts = listOf(
                AccountMeta(pubkey = fromWallet, isSigner = true, isWritable = true),
                AccountMeta(pubkey = toWallet, isSigner = false, isWritable = true),
            ),
            data = data,
        )
        return compileUnsignedLegacyTransaction(
            feePayer = fromWallet,
            recentBlockhash = recentBlockhash,
            instructions = listOf(ix),
        )
    }

    // -------------------------------------------------------------------------
    // Squads v4 Borsh Account Decoders
    // -------------------------------------------------------------------------

    data class DecodedMultisigMember(
        val key: String,
        val permissionMask: Int,
    ) {
        val canInitiate: Boolean get() = (permissionMask and 1) != 0
        val canVote: Boolean get() = (permissionMask and 2) != 0
        val canExecute: Boolean get() = (permissionMask and 4) != 0
    }

    data class DecodedMultisigAccount(
        val createKey: String,
        val configAuthority: String,
        val threshold: Int,
        val timeLock: Long,
        val transactionIndex: ULong,
        val staleTransactionIndex: ULong,
        val rentCollector: String?,
        val bump: Int,
        val members: List<DecodedMultisigMember>,
    )

    data class DecodedProposalAccount(
        val multisig: String,
        val transactionIndex: ULong,
        val statusTag: Int,
        val statusTimestampSec: Long?,
        val bump: Int,
        val approved: List<String>,
        val rejected: List<String>,
        val cancelled: List<String>,
    )

    data class DecodedVaultCompiledIx(
        val programIdIndex: Int,
        val accountIndexes: List<Int>,
        val data: ByteArray,
    )

    data class DecodedVaultAltLookup(
        val accountKey: String,
        val writableIndexes: List<Int>,
        val readonlyIndexes: List<Int>,
    )

    data class DecodedVaultTransactionAccount(
        val multisig: String,
        val creator: String,
        val index: ULong,
        val bump: Int,
        val vaultIndex: Int,
        val vaultBump: Int,
        val ephemeralSignerBumps: List<Int>,
        val numSigners: Int,
        val numWritableSigners: Int,
        val numWritableNonSigners: Int,
        val accountKeys: List<String>,
        val instructions: List<DecodedVaultCompiledIx>,
        val addressTableLookups: List<DecodedVaultAltLookup>,
    )

    fun decodeMultisigAccount(data: ByteArray): DecodedMultisigAccount {
        require(data.size >= 8 + 32 + 32 + 2 + 4 + 8 + 8 + 1 + 1 + 4) {
            "Multisig account data too short (${data.size} bytes)"
        }
        val disc = data.copyOfRange(0, 8)
        require(disc.contentEquals(MULTISIG_ACCOUNT_DISC)) {
            "Invalid Multisig discriminator: ${bytesToHex(disc)}"
        }
        val reader = BorshReader(data, 8)
        val createKey = reader.readPubkey()
        val configAuthority = reader.readPubkey()
        val threshold = reader.readU16()
        val timeLock = reader.readU32().toLong()
        val txIndex = reader.readU64()
        val staleIndex = reader.readU64()
        val rentCollectorTag = reader.readU8()
        val rentCollector = if (rentCollectorTag == 1) reader.readPubkey() else null
        val bump = reader.readU8()
        val memberCount = reader.readU32().toInt()
        val members = List(memberCount) {
            val key = reader.readPubkey()
            val mask = reader.readU8()
            DecodedMultisigMember(key = key, permissionMask = mask)
        }
        return DecodedMultisigAccount(
            createKey = createKey,
            configAuthority = configAuthority,
            threshold = threshold,
            timeLock = timeLock,
            transactionIndex = txIndex,
            staleTransactionIndex = staleIndex,
            rentCollector = rentCollector,
            bump = bump,
            members = members,
        )
    }

    fun decodeProposalAccount(data: ByteArray): DecodedProposalAccount {
        require(data.size >= 8 + 32 + 8 + 1 + 1 + 12) {
            "Proposal account data too short (${data.size} bytes)"
        }
        val disc = data.copyOfRange(0, 8)
        require(disc.contentEquals(PROPOSAL_ACCOUNT_DISC)) {
            "Invalid Proposal discriminator: ${bytesToHex(disc)}"
        }
        val reader = BorshReader(data, 8)
        val multisig = reader.readPubkey()
        val txIndex = reader.readU64()
        val statusTag = reader.readU8()
        // Variant 4 = Executing (no timestamp); all other variants have i64 LE timestamp
        val timestampSec = if (statusTag == 4) null else reader.readI64()
        val bump = reader.readU8()
        val approved = reader.readPubkeyVec()
        val rejected = reader.readPubkeyVec()
        val cancelled = reader.readPubkeyVec()
        return DecodedProposalAccount(
            multisig = multisig,
            transactionIndex = txIndex,
            statusTag = statusTag,
            statusTimestampSec = timestampSec,
            bump = bump,
            approved = approved,
            rejected = rejected,
            cancelled = cancelled,
        )
    }

    fun decodeVaultTransactionAccount(data: ByteArray): DecodedVaultTransactionAccount {
        require(data.size >= 87) {
            "VaultTransaction account data too short (${data.size} bytes)"
        }
        val disc = data.copyOfRange(0, 8)
        require(disc.contentEquals(VAULT_TX_ACCOUNT_DISC)) {
            "Invalid VaultTransaction discriminator: ${bytesToHex(disc)}"
        }
        val reader = BorshReader(data, 8)
        val multisig = reader.readPubkey()
        val creator = reader.readPubkey()
        val index = reader.readU64()
        val bump = reader.readU8()
        val vaultIndex = reader.readU8()
        val vaultBump = reader.readU8()
        val ephemeralLen = reader.readU32().toInt()
        val ephemeralBumps = List(ephemeralLen) { reader.readU8() }

        val numSigners = reader.readU8()
        val numWritableSigners = reader.readU8()
        val numWritableNonSigners = reader.readU8()
        val accountKeys = reader.readPubkeyVec()

        val ixCount = reader.readU32().toInt()
        val instructions = List(ixCount) {
            val programIdIndex = reader.readU8()
            val accLen = reader.readU32().toInt()
            val accIndexes = List(accLen) { reader.readU8() }
            val dataLen = reader.readU32().toInt()
            val ixData = reader.readBytes(dataLen)
            DecodedVaultCompiledIx(
                programIdIndex = programIdIndex,
                accountIndexes = accIndexes,
                data = ixData,
            )
        }

        val altCount = reader.readU32().toInt()
        val altLookups = List(altCount) {
            val altKey = reader.readPubkey()
            val wLen = reader.readU32().toInt()
            val wIndexes = List(wLen) { reader.readU8() }
            val rLen = reader.readU32().toInt()
            val rIndexes = List(rLen) { reader.readU8() }
            DecodedVaultAltLookup(
                accountKey = altKey,
                writableIndexes = wIndexes,
                readonlyIndexes = rIndexes,
            )
        }

        return DecodedVaultTransactionAccount(
            multisig = multisig,
            creator = creator,
            index = index,
            bump = bump,
            vaultIndex = vaultIndex,
            vaultBump = vaultBump,
            ephemeralSignerBumps = ephemeralBumps,
            numSigners = numSigners,
            numWritableSigners = numWritableSigners,
            numWritableNonSigners = numWritableNonSigners,
            accountKeys = accountKeys,
            instructions = instructions,
            addressTableLookups = altLookups,
        )
    }

    /**
     * Resolves packed 32-byte addresses inside an Address Lookup Table account
     * after skipping the 56-byte ALT header.
     */
    fun decodeAddressLookupTableAddresses(altAccountData: ByteArray): List<String> {
        if (altAccountData.size < ALT_ACCOUNT_HEADER_BYTES) return emptyList()
        val payloadLen = altAccountData.size - ALT_ACCOUNT_HEADER_BYTES
        val count = payloadLen / 32
        return List(count) { i ->
            val start = ALT_ACCOUNT_HEADER_BYTES + i * 32
            Base58.encodeToString(altAccountData.copyOfRange(start, start + 32))
        }
    }

    // -------------------------------------------------------------------------
    // SPL / Token-2022 Mint Inspector (82B + AccountType byte 165 + TLV tags)
    // -------------------------------------------------------------------------

    data class DecodedTokenMint(
        val mintAuthority: String?,
        val supply: ULong,
        val decimals: Int,
        val isInitialized: Boolean,
        val freezeAuthority: String?,
        val isToken2022WithExtensions: Boolean,
        val transferFeeBps: Int? = null,
        val transferFeeMaximumRaw: ULong? = null,
        val defaultAccountState: Int? = null, // 0=Uninitialized, 1=Initialized, 2=Frozen
        val nonTransferable: Boolean = false,
        val permanentDelegate: String? = null,
        val transferHookProgramId: String? = null,
        val metadataPointerAddress: String? = null,
        val tokenGroupAddress: String? = null,
        val tokenGroupMemberGroup: String? = null,
        val extensionTags: List<Int> = emptyList(),
    )

    fun decodeTokenMint(data: ByteArray): DecodedTokenMint {
        require(data.size >= 82) { "Mint account data too short (${data.size} bytes)" }
        val reader = BorshReader(data, 0)
        val mintAuthOpt = reader.readU32().toInt()
        val mintAuthKey = reader.readPubkey()
        val supply = reader.readU64()
        val decimals = reader.readU8()
        val isInitialized = reader.readU8() != 0
        val freezeAuthOpt = reader.readU32().toInt()
        val freezeAuthKey = reader.readPubkey()

        var transferFeeBps: Int? = null
        var transferFeeMaxRaw: ULong? = null
        var defaultState: Int? = null
        var nonTransferable = false
        var permanentDelegate: String? = null
        var transferHookProgramId: String? = null
        var metadataPointerAddress: String? = null
        var tokenGroupAddress: String? = null
        var tokenGroupMemberGroup: String? = null
        val tags = ArrayList<Int>()
        var hasExtensions = false

        // Token-2022 TLV starts at byte 166 when byte 165 == AccountType.Mint (1)
        if (data.size > 166 && (data[165].toInt() and 0xFF) == 1) {
            hasExtensions = true
            var offset = 166
            while (offset + 4 <= data.size) {
                val extType = readU16Le(data, offset)
                val extLen = readU16Le(data, offset + 2)
                offset += 4
                if (extType == 0 && extLen == 0) break // Uninitialized padding
                if (offset + extLen > data.size) break
                tags.add(extType)
                val extEnd = offset + extLen
                when (extType) {
                    EXT_TRANSFER_FEE_CONFIG -> {
                        // 32 (configAuth) + 32 (withdrawAuth) + 8 (withheld) + 18 (olderFee) + 18 (newerFee) = 108
                        if (extLen >= 108) {
                            // newerTransferFee starts at offset + 90: epoch(8) + maximumFee(8) + bps(2)
                            val newerStart = offset + 90
                            transferFeeMaxRaw = readU64Le(data, newerStart + 8)
                            transferFeeBps = readU16Le(data, newerStart + 16)
                        }
                    }
                    EXT_DEFAULT_ACCOUNT_STATE -> {
                        if (extLen >= 1) {
                            defaultState = data[offset].toInt() and 0xFF
                        }
                    }
                    EXT_NON_TRANSFERABLE -> {
                        nonTransferable = true
                    }
                    EXT_PERMANENT_DELEGATE -> {
                        if (extLen >= 32) {
                            val delBytes = data.copyOfRange(offset, offset + 32)
                            if (delBytes.any { it != 0.toByte() }) {
                                permanentDelegate = Base58.encodeToString(delBytes)
                            }
                        }
                    }
                    EXT_TRANSFER_HOOK -> {
                        // authority(32) + programId(32)
                        if (extLen >= 64) {
                            val progBytes = data.copyOfRange(offset + 32, offset + 64)
                            if (progBytes.any { it != 0.toByte() }) {
                                transferHookProgramId = Base58.encodeToString(progBytes)
                            }
                        }
                    }
                    EXT_METADATA_POINTER -> {
                        // authority(32) + metadataAddress(32)
                        if (extLen >= 64) {
                            val metaBytes = data.copyOfRange(offset + 32, offset + 64)
                            if (metaBytes.any { it != 0.toByte() }) {
                                metadataPointerAddress = Base58.encodeToString(metaBytes)
                            }
                        }
                    }
                    EXT_TOKEN_GROUP -> {
                        // updateAuthority(32) + mint(32)
                        if (extLen >= 64) {
                            tokenGroupAddress = Base58.encodeToString(data.copyOfRange(offset + 32, offset + 64))
                        }
                    }
                    EXT_TOKEN_GROUP_MEMBER -> {
                        // mint(32) + group(32) + memberNumber(4)
                        if (extLen >= 64) {
                            tokenGroupMemberGroup = Base58.encodeToString(data.copyOfRange(offset + 32, offset + 64))
                        }
                    }
                }
                offset = extEnd
            }
        }

        return DecodedTokenMint(
            mintAuthority = if (mintAuthOpt == 1) mintAuthKey else null,
            supply = supply,
            decimals = decimals,
            isInitialized = isInitialized,
            freezeAuthority = if (freezeAuthOpt == 1) freezeAuthKey else null,
            isToken2022WithExtensions = hasExtensions,
            transferFeeBps = transferFeeBps,
            transferFeeMaximumRaw = transferFeeMaxRaw,
            defaultAccountState = defaultState,
            nonTransferable = nonTransferable,
            permanentDelegate = permanentDelegate,
            transferHookProgramId = transferHookProgramId,
            metadataPointerAddress = metadataPointerAddress,
            tokenGroupAddress = tokenGroupAddress,
            tokenGroupMemberGroup = tokenGroupMemberGroup,
            extensionTags = tags,
        )
    }

    fun readU16Le(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

    fun readU32Le(data: ByteArray, offset: Int): UInt =
        ((data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)).toUInt()

    fun readU64Le(data: ByteArray, offset: Int): ULong {
        var result = 0UL
        for (i in 0 until 8) {
            result = result or ((data[offset + i].toLong() and 0xFFL).toULong() shl (i * 8))
        }
        return result
    }

    private class BorshReader(
        private val data: ByteArray,
        private var offset: Int = 0,
    ) {
        fun readU8(): Int {
            require(offset + 1 <= data.size) { "EOF reading u8 at $offset" }
            return data[offset++].toInt() and 0xFF
        }

        fun readU16(): Int {
            require(offset + 2 <= data.size) { "EOF reading u16 at $offset" }
            val v = readU16Le(data, offset)
            offset += 2
            return v
        }

        fun readU32(): UInt {
            require(offset + 4 <= data.size) { "EOF reading u32 at $offset" }
            val v = readU32Le(data, offset)
            offset += 4
            return v
        }

        fun readU64(): ULong {
            require(offset + 8 <= data.size) { "EOF reading u64 at $offset" }
            val v = readU64Le(data, offset)
            offset += 8
            return v
        }

        fun readI64(): Long = readU64().toLong()

        fun readBytes(len: Int): ByteArray {
            require(len >= 0 && offset + len <= data.size) { "EOF reading $len bytes at $offset" }
            val out = data.copyOfRange(offset, offset + len)
            offset += len
            return out
        }

        fun readPubkey(): String = Base58.encodeToString(readBytes(32))

        fun readPubkeyVec(): List<String> {
            val count = readU32().toInt()
            require(count in 0..4096) { "Unreasonable pubkey vec length: $count" }
            return List(count) { readPubkey() }
        }
    }
}
