package io.github.mateoalzari.blu.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SodiumCryptoTest {
    // RFC 8032, sección 7.1, TEST 1
    private val seed = hex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
    private val publicKey = hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
    private val signature = hex(
        "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555" +
            "fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
    )

    @Test
    fun `coincide con el vector oficial de Ed25519`() {
        val secretKey = seed + publicKey
        assertArrayEquals(publicKey, testCrypto.publicKeyOf(secretKey))
        assertArrayEquals(signature, testCrypto.sign(byteArrayOf(), secretKey))
        assertTrue(testCrypto.verify(signature, byteArrayOf(), publicKey))
    }

    @Test
    fun `coincide con el vector oficial de SHA-256`() {
        assertArrayEquals(
            hex("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),
            testCrypto.sha256("abc".encodeToByteArray()),
        )
    }

    @Test
    fun `rechaza firmas alteradas y largos invalidos`() {
        assertFalse(testCrypto.verify(signature.changed(10), byteArrayOf(), publicKey))
        assertFalse(testCrypto.verify(signature, byteArrayOf(1), publicKey))
        assertFalse(testCrypto.verify(signature.copyOf(63), byteArrayOf(), publicKey))
        assertFalse(testCrypto.verify(signature, byteArrayOf(), publicKey.copyOf(31)))
        assertFalse(testCrypto.verify(ByteArray(64), byteArrayOf(), ByteArray(32)))
    }

    @Test
    fun `el ID son los primeros 8 bytes del hash de la clave`() {
        val identity = Identity.create(testCrypto)
        val hash = testCrypto.sha256(identity.publicKey)
        assertEquals(PeerId(hash.readBigEndian(0)), identity.peerId)
    }

    @Test
    fun `la identidad guardada se recupera igual y cada una es distinta`() {
        val identity = Identity.create(testCrypto)
        val restored = Identity.restore(identity.secretKey.copyOf(), testCrypto)!!
        assertEquals(identity.peerId, restored.peerId)
        assertArrayEquals(identity.publicKey, restored.publicKey)
        assertNotEquals(identity.peerId, Identity.create(testCrypto).peerId)
    }

    @Test
    fun `no acepta una identidad guardada con danos`() {
        val secretKey = Identity.create(testCrypto).secretKey
        assertNull(Identity.restore(secretKey.copyOf(63), testCrypto))
        assertNull(Identity.restore(secretKey.changed(0), testCrypto))
        assertNull(Identity.restore(secretKey.changed(63), testCrypto))
    }
}
