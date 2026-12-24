package com.geminiscreentranslator.instant

import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Trova le emoji dentro una riga di testo: l'OCR le salta o le scambia per lettere. */
class PictureFinder(private val width: Int, private val height: Int, private val colors: IntArray) {
    sealed interface Piece
    data class Text(val text: String) : Piece
    data class Picture(val area: Area) : Piece

    fun hasPicture(from: Int, to: Int, line: Line) = findIn(from, to, line.area) != null

    fun split(line: Line): List<Piece> {
        val pieces = mutableListOf<Piece>()
        val lettersColored = line.words.maxBy { it.text.length }.let { isColorful(it.area) }
        var end: Int? = null
        fun gap(from: Int, to: Int) = findIn(from, to, line.area)?.let { pieces += Picture(it) }
        for (word in line.words) {
            end?.let { if (word.area.left - it > line.area.height * 0.7f) gap(it, word.area.left) }
            val fake = !lettersColored && word.text.length <= 2 && isColorful(word.area)
            pieces += if (fake) Picture(word.area) else Text(word.text)
            end = word.area.right
        }
        end?.let { gap(it, trailingLimit(it, line.area)) }
        return pieces
    }

    /** A destra del testo prosegue solo finché le figure sono vicine tra loro. */
    private fun trailingLimit(from: Int, line: Area): Int {
        val limit = min(width, from + line.height * 8)
        val background = background(from, line)
        var blank = 0
        for (x in from until limit) {
            blank = if (columnHasInk(x, line, background)) 0 else blank + 1
            if (blank > line.height * 0.6f) return x
        }
        return limit
    }

    private fun background(x: Int, line: Area) =
        pixel(min(x + 1, width - 1), max(0, line.top))

    private fun columnHasInk(x: Int, line: Area, background: Int) =
        (line.top until line.bottom).any { distance(pixel(x, it), background) > 40 }

    private fun findIn(from: Int, to: Int, line: Area): Area? {
        val background = background(from, line)
        val start = from + max(1, line.height / 12) // salta la sfumatura dell'ultima lettera
        val ink = (start until to).filter { columnHasInk(it, line, background) }
        if (ink.isEmpty()) return null
        val pad = line.height / 10
        val area = Area(ink.first(), max(0, line.top - pad), ink.last() + 1, min(height, line.bottom + pad))
        // Un segno largo come un carattere che l'OCR non ha letto è una figura, anche se grigia (💀).
        // Una colonna piena da cima a fondo è lo sfondo tra due pulsanti, non una figura.
        val isBackdrop = (area.left until area.right).any { x ->
            (area.top until area.bottom).all { distance(pixel(x, it), background) > 40 }
        }
        if (isBackdrop) return null
        // Le emoji occupano tutta la riga; un pezzo di lettera sfuggito al riquadro dell'OCR no.
        val inkRows = (area.top until area.bottom).filter { y ->
            (area.left until area.right).any { distance(pixel(it, y), background) > 40 }
        }
        val inkHeight = if (inkRows.isEmpty()) 0 else inkRows.last() - inkRows.first() + 1
        return area.takeIf { it.width >= line.height * 0.7f && inkHeight >= line.height * 0.75f }
    }

    private fun isColorful(area: Area): Boolean {
        val background = background(max(0, area.left - 2), area)
        var ink = 0
        var colored = 0
        for (y in area.top until min(area.bottom, height) step 2) {
            for (x in area.left until min(area.right, width) step 2) {
                val color = pixel(x, y)
                if (distance(color, background) <= 40) continue
                ink++
                val high = maxOf(Color.red(color), Color.green(color), Color.blue(color))
                val low = minOf(Color.red(color), Color.green(color), Color.blue(color))
                if (high - low > 90) colored++
            }
        }
        return ink > 0 && colored > ink * 0.25f
    }

    private fun pixel(x: Int, y: Int) = colors[y * width + x]

    private fun distance(a: Int, b: Int) = maxOf(
        abs(Color.red(a) - Color.red(b)),
        abs(Color.green(a) - Color.green(b)),
        abs(Color.blue(a) - Color.blue(b)),
    )
}
