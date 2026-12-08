package de.oejendorferdamm.dammboard

import de.oejendorferdamm.dammboard.data.Ablage
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class AblageTest {
    @Test
    fun zweiKalenderwochenBleiben() {
        // Dienstag 08.12.2026 (KW 50): behalten ab Montag 30.11. (KW 49)
        assertEquals(LocalDate.of(2026, 11, 30), Ablage.behaltenAb(LocalDate.of(2026, 12, 8)))
        // Montag selbst und Sonntag
        assertEquals(LocalDate.of(2026, 11, 30), Ablage.behaltenAb(LocalDate.of(2026, 12, 7)))
        assertEquals(LocalDate.of(2026, 11, 30), Ablage.behaltenAb(LocalDate.of(2026, 12, 13)))
    }
}
