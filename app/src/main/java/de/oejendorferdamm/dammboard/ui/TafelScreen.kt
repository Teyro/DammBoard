package de.oejendorferdamm.dammboard.ui

import de.oejendorferdamm.dammboard.ui.schatten
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import de.oejendorferdamm.dammboard.model.AnimationsModus
import de.oejendorferdamm.dammboard.ui.canvas.TafelCanvas
import de.oejendorferdamm.dammboard.ui.spiel.TafelFussball
import de.oejendorferdamm.dammboard.ui.spiel.EmojiUeberraschung
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableLongStateOf
import de.oejendorferdamm.dammboard.ui.toolbar.TafelBedienung
import de.oejendorferdamm.dammboard.ui.toolbar.ExtraAktion
import de.oejendorferdamm.dammboard.ui.toolbar.helferFuer
import de.oejendorferdamm.dammboard.ui.helfer.HelferEbene
import de.oejendorferdamm.dammboard.model.abbild
import java.io.File
import de.oejendorferdamm.dammboard.ui.toolbar.faengtBeruehrungen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Wie lange der Hinweis "neue Version installiert" höchstens stehen bleibt. */
private const val NEUIGKEITEN_ANZEIGE_MS = 10_000L

/**
 * Bildschirm der Tafel: Zeichenfläche plus komplette Bedienung darüber. Die Zeichenfläche
 * rechnet in echten Bildschirmpixeln; alles darüber wird im Maßstab der Original-App
 * dargestellt (siehe Skalierung.kt).
 */
@Composable
fun TafelScreen(
    state: TafelState,
    animationsModus: AnimationsModus,
    oberflaechenFaktor: Float,
    zeichenPraezision: Float,
    handballenRadieren: Boolean,
    handballenEmpfindlichkeit: Float,
    radierenStueckweise: Boolean,
    zeigeUpdatePunkt: Boolean,
    neuigkeiten: String?,
    onNeuigkeitenGelesen: () -> Unit,
    onSchliessenApp: () -> Unit,
    onOeffneEinstellungen: () -> Unit,
    onIServAnfrage: (Bitmap) -> Unit,
    tafelWirdGesichert: Boolean,
    onIServPdf: (File) -> Unit,
    /** true = aus dem Schul-Ordner (Vorlagen), false = aus IServ. */
    onIServOeffnen: (Boolean) -> Unit,
    /** Alte Tafel (.ubmx2) aus der Dateiauswahl übernehmen und öffnen */
    onAlteTafel: () -> Unit = {},
    onTafeln: () -> Unit = {},
    ueberraschungen: Boolean = false,
    /** Tafeln-Ordner: dort kann „ueberraschung.mp4“ liegen (Easter Egg, siehe KritzelVideo). */
    videoOrdner: android.net.Uri? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var zeigeBeendenAbfrage by remember { mutableStateOf(false) }
    var zeigeSpiel by remember { mutableStateOf(false) }
    var zeigeSpieleMenue by remember { mutableStateOf(false) }
    var zeigeKamera by remember { mutableStateOf(false) }
    // Easter Egg: fünfmal schnell auf den Würfel → Kritzel-Kästchen mit Video
    var zeigeKritzelVideo by remember { mutableStateOf(false) }
    var wuerfelTipps by remember { mutableStateOf(0) }
    var wuerfelWarten by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    // Die Zurück-Taste (viele Boards haben sie am Rahmen) schließt erst Panel/Lupe und fragt dann
    // nach – vorher beendete sie die App sofort, und der ganze Tafelinhalt war weg.
    var pdfFortschritt by remember { mutableStateOf<String?>(null) }
    var pdfDatei by remember { mutableStateOf<File?>(null) }
    var zeigeBlattQuelle by remember { mutableStateOf(false) }
    var zeigeSchulCloud by remember { mutableStateOf(false) }
    var zeigeMenue by remember { mutableStateOf(false) }
    var blattLaedt by remember { mutableStateOf(false) }

    BackHandler {
        when {
            zeigeBeendenAbfrage -> zeigeBeendenAbfrage = false
            zeigeMenue -> zeigeMenue = false
            zeigeSchulCloud -> zeigeSchulCloud = false
            pdfDatei != null -> pdfDatei = null
            zeigeBlattQuelle -> zeigeBlattQuelle = false
            state.textEingabe != null -> state.textEingabe = null
            state.zeigeSeitenUebersicht -> state.zeigeSeitenUebersicht = false
            state.vorhang != null -> state.vorhang = null
            state.offeneHelfer.isNotEmpty() -> state.offeneHelfer.removeAt(state.offeneHelfer.lastIndex)
            zeigeKritzelVideo -> zeigeKritzelVideo = false
            zeigeSpiel -> zeigeSpiel = false
            zeigeKamera -> zeigeKamera = false
            zeigeSpieleMenue -> zeigeSpieleMenue = false
            state.offenesPanel != null -> state.schliessePanel()
            state.lupeAktiv -> state.lupeAktiv = false
            else -> zeigeBeendenAbfrage = true
        }
    }

    // Nur auf Android 9 und älter gebraucht: ab Android 10 übernimmt Scoped Storage das Speichern
    // ohne Berechtigungsdialog (siehe Speichern.kt).
    var ausstehendeSpeicherung by remember { mutableStateOf<Pair<AufnahmeZweck, Bitmap>?>(null) }
    val speicherErlaubnisLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { gewaehrt ->
        val anstehend = ausstehendeSpeicherung
        ausstehendeSpeicherung = null
        if (gewaehrt && anstehend != null) {
            fuehreSpeicherungAus(anstehend.first, anstehend.second, context, scope)
        } else if (!gewaehrt) {
            Toast.makeText(context, "Ohne Speicherberechtigung kann das Bild nicht gespeichert werden", Toast.LENGTH_LONG).show()
        }
    }

    fun starteSpeicherung(zweck: AufnahmeZweck, bitmap: Bitmap) {
        val brauchtErlaubnis = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (brauchtErlaubnis) {
            ausstehendeSpeicherung = zweck to bitmap
            speicherErlaubnisLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            fuehreSpeicherungAus(zweck, bitmap, context, scope)
        }
    }

    // Arbeitsblatt vom Gerät oder USB-Stick (Android-Dateiauswahl)
    val blattAuswahl = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        blattLaedt = true
        scope.launch {
            try {
                state.arbeitsblaetterEinfuegen(Arbeitsblaetter.importiere(context, uri))
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Datei konnte nicht geöffnet werden", Toast.LENGTH_LONG).show()
            } catch (e: OutOfMemoryError) {
                Toast.makeText(context, "Die Datei ist zu groß für dieses Board", Toast.LENGTH_LONG).show()
            }
            blattLaedt = false
        }
    }

    // PDF in "Downloads" speichern: auf Android 8/9 vorher nach der Speicherberechtigung fragen.
    fun pdfSpeichern(datei: File) {
        scope.launch {
            val uri = speicherePdfInDownloads(context, datei)
            Toast.makeText(
                context,
                if (uri != null) "PDF gespeichert: Download/DammBoard/${datei.name}" else "Speichern fehlgeschlagen",
                Toast.LENGTH_LONG
            ).show()
        }
    }
    var wartendesPdf by remember { mutableStateOf<File?>(null) }
    val pdfErlaubnis = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val datei = wartendesPdf
        wartendesPdf = null
        if (ok && datei != null) pdfSpeichern(datei)
        else if (!ok) Toast.makeText(context, "Ohne Speicherberechtigung kann das PDF nicht gespeichert werden", Toast.LENGTH_LONG).show()
    }

    fun extra(aktion: ExtraAktion) {
        when (aktion) {
            ExtraAktion.PDF -> {
                val seiten = state.seiten.map { it.abbild() }
                pdfFortschritt = "PDF wird erstellt …"
                scope.launch {
                    try {
                        pdfDatei = erstellePdf(context, seiten, state.brettBreite, state.brettHoehe) { fertig ->
                            pdfFortschritt = "PDF wird erstellt … Seite $fertig von ${seiten.size}"
                        }
                    } catch (e: Throwable) {
                        Toast.makeText(context, "PDF konnte nicht erstellt werden", Toast.LENGTH_LONG).show()
                    }
                    pdfFortschritt = null
                }
            }
            ExtraAktion.ARBEITSBLATT -> zeigeBlattQuelle = true
            ExtraAktion.ABDECKEN -> state.vorhang = if (state.vorhang == null) 0.15f else null
            ExtraAktion.TAFELN -> onTafeln()
            ExtraAktion.SCHULCLOUD -> zeigeSchulCloud = true
            else -> helferFuer(aktion)?.let { art ->
                if (art in state.offeneHelfer) state.offeneHelfer.remove(art) else state.offeneHelfer.add(art)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        TafelCanvas(
            state = state,
            modifier = Modifier.fillMaxSize(),
            zeichenPraezision = zeichenPraezision,
            handballenRadieren = handballenRadieren,
            handballenEmpfindlichkeit = handballenEmpfindlichkeit,
            radierenStueckweise = radierenStueckweise
        ) { zweck, bitmap ->
            when (zweck) {
                AufnahmeZweck.SPEICHERN, AufnahmeZweck.TEILEN -> starteSpeicherung(zweck, bitmap)
                AufnahmeZweck.ISERV -> onIServAnfrage(bitmap)
            }
        }

        VorbildRaster(faktor = oberflaechenFaktor, leisteMussPassen = true) {
            Box(Modifier.fillMaxSize()) {
                Vorhang(state)
                AuswahlAktionen(state)
                HelferEbene(state)
                TafelBedienung(
                    state = state,
                    animationsModus = animationsModus,
                    zeigeUpdatePunkt = zeigeUpdatePunkt,
                    onSchliessen = { zeigeBeendenAbfrage = true },
                    onMenu = { state.schliessePanel(); zeigeSpieleMenue = false; zeigeMenue = !zeigeMenue },
                    onTeilen = { state.aufnahmeAnfrage = AufnahmeZweck.TEILEN },
                    onSpiel = {
                        // Erst kurz abwarten, ob noch weitere Tipper kommen (fünfmal schnell = Easter Egg)
                        wuerfelWarten?.cancel()
                        wuerfelTipps++
                        if (wuerfelTipps >= 5 && ueberraschungen) {
                            wuerfelTipps = 0
                            state.schliessePanel()
                            zeigeKritzelVideo = true
                        } else {
                            wuerfelWarten = scope.launch {
                                // Testversion: längeres Fenster – „adb input tap“ braucht im Emulator ~0,7 s pro Tipper
                                delay(if (de.oejendorferdamm.dammboard.BuildConfig.DEBUG) 1500 else 450)
                                wuerfelTipps = 0
                                if (!zeigeKritzelVideo) {
                                    state.schliessePanel()
                                    zeigeSpieleMenue = !zeigeSpieleMenue
                                }
                            }
                        }
                    },
                    onKamera = { state.schliessePanel(); zeigeSpieleMenue = false; zeigeKamera = true },
                    onIServ = { state.aufnahmeAnfrage = AufnahmeZweck.ISERV },
                    onExtra = ::extra
                )

                SeitenUebersicht(state)
                TextEingabeDialog(state)

                if (state.frageAlleSeitenLoeschen) {
                    AuswahlDialog(
                        titel = "Alle Seiten löschen?",
                        text = "Alle ${state.seiten.size} Seiten dieser Tafel werden gelöscht. Danach gibt es wieder eine leere Seite.",
                        optionen = listOf("Ja, alle Seiten löschen" to { state.frageAlleSeitenLoeschen = false; state.neueTafel() }),
                        onSchliessen = { state.frageAlleSeitenLoeschen = false }
                    )
                }

                if (zeigeBlattQuelle) {
                    AuswahlDialog(
                        titel = "Arbeitsblatt öffnen",
                        text = "PDF oder Bild als Hintergrund. Jede PDF-Seite wird eine eigene Tafelseite – darauf kann ganz normal geschrieben werden.",
                        optionen = listOf(
                            "Vom Board oder USB-Stick" to {
                                zeigeBlattQuelle = false
                                try {
                                    blattAuswahl.launch(arrayOf("application/pdf", "image/*"))
                                } catch (e: android.content.ActivityNotFoundException) {
                                    Toast.makeText(context, "Auf diesem Board gibt es keine Dateiauswahl", Toast.LENGTH_LONG).show()
                                }
                            },
                            "Aus IServ" to {
                                zeigeBlattQuelle = false
                                onIServOeffnen(false)
                            },
                            "Alte Tafel (.ubmx2)" to {
                                zeigeBlattQuelle = false
                                onAlteTafel()
                            },
                            "Vorlagen der Schule" to {
                                zeigeBlattQuelle = false
                                onIServOeffnen(true)
                            },
                            "Schul-Cloud (Fächer und Klassen, mit Vorschau)" to {
                                zeigeBlattQuelle = false
                                zeigeSchulCloud = true
                            }
                        ),
                        onSchliessen = { zeigeBlattQuelle = false }
                    )
                }

                pdfDatei?.let { datei ->
                    AuswahlDialog(
                        titel = "PDF ist fertig",
                        text = "${state.seiten.size} ${if (state.seiten.size == 1) "Seite" else "Seiten"} · ${datei.name}",
                        optionen = listOf(
                            "In Downloads speichern" to {
                                pdfDatei = null
                                val brauchtErlaubnis = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                                if (brauchtErlaubnis) {
                                    wartendesPdf = datei
                                    pdfErlaubnis.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                } else {
                                    pdfSpeichern(datei)
                                }
                            },
                            "Teilen …" to {
                                pdfDatei = null
                                teilePdf(context, datei)
                            },
                            "In IServ speichern" to {
                                pdfDatei = null
                                onIServPdf(datei)
                            }
                        ),
                        onSchliessen = { pdfDatei = null }
                    )
                }

                pdfFortschritt?.let { WarteHinweis(it) }
                if (blattLaedt) WarteHinweis("Arbeitsblatt wird geöffnet …")

                // Tafelspiel liegt über allem und fängt alle Berührungen ab; die Tafel darunter
                // bleibt unverändert erhalten.
                if (zeigeSpieleMenue) {
                    de.oejendorferdamm.dammboard.ui.spiel.SpieleMenue(
                        onWahl = { spiel ->
                            zeigeSpieleMenue = false
                            when (spiel) {
                                de.oejendorferdamm.dammboard.ui.spiel.Spiel.FUSSBALL -> zeigeSpiel = true
                                de.oejendorferdamm.dammboard.ui.spiel.Spiel.WOERTER -> extra(ExtraAktion.WOERTER)
                                de.oejendorferdamm.dammboard.ui.spiel.Spiel.NACHSPUREN -> extra(ExtraAktion.NACHSPUREN)
                                de.oejendorferdamm.dammboard.ui.spiel.Spiel.WUERFEL -> extra(ExtraAktion.WUERFEL)
                            }
                        },
                        onSchliessen = { zeigeSpieleMenue = false }
                    )
                }
                if (zeigeMenue) {
                    HauptMenue(
                        zeigeUpdatePunkt = zeigeUpdatePunkt,
                        onSchliessen = { zeigeMenue = false },
                        onOeffnen = { zeigeMenue = false; zeigeSchulCloud = true },
                        onPdf = { zeigeMenue = false; extra(ExtraAktion.PDF) },
                        onTafeln = { zeigeMenue = false; onTafeln() },
                        onEinstellungen = { zeigeMenue = false; onOeffneEinstellungen() }
                    )
                }
                if (zeigeSchulCloud) {
                    de.oejendorferdamm.dammboard.ui.filemanager.SchulCloud(
                        board = "",
                        onBild = { datei, b, h -> zeigeSchulCloud = false; state.bildEinfuegen(datei, b, h) },
                        onSchliessen = { zeigeSchulCloud = false },
                        onQuelle = { q ->
                            zeigeSchulCloud = false
                            when (q) {
                                de.oejendorferdamm.dammboard.ui.filemanager.Quelle.ISERV -> onIServOeffnen(false)
                                de.oejendorferdamm.dammboard.ui.filemanager.Quelle.VORLAGEN -> onIServOeffnen(true)
                                de.oejendorferdamm.dammboard.ui.filemanager.Quelle.ALT -> onAlteTafel()
                                else -> try {
                                    // USB-Stick und interner Speicher: die Dateiauswahl des Systems (PDF oder Bild)
                                    blattAuswahl.launch(arrayOf("application/pdf", "image/*"))
                                } catch (e: android.content.ActivityNotFoundException) {
                                    Toast.makeText(context, "Auf diesem Board gibt es keine Dateiauswahl", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    )
                }
                state.bildZuschneiden?.let { alt ->
                    de.oejendorferdamm.dammboard.ui.kamera.BildZuschneiden(
                        datei = alt.datei,
                        onFertig = { neu, b, h ->
                            // gleiche Stelle und Breite, Höhe nach dem neuen Seitenverhältnis
                            state.seite.ersetze(alt, alt.copy(datei = neu, hoehe = alt.breite * h / b.coerceAtLeast(1)))
                            state.bildZuschneiden = null
                        },
                        onAbbrechen = { state.bildZuschneiden = null }
                    )
                }
                if (zeigeKamera) {
                    de.oejendorferdamm.dammboard.ui.kamera.DokumentKamera(
                        onAufDieTafel = { datei, breite, hoehe ->
                            zeigeKamera = false
                            state.bildEinfuegen(datei, breite, hoehe)
                        },
                        onSchliessen = { zeigeKamera = false }
                    )
                }
                if (zeigeSpiel) {
                    TafelFussball(onSchliessen = { zeigeSpiel = false })
                }

                if (zeigeKritzelVideo) {
                    de.oejendorferdamm.dammboard.ui.spiel.KritzelVideo(
                        bewegt = animationsModus != AnimationsModus.PERFORMANCE,
                        videoOrdner = videoOrdner,
                        onFertig = { zeigeKritzelVideo = false }
                    )
                }

                // Emoji-Überraschung: nur, wenn eine Weile nicht gemalt wurde
                val letzteAenderung = remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(state) {
                    snapshotFlow { state.aktiveSeite to state.seite.versionsZaehler }.collect { letzteAenderung.longValue = System.currentTimeMillis() }
                }
                EmojiUeberraschung(
                    aktiv = ueberraschungen && !zeigeSpiel && !zeigeKritzelVideo,
                    letzteAenderung = { letzteAenderung.longValue },
                    jetztZeigen = state.ueberraschungJetzt,
                    onGezeigt = { state.ueberraschungJetzt = false }
                )

                if (neuigkeiten != null) {
                    NeuigkeitenHinweis(
                        text = neuigkeiten,
                        onSchliessen = onNeuigkeitenGelesen,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }

                if (zeigeBeendenAbfrage) {
                    BeendenAbfrage(
                        gesichert = tafelWirdGesichert,
                        onAbbrechen = { zeigeBeendenAbfrage = false },
                        onBeenden = {
                            zeigeBeendenAbfrage = false
                            onSchliessenApp()
                        }
                    )
                }
            }
        }
    }
}

/**
 * Sicherheitsabfrage vor dem Beenden. Bewusst kein System-Dialog: der würde je nach
 * Android-Version anders aussehen und nicht mit der Oberfläche mitwachsen.
 */
@Composable
private fun BeendenAbfrage(gesichert: Boolean, onAbbrechen: () -> Unit, onBeenden: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .pointerInput(Unit) { detectTapGestures { onAbbrechen() } },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .schatten(12.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White)
                .faengtBeruehrungen()
                .padding(36.dp)
        ) {
            Text("DammBoard beenden?", color = Color(0xFF2B2B2B), fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            Text(
                if (gesichert) {
                    "Willst du das Programm wirklich beenden? Die Tafel ist automatisch gesichert und beim nächsten Start wieder da."
                } else {
                    "Willst du das Programm wirklich beenden? Nicht gespeicherte Tafelbilder gehen dabei verloren."
                },
                color = Color(0xFF555555), fontSize = 24.sp, lineHeight = 32.sp
            )
            Spacer(Modifier.height(30.dp))
            Row(
                modifier = Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                DialogKnopf("Abbrechen", hervorgehoben = false, onClick = onAbbrechen)
                DialogKnopf("Beenden", hervorgehoben = true, onClick = onBeenden)
            }
        }
    }
}

@Composable
private fun DialogKnopf(text: String, hervorgehoben: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(40.dp))
            .background(if (hervorgehoben) Color(0xFFC62828) else Color(0xFFEBEBEB))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 34.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (hervorgehoben) Color.White else Color(0xFF333333),
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Kurzer Hinweis oben nach einem Update: zeigt, dass die neue Version wirklich läuft. Schließt
 * sich beim Antippen oder nach ein paar Sekunden von selbst.
 */
@Composable
private fun NeuigkeitenHinweis(text: String, onSchliessen: () -> Unit, modifier: Modifier = Modifier) {
    val aktuellesSchliessen by rememberUpdatedState(onSchliessen)
    // Nach 10 Sekunden blendet sich der Hinweis von selbst aus; ein schmaler Balken zeigt, wie lange noch
    val fortschritt = remember(text) { androidx.compose.animation.core.Animatable(0f) }
    var sichtbar by remember(text) { mutableStateOf(true) }
    LaunchedEffect(text) {
        fortschritt.animateTo(1f, androidx.compose.animation.core.tween(NEUIGKEITEN_ANZEIGE_MS.toInt(), easing = androidx.compose.animation.core.LinearEasing))
        sichtbar = false
        delay(450)
        aktuellesSchliessen()
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = sichtbar,
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(400)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .padding(top = 24.dp)
                .widthIn(max = 1100.dp)
                .schatten(8.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .clickable(role = Role.Button) { sichtbar = false; aktuellesSchliessen() }
        ) {
            androidx.compose.foundation.layout.Column {
                Text(text, color = Color(0xFF2B2B2B), fontSize = 22.sp, lineHeight = 30.sp, modifier = Modifier.padding(horizontal = 30.dp, vertical = 18.dp))
                Box(Modifier.fillMaxWidth().height(5.dp).background(Color(0xFFE6ECE8))) {
                    Box(Modifier.fillMaxWidth(fortschritt.value).fillMaxHeight().background(Color(0xFF5E8C6A)))
                }
            }
        }
    }
}

private fun fuehreSpeicherungAus(zweck: AufnahmeZweck, bitmap: Bitmap, context: Context, scope: CoroutineScope) {
    scope.launch {
        val uri = speichereBildUndGibUriZurueck(context, bitmap)
        when (zweck) {
            AufnahmeZweck.SPEICHERN -> Toast.makeText(
                context,
                if (uri != null) "Tafelbild gespeichert" else "Speichern fehlgeschlagen",
                Toast.LENGTH_SHORT
            ).show()
            AufnahmeZweck.TEILEN -> if (uri != null) {
                teileBild(context, uri)
            } else {
                Toast.makeText(context, "Teilen fehlgeschlagen", Toast.LENGTH_SHORT).show()
            }
            AufnahmeZweck.ISERV -> Unit
        }
    }
}

/** Menü hinter ☰ unten links: Öffnen, als PDF speichern, Tafeln teilen, Einstellungen – im Stil der Leisten der Tafel. */
@Composable
private fun HauptMenue(
    zeigeUpdatePunkt: Boolean,
    onSchliessen: () -> Unit,
    onOeffnen: () -> Unit,
    onPdf: () -> Unit,
    onTafeln: () -> Unit,
    onEinstellungen: () -> Unit
) {
    Box(Modifier.fillMaxSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = onSchliessen)) {
        Column(
            Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 175.dp).width(360.dp)
                .schatten(12.dp, androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .background(Color.White).padding(vertical = 8.dp)
        ) {
            @Composable
            fun Eintrag(symbol: String, titel: String, punkt: Boolean = false, onClick: () -> Unit) {
                Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(symbol, fontSize = 24.sp)
                    Spacer(Modifier.width(16.dp))
                    Text(titel, color = Color(0xFF333333), fontSize = 19.sp, modifier = Modifier.weight(1f))
                    if (punkt) Box(Modifier.size(12.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFFE01E3C)))
                }
            }
            Eintrag("📂", "Öffnen …", onClick = onOeffnen)
            Eintrag("📄", "Als PDF speichern", onClick = onPdf)
            Eintrag("🔗", "Tafeln teilen", onClick = onTafeln)
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(Color(0xFFE1E4E8)))
            Eintrag("⚙️", "Einstellungen", punkt = zeigeUpdatePunkt, onClick = onEinstellungen)
        }
    }
}
