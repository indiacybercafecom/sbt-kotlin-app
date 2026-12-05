package com.schoolbustracker.icc.domain.models

enum class RestrictReason { SUSPENDED, INACTIVE, REJECTED, INSTITUTION_INACTIVE, INSTITUTION_MISSING, ACCOUNT_DISABLED }

/** Result of the access-resolution pipeline (PRD §4.5 / contract "Access resolution"). */
sealed interface AccessState {
    data object Loading : AccessState
    data object SignedOut : AccessState
    /** Signed in but no users/{uid} document yet (e.g. first Google sign-in): finish registration. */
    data class NeedsProfile(val email: String, val name: String) : AccessState
    data class Pending(val profile: UserProfile) : AccessState
    data class Restricted(val reason: RestrictReason, val profile: UserProfile?) : AccessState
    data object UseWebsite : AccessState
    data class Error(val message: String) : AccessState
    data class Granted(val role: Role, val profile: UserProfile, val institution: Institution) : AccessState
}

sealed interface InstitutionLookup {
    data object NotRequested : InstitutionLookup
    data object Loading : InstitutionLookup
    data object Missing : InstitutionLookup
    data class Found(val institution: Institution) : InstitutionLookup
}
