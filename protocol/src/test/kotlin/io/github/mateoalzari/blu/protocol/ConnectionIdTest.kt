package io.github.mateoalzari.blu.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionIdTest {
    private fun id(vararg bytes: Int) =
        ConnectionId.fromBytes(ByteArray(bytes.size) { bytes[it].toByte() })!!

    @Test
    fun `se codifica en big-endian`() {
        val bytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        assertArrayEquals(bytes, ConnectionId(0x0102030405060708uL).toBytes())
        assertEquals(ConnectionId(0x0102030405060708uL), ConnectionId.fromBytes(bytes))
    }

    @Test
    fun `ida y vuelta con bytes altos`() {
        val original = ConnectionId(0xFF80007FFEDCBA98uL)
        assertEquals(original, ConnectionId.fromBytes(original.toBytes()))
    }

    @Test
    fun `la comparacion es sin signo`() {
        val low = id(0x7F, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF)
        val high = id(0x80, 0, 0, 0, 0, 0, 0, 0)
        assertTrue(low.initiatesConnectionTo(high))
        assertFalse(high.initiatesConnectionTo(low))
    }

    @Test
    fun `el primer byte es el que mas pesa`() {
        assertTrue(id(1, 0, 0, 0, 0, 0, 0, 0xFF).initiatesConnectionTo(id(2, 0, 0, 0, 0, 0, 0, 0)))
    }

    @Test
    fun `de dos telefonos inicia exactamente uno`() {
        repeat(1_000) {
            val a = ConnectionId.random()
            val b = ConnectionId.random()
            assertNotEquals(a, b)
            assertTrue(a.initiatesConnectionTo(b) != b.initiatesConnectionTo(a))
        }
    }

    @Test
    fun `nadie inicia hacia su propio ID`() {
        val a = ConnectionId.random()
        assertFalse(a.initiatesConnectionTo(a))
    }

    @Test
    fun `rechaza tamanos distintos de 8 bytes`() {
        for (size in listOf(0, 7, 9)) assertNull(ConnectionId.fromBytes(ByteArray(size)))
    }
}
