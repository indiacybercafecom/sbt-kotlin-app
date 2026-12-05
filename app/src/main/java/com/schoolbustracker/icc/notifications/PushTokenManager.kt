package com.schoolbustracker.icc.notifications

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessaging
import com.schoolbustracker.icc.domain.repositories.PushTokenRegistry
import com.schoolbustracker.icc.workers.SyncScheduler
import kotlinx.coroutines.tasks.await

/** FCM token ↔ users/{uid}.fcm_tokens (arrayUnion on login/refresh, arrayRemove on logout). */
class PushTokenManager(
    private val context: Context,
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val messaging: FirebaseMessaging,
) : PushTokenRegistry {

    override suspend fun register() {
        val uid = auth.currentUser?.uid ?: return
        try {
            val token = messaging.token.await()
            save(uid, token)
        } catch (e: Exception) {
            // FCM token failure (no Play services / offline): retry later with WorkManager.
            SyncScheduler.scheduleTokenSync(context)
            throw e
        }
    }

    suspend fun onNewToken(token: String) {
        val uid = auth.currentUser?.uid ?: return
        runCatching { save(uid, token) }.onFailure { SyncScheduler.scheduleTokenSync(context) }
    }

    private suspend fun save(uid: String, token: String) {
        db.collection("users").document(uid).update(
            mapOf("fcm_token" to token, "fcm_tokens" to FieldValue.arrayUnion(token), "updated_at" to FieldValue.serverTimestamp()),
        ).await()
    }

    override suspend fun unregister() {
        val uid = auth.currentUser?.uid ?: return
        val token = runCatching { messaging.token.await() }.getOrNull()
        if (token != null) {
            runCatching {
                db.collection("users").document(uid).update(
                    mapOf("fcm_token" to null, "fcm_tokens" to FieldValue.arrayRemove(token), "updated_at" to FieldValue.serverTimestamp()),
                ).await()
            }
        }
        // A fresh token for the next account on this device; the old one stops receiving this user's pushes.
        runCatching { messaging.deleteToken().await() }
    }
}
