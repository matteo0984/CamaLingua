package com.geminiscreentranslator.live

import com.geminiscreentranslator.instant.Area
import kotlin.math.abs
import kotlin.math.min

/** Schermata senza traduzioni sopra: colori ARGB riga per riga. */
class Pixels(val width: Int, val height: Int, val colors: IntArray)

fun luminance(color: Int): Int = ((color shr 16 and 0xFF) + 2 * (color shr 8 and 0xFF) + (color and 0xFF)) / 4

/** Impronta del testo originale di una traduzione, per ritrovarlo dopo uno scorrimento. */
class Fingerprint private constructor(
    private val area: Area,
    private val offsets: IntArray,
    private val values: IntArray,
    /** Luminosità di tutto il riquadro, per la verifica finale. */
    private val full: IntArray,
) {
    fun movedBy(shift: Int) = Fingerprint(area.movedBy(shift), offsets, values, full)

    /** Controllo a quadretti: due frasi uguali tranne un numero differiscono solo in un punto. */
    private fun isIdentical(pixels: Pixels, top: Int): Boolean {
        for (cellY in 0 until area.height step CELL) for (cellX in 0 until area.width step CELL) {
            var wrong = 0
            for (y in cellY until min(cellY + CELL, area.height)) for (x in cellX until min(cellX + CELL, area.width)) {
                val now = luminance(pixels.colors[(top + y) * pixels.width + area.left + x])
                if (abs(now - full[y * area.width + x]) > 40) wrong++
            }
            if (wrong > CELL * CELL * 0.12f) return false
        }
        return true
    }

    /** Punti diversi con il testo a partire da [top]; si ferma appena superano [allowed]. */
    private fun differences(pixels: Pixels, top: Int, allowed: Int): Int {
        var wrong = 0
        val start = top * pixels.width
        for (index in offsets.indices) {
            if (abs(luminance(pixels.colors[start + offsets[index]]) - values[index]) > 30 && ++wrong > allowed) break
        }
        return wrong
    }

    /**
     * Spostamento verticale a cui si ritrova il testo, cercando dal più vicino a [expected]; null se è uscito.
     * [isFree] esclude le posizioni già assegnate a un'altra traduzione uguale.
     */
    fun findShift(pixels: Pixels, minTop: Int, expected: List<Int>, isFree: (Int) -> Boolean = { true }): Int? {
        val range = minTop..pixels.height - area.height
        val allowed = values.size / 10
        fun matches(top: Int) = top in range && differences(pixels, top, allowed) <= allowed
        // Un pixel di errore quasi non si nota nel confronto: tra le posizioni vicine vince la più precisa.
        fun refine(top: Int) = (top - 4..top + 4).filter { it in range }
            .minWith(compareBy({ differences(pixels, it, values.size) }, { abs(it - top) })) - area.top

        fun locate(top: Int): Int? {
            if (!matches(top)) return null
            return refine(top).takeIf { isFree(it) && isIdentical(pixels, area.top + it) }
        }

        for (shift in expected) locate(area.top + shift)?.let { return it }
        val center = area.top + (expected.firstOrNull() ?: 0)
        for (distance in 1..pixels.height) {
            locate(center - distance)?.let { return it }
            locate(center + distance)?.let { return it }
        }
        return null
    }

    companion object {
        private const val CELL = 16

        fun of(area: Area, pixels: Pixels): Fingerprint {
            // Tutte le righe, ma colonne alterne: basta a distinguere anche uno spostamento di un pixel.
            val all = ArrayList<Int>()
            for (y in area.top until area.bottom) for (x in area.left + y % 5 until area.right step 5) all += y * pixels.width + x
            val counts = IntArray(32)
            for (point in all) counts[luminance(pixels.colors[point]) / 8]++
            val background = counts.indices.maxBy { counts[it] }
            // I punti delle lettere distinguono un testo dall'altro molto più dello sfondo.
            val (ink, plain) = all.partition { abs(luminance(pixels.colors[it]) / 8 - background) > 5 }
            val chosen = (spread(ink, 120) + spread(plain, 60)).toIntArray()
            return Fingerprint(
                area,
                IntArray(chosen.size) { chosen[it] - area.top * pixels.width },
                IntArray(chosen.size) { luminance(pixels.colors[chosen[it]]) },
                IntArray(area.width * area.height) {
                    luminance(pixels.colors[(area.top + it / area.width) * pixels.width + area.left + it % area.width])
                },
            )
        }

        private fun spread(points: List<Int>, count: Int): List<Int> =
            if (points.size <= count) points else List(count) { points[(it.toLong() * points.size / count).toInt()] }
    }
}
