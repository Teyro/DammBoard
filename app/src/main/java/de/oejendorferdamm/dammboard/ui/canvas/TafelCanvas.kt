package de.oejendorferdamm.dammboard.ui.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import de.oejendorferdamm.dammboard.model.FormModus
import de.oejendorferdamm.dammboard.model.HintergrundStil
import de.oejendorferdamm.dammboard.model.SeitenAbbild
import de.oejendorferdamm.dammboard.model.StempelItem
import de.oejendorferdamm.dammboard.model.BildItem
import de.oejendorferdamm.dammboard.model.skaliertAuf
import de.oejendorferdamm.dammboard.model.StiftArt
import de.oejendorferdamm.dammboard.model.TEXTMARKER_DECKKRAFT
import de.oejendorferdamm.dammboard.model.TextItem
import de.oejendorferdamm.dammboard.model.beruehrtVon
import de.oejendorferdamm.dammboard.model.erkenneForm
import de.oejendorferdamm.dammboard.ui.Arbeitsblaetter
import de.oejendorferdamm.dammboard.ui.TextEingabe
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import de.oejendorferdamm.dammboard.model.BoardItem
import de.oejendorferdamm.dammboard.model.FormItem
import de.oejendorferdamm.dammboard.model.FormTyp
import de.oejendorferdamm.dammboard.model.GeometrieWerkzeug
import de.oejendorferdamm.dammboard.model.LaengenEtikett
import de.oejendorferdamm.dammboard.model.MusterTyp
import de.oejendorferdamm.dammboard.model.StrichItem
import de.oejendorferdamm.dammboard.model.Werkzeug
import de.oejendorferdamm.dammboard.model.begrenzendesRechteck
import de.oejendorferdamm.dammboard.ui.AufnahmeZweck
import de.oejendorferdamm.dammboard.ui.TafelState
import de.oejendorferdamm.dammboard.ui.naechsteId
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val markierungsFarbe = Color(0xFF2F80FF)

/**
 * Die Zeichenfläche rechnet in echten Bildschirmpixeln. Damit Radierer, Lineal, Hilfslinien,
 * Beschriftungen und Stiftdicken auf einem 4K-Board genauso groß wirken wie auf einem
 * Full-HD-Board, wachsen diese Pixelwerte mit der Auflösung – bis Full HD bleibt alles wie bisher.
 */
internal fun pixelFaktorFuer(breite: Float, hoehe: Float): Float {
    val lang = maxOf(breite, hoehe)
    val kurz = minOf(breite, hoehe)
    if (kurz <= 0f) return 1f
    return minOf(lang / 1920f, kurz / 1080f).coerceIn(1f, 4f)
}

private val DrawScope.pixelFaktor: Float get() = pixelFaktorFuer(size.width, size.height)

// Strichelung passend zum Pixelfaktor; nur neu erzeugt, wenn sich der Faktor ändert.
private var strichelFaktor = 1f
private var strichelEffekt = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)

private fun gestricheltEffekt(p: Float): PathEffect {
    if (p != strichelFaktor) {
        strichelEffekt = PathEffect.dashPathEffect(floatArrayOf(10f * p, 8f * p), 0f)
        strichelFaktor = p
    }
    return strichelEffekt
}

/**
 * Strichelung für gezeichnete Linien und Formen. Die runden Linienenden ragen um die halbe
 * Linienbreite in jede Lücke – bei festen Abständen verschwanden die Lücken dicker Linien
 * deshalb ganz. Hier wachsen Striche und Lücken mit der Linienbreite mit.
 */
private fun strichelungFuer(breite: Float, p: Float): PathEffect =
    PathEffect.dashPathEffect(floatArrayOf(8f * p + breite * 0.5f, 7f * p + breite), 0f)

/**
 * Gerade Linie, gestrichelt als Pfad gezeichnet: Android vor Version 9 (also die Android-8-Boards)
 * ignoriert die Strichelung bei drawLine mit Hardwarebeschleunigung – die Linie war dort immer
 * durchgezogen, egal ob "gestrichelt" gewählt war.
 */
private fun DrawScope.geradeLinie(
    farbe: Color,
    start: Offset,
    ende: Offset,
    breite: Float,
    effekt: PathEffect?,
    cap: StrokeCap = StrokeCap.Round
) {
    if (effekt == null) {
        drawLine(farbe, start, ende, strokeWidth = breite, cap = cap)
    } else {
        val pfad = Path().apply {
            moveTo(start.x, start.y)
            lineTo(ende.x, ende.y)
        }
        drawPath(pfad, farbe, style = Stroke(width = breite, cap = cap, pathEffect = effekt))
    }
}

/** Eine wiederverwendete Paint für Längenbeschriftungen statt einer neuen pro Beschriftung und Frame. */
private val etikettPinselJeThread = ThreadLocal.withInitial {
    android.graphics.Paint().apply {
        color = android.graphics.Color.WHITE
        isAntiAlias = true
    }
}

private fun punktInPolygon(punkt: Offset, polygon: List<Offset>): Boolean {
    if (polygon.size < 3) return false
    var innen = false
    var j = polygon.size - 1
    for (i in polygon.indices) {
        val pi = polygon[i]; val pj = polygon[j]
        if ((pi.y > punkt.y) != (pj.y > punkt.y)) {
            val x = (pj.x - pi.x) * (punkt.y - pi.y) / (pj.y - pi.y) + pi.x
            if (punkt.x < x) innen = !innen
        }
        j = i
    }
    return innen
}

private fun mitte(a: Offset, b: Offset) = Offset((a.x + b.x) / 2, (a.y + b.y) / 2)

private fun pxNachCm(px: Float, density: Density): Float = px / density.density / 160f * 2.54f

/**
 * Freihandstrich, der gerade gezeichnet wird. Punkte und geglätteter Pfad wachsen nur hinten an,
 * statt bei jedem Bewegungsereignis die komplette Punktliste zu kopieren und den Pfad neu
 * aufzubauen – bei langen Strichen war das quadratischer Aufwand und auf alten Boards spürbar.
 * [stand] ist der einzige Compose-State: er löst das Neuzeichnen aus.
 */
private class LaufenderStrich(val farbe: Color, val breite: Float, val minX: Float, val maxX: Float) {
    val punkte = ArrayList<Offset>()
    private val pfad = Path()
    private var stand by mutableIntStateOf(0)

    // Für die Formerkennung: wo und seit wann der Finger (fast) stillsteht.
    var startPunkt = Offset.Zero
    var bewegt = false
    /** Der Tipp hat (auch) ein offenes Panel geschlossen – dann bleibt kein Punkt stehen. */
    var schliesstPanel = false
    var ruhePunkt = Offset.Zero
    var ruheSeit = 0L
    var erkannt = false

    /** Ersetzt den Strich komplett (erkannte Form). */
    fun setzePunkte(neu: List<Offset>) {
        punkte.clear()
        punkte.addAll(neu)
        pfad.reset()
        pfad.moveTo(neu.first().x, neu.first().y)
        for (i in 1 until neu.size - 1) {
            val a = neu[i]
            val b = neu[i + 1]
            pfad.quadraticTo(a.x, a.y, (a.x + b.x) / 2f, (a.y + b.y) / 2f)
        }
        stand++
    }

    fun beginne(punkt: Offset) {
        punkte.clear()
        punkte.add(punkt)
        pfad.reset()
        pfad.moveTo(punkt.x, punkt.y)
        stand++
    }

    fun fuegeHinzu(punkt: Offset) {
        punkte.add(punkt)
        val n = punkte.size
        if (n >= 3) {
            // Dieselbe Glättung wie glatterPfad(): Kurve bis zur Mitte des neuesten Punktpaares.
            val vorher = punkte[n - 2]
            pfad.quadraticTo(vorher.x, vorher.y, (vorher.x + punkt.x) / 2f, (vorher.y + punkt.y) / 2f)
        }
        stand++
    }

    fun beende() {
        if (punkte.isEmpty()) return
        punkte.clear()
        pfad.reset()
        stand++
    }

    fun zeichneIn(scope: DrawScope) {
        if (stand == 0 || punkte.isEmpty()) return
        if (punkte.size == 1) {
            scope.drawCircle(farbe, radius = breite / 2, center = punkte[0])
            return
        }
        val stil = Stroke(width = breite, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val letzter = punkte.last()
        if (farbe.alpha >= 1f) {
            // Deckend: Kurve und das letzte gerade Stück zum Finger getrennt zeichnen – spart das
            // Kopieren des ganzen Pfads in jedem Bild (bei langen Strichen spürbar).
            scope.drawPath(pfad, farbe, style = stil)
            val n = punkte.size
            val kurvenEnde = if (n >= 3) Offset((punkte[n - 2].x + letzter.x) / 2f, (punkte[n - 2].y + letzter.y) / 2f) else punkte[0]
            scope.drawLine(farbe, kurvenEnde, letzter, strokeWidth = breite, cap = StrokeCap.Round)
        } else {
            // Textmarker: als EIN Pfad, sonst wäre die Nahtstelle doppelt so dunkel.
            val anzeige = Path().apply {
                addPath(pfad)
                lineTo(letzter.x, letzter.y)
            }
            scope.drawPath(anzeige, farbe, style = stil)
        }
    }
}

/**
 * Merkt sich die geglätteten Pfade fertiger Striche zwischen zwei Neuaufbauten der eingebrannten
 * Ebene – beim Radieren oder Verschieben wird so nur neu berechnet, was sich wirklich geändert
 * hat. Was beim nächsten Aufbau nicht mehr vorkommt (gelöscht, verschoben), fällt heraus.
 */
private class PfadCache {
    private var bisher = HashMap<Long, Pair<List<Offset>, Path>>()
    private var neu = HashMap<Long, Pair<List<Offset>, Path>>()

    fun pfadFuer(strich: StrichItem): Path {
        val alt = bisher[strich.id]
        val pfad = if (alt != null && alt.first === strich.punkte) alt.second else glatterPfad(strich.punkte)
        neu[strich.id] = strich.punkte to pfad
        return pfad
    }

    fun durchgangBeenden() {
        val tausch = bisher
        bisher = neu
        neu = tausch
        neu.clear()
    }
}

/** Reiner Merker (kein Compose-State) für den letzten Stand der eingebrannten Ebene. */
private class EbenenCache {
    var seiteHash = 0
    var version = -1
    var breite = -1
    var hoehe = -1
    var hintergrundHash = 0
    var geteilt = false
    var bildHash = 0
    var bilderStand = -1
}

/** Ab so vielen Millisekunden Stillhalten am Strichende wird eine Form erkannt. */
private const val FORM_HALTEZEIT_MS = 550L
/** So kurz nach dem Schließen eines Panels gilt ein Tipp noch als "Panel schließen", nicht als Punkt. */
private const val PANEL_TIPP_MS = 300L

/** Zeichenfläche der Tafel: Rendering aller Seiteninhalte plus vollständige Gesten-Steuerung pro Werkzeug. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TafelCanvas(
    state: TafelState,
    modifier: Modifier = Modifier,
    zeichenPraezision: Float = 0.7f,
    handballenRadieren: Boolean = true,
    handballenEmpfindlichkeit: Float = 0.5f,
    radierenStueckweise: Boolean = true,
    onAufnahme: (AufnahmeZweck, android.graphics.Bitmap) -> Unit
) {
    val seite = state.seite
    val dichte = LocalDensity.current
    val graphicsLayer = rememberGraphicsLayer()

    // 0 = grob/performant (wenige Punkte, für alte Touch-Geräte), 1 = maximal fein (fast jede
    // Berührungsprobe wird übernommen). Wirkt zusammen mit der Kurvenglättung in zeichneStrich.
    val minPunktAbstandPx = 8f - 7.2f * zeichenPraezision.coerceIn(0f, 1f)

    // Ebene für alle "fertigen" Striche/Formen: wird nur neu gezeichnet, wenn sich der Inhalt
    // der Seite tatsächlich ändert (siehe Seite.versionsZaehler), nicht bei jedem Zeichen-Frame.
    // Das hält das Zeichnen auch bei vielen angesammelten Strichen flüssig.
    val eingebrannteEbene = rememberGraphicsLayer()
    val ebenenCache = remember { EbenenCache() }
    val pfadCache = remember { PfadCache() }

    LaunchedEffect(state.aufnahmeAnfrage) {
        val zweck = state.aufnahmeAnfrage ?: return@LaunchedEffect
        onAufnahme(zweck, graphicsLayer.toImageBitmap().asAndroidBitmap())
        state.aufnahmeAnfrage = null
    }

    // Wischen mit dem Handballen (siehe Handballen.kt): funktioniert mit jedem Werkzeug.
    val handballen = remember { HandballenErkennung() }
    handballen.empfindlichkeit = handballenEmpfindlichkeit
    handballen.xdpi = LocalContext.current.resources.displayMetrics.xdpi
    var handAnzeige by remember { mutableStateOf<Pair<Offset, Float>?>(null) }

    // Mehrere Finger zeichnen gleichzeitig (z. B. zwei Kinder an der geteilten Tafel).
    val laufendeStriche = remember { mutableStateListOf<LaufenderStrich>() }
    // Sicherheitsnetz: beim Seitenwechsel nichts Halbfertiges von der vorigen Seite stehen lassen
    LaunchedEffect(seite) { laufendeStriche.clear() }
    val context = LocalContext.current
    val bildName = seite.hintergrundBild.value
    // Merkt sich, zu welchem Blatt das geladene Bild gehört – sonst stünde beim Blättern kurz
    // das Arbeitsblatt der vorigen Seite auf der neuen.
    val geladenesBlatt by produceState<Pair<String, ImageBitmap?>?>(null, bildName) {
        value = if (bildName == null) null else bildName to Arbeitsblaetter.lade(context, bildName)
    }
    val blattBild = if (bildName == null) null else geladenesBlatt?.takeIf { it.first == bildName }?.second ?: Arbeitsblaetter.ausCache(bildName)
    // Bilder auf der Seite (BildItem) im Hintergrund laden; jedes fertig geladene Bild zeichnet die Ebene neu.
    var bilderStand by remember { mutableIntStateOf(0) }
    LaunchedEffect(seite) {
        androidx.compose.runtime.snapshotFlow { seite.items.filterIsInstance<BildItem>().map { it.datei }.toSet() }
            .collect { namen ->
                for (n in namen) if (Arbeitsblaetter.ausCache(n) == null && Arbeitsblaetter.lade(context, n) != null) bilderStand++
            }
    }
    // Bild an der Ecke größer/kleiner ziehen (Auswahl-Werkzeug, genau ein Bild ausgewählt)
    var bildSkalierung by remember { mutableStateOf<Pair<BildItem, BildItem>?>(null) }
    var formVorschau by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    var zirkelVorschau by remember { mutableStateOf<Pair<Offset, Float>?>(null) }

    // Zustand einer laufenden Geste, lokal zur pointerInput-Korutine.
    var geometrieModusRotation by remember { mutableStateOf(false) }
    var auswahlModusVerschieben by remember { mutableStateOf(false) }
    var auswahlLetzterPunkt by remember { mutableStateOf<Offset?>(null) }
    var auswahlStartPunkt by remember { mutableStateOf<Offset?>(null) }
    var auswahlGesamtDelta by remember { mutableStateOf(Offset.Zero) }

    val gesteModifier = if (state.lupeAktiv) {
        Modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { state.lupePosition = it },
                onDrag = { change, _ -> change.consume(); state.lupePosition = change.position },
                onDragEnd = { state.lupePosition = null },
                onDragCancel = { state.lupePosition = null }
            )
        }
    } else {
        Modifier.pointerInput(
            state.werkzeug, seite, state.stiftArt, state.stiftFarbe, state.aktuelleStiftBreite,
            state.stiftFarbeRechts, state.formErkennung, state.formModus, state.stempelArt,
            state.stempelFarbe, state.stempelGroesse,
            state.formTyp, state.formRandFarbe, state.formFuellFarbe, state.formRandBreite,
            state.radiererGroesse, state.geometrieWerkzeug, state.geometrieGestrichelt, state.zeigeLaenge,
            minPunktAbstandPx
        ) {
            // Bei jedem Aufruf frisch gelesen: die Fläche kann ihre Größe ändern (z. B. beim
            // Wechsel des Bildschirmmodus), ohne dass dieser Block neu startet.
            fun brettGroesse() = Size(size.width.toFloat(), size.height.toFloat())
            fun pf() = pixelFaktorFuer(size.width.toFloat(), size.height.toFloat())
            // Neustart der Geste (Werkzeug/Farbe/Seite gewechselt, auch mitten im Ziehen): nichts Halbfertiges stehen lassen
            formVorschau = null
            zirkelVorschau = null
            seite.radierenAbschliessen()
            when (state.werkzeug) {
                Werkzeug.STIFT -> awaitEachGesture {
                    val slop = viewConfiguration.touchSlop
                    val aktive = HashMap<PointerId, LaufenderStrich>()

                    fun beginne(id: PointerId, position: Offset, zeit: Long) {
                        val p = pf()
                        val breite = state.aktuelleStiftBreite * p
                        val geteilt = seite.geteilteAnsicht.value
                        val mitteX = size.width / 2f
                        val rechts = geteilt && position.x > mitteX
                        if (geteilt) state.aktiveHaelfte = if (rechts) 1 else 0
                        val grundfarbe = if (rechts) state.stiftFarbeRechts else state.stiftFarbe
                        val farbe = if (state.stiftArt == StiftArt.LEUCHT) grundfarbe.copy(alpha = TEXTMARKER_DECKKRAFT) else grundfarbe
                        // Geteilte Tafel: jeder Strich bleibt in seiner Hälfte.
                        val minX = if (rechts) mitteX + breite / 2 else -Float.MAX_VALUE
                        val maxX = if (geteilt && !rechts) mitteX - breite / 2 else Float.MAX_VALUE
                        val strich = LaufenderStrich(farbe, breite, minX, maxX)
                        val start = Offset(position.x.coerceIn(minX, maxX), position.y)
                        strich.beginne(start)
                        strich.startPunkt = start
                        strich.schliesstPanel = state.offenesPanel != null ||
                            SystemClock.uptimeMillis() - state.panelGeschlossenUm < PANEL_TIPP_MS
                        strich.ruhePunkt = start
                        strich.ruheSeit = zeit
                        aktive[id] = strich
                        laufendeStriche.add(strich)
                    }

                    fun beende(id: PointerId, uebernehmen: Boolean) {
                        val strich = aktive.remove(id) ?: return
                        // Nur getippt (i-Punkt, Ä-Punkte, Aufzählungspunkt): als Punkt übernehmen.
                        val punkte = when {
                            !uebernehmen -> null
                            strich.bewegt && strich.punkte.size > 1 -> strich.punkte.toList()
                            !strich.bewegt && !strich.schliesstPanel -> listOf(strich.startPunkt)
                            else -> null
                        }
                        if (punkte != null) seite.hinzufuegen(StrichItem(naechsteId(), punkte, strich.farbe, strich.breite))
                        strich.beende()
                        laufendeStriche.remove(strich)
                    }

                    // Stift am Ende kurz still halten: aus dem Gekrakel wird eine saubere Form.
                    fun pruefeHalten(jetzt: Long) {
                        if (!state.formErkennung) return
                        aktive.values.forEach { strich ->
                            if (!strich.erkannt && strich.bewegt && jetzt - strich.ruheSeit >= FORM_HALTEZEIT_MS) {
                                strich.erkannt = true
                                erkenneForm(strich.punkte, pf())?.let { form -> strich.setzePunkte(form) }
                            }
                        }
                    }

                    val erster = awaitFirstDown()
                    beginne(erster.id, erster.position, erster.uptimeMillis)
                    erster.consume()
                    // Bricht die Geste mittendrin ab (anderes Werkzeug/Farbe angetippt, Seite gewechselt, Android
                    // bricht die Berührung ab), blieb der Strich früher als „Geist“ in laufendeStriche: sichtbar,
                    // aber auf keiner Seite – nicht radierbar, erst ein Neustart half. Jetzt wird er übernommen.
                    try {
                    while (aktive.isNotEmpty()) {
                        val event = withTimeoutOrNull(80L) { awaitPointerEvent() }
                        if (event == null) {
                            pruefeHalten(SystemClock.uptimeMillis())
                            continue
                        }
                        for (change in event.changes) {
                            val strich = aktive[change.id]
                            if (strich == null) {
                                if (change.changedToDown() && !change.isConsumed) {
                                    beginne(change.id, change.position, change.uptimeMillis)
                                    change.consume()
                                }
                                continue
                            }
                            when {
                                // Vom Handballen übernommen: Strich verwerfen.
                                change.isConsumed -> beende(change.id, uebernehmen = false)
                                !change.pressed -> beende(change.id, uebernehmen = true)
                                change.positionChanged() -> {
                                    change.consume()
                                    if (strich.erkannt) continue
                                    val p = pf()
                                    val position = Offset(change.position.x.coerceIn(strich.minX, strich.maxX), change.position.y)
                                    if (!strich.bewegt && (position - strich.startPunkt).getDistance() > slop / 2) strich.bewegt = true
                                    if ((position - strich.ruhePunkt).getDistance() > 10f * p) {
                                        strich.ruhePunkt = position
                                        strich.ruheSeit = change.uptimeMillis
                                    }
                                    val letzter = strich.punkte.lastOrNull()
                                    if (letzter == null || (position - letzter).getDistance() >= minPunktAbstandPx * p) {
                                        strich.fuegeHinzu(position)
                                    }
                                }
                            }
                        }
                        pruefeHalten(SystemClock.uptimeMillis())
                    }
                    } finally {
                        aktive.keys.toList().forEach { beende(it, uebernehmen = true) }
                    }
                }

                Werkzeug.RADIERER -> detectDragGestures(
                    onDragStart = { seite.radiereBeruehrte(it, state.radiererGroesse.radius * pf(), ::naechsteId, radierenStueckweise) },
                    onDrag = { change, _ ->
                        change.consume()
                        // Entlang des ganzen Wegs seit dem letzten Bewegungsschritt, sonst bleiben
                        // bei schnellem Wischen Reste stehen (es wird ja nur noch stückweise radiert).
                        seite.radiereStrecke(change.previousPosition, change.position, state.radiererGroesse.radius * pf(), ::naechsteId, radierenStueckweise)
                    },
                    onDragEnd = { seite.radierenAbschliessen() },
                    onDragCancel = { seite.radierenAbschliessen() }
                )

                Werkzeug.FORMEN -> if (state.formModus == FormModus.STEMPEL) {
                    detectTapGestures { position ->
                        seite.hinzufuegen(
                            StempelItem(naechsteId(), position, state.stempelArt, state.stempelGroesse * pf(), state.stempelFarbe)
                        )
                    }
                } else if (state.formModus == FormModus.TEXT) {
                    detectTapGestures { position ->
                        // Auf ein vorhandenes Textfeld getippt: bearbeiten, sonst neues Textfeld.
                        val vorhanden = seite.items.lastOrNull { it is TextItem && it.beruehrtVon(position, 0f) } as TextItem?
                        state.textEingabe = TextEingabe(position, vorhanden)
                    }
                } else detectDragGestures(
                    onDragStart = { formVorschau = it to it },
                    onDrag = { change, _ ->
                        change.consume()
                        formVorschau = formVorschau?.copy(second = change.position)
                    },
                    onDragEnd = {
                        formVorschau?.let { (start, ende) ->
                            if ((start - ende).getDistance() > 4f * pf()) {
                                val gestrichelt = state.formTyp in gestrichelteFormen
                                seite.hinzufuegen(
                                    FormItem(
                                        naechsteId(), state.formTyp, start, ende,
                                        state.formRandFarbe, state.formFuellFarbe, state.formRandBreite * pf(), gestrichelt
                                    )
                                )
                            }
                        }
                        formVorschau = null
                    },
                    onDragCancel = { formVorschau = null }
                )

                Werkzeug.LASSO -> detectDragGestures(
                    onDragStart = { start ->
                        val grenzen = seite.auswahlGrenzen()
                        auswahlModusVerschieben = grenzen != null &&
                            start.x in grenzen.first.x..grenzen.second.x && start.y in grenzen.first.y..grenzen.second.y
                        state.auswahlGesteLaeuft = true
                        auswahlStartPunkt = start
                        auswahlLetzterPunkt = start
                        auswahlGesamtDelta = Offset.Zero
                        if (!auswahlModusVerschieben) state.lassoPfad = listOf(start)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val skal = bildSkalierung
                        if (skal != null) {
                            // Breite folgt dem Finger (Seitenverhältnis bleibt), linke obere Ecke bleibt stehen
                            val neu = skal.first.skaliertAuf(change.position.x - skal.first.position.x)
                            seite.ersetzeLive(neu)
                            bildSkalierung = skal.first to neu
                        } else if (auswahlModusVerschieben) {
                            val letzter = auswahlLetzterPunkt ?: change.position
                            val schritt = change.position - letzter
                            seite.verschiebeAusgewaehlte(schritt)
                            auswahlGesamtDelta += schritt
                            auswahlLetzterPunkt = change.position
                        } else {
                            // Nur Punkte mit etwas Abstand – der Pfad wird bei jedem Schritt kopiert.
                            val bisher = state.lassoPfad.orEmpty()
                            val letzter = bisher.lastOrNull()
                            if (letzter == null || (change.position - letzter).getDistance() >= 4f * pf()) {
                                state.lassoPfad = bisher + change.position
                            }
                        }
                    },
                    onDragEnd = {
                        if (auswahlModusVerschieben) {
                            // Ein bloßes Antippen innerhalb der Auswahl (keine echte Bewegung)
                            // hebt die Auswahl auf, statt sie unsichtbar "hängen" zu lassen.
                            val bewegt = auswahlStartPunkt != null && auswahlLetzterPunkt != null &&
                                (auswahlLetzterPunkt!! - auswahlStartPunkt!!).getDistance() > 6f * pf()
                            if (!bewegt) {
                                seite.ausgewaehlteIds.clear()
                            } else {
                                // Die ganze Geste zählt als EIN Rückgängig-Schritt, nicht einer
                                // pro Bewegungs-Frame.
                                seite.protokolliereVerschiebung(seite.ausgewaehlteIds.toList(), auswahlGesamtDelta)
                            }
                        } else {
                            val pfad = state.lassoPfad
                            if (pfad != null && pfad.size > 2) {
                                val treffer = seite.items.filter { item ->
                                    val (min, max) = item.begrenzendesRechteck()
                                    punktInPolygon(mitte(min, max), pfad)
                                }
                                seite.ausgewaehlteIds.clear()
                                seite.ausgewaehlteIds.addAll(treffer.map { it.id })
                            } else {
                                seite.ausgewaehlteIds.clear()
                            }
                        }
                        state.lassoPfad = null
                        state.auswahlGesteLaeuft = false
                        auswahlModusVerschieben = false
                        auswahlLetzterPunkt = null
                        auswahlStartPunkt = null
                    },
                    onDragCancel = {
                        state.lassoPfad = null
                        state.auswahlGesteLaeuft = false
                        auswahlModusVerschieben = false
                        auswahlLetzterPunkt = null
                        auswahlStartPunkt = null
                    }
                )

                Werkzeug.AUSWAHL -> detectDragGestures(
                    onDragStart = auswahlStart@{ start ->
                        val einzeln = seite.ausgewaehlteIds.singleOrNull()?.let { id -> seite.items.firstOrNull { it.id == id } } as? BildItem
                        if (einzeln != null) {
                            val ecke = Offset(einzeln.position.x + einzeln.breite + 10f * pf(), einzeln.position.y + einzeln.hoehe + 10f * pf())
                            if ((start - ecke).getDistance() <= BILD_ANFASSER * 2.2f * pf()) {
                                bildSkalierung = einzeln to einzeln
                                state.auswahlGesteLaeuft = true
                                return@auswahlStart
                            }
                        }
                        val grenzen = seite.auswahlGrenzen()
                        auswahlModusVerschieben = grenzen != null &&
                            start.x in grenzen.first.x..grenzen.second.x && start.y in grenzen.first.y..grenzen.second.y
                        state.auswahlGesteLaeuft = true
                        auswahlStartPunkt = start
                        auswahlLetzterPunkt = start
                        auswahlGesamtDelta = Offset.Zero
                        if (!auswahlModusVerschieben) state.auswahlRechteck = start to start
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val skal = bildSkalierung
                        if (skal != null) {
                            // Breite folgt dem Finger (Seitenverhältnis bleibt), linke obere Ecke bleibt stehen
                            val neu = skal.first.skaliertAuf(change.position.x - skal.first.position.x)
                            seite.ersetzeLive(neu)
                            bildSkalierung = skal.first to neu
                        } else if (auswahlModusVerschieben) {
                            val letzter = auswahlLetzterPunkt ?: change.position
                            val schritt = change.position - letzter
                            seite.verschiebeAusgewaehlte(schritt)
                            auswahlGesamtDelta += schritt
                            auswahlLetzterPunkt = change.position
                        } else {
                            state.auswahlRechteck = state.auswahlRechteck?.copy(second = change.position)
                        }
                    },
                    onDragEnd = {
                        val skal = bildSkalierung
                        if (skal != null) {
                            seite.protokolliereErsetzt(skal.first, skal.second)
                            bildSkalierung = null
                        } else if (auswahlModusVerschieben) {
                            val bewegt = auswahlStartPunkt != null && auswahlLetzterPunkt != null &&
                                (auswahlLetzterPunkt!! - auswahlStartPunkt!!).getDistance() > 6f * pf()
                            if (!bewegt) {
                                seite.ausgewaehlteIds.clear()
                            } else {
                                seite.protokolliereVerschiebung(seite.ausgewaehlteIds.toList(), auswahlGesamtDelta)
                            }
                        } else {
                            state.auswahlRechteck?.let { (a, b) ->
                                val minX = minOf(a.x, b.x); val maxX = maxOf(a.x, b.x)
                                val minY = minOf(a.y, b.y); val maxY = maxOf(a.y, b.y)
                                val treffer = seite.items.filter { item ->
                                    val (imin, imax) = item.begrenzendesRechteck()
                                    imin.x <= maxX && imax.x >= minX && imin.y <= maxY && imax.y >= minY
                                }
                                seite.ausgewaehlteIds.clear()
                                seite.ausgewaehlteIds.addAll(treffer.map { it.id })
                            }
                        }
                        state.auswahlRechteck = null
                        state.auswahlGesteLaeuft = false
                        auswahlModusVerschieben = false
                        auswahlLetzterPunkt = null
                        auswahlStartPunkt = null
                    },
                    onDragCancel = {
                        bildSkalierung?.let { (alt, neu) -> seite.protokolliereErsetzt(alt, neu) }
                        bildSkalierung = null
                        state.auswahlRechteck = null
                        state.auswahlGesteLaeuft = false
                        auswahlModusVerschieben = false
                        auswahlLetzterPunkt = null
                        auswahlStartPunkt = null
                    }
                )

                Werkzeug.GEOMETRIE -> detectDragGestures(
                    onDragStart = { start ->
                        if (state.geometrieWerkzeug == GeometrieWerkzeug.ZIRKEL) {
                            zirkelVorschau = start to 0f
                        } else {
                            val zentrum = geometrieZentrum(brettGroesse())
                            val griffWelt = geometrieGriffPosition(zentrum, state.geometrieFuehrung.winkelGrad, pf())
                            geometrieModusRotation = hypot(start.x - griffWelt.x, start.y - griffWelt.y) < 34f * pf()
                            if (!geometrieModusRotation) formVorschau = start to start
                        }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        if (state.geometrieWerkzeug == GeometrieWerkzeug.ZIRKEL) {
                            zirkelVorschau?.let { (pivot, _) ->
                                zirkelVorschau = pivot to hypot(change.position.x - pivot.x, change.position.y - pivot.y)
                            }
                        } else if (geometrieModusRotation) {
                            val zentrum = geometrieZentrum(brettGroesse())
                            val winkel = atan2(change.position.y - zentrum.y, change.position.x - zentrum.x)
                            state.geometrieFuehrung.winkelGrad = Math.toDegrees(winkel.toDouble()).toFloat()
                        } else if (istDreiecksWerkzeug(state.geometrieWerkzeug)) {
                            // Dreieck-Führungen: frei aufziehen wie bei Formen, keine Winkel-
                            // Projektion (die würde Start/Ende auf eine Linie zwingen und das
                            // Dreieck auf einen Strich zusammenquetschen).
                            formVorschau = formVorschau?.copy(second = change.position)
                        } else {
                            formVorschau?.let { (start, _) ->
                                val winkelRad = Math.toRadians(state.geometrieFuehrung.winkelGrad.toDouble())
                                val richtung = Offset(cos(winkelRad).toFloat(), sin(winkelRad).toFloat())
                                val delta = change.position - start
                                val projektion = delta.x * richtung.x + delta.y * richtung.y
                                formVorschau = start to (start + richtung * projektion)
                            }
                        }
                    },
                    onDragEnd = {
                        if (state.geometrieWerkzeug == GeometrieWerkzeug.ZIRKEL) {
                            zirkelVorschau?.let { (pivot, radius) ->
                                if (radius > 4f * pf()) {
                                    seite.hinzufuegen(
                                        FormItem(
                                            naechsteId(), FormTyp.KREIS,
                                            pivot - Offset(radius, radius), pivot + Offset(radius, radius),
                                            state.stiftFarbe, null, 4f * pf(), false
                                        )
                                    )
                                    if (state.zeigeLaenge) {
                                        val text = "%.1f cm".format(pxNachCm(radius, dichte))
                                        seite.hinzufuegen(LaengenEtikett(naechsteId(), pivot + Offset(radius + 8f * pf(), 0f), text))
                                    }
                                }
                            }
                            zirkelVorschau = null
                        } else if (!geometrieModusRotation) {
                            formVorschau?.let { (start, ende) ->
                                if ((start - ende).getDistance() > 6f * pf()) {
                                    val dreieck = istDreiecksWerkzeug(state.geometrieWerkzeug)
                                    val formTyp = when {
                                        dreieck && state.geometrieWerkzeug == GeometrieWerkzeug.GLEICHSCHENKLIG -> FormTyp.DREIECK
                                        dreieck -> FormTyp.DREIECK_RECHTS
                                        state.geometrieGestrichelt -> FormTyp.LINIE_GESTRICHELT
                                        else -> FormTyp.LINIE
                                    }
                                    seite.hinzufuegen(
                                        FormItem(
                                            naechsteId(), formTyp, start, ende,
                                            state.stiftFarbe, null, 3.5f * pf(), !dreieck && state.geometrieGestrichelt
                                        )
                                    )
                                    if (state.zeigeLaenge && !dreieck) {
                                        val text = "%.1f cm".format(pxNachCm((start - ende).getDistance(), dichte))
                                        seite.hinzufuegen(LaengenEtikett(naechsteId(), mitte(start, ende) + Offset(0f, -14f * pf()), text))
                                    }
                                }
                            }
                            formVorschau = null
                        }
                        geometrieModusRotation = false
                    },
                    onDragCancel = {
                        formVorschau = null
                        zirkelVorschau = null
                        geometrieModusRotation = false
                    }
                )

                Werkzeug.WERKZEUGKASTEN -> { /* keine Zeichen-Geste, nur Panel-Aktionen */ }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged {
                state.brettBreite = it.width
                state.brettHoehe = it.height
            }
            .drawWithContent {
                graphicsLayer.record { this@drawWithContent.drawContent() }
                drawLayer(graphicsLayer)
                state.lupePosition?.let { pos -> zeichneLupe(graphicsLayer, pos) }
            }
            // Wie im Original: Wer auf die Tafel tippt oder zu zeichnen beginnt, schließt ein
            // offenes Panel. Nur beobachten, nichts verbrauchen – das Zeichnen läuft normal weiter.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    if (state.offenesPanel != null) state.schliessePanel()
                }
            }
            // Handballen: sieht jede Berührung VOR den Werkzeugen (PointerEventPass.Initial). Liegt
            // eine Hand auf, wird ab dort gewischt und die Berührung verbraucht – ein gerade
            // begonnener Strich des Werkzeugs bricht dadurch ab, statt als Schmiererei stehen zu bleiben.
            .motionEventSpy { handballen.verarbeite(it) }
            .pointerInput(handballenRadieren, seite, state.lupeAktiv) {
                if (!handballenRadieren || state.lupeAktiv) return@pointerInput
                awaitPointerEventScope {
                    var wischt = false
                    var letzteMitte: Offset? = null
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        handballen.bildschirmBreitePx = size.width.toFloat()
                        val gedrueckt = event.changes.filter { it.pressed }
                        if (!wischt && gedrueckt.isNotEmpty() && handballen.handAufgelegt) {
                            wischt = true
                            letzteMitte = null
                        }
                        if (!wischt) continue
                        event.changes.forEach { it.consume() }
                        if (gedrueckt.isEmpty()) {
                            wischt = false
                            letzteMitte = null
                            handAnzeige = null
                            seite.radierenAbschliessen()
                            continue
                        }
                        val mitte = Offset(
                            gedrueckt.sumOf { it.position.x.toDouble() }.toFloat() / gedrueckt.size,
                            gedrueckt.sumOf { it.position.y.toDouble() }.toFloat() / gedrueckt.size
                        )
                        val p = pixelFaktorFuer(size.width.toFloat(), size.height.toFloat())
                        val spanne = gedrueckt.maxOf { (it.position - mitte).getDistance() }
                        val radius = maxOf(handballen.groessteBeruehrungPx * 0.6f, spanne + 20f * p, 45f * p)
                            .coerceAtMost(260f * p)
                        // Auch bei schnellem Wischen lückenlos: Zwischenpunkte entlang des Wegs.
                        val von = letzteMitte ?: mitte
                        val schritte = maxOf(1, kotlin.math.ceil((mitte - von).getDistance() / (radius * 0.5f)).toInt())
                        for (s in 1..schritte) {
                            val t = s.toFloat() / schritte
                            seite.radiereBeruehrte(Offset(von.x + (mitte.x - von.x) * t, von.y + (mitte.y - von.y) * t), radius, ::naechsteId, radierenStueckweise)
                        }
                        letzteMitte = mitte
                        handAnzeige = mitte to radius
                    }
                }
            }
            .then(gesteModifier)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Immer gelesen (auch wenn der Cache noch gültig ist): hält die Draw-Phase an
            // Änderungen von seite.items abonniert, damit ein neuer Strich zuverlässig ein
            // Neuzeichnen auslöst, ohne dass dafür jeder Frame den ganzen Inhalt neu aufbaut.
            val version = seite.versionsZaehler
            val seiteHash = System.identityHashCode(seite)
            val breitePx = size.width.toInt()
            val hoehePx = size.height.toInt()
            val hintergrund = seite.hintergrund.value
            val hintergrundHash = hintergrund.hashCode()
            val geteilt = seite.geteilteAnsicht.value
            val bild = blattBild
            val bildHash = System.identityHashCode(bild)
            val bilder = bilderStand
            val p = pixelFaktor

            if (ebenenCache.seiteHash != seiteHash || ebenenCache.version != version ||
                ebenenCache.breite != breitePx || ebenenCache.hoehe != hoehePx ||
                ebenenCache.hintergrundHash != hintergrundHash || ebenenCache.geteilt != geteilt ||
                ebenenCache.bildHash != bildHash || ebenenCache.bilderStand != bilder
            ) {
                eingebrannteEbene.record {
                    zeichneSeitenInhalt(seite.items, hintergrund, geteilt, bild, pfadCache)
                    pfadCache.durchgangBeenden()
                }
                ebenenCache.bildHash = bildHash
                ebenenCache.bilderStand = bilder
                ebenenCache.seiteHash = seiteHash
                ebenenCache.version = version
                ebenenCache.breite = breitePx
                ebenenCache.hoehe = hoehePx
                ebenenCache.hintergrundHash = hintergrundHash
                ebenenCache.geteilt = geteilt
            }
            drawLayer(eingebrannteEbene)

            if (seite.ausgewaehlteIds.isNotEmpty()) {
                val ausgewaehltSet = seite.ausgewaehlteIds.toHashSet()
                seite.items.forEach { item -> if (item.id in ausgewaehltSet) zeichneMarkierung(item) }
            }

            laufendeStriche.forEach { it.zeichneIn(this) }

            formVorschau?.let { (start, ende) ->
                if (state.werkzeug == Werkzeug.FORMEN) {
                    val gestrichelt = state.formTyp in gestrichelteFormen
                    zeichneItem(FormItem(-1, state.formTyp, start, ende, state.formRandFarbe, state.formFuellFarbe, state.formRandBreite * p, gestrichelt))
                } else if (state.werkzeug == Werkzeug.GEOMETRIE) {
                    val dreieck = istDreiecksWerkzeug(state.geometrieWerkzeug)
                    val formTyp = when {
                        dreieck && state.geometrieWerkzeug == GeometrieWerkzeug.GLEICHSCHENKLIG -> FormTyp.DREIECK
                        dreieck -> FormTyp.DREIECK_RECHTS
                        state.geometrieGestrichelt -> FormTyp.LINIE_GESTRICHELT
                        else -> FormTyp.LINIE
                    }
                    zeichneItem(
                        FormItem(
                            -1, formTyp, start, ende, state.stiftFarbe, null, 3.5f * p, !dreieck && state.geometrieGestrichelt
                        )
                    )
                }
            }

            zirkelVorschau?.let { (pivot, radius) ->
                if (radius > 1f) {
                    drawCircle(state.stiftFarbe, radius = radius, center = pivot, style = Stroke(width = 4f * p))
                }
                drawCircle(state.stiftFarbe.copy(alpha = 0.5f), radius = 4f * p, center = pivot)
            }

            state.lassoPfad?.let { pfad ->
                if (pfad.size > 1) {
                    val lasso = Path().apply {
                        moveTo(pfad.first().x, pfad.first().y)
                        for (i in 1 until pfad.size) lineTo(pfad[i].x, pfad[i].y)
                    }
                    drawPath(lasso, markierungsFarbe, style = Stroke(width = 2.5f * p, pathEffect = gestricheltEffekt(p)))
                }
            }

            state.auswahlRechteck?.let { (a, b) ->
                val topLeft = Offset(minOf(a.x, b.x), minOf(a.y, b.y))
                val gr = Size(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.y - b.y))
                drawRect(markierungsFarbe.copy(alpha = 0.12f), topLeft = topLeft, size = gr)
                drawRect(markierungsFarbe, topLeft = topLeft, size = gr, style = Stroke(width = 2f * p, pathEffect = gestricheltEffekt(p)))
            }

            if (state.werkzeug == Werkzeug.GEOMETRIE && state.geometrieWerkzeug != GeometrieWerkzeug.ZIRKEL) {
                zeichneGeometrieFuehrung(state.geometrieWerkzeug, geometrieZentrum(size), state.geometrieFuehrung.winkelGrad)
            }

            // Wo gerade mit der Hand gewischt wird: heller "Schwamm" als Rückmeldung.
            handAnzeige?.let { (mitte, radius) ->
                drawCircle(Color.White.copy(alpha = 0.18f), radius = radius, center = mitte)
                drawCircle(Color.White.copy(alpha = 0.55f), radius = radius, center = mitte, style = Stroke(width = 2.5f * p))
            }
        }
    }
}

/** Hintergrund, Muster, Arbeitsblatt, Trennlinie und alle Elemente einer Seite. */
private fun DrawScope.zeichneSeitenInhalt(
    items: List<BoardItem>,
    hintergrund: HintergrundStil,
    geteilt: Boolean,
    bild: ImageBitmap?,
    pfadCache: PfadCache?
) {
    val p = pixelFaktor
    drawRect(color = hintergrund.farbe)
    zeichneMuster(hintergrund.muster, hintergrund.farbe, hintergrund.abstand, hintergrund.staerke)
    if (bild != null) zeichneArbeitsblatt(bild)
    if (geteilt) {
        geradeLinie(
            Color.White.copy(alpha = 0.35f),
            Offset(size.width / 2, 0f), Offset(size.width / 2, size.height),
            2f * p, gestricheltEffekt(p), cap = StrokeCap.Butt
        )
    }
    // In der Reihenfolge des Einfügens: ein neues Kamerabild liegt vorn, was danach geschrieben wird, liegt darauf
    items.forEach { item -> zeichneItem(item, pfadCache) }
}

/** Ein Bild auf der Tafel – noch nicht geladen: heller Platzhalter mit Rahmen. */
private fun DrawScope.zeichneBild(b: BildItem) {
    val bild = Arbeitsblaetter.ausCache(b.datei)
    if (bild != null) {
        drawImage(
            bild,
            dstOffset = androidx.compose.ui.unit.IntOffset(b.position.x.roundToInt(), b.position.y.roundToInt()),
            dstSize = androidx.compose.ui.unit.IntSize(b.breite.roundToInt().coerceAtLeast(1), b.hoehe.roundToInt().coerceAtLeast(1)),
            filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium
        )
    } else {
        drawRect(Color(0x33FFFFFF), topLeft = b.position, size = Size(b.breite, b.hoehe))
        drawRect(Color(0x88FFFFFF), topLeft = b.position, size = Size(b.breite, b.hoehe), style = Stroke(2f * pixelFaktor))
    }
}

/** Arbeitsblatt möglichst groß, mittig und über der Werkzeugleiste. */
private fun DrawScope.zeichneArbeitsblatt(bild: ImageBitmap) {
    val p = pixelFaktor
    val oben = 24f * p
    val unten = 110f * p
    val platzB = size.width - 48f * p
    val platzH = size.height - oben - unten
    if (platzB <= 0f || platzH <= 0f) return
    val massstab = minOf(platzB / bild.width, platzH / bild.height)
    val b = bild.width * massstab
    val h = bild.height * massstab
    val x = (size.width - b) / 2
    val y = oben + (platzH - h) / 2
    drawRect(Color.Black.copy(alpha = 0.18f), topLeft = Offset(x + 4f * p, y + 4f * p), size = Size(b, h))
    drawImage(
        bild,
        srcOffset = IntOffset.Zero, srcSize = IntSize(bild.width, bild.height),
        dstOffset = IntOffset(x.roundToInt(), y.roundToInt()), dstSize = IntSize(b.roundToInt(), h.roundToInt()),
        filterQuality = FilterQuality.High
    )
}

/**
 * Zeichnet eine Seite in ein Bitmap (PDF, Vorschaubilder). [breite]/[hoehe] = Größe der Tafel,
 * [massstab] verkleinert das Ergebnis. Läuft auch außerhalb des UI-Threads.
 */
internal fun rendereSeite(abbild: SeitenAbbild, breite: Int, hoehe: Int, massstab: Float, bild: ImageBitmap?): Bitmap {
    val bitmap = Bitmap.createBitmap(
        maxOf(1, (breite * massstab).roundToInt()), maxOf(1, (hoehe * massstab).roundToInt()), Bitmap.Config.ARGB_8888
    )
    val leinwand = androidx.compose.ui.graphics.Canvas(bitmap.asImageBitmap())
    leinwand.scale(massstab, massstab)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, leinwand, Size(breite.toFloat(), hoehe.toFloat())) {
        zeichneSeitenInhalt(abbild.items, abbild.hintergrund, abbild.geteilt, bild, null)
    }
    return bitmap
}

private fun geometrieZentrum(groesse: Size): Offset = Offset(groesse.width * 0.5f, groesse.height * 0.28f)

private fun geometrieGriffPosition(zentrum: Offset, winkelGrad: Float, p: Float): Offset {
    val winkelRad = Math.toRadians(winkelGrad.toDouble())
    val abstand = 170f * p
    return zentrum + Offset(cos(winkelRad).toFloat() * abstand, sin(winkelRad).toFloat() * abstand)
}

private fun DrawScope.zeichneGeometrieFuehrung(werkzeug: GeometrieWerkzeug, zentrum: Offset, winkelGrad: Float) {
    val p = pixelFaktor
    rotate(degrees = winkelGrad, pivot = zentrum) {
        val farbe = Color.White.copy(alpha = 0.55f)
        when (werkzeug) {
            GeometrieWerkzeug.LINEAL -> drawRoundRect(
                farbe, topLeft = zentrum - Offset(150f, 22f) * p, size = Size(300f, 44f) * p,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * p), style = Stroke(width = 2.5f * p)
            )
            GeometrieWerkzeug.WINKELMESSER -> drawArc(
                farbe, startAngle = 180f, sweepAngle = 180f, useCenter = false,
                topLeft = zentrum - Offset(140f, 140f) * p, size = Size(280f, 280f) * p, style = Stroke(width = 2.5f * p)
            )
            GeometrieWerkzeug.ZIRKEL -> {}
            else -> {
                val dreieck = Path().apply {
                    moveTo(zentrum.x, zentrum.y - 130f * p)
                    lineTo(zentrum.x + 150f * p, zentrum.y + 90f * p)
                    lineTo(zentrum.x - 150f * p, zentrum.y + 90f * p)
                    close()
                }
                drawPath(dreieck, farbe, style = Stroke(width = 2.5f * p))
            }
        }
    }
    val griff = geometrieGriffPosition(zentrum, winkelGrad, p)
    drawCircle(Color.White, radius = 14f * p, center = griff, style = Stroke(width = 3f * p))
    drawCircle(Color.White.copy(alpha = 0.5f), radius = 5f * p, center = griff)
}

private fun DrawScope.zeichneMuster(muster: MusterTyp, basisFarbe: Color, rasterAbstand: Float = 1f, rasterStaerke: Float = 1f) {
    if (muster == MusterTyp.KEIN) return
    val helligkeit = 0.299f * basisFarbe.red + 0.587f * basisFarbe.green + 0.114f * basisFarbe.blue
    val linienFarbe = if (helligkeit > 0.5f) Color.Black.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.14f)
    // Deutlicher als die reinen Schreib-Hilfslinien: für Vorlagen, die auch inhaltlich als
    // Linien gelesen werden sollen (Notenlinien, Spielfeld, Stundenplan-Raster).
    val vorlagenFarbe = if (helligkeit > 0.5f) Color.Black.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.38f)
    // Beschriftungen (Hundertertafel, Zahlenstrahl, Karten) etwas kräftiger als die Linien.
    val textFarbe = if (helligkeit > 0.5f) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.6f)
    val p = pixelFaktor
    // Raster: Abstand und Stärke je Seite einstellbar (Faktor 1 = 48 Pixel, normale Stärke)
    val abstand = 48f * p * rasterAbstand
    when (muster) {
        MusterTyp.LINIERT -> {
            var y = abstand
            while (y < size.height) {
                drawLine(linienFarbe, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.4f * p * rasterStaerke)
                y += abstand
            }
        }
        MusterTyp.KARIERT -> {
            var x = abstand
            while (x < size.width) {
                drawLine(linienFarbe, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.2f * p * rasterStaerke)
                x += abstand
            }
            var y = abstand
            while (y < size.height) {
                drawLine(linienFarbe, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.2f * p * rasterStaerke)
                y += abstand
            }
        }
        MusterTyp.GEPUNKTET -> {
            var y = abstand
            while (y < size.height) {
                var x = abstand
                while (x < size.width) {
                    drawCircle(linienFarbe, radius = 2.2f * p * rasterStaerke, center = Offset(x, y))
                    x += abstand
                }
                y += abstand
            }
        }
        MusterTyp.NOTENLINIEN -> {
            val linienAbstand = 14f * p
            val gruppenHoehe = linienAbstand * 4
            val gruppenAbstand = 90f * p
            val randX = 50f * p
            var gruppenY = 70f * p
            while (gruppenY < size.height - gruppenHoehe) {
                for (i in 0 until 5) {
                    val y = gruppenY + i * linienAbstand
                    drawLine(vorlagenFarbe, Offset(randX, y), Offset(size.width - randX, y), strokeWidth = 1.6f * p)
                }
                gruppenY += gruppenHoehe + gruppenAbstand
            }
        }
        MusterTyp.FUSSBALLFELD -> {
            val rand = 60f * p
            val feldBreite = size.width - rand * 2
            val feldHoehe = size.height - rand * 2
            drawRect(
                color = vorlagenFarbe, topLeft = Offset(rand, rand),
                size = Size(feldBreite, feldHoehe), style = Stroke(width = 2.2f * p)
            )
            drawLine(vorlagenFarbe, Offset(size.width / 2, rand), Offset(size.width / 2, size.height - rand), strokeWidth = 2.2f * p)
            val kreisRadius = minOf(feldBreite, feldHoehe) * 0.14f
            drawCircle(vorlagenFarbe, radius = kreisRadius, center = Offset(size.width / 2, size.height / 2), style = Stroke(width = 2.2f * p))
            drawCircle(vorlagenFarbe, radius = 3f * p, center = Offset(size.width / 2, size.height / 2))
            val strafraumHoehe = feldHoehe * 0.5f
            val strafraumTiefe = feldBreite * 0.14f
            drawRect(
                color = vorlagenFarbe,
                topLeft = Offset(rand, size.height / 2 - strafraumHoehe / 2),
                size = Size(strafraumTiefe, strafraumHoehe), style = Stroke(width = 2.2f * p)
            )
            drawRect(
                color = vorlagenFarbe,
                topLeft = Offset(size.width - rand - strafraumTiefe, size.height / 2 - strafraumHoehe / 2),
                size = Size(strafraumTiefe, strafraumHoehe), style = Stroke(width = 2.2f * p)
            )
        }
        MusterTyp.STUNDENPLAN -> {
            val randX = 50f * p; val randY = 50f * p
            val breiteGesamt = size.width - randX * 2
            val hoeheGesamt = size.height - randY * 2
            val spalten = 6
            val zeilen = 7
            for (i in 0..spalten) {
                val x = randX + breiteGesamt * i / spalten
                drawLine(
                    vorlagenFarbe, Offset(x, randY), Offset(x, randY + hoeheGesamt),
                    strokeWidth = (if (i == 0 || i == spalten) 2.2f else 1.4f) * p
                )
            }
            for (i in 0..zeilen) {
                val y = randY + hoeheGesamt * i / zeilen
                drawLine(
                    vorlagenFarbe, Offset(randX, y), Offset(randX + breiteGesamt, y),
                    strokeWidth = (if (i <= 1 || i == zeilen) 2.2f else 1.4f) * p
                )
            }
        }
        MusterTyp.LINEATUR_1 -> zeichneLineatur(42f * p, vorlagenFarbe, linienFarbe, p)
        MusterTyp.LINEATUR_2 -> zeichneLineatur(28f * p, vorlagenFarbe, linienFarbe, p)
        MusterTyp.LINEATUR_3 -> zeichneLineatur(26f * p, vorlagenFarbe, linienFarbe, p, nurGrundlinie = true)
        MusterTyp.HUNDERTERTAFEL -> zeichneHundertertafel(vorlagenFarbe, textFarbe, p)
        MusterTyp.ZAHLENSTRAHL -> zeichneZahlenstrahl(vorlagenFarbe, textFarbe, p)
        MusterTyp.KARTE_DEUTSCHLAND, MusterTyp.KARTE_HAMBURG, MusterTyp.KARTE_WELT ->
            zeichneKarte(muster, vorlagenFarbe, textFarbe, p)
        MusterTyp.KEIN -> Unit
    }
}

private val gestrichelteFormen = setOf(
    FormTyp.LINIE_GESTRICHELT, FormTyp.PFEIL_GESTRICHELT,
    FormTyp.DOPPELPFEIL_GESTRICHELT, FormTyp.FREIHANDPFEIL_GESTRICHELT
)

/** Winkeldreieck, rechtwinkliges und gleichschenkliges Geometrie-Werkzeug zeichnen ein echtes
 *  Dreieck (frei aufgezogen), alle anderen Geometrie-Werkzeuge eine winkel-eingerastete Linie. */
private fun istDreiecksWerkzeug(werkzeug: GeometrieWerkzeug): Boolean = werkzeug == GeometrieWerkzeug.WINKELDREIECK ||
    werkzeug == GeometrieWerkzeug.RECHTWINKLIG || werkzeug == GeometrieWerkzeug.GLEICHSCHENKLIG

private fun DrawScope.zeichneItem(item: BoardItem, pfadCache: PfadCache? = null) {
    when (item) {
        is StrichItem -> zeichneStrich(item, pfadCache)
        is FormItem -> zeichneForm(item)
        is LaengenEtikett -> {
            val p = pixelFaktor
            val etikettPinsel = etikettPinselJeThread.get()!!
            etikettPinsel.textSize = 30f * p
            etikettPinsel.setShadowLayer(4f * p, 0f, 0f, android.graphics.Color.BLACK)
            drawContext.canvas.nativeCanvas.drawText(item.text, item.position.x, item.position.y, etikettPinsel)
        }
        is TextItem -> zeichneText(item)
        is StempelItem -> zeichneStempel(item)
        is BildItem -> zeichneBild(item)
    }
}

private fun DrawScope.zeichneStrich(strich: StrichItem, pfadCache: PfadCache?) {
    if (strich.punkte.size < 2) {
        strich.punkte.firstOrNull()?.let { drawCircle(strich.farbe, radius = strich.breite / 2, center = it) }
        return
    }
    drawPath(
        pfadCache?.pfadFuer(strich) ?: glatterPfad(strich.punkte), strich.farbe,
        style = Stroke(
            width = strich.breite, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round,
            pathEffect = if (strich.gestrichelt) strichelungFuer(strich.breite, pixelFaktor) else null
        )
    )
}

/** Zieht statt roher Eck-zu-Eck-Linien eine quadratische Kurve durch die Mittelpunkte jedes
 *  Punktpaares (Perry-Kaplan-Glättung) – dadurch wirken Freihandkreise & Rundungen als
 *  durchgängige Bewegung statt als Polygon aus vielen kleinen Geraden, ganz ohne zusätzliche
 *  Punkte einsammeln zu müssen. */
private fun glatterPfad(punkte: List<Offset>): Path {
    val pfad = Path()
    pfad.moveTo(punkte.first().x, punkte.first().y)
    if (punkte.size == 2) {
        pfad.lineTo(punkte[1].x, punkte[1].y)
        return pfad
    }
    for (i in 1 until punkte.size - 1) {
        val aktuell = punkte[i]
        val naechster = punkte[i + 1]
        val mitte = Offset((aktuell.x + naechster.x) / 2f, (aktuell.y + naechster.y) / 2f)
        pfad.quadraticTo(aktuell.x, aktuell.y, mitte.x, mitte.y)
    }
    val letzter = punkte.last()
    pfad.lineTo(letzter.x, letzter.y)
    return pfad
}

private fun DrawScope.zeichneMarkierung(item: BoardItem) {
    val p = pixelFaktor
    val (min, max) = item.begrenzendesRechteck()
    val polster = 10f * p
    drawRoundRect(
        markierungsFarbe,
        topLeft = min - Offset(polster, polster),
        size = Size((max.x - min.x) + polster * 2, (max.y - min.y) + polster * 2),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * p),
        style = Stroke(width = 2.5f * p, pathEffect = gestricheltEffekt(p))
    )
    if (item is BildItem) {
        val ecke = Offset(max.x + polster, max.y + polster)
        drawCircle(Color.White, radius = BILD_ANFASSER * p, center = ecke)
        drawCircle(markierungsFarbe, radius = BILD_ANFASSER * p, center = ecke, style = Stroke(3f * p))
        drawLine(markierungsFarbe, ecke + Offset(-7f * p, -7f * p), ecke + Offset(7f * p, 7f * p), strokeWidth = 3f * p)
    }
}

/** Radius des Anfassers zum Größerziehen eines Bildes (Vorbild-Pixel). */
private const val BILD_ANFASSER = 22f

/**
 * Zeichnet eine Form – mit weggewischten Stellen in einer eigenen Ebene, in der diese Stellen
 * danach ausgestanzt werden (BlendMode.Clear wirkt so nur auf die Form, nicht auf die Tafel).
 */
private fun DrawScope.zeichneForm(form: FormItem) {
    if (form.radiert.isEmpty()) {
        zeichneFormInhalt(form)
        return
    }
    val (a, b) = form.begrenzendesRechteck()
    val rand = maxOf(form.randBreite * 4f, 40f * pixelFaktor)
    drawContext.canvas.saveLayer(Rect(a.x - rand, a.y - rand, b.x + rand, b.y + rand), androidx.compose.ui.graphics.Paint())
    zeichneFormInhalt(form)
    form.radiert.forEach { drawCircle(Color.Black, radius = it.radius, center = it.mitte, blendMode = BlendMode.Clear) }
    drawContext.canvas.restore()
}

private fun DrawScope.zeichneFormInhalt(form: FormItem) {
    val topLeft = Offset(minOf(form.start.x, form.ende.x), minOf(form.start.y, form.ende.y))
    val w = kotlin.math.abs(form.ende.x - form.start.x)
    val h = kotlin.math.abs(form.ende.y - form.start.y)
    val randStil = Stroke(
        width = form.randBreite, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round,
        pathEffect = if (form.gestrichelt) strichelungFuer(form.randBreite, pixelFaktor) else null
    )

    fun fuelleUndZeichne(pfad: Path) {
        form.fuellFarbe?.let { drawPath(pfad, it) }
        drawPath(pfad, form.randFarbe, style = randStil)
    }

    when (form.typ) {
        FormTyp.KREIS -> {
            val r = minOf(w, h) / 2
            val mittelpunkt = Offset(topLeft.x + w / 2, topLeft.y + h / 2)
            form.fuellFarbe?.let { drawCircle(it, radius = r, center = mittelpunkt) }
            drawCircle(form.randFarbe, radius = r, center = mittelpunkt, style = randStil)
        }
        FormTyp.ELLIPSE -> {
            form.fuellFarbe?.let { drawOval(it, topLeft = topLeft, size = Size(w, h)) }
            drawOval(form.randFarbe, topLeft = topLeft, size = Size(w, h), style = randStil)
        }
        FormTyp.QUADRAT -> {
            form.fuellFarbe?.let { drawRect(it, topLeft = topLeft, size = Size(w, h)) }
            drawRect(form.randFarbe, topLeft = topLeft, size = Size(w, h), style = randStil)
        }
        FormTyp.ABGERUNDET -> {
            val rund = androidx.compose.ui.geometry.CornerRadius(minOf(w, h) * 0.18f)
            form.fuellFarbe?.let { drawRoundRect(it, topLeft = topLeft, size = Size(w, h), cornerRadius = rund) }
            drawRoundRect(form.randFarbe, topLeft = topLeft, size = Size(w, h), cornerRadius = rund, style = randStil)
        }
        FormTyp.DREIECK_RECHTS -> fuelleUndZeichne(Path().apply {
            moveTo(topLeft.x, topLeft.y + h); lineTo(topLeft.x, topLeft.y); lineTo(topLeft.x + w, topLeft.y + h); close()
        })
        FormTyp.DREIECK -> fuelleUndZeichne(Path().apply {
            moveTo(topLeft.x + w / 2, topLeft.y); lineTo(topLeft.x + w, topLeft.y + h); lineTo(topLeft.x, topLeft.y + h); close()
        })
        FormTyp.SECHSECK -> fuelleUndZeichne(vieleckPfad(topLeft, w, h, 6))
        FormTyp.FUENFECK -> fuelleUndZeichne(vieleckPfad(topLeft, w, h, 5))
        FormTyp.STERN -> fuelleUndZeichne(sternPfad(topLeft, w, h))
        FormTyp.WELLE -> drawPath(wellenPfad(topLeft, w, h), form.randFarbe, style = randStil)
        FormTyp.LINIE, FormTyp.LINIE_GESTRICHELT -> geradeLinie(form.randFarbe, form.start, form.ende, form.randBreite, randStil.pathEffect)
        FormTyp.PFEIL, FormTyp.PFEIL_GESTRICHELT -> zeichnePfeil(form.start, form.ende, form.randFarbe, form.randBreite, false, randStil)
        FormTyp.DOPPELPFEIL, FormTyp.DOPPELPFEIL_GESTRICHELT -> zeichnePfeil(form.start, form.ende, form.randFarbe, form.randBreite, true, randStil)
        FormTyp.FREIHANDPFEIL, FormTyp.FREIHANDPFEIL_GESTRICHELT -> {
            val kontrolle = mitte(form.start, form.ende) + Offset(-(form.ende.y - form.start.y), (form.ende.x - form.start.x)) * 0.2f
            val pfad = Path().apply {
                moveTo(form.start.x, form.start.y)
                quadraticTo(kontrolle.x, kontrolle.y, form.ende.x, form.ende.y)
            }
            drawPath(pfad, form.randFarbe, style = randStil)
            zeichnePfeilspitze(form.ende, kontrolle, form.randFarbe, form.randBreite)
        }
    }
}

private fun DrawScope.zeichnePfeil(start: Offset, ende: Offset, farbe: Color, breite: Float, doppelt: Boolean, stil: Stroke) {
    geradeLinie(farbe, start, ende, breite, stil.pathEffect)
    zeichnePfeilspitze(ende, start, farbe, breite)
    if (doppelt) zeichnePfeilspitze(start, ende, farbe, breite)
}

private fun DrawScope.zeichnePfeilspitze(spitze: Offset, ansatz: Offset, farbe: Color, breite: Float) {
    val laenge = 10f * pixelFaktor + breite
    val winkel = atan2(spitze.y - ansatz.y, spitze.x - ansatz.x)
    val a1 = winkel + Math.PI.toFloat() * 0.78f
    val a2 = winkel - Math.PI.toFloat() * 0.78f
    drawLine(farbe, spitze, spitze + Offset(cos(a1) * laenge, sin(a1) * laenge), strokeWidth = breite, cap = StrokeCap.Round)
    drawLine(farbe, spitze, spitze + Offset(cos(a2) * laenge, sin(a2) * laenge), strokeWidth = breite, cap = StrokeCap.Round)
}

private fun vieleckPfad(topLeft: Offset, w: Float, h: Float, ecken: Int): Path {
    val cx = topLeft.x + w / 2; val cy = topLeft.y + h / 2; val r = minOf(w, h) / 2
    return Path().apply {
        for (i in 0 until ecken) {
            val winkel = -Math.PI / 2 + i * (2 * Math.PI / ecken)
            val x = cx + r * cos(winkel).toFloat(); val y = cy + r * sin(winkel).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

private fun sternPfad(topLeft: Offset, w: Float, h: Float): Path {
    val cx = topLeft.x + w / 2; val cy = topLeft.y + h / 2
    val rAussen = minOf(w, h) / 2; val rInnen = rAussen * 0.42f
    return Path().apply {
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) rAussen else rInnen
            val winkel = -Math.PI / 2 + i * (Math.PI / 5)
            val x = cx + r * cos(winkel).toFloat(); val y = cy + r * sin(winkel).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

private fun wellenPfad(topLeft: Offset, w: Float, h: Float): Path {
    val y = topLeft.y + h / 2
    return Path().apply {
        moveTo(topLeft.x, y)
        cubicTo(topLeft.x + w * 0.2f, topLeft.y, topLeft.x + w * 0.3f, topLeft.y + h, topLeft.x + w * 0.5f, y)
        cubicTo(topLeft.x + w * 0.7f, topLeft.y, topLeft.x + w * 0.8f, topLeft.y + h, topLeft.x + w, y)
    }
}

private fun DrawScope.zeichneLupe(graphicsLayer: GraphicsLayer, position: Offset) {
    val p = pixelFaktor
    val radius = 90f * p
    clipPath(Path().apply { addOval(Rect(center = position, radius = radius)) }) {
        scale(2.2f, pivot = position) {
            drawLayer(graphicsLayer)
        }
    }
    drawCircle(Color.White, radius = radius, center = position, style = Stroke(width = 5f * p))
    drawCircle(Color.Black.copy(alpha = 0.35f), radius = radius, center = position, style = Stroke(width = 1.5f * p))
}
