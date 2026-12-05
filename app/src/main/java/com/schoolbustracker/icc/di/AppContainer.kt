package com.schoolbustracker.icc.di

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.messaging.FirebaseMessaging
import com.schoolbustracker.icc.BuildConfig
import com.schoolbustracker.icc.SbtApp
import com.schoolbustracker.icc.data.local.PendingOpsImpl
import com.schoolbustracker.icc.data.local.SbtDatabase
import com.schoolbustracker.icc.data.local.TripPointStoreImpl
import com.schoolbustracker.icc.data.local.TripSessionStoreImpl
import com.schoolbustracker.icc.data.local.UserDataCacheImpl
import com.schoolbustracker.icc.data.remote.TrackingRemoteDataSource
import com.schoolbustracker.icc.data.repositories.AuthRepositoryImpl
import com.schoolbustracker.icc.data.repositories.FleetRepositoryImpl
import com.schoolbustracker.icc.data.repositories.LiveRepositoryImpl
import com.schoolbustracker.icc.data.repositories.MemberRepositoryImpl
import com.schoolbustracker.icc.data.repositories.NotificationRepositoryImpl
import com.schoolbustracker.icc.data.repositories.SosRepositoryImpl
import com.schoolbustracker.icc.data.repositories.TripRepositoryImpl
import com.schoolbustracker.icc.data.session.SessionManager
import com.schoolbustracker.icc.domain.repositories.AuthRepository
import com.schoolbustracker.icc.domain.repositories.FleetRepository
import com.schoolbustracker.icc.domain.repositories.LiveRepository
import com.schoolbustracker.icc.domain.repositories.MemberRepository
import com.schoolbustracker.icc.domain.repositories.NotificationRepository
import com.schoolbustracker.icc.domain.repositories.SosRepository
import com.schoolbustracker.icc.domain.repositories.TripRepository
import com.schoolbustracker.icc.domain.repositories.TripSessionStore
import com.schoolbustracker.icc.domain.usecases.EndTripUseCase
import com.schoolbustracker.icc.domain.usecases.LogoutUseCase
import com.schoolbustracker.icc.domain.usecases.StartTripUseCase
import com.schoolbustracker.icc.notifications.PushTokenManager
import com.schoolbustracker.icc.utils.ConnectivityMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency container (one per process). */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    val appContext: Context get() = app

    /** Survives screens: used for work that must finish (ending a trip, token cleanup). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    val firestore: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }
    val rtdb: FirebaseDatabase by lazy {
        FirebaseDatabase.getInstance(BuildConfig.RTDB_URL).apply { runCatching { setPersistenceEnabled(true) } }
    }
    val functions: FirebaseFunctions by lazy { FirebaseFunctions.getInstance(BuildConfig.FUNCTIONS_REGION) }
    val messaging: FirebaseMessaging by lazy { FirebaseMessaging.getInstance() }

    val database: SbtDatabase by lazy { SbtDatabase.build(app) }
    val connectivity: ConnectivityMonitor by lazy { ConnectivityMonitor(app) }

    val authRepository: AuthRepository by lazy { AuthRepositoryImpl(auth, firestore, functions) }
    val fleetRepository: FleetRepository by lazy { FleetRepositoryImpl(firestore) }
    val memberRepository: MemberRepository by lazy { MemberRepositoryImpl(firestore, functions) }
    val tripRepository: TripRepository by lazy { TripRepositoryImpl(firestore) }
    val liveRepository: LiveRepository by lazy { LiveRepositoryImpl(rtdb) }
    val sosRepository: SosRepository by lazy { SosRepositoryImpl(rtdb, firestore) }
    val notificationRepository: NotificationRepository by lazy { NotificationRepositoryImpl(firestore, database.cacheDao()) }

    val trackingRemote: TrackingRemoteDataSource by lazy { TrackingRemoteDataSource(rtdb) }
    val tripSessionStore: TripSessionStore by lazy { TripSessionStoreImpl(app) }
    val tripPointStore by lazy { TripPointStoreImpl(database.tripPointDao()) }
    val pendingOps by lazy { PendingOpsImpl(app, database.pendingOpDao()) }
    val pushTokens: PushTokenManager by lazy { PushTokenManager(app, auth, firestore, messaging) }

    val startTrip by lazy { StartTripUseCase(tripRepository, tripSessionStore, trackingRemote) }
    val endTrip by lazy { EndTripUseCase(tripRepository, tripSessionStore, tripPointStore, trackingRemote, pendingOps) }
    val logout by lazy { LogoutUseCase(authRepository, pushTokens, UserDataCacheImpl(database), tripSessionStore) }

    val session: SessionManager by lazy {
        SessionManager(auth, firestore, appScope) { _ ->
            authRepository.recordLogin()
            runCatching { pushTokens.register() }
        }
    }
}

val Context.appContainer: AppContainer get() = (applicationContext as SbtApp).container
