package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ScanHistoryDao {
    @Query("SELECT * FROM scan_history ORDER BY timestamp DESC")
    fun getAllHistory(): Flow<List<ScanHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ScanHistoryEntity): Long

    @Query("SELECT * FROM scan_history ORDER BY timestamp DESC")
    suspend fun getAllHistoryList(): List<ScanHistoryEntity>

    @Query("UPDATE scan_history SET disposed = 1 WHERE id IN (:ids)")
    suspend fun markDisposed(ids: List<Long>)

    @Query("DELETE FROM scan_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM scan_history")
    suspend fun clearAll()
}

@Dao
interface AppConfigDao {
    @Query("SELECT * FROM app_config WHERE `key` = :key LIMIT 1")
    fun getConfig(key: String): Flow<AppConfigEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setConfig(config: AppConfigEntity)
}

@Dao
interface LearnedRuleDao {
    @Query("SELECT * FROM learned_rules ORDER BY updatedAt DESC")
    fun getAllRules(): Flow<List<LearnedRuleEntity>>

    @Query("SELECT * FROM learned_rules WHERE municipalityId = :municipalityId ORDER BY updatedAt DESC")
    suspend fun getForMunicipality(municipalityId: String): List<LearnedRuleEntity>

    @Query("SELECT * FROM learned_rules ORDER BY updatedAt DESC")
    suspend fun getAllRulesList(): List<LearnedRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: LearnedRuleEntity): Long

    @Query("DELETE FROM learned_rules WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface CustomMunicipalityDao {
    @Query("SELECT * FROM custom_municipalities ORDER BY createdAt DESC")
    fun getAllCustomMunicipalities(): Flow<List<CustomMunicipalityEntity>>

    @Query("SELECT * FROM custom_municipalities WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CustomMunicipalityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CustomMunicipalityEntity)

    @Query("DELETE FROM custom_municipalities WHERE id = :id")
    suspend fun deleteById(id: String)
}
