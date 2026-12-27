package dev.notune.transcribe.engine

import java.util.Locale

/** What a model file says about itself: the codes of its languages. */
data class ModelInfo(val languages: List<String>) {
    companion object {
        internal fun parse(codes: ByteArray) = ModelInfo(codes.toString(Charsets.UTF_8).split(',').filter { it.isNotEmpty() })
    }
}

object LanguageChoice {
    const val AUTOMATIC = "auto"

    /**
     * The one language to listen for. The models cannot find it out.
     *
     * The user's setting comes first, then the best guess from [hints] (the
     * asking app, then the languages of the phone).
     */
    fun resolve(info: ModelInfo, setting: String, hints: List<String>): String {
        if (setting != AUTOMATIC) find(info, setting)?.let { return it }
        return hints.firstNotNullOfOrNull { find(info, it) } ?: find(info, "en") ?: info.languages.first()
    }

    /** The model's own code for a language tag: "de-AT" finds "de-AT", "de" or "de-DE". */
    fun find(info: ModelInfo, tag: String): String? {
        val wanted = tag.replace('_', '-')
        val base = base(wanted)
        return info.languages.firstOrNull { it.equals(wanted, ignoreCase = true) }
            ?: info.languages.firstOrNull { it.equals(base, ignoreCase = true) }
            ?: info.languages.firstOrNull { base(it).equals(base, ignoreCase = true) }
    }

    fun base(tag: String): String = when (val base = tag.substringBefore('-').substringBefore('_').lowercase()) {
        "nb", "nn" -> "no"
        else -> base
    }
}

/** The names of languages in the language of the app. */
object LanguageNames {
    /** Codes of tinyasr that Android writes differently. */
    private val tags = mapOf("sr_latn" to "sr-Latn", "no-Bokmål" to "nb", "no-Nynorsk" to "nn")

    /** With a capital letter, as in any list. */
    fun of(code: String, locale: Locale): String {
        tags[code]?.let { return display(it, locale) }
        // Names of variants that Android does not know: "ar-Levantine" is "Arabic (Levantine)".
        val variant = code.substringAfter('-', "")
        val known = variant.isEmpty() || variant.length == 2 || variant.length == 4 && variant != "Gulf"
        return if (known) display(code, locale) else "${display(code.substringBefore('-'), locale)} (${variant.replace('-', ' ')})"
    }

    /** The languages of a model without their variants: "English, Russian, Ukrainian". */
    fun title(codes: List<String>, locale: Locale): String =
        codes.map { it.substringBefore('-').substringBefore('_') }.distinct().joinToString(", ") { display(it, locale) }

    private fun display(tag: String, locale: Locale): String =
        Locale.forLanguageTag(tag).getDisplayName(locale).ifEmpty { tag }.replaceFirstChar { it.titlecase(locale) }
}
