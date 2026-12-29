package io.github.cornpiess.typeoff.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.lazy.items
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
            delay(if (notes.any { it.status != NoteStatus.DONE }) 500 else 2000)
        }
    }

    val current = opened
    if (current == null) {
        NoteList(context, notes, open = { opened = it })
    } else {
        BackHandler { opened = null }
        val note = notes.firstOrNull { it.id == current }
        if (note == null) {
            // 录音服务还没来得及写出第一份文件
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("正在启动…") }
        } else {
            NoteDetail(context, store, note, close = { opened = null }, changed = { revision++ })
        }
    }
}

@Composable
private fun NoteList(context: Context, notes: List<Note>, open: (String) -> Unit) {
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
                TextButton(onClick = ::openSettings) { Text("输入法与设置") }
            }
            if (!asrReady) {
                Card(Modifier.fillMaxWidth().padding(vertical = 8.dp).clickable(onClick = ::openSettings)) {
                    Text("还没有下载语音模型。点这里完成设置。", Modifier.padding(16.dp))
                }
            } else if (!speakerReady) {
                Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("区分说话人需要声纹模型（约 30MB）。")
                        if (download.running) {
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                        } else {
                            download.error?.let { Text("下载失败：$it", color = MaterialTheme.colorScheme.error) }
                            TextButton(onClick = { DownloadCenter.start(ModelCatalog.speaker, ModelStore.root(context)) }) {
                                Text("下载")
                            }
                        }
                    }
                }
            }
            if (notes.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("点下面的按钮开始录音", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 140.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalItemSpacing = 10.dp,
                ) {
                    items(notes, key = { it.id }) { note -> NoteCard(context, note) { open(note.id) } }
                }
            }
        }
        LargeFloatingActionButton(
            onClick = {
                if (!asrReady) {
                    openSettings()
                } else if (recording) {
                    open(notes.first { it.status == NoteStatus.RECORDING }.id)
                } else {
                    permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                }
            },
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
        ) {
            Icon(painterResource(R.drawable.ic_voice), contentDescription = "开始录音", Modifier.size(36.dp))
        }
    }
}

@Composable
private fun NoteCard(context: Context, note: Note, open: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = open)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(note.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val excerpt = note.summary.ifBlank { note.transcript() }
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
                NoteStatus.RECORDING -> "● 录音中"
                NoteStatus.PROCESSING -> "整理中"
                NoteStatus.DONE -> DateFormat.getMediumDateFormat(context).format(note.createdAt)
            }
            val people = note.speakers.size.takeIf { it > 1 }?.let { " · $it 人" }.orEmpty()
            Text("$state · ${DateUtils.formatElapsedTime(note.durationMs / 1000)}$people", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun NoteDetail(context: Context, store: NoteStore, note: Note, close: () -> Unit, changed: () -> Unit) {
    var renaming by remember { mutableStateOf<Int?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(note.id) { onDispose { player?.release(); player = null } }
    val done = note.status == NoteStatus.DONE
    val list = rememberLazyListState()
    // 录音时跟随最新内容
    LaunchedEffect(note.turns.size) {
        if (note.status == NoteStatus.RECORDING && note.turns.isNotEmpty()) list.animateScrollToItem(list.layoutInfo.totalItemsCount)
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = close) { Text("返回") }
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
                ) { Text(if (player == null) "播放" else "停止播放") }
                TextButton(
                    onClick = {
                        val text = listOf(note.summary, note.transcript()).filter { it.isNotBlank() }.joinToString("\n\n")
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Typeoff", text))
                        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                    },
                ) { Text("复制") }
                TextButton(onClick = { confirming = true }) { Text("删除") }
            }
        }
        val status = when (note.status) {
            NoteStatus.RECORDING -> "● 录音中  ${DateUtils.formatElapsedTime(note.durationMs / 1000)}"
            NoteStatus.PROCESSING -> note.progress.ifBlank { "整理中" }
            NoteStatus.DONE -> note.title
        }
        Text(status, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(vertical = 8.dp))
        if (note.status == NoteStatus.PROCESSING) LinearProgressIndicator(Modifier.fillMaxWidth())

        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val points = if (note.summary.isNotBlank()) listOf(note.summary) else note.sections
            if (points.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (done) "摘要" else "阶段要点", style = MaterialTheme.typography.titleSmall)
                            points.forEach { Text(it) }
                        }
                    }
                }
            }
            items(note.turns) { turn ->
                Column {
                    Text(
                        "${note.nameOf(turn.speaker)}  ${DateUtils.formatElapsedTime(turn.startMs / 1000)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable(enabled = done && turn.speaker >= 0) { renaming = turn.speaker },
                    )
                    Text(turn.text)
                }
            }
            if (note.turns.isEmpty()) {
                item { Text(if (done) "没有识别到内容" else "开始说话，文字会出现在这里", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (note.status == NoteStatus.RECORDING) {
            LargeFloatingActionButton(
                onClick = { RecordingService.stop(context) },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(16.dp),
            ) { Text("停止") }
        }
    }

    renaming?.let { speaker ->
        var name by remember(speaker) { mutableStateOf(note.names[speaker].orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("给${note.nameOf(speaker)}改名") },
            text = { OutlinedTextField(name, { name = it.take(12) }, singleLine = true) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val names = if (name.isBlank()) note.names - speaker else note.names + (speaker to name.trim())
                        store.save(note.copy(names = names))
                        renaming = null
                        changed()
                    },
                ) { Text("确定") }
            },
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("删除这条笔记？") },
            text = { Text("录音和文字都会删除，无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        store.delete(note.id)
                        confirming = false
                        changed()
                        close()
                    },
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } },
        )
    }
}
