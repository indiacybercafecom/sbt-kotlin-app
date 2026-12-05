package com.schoolbustracker.icc.data.repositories

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import com.schoolbustracker.icc.domain.models.PublicInstitution
import com.schoolbustracker.icc.domain.repositories.AuthRepository
import com.schoolbustracker.icc.domain.repositories.RegistrationInput
import kotlinx.coroutines.tasks.await

class AuthRepositoryImpl(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val functions: FirebaseFunctions,
) : AuthRepository {

    override val currentUid: String? get() = auth.currentUser?.uid

    override suspend fun signIn(email: String, password: String) {
        auth.signInWithEmailAndPassword(email.trim(), password).await()
    }

    override suspend fun signInWithGoogle(idToken: String) {
        auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
    }

    override suspend fun createAccount(email: String, password: String): String =
        auth.createUserWithEmailAndPassword(email.trim(), password).await().user?.uid
            ?: error("Account was not created")

    override suspend fun sendPasswordReset(email: String) {
        auth.sendPasswordResetEmail(email.trim()).await()
    }

    /** Self-registration document: role "user", approval pending, no privileged or assignment fields (contract). */
    override suspend fun createOwnProfile(input: RegistrationInput) {
        val user = auth.currentUser ?: error("Not signed in")
        val data = hashMapOf<String, Any?>(
            "uid" to user.uid,
            "name" to input.name.trim(),
            "email" to (user.email ?: input.email.trim()),
            "phone" to input.phone.trim(),
            "role" to "user",
            "status" to "active",
            "approval_status" to "pending",
            "is_institution_admin" to false,
            "requested_institution_id" to input.requestedInstitutionId,
            "requested_institution_name" to input.requestedInstitutionName?.trim(),
            "student_code" to input.studentCode?.trim()?.ifBlank { null },
            "address" to input.address?.trim()?.ifBlank { null },
            "photo_url" to user.photoUrl?.toString(),
            "terms_accepted_at" to System.currentTimeMillis(),
            "created_at" to FieldValue.serverTimestamp(),
            "fcm_tokens" to emptyList<String>(),
        )
        db.collection("users").document(user.uid).set(data).await()
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun listPublicInstitutions(): List<PublicInstitution> {
        val result = functions.getHttpsCallable("listPublicInstitutions").call(hashMapOf<String, Any>()).await()
        val root = result.getData() as? Map<String, Any?> ?: return emptyList()
        val list = root["institutions"] as? List<Map<String, Any?>> ?: return emptyList()
        return list.mapNotNull { m ->
            val id = m["institution_id"] as? String ?: return@mapNotNull null
            PublicInstitution(id, (m["name"] as? String).orEmpty(), (m["institution_type"] as? String) ?: "school", (m["city"] as? String).orEmpty())
        }
    }

    override suspend fun requestInstitution(institutionId: String) {
        functions.getHttpsCallable("requestInstitution").call(hashMapOf("institution_id" to institutionId)).await()
    }

    override suspend fun updateOwnProfile(name: String, phone: String) {
        val uid = currentUid ?: error("Not signed in")
        db.collection("users").document(uid).update(
            mapOf("name" to name.trim(), "phone" to phone.trim(), "updated_at" to FieldValue.serverTimestamp()),
        ).await()
    }

    override suspend fun recordLogin() {
        val uid = currentUid ?: return
        runCatching { db.collection("users").document(uid).update("last_login", FieldValue.serverTimestamp()).await() }
    }

    override suspend fun signOut() {
        auth.signOut()
    }
}
