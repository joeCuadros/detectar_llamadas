package com.app.dectectarllamadas.family

import com.app.dectectarllamadas.security.InMemorySecureStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyRepositoryTest {
    private val store = InMemorySecureStore()
    private var nextId = 0
    private val repo = FamilyRepository(store, idFactory = { "id-${nextId++}" })

    @Test fun validDraftBecomesContactWithNormalizedPhone() {
        val result = ContactDraft("Rosa Prueba", "Hija", "+51 987-654-321", true).validate()
        assertTrue(result.isValid)
        assertEquals("51987654321", result.phoneDigits)
    }

    @Test fun draftValidationReportsEachField() {
        val result = ContactDraft(" ", "", "123", false).validate()
        assertEquals("Escribe el nombre.", result.nameError)
        assertEquals("Escribe un celular válido. Ejemplo: 987 654 321.", result.phoneError)
        assertNull(result.phoneDigits)
    }

    @Test fun emptyByDefault() = assertTrue(repo.contacts.value.isEmpty())

    @Test fun addEditDeletePersist() {
        val added = repo.save(null, ContactDraft("Rosa Prueba", "Hija", "987654321", true))!!
        assertEquals(FamilyContact("id-0", "Rosa Prueba", "Hija", "51987654321", true), added)
        repo.save(added.id, ContactDraft("Rosa Prueba", "Sobrina", "987654322", false))
        val reloaded = FamilyRepository(store)
        assertEquals(listOf(FamilyContact("id-0", "Rosa Prueba", "Sobrina", "51987654322", false)), reloaded.contacts.value)
        repo.delete("id-0")
        assertTrue(FamilyRepository(store).contacts.value.isEmpty())
    }

    @Test fun invalidDraftIsNotSaved() {
        assertNull(repo.save(null, ContactDraft("", "", "1", true)))
        assertTrue(repo.contacts.value.isEmpty())
    }

    @Test fun alertRecipientsAreOnlyMarkedContacts() {
        repo.save(null, ContactDraft("Rosa Prueba", "Hija", "987654321", true))
        repo.save(null, ContactDraft("Luis Prueba", "Hijo", "987654322", false))
        assertEquals(listOf("51987654321"), repo.alertRecipients().map { it.phoneDigits })
    }

    @Test fun namesWithQuotesAndAccentsRoundTrip() {
        repo.save(null, ContactDraft("José \"Pepe\" Núñez", "Tío, vecino", "987654321", true))
        assertEquals("José \"Pepe\" Núñez", FamilyRepository(store).contacts.value.single().name)
    }

    @Test fun corruptStorageReadsAsEmpty() {
        store.put(FamilyRepository.KEY, "{not json")
        assertTrue(FamilyRepository(store).contacts.value.isEmpty())
    }
}
