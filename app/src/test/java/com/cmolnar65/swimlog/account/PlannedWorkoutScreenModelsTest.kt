package com.cmolnar65.swimlog.account

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PlannedWorkoutScreenModelsTest {
    @Test fun parsesCompletionCandidatesInServerOrderWithOptionalMetrics() {
        val candidates = PlannedWorkoutScreenModels.parseMatchCandidates(
            """{"candidates":[
                {"id":42,"workout_start":"2026-12-03 06:15:00","workout_type":"pool","total_distance_m":1500,"active_time_ms":1800000},
                {"id":18,"workout_start":"2026-12-03 07:30:00","workout_type":"pool","total_distance_m":null,"active_time_ms":null}
            ]}""",
        )

        assertEquals(listOf(42L, 18L), candidates.map { it.id })
        assertEquals("2026-12-03 06:15:00", candidates.first().start)
        assertEquals(1_800_000L, candidates.first().activeTimeMs)
        assertNull(candidates.last().distanceMeters)
        assertNull(candidates.last().activeTimeMs)
        assertEquals(emptyList<PlanMatchCandidate>(), PlannedWorkoutScreenModels.parseMatchCandidates("""{"candidates":[]}"""))
    }

    @Test fun parsesOwnerPlanDetailIncludingPrivateNotesAndStatus() {
        val plan = PlannedWorkoutScreenModels.parse(
            """{"id":42,"planned_date":"2026-12-03","planned_start_time":"06:15:00","title":"Aerobic","workout_type":"pool","planned_distance_m":1828.8,"planned_duration_ms":2700000,"pool_length_m":22.86,"pool_course":"yd","primary_stroke":"FR","workout_instructions":"8 x 100","notes":"Bring paddles","status":"skipped","completed_workout_id":null}""",
        )

        assertEquals(42L, plan.id)
        assertEquals(LocalDate.parse("2026-12-03"), plan.date)
        assertEquals("06:15:00", plan.startTime)
        assertEquals(22.86, plan.poolLengthMeters!!, 0.0)
        assertEquals("Bring paddles", plan.notes)
        assertEquals("skipped", plan.status)
        assertNull(plan.completedWorkoutId)
    }

    @Test fun payloadConvertsYardsToCanonicalMetersAndClearsOpenWaterPoolFields() {
        val poolPayload = Json.parseToJsonElement(PlannedWorkoutScreenModels.payload(
            PlannedWorkoutDraft(
                LocalDate.parse("2026-12-03"), "06:15", "Aerobic", "pool", "100", "yd", "45:00",
                "25", "yd", "BR", "Main set", "Private note",
            ),
        )).jsonObject
        assertEquals(91.44, poolPayload.getValue("planned_distance_m").jsonPrimitive.content.toDouble(), 0.00001)
        assertEquals(22.86, poolPayload.getValue("pool_length_m").jsonPrimitive.content.toDouble(), 0.00001)
        assertEquals(2_700_000L, poolPayload.getValue("planned_duration_ms").jsonPrimitive.content.toLong())
        assertEquals("06:15:00", poolPayload.getValue("planned_start_time").jsonPrimitive.content)

        val openWaterPayload = Json.parseToJsonElement(PlannedWorkoutScreenModels.payload(
            PlannedWorkoutDraft(
                LocalDate.parse("2026-12-03"), null, "Lake swim", "open_water", "1500", "m", "", "25", "yd", "FR", "", "",
            ),
        )).jsonObject
        assertEquals("null", openWaterPayload.getValue("pool_length_m").toString())
        assertEquals("null", openWaterPayload.getValue("pool_course").toString())
        assertEquals("null", openWaterPayload.getValue("primary_stroke").toString())
    }

    @Test fun validatesRequiredTitleAndDurationFormat() {
        val base = PlannedWorkoutDraft(
            LocalDate.parse("2026-12-03"), null, "", "pool", "", "m", "", "", "m", "", "", "",
        )
        assertEquals("Enter a workout title.", assertThrows(IllegalArgumentException::class.java) {
            PlannedWorkoutScreenModels.payload(base)
        }.message)
        assertThrows(IllegalArgumentException::class.java) { PlannedWorkoutScreenModels.parseDurationMillis("1:75") }
        assertEquals(3_723_000L, PlannedWorkoutScreenModels.parseDurationMillis("1:02:03"))
        assertEquals("Cancelled", PlannedWorkoutScreenModels.statusLabel("cancelled"))
    }
}
