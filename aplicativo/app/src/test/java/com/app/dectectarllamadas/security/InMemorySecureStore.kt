package com.app.dectectarllamadas.security

/** Test double: plain map, no encryption. */
class InMemorySecureStore : SecureStore {
    val values = linkedMapOf<String, String>()
    override fun get(key: String): String? = values[key]
    override fun put(key: String, value: String) { values[key] = value }
    override fun remove(key: String) { values.remove(key) }
    override fun clear() = values.clear()
}
