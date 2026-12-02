package com.cmolnar65.swimlog.account

import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.DayOfWeek
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal data class DisplayUnits(
    val swimCourse: String = "m",
    val running: String = "mi",
    val walking: String = "mi",
    val cycling: String = "mi",
    val hiking: String = "mi",
    val indoorRowing: String = "m",
    val weight: String = "lb",
    val showSecondary: Boolean = false,
)

internal data class DashboardWorkout(
    val id: Long,
    val type: String,
    val start: ZonedDateTime,
    val distanceMeters: Double?,
    val originalDistance: Double?,
    val originalUnit: String?,
    val courseUnit: String?,
    val elapsedMs: Long?,
    val location: String? = null,
    val sourceType: String? = null,
    val movingMs: Long? = null,
    val primaryStroke: String? = null,
    val averageHeartRate: Double? = null,
    val maxHeartRate: Double? = null,
    val averageCadence: Double? = null,
    val maxCadence: Double? = null,
    val poolLengthMeters: Double? = null,
)

internal data class PlannedWorkoutSummary(val date: LocalDate, val title: String, val type: String, val distanceMeters: Double?)
internal data class DashboardSummary(val swimDistanceMeters: Double, val workoutCount: Int)
internal data class CalendarDateRange(val start: LocalDate, val endInclusive: LocalDate)
internal data class CalendarPlan(
    val id: Long,
    val date: LocalDate,
    val startTime: String?,
    val title: String,
    val type: String,
    val distanceMeters: Double?,
    val status: String,
    val durationMs: Long? = null,
    val poolLengthMeters: Double? = null,
    val poolCourse: String? = null,
    val primaryStroke: String? = null,
    val instructions: String? = null,
    val completedWorkoutId: Long? = null,
    val comparison: CalendarPlanComparison? = null,
)
internal data class CalendarEvent(
    val id: Long,
    val date: LocalDate,
    val startTime: String?,
    val title: String,
    val location: String?,
)
@Serializable
internal data class CalendarGoalMarker(
    val date: String,
    val title: String,
    val kind: String,
    val status: String?,
    val progressPercent: Double?,
) {
    val label: String get() = when (kind) {
        "goal_start" -> "Goal starts"
        "goal_end", "goal_due" -> "Goal due"
        "goal_start_end" -> "Goal starts and ends"
        else -> "Goal"
    }
}

private val calendarLandTypes = listOf("running", "walking", "cycling", "hiking", "indoor_rowing")

@Serializable
internal data class CalendarLandTotal(
    val count: Int,
    val distanceMeters: Double,
    val distanceSamples: Int,
)

@Serializable
internal data class CalendarPeriodSummary(
    val start: String,
    val end: String,
    val recordedCount: Int,
    val recordedDistance: Double,
    val recordedTimeMs: Long,
    val plannedCount: Int,
    val plannedDistance: Double,
    val plannedTimeMs: Long,
    val completedCount: Int,
    val land: Map<String, CalendarLandTotal> = emptyMap(),
)

@Serializable
internal data class CalendarPlanComparison(
    val actualWorkoutId: Long,
    val actualDistance: Double?,
    val actualTimeMs: Long?,
    val timeBasis: String?,
    val startDifferenceSeconds: Long? = null,
    val actualPoolLength: Double? = null,
    val actualPoolCourse: String? = null,
    val actualStroke: String? = null,
)

internal data class CalendarData(
    val workouts: List<DashboardWorkout>,
    val plans: List<CalendarPlan>,
    val events: List<CalendarEvent>,
    val goals: List<CalendarGoalMarker> = emptyList(),
    val weeks: List<CalendarPeriodSummary> = emptyList(),
    val monthTotals: CalendarPeriodSummary? = null,
    val includesLand: Boolean = false,
)

internal object CalendarDateRanges {
    fun visible(date: LocalDate, monthMode: Boolean, firstDay: DayOfWeek): CalendarDateRange {
        if (!monthMode) {
            val start = startOfWeek(date, firstDay)
            return CalendarDateRange(start, start.plusDays(6))
        }
        val firstOfMonth = date.withDayOfMonth(1)
        val start = startOfWeek(firstOfMonth, firstDay)
        return CalendarDateRange(start, start.plusDays(41))
    }

    fun monthForGrid(range: CalendarDateRange): YearMonth? =
        if (range.endInclusive == range.start.plusDays(41)) {
            // A six-week month grid begins zero to six days before the first of its month.
            YearMonth.from(range.start.plusDays(20))
        } else null

    fun startOfWeek(date: LocalDate, firstDay: DayOfWeek): LocalDate {
        val daysSinceStart = (date.dayOfWeek.value - firstDay.value + 7) % 7
        return date.minusDays(daysSinceStart.toLong())
    }
}
internal data class DashboardData(
    val displayName: String,
    val zone: ZoneId,
    val units: DisplayUnits,
    val workouts: List<DashboardWorkout>,
    val planned: PlannedWorkoutSummary?,
) {
    fun recentWorkouts(swimOnly: Boolean): List<DashboardWorkout> = workouts
        .asSequence()
        .filter { !swimOnly || it.type == "pool" || it.type == "open_water" }
        .take(5)
        .toList()

    fun summary(startInclusive: LocalDate, endExclusive: LocalDate): DashboardSummary {
        val selected = workouts.filter { it.start.toLocalDate() >= startInclusive && it.start.toLocalDate() < endExclusive }
        val swim = selected.filter { workout ->
            when (workout.type) {
                "pool" -> (workout.courseUnit ?: workout.originalUnit) == units.swimCourse
                "open_water" -> units.swimCourse == "m"
                else -> false
            }
        }
        return DashboardSummary(swim.sumOf { it.distanceMeters ?: 0.0 }, selected.size)
    }
}

internal object DashboardResponseParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseMe(raw: String): Pair<String, Pair<ZoneId, DisplayUnits>> {
        val root = json.parseToJsonElement(raw).jsonObject
        val user = root["user"]?.jsonObject
        val name = user?.string("display_name")?.takeIf { it.isNotBlank() } ?: "Swimmer"
        val zone = runCatching { ZoneId.of(root.string("timezone") ?: "UTC") }.getOrDefault(ZoneId.of("UTC"))
        val units = root["preferences"]?.jsonObject?.get("units")?.jsonObject?.let(::parseUnits) ?: DisplayUnits()
        return name to (zone to units)
    }

    fun parseUnits(raw: JsonObject): DisplayUnits = DisplayUnits(
        swimCourse = raw.string("swim_course") ?: "m",
        running = raw.string("running") ?: "mi",
        walking = raw.string("walking") ?: "mi",
        cycling = raw.string("cycling") ?: "mi",
        hiking = raw.string("hiking") ?: "mi",
        indoorRowing = raw.string("indoor_rowing") ?: "m",
        weight = raw.string("weight") ?: "lb",
        showSecondary = raw.bool("show_secondary") ?: false,
    )

    fun parseWorkouts(raw: String, zone: ZoneId): List<DashboardWorkout> {
        val root = json.parseToJsonElement(raw).jsonObject
        return parseWorkoutRows(root["workouts"]?.jsonArray, zone)
    }

    internal fun parseWorkoutRows(rows: JsonArray?, zone: ZoneId): List<DashboardWorkout> {
        val rows = rows ?: JsonArray(emptyList())
        return rows.mapNotNull { element ->
            val row = element.jsonObject
            val startText = row.string("workout_start") ?: return@mapNotNull null
            val start = runCatching { ZonedDateTime.of(java.time.LocalDateTime.parse(startText.replace(' ', 'T')), zone) }.getOrNull()
                ?: return@mapNotNull null
            DashboardWorkout(
                id = row.number("id")?.toLong() ?: return@mapNotNull null,
                type = row.string("workout_type") ?: "",
                start = start,
                distanceMeters = row.number("total_distance_m"),
                originalDistance = row.number("original_distance"),
                originalUnit = row.string("original_distance_unit"),
                courseUnit = row.string("pool_length_unit"),
                elapsedMs = row.number("elapsed_time_ms")?.toLong(),
                location = row.string("location")?.takeIf(String::isNotBlank),
                sourceType = row.string("source_type")?.takeIf(String::isNotBlank),
                movingMs = row.number("moving_time_ms")?.toLong(),
                primaryStroke = row.string("primary_stroke")?.takeIf(String::isNotBlank),
                averageHeartRate = row.number("average_heart_rate"),
                maxHeartRate = row.number("max_heart_rate"),
                averageCadence = row.number("average_cadence"),
                maxCadence = row.number("max_cadence"),
                poolLengthMeters = row.number("pool_length_m"),
            )
        }.sortedByDescending { it.start }
    }

    fun parsePlanned(raw: String): PlannedWorkoutSummary? {
        val root = json.parseToJsonElement(raw).jsonObject
        return (root["planned_workouts"]?.jsonArray ?: JsonArray(emptyList())).mapNotNull { item ->
            val row = item.jsonObject
            val date = runCatching { LocalDate.parse(row.string("planned_date")) }.getOrNull() ?: return@mapNotNull null
            val state = row.string("status") ?: ""
            if (state in setOf("completed", "skipped", "cancelled", "canceled")) return@mapNotNull null
            PlannedWorkoutSummary(
                date = date,
                title = row.string("title")?.takeIf(String::isNotBlank) ?: "Planned workout",
                type = row.string("workout_type") ?: "pool",
                distanceMeters = row.number("planned_distance_m"),
            )
        }.minByOrNull { it.date }
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = this[key]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
    private fun JsonObject.number(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
}

internal object CalendarResponseParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String, zone: ZoneId): CalendarData {
        val root = json.parseToJsonElement(raw).jsonObject
        val plans = (root["planned_workouts"]?.jsonArray ?: JsonArray(emptyList())).mapNotNull { element ->
            val row = element.jsonObject
            val date = runCatching { LocalDate.parse(row.string("planned_date")) }.getOrNull() ?: return@mapNotNull null
            val status = row.string("status") ?: "planned"
            CalendarPlan(
                id = row.number("id")?.toLong() ?: return@mapNotNull null,
                date = date,
                startTime = row.string("planned_start_time")?.takeIf(String::isNotBlank),
                title = row.string("title")?.takeIf(String::isNotBlank) ?: "Planned workout",
                type = row.string("workout_type") ?: "pool",
                distanceMeters = row.number("planned_distance_m"),
                status = status,
                durationMs = row.number("planned_duration_ms")?.toLong(),
                poolLengthMeters = row.number("pool_length_m"),
                poolCourse = row.string("pool_course"),
                primaryStroke = row.string("primary_stroke"),
                instructions = row.string("workout_instructions"),
                completedWorkoutId = row.number("completed_workout_id")?.toLong(),
                comparison = (row["comparison"] as? JsonObject)?.let { comparison ->
                    comparison.number("actual_workout_id")?.toLong()?.let { id ->
                        CalendarPlanComparison(id, comparison.number("actual_distance_m"),
                            comparison.number("actual_duration_ms")?.toLong(), comparison.string("actual_duration_basis"),
                            comparison.number("scheduled_start_difference_seconds")?.toLong(),
                            comparison.number("actual_pool_length_m"),
                            comparison.string("actual_pool_course"),
                            comparison.string("actual_primary_stroke"),
                        )
                    }
                },
            )
        }
        val events = (root["events"]?.jsonArray ?: JsonArray(emptyList())).mapNotNull { element ->
            val row = element.jsonObject
            val date = runCatching { LocalDate.parse(row.string("event_date")) }.getOrNull() ?: return@mapNotNull null
            CalendarEvent(
                id = row.number("id")?.toLong() ?: return@mapNotNull null,
                date = date,
                startTime = row.string("event_time")?.takeIf(String::isNotBlank),
                title = row.string("event_name")?.takeIf(String::isNotBlank) ?: "Event",
                location = row.string("location")?.takeIf(String::isNotBlank),
            )
        }
        return CalendarData(
            workouts = DashboardResponseParser.parseWorkoutRows(root["workouts"]?.jsonArray, zone),
            plans = plans,
            events = events,
            goals = root["goals"]?.jsonArray.orEmpty().mapNotNull { value ->
                val row = value.jsonObject
                val date = row.string("date") ?: return@mapNotNull null
                CalendarGoalMarker(date, row.string("title") ?: "Goal", row.string("marker").orEmpty(),
                    row.string("status"), row.number("progress_percent"))
            },
            weeks = parseWeeks(root),
            includesLand = root.string("includes_land") == "true",
        )
    }

    private fun parseWeeks(root: JsonObject): List<CalendarPeriodSummary> =
        root["weeks"]?.jsonArray.orEmpty().mapNotNull { value ->
                val row = value.jsonObject
                val start = row.string("start") ?: return@mapNotNull null
                val end = row.string("end") ?: return@mapNotNull null
                CalendarPeriodSummary(start, end,
                    row.number("workout_count")?.toInt() ?: 0, row.number("distance_m") ?: 0.0,
                    row.number("active_time_ms")?.toLong() ?: 0L, row.number("planned_workout_count")?.toInt() ?: 0,
                    row.number("planned_distance_m") ?: 0.0, row.number("planned_duration_ms")?.toLong() ?: 0L,
                    row.number("completed_planned_workout_count")?.toInt() ?: 0,
                    if (root.string("includes_land") == "true") calendarLandTypes.associateWith { type ->
                        CalendarLandTotal(
                            row.number("${type}_count")?.toInt() ?: 0,
                            row.number("${type}_distance_m") ?: 0.0,
                            row.number("${type}_distance_samples")?.toInt() ?: 0,
                        )
                    } else emptyMap(),
                )
        }

    fun monthTotals(raw: String, month: YearMonth): CalendarPeriodSummary? {
        val root = json.parseToJsonElement(raw).jsonObject
        val weeks = parseWeeks(root)
        if (weeks.isEmpty()) return null
        return CalendarPeriodSummary(
            month.atDay(1).toString(), month.atEndOfMonth().toString(),
            weeks.sumOf { it.recordedCount }, weeks.sumOf { it.recordedDistance },
            weeks.sumOf { it.recordedTimeMs }, weeks.sumOf { it.plannedCount },
            weeks.sumOf { it.plannedDistance }, weeks.sumOf { it.plannedTimeMs },
            weeks.sumOf { it.completedCount },
            if (root.string("includes_land") == "true") calendarLandTypes.associateWith { type ->
                CalendarLandTotal(
                    weeks.sumOf { it.land[type]?.count ?: 0 },
                    weeks.sumOf { it.land[type]?.distanceMeters ?: 0.0 },
                    weeks.sumOf { it.land[type]?.distanceSamples ?: 0 },
                )
            } else emptyMap(),
        )
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.number(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
}

internal object UnitFormatter {
    fun swim(distanceMeters: Double, unit: String, showSecondary: Boolean = false): String =
        format(distanceMeters, unit, showSecondary)

    fun planned(distanceMeters: Double, activity: String, units: DisplayUnits): String {
        val displayUnit = when (activity) {
            "pool", "open_water" -> units.swimCourse
            "running", "running_treadmill" -> units.running
            "walking" -> units.walking
            "cycling" -> units.cycling
            "hiking" -> units.hiking
            "indoor_rowing" -> units.indoorRowing
            else -> "m"
        }
        return format(distanceMeters, displayUnit, units.showSecondary)
    }

    fun workoutDistance(workout: DashboardWorkout, units: DisplayUnits): String? {
        val meters = workout.distanceMeters ?: return null
        val displayUnit = when (workout.type) {
            "pool", "open_water" -> units.swimCourse
            "running", "running_treadmill" -> units.running
            "walking" -> units.walking
            "cycling" -> units.cycling
            "hiking" -> units.hiking
            "indoor_rowing" -> units.indoorRowing
            else -> "m"
        }
        return format(meters, displayUnit, units.showSecondary)
    }

    fun workoutUnit(workoutType: String?, units: DisplayUnits): String = when (workoutType) {
        "pool", "open_water" -> units.swimCourse
        "running", "running_treadmill" -> units.running
        "walking" -> units.walking
        "cycling" -> units.cycling
        "hiking" -> units.hiking
        "indoor_rowing" -> units.indoorRowing
        else -> "m"
    }

    fun distanceToMeters(distance: Double, unit: String): Double = when (unit) {
        "yd" -> distance * 0.9144
        "mi" -> distance * 1609.344
        "km" -> distance * 1000.0
        else -> distance
    }

    fun distanceFromMeters(meters: Double, unit: String): Double = when (unit) {
        "yd" -> meters / 0.9144
        "mi" -> meters / 1609.344
        "km" -> meters / 1000.0
        else -> meters
    }

    private fun format(meters: Double, unit: String, showSecondary: Boolean): String {
        val primary = convert(meters, unit).toInt().toString() + " " + label(unit)
        if (!showSecondary) return primary
        val secondary = when (unit) {
            "m" -> "yd"
            "yd" -> "m"
            "km" -> "mi"
            "mi" -> "km"
            else -> return primary
        }
        return "$primary (${convert(meters, secondary).toInt()} ${label(secondary)})"
    }

    private fun convert(meters: Double, unit: String): Double = when (unit) {
        "yd" -> meters / 0.9144
        "mi" -> meters / 1609.344
        "km" -> meters / 1000.0
        else -> meters
    }

    private fun label(unit: String): String = when (unit) {
        "yd" -> "yds"
        else -> unit
    }
}
