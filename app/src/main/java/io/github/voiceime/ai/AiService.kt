package io.github.voiceime.ai

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log
import io.github.voiceime.audio.Recorder
import io.github.voiceime.model.ModelStore
import java.util.concurrent.Executors

/** 运行在 :ai 进程。模型按需加载，闲置或内存紧张时释放。 */
class AiService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val asr: AsrEngine = PlaceholderAsrEngine()
    private val polish: PolishEngine by lazy { LiteRtPolishEngine(ModelStore.polishModel(this), cacheDir) }

    private val chunks = mutableListOf<ShortArray>()
    private var session = 0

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
                // 边说边加载，缩短松手后的等待；失败会在处理时再次尝试并上报
                worker.execute {
                    runCatching { asr.load() }
                    runCatching { polish.load() }
                }
            }
            Protocol.AUDIO -> if (id == session) {
                msg.data.getShortArray(Protocol.KEY_AUDIO)?.let { chunks.add(it) }
            }
            Protocol.CANCEL -> if (id == session) {
                chunks.clear()
                scheduleUnload()
            }
            Protocol.STOP -> if (id == session) {
                val samples = ShortArray(chunks.sumOf { it.size })
                var offset = 0
                chunks.forEach { it.copyInto(samples, offset); offset += it.size }
                chunks.clear()
                val reply = msg.replyTo ?: return
                worker.execute { process(id, samples, reply) }
                scheduleUnload()
            }
        }
    }

    private fun process(id: Int, samples: ShortArray, reply: Messenger) {
        val raw = try {
            asr.load()
            asr.transcribe(samples, Recorder.SAMPLE_RATE)
        } catch (e: Exception) {
            Log.e(TAG, "ASR failed", e)
            send(reply, Protocol.ERROR, id, "识别失败")
            return
        }
        send(reply, Protocol.RAW, id, raw)
        val result = try {
            polish.load()
            polish.polish(raw)
        } catch (e: Exception) {
            Log.e(TAG, "Polish failed", e)
            raw
        }
        send(reply, Protocol.FINAL, id, result)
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
        worker.execute {
            asr.release()
            polish.release()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) releaseModels()
    }

    override fun onDestroy() {
        main.removeCallbacks(unload)
        releaseModels()
        worker.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "AiService"
        const val IDLE_MS = 5 * 60 * 1000L
    }
}
