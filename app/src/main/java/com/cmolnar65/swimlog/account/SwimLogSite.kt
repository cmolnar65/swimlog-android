package com.cmolnar65.swimlog.account

import java.net.URI

/** Normalizes a user-entered WordPress origin and rejects unsafe/non-origin URLs. */
internal object SwimLogSite {
    fun normalize(value: String): String {
        val uri = runCatching { URI(value.trim()) }.getOrElse { throw IllegalArgumentException("Invalid Swim Log site") }
        require(uri.scheme?.equals("https", ignoreCase = true) == true) { "Use an HTTPS WordPress site" }
        val host = uri.host?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Enter a valid site address")
        require(uri.userInfo == null) { "Do not include a username or password" }
        require(uri.port == -1 || uri.port == 443) { "Use the standard HTTPS port" }
        require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") { "Enter only the main site address, without a path" }
        require(uri.rawQuery == null && uri.rawFragment == null) { "Enter only the main site address" }
        return "https://${host.lowercase()}"
    }
}
