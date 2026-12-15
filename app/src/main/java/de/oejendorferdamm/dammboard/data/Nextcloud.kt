package de.oejendorferdamm.dammboard.data

import android.content.Context
import de.oejendorferdamm.dammboard.model.IServZugang
import de.oejendorferdamm.dammboard.model.SchulOrdner
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONObject
import java.io.File

/**
 * Nextcloud (WebDAV): nach jeder Stunde die abgelegte Tafel auch dorthin – <Ordner>/<Board>/<Fach>/<Name>.dammboard (+ Vorschau).
 * Möglichst einfach: Server und Benutzer kommen aus einer versteckten Datei im Schul-Ordner („DammBoard/.nextcloud.json“,
 * {"server", "benutzer", "ordner", optional "passwort"}) oder sind hier fest eingetragen – am Board nur noch das App-Passwort.
 */
object Nextcloud {
    /** Fest eingebaut, sobald bekannt (Server und Benutzer sind kein Geheimnis – das App-Passwort kommt nie in den Code) */
    const val STANDARD_SERVER = ""
    const val STANDARD_BENUTZER = ""
    const val STANDARD_ORDNER = "DammBoard"
    const val VERSTECKT = ".nextcloud.json"
    /** Normaler Ordner der Nextcloud, über den hochgeladen wird (siehe seiteHochladen) */
    const val ZWISCHEN = "DammBoard/.zwischen"
    /** Gemeinsamer Datenordner der Damm-Apps – liegt neben den Fächern in „cleverTouch“, ist aber keins */
    const val APP_DATEN = "App Daten"

    data class Konfig(val server: String, val benutzer: String, val passwort: String, val ordner: String, val an: Boolean) {
        val bereit get() = an && server.isNotBlank() && benutzer.isNotBlank() && passwort.isNotBlank()
    }

    private fun p(context: Context) = context.getSharedPreferences("nextcloud", Context.MODE_PRIVATE)

    fun lese(context: Context): Konfig {
        val p = p(context)
        return Konfig(
            p.getString("server", null)?.ifBlank { null } ?: STANDARD_SERVER,
            p.getString("benutzer", null)?.ifBlank { null } ?: STANDARD_BENUTZER,
            p.getString("passwort", null)?.let { runCatching { Tresor.entschluesseln(it) }.getOrDefault("") } ?: "",
            p.getString("ordner", null)?.ifBlank { null } ?: STANDARD_ORDNER,
            p.getBoolean("an", true)
        )
    }

    fun speichere(context: Context, k: Konfig) {
        p(context).edit().putString("server", k.server.trim()).putString("benutzer", k.benutzer.trim())
            .putString("passwort", if (k.passwort.isEmpty()) "" else Tresor.verschluesseln(k.passwort))
            .putString("ordner", k.ordner.trim().trim('/')).putBoolean("an", k.an).apply()
    }

    /** „https://cloud.schule.de“ → WebDAV-Adresse des Benutzers; eine volle /remote.php/…-Adresse bleibt, wie sie ist */
    fun davAdresse(server: String, benutzer: String): String {
        var s = server.trim().trimEnd('/')
        if (!s.startsWith("http")) s = "https://$s"
        if (s.contains("/remote.php/")) return s
        // Freigabe-Link (…/s/<token>) taugt nicht – dann die Basis
        s = s.substringBefore("/index.php").substringBefore("/s/")
        return "$s/remote.php/dav/files/" + java.net.URLEncoder.encode(benutzer.trim(), "UTF-8").replace("+", "%20")
    }

    fun zugang(k: Konfig) = IServZugang(davAdresse(k.server, k.benutzer), k.benutzer.trim(), k.passwort)

    // ---------------------------------------------------------------- Zugänge der Schule über DammTable

    /**
     * Zugänge der Schule (Nextcloud je Haus) und Klasse dieses Boards – aus DammTable (nur mit demselben Signaturschlüssel).
     * [id] = Benutzer im WebDAV-Pfad (bei Schuldock eine interne ID, nicht die E-Mail), [wurzel] = gemeinsamer Datenordner
     * („NAS/cleverTouch/App Daten“); leer = alte Ablage im Hauptordner.
     */
    data class Schule(val server: String, val benutzer: String, val passwort: String, val pfad: String, val klasse: String, val schulOrdner: String = "",
                      val id: String = benutzer, val wurzel: String = "") {
        fun zugang() = IServZugang(davAdresse(server, id), benutzer, passwort)
        /** Zwischenlager fürs Hochladen: im Datenordner, sonst wie bisher im Hauptordner */
        val zwischen get() = if (wurzel.isBlank()) ZWISCHEN else "$wurzel/$ZWISCHEN"
    }

    /** Benutzer im WebDAV-Pfad: „benutzerId“, sonst der Anmeldename */
    private fun pfadBenutzer(nc: JSONObject) = nc.optString("benutzerId").ifBlank { nc.optString("benutzer") }

    /** Haus nach Jahrgang: die erste Ziffer der Klasse („4c“ → 4) */
    fun schuleAus(json: String, klasseErsatz: String): Schule? = try {
        val o = JSONObject(json)
        val nc = o.optJSONObject("nextcloud") ?: return null
        val klasse = o.optString("klasse").ifBlank { klasseErsatz }.trim().lowercase()
        val stufe = VorschauCache.stufe(klasse) // „VSK 1“ = Vorschule, nicht Jahrgang 1
        val haeuser = nc.optJSONArray("haeuser")
        val passwort = (0 until (haeuser?.length() ?: 0)).map { haeuser!!.getJSONObject(it) }.firstOrNull { h ->
            val j = h.optJSONArray("jahrgaenge"); stufe != null && (0 until (j?.length() ?: 0)).any { j!!.optInt(it, -1) == stufe }
        }?.optString("passwort").orEmpty()
        val wurzel = nc.optString("wurzel").trim().trim('/')
        // ohne eigenes Muster: die Fächer liegen neben dem Datenordner
        val basis = wurzel.substringBeforeLast('/', "").ifBlank { "cleverTouch" }
        val s = Schule(nc.optString("server"), nc.optString("benutzer"), passwort, nc.optString("pfad").ifBlank { "$basis/{fach}/Klasse {klasse}" }, klasse, o.optString("schulOrdner"),
            pfadBenutzer(nc), wurzel)
        if (s.server.isBlank() || s.benutzer.isBlank() || s.passwort.isBlank() || klasse.isBlank()) null else s
    } catch (_: Exception) { null }

    /** Häuser der Schule nach Jahrgang: Haus 1 = 4a–4d, Haus 2 = 3a–3c, Haus 3 = VSK 1/2 + 0A/0B, Haus 4 = 1a–2c */
    val HAUS_JAHRGAENGE = mapOf(1 to setOf(4), 2 to setOf(3), 3 to setOf(0), 4 to setOf(1, 2))

    fun hausVonKlasse(klasse: String): Int? = VorschauCache.stufe(klasse.trim())?.let { s -> HAUS_JAHRGAENGE.entries.firstOrNull { s in it.value }?.key }

    /** Haus-Zugang (Nextcloud der Schule) als WebDAV-Zugang: [haus] fest gewählt oder null = nach Klasse; Rückgabe (Haus, Zugang) */
    fun hausZugangAus(json: String, haus: Int?, klasseErsatz: String): Pair<Int, IServZugang>? = try {
        val o = JSONObject(json)
        val nc = o.getJSONObject("nextcloud")
        val h = haus ?: hausVonKlasse(o.optString("klasse").ifBlank { klasseErsatz })
        val jg = h?.let { HAUS_JAHRGAENGE[it] }
        val liste = nc.optJSONArray("haeuser")
        val pw = (0 until (liste?.length() ?: 0)).map { liste!!.getJSONObject(it) }.firstOrNull { e ->
            val j = e.optJSONArray("jahrgaenge"); jg != null && (0 until (j?.length() ?: 0)).any { j!!.optInt(it, -1) in jg }
        }?.optString("passwort").orEmpty()
        if (h == null || pw.isBlank() || nc.optString("server").isBlank()) null
        else h to IServZugang(davAdresse(nc.optString("server"), pfadBenutzer(nc)), nc.optString("benutzer"), pw)
    } catch (_: Exception) { null }

    fun hausZugang(context: Context, haus: Int?, klasseErsatz: String): Pair<Int, IServZugang>? = try {
        context.contentResolver.query(android.net.Uri.parse("content://de.oejendorferdamm.dammtable.stundenplan/zugaenge"), null, null, null, null)?.use { c ->
            if (c.moveToFirst()) hausZugangAus(c.getString(0), haus, klasseErsatz) else null
        }
    } catch (_: Exception) { null }

    /** Warum es (noch) keine Zugänge der Schule gibt – für die Anzeige in der Ablage; null = alles da */
    fun schuleGrund(context: Context, klasseErsatz: String): String? {
        val json = try {
            context.contentResolver.query(android.net.Uri.parse("content://de.oejendorferdamm.dammtable.stundenplan/zugaenge"), null, null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: SecurityException) { return "DammBoard darf DammTable nicht fragen – DammBoard einmal neu installieren (DammTable war noch nicht da, als DammBoard installiert wurde)." }
        catch (_: Exception) { null } ?: return "DammTable fehlt oder ist zu alt (ab 2.4.0) – dann hier eigene Zugangsdaten eintragen."
        if (schuleAus(json, klasseErsatz) != null) return null
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return "DammTable liefert nichts Lesbares."
        val nc = o.optJSONObject("nextcloud")
        if (nc == null || nc.optString("server").isBlank()) return "DammTable hat die Zugänge der Schule noch nicht geladen – DammTable einmal öffnen (mit Internet), dann kommen sie von selbst."
        val klasse = o.optString("klasse").ifBlank { klasseErsatz }.trim()
        if (klasse.isBlank() || VorschauCache.stufe(klasse) == null) return "Keine Klasse bekannt – in DammTable die Klasse des Boards wählen (oder den Ablage-Ordner nach der Klasse benennen, z. B. „2c“)."
        return "Für Klasse $klasse (Jahrgang ${VorschauCache.stufe(klasse)}) ist kein Haus-Zugang hinterlegt."
    }

    fun schule(context: Context, klasseErsatz: String): Schule? = try {
        context.contentResolver.query(android.net.Uri.parse("content://de.oejendorferdamm.dammtable.stundenplan/zugaenge"), null, null, null, null)?.use { c ->
            if (c.moveToFirst()) schuleAus(c.getString(0), klasseErsatz) else null
        }
    } catch (_: Exception) { null } // DammTable fehlt oder ist zu alt

    /** Vorhandenen Fach-Ordner finden („Mathe“ → „Mathematik“); null = kein passender – die Fächer gibt die Schule vor, keine neuen anlegen (dann „Unsortiert“) */
    fun fachOrdner(fach: String, vorhanden: List<String>): String? {
        val f = fach.trim()
        // „Tafel“ = keine laufende Stunde – kein Fach, auch wenn der Ordner (von 2.3.0–2.5.0 angelegt) schon da ist
        if (f.isEmpty() || f.equals("Tafel", ignoreCase = true)) return null
        vorhanden.firstOrNull { it.equals(f, ignoreCase = true) }?.let { return it }
        if (f.length >= 3) vorhanden.firstOrNull { it.length >= 3 && (it.startsWith(f, ignoreCase = true) || f.startsWith(it, ignoreCase = true)) }?.let { return it }
        return null
    }

    /** Ohne passendes Fach (Pause, ohne Stundenplan, unbekanntes Fach): dieser Ordner – so geht nichts verloren */
    const val UNSORTIERT = "Unsortiert"

    /** Ordner, die als Fach infrage kommen – nicht „Unsortiert“ und nicht der Datenordner der Apps */
    fun fachOrdnerAus(vorhanden: List<String>) = vorhanden.filterNot { n -> listOf(UNSORTIERT, APP_DATEN).any { it.equals(n, ignoreCase = true) } }

    /** Seiten, auf denen etwas ist: leere (nur Hintergrund) gehören nicht in die Nextcloud */
    fun mitInhalt(seiten: List<de.oejendorferdamm.dammboard.model.SeitenAbbild>) = seiten.filter { it.items.isNotEmpty() || it.bild != null }

    /** „cleverTouch/{fach}/Klasse {klasse}“ → Pfad; ohne passenden Fach-Ordner „cleverTouch/Unsortiert/Klasse 2b“ */
    suspend fun zielPfad(c: IServClient, muster: String, fach: String, klasse: String, ersatzFach: String? = null): String {
        val ordner = if (muster.contains("{fach}")) {
            val vorhanden = c.liste(muster.substringBefore("{fach}").trim('/')).getOrNull()?.filter { it.istOrdner }?.map { it.name.trimEnd('/') } ?: emptyList()
            val wahl = fachOrdnerAus(vorhanden)
            // Fach aus DammTable; passt es zu keinem Ordner (oder ist es „Tafel“/„Fach“), das Fach laut Untis-Sicherung –
            // gibt es dafür noch keinen Ordner, wird er mit dem Namen aus Untis angelegt (sprechende Ordner statt „Unsortiert“)
            fachOrdner(fach, wahl) ?: ersatzFach?.let { fachOrdner(it, wahl) ?: Ablage.sicher(it).takeIf { n -> n.isNotBlank() } } ?: UNSORTIERT
        } else ""
        return muster.replace("{fach}", ordner).replace("{klasse}", klasse).split('/').filter { it.isNotBlank() }.joinToString("/")
    }

    /** Ordner der Kalenderwoche, z. B. „KW 48 (23.11.–27.11.)“ – zweistellig, damit er richtig sortiert */
    fun wochenOrdner(datum: java.time.LocalDate): String {
        val kw = datum.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        val mo = datum.with(java.time.DayOfWeek.MONDAY); val fr = mo.plusDays(4)
        val f = java.time.format.DateTimeFormatter.ofPattern("dd.MM.")
        return "KW %02d (%s–%s)".format(kw, mo.format(f), fr.format(f))
    }

    /** Seiten der Tafel als PNG (volle Größe, je Seite eins) – fürs Gedächtnis (Hochladeliste) */
    fun rendern(context: Context, seiten: List<de.oejendorferdamm.dammboard.model.SeitenAbbild>, breite: Int, hoehe: Int): List<ByteArray> = seiten.map { seite ->
        val bild = seite.bild?.let { b -> File(de.oejendorferdamm.dammboard.ui.Arbeitsblaetter.ordner(context), b).takeIf { it.exists() }
            ?.let { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }?.let { runCatching { it.asImageBitmap() }.getOrNull() } }
        de.oejendorferdamm.dammboard.ui.canvas.rendereSeite(seite, breite.coerceAtLeast(1), hoehe.coerceAtLeast(1), 1f, bild).let { b ->
            java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it); b.recycle() }.toByteArray()
        }
    }

    /** Dateiname auf dem Server: „2026-11-12 3. Std.png“ (mehrere Seiten: „… Seite 2.png“) */
    fun dateiname(a: Hochladeliste.Auftrag, i: Int) = a.datum + (a.stunde?.let { " $it. Std" } ?: "") + (if (a.seiten > 1) " Seite ${i + 1}" else "") + ".png"

    /** Name im Zwischenlager: je Auftrag und Seite immer derselbe – ein neuer Versuch überschreibt den Rest des alten, statt sich anzusammeln */
    fun zwischenName(a: Hochladeliste.Auftrag, i: Int) = "upload-${a.angelegt}-$i.png"

    /** Zweimal versuchen (kurze Netzaussetzer im Schul-WLAN) */
    private suspend fun <T> zweimal(f: suspend () -> Result<T>): Result<T> = f().let { if (it.isSuccess) it else { kotlinx.coroutines.delay(3_000); f() } }

    /**
     * Eine Seite in die Nextcloud der Schule: cleverTouch/<Fach>/Klasse 4c/KW 48 (…)/2026-11-12 3. Std.png – danach auf dem
     * Server nachsehen, ob sie mit der richtigen Größe angekommen ist. Antwortet der Server beim Auflisten nicht, wird NICHT nach
     * „Unsortiert“ geladen, sondern später erneut versucht.
     */
    suspend fun seiteHochladen(context: Context, s: Schule, a: Hochladeliste.Auftrag, i: Int, png: ByteArray): Result<Unit> {
        val c = IServClient(s.zugang())
        val datum = runCatching { java.time.LocalDate.parse(a.datum) }.getOrDefault(java.time.LocalDate.now())
        // Untis-Sicherung bereithalten – mit dem Schul-Ordner-Passwort aus DammTable, falls am Board keins eingetragen ist
        runCatching { Klassenplaene.untisAktualisieren(context, s.schulOrdner, s) }
        if (s.pfad.contains("{fach}")) zweimal { c.liste(s.pfad.substringBefore("{fach}").trim('/')) }.onFailure { return Result.failure(it) }
        val pfad = zielPfad(c, s.pfad, a.fach, s.klasse, Klassenplaene.untisFach(context, s.klasse, datum, a.stunde)) + "/" + wochenOrdner(datum)
        zweimal { c.ordnerAnlegen(pfad) }.onFailure { return Result.failure(it) }
        val ziel = dateiname(a, i)
        // „cleverTouch“ ist bei der Schule ein eingebundener Schuldock-Ordner: direktes Hochladen scheitert dort
        // (Zwischendatei .part wird abgelehnt) – deshalb erst in einen normalen Ordner, dann hineinverschieben
        val tmp = zwischenName(a, i)
        zweimal { c.ordnerAnlegen(s.zwischen) }
        zweimal { c.hochladen(s.zwischen, tmp, png, "image/png") }.onFailure { return Result.failure(it) }
        // Scheitert es, bleibt der Auftrag auf dem Board und wird wiederholt – der Rest im Zwischenlager kann weg
        zweimal { c.verschieben(s.zwischen, tmp, pfad, ziel) }.onFailure { c.loeschen(s.zwischen, tmp); return Result.failure(it) }
        // Vergleich mit dem Server: Datei da und gleich groß? (Größe unbekannt = da genügt)
        val da = zweimal { c.liste(pfad) }.getOrNull()?.firstOrNull { it.name.trimEnd('/') == ziel }
            ?: return Result.failure(java.io.IOException("„$ziel“ fehlt nach dem Hochladen auf dem Server"))
        // nur sicher zu kurz zählt als Fehler (eingebundene Speicher melden die Größe teils gar nicht)
        if (da.groesse in 1 until png.size.toLong()) return Result.failure(java.io.IOException("„$ziel“ ist auf dem Server unvollständig (${da.groesse} von ${png.size} Bytes)"))
        p(context).edit().putString("status", java.text.SimpleDateFormat("dd.MM. HH:mm", java.util.Locale.GERMAN).format(java.util.Date()) + " – $pfad/$ziel").apply()
        return Result.success(Unit)
    }

    /** Gemerkte Tafeln hochladen (alle fälligen, mit [alle] auch die, die noch warten sollten); gibt die Zahl der noch offenen zurück */
    suspend fun abarbeiten(context: Context, alle: Boolean = false): Int {
        val (_, offen) = Hochladeliste.abarbeiten(context, alle = alle) { a, i, png ->
            val s = schule(context, a.board) ?: return@abarbeiten Result.failure(IllegalStateException(schuleGrund(context, a.board) ?: "Keine Schul-Zugänge"))
            seiteHochladen(context, s, a, i, png)
        }
        p(context).edit().putInt("offen", offen).apply()
        return offen
    }

    fun offen(context: Context) = Hochladeliste.offen(context)

    /** Versteckte Datei aus dem Schul-Ordner: füllt leere Felder (und das Passwort, falls dort eins steht) */
    suspend fun ausSchulOrdner(context: Context, schulPasswort: String): Boolean {
        if (schulPasswort.isBlank()) return false
        val text = IServClient(SchulOrdner.zugang(schulPasswort)).herunterladen(VERSTECKT).getOrNull()?.toString(Charsets.UTF_8) ?: return false
        val o = try { JSONObject(text) } catch (_: Exception) { return false }
        val alt = lese(context)
        val neu = alt.copy(
            server = alt.server.ifBlank { o.optString("server") },
            benutzer = alt.benutzer.ifBlank { o.optString("benutzer") },
            passwort = alt.passwort.ifBlank { o.optString("passwort") },
            ordner = if (alt.ordner == STANDARD_ORDNER) o.optString("ordner").ifBlank { STANDARD_ORDNER } else alt.ordner
        )
        if (neu != alt) speichere(context, neu)
        return true
    }

    /** Verbindung prüfen: Ordner auflisten */
    suspend fun testen(k: Konfig): String =
        IServClient(zugang(k)).liste("").fold({ "Verbunden – ${it.size} Einträge im Hauptordner." }, { "Keine Verbindung: ${it.message}" })

    /** Abgelegte Tafel (und Vorschau) hochladen; legt fehlende Ordner an */
    suspend fun hochladen(context: Context, datei: File, board: String, fach: String): Result<Unit> {
        val k = lese(context)
        if (!k.bereit) return Result.failure(IllegalStateException("Nextcloud nicht eingerichtet"))
        val c = IServClient(zugang(k))
        val pfad = listOf(k.ordner, Ablage.sicher(board), Ablage.sicher(fach)).filter { it.isNotBlank() }.joinToString("/")
        c.ordnerAnlegen(pfad).onFailure { return Result.failure(it) }
        c.hochladen(pfad, datei.name, datei.readBytes(), "application/octet-stream").onFailure { return Result.failure(it) }
        val vorschau = File(datei.parentFile, datei.name.removeSuffix(OrdnerSync.ENDUNG) + ".png")
        if (vorschau.exists()) c.hochladen(pfad, vorschau.name, vorschau.readBytes(), "image/png")
        p(context).edit().putString("status", java.text.SimpleDateFormat("dd.MM. HH:mm", java.util.Locale.GERMAN).format(java.util.Date()) + " – ${datei.name}").apply()
        return Result.success(Unit)
    }

    fun status(context: Context) = p(context).getString("status", "") ?: ""
}
