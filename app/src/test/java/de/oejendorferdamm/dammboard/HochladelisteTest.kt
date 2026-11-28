package de.oejendorferdamm.dammboard

import de.oejendorferdamm.dammboard.data.Hochladeliste
import org.junit.Assert.assertEquals
import org.junit.Test

class HochladelisteTest {
    /** Auftrag übersteht Speichern/Lesen samt Fortschritt; Wartezeit wächst bis 60 Minuten; gleicher Abschnitt = gleicher Schlüssel */
    @Test fun gedaechtnis() {
        val a = Hochladeliste.Auftrag("x", "2c", "Mathe", "2026-11-27", 3, 2, setOf(0), 1, 99, "HTTP 503", 5)
        assertEquals(a, Hochladeliste.Auftrag.aus(a.json()))
        assertEquals(null, Hochladeliste.Auftrag.aus(a.copy(stunde = null).json())?.stunde)
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L, 32L, 60L, 60L), (0..7).map { Hochladeliste.pause(it) / 60_000 })
        assertEquals(Hochladeliste.schluessel("2c", "Mathe", "2026-11-27", 3), Hochladeliste.schluessel("2c", "Mathe", "2026-11-27", 3))
        assertEquals("2026-11-27 - Tafel 2c", Hochladeliste.schluessel("2c", "Tafel", "2026-11-27", null))
    }
}
