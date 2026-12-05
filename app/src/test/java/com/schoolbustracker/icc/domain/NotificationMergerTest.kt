package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.logic.NotificationMerger
import com.schoolbustracker.icc.domain.models.AppNotification
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationMergerTest {
    private fun n(id: String, t: Long?, roles: List<String> = emptyList(), users: List<String> = emptyList()) =
        AppNotification(id, "T$id", "M", "announcement", t, roles = roles, userIds = users)

    @Test fun `merges, de-duplicates and sorts newest first`() {
        val merged = NotificationMerger.merge(listOf(n("a", 1), n("b", 3)), listOf(n("b", 3), n("c", 2)), listOf(n("d", null)))
        assertEquals(listOf("b", "c", "a", "d"), merged.map { it.id })
    }

    @Test fun `role filter hides other roles' institution announcements`() {
        val items = listOf(n("all", 1), n("students", 2, roles = listOf("student")), n("drivers", 3, roles = listOf("driver")),
            n("direct", 4, roles = listOf("driver"), users = listOf("me")))
        assertEquals(listOf("all", "students", "direct"), NotificationMerger.visibleTo(items, "me", "student").map { it.id })
        assertEquals(listOf("all", "drivers", "direct"), NotificationMerger.visibleTo(items, "me", "driver").map { it.id })
    }

    @Test fun `department alias matches school and department`() {
        val items = listOf(n("s", 1, roles = listOf("school")), n("d", 2, roles = listOf("Department")), n("x", 3, roles = listOf("student")))
        assertEquals(listOf("s", "d"), NotificationMerger.visibleTo(items, "u", "school").map { it.id })
    }
}
