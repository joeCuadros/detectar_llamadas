package com.app.dectectarllamadas.account

import com.app.dectectarllamadas.security.InMemorySecureStore
import com.app.dectectarllamadas.security.PasswordHasher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountRepositoryTest {
    private val store = InMemorySecureStore()
    private val repo = AccountRepository(store, PasswordHasher(iterations = 1_000))

    private fun register(password: String = "Prueba1234", confirm: String = password) =
        repo.register(Registration("Ana Prueba", "987654321", "Rosa Prueba", password.toCharArray(), confirm.toCharArray()))

    @Test fun noAccountUntilRegistered() {
        assertFalse(repo.hasAccount())
        assertNull(repo.profile())
    }

    @Test fun registrationStoresProfileAndOnlyAHash() {
        assertEquals(AccountResult.Success, register())
        assertTrue(repo.hasAccount())
        assertEquals(CaregiverProfile("Ana Prueba", "51987654321", "Rosa Prueba"), repo.profile())
        assertFalse(store.values.values.any { it.contains("Prueba1234") })
    }

    @Test fun rejectsShortPasswords() {
        val result = register("corta12")
        assertTrue(result is AccountResult.Invalid)
        assertEquals("La contraseña debe tener al menos 8 caracteres.", (result as AccountResult.Invalid).message)
        assertFalse(repo.hasAccount())
    }

    @Test fun rejectsMismatchedConfirmation() {
        val result = register("Prueba1234", "Prueba1235") as AccountResult.Invalid
        assertEquals("Las contraseñas no coinciden.", result.message)
    }

    @Test fun rejectsBlankNameAndInvalidPhone() {
        val noName = repo.register(Registration(" ", "987654321", "Rosa", "Prueba1234".toCharArray(), "Prueba1234".toCharArray()))
        assertEquals("Escribe tu nombre.", (noName as AccountResult.Invalid).message)
        val badPhone = repo.register(Registration("Ana", "12345", "Rosa", "Prueba1234".toCharArray(), "Prueba1234".toCharArray()))
        assertEquals("Escribe un celular válido de 9 dígitos.", (badPhone as AccountResult.Invalid).message)
        val noProtected = repo.register(Registration("Ana", "987654321", "", "Prueba1234".toCharArray(), "Prueba1234".toCharArray()))
        assertEquals("Escribe el nombre de la persona que cuidas.", (noProtected as AccountResult.Invalid).message)
    }

    @Test fun cannotRegisterTwice() {
        register()
        assertTrue(register() is AccountResult.Invalid)
    }

    @Test fun verifiesPassword() {
        register()
        assertTrue(repo.verify("Prueba1234".toCharArray()))
        assertFalse(repo.verify("otra-clave".toCharArray()))
    }

    @Test fun verifyWithoutAccountFails() = assertFalse(repo.verify("Prueba1234".toCharArray()))

    @Test fun changePasswordRequiresCurrentPassword() {
        register()
        val wrong = repo.changePassword("mala-clave".toCharArray(), "Nueva12345".toCharArray(), "Nueva12345".toCharArray())
        assertEquals("La contraseña actual no es correcta.", (wrong as AccountResult.Invalid).message)
        assertEquals(AccountResult.Success,
            repo.changePassword("Prueba1234".toCharArray(), "Nueva12345".toCharArray(), "Nueva12345".toCharArray()))
        assertTrue(repo.verify("Nueva12345".toCharArray()))
        assertFalse(repo.verify("Prueba1234".toCharArray()))
    }

    @Test fun changePasswordValidatesNewPassword() {
        register()
        val short = repo.changePassword("Prueba1234".toCharArray(), "corta".toCharArray(), "corta".toCharArray())
        assertTrue(short is AccountResult.Invalid)
        assertTrue(repo.verify("Prueba1234".toCharArray()))
    }
}
