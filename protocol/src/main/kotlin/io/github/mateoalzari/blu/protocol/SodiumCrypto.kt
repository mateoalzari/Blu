package io.github.mateoalzari.blu.protocol

import com.goterl.lazysodium.interfaces.Hash
import com.goterl.lazysodium.interfaces.Sign

/**
 * [Crypto] sobre libsodium. Recibe las interfaces de Lazysodium, que son las mismas en la variante
 * de Android (la app) y en la de Java (los tests).
 */
class SodiumCrypto(private val sign: Sign.Native, private val hash: Hash.Native) : Crypto {

    override fun newSecretKey(): ByteArray {
        val secretKey = ByteArray(Identity.SECRET_KEY_BYTES)
        check(sign.cryptoSignKeypair(ByteArray(Identity.PUBLIC_KEY_BYTES), secretKey))
        return secretKey
    }

    override fun publicKeyOf(secretKey: ByteArray): ByteArray {
        require(secretKey.size == Identity.SECRET_KEY_BYTES)
        val publicKey = ByteArray(Identity.PUBLIC_KEY_BYTES)
        val seed = secretKey.copyOf(SEED_BYTES)
        check(sign.cryptoSignSeedKeypair(publicKey, ByteArray(Identity.SECRET_KEY_BYTES), seed))
        return publicKey
    }

    override fun sign(message: ByteArray, secretKey: ByteArray): ByteArray {
        require(secretKey.size == Identity.SECRET_KEY_BYTES)
        val signature = ByteArray(Packet.SIGNATURE_BYTES)
        check(sign.cryptoSignDetached(signature, message, message.size.toLong(), secretKey))
        return signature
    }

    // Los largos se revisan acá porque libsodium lee memoria nativa sin comprobarlos.
    override fun verify(signature: ByteArray, message: ByteArray, publicKey: ByteArray): Boolean =
        signature.size == Packet.SIGNATURE_BYTES &&
            publicKey.size == Identity.PUBLIC_KEY_BYTES &&
            sign.cryptoSignVerifyDetached(signature, message, message.size, publicKey)

    override fun sha256(data: ByteArray): ByteArray {
        val out = ByteArray(SHA256_BYTES)
        check(hash.cryptoHashSha256(out, data, data.size.toLong()))
        return out
    }

    private companion object {
        const val SEED_BYTES = 32
        const val SHA256_BYTES = 32
    }
}
