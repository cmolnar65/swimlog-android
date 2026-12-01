package com.cmolnar65.swimlog.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Test

class WorkoutUploadAccountBindingTest {
    @Test fun sameSiteAndOwnerKeepQueuedFilesBoundAcrossTokenRotation() {
        val first = WorkoutUploadAccountBinding.key("https://swim.example.org/", "123")
        val second = WorkoutUploadAccountBinding.key("https://swim.example.org", "123")

        assertEquals(first, second)
        assertEquals(64, first.length)
    }

    @Test fun siteOrOwnerChangesProduceDifferentQueuePartitions() {
        val binding = WorkoutUploadAccountBinding.key("https://swim.example.org", "123")

        assertNotEquals(binding, WorkoutUploadAccountBinding.key("https://other.example.org", "123"))
        assertNotEquals(binding, WorkoutUploadAccountBinding.key("https://swim.example.org", "456"))
        assertFalse(binding.contains("123"))
    }

    @Test fun existingAppTokenCanMigrateToAnAccountBindingWithoutReauthorization() {
        val token = "slapi_123_${"A".repeat(43)}"
        val expected = WorkoutUploadAccountBinding.key("https://swim.example.org", "123")
        val replacementToken = "slapi_456_${"B".repeat(43)}"
        val replacementBinding = WorkoutUploadAccountBinding.key("https://other.example.org", "456")

        assertEquals(expected, WorkoutUploadAccountBinding.resolve(null, "https://swim.example.org", token))
        assertEquals(replacementBinding, WorkoutUploadAccountBinding.resolve(expected, "https://other.example.org", replacementToken))
        assertEquals(expected, WorkoutUploadAccountBinding.resolve(expected, null, null))
        assertNull(WorkoutUploadAccountBinding.resolve(null, "https://swim.example.org", "legacy-token"))
    }
}
