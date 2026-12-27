package dev.notune.transcribe.keyboard

import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.engine.TextJoiner
import kotlin.math.abs

/** Changes the text field that the keyboard is connected to. */
internal class Editor(private val service: InputMethodService) {
    /** Where the last inserted text stands selected, or null. */
    private var ownSelection: IntRange? = null

    /** What a finger is doing on the space bar or the delete key, and where its text begins in the field. */
    private var slide: Slide? = null
    private var slideOffset = 0

    /** Whether the field has told that selection. Browsers first tell where the cursor was before it. */
    private var ownSelectionSeen = false

    /** The dictation that is being written, or the last one. */
    var live = LiveText(Connection())
        private set

    private inner class Connection : LiveText.Field {
        private val connection get() = service.currentInputConnection
        override fun before(count: Int) = connection?.getTextBeforeCursor(count, 0)
        override fun after(count: Int) = connection?.getTextAfterCursor(count, 0)
        override fun compose(text: String) = connection?.setComposingText(text, 1) == true
        override fun commit(text: String) = connection?.commitText(text, 1) == true
        override fun finishComposing() { connection?.finishComposingText() }
        override fun delete(count: Int) { connection?.deleteSurroundingText(count, 0) }
    }

    fun beginDictation() {
        live.settle()
        live = LiveText(Connection())
    }

    /** Shows the words of the running dictation. */
    fun showDictation(words: Dictation.Words) {
        if (words.text.isEmpty() || slide != null) return
        val connection = service.currentInputConnection ?: return
        // Terminals and the like take text but do not let it change.
        if (service.currentInputEditorInfo?.inputType == InputType.TYPE_NULL) return
        batch(connection) {
            releaseSelection()
            // The user can still cancel, so a selected text is not replaced before the end.
            if (live.composing || connection.getSelectedText(0).isNullOrEmpty()) live.show(words)
        }
    }

    /** Writes what is still missing. Returns false when there is no field to take it. */
    fun finishDictation(text: String, select: Boolean): Boolean {
        val connection = service.currentInputConnection ?: return false
        return batch(connection) {
            releaseSelection()
            live.finish(text).also { if (it && select) select(connection, live.written.length) }
        }
    }

    private fun <T> batch(connection: InputConnection, work: () -> T): T {
        connection.beginBatchEdit()
        try {
            return work()
        } finally {
            connection.endBatchEdit()
        }
    }

    /** [composingEnd] is -1 when the field has no composing text or does not tell. */
    fun onSelectionChanged(start: Int, end: Int, composingEnd: Int) {
        // The cursor always follows the composing text, unless the user puts it elsewhere.
        if (live.composing && composingEnd >= 0 && (start != end || end != composingEnd)) live.settle()
        val own = ownSelection ?: return
        if (own.first == start && own.last == end) {
            ownSelectionSeen = true
        } else if (ownSelectionSeen) {
            ownSelection = null  // it moved, so it is no longer the one we made
        }
    }

    /** Also when an app sets its text anew, for example after sending a message. */
    fun onNewText() = live.settle()

    fun onNewField() {
        live.settle()
        ownSelection = null
        slide = null
    }

    /** Inserts dictated [text] with fitting spaces. Returns false when there is no field to take it. */
    fun insert(text: String, select: Boolean): Boolean {
        val connection = service.currentInputConnection ?: return false
        return batch(connection) {
            live.settle()
            releaseSelection()
            connection.finishComposingText()
            val fitted = TextJoiner.fit(connection.getTextBeforeCursor(64, 0), text, connection.getTextAfterCursor(16, 0))
            connection.commitText(fitted, 1).also { if (it && select) select(connection, fitted.length) }
        }
    }

    /** Selects the last [length] characters before the cursor. */
    private fun select(connection: InputConnection, length: Int) {
        if (length == 0) return
        val field = connection.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val end = field.startOffset + field.selectionEnd
        val start = end - length
        if (start < 0) return
        ownSelection = IntRange(start, end)
        ownSelectionSeen = false
        if (!connection.setSelection(start, end)) ownSelection = null
    }

    /** Typing must not replace text that is selected only for a quick undo or by a finger that still slides. */
    private fun releaseSelection() {
        endSlide(delete = false)
        val selection = ownSelection ?: return
        ownSelection = null
        val connection = service.currentInputConnection ?: return
        // Without word from the field, make sure that the user has not put the cursor elsewhere.
        if (!ownSelectionSeen && connection.getSelectedText(0)?.length != selection.last - selection.first) return
        connection.setSelection(selection.last, selection.last)
    }

    fun space() {
        live.settle()
        releaseSelection()
        service.currentInputConnection?.commitText(" ", 1)
    }

    /** Deletes the selection or one character, just like the key of a real keyboard. */
    fun backspace() {
        live.settle()
        endSlide(delete = false)
        ownSelection = null
        service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    /** A finger begins to slide. Until it is lifted, it works on the text as it is now. */
    fun beginSlide() {
        slide = null
        live.settle()
        val connection = service.currentInputConnection ?: return
        connection.finishComposingText()
        val before = connection.getTextBeforeCursor(SLIDE_REACH, 0)?.toString() ?: return
        val selected = connection.getSelectedText(0)?.toString().orEmpty()
        val after = connection.getTextAfterCursor(SLIDE_REACH, 0)?.toString().orEmpty()
        // What onUpdateSelection told may be about an older text. If the field does not answer
        // but all the text before the cursor is here, the position is known anyway.
        val field = connection.getExtractedText(ExtractedTextRequest(), 0)
        val start = field?.let { it.startOffset + minOf(it.selectionStart, it.selectionEnd) }?.takeIf { it >= before.length }
            ?: if (before.length < SLIDE_REACH) before.length else return
        slideOffset = start - before.length
        val end = before.length + selected.length
        // After a dictation, the cursor is at the end of the new text, even if that is selected.
        slide = Slide(before + selected + after, if (ownSelection != null) end else before.length, end)
        ownSelection = null
    }

    /** Moves the cursor [by] characters to the right. Returns whether it moved. */
    fun slideCursor(by: Int): Boolean {
        if (service.currentInputEditorInfo?.inputType == InputType.TYPE_NULL) {
            // A terminal, for example. It has no text to look at, but knows the arrow keys.
            repeat(abs(by)) { service.sendDownUpKeyEvents(if (by < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) }
            return true
        }
        val slide = slide ?: return false
        return slide.moveCursor(by).also { showSlide(slide) }
    }

    /** Selects a word more for every step to the left. Returns whether the selection changed. */
    fun slideDelete(by: Int): Boolean {
        val slide = slide ?: return false
        return slide.selectWords(-by).also { showSlide(slide) }
    }

    private fun showSlide(slide: Slide) {
        service.currentInputConnection?.setSelection(slideOffset + slide.start, slideOffset + slide.end)
    }

    /** The finger is up. Deletes the selected words, or gives them back. */
    fun endSlide(delete: Boolean) {
        val slide = slide ?: return
        this.slide = null
        if (!slide.hasWords) return
        val connection = service.currentInputConnection ?: return
        if (delete) {
            connection.beginBatchEdit()
            connection.setSelection(slideOffset + slide.end, slideOffset + slide.end)
            connection.deleteSurroundingText(slide.end - slide.start, 0)
            connection.endBatchEdit()
        } else {
            slide.giveBackWords()
            showSlide(slide)
        }
    }

    /** Sends, searches or goes on where the field expects it, and starts a new line elsewhere. */
    fun enter() {
        live.settle()
        releaseSelection()
        val connection = service.currentInputConnection ?: return
        val info = service.currentInputEditorInfo
        when (val action = enterAction(info)) {
            null -> if (info != null && info.inputType == InputType.TYPE_NULL) {
                service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            } else {
                connection.commitText("\n", 1)
            }
            else -> connection.performEditorAction(action)
        }
    }

    companion object {
        /** Characters on each side of the cursor. No finger slides farther in one go. */
        private const val SLIDE_REACH = 4000

        /** Not for visible passwords: some apps call any text so that must not be corrected. */
        fun isPassword(inputType: Int): Boolean {
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            return when (inputType and InputType.TYPE_MASK_CLASS) {
                InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else -> false
            }
        }

        /** The action behind the enter key, or null for a new line. */
        fun enterAction(info: EditorInfo?): Int? {
            if (info == null) return null
            if (info.actionLabel != null && info.actionId != 0) return info.actionId
            if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return null
            return when (val action = info.imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_DONE, EditorInfo.IME_ACTION_PREVIOUS -> action
                else -> null
            }
        }
    }
}
