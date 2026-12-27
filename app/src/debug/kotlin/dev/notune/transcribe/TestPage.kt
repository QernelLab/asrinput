package dev.notune.transcribe

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Text fields as other apps have them. Only in debug builds. */
class TestPage : Activity() {
    /** A text field that can also behave like one in a browser: it selects a moment later, and tells where the cursor is until then. */
    class Field(context: Context) : EditText(context) {
        var likeBrowser = false

        override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
            val connection = super.onCreateInputConnection(info) ?: return null
            return object : InputConnectionWrapper(connection, false) {
                override fun setSelection(start: Int, end: Int): Boolean =
                    if (likeBrowser && start != end) post { super.setSelection(start, end) } else super.setSelection(start, end)
            }
        }
    }

    lateinit var note: Field
    lateinit var search: EditText
    lateinit var send: EditText
    lateinit var password: EditText
    lateinit var log: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        fun field(name: String, type: Int, action: Int) = Field(this).also {
            it.hint = name
            it.inputType = type
            it.imeOptions = action
            it.id = name.hashCode() and 0xFFFFFF
            it.setOnEditorActionListener { _, id, _ -> log.append("$name action $id\n"); id != EditorInfo.IME_NULL && id != EditorInfo.IME_ACTION_UNSPECIFIED }
            page.addView(it)
        }
        note = field("note", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_NONE)
        search = field("search", InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH)
        send = field("send", InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND)
        password = field("password", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE)
        log = TextView(this).also(page::addView)
        setContentView(page)
        current = this
    }

    companion object {
        var current: TestPage? = null
    }
}
