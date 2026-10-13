package com.app.dectectarllamadas.alert

import com.app.dectectarllamadas.security.SecureStore

/** WhatsApp alert settings. The wapi session API key only lives in the encrypted store. */
class AlertSettingsRepository(private val store: SecureStore) {
    fun token(): String? = store.get(KEY_TOKEN)?.takeIf { it.isNotBlank() }

    fun setToken(value: String) {
        val clean = value.trim()
        if (clean.isEmpty()) store.remove(KEY_TOKEN) else store.put(KEY_TOKEN, clean)
    }

    fun threshold(): AlertThreshold =
        AlertThreshold.entries.firstOrNull { it.name == store.get(KEY_THRESHOLD) } ?: AlertThreshold.RED_ONLY

    fun setThreshold(threshold: AlertThreshold) = store.put(KEY_THRESHOLD, threshold.name)

    companion object {
        const val KEY_TOKEN = "alert.whapi_token"
        const val KEY_THRESHOLD = "alert.threshold"

        /** Never shows the token: dots plus at most the last four characters. */
        fun mask(token: String?): String = when {
            token.isNullOrEmpty() -> ""
            token.length <= 8 -> "••••"
            else -> "••••••••" + token.takeLast(4)
        }
    }
}
