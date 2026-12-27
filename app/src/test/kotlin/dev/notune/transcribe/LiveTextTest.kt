package dev.notune.transcribe

import dev.notune.transcribe.dictation.Dictation.Words
import dev.notune.transcribe.keyboard.LiveText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTextTest {
    /** A text field as Android has them. "|" is the cursor, "[]" the composing text. */
    private class Field(before: String = "", private var after: String = "") : LiveText.Field {
        var before = before
        var composing = ""
        var gone = false
        override fun before(count: Int) = (before + composing).takeLast(count)
        override fun after(count: Int) = after.take(count)
        override fun compose(text: String) = !gone.also { if (!it) composing = text }
        override fun commit(text: String) = !gone.also { if (!it) { before += text; composing = "" } }
        override fun finishComposing() { before += composing; composing = "" }
        override fun delete(count: Int) { before = before.dropLast(count) }
        override fun toString() = before + (if (composing.isEmpty()) "" else "[$composing]") + "|" + after
    }

    private fun LiveText.show(fixed: String, open: String = "") = show(Words(fixed, fixed + open))

    @Test fun wordsAppearChangeAndStay() {
        val field = Field("Well,")
        val live = LiveText(field)
        live.show("", "hello")
        assertEquals("Well,[ hello]|", field.toString())
        live.show("", "Hello word")
        assertEquals("Well,[ Hello word]|", field.toString())
        live.show("Hello world.", " How")
        assertEquals("Well, Hello world.[ How]|", field.toString())
        live.show("Hello world.", " How are")
        live.show("Hello world. How are you?")
        assertEquals("Well, Hello world. How are you?|", field.toString())
        live.show("Hello world. How are you?", " Fine")
        assertTrue(live.finish("Hello world. How are you? Fine."))
        assertEquals("Well, Hello world. How are you? Fine.|", field.toString())
        assertEquals(" Hello world. How are you? Fine.", live.written)
    }

    @Test fun insertsBetweenWords() {
        val field = Field("Before", "after")
        val live = LiveText(field)
        live.show("", "one")
        live.finish("one two")
        assertEquals("Before one two |after", field.toString())
    }

    @Test fun withoutLiveWordsAllComesAtTheEnd() {
        val field = Field("Hi.")
        assertTrue(LiveText(field).finish("There you are."))
        assertEquals("Hi. There you are.|", field.toString())
    }

    @Test fun wordsThatVanishLeaveNothing() {
        val field = Field("Hi")
        val live = LiveText(field)
        live.show("", "uh")
        live.show("", "")
        assertEquals("Hi|", field.toString())
        live.show("", "uh")
        live.finish("")
        assertEquals("Hi|", field.toString())
    }

    @Test fun cancelTakesTheTextOut() {
        val field = Field("Keep this")
        val live = LiveText(field)
        live.show("One two.", " Three")
        live.remove()
        assertEquals("Keep this|", field.toString())
    }

    @Test fun cancelLeavesForeignTextAlone() {
        val field = Field()
        val live = LiveText(field)
        live.show("One two.")
        field.before = "Something else."
        live.remove()
        assertEquals("Something else.|", field.toString())
    }

    @Test fun nothingIsWrittenTwiceAfterTheUserTyped() {
        val field = Field()
        val live = LiveText(field)
        live.show("One two.", " three for")
        live.settle()
        field.before += "\n"
        live.show("One two.", " three four five")
        assertEquals("One two. three for\n[five]|", field.toString())
        live.show("One two. Three, four, five.", " Six")
        live.finish("One two. Three, four, five. Six.")
        assertEquals("One two. three for\nfive. Six.|", field.toString())
        assertEquals("five. Six.", live.written)
    }

    @Test fun sentMessageIsNotRepeated() {
        val field = Field()
        val live = LiveText(field)
        live.show("See you.", " Bye")
        live.settle()
        field.before = ""
        live.finish("See you. Bye.")
        assertEquals("|", field.toString())
        assertEquals("", live.rest("See you. Bye."))
    }

    @Test fun whatMissedTheFieldIsLeftOver() {
        val field = Field()
        val live = LiveText(field)
        live.show("One two.", " three")
        field.gone = true
        assertFalse(live.finish("One two. Three four."))
        live.settle()
        assertEquals("four.", live.rest("One two. Three four."))
        assertEquals("nothing arrived", "One two.", LiveText(field).apply { show("One") }.also { it.settle() }.rest("One two."))
    }

    @Test fun languagesWithoutSpaces() {
        val field = Field("你好。")
        val live = LiveText(field)
        live.show("", "今天")
        assertEquals("你好。[今天]|", field.toString())
        live.settle()
        live.finish("今天天气好。")
        assertEquals("你好。今天天气好。|", field.toString())
    }

    @Test fun persian() {
        val field = Field("سلام.")
        val live = LiveText(field)
        live.show("", "حال شما")
        live.settle()
        live.finish("حال شما چطور است؟")
        assertEquals("سلام. حال شما چطور است؟|", field.toString())
    }
}
