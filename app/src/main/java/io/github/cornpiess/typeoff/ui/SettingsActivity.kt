package io.github.cornpiess.typeoff.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.download.DownloadCenter
import io.github.cornpiess.typeoff.download.DownloadState
import io.github.cornpiess.typeoff.model.AsrModel
import io.github.cornpiess.typeoff.model.LlmChoice
import io.github.cornpiess.typeoff.model.ModelCatalog
import io.github.cornpiess.typeoff.model.ModelFile
import io.github.cornpiess.typeoff.model.ModelStore
import io.github.cornpiess.typeoff.settings.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 设置页：未完成时在最上面显示引导步骤。 */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { VoiceImeTheme { SettingsScreen() } }
    }
}

private data class Status(
    val microphone: Boolean,
    val asr: Boolean,
    val polish: Boolean,
    val enabled: Boolean,
    val selected: Boolean,
)

private fun status(context: Context) = Status(
    microphone = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
    asr = ModelStore.isAsrReady(context),
    polish = ModelStore.activePolish(context).exists(),
    enabled = context.getSystemService(InputMethodManager::class.java)
        .enabledInputMethodList.any { it.packageName == context.packageName },
    selected = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        ?.startsWith(context.packageName + "/") == true,
)

private fun Context.download(models: List<ModelFile>) = DownloadCenter.start(models, ModelStore.root(this))

@Composable
private fun SettingsScreen() {
    val context = LocalContext.current
    val app = context.applicationContext
    val download by DownloadCenter.state.collectAsStateWithLifecycle()
    val focused = LocalWindowInfo.current.isWindowFocused
    var revision by remember { mutableIntStateOf(0) }
    // 从系统设置返回、输入法选择框关闭、下载结束时重新检查
    val status = remember(focused, revision, download.running) { status(app) }
    val prefs = remember { Prefs(app) }
    var polishEnabled by remember { mutableStateOf(prefs.polishEnabled) }
    var withPolish by rememberSaveable { mutableStateOf(prefs.recommendsPolish) }
    var trial by rememberSaveable { mutableStateOf("") }
    var chinese by remember { mutableStateOf(prefs.chineseKeyboard) }
    val changed = { revision++; Unit }

    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    val complete = status.microphone && status.asr && status.enabled && status.selected

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Hint(stringResource(if (complete) R.string.setup_done else R.string.setup_intro))

            if (!complete) {
                Step(stringResource(R.string.step_mic), status.microphone, stringResource(R.string.step_mic_hint)) {
                    Button(onClick = { microphone.launch(Manifest.permission.RECORD_AUDIO) }) {
                        Text(stringResource(R.string.grant))
                    }
                }
                val modelsDone = status.asr && (!withPolish || status.polish)
                Step(stringResource(R.string.step_models), modelsDone, stringResource(R.string.step_models_hint)) {
                    if (download.running) {
                        Progress(download)
                        TextButton(onClick = DownloadCenter::cancel) { Text(stringResource(R.string.pause)) }
                    } else {
                        download.error?.let { Failure(it) }
                        Toggle(stringResource(R.string.also_text_model), withPolish) { withPolish = it }
                        if (!prefs.recommendsPolish) Hint(stringResource(R.string.low_memory))
                        Button(
                            onClick = {
                                if (withPolish) {
                                    prefs.polishEnabled = true
                                    polishEnabled = true
                                }
                                val speech = ModelStore.selectedAsr(app).files + ModelCatalog.speaker
                                app.download(speech + listOfNotNull(ModelCatalog.polish.takeIf { withPolish }))
                            },
                        ) { Text(stringResource(R.string.start_download)) }
                    }
                }
                Step(stringResource(R.string.step_enable), status.enabled, stringResource(R.string.step_enable_hint)) {
                    Button(
                        onClick = {
                            app.startActivity(
                                Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        },
                    ) { Text(stringResource(R.string.open_settings)) }
                }
                Step(stringResource(R.string.step_switch), status.selected, stringResource(R.string.step_switch_hint)) {
                    Button(onClick = { app.getSystemService(InputMethodManager::class.java).showInputMethodPicker() }) {
                        Text(stringResource(R.string.choose_keyboard))
                    }
                }
            }

            Heading(stringResource(R.string.try_it))
            OutlinedTextField(
                value = trial,
                onValueChange = { trial = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.try_hint)) },
                minLines = 3,
            )

            Heading(stringResource(R.string.section_voice))
            Section {
                Toggle(stringResource(R.string.polish_on_release), polishEnabled) {
                    prefs.polishEnabled = it
                    polishEnabled = it
                }
                if (polishEnabled) StyleSettings(prefs)
                HorizontalDivider()
                Toggle(stringResource(R.string.chinese_keyboard), chinese) {
                    prefs.chineseKeyboard = it
                    chinese = it
                }
                Hint(stringResource(R.string.chinese_keyboard_hint))
            }

            Heading(stringResource(R.string.section_asr))
            Section { AsrSettings(app, download, revision, changed) }

            Heading(stringResource(R.string.section_llm))
            Section { LlmSettings(app, download, revision, changed) }

            Heading(stringResource(R.string.section_speaker))
            Section {
                Hint(stringResource(R.string.speaker_hint))
                val ready = remember(revision, download.running) {
                    ModelCatalog.speaker.all { ModelStore.isReady(app, it) }
                }
                if (ready) {
                    Text(stringResource(R.string.installed), style = MaterialTheme.typography.labelLarge)
                } else {
                    TextButton(onClick = { app.download(ModelCatalog.speaker) }, enabled = !download.running) {
                        Text(stringResource(R.string.download))
                    }
                }
            }
            if (download.running && complete) Progress(download)
            if (complete) download.error?.let { Failure(it) }

            Heading(stringResource(R.string.section_about))
            Hint(stringResource(R.string.about_text))
            val version = remember { app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty() }
            Hint(stringResource(R.string.version, version))
            val uri = LocalUriHandler.current
            TextButton(onClick = { uri.openUri("https://github.com/cornpiess/Typeoff") }) {
                Text(stringResource(R.string.source_code))
            }
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Failure(error: String) =
    Text(stringResource(R.string.download_failed, error), color = MaterialTheme.colorScheme.error)

@Composable
private fun Progress(download: DownloadState) {
    LinearProgressIndicator(
        progress = { download.done.toFloat() / download.total.coerceAtLeast(1) },
        modifier = Modifier.fillMaxWidth(),
    )
    Text(stringResource(R.string.keep_open, (download.done / 1_000_000).toInt(), (download.total / 1_000_000).toInt()))
}

@Composable
private fun Section(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun Step(title: String, done: Boolean, detail: String, content: @Composable ColumnScope.() -> Unit) {
    Section {
        Text(if (done) stringResource(R.string.step_done, title) else title, style = MaterialTheme.typography.titleMedium)
        if (!done) {
            Hint(detail)
            content()
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** 单选行：右侧可以放下载、删除等操作。 */
@Composable
private fun Option(
    title: String,
    detail: String,
    selected: Boolean,
    enabled: Boolean,
    select: () -> Unit,
    action: @Composable () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = select)
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(Modifier.padding(start = 12.dp)) {
                Text(title)
                Hint(detail)
            }
        }
        action()
    }
}

@Composable
private fun StyleSettings(prefs: Prefs) {
    var preset by remember { mutableStateOf(prefs.preset) }
    var prompt by remember { mutableStateOf(prefs.customPrompt) }
    val example = stringResource(R.string.prompt_example)
    fun save(value: String) {
        prompt = value.take(600)
        prefs.customPrompt = prompt
    }
    HorizontalDivider()
    Text(stringResource(R.string.style_title), style = MaterialTheme.typography.labelLarge)
    Preset.keyboard.forEach { option ->
        val (title, detail) = when (option) {
            Preset.MEDIUM -> R.string.style_medium to R.string.style_medium_hint
            Preset.CUSTOM -> R.string.style_custom to R.string.style_custom_hint
            else -> R.string.style_light to R.string.style_light_hint
        }
        Option(stringResource(title), stringResource(detail), preset == option, true, select = {
            preset = option
            prefs.preset = option
        })
    }
    if (preset == Preset.CUSTOM) {
        OutlinedTextField(
            value = prompt,
            onValueChange = ::save,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.prompt_label)) },
            minLines = 4,
        )
        TextButton(onClick = { save(example) }) { Text(stringResource(R.string.prompt_example_button)) }
        Hint(stringResource(R.string.prompt_note))
    }
}

@Composable
private fun AsrSettings(context: Context, download: DownloadState, revision: Int, changed: () -> Unit) {
    val selected = remember(revision) { ModelStore.selectedAsr(context) }
    AsrModel.entries.forEach { model ->
        val ready = remember(revision, download.running) { ModelStore.isReady(context, model) }
        val (title, detail) = when (model) {
            AsrModel.SENSEVOICE -> R.string.asr_sensevoice to R.string.asr_sensevoice_hint
            AsrModel.XASR -> R.string.asr_xasr to R.string.asr_xasr_hint
            AsrModel.QWEN3 -> R.string.asr_qwen to R.string.asr_qwen_hint
        }
        val size = stringResource(R.string.size_mb, (model.size / 1_000_000).toInt())
        Option(
            stringResource(title), stringResource(detail) + " · " + size, selected == model, ready,
            select = {
                ModelStore.selectAsr(context, model)
                changed()
            },
        ) {
            if (!ready) {
                TextButton(onClick = { context.download(model.files) }, enabled = !download.running) {
                    Text(stringResource(R.string.download))
                }
            } else if (selected != model) {
                TextButton(onClick = { ModelStore.deleteAsr(context, model); changed() }) {
                    Text(stringResource(R.string.remove))
                }
            }
        }
    }
}

@Composable
private fun LlmSettings(context: Context, download: DownloadState, revision: Int, changed: () -> Unit) {
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    val selected = remember(revision) { ModelStore.selectedLlm(context) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            scope.launch {
                val message = withContext(Dispatchers.IO) { importModel(context, uri) }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                importing = false
                changed()
            }
        }
    }
    LlmChoice.entries.forEach { choice ->
        val file = ModelStore.llmFile(context, choice)
        val ready = remember(revision, download.running) { file.exists() }
        if (choice == LlmChoice.CUSTOM && !ready) return@forEach
        val (title, detail) = when (choice) {
            LlmChoice.DEFAULT -> R.string.llm_default to R.string.llm_default_hint
            LlmChoice.ENHANCED -> R.string.llm_enhanced to R.string.llm_enhanced_hint
            LlmChoice.CUSTOM -> R.string.llm_custom to R.string.llm_custom_hint
        }
        val model = when (choice) {
            LlmChoice.DEFAULT -> ModelCatalog.polish
            LlmChoice.ENHANCED -> ModelCatalog.enhanced
            LlmChoice.CUSTOM -> null
        }
        val size = model?.let { " · " + stringResource(R.string.size_mb, (it.size / 1_000_000).toInt()) }.orEmpty()
        Option(
            stringResource(title), stringResource(detail) + size, selected == choice && ready, ready,
            select = {
                ModelStore.selectLlm(context, choice)
                changed()
            },
        ) {
            if (!ready && model != null) {
                TextButton(onClick = { context.download(listOf(model)) }, enabled = !download.running) {
                    Text(stringResource(R.string.download))
                }
            } else if (ready && selected != choice) {
                TextButton(onClick = { file.delete(); changed() }) { Text(stringResource(R.string.remove)) }
            }
        }
    }
    TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing) {
        Text(stringResource(if (importing) R.string.importing else R.string.import_model))
    }
}

private fun importModel(context: Context, uri: Uri): String {
    val name = context.contentResolver
        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
    if (name?.endsWith(".litertlm") != true) return context.getString(R.string.import_wrong_format)
    return try {
        ModelStore.importPolishModel(context, uri)
        ModelStore.selectLlm(context, LlmChoice.CUSTOM)
        context.getString(R.string.import_done)
    } catch (e: Exception) {
        context.getString(R.string.import_failed, e.message.orEmpty())
    }
}
