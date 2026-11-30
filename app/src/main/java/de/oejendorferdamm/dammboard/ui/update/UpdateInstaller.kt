package de.oejendorferdamm.dammboard.ui.update

import android.content.Context
import android.content.Intent
import de.oejendorferdamm.core.update.GithubUpdate
import java.io.File

// Gemeinsam in damm-core ([GithubUpdate]) – hier nur die gewohnten Namen, damit die Oberfläche unverändert bleibt.

/** Ergebnis der Prüfung einer heruntergeladenen Update-APK vor der Installation. */
enum class ApkPruefung {
    /** Passt – der Installer kann starten. */
    IN_ORDNUNG,
    /** Anders signiert (sehr alte Testversion auf dem Gerät): DammBoard einmal deinstallieren und neu installieren. */
    ANDERE_SIGNATUR,
    /** Keine gültige DammBoard-Installationsdatei. */
    UNGUELTIG
}

/** Richtiges Paket und dieselbe Signatur wie die installierte App. */
fun pruefeUpdateApk(context: Context, apk: File): ApkPruefung = when (GithubUpdate.pruefe(context, apk)) {
    GithubUpdate.Pruefung.IN_ORDNUNG -> ApkPruefung.IN_ORDNUNG
    GithubUpdate.Pruefung.ANDERE_SIGNATUR -> ApkPruefung.ANDERE_SIGNATUR
    GithubUpdate.Pruefung.UNGUELTIG -> ApkPruefung.UNGUELTIG
}

/** Baut den System-Intent, der den Paketinstaller mit der heruntergeladenen APK öffnet. */
fun installationsIntentFuer(context: Context, apkDatei: File): Intent = GithubUpdate.installationsIntent(context, apkDatei)

/** Ob DammBoard aktuell Pakete aus unbekannten Quellen installieren darf. */
fun kannUnbekannteQuellenInstallieren(context: Context): Boolean = GithubUpdate.darfInstallieren(context)

/** Öffnet den Systemdialog, in dem die Installationserlaubnis erteilt werden kann. */
fun oeffneUnbekannteQuellenEinstellungen(context: Context) = GithubUpdate.erlaubnisOeffnen(context)
