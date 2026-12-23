package app.tiviate.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalileoShieldTest {
    @Test fun minimumDelayUsesMonotonicClock() {
        assertFalse(galileoMature(1000, 40999))
        assertTrue(galileoMature(1000, 41000))
        assertTrue(galileoMature(1000, 51000))
        assertFalse(galileoMature(1000, 999))
    }
}
