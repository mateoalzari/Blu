package io.github.mateoalzari.blu.protocol

import io.github.mateoalzari.blu.protocol.TextMessage.Encoded
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMessageTest {
    @Test
    fun `ida y vuelta con tildes y emojis`() {
        val text = "¿Alguien vio mi campera? Está al lado del ñandú 🎸"
        val encoded = TextMessage.encode(text, mtu = 185) as Encoded.Ready
        assertEquals(text, TextMessage.decode(encoded.bytes))
    }

    @Test
    fun `viaja como UTF-8 sin cabecera`() {
        val encoded = TextMessage.encode("hola", mtu = 23) as Encoded.Ready
        assertArrayEquals(byteArrayOf(0x68, 0x6F, 0x6C, 0x61), encoded.bytes)
    }

    @Test
    fun `entra justo en el limite y no entra con un byte mas`() {
        assertTrue(TextMessage.encode("a".repeat(20), mtu = 23) is Encoded.Ready)
        assertEquals(Encoded.TooLong(21, 20), TextMessage.encode("a".repeat(21), mtu = 23))
    }

    @Test
    fun `el limite cuenta bytes y no caracteres`() {
        assertTrue(TextMessage.encode("ñ".repeat(10), mtu = 23) is Encoded.Ready)
        assertEquals(Encoded.TooLong(22, 20), TextMessage.encode("ñ".repeat(11), mtu = 23))
        assertEquals(4, TextMessage.sizeBytes("🎸"))
    }

    @Test
    fun `con MTU 517 el tope es 512`() {
        assertTrue(TextMessage.encode("a".repeat(512), mtu = 517) is Encoded.Ready)
        assertEquals(Encoded.TooLong(513, 512), TextMessage.encode("a".repeat(513), mtu = 517))
    }

    @Test
    fun `no manda mensajes vacios`() {
        assertEquals(Encoded.Empty, TextMessage.encode("", mtu = 185))
        assertEquals(Encoded.Empty, TextMessage.encode(" \n ", mtu = 185))
    }

    @Test
    fun `descarta datos vacios o que no son UTF-8`() {
        assertNull(TextMessage.decode(byteArrayOf()))
        assertNull(TextMessage.decode(byteArrayOf(0x68, 0xFF.toByte())))
        assertNull(TextMessage.decode("ñ".encodeToByteArray().copyOf(1)))
    }
}
