package com.app.dectectarllamadas.history

import com.app.dectectarllamadas.security.ByteCipher
import java.io.File

/**
 * The history document sealed with the Keystore cipher and written atomically (temp file + rename).
 * Unreadable content (key lost after reinstall) reads as an empty history.
 */
class EncryptedFileHistoryStorage(private val file: File, private val cipher: ByteCipher) : HistoryStorage {
    private val aad = "call_history_v1".toByteArray(Charsets.UTF_8)

    @Synchronized override fun read(): String? {
        if (!file.isFile) return null
        return String(cipher.open(aad, file.readBytes()), Charsets.UTF_8)
    }

    @Synchronized override fun write(text: String) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeBytes(cipher.seal(aad, text.toByteArray(Charsets.UTF_8)))
        if (!temp.renameTo(file)) {
            file.delete()
            check(temp.renameTo(file)) { "No se pudo guardar el historial" }
        }
    }
}
