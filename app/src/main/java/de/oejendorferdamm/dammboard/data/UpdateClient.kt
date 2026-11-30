package de.oejendorferdamm.dammboard.data

import de.oejendorferdamm.dammboard.model.UpdateInfo
import de.oejendorferdamm.core.update.GithubUpdate
import java.io.File

/**
 * Prüft auf GitHub (nur Teyro/DammBoard) nach der neuesten Version und lädt die APK – der Weg selbst liegt in damm-core
 * ([GithubUpdate]: nur Downloads von GitHub, Größengrenzen, Weiterleitungen nur zu GitHub).
 */
class UpdateClient {
    private val g = GithubUpdate("DammBoard")

    suspend fun neuesteVersionAbrufen(): Result<UpdateInfo> =
        g.abrufenMitFehler().map { UpdateInfo(it.version, it.url, it.notizen, it.groesse) }

    /** Lädt die Update-APK in [ziel]; [fortschritt] 0f…1f; [erwarteteGroesse] (0 = unbekannt) wird geprüft. */
    suspend fun apkHerunterladen(url: String, ziel: File, erwarteteGroesse: Long = 0L, fortschritt: (Float) -> Unit): Result<File> =
        runCatching { g.herunterladen(url, ziel, erwarteteGroesse, fortschritt) }
}
