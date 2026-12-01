package com.cmolnar65.swimlog.security

import com.cmolnar65.swimlog.account.SwimLogSite
import java.security.MessageDigest

/** Non-secret partition key that binds offline files to one WordPress site and account. */
internal object WorkoutUploadAccountBinding {
    private val appTokenPattern = Regex("^slapi_([0-9]{1,20})_[A-Za-z0-9_-]{43}$")

    fun key(site: String, ownerId: String): String {
        val normalizedSite = SwimLogSite.normalize(site)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$normalizedSite|$ownerId".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun keyForAppToken(site: String, token: String): String? {
        val ownerId = appTokenPattern.matchEntire(token)?.groupValues?.get(1) ?: return null
        return key(site, ownerId)
    }

    fun resolve(storedKey: String?, site: String?, token: String?): String? {
        if (site == null || token == null) return storedKey?.takeIf(String::isNotBlank)
        return keyForAppToken(site, token)
    }
}
