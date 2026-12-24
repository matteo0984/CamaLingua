package com.geminiscreentranslator.live

import kotlin.math.abs

/** Luminosità campionata su una griglia: basta a capire se il contenuto si è mosso. */
class Grid(val columns: Int, val rows: Int, val values: IntArray)

/** Fasce orizzontali dello schermo: [active] hanno del contenuto, [changed] sono cambiate. */
class Bands(val active: BooleanArray, val changed: BooleanArray) {
    /** Scorrendo cambia quasi tutto; video, GIF e cursori toccano solo alcune fasce. */
    fun isScroll(among: (Int) -> Boolean = { true }): Boolean {
        val changedCount = changed.indices.count { changed[it] && among(it) }
        return changedCount > 0 && changedCount * 2 >= active.indices.count { active[it] && among(it) }
    }
}

object MotionDetector {
    const val BANDS = 16
    private const val DIFFERENCE = 14

    /** [ignored] indica i campioni da non considerare. */
    fun compare(before: Grid, after: Grid, ignored: BooleanArray? = null): Bands {
        val active = BooleanArray(BANDS)
        val changed = BooleanArray(BANDS)
        for (band in 0 until BANDS) {
            var total = 0
            var different = 0
            var edges = 0
            for (row in before.rows * band / BANDS until before.rows * (band + 1) / BANDS) {
                for (column in 1 until before.columns) {
                    val index = row * before.columns + column
                    if (ignored != null && ignored[index]) continue
                    total++
                    if (abs(before.values[index] - after.values[index]) > DIFFERENCE) different++
                    if (abs(before.values[index] - before.values[index - 1]) > DIFFERENCE ||
                        abs(after.values[index] - after.values[index - 1]) > DIFFERENCE
                    ) {
                        edges++
                    }
                }
            }
            changed[band] = different > total * 0.012f
            active[band] = changed[band] || edges > total * 0.01f
        }
        return Bands(active, changed)
    }
}
