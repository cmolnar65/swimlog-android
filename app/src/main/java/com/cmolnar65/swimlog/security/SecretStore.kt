package com.cmolnar65.swimlog.security

import com.cmolnar65.swimlog.account.SwimLogSite
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypted preference store for the owner token and short-lived PKCE transaction. */
class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("private_config", Context.MODE_PRIVATE)
    private val keyAlias = "swimlog_hc_config_key_v1"

    fun save(endpoint: String, token: String) {
        saveEndpoint(endpoint)
        saveToken(token)
    }

    fun saveEndpoint(endpoint: String) {
        prefs.edit().putString("endpoint", SwimLogSite.normalize(endpoint)).apply()
    }

    fun saveToken(token: String) {
        require(token.isNotBlank()) { "Token is required" }
        saveEncrypted("token_iv", "token_ciphertext", token)
    }

    fun saveAppToken(token: String, scopes: Set<String>) {
        require(APP_TOKEN.matches(token)) { "Invalid app API token" }
        require("read" in scopes && "preferences:write" in scopes) { "Required account permissions are missing" }
        saveEncrypted("token_iv", "token_ciphertext", token)
        prefs.edit().putString("app_scopes", scopes.sorted().joinToString(" ")).apply()
        val site = endpoint() ?: throw IllegalStateException("Swim Log site is not configured")
        val accountKey = WorkoutUploadAccountBinding.keyForAppToken(site, token)
            ?: throw IllegalArgumentException("Invalid app API token")
        prefs.edit().putString("workout_upload_account_key", accountKey).apply()
    }

    /** Stable, non-secret owner/site binding for queued files; never returns or stores the bearer token. */
    fun workoutUploadAccountKey(): String? {
        val stored = prefs.getString("workout_upload_account_key", null)
        val resolved = WorkoutUploadAccountBinding.resolve(stored, endpoint(), token()) ?: return null
        if (stored.isNullOrBlank()) prefs.edit().putString("workout_upload_account_key", resolved).apply()
        return resolved
    }

    fun saveAuthorizationAttempt(state: String, verifier: String, incrementalHealthConnect: Boolean = false) {
        require(state.matches(Regex("^[A-Za-z0-9_-]{43}$")) && verifier.matches(Regex("^[A-Za-z0-9._~-]{43,128}$"))) {
            "Invalid sign-in state"
        }
        saveEncrypted("authorization_state_iv", "authorization_state", state)
        saveEncrypted("authorization_verifier_iv", "authorization_verifier", verifier)
        prefs.edit().putBoolean("authorization_incremental_hc", incrementalHealthConnect)
            .putString("authorization_incremental_scope", if (incrementalHealthConnect) "health_connect:write" else null).apply()
    }

    fun saveAuthorizationAttemptForScope(state: String, verifier: String, incrementalScope: String?) {
        require(incrementalScope == null || incrementalScope in setOf("health_connect:write", "health:write", "location:read"))
        require(state.matches(Regex("^[A-Za-z0-9_-]{43}$")) && verifier.matches(Regex("^[A-Za-z0-9._~-]{43,128}$"))) {
            "Invalid sign-in state"
        }
        saveEncrypted("authorization_state_iv", "authorization_state", state)
        saveEncrypted("authorization_verifier_iv", "authorization_verifier", verifier)
        prefs.edit().putBoolean("authorization_incremental_hc", incrementalScope == "health_connect:write")
            .putString("authorization_incremental_scope", incrementalScope).apply()
    }

    fun authorizationAttempt(): Pair<String, String>? {
        val state = decrypt("authorization_state_iv", "authorization_state") ?: return null
        val verifier = decrypt("authorization_verifier_iv", "authorization_verifier") ?: return null
        return state to verifier
    }

    fun clearAuthorizationAttempt() {
        prefs.edit().remove("authorization_state_iv").remove("authorization_state")
            .remove("authorization_verifier_iv").remove("authorization_verifier")
            .remove("authorization_incremental_hc").remove("authorization_incremental_scope").apply()
    }

    fun authorizationIsIncrementalHealthConnect(): Boolean = prefs.getBoolean("authorization_incremental_hc", false)

    fun authorizationIncrementalScope(): String? = prefs.getString("authorization_incremental_scope", null)
        ?: if (authorizationIsIncrementalHealthConnect()) "health_connect:write" else null

    fun endpoint(): String? = prefs.getString("endpoint", null)

    fun cachePartition(): String? = prefs.getString("cache_partition", null)

    fun ensureCachePartition(): String = cachePartition() ?: UUID.randomUUID().toString().also { partition ->
        prefs.edit().putString("cache_partition", partition).apply()
    }

    fun rotateCachePartition(): String = UUID.randomUUID().toString().also { partition ->
        prefs.edit().putString("cache_partition", partition).apply()
    }

    fun clearEndpoint() { prefs.edit().remove("endpoint").apply() }

    fun token(): String? {
        return decrypt("token_iv", "token_ciphertext")
    }

    fun isAppToken(): Boolean = token()?.let(APP_TOKEN::matches) == true

    fun appScopes(): Set<String> = prefs.getString("app_scopes", "").orEmpty().split(' ').filter(String::isNotBlank).toSet()

    fun hasHealthConnectScope(): Boolean = isAppToken() && "health_connect:write" in appScopes()

    fun hasManualHealthScope(): Boolean = isAppToken() && "health:write" in appScopes()

    fun clearToken() {
        prefs.edit().remove("token_iv").remove("token_ciphertext").remove("app_scopes").remove("cache_partition").apply()
    }

    fun clear() { prefs.edit().clear().apply() }

    private fun saveEncrypted(ivKey: String, valueKey: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(ivKey, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(valueKey, Base64.encodeToString(encrypted, Base64.NO_WRAP)).apply()
    }

    private fun decrypt(ivKey: String, valueKey: String): String? {
        return try {
            val iv = prefs.getString(ivKey, null) ?: return null
            val encrypted = prefs.getString(valueKey, null) ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private companion object {
        val APP_TOKEN = Regex("^slapi_([0-9]{1,20})_[A-Za-z0-9_-]{43}$")
    }
}
