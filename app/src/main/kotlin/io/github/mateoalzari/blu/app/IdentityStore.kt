package io.github.mateoalzari.blu.app

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import io.github.mateoalzari.blu.protocol.Crypto
import io.github.mateoalzari.blu.protocol.Identity
import java.io.File
import java.io.IOException

/** Guarda la clave de firma en el almacenamiento privado de la app, fuera de los backups. */
class IdentityStore(context: Context, private val crypto: Crypto) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "identity.key"))

    /** Devuelve la identidad guardada o crea una, la primera vez que se abre la app. */
    fun loadOrCreate(): Identity = load() ?: Identity.create(crypto).also(::save)

    private fun load(): Identity? {
        if (!file.baseFile.exists()) return null
        val identity = Identity.restore(file.readFully(), crypto)
        if (identity == null) Log.e("BluIdentity", "La clave guardada está dañada: se crea otra")
        return identity
    }

    private fun save(identity: Identity) {
        val out = file.startWrite()
        try {
            out.write(identity.secretKey)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }
}
