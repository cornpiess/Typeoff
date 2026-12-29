package io.github.cornpiess.typeoff.note

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.ai.ModelHub
import io.github.cornpiess.typeoff.ai.PolishRequest
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.ai.SpeakerEngine
import io.github.cornpiess.typeoff.ai.TextCleaner
import io.github.cornpiess.typeoff.audio.MicRecorder
import io.github.cornpiess.typeoff.audio.SAMPLE_RATE
import io.github.cornpiess.typeoff.model.ModelStore
import io.github.cornpiess.typeoff.ui.NotesActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 运行在 :ai 进程的前台服务：边录边识别、归类说话人、分段提炼要点，
 * 停止后用整段音频重新区分说话人并生成摘要。进度写进 note.json，界面轮询读取。
 */
class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store by lazy { notes(this) }
    private val speakers by lazy { SpeakerEngine(File(ModelStore.root(this), "speaker")) }
    private val hub by lazy { ModelHub.get(this) }

    @Volatile private var stopRequested = false
    private var busy = false
    private val lock = Any()
    private lateinit var note: Note

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (!busy) start(intent.getStringExtra(EXTRA_ID) ?: return START_NOT_STICKY)
            ACTION_STOP -> stopRequested = true
        }
        if (!busy) stopSelf()
        return START_NOT_STICKY
    }

    private fun start(id: String) {
        busy = true
        stopRequested = false
        startForeground(NOTIFICATION_ID, notification("正在录音"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        note = Note(id, createdAt = System.currentTimeMillis())
        store.save(note)
        scope.launch {
            try {
                record()
                finishUp()
            } catch (e: Exception) {
                Log.e(TAG, "Recording failed", e)
                update { it.copy(progress = "处理出错：${e.message}") }
            } finally {
                update { it.copy(status = NoteStatus.DONE) }
                speakers.release()
                busy = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun update(change: (Note) -> Note) = synchronized(lock) {
        note = change(note).copy(updatedAt = System.currentTimeMillis())
        // 录音中被用户删除的笔记不再写回
        if (store.directory(note.id).exists()) store.save(note)
    }

    private suspend fun record() = coroutineScope {
        val utterances = Channel<Utterance>(Channel.UNLIMITED)
        launch { transcribe(utterances) }
        val segmenter = Segmenter()
        val file = RandomAccessFile(store.audio(note.id), "rw")
        var total = 0L
        try {
            file.write(wavHeader(0))
            MicRecorder(MAX_SECONDS).record { stopRequested }.buffer(Channel.UNLIMITED).collect { chunk ->
                file.write(bytes(chunk))
                total += chunk.size
                segmenter.add(chunk)?.let { utterances.send(it) }
                if (total % SAMPLE_RATE < chunk.size) update { it.copy(durationMs = total * 1000 / SAMPLE_RATE) }
            }
        } finally {
            file.seek(0)
            file.write(wavHeader(total * 2))
            file.close()
            update { it.copy(durationMs = total * 1000 / SAMPLE_RATE, status = NoteStatus.PROCESSING, progress = "正在整理最后几句") }
            segmenter.flush()?.let { utterances.trySend(it) }
            utterances.close()
        }
    }

    private suspend fun transcribe(utterances: Channel<Utterance>) {
        val clusters = SpeakerClusters()
        var summarized = 0 // 已提炼过要点的段数
        for (utterance in utterances) {
            val text = TextCleaner.clean(hub.recognize { it.transcribe(utterance.samples, SAMPLE_RATE) })
            if (text.isBlank()) continue
            val speaker = speakers.embed(utterance.samples)?.let(clusters::assign) ?: -1
            update { it.copy(turns = it.turns + Turn(speaker, utterance.startMs, utterance.endMs, text)) }

            val fresh = note.turns.drop(summarized)
            if (!stopRequested && fresh.sumOf { it.text.length } >= SECTION_CHARS) {
                summarized = note.turns.size
                val section = ask(SECTION_PROMPT, fresh.joinToString("\n") { "${note.nameOf(it.speaker)}：${it.text}" }.takeLast(500))
                if (section.isNotBlank()) update { it.copy(sections = it.sections + section) }
            }
        }
    }

    private suspend fun finishUp() {
        if (speakers.isReady && note.turns.isNotEmpty() && note.durationMs <= REFINE_LIMIT_MS) {
            update { it.copy(progress = "正在区分说话人") }
            runCatching { refine() }.onFailure { Log.e(TAG, "Diarization failed", it) }
        } else {
            update { it.copy(turns = mergeTurns(it.turns)) }
        }
        if (note.turns.isEmpty()) return
        update { it.copy(progress = "正在生成摘要") }
        val points = chunkText(note.transcript()).map { ask(SECTION_PROMPT, it) }.filter { it.isNotBlank() }
        val summary = if (points.size <= 1) points.firstOrNull().orEmpty() else ask(SUMMARY_PROMPT, points.joinToString("\n").take(500))
        update { it.copy(sections = points, summary = summary, progress = "") }
    }

    /** 整段分析比录音中的临时归类准确得多，按它重新切分并识别。 */
    private suspend fun refine() {
        val samples = readWav(store.audio(note.id))
        val segments = withContext(Dispatchers.Default) { speakers.diarize(samples) }
        val turns = mergeTurns(segments.map { Turn(it.speaker, it.startMs, it.endMs, "") }).mapNotNull { turn ->
            val from = (turn.startMs * SAMPLE_RATE / 1000).toInt().coerceIn(0, samples.size)
            val to = (turn.endMs * SAMPLE_RATE / 1000).toInt().coerceIn(from, samples.size)
            // 过长的段落分成小段识别
            val text = (from until to step SAMPLE_RATE * 25).map { start ->
                val part = samples.copyOfRange(start, minOf(start + SAMPLE_RATE * 25, to))
                hub.recognize { it.transcribe(part, SAMPLE_RATE) }
            }.joinToString("")
            TextCleaner.clean(text).takeIf { it.isNotBlank() }?.let { turn.copy(text = it) }
        }
        if (turns.isNotEmpty()) update { it.copy(turns = turns) }
    }

    /** 没装整理模型或出错时返回空。 */
    private suspend fun ask(prompt: String, text: String): String {
        if (!ModelStore.activePolish(this).exists()) return ""
        return try {
            val result = hub.generate { it.polish(text, PolishRequest(Preset.CUSTOM, prompt)) }
            if (result == text) "" else TextCleaner.plain(result).trim()
        } catch (e: Exception) {
            Log.e(TAG, "Summary failed", e)
            ""
        }
    }

    private fun notification(text: String): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "录音", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, NotesActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecordingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_voice)
            .setContentTitle(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止", stop).build())
            .build()
    }

    override fun onDestroy() {
        stopRequested = true
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RecordingService"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_START = "start"
        private const val ACTION_STOP = "stop"
        private const val EXTRA_ID = "id"
        private const val MAX_SECONDS = 60 * 60
        private const val SECTION_CHARS = 300
        private const val REFINE_LIMIT_MS = 20 * 60 * 1000L
        private const val SECTION_PROMPT = "你是会议记录员。用一到两句话概括下面这段谈话的要点，只写谈话里出现过的内容。"
        private const val SUMMARY_PROMPT = "下面是一次谈话各部分的要点。用不超过三句话概括整次谈话，只写出现过的内容。"

        fun notes(context: Context) = NoteStore(File(context.filesDir, "notes"))

        fun start(context: Context): String {
            val id = System.currentTimeMillis().toString()
            context.startForegroundService(
                Intent(context, RecordingService::class.java).setAction(ACTION_START).putExtra(EXTRA_ID, id),
            )
            return id
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RecordingService::class.java).setAction(ACTION_STOP))
        }

        private fun bytes(samples: ShortArray): ByteArray {
            val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            buffer.asShortBuffer().put(samples)
            return buffer.array()
        }

        private fun wavHeader(dataBytes: Long): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt((36 + dataBytes).toInt()).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(dataBytes.toInt())
            .array()

        private fun readWav(file: File): ShortArray {
            val samples = ShortArray(((file.length() - 44) / 2).toInt())
            file.inputStream().buffered().use { input ->
                input.skip(44)
                val pair = ByteArray(2)
                for (i in samples.indices) {
                    if (input.read(pair) < 2) break
                    samples[i] = ((pair[0].toInt() and 0xFF) or (pair[1].toInt() shl 8)).toShort()
                }
            }
            return samples
        }
    }
}
