package io.github.mateoalzari.blu.app

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import io.github.mateoalzari.blu.protocol.Crypto
import io.github.mateoalzari.blu.protocol.Identity
import java.io.File
import java.io.IOException

/**
 * Guarda la clave de firma cifrada con una clave de Android Keystore, en el almacenamiento privado
 * de la app y fuera de los backups.
 */
class IdentityStore(context: Context, private val crypto: Crypto) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "identity.enc"))

    /** Las primeras versiones de prueba guardaban la clave sin cifrar en este archivo. */
    private val plaintextFile = File(context.noBackupFilesDir, "identity.key")

    /**
     * Devuelve la identidad guardada o crea una, la primera vez que se abre la app.
     *
     * Solo la reemplaza si es imposible recuperarla. Si Keystore falla por otra causa, el error
     * sigue de largo y el archivo no se toca: puede ser algo pasajero y la identidad es permanente.
     */
    fun loadOrCreate(): Identity {
        // Una clave que estuvo en texto plano no se conserva.
        plaintextFile.delete()
        return load() ?: Identity.create(crypto).also(::save)
    }

    private fun load(): Identity? {
        if (!file.baseFile.exists()) return null
        val identity = KeystoreCipher.decrypt(file.readFully())
            ?.let { Identity.restore(it, crypto) }
        if (identity == null) Log.e("BluIdentity", "La clave guardada no se puede leer: se crea otra")
        return identity
    }

    private fun save(identity: Identity) {
        val encrypted = KeystoreCipher.encrypt(identity.secretKey)
        val out = file.startWrite()
        try {
            out.write(encrypted)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }
}
