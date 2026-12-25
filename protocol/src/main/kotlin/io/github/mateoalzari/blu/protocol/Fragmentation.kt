package io.github.mateoalzari.blu.protocol

/** Parte los paquetes que no entran en una sola escritura. */
object Fragmenter {
    internal const val FRAGMENT_HEADER_BYTES = 2
    internal const val MAX_FRAGMENTS = 255

    /**
     * Devuelve las escrituras, en orden, para mandar [packet] cuando entran [maxPayloadBytes] en
     * cada una. Si el paquete entra entero, es una sola. Null si el MTU es demasiado chico.
     */
    fun split(packet: Packet, maxPayloadBytes: Int): List<ByteArray>? {
        require(packet.type != PacketType.FRAGMENT) { "Un fragmento no se vuelve a partir" }
        val whole = packet.encode()
        if (whole.size <= maxPayloadBytes) return listOf(whole)

        val pieceBytes = maxPayloadBytes - Packet.HEADER_BYTES - FRAGMENT_HEADER_BYTES
        if (pieceBytes < 1) return null
        val total = (whole.size + pieceBytes - 1) / pieceBytes
        if (total > MAX_FRAGMENTS) return null

        return List(total) { index ->
            val from = index * pieceBytes
            val piece = whole.copyOfRange(from, minOf(from + pieceBytes, whole.size))
            Packet(
                type = PacketType.FRAGMENT,
                ttl = packet.ttl,
                timestampMs = packet.timestampMs,
                messageId = packet.messageId,
                sender = packet.sender,
                content = byteArrayOf(index.toByte(), total.toByte()) + piece,
            ).encode()
        }
    }
}

/**
 * Vuelve a armar los paquetes partidos que manda un vecino. Va uno por conexión.
 *
 * Los fragmentos no están firmados, así que cualquier dato puede ser falso: lo que se arma se
 * valida como cualquier otro paquete, y la memoria que puede ocupar un vecino tiene un tope.
 */
class Reassembler {
    private data class Key(val sender: PeerId, val messageId: ULong)

    private class Partial(val total: Int, val startedAtMs: Long) {
        val pieces = arrayOfNulls<ByteArray>(total)
        var received = 0
        var bytes = 0
    }

    /** En orden de llegada: el primero es el más viejo. */
    private val partials = LinkedHashMap<Key, Partial>()

    val pendingCount: Int get() = partials.size

    sealed interface Result {
        class Complete(val packet: Packet) : Result
        data object Incomplete : Result
        data object Invalid : Result
    }

    /** [nowMs] sale de un reloj que solo avanza, no de la hora del teléfono. */
    fun add(fragment: Packet, nowMs: Long): Result {
        require(fragment.type == PacketType.FRAGMENT)
        discardExpired(nowMs)

        val content = fragment.content
        if (fragment.signature != null || fragment.recipient != null) return Result.Invalid
        if (content.size <= Fragmenter.FRAGMENT_HEADER_BYTES) return Result.Invalid
        val index = content[0].toUByte().toInt()
        val total = content[1].toUByte().toInt()
        if (index >= total) return Result.Invalid

        val key = Key(fragment.sender, fragment.messageId)
        val partial = partials[key] ?: Partial(total, nowMs).also {
            if (partials.size == MAX_PENDING) partials.remove(partials.keys.first())
            partials[key] = it
        }
        if (partial.total != total) return Result.Invalid
        if (partial.pieces[index] != null) return Result.Incomplete

        val piece = content.copyOfRange(Fragmenter.FRAGMENT_HEADER_BYTES, content.size)
        partial.pieces[index] = piece
        partial.received++
        partial.bytes += piece.size
        if (partial.bytes > Packet.MAX_BYTES) {
            partials.remove(key)
            return Result.Invalid
        }
        if (partial.received < total) return Result.Incomplete

        partials.remove(key)
        val whole = ByteArray(partial.bytes)
        var offset = 0
        for (part in partial.pieces) {
            part!!.copyInto(whole, offset)
            offset += part.size
        }
        val packet = Packet.decode(whole)
        val matches = packet != null &&
            packet.type != PacketType.FRAGMENT &&
            packet.sender == fragment.sender &&
            packet.messageId == fragment.messageId
        return if (matches) Result.Complete(packet!!) else Result.Invalid
    }

    fun discardExpired(nowMs: Long) {
        partials.values.removeAll { nowMs - it.startedAtMs >= TIMEOUT_MS }
    }

    companion object {
        const val TIMEOUT_MS = 30_000L
        const val MAX_PENDING = 8
    }
}
