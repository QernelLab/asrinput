package dev.notune.transcribe.ui

import android.content.ActivityNotFoundException
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.BuildConfig
import dev.notune.transcribe.R
import dev.notune.transcribe.app
import dev.notune.transcribe.engine.LanguageChoice
import dev.notune.transcribe.engine.LanguageNames
import dev.notune.transcribe.engine.ModelInfo
import dev.notune.transcribe.models.Catalog
import dev.notune.transcribe.models.CatalogModel
import dev.notune.transcribe.models.InstalledModel
import dev.notune.transcribe.models.ModelImport
import dev.notune.transcribe.models.SpeedTest
import java.util.Locale

@Composable
fun ModelsScreen(activity: MainActivity) {
    val app = activity.app
    val models by app.models.models.collectAsStateWithLifecycle()
    val selectedId by app.models.selectedId.collectAsStateWithLifecycle()
    val import by app.modelImport.state.collectAsStateWithLifecycle()
    val download by app.modelImport.download.collectAsStateWithLifecycle()
    val working = import is ModelImport.State.Copying || import is ModelImport.State.Downloading || import is ModelImport.State.Checking
    val selected = models.firstOrNull { it.id == selectedId }
    val info by produceState<ModelInfo?>(null, selected) { value = selected?.let { app.models.info(it) } }
    var deleting by remember { mutableStateOf<InstalledModel?>(null) }
    var choosingLanguage by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) app.modelImport.start(file)
    }
    val pick = {
        try {
            picker.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.not_on_this_device, Toast.LENGTH_LONG).show()
        }
    }

    // The result of an import is old news when the user comes back later.
    DisposableEffect(Unit) { onDispose { if (!activity.isChangingConfigurations) app.modelImport.dismiss() } }

    // Android may stop a download soon after the screen turns off.
    if (working && download != null) {
        val view = LocalView.current
        DisposableEffect(view) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
    }

    ScrollScreen(stringResource(R.string.model), activity::back) {
        SectionCard {
            SectionTitle(stringResource(R.string.models_installed))
            Column(Modifier.selectableGroup()) {
                for (model in models) {
                    ModelRow(model, model == selected, onSelect = {
                        app.models.select(model.id)
                        app.modelImport.dismiss()
                        app.speedTest.reset()
                        app.engine.warmUp()
                    }, onDelete = { deleting = model })
                }
            }
            // A download shows its progress in the list of models below.
            ImportRow(app.modelImport, if (download == null) import else ModelImport.State.Idle, onPick = if (working) null else pick)
        }

        if (selected != null) {
            val setting by app.settings.language.flow.collectAsStateWithLifecycle()
            SectionCard {
                SectionTitle(stringResource(R.string.language))
                val automatic = stringResource(R.string.language_automatic)
                val shown = info?.let { if (setting == LanguageChoice.AUTOMATIC) null else LanguageChoice.find(it, setting) }
                ListRow(
                    stringResource(R.string.spoken_language),
                    icon = R.drawable.ic_language,
                    supporting = when {
                        info?.languages?.size == 1 -> languageName(info!!.languages[0])
                        shown != null -> languageName(shown)
                        else -> automatic
                    },
                    onClick = if ((info?.languages?.size ?: 0) > 1) ({ choosingLanguage = true }) else null,
                )
            }
            SpeedCard(app.speedTest)
        }

        SectionCard {
            SectionTitle(stringResource(R.string.models_more))
            Text(
                stringResource(R.string.models_recommended_text),
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val locale = currentLocale()
            val catalog = remember(locale) {
                val collator = java.text.Collator.getInstance(locale)
                Catalog.models.filter { it != Catalog.included }.map { it.title(locale) to it }.sortedWith { a, b -> collator.compare(a.first, b.first) }
            }
            for ((title, model) in catalog) {
                CatalogRow(
                    title, model, models.any { it.id == model.id }, app.modelImport,
                    if (download == model) import else ModelImport.State.Idle,
                    onDownload = if (working) null else ({
                        app.speedTest.reset()
                        app.modelImport.download(model)
                    }),
                )
            }
        }
    }

    (import as? ModelImport.State.AskToReplace)?.let { question ->
        AlertDialog(
            onDismissRequest = app.modelImport::dismiss,
            title = { Text(stringResource(R.string.replace_title, question.title)) },
            text = { Text(stringResource(R.string.replace_text)) },
            confirmButton = { TextButton(app.modelImport::replace) { Text(stringResource(R.string.replace)) } },
            dismissButton = { TextButton(app.modelImport::dismiss) { Text(stringResource(R.string.cancel)) } },
        )
    }
    deleting?.let { model ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_title, model.title)) },
            text = { Text(stringResource(R.string.delete_text)) },
            confirmButton = {
                TextButton({
                    app.models.delete(model)
                    app.modelImport.dismiss()
                    app.speedTest.reset()
                    deleting = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (choosingLanguage) {
        info?.let { LanguageDialog(it, app.settings.language.value, onChoose = { code -> app.settings.language.value = code; choosingLanguage = false }) { choosingLanguage = false } }
    }
}

@Composable
private fun size(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
private fun ModelRow(model: InstalledModel, selected: Boolean, onSelect: () -> Unit, onDelete: () -> Unit) {
    val details = listOfNotNull(
        if (model.file == null) stringResource(R.string.model_included) else null,
        if (model.size > 0) size(model.size) else null,
    ).joinToString(" · ")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 64.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect).padding(start = 20.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected, onClick = null)
            Column(Modifier.padding(start = 20.dp)) {
                Text(model.title, style = MaterialTheme.typography.bodyLarge)
                Text(details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (model.file != null) {
            IconButton(onDelete) { AppIcon(R.drawable.ic_delete, description = stringResource(R.string.delete_named, model.title)) }
        }
        Spacer(Modifier.width(8.dp))
    }
}

/** The way in for a model file, and how far it got. */
@Composable
private fun ImportRow(import: ModelImport, state: ModelImport.State, onPick: (() -> Unit)?) {
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    when (state) {
        is ModelImport.State.Copying -> Working(stringResource(R.string.import_copying, state.title), state.progress, import::cancel)
        is ModelImport.State.Checking -> Working(stringResource(R.string.import_checking, state.title), -1f, import::cancel)
        is ModelImport.State.Done -> {
            ListRow(stringResource(R.string.import_done, state.title), live, icon = R.drawable.ic_check)
            ListRow(stringResource(R.string.import_model), icon = R.drawable.ic_add, onClick = onPick)
        }
        is ModelImport.State.Failed -> {
            FailedRow(state, live)
            ListRow(stringResource(R.string.import_model), icon = R.drawable.ic_add, onClick = onPick)
        }
        else -> ListRow(
            stringResource(R.string.import_model), icon = R.drawable.ic_add,
            supporting = stringResource(R.string.import_model_text), onClick = onPick,
        )
    }
}

@Composable
private fun FailedRow(state: ModelImport.State.Failed, modifier: Modifier) = ListRow(
    stringResource(
        when (state.problem) {
            ModelImport.Problem.CANNOT_READ -> R.string.import_cannot_read
            ModelImport.Problem.NO_SPACE -> R.string.import_no_space
            ModelImport.Problem.NOT_A_MODEL -> R.string.import_not_a_model
            ModelImport.Problem.INCOMPLETE -> R.string.import_incomplete
            ModelImport.Problem.DOES_NOT_RUN -> R.string.import_does_not_run
            ModelImport.Problem.DOWNLOAD_FAILED -> R.string.download_failed
        },
    ),
    modifier,
    icon = R.drawable.ic_error,
    supporting = if (state.problem == ModelImport.Problem.NO_SPACE) stringResource(R.string.import_free_space, size(state.missingBytes)) else null,
)

@Composable
private fun Working(text: String, progress: Float, onCancel: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        if (progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
        TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun SpeedCard(test: SpeedTest) {
    val state by test.state.collectAsStateWithLifecycle()
    SectionCard {
        val now = state
        ListRow(
            stringResource(R.string.speed_test),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            icon = R.drawable.ic_speed,
            supporting = when (now) {
                SpeedTest.State.Idle -> stringResource(R.string.speed_test_text)
                SpeedTest.State.Running -> stringResource(R.string.speed_test_running)
                is SpeedTest.State.Failed -> message(now.problem)
                is SpeedTest.State.Done -> {
                    val factor = now.audioSeconds / now.seconds.coerceAtLeast(0.01f)
                    stringResource(R.string.speed_test_result, now.audioSeconds, now.seconds, factor) + "\n" +
                        stringResource(if (factor >= 5) R.string.speed_fast else if (factor >= 1.5f) R.string.speed_fine else R.string.speed_slow) +
                        if (BuildConfig.DEBUG) "\n${now.details}\n“${now.text}”" else ""
                }
            },
            onClick = if (now == SpeedTest.State.Running) null else test::start,
            trailing = if (now == SpeedTest.State.Running) ({ CircularProgressIndicator(Modifier.size(24.dp)) }) else null,
        )
    }
}

/** One tap downloads the model and uses it. [state] is that of this model only. */
@Composable
private fun CatalogRow(
    title: String, model: CatalogModel, present: Boolean, import: ModelImport, state: ModelImport.State, onDownload: (() -> Unit)?,
) {
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    when (state) {
        is ModelImport.State.Downloading -> Working(stringResource(R.string.download_running, title), state.progress, import::cancel)
        is ModelImport.State.Checking -> Working(stringResource(R.string.import_checking, title), -1f, import::cancel)
        else -> {
            ListRow(
                title,
                if (state is ModelImport.State.Done) live else Modifier,
                supporting = if (state is ModelImport.State.Done) stringResource(R.string.download_done) else size(model.size),
                onClick = if (present) null else onDownload,
                trailing = {
                    if (present) {
                        AppIcon(R.drawable.ic_check, description = stringResource(R.string.model_present), tint = MaterialTheme.colorScheme.primary)
                    } else {
                        AppIcon(R.drawable.ic_download, description = stringResource(R.string.download_named, title), tint = MaterialTheme.colorScheme.primary)
                    }
                },
            )
            if (state is ModelImport.State.Failed) FailedRow(state, live)
        }
    }
}

@Composable
private fun LanguageDialog(info: ModelInfo, current: String, onChoose: (String) -> Unit, onDismiss: () -> Unit) {
    val locale = currentLocale()
    val automatic = stringResource(R.string.language_automatic)
    val automaticText = stringResource(R.string.language_automatic_phone)
    val codes = remember(info, locale) {
        val collator = java.text.Collator.getInstance(locale)
        info.languages.sortedWith { a, b -> collator.compare(LanguageNames.of(a, locale), LanguageNames.of(b, locale)) }
    }
    val chosen = if (current == LanguageChoice.AUTOMATIC) null else LanguageChoice.find(info, current)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.spoken_language)) },
        text = {
            LazyColumn(Modifier.selectableGroup()) {
                item { Choice(automatic, automaticText, chosen == null) { onChoose(LanguageChoice.AUTOMATIC) } }
                items(codes) { code -> Choice(LanguageNames.of(code, locale), null, chosen == code) { onChoose(code) } }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
internal fun Choice(text: String, supporting: String?, selected: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, onClick = null)
    Column(Modifier.padding(start = 16.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

@Composable
internal fun languageName(code: String): String = LanguageNames.of(code, currentLocale())
