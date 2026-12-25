package io.github.mateoalzari.blu.protocol

import io.github.mateoalzari.blu.protocol.PacketFactory.TextResult
import io.github.mateoalzari.blu.protocol.PeerSession.Event
import io.github.mateoalzari.blu.protocol.PeerSession.Reason
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** De punta a punta: lo que arma un teléfono, leído por otro. */
class PeerSessionTest {
    private val alice = Identity.create(testCrypto)
    private val mallory = Identity.create(testCrypto)
    private val factory = PacketFactory(alice, testCrypto, clockMs = { 1_234L })
    private val session = PeerSession(testCrypto)

    private fun message(text: String, from: PacketFactory = factory) =
        (from.publicMessage(text) as TextResult.Ready).packet

    private fun receive(packet: Packet, max: Int = 509): Event =
        Fragmenter.split(packet, max)!!.map { session.receive(it, 0) }.last()

    @Test
    fun `despues del anuncio se leen los mensajes firmados`() {
        assertEquals(Event.Announced(alice.peerId), receive(factory.announcement()))
        val text = "¿Está el ñandú? 🎸"
        assertEquals(Event.Message(alice.peerId, text), receive(message(text)))
    }

    @Test
    fun `un mensaje de 1024 bytes llega partido en fragmentos`() {
        receive(factory.announcement())
        val text = "ñ".repeat(512)
        assertEquals(Event.Message(alice.peerId, text), receive(message(text), max = 182))
    }

    @Test
    fun `los paquetes salen con los valores del protocolo`() {
        for (packet in listOf(factory.announcement(), message("hola"))) {
            assertEquals(4, packet.ttl)
            assertEquals(1_234L, packet.timestampMs)
            assertEquals(alice.peerId, packet.sender)
            assertTrue(packet.isSignedBy(alice.publicKey, testCrypto))
        }
        assertArrayEquals(alice.publicKey, factory.announcement().content)
        assertTrue(message("hola").messageId != message("hola").messageId)
    }

    @Test
    fun `sin anuncio no se puede verificar`() {
        assertEquals(Event.Rejected(Reason.UNKNOWN_SENDER), receive(message("hola")))
        assertNull(session.peerId)
    }

    @Test
    fun `rechaza un mensaje sin firma o alterado`() {
        receive(factory.announcement())
        val signed = message("hola")
        val unsigned = packet(content = signed.content)
        assertEquals(Event.Rejected(Reason.BAD_SIGNATURE), receive(unsigned))
        val altered = signed.encode().changed(Packet.HEADER_BYTES)
        assertEquals(Event.Rejected(Reason.BAD_SIGNATURE), session.receive(altered, 0))
    }

    @Test
    fun `nadie puede hacerse pasar por otro`() {
        receive(factory.announcement())
        fun forged(type: PacketType, content: ByteArray) =
            Packet(type, 4, 0, 1uL, alice.peerId, content).signedWith(mallory, testCrypto)
        val bad = Event.Rejected(Reason.BAD_SIGNATURE)
        assertEquals(bad, receive(forged(PacketType.PUBLIC_MESSAGE, "soy Alice".encodeToByteArray())))
        assertEquals("clave ajena", bad, receive(forged(PacketType.ANNOUNCEMENT, mallory.publicKey)))
        assertEquals("sin la clave", bad, receive(forged(PacketType.ANNOUNCEMENT, alice.publicKey)))
        assertEquals(alice.peerId, session.peerId)
    }

    @Test
    fun `rechaza lo que no es un paquete, como el texto suelto de la fase 1`() {
        val malformed = Event.Rejected(Reason.MALFORMED)
        assertEquals(malformed, session.receive("hola".encodeToByteArray(), 0))
        assertEquals(malformed, session.receive(byteArrayOf(), 0))
    }

    @Test
    fun `rechaza contenidos invalidos aunque la firma sea buena`() {
        receive(factory.announcement())
        fun signed(type: PacketType, content: ByteArray) =
            Packet(type, 4, 0, 1uL, alice.peerId, content).signedWith(alice, testCrypto)
        val malformed = Event.Rejected(Reason.MALFORMED)
        assertEquals(malformed, receive(signed(PacketType.PUBLIC_MESSAGE, byteArrayOf())))
        assertEquals(malformed, receive(signed(PacketType.PUBLIC_MESSAGE, hex("68ff"))))
        assertEquals(malformed, receive(signed(PacketType.ANNOUNCEMENT, ByteArray(33))))
    }

    @Test
    fun `ignora los tipos de fases siguientes`() {
        for (type in listOf(PacketType.PRIVATE_MESSAGE, PacketType.LEAVE)) {
            assertEquals(Event.Ignored, receive(packet(type)))
        }
    }

    @Test
    fun `el limite del texto cuenta bytes y no caracteres`() {
        assertTrue(factory.publicMessage("ñ".repeat(512)) is TextResult.Ready)
        assertEquals(TextResult.TooLong(1_026, 1_024), factory.publicMessage("ñ".repeat(513)))
        assertEquals(4, PacketFactory.sizeBytes("🎸"))
        assertEquals(TextResult.Empty, factory.publicMessage(" \n "))
    }
}
