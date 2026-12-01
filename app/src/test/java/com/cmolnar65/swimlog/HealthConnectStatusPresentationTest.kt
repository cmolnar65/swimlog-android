package com.cmolnar65.swimlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthConnectStatusPresentationTest {
    @Test fun enabledStatusIncludesTheLastSyncSummary() {
        val status = HealthConnectStatusPresentation.from(true, "Sync complete • 2026-11-30T18:00:00Z")

        assertEquals("Sync is enabled", status.title)
        assertEquals("Selected Health Connect records can be sent to your private Swim Log account.", status.description)
        assertEquals("Sync complete • 2026-11-30T18:00:00Z", status.lastSyncSummary)
    }

    @Test fun disabledStatusDoesNotInventALastSyncSummary() {
        val status = HealthConnectStatusPresentation.from(false, null)

        assertEquals("Sync is off", status.title)
        assertEquals("Health Connect sync is off. You can enable it below whenever you are ready.", status.description)
        assertNull(status.lastSyncSummary)
    }

    @Test fun blankLastSyncSummaryIsOmitted() {
        assertNull(HealthConnectStatusPresentation.from(false, " ").lastSyncSummary)
    }
}
