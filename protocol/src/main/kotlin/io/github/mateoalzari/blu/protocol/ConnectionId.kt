package io.github.mateoalzari.blu.protocol

import kotlin.random.Random

/**
 * ID de conexión: 8 bytes al azar que se generan al iniciar la app y viajan en la scan response.
 * Decide cuál de dos teléfonos inicia la conexión. No identifica a la persona.
 *
 * Se guarda como número sin signo; en el aire va en big-endian.
 */
@JvmInline
value class ConnectionId(val value: ULong) : Comparable<ConnectionId> {

    override fun compareTo(other: ConnectionId): Int = value.compareTo(other.value)

    /** Solo inicia la conexión el que tiene el ID más bajo; el otro espera. */
    fun initiatesConnectionTo(other: ConnectionId): Boolean = this < other

    fun toBytes(): ByteArray =
        ByteArray(SIZE_BYTES) { i -> (value shr (8 * (SIZE_BYTES - 1 - i))).toByte() }

    companion object {
        const val SIZE_BYTES = 8

        fun random(random: Random = Random.Default): ConnectionId =
            ConnectionId(random.nextLong().toULong())

        /** Devuelve null si los datos no miden exactamente 8 bytes. */
        fun fromBytes(bytes: ByteArray): ConnectionId? {
            if (bytes.size != SIZE_BYTES) return null
            return ConnectionId(bytes.fold(0uL) { acc, b -> (acc shl 8) or b.toUByte().toULong() })
        }
    }
}
