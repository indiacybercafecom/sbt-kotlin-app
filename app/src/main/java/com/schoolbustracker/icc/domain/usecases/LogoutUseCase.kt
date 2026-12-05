package com.schoolbustracker.icc.domain.usecases

import com.schoolbustracker.icc.domain.repositories.AuthRepository
import com.schoolbustracker.icc.domain.repositories.PushTokenRegistry
import com.schoolbustracker.icc.domain.repositories.TripSessionStore
import com.schoolbustracker.icc.domain.repositories.UserDataCache
import kotlinx.coroutines.withTimeoutOrNull

class LogoutUseCase(
    private val auth: AuthRepository,
    private val tokens: PushTokenRegistry,
    private val cache: UserDataCache,
    private val sessions: TripSessionStore,
) {
    /** True when a trip is still running locally: the UI must end it (with confirmation) first. */
    fun hasActiveTrip(): Boolean = sessions.current() != null

    suspend operator fun invoke() {
        withTimeoutOrNull(5_000) { runCatching { tokens.unregister() } }
        runCatching { cache.clearAll() }
        sessions.setPendingStartId(null)
        auth.signOut()
    }
}
