package com.cmolnar65.swimlog.account

import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppApiAuthorizationProtocolTest {
    @Test fun initialAccountAuthorizationDoesNotRequestHealthConnectScope() {
        val request = AppApiAuthorizationProtocol.createRequest("https://cmolnar.com")
        val url = URL(request.url)
        assertEquals("cmolnar.com", url.host)
        assertTrue(url.query.contains("page=swimlog-app-api-authorize"))
        assertTrue(url.query.contains("client_id=swimlog_android_api"))
        assertTrue(url.query.contains("code_challenge_method=S256"))
        assertFalse(url.query.contains("health_connect%3Awrite"))
        assertFalse(request.url.contains(request.pending.verifier))
    }

    @Test fun authorizationCanTargetAnotherConfiguredWordPressSite() {
        val request = AppApiAuthorizationProtocol.createRequest("https://swim.example.org/")
        assertEquals("swim.example.org", URL(request.url).host)
        assertFalse(runCatching { AppApiAuthorizationProtocol.createRequest("http://swim.example.org") }.isSuccess)
    }

    @Test fun incrementalAuthorizationRequestsOnlyHealthConnectAndReturnsSameAccount() {
        val request = AppApiAuthorizationProtocol.createRequest("https://cmolnar.com", incrementalHealthConnect = true)
        assertTrue(request.url.contains("scope=health_connect%3Awrite"))
        val code = "slapia_${"B".repeat(43)}_w_${"C".repeat(43)}"
        assertEquals(
            AppAuthorizationCallback.Code(code),
            AppApiAuthorizationProtocol.parseCallback("com.cmolnar65.swimlog:/oauth2redirect?code=$code&state=${request.pending.state}", request.pending.state),
        )
        assertEquals(
            AppAuthorizationCallback.Invalid,
            AppApiAuthorizationProtocol.parseCallback("com.cmolnar65.swimlog:/oauth2redirect?code=$code&state=${"D".repeat(43)}", request.pending.state),
        )
    }

    @Test fun incrementalAuthorizationCanRequestManualHealthWriteAndAcceptItsCallback() {
        val request = AppApiAuthorizationProtocol.createRequestForScope("https://cmolnar.com", "health:write")
        assertTrue(request.url.contains("scope=health%3Awrite"))
        val code = "slapia_${"B".repeat(43)}_m_${"C".repeat(43)}"
        assertEquals(
            AppAuthorizationCallback.Code(code),
            AppApiAuthorizationProtocol.parseCallback("com.cmolnar65.swimlog:/oauth2redirect?code=$code&state=${request.pending.state}", request.pending.state),
        )
        assertFalse(runCatching { AppApiAuthorizationProtocol.createRequestForScope("https://cmolnar.com", "health:read") }.isSuccess)
    }

    @Test fun accountTokenMustContainReadAndPreferencesScopes() {
        val token = "slapi_42_${"Z".repeat(43)}"
        val baseGrant = AppApiAuthorizationProtocol.parseTokenResponse(
            """{"access_token":"$token","token_type":"Bearer","scope":"read preferences:write workouts:write"}""",
        )
        assertEquals(token, baseGrant.token)
        assertFalse("health_connect:write" in baseGrant.scopes)
        val incrementalGrant = AppApiAuthorizationProtocol.parseTokenResponse(
            """{"access_token":"$token","token_type":"Bearer","scope":"read preferences:write workouts:write health_connect:write"}""",
        )
        assertTrue("health_connect:write" in incrementalGrant.scopes)
        assertFalse(runCatching {
            AppApiAuthorizationProtocol.parseTokenResponse(
                """{"access_token":"$token","token_type":"Bearer","scope":"read"}""",
            )
        }.isSuccess)
    }
}
