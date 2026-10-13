package com.app.dectectarllamadas.security

import android.content.Context
import android.util.Base64
import android.util.Log

/**
 * AES-256-GCM with a non-exportable Android Keystore key ([KeystoreCipher]). Values are stored in
 * private SharedPreferences as Base64(iv || ciphertext+tag). The preference key is bound as
 * associated data, so values cannot be swapped between entries.
 *
 * A value that fails to decrypt (key lost after reinstall/restore) reads as absent.
 */
class KeystoreSecureStore(context: Context, private val cipher: ByteCipher = KeystoreCipher) : SecureStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized override fun get(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        return try {
            String(cipher.open(key.toByteArray(Charsets.UTF_8), Base64.decode(stored, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Unreadable secure value for $key: ${e.javaClass.simpleName}")
            null
        }
    }

    @Synchronized override fun put(key: String, value: String) {
        val sealed = cipher.seal(key.toByteArray(Charsets.UTF_8), value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(key, Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()
    }

    @Synchronized override fun remove(key: String) { prefs.edit().remove(key).commit() }

    @Synchronized override fun clear() { prefs.edit().clear().commit() }

    private companion object {
        const val PREFS = "secure_store_v1"
        const val TAG = "SecureStore"
    }
}
