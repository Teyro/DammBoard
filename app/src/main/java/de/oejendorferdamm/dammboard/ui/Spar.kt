package de.oejendorferdamm.dammboard.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp

/** Performance-Modus (alte CTOUCH-Boards): keine Schatten. Gesetzt in AppWurzel aus der Einstellung „Animationen“. */
object Spar { var an by mutableStateOf(false) }

/** Schatten nur bei voller Leistung – auf schwachen GPUs kostet jeder Schatten ein eigenes Zeichnen */
fun Modifier.schatten(hoehe: Dp, form: Shape): Modifier = if (Spar.an || hoehe.value <= 0f) this else shadow(hoehe, form)
