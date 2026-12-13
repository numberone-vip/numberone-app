package com.numberone.numberone.core.log

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class AppLogTest {
    private val original = AppLog.sink
    private val seen = mutableListOf<String>()

    @Before fun install() {
        AppLog.sink = { level, tag, message, t -> seen += "$level|$tag|$message|${t?.message}" }
    }

    @After fun restore() { AppLog.sink = original }

    @Test fun warn_and_error_are_forwarded_with_their_level_and_cause() {
        AppLog.warn("Push", "skipped", IllegalStateException("no token"))
        AppLog.error("AdminRepo", "bad shape")
        assertEquals(
            listOf("WARN|Push|skipped|no token", "ERROR|AdminRepo|bad shape|null"),
            seen
        )
    }

    @Test fun redact_masks_phone_numbers_and_keeps_full_length() {
        val long = "target=+963912345678 " + "x".repeat(1000)
        val out = AppLog.redact(long)!!
        assertEquals(false, out.contains("912345678"))
        assertEquals(true, out.contains("***5678"))
        assertEquals(long.length - "+963912345678".length + "***5678".length, out.length)
    }

    @Test fun redact_masks_emails_and_tokens() {
        val out = AppLog.redact("user a@b.com token=abc123 eyJhbGciOi.eyJzdWIi.sig")!!
        assertEquals(false, out.contains("a@b.com"))
        assertEquals(false, out.contains("abc123"))
        assertEquals(false, out.contains("eyJhbGciOi"))
    }

    @Test fun sanitize_still_truncates_to_300() {
        assertEquals(301, AppLog.sanitize("y".repeat(1000))!!.length)
    }
}
