package com.geminiscreentranslator

import com.geminiscreentranslator.gemini.Block
import com.geminiscreentranslator.gemini.Box
import com.geminiscreentranslator.gemini.TranslationParser.parse
import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationParserTest {
    private val first = """{"box_2d":[10,20,30,400],"testo":"uno {a} \"b\" 😂"}"""
    private val firstBlock = Block("uno {a} \"b\" 😂", Box(left = 20, top = 10, right = 400, bottom = 30))

    @Test fun `testo e posizione`() = assertEquals(listOf(firstBlock), parse("[$first]"))

    @Test fun `blocco markdown`() = assertEquals(listOf(firstBlock), parse("```json\n[$first]\n```"))

    @Test fun `riquadri non validi conservano il testo`() = assertEquals(
        listOf(Block("a", null), Block("b", null), Block("c", null)),
        parse("""[{"box_2d":[30,20,10,400],"testo":"a"},{"box_2d":[1,2],"testo":"b"},{"testo":"c"},{"testo":" "}]"""),
    )

    @Test fun `json troncato conserva i blocchi completi`() {
        for (tail in listOf("", """{"box_2d":[1,2""", """{"box_2d":[1,2,3,4],"testo":"tre [a]""")) {
            assertEquals(tail, listOf(firstBlock), parse("[$first,$tail"))
        }
    }

    @Test fun `stringhe e testo semplice`() {
        assertEquals(listOf(Block("uno", null), Block("due", null)), parse("""["uno","due"]"""))
        assertEquals(listOf(Block("uno\ndue", null), Block("tre", null)), parse("uno\ndue\n\ntre"))
    }

    @Test fun vuoto() = assertEquals(emptyList<Block>(), parse("[]") + parse("") + parse("[{"))

    @Test fun `risposta in arrivo`() {
        val full = "```json\n[$first,$first]\n```"
        val counts = full.indices.map { com.geminiscreentranslator.gemini.TranslationParser.parsePartial(full.take(it + 1)) }
        // Mai testi parziali, mai blocchi che spariscono.
        assertEquals(setOf(0, 1, 2), counts.map { it.size }.toSet())
        assertEquals(counts.map { it.size }.sorted(), counts.map { it.size })
        assertEquals(setOf(firstBlock), counts.flatten().toSet())
    }
}
