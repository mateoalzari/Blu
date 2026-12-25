package io.github.mateoalzari.blu.protocol

import io.github.mateoalzari.blu.protocol.Reassembler.Result
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FragmentationTest {
    private val big = packet(
        content = Random(1).nextBytes(1_024),
        recipient = PeerId(9uL),
        signature = ByteArray(64) { 7 },
    )

    private fun fragments(packet: Packet = big, max: Int = 182) =
        Fragmenter.split(packet, max)!!.map { Packet.decode(it)!! }

    private fun Reassembler.addAll(fragments: List<Packet>, nowMs: Long = 0) =
        fragments.map { add(it, nowMs) }.last()

    private fun fragment(vararg content: Int, id: ULong = 1uL) = packet(
        type = PacketType.FRAGMENT,
        content = ByteArray(content.size) { content[it].toByte() },
        messageId = id,
    )

    @Test
    fun `si entra entero no se parte`() {
        val whole = big.encode()
        assertArrayEquals(whole, Fragmenter.split(big, whole.size)!!.single())
        assertEquals(2 + 1, Fragmenter.split(big, 512)!!.size)
    }

    @Test
    fun `ida y vuelta con distintos MTU`() {
        for (mtu in listOf(40, 48, 100, 185, 247, 512, 517)) {
            val max = BleProtocol.maxPayloadBytes(mtu)
            val writes = Fragmenter.split(big, max)!!
            assertTrue("MTU $mtu", writes.all { it.size <= max })
            val result = Reassembler().addAll(writes.map { Packet.decode(it)!! })
            assertArrayEquals(big.encode(), (result as Result.Complete).packet.encode())
        }
    }

    @Test
    fun `los fragmentos copian la cabecera y van numerados`() {
        val fragments = fragments()
        fragments.forEachIndexed { index, fragment ->
            assertEquals(PacketType.FRAGMENT, fragment.type)
            assertEquals(big.messageId, fragment.messageId)
            assertEquals(big.sender, fragment.sender)
            assertEquals(big.ttl, fragment.ttl)
            assertEquals(big.timestampMs, fragment.timestampMs)
            assertNull(fragment.signature)
            assertNull(fragment.recipient)
            assertEquals(index, fragment.content[0].toInt())
            assertEquals(fragments.size, fragment.content[1].toInt())
        }
    }

    @Test
    fun `respeta el MTU minimo y el maximo de 255 fragmentos`() {
        val small = packet()
        assertNull(Fragmenter.split(small, BleProtocol.maxPayloadBytes(35)))
        assertEquals(34, Fragmenter.split(small, BleProtocol.maxPayloadBytes(36))!!.size)
        assertNull(Fragmenter.split(big, BleProtocol.maxPayloadBytes(39)))
        assertNotNull(Fragmenter.split(big, BleProtocol.maxPayloadBytes(40)))
    }

    @Test
    fun `se arma en cualquier orden y con repetidos`() {
        val shuffled = fragments().shuffled(Random(2))
        val result = Reassembler().addAll(shuffled.dropLast(1).flatMap { listOf(it, it) } + shuffled.last())
        assertArrayEquals(big.encode(), (result as Result.Complete).packet.encode())
    }

    @Test
    fun `arma dos paquetes mezclados`() {
        val other = packet(content = ByteArray(500) { 3 }, messageId = 5uL)
        val a = fragments()
        val b = fragments(other)
        val reassembler = Reassembler()
        val done = (0 until maxOf(a.size, b.size))
            .flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }
            .map { reassembler.add(it, 0) }
            .filterIsInstance<Result.Complete>()
        assertEquals(setOf(big.messageId, 5uL), done.map { it.packet.messageId }.toSet())
        assertEquals(0, reassembler.pendingCount)
    }

    @Test
    fun `descarta los incompletos a los 30 segundos del primero`() {
        val fragments = fragments()
        val justInTime = Reassembler()
        justInTime.add(fragments.first(), 1_000)
        assertTrue(justInTime.addAll(fragments.drop(1), 30_999) is Result.Complete)

        val late = Reassembler()
        late.addAll(fragments.dropLast(1), 1_000)
        assertEquals(Result.Incomplete, late.add(fragments.last(), 31_000))
        late.discardExpired(61_000)
        assertEquals(0, late.pendingCount)
    }

    @Test
    fun `un vecino no puede ocupar memoria sin limite`() {
        val reassembler = Reassembler()
        for (id in 1..100) reassembler.add(fragment(0, 2, 1, id = id.toULong()), 0)
        assertEquals(Reassembler.MAX_PENDING, reassembler.pendingCount)

        val flood = Reassembler()
        val piece = byteArrayOf(0, 100) + ByteArray(1_000)
        flood.add(packet(PacketType.FRAGMENT, piece), 0)
        piece[0] = 1
        assertEquals(Result.Invalid, flood.add(packet(PacketType.FRAGMENT, piece), 0))
        assertEquals(0, flood.pendingCount)
    }

    @Test
    fun `rechaza fragmentos mal armados`() {
        val reassembler = Reassembler()
        assertEquals(Result.Invalid, reassembler.add(fragment(), 0))
        assertEquals("sin datos", Result.Invalid, reassembler.add(fragment(0, 1), 0))
        assertEquals("total cero", Result.Invalid, reassembler.add(fragment(0, 0, 1), 0))
        assertEquals("numero fuera de rango", Result.Invalid, reassembler.add(fragment(2, 2, 1), 0))
        assertEquals(0, reassembler.pendingCount)
        reassembler.add(fragment(0, 3, 1), 0)
        assertEquals("cambia el total", Result.Invalid, reassembler.add(fragment(1, 4, 1), 0))
    }

    @Test
    fun `rechaza lo armado si no es un paquete o no coincide con los fragmentos`() {
        fun wrap(inner: ByteArray) =
            packet(PacketType.FRAGMENT, byteArrayOf(0, 1) + inner, messageId = 1uL)
        assertEquals(Result.Invalid, Reassembler().add(wrap(byteArrayOf(1, 2, 3)), 0))
        assertEquals(Result.Invalid, Reassembler().add(wrap(packet(messageId = 2uL).encode()), 0))
        val nested = wrap(packet().encode()).encode()
        assertEquals("fragmento anidado", Result.Invalid, Reassembler().add(wrap(nested), 0))
        assertTrue(Reassembler().add(wrap(packet(messageId = 1uL).encode()), 0) is Result.Complete)
    }
}
