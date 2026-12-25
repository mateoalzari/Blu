package io.github.mateoalzari.blu.protocol

import kotlin.random.Random

/** Arma y firma los paquetes que salen de este teléfono. */
class PacketFactory(
    private val identity: Identity,
    private val crypto: Crypto,
    private val clockMs: () -> Long,
    private val random: Random = Random.Default,
) {
    sealed interface TextResult {
        class Ready(val packet: Packet) : TextResult
        data class TooLong(val sizeBytes: Int, val maxBytes: Int) : TextResult
        data object Empty : TextResult
    }

    /** Presenta la clave pública de este teléfono, para que otros puedan verificar sus mensajes. */
    fun announcement(): Packet = signed(PacketType.ANNOUNCEMENT, identity.publicKey)

    fun publicMessage(text: String): TextResult {
        if (text.isBlank()) return TextResult.Empty
        val content = text.encodeToByteArray()
        if (content.size > Packet.MAX_CONTENT_BYTES) {
            return TextResult.TooLong(content.size, Packet.MAX_CONTENT_BYTES)
        }
        return TextResult.Ready(signed(PacketType.PUBLIC_MESSAGE, content))
    }

    private fun signed(type: PacketType, content: ByteArray) = Packet(
        type = type,
        ttl = Packet.PUBLIC_TTL,
        timestampMs = clockMs(),
        messageId = random.nextLong().toULong(),
        sender = identity.peerId,
        content = content,
    ).signedWith(identity, crypto)

    companion object {
        /** Tamaño en el aire. Se cuenta en bytes: una "ñ" ocupa 2 y un emoji, 4 o más. */
        fun sizeBytes(text: String): Int = text.encodeToByteArray().size
    }
}
