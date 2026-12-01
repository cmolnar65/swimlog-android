package com.cmolnar65.swimlog.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
}
