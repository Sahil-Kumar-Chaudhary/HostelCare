package com.hostelcare.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.hostelcare.app.data.local.entity.UserProfileEntity
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO managing account-isolated [UserProfileEntity] local caching.
 */
@Dao
interface UserProfileDao {

    @Upsert
    suspend fun upsertProfile(profile: UserProfileEntity)

    @Query("SELECT * FROM user_profiles WHERE userId = :userId LIMIT 1")
    fun observeProfile(userId: String): Flow<UserProfileEntity?>

    @Query("SELECT * FROM user_profiles WHERE isActiveSession = 1 ORDER BY cachedAt DESC LIMIT 1")
    fun observeActiveProfile(): Flow<UserProfileEntity?>

    @Query("SELECT * FROM user_profiles WHERE userId = :userId LIMIT 1")
    suspend fun getProfile(userId: String): UserProfileEntity?

    @Query("SELECT * FROM user_profiles WHERE isActiveSession = 1 ORDER BY cachedAt DESC LIMIT 1")
    suspend fun getActiveProfile(): UserProfileEntity?

    @Query("UPDATE user_profiles SET isActiveSession = 0")
    suspend fun deactivateAllSessions()

    @Query("DELETE FROM user_profiles WHERE userId = :userId")
    suspend fun clearProfile(userId: String)

    @Query("DELETE FROM user_profiles")
    suspend fun clearAllProfiles()
}
