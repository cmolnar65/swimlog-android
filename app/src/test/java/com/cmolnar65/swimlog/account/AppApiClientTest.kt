package com.cmolnar65.swimlog.account

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
