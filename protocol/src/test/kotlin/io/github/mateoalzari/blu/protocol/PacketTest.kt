package io.github.mateoalzari.blu.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketTest {
    private val signature = ByteArray(64) { it.toByte() }

    @Test
    fun `la cabecera ocupa 30 bytes en el orden del protocolo`() {
        val expected = hex(
            "01" + "02" + "04" + "00" + // versión, tipo, TTL, flags
                "0102030405060708" + "a1a2a3a4a5a6a7a8" + "b1b2b3b4b5b6b7b8" +
                "0004" + "686f6c61",
        )
        assertArrayEquals(expected, packet().encode())
        assertEquals(30, packet(content = byteArrayOf()).encode().size)
    }

    @Test
    fun `el destinatario va despues del contenido y la firma al final`() {
        val bytes = packet(recipient = PeerId(0xC1uL), signature = signature).encode()
        assertEquals(0b011, bytes[3].toInt())
        assertEquals(34 + 8 + 64, bytes.size)
        assertArrayEquals(hex("00000000000000c1"), bytes.copyOfRange(34, 42))
        assertArrayEquals(signature, bytes.copyOfRange(42, 106))
    }

    @Test
    fun `ida y vuelta con todas las combinaciones de campos opcionales`() {
        for (recipient in listOf(null, PeerId(ULong.MAX_VALUE))) {
            for (sig in listOf(null, signature)) {
                val original = packet(recipient = recipient, signature = sig)
                val decoded = Packet.decode(original.encode())!!
                assertEquals(original.type, decoded.type)
                assertEquals(original.ttl, decoded.ttl)
                assertEquals(original.timestampMs, decoded.timestampMs)
                assertEquals(original.messageId, decoded.messageId)
                assertEquals(original.sender, decoded.sender)
                assertArrayEquals(original.content, decoded.content)
                assertEquals(recipient, decoded.recipient)
                assertArrayEquals(sig, decoded.signature)
            }
        }
    }

    @Test
    fun `reconoce todos los tipos de la tabla`() {
        for (code in 1..7) {
            val type = PacketType.fromCode(code)!!
            assertEquals(type, Packet.decode(packet(type = type).encode())!!.type)
        }
    }

    @Test
    fun `acepta 1024 bytes de contenido y no uno mas`() {
        val max = packet(ByteArray(1_024), recipient = PeerId(1uL), signature = signature).encode()
        assertEquals(1_126, max.size)
        assertNotNull(Packet.decode(max))
        assertThrows(IllegalArgumentException::class.java) { packet(ByteArray(1_025)) }

        val tooLong = packet().encode().copyOf(30 + 1_025)
        tooLong.putBigEndian(28, 1_025uL, size = 2)
        assertNull(Packet.decode(tooLong))
    }

    @Test
    fun `rechaza paquetes cortados o con bytes de mas`() {
        val whole = packet(recipient = PeerId(1uL), signature = signature).encode()
        for (size in whole.indices) assertNull("largo $size", Packet.decode(whole.copyOf(size)))
        assertNull(Packet.decode(whole + 0))
    }

    @Test
    fun `rechaza version, tipo y flags desconocidos`() {
        fun with(index: Int, value: Int) =
            Packet.decode(packet().encode().also { it[index] = value.toByte() })
        assertNull(with(0, 2))
        assertNull(with(1, 0))
        assertNull(with(1, 8))
        assertNull(with(3, 0b1000))
        assertNull(with(3, 0b1000_0000))
        assertNull("flag de fragmento en un mensaje", with(3, 0b100))
    }

    @Test
    fun `el TTL no esta cubierto por la firma y todo lo demas si`() {
        val identity = Identity.create(testCrypto)
        val bytes = packet(recipient = PeerId(7uL)).signedWith(identity, testCrypto).encode()
        assertTrue(Packet.decode(bytes)!!.isSignedBy(identity.publicKey, testCrypto))
        for (index in bytes.indices) {
            val decoded = Packet.decode(bytes.changed(index)) ?: continue
            assertEquals(
                "byte $index",
                index == 2,
                decoded.isSignedBy(identity.publicKey, testCrypto),
            )
        }
    }

    @Test
    fun `un paquete sin firma o firmado por otro no verifica`() {
        val identity = Identity.create(testCrypto)
        val other = Identity.create(testCrypto)
        assertFalse(packet().isSignedBy(identity.publicKey, testCrypto))
        val signed = packet().signedWith(other, testCrypto)
        assertFalse(signed.isSignedBy(identity.publicKey, testCrypto))
    }

    private fun packet(content: ByteArray, recipient: PeerId? = null, signature: ByteArray? = null) =
        packet(PacketType.PUBLIC_MESSAGE, content, recipient = recipient, signature = signature)
}
