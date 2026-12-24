package com.d_drostes_apps.placestracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "user_profile")
data class UserProfile(
    @PrimaryKey val id: Int = 1,
    var username: String,
    val profilePicturePath: String?,
    val countryCode: String? = null,
    val language: String = "de",
    val homeLatitude: Double? = null,
    val homeLongitude: Double? = null,
    val isAutoGalleryScanEnabled: Boolean = false,
    val autoGalleryScanDistance: Int = 20, // Distanz in km
    val isTimelineGalleryEnabled: Boolean = false,
    val themeColor: Int = -34235, // Marken-Rotorange (#FF7A45)
    val isSyncEnabled: Boolean = false,
    val supabaseUserId: String? = null,
    val lastSyncTime: Long = 0,
    val showGlobeCharacter: Boolean = true,
    val characterGender: String = "male",
    val characterSize: String = "medium"
)
