package com.geminiscreentranslator

import com.geminiscreentranslator.instant.LanguageChoice.choose
import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageChoiceTest {
    @Test
    fun shortSpanishAndFrenchAreRecognized() {
        assertEquals("es", choose("Muchas gracias amigo", listOf("es" to 0.8f, "pt" to 0.1f), "en"))
        assertEquals("fr", choose("C'est la vie", listOf("fr" to 0.9f), "en"))
    }

    @Test
    fun rareLanguageNeedsStrongEvidence() {
        assertEquals("en", choose("Darius vs Lukas", listOf("lt" to 0.95f, "en" to 0.03f), "en"))
        assertEquals("nl", choose("Dit is een behoorlijk lange zin in het Nederlands", listOf("nl" to 0.99f), "en"))
    }

    @Test
    fun uncertainTextFollowsTheScreen() {
        assertEquals("en", choose("Post", listOf("fr" to 0.6f), "en"))
        assertEquals("de", choose("Hallo", listOf("nl" to 0.4f, "de" to 0.3f), "de"))
        assertEquals("en", choose("abc", emptyList(), "en"))
    }

    @Test
    fun textAlreadyInTheTargetLanguageIsRecognized() {
        assertEquals("ro", choose("Bună ziua", listOf("ro" to 0.4f, "it" to 0.1f), "en", target = "ro"))
        assertEquals("it", choose("Buona giornata", listOf("it" to 0.9f), "en", target = "en"))
    }
}
