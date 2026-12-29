/*
 * Small byte helpers for the BLE protocols.
 *
 * Both device families transmit numbers as unsigned little-endian values (least significant
 * byte first). Kotlin bytes are signed, therefore every byte is brought to 0..255 with
 * `and 0xFF` before combining.
 */
package sunny.app.sb.vapo.protocol

/**
 * Builds a complete Storz & Bickel UUID from the 8-character prefix.
 * All vendor-specific UUIDs end with "-5354-4f52-5a26-4249434b454c",
 * which is "STORZ&BICKEL" in ASCII.
 */
internal fun sbUuid(prefix: String): String = "$prefix-5354-4f52-5a26-4249434b454c"

/** Byte at position [i] as 0..255. */
internal fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF

/** 16-bit little endian from position [i]. */
internal fun ByteArray.u16le(i: Int): Int = u8(i) or (u8(i + 1) shl 8)

/** 24-bit little endian from position [i] (Venty: run times in minutes). */
internal fun ByteArray.u24le(i: Int): Int = u16le(i) or (u8(i + 2) shl 16)

/** 32-bit little endian from position [i], as Long so values ≥ 2^31 do not become negative. */
internal fun ByteArray.u32le(i: Int): Long =
    (u16le(i).toLong()) or (u16le(i + 2).toLong() shl 16)

/** Encodes [v] as 4 bytes little endian. */
internal fun u32leBytes(v: Long): ByteArray = byteArrayOf(
    (v and 0xFF).toByte(),
    ((v shr 8) and 0xFF).toByte(),
    ((v shr 16) and 0xFF).toByte(),
    ((v shr 24) and 0xFF).toByte(),
)

/** ASCII text from a byte range, without null bytes and surrounding whitespace. */
internal fun ByteArray.ascii(from: Int = 0, toExclusive: Int = size): String {
    val end = toExclusive.coerceAtMost(size)
    if (from >= end) return ""
    return buildString {
        for (i in from until end) {
            val c = u8(i)
            if (c in 32..126) append(c.toChar())
        }
    }.trim()
}

/** Hex representation "01 02 ff" for logs and tests. */
fun ByteArray.toHex(): String = joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
