package com.cmolnar65.swimlog.account

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal data class ManualHealthDraft(
    val category: String,
    val date: LocalDate,
    val time: LocalTime,
    val value: String? = null,
    val unit: String? = null,
    val systolic: String? = null,
    val diastolic: String? = null,
)

internal data class ManualHealthValue(val value: Double, val unit: String)
internal data class ManualHealthReading(
    val date: LocalDate,
    val category: String,
    val localTime: LocalDateTime?,
    val values: Map<String, ManualHealthValue>,
)

internal object ManualHealthScreenModels {
    private val json = Json { ignoreUnknownKeys = true }
    private val supportedCategories = setOf("weight", "blood_pressure", "heart_rate")

    fun requestJson(draft: ManualHealthDraft, zone: ZoneId): String {
        require(draft.category in supportedCategories) { "Choose a supported measurement type." }
        val local = LocalDateTime.of(draft.date, draft.time.withSecond(0).withNano(0))
        val offsets = zone.rules.getValidOffsets(local)
        require(offsets.isNotEmpty()) { "That local time does not exist because the clock changes. Choose another time." }
        val observedAt = local.atOffset(offsets.first()).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        val data = buildJsonObject {
            put("category", draft.category)
            put("observed_at", observedAt)
            when (draft.category) {
                "weight" -> {
                    val value = draft.value?.trim()?.toDoubleOrNull()
                    val unit = draft.unit
                    require(value != null && value > 0.0 && value.isFinite()) { "Enter a valid weight." }
                    require(unit == "kg" || unit == "lb") { "Choose kg or lb." }
                    put("value", value.toString())
                    put("unit", unit)
                }
                "blood_pressure" -> {
                    val systolic = draft.systolic?.trim()?.toIntOrNull()
                    val diastolic = draft.diastolic?.trim()?.toIntOrNull()
                    require(systolic != null && diastolic != null && systolic > diastolic && diastolic > 0) { "Enter a valid blood pressure pair." }
                    put("systolic", systolic.toString())
                    put("diastolic", diastolic.toString())
                }
                "heart_rate" -> {
                    val bpm = draft.value?.trim()?.toIntOrNull()
                    require(bpm != null && bpm in 1..255) { "Enter a valid heart rate." }
                    put("value", bpm.toString())
                    put("unit", "bpm")
                }
            }
        }
        return data.toString()
    }

    fun parseReadings(raw: String): List<ManualHealthReading>? {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val days = runCatching { root["days"]?.jsonArray }.getOrNull() ?: return null
        return days.flatMap { dayElement ->
            val day = dayElement.objectOrNull() ?: return@flatMap emptyList()
            val date = runCatching { LocalDate.parse(day.string("date")) }.getOrNull() ?: return@flatMap emptyList()
            val rows = runCatching { day["readings"]?.jsonArray }.getOrNull() ?: JsonArray(emptyList())
            rows.mapNotNull { rowElement ->
                val row = rowElement.objectOrNull() ?: return@mapNotNull null
                if (!row.string("source").equals("Manual", ignoreCase = true)) return@mapNotNull null
                val category = row.string("category")?.takeIf { it in supportedCategories } ?: return@mapNotNull null
                val values = row["values"]?.objectOrNull()?.mapNotNull { (key, element) ->
                    val value = element.objectOrNull() ?: return@mapNotNull null
                    val number = value.string("value")?.toDoubleOrNull() ?: return@mapNotNull null
                    val unit = value.string("unit")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    key to ManualHealthValue(number, unit)
                }?.toMap().orEmpty()
                if (values.isEmpty()) return@mapNotNull null
                val localTime = row.string("source_local_time")?.let { text ->
                    runCatching { LocalDateTime.parse(text, DateTimeFormatter.ISO_LOCAL_DATE_TIME) }.getOrNull()
                }
                ManualHealthReading(date, category, localTime, values)
            }
        }
    }

    fun responseIsSaved(raw: String): Boolean {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return false
        return root.string("status") in setOf("saved", "already_saved")
    }

    private fun JsonElement.objectOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()
    private fun JsonObject.string(key: String): String? = this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
}
