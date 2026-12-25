package io.github.mateoalzari.blu.protocol

/** Mensaje de la fase 1: texto UTF-8 tal cual, en una sola escritura, sin cabecera. */
object TextMessage {

    sealed interface Encoded {
        class Ready(val bytes: ByteArray) : Encoded
        data class TooLong(val sizeBytes: Int, val maxBytes: Int) : Encoded
        data object Empty : Encoded
    }

    /** Tamaño en el aire. Se cuenta en bytes: una "ñ" ocupa 2 y un emoji, 4 o más. */
    fun sizeBytes(text: String): Int = text.encodeToByteArray().size

    /** Prepara [text] para mandarlo con el [mtu] negociado de verdad. */
    fun encode(text: String, mtu: Int): Encoded {
        if (text.isBlank()) return Encoded.Empty
        val bytes = text.encodeToByteArray()
        val max = BleProtocol.maxPayloadBytes(mtu)
        return if (bytes.size > max) Encoded.TooLong(bytes.size, max) else Encoded.Ready(bytes)
    }

    /** Devuelve null si los datos están vacíos o no son UTF-8 válido. */
    fun decode(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        return try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            null
        }
    }
}
