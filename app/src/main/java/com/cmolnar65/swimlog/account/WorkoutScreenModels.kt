package com.cmolnar65.swimlog.account

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal data class WorkoutFilters(
    val workoutType: String? = null,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val locationQuery: String = "",
    val minimumDistanceMeters: Double? = null,
    val maximumDistanceMeters: Double? = null,
) {
    fun activeCount(today: LocalDate): Int = (if (workoutType != null) 1 else 0) +
        (if (locationQuery.isNotBlank()) 1 else 0) +
        (if (minimumDistanceMeters != null || maximumDistanceMeters != null) 1 else 0) +
        (if (startDate != default(today).startDate || endDate != today) 1 else 0)

    companion object {
        fun default(today: LocalDate) = WorkoutFilters(
            startDate = today.minusDays(29),
            endDate = today,
        )
    }
}

internal data class WorkoutPage(
    val workouts: List<DashboardWorkout>,
    val page: Int,
    val pages: Int,
    val total: Int?,
)

internal data class WorkoutDetailTile(val title: String, val summary: String, val details: List<String>, val isRest: Boolean = false)
internal data class WorkoutDetailSection(val title: String, val rows: List<String>, val tiles: List<WorkoutDetailTile> = emptyList())

internal object WorkoutScreenLogic {
    val activityTypes = listOf(
        "pool", "open_water", "running", "walking", "cycling", "hiking", "indoor_rowing",
    )

    fun filter(workouts: List<DashboardWorkout>, filters: WorkoutFilters): List<DashboardWorkout> = workouts
        .asSequence()
        .filter { it.start.toLocalDate() in filters.startDate..filters.endDate }
        .filter { filters.workoutType == null || it.type == filters.workoutType }
        .filter { filters.locationQuery.isBlank() || it.location?.contains(filters.locationQuery.trim(), ignoreCase = true) == true }
        .filter { workout ->
            if (filters.minimumDistanceMeters == null && filters.maximumDistanceMeters == null) true
            else workout.distanceMeters?.let { distance ->
                (filters.minimumDistanceMeters == null || distance >= filters.minimumDistanceMeters) &&
                    (filters.maximumDistanceMeters == null || distance <= filters.maximumDistanceMeters)
            } == true
        }
        .sortedByDescending { it.start }
        .toList()

    fun datePreset(today: LocalDate, preset: String): Pair<LocalDate, LocalDate> = when (preset) {
        "90 days" -> today.minusDays(89) to today
        "6 months" -> today.minusMonths(6).plusDays(1) to today
        "Year to date" -> today.withDayOfYear(1) to today
        else -> today.minusDays(29) to today
    }

    fun parsePage(raw: String, zone: java.time.ZoneId): WorkoutPage {
        val root = Json.parseToJsonElement(raw).jsonObject
        fun int(key: String): Int? = root[key]?.jsonPrimitive?.intOrNull
        return WorkoutPage(
            workouts = DashboardResponseParser.parseWorkouts(raw, zone),
            page = int("page") ?: 1,
            pages = (int("pages") ?: 1).coerceAtLeast(1),
            total = int("total"),
        )
    }
}

/** Turns the owner's detail response into readable labels while tolerating optional API fields. */
internal object WorkoutDetailParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val hiddenKeys = setOf("id", "owner_id", "swimmer_id", "user_id", "source_id", "health_connect_id")

    fun parse(raw: String, distanceUnit: String = "m", showSecondary: Boolean = false): List<WorkoutDetailSection> {
        val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        val envelope = root.objectOrNull()?.get("data")?.objectOrNull() ?: root.objectOrNull() ?: return emptyList()
        val sections = mutableListOf<WorkoutDetailSection>()
        val summary = mutableListOf<String>()
        val workout = envelope["workout"]?.objectOrNull()
        if (workout != null) appendRows(workout, summary)
        else appendRows(envelope, summary, skipCollections = true)
        if (summary.isNotEmpty()) sections += WorkoutDetailSection("Workout", summary)

        envelope.forEach { (key, value) ->
            if (value is JsonArray || key in setOf("analytics", "heart_rate_zones")) {
                val rows = mutableListOf<String>()
                val tiles = if (key == "lengths" || key == "laps") parseIntervalTiles(value, key, distanceUnit, showSecondary) else emptyList()
                if (tiles.isEmpty()) appendRows(value, rows)
                if (rows.isNotEmpty() || tiles.isNotEmpty()) sections += WorkoutDetailSection(
                    if (key == "lengths") "Lengths, sets & rest" else if (key == "laps") "Intervals" else label(key), rows, tiles,
                )
            }
        }
        if (sections.isEmpty()) {
            val fallback = mutableListOf<String>()
            appendRows(envelope, fallback)
            if (fallback.isNotEmpty()) sections += WorkoutDetailSection("Workout details", fallback)
        }
        return sections
    }

    private fun appendRows(element: JsonElement, rows: MutableList<String>, prefix: String = "", skipCollections: Boolean = false) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                if (key in hiddenKeys || value == JsonNull) return@forEach
                val rowLabel = if (prefix.isBlank()) label(key) else "$prefix · ${label(key)}"
                when (value) {
                    is JsonObject -> appendRows(value, rows, rowLabel, skipCollections)
                    is JsonArray -> if (!skipCollections) appendRows(value, rows, rowLabel)
                    else -> value.jsonPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)?.let {
                        rows += "$rowLabel: ${formatValue(key, it)}"
                    }
                }
            }
            is JsonArray -> element.forEachIndexed { index, value ->
                appendRows(value, rows, "$prefix ${index + 1}".trim())
            }
            else -> element.jsonPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)?.let { rows += "$prefix: $it" }
        }
    }

    private fun JsonElement.objectOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()
    private fun JsonElement.jsonPrimitiveOrNull() = runCatching { jsonPrimitive }.getOrNull()

    private fun parseIntervalTiles(value: JsonElement, key: String, distanceUnit: String, showSecondary: Boolean): List<WorkoutDetailTile> {
        val intervals = runCatching { value.jsonArray }.getOrNull() ?: return emptyList()
        return intervals.mapIndexedNotNull { index, element ->
            val row = element.objectOrNull() ?: return@mapIndexedNotNull null
            val rest = row.string("length_type")?.equals("rest", ignoreCase = true) == true
            val sequence = row.int("sequence_no") ?: index + 1
            val distance = row.number("distance_m")
            val elapsed = row.number("elapsed_time_ms")?.toLong() ?: row.number("time_ms")?.toLong()
            val stroke = row.string("stroke")?.takeIf { it.isNotBlank() && !it.equals("UNKNOWN", true) }
            val summary = buildList {
                distance?.let { add(UnitFormatter.swim(it, distanceUnit, showSecondary)) }
                stroke?.let { add(strokeLabel(it)) }
                elapsed?.let { add(formatTime(it)) }
                if (isEmpty()) add(if (rest) "Rest" else "Details available")
            }.joinToString(" · ")
            val details = buildList {
                row.number("stroke_count")?.toInt()?.let { add("Stroke count: $it") }
                row.string("length_type")?.takeIf(String::isNotBlank)?.let { add("Type: ${label(it)}") }
                row.string("start_time")?.takeIf(String::isNotBlank)?.let { add("Start: $it") }
                row.number("moving_time_ms")?.toLong()?.let { add("Moving time: ${formatTime(it)}") }
            }
            WorkoutDetailTile(
                title = when {
                    rest -> "Rest $sequence"
                    key == "laps" -> "Interval $sequence"
                    else -> "Length $sequence"
                },
                summary = summary,
                details = details,
                isRest = rest,
            )
        }
    }

    private fun strokeLabel(stroke: String): String = when (stroke.uppercase()) {
        "FR", "FREESTYLE" -> "Freestyle"
        "BR", "BREASTSTROKE" -> "Breaststroke"
        "BACK", "BK", "BACKSTROKE" -> "Backstroke"
        "FLY", "BUTTERFLY" -> "Butterfly"
        "MIXED", "MX" -> "Mixed"
        else -> stroke
    }

    private fun formatTime(millis: Long): String {
        val seconds = millis.coerceAtLeast(0) / 1000
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainder = seconds % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, remainder) else "%d:%02d".format(minutes, remainder)
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull
    private fun JsonObject.number(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull

    private fun label(key: String): String = when (key) {
        "workout_type" -> "Activity"
        "workout_start" -> "Started"
        "workout_end" -> "Finished"
        "total_distance_m", "distance_m" -> "Distance"
        "original_distance" -> "Recorded distance"
        "elapsed_time_ms" -> "Duration"
        "moving_time_ms" -> "Moving time"
        "pool_length_m" -> "Pool length"
        "primary_stroke" -> "Primary stroke"
        "average_heart_rate" -> "Average heart rate"
        "max_heart_rate" -> "Maximum heart rate"
        "average_cadence" -> "Average cadence"
        "max_cadence" -> "Maximum cadence"
        "lap_number" -> "Lap"
        "time_ms" -> "Time"
        else -> key.split('_').joinToString(" ") { part ->
            part.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }

    private fun formatValue(key: String, value: String): String = when {
        key.endsWith("_m") -> "$value m"
        key.endsWith("_ms") || key.contains("time_ms") -> value.toLongOrNull()?.let { milliseconds ->
            val seconds = milliseconds / 1000
            val hours = seconds / 3600
            val minutes = (seconds % 3600) / 60
            val remainder = seconds % 60
            if (hours > 0) "%d:%02d:%02d".format(hours, minutes, remainder) else "%d:%02d".format(minutes, remainder)
        } ?: value
        key.contains("heart_rate") -> "$value bpm"
        else -> value
    }
}
