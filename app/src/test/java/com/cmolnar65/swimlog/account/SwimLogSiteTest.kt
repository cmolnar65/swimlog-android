package com.cmolnar65.swimlog.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SwimLogSiteTest {
    @Test fun normalizesAnyHttpsWordPressOrigin() {
        assertEquals("https://swim.example.org", SwimLogSite.normalize(" https://Swim.Example.org/ "))
        assertEquals("https://cmolnar.com", SwimLogSite.normalize("https://cmolnar.com"))
    }

    @Test fun rejectsInsecureAndNonOriginAddresses() {
        listOf(
            "http://swim.example.org",
            "https://user:pass@swim.example.org",
            "https://swim.example.org/wp-admin",
            "https://swim.example.org:8443",
            "https://swim.example.org?redirect=other.example",
        ).forEach { assertFalse("Accepted $it", runCatching { SwimLogSite.normalize(it) }.isSuccess) }
    }
}
