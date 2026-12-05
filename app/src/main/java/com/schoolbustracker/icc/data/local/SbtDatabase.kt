package com.schoolbustracker.icc.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [CachedAssignmentEntity::class, CachedNotificationEntity::class, CachedTripEntity::class, TripPointEntity::class, PendingOpEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class SbtDatabase : RoomDatabase() {
    abstract fun cacheDao(): CacheDao
    abstract fun tripPointDao(): TripPointDao
    abstract fun pendingOpDao(): PendingOpDao

    companion object {
        fun build(context: Context): SbtDatabase =
            Room.databaseBuilder(context, SbtDatabase::class.java, "sbt.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
