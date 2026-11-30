package com.cmolnar65.swimlog.account

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal data class AppAuthorizationAttempt(val state: String, val verifier: String)
internal data class AppAuthorizationRequest(val pending: AppAuthorizationAttempt, val url: String)
internal sealed class AppAuthorizationCallback {
    data class Code(val value: String) : AppAuthorizationCallback()
    object Cancelled : AppAuthorizationCallback()
    object Invalid : AppAuthorizationCallback()
}
internal data class AppTokenGrant(val token: String, val scopes: Set<String>)

internal object AppApiAuthorizationProtocol {
    const val CLIENT_ID = "swimlog_android_api"
    const val REDIRECT_URI = "com.cmolnar65.swimlog:/oauth2redirect"
    private const val CODE_PATTERN = "slapia_[A-Za-z0-9_-]{43}_(?:-|h|l|hl|w)_[A-Za-z0-9_-]{43}"
    private const val TOKEN_PATTERN = "slapi_[0-9]{1,20}_[A-Za-z0-9_-]{43}"

    fun createRequest(site: String, incrementalHealthConnect: Boolean = false, random: SecureRandom = SecureRandom()): AppAuthorizationRequest {
        require(site == "https://cmolnar.com") { "Use the official https://cmolnar.com site" }
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val state = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        )
        val parameters = linkedMapOf(
            "page" to "swimlog-app-api-authorize",
            "response_type" to "code",
            "client_id" to CLIENT_ID,
            "redirect_uri" to REDIRECT_URI,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
            "state" to state,
        )
        if (incrementalHealthConnect) parameters["scope"] = "health_connect:write"
        val query = parameters.entries.joinToString("&") { (k, v) -> "${encode(k)}=${encode(v)}" }
        return AppAuthorizationRequest(AppAuthorizationAttempt(state, verifier), "$site/wp-admin/admin.php?$query")
    }

    fun parseCallback(rawUri: String, expectedState: String): AppAuthorizationCallback {
        val uri = runCatching { java.net.URI(rawUri) }.getOrNull() ?: return AppAuthorizationCallback.Invalid
        if (!uri.scheme.equals("com.cmolnar65.swimlog", true) || uri.rawAuthority != null ||
            uri.path != "/oauth2redirect" || uri.rawFragment != null
        ) return AppAuthorizationCallback.Invalid
        val values = linkedMapOf<String, String>()
        val query = uri.rawQuery ?: return AppAuthorizationCallback.Invalid
        for (part in query.split('&')) {
            val at = part.indexOf('=')
            if (at <= 0) return AppAuthorizationCallback.Invalid
            val key = runCatching { java.net.URLDecoder.decode(part.substring(0, at), "UTF-8") }.getOrNull() ?: return AppAuthorizationCallback.Invalid
            val value = runCatching { java.net.URLDecoder.decode(part.substring(at + 1), "UTF-8") }.getOrNull() ?: return AppAuthorizationCallback.Invalid
            if (values.put(key, value) != null) return AppAuthorizationCallback.Invalid
        }
        if (values["state"] != expectedState || values.keys != setOf("state", if ("code" in values) "code" else "error")) return AppAuthorizationCallback.Invalid
        val code = values["code"]
        if (code != null && Regex("^$CODE_PATTERN$").matches(code)) return AppAuthorizationCallback.Code(code)
        if (code == null && !values["error"].isNullOrBlank()) return AppAuthorizationCallback.Cancelled
        return AppAuthorizationCallback.Invalid
    }

    internal fun tokenRequest(code: String, verifier: String): String = JSON.encodeToString(
        TokenRequest("authorization_code", CLIENT_ID, REDIRECT_URI, code, verifier),
    )

    internal fun parseTokenResponse(response: String): AppTokenGrant {
        val result = runCatching { JSON.decodeFromString<TokenResponse>(response) }.getOrNull()
            ?: throw AppApiRequestException()
        if (!result.tokenType.equals("Bearer", true) || !Regex("^$TOKEN_PATTERN$").matches(result.accessToken)) throw AppApiRequestException()
        val scopes = result.scope.split(' ').filter(String::isNotBlank).toSet()
        if ("read" !in scopes || "preferences:write" !in scopes) throw AppApiRequestException()
        return AppTokenGrant(result.accessToken, scopes)
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    private val JSON = Json { ignoreUnknownKeys = true }
}

internal class AppApiClient(private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }) {
    suspend fun exchange(site: String, code: String, verifier: String, existingToken: String? = null): AppTokenGrant =
        request(site, "/wp-json/swimlog/v1/app-api/token", "POST", AppApiAuthorizationProtocol.tokenRequest(code, verifier), existingToken)
            .let(AppApiAuthorizationProtocol::parseTokenResponse)

    suspend fun get(site: String, token: String, pathAndQuery: String): String =
        request(site, "/wp-json/swimlog/v1/${pathAndQuery.trimStart('/')}", "GET", null, token)

    suspend fun patchPreferences(site: String, token: String, json: String): String =
        request(site, "/wp-json/swimlog/v1/me/preferences", "PATCH", json, token)

    suspend fun revokeHealthConnect(site: String, token: String): String =
        request(site, "/wp-json/swimlog/v1/me/health-connect-access", "DELETE", null, token)

    private suspend fun request(site: String, path: String, method: String, body: String?, bearer: String?): String = withContext(Dispatchers.IO) {
        if (site != "https://cmolnar.com") throw AppApiRequestException()
        val connection = open(URL(site + path))
        try {
            // Android's HttpURLConnection does not consistently expose PATCH. WordPress REST
            // accepts the standard method-override header on a JSON POST request.
            connection.requestMethod = if (method == "PATCH") "POST" else method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-store")
            if (method == "PATCH") connection.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            if (bearer != null) connection.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status !in 200..299) throw AppApiRequestException(status)
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (failure: AppApiRequestException) {
            throw failure
        } catch (_: IOException) {
            throw AppApiNetworkException()
        } finally {
            connection.disconnect()
        }
    }
}

internal class AppApiRequestException(val status: Int? = null) : Exception()
internal class AppApiNetworkException : Exception()

@Serializable
private data class TokenRequest(
    @SerialName("grant_type") val grantType: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("redirect_uri") val redirectUri: String,
    val code: String,
    @SerialName("code_verifier") val verifier: String,
)

@Serializable
private data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("token_type") val tokenType: String,
    val scope: String,
)
