package com.cmolnar65.swimlog.account

import java.time.LocalDate
import java.time.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal data class PlannedWorkoutRecord(
    val id: Long,
    val date: LocalDate,
    val startTime: String?,
    val title: String,
    val type: String,
    val distanceMeters: Double?,
    val durationMs: Long?,
    val poolLengthMeters: Double?,
    val poolCourse: String?,
    val primaryStroke: String?,
    val instructions: String?,
    val notes: String?,
    val status: String,
    val completedWorkoutId: Long?,
)

internal data class PlannedWorkoutDraft(
    val date: LocalDate,
    val startTime: String?,
    val title: String,
    val type: String,
    val distance: String,
    val distanceUnit: String,
    val duration: String,
    val poolLength: String,
    val poolCourse: String,
    val primaryStroke: String,
    val instructions: String,
    val notes: String,
)

internal data class PlanMatchCandidate(
    val id: Long,
    val start: String,
    val type: String,
    val distanceMeters: Double?,
    val activeTimeMs: Long?,
)

internal object PlannedWorkoutScreenModels {
    private val json = Json { ignoreUnknownKeys = true }
    val strokes = listOf("FR", "BR", "BACK", "FLY", "MIXED", "IM")

    fun parse(raw: String): PlannedWorkoutRecord {
        val row = json.parseToJsonElement(raw).jsonObject
        return PlannedWorkoutRecord(
            id = row.number("id")?.toLong() ?: throw IllegalArgumentException("Missing planned workout id."),
            date = runCatching { LocalDate.parse(row.string("planned_date")) }.getOrNull()
                ?: throw IllegalArgumentException("Invalid planned workout date."),
            startTime = row.string("planned_start_time")?.takeIf(String::isNotBlank),
            title = row.string("title")?.takeIf(String::isNotBlank) ?: "Planned workout",
            type = row.string("workout_type") ?: "pool",
            distanceMeters = row.number("planned_distance_m"),
            durationMs = row.number("planned_duration_ms")?.toLong(),
            poolLengthMeters = row.number("pool_length_m"),
            poolCourse = row.string("pool_course"),
            primaryStroke = row.string("primary_stroke"),
            instructions = row.string("workout_instructions")?.takeIf(String::isNotBlank),
            notes = row.string("notes")?.takeIf(String::isNotBlank),
            status = row.string("status") ?: "planned",
            completedWorkoutId = row.number("completed_workout_id")?.toLong(),
        )
    }

    fun parseMatchCandidates(raw: String): List<PlanMatchCandidate> =
        json.parseToJsonElement(raw).jsonObject.getValue("candidates").jsonArray.map { item ->
            val row = item.jsonObject
            val id = requireNotNull(row["id"]?.jsonPrimitive?.longOrNull)
            require(id > 0)
            PlanMatchCandidate(
                id,
                requireNotNull(row.string("workout_start")),
                requireNotNull(row.string("workout_type")),
                row.number("total_distance_m"),
                row["active_time_ms"]?.jsonPrimitive?.longOrNull,
            )
        }

    fun payload(draft: PlannedWorkoutDraft): String {
        require(draft.title.isNotBlank()) { "Enter a workout title." }
        require(draft.type in setOf("pool", "open_water")) { "Choose pool or open water." }
        val time = draft.startTime?.takeIf(String::isNotBlank)?.let { value ->
            val parsed = runCatching { LocalTime.parse(value) }.getOrNull()
                ?: throw IllegalArgumentException("Enter a valid start time.")
            "%02d:%02d:00".format(parsed.hour, parsed.minute)
        }
        val distance = draft.distance.toOptionalPositiveDouble("Distance")?.let {
            if (draft.distanceUnit == "yd") it * 0.9144 else it
        }
        val duration = parseDurationMillis(draft.duration)
        val poolLength = if (draft.type == "pool") {
            draft.poolLength.toOptionalPositiveDouble("Pool length")?.let {
                if (draft.poolCourse == "yd") it * 0.9144 else it
            }
        } else null
        require(draft.poolCourse in setOf("m", "yd")) { "Choose a pool course." }
        val stroke = draft.primaryStroke.takeIf { draft.type == "pool" && it in strokes }
        val instructions = draft.instructions.trim()
        val notes = draft.notes.trim()
        return buildJsonObject {
            put("planned_date", JsonPrimitive(draft.date.toString()))
            put("planned_start_time", time?.let(::JsonPrimitive) ?: JsonNull)
            put("title", JsonPrimitive(draft.title.trim()))
            put("workout_type", JsonPrimitive(draft.type))
            put("planned_distance_m", distance?.let(::JsonPrimitive) ?: JsonNull)
            put("planned_duration_ms", duration?.let(::JsonPrimitive) ?: JsonNull)
            put("pool_length_m", poolLength?.let(::JsonPrimitive) ?: JsonNull)
            put("pool_course", if (draft.type == "pool") JsonPrimitive(draft.poolCourse) else JsonNull)
            put("primary_stroke", stroke?.let(::JsonPrimitive) ?: JsonNull)
            put("workout_instructions", JsonPrimitive(instructions))
            put("notes", JsonPrimitive(notes))
        }.toString()
    }

    fun durationLabel(millis: Long?): String? {
        if (millis == null || millis <= 0) return null
        val seconds = millis / 1000
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainder = seconds % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, remainder)
        else "%d:%02d".format(minutes, remainder)
    }

    fun statusLabel(status: String): String = when (status.lowercase()) {
        "planned" -> "Planned"
        "completed" -> "Completed"
        "skipped" -> "Skipped"
        "cancelled", "canceled" -> "Cancelled"
        else -> status.replace('_', ' ').replaceFirstChar(Char::uppercase)
    }

    fun parseDurationMillis(value: String): Long? {
        val text = value.trim()
        if (text.isEmpty()) return null
        val parts = text.split(':')
        require(parts.size in 2..3 && parts.all { it.isNotBlank() && it.all(Char::isDigit) }) {
            "Enter duration as M:SS or H:MM:SS."
        }
        val numbers = parts.map { it.toLongOrNull() ?: throw IllegalArgumentException("Duration is too large.") }
        require(numbers.last() < 60 && (parts.size == 2 || numbers[1] < 60)) {
            "Duration seconds and minutes must be under 60."
        }
        val totalSeconds = try {
            if (parts.size == 2) Math.addExact(Math.multiplyExact(numbers[0], 60L), numbers[1])
            else Math.addExact(
                Math.addExact(Math.multiplyExact(numbers[0], 3600L), Math.multiplyExact(numbers[1], 60L)),
                numbers[2],
            )
        } catch (_: ArithmeticException) {
            throw IllegalArgumentException("Duration is too large.")
        }
        require(totalSeconds > 0) { "Duration must be greater than zero." }
        return try {
            Math.multiplyExact(totalSeconds, 1000L)
        } catch (_: ArithmeticException) {
            throw IllegalArgumentException("Duration is too large.")
        }
    }

    private fun String.toOptionalPositiveDouble(label: String): Double? {
        if (isBlank()) return null
        val number = toDoubleOrNull() ?: throw IllegalArgumentException("Enter a valid $label.")
        require(number > 0 && number.isFinite()) { "$label must be greater than zero." }
        return number
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.number(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
}
