package com.anpaiss.bettereta

/** Stato del "pace vs plan" che gli stili traducono in colore. */
enum class Pace { EARLY, LATE, ON_PACE, UNKNOWN }

/** Colori risolti per un campo: fondo (tinta piena O drawable con bordo), testi. */
data class FieldColors(
    val bgColor: Int?,
    val bgRes: Int?,
    val label: Int,
    val value: Int,
    val delta: Int,
)

/**
 * Preset di stile dei campi, selezionabile dalla schermata dell'app.
 * Stessi nomi, colori e criterio di AxsRatio (TileStyle.kt): ogni abbinamento
 * testo/sfondo garantisce contrasto WCAG >= 4.5:1 (rapporto documentato a
 * fianco). Ogni stile esprime lo stato pace nel canale che usa in AxsRatio
 * per le zone HR: VIVID e PASTEL col fondo, OUTLINE col bordo, INK col colore
 * del testo del delta. KAROO è l'eccezione, nessun colore di stato — il segno lo
 * dicono le parole nelle didascalie (AHEAD/LATE) e il "+"/"-" del valore: i campi
 * singoli imitano quelli nativi (NativeField), la dashboard e l'MTA restano
 * bianco su nero.
 */
enum class EtaStyle(val label: String) {
    /** The panels shared by every extension of ours (karoopanels; Andrea 17/12/2026, "stili COERENTI"). */
    PANEL(com.anpaiss.karoopanels.PanelTheme.PANELS),
    /** Panels with the route done as a light grey background instead of the bar. */
    PANEL_FILL(com.anpaiss.karoopanels.PanelTheme.BACKGROUND_PANEL),
    VIVID("Vivid"),
    OUTLINE("Outline"),
    PASTEL("Pastel"),
    INK("Ink"),
    KAROO("Karoo native-like"),
    ;

    /** Drawn by EtaPanel (karoopanels), day or night as the Karoo. */
    val isPanel: Boolean get() = this == PANEL || this == PANEL_FILL

    /** Colori del campo; i pannelli li usano solo dove resta il disegno classico (stretto): come KAROO. */
    fun colorsFor(pace: Pace?): FieldColors = when (this) {
        PANEL, PANEL_FILL -> KAROO.colorsFor(pace)

        VIVID -> when (pace) {
            Pace.EARLY   -> solid(0xFF4CAF50.toInt(), BLACK)  // 7.6:1
            Pace.LATE    -> solid(0xFFD32F2F.toInt(), WHITE)  // 5.0:1
            Pace.UNKNOWN -> solid(0xFF9E9E9E.toInt(), BLACK)  // 7.8:1
            else         -> solid(ACCENT, BLACK)              // 6.7:1 (ON_PACE o campo singolo)
        }

        // Testo sempre bianco su quasi-nero (19:1); lo stato parla attraverso il bordo.
        OUTLINE -> {
            val res = when (pace) {
                Pace.EARLY   -> R.drawable.bg_outline_green
                Pace.LATE    -> R.drawable.bg_outline_red
                Pace.UNKNOWN -> R.drawable.bg_outline_grey
                else         -> R.drawable.bg_outline_accent
            }
            // Label grigia per gerarchia (7.7:1 su #101010); AxsRatio non ha label.
            FieldColors(null, res, GREY, WHITE, WHITE)
        }

        PASTEL -> when (pace) {
            Pace.EARLY   -> solid(0xFFA5D6A7.toInt(), BLACK)  // 12.8:1
            Pace.LATE    -> solid(0xFFEF9A9A.toInt(), BLACK)  //  9.8:1
            Pace.UNKNOWN -> solid(0xFFE0E0E0.toInt(), BLACK)  // 13.9:1
            else         -> solid(0xFFFFAB91.toInt(), BLACK)  // 11.5:1
        }

        // Valori in accent su fondo nero (6.9:1), delta nel colore dello stato
        // (min 5.3:1); bordo sottile per staccare il campo dalle mappe scure.
        INK -> FieldColors(null, R.drawable.bg_ink, GREY, ACCENT, paceAccent(pace))

        // Come i campi nativi: bianco su nero (21:1), didascalia grigia (7.8:1).
        KAROO -> FieldColors(BLACK, null, GREY, WHITE, WHITE)
    }

    /**
     * Cella del margine MTA nella dashboard: (fondo, testo). Il margine sta su un
     * fondo pieno verde/rosso in ogni stile con colori di stato, testo nero
     * (>= 5.2:1) o bianco sul rosso scuro di VIVID; grigio quando il segno non
     * si sa. KAROO resta monocromo: cella bianca, testo nero.
     */
    fun marginCell(pace: Pace): Pair<Int, Int> = when (this) {
        KAROO, PANEL, PANEL_FILL -> WHITE to BLACK
        PASTEL -> colorsFor(pace).let { (it.bgColor ?: BLACK) to it.value }
        VIVID  -> when (pace) {
            Pace.EARLY -> 0xFF4CAF50.toInt() to BLACK
            Pace.LATE  -> 0xFFD32F2F.toInt() to WHITE
            else       -> 0xFF9E9E9E.toInt() to BLACK
        }
        INK, OUTLINE -> paceAccent(pace) to BLACK
    }

    companion object {
        const val ACCENT = 0xFFFF5823.toInt()
        private const val BLACK = 0xFF000000.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GREY  = 0xFF9E9E9E.toInt()

        private fun solid(bg: Int, fg: Int) = FieldColors(bg, null, fg, fg, fg)

        /** Colori pieni dello stato pace (testo su fondo nero, come zoneAccent di AxsRatio). */
        private fun paceAccent(pace: Pace?): Int = when (pace) {
            Pace.EARLY   -> 0xFF4CAF50.toInt()  // 5.3:1 su nero
            Pace.LATE    -> 0xFFF44336.toInt()  // 5.7:1 su nero
            Pace.UNKNOWN -> GREY                // 7.8:1 su nero
            else         -> ACCENT              // 6.7:1 su nero
        }
    }
}
