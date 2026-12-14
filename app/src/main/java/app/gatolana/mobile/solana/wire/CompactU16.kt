package app.gatolana.mobile.solana.wire

import app.gatolana.mobile.solana.squads.CompactU16Codec

/**
 * Decoded Solana compact-u16 result containing the parsed integer value and bytes consumed.
 */
data class CompactU16DecodeResult(
    val value: Int,
    val bytesRead: Int,
)

/**
 * Solana short_vec / compact-u16 wire length codec.
 * Delegates canonical decoding and encoding to [CompactU16Codec].
 */
object CompactU16 {

    fun decode(data: ByteArray, offset: Int = 0): CompactU16DecodeResult {
        val (value, nextOffset) = CompactU16Codec.decode(data, offset)
        return CompactU16DecodeResult(value = value, bytesRead = nextOffset - offset)
    }

    fun encode(value: Int): ByteArray = CompactU16Codec.encode(value)
}
