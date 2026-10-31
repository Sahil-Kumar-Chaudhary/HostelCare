package com.hostelcare.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.hostelcare.app.data.local.dao.ComplaintDao
import com.hostelcare.app.data.local.dao.TimelineDao
import com.hostelcare.app.data.local.dao.UserProfileDao
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.TimelineEntity
import com.hostelcare.app.data.local.entity.UserProfileEntity

/**
 * Central Room database for HostelCare local persistence and offline-first storage.
 *
 * Schema versioning starts at 1 with exported JSON schemas and intentionally avoids
 * destructive migration so cached or pending offline complaints are never lost on upgrade.
 */
@Database(
    entities = [
        ComplaintEntity::class,
        TimelineEntity::class,
        UserProfileEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(HostelCareTypeConverters::class)
abstract class HostelCareDatabase : RoomDatabase() {

    abstract fun complaintDao(): ComplaintDao
    abstract fun timelineDao(): TimelineDao
    abstract fun userProfileDao(): UserProfileDao

    companion object {
        const val DATABASE_NAME = "hostelcare_db"

        @Volatile
        private var INSTANCE: HostelCareDatabase? = null

        fun getInstance(context: Context): HostelCareDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    HostelCareDatabase::class.java,
                    DATABASE_NAME
                ).build().also { INSTANCE = it }
            }
        }
    }
}
