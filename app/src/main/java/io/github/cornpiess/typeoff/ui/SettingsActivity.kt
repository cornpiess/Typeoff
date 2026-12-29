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
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import io.github.cornpiess.typeoff.ai.Preset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.download.DownloadCenter
import io.github.cornpiess.typeoff.model.ModelCatalog
import io.github.cornpiess.typeoff.model.ModelStore
import io.github.cornpiess.typeoff.settings.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 首次打开时是引导页，完成后就是设置页。 */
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
    val custom: Boolean,
    val enabled: Boolean,
    val selected: Boolean,
)

private fun status(context: Context) = Status(
    microphone = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
    asr = ModelStore.isAsrReady(context),
    polish = ModelStore.activePolish(context).exists(),
    custom = ModelStore.customPolish(context).exists(),
    enabled = context.getSystemService(InputMethodManager::class.java)
        .enabledInputMethodList.any { it.packageName == context.packageName },
    selected = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        ?.startsWith(context.packageName + "/") == true,
)

@Composable
private fun SettingsScreen() {
    val context = LocalContext.current.applicationContext
    val download by DownloadCenter.state.collectAsStateWithLifecycle()
    val focused = LocalWindowInfo.current.isWindowFocused
    var revision by remember { mutableIntStateOf(0) }
    // 从系统设置返回、输入法选择框关闭、下载结束时重新检查
    val status = remember(focused, revision, download.running) { status(context) }
    val prefs = remember { Prefs(context) }
    var polishEnabled by remember { mutableStateOf(prefs.polishEnabled) }
    var withPolish by rememberSaveable { mutableStateOf(prefs.recommendsPolish) }
    var trial by rememberSaveable { mutableStateOf("") }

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
            Text(
                if (complete) "已经可以使用了。" else "按下面 4 步完成设置。语音和文字只在本机处理。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Step("1. 麦克风权限", status.microphone, "只在按住说话时录音，录音不保存。") {
                Button(onClick = { microphone.launch(Manifest.permission.RECORD_AUDIO) }) { Text("授予权限") }
            }

            val modelsDone = status.asr && (!withPolish || status.polish)
            Step("2. 下载模型", modelsDone, "建议使用 Wi‑Fi。语音识别约 270MB，文字整理约 490MB。") {
                if (download.running) {
                    LinearProgressIndicator(
                        progress = { download.done.toFloat() / download.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${download.done / 1_000_000} / ${download.total / 1_000_000} MB，请保持应用打开")
                    TextButton(onClick = DownloadCenter::cancel) { Text("暂停") }
                } else {
                    download.error?.let { Text("下载失败：$it", color = MaterialTheme.colorScheme.error) }
                    Toggle("同时下载整理模型", withPolish) { withPolish = it }
                    if (!prefs.recommendsPolish) Text("本机内存较小，建议只下载语音识别模型。")
                    Button(
                        onClick = {
                            if (withPolish) {
                                prefs.polishEnabled = true
                                polishEnabled = true
                            }
                            val models = ModelCatalog.asr + ModelCatalog.speaker + listOfNotNull(ModelCatalog.polish.takeIf { withPolish })
                            DownloadCenter.start(models, ModelStore.root(context))
                        },
                    ) { Text("开始下载") }
                }
            }

            Step("3. 启用输入法", status.enabled, "在系统设置里打开本应用的开关。系统的安全提示是所有第三方输入法都有的。") {
                Button(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                ) { Text("打开系统设置") }
            }

            Step("4. 切换到本输入法", status.selected, "以后在任意输入框点键盘切换图标，也能切换。") {
                Button(onClick = { context.getSystemService(InputMethodManager::class.java).showInputMethodPicker() }) {
                    Text("选择输入法")
                }
            }

            Text("试一试", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = trial,
                onValueChange = { trial = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("点这里弹出键盘") },
                minLines = 3,
            )

            Text("设置", style = MaterialTheme.typography.titleMedium)
            Toggle("松手后整理文字", polishEnabled) {
                prefs.polishEnabled = it
                polishEnabled = it
            }
            if (polishEnabled) StyleSettings(prefs)
            ModelSettings(context, status.custom, revision) { revision++ }

            Text("关于", style = MaterialTheme.typography.titleMedium)
            Text(
                "联网只用于下载模型。语音识别：SenseVoice（FunASR 模型协议）；" +
                    "文字整理：Qwen3.5（Apache-2.0）；英文词表：AOSP LatinIME（Apache-2.0）。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val uri = LocalUriHandler.current
            TextButton(onClick = { uri.openUri("https://github.com/cornpiess/Typeoff") }) { Text("查看源代码") }
        }
    }
}

@Composable
private fun Step(title: String, done: Boolean, detail: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (done) "$title  ✓ 已完成" else title, style = MaterialTheme.typography.titleMedium)
            if (!done) {
                Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
                content()
            }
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

@Composable
private fun ModelSettings(context: Context, custom: Boolean, revision: Int, changed: () -> Unit) {
    val scope = rememberCoroutineScope()
    var importing by remember(revision) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            scope.launch {
                context.toast(withContext(Dispatchers.IO) { importModel(context, uri) })
                importing = false
                changed()
            }
        }
    }
    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing) {
        Text(if (importing) "正在导入…" else "导入其他整理模型（.litertlm）")
    }
    EnhancedModel(context, changed)
    if (custom) {
        OutlinedButton(onClick = { ModelStore.customPolish(context).delete(); changed() }) {
            Text("移除导入的模型，恢复默认")
        }
    }
    TextButton(
        onClick = {
            DownloadCenter.cancel()
            ModelStore.deleteAll(context)
            changed()
        },
    ) { Text("删除所有模型") }
}

@Composable
private fun EnhancedModel(context: Context, changed: () -> Unit) {
    val download by DownloadCenter.state.collectAsStateWithLifecycle()
    val file = ModelStore.file(context, ModelCatalog.enhanced)
    when {
        ModelStore.isReady(context, ModelCatalog.enhanced) -> {
            Text("正在使用增强整理模型（Qwen3.5-2B）")
            OutlinedButton(onClick = { file.delete(); changed() }) { Text("删除增强模型，换回默认") }
        }
        download.running -> {
            LinearProgressIndicator(
                progress = { download.done.toFloat() / download.total },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("${download.done / 1_000_000} / ${download.total / 1_000_000} MB，请保持应用打开")
        }
        else -> {
            download.error?.let { Text("下载失败：$it", color = MaterialTheme.colorScheme.error) }
            OutlinedButton(
                onClick = { DownloadCenter.start(listOf(ModelCatalog.enhanced), ModelStore.root(context)) },
            ) { Text("下载增强整理模型（约 2GB）") }
            Text(
                "去口头禅、纠错别字明显更好。建议 12GB 内存以上的手机。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val EXAMPLE_PROMPT =
    "把我说的话整理成适合发给同事的消息：语气礼貌简洁，去掉口头禅，保留所有事实。不要回答问题。"

@Composable
private fun StyleSettings(prefs: Prefs) {
    var preset by remember { mutableStateOf(prefs.preset) }
    var prompt by remember { mutableStateOf(prefs.customPrompt) }
    fun save(value: String) {
        prompt = value.take(600)
        prefs.customPrompt = prompt
    }
    Column {
        Text("整理方式")
        Preset.keyboard.forEach { option ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = preset == option, role = Role.RadioButton) {
                        preset = option
                        prefs.preset = option
                    }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = preset == option, onClick = null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(option.label)
                    Text(
                        when (option) {
                            Preset.LIGHT -> "补标点、去语气词、按改口保留最后说法，基本不改你的话。"
                            Preset.MEDIUM -> "改写得更通顺简洁，偶尔会改错；配合增强模型效果更好。"
                            Preset.CUSTOM -> "按你写的提示词处理。"
                            Preset.NOTE -> ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (preset == Preset.CUSTOM) {
            OutlinedTextField(
                value = prompt,
                onValueChange = ::save,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("提示词") },
                minLines = 4,
            )
            TextButton(onClick = { save(EXAMPLE_PROMPT) }) { Text("填入示例") }
            Text(
                "自定义结果不做输出校验，不满意时用键盘上的“恢复原话”。默认的小模型可能听不懂复杂要求。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun importModel(context: Context, uri: Uri): String {
    val result = runCatching {
        val name = context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        require(name?.endsWith(".litertlm") == true) { "只支持 .litertlm 格式" }
        ModelStore.importPolishModel(context, uri)
    }
    return if (result.isSuccess) "导入完成" else "导入失败：${result.exceptionOrNull()?.message}"
}

private fun Context.toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
