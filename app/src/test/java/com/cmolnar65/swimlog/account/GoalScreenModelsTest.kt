package com.cmolnar65.swimlog.account

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoalScreenModelsTest {
    @Test fun dashboardUsesNearestDeadlinesAndThenHighestProgress() {
        val goals = GoalScreenLogic.parse(
            """{"goals":[
              {"id":1,"goal_type":"period_distance","title":"Later","end_date":"2026-12-31","status":"active","progress_percent":90},
              {"id":2,"goal_type":"period_distance","title":"Near, low","end_date":"2026-12-10","status":"active","progress_percent":30},
              {"id":3,"goal_type":"period_distance","title":"Near, high","end_date":"2026-12-10","status":"active","progress_percent":80},
              {"id":4,"goal_type":"period_distance","title":"Done","end_date":"2026-11-30","completion_date":"2026-11-29","status":"achieved","progress_percent":100}
            ]}""",
        )

        assertEquals(listOf("Near, high", "Near, low", "Later", "Done"), GoalScreenLogic.featured(goals, LocalDate.parse("2026-12-01")).map { it.title })
    }

    @Test fun dashboardFallsBackToMostRecentlyCompletedGoalsWhenNothingIsUpcoming() {
        val goals = GoalScreenLogic.parse(
            """{"goals":[
              {"id":1,"goal_type":"period_distance","title":"Old","end_date":"2026-10-01","completion_date":"2026-09-20","status":"achieved"},
              {"id":2,"goal_type":"period_distance","title":"Recent","end_date":"2026-11-20","completion_date":"2026-11-18","status":"achieved"},
              {"id":3,"goal_type":"period_distance","title":"Missed","end_date":"2026-11-01","status":"missed"}
            ]}""",
        )

        assertEquals(listOf("Recent", "Old"), GoalScreenLogic.featured(goals, LocalDate.parse("2026-12-01")).map { it.title })
    }

    @Test fun createPayloadConvertsPaceAndDurationAndIncludesOnlyTypeFields() {
        val pace = GoalScreenLogic.createPayload(
            "single_performance",
            mapOf("course_unit" to "m", "target_distance_value" to "100", "target_pace" to "1:30.25", "end_date" to "2027-01-01"),
        )
        assertTrue(pace.contains("\"target_pace_ms\":\"90250\""))
        assertTrue(pace.contains("\"goal_type\":\"single_performance\""))

        val duration = GoalScreenLogic.createPayload(
            "period_duration",
            mapOf("target_duration" to "1:02:03", "start_date" to "2026-12-01", "end_date" to "2026-12-31"),
        )
        assertTrue(duration.contains("\"target_duration_ms\":\"3723000\""))
        assertEquals(90_250L, GoalScreenLogic.paceToMillis("1:30.25"))
        assertEquals(3_723_000L, GoalScreenLogic.durationToMillis("1:02:03"))
    }

    @Test fun rejectsMalformedGoalTimesInsteadOfSendingIncompleteRequests() {
        assertTrue(runCatching { GoalScreenLogic.paceToMillis("0:60") }.isFailure)
        assertTrue(runCatching { GoalScreenLogic.durationToMillis("0:00") }.isFailure)
        assertTrue(runCatching { GoalScreenLogic.createPayload("unknown", emptyMap()) }.isFailure)
    }

    @Test fun structuredPayloadBuilderSupportsEveryPluginGoalType() {
        val commonDates = mapOf("start_date" to "2026-12-01", "end_date" to "2026-12-31")
        val drafts = mapOf(
            "single_performance" to mapOf("course_unit" to "m", "target_distance_value" to "100", "target_pace" to "1:30", "end_date" to "2027-01-01"),
            "period_distance" to commonDates + mapOf("course_unit" to "yd", "target_distance" to "1000"),
            "single_workout_distance" to commonDates + mapOf("course_unit" to "m", "target_distance" to "1000"),
            "monthly_distance" to mapOf("course_unit" to "m", "target_distance" to "1000", "start_month" to "2026-12", "end_month" to "2027-01"),
            "weekly_frequency" to mapOf("frequency_per_week" to "3", "start_date" to "2026-11-30", "end_date" to "2026-12-06"),
            "pb_improvement" to mapOf("course_unit" to "m", "target_distance_value" to "100", "stroke" to "FR", "end_date" to "2027-01-01", "target_improvement_seconds" to "0.50"),
            "period_duration" to commonDates + mapOf("target_duration" to "1:00:00"),
            "single_duration" to commonDates + mapOf("target_duration" to "0:30:00"),
            "period_count" to commonDates + mapOf("target_count" to "12"),
            "single_workout_pb" to commonDates + mapOf("course_unit" to "yd", "target_distance" to "500"),
        )

        assertEquals(GoalScreenLogic.supportedTypes.toSet(), drafts.keys)
        drafts.forEach { (type, values) ->
            assertTrue("Missing goal type $type", GoalScreenLogic.createPayload(type, values).contains("\"goal_type\":\"$type\""))
        }
    }
}
