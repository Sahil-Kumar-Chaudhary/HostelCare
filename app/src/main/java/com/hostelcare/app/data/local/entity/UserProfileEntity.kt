package com.hostelcare.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.hostelcare.app.data.model.Role

/**
 * Room entity caching non-sensitive authenticated user profile metadata for offline continuity.
 *
 * Never stores passwords, JWT tokens, Gemini keys, or MongoDB credentials.
 */
@Entity(
    tableName = "user_profiles",
    indices = [
        Index(value = ["isActiveSession"])
    ]
)
data class UserProfileEntity(
    @PrimaryKey
    val userId: String,
    val name: String,
    val email: String,
    val studentId: String = "",
    val staffId: String = "",
    val wardenId: String = "",
    val gender: String = "",
    val phone: String = "",
    val collegeName: String = "",
    val course: String = "",
    val currentYear: String = "",
    val semester: String = "",
    val hostelName: String = "",
    val hostelBlock: String = "",
    val roomNumber: String = "",
    val profilePhotoRef: String? = null,
    val hasProfilePhoto: Boolean = false,
    val role: Role = Role.STUDENT,
    val isChiefWarden: Boolean = false,
    val isActiveSession: Boolean = true,
    val cachedAt: Long = System.currentTimeMillis()
)
