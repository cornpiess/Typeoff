package io.github.cornpiess.typeoff.note

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.IBinder
import android.util.Log
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.ai.ModelHub
import io.github.cornpiess.typeoff.ai.PolishRequest
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.ai.SpeakerEngine
import io.github.cornpiess.typeoff.audio.MicRecorder
import io.github.cornpiess.typeoff.audio.SAMPLE_RATE
import io.github.cornpiess.typeoff.model.ModelStore
import io.github.cornpiess.typeoff.ui.NotesActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 运行在 :ai 进程的前台服务。边录边出字，每一段录音都识别；停止后只用整段分析重新分配说话人，
 * 文字不重新识别。进度写进 note.json，界面轮询读取。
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
        val id = intent?.getStringExtra(EXTRA_ID)
        when (intent?.action) {
            ACTION_START -> if (!busy && id != null) start(id)
            ACTION_STOP -> stopRequested = true
            ACTION_CORRECT -> if (!busy && id != null) edit(id, getString(R.string.progress_starting)) { correct() }
            ACTION_REGROUP -> if (!busy && id != null) {
                val count = intent.getIntExtra(EXTRA_COUNT, 0)
                edit(id, getString(R.string.progress_speakers)) { regroup(count) }
            }
            ACTION_REDO -> if (!busy && id != null) edit(id, getString(R.string.progress_starting)) { redo() }
        }
        if (!busy) stopSelf()
        return START_NOT_STICKY
    }

    private fun start(id: String) {
        startForeground(NOTIFICATION_ID, notification(getString(R.string.notify_recording)), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        note = Note(id, createdAt = System.currentTimeMillis())
        store.save(note)
        run {
            record()
            if (note.durationMs <= REGROUP_LIMIT_MS) {
                update { it.copy(progress = getString(R.string.progress_speakers)) }
                runCatching { regroup(0) }.onFailure { Log.e(TAG, "Diarization failed", it) }
            }
        }
    }

    /** 对已有笔记做后续处理。界面在前台时启动，普通服务即可。 */
    private fun edit(id: String, progress: String, work: suspend () -> Unit) {
        note = store.load(id) ?: return
        startForeground(NOTIFICATION_ID, notification(progress), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        update { it.copy(status = NoteStatus.PROCESSING, progress = progress) }
        run(work)
    }

    private fun run(work: suspend () -> Unit) {
        busy = true
        stopRequested = false
        scope.launch {
            var failure = ""
            try {
                work()
            } catch (e: Exception) {
                Log.e(TAG, "Recording failed", e)
                failure = getString(R.string.progress_error, e.message.orEmpty())
            } finally {
                update { it.copy(status = NoteStatus.DONE, progress = failure, partial = "") }
                speakers.release()
                busy = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun update(change: (Note) -> Note) = synchronized(lock) {
        note = change(note).copy(updatedAt = System.currentTimeMillis())
        // 处理中被用户删除的笔记不再写回
        if (store.directory(note.id).exists()) store.save(note)
    }

    private suspend fun record() = coroutineScope {
        val segmenter = Segmenter()
        val finished = ConcurrentLinkedQueue<Utterance>()
        val recording = AtomicBoolean(true)
        val clusters = SpeakerClusters()

        // 优先处理切好的段；空闲时识别正在说的部分，做到边说边出字
        val worker = launch {
            var previewed = 0L
            while (true) {
                val next = finished.poll()
                if (next != null) {
                    commit(next, clusters)
                    previewed = 0
                    continue
                }
                if (!recording.get()) break
                val pending = synchronized(segmenter) { segmenter.pending() }
                if (pending != null && pending.endMs - maxOf(previewed, pending.startMs) >= PREVIEW_STEP_MS) {
                    previewed = pending.endMs
                    val text = hub.recognizeNote { it.transcribe(pending.samples, SAMPLE_RATE) }
                    if (finished.isEmpty()) update { it.copy(partial = text) }
                } else {
                    delay(100)
                }
            }
        }

        val file = RandomAccessFile(store.audio(note.id), "rw")
        var total = 0L
        try {
            file.write(wavHeader(0))
            // MIC 比语音识别专用源更适合远处的说话声（带系统自动增益）
            MicRecorder(MAX_SECONDS, MediaRecorder.AudioSource.MIC).record { stopRequested }.buffer(512).collect { chunk ->
                file.write(bytes(chunk))
                total += chunk.size
                synchronized(segmenter) { segmenter.add(chunk) }?.let { finished.add(it) }
                if (total % SAMPLE_RATE < chunk.size) update { it.copy(durationMs = total * 1000 / SAMPLE_RATE) }
            }
        } finally {
            file.seek(0)
            file.write(wavHeader(total * 2))
            file.close()
            update { it.copy(durationMs = total * 1000 / SAMPLE_RATE, status = NoteStatus.PROCESSING, progress = getString(R.string.progress_last)) }
            synchronized(segmenter) { segmenter.flush() }?.let { finished.add(it) }
            recording.set(false)
            worker.join()
        }
    }

    private suspend fun commit(utterance: Utterance, clusters: SpeakerClusters?) {
        // 完全没有声音的段落不送去识别，识别模型会在静音上编字
        if (utterance.samples.all { it in -QUIET..QUIET }) return
        val found = clauses(
            hub.recognizeNote { it.recognize(utterance.samples, SAMPLE_RATE) },
            utterance.startMs, utterance.endMs,
        )
        if (found.isEmpty()) {
            update { it.copy(partial = "") }
            return
        }
        val speaker = clusters?.let { speakers.embed(utterance.samples)?.let(it::assign) } ?: -1
        val turns = found.map { Turn(speaker, it.startMs, it.endMs, it.text) }
        update { it.copy(partial = "", clauses = it.clauses + found, turns = mergeTurns(it.turns + turns)) }
    }

    private fun regroup(count: Int) {
        if (!speakers.isReady || note.clauses.isEmpty()) return
        val segments = speakers.diarize(readWav(store.audio(note.id)), count)
        val turns = attribute(note.clauses, segments)
        if (turns.isNotEmpty()) update { it.copy(turns = turns, corrected = emptyList()) }
    }

    /** 用当前的识别方法重新处理保存的录音。 */
    private suspend fun redo() {
        val samples = readWav(store.audio(note.id))
        update { it.copy(clauses = emptyList(), turns = emptyList(), corrected = emptyList()) }
        val segmenter = Segmenter()
        val step = SAMPLE_RATE / 10
        for (start in samples.indices step step) {
            segmenter.add(samples.copyOfRange(start, minOf(start + step, samples.size)))?.let { commit(it, null) }
            if (start % (SAMPLE_RATE * 30) == 0) {
                update { it.copy(progress = getString(R.string.progress_redo, (start * 100L / samples.size).toInt())) }
            }
        }
        segmenter.flush()?.let { commit(it, null) }
        if (note.durationMs <= REGROUP_LIMIT_MS) {
            update { it.copy(progress = getString(R.string.progress_speakers)) }
            regroup(0)
        }
    }

    /** 只改错别字和标点，逐段校对；模型改动过大的段落保留原文。 */
    private suspend fun correct() {
        check(ModelStore.activePolish(this).exists()) { getString(R.string.need_text_model) }
        val result = ArrayList<String>()
        note.turns.forEachIndexed { index, turn ->
            update { it.copy(progress = getString(R.string.progress_correct, index + 1, it.turns.size)) }
            val pieces = turn.text.chunked(120)
            result.add(pieces.map { piece -> hub.generate { it.polish(piece, PolishRequest(Preset.LIGHT)) } }.joinToString(""))
        }
        update { it.copy(corrected = result) }
    }

    private fun notification(text: String): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_recording), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, NotesActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecordingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_voice)
            .setContentTitle(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.note_stop), stop).build())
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
        private const val ACTION_CORRECT = "correct"
        private const val ACTION_REGROUP = "regroup"
        private const val ACTION_REDO = "redo"
        private const val EXTRA_ID = "id"
        private const val EXTRA_COUNT = "count"
        private const val MAX_SECONDS = 60 * 60
        private const val REGROUP_LIMIT_MS = 20 * 60 * 1000L
        private const val PREVIEW_STEP_MS = 500L
        private const val QUIET = 60

        fun notes(context: Context) = NoteStore(File(context.filesDir, "notes"))

        private fun intent(context: Context, action: String, id: String? = null) =
            Intent(context, RecordingService::class.java).setAction(action).putExtra(EXTRA_ID, id)

        fun start(context: Context): String {
            val id = System.currentTimeMillis().toString()
            context.startForegroundService(intent(context, ACTION_START, id))
            return id
        }

        fun stop(context: Context) {
            context.startService(intent(context, ACTION_STOP))
        }

        fun correct(context: Context, id: String) {
            context.startForegroundService(intent(context, ACTION_CORRECT, id))
        }

        /** [count] 为 0 时自动估计人数。 */
        fun regroup(context: Context, id: String, count: Int) {
            context.startForegroundService(intent(context, ACTION_REGROUP, id).putExtra(EXTRA_COUNT, count))
        }

        fun redo(context: Context, id: String) {
            context.startForegroundService(intent(context, ACTION_REDO, id))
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
            val data = file.readBytes()
            val buffer = ByteBuffer.wrap(data, 44, data.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return ShortArray(buffer.remaining()).also { buffer.get(it) }
        }
    }
}
