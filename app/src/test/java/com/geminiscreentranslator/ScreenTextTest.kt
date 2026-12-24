package com.geminiscreentranslator

import com.geminiscreentranslator.instant.Area
import com.geminiscreentranslator.instant.InterfaceGlossary
import com.geminiscreentranslator.instant.Line
import com.geminiscreentranslator.instant.ScreenText
import com.geminiscreentranslator.instant.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextTest {
    /** Riga con caratteri larghi 10 px. */
    private fun line(text: String, top: Int, height: Int = 20): Line {
        var x = 0
        return Line(text.split(' ').map { word ->
            Word(word, Area(x, top, x + word.length * 10, top + height)).also { x += word.length * 10 + 10 }
        })
    }

    private fun texts(vararg lines: Line) =
        ScreenText.paragraphs(lines.toList(), screenWidth = 500).map { group -> group.joinToString(" ") { it.text } }

    @Test
    fun bulletIsJoinedToItsIndentedLines() {
        val first = line("• organize, scrape and", 0)
        val second = Line(line("customize your files", 26).words.map { Word(it.text, Area(it.area.left + 20, 26, it.area.right + 20, 46)) })
        assertEquals(1, ScreenText.rejoin(listOf(listOf(first), listOf(second))).size)
    }

    @Test
    fun linkStaysApart() {
        assertEquals(
            listOf("Windows version with source", "https://example.com/launcher", "and the Android one"),
            texts(line("Windows version with source", 0), line("https://example.com/launcher", 26), line("and the Android one", 52)),
        )
        assertEquals(2, ScreenText.rejoin(listOf(listOf(line("see the page", 0)), listOf(line("https://example.com", 26)))).size)
    }

    @Test
    fun wrappedLinesStayTogether() = assertEquals(
        listOf("this is a long sentence that wraps on two lines"),
        texts(line("this is a long sentence", 0), line("that wraps on two lines", 26)),
    )

    @Test
    fun menuItemsAreSeparated() = assertEquals(
        listOf("Home", "Popular posts today", "Settings"),
        texts(line("Home", 0), line("Popular posts today", 26), line("Settings", 52)),
    )

    @Test
    fun shortListIsSeparated() =
        assertEquals(listOf("Privacy policy", "Log out"), texts(line("Privacy policy", 0), line("Log out", 26)))

    @Test
    fun buttonsOnTheSameRowAreSeparated() {
        val row = Line(listOf(Word("Share", Area(0, 0, 50, 20)), Word("Reply", Area(100, 0, 150, 20))))
        assertEquals(2, ScreenText.splitColumns(row) { _, _ -> false }.size)
        assertEquals("un'emoji in mezzo non separa", 1, ScreenText.splitColumns(row) { _, _ -> true }.size)
    }

    @Test
    fun glossaryCoversButtons() {
        assertEquals("Condividi", InterfaceGlossary.find("Share"))
        assertEquals("ISCRIVITI", InterfaceGlossary.find("SUBSCRIBE"))
        assertEquals(null, InterfaceGlossary.find("Share your story"))
    }

    @Test
    fun brokenSentenceIsRejoinedInReadingOrder() {
        val groups = listOf(listOf(line("Reply", 80)), listOf(line("ever gave you?", 26)), listOf(line("What your parents", 0)))
        assertEquals(
            listOf("What your parents ever gave you?", "Reply"),
            ScreenText.rejoin(groups).map { group -> group.joinToString(" ") { it.text } },
        )
    }

    @Test
    fun titleIsSeparatedFromBody() = assertEquals(
        2,
        texts(line("Big title here", 0, height = 40), line("smaller body text", 46)).size,
    )

    @Test
    fun namesAndNumbersAreKept() {
        listOf("12:45", "u/dark_rider", "r/AskReddit", "@someone", "1.2k", "DarkKnight", "youtube.com/watch", "3h")
            .forEach { assertFalse(it, ScreenText.isTranslatable(it)) }
        listOf("Share", "3 hours ago", "u/bob posted this", "LOL no way").forEach { assertTrue(it, ScreenText.isTranslatable(it)) }
    }
}
