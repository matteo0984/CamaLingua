package com.geminiscreentranslator.gemini

data class GeminiModel(val id: String, val description: String)

object GeminiModels {
    /** Dal 1° dicembre 2026 Google reindirizza qui le richieste a gemini-2.5-flash. */
    const val DEFAULT = "gemini-3.5-flash-lite"

    val suggested = listOf(
        GeminiModel(DEFAULT, "Consigliato: veloce ed economico"),
        GeminiModel("gemini-3.6-flash", "Più accurato"),
        GeminiModel("gemini-3.8-flash", "Il più accurato, più lento"),
        GeminiModel("gemini-2.5-flash", "Ritirato: Google lo reindirizza a 3.5 Flash-Lite"),
    )

    /**
     * Livello di ragionamento minimo accettato dal modello: tradurre non ne richiede altro.
     * null = parametro omesso, perché i modelli che non lo supportano rispondono con un errore.
     */
    fun thinkingLevel(model: String): String? = when {
        model.startsWith("gemini-3.8-flash") -> "LOW"
        model.startsWith("gemini-3.") && "flash" in model -> "MINIMAL"
        else -> null
    }
}
