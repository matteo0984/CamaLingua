package com.geminiscreentranslator.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ReplacementSpan
import androidx.core.graphics.ColorUtils
import com.geminiscreentranslator.gemini.Block
import com.geminiscreentranslator.gemini.Box
import com.geminiscreentranslator.instant.Area
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Traduzione già disegnata e punto dello schermo in cui va; [text] è il riquadro del testo originale. */
class Patch private constructor(
    val area: Area,
    val text: Area,
    val bitmap: Bitmap,
    /** Aspetto voluto e pixel originali coperti, entrambi grandi quanto [area]. */
    private val wanted: IntArray,
    val source: IntArray,
    private val opacity: Float,
) {
    /** Stessa traduzione più in basso o più in alto, adattata a ciò che ora ha sotto. */
    fun movedBy(shift: Int, under: (Area) -> IntArray): Patch {
        val target = area.movedBy(shift)
        val below = under(target)
        // Dove la traduzione non aveva disegnato nulla si vede il nuovo contenuto.
        val look = IntArray(wanted.size) { if (wanted[it] == source[it]) below[it] else wanted[it] }
        return create(target, text.movedBy(shift), look, below, opacity)
    }

    companion object {
        /**
         * La finestra ha opacità [opacity] e l'originale trasparirebbe: ogni pixel viene
         * corretto in modo che la somma dia il colore voluto.
         */
        fun create(area: Area, text: Area, wanted: IntArray, source: IntArray, opacity: Float): Patch {
            val drawn = wanted.copyOf()
            for (shift in listOf(16, 8, 0)) {
                var darkest = 255
                var lightest = 0
                for (color in source) {
                    val value = color shr shift and 0xFF
                    if (value < darkest) darkest = value
                    if (value > lightest) lightest = value
                }
                // Fuori da questi limiti la correzione è impossibile e si vedrebbe l'ombra del testo sotto.
                val low = (1 - opacity) * lightest
                val high = 255 * opacity + (1 - opacity) * darkest
                for (index in drawn.indices) {
                    val target = (wanted[index] shr shift and 0xFF).toFloat().coerceIn(low, max(low, high))
                    val value = ((target - (1 - opacity) * (source[index] shr shift and 0xFF)) / opacity).roundToInt()
                    drawn[index] = drawn[index] and (0xFF shl shift).inv() or (value.coerceIn(0, 255) shl shift)
                }
            }
            val bitmap = Bitmap.createBitmap(drawn, area.width, area.height, Bitmap.Config.ARGB_8888)
            return Patch(area, text, bitmap, wanted, source, opacity)
        }
    }
}

/**
 * Riscrive le traduzioni sullo screenshot al posto del testo originale. Colori, dimensione
 * dei caratteri e spazio libero sono ricavati dai pixel, così il resto non viene toccato.
 */
class ScreenRenderer(private val screen: Bitmap, private val density: Float) {
    private val width = screen.width
    private val height = screen.height
    private val pixels = IntArray(width * height).also { screen.getPixels(it, 0, width, 0, 0, width, height) }

    /** Copia dello schermo su cui compaiono le traduzioni. */
    val result: Bitmap = screen.copy(Bitmap.Config.ARGB_8888, true)
    private val canvas = Canvas(result)

    /** Le misure usano sempre i pixel originali, quindi si può chiamare più volte. */
    fun add(blocks: List<Block>) {
        for (block in blocks) block.box?.let { draw(canvas, styled(block), toArea(it), block.sourceLines) }
    }

    /** Ritagli delle traduzioni da sovrapporre allo schermo vero con una finestra di opacità [opacity]. */
    fun patches(blocks: List<Block>, opacity: Float): List<Patch> = blocks.mapNotNull { block ->
        val text = block.box?.let(::toArea) ?: return@mapNotNull null
        val area = draw(canvas, styled(block), text, block.sourceLines)
        val wanted = IntArray(area.width * area.height)
        result.getPixels(wanted, 0, area.width, area.left, area.top, area.width, area.height)
        val source = IntArray(wanted.size) { pixel(area.left + it % area.width, area.top + it / area.width) }
        Patch.create(area, text, wanted, source, opacity)
    }

    /** Mette al posto dei segnaposto le emoji ritagliate dalla schermata originale. */
    private fun styled(block: Block): CharSequence {
        if (block.pictures.isEmpty()) return block.text
        val text = SpannableString(block.text)
        var index = -1
        for (picture in block.pictures) {
            index = text.indexOf(Block.PICTURE, index + 1)
            if (index < 0) break
            val area = toArea(picture)
            val crop = Bitmap.createBitmap(screen, area.left, area.top, area.width, area.height)
            text.setSpan(PictureSpan(crop), index, index + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return text
    }

    /** Figura alta quanto una riga, che segue il corpo del testo quando viene rimpicciolito. */
    private class PictureSpan(private val picture: Bitmap) : ReplacementSpan() {
        private fun height(paint: Paint) = paint.textSize * 1.15f

        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            fm?.let(paint::getFontMetricsInt)
            return (height(paint) * picture.width / picture.height).toInt()
        }

        override fun draw(
            canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint,
        ) {
            val height = height(paint)
            val upper = y - height * 0.82f
            val target = RectF(x, upper, x + height * picture.width / picture.height, upper + height)
            canvas.drawBitmap(picture, null, target, Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }

    private fun toArea(box: Box): Area {
        val left = (box.left * width / 1000).coerceIn(0, width - 2)
        val top = (box.top * height / 1000).coerceIn(0, height - 2)
        return Area(
            left, top,
            (box.right * width / 1000).coerceIn(left + 1, width - 1),
            (box.bottom * height / 1000).coerceIn(top + 1, height - 1),
        )
    }

    private fun draw(canvas: Canvas, text: CharSequence, box: Area, sourceLines: List<String>): Area {
        val (background, uniformity) = dominant(samples(box))
        val plain = uniformity > 0.45f
        val area = if (plain) fitToInk(box, background) else box
        val color = if (plain) textColor(area, background) else Color.WHITE
        val fontSize = if (plain) originalFontSize(area, color, sourceLines) else area.height * 0.8f
        val room = if (plain) freeSpaceAround(area, background, fontSize) else area

        // Lo spazio vuoto fino alle righe vicine si divide con loro: nessuna traduzione ne copre un'altra.
        val margin = (3 * density).toInt()
        val above = if (plain) clearRows(area.top - 1, -1, 2 * margin, area.left, area.right, background) / 2 else margin
        val free = clearRows(area.bottom, 1, (fontSize * 0.5f).toInt() + margin, area.left, area.right, background)
        val below = if (plain) free - min(margin, free / 2) else (fontSize * 0.4f).toInt()
        canvas.save()
        if (plain) canvas.clipRect(0, area.top - above, width, max(area.bottom + below, room.bottom))

        if (plain) {
            val pad = 2 * density
            canvas.drawRoundRect(
                area.left - pad, area.top - pad, area.right + pad, area.bottom + pad, pad, pad,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = background },
            )
        } else {
            blendOver(canvas, area)
        }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            typeface = if (!plain || isBold(area, color, fontSize)) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            // Su foto e meme il contorno garantisce la leggibilità con qualsiasi colore sotto.
            if (!plain) setShadowLayer(2.5f * density, 0f, 0f, Color.BLACK)
        }
        val layout = fitText(text, paint, area, room, fontSize, below)
        val y = if (layout.lineCount == 1) {
            area.top + (area.height - layout.height) / 2f
        } else {
            area.top - paint.textSize * 0.12f
        }
        canvas.translate(area.left.toFloat(), max(0f, y))
        layout.draw(canvas)
        canvas.restore()
        val textWidth = (0 until layout.lineCount).maxOf { layout.getLineRight(it) }
        return Area(
            max(0, area.left - margin),
            max(0, if (plain) area.top - above else min(area.top, y.toInt()) - margin),
            min(width, max(area.right, area.left + textWidth.toInt() + 1) + margin),
            min(
                height,
                (max(area.bottom, y.toInt() + layout.height + 1) + margin)
                    .coerceAtMost(if (plain) max(area.bottom + below, room.bottom) else height),
            ),
        )
    }

    /** Righe consecutive senza contenuto a partire da [start], al massimo [limit]. */
    private fun clearRows(start: Int, step: Int, limit: Int, left: Int, right: Int, background: Int): Int {
        var count = 0
        while (count < limit) {
            val y = start + step * count
            if (y !in 0 until height || rowHasInk(y, left, right, background)) break
            count++
        }
        return count
    }

    /** Su foto e disegni cancella il testo sfumando tra i colori dei quattro bordi. */
    private fun blendOver(canvas: Canvas, area: Area) {
        val pad = (3 * density).toInt()
        val left = max(0, area.left - pad)
        val top = max(0, area.top - pad)
        val right = min(width - 1, area.right + pad)
        val bottom = min(height - 1, area.bottom + pad)
        val w = right - left
        val h = bottom - top
        val patch = IntArray(w * h) { index ->
            val x = index % w
            val y = index / w
            val vertical = ColorUtils.blendARGB(pixel(left + x, top), pixel(left + x, bottom), y / h.toFloat())
            val horizontal = ColorUtils.blendARGB(pixel(left, top + y), pixel(right, top + y), x / w.toFloat())
            // Pesa di più il bordo più vicino, così la toppa si raccorda su tutti i lati.
            val toRow = min(y, h - y) / h.toFloat() + 0.001f
            val toColumn = min(x, w - x) / w.toFloat() + 0.001f
            ColorUtils.blendARGB(vertical, horizontal, toRow / (toRow + toColumn))
        }
        canvas.drawBitmap(Bitmap.createBitmap(patch, w, h, Bitmap.Config.ARGB_8888), left.toFloat(), top.toFloat(), null)
    }

    /** Prova lo spazio originale, poi quello libero attorno, infine rimpicciolisce. */
    private fun fitText(text: CharSequence, paint: TextPaint, area: Area, room: Area, maxSize: Float, below: Int): StaticLayout {
        val minSize = min(maxSize, 7 * density)
        val longest = text.split(' ', '\n').maxByOrNull { it.length }.orEmpty()
        var size = maxSize
        while (true) {
            paint.textSize = size
            for (space in listOf(area, room)) {
                val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, space.width)
                    .setIncludePad(false)
                    .build()
                // L'interlinea eccede l'altezza dei soli caratteri, su cui è misurata l'area.
                // Una riga sola non è mai più alta di quella che sostituisce.
                val isLowEnough = layout.lineCount == 1 ||
                    layout.height <= space.height + size * (if (space === area) min(0.4f, below / size + 0.15f) else 0.1f)
                val fits = isLowEnough && paint.measureText(longest) <= space.width
                if (fits || (size <= minSize && space === room)) return layout
            }
            size = max(minSize, size * 0.95f)
        }
    }

    private fun pixel(x: Int, y: Int) = pixels[y * width + x]

    private fun distance(a: Int, b: Int) = maxOf(
        abs(Color.red(a) - Color.red(b)),
        abs(Color.green(a) - Color.green(b)),
        abs(Color.blue(a) - Color.blue(b)),
    )

    private fun rowHasInk(y: Int, left: Int, right: Int, background: Int, threshold: Int = INK_THRESHOLD) =
        (left until right).any { distance(pixel(it, y), background) > threshold }

    private fun columnHasInk(x: Int, top: Int, bottom: Int, background: Int, threshold: Int = INK_THRESHOLD) =
        (top until bottom).any { distance(pixel(x, it), background) > threshold }

    /** Colore più frequente e quota di pixel che lo condividono. */
    private fun dominant(colors: IntArray): Pair<Int, Float> {
        if (colors.isEmpty()) return Color.BLACK to 0f
        fun bin(c: Int) = (Color.red(c) shr 4 shl 8) or (Color.green(c) shr 4 shl 4) or (Color.blue(c) shr 4)
        val counts = IntArray(4096)
        for (c in colors) counts[bin(c)]++
        val best = counts.indices.maxBy { counts[it] }
        val total = counts[best]
        var red = 0L
        var green = 0L
        var blue = 0L
        for (c in colors) if (bin(c) == best) {
            red += Color.red(c)
            green += Color.green(c)
            blue += Color.blue(c)
        }
        return Color.rgb((red / total).toInt(), (green / total).toInt(), (blue / total).toInt()) to
            total.toFloat() / colors.size
    }

    private fun samples(area: Area): IntArray {
        val columns = (area.width + 1) / 2
        return IntArray(columns * ((area.height + 1) / 2)) {
            pixel(area.left + it % columns * 2, area.top + it / columns * 2)
        }
    }

    private fun textColor(area: Area, background: Int): Int {
        val inside = samples(area)
        val strongest = inside.maxOfOrNull { distance(it, background) } ?: 0
        val color = dominant(inside.filter { distance(it, background) > strongest * 0.6f }.toIntArray()).first
        if (distance(color, background) >= 70) return color
        val luminance = Color.red(background) * 0.3f + Color.green(background) * 0.59f + Color.blue(background) * 0.11f
        return if (luminance > 128) Color.BLACK else Color.WHITE
    }

    /** Se gli angoli escono da un pulsante arrotondato, restringe finché sono tutti sul suo sfondo. */
    private fun insideShape(box: Area, background: Int): Area {
        fun isOut(x: Int, y: Int) = distance(pixel(x, y), background) > INK_THRESHOLD
        // Se solo qualche angolo è diverso è una lettera (W, H), non il bordo di un pulsante.
        val corners = listOf(box.left, box.right - 1).flatMap { x -> listOf(isOut(x, box.top), isOut(x, box.bottom - 1)) }
        if (!corners.all { it }) return box
        for (inset in 0..min(box.height, box.width) * 3 / 10) {
            val area = Area(box.left + inset, box.top + inset, box.right - inset, box.bottom - inset)
            val out = isOut(area.left, area.top) || isOut(area.right - 1, area.top) ||
                isOut(area.left, area.bottom - 1) || isOut(area.right - 1, area.bottom - 1)
            if (!out) return area
        }
        return box
    }

    /** Corregge i piccoli errori del riquadro facendolo combaciare con i caratteri. */
    private fun fitToInk(rough: Area, background: Int): Area {
        val box = insideShape(rough, background)
        val reach = (6 * density).toInt()
        // inward: verso l'interno del riquadro. Prima si cerca fuori la fine di un carattere tagliato;
        // se non c'è, il bordo cade su un altro sfondo (es. fuori da un pulsante) e si rientra.
        fun edge(start: Int, inward: Int, limit: Int, opposite: Int, hasInk: (Int) -> Boolean): Int {
            var position = start
            if (hasInk(position)) {
                for (step in 1..reach) {
                    val outside = start - inward * step
                    if ((outside - limit) * inward < 0) break
                    if (!hasInk(outside)) return outside + inward
                }
                var steps = 0
                while (steps < reach && position != opposite && hasInk(position)) {
                    position += inward
                    steps++
                }
                if (hasInk(position)) return start
            }
            while (position != opposite && !hasInk(position)) position += inward
            return position
        }
        val top = edge(box.top, 1, 0, box.bottom - 1) { rowHasInk(it, box.left, box.right, background) }
        val bottom = edge(box.bottom - 1, -1, height - 1, top) { rowHasInk(it, box.left, box.right, background) } + 1
        if (bottom - top < 4) return box // riquadro senza testo: lo si lascia com'è
        val left = includeFirstLetter(
            edge(box.left, 1, 0, box.right - 1) { columnHasInk(it, top, bottom, background) }, top, bottom, background,
        )
        val right = edge(box.right - 1, -1, width - 1, left) { columnHasInk(it, top, bottom, background) } + 1
        return if (right - left < 4) box else Area(left, top, right, bottom)
    }

    /** L'OCR a volte fa partire il riquadro dopo la prima lettera: prosegue finché gli spazi sono quelli del testo. */
    private fun includeFirstLetter(start: Int, top: Int, bottom: Int, background: Int): Int {
        val gap = (5 * density).toInt()
        val limit = max(0, start - (24 * density).toInt())
        var left = start
        var x = start - 1
        while (x >= limit && left - x <= gap) {
            if (columnHasInk(x, top, bottom, background)) left = x
            x--
        }
        // Se il segno prosegue oltre non è una lettera ma un'immagine o un bordo.
        return if (left > limit + gap || limit == 0) left else start
    }

    private fun isText(x: Int, y: Int, color: Int, tolerance: Int = 70) = distance(pixel(x, y), color) < tolerance

    /** Stima il corpo dall'altezza mediana delle righe, contando solo i pixel del colore del testo (niente emoji). */
    private fun originalFontSize(area: Area, color: Int, sourceLines: List<String>): Float {
        val lines = mutableListOf<Int>()
        var run = 0
        for (y in area.top..area.bottom) {
            if (y < area.bottom && (area.left until area.right).any { isText(it, y, color) }) {
                run++
            } else {
                if (run >= 4 * density) lines += run
                run = 0
            }
        }
        // "Nice work" è più basso di "Great photo" a parità di corpo: conta quali lettere ci sono.
        if (lines.isNotEmpty() && lines.size == sourceLines.size) {
            val sizes = lines.zip(sourceLines) { height, text -> height / inkHeight(text) }.sorted()
            return sizes[sizes.size / 2]
        }
        val line = if (lines.isEmpty()) area.height else lines.sorted()[(lines.size - 1) / 2]
        return line / 0.92f
    }

    /** Altezza dei caratteri di [text] rispetto al corpo; la sfumatura dei bordi, non misurata, ne toglie un poco. */
    private fun inkHeight(text: String): Float {
        val bounds = Rect()
        Paint().apply { textSize = 100f }.getTextBounds(text, 0, text.length, bounds)
        return (bounds.height() / 100f * 0.97f).coerceIn(0.5f, 0.92f)
    }

    /** Il grassetto si riconosce dallo spessore mediano dei tratti rispetto al corpo. */
    private fun isBold(area: Area, color: Int, fontSize: Float): Boolean {
        val strokes = mutableListOf<Int>()
        for (y in area.top until area.bottom) {
            var run = 0
            for (x in area.left..area.right) {
                if (x < area.right && isText(x, y, color, tolerance = 40)) {
                    run++
                } else {
                    if (run > 0) strokes += run
                    run = 0
                }
            }
        }
        return strokes.isNotEmpty() && strokes.sorted()[strokes.size / 2] > fontSize * 0.125f
    }

    /** Estende l'area a destra e in basso finché trova solo sfondo. */
    private fun freeSpaceAround(area: Area, background: Int, fontSize: Float): Area {
        val gap = (4 * density).toInt()
        val fringe = density.toInt() + 1 // la sfumatura delle lettere non è un ostacolo
        var right = min(width - 1, area.right + fringe)
        while (right < width - 8 * density && !columnHasInk(right, area.top, area.bottom, background, EDGE_THRESHOLD)) right++
        right = max(area.right, right - gap)
        var bottom = min(height - 1, area.bottom + fringe)
        val limit = min(height - 1, (area.bottom + fontSize * 1.5f).toInt())
        while (bottom < limit && !rowHasInk(bottom, area.left, right, background, EDGE_THRESHOLD)) bottom++
        bottom = max(area.bottom, bottom - gap)
        return Area(area.left, area.top, right, bottom)
    }

    private companion object {
        const val INK_THRESHOLD = 36
        /** Più severa: i bordi dei pulsanti scuri si staccano appena dallo sfondo. */
        const val EDGE_THRESHOLD = 14
    }
}
