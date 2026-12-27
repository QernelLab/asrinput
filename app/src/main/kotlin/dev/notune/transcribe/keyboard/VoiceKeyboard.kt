package dev.notune.transcribe.keyboard

import android.Manifest
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.unit.dp
import dev.notune.transcribe.app
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.dictation.Dictation.State
import dev.notune.transcribe.dictation.DictationService
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.LanguageChoice
import dev.notune.transcribe.models.SpokenLanguage
import dev.notune.transcribe.models.SpokenLanguages
import dev.notune.transcribe.ui.MainActivity
import dev.notune.transcribe.ui.ServiceView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** A keyboard for dictation: one big button and the few keys that go with it. */
open class VoiceKeyboard : InputMethodService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val host = ServiceView()
    private val editor = Editor(this)
    private val keys = KeyboardState()

    private var shown = false
    private var field = 0  // counts up whenever another text field gets the focus
    private var watching: Job? = null

    override fun onCreate() {
        super.onCreate()
        scope.launch { app.pendingText.text.collect { keys.pending.value = it } }
        scope.launch {
            combine(app.models.models, app.models.selectedId, app.settings.language.flow) { models, id, setting -> Triple(models, id, setting) }
                .collectLatest { (models, id, setting) ->
                    val known = models.mapNotNull { model -> app.models.info(model)?.let { model to it } }
                    val languages = SpokenLanguages.list(known, resources.configuration.locales[0])
                    val code = known.firstOrNull { it.first.id == id }?.let { LanguageChoice.resolve(it.second, setting, Engine.phoneLanguages()) }
                    keys.languages.value = languages
                    keys.language.value = languages.firstOrNull { it.modelId == id && it.code == code }
                }
        }
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let(host::attachTo)
        return host.create(this) {
            Keyboard(
                state = keys,
                window = window.window,
                onRecord = ::onRecord,
                onCancel = ::onCancel,
                onSwitch = ::onSwitch,
                onSpace = editor::space,
                onBackspace = editor::backspace,
                onEnter = editor::enter,
                spaceSlide = KeySlide(10.dp, editor::beginSlide, editor::slideCursor, editor::endSlide),
                backspaceSlide = KeySlide(16.dp, editor::beginSlide, editor::slideDelete, editor::endSlide, onlyLeft = true),
                onInsertPending = ::insertPending,
                onDismissPending = { app.pendingText.take() },
                onFix = ::openApp,
                onLanguage = ::choose,
            )
        }
    }

    // A small voice keyboard never needs the whole screen, and it is just as
    // useful next to a real keyboard.
    override fun onEvaluateFullscreenMode() = false

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) {
            field++
            editor.onNewField()
        } else {
            editor.onNewText()
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        keys.enterAction.value = Editor.enterAction(info)
        keys.password.value = Editor.isPassword(info?.inputType ?: 0)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        editor.onSelectionChanged(newSelStart, newSelEnd, candidatesEnd)
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (host.isOutdated(this)) setInputView(onCreateInputView())
        host.visible = true
        keys.missing.value = missing()
        if (shown) return
        shown = true
        val busy = watching?.isActive == true
        // Clears an old message, but not a recording that can still be saved.
        if (!busy && (keys.dictation.value?.state?.value as? Finished.Failed)?.canRetry != true) keys.dictation.value = null
        if (!busy && app.settings.recordOnOpen.value && keys.missing.value == null) record()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        host.visible = false
        if (!shown) return
        shown = false
        keys.release()
        keys.leaving.value = null  // the text could not be inserted now, so stay to offer it
        editor.endSlide(delete = false)
        editor.onNewText()
        val dictation = keys.dictation.value ?: return
        if (dictation.state.value == State.Recording && !app.settings.recordWhenHidden.value) dictation.stop()
    }

    private fun missing(): KeyboardState.Missing? = when {
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> KeyboardState.Missing.MICROPHONE
        app.models.selected() == null -> KeyboardState.Missing.MODEL
        else -> null
    }

    private fun onRecord() {
        if (keys.leaving.value != null) return
        keys.choosing.value = false
        val dictation = keys.dictation.value
        when (val state = dictation?.state?.value) {
            State.Recording -> dictation.stop()
            State.Transcribing -> Unit
            is Finished.Failed -> if (state.canRetry) {
                dictation.retry()
                watch(dictation)
            } else {
                record()
            }
            else -> record()
        }
    }

    /** For the next dictation. */
    private fun choose(language: SpokenLanguage) {
        keys.choosing.value = false
        app.settings.language.value = language.code
        if (app.models.selected()?.id != language.modelId) {
            app.models.select(language.modelId)
            app.speedTest.reset()
            app.engine.warmUp()
        }
    }

    private fun record() {
        if (Editor.isPassword(currentInputEditorInfo?.inputType ?: 0)) return  // the status line tells why
        keys.missing.value = missing()
        if (keys.missing.value != null) return openApp()
        val dictation = app.dictations.start()
        keys.dictation.value = dictation
        editor.beginDictation()
        window.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (app.settings.recordWhenHidden.value) {
            // Only possible while the keyboard is visible, so before it is needed.
            DictationService.onStopRecording = dictation::stop
            DictationService.start(this, recording = true)
        }
        watch(dictation)
    }

    /** Puts the text into the field in which the dictation began, while it is spoken and at the end. */
    private fun watch(dictation: Dictation) {
        val target = field
        watching?.cancel()
        watching = scope.launch {
            val writing = launch {
                dictation.words.collect { if (shown && field == target) editor.showDictation(it) }
            }
            val result = dictation.await()
            writing.cancel()
            // The second tap of a double tap must not land on the other keyboard.
            keys.leaving.value?.let { delay(it + DOUBLE_TAP - SystemClock.uptimeMillis()) }
            onDictationOver()
            val leaving = keys.leaving.value != null
            keys.leaving.value = null
            when (result) {
                is Finished.Text -> {
                    val sameField = shown && field == target
                    // The other keyboard would replace a selected text with the first letter typed.
                    val select = app.settings.selectInsertedText.value && !leaving
                    if (!sameField || !editor.finishDictation(result.text, select)) {
                        keep(result.text)  // and stay, because it is offered here
                    } else if (leaving) {
                        switchAway()
                    }
                }
                Finished.Nothing -> {
                    if (shown && field == target) editor.live.remove()
                    if (leaving) switchAway()
                }
                Finished.Cancelled -> Unit
                is Finished.Failed -> editor.live.settle()
            }
        }
    }

    /** Offers the part of the text that is not in a field yet. */
    private fun keep(text: String) {
        editor.live.settle()
        editor.live.rest(text).let { if (it.isNotEmpty()) app.pendingText.add(it) }
    }

    private fun onDictationOver() {
        DictationService.stop()
        window.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun onCancel() {
        if (watching?.isActive == true) {
            watching?.cancel()
            onDictationOver()
            editor.live.remove()
        }
        keys.dictation.value?.cancel()
        keys.dictation.value = null
        keys.leaving.value = null
    }

    /**
     * Goes to the other keyboard once the text of a running dictation is inserted.
     * A double tap goes there without the text. A later second tap goes there at
     * once too, but the text is kept.
     */
    private fun onSwitch() {
        val dictation = keys.dictation.value
        if (dictation == null || watching?.isActive != true) return switchAway()
        val now = SystemClock.uptimeMillis()
        val asked = keys.leaving.value
        if (asked == null) {
            keys.leaving.value = now
            dictation.stop()
            return
        }
        if (now - asked < DOUBLE_TAP) {
            onCancel()
        }
        keys.leaving.value = null
        switchAway()
    }

    private fun insertPending() {
        val text = app.pendingText.take() ?: return
        if (!editor.insert(text, select = false)) app.pendingText.add(text)
    }

    /** To the keyboard used before, or to any other; if there is none, at least out of the way. */
    private fun switchAway() {
        val manager = getSystemService(InputMethodManager::class.java)
        if (Build.VERSION.SDK_INT >= 28) {
            if (switchToPreviousInputMethod() || switchToNextInputMethod(false)) return
        } else {
            val token = window.window?.attributes?.token
            @Suppress("DEPRECATION")
            if (token != null && (manager.switchToLastInputMethod(token) || manager.switchToNextInputMethod(token, false))) return
        }
        val others = manager.enabledInputMethodList.any { it.packageName != packageName }
        when {
            others && !isTelevision() -> manager.showInputMethodPicker()
            others -> switchTo(manager.enabledInputMethodList.first { it.packageName != packageName }.id)
            else -> {
                requestHideSelf(0)
                try {
                    startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) {
                    // Some televisions have no such page. The keyboard is out of the way at least.
                }
            }
        }
    }

    private fun switchTo(id: String) = switchInputMethod(id)

    private fun isTelevision() =
        getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

    /** To the place in the app where the missing thing can be added. */
    private fun openApp() {
        val screen = if (keys.missing.value == KeyboardState.Missing.MODEL) MainActivity.SCREEN_MODELS else null
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCREEN, screen)
                .putExtra(MainActivity.EXTRA_ASK_MICROPHONE, keys.missing.value == KeyboardState.Missing.MICROPHONE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    // ---- Remote controls: a keyboard gets no focus, so it moves its own. ----

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (isInputViewShown && isTelevision() && keys.onRemoteKey(keyCode, down = true, repeat = event.repeatCount)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (isInputViewShown && isTelevision() && keys.onRemoteKey(keyCode, down = false, repeat = 0)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        // The text of a running dictation is kept, wherever the keyboard goes.
        val dictation = keys.dictation.value
        if (dictation != null && watching?.isActive == true) {
            val app = app
            val live = editor.live.apply { settle() }
            if (dictation.state.value == State.Recording) dictation.stop()
            DictationService.start(app, recording = false)  // Android soon freezes apps without one
            app.scope.launch(Dispatchers.Main) {
                (dictation.await() as? Finished.Text)?.let { live.rest(it.text) }?.let { if (it.isNotEmpty()) app.pendingText.add(it) }
                DictationService.stop()
            }
        }
        scope.cancel()
        host.destroy()
        super.onDestroy()
    }

    private companion object {
        /** Milliseconds from the first tap to the second. */
        const val DOUBLE_TAP = 400L
    }
}
