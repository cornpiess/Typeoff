package io.github.voiceime

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import io.github.voiceime.ai.AiService
import io.github.voiceime.ai.Protocol
import io.github.voiceime.audio.Recorder

/** 输入法进程：只负责按钮、录音和上屏，不加载任何模型。 */
class VoiceImeService : InputMethodService() {

    private enum class State { IDLE, RECORDING, PROCESSING }

    private val main = Handler(Looper.getMainLooper())
    private var state = State.IDLE
    private var session = 0
    private var editorGeneration = 0
    private var sessionEditor = 0
    private var rawText: String? = null
    private var committed: Pair<String, String>? = null // 已上屏文本 to 识别原文
    private var pending: String? = null // 切换输入框后等待手动插入的结果
    private var recorder: Recorder? = null
    private var ai: Messenger? = null
    private var bound = false

    private var status: TextView? = null
    private var undoButton: View? = null
    private var insertButton: View? = null

    private val replies = Messenger(Handler(Looper.getMainLooper()) { onReply(it); true })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            ai = Messenger(service)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // AI 进程被系统回收：有原文就上屏原文
            ai = null
            if (state != State.IDLE) {
                recorder?.stop(cancelled = true)
                finishWith(rawText, rawText, "AI 进程已退出，请重试")
            }
        }
    }

    private val timeout = Runnable { finishWith(rawText, rawText, "处理超时，请重试") }

    override fun onCreateInputView(): View {
        // 深浅色跟随系统；系统切换时框架会重新调用本方法
        val themed = ContextThemeWrapper(this, R.style.Theme_VoiceIme)
        val root = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(themed.getColor(R.color.surface_container))
            setPadding(24, 24, 24, 24)
            setOnApplyWindowInsetsListener { view, insets ->
                val bottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                view.setPadding(24, 24, 24, 24 + bottom)
                insets
            }
        }
        status = TextView(themed).apply {
            text = HINT_IDLE
            gravity = Gravity.CENTER
            setTextColor(themed.getColor(R.color.on_surface_variant))
        }
        root.addView(status)

        val tools = LinearLayout(themed).apply { gravity = Gravity.CENTER }
        undoButton = button(themed, "撤销整理") { undoPolish() }.also { it.visibility = View.GONE; tools.addView(it) }
        insertButton = button(themed, "插入结果") { insertPending() }.also { it.visibility = View.GONE; tools.addView(it) }
        root.addView(tools)

        val talk = MaterialButton(themed).apply {
            text = "按住说话"
            textSize = 18f
            cornerRadius = 160
        }
        bindTalkGesture(talk)
        root.addView(talk, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 320))

        val keys = LinearLayout(themed)
        listOf(
            button(themed, "切换键盘") { switchBack() },
            button(themed, "删除") { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) },
            button(themed, "换行") { sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) },
        ).forEach {
            val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            params.setMargins(8, 8, 8, 0)
            keys.addView(it, params)
        }
        root.addView(keys)
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!bound) {
            bound = bindService(Intent(this, AiService::class.java), connection, Context.BIND_AUTO_CREATE)
        }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) {
            editorGeneration++
            committed = null
            undoButton?.visibility = View.GONE
        }
    }

    override fun onFinishInput() {
        super.onFinishInput()
        editorGeneration++
        recorder?.stop(cancelled = true)
    }

    override fun onDestroy() {
        recorder?.stop(cancelled = true)
        main.removeCallbacks(timeout)
        if (bound) unbindService(connection)
        super.onDestroy()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindTalkGesture(view: View) {
        var downAt = 0L
        var cancelZone = false
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downAt = SystemClock.elapsedRealtime()
                    cancelZone = false
                    v.isPressed = true
                    startRecording(v)
                }
                MotionEvent.ACTION_MOVE -> if (state == State.RECORDING) {
                    cancelZone = event.y < -CANCEL_DISTANCE_PX
                    status?.text = if (cancelZone) "松开取消" else HINT_RECORDING
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    if (state == State.RECORDING) {
                        val tooShort = SystemClock.elapsedRealtime() - downAt < MIN_PRESS_MS
                        recorder?.stop(cancelled = cancelZone || tooShort)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    recorder?.stop(cancelled = true)
                }
            }
            true
        }
    }

    private fun startRecording(view: View) {
        if (state != State.IDLE) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status?.text = "请先打开应用授予麦克风权限"
            return
        }
        val target = ai
        if (target == null) {
            status?.text = "正在启动，请稍后再试"
            return
        }
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val id = ++session
        sessionEditor = editorGeneration
        rawText = null
        state = State.RECORDING
        status?.text = HINT_RECORDING
        send(target, Protocol.START, id)
        recorder = Recorder(
            onChunk = { chunk ->
                send(target, Protocol.AUDIO, id, Bundle().apply { putShortArray(Protocol.KEY_AUDIO, chunk) })
            },
            onDone = { cancelled, error ->
                send(target, if (cancelled) Protocol.CANCEL else Protocol.STOP, id)
                main.post { onRecordingDone(id, cancelled, error) }
            },
        ).also { it.start() }
    }

    private fun onRecordingDone(id: Int, cancelled: Boolean, error: String?) {
        if (id != session || state != State.RECORDING) return
        recorder = null
        if (cancelled) {
            state = State.IDLE
            status?.text = error ?: HINT_IDLE
        } else {
            state = State.PROCESSING
            status?.text = "识别中…"
            main.postDelayed(timeout, TIMEOUT_MS)
        }
    }

    private fun onReply(msg: Message) {
        if (msg.arg1 != session || state != State.PROCESSING) return
        val text = msg.data.getString(Protocol.KEY_TEXT).orEmpty()
        when (msg.what) {
            Protocol.RAW -> {
                rawText = text
                status?.text = "整理中…"
            }
            Protocol.FINAL -> finishWith(text, rawText, null)
            Protocol.ERROR -> finishWith(rawText, rawText, text)
        }
    }

    private fun finishWith(text: String?, raw: String?, error: String?) {
        main.removeCallbacks(timeout)
        state = State.IDLE
        session++ // 丢弃迟到的回复
        if (text.isNullOrEmpty()) {
            status?.text = error ?: "没有识别到内容"
            return
        }
        if (sessionEditor != editorGeneration) {
            pending = text
            insertButton?.visibility = View.VISIBLE
            status?.text = "输入框已切换，请手动插入"
            return
        }
        commit(text, raw ?: text)
        status?.text = HINT_IDLE
    }

    private fun commit(text: String, raw: String) {
        currentInputConnection?.commitText(text, 1)
        committed = text to raw
        undoButton?.visibility = if (text != raw) View.VISIBLE else View.GONE
    }

    private fun undoPolish() {
        val (text, raw) = committed ?: return
        val connection = currentInputConnection ?: return
        // 只有光标前仍是刚上屏的内容时才替换，避免误删用户文字
        if (connection.getTextBeforeCursor(text.length, 0)?.toString() == text) {
            connection.beginBatchEdit()
            connection.deleteSurroundingText(text.length, 0)
            connection.commitText(raw, 1)
            connection.endBatchEdit()
        }
        committed = null
        undoButton?.visibility = View.GONE
    }

    private fun insertPending() {
        pending?.let { currentInputConnection?.commitText(it, 1) }
        pending = null
        insertButton?.visibility = View.GONE
        status?.text = HINT_IDLE
    }

    private fun switchBack() {
        if (!switchToPreviousInputMethod()) {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }
    }

    private fun send(target: Messenger, what: Int, id: Int, data: Bundle? = null) {
        val msg = Message.obtain(null, what, id, 0)
        if (data != null) msg.data = data
        msg.replyTo = replies
        try {
            target.send(msg)
        } catch (_: RemoteException) {
            // 由 onServiceDisconnected 处理
        }
    }

    private fun button(themed: Context, label: String, action: () -> Unit) = MaterialButton(
        themed, null, com.google.android.material.R.attr.materialButtonOutlinedStyle,
    ).apply {
        text = label
        setOnClickListener { action() }
    }

    private companion object {
        const val HINT_IDLE = "按住说话"
        const val HINT_RECORDING = "松开完成，上滑取消"
        const val MIN_PRESS_MS = 300L
        const val TIMEOUT_MS = 15_000L
        const val CANCEL_DISTANCE_PX = 120f
    }
}
