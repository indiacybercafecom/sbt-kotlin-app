package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.logic.AccessResolver
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.InstitutionLookup
import com.schoolbustracker.icc.domain.models.RestrictReason
import com.schoolbustracker.icc.domain.models.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessResolverTest {
    private val found = InstitutionLookup.Found(TestData.institution())

    @Test fun `department stored as school is granted`() {
        val s = AccessResolver.resolve(TestData.profile(role = "school"), found)
        assertTrue(s is AccessState.Granted && s.role == Role.DEPARTMENT)
    }

    @Test fun `legacy department value is also department`() {
        val s = AccessResolver.resolve(TestData.profile(role = "department"), found)
        assertTrue(s is AccessState.Granted && s.role == Role.DEPARTMENT)
    }

    @Test fun `driver and student are granted`() {
        assertEquals(Role.DRIVER, (AccessResolver.resolve(TestData.profile(role = "driver"), found) as AccessState.Granted).role)
        assertEquals(Role.STUDENT, (AccessResolver.resolve(TestData.profile(role = "student"), found) as AccessState.Granted).role)
    }

    @Test fun `registration role user goes to pending`() {
        assertTrue(AccessResolver.resolve(TestData.profile(role = "user", approval = "approved"), found) is AccessState.Pending)
        assertTrue(AccessResolver.resolve(TestData.profile(role = "user", approval = "pending", institutionId = null), InstitutionLookup.NotRequested) is AccessState.Pending)
    }

    @Test fun `pending approval wins over an operational role`() {
        assertTrue(AccessResolver.resolve(TestData.profile(role = "student", approval = "pending"), found) is AccessState.Pending)
    }

    @Test fun `admin sees use website`() {
        assertEquals(AccessState.UseWebsite, AccessResolver.resolve(TestData.profile(role = "admin"), found))
    }

    @Test fun `suspended and inactive accounts are restricted before anything else`() {
        val s = AccessResolver.resolve(TestData.profile(role = "admin", status = "suspended"), found)
        assertEquals(RestrictReason.SUSPENDED, (s as AccessState.Restricted).reason)
        val i = AccessResolver.resolve(TestData.profile(status = "inactive"), found)
        assertEquals(RestrictReason.INACTIVE, (i as AccessState.Restricted).reason)
    }

    @Test fun `rejected is restricted`() {
        val s = AccessResolver.resolve(TestData.profile(role = "user", approval = "rejected"), found)
        assertEquals(RestrictReason.REJECTED, (s as AccessState.Restricted).reason)
    }

    @Test fun `unknown or missing role is a safe error, never a guess`() {
        assertTrue(AccessResolver.resolve(TestData.profile(role = "parent"), found) is AccessState.Error)
        assertTrue(AccessResolver.resolve(TestData.profile(role = null), found) is AccessState.Error)
    }

    @Test fun `operational role without institution is restricted`() {
        val s = AccessResolver.resolve(TestData.profile(institutionId = null), InstitutionLookup.NotRequested)
        assertEquals(RestrictReason.INSTITUTION_MISSING, (s as AccessState.Restricted).reason)
    }

    @Test fun `deactivated or missing institution is restricted`() {
        val s = AccessResolver.resolve(TestData.profile(), InstitutionLookup.Found(TestData.institution("inactive")))
        assertEquals(RestrictReason.INSTITUTION_INACTIVE, (s as AccessState.Restricted).reason)
        val m = AccessResolver.resolve(TestData.profile(), InstitutionLookup.Missing)
        assertEquals(RestrictReason.INSTITUTION_MISSING, (m as AccessState.Restricted).reason)
    }

    @Test fun `waits for institution while loading`() {
        assertEquals(AccessState.Loading, AccessResolver.resolve(TestData.profile(), InstitutionLookup.Loading))
        assertTrue(AccessResolver.needsInstitution(TestData.profile()))
        assertFalse(AccessResolver.needsInstitution(TestData.profile(role = "user")))
        assertFalse(AccessResolver.needsInstitution(TestData.profile(status = "suspended")))
    }
}
