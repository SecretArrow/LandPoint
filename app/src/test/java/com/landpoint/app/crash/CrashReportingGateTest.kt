package com.landpoint.app.crash

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The endpoint gate, on its own. This is the one half of the crash-reporting
 * decision that needs no Android to judge: whether a build has anywhere to send
 * a report to. The other half — the user's switch — is pinned by the DataStore
 * mapping test alongside the other privacy settings.
 *
 * Production reads [com.landpoint.app.BuildConfig.ACRA_ENDPOINT] through this
 * gate, and the repo's default build bakes an empty string there, so the gate
 * closing on blank is what keeps a stock build's Settings row disabled and
 * ACRA uninitialised.
 */
class CrashReportingGateTest {

    @Test
    fun `an empty endpoint means no reporting`() {
        assertFalse(CrashReporting.endpointConfigured(""))
    }

    @Test
    fun `a blank endpoint is no endpoint`() {
        assertFalse(CrashReporting.endpointConfigured("   "))
    }

    @Test
    fun `a real URL arms the feature`() {
        assertTrue(CrashReporting.endpointConfigured("https://collector.example.net/landpoint"))
    }
}
