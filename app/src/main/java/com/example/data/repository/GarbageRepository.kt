package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import com.example.data.ai.GeneratedMunicipalityResult
import com.example.data.ai.MunicipalityAiService
import com.example.data.ai.WasteClassifierEngine
import com.example.data.local.AppConfigEntity
import com.example.data.local.AppDatabase
import com.example.data.local.CustomMunicipalityEntity
import com.example.data.local.LearnedRuleEntity
import com.example.data.local.ScanHistoryEntity
import com.example.data.dictionary.ItemDictionary
import com.example.data.location.LocationHelper
import com.example.data.model.CollectionSchedule
import com.example.data.model.DropoffCategory
import com.example.data.model.DecisionSource
import com.example.data.model.LearnedRule
import com.example.data.model.Municipality
import com.example.data.model.RecycleSpot
import com.example.data.model.ScheduleRecurrence
import com.example.data.model.SortingResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek

class GarbageRepository(
    private val context: Context,
    private val db: AppDatabase = AppDatabase.getInstance(context),
    private val classifierEngine: WasteClassifierEngine = WasteClassifierEngine(),
    private val locationHelper: LocationHelper = LocationHelper(context),
    private val municipalityAiService: MunicipalityAiService = MunicipalityAiService(),
    private val recycleSpotRepository: RecycleSpotRepository = RecycleSpotRepository()
) {
    private val historyDao = db.scanHistoryDao()
    private val configDao = db.appConfigDao()
    private val customMunicipalityDao = db.customMunicipalityDao()
    private val learnedRuleDao = db.learnedRuleDao()

    val learnedRulesFlow: Flow<List<LearnedRuleEntity>> = learnedRuleDao.getAllRules()

    val scanHistoryFlow: Flow<List<ScanHistoryEntity>> = historyDao.getAllHistory()
    val engine: WasteClassifierEngine get() = classifierEngine

    val customMunicipalitiesFlow: Flow<List<Municipality>> = customMunicipalityDao.getAllCustomMunicipalities()
        .map { list -> list.map { entityToMunicipality(it) } }

    val allAvailableMunicipalitiesFlow: Flow<List<Municipality>> = customMunicipalitiesFlow.map { customList ->
        val preset = MunicipalityData.ALL_MUNICIPALITIES
        val combined = customList + preset
        combined.distinctBy { it.id }
    }

    val selectedMunicipalityFlow: Flow<Municipality> = combine(
        configDao.getConfig("selected_municipality_id"),
        customMunicipalitiesFlow
    ) { config, customList ->
        val id = config?.value ?: "aisai"
        val customMatch = customList.firstOrNull { it.id.equals(id, ignoreCase = true) }
        if (customMatch != null) {
            customMatch
        } else {
            MunicipalityData.findById(id)
        }
    }

    val userApiKeyFlow: Flow<String> = configDao.getConfig("gemini_api_key")
        .map { it?.value.orEmpty() }

    suspend fun saveSelectedMunicipality(municipalityId: String) {
        configDao.setConfig(AppConfigEntity("selected_municipality_id", municipalityId))
    }

    suspend fun saveUserApiKey(key: String) {
        configDao.setConfig(AppConfigEntity("gemini_api_key", key.trim()))
    }

    val hapticsEnabledFlow: Flow<Boolean> = configDao.getConfig("haptics_enabled")
        .map { it?.value?.toBooleanStrictOrNull() ?: true }

    val soundEnabledFlow: Flow<Boolean> = configDao.getConfig("sound_enabled")
        .map { it?.value?.toBooleanStrictOrNull() ?: true }

    suspend fun saveHapticsEnabled(enabled: Boolean) {
        configDao.setConfig(AppConfigEntity("haptics_enabled", enabled.toString()))
    }

    suspend fun saveSoundEnabled(enabled: Boolean) {
        configDao.setConfig(AppConfigEntity("sound_enabled", enabled.toString()))
    }

    suspend fun autoDetectMunicipalityWithGps(): Municipality? {
        val detected = locationHelper.getCurrentMunicipality()
        if (detected != null) {
            saveSelectedMunicipality(detected.id)
        }
        return detected
    }

    suspend fun generateMunicipalityWithAi(query: String): GeneratedMunicipalityResult {
        val apiKey = userApiKeyFlow.firstOrNull()
        val result = municipalityAiService.generateMunicipalityRules(query, apiKey)
        // Automatically save to custom database
        saveCustomMunicipality(result.municipality)
        saveSelectedMunicipality(result.municipality.id)
        return result
    }

    suspend fun saveCustomMunicipality(municipality: Municipality) {
        val entity = municipalityToEntity(municipality)
        customMunicipalityDao.insert(entity)
    }

    suspend fun deleteCustomMunicipality(id: String) {
        customMunicipalityDao.deleteById(id)
        // If current selected was deleted, reset to aisai
        val currentSelected = configDao.getConfig("selected_municipality_id").firstOrNull()?.value
        if (currentSelected == id) {
            saveSelectedMunicipality("aisai")
        }
    }

    fun getRecycleSpots(
        municipalityName: String,
        category: DropoffCategory? = null,
        searchQuery: String = "",
        userLat: Double? = null,
        userLng: Double? = null
    ): List<RecycleSpot> {
        return recycleSpotRepository.getSpotsForMunicipality(
            municipalityName = municipalityName,
            categoryFilter = category,
            searchQuery = searchQuery,
            userLat = userLat,
            userLng = userLng
        )
    }

    suspend fun analyzeWaste(
        bitmap: Bitmap?,
        keyword: String?,
        municipality: Municipality,
        customApiKey: String? = null,
        targetItemHint: String? = null,
        ocrText: String? = null,
        forceAi: Boolean = false
    ): WasteClassifierEngine.AnalysisOutput {
        val key = if (!customApiKey.isNullOrBlank()) {
            customApiKey
        } else {
            userApiKeyFlow.firstOrNull()
        }
        val learnedRules = learnedRuleDao.getForMunicipality(municipality.id).map {
            LearnedRule(keyword = it.keyword, itemName = it.itemName, categoryId = it.categoryId, municipalityId = it.municipalityId)
        }
        val dictionary = ItemDictionary.load(context, municipality.id)
        return classifierEngine.analyzeImage(bitmap, municipality, keyword, key, targetItemHint, learnedRules, ocrText, forceAi, dictionary)
    }

    /**
     * Save a rule learned from a user's manual correction (item name -> chosen category).
     */
    suspend fun saveLearnedRule(itemName: String, categoryId: String, municipality: Municipality) {
        val keyword = WasteClassifierEngine.normalizeLearnedKeyword(itemName)
        if (keyword.isBlank()) return
        val category = municipality.categories.firstOrNull { it.id == categoryId } ?: return
        learnedRuleDao.insert(
            LearnedRuleEntity(
                keyword = keyword,
                itemName = itemName.trim(),
                categoryId = category.id,
                categoryName = category.name,
                municipalityId = municipality.id,
                municipalityName = municipality.name,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteLearnedRule(id: Long) {
        learnedRuleDao.deleteById(id)
    }

    val collectionReminderEnabledFlow: Flow<Boolean> = configDao.getConfig("collection_reminder_enabled")
        .map { it?.value?.toBooleanStrictOrNull() ?: true }

    suspend fun saveCollectionReminderEnabled(enabled: Boolean) {
        configDao.setConfig(AppConfigEntity("collection_reminder_enabled", enabled.toString()))
    }

    fun createCustomResult(
        itemName: String,
        categoryId: String,
        municipality: Municipality,
        customAdvice: String? = null
    ): SortingResult {
        return classifierEngine.createCustomSortingResult(itemName, categoryId, municipality, customAdvice)
    }

    fun resolveQuestions(
        itemName: String,
        municipality: Municipality,
        answers: Map<String, String>
    ): SortingResult {
        return classifierEngine.resolveAnswers(itemName, municipality, answers)
            .copy(decisionSource = DecisionSource.CLARIFICATION)
    }

    suspend fun saveToHistory(result: SortingResult) {
        val entity = ScanHistoryEntity(
            itemName = result.itemName,
            categoryName = result.categoryName,
            categoryId = result.categoryId,
            colorHex = result.colorHex,
            municipalityName = result.municipalityName,
            disposalAdvice = result.disposalAdvice,
            nextDateText = result.nextDateText,
            daysRemainingText = result.daysRemainingText,
            decisionSource = result.decisionSource.name
        )
        historyDao.insert(entity)
    }

    /** Marks history items as put out (from the collection-eve notification action). */
    suspend fun markHistoryDisposed(ids: List<Long>) {
        if (ids.isNotEmpty()) historyDao.markDisposed(ids)
    }

    // ------------------------------------------------------------------
    // Backup / restore (JSON). The Gemini API key is intentionally NOT
    // included: it is a personal credential and stays on the device.
    // ------------------------------------------------------------------

    data class BackupImportResult(val learnedRules: Int, val historyItems: Int, val customMunicipalities: Int)

    suspend fun exportBackupJson(): String {
        val root = JSONObject()
        root.put("app", "shigen-bunbetsu-ai-camera")
        root.put("backupVersion", 1)
        root.put("exportedAt", System.currentTimeMillis())

        val rules = JSONArray()
        learnedRuleDao.getAllRulesList().forEach { e ->
            rules.put(JSONObject().apply {
                put("keyword", e.keyword); put("itemName", e.itemName)
                put("categoryId", e.categoryId); put("categoryName", e.categoryName)
                put("municipalityId", e.municipalityId); put("municipalityName", e.municipalityName)
                put("createdAt", e.createdAt); put("updatedAt", e.updatedAt)
            })
        }
        root.put("learnedRules", rules)

        val history = JSONArray()
        historyDao.getAllHistoryList().forEach { e ->
            history.put(JSONObject().apply {
                put("itemName", e.itemName); put("categoryName", e.categoryName)
                put("categoryId", e.categoryId); put("colorHex", e.colorHex)
                put("municipalityName", e.municipalityName); put("disposalAdvice", e.disposalAdvice)
                put("nextDateText", e.nextDateText); put("daysRemainingText", e.daysRemainingText)
                put("timestamp", e.timestamp); put("disposed", e.disposed)
                put("decisionSource", e.decisionSource)
            })
        }
        root.put("history", history)

        val customs = JSONArray()
        customMunicipalityDao.getAllCustomMunicipalities().firstOrNull().orEmpty().forEach { e ->
            customs.put(JSONObject().apply {
                put("id", e.id); put("name", e.name); put("prefecture", e.prefecture)
                put("district", e.district); put("oversizedThresholdCm", e.oversizedThresholdCm)
                put("plasticRuleNotes", e.plasticRuleNotes); put("schedulesJson", e.schedulesJson)
                put("categoriesJson", e.categoriesJson)
                put("officialGuidePdfUrl", e.officialGuidePdfUrl ?: JSONObject.NULL)
                put("officialGuidePdfTitle", e.officialGuidePdfTitle ?: JSONObject.NULL)
                put("officialWebUrl", e.officialWebUrl ?: JSONObject.NULL)
                put("createdAt", e.createdAt)
            })
        }
        root.put("customMunicipalities", customs)

        val settings = JSONObject()
        listOf("selected_municipality_id", "collection_reminder_enabled", "haptics_enabled", "sound_enabled").forEach { key ->
            configDao.getConfig(key).firstOrNull()?.let { settings.put(key, it.value) }
        }
        root.put("settings", settings)
        return root.toString(2)
    }

    suspend fun importBackupJson(jsonText: String): BackupImportResult {
        val root = JSONObject(jsonText)
        var rules = 0
        var historyCount = 0
        var customs = 0

        root.optJSONArray("learnedRules")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                learnedRuleDao.insert(
                    LearnedRuleEntity(
                        keyword = o.optString("keyword"),
                        itemName = o.optString("itemName"),
                        categoryId = o.optString("categoryId"),
                        categoryName = o.optString("categoryName"),
                        municipalityId = o.optString("municipalityId"),
                        municipalityName = o.optString("municipalityName"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
                rules++
            }
        }
        root.optJSONArray("history")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                historyDao.insert(
                    ScanHistoryEntity(
                        itemName = o.optString("itemName"),
                        categoryName = o.optString("categoryName"),
                        categoryId = o.optString("categoryId"),
                        colorHex = o.optLong("colorHex"),
                        municipalityName = o.optString("municipalityName"),
                        disposalAdvice = o.optString("disposalAdvice"),
                        nextDateText = o.optString("nextDateText"),
                        daysRemainingText = o.optString("daysRemainingText"),
                        timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                        disposed = o.optBoolean("disposed", false),
                        decisionSource = o.optString("decisionSource")
                    )
                )
                historyCount++
            }
        }
        root.optJSONArray("customMunicipalities")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                customMunicipalityDao.insert(
                    CustomMunicipalityEntity(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        prefecture = o.optString("prefecture"),
                        district = o.optString("district"),
                        oversizedThresholdCm = o.optInt("oversizedThresholdCm", 50),
                        plasticRuleNotes = o.optString("plasticRuleNotes"),
                        schedulesJson = o.optString("schedulesJson"),
                        categoriesJson = o.optString("categoriesJson"),
                        officialGuidePdfUrl = if (o.isNull("officialGuidePdfUrl")) null else o.optString("officialGuidePdfUrl").ifBlank { null },
                        officialGuidePdfTitle = if (o.isNull("officialGuidePdfTitle")) null else o.optString("officialGuidePdfTitle").ifBlank { null },
                        officialWebUrl = if (o.isNull("officialWebUrl")) null else o.optString("officialWebUrl").ifBlank { null },
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
                customs++
            }
        }
        root.optJSONObject("settings")?.let { settings ->
            val keys = settings.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key == "gemini_api_key") continue // never restore credentials from a file
                configDao.setConfig(AppConfigEntity(key, settings.optString(key)))
            }
        }
        return BackupImportResult(rules, historyCount, customs)
    }

    suspend fun deleteHistory(id: Long) {
        historyDao.deleteById(id)
    }

    suspend fun clearHistory() {
        historyDao.clearAll()
    }

    // --- Entity <-> Model conversion ---
    private fun municipalityToEntity(m: Municipality): CustomMunicipalityEntity {
        val jsonArray = JSONArray()
        m.schedules.forEach { s ->
            val obj = JSONObject().apply {
                put("categoryId", s.categoryId)
                put("dayOfWeek", s.dayOfWeek?.name ?: "NONE")
                put("recurrenceType", when (val rec = s.recurrence) {
                    is ScheduleRecurrence.Weekly -> "WEEKLY"
                    is ScheduleRecurrence.MonthlyWeeks -> "MONTHLY_${rec.weeksOfMonth.joinToString(",")}"
                    is ScheduleRecurrence.OnDemandReservation -> "RESERVATION"
                })
                put("scheduleDisplay", s.scheduleDisplay)
                put("instructions", s.instructions)
            }
            jsonArray.put(obj)
        }

        return CustomMunicipalityEntity(
            id = m.id,
            name = m.name,
            prefecture = m.prefecture,
            district = m.district,
            oversizedThresholdCm = m.oversizedThresholdCm,
            plasticRuleNotes = m.plasticRuleNotes,
            schedulesJson = jsonArray.toString(),
            officialGuidePdfUrl = m.officialGuidePdfUrl,
            officialGuidePdfTitle = m.officialGuidePdfTitle,
            officialWebUrl = m.officialWebUrl
        )
    }

    private fun entityToMunicipality(e: CustomMunicipalityEntity): Municipality {
        val schedules = mutableListOf<CollectionSchedule>()
        try {
            val jsonArray = JSONArray(e.schedulesJson)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val catId = obj.getString("categoryId")
                val dayStr = obj.optString("dayOfWeek", "NONE")
                val day = if (dayStr != "NONE") {
                    try { DayOfWeek.valueOf(dayStr) } catch (_: Exception) { null }
                } else null

                val recType = obj.optString("recurrenceType", "WEEKLY")
                val recurrence = when {
                    recType.startsWith("MONTHLY_") -> {
                        val weeks = recType.removePrefix("MONTHLY_").split(",")
                            .mapNotNull { it.toIntOrNull() }
                        ScheduleRecurrence.MonthlyWeeks(if (weeks.isEmpty()) listOf(1, 3) else weeks)
                    }
                    recType == "RESERVATION" -> ScheduleRecurrence.OnDemandReservation
                    else -> ScheduleRecurrence.Weekly
                }

                val display = obj.optString("scheduleDisplay", "定期収集")
                val instr = obj.optString("instructions", "朝8:30までに出してください")
                schedules.add(CollectionSchedule(catId, day, recurrence, display, instr))
            }
        } catch (_: Exception) {
            // fallback standard schedules
            schedules.addAll(MunicipalityData.AISAI.schedules)
        }

        return Municipality(
            id = e.id,
            name = e.name,
            prefecture = e.prefecture,
            district = e.district,
            oversizedThresholdCm = e.oversizedThresholdCm,
            plasticRuleNotes = e.plasticRuleNotes,
            categories = listOf(
                MunicipalityData.CAT_BURNABLE,
                MunicipalityData.CAT_PLASTIC,
                MunicipalityData.CAT_BOTTLE_CAN,
                MunicipalityData.CAT_PAPER,
                MunicipalityData.CAT_NON_BURNABLE,
                MunicipalityData.CAT_OVERSIZED,
                MunicipalityData.CAT_HAZARDOUS
            ),
            schedules = schedules,
            officialGuidePdfUrl = e.officialGuidePdfUrl,
            officialGuidePdfTitle = e.officialGuidePdfTitle,
            officialWebUrl = e.officialWebUrl
        )
    }
}
