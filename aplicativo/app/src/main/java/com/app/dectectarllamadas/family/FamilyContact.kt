package com.app.dectectarllamadas.family

data class FamilyContact(
    val id: String,
    val name: String,
    val relationship: String,
    val phoneDigits: String,
    val receivesAlerts: Boolean,
)

/** Raw form input. Validation normalizes the phone; relationship is optional. */
data class ContactDraft(
    val name: String,
    val relationship: String,
    val phone: String,
    val receivesAlerts: Boolean,
) {
    fun validate(): ContactValidation {
        val digits = PeruPhone.normalize(phone)
        return ContactValidation(
            nameError = if (name.isBlank()) "Escribe el nombre." else null,
            phoneError = if (digits == null) "Escribe un celular válido. Ejemplo: 987 654 321." else null,
            phoneDigits = digits,
        )
    }

    companion object {
        fun from(contact: FamilyContact) = ContactDraft(
            contact.name, contact.relationship, PeruPhone.format(contact.phoneDigits), contact.receivesAlerts)
    }
}

data class ContactValidation(val nameError: String?, val phoneError: String?, val phoneDigits: String?) {
    val isValid get() = nameError == null && phoneError == null && phoneDigits != null
}
