package com.example.data.dictionary

import android.content.Context
import org.json.JSONObject

/**
 * One item in a municipality's official item dictionary (品目辞典).
 * Data is bundled as JSON under assets/dictionaries/{cityId}.json so that
 * dictionaries for additional municipalities can be added in the same format.
 */
data class DictionaryItem(
    val name: String,
    val reading: String = "",
    val aliases: List<String> = emptyList(),
    val categoryLabel: String, // official label as printed (e.g. 可燃ごみ, プラごみ, 収集しないごみ)
    val categoryId: String,    // app category id (burnable / plastic / ... / not_collected)
    val note: String = "",     // official handling note （注意事項）
    val sourceUrl: String = "" // official PDF URL this item was transcribed from
)

/**
 * A municipality's official item dictionary.
 */
data class MunicipalityDictionary(
    val cityId: String,
    val cityName: String,
    val sourceTitle: String,
    val sourceUrl: String,
    val items: List<DictionaryItem>
)

/**
 * Loads bundled official item dictionaries from assets and matches queries against them.
 * Matching order in the classifier is: learned rules -> this dictionary -> keyword engine -> Gemini.
 */
object ItemDictionary {

    private val cache = mutableMapOf<String, MunicipalityDictionary?>()

    fun load(context: Context, cityId: String): MunicipalityDictionary? {
        if (cache.containsKey(cityId)) return cache[cityId]
        val parsed = try {
            val jsonText = context.assets.open("dictionaries/$cityId.json")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            parse(JSONObject(jsonText))
        } catch (_: Exception) {
            null
        }
        cache[cityId] = parsed
        return parsed
    }

    fun parse(root: JSONObject): MunicipalityDictionary {
        val items = mutableListOf<DictionaryItem>()
        val arr = root.optJSONArray("items")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                if (name.isBlank()) continue
                val aliases = mutableListOf<String>()
                val aliasArr = obj.optJSONArray("aliases")
                if (aliasArr != null) {
                    for (j in 0 until aliasArr.length()) {
                        val a = aliasArr.optString(j).trim()
                        if (a.isNotBlank()) aliases.add(a)
                    }
                }
                items.add(
                    DictionaryItem(
                        name = name,
                        reading = obj.optString("reading").trim(),
                        aliases = aliases,
                        categoryLabel = obj.optString("categoryLabel").trim(),
                        categoryId = obj.optString("categoryId").trim(),
                        note = obj.optString("note").trim(),
                        sourceUrl = obj.optString("sourceUrl").trim()
                    )
                )
            }
        }
        return MunicipalityDictionary(
            cityId = root.optString("cityId"),
            cityName = root.optString("cityName"),
            sourceTitle = root.optString("sourceTitle"),
            sourceUrl = root.optString("sourceUrl"),
            items = items
        )
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("[\\s　]+"), "")
            .replace("・", "")
            .replace("ー", "")

    /**
     * Finds the best dictionary entry for a query (typed keyword or OCR text).
     * Prefers the longest (most specific) matching item name / alias.
     */
    fun find(query: String, dictionary: MunicipalityDictionary): DictionaryItem? {
        val normalizedQuery = normalize(query)
        if (normalizedQuery.length < 2) return null
        var best: DictionaryItem? = null
        var bestLen = 0
        for (item in dictionary.items) {
            val candidates = listOf(item.name) + item.aliases
            for (candidate in candidates) {
                val key = normalize(candidate)
                if (key.length < 2) continue
                val matched = normalizedQuery.contains(key) || key.contains(normalizedQuery)
                if (matched && key.length > bestLen) {
                    best = item
                    bestLen = key.length
                }
            }
        }
        return best
    }
}
