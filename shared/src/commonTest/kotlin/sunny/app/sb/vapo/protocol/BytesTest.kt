package sunny.app.sb.vapo.protocol

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The little-endian byte helpers both BLE protocols are built on (Bytes.kt). */
class BytesTest {

    private fun bytes(vararg v: Int) = v.map { it.toByte() }.toByteArray()

    @Test
    fun sbUuidAppendsTheStorzBickelSuffix() {
        assertEquals("10110001-5354-4f52-5a26-4249434b454c", sbUuid("10110001"))
    }

    @Test
    fun u8TreatsBytesAsUnsigned() {
        val b = bytes(0x00, 0x7F, 0x80, 0xFF)
        assertEquals(0, b.u8(0))
        assertEquals(127, b.u8(1))
        assertEquals(128, b.u8(2))
        assertEquals(255, b.u8(3))
    }

    @Test
    fun multiByteValuesAreLittleEndianAndUnsigned() {
        val b = bytes(0x34, 0x12, 0xFF, 0xFF, 0xFF, 0xFF)
        assertEquals(0x1234, b.u16le(0))
        assertEquals(0xFF1234, b.u24le(0))
        assertEquals(0xFFFF, b.u16le(2))
        // Values >= 2^31 stay positive (Long)
        assertEquals(0xFFFFFFFFL, b.u32le(2))
        assertEquals(0xFFFF1234L, b.u32le(0))
    }

    @Test
    fun u32leBytesRoundTrips() {
        for (v in listOf(0L, 1L, 1900L, 0x10200L, 0x7FFFFFFFL, 0xFFFFFFFFL)) {
            val enc = u32leBytes(v)
            assertEquals(4, enc.size)
            assertEquals(v, enc.u32le(0), "value $v")
        }
        assertContentEquals(bytes(0x6C, 0x07, 0x00, 0x00), u32leBytes(1900))
    }

    @Test
    fun u32leBytesKeepsOnlyTheLowest32Bits() {
        assertContentEquals(bytes(0x01, 0x00, 0x00, 0x00), u32leBytes(0x1_0000_0001L))
    }

    @Test
    fun asciiDropsNonPrintableBytesAndTrims() {
        val b = bytes(0x20, 0x56, 0x30, 0x00, 0x31, 0x0A, 0x7F, 0x20)
        assertEquals("V01", b.ascii())
    }

    @Test
    fun asciiRangeIsClampedToTheArray() {
        val b = bytes(0x41, 0x42, 0x43)
        assertEquals("BC", b.ascii(1, 99))
        assertEquals("", b.ascii(3, 5))
        assertEquals("", b.ascii(2, 1))
        assertEquals("A", b.ascii(0, 1))
    }

    @Test
    fun toHexIsLowercaseAndPadded() {
        assertEquals("01 0a ff", bytes(0x01, 0x0A, 0xFF).toHex())
        assertEquals("", ByteArray(0).toHex())
    }
}
