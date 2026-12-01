package com.cmolnar65.swimlog.security

import com.cmolnar65.swimlog.account.SwimLogSite
import java.security.MessageDigest

/** Non-secret partition key that binds offline files to one WordPress site and account. */
internal object WorkoutUploadAccountBinding {
    fun key(site: String, ownerId: String): String {
        val normalizedSite = SwimLogSite.normalize(site)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$normalizedSite|$ownerId".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
