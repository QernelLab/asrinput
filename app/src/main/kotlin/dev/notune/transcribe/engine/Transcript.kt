package dev.notune.transcribe.engine

import org.json.JSONArray
import org.json.JSONObject

/** The text of one recognition, put together from what tinyasr reports. */
class Transcript {
    /** Words that no longer change. */
    var fixed = ""
        private set

    /** Words that may still change; they follow [fixed]. */
    var open = ""
        private set

    /** Where the last of the [fixed] words ends, in seconds. */
    var fixedUntil = 0.0
        private set

    val text: String get() = fixed + open

    internal fun add(events: String) {
        val list = JSONArray(events)
        for (i in 0 until list.length()) {
            val event = list.getJSONObject(i)
            when (event.getString("type")) {
                "commit" -> {
                    val words = event.getJSONArray("words")
                    fixed = append(fixed, words)
                    fixedUntil = lastEnd(words)
                    open = ""
                }
                "replace" -> {
                    fixed = append("", event.getJSONArray("words"))
                    open = ""
                }
                "partial" -> {
                    val all = append(append(fixed, event.getJSONArray("open")), event.getJSONArray("tail"))
                    open = all.substring(fixed.length)
                }
            }
        }
    }

    /** Call after the last [add]. A sentence without an end gets "..." from the model, which nobody said. */
    internal fun end() {
        fixed = text.removeSuffix("...").removeSuffix("…")
        open = ""
    }

    private fun append(before: String, words: JSONArray): String {
        val out = StringBuilder(before)
        for (i in 0 until words.length()) {
            val word: JSONObject = words.getJSONObject(i)
            if (out.isNotEmpty() && !word.optBoolean("join")) out.append(' ')
            out.append(word.getString("text"))
        }
        return out.toString()
    }

    private fun lastEnd(words: JSONArray): Double =
        if (words.length() == 0) fixedUntil else words.getJSONObject(words.length() - 1).getDouble("end")
}
