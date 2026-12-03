package com.novvan.pos.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class PosBaseUrlTest {
    @Test
    fun keepsTheDeploymentPrefixAndNormalizesTheTrailingSlash() {
        assertEquals("https://example.test/tenant/", normalizePosBaseUrl("https://example.test/tenant").toString())
        assertEquals("https://example.test/tenant/", normalizePosBaseUrl("https://example.test/tenant///").toString())
        assertEquals("http://example.test/", normalizePosBaseUrl("http://example.test").toString())
    }

    @Test
    fun acceptsTheDocumentedLoginUrlAsAConvenienceWithoutDuplicatingApiSegments() {
        assertEquals(
            "https://example.test/tenant/",
            normalizePosBaseUrl("https://example.test/tenant/api/WSLogin/POSLogin").toString(),
        )
        assertEquals(
            "https://example.test/",
            normalizePosBaseUrl("https://example.test/api/WSLogin/POSLogin/").toString(),
        )
    }

    @Test
    fun rejectsInvalidSchemesCredentialsQueriesAndFragmentsWithoutEchoingInput() {
        val invalidUrls = listOf(
            "", "example.test/tenant", "//example.test/tenant", "ftp://example.test/tenant",
            "file:///tmp/tenant", "https:///", "https://example.test:999999/tenant",
            "https://SYNTHETIC-SECRET@example.test/tenant", "https://@example.test/tenant",
            "https://example.test/tenant?token=SYNTHETIC-SECRET", "https://example.test/tenant?",
            "https://example.test/tenant#SYNTHETIC-SECRET", "https://example.test/tenant#",
            "https://example.test/invalid path",
        )
        for (url in invalidUrls) {
            val error = assertThrows(IllegalArgumentException::class.java) { PosRestClient(url) }
            assertFalse(error.message.orEmpty().contains("SYNTHETIC-SECRET"))
        }
    }
}
