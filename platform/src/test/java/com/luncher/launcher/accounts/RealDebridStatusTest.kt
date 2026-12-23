package com.luncher.launcher.accounts

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RealDebridStatusTest {
    @Test fun `account expiration is independent of OAuth token expiration`() {
        val status = parseRdStatus(JSONObject("""{"type":"premium","premium":86400,"expiration":"2027-01-02T12:30:00.000Z","expires_in":3600}"""), 1798734600000L)
        assertNotNull(status)
        assertTrue(status!!.premium == true)
        assertEquals(1798893000000L, status.expiresAt)
    }
    @Test fun `missing account type is not shown as an expired account`() {
        assertNull(parseRdStatus(JSONObject("""{"error":"bad_token"}"""), 0L))
    }
}
