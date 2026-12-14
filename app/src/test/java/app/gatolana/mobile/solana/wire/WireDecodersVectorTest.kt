package app.gatolana.mobile.solana.wire

import app.gatolana.mobile.solana.squads.Base58Codec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream

class WireDecodersVectorTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun readVectorBytes(fileName: String): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream(fileName)
        assertNotNull("Missing test vector file: $fileName", stream)
        return stream!!.use { it.readBytes() }
    }

    @Serializable
    private data class ExpectedHeader(
        val numRequiredSignatures: Int,
        val numReadonlySignedAccounts: Int,
        val numReadonlyUnsignedAccounts: Int,
    )

    @Serializable
    private data class ExpectedLegacyInstruction(
        val programIdIndex: Int,
        val programId: String,
        val accounts: List<Int>,
        val dataHex: String,
    )

    @Serializable
    private data class ExpectedLegacyTx(
        val wireFormat: String,
        val signatureCount: Int,
        val signaturesHex: List<String>,
        val messageOffset: Int,
        val header: ExpectedHeader,
        val recentBlockhash: String,
        val accountKeys: List<String>,
        val instructions: List<ExpectedLegacyInstruction>,
    )

    @Serializable
    private data class ExpectedV0Instruction(
        val programIdIndex: Int,
        val accountKeyIndexes: List<Int>,
        val dataHex: String,
    )

    @Serializable
    private data class ExpectedAltLookup(
        val accountKey: String,
        val writableIndexes: List<Int>,
        val readonlyIndexes: List<Int>,
        val resolvedWritableAddresses: List<String>,
        val resolvedReadonlyAddresses: List<String>,
    )

    @Serializable
    private data class ExpectedV0Tx(
        val wireFormat: String,
        val versionPrefixByteHex: String,
        val signatureCount: Int,
        val signaturesHex: List<String>,
        val messageOffset: Int,
        val header: ExpectedHeader,
        val recentBlockhash: String,
        val staticAccountKeys: List<String>,
        val compiledInstructions: List<ExpectedV0Instruction>,
        val addressTableLookups: List<ExpectedAltLookup>,
    )

    @Test
    fun compactU16RoundTripsBoundaryValuesAndRejectsMalformed() {
        val boundaryValues = listOf(0, 1, 127, 128, 16383, 16384, 65535)
        for (value in boundaryValues) {
            val encoded = CompactU16.encode(value)
            val decoded = CompactU16.decode(encoded, 0)
            assertEquals("Round-trip mismatch for $value", value, decoded.value)
            assertEquals("Encoded length mismatch for $value", encoded.size, decoded.bytesRead)
        }

        // Non-canonical 2-byte zero (0x80, 0x00) must be rejected
        try {
            CompactU16.decode(byteArrayOf(0x80.toByte(), 0x00), 0)
            fail("Expected non-canonical 2-byte CompactU16 to throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // Truncated 2-byte encoding must be rejected
        try {
            CompactU16.decode(byteArrayOf(0x81.toByte()), 0)
            fail("Expected truncated CompactU16 to throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun decodesWireLegacyTransactionMatchingByteVector() {
        val raw = readVectorBytes("wire_legacy_tx.bin")
        val expected = json.decodeFromString<ExpectedLegacyTx>(
            readVectorBytes("wire_legacy_tx.expected.json").decodeToString(),
        )

        val tx = LegacyMessageDecoder.decodeTransaction(raw)
        assertEquals(expected.signatureCount, tx.signatures.size)
        assertEquals(expected.signaturesHex, tx.signaturesHex)
        assertEquals(expected.messageOffset, tx.messageOffset)
        assertEquals(expected.header.numRequiredSignatures, tx.message.header.numRequiredSignatures)
        assertEquals(expected.header.numReadonlySignedAccounts, tx.message.header.numReadonlySignedAccounts)
        assertEquals(expected.header.numReadonlyUnsignedAccounts, tx.message.header.numReadonlyUnsignedAccounts)
        assertEquals(expected.recentBlockhash, tx.message.recentBlockhash)
        assertEquals(expected.accountKeys, tx.message.accountKeys)
        assertEquals(expected.instructions.size, tx.message.instructions.size)

        expected.instructions.forEachIndexed { idx, expIx ->
            val actualIx = tx.message.instructions[idx]
            assertEquals(expIx.programIdIndex, actualIx.programIdIndex)
            assertEquals(expIx.programId, tx.message.accountKeys[actualIx.programIdIndex])
            assertEquals(expIx.accounts, actualIx.accountKeyIndexes)
            assertEquals(expIx.dataHex, actualIx.dataHex)
        }

        val envelope = VersionedMessageDecoder.decodeAnyWireTransaction(raw)
        assertTrue(envelope is DecodedWireEnvelope.Legacy)
    }

    @Test
    fun decodesWireV0TransactionAndResolvesAltMatchingByteVector() {
        val raw = readVectorBytes("wire_v0_tx.bin")
        val expected = json.decodeFromString<ExpectedV0Tx>(
            readVectorBytes("wire_v0_tx.expected.json").decodeToString(),
        )

        val tx = VersionedMessageDecoder.decodeTransaction(raw)
        assertEquals(expected.versionPrefixByteHex, "%02x".format(tx.message.versionPrefixByte))
        assertEquals(0, tx.message.version)
        assertEquals(expected.signatureCount, tx.signatures.size)
        assertEquals(expected.signaturesHex, tx.signaturesHex)
        assertEquals(expected.messageOffset, tx.messageOffset)
        assertEquals(expected.header.numRequiredSignatures, tx.message.header.numRequiredSignatures)
        assertEquals(expected.header.numReadonlySignedAccounts, tx.message.header.numReadonlySignedAccounts)
        assertEquals(expected.header.numReadonlyUnsignedAccounts, tx.message.header.numReadonlyUnsignedAccounts)
        assertEquals(expected.recentBlockhash, tx.message.recentBlockhash)
        assertEquals(expected.staticAccountKeys, tx.message.staticAccountKeys)
        assertEquals(expected.compiledInstructions.size, tx.message.compiledInstructions.size)

        expected.compiledInstructions.forEachIndexed { idx, expIx ->
            val actualIx = tx.message.compiledInstructions[idx]
            assertEquals(expIx.programIdIndex, actualIx.programIdIndex)
            assertEquals(expIx.accountKeyIndexes, actualIx.accountKeyIndexes)
            assertEquals(expIx.dataHex, actualIx.dataHex)
        }

        assertEquals(expected.addressTableLookups.size, tx.message.addressTableLookups.size)
        val altLookupMap = mutableMapOf<String, List<String>>()

        expected.addressTableLookups.forEachIndexed { idx, expAlt ->
            val actualAlt = tx.message.addressTableLookups[idx]
            assertEquals(expAlt.accountKey, actualAlt.accountKey)
            assertEquals(expAlt.writableIndexes, actualAlt.writableIndexes)
            assertEquals(expAlt.readonlyIndexes, actualAlt.readonlyIndexes)

            // Build a synthetic 56-byte header + address table buffer matching the expected indexes
            val tableSlots = MutableList(4) { "11111111111111111111111111111111" }
            expAlt.writableIndexes.forEachIndexed { i, slotIdx ->
                tableSlots[slotIdx] = expAlt.resolvedWritableAddresses[i]
            }
            expAlt.readonlyIndexes.forEachIndexed { i, slotIdx ->
                tableSlots[slotIdx] = expAlt.resolvedReadonlyAddresses[i]
            }
            val rawAltAccount = ByteArrayOutputStream().apply {
                write(ByteArray(VersionedMessageDecoder.ALT_METADATA_HEADER_BYTES))
                tableSlots.forEach { write(Base58Codec.decodePubkey(it)) }
            }.toByteArray()

            altLookupMap[actualAlt.accountKey] = VersionedMessageDecoder.parseAddressLookupTableAccount(rawAltAccount)
        }

        val resolved = VersionedMessageDecoder.resolveAccountKeys(tx.message, altLookupMap)
        val expectedWritable = expected.addressTableLookups.flatMap { it.resolvedWritableAddresses }
        val expectedReadonly = expected.addressTableLookups.flatMap { it.resolvedReadonlyAddresses }
        assertEquals(expectedWritable, resolved.writableFromAlt)
        assertEquals(expectedReadonly, resolved.readonlyFromAlt)
        assertEquals(
            expected.staticAccountKeys + expectedWritable + expectedReadonly,
            resolved.allAccountKeys,
        )

        val envelope = VersionedMessageDecoder.decodeAnyWireTransaction(raw)
        assertTrue(envelope is DecodedWireEnvelope.VersionedV0)
    }
}
