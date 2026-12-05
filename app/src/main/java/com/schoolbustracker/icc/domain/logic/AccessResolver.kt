package com.schoolbustracker.icc.domain.logic

import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.InstitutionLookup
import com.schoolbustracker.icc.domain.models.RestrictReason
import com.schoolbustracker.icc.domain.models.Role
import com.schoolbustracker.icc.domain.models.UserProfile

/**
 * Pure access resolution. Order (contract): status → approval_status → role → institution.
 * Never guesses a role: anything unrecognised becomes [AccessState.Error].
 */
object AccessResolver {

    /** Whether this profile needs its institution document to finish resolution. */
    fun needsInstitution(profile: UserProfile): Boolean =
        preInstitution(profile) == null && !profile.institutionId.isNullOrBlank()

    fun resolve(profile: UserProfile, institution: InstitutionLookup): AccessState {
        preInstitution(profile)?.let { return it }
        val instId = profile.institutionId
        if (instId.isNullOrBlank()) return AccessState.Restricted(RestrictReason.INSTITUTION_MISSING, profile)
        return when (institution) {
            InstitutionLookup.NotRequested, InstitutionLookup.Loading -> AccessState.Loading
            InstitutionLookup.Missing -> AccessState.Restricted(RestrictReason.INSTITUTION_MISSING, profile)
            is InstitutionLookup.Found -> {
                val st = institution.institution.status?.lowercase() ?: "active"
                if (st != "active") AccessState.Restricted(RestrictReason.INSTITUTION_INACTIVE, profile)
                else AccessState.Granted(profile.role, profile, institution.institution)
            }
        }
    }

    /** Everything decidable without the institution doc; null means "operational role, check institution". */
    private fun preInstitution(profile: UserProfile): AccessState? {
        when (profile.status?.trim()?.lowercase() ?: "active") {
            "active" -> Unit
            "suspended" -> return AccessState.Restricted(RestrictReason.SUSPENDED, profile)
            else -> return AccessState.Restricted(RestrictReason.INACTIVE, profile)
        }
        val approval = profile.approvalStatus?.trim()?.lowercase()
        when (approval) {
            "rejected" -> return AccessState.Restricted(RestrictReason.REJECTED, profile)
            "pending" -> return if (profile.role == Role.ADMIN) AccessState.UseWebsite else AccessState.Pending(profile)
            null, "approved" -> Unit
            else -> return AccessState.Pending(profile)
        }
        return when (profile.role) {
            Role.USER -> AccessState.Pending(profile)
            Role.ADMIN -> AccessState.UseWebsite
            Role.UNKNOWN -> AccessState.Error("Your account has no valid role yet. Please contact your department or the SBT admin.")
            Role.DEPARTMENT, Role.DRIVER, Role.STUDENT -> null
        }
    }
}
