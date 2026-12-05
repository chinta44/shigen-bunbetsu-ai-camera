package com.example.data.ai

import com.example.data.model.Municipality

/**
* Builds a structured text block of the selected municipality's built-in rules
* (category definitions, container/bag rules, plastic notes, oversized-waste
* procedure and collection schedule) to embed into the Gemini judging prompt,
* so the AI verdict follows the actual local rules instead of generic ones.
*
* For AI-generated municipalities, the saved rule text (plasticRuleNotes) and
* the stored categories / schedules are used as-is.
*/
object MunicipalityRulesPrompt {

fun build(municipality: Municipality): String {
val sb = StringBuilder()
sb.appendLine("")
sb.appendLine("■ プラスチック類の特記事項: ${municipality.plasticRuleNotes}")
sb.appendLine("■ 粗大ごみの基準: 一辺 ${municipality.oversizedThresholdCm} cm以上は粗大ごみ")
municipality.oversizedOfficialInfo?.let { info ->
sb.appendLine("■ 粗大ごみの手続き: ${info.feeRulesSummary.replace("\n", " / ")}")
sb.appendLine(" 予約: ${info.phoneReservationDisplay}（受付 ${info.receptionHours}）／シール: ${info.stickerName}（購入先: ${info.purchasePlaces}）")
}
sb.appendLine("■ 分別区分の定義（categoryHint はこの区分名から選ぶこと）:")
municipality.categories.forEach { cat ->
sb.appendLine("- ${cat.name}｜出す容器・袋: ${cat.containerType}｜ルール: ${cat.generalRules}")
}
val scheduleLines = municipality.schedules
.map { s ->
val catName = municipality.categories.firstOrNull { it.id == s.categoryId}?.name?: s.categoryId
"$catName: ${s.scheduleDisplay}"
}
.distinct()
if (scheduleLines.isNotEmpty()) {
sb.appendLine("■ 収集スケジュール:")
scheduleLines.forEach { sb.appendLine("- $it")}
}
return sb.toString().trim()
}
}
