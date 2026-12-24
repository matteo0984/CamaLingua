package com.geminiscreentranslator.instant

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Rettangolo in pixel; right e bottom sono esclusi. */
data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top

    fun movedBy(shift: Int) = Area(left, top + shift, right, bottom + shift)

    fun union(other: Area) =
        Area(min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom))
}

data class Word(val text: String, val area: Area)

data class Line(val words: List<Word>) {
    val area = words.map { it.area }.reduce(Area::union)
    val text = words.joinToString(" ") { it.text }
}

/** Regole sul testo riconosciuto, indipendenti da Android. */
object ScreenText {
    /** L'OCR unisce volentieri voci di menu e titoli vicini: li separa in paragrafi distinti. */
    fun paragraphs(lines: List<Line>, screenWidth: Int): List<List<Line>> {
        if (lines.isEmpty()) return emptyList()
        val fullWidth = lines.maxOf { it.area.width }
        val result = mutableListOf(mutableListOf(lines.first()))
        val pairs = lines.zipWithNext()
        val breaks = pairs.map { (previous, line) -> startsParagraph(previous, line, fullWidth) }
        for ((index, pair) in pairs.withIndex()) {
            val (previous, line) = pair
            // La voce più larga di un elenco sembra una riga piena: decidono il resto del blocco
            // o lo spazio rimasto libero sullo schermo.
            val othersBreak = breaks.size > 1 && breaks.withIndex().all { (other, isBreak) -> other == index || isBreak }
            val listItem = line.text.first().isUpperCase() && !previous.text.endsWith(',') &&
                (othersBreak || previous.area.right < screenWidth * 0.6f)
            if (breaks[index] || listItem) result += mutableListOf(line) else result.last() += line
        }
        return result
    }

    private fun startsParagraph(previous: Line, line: Line, fullWidth: Int): Boolean {
        if (isLink(previous) || isLink(line)) return true
        val height = min(previous.area.height, line.area.height).coerceAtLeast(1)
        if (max(previous.area.height, line.area.height) > height * 1.6f) return true
        if (line.area.top - previous.area.bottom > height) return true
        // Se la prima parola ci stava nella riga sopra, l'a capo è voluto e non dovuto allo spazio.
        return previous.area.width + height * 0.5f + line.words.first().area.width < fullWidth * 0.95f
    }

    /** Ordina dall'alto in basso e ricuce le frasi che l'OCR ha spezzato in blocchi diversi. */
    fun rejoin(groups: List<List<Line>>): List<List<Line>> {
        val result = mutableListOf<MutableList<Line>>()
        for (group in groups.sortedWith(compareBy({ it.first().area.top }, { it.first().area.left }))) {
            val target = result.lastOrNull { continues(it.last(), group.first()) }
            if (target != null) target += group else result += group.toMutableList()
        }
        return result
    }

    private fun continues(previous: Line, line: Line): Boolean {
        if (isLink(previous) || isLink(line)) return false
        val height = min(previous.area.height, line.area.height)
        // Negli elenchi puntati le righe successive sono allineate al testo, non al pallino.
        val start = previous.words.firstOrNull { word -> word.text.any { it.isLetterOrDigit() } } ?: previous.words.first()
        return line.text.first().isLowerCase() && previous.text.last() !in ".!?:" &&
            min(abs(line.area.left - previous.area.left), abs(line.area.left - start.area.left)) < height * 0.5f &&
            max(previous.area.height, line.area.height) < height * 1.4f &&
            line.area.top - previous.area.bottom in -height / 2..height * 7 / 10
    }

    /** Divide la riga dove c'è uno spazio ampio e vuoto: pulsanti affiancati, colonne. */
    fun splitColumns(line: Line, isFilled: (from: Int, to: Int) -> Boolean): List<Line> {
        val groups = mutableListOf(mutableListOf(line.words.first()))
        for ((previous, word) in line.words.zipWithNext()) {
            val wide = word.area.left - previous.area.right > line.area.height * 1.3f
            if (wide && !isFilled(previous.area.right, word.area.left)) groups += mutableListOf(word) else groups.last() += word
        }
        return groups.map(::Line)
    }

    /** Community, menzioni, indirizzi e separatori: il traduttore li altererebbe. */
    fun isVerbatim(word: String): Boolean =
        word.none { it.isLetterOrDigit() } && word.any { it in "•·|" } || isReference(word)

    /** Una riga con il solo indirizzo resta com'è e non fa parte della frase vicina. */
    private fun isLink(line: Line) = line.words.size == 1 && Regex("(https?:|www\\.).*").matches(line.text.lowercase())

    private fun isReference(word: String) = word.startsWith("@") || word.startsWith("#") ||
        Regex("^/?[ur]/.+").matches(word) || Regex("(https?:|www\\.).*").matches(word.lowercase())

    /** Esclude ciò che deve restare com'è: numeri, orari, nomi utente, community e indirizzi. */
    fun isTranslatable(text: String): Boolean {
        if (text.count { it.isLetter() } < 2) return false
        val words = text.split(' ').filter { word -> word.any { it.isLetterOrDigit() } }
        return !words.all(::isName)
    }

    private fun isName(word: String): Boolean {
        val core = word.trim { !it.isLetterOrDigit() && it != '@' && it != '#' }
        return isReference(word) ||
            '_' in core ||
            core.any { it.isDigit() } ||
            Regex("\\S+\\.(com|net|org|it|io|gg|tv|be|co)(/\\S*)?").matches(core.lowercase()) ||
            // DarkKnight, iPhone: maiuscola dentro la parola.
            core.zipWithNext().any { (a, b) -> a.isLowerCase() && b.isUpperCase() }
    }
}
