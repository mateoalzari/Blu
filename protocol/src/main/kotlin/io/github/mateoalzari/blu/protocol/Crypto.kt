package io.github.mateoalzari.blu.protocol

/** Operaciones criptográficas que usa el protocolo. La única implementación llama a libsodium. */
interface Crypto {
    /** Genera una clave secreta Ed25519 nueva, de [Identity.SECRET_KEY_BYTES] bytes. */
    fun newSecretKey(): ByteArray
    fun publicKeyOf(secretKey: ByteArray): ByteArray
    fun sign(message: ByteArray, secretKey: ByteArray): ByteArray
    fun verify(signature: ByteArray, message: ByteArray, publicKey: ByteArray): Boolean
    fun sha256(data: ByteArray): ByteArray
}

/** Primeros 8 bytes del hash SHA-256 de la clave pública. */
fun Crypto.peerIdOf(publicKey: ByteArray): PeerId = PeerId(sha256(publicKey).readBigEndian(0))

/** Clave de firma permanente de este teléfono. */
class Identity private constructor(
    val secretKey: ByteArray,
    val publicKey: ByteArray,
    val peerId: PeerId,
) {
    companion object {
        const val PUBLIC_KEY_BYTES = 32

        /** libsodium guarda la clave secreta como semilla (32 bytes) + clave pública (32 bytes). */
        const val SECRET_KEY_BYTES = 64

        fun create(crypto: Crypto): Identity =
            checkNotNull(restore(crypto.newSecretKey(), crypto)) { "Clave de largo inválido" }

        /** Vuelve a armar la identidad guardada. Devuelve null si los datos no son una clave. */
        fun restore(secretKey: ByteArray, crypto: Crypto): Identity? {
            if (secretKey.size != SECRET_KEY_BYTES) return null
            val publicKey = crypto.publicKeyOf(secretKey)
            // Si la mitad pública no corresponde a la semilla, el archivo está dañado.
            if (!publicKey.contentEquals(secretKey.copyOfRange(32, 64))) return null
            return Identity(secretKey, publicKey, crypto.peerIdOf(publicKey))
        }
    }
}
