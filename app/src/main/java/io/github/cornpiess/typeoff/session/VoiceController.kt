package io.github.cornpiess.typeoff.session

import io.github.cornpiess.typeoff.ai.AiClient
import io.github.cornpiess.typeoff.ai.AiEvent
import io.github.cornpiess.typeoff.ai.PolishRequest
import io.github.cornpiess.typeoff.audio.Recorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Phase { IDLE, RECORDING, PROCESSING }

data class VoiceUiState(
    val phase: Phase = Phase.IDLE,
    val message: String = HINT_IDLE,
    /** 刚上屏的是整理后的文字，可以换回原话 */
    val canRestoreRaw: Boolean = false,
    val canUndoClear: Boolean = false,
)

const val HINT_IDLE = "按住说话，上滑取消"
private const val HINT_RECORDING = "松开完成，上滑取消"

interface TextEditor {
    /** 以“正在输入”状态写入输入框，之后可整体替换。 */
    fun setPartial(text: String)
    /** 用 [text] 替换正在输入的内容并确认。 */
    fun commit(text: String)
    fun discardPartial()
    /** 保留正在输入的内容，不再替换。 */
    fun finishPartial()
    fun replaceBeforeCursor(old: String, new: String): Boolean
    /** 清空输入框，返回被清掉的内容。 */
    fun clearAll(): String
}

/** 一次语音输入的状态机。不依赖 Android 类，只在主线程调用。 */
class VoiceController(
    private val scope: CoroutineScope,
    private val client: AiClient,
    private val recorder: Recorder,
    private val editor: TextEditor,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val timeoutMs: Long = 20_000L,
) {
    /** 最近一次上屏内容整理前的原话。 */
    var lastRaw = ""
        private set

    private val mutableState = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = mutableState.asStateFlow()

    private class Take(val id: Int, val editorGeneration: Int, val startedAt: Long, val polish: PolishRequest?) {
        @Volatile var stopRequested = false
        var cancelled = false
        var partial: String? = null
        var raw: String? = null
    }


    private var take: Take? = null
    private var lastId = 0
    private var editorGeneration = 0
    private var polished: Pair<String, String>? = null // 已上屏文本 to 识别原文
    private var cleared: String? = null
    private var timeout: Job? = null

    init {
        client.listener = ::onEvent
    }

    fun press(polish: PolishRequest?) {
        if (state.value.phase != Phase.IDLE) return
        if (!client.isConnected) {
            showMessage("正在启动，请稍后再试")
            return
        }
        forgetUndo()
        val current = Take(++lastId, editorGeneration, clock(), polish)
        take = current
        setPhase(Phase.RECORDING, HINT_RECORDING)
        scope.launch {
            client.start(current.id, current.polish != null)
            var failure: Exception? = null
            try {
                recorder.record { current.stopRequested }.collect { client.audio(current.id, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
            if (take !== current) return@launch
            if (failure != null || current.cancelled) {
                client.cancel(current.id)
                take = null
                if (current.editorGeneration == editorGeneration) editor.discardPartial()
                setPhase(Phase.IDLE, if (failure != null) "无法录音" else HINT_IDLE)
            } else {
                setPhase(Phase.PROCESSING, "识别中…")
                client.stop(current.id, current.polish)
                // 回复可能已经同步到达
                if (take === current) startTimeout()
            }
        }
    }

    fun drag(inCancelZone: Boolean) {
        if (state.value.phase == Phase.RECORDING) showMessage(if (inCancelZone) "松开取消" else HINT_RECORDING)
    }

    fun release(cancel: Boolean) {
        val current = take ?: return
        if (state.value.phase != Phase.RECORDING) return
        current.cancelled = current.cancelled || cancel || clock() - current.startedAt < MIN_PRESS_MS
        current.stopRequested = true
    }

    fun cancelRecording() = release(cancel = true)

    fun editorChanged() {
        editorGeneration++
        forgetUndo()
    }

    /** 用户把光标移出了正在输入的内容：保留已识别文字，放弃后续替换。 */
    fun userMovedCursor() {
        val current = take ?: return
        current.stopRequested = true
        client.cancel(current.id)
        editor.finishPartial()
        endTake()
        setPhase(Phase.IDLE, "光标已移动，保留识别内容")
    }

    fun clear() {
        if (state.value.phase != Phase.IDLE) return
        val text = editor.clearAll()
        if (text.isEmpty()) return
        polished = null
        cleared = text
        publishUndo()
    }

    fun undoClear() {
        val text = cleared ?: return
        if (state.value.phase != Phase.IDLE) return
        editor.commit(text)
        cleared = null
        publishUndo()
    }

    fun restoreRaw() {
        val (text, raw) = polished ?: return
        editor.replaceBeforeCursor(text, raw)
        polished = null
        publishUndo()
    }

    fun showMessage(message: String) = mutableState.update { it.copy(message = message) }

    private fun onEvent(event: AiEvent) {
        val current = take ?: return
        val sameEditor = current.editorGeneration == editorGeneration
        when (event) {
            is AiEvent.Partial -> if (event.id == current.id && current.raw == null && !current.cancelled) {
                current.partial = event.text
                if (sameEditor) editor.setPartial(event.text)
            }
            is AiEvent.Raw -> if (event.id == current.id && state.value.phase == Phase.PROCESSING) {
                current.raw = event.text
                if (sameEditor && event.text.isNotEmpty()) editor.setPartial(event.text)
                if (current.polish != null) showMessage("整理中…")
            }
            is AiEvent.Final -> if (event.id == current.id && state.value.phase == Phase.PROCESSING) {
                finish(current, event.text, null)
            }
            is AiEvent.Error -> if (event.id == current.id) {
                current.stopRequested = true
                finish(current, current.raw ?: current.partial, event.message)
            }
            AiEvent.Disconnected -> {
                current.stopRequested = true
                finish(current, current.raw ?: current.partial, "AI 进程已退出，请重试")
            }
        }
    }

    private fun startTimeout() {
        timeout = scope.launch {
            delay(timeoutMs)
            take?.let {
                timeout = null
                finish(it, it.raw ?: it.partial, "处理超时")
            }
        }
    }

    private fun endTake() {
        timeout?.cancel()
        timeout = null
        take = null
    }

    private fun finish(current: Take, text: String?, error: String?) {
        endTake()
        if (current.editorGeneration != editorGeneration) {
            setPhase(Phase.IDLE, "输入框已切换")
        } else if (text.isNullOrEmpty()) {
            editor.discardPartial()
            setPhase(Phase.IDLE, error ?: "没有识别到内容")
        } else {
            editor.commit(text)
            val raw = current.raw ?: text
            lastRaw = raw
            if (text != raw) {
                polished = text to raw
                publishUndo()
            }
            setPhase(Phase.IDLE, error ?: HINT_IDLE)
        }
    }

    private fun forgetUndo() {
        polished = null
        cleared = null
        publishUndo()
    }

    private fun publishUndo() = mutableState.update {
        it.copy(canRestoreRaw = polished != null, canUndoClear = cleared != null)
    }

    private fun setPhase(phase: Phase, message: String) =
        mutableState.update { it.copy(phase = phase, message = message) }

    private companion object {
        const val MIN_PRESS_MS = 300L
    }
}
