package io.github.mateoalzari.blu.protocol

import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava

/** libsodium de verdad: los tests no simulan la criptografía. */
val testCrypto: Crypto by lazy {
    val sodium = LazySodiumJava(SodiumJava())
    SodiumCrypto(sodium, sodium)
}

fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

fun ByteArray.changed(index: Int): ByteArray =
    copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }

fun packet(
    type: PacketType = PacketType.PUBLIC_MESSAGE,
    content: ByteArray = "hola".encodeToByteArray(),
    messageId: ULong = 0xA1A2A3A4A5A6A7A8uL,
    recipient: PeerId? = null,
    signature: ByteArray? = null,
) = Packet(
    type = type,
    ttl = 4,
    timestampMs = 0x0102030405060708L,
    messageId = messageId,
    sender = PeerId(0xB1B2B3B4B5B6B7B8uL),
    content = content,
    recipient = recipient,
    signature = signature,
)
