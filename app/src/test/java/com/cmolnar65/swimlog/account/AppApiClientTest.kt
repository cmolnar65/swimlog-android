package com.cmolnar65.swimlog.account

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppApiClientTest {
    @Test fun incrementalCodeExchangeSendsExistingAccountTokenAndKeepsIt() = runBlocking {
        val token = "slapi_123_${"A".repeat(43)}"
        val response = """{"access_token":"$token","token_type":"Bearer","scope":"read preferences:write health_connect:write"}"""
        val fake = RecordingConnection(URL("https://cmolnar.com/wp-json/swimlog/v1/app-api/token"), response)
        val client = AppApiClient { fake }

        val grant = client.exchange("https://cmolnar.com", "slapia_${"B".repeat(43)}_w_${"C".repeat(43)}", "D".repeat(43), token)

        assertEquals(token, grant.token)
        assertEquals("POST", fake.requestMethod)
        assertEquals("Bearer $token", fake.getRequestProperty("Authorization"))
        assertTrue(fake.body.toString(Charsets.UTF_8.name()).contains("\"client_id\":\"swimlog_android_api\""))
        assertTrue(fake.disconnected)
    }

    @Test fun displayPreferencePatchUsesWordPressMethodOverride() = runBlocking {
        val fake = RecordingConnection(URL("https://cmolnar.com/wp-json/swimlog/v1/me/preferences"), "{}")
        val client = AppApiClient { fake }

        client.patchPreferences("https://cmolnar.com", "slapi_token", "{\"units\":{\"swim_course\":\"yd\"}}")

        assertEquals("POST", fake.requestMethod)
        assertEquals("PATCH", fake.getRequestProperty("X-HTTP-Method-Override"))
    }

    @Test fun accountRequestsUseTheConfiguredWordPressSite() = runBlocking {
        var requestedUrl: URL? = null
        val fake = RecordingConnection(URL("https://swim.example.org/wp-json/swimlog/v1/me"), "{}")
        val client = AppApiClient { url -> requestedUrl = url; fake }

        client.get("https://swim.example.org/", "slapi_token", "me")

        assertEquals("https://swim.example.org/wp-json/swimlog/v1/me", requestedUrl.toString())
    }

    @Test fun workoutImportUsesOwnerTokenMultipartFileAndRecognizesZipDuplicate() = runBlocking {
        val token = "slapi_123_${"A".repeat(43)}"
        val fake = RecordingConnection(
            URL("https://swim.example.org/wp-json/swimlog/v1/workouts/import"),
            """{"status":"duplicate"}""",
        )
        val client = AppApiClient { fake }
        val result = client.uploadWorkoutFile(
            "https://swim.example.org/",
            token,
            "workouts.zip",
            6,
            ByteArrayInputStream("zip-v1".toByteArray(Charsets.UTF_8)),
        )

        val body = fake.body.toString(Charsets.ISO_8859_1.name())
        assertEquals(WorkoutFileUploadResult(WorkoutFileUploadStatus.DUPLICATE), result)
        assertEquals("POST", fake.requestMethod)
        assertEquals("Bearer $token", fake.getRequestProperty("Authorization"))
        assertTrue(fake.url.toString().endsWith("/workouts/import"))
        assertTrue(fake.getRequestProperty("Content-Type").startsWith("multipart/form-data; boundary="))
        assertTrue(body.contains("name=\"file\"; filename=\"workouts.zip\""))
        assertTrue(body.contains("zip-v1"))
        assertFalse(body.contains(token))
        assertTrue(fake.disconnected)
    }

    @Test fun workoutImportReturnsOwnerWorkoutIdWithoutReturningFilePayload() = runBlocking {
        val fake = RecordingConnection(
            URL("https://swim.example.org/wp-json/swimlog/v1/workouts/import"),
            """{"status":"imported","workout_id":321,"source":"fit"}""",
        )
        val result = AppApiClient { fake }.uploadWorkoutFile(
            "https://swim.example.org", "slapi_token", "session.fit", 3,
            ByteArrayInputStream("fit".toByteArray(Charsets.UTF_8)),
        )
        assertEquals(WorkoutFileUploadResult(WorkoutFileUploadStatus.IMPORTED, 321), result)
    }

    private class RecordingConnection(url: URL, private val response: String) : HttpURLConnection(url) {
        val body = ByteArrayOutputStream()
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = 200
        override fun getOutputStream(): ByteArrayOutputStream = body
        override fun getInputStream() = ByteArrayInputStream(response.toByteArray(Charsets.UTF_8))
    }
}
