package com.cmolnar65.swimlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncHealthScreenModelsTest {
    @Test fun parsesServerProviderStatusAndAggregateCounts() {
        val report = SyncHealthParser.parse(
            """{"providers":[
              {"name":"Health Connect","enabled":true,"status":"attention",
                "last_attempt":1790000000,"last_success":1789990000,
                "counts":{"workouts":3,"measurements":1,"added":2,"rejected":1,"private_measurement_value":7},
                "details":"must not be displayed"},
              {"name":"Garmin activities","enabled":false,"status":"disabled","counts":{}}
            ]}""",
        )!!

        assertEquals(2, report.providers.size)
        val healthConnect = report.providers.first()
        assertEquals("Health Connect", healthConnect.name)
        assertTrue(healthConnect.enabled)
        assertEquals(SyncProviderStatus.ATTENTION, healthConnect.status)
        assertEquals(1790000000L, healthConnect.lastAttemptSeconds)
        assertEquals(1789990000L, healthConnect.lastSuccessSeconds)
        assertEquals(3L, healthConnect.counts["workouts"])
        assertEquals(1L, healthConnect.counts["rejected"])
        assertFalse(healthConnect.counts.containsKey("private_measurement_value"))
        assertEquals(SyncProviderStatus.DISABLED, report.providers.last().status)
        assertFalse(report.providers.last().enabled)
    }

    @Test fun parsesWrappedResponsesAndKeepsUnknownStatesUnavailable() {
        val report = SyncHealthParser.parse(
            """{"data":{"providers":[{"name":"Future source","enabled":true,"status":"new-state",
              "last_completed_scan":1790000100,"last_partial_scan":1789990000,"next_scheduled":1790000200}]}}""",
        )!!

        val provider = report.providers.single()
        assertEquals(SyncProviderStatus.UNKNOWN, provider.status)
        assertEquals(1790000100L, provider.lastCompletedScanSeconds)
        assertEquals(1789990000L, provider.lastPartialScanSeconds)
        assertEquals(1790000200L, provider.nextScheduledSeconds)
    }

    @Test fun knownStatusesHaveExplicitLabels() {
        assertEquals("Disabled", SyncProviderStatus.fromApi("disabled").label)
        assertEquals("Not yet recorded", SyncProviderStatus.fromApi("never_run").label)
        assertEquals("In progress", SyncProviderStatus.fromApi("running").label)
        assertEquals("Needs attention", SyncProviderStatus.fromApi("attention").label)
        assertEquals("Last success is old", SyncProviderStatus.fromApi("stale").label)
        assertEquals("Last sync succeeded", SyncProviderStatus.fromApi("healthy").label)
    }

    @Test fun invalidResponsesDoNotInventHealthyStatus() {
        assertNull(SyncHealthParser.parse("not-json"))
        assertNull(SyncHealthParser.parse("""{"providers":"unknown"}"""))
        assertEquals(SyncProviderStatus.UNKNOWN, SyncProviderStatus.fromApi(null))
        assertEquals("Status unavailable", SyncProviderStatus.UNKNOWN.label)
    }
}
