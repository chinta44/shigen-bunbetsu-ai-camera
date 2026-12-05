package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "scan_history")
data class ScanHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val itemName: String,
    val categoryName: String,
    val categoryId: String,
    val colorHex: Long,
    val municipalityName: String,
    val disposalAdvice: String,
    val nextDateText: String,
    val daysRemainingText: String,
    val timestamp: Long = System.currentTimeMillis(),
    val disposed: Boolean = false, // true once the user marked the item as put out (notification action)
    val decisionSource: String = "" // DecisionSource name that produced this verdict
)

@Entity(tableName = "app_config")
data class AppConfigEntity(
    @PrimaryKey
    val key: String,
    val value: String
)

/**
 * Sorting rules learned from user corrections (item keyword -> confirmed category, per municipality)
 */
@Entity(
    tableName = "learned_rules",
    indices = [Index(value = ["keyword", "municipalityId"], unique = true)]
)
data class LearnedRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val keyword: String, // normalized item keyword (lowercase, trimmed)
    val itemName: String, // display name as corrected by the user
    val categoryId: String,
    val categoryName: String,
    val municipalityId: String,
    val municipalityName: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "custom_municipalities")
data class CustomMunicipalityEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val prefecture: String,
    val district: String,
    val oversizedThresholdCm: Int,
    val plasticRuleNotes: String,
    val schedulesJson: String,
    val categoriesJson: String = "",
    val officialGuidePdfUrl: String? = null,
    val officialGuidePdfTitle: String? = null,
    val officialWebUrl: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)
