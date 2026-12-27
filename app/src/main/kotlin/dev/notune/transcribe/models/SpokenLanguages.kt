package dev.notune.transcribe.models

import dev.notune.transcribe.engine.LanguageChoice
import dev.notune.transcribe.engine.LanguageNames
import dev.notune.transcribe.engine.ModelInfo
import java.util.Locale

/** A language that one of the installed models understands. */
data class SpokenLanguage(val modelId: String, val code: String, val name: String) {
    /** For a small key: "FA". */
    val short: String get() = LanguageChoice.base(code).uppercase(Locale.ROOT)
}

object SpokenLanguages {
    /** All languages of [models] by name. If two models know the same one, its name tells which model it is. */
    fun list(models: List<Pair<InstalledModel, ModelInfo>>, locale: Locale): List<SpokenLanguage> {
        val all = models.flatMap { (model, info) -> info.languages.map { Triple(model, it, LanguageNames.of(it, locale)) } }
        val count = all.groupingBy { it.third }.eachCount()
        return all.map { (model, code, name) -> SpokenLanguage(model.id, code, if (count[name] == 1) name else "$name (${model.title})") }
    }
}
