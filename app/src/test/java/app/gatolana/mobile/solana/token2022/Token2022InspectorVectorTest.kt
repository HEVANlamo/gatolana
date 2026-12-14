package app.gatolana.mobile.solana.token2022

import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.solana.squads.Base58Codec
import app.gatolana.mobile.solana.squads.BorshWriter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Token2022InspectorVectorTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun readVectorBytes(fileName: String): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream(fileName)
        assertNotNull("Missing test vector file: $fileName", stream)
        return stream!!.use { it.readBytes() }
    }

    @Serializable
    private data class ExpectedFeeWindow(
        val epoch: String,
        val transferFeeBasisPoints: Int,
        val maximumFee: String,
    )

    @Serializable
    private data class ExpectedExtension(
        val tag: Int,
        val name: String,
        val byteLength: Int,
        val transferFeeConfigAuthority: String? = null,
        val withdrawWithheldAuthority: String? = null,
        val withheldAmount: String? = null,
        val olderTransferFee: ExpectedFeeWindow? = null,
        val newerTransferFee: ExpectedFeeWindow? = null,
        val delegate: String? = null,
        val state: Int? = null,
        val stateName: String? = null,
    )

    @Serializable
    private data class ExpectedToken2022Mint(
        val mintAddress: String,
        val tokenProgram: String,
        val accountTypeByte: Int,
        val mintAuthority: String? = null,
        val freezeAuthority: String? = null,
        val supply: String,
        val decimals: Int,
        val isInitialized: Boolean,
        val extensions: List<ExpectedExtension>,
    )

    @Test
    fun decodesToken2022TrapMintMatchingByteVector() {
        val raw = readVectorBytes("token2022_trap_mint.bin")
        val expected = json.decodeFromString<ExpectedToken2022Mint>(
            readVectorBytes("token2022_trap_mint.expected.json").decodeToString(),
        )

        val decoded = Token2022Inspector.inspectMint(raw)
        assertEquals(expected.accountTypeByte, decoded.accountTypeByte)
        assertEquals(expected.mintAuthority, decoded.mintAuthority)
        assertEquals(expected.freezeAuthority, decoded.freezeAuthority)
        assertEquals(expected.supply, decoded.supply.toString())
        assertEquals(expected.decimals, decoded.decimals)
        assertEquals(expected.isInitialized, decoded.isInitialized)
        assertEquals(expected.extensions.size, decoded.extensions.size)

        val feeExt = decoded.extensions.filterIsInstance<Token2022Extension.TransferFeeConfig>().single()
        val expFee = expected.extensions.single { it.tag == Token2022ExtensionTags.TRANSFER_FEE_CONFIG }
        assertEquals(expFee.byteLength, feeExt.byteLength)
        assertEquals(expFee.transferFeeConfigAuthority, feeExt.transferFeeConfigAuthority)
        assertEquals(expFee.withdrawWithheldAuthority, feeExt.withdrawWithheldAuthority)
        assertEquals(expFee.withheldAmount, feeExt.withheldAmount.toString())
        assertEquals(expFee.olderTransferFee!!.epoch, feeExt.olderTransferFee.epoch.toString())
        assertEquals(expFee.olderTransferFee.transferFeeBasisPoints, feeExt.olderTransferFee.transferFeeBasisPoints)
        assertEquals(expFee.olderTransferFee.maximumFee, feeExt.olderTransferFee.maximumFee.toString())
        assertEquals(expFee.newerTransferFee!!.epoch, feeExt.newerTransferFee.epoch.toString())
        assertEquals(expFee.newerTransferFee.transferFeeBasisPoints, feeExt.newerTransferFee.transferFeeBasisPoints)
        assertEquals(expFee.newerTransferFee.maximumFee, feeExt.newerTransferFee.maximumFee.toString())

        val permDelExt = decoded.extensions.filterIsInstance<Token2022Extension.PermanentDelegate>().single()
        val expPermDel = expected.extensions.single { it.tag == Token2022ExtensionTags.PERMANENT_DELEGATE }
        assertEquals(expPermDel.byteLength, permDelExt.byteLength)
        assertEquals(expPermDel.delegate, permDelExt.delegate)

        val defStateExt = decoded.extensions.filterIsInstance<Token2022Extension.DefaultAccountState>().single()
        val expDefState = expected.extensions.single { it.tag == Token2022ExtensionTags.DEFAULT_ACCOUNT_STATE }
        assertEquals(expDefState.byteLength, defStateExt.byteLength)
        assertEquals(expDefState.state, defStateExt.state)
        assertEquals(expDefState.stateName, defStateExt.stateName)
        assertTrue(defStateExt.isFrozenByDefault)

        // Verify permission items strictly use EXISTING_TOKEN_PERMISSION scope
        val permissions = decoded.toExistingPermissionItems(expected.mintAddress)
        assertTrue(permissions.all { it.scope == PermissionScope.EXISTING_TOKEN_PERMISSION })
        assertTrue(permissions.any { it.extensionTag == Token2022ExtensionTags.TRANSFER_FEE_CONFIG && it.transferFeeBps == 500 })
        assertTrue(permissions.any { it.extensionTag == Token2022ExtensionTags.PERMANENT_DELEGATE && it.authorityAddress == expPermDel.delegate })
        assertTrue(permissions.any { it.extensionTag == Token2022ExtensionTags.DEFAULT_ACCOUNT_STATE })

        // Verify interoperability with MintPermissionSnapshot
        val snapshot = decoded.toMintPermissionSnapshot(expected.mintAddress, expected.tokenProgram)
        assertEquals(500, snapshot.transferFeeBps)
        assertEquals(expPermDel.delegate, snapshot.permanentDelegate)
        assertEquals(2, snapshot.defaultAccountState)
    }

    @Test
    fun decodesAllSpecExtensionTagsIncludingSgtGroupMember() {
        val hookProg = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
        val hookAuth = "5nVxAXJ8JTLBjr6YeTaShT2Qi7TSr1oXMBsnGaRsvMMZ"
        val metaAddr = "6w64gdXHkjryGt8BqR4GVrcZsxT2otd5Gh6WuNB8kWuM"
        val mintAddr = "AW3AAFESYX76A4HXnyzccxaWpL5ngHZGM5pGbRpCG1z5"
        val sgtGroup = Token2022ExtensionTags.SGT_GROUP_ADDRESS

        val writer = BorshWriter(512)
        // Base 82-byte mint
        writer.writeU32(0L).writeBytes(ByteArray(32)) // no mintAuthority
        writer.writeU64(1UL).writeU8(0).writeU8(1) // supply=1, decimals=0, isInitialized=true
        writer.writeU32(0L).writeBytes(ByteArray(32)) // no freezeAuthority
        // Padding up to 165
        writer.writeBytes(ByteArray(165 - 82))
        writer.writeU8(Token2022Inspector.ACCOUNT_TYPE_MINT)

        // Tag 9: NonTransferable (len 0)
        writer.writeU16(Token2022ExtensionTags.NON_TRANSFERABLE).writeU16(0)

        // Tag 14: TransferHook (len 64)
        writer.writeU16(Token2022ExtensionTags.TRANSFER_HOOK).writeU16(64)
        writer.writeBytes(Base58Codec.decodePubkey(hookAuth))
        writer.writeBytes(Base58Codec.decodePubkey(hookProg))

        // Tag 18: MetadataPointer (len 64)
        writer.writeU16(Token2022ExtensionTags.METADATA_POINTER).writeU16(64)
        writer.writeBytes(Base58Codec.decodePubkey(hookAuth))
        writer.writeBytes(Base58Codec.decodePubkey(metaAddr))

        // Tag 21: TokenGroup (len 80)
        writer.writeU16(Token2022ExtensionTags.TOKEN_GROUP).writeU16(80)
        writer.writeBytes(Base58Codec.decodePubkey(hookAuth))
        writer.writeBytes(Base58Codec.decodePubkey(sgtGroup))
        writer.writeU64(42UL).writeU64(10000UL)

        // Tag 23: TokenGroupMember (len 72)
        writer.writeU16(Token2022ExtensionTags.TOKEN_GROUP_MEMBER).writeU16(72)
        writer.writeBytes(Base58Codec.decodePubkey(mintAddr))
        writer.writeBytes(Base58Codec.decodePubkey(sgtGroup))
        writer.writeU64(7UL)

        val decoded = Token2022Inspector.inspectMint(writer.toByteArray())
        assertEquals(5, decoded.extensions.size)
        assertTrue(decoded.extensions[0] is Token2022Extension.NonTransferable)

        val hook = decoded.extensions[1] as Token2022Extension.TransferHook
        assertEquals(hookAuth, hook.authority)
        assertEquals(hookProg, hook.programId)

        val meta = decoded.extensions[2] as Token2022Extension.MetadataPointer
        assertEquals(metaAddr, meta.metadataAddress)

        val group = decoded.extensions[3] as Token2022Extension.TokenGroup
        assertEquals(sgtGroup, group.mint)
        assertEquals(42UL, group.size)
        assertEquals(10000UL, group.maxSize)

        val member = decoded.extensions[4] as Token2022Extension.TokenGroupMember
        assertEquals(mintAddr, member.mint)
        assertEquals(sgtGroup, member.group)
        assertEquals(7UL, member.memberNumber)
        assertTrue(member.isSgtGroupMember)
    }
}
