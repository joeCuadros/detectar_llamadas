package com.app.dectectarllamadas.account

import com.app.dectectarllamadas.family.PeruPhone
import com.app.dectectarllamadas.security.PasswordHasher
import com.app.dectectarllamadas.security.SecureStore
import org.json.JSONObject

/** Caregiver profile. The protected person's name is used in the family alert text. */
data class CaregiverProfile(val name: String, val phoneDigits: String, val protectedName: String)

class Registration(
    val name: String,
    val phone: String,
    val protectedName: String,
    val password: CharArray,
    val confirmation: CharArray,
)

sealed interface AccountResult {
    data object Success : AccountResult
    data class Invalid(val message: String) : AccountResult
}

/** Local-only caregiver account: profile plus a PBKDF2 hash, both in [SecureStore]. */
class AccountRepository(
    private val store: SecureStore,
    private val hasher: PasswordHasher = PasswordHasher(),
) {
    fun hasAccount(): Boolean = store.get(KEY_HASH) != null && profile() != null

    fun profile(): CaregiverProfile? = try {
        store.get(KEY_PROFILE)?.let {
            val o = JSONObject(it)
            CaregiverProfile(o.getString("name"), o.getString("phone"), o.getString("protected"))
        }
    } catch (e: Exception) {
        null
    }

    @Synchronized fun register(form: Registration): AccountResult {
        if (hasAccount()) return AccountResult.Invalid("Ya existe una cuenta en este teléfono.")
        if (form.name.isBlank()) return AccountResult.Invalid("Escribe tu nombre.")
        val phone = PeruPhone.normalize(form.phone) ?: return AccountResult.Invalid("Escribe un celular válido de 9 dígitos.")
        if (form.protectedName.isBlank()) return AccountResult.Invalid("Escribe el nombre de la persona que cuidas.")
        passwordProblem(form.password, form.confirmation)?.let { return AccountResult.Invalid(it) }
        store.put(KEY_HASH, hasher.hash(form.password))
        store.put(KEY_PROFILE, JSONObject().put("name", form.name.trim()).put("phone", phone)
            .put("protected", form.protectedName.trim()).toString())
        return AccountResult.Success
    }

    fun verify(password: CharArray): Boolean {
        val encoded = store.get(KEY_HASH) ?: return false
        return hasher.verify(password, encoded)
    }

    @Synchronized fun changePassword(current: CharArray, next: CharArray, confirmation: CharArray): AccountResult {
        if (!verify(current)) return AccountResult.Invalid("La contraseña actual no es correcta.")
        passwordProblem(next, confirmation)?.let { return AccountResult.Invalid(it) }
        store.put(KEY_HASH, hasher.hash(next))
        return AccountResult.Success
    }

    private fun passwordProblem(password: CharArray, confirmation: CharArray): String? = when {
        password.size < MIN_PASSWORD -> "La contraseña debe tener al menos $MIN_PASSWORD caracteres."
        !password.contentEquals(confirmation) -> "Las contraseñas no coinciden."
        else -> null
    }

    companion object {
        const val MIN_PASSWORD = 8
        const val KEY_HASH = "account.hash"
        const val KEY_PROFILE = "account.profile"
    }
}
