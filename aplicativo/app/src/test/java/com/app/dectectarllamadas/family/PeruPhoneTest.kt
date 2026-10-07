package com.app.dectectarllamadas.family

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PeruPhoneTest {
    @Test fun nineDigitMobileGetsCountryCode() = assertEquals("51987654321", PeruPhone.normalize("987654321"))
    @Test fun plusPrefixWithSpaces() = assertEquals("51987654321", PeruPhone.normalize("+51 987 654 321"))
    @Test fun doubleZeroPrefix() = assertEquals("51987654321", PeruPhone.normalize("0051987654321"))
    @Test fun dashesAndParentheses() = assertEquals("51987654321", PeruPhone.normalize("(+51) 987-654-321"))
    @Test fun countryCodeWithoutPlus() = assertEquals("51987654321", PeruPhone.normalize("51987654321"))
    @Test fun foreignNumberWithPlusIsKept() = assertEquals("34612345678", PeruPhone.normalize("+34 612 345 678"))

    @Test fun rejectsInvalid() {
        assertNull(PeruPhone.normalize(""))
        assertNull(PeruPhone.normalize("98765432"))      // 8 digits
        assertNull(PeruPhone.normalize("9876543210"))    // 10 digits
        assertNull(PeruPhone.normalize("187654321"))     // not a mobile
        assertNull(PeruPhone.normalize("+51 187 654 321"))
        assertNull(PeruPhone.normalize("+51 98765432"))
        assertNull(PeruPhone.normalize("98765432a"))
        assertNull(PeruPhone.normalize("+1234"))
    }

    @Test fun formatsForDisplay() {
        assertEquals("+51 987 654 321", PeruPhone.format("51987654321"))
        assertEquals("+34612345678", PeruPhone.format("34612345678"))
    }

    @Test fun displayOfCallerNumberFallsBackToRaw() {
        assertEquals("+51 987 654 321", PeruPhone.display("987654321"))
        assertEquals("+51 987 654 321", PeruPhone.display("+51987654321"))
        assertEquals("014567890", PeruPhone.display("014567890"))
    }
}
