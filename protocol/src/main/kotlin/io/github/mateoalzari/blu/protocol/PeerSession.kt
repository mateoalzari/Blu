package io.github.mateoalzari.blu.protocol

/**
 * Lo que se recibe de un vecino mientras dura la conexión: arma fragmentos, aprende su clave con el
 * anuncio y verifica cada mensaje. En la fase 2 hay un solo vecino, así que guarda una sola clave.
 */
class PeerSession(private val crypto: Crypto) {
    private val reassembler = Reassembler()
    private var peerKey: ByteArray? = null

    var peerId: PeerId? = null
        private set

    sealed interface Event {
        data class Announced(val peer: PeerId) : Event
        data class Message(val sender: PeerId, val text: String) : Event

        /** Faltan fragmentos. */
        data object Incomplete : Event

        /** Un tipo válido que esta fase todavía no usa. */
        data object Ignored : Event
        data class Rejected(val reason: Reason) : Event
    }

    enum class Reason { MALFORMED, BAD_SIGNATURE, UNKNOWN_SENDER }

    fun receive(bytes: ByteArray, nowMs: Long): Event {
        val packet = Packet.decode(bytes) ?: return Event.Rejected(Reason.MALFORMED)
        if (packet.type != PacketType.FRAGMENT) return handle(packet)
        return when (val result = reassembler.add(packet, nowMs)) {
            is Reassembler.Result.Complete -> handle(result.packet)
            Reassembler.Result.Incomplete -> Event.Incomplete
            Reassembler.Result.Invalid -> Event.Rejected(Reason.MALFORMED)
        }
    }

    private fun handle(packet: Packet): Event = when (packet.type) {
        PacketType.ANNOUNCEMENT -> handleAnnouncement(packet)
        PacketType.PUBLIC_MESSAGE -> handleMessage(packet)
        else -> Event.Ignored
    }

    private fun handleAnnouncement(packet: Packet): Event {
        val key = packet.content
        if (key.size != Identity.PUBLIC_KEY_BYTES) return Event.Rejected(Reason.MALFORMED)
        if (crypto.peerIdOf(key) != packet.sender || !packet.isSignedBy(key, crypto)) {
            return Event.Rejected(Reason.BAD_SIGNATURE)
        }
        peerKey = key
        peerId = packet.sender
        return Event.Announced(packet.sender)
    }

    private fun handleMessage(packet: Packet): Event {
        if (packet.signature == null) return Event.Rejected(Reason.BAD_SIGNATURE)
        val key = peerKey
        if (key == null || packet.sender != peerId) return Event.Rejected(Reason.UNKNOWN_SENDER)
        if (!packet.isSignedBy(key, crypto)) return Event.Rejected(Reason.BAD_SIGNATURE)
        val text = decodeText(packet.content) ?: return Event.Rejected(Reason.MALFORMED)
        return Event.Message(packet.sender, text)
    }

    /** Null si está vacío o no es UTF-8 válido. */
    private fun decodeText(content: ByteArray): String? {
        if (content.isEmpty()) return null
        return try {
            content.decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            null
        }
    }
}
