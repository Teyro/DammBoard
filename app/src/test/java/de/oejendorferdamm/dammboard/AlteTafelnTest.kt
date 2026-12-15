package de.oejendorferdamm.dammboard

import de.oejendorferdamm.dammboard.data.AlteTafeln
import de.oejendorferdamm.dammboard.data.Nextcloud
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AlteTafelnTest {
    @Test
    fun findetUbmx2AuchTiefUndNichtVersteckt() {
        val w = Files.createTempDirectory("tafeln").toFile()
        java.io.File(w, "a/b/c").mkdirs(); java.io.File(w, ".versteckt").mkdirs()
        java.io.File(w, "a/1.ubmx2").writeText("x")
        java.io.File(w, "a/b/c/2.UBMX2").writeText("x")
        java.io.File(w, "a/b/notiz.txt").writeText("x")
        java.io.File(w, ".versteckt/3.ubmx2").writeText("x")
        java.io.File(w, "a/leer.ubmx2").createNewFile()
        assertEquals(setOf("1.ubmx2", "2.UBMX2"), AlteTafeln.suche(listOf(w)).map { it.name }.toSet())
        w.deleteRecursively()
    }

    @Test
    fun nextcloudAdresse() {
        assertEquals("https://cloud.schule.de/remote.php/dav/files/board%201", Nextcloud.davAdresse("cloud.schule.de/", "board 1"))
        assertEquals("https://c.de/remote.php/dav/files/u", Nextcloud.davAdresse("https://c.de/index.php/apps/files", "u"))
        assertEquals("https://c.de/remote.php/dav/files/u/x", Nextcloud.davAdresse("https://c.de/remote.php/dav/files/u/x", "u"))
    }
}

class NextcloudSchuleTest {
    private val json = """{"klasse":"4C","nextcloud":{"server":"https://nc.example","benutzer":"clevertouch","pfad":"cleverTouch/{fach}/Klasse {klasse}",
        "haeuser":[{"name":"Haus 1","jahrgaenge":[4],"passwort":"h1"},{"name":"Haus 4","jahrgaenge":[1,2],"passwort":"h4"}]}}"""

    @Test
    fun hausNachJahrgang() {
        val s = Nextcloud.schuleAus(json, "")!!
        assertEquals("4c", s.klasse)
        assertEquals("h1", s.passwort)
        assertEquals("h4", Nextcloud.schuleAus(json.replace("\"4C\"", "\"2a\""), "")!!.passwort)
        // Klasse fehlt in DammTable → Name der Ablage
        assertEquals("h4", Nextcloud.schuleAus(json.replace("\"4C\"", "\"\""), "1b")!!.passwort)
        // kein Haus für den Jahrgang → nichts
        assertEquals(null, Nextcloud.schuleAus(json.replace("\"4C\"", "\"3a\""), ""))
    }

    @Test
    fun fachOrdner() {
        val da = listOf("Deutsch", "Englisch", "Mathematik", "Sachunterricht")
        assertEquals("Mathematik", Nextcloud.fachOrdner("Mathe", da))
        assertEquals("Deutsch", Nextcloud.fachOrdner("deutsch", da))
        assertEquals(null, Nextcloud.fachOrdner("Religion", da))
        assertEquals(null, Nextcloud.fachOrdner("Tafel", da + "Tafel")) // ohne laufende Stunde: kein Ordner „Tafel“ (→ „Unsortiert“)
    }

    /** Gemeinsamer Datenordner auf dem Schulserver */
    @Test
    fun datenordner() {
        val alt = Nextcloud.schuleAus(json, "")!!
        assertEquals("DammBoard/.zwischen", alt.zwischen)
        assertEquals("https://nc.example/remote.php/dav/files/clevertouch", alt.zugang().serverUrl)
        val neu = json.replace("\"benutzer\":\"clevertouch\",\"pfad\":\"cleverTouch/{fach}/Klasse {klasse}\"",
            "\"benutzer\":\"a@b.de\",\"benutzerId\":\"12-ab\",\"wurzel\":\"/NAS/cleverTouch/App Daten/\"")
        val s = Nextcloud.schuleAus(neu, "")!!
        assertEquals("NAS/cleverTouch/App Daten/DammBoard/.zwischen", s.zwischen)
        assertEquals("NAS/cleverTouch/{fach}/Klasse {klasse}", s.pfad) // Fächer liegen neben dem Datenordner
        assertEquals("https://nc.example/remote.php/dav/files/12-ab", s.zugang().serverUrl)
        assertEquals("a@b.de", s.zugang().benutzername)
        assertEquals("https://nc.example/remote.php/dav/files/12-ab", Nextcloud.hausZugangAus(neu, 1, "")!!.second.serverUrl)
        assertEquals(listOf("Deutsch"), Nextcloud.fachOrdnerAus(listOf("App Daten", "Deutsch", "Unsortiert")))
    }

    @Test
    fun zwischenNameBleibtGleich() {
        val a = de.oejendorferdamm.dammboard.data.Hochladeliste.Auftrag("x", "2b", "Deutsch", "2026-12-15", 1, 2, angelegt = 42)
        assertEquals("upload-42-1.png", Nextcloud.zwischenName(a, 1))
        assertEquals("upload-42-1.png", Nextcloud.zwischenName(a.copy(versuche = 3), 1)) // neuer Versuch überschreibt den alten Rest
    }

    @Test
    fun leereSeitenNichtHochladen() {
        val leer = de.oejendorferdamm.dammboard.model.SeitenAbbild(emptyList(), de.oejendorferdamm.dammboard.model.HintergrundStil(androidx.compose.ui.graphics.Color.Green), false, null)
        assertEquals(listOf(leer.copy(bild = "blatt.png")), Nextcloud.mitInhalt(listOf(leer, leer.copy(bild = "blatt.png"))))
    }

    @Test
    fun vorschauZeitfenster() {
        val d = java.time.LocalDate.of(2026, 11, 13)
        val vc = de.oejendorferdamm.dammboard.data.VorschauCache
        assertTrue(vc.zeitpunkt(d, "vsk a", "x") in 480 until 540)
        assertTrue(vc.zeitpunkt(d, "2b", "x") in 600 until 660)
        assertTrue(vc.zeitpunkt(d, "4c", "x") in 720 until 780)
        assertTrue(vc.zeitpunkt(d, "", "x") in 780 until 840)
    }
}
