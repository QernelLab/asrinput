package dev.notune.transcribe.keyboard

import dev.notune.transcribe.dictation.Dictation.Words
import dev.notune.transcribe.engine.TextJoiner

/**
 * Writes a dictation into a text field while it is still spoken.
 *
 * Words that may change are composing text, which the field underlines. When
 * anything else touches the text, what stands there stays as it is, and only
 * the words after it are still written.
 */
internal class LiveText(private val field: Field) {
    /** The text around the cursor. Null or false when there is no field that answers. */
    interface Field {
        fun before(count: Int): CharSequence?
        fun after(count: Int): CharSequence?

        /** Both replace the composing text. */
        fun compose(text: String): Boolean
        fun commit(text: String): Boolean
        fun finishComposing()
        fun delete(count: Int)
    }

    private var shown = ""  // the whole dictation as it was last written
    private var settled = 0  // how many of its words are no longer ours to change
    private var committed = ""  // what was written for good since then, as in the dictation
    private var space = ""  // stands before the composing text

    /** Whether words stand in the field that may still change. */
    var composing = false
        private set

    /** What was written since the user last touched the text. It stands before the cursor. */
    var written = ""
        private set

    /** Writes what is new. Returns false when there is no field to take it. */
    fun show(words: Words): Boolean {
        val fixed = rest(words.fixed)
        val all = rest(words.text)
        if (!fixed.startsWith(committed) || !all.startsWith(fixed)) return true  // the end sorts it out
        if (all == committed && !composing) return true
        if (!composing) space = spaceBefore(all.substring(committed.length))
        val done = fixed.substring(committed.length)
        if (done.isNotBlank()) {
            val text = space + done.trimStart()
            if (!field.commit(text)) return false
            written += text
            committed = fixed
            composing = false
            space = all.substring(fixed.length).takeWhile { it.isWhitespace() }
        }
        val open = all.substring(committed.length).trimStart()
        if (open.isNotEmpty() || composing) {
            if (!field.compose(if (open.isEmpty()) "" else space + open)) return false
            composing = open.isNotEmpty()
        }
        shown = words.text
        return true
    }

    /** Writes the end of the dictation. Returns false when there is no field to take it; then [rest] is left over. */
    fun finish(text: String): Boolean {
        val all = rest(text)
        // Usually all of it begins with what stands there. If not, that stays: it was final.
        val end = (if (all.startsWith(committed)) all.substring(committed.length) else "").trimStart()
        if (end.isEmpty() && !composing) return true
        if (!composing) space = spaceBefore(end)
        val fitted = if (end.isEmpty()) "" else space + TextJoiner.fit(null, end, field.after(16))
        if (!field.commit(fitted)) return false
        written += fitted
        composing = false
        committed = all
        shown = text
        return true
    }

    /** Something else is about to change the text or the cursor, or already did. */
    fun settle() {
        if (composing) field.finishComposing()
        composing = false
        if (shown.isNotEmpty()) settled = WORD.findAll(shown).count()
        committed = ""
        written = ""
    }

    /** Takes the dictation out of the field again. */
    fun remove() {
        if (composing) field.compose("")
        composing = false
        if (written.isNotEmpty() && field.before(written.length)?.toString() == written) field.delete(written.length)
        written = ""
    }

    /** The part of a dictation that did not reach the field before [settle]. */
    fun rest(text: String): String {
        if (settled == 0) return text
        val last = WORD.findAll(text).elementAtOrNull(settled - 1) ?: return ""
        return text.substring(last.range.last + 1).trimStart()
    }

    private fun spaceBefore(text: String): String {
        val word = text.trimStart()
        return if (word.isEmpty()) "" else TextJoiner.fit(field.before(64), word, null).removeSuffix(word)
    }

    private companion object {
        /** Scripts without spaces count by character. */
        const val DENSE = "\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsThai}\\p{IsLao}\\p{IsKhmer}\\p{IsMyanmar}"
        val WORD = Regex("[$DENSE]|[^\\s$DENSE]*[\\p{L}\\p{N}&&[^$DENSE]][^\\s$DENSE]*")
    }
}
