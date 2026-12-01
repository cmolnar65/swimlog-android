package com.cmolnar65.swimlog.account

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualHealthScreenModelsTest {
    private val date = LocalDate.parse("2026-03-08")

    @Test fun weightRequestUsesEnteredLocalDateAndOffsetAndConfiguredUnit() {
        val request = ManualHealthScreenModels.requestJson(
            ManualHealthDraft("weight", date, LocalTime.of(9, 15), value = "150.5", unit = "lb"),
            ZoneId.of("America/Denver"),
        )
        assertTrue(request.contains("\"category\":\"weight\""))
        assertTrue(request.contains("\"observed_at\":\"2026-03-08T09:15:00-06:00\""))
        assertTrue(request.contains("\"value\":\"150.5\""))
        assertTrue(request.contains("\"unit\":\"lb\""))
    }

    @Test fun bloodPressureAndHeartRateUseExplicitCategoriesAndUnits() {
        val zone = ZoneId.of("UTC")
        val bp = ManualHealthScreenModels.requestJson(
            ManualHealthDraft("blood_pressure", date, LocalTime.NOON, systolic = "122", diastolic = "78"), zone,
        )
        val hr = ManualHealthScreenModels.requestJson(
            ManualHealthDraft("heart_rate", date, LocalTime.NOON, value = "71"), zone,
        )
        assertTrue(bp.contains("\"systolic\":\"122\""))
        assertTrue(bp.contains("\"diastolic\":\"78\""))
        assertTrue(hr.contains("\"value\":\"71\""))
        assertTrue(hr.contains("\"unit\":\"bpm\""))
    }

    @Test fun rejectsInvalidValuesAndNonexistentDaylightSavingTime() {
        assertFalse(runCatching {
            ManualHealthScreenModels.requestJson(ManualHealthDraft("blood_pressure", date, LocalTime.NOON, systolic = "80", diastolic = "120"), ZoneId.of("UTC"))
        }.isSuccess)
        assertFalse(runCatching {
            ManualHealthScreenModels.requestJson(ManualHealthDraft("weight", date, LocalTime.NOON, value = "0", unit = "lb"), ZoneId.of("UTC"))
        }.isSuccess)
        assertFalse(runCatching {
            ManualHealthScreenModels.requestJson(ManualHealthDraft("heart_rate", date, LocalTime.NOON, value = "256"), ZoneId.of("UTC"))
        }.isSuccess)
        assertFalse(runCatching {
            ManualHealthScreenModels.requestJson(ManualHealthDraft("weight", date, LocalTime.of(2, 30), value = "150", unit = "lb"), ZoneId.of("America/Denver"))
        }.isSuccess)
    }

    @Test fun parserOnlyReturnsManualReadingsAndSavedResponses() {
        val parsed = ManualHealthScreenModels.parseReadings(
            """{"days":[{"date":"2026-03-08","readings":[
                {"category":"blood_pressure","source":"Manual","source_local_time":"2026-03-08T09:15:00","values":{"systolic":{"value":"122","unit":"mmHg"},"diastolic":{"value":"78","unit":"mmHg"}}},
                {"category":"weight","source":"Garmin","values":{"weight":{"value":"68","unit":"kg"}}},
                {"category":"spo2","source":"Manual","values":{"spo2":{"value":"98","unit":"%"}}}
            ]}]}""",
        )
        assertNotNull(parsed)
        assertEquals(1, parsed!!.size)
        assertEquals("blood_pressure", parsed.single().category)
        assertEquals(122.0, parsed.single().values.getValue("systolic").value, 0.0)
        assertTrue(ManualHealthScreenModels.responseIsSaved("""{"status":"saved"}"""))
        assertTrue(ManualHealthScreenModels.responseIsSaved("""{"status":"already_saved"}"""))
        assertFalse(ManualHealthScreenModels.responseIsSaved("{}"))
    }
}
