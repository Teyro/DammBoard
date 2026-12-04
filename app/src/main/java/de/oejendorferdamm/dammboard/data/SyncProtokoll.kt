package de.oejendorferdamm.dammboard.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Protokoll der Ordner-Synchronisation: was zuletzt geklappt hat, was nicht, und wann der nächste Versuch fällig ist.
 * Vorher wurden Fehler still verschluckt – man sah nicht, ob eine Tafel wirklich im gemeinsamen Ordner gelandet ist.
 */
object SyncProtokoll {
    data class Eintrag(val zeit: Long, val aktion: String, val ok: Boolean, val text: String)

    private fun p(c: Context) = c.applicationContext.getSharedPreferences("sync_protokoll", Context.MODE_PRIVATE)

    fun eintragen(c: Context, aktion: String, ok: Boolean, text: String = "") {
        val alt = eintraege(c)
        val neu = (alt + Eintrag(System.currentTimeMillis(), aktion, ok, text.take(200))).takeLast(30)
        p(c).edit()
            .putString("liste", JSONArray(neu.map { JSONObject().put("z", it.zeit).put("a", it.aktion).put("ok", it.ok).put("t", it.text) }).toString())
            .apply { if (ok) putLong("zuletztOk", System.currentTimeMillis()).putInt("fehlschlaege", 0) else putInt("fehlschlaege", fehlschlaege(c) + 1) }
            .apply()
    }

    fun eintraege(c: Context): List<Eintrag> = try {
        val a = JSONArray(p(c).getString("liste", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Eintrag(o.getLong("z"), o.getString("a"), o.getBoolean("ok"), o.optString("t")) } }
    } catch (_: Exception) { emptyList() }

    fun zuletztOk(c: Context): Long = p(c).getLong("zuletztOk", 0L)
    fun fehlschlaege(c: Context): Int = p(c).getInt("fehlschlaege", 0)

    /** Wartezeit vor dem nächsten Versuch: 30 s, 1, 2, 4, 8 Minuten, höchstens 10 Minuten */
    fun pause(fehlschlaege: Int): Long = if (fehlschlaege <= 0) 0L else minOf(10 * 60_000L, 30_000L shl minOf(fehlschlaege - 1, 5))

    /** Kurzer Stand für die Anzeige: „Zuletzt abgeglichen 10:42“ bzw. „3 Versuche fehlgeschlagen: …“ */
    fun stand(c: Context): String {
        val f = fehlschlaege(c)
        val uhr = { t: Long -> java.text.SimpleDateFormat("dd.MM. HH:mm", java.util.Locale.GERMAN).format(java.util.Date(t)) }
        val letzter = eintraege(c).lastOrNull()
        return when {
            f > 0 && letzter != null -> "$f× nicht geklappt (zuletzt ${uhr(letzter.zeit)}: ${letzter.text}) – neuer Versuch folgt von selbst"
            zuletztOk(c) > 0 -> "Zuletzt abgeglichen: ${uhr(zuletztOk(c))}"
            else -> "Noch nicht abgeglichen"
        }
    }
}
