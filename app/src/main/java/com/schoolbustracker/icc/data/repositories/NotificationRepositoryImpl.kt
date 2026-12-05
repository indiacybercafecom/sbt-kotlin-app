package com.schoolbustracker.icc.data.repositories

import com.google.firebase.firestore.FirebaseFirestore
import com.schoolbustracker.icc.data.local.CacheDao
import com.schoolbustracker.icc.data.local.CachedNotificationEntity
import com.schoolbustracker.icc.data.mappers.toNotification
import com.schoolbustracker.icc.data.remote.snapshots
import com.schoolbustracker.icc.domain.logic.NotificationMerger
import com.schoolbustracker.icc.domain.models.AppNotification
import com.schoolbustracker.icc.domain.repositories.NotificationFeed
import com.schoolbustracker.icc.domain.repositories.NotificationRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/** Notification center: the three rule-provable queries, merged and de-duplicated, cached in Room. */
class NotificationRepositoryImpl(private val db: FirebaseFirestore, private val cache: CacheDao) : NotificationRepository {

    private sealed interface Part { data class Ok(val items: List<AppNotification>) : Part; data object Failed : Part; data object Waiting : Part }

    private fun part(q: com.google.firebase.firestore.Query): Flow<Part> =
        q.limit(60).snapshots()
            .map<com.google.firebase.firestore.QuerySnapshot, Part> { s -> Part.Ok(s.documents.map { it.toNotification() }) }
            .onStart { emit(Part.Waiting) }
            .catch { emit(Part.Failed) }

    override fun observe(uid: String, institutionId: String?, storedRole: String?): Flow<NotificationFeed> {
        val col = db.collection("notifications")
        val byUser = part(col.whereArrayContains("user_ids", uid))
        val byInst = if (institutionId != null) part(col.whereArrayContains("institution_ids", institutionId)) else flowOf(Part.Ok(emptyList()))
        val all = part(col.whereEqualTo("target_audience", "all_institutions"))
        return combine(byUser, byInst, all) { a, b, c ->
            val parts = listOf(a, b, c)
            if (parts.any { it is Part.Waiting }) return@combine null
            val ok = parts.filterIsInstance<Part.Ok>()
            val failed = parts.count { it is Part.Failed }
            if (ok.isEmpty()) {
                val cached = cache.getNotifications(uid).map { AppNotification(it.id, it.title, it.message, it.type, it.createdAt) }
                NotificationFeed(cached, failed, fromCache = true)
            } else {
                val merged = NotificationMerger.visibleTo(NotificationMerger.merge(*ok.map { it.items }.toTypedArray()), uid, storedRole)
                cache.replaceNotifications(uid, merged.take(100).map { CachedNotificationEntity(uid, it.id, it.title, it.message, it.type, it.createdAt) })
                NotificationFeed(merged, failed, fromCache = false)
            }
        }.filterNotNull()
    }
}
