package com.schoolbustracker.icc.domain.logic

import com.schoolbustracker.icc.domain.models.AppNotification

object NotificationMerger {
    /** Merges the results of the three allowed queries, de-duplicated by id, newest first. */
    fun merge(vararg sources: List<AppNotification>): List<AppNotification> =
        sources.asList().flatten()
            .groupBy { it.id }
            .map { (_, v) -> v.maxBy { it.createdAt ?: 0L } }
            .sortedByDescending { it.createdAt ?: 0L }

    /**
     * Client-side role filter: institution-wide records carry `roles[]` for delivery targeting, and rules let any
     * member read them, so a driver must not see a students-only announcement. Records addressed to the user
     * directly (`user_ids`) are always shown. Department is stored as `school` (alias `department`).
     */
    fun visibleTo(items: List<AppNotification>, uid: String, storedRole: String?): List<AppNotification> {
        val role = storedRole?.trim()?.lowercase()
        val aliases = when (role) {
            "school", "department" -> setOf("school", "department")
            null -> emptySet()
            else -> setOf(role)
        }
        return items.filter { n ->
            uid in n.userIds || n.roles.isEmpty() || n.roles.any { it.trim().lowercase() in aliases }
        }
    }
}
