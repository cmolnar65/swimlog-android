package com.cmolnar65.swimlog.cache

import com.cmolnar65.swimlog.account.CalendarEvent
import com.cmolnar65.swimlog.account.CalendarPlan
import com.cmolnar65.swimlog.account.CalendarDateRange
import com.cmolnar65.swimlog.account.CalendarData
import com.cmolnar65.swimlog.account.DashboardData
import com.cmolnar65.swimlog.account.DashboardWorkout
import com.cmolnar65.swimlog.account.DisplayUnits
import com.cmolnar65.swimlog.account.PlannedWorkoutSummary
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenCacheCodecTest {
    @Test fun dashboardSnapshotRoundTripsOnlyScreenFields() {
        val zone = ZoneId.of("America/Denver")
        val workout = DashboardWorkout(
            17L, "pool", ZonedDateTime.parse("2026-11-30T07:15:00-07:00[America/Denver]"),
            1828.8, 2000.0, "yd", "yd", 1_800_000L,
            "North Pool", "garmin", 1_700_000L, "freestyle", 132.0, 154.0, 28.0, 34.0,
        )
        val original = DashboardData(
            "Swimmer",
            zone,
            DisplayUnits(swimCourse = "yd", running = "km", showSecondary = true),
            listOf(workout),
            PlannedWorkoutSummary(LocalDate.parse("2026-12-02"), "Technique", "pool", 1500.0),
        )
        val snapshot = ScreenCacheCodec.dashboardSnapshot(original, "monday", landActivitiesAvailable = true)

        val decoded = ScreenCacheCodec.decodeDashboard(ScreenCacheCodec.encodeDashboard(snapshot))

        assertEquals(original, ScreenCacheCodec.dashboardData(decoded))
        assertEquals("monday", decoded.firstDayOfWeek)
        assertTrue(decoded.landActivitiesAvailable)
    }

    @Test fun calendarSnapshotRoundTripsWorkoutsPlansAndEvents() {
        val original = CalendarData(
            workouts = listOf(
                DashboardWorkout(4L, "open_water", ZonedDateTime.parse("2026-11-22T08:10:00-07:00[America/Denver]"), null, null, null, null, null),
            ),
            plans = listOf(CalendarPlan(
                8L, LocalDate.parse("2026-11-23"), "06:00", "Intervals", "pool", 2000.0, "planned",
                1_800_000L, 25.0, "m", "FR", "6 x 200 freestyle", 19L,
            )),
            events = listOf(CalendarEvent(9L, LocalDate.parse("2026-11-24"), "09:00", "Masters meet", "Aquatic center")),
        )

        val decoded = ScreenCacheCodec.decodeCalendar(ScreenCacheCodec.encodeCalendar(ScreenCacheCodec.calendarSnapshot(original)))

        assertEquals(original, ScreenCacheCodec.calendarData(decoded))
    }

    @Test fun legacyCalendarPlanCacheDefaultsNewDetailFields() {
        val legacy = """{"id":8,"date":"2026-11-23","startTime":"06:00","title":"Intervals","type":"pool","distanceMeters":2000.0,"status":"planned"}"""
        val decoded = kotlinx.serialization.json.Json.decodeFromString<CachedCalendarPlan>(legacy).toPlan()
        assertEquals(8L, decoded.id)
        assertEquals(null, decoded.instructions)
        assertEquals(null, decoded.durationMs)
    }

    @Test fun cacheFreshnessExpiresAtFiveMinutesAndCalendarRangesHaveDistinctKeys() {
        val savedAt = 10_000L
        assertTrue(CachePolicy.isFresh(savedAt, savedAt))
        assertTrue(CachePolicy.isFresh(savedAt, savedAt + CachePolicy.FRESH_FOR_MILLIS - 1))
        assertFalse(CachePolicy.isFresh(savedAt, savedAt + CachePolicy.FRESH_FOR_MILLIS))
        assertEquals(
            "account-a:calendar:2026-11-01:2026-12-12",
            CachePolicy.calendarKey("account-a", CalendarDateRange(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-12"))),
        )
        assertEquals("account-a:workouts:2026-11-01:2026-11-30:pool", CachePolicy.workoutsKey("account-a", LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"), "pool"))
        assertEquals("account-a:workouts:2026-11-01:2026-11-30:all", CachePolicy.workoutsKey("account-a", LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"), null))
        assertEquals("account-a:dashboard", CachePolicy.dashboardKey("account-a"))
        assertFalse(
            CachePolicy.calendarKey("account-a", CalendarDateRange(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-12"))) ==
                CachePolicy.calendarKey("account-b", CalendarDateRange(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-12"))),
        )
    }

    @Test fun workoutListSnapshotPreservesPagesAndOptionalScreenFields() {
        val rows = listOf(
            DashboardWorkout(
                17L, "pool", ZonedDateTime.parse("2026-11-30T07:15:00-07:00[America/Denver]"),
                1828.8, 2000.0, "yd", "yd", 1_800_000L, "North Pool", "garmin", 1_700_000L,
                "freestyle", 132.0, 154.0, 28.0, 34.0,
            ),
        )
        val snapshot = ScreenCacheCodec.workoutListSnapshot(rows, page = 2, pages = 5, total = 431)
        val decoded = ScreenCacheCodec.decodeWorkoutList(ScreenCacheCodec.encodeWorkoutList(snapshot))

        assertEquals(2, decoded.page)
        assertEquals(5, decoded.pages)
        assertEquals(431, decoded.total)
        assertEquals(rows, decoded.workouts.map { it.toWorkout() })
    }

    @Test fun cachedWorkoutDecoderAcceptsSummariesWrittenBeforeWorkoutDetailsFields() {
        val legacy = """{"id":4,"type":"open_water","start":"2026-11-22T08:10:00-07:00[America/Denver]","distanceMeters":null,"originalDistance":null,"originalUnit":null,"courseUnit":null,"elapsedMs":null}"""
        val decoded = kotlinx.serialization.json.Json.decodeFromString<CachedWorkout>(legacy).toWorkout()
        assertEquals(4L, decoded.id)
        assertEquals(null, decoded.location)
        assertEquals(null, decoded.averageHeartRate)
    }
}
