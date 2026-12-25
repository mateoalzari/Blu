package io.github.mateoalzari.blu.protocol

enum class PacketType(val code: Int) {
    ANNOUNCEMENT(0x01),
    PUBLIC_MESSAGE(0x02),
    PRIVATE_HANDSHAKE(0x03),
    PRIVATE_MESSAGE(0x04),
    DELIVERY_RECEIPT(0x05),
    FRAGMENT(0x06),
    LEAVE(0x07);

    companion object {
        fun fromCode(code: Int): PacketType? = entries.firstOrNull { it.code == code }
    }
}

/** Primeros 8 bytes del hash SHA-256 de la clave pública de una persona. */
@JvmInline
value class PeerId(val value: ULong) {
    override fun toString(): String = value.toString(16).padStart(16, '0')
}

/**
 * Paquete con la cabecera de docs/protocolo.md. Los flags no se guardan aparte: salen de si hay
 * destinatario, de si hay firma y del tipo.
 */
class Packet(
    val type: PacketType,
    val ttl: Int,
    val timestampMs: Long,
    val messageId: ULong,
    val sender: PeerId,
    val content: ByteArray,
    val recipient: PeerId? = null,
    val signature: ByteArray? = null,
) {
    init {
        require(ttl in 0..255) { "TTL inválido: $ttl" }
        require(content.size <= MAX_CONTENT_BYTES) { "Contenido muy largo: ${content.size}" }
        require(signature == null || signature.size == SIGNATURE_BYTES) { "Firma de largo inválido" }
    }

    fun withSignature(signature: ByteArray) =
        Packet(type, ttl, timestampMs, messageId, sender, content, recipient, signature)

    fun encode(): ByteArray {
        val flags = (if (recipient != null) FLAG_RECIPIENT else 0) or
            (if (signature != null) FLAG_SIGNATURE else 0) or
            (if (type == PacketType.FRAGMENT) FLAG_FRAGMENT else 0)
        val recipientBytes = if (recipient != null) PEER_ID_BYTES else 0
        val out = ByteArray(HEADER_BYTES + content.size + recipientBytes + (signature?.size ?: 0))
        out[0] = VERSION.toByte()
        out[1] = type.code.toByte()
        out[TTL_OFFSET] = ttl.toByte()
        out[3] = flags.toByte()
        out.putBigEndian(4, timestampMs.toULong())
        out.putBigEndian(12, messageId)
        out.putBigEndian(20, sender.value)
        out.putBigEndian(28, content.size.toULong(), size = 2)
        content.copyInto(out, HEADER_BYTES)
        var end = HEADER_BYTES + content.size
        if (recipient != null) {
            out.putBigEndian(end, recipient.value)
            end += PEER_ID_BYTES
        }
        signature?.copyInto(out, end)
        return out
    }

    /**
     * Lo que cubre la firma: todo lo anterior a ella salvo el TTL, que cambia en cada salto.
     * Solo tiene sentido en un paquete firmado, porque el flag de firma también queda cubierto.
     */
    private fun signedBytes(): ByteArray {
        val encoded = encode()
        val end = encoded.size - SIGNATURE_BYTES
        return encoded.copyOfRange(0, TTL_OFFSET) + encoded.copyOfRange(TTL_OFFSET + 1, end)
    }

    fun signedWith(identity: Identity, crypto: Crypto): Packet {
        val toSign = withSignature(ByteArray(SIGNATURE_BYTES)).signedBytes()
        return withSignature(crypto.sign(toSign, identity.secretKey))
    }

    /** Falso si no tiene firma o si no corresponde a [publicKey]. */
    fun isSignedBy(publicKey: ByteArray, crypto: Crypto): Boolean {
        val signature = signature ?: return false
        return crypto.verify(signature, signedBytes(), publicKey)
    }

    companion object {
        const val VERSION = 1
        const val HEADER_BYTES = 30
        const val PEER_ID_BYTES = 8
        const val SIGNATURE_BYTES = 64
        const val MAX_CONTENT_BYTES = 1_024
        const val MAX_BYTES = HEADER_BYTES + MAX_CONTENT_BYTES + PEER_ID_BYTES + SIGNATURE_BYTES

        const val PUBLIC_TTL = 4

        private const val TTL_OFFSET = 2
        private const val FLAG_RECIPIENT = 0b001
        private const val FLAG_SIGNATURE = 0b010
        private const val FLAG_FRAGMENT = 0b100
        private const val KNOWN_FLAGS = FLAG_RECIPIENT or FLAG_SIGNATURE or FLAG_FRAGMENT

        /** Devuelve null si los bytes no son exactamente un paquete válido. */
        fun decode(bytes: ByteArray): Packet? {
            if (bytes.size < HEADER_BYTES || bytes[0].toInt() != VERSION) return null
            val type = PacketType.fromCode(bytes[1].toUByte().toInt()) ?: return null
            val flags = bytes[3].toUByte().toInt()
            if (flags and KNOWN_FLAGS.inv() != 0) return null
            if ((flags and FLAG_FRAGMENT != 0) != (type == PacketType.FRAGMENT)) return null

            val contentSize = bytes.readBigEndian(28, size = 2).toInt()
            if (contentSize > MAX_CONTENT_BYTES) return null
            val contentEnd = HEADER_BYTES + contentSize
            val recipientEnd = contentEnd + if (flags and FLAG_RECIPIENT != 0) PEER_ID_BYTES else 0
            val end = recipientEnd + if (flags and FLAG_SIGNATURE != 0) SIGNATURE_BYTES else 0
            if (bytes.size != end) return null

            return Packet(
                type = type,
                ttl = bytes[TTL_OFFSET].toUByte().toInt(),
                timestampMs = bytes.readBigEndian(4).toLong(),
                messageId = bytes.readBigEndian(12),
                sender = PeerId(bytes.readBigEndian(20)),
                content = bytes.copyOfRange(HEADER_BYTES, contentEnd),
                recipient =
                    if (recipientEnd > contentEnd) PeerId(bytes.readBigEndian(contentEnd)) else null,
                signature = if (end > recipientEnd) bytes.copyOfRange(recipientEnd, end) else null,
            )
        }
    }
}
