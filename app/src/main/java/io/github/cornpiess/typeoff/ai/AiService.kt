package io.github.cornpiess.typeoff.ai

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import io.github.cornpiess.typeoff.audio.SAMPLE_RATE
import io.github.cornpiess.typeoff.audio.isSilent
import io.github.cornpiess.typeoff.model.ModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** 运行在 :ai 进程。模型按需加载，闲置或内存紧张时释放。 */
class AiService : Service() {
    // 识别和整理分开排队，加载大模型时不耽误边说边出字
    @OptIn(ExperimentalCoroutinesApi::class)
    private val asrDispatcher = Dispatchers.Default.limitedParallelism(1)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val llmDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asrLock = Mutex()
    private val llmLock = Mutex()

    private val asr: AsrEngine by lazy { SenseVoiceEngine(File(ModelStore.root(this), "asr")) }
    private val polish: PolishEngine by lazy {
        LiteRtPolishEngine({ ModelStore.activePolish(this) }, cacheDir, filesDir)
    }

    // 以下字段只在主线程访问
    private val chunks = mutableListOf<ShortArray>()
    private var session = 0
    private var recorded = 0
    private var previewed = 0
    private var previewing = false
    private var nextPreviewAt = 0L

    private val main = Handler(Looper.getMainLooper())
    private val unload = Runnable { releaseModels() }
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { handle(it); true })

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private fun handle(msg: Message) {
        val id = msg.arg1
        when (msg.what) {
            Protocol.START -> {
                main.removeCallbacks(unload)
                session = id
                chunks.clear()
                recorded = 0
                previewed = 0
                // 边说边加载；失败会在处理时再次尝试
                onAsr { runCatching { asr.load() }.onFailure { Log.e(TAG, "ASR load failed", it) } }
                if (msg.arg2 == 1) {
                    onLlm { runCatching { polish.load() }.onFailure { Log.e(TAG, "Polish load failed", it) } }
                }
            }
            Protocol.AUDIO -> if (id == session) {
                val chunk = msg.data.getShortArray(Protocol.KEY_AUDIO) ?: return
                chunks.add(chunk)
                recorded += chunk.size
                msg.replyTo?.let { preview(id, it) }
            }
            Protocol.CANCEL -> if (id == session) {
                session = 0
                chunks.clear()
                scheduleUnload()
            }
            Protocol.STOP -> if (id == session) {
                val samples = snapshot()
                chunks.clear()
                val reply = msg.replyTo ?: return
                val request = if (msg.arg2 == 1) {
                    PolishRequest(
                        Preset.valueOf(msg.data.getString(Protocol.KEY_PRESET) ?: Preset.LIGHT.name),
                        msg.data.getString(Protocol.KEY_PROMPT).orEmpty(),
                    )
                } else {
                    null
                }
                scope.launch { process(id, samples, request, reply) }
                scheduleUnload()
            }
        }
    }

    private fun snapshot(): ShortArray {
        val samples = ShortArray(chunks.sumOf { it.size })
        var offset = 0
        chunks.forEach { it.copyInto(samples, offset); offset += it.size }
        return samples
    }

    /** 边说边识别：反复识别已录到的全部音频，上一次没做完就跳过。 */
    private fun preview(id: Int, reply: Messenger) {
        if (previewing || recorded - previewed < SAMPLE_RATE / 2) return
        if (SystemClock.elapsedRealtime() < nextPreviewAt) return
        previewed = recorded
        val samples = snapshot()
        if (isSilent(samples)) return
        previewing = true
        onAsr {
            val started = SystemClock.elapsedRealtime()
            val text = runCatching {
                asr.load()
                asr.transcribe(samples, SAMPLE_RATE)
            }.getOrNull()
            val elapsed = SystemClock.elapsedRealtime() - started
            main.post {
                previewing = false
                // 识别越慢，间隔越长
                nextPreviewAt = SystemClock.elapsedRealtime() + elapsed
                if (id == session && !text.isNullOrEmpty()) send(reply, Protocol.PARTIAL, id, text)
            }
        }
    }

    private suspend fun process(id: Int, samples: ShortArray, request: PolishRequest?, reply: Messenger) {
        if (isSilent(samples)) {
            send(reply, Protocol.FINAL, id, "")
            return
        }
        val raw = try {
            asrLock.withLock {
                withContext(asrDispatcher) {
                    asr.load()
                    asr.transcribe(samples, SAMPLE_RATE)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "ASR failed", e)
            send(reply, Protocol.ERROR, id, "识别失败")
            return
        }
        send(reply, Protocol.RAW, id, raw)
        var result = raw
        if (request != null && raw.isNotEmpty()) {
            result = if (request.preset == Preset.CUSTOM) {
                // 自定义提示词完全按用户的意思来，不做规则清理
                TextCleaner.plain(runModel(raw, request))
            } else {
                val cleaned = TextCleaner.clean(raw)
                val polished = if (PolishGuard.shouldPolish(cleaned)) runModel(cleaned, request) else cleaned
                TextCleaner.format(polished)
            }.ifBlank { raw } // 整段只有语气词时保留原话
        }
        send(reply, Protocol.FINAL, id, result)
    }

    /** 出错时返回输入本身。 */
    private suspend fun runModel(text: String, request: PolishRequest): String = try {
        llmLock.withLock {
            withContext(llmDispatcher) {
                polish.load()
                polish.polish(text, request)
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Polish failed", e)
        text
    }

    private fun onAsr(block: () -> Unit) {
        scope.launch { asrLock.withLock { withContext(asrDispatcher) { block() } } }
    }

    private fun onLlm(block: suspend () -> Unit) {
        scope.launch { llmLock.withLock { withContext(llmDispatcher) { block() } } }
    }

    private fun send(reply: Messenger, what: Int, id: Int, text: String) {
        val msg = Message.obtain(null, what, id, 0)
        msg.data = Bundle().apply { putString(Protocol.KEY_TEXT, text) }
        try {
            reply.send(msg)
        } catch (_: RemoteException) {
            // 输入法进程已退出
        }
    }

    private fun scheduleUnload() {
        main.removeCallbacks(unload)
        main.postDelayed(unload, IDLE_MS)
    }

    private fun releaseModels() {
        onAsr { asr.release() }
        onLlm { polish.release() }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) releaseModels()
    }

    override fun onDestroy() {
        main.removeCallbacks(unload)
        releaseModels()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "AiService"
        const val IDLE_MS = 5 * 60 * 1000L
    }
}
