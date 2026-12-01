package com.cmolnar65.swimlog.account

import java.time.LocalDate
import java.time.ZoneId
import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardModelsTest {
    @Test fun calendarMonthUsesSixRowsAndConfiguredWeekStart() {
        assertEquals(
            com.cmolnar65.swimlog.account.CalendarDateRange(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-12")),
            CalendarDateRanges.visible(LocalDate.parse("2026-11-22"), monthMode = true, firstDay = DayOfWeek.SUNDAY),
        )
        assertEquals(
            com.cmolnar65.swimlog.account.CalendarDateRange(LocalDate.parse("2026-10-26"), LocalDate.parse("2026-12-06")),
            CalendarDateRanges.visible(LocalDate.parse("2026-11-22"), monthMode = true, firstDay = DayOfWeek.MONDAY),
        )
    }

    @Test fun calendarWeekRangeUsesConfiguredStartDay() {
        assertEquals(
            com.cmolnar65.swimlog.account.CalendarDateRange(LocalDate.parse("2026-11-29"), LocalDate.parse("2026-12-05")),
            CalendarDateRanges.visible(LocalDate.parse("2026-11-30"), monthMode = false, firstDay = DayOfWeek.SUNDAY),
        )
    }

    @Test fun parsesCalendarWorkoutsPlansAndEventsForSelectedDates() {
        val data = CalendarResponseParser.parse(
            """{"range":{"start":"2026-11-01","end":"2026-12-12","first_day":"sunday"},
              "workouts":[{"id":7,"workout_type":"pool","workout_start":"2026-11-22 08:10:00","total_distance_m":2194}],
              "planned_workouts":[
                {"id":10,"planned_date":"2026-11-22","planned_start_time":"06:00","title":"Technique + aerobic","workout_type":"pool","planned_distance_m":2000,"planned_duration_ms":3600000,"pool_length_m":22.86,"pool_course":"yd","primary_stroke":"BR","workout_instructions":"Warm up, then swim.","status":"planned"},
                {"id":11,"planned_date":"2026-11-22","title":"Cancelled","workout_type":"pool","status":"cancelled"}],
              "events":[{"id":13,"event_date":"2026-11-22","event_time":"09:00:00","event_name":"Masters meet","location":"Aquatic center"}]}""",
            ZoneId.of("America/Denver"),
        )

        assertEquals(listOf(7L), data.workouts.map { it.id })
        assertEquals(2, data.plans.size)
        val plan = data.plans.first()
        assertEquals("Technique + aerobic", plan.title)
        assertEquals("06:00", plan.startTime)
        assertEquals(3_600_000L, plan.durationMs)
        assertEquals(22.86, plan.poolLengthMeters!!, 0.0)
        assertEquals("yd", plan.poolCourse)
        assertEquals("Warm up, then swim.", plan.instructions)
        assertEquals("cancelled", data.plans.last().status)
        assertEquals("Masters meet", data.events.single().title)
        assertEquals("Aquatic center", data.events.single().location)
    }

    @Test fun parsesAccountTimezoneAndDisplayUnits() {
        val (name, zoneAndUnits) = DashboardResponseParser.parseMe(
            """{"user":{"display_name":"Swimmer"},"timezone":"America/Denver","preferences":{"units":{"swim_course":"yd","running":"km","weight":"kg","show_secondary":true}}}""",
        )
        assertEquals("Swimmer", name)
        assertEquals(ZoneId.of("America/Denver"), zoneAndUnits.first)
        assertEquals("yd", zoneAndUnits.second.swimCourse)
        assertEquals("km", zoneAndUnits.second.running)
        assertEquals("kg", zoneAndUnits.second.weight)
        assertEquals(true, zoneAndUnits.second.showSecondary)
    }

    @Test fun weekAndMonthSummariesIncludeSwimDistanceAndCountAllWorkouts() {
        val zone = ZoneId.of("America/Denver")
        val workouts = DashboardResponseParser.parseWorkouts(
            """{"workouts":[
              {"id":1,"workout_type":"pool","workout_start":"2026-11-30 07:00:00","total_distance_m":1000,"original_distance":1000,"original_distance_unit":"m"},
              {"id":2,"workout_type":"open_water","workout_start":"2026-11-24 07:00:00","total_distance_m":1500,"original_distance":1500,"original_distance_unit":"m"},
              {"id":3,"workout_type":"running","workout_start":"2026-11-29 07:00:00","total_distance_m":5000}
            ],"pages":1}""",
            zone,
        )
        val data = DashboardData("Swimmer", zone, DisplayUnits(), workouts, null)
        assertEquals(DashboardSummary(1000.0, 2), data.summary(LocalDate.parse("2026-11-29"), LocalDate.parse("2026-12-01")))
        assertEquals(DashboardSummary(2500.0, 3), data.summary(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-01")))
        val yards = data.copy(units = DisplayUnits(swimCourse = "yd"))
        assertEquals(DashboardSummary(0.0, 3), yards.summary(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-01")))
    }

    @Test fun swimOnlyRecentWorkoutsFilterBeforeApplyingFiveWorkoutLimit() {
        val zone = ZoneId.of("UTC")
        val workouts = DashboardResponseParser.parseWorkouts(
            """{"workouts":[
              {"id":1,"workout_type":"pool","workout_start":"2026-11-30 07:00:00"},
              {"id":2,"workout_type":"running","workout_start":"2026-11-29 07:00:00"},
              {"id":3,"workout_type":"open_water","workout_start":"2026-11-28 07:00:00"},
              {"id":4,"workout_type":"cycling","workout_start":"2026-11-27 07:00:00"},
              {"id":5,"workout_type":"hiking","workout_start":"2026-11-26 07:00:00"},
              {"id":6,"workout_type":"pool","workout_start":"2026-11-25 07:00:00"}
            ],"pages":1}""",
            zone,
        )
        val data = DashboardData("Swimmer", zone, DisplayUnits(), workouts, null)

        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), data.recentWorkouts(swimOnly = false).map { it.id })
        assertEquals(listOf(1L, 3L, 6L), data.recentWorkouts(swimOnly = true).map { it.id })
    }

    @Test fun plannedCardSelectsNextIncompleteWorkoutAndHandlesEmptyResponse() {
        val planned = DashboardResponseParser.parsePlanned(
            """{"planned_workouts":[
              {"planned_date":"2026-12-03","title":"Later","workout_type":"pool","status":"planned","planned_distance_m":2000},
              {"planned_date":"2026-12-01","title":"Done","workout_type":"pool","status":"completed","planned_distance_m":1000},
              {"planned_date":"2026-12-01","title":"Skipped","workout_type":"pool","status":"skipped","planned_distance_m":1500},
              {"planned_date":"2026-12-02","title":"Next up","workout_type":"running","status":"planned","planned_distance_m":5000}
            ]}""",
        )
        assertEquals("Next up", planned?.title)
        assertEquals(LocalDate.parse("2026-12-02"), planned?.date)
        assertNull(DashboardResponseParser.parsePlanned("""{"planned_workouts":[]}"""))
    }

    @Test fun distanceFormattingUsesConfiguredUnits() {
        assertEquals("1093 yds", UnitFormatter.swim(1000.0, "yd"))
        assertEquals("1000 m", UnitFormatter.swim(1000.0, "m"))
        assertEquals("1000 m (1093 yds)", UnitFormatter.swim(1000.0, "m", showSecondary = true))
    }

    @Test fun workoutFiltersCombineTypeInclusiveDatesLocationAndDistance() {
        val zone = ZoneId.of("UTC")
        val rows = DashboardResponseParser.parseWorkouts(
            """{"workouts":[
              {"id":1,"workout_type":"pool","workout_start":"2026-11-30 07:00:00","total_distance_m":1000,"location":"North Pool"},
              {"id":2,"workout_type":"pool","workout_start":"2026-11-29 07:00:00","total_distance_m":2000,"location":"South Pool"},
              {"id":3,"workout_type":"running","workout_start":"2026-11-30 08:00:00","total_distance_m":5000,"location":"Trailhead"},
              {"id":4,"workout_type":"pool","workout_start":"2026-11-28 07:00:00","total_distance_m":1500,"location":"North Pool"}
            ]}""",
            zone,
        )
        val filters = WorkoutFilters(
            workoutType = "pool",
            startDate = LocalDate.parse("2026-11-29"),
            endDate = LocalDate.parse("2026-11-30"),
            locationQuery = "north",
            minimumDistanceMeters = 900.0,
            maximumDistanceMeters = 1100.0,
        )

        assertEquals(listOf(1L), WorkoutScreenLogic.filter(rows, filters).map { it.id })
    }

    @Test fun workoutPageParserReadsPaginationMetadata() {
        val page = WorkoutScreenLogic.parsePage(
            """{"page":2,"pages":4,"total":321,"workouts":[{"id":12,"workout_type":"running","workout_start":"2026-11-30 08:00:00"}]}""",
            ZoneId.of("UTC"),
        )
        assertEquals(2, page.page)
        assertEquals(4, page.pages)
        assertEquals(321, page.total)
        assertEquals(listOf(12L), page.workouts.map { it.id })
    }

    @Test fun workoutFilterDefaultsAndDistanceBoundsUseInclusiveThirtyDaySpan() {
        val today = LocalDate.parse("2026-11-30")
        val filters = WorkoutFilters.default(today)
        assertEquals(LocalDate.parse("2026-11-01"), filters.startDate)
        assertEquals(today, filters.endDate)
        assertEquals(0, filters.activeCount(today))
        assertEquals(914.4, UnitFormatter.distanceToMeters(1000.0, "yd"), 0.001)
        assertEquals(1000.0, UnitFormatter.distanceFromMeters(914.4, "yd"), 0.001)
    }

    @Test fun detailParserSeparatesCompactIntervalsFromVisualPerformances() {
        val sections = WorkoutDetailParser.parse(
            """{"data":{"workout":{"workout_type":"pool","location":"North Pool","elapsed_time_ms":125000,"average_heart_rate":132,"owner_id":77},"laps":[{"sequence_no":1,"start_offset_ms":0,"distance_m":100,"elapsed_time_ms":61000}],"performances":[{"course_unit":"m","stroke":"freestyle","distance_value":100,"duration_ms":55000,"is_personal_best":true}]}}""",
        )
        assertEquals(listOf("Performance", "Intervals & lengths"), sections.map { it.title })
        assertTrue(sections.all { it.rows.none { row -> "Owner" in row || "Location" in row || "Duration" in row } })
        val performance = sections.single { it.title == "Performance" }
        assertTrue(performance.tiles.isEmpty())
        assertEquals("100 m", performance.performances.single().distanceLabel)
        assertEquals("Freestyle", performance.performances.single().stroke)
        assertEquals("0:55", performance.performances.single().durationLabel)
        assertTrue(performance.performances.single().isPersonalBest)
        val intervals = sections.single { it.title == "Intervals & lengths" }
        assertEquals("Interval 1", intervals.tiles.single().title)
        assertEquals("100 m · 1:01", intervals.tiles.single().summary)
    }
}
