package com.app.dectectarllamadas.family

import com.app.dectectarllamadas.security.SecureStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Emergency contacts, stored as one encrypted JSON array. */
class FamilyRepository(
    private val store: SecureStore,
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutable = MutableStateFlow(load())
    val contacts: StateFlow<List<FamilyContact>> = mutable.asStateFlow()

    /** Adds (id == null) or replaces a contact. Returns null when the draft is invalid. */
    @Synchronized fun save(id: String?, draft: ContactDraft): FamilyContact? {
        val validation = draft.validate()
        if (!validation.isValid) return null
        val contact = FamilyContact(id ?: idFactory(), draft.name.trim(), draft.relationship.trim(),
            validation.phoneDigits!!, draft.receivesAlerts)
        val current = mutable.value
        val next = if (current.any { it.id == contact.id }) current.map { if (it.id == contact.id) contact else it }
        else current + contact
        persist(next)
        return contact
    }

    @Synchronized fun delete(id: String) = persist(mutable.value.filterNot { it.id == id })

    fun alertRecipients(): List<FamilyContact> = mutable.value.filter { it.receivesAlerts }

    private fun persist(list: List<FamilyContact>) {
        val array = JSONArray()
        list.forEach {
            array.put(JSONObject().put("id", it.id).put("name", it.name).put("relationship", it.relationship)
                .put("phone", it.phoneDigits).put("alerts", it.receivesAlerts))
        }
        store.put(KEY, array.toString())
        mutable.value = list
    }

    private fun load(): List<FamilyContact> = try {
        val array = JSONArray(store.get(KEY) ?: "[]")
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            FamilyContact(o.getString("id"), o.getString("name"), o.optString("relationship"),
                o.getString("phone"), o.optBoolean("alerts"))
        }
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        const val KEY = "family.contacts"
    }
}
