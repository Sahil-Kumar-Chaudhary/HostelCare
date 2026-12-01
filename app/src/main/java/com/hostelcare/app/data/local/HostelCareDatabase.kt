package com.hostelcare.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.hostelcare.app.data.local.dao.ComplaintDao
import com.hostelcare.app.data.local.dao.NotificationDao
import com.hostelcare.app.data.local.dao.TimelineDao
import com.hostelcare.app.data.local.dao.UserProfileDao
import com.hostelcare.app.data.local.entity.ComplaintEntity
import com.hostelcare.app.data.local.entity.NotificationEntity
import com.hostelcare.app.data.local.entity.TimelineEntity
import com.hostelcare.app.data.local.entity.UserProfileEntity

/**
 * Central Room database for HostelCare local persistence and offline-first storage.
 *
 * Uses explicit non-destructive schema migrations with exported JSON schemas so cached data,
 * pending offline complaints, and notifications are preserved cleanly across upgrades.
 */
@Database(
    entities = [
        ComplaintEntity::class,
        TimelineEntity::class,
        UserProfileEntity::class,
        NotificationEntity::class
    ],
    version = 2,
    exportSchema = true
)
@TypeConverters(HostelCareTypeConverters::class)
abstract class HostelCareDatabase : RoomDatabase() {

    abstract fun complaintDao(): ComplaintDao
    abstract fun timelineDao(): TimelineDao
    abstract fun userProfileDao(): UserProfileDao
    abstract fun notificationDao(): NotificationDao

    companion object {
        const val DATABASE_NAME = "hostelcare_db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notifications` (
                        `localId` TEXT NOT NULL,
                        `remoteId` TEXT,
                        `ownerUserId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `message` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `complaintId` TEXT,
                        `isRead` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`localId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_notifications_ownerUserId_remoteId` ON `notifications` (`ownerUserId`, `remoteId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notifications_ownerUserId` ON `notifications` (`ownerUserId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notifications_ownerUserId_isRead` ON `notifications` (`ownerUserId`, `isRead`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notifications_ownerUserId_createdAt` ON `notifications` (`ownerUserId`, `createdAt`)"
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)

        @Volatile
        private var INSTANCE: HostelCareDatabase? = null

        fun getInstance(context: Context): HostelCareDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    HostelCareDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build().also { INSTANCE = it }
            }
        }
    }
}
