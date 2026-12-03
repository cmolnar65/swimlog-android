package com.cmolnar65.swimlog

import org.junit.Assert.assertTrue
import org.junit.Test

class HealthPrivacyActivityTest {
    @Test
    fun disclosureExplainsScopeDestinationAndPrivacyLimits() {
        val disclosure = HealthPrivacyActivity.HEALTH_DATA_DISCLOSURE

        assertTrue(disclosure.contains("exercise sessions"))
        assertTrue(disclosure.contains("blood pressure"))
        assertTrue(disclosure.contains("speed, active and total calories"))
        assertTrue(disclosure.contains("walking/running step cadence"))
        assertTrue(disclosure.contains("cycling cadence and power"))
        assertTrue(disclosure.contains("laps and segments"))
        assertTrue(disclosure.contains("requested separately for each workout"))
        assertTrue(disclosure.contains("HTTPS Swim Log account"))
        assertTrue(disclosure.contains("stored encrypted"))
        assertTrue(disclosure.contains("enable workout export"))
        assertTrue(disclosure.contains("skips workouts whose source is Health Connect"))
        assertTrue(disclosure.contains("older workouts only for the date range you select"))
        assertTrue(disclosure.contains("privately for the account"))
        assertTrue(disclosure.contains("never collects your WordPress password"))
    }
}
