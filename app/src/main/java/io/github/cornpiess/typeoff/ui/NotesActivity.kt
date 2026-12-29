package io.github.cornpiess.typeoff.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.verticalScroll
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.download.DownloadCenter
import io.github.cornpiess.typeoff.model.ModelCatalog
import io.github.cornpiess.typeoff.model.ModelStore
import io.github.cornpiess.typeoff.note.Note
import io.github.cornpiess.typeoff.note.NoteKind
import io.github.cornpiess.typeoff.session.Phase
import androidx.compose.material3.FilterChip
import io.github.cornpiess.typeoff.note.NoteStatus
import io.github.cornpiess.typeoff.note.NoteStore
import io.github.cornpiess.typeoff.note.RecordingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 应用首页：录音笔记。 */
class NotesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VoiceImeTheme {
                Surface(Modifier.fillMaxSize()) { NotesScreen() }
            }
        }
    }
}

@Composable
private fun NotesScreen() {
    val context = LocalContext.current.applicationContext
    val store = remember { RecordingService.notes(context) }
    var notes by remember { mutableStateOf(emptyList<Note>()) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }

    // 录音服务在另一个进程写文件，这里定时读取
    LaunchedEffect(revision) {
        while (true) {
            notes = withContext(Dispatchers.IO) { store.list() }
            delay(if (notes.any { it.status != NoteStatus.DONE }) 300 else 2000)
        }
    }

    val current = opened
    if (current == null) {
        NoteList(context, store, notes, open = { opened = it; revision++ })
    } else {
        BackHandler { opened = null }
        val note = notes.firstOrNull { it.id == current }
        if (note == null) {
            // 录音服务还没来得及写出第一份文件
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.note_starting)) }
        } else if (note.kind == NoteKind.MEMO) {
            MemoEditor(context, store, note, close = { opened = null; revision++ })
        } else {
            NoteDetail(context, store, note, close = { opened = null }, changed = { revision++ })
        }
    }
}

@Composable
private fun NoteList(context: Context, store: NoteStore, notes: List<Note>, open: (String) -> Unit) {
    var filter by rememberSaveable { mutableStateOf<NoteKind?>(null) }
    val shown = notes.filter { filter == null || it.kind == filter }

    fun createMemo(body: String, original: String) {
        val now = System.currentTimeMillis()
        store.save(
            Note("$now", createdAt = now, status = NoteStatus.DONE, kind = NoteKind.MEMO, body = body, original = original),
        )
        open("$now")
    }

    // 在首页长按口述，结束后存成一条笔记
    val dictation = rememberDictation()
    val voice by dictation.controller.state.collectAsStateWithLifecycle()
    LaunchedEffect(voice.phase) {
        if (voice.phase == Phase.IDLE && dictation.text.isNotBlank()) {
            val body = dictation.text
            dictation.text = ""
            createMemo(body, dictation.controller.lastRaw)
        }
    }
    val download by DownloadCenter.state.collectAsStateWithLifecycle()
    val asrReady = remember(download.running, notes.size) { ModelStore.isAsrReady(context) }
    val speakerReady = remember(download.running, notes.size) { ModelCatalog.speaker.all { ModelStore.isReady(context, it) } }
    val recording = notes.any { it.status == NoteStatus.RECORDING }

    fun record() = open(RecordingService.start(context))
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
    }
    fun openSettings() = context.startActivity(
        Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Row(Modifier.padding(start = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Typeoff", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                TextButton(onClick = { createMemo("", "") }) { Text(stringResource(R.string.notes_new_memo)) }
                TextButton(onClick = ::openSettings) { Text(stringResource(R.string.key_settings)) }
            }
            Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null to R.string.notes_all, NoteKind.MEMO to R.string.notes_memos, NoteKind.RECORDING to R.string.notes_recordings).forEach { (kind, label) ->
                    FilterChip(selected = filter == kind, onClick = { filter = kind }, label = { Text(stringResource(label)) })
                }
            }
            if (!asrReady) {
                Card(Modifier.fillMaxWidth().padding(vertical = 8.dp).clickable(onClick = ::openSettings)) {
                    Text(stringResource(R.string.notes_need_model), Modifier.padding(16.dp))
                }
            } else if (!speakerReady) {
                Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.notes_need_speaker))
                        if (download.running) {
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                        } else {
                            download.error?.let { Text(stringResource(R.string.download_failed, it), color = MaterialTheme.colorScheme.error) }
                            TextButton(onClick = { DownloadCenter.start(ModelCatalog.speaker, ModelStore.root(context)) }) {
                                Text(stringResource(R.string.download))
                            }
                        }
                    }
                }
            }
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.notes_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 180.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalItemSpacing = 10.dp,
                ) {
                    items(shown, key = { it.id }) { note -> NoteCard(context, note) { open(note.id) } }
                }
            }
        }
        if (voice.phase != Phase.IDLE) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 48.dp, bottom = 180.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        voice.message,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Text(
                        dictation.text.ifBlank { stringResource(R.string.key_listening) },
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HoldButton(
                dictation,
                Modifier.size(96.dp),
                onTap = {
                    if (!asrReady) {
                        openSettings()
                    } else if (recording) {
                        open(notes.first { it.status == NoteStatus.RECORDING }.id)
                    } else {
                        permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                    }
                },
            ) {
                Icon(painterResource(R.drawable.ic_voice), contentDescription = stringResource(R.string.notes_button), Modifier.size(36.dp))
            }
            Text(stringResource(R.string.notes_button_hint), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun NoteCard(context: Context, note: Note, open: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = open)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                note.title.ifBlank {
                    context.getString(if (note.kind == NoteKind.MEMO) R.string.note_blank_title else R.string.note_recording_title)
                },
                style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val excerpt = if (note.kind == NoteKind.MEMO) {
                note.body.substringAfter('\n', "")
            } else {
                note.transcript(context.getString(R.string.note_speaker))
            }
            if (excerpt.isNotBlank()) {
                Text(
                    excerpt,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val state = when (note.status) {
                NoteStatus.RECORDING -> context.getString(R.string.note_state_recording)
                NoteStatus.PROCESSING -> context.getString(R.string.note_state_processing)
                NoteStatus.DONE -> DateFormat.getMediumDateFormat(context).format(note.createdAt)
            }
            val people = note.speakers.size.takeIf { it > 1 }?.let { " · " + context.getString(R.string.note_people, it) }.orEmpty()
            val footer = if (note.kind == NoteKind.MEMO) {
                context.getString(R.string.note_kind_memo) + " · $state"
            } else {
                "${context.getString(R.string.note_kind_recording)} · $state · ${DateUtils.formatElapsedTime(note.durationMs / 1000)}$people"
            }
            Text(footer, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun NoteDetail(context: Context, store: NoteStore, note: Note, close: () -> Unit, changed: () -> Unit) {
    var renaming by remember { mutableStateOf<Int?>(null) }
    var confirming by remember { mutableStateOf(false) }
    val speakerLabel = stringResource(R.string.note_speaker)
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(note.id) { onDispose { player?.release(); player = null } }
    val done = note.status == NoteStatus.DONE
    var showCorrected by rememberSaveable(note.id) { mutableStateOf(true) }
    var counting by remember { mutableStateOf(false) }
    val corrected = showCorrected && note.corrected.isNotEmpty()
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    // 录音时跟随最新内容
    LaunchedEffect(note.turns, note.partial) {
        val count = list.layoutInfo.totalItemsCount
        if (note.status == NoteStatus.RECORDING && count > 0) list.scrollToItem(count - 1, Int.MAX_VALUE / 2)
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = close) { Text("‹ " + stringResource(R.string.back)) }
            Spacer(Modifier.weight(1f))
            if (done) {
                TextButton(
                    onClick = {
                        val playing = player
                        if (playing != null) {
                            playing.release()
                            player = null
                        } else {
                            runCatching {
                                player = MediaPlayer().apply {
                                    setDataSource(store.audio(note.id).absolutePath)
                                    setOnCompletionListener { it.release(); player = null }
                                    prepare()
                                    start()
                                }
                            }
                        }
                    },
                ) { Text(stringResource(if (player == null) R.string.play else R.string.stop_playing)) }
                TextButton(
                    onClick = {
                        val text = note.transcript(speakerLabel, corrected)
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Typeoff", text))
                        Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
                    },
                ) { Text(stringResource(R.string.copy)) }
                TextButton(onClick = { confirming = true }) { Text(stringResource(R.string.delete)) }
            }
        }
        val status = when (note.status) {
            NoteStatus.RECORDING -> context.getString(R.string.note_state_recording) + "  ${DateUtils.formatElapsedTime(note.durationMs / 1000)}"
            NoteStatus.PROCESSING -> note.progress.ifBlank { context.getString(R.string.note_state_processing) }
            NoteStatus.DONE -> note.title.ifBlank { context.getString(R.string.note_recording_title) }
        }
        if (done && note.progress.isNotBlank()) Text(note.progress, color = MaterialTheme.colorScheme.error)
        Text(status, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(vertical = 8.dp))
        if (note.status == NoteStatus.PROCESSING) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (done) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (note.turns.isNotEmpty()) {
                    if (note.corrected.isEmpty()) {
                        TextButton(onClick = { RecordingService.correct(context, note.id) }) { Text(stringResource(R.string.correct)) }
                    } else {
                        TextButton(onClick = { showCorrected = !showCorrected }) {
                            Text(stringResource(if (corrected) R.string.show_original else R.string.show_corrected))
                        }
                    }
                    Box {
                        TextButton(onClick = { counting = true }) { Text(stringResource(R.string.speaker_count)) }
                        DropdownMenu(expanded = counting, onDismissRequest = { counting = false }) {
                            (listOf(0) + (1..8)).forEach { count ->
                                DropdownMenuItem(
                                    text = { Text(if (count == 0) stringResource(R.string.speaker_auto) else stringResource(R.string.speaker_n, count)) },
                                    onClick = {
                                        counting = false
                                        RecordingService.regroup(context, note.id, count)
                                    },
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = { RecordingService.redo(context, note.id) }) { Text(stringResource(R.string.retranscribe)) }
                TextButton(
                    onClick = {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { exportAudio(context, store.audio(note.id), note.id) }
                            val message = context.getString(if (saved) R.string.exported else R.string.export_failed)
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                ) { Text(stringResource(R.string.export_audio)) }
            }
        }

        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(note.turns) { index, turn ->
                Column {
                    Text(
                        "${note.nameOf(turn.speaker, speakerLabel)}  ${DateUtils.formatElapsedTime(turn.startMs / 1000)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable(enabled = done && turn.speaker >= 0) { renaming = turn.speaker },
                    )
                    Text(note.textOf(index, corrected), style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (note.partial.isNotBlank()) {
                item { Text(note.partial, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge) }
            } else if (note.turns.isEmpty()) {
                item { Text(stringResource(if (done) R.string.note_nothing else R.string.note_waiting), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (note.status == NoteStatus.RECORDING) {
            LargeFloatingActionButton(
                onClick = { RecordingService.stop(context) },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(16.dp),
            ) { Text(stringResource(R.string.note_stop)) }
        }
    }

    renaming?.let { speaker ->
        var name by remember(speaker) { mutableStateOf(note.names[speaker].orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.rename_speaker, note.nameOf(speaker, speakerLabel))) },
            text = { OutlinedTextField(name, { name = it.take(12) }, singleLine = true) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val names = if (name.isBlank()) note.names - speaker else note.names + (speaker to name.trim())
                        store.save(note.copy(names = names))
                        renaming = null
                        changed()
                    },
                ) { Text(stringResource(R.string.ok)) }
            },
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.delete_note_title)) },
            text = { Text(stringResource(R.string.delete_note_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        store.delete(note.id)
                        confirming = false
                        changed()
                        close()
                    },
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** 复制到系统下载目录，不需要存储权限。 */
private fun exportAudio(context: Context, audio: File, id: String): Boolean = runCatching {
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, "Typeoff-$id.wav")
        put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Typeoff")
    }
    val target = checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    checkNotNull(context.contentResolver.openOutputStream(target)).use { output -> audio.inputStream().use { it.copyTo(output) } }
}.isSuccess
