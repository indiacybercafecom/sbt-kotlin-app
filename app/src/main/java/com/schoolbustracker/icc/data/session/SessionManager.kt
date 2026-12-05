package com.schoolbustracker.icc.data.session

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.schoolbustracker.icc.data.mappers.toInstitution
import com.schoolbustracker.icc.data.mappers.toUserProfile
import com.schoolbustracker.icc.data.remote.snapshots
import com.schoolbustracker.icc.domain.logic.AccessResolver
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.InstitutionLookup
import com.schoolbustracker.icc.domain.models.RestrictReason
import com.schoolbustracker.icc.domain.models.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Single source of truth for "who is signed in and what may they open".
 * Listens live to users/{uid} and institutions/{id}, so role/status/institution changes made on the
 * Main Admin website (or by a department) revoke or change access while the app is open.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionManager(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val scope: CoroutineScope,
    private val onProfileAvailable: suspend (UserProfile) -> Unit,
) {
    private val _state = MutableStateFlow<AccessState>(AccessState.Loading)
    val state: StateFlow<AccessState> = _state.asStateFlow()

    private var job: Job? = null
    private var currentUid: String? = null
    private val retry = MutableStateFlow(0)
    private var claimsKey: String? = null
    private var hookedUid: String? = null

    init {
        auth.addAuthStateListener { onAuth(it.currentUser) }
    }

    val granted: AccessState.Granted? get() = _state.value as? AccessState.Granted

    private fun onAuth(user: FirebaseUser?) {
        if (user?.uid == currentUid && job?.isActive == true) return
        job?.cancel()
        currentUid = user?.uid
        claimsKey = null
        hookedUid = null
        if (user == null) { _state.value = AccessState.SignedOut; return }
        _state.value = AccessState.Loading
        job = scope.launch { observe(user) }
    }

    private suspend fun observe(user: FirebaseUser) {
        retry.flatMapLatest {
            db.collection("users").document(user.uid).snapshots().flatMapLatest { snap ->
                if (!snap.exists()) {
                    flowOf<AccessState>(AccessState.NeedsProfile(user.email.orEmpty(), user.displayName.orEmpty()))
                } else {
                    val profile = snap.toUserProfile()
                    if (!AccessResolver.needsInstitution(profile)) {
                        flowOf(AccessResolver.resolve(profile, InstitutionLookup.NotRequested))
                    } else {
                        db.collection("institutions").document(profile.institutionId!!).snapshots()
                            .map { i -> AccessResolver.resolve(profile, if (i.exists()) InstitutionLookup.Found(i.toInstitution()) else InstitutionLookup.Missing) }
                            .catch { e ->
                                emit(
                                    if ((e as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED)
                                        AccessResolver.resolve(profile, InstitutionLookup.Missing)
                                    else AccessState.Error(e.message ?: "Could not load your institution"),
                                )
                            }
                    }
                }
            }.catch { e -> emit(mapProfileError(user, e)) }
        }.collect { st ->
            when (st) {
                is AccessState.Granted -> { ensureClaims(user, st.profile); hooks(st.profile) }
                is AccessState.Pending -> hooks(st.profile)
                else -> Unit
            }
            _state.value = st
        }
    }

    /** RTDB rules read custom claims; refresh the ID token once they no longer match the profile. */
    private suspend fun ensureClaims(user: FirebaseUser, p: UserProfile) {
        val key = "${p.uid}|${p.rawRole}|${p.institutionId}"
        if (claimsKey == key) return
        try {
            val claims = user.getIdToken(false).await().claims
            if (claims["role"] != p.rawRole || claims["institution_id"] != p.institutionId) user.getIdToken(true).await()
            claimsKey = key
        } catch (_: Exception) {
            // Offline: keep going; the next change or resume retries.
        }
    }

    private fun hooks(p: UserProfile) {
        if (hookedUid == p.uid) return
        hookedUid = p.uid
        scope.launch { runCatching { onProfileAvailable(p) } }
    }

    private suspend fun mapProfileError(user: FirebaseUser, e: Throwable): AccessState {
        val code = (e as? FirebaseFirestoreException)?.code
        if (code == FirebaseFirestoreException.Code.PERMISSION_DENIED || code == FirebaseFirestoreException.Code.UNAUTHENTICATED) {
            return try {
                user.reload().await()
                AccessState.Error("Your access could not be verified. Please try again.")
            } catch (r: FirebaseAuthInvalidUserException) {
                AccessState.Restricted(RestrictReason.ACCOUNT_DISABLED, null)
            } catch (_: Exception) {
                AccessState.Error("Your access could not be verified. Check your connection and try again.")
            }
        }
        if (code == FirebaseFirestoreException.Code.UNAVAILABLE) return AccessState.Error("You're offline. Connect to the internet and try again.")
        return AccessState.Error(e.message ?: "Something went wrong while loading your profile.")
    }

    /** Retry after an error, or re-verify on demand. */
    fun refresh() {
        claimsKey = null
        retry.value = retry.value + 1
        onForeground()
    }

    /** Called when the app returns to the foreground: detects disabled/deleted accounts. */
    fun onForeground() {
        val user = auth.currentUser ?: return
        scope.launch {
            try {
                user.reload().await()
                if (_state.value is AccessState.Error) retry.value = retry.value + 1
            } catch (_: FirebaseAuthInvalidUserException) {
                _state.value = AccessState.Restricted(RestrictReason.ACCOUNT_DISABLED, null)
            } catch (_: Exception) { }
        }
    }

    /** Forces a token refresh (e.g. after approval) so new claims reach RTDB rules immediately. */
    suspend fun forceTokenRefresh() {
        claimsKey = null
        runCatching { auth.currentUser?.getIdToken(true)?.await() }
    }
}
