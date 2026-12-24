package com.geminiscreentranslator.gemini

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Posizione del testo in millesimi della larghezza e dell'altezza dello schermo. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** [pictures]: ritagli dello schermo (emoji) da ridisegnare al posto di ogni [PICTURE] nel testo. */
data class Block(
    val text: String,
    val box: Box?,
    val pictures: List<Box> = emptyList(),
    /** Righe del testo originale, se note: servono a ricavare il corpo del carattere. */
    val sourceLines: List<String> = emptyList(),
) {
    val plainText: String get() = text.replace(PICTURE.toString(), "").replace(Regex(" {2,}"), " ").trim()

    companion object {
        const val PICTURE = '\uFFFC'
    }
}

object TranslationParser {
    /** Converte la risposta in blocchi, recuperando quelli completi se il JSON è troncato. */
    fun parse(raw: String): List<Block> {
        val text = raw.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (text.isEmpty()) return emptyList()
        if (!text.startsWith("[")) {
            return text.split(Regex("\n\\s*\n")).map { Block(it.trim(), null) }.filter { it.text.isNotEmpty() }
        }
        val array = toArray(text) ?: toArray(closeAfterLastElement(text)) ?: return emptyList()
        return (0 until array.length()).mapNotNull { toBlock(array.get(it)) }
    }

    /** Blocchi già completi di una risposta ancora in arrivo. */
    fun parsePartial(raw: String): List<Block> {
        val start = raw.indexOf('[')
        return if (start < 0) emptyList() else parse(raw.substring(start))
    }

    private fun toArray(text: String): JSONArray? = try {
        JSONArray(text)
    } catch (_: JSONException) {
        null
    }

    private fun toBlock(item: Any): Block? {
        val text = if (item is JSONObject) item.optString("testo") else item.toString()
        if (text.isBlank()) return null
        return Block(text.trim(), (item as? JSONObject)?.optJSONArray("box_2d")?.let(::toBox))
    }

    /** Gemini usa l'ordine [ymin, xmin, ymax, xmax]. */
    private fun toBox(values: JSONArray): Box? {
        if (values.length() != 4) return null
        val (top, left, bottom, right) = List(4) { values.optDouble(it, -1.0).toInt() }
        val valid = left in 0 until right && top in 0 until bottom && right <= 1000 && bottom <= 1000
        return if (valid) Box(left, top, right, bottom) else null
    }

    /** Taglia un array interrotto a metà dopo l'ultimo elemento completo. */
    private fun closeAfterLastElement(text: String): String {
        var depth = 0
        var inString = false
        var escaped = false
        var end = 1
        text.forEachIndexed { index, char ->
            when {
                escaped -> escaped = false
                inString && char == '\\' -> escaped = true
                char == '"' -> {
                    inString = !inString
                    if (!inString && depth == 1) end = index + 1
                }
                inString -> Unit
                char == '[' || char == '{' -> depth++
                char == ']' || char == '}' -> if (--depth == 1) end = index + 1
            }
        }
        return text.take(end) + "]"
    }
}
