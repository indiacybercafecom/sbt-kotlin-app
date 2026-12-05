package com.schoolbustracker.icc.domain.logic

import com.schoolbustracker.icc.domain.models.Stop

object Validators {
    private val EMAIL = Regex("^[A-Za-z0-9._%+'-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    fun isValidEmail(email: String): Boolean = EMAIL.matches(email.trim())

    /** Firebase requires ≥6; SBT asks for ≥8 with a letter and a digit. */
    fun passwordProblem(password: String): String? = when {
        password.length < 8 -> "Use at least 8 characters"
        password.none { it.isLetter() } || password.none { it.isDigit() } -> "Use letters and numbers"
        else -> null
    }

    /** Accepts 10–15 digits with an optional leading + and spaces/dashes. */
    fun isValidPhone(phone: String): Boolean {
        val trimmed = phone.trim()
        if (!Regex("^\\+?[0-9 \\-]{10,20}$").matches(trimmed)) return false
        val digits = trimmed.count { it.isDigit() }
        return digits in 10..15
    }

    fun isValidName(name: String): Boolean = name.trim().length in 2..80

    fun isValidCapacity(text: String): Boolean = text.trim().toIntOrNull()?.let { it in 1..120 } ?: false

    fun isValidRegistration(text: String): Boolean = Regex("^[A-Za-z0-9 -]{4,20}$").matches(text.trim())

    /** Returns a list of human-readable problems; empty = valid (contract: ≥2 stops, valid coords). */
    fun routeProblems(name: String, stops: List<Stop>): List<String> {
        val problems = mutableListOf<String>()
        if (name.trim().length < 2) problems += "Enter a route name"
        if (stops.size < 2) problems += "Add at least 2 stops"
        stops.forEachIndexed { i, s ->
            if (s.name.isBlank()) problems += "Stop ${i + 1} needs a name"
            if (!GeoMath.isValid(s.latitude, s.longitude)) problems += "Stop ${i + 1} has invalid coordinates"
        }
        val dupes = stops.groupBy { it.name.trim().lowercase() }.filter { it.key.isNotEmpty() && it.value.size > 1 }.keys
        if (dupes.isNotEmpty()) problems += "Stop names must be unique"
        return problems
    }

    fun isValidNotification(title: String, message: String): Boolean =
        title.trim().length in 3..120 && message.trim().length in 3..1000
}
