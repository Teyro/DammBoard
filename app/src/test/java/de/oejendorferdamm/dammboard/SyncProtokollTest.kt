package de.oejendorferdamm.dammboard

import de.oejendorferdamm.dammboard.data.SyncProtokoll
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncProtokollTest {
    @Test fun wachsendePause() {
        assertEquals(0L, SyncProtokoll.pause(0))
        assertEquals(30_000L, SyncProtokoll.pause(1))
        assertEquals(60_000L, SyncProtokoll.pause(2))
        assertEquals(480_000L, SyncProtokoll.pause(5))
        assertEquals(600_000L, SyncProtokoll.pause(9))   // höchstens 10 Minuten
    }
}
