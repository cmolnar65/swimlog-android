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

internal data class WorkoutDetailTile(
    val title: String,
    val summary: String,
    val details: List<String>,
    val isRest: Boolean = false,
    val children: List<WorkoutDetailTile> = emptyList(),
    val graphProgress: Int? = null,
    val expandedByDefault: Boolean = false,
    val stroke: String? = null,
)
internal data class WorkoutPerformanceTile(
    val distanceLabel: String,
    val stroke: String,
    val durationLabel: String,
    val paceLabel: String,
    val isPersonalBest: Boolean,
    val relativePace: Int,
)
internal data class WorkoutDetailSection(
    val title: String,
    val rows: List<String>,
    val tiles: List<WorkoutDetailTile> = emptyList(),
    val performances: List<WorkoutPerformanceTile> = emptyList(),
    val collapsedByDefault: Boolean = false,
)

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
    private val workoutCardKeys = setOf(
        "workout_type", "workout_start", "location", "total_distance_m",
        "original_distance", "original_distance_unit", "elapsed_time_ms", "primary_stroke",
        "average_heart_rate", "max_heart_rate", "average_cadence", "max_cadence",
    )

    fun parse(raw: String, distanceUnit: String = "m", showSecondary: Boolean = false): List<WorkoutDetailSection> {
        val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        val envelope = root.objectOrNull()?.get("data")?.objectOrNull() ?: root.objectOrNull() ?: return emptyList()
        val sections = mutableListOf<WorkoutDetailSection>()
        val summary = mutableListOf<String>()
        val workout = envelope["workout"]?.objectOrNull()
        if (workout != null) appendRows(JsonObject(workout.filterKeys { it !in workoutCardKeys }), summary)
        else appendRows(
            JsonObject(envelope.filter { (key, value) -> key !in workoutCardKeys && value !is JsonArray && value !is JsonObject }),
            summary,
        )
        if (summary.isNotEmpty()) sections += WorkoutDetailSection(
            title = "More workout details",
            rows = summary,
            collapsedByDefault = true,
        )

        val intervalTiles = mergeIntervalTiles(
            envelope["laps"], envelope["lengths"], distanceUnit, showSecondary,
        )
        val performanceTiles = parsePerformanceTiles(envelope["performances"], distanceUnit, showSecondary)
        if (performanceTiles.isNotEmpty()) {
            sections += WorkoutDetailSection(
                title = "Performance",
                rows = emptyList(),
                performances = performanceTiles,
            )
        }
        if (intervalTiles.isNotEmpty()) {
            sections += WorkoutDetailSection(
                title = "Intervals & lengths",
                rows = emptyList(),
                tiles = intervalTiles,
            )
        }

        envelope.forEach { (key, value) ->
            if (key in setOf("performances", "laps", "lengths")) return@forEach
            if (value is JsonArray || key in setOf("analytics", "heart_rate_zones")) {
                val rows = mutableListOf<String>()
                appendRows(value, rows)
                if (rows.isNotEmpty()) sections += WorkoutDetailSection(label(key), rows, collapsedByDefault = true)
            }
        }
        if (sections.isEmpty()) {
            val fallback = mutableListOf<String>()
            appendRows(envelope, fallback)
            if (fallback.isNotEmpty()) sections += WorkoutDetailSection("More workout details", fallback, collapsedByDefault = true)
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

    private data class ParsedInterval(
        val tile: WorkoutDetailTile,
        val startOffsetMs: Long?,
        val distanceMeters: Double?,
        val elapsedTimeMs: Long?,
    )

    private fun parseIntervalRecords(
        value: JsonElement?,
        key: String,
        distanceUnit: String,
        showSecondary: Boolean,
    ): List<ParsedInterval> {
        val intervals = runCatching { value?.jsonArray }.getOrNull() ?: return emptyList()
        return intervals.mapIndexedNotNull { index, element ->
            val row = element.objectOrNull() ?: return@mapIndexedNotNull null
            val rest = row.string("length_type")?.equals("rest", ignoreCase = true) == true
            val sequence = row.int("sequence_no") ?: index + 1
            val distance = row.number("distance_m")?.takeIf { it.isFinite() && it > 0 }
            val elapsed = row.number("elapsed_time_ms")?.toLong() ?: row.number("time_ms")?.toLong()
            val stroke = row.string("stroke")?.takeIf { it.isNotBlank() && !it.equals("UNKNOWN", true) }
            val summary = buildList {
                distance?.let { add(UnitFormatter.swim(it, distanceUnit, showSecondary)) }
                stroke?.let { add(strokeLabel(it)) }
                elapsed?.let { add(formatTime(it)) }
                if (isEmpty() && !rest) add("Details available")
            }.joinToString(" · ")
            val details = buildList {
                row.number("stroke_count")?.toInt()?.let { add("Stroke count: $it") }
                row.number("swolf_score")?.toInt()?.let { add("SWOLF: $it") }
                row.string("length_type")?.takeIf { it.isNotBlank() && !rest }?.let { add("Type: ${label(it)}") }
                row.string("start_time")?.takeIf { it.isNotBlank() && !rest }?.let { add("Start: $it") }
                row.number("moving_time_ms")?.toLong()?.let { add("Moving time: ${formatTime(it)}") }
            }
            ParsedInterval(
                tile = WorkoutDetailTile(
                    title = when {
                        rest -> "Rest"
                        key == "laps" -> "Interval $sequence"
                        else -> "Length $sequence"
                    },
                    summary = summary,
                    details = details,
                    isRest = rest,
                    stroke = stroke?.let(::strokeLabel),
                ),
                startOffsetMs = row.number("start_offset_ms")?.toLong()?.takeIf { it >= 0 },
                distanceMeters = distance,
                elapsedTimeMs = elapsed,
            )
        }
    }

    private fun mergeIntervalTiles(
        lapsValue: JsonElement?,
        lengthsValue: JsonElement?,
        distanceUnit: String,
        showSecondary: Boolean,
    ): List<WorkoutDetailTile> {
        val laps = inferStartOffsets(parseIntervalRecords(lapsValue, "laps", distanceUnit, showSecondary))
        val lengths = inferStartOffsets(parseIntervalRecords(lengthsValue, "lengths", distanceUnit, showSecondary))
        if (laps.isEmpty()) {
            val lengthTiles = withDistanceBars(lengths)
            if (lengthTiles.isEmpty()) return emptyList()
            return listOf(
                WorkoutDetailTile(
                    title = "Lengths",
                    summary = "${lengthTiles.size} lengths",
                    details = emptyList(),
                    children = lengthTiles,
                ),
            )
        }

        val groupedLengths = MutableList(laps.size) { mutableListOf<ParsedInterval>() }
        val ungrouped = mutableListOf<ParsedInterval>()
        lengths.forEach { length ->
            val offset = length.startOffsetMs
            val parent = if (offset == null) null else {
                laps.indices.lastOrNull { index -> laps[index].startOffsetMs?.let { offset >= it } == true }
                    ?: laps.indices.firstOrNull()
            }
            if (parent == null) ungrouped += length else groupedLengths[parent] += length
        }
        val intervalGroups = laps.mapIndexed { index, lap ->
            val childRecords = groupedLengths[index]
            val children = withDistanceBars(childRecords)
            val groupedDistance = childRecords.mapNotNull { it.distanceMeters }.sum().takeIf { it > 0 }
            val graphDistance = groupedDistance ?: lap.distanceMeters
            val existingLabels = lap.tile.summary.split(" · ").filterNot { part ->
                part == "Details available" || lap.distanceMeters?.let {
                    part == UnitFormatter.swim(it, distanceUnit, showSecondary)
                } == true
            }
            val restOnly = if (children.isEmpty()) lap.tile.isRest
            else children.all { it.isRest }
            val childStrokes = children.filterNot { it.isRest }.mapNotNull { it.stroke }.distinct()
            val intervalStroke = if (restOnly) null else when {
                childStrokes.size > 1 -> "Mixed"
                else -> lap.tile.stroke ?: childStrokes.singleOrNull()
            }
            lap.tile.copy(
                stroke = intervalStroke,
                title = if (restOnly) "REST" else lap.tile.title,
                isRest = restOnly,
                summary = (listOfNotNull(graphDistance?.let { UnitFormatter.swim(it, distanceUnit, showSecondary) }) +
                    existingLabels).distinct().joinToString(" · ").ifBlank { lap.tile.summary },
                children = children,
                graphProgress = null,
            ) to graphDistance
        }
        val topRecords = intervalGroups.map { (tile, distance) -> ParsedInterval(tile, null, distance, null) }
        val remainingLengths = if (ungrouped.isEmpty()) emptyList() else listOf(
            WorkoutDetailTile(
                title = "Other lengths",
                summary = "${ungrouped.size} lengths",
                details = emptyList(),
                children = withDistanceBars(ungrouped),
            ),
        )
        return withDistanceBars(topRecords) + remainingLengths
    }

    /** Uses elapsed durations to group lengths when the API omits start offsets. */
    private fun inferStartOffsets(records: List<ParsedInterval>): List<ParsedInterval> {
        if (records.isEmpty() || records.none { it.startOffsetMs != null || it.elapsedTimeMs != null }) return records

        var nextOffset = 0L
        return records.map { record ->
            val startOffset = record.startOffsetMs ?: nextOffset
            val endOffset = startOffset + (record.elapsedTimeMs ?: 0L)
            nextOffset = maxOf(nextOffset, endOffset)
            record.copy(startOffsetMs = startOffset)
        }
    }

    private fun withDistanceBars(records: List<ParsedInterval>): List<WorkoutDetailTile> {
        val maximum = records.mapNotNull { it.distanceMeters }.maxOrNull()
        return records.map { record ->
            val progress = record.distanceMeters?.let { distance ->
                if (maximum != null && maximum > 0) (distance / maximum * 100).toInt().coerceIn(1, 100) else null
            }
            record.tile.copy(graphProgress = progress)
        }
    }

    private fun parsePerformanceTiles(
        value: JsonElement?,
        distanceUnit: String,
        showSecondary: Boolean,
    ): List<WorkoutPerformanceTile> {
        val rows = runCatching { value?.jsonArray }.getOrNull() ?: return emptyList()
        data class RawPerformance(
            val distanceLabel: String,
            val stroke: String,
            val durationMs: Long,
            val paceMsPerUnit: Double,
            val isPersonalBest: Boolean,
        )
        val raw = rows.mapNotNull { element ->
            val row = element.objectOrNull() ?: return@mapNotNull null
            val distanceValue = row.number("distance_value")?.takeIf { it.isFinite() && it > 0 } ?: return@mapNotNull null
            val duration = row.number("duration_ms")?.toLong()?.takeIf { it > 0 } ?: return@mapNotNull null
            val courseUnit = row.string("course_unit")?.lowercase().orEmpty()
            val meters = distanceValue * if (courseUnit.startsWith("yd") || courseUnit.startsWith("yard")) 0.9144 else 1.0
            if (meters <= 0) return@mapNotNull null
            val targetMeters = if (distanceUnit.equals("yd", true)) 91.44 else 100.0
            val pace = duration * targetMeters / meters
            val stroke = row.string("stroke")?.takeIf { it.isNotBlank() && !it.equals("UNKNOWN", true) }
                ?.let(::strokeLabel).orEmpty()
            RawPerformance(
                distanceLabel = UnitFormatter.swim(meters, distanceUnit, showSecondary),
                stroke = stroke,
                durationMs = duration,
                paceMsPerUnit = pace,
                isPersonalBest = (row["is_personal_best"]?.jsonPrimitiveOrNull()?.contentOrNull ?: "").equals("true", ignoreCase = true),
            )
        }
        val fastestPace = raw.map { it.paceMsPerUnit }.minOrNull() ?: return emptyList()
        return raw.map { performance ->
            WorkoutPerformanceTile(
                distanceLabel = performance.distanceLabel,
                stroke = performance.stroke,
                durationLabel = formatTime(performance.durationMs),
                paceLabel = "${formatTime(performance.paceMsPerUnit.toLong())} / 100 ${if (distanceUnit.equals("yd", true)) "yd" else "m"}",
                isPersonalBest = performance.isPersonalBest,
                relativePace = (fastestPace / performance.paceMsPerUnit * 100).toInt().coerceIn(1, 100),
            )
        }
    }

    private fun strokeLabel(stroke: String): String = when (stroke.uppercase()) {
        "FR", "FREESTYLE" -> "Freestyle"
        "BR", "BREASTSTROKE" -> "Breaststroke"
        "BACK", "BK", "BACKSTROKE" -> "Backstroke"
        "FL", "BU", "FLY", "BUTTERFLY" -> "Butterfly"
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
