package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.logic.Validators
import com.schoolbustracker.icc.domain.models.Stop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidatorsTest {
    @Test fun emails() {
        assertTrue(Validators.isValidEmail("a.b+c@school.edu.in"))
        assertTrue(Validators.isValidEmail("  user@example.com "))
        assertFalse(Validators.isValidEmail("user@"))
        assertFalse(Validators.isValidEmail("user example.com"))
    }

    @Test fun passwords() {
        assertNull(Validators.passwordProblem("abcd1234"))
        assertNotNull(Validators.passwordProblem("abc123"))
        assertNotNull(Validators.passwordProblem("abcdefgh"))
        assertNotNull(Validators.passwordProblem("12345678"))
    }

    @Test fun phones() {
        assertTrue(Validators.isValidPhone("+91 98765 43210"))
        assertTrue(Validators.isValidPhone("9876543210"))
        assertFalse(Validators.isValidPhone("12345"))
        assertFalse(Validators.isValidPhone("98765abc10"))
    }

    @Test fun busFields() {
        assertTrue(Validators.isValidCapacity("40"))
        assertFalse(Validators.isValidCapacity("0"))
        assertFalse(Validators.isValidCapacity("500"))
        assertFalse(Validators.isValidCapacity("x"))
        assertTrue(Validators.isValidRegistration("MH 12 AB 1234"))
        assertFalse(Validators.isValidRegistration("AB"))
        assertTrue(Validators.isValidName("Al"))
        assertFalse(Validators.isValidName(" A "))
    }

    @Test fun routes() {
        assertTrue(Validators.routeProblems("North", TestData.stops).isEmpty())
        assertEquals(2, Validators.routeProblems("N", TestData.stops.take(1)).size)
        assertTrue(Validators.routeProblems("North", listOf(Stop("A", 0.0, 0.0, 0), Stop("B", 18.5, 73.8, 1))).any { it.contains("invalid") })
        assertTrue(Validators.routeProblems("North", listOf(Stop("A", 18.5, 73.8, 0), Stop("a ", 18.6, 73.8, 1))).any { it.contains("unique") })
        assertTrue(Validators.routeProblems("North", listOf(Stop(" ", 18.5, 73.8, 0), Stop("B", 18.6, 73.8, 1))).any { it.contains("name") })
    }

    @Test fun notifications() {
        assertTrue(Validators.isValidNotification("Bus late", "The bus is 10 minutes late"))
        assertFalse(Validators.isValidNotification("Hi", "message"))
        assertFalse(Validators.isValidNotification("Title", "x".repeat(1001)))
    }
}
