package com.cmolnar65.swimlog.upload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutFilePolicyTest {
    @Test fun supportsEveryImporterExtensionIncludingZipArchives() {
        listOf("session.fit", "activity.CSV", "route.gpx", "workout.tcx", "bundle.zip", "archive.gz")
            .forEach { assertTrue("Expected $it to be supported", WorkoutFilePolicy.isSupported(it)) }
        assertFalse(WorkoutFilePolicy.isSupported("notes.txt"))
    }

    @Test fun stripsPathsAndControlCharactersFromDisplayedAndMultipartNames() {
        assertEquals("workout.zip_", WorkoutFilePolicy.safeDisplayName("../private/workout.zip\n"))
        assertEquals("a_b.zip", WorkoutFilePolicy.multipartFileName("a\nb.zip"))
    }

    @Test fun enforcesTenMebibyteImporterLimit() {
        assertEquals(10L * 1024L * 1024L, WorkoutFilePolicy.MAX_FILE_BYTES)
    }
}
