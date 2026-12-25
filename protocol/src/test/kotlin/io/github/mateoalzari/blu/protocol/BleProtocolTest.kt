package io.github.mateoalzari.blu.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BleProtocolTest {
    @Test
    fun `el tamano util es el MTU menos 3`() {
        assertEquals(20, BleProtocol.maxPayloadBytes(23))
        assertEquals(182, BleProtocol.maxPayloadBytes(185))
        assertEquals(509, BleProtocol.maxPayloadBytes(512))
    }

    @Test
    fun `el tamano util nunca pasa de 512 bytes`() {
        assertEquals(512, BleProtocol.maxPayloadBytes(515))
        assertEquals(512, BleProtocol.maxPayloadBytes(517))
    }

    @Test
    fun `rechaza un MTU menor al minimo de BLE`() {
        assertThrows(IllegalArgumentException::class.java) { BleProtocol.maxPayloadBytes(22) }
    }
}
