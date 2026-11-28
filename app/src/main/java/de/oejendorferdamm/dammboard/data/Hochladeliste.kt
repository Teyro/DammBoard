package de.oejendorferdamm.dammboard.data

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Gedächtnis fürs Hochladen in die Schul-Nextcloud: jede abgelegte Tafel kommt erst als Auftrag auf das Board
 * (PNG je Seite + Ziel), dann wird hochgeladen und auf dem Server nachgesehen, ob die Datei wirklich mit der
 * richtigen Größe da ist. Erst dann ist der Auftrag erledigt. Scheitert etwas (Netz weg, Server langsam, App
 * geschlossen), bleibt der Auftrag liegen und wird später erneut versucht – nichts geht mehr verloren.
 */
object Hochladeliste {
    data class Auftrag(
        val id: String, val board: String, val fach: String, val datum: String, val stunde: Int?,
        val seiten: Int, val erledigt: Set<Int> = emptySet(), val versuche: Int = 0, val naechster: Long = 0, val fehler: String = "",
        val angelegt: Long = System.currentTimeMillis(),
    ) {
        fun json(): String = JSONObject().put("id", id).put("board", board).put("fach", fach).put("datum", datum).put("stunde", stunde ?: JSONObject.NULL)
            .put("seiten", seiten).put("erledigt", JSONArray(erledigt.toList())).put("versuche", versuche).put("naechster", naechster)
            .put("fehler", fehler).put("angelegt", angelegt).toString()

        companion object {
            fun aus(t: String): Auftrag? = try {
                val o = JSONObject(t)
                val e = o.optJSONArray("erledigt")
                Auftrag(o.getString("id"), o.getString("board"), o.getString("fach"), o.getString("datum"),
                    if (o.isNull("stunde")) null else o.optInt("stunde"), o.getInt("seiten"),
                    (0 until (e?.length() ?: 0)).map { e!!.getInt(it) }.toSet(), o.optInt("versuche"), o.optLong("naechster"), o.optString("fehler"), o.optLong("angelegt"))
            } catch (_: Exception) { null }
        }
    }

    private val sperre = Mutex()
    private fun wurzel(c: Context) = File(c.filesDir, "hochladen").apply { mkdirs() }

    /** Gleicher Abschnitt (Board, Datum, Stunde, Fach) = gleicher Auftrag: die neuere Fassung ersetzt die ältere */
    fun schluessel(board: String, fach: String, datum: String, stunde: Int?) =
        "$datum ${stunde ?: "-"} $fach $board".replace(Regex("[^A-Za-z0-9ÄÖÜäöüß. -]+"), "_").take(120)

    /** Wartezeit nach [versuche] Fehlschlägen: 1, 2, 4 … höchstens 60 Minuten */
    fun pause(versuche: Int): Long = minOf(60L, 1L shl minOf(versuche, 6)) * 60_000L

    /** Tafel merken (PNG je Seite). Schreibt erst in einen Zwischenordner und benennt dann um – nie ein halber Auftrag. */
    suspend fun einreihen(c: Context, board: String, fach: String, datum: String, stunde: Int?, pngs: List<ByteArray>) = sperre.withLock {
        val id = schluessel(board, fach, datum, stunde)
        val tmp = File(wurzel(c), ".neu-$id").apply { deleteRecursively(); mkdirs() }
        pngs.forEachIndexed { i, b -> File(tmp, "seite-${i + 1}.png").writeBytes(b) }
        File(tmp, "auftrag.json").writeText(Auftrag(id, board, fach, datum, stunde, pngs.size).json())
        val ziel = File(wurzel(c), id)
        ziel.deleteRecursively()
        if (!tmp.renameTo(ziel)) { tmp.copyRecursively(ziel, true); tmp.deleteRecursively() }
    }

    fun auftraege(c: Context): List<Pair<File, Auftrag>> = wurzel(c).listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.startsWith(".") }
        .mapNotNull { d -> Auftrag.aus(File(d, "auftrag.json").takeIf { it.exists() }?.readText() ?: return@mapNotNull null)?.let { d to it } }
        .sortedBy { it.second.angelegt }

    fun offen(c: Context) = auftraege(c).size

    /**
     * Alle fälligen Aufträge abarbeiten. [hochladen] lädt eine Seite und prüft sie auf dem Server (true = sicher da).
     * Gibt (erledigt, noch offen) zurück.
     */
    suspend fun abarbeiten(c: Context, jetzt: Long = System.currentTimeMillis(), alle: Boolean = false,
                           hochladen: suspend (Auftrag, Int, ByteArray) -> Result<Unit>): Pair<Int, Int> = sperre.withLock {
        var fertig = 0
        for ((ordner, a0) in auftraege(c)) {
            var a = a0
            if (!alle && a.naechster > jetzt) continue
            var fehler: Throwable? = null
            for (i in 0 until a.seiten) {
                if (i in a.erledigt) continue
                val png = File(ordner, "seite-${i + 1}.png").takeIf { it.exists() }?.readBytes() ?: continue
                val r = hochladen(a, i, png)
                if (r.isFailure) { fehler = r.exceptionOrNull(); break }
                a = a.copy(erledigt = a.erledigt + i)
                File(ordner, "auftrag.json").writeText(a.json()) // Fortschritt merken – bereits geladene Seiten nicht noch einmal
            }
            if (fehler == null) { ordner.deleteRecursively(); fertig++ }
            else File(ordner, "auftrag.json").writeText(a.copy(versuche = a.versuche + 1, naechster = jetzt + pause(a.versuche), fehler = fehler.message ?: "Fehler").json())
        }
        fertig to auftraege(c).size
    }
}
