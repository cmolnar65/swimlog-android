package com.cmolnar65.swimlog.account

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal data class SwimGoal(
    val id: Long,
    val type: String,
    val title: String,
    val startDate: LocalDate?,
    val endDate: LocalDate?,
    val courseUnit: String?,
    val targetDistanceMeters: Double?,
    val targetDistanceValue: Double?,
    val targetPaceMs: Long?,
    val targetDurationMs: Long?,
    val targetCount: Int?,
    val frequencyPerWeek: Int?,
    val targetImprovementMs: Long?,
    val progressPercent: Double,
    val status: String,
    val completionDate: LocalDate?,
    val progressDistanceMeters: Double?,
    val progressDurationMs: Long?,
    val progressCount: Int?,
    val achievementCount: Int,
) {
    val hasAchievementHistory: Boolean get() = status == "achieved" || completionDate != null || achievementCount > 0

    fun progressLabel(units: DisplayUnits): String = when (type) {
        "single_performance" -> "Target pace ${durationLabel(targetPaceMs ?: 0)}"
        "pb_improvement" -> "Improve by ${durationLabel(targetImprovementMs ?: 0)}"
        "weekly_frequency" -> "${progressCount ?: 0} / ${frequencyPerWeek ?: 0} swims this week"
        "period_count" -> "${progressCount ?: 0} / ${targetCount ?: 0} swims"
        "period_duration", "single_duration" -> "${durationLabel(progressDurationMs ?: 0)} / ${durationLabel(targetDurationMs ?: 0)}"
        "single_workout_pb" -> if (status == "achieved") "Personal best improved" else "Baseline ${durationLabel(targetDurationMs ?: 0)}"
        else -> {
            val unit = courseUnit ?: units.swimCourse
            val progress = progressDistanceMeters ?: 0.0
            val target = targetDistanceMeters ?: (targetDistanceValue ?: 0.0)
            "${UnitFormatter.swim(progress, unit)} / ${UnitFormatter.swim(target, unit)}"
        }
    }

    companion object {
        fun durationLabel(millis: Long): String {
            val seconds = millis.coerceAtLeast(0) / 1000
            val hours = seconds / 3600
            val minutes = (seconds % 3600) / 60
            val remainder = seconds % 60
            return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, remainder)
            else "%d:%02d".format(minutes, remainder)
        }
    }
}

internal object GoalScreenLogic {
    val supportedTypes = listOf(
        "single_performance", "period_distance", "single_workout_distance", "monthly_distance",
        "weekly_frequency", "pb_improvement", "period_duration", "single_duration", "period_count",
        "single_workout_pb",
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String): List<SwimGoal> {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        return (root["goals"]?.arrayOrNull() ?: JsonArray(emptyList())).mapNotNull { element ->
            val row = element.objectOrNull() ?: return@mapNotNull null
            val id = row.number("id")?.toLong() ?: return@mapNotNull null
            val type = row.string("goal_type") ?: return@mapNotNull null
            SwimGoal(
                id = id,
                type = type,
                title = row.string("title")?.takeIf(String::isNotBlank) ?: titleFor(type),
                startDate = row.date("start_date"),
                endDate = row.date("end_date"),
                courseUnit = row.string("course_unit"),
                targetDistanceMeters = row.number("target_distance_m"),
                targetDistanceValue = row.number("target_distance_value"),
                targetPaceMs = row.number("target_pace_ms")?.toLong(),
                targetDurationMs = row.number("target_duration_ms")?.toLong(),
                targetCount = row.number("target_count")?.toInt(),
                frequencyPerWeek = row.number("frequency_per_week")?.toInt(),
                targetImprovementMs = row.number("target_improvement_ms")?.toLong(),
                progressPercent = row.number("progress_percent")?.coerceIn(0.0, 100.0) ?: 0.0,
                status = row.string("status")?.lowercase() ?: "active",
                completionDate = row.date("completion_date"),
                progressDistanceMeters = row.number("progress_meters") ?: row.number("progress_distance_m"),
                progressDurationMs = row.number("progress_duration_ms")?.toLong(),
                progressCount = row.number("progress_count")?.toInt() ?: row.number("current_session_count")?.toInt(),
                achievementCount = row.number("achievement_count")?.toInt() ?: 0,
            )
        }
    }

    fun featured(goals: List<SwimGoal>, today: LocalDate, limit: Int = 5): List<SwimGoal> {
        val upcoming = goals.filter {
            it.endDate != null && it.endDate >= today && it.status !in setOf("achieved", "missed", "expired", "cancelled")
        }.sortedWith(compareBy<SwimGoal> { it.endDate }.thenByDescending { it.progressPercent }.thenBy { it.id })
        val selectedUpcoming = upcoming.take(limit)
        val completed = goals.filter { it.status == "achieved" || it.completionDate != null }
            .sortedWith(compareByDescending<SwimGoal> { it.completionDate }.thenByDescending { it.id })
            .filterNot { goal -> selectedUpcoming.any { it.id == goal.id } }
        return selectedUpcoming + completed.take((limit - selectedUpcoming.size).coerceAtLeast(0))
    }

    fun displayOrder(goals: List<SwimGoal>, today: LocalDate): List<SwimGoal> = goals.sortedWith(
        compareBy<SwimGoal> { goal ->
            when {
                goal.status == "achieved" || goal.completionDate != null -> 1
                goal.endDate != null && goal.endDate >= today -> 0
                else -> 2
            }
        }.thenBy { it.endDate ?: LocalDate.MAX }.thenByDescending { it.progressPercent },
    )

    fun typeLabel(type: String): String = when (type) {
        "single_performance" -> "One-time pace"
        "period_distance" -> "Date-range distance"
        "single_workout_distance" -> "Single-workout distance"
        "monthly_distance" -> "Monthly distance"
        "weekly_frequency" -> "Weekly swim frequency"
        "pb_improvement" -> "Personal-best improvement"
        "period_duration" -> "Date-range duration"
        "single_duration" -> "Single-workout duration"
        "period_count" -> "Workout count"
        "single_workout_pb" -> "Single-workout personal best"
        else -> "Swim goal"
    }

    fun titleFor(type: String): String = when (type) {
        "single_performance" -> "Pace goal"
        "period_distance" -> "Swim distance goal"
        "single_workout_distance" -> "Single-workout distance goal"
        "monthly_distance" -> "Monthly distance goal"
        "weekly_frequency" -> "Weekly swim goal"
        "pb_improvement" -> "Personal-best improvement"
        "period_duration", "single_duration" -> "Swim duration goal"
        "period_count" -> "Swim workout-count goal"
        "single_workout_pb" -> "Single-workout PB goal"
        else -> "Swim goal"
    }

    fun currentMonthString(today: LocalDate = LocalDate.now()): String = YearMonth.from(today).toString()

    fun createPayload(type: String, values: Map<String, String>): String {
        require(type in supportedTypes)
        val fields = linkedMapOf<String, String>("goal_type" to type)
        values["title"]?.trim()?.takeIf(String::isNotEmpty)?.let { fields["title"] = it }
        when (type) {
            "single_performance" -> {
                copyRequired(values, fields, "course_unit", "target_distance_value", "end_date")
                fields["target_pace_ms"] = paceToMillis(values["target_pace"].orEmpty()).toString()
            }
            "pb_improvement" -> {
                copyRequired(values, fields, "course_unit", "target_distance_value", "stroke", "end_date", "target_improvement_seconds")
            }
            "period_distance", "single_workout_distance", "single_workout_pb" -> {
                copyRequired(values, fields, "course_unit", "target_distance", "start_date", "end_date")
                if (type != "period_distance") optionalDuration(values, fields)
            }
            "monthly_distance" -> copyRequired(values, fields, "course_unit", "target_distance", "start_month", "end_month")
            "weekly_frequency" -> copyRequired(values, fields, "frequency_per_week", "start_date", "end_date")
            "period_duration", "single_duration" -> {
                copyRequired(values, fields, "start_date", "end_date")
                fields["target_duration_ms"] = durationToMillis(values["target_duration"].orEmpty()).toString()
            }
            "period_count" -> copyRequired(values, fields, "target_count", "start_date", "end_date")
        }
        return buildJsonObject { fields.forEach { (key, value) -> put(key, JsonPrimitive(value)) } }.toString()
    }

    fun editValues(goal: SwimGoal): Map<String, String> = buildMap {
        put("title", goal.title)
        goal.courseUnit?.let { put("course_unit", it) }
        goal.startDate?.let { put("start_date", it.toString()); put("start_month", YearMonth.from(it).toString()) }
        goal.endDate?.let { put("end_date", it.toString()); put("end_month", YearMonth.from(it).toString()) }
        goal.targetDistanceValue?.let { put("target_distance_value", it.toInt().toString()) }
        goal.targetDistanceMeters?.let { meters ->
            val value = if (goal.courseUnit == "yd") meters / 0.9144 else meters
            put("target_distance", nativeDistanceLabel(value))
        }
        goal.targetPaceMs?.let { put("target_pace", paceLabel(it)) }
        goal.targetDurationMs?.let { put("target_duration", durationEditLabel(it)) }
        goal.targetCount?.let { put("target_count", it.toString()) }
        goal.frequencyPerWeek?.let { put("frequency_per_week", it.toString()) }
        goal.targetImprovementMs?.let { put("target_improvement_seconds", (it / 1000.0).toString()) }
        if (goal.type == "pb_improvement") {
            // Its target distance is stored separately from date-range distances.
            goal.targetDistanceValue?.let { put("target_distance_value", it.toInt().toString()) }
        }
        if (goal.type == "single_workout_pb") {
            goal.targetDistanceMeters?.let { meters ->
                val value = if (goal.courseUnit == "yd") meters / 0.9144 else meters
                put("target_distance", nativeDistanceLabel(value))
            }
        }
        // A one-time performance goal is anchored to the current date by the service.
        if (goal.type == "single_performance" || goal.type == "pb_improvement") remove("start_date")
    }

    fun paceToMillis(input: String): Long {
        val parts = input.trim().split(':')
        require(parts.size in 1..2) { "Enter pace as seconds or M:SS.hh." }
        val seconds: Double = if (parts.size == 1) {
            parts[0].toDoubleOrNull() ?: throw IllegalArgumentException("Enter a valid target pace.")
        } else {
            val minutes = parts[0].toLongOrNull() ?: throw IllegalArgumentException("Enter a valid target pace.")
            val remainder = parts[1].toDoubleOrNull() ?: throw IllegalArgumentException("Enter a valid target pace.")
            require(remainder >= 0.0 && remainder < 60.0) { "Seconds must be less than 60." }
            (minutes * 60 + remainder).toDouble()
        }
        require(seconds > 0 && seconds.isFinite()) { "Enter a positive target pace." }
        return (seconds * 1000).toLong()
    }

    private fun paceLabel(millis: Long): String {
        val seconds = millis.coerceAtLeast(0) / 1000.0
        return "%d:%05.2f".format(java.util.Locale.ROOT, (seconds / 60).toInt(), seconds % 60)
    }

    private fun nativeDistanceLabel(value: Double): String = java.math.BigDecimal.valueOf(value)
        .setScale(3, java.math.RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()

    private fun durationEditLabel(millis: Long): String {
        val totalSeconds = millis.coerceAtLeast(0) / 1000
        val hundredths = (millis.coerceAtLeast(0) % 1000) / 10
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) "%d:%02d:%02d.%02d".format(java.util.Locale.ROOT, hours, minutes, seconds, hundredths)
        else "%d:%02d.%02d".format(java.util.Locale.ROOT, minutes, seconds, hundredths)
    }

    fun durationToMillis(input: String): Long {
        val parts = input.trim().split(':')
        require(parts.size in 1..3) { "Enter time as seconds, M:SS, or H:MM:SS." }
        val values = parts.map { it.toDoubleOrNull() ?: throw IllegalArgumentException("Enter a valid time.") }
        require(values.all { it >= 0 && it.isFinite() }) { "Enter a positive time." }
        if (values.size >= 2) require(values.last() < 60) { "Seconds must be less than 60." }
        if (values.size == 3) require(values[1] < 60) { "Minutes must be less than 60 when hours are entered." }
        val seconds = when (values.size) {
            1 -> values[0]
            2 -> values[0] * 60 + values[1]
            else -> values[0] * 3600 + values[1] * 60 + values[2]
        }
        require(seconds > 0) { "Enter a positive time." }
        return (seconds * 1000).toLong()
    }

    private fun copyRequired(source: Map<String, String>, target: MutableMap<String, String>, vararg keys: String) {
        keys.forEach { key -> target[key] = source[key]?.trim()?.takeIf(String::isNotEmpty) ?: throw IllegalArgumentException("$key is required.") }
    }

    private fun optionalDuration(source: Map<String, String>, target: MutableMap<String, String>) {
        source["target_duration"]?.trim()?.takeIf(String::isNotEmpty)?.let {
            target["target_duration_ms"] = durationToMillis(it).toString()
        }
    }

    private fun JsonElement.objectOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()
    private fun JsonElement.arrayOrNull(): JsonArray? = runCatching { jsonArray }.getOrNull()
    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.number(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
    private fun JsonObject.date(key: String): LocalDate? = string(key)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
