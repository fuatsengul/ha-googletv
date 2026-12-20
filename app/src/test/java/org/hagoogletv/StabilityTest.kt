package org.hagoogletv

import org.junit.Assert.*
import org.junit.Test

class StabilityTest {
    @Test fun snapshotsAreSubsampledButNeverBelowTheTileWidth() {
        assertEquals(1, snapshotSample(640, 640))
        assertEquals(1, snapshotSample(1279, 640))
        assertEquals(2, snapshotSample(1280, 640))
        assertEquals(4, snapshotSample(3840, 640))
        assertEquals(8, snapshotSample(3840, 320))
        assertEquals(1, snapshotSample(320, 640))
        assertEquals(1, snapshotSample(3840, 0))
    }

    @Test fun failingFeedsBackOffAndRecoverAfterFrames() {
        assertEquals(2400L, retryDelay(0))
        assertEquals(2400L, retryDelay(1))
        assertEquals(4800L, retryDelay(2))
        assertEquals(19_200L, retryDelay(4))
        assertEquals(30_000L, retryDelay(5))
        assertEquals(30_000L, retryDelay(50))
    }

    @Test fun signInSeparatesRefusalFromRedirectsAndServerErrors() {
        authStatus(200)
        authStatus(204)
        for (code in listOf(400, 401, 403)) assertThrows(Denied::class.java) { authStatus(code) }
        for (code in listOf(301, 302, 307, 308)) assertThrows(Redirected::class.java) { authStatus(code) }
        for (code in listOf(404, 500, 502, 503)) assertThrows(java.io.IOException::class.java) { authStatus(code) }
    }
}
