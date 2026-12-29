package io.github.cornpiess.typeoff.ai

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException

class RemoteAiClient(private val context: Context) : AiClient {
    override var listener: (AiEvent) -> Unit = {}
    override val isConnected get() = service != null

    private var service: Messenger? = null
    private var bound = false

    private val replies = Messenger(
        Handler(Looper.getMainLooper()) { msg ->
            val text = msg.data.getString(Protocol.KEY_TEXT).orEmpty()
            when (msg.what) {
                Protocol.PARTIAL -> listener(AiEvent.Partial(msg.arg1, text))
                Protocol.RAW -> listener(AiEvent.Raw(msg.arg1, text))
                Protocol.FINAL -> listener(AiEvent.Final(msg.arg1, text))
                Protocol.ERROR -> listener(AiEvent.Error(msg.arg1, text))
            }
            true
        },
    )

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = Messenger(binder)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // AI 进程被系统回收
            service = null
            listener(AiEvent.Disconnected)
        }
    }

    fun connect() {
        if (!bound) {
            bound = context.bindService(Intent(context, AiService::class.java), connection, Context.BIND_AUTO_CREATE)
        }
    }

    fun close() {
        if (bound) context.unbindService(connection)
        bound = false
        service = null
    }

    override fun start(id: Int, polish: Boolean) = send(Protocol.START, id, polish = polish)

    override fun audio(id: Int, samples: ShortArray) =
        send(Protocol.AUDIO, id, Bundle().apply { putShortArray(Protocol.KEY_AUDIO, samples) })

    override fun stop(id: Int, polish: PolishRequest?) {
        val data = polish?.let {
            Bundle().apply {
                putString(Protocol.KEY_PRESET, it.preset.name)
                putString(Protocol.KEY_PROMPT, it.prompt)
            }
        }
        send(Protocol.STOP, id, data, polish = polish != null)
    }

    override fun cancel(id: Int) = send(Protocol.CANCEL, id)

    /** 整理已有文字，结果以 [AiEvent.Final] 返回。 */
    fun polishText(id: Int, text: String, request: PolishRequest) = send(
        Protocol.TEXT, id,
        Bundle().apply {
            putString(Protocol.KEY_TEXT, text)
            putString(Protocol.KEY_PRESET, request.preset.name)
        },
    )

    private fun send(what: Int, id: Int, data: Bundle? = null, polish: Boolean = false) {
        val msg = Message.obtain(null, what, id, if (polish) 1 else 0)
        if (data != null) msg.data = data
        msg.replyTo = replies
        try {
            service?.send(msg)
        } catch (_: RemoteException) {
            // 由 onServiceDisconnected 处理
        }
    }
}
