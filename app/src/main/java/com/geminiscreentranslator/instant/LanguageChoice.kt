package com.geminiscreentranslator.instant

/** Decide la lingua di un testo dai candidati del riconoscitore, che sulle frasi brevi sbaglia spesso. */
object LanguageChoice {
    /** Lingue che si incontrano davvero: bastano meno prove che per una lingua rara. */
    private val common = setOf("en", "it", "es", "fr", "de", "pt")

    /** [candidates]: lingua e confidenza, dalla più probabile. [fallback]: lingua del resto dello schermo. [target]: lingua in cui si traduce. */
    fun choose(text: String, candidates: List<Pair<String, Float>>, fallback: String, target: String = "it"): String {
        val words = text.split(' ').count { word -> word.any { it.isLetter() } }
        return candidates.firstOrNull { (language, confidence) ->
            when (language) {
                "en", target, fallback -> confidence >= 0.2f
                in common -> words >= 2 && confidence >= 0.5f
                else -> text.length >= 40 && confidence >= 0.9f
            }
        }?.first ?: fallback
    }
}
