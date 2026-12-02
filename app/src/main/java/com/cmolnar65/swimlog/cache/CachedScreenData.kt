package com.cmolnar65.swimlog.cache

import com.cmolnar65.swimlog.account.CalendarData
import com.cmolnar65.swimlog.account.CalendarGoalMarker
import com.cmolnar65.swimlog.account.CalendarPeriodSummary
import com.cmolnar65.swimlog.account.CalendarPlanComparison
import com.cmolnar65.swimlog.account.CalendarEvent
import com.cmolnar65.swimlog.account.CalendarPlan
import com.cmolnar65.swimlog.account.CalendarDateRange
import com.cmolnar65.swimlog.account.DashboardData
import com.cmolnar65.swimlog.account.DashboardWorkout
import com.cmolnar65.swimlog.account.DisplayUnits
import com.cmolnar65.swimlog.account.PlannedWorkoutSummary
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class DashboardSnapshot(
    val displayName: String,
    val zoneId: String,
    val units: CachedDisplayUnits,
    val workouts: List<CachedWorkout>,
    val planned: CachedPlannedWorkout?,
    val firstDayOfWeek: String,
    val landActivitiesAvailable: Boolean,
)

@Serializable
internal data class CachedDisplayUnits(
    val swimCourse: String,
    val running: String,
    val walking: String,
    val cycling: String,
    val hiking: String,
    val indoorRowing: String,
    val weight: String,
    val showSecondary: Boolean,
) {
    fun toDisplayUnits() = DisplayUnits(swimCourse, running, walking, cycling, hiking, indoorRowing, weight, showSecondary)

    companion object {
        fun from(value: DisplayUnits) = CachedDisplayUnits(
            value.swimCourse, value.running, value.walking, value.cycling, value.hiking,
            value.indoorRowing, value.weight, value.showSecondary,
        )
    }
}

@Serializable
internal data class CachedWorkout(
    val id: Long,
    val type: String,
    val start: String,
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
) {
    fun toWorkout() = DashboardWorkout(
        id, type, ZonedDateTime.parse(start), distanceMeters, originalDistance, originalUnit, courseUnit, elapsedMs,
        location, sourceType, movingMs, primaryStroke, averageHeartRate, maxHeartRate, averageCadence, maxCadence, poolLengthMeters,
    )

    companion object {
        fun from(value: DashboardWorkout) = CachedWorkout(
            value.id, value.type, value.start.toString(), value.distanceMeters, value.originalDistance,
            value.originalUnit, value.courseUnit, value.elapsedMs, value.location, value.sourceType, value.movingMs,
            value.primaryStroke, value.averageHeartRate, value.maxHeartRate, value.averageCadence, value.maxCadence, value.poolLengthMeters,
        )
    }
}

@Serializable
internal data class WorkoutListSnapshot(
    val workouts: List<CachedWorkout>,
    val page: Int,
    val pages: Int,
    val total: Int?,
)

@Serializable
internal data class CachedPlannedWorkout(
    val date: String,
    val title: String,
    val type: String,
    val distanceMeters: Double?,
) {
    fun toPlannedWorkout() = PlannedWorkoutSummary(LocalDate.parse(date), title, type, distanceMeters)

    companion object {
        fun from(value: PlannedWorkoutSummary) = CachedPlannedWorkout(
            value.date.toString(), value.title, value.type, value.distanceMeters,
        )
    }
}

@Serializable
internal data class CalendarSnapshot(
    val workouts: List<CachedWorkout>,
    val plans: List<CachedCalendarPlan>,
    val events: List<CachedCalendarEvent>,
    val goals: List<CalendarGoalMarker> = emptyList(),
    val weeks: List<CalendarPeriodSummary> = emptyList(),
    val monthTotals: CalendarPeriodSummary? = null,
    val includesLand: Boolean = false,
)

@Serializable
internal data class CachedCalendarPlan(
    val id: Long,
    val date: String,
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
) {
    fun toPlan() = CalendarPlan(
        id, LocalDate.parse(date), startTime, title, type, distanceMeters, status,
        durationMs, poolLengthMeters, poolCourse, primaryStroke, instructions, completedWorkoutId, comparison,
    )

    companion object {
        fun from(value: CalendarPlan) = CachedCalendarPlan(
            value.id, value.date.toString(), value.startTime, value.title, value.type, value.distanceMeters, value.status,
            value.durationMs, value.poolLengthMeters, value.poolCourse, value.primaryStroke, value.instructions, value.completedWorkoutId, value.comparison,
        )
    }
}

@Serializable
internal data class CachedCalendarEvent(
    val id: Long,
    val date: String,
    val startTime: String?,
    val title: String,
    val location: String?,
) {
    fun toEvent() = CalendarEvent(id, LocalDate.parse(date), startTime, title, location)

    companion object {
        fun from(value: CalendarEvent) = CachedCalendarEvent(
            value.id, value.date.toString(), value.startTime, value.title, value.location,
        )
    }
}

internal object ScreenCacheCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeDashboard(value: DashboardSnapshot): String = json.encodeToString(value)
    fun decodeDashboard(value: String): DashboardSnapshot = json.decodeFromString(value)
    fun encodeCalendar(value: CalendarSnapshot): String = json.encodeToString(value)
    fun decodeCalendar(value: String): CalendarSnapshot = json.decodeFromString(value)
    fun encodeWorkoutList(value: WorkoutListSnapshot): String = json.encodeToString(value)
    fun decodeWorkoutList(value: String): WorkoutListSnapshot = json.decodeFromString(value)

    fun dashboardData(value: DashboardSnapshot): DashboardData {
        val zone = ZoneId.of(value.zoneId)
        return DashboardData(
            value.displayName,
            zone,
            value.units.toDisplayUnits(),
            value.workouts.map(CachedWorkout::toWorkout),
            value.planned?.toPlannedWorkout(),
        )
    }

    fun calendarData(value: CalendarSnapshot): CalendarData = CalendarData(
        value.workouts.map(CachedWorkout::toWorkout),
        value.plans.map(CachedCalendarPlan::toPlan),
        value.events.map(CachedCalendarEvent::toEvent), value.goals, value.weeks, value.monthTotals, value.includesLand,
    )

    fun workoutListSnapshot(value: List<com.cmolnar65.swimlog.account.DashboardWorkout>, page: Int, pages: Int, total: Int?) =
        WorkoutListSnapshot(value.map(CachedWorkout::from), page, pages, total)

    fun dashboardSnapshot(
        value: DashboardData,
        firstDayOfWeek: String,
        landActivitiesAvailable: Boolean,
    ) = DashboardSnapshot(
        value.displayName,
        value.zone.id,
        CachedDisplayUnits.from(value.units),
        value.workouts.map(CachedWorkout::from),
        value.planned?.let(CachedPlannedWorkout::from),
        firstDayOfWeek,
        landActivitiesAvailable,
    )

    fun calendarSnapshot(value: CalendarData) = CalendarSnapshot(
        value.workouts.map(CachedWorkout::from),
        value.plans.map(CachedCalendarPlan::from),
        value.events.map(CachedCalendarEvent::from), value.goals, value.weeks, value.monthTotals, value.includesLand,
    )
}

internal object CachePolicy {
    const val FRESH_FOR_MILLIS = 5 * 60 * 1000L

    fun isFresh(savedAtMillis: Long, nowMillis: Long): Boolean =
        savedAtMillis > 0 && nowMillis >= savedAtMillis && nowMillis - savedAtMillis < FRESH_FOR_MILLIS

    fun dashboardKey(partition: String): String = "$partition:dashboard"

    fun calendarKey(partition: String, range: CalendarDateRange): String =
        "$partition:calendar:${range.start}:${range.endInclusive}"

    fun workoutsKey(partition: String, start: LocalDate, end: LocalDate, type: String?): String =
        "$partition:workouts:$start:$end:${type ?: "all"}"
}
