package com.vendguard.sdk

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows

class UrlPolicyTest {
    @Test
    fun httpsIsAccepted() {
        assertEquals("https://vendguard.example.com", UrlPolicy.validate("https://vendguard.example.com/", false))
    }

    @Test
    fun httpRequiresExplicitPrivateLan() {
        assertThrows(IllegalArgumentException::class.java) {
            UrlPolicy.validate("http://192.168.1.10:8080", false)
        }
        assertEquals(
            "http://192.168.1.10:8080",
            UrlPolicy.validate("http://192.168.1.10:8080", true),
        )
        assertThrows(IllegalArgumentException::class.java) {
            UrlPolicy.validate("http://example.com", true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            UrlPolicy.validate("http://192.168.example.com", true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            UrlPolicy.validate("https://vendguard.example.com/path?redirect=foo", false)
        }
    }
}

