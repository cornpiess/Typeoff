package io.github.cornpiess.typeoff.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.cornpiess.typeoff.ai.AiEvent
import io.github.cornpiess.typeoff.ai.PolishRequest
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.ai.RemoteAiClient
import io.github.cornpiess.typeoff.audio.MicRecorder
import io.github.cornpiess.typeoff.model.ModelStore
import io.github.cornpiess.typeoff.note.Note
import io.github.cornpiess.typeoff.note.NoteStore
import io.github.cornpiess.typeoff.session.Phase
import io.github.cornpiess.typeoff.session.TextEditor
import io.github.cornpiess.typeoff.session.VoiceController
import io.github.cornpiess.typeoff.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

private fun join(before: String, added: String) = if (before.isBlank()) added else before.trimEnd() + "\n\n" + added

/** 在应用里按住说话：和输入法用同一套状态机，结果默认做结构化整理。 */
class Dictation(private val context: Context, scope: CoroutineScope) : TextEditor {
    var text by mutableStateOf("")
    private var base = ""
    private val client = RemoteAiClient(context)
    val controller = VoiceController(scope, client, MicRecorder(120), this, timeoutMs = 90_000L)

    fun connect() = client.connect()

    fun close() {
        controller.cancelRecording()
        client.close()
    }

    fun press() {
        if (!ModelStore.isAsrReady(context)) {
            controller.showMessage("请先在设置里下载语音模型")
            return
        }
        base = text
        val organize = Prefs(context).polishEnabled && ModelStore.activePolish(context).exists()
        controller.press(if (organize) PolishRequest(Preset.NOTE) else null)
    }

    override fun setPartial(text: String) {
        this.text = join(base, text)
    }

    override fun commit(text: String) {
        this.text = join(base, text)
    }

    override fun discardPartial() {
        text = base
    }

    override fun finishPartial() = Unit

    override fun replaceBeforeCursor(old: String, new: String): Boolean {
        if (!text.endsWith(old)) return false
        text = text.removeSuffix(old) + new
        return true
    }

    override fun clearAll() = text.also { text = "" }
}

@Composable
fun rememberDictation(): Dictation {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val dictation = remember { Dictation(context, scope) }
    DisposableEffect(dictation) {
        dictation.connect()
        onDispose { dictation.close() }
    }
    return dictation
}

/** 按住超过一小会儿开始口述，松手结束，上滑取消；[onTap] 不为空时短按执行它。 */
@Composable
fun HoldButton(dictation: Dictation, modifier: Modifier, onTap: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val tap by rememberUpdatedState(onTap)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = modifier
            .semantics { role = Role.Button }
            .pointerInput(dictation) {
                val cancelDistance = 72.dp.toPx()
                awaitEachGesture {
                    awaitFirstDown().consume()
                    if (tap != null) {
                        var finished = false
                        val up = withTimeoutOrNull(350) { waitForUpOrCancellation().also { finished = true } }
                        if (finished) {
                            if (up != null) tap?.invoke()
                            return@awaitEachGesture
                        }
                    }
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                        return@awaitEachGesture
                    }
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    dictation.press()
                    var cancel = false
                    var released = false
                    try {
                        while (!released) {
                            val change = awaitPointerEvent().changes.first()
                            cancel = change.position.y < -cancelDistance
                            released = !change.pressed
                            if (!released) dictation.controller.drag(cancel)
                            change.consume()
                        }
                    } finally {
                        dictation.controller.release(!released || cancel)
                    }
                }
            },
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

/** 自己的笔记：一个大输入框，可以用任何输入法改，也可以按住说话追加。 */
@Composable
fun MemoEditor(context: Context, store: NoteStore, note: Note, close: () -> Unit) {
    val dictation = rememberDictation()
    val voice by dictation.controller.state.collectAsState()
    var original by remember(note.id) { mutableStateOf(note.original) }
    var previous by remember(note.id) { mutableStateOf<String?>(null) }
    var organizing by remember { mutableStateOf(false) }
    var deleted by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }
    val client = remember { RemoteAiClient(context) }

    fun save() {
        if (!deleted) {
            store.save(note.copy(body = dictation.text, original = original, updatedAt = System.currentTimeMillis()))
        }
    }

    remember(note.id) { dictation.text = note.body }
    DisposableEffect(note.id) {
        client.listener = { event ->
            if (event is AiEvent.Final) {
                organizing = false
                if (event.text != dictation.text) {
                    previous = dictation.text
                    dictation.text = event.text
                }
            }
        }
        client.connect()
        onDispose {
            // 空白笔记不保留
            if (dictation.text.isBlank()) store.delete(note.id) else save()
            client.close()
        }
    }
    LaunchedEffect(dictation.text) {
        delay(400)
        if (dictation.text.isNotBlank()) save()
    }
    // 每次口述结束后把原话记下来
    LaunchedEffect(voice.phase) {
        val raw = dictation.controller.lastRaw
        if (voice.phase == Phase.IDLE && raw.isNotBlank() && raw != heard) {
            heard = raw
            original = join(original, raw)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = close) { Text("返回") }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Typeoff", dictation.text))
                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                },
            ) { Text("复制") }
            TextButton(
                onClick = {
                    deleted = true
                    store.delete(note.id)
                    close()
                },
            ) { Text("删除") }
        }
        OutlinedTextField(
            value = dictation.text,
            onValueChange = { dictation.text = it },
            modifier = Modifier.fillMaxWidth().weight(1f),
            placeholder = { Text("写点什么，或按住下面的按钮说") },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                enabled = !organizing && dictation.text.isNotBlank() && ModelStore.activePolish(context).exists(),
                onClick = {
                    organizing = true
                    client.polishText(1, dictation.text, PolishRequest(Preset.NOTE))
                },
            ) { Text(if (organizing) "整理中…" else "整理") }
            val before = previous
            if (before != null) {
                TextButton(onClick = { dictation.text = before; previous = null }) { Text("撤销整理") }
            } else if (voice.canRestoreRaw) {
                TextButton(onClick = dictation.controller::restoreRaw) { Text("恢复原话") }
            }
            // 整理可能漏内容，原话一直可以找回来
            if (original.isNotBlank() && !dictation.text.contains(original)) {
                TextButton(onClick = { dictation.text = join(dictation.text, "原话：\n$original") }) { Text("附上原话") }
            }
        }
        HoldButton(dictation, Modifier.fillMaxWidth().padding(bottom = 8.dp).height(56.dp)) {
            Text(if (voice.phase == Phase.IDLE) "按住说话" else voice.message)
        }
    }
}
