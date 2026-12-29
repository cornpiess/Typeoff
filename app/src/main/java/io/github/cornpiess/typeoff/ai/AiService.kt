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
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.audio.SAMPLE_RATE
import io.github.cornpiess.typeoff.audio.isSilent
import io.github.cornpiess.typeoff.model.LlmChoice
import io.github.cornpiess.typeoff.model.ModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 运行在 :ai 进程。模型按需加载，闲置或内存紧张时释放。 */
class AiService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hub by lazy { ModelHub.get(this) }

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
                scope.launch {
                    runCatching { hub.recognize {} }.onFailure { Log.e(TAG, "ASR load failed", it) }
                }
                if (msg.arg2 == 1) {
                    scope.launch {
                        runCatching { hub.generate {} }.onFailure { Log.e(TAG, "Polish load failed", it) }
                    }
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
            Protocol.TEXT -> {
                val reply = msg.replyTo ?: return
                val text = msg.data.getString(Protocol.KEY_TEXT).orEmpty()
                val request = PolishRequest(Preset.valueOf(msg.data.getString(Protocol.KEY_PRESET) ?: Preset.NOTE.name))
                main.removeCallbacks(unload)
                scope.launch {
                    val result = if (request.preset == Preset.NOTE) organize(text) else TextCleaner.plain(runModel(text, request))
                    send(reply, Protocol.FINAL, id, result)
                }
                scheduleUnload()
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
        scope.launch {
            val started = SystemClock.elapsedRealtime()
            val text = runCatching { hub.recognize { it.transcribe(samples, SAMPLE_RATE) } }.getOrNull()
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
            hub.recognize { it.transcribe(samples, SAMPLE_RATE) }
        } catch (e: Exception) {
            Log.e(TAG, "ASR failed", e)
            send(reply, Protocol.ERROR, id, getString(R.string.voice_failed))
            return
        }
        send(reply, Protocol.RAW, id, raw)
        var result = raw
        if (request != null && raw.isNotEmpty()) {
            result = if (request.preset == Preset.NOTE) {
                organize(raw)
            } else if (request.preset == Preset.CUSTOM) {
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
    /**
     * 笔记整理。小模型做结构化会编内容，所以默认模型只让它校对，分行按规则做；
     * 较大的模型可以直接整理，但结果仍要通过忠实度检查。
     */
    private suspend fun organize(raw: String): String {
        val cleaned = TextCleaner.clean(raw).ifBlank { raw }
        val request = PolishRequest(Preset.NOTE)
        if (ModelStore.selectedLlm(this) != LlmChoice.DEFAULT) {
            val result = TextCleaner.plain(runModel(cleaned, request))
            return if (result != cleaned && PolishGuard.faithful(cleaned, result)) result else TextCleaner.outline(cleaned)
        }
        val checked =
            if (PolishGuard.shouldPolish(cleaned)) runModel(cleaned, PolishRequest(Preset.LIGHT)) else cleaned
        return TextCleaner.outline(checked)
    }

    /** 出错时返回输入本身。 */
    private suspend fun runModel(text: String, request: PolishRequest): String = try {
        hub.generate { it.polish(text, request) }
    } catch (e: Exception) {
        Log.e(TAG, "Polish failed", e)
        text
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
        scope.launch { hub.release() }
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
