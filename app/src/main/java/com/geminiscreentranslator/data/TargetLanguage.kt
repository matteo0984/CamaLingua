package com.geminiscreentranslator.data

import java.util.Locale

/** Lingue in cui si può tradurre, con il codice usato anche dal traduttore sul telefono. */
object TargetLanguage {
    const val DEFAULT = "it"

    val codes = listOf("it", "en", "es", "fr", "de", "pt", "ro", "nl", "pl", "sq", "uk", "ru", "tr")

    /** Nome in italiano, minuscolo: "francese". */
    fun name(code: String): String = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ITALIAN)

    fun title(code: String): String = name(code).replaceFirstChar { it.titlecase(Locale.ITALIAN) }
}
