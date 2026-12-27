package dev.notune.transcribe.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.view.inputmethod.InputMethodManager
import dev.notune.transcribe.app

/** What still stands between the user and voice typing. */
enum class SetupStep { MICROPHONE, MODEL, KEYBOARD }

data class Setup(val missing: List<SetupStep>) {
    val keyboardOn get() = SetupStep.KEYBOARD !in missing

    companion object {
        fun check(context: Context): Setup {
            val keyboards = context.getSystemService(InputMethodManager::class.java).enabledInputMethodList
            return Setup(
                buildList {
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(SetupStep.MICROPHONE)
                    if (context.app.models.selected() == null) add(SetupStep.MODEL)
                    if (keyboards.none { it.packageName == context.packageName }) add(SetupStep.KEYBOARD)
                },
            )
        }
    }
}
