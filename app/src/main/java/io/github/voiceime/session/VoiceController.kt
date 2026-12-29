package io.github.voiceime.session

import io.github.voiceime.ai.AiClient
import io.github.voiceime.ai.AiEvent
import io.github.voiceime.audio.Recorder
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
    val canUndo: Boolean = false,
    val canInsert: Boolean = false,
)

const val HINT_IDLE = "按住说话，上滑取消"
private const val HINT_RECORDING = "松开完成，上滑取消"

interface TextEditor {
    fun commit(text: String)
    fun replaceBeforeCursor(old: String, new: String): Boolean
}

/** 一次语音输入的状态机。不依赖 Android 类，只在主线程调用。 */
class VoiceController(
    private val scope: CoroutineScope,
    private val client: AiClient,
    private val recorder: Recorder,
    private val editor: TextEditor,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val mutableState = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = mutableState.asStateFlow()

    private class Take(val id: Int, val editorGeneration: Int, val startedAt: Long) {
        @Volatile var stopRequested = false
        var cancelled = false
        var raw: String? = null
    }

    private var take: Take? = null
    private var lastId = 0
    private var editorGeneration = 0
    private var committed: Pair<String, String>? = null // 已上屏文本 to 识别原文
    private var pending: String? = null
    private var timeout: Job? = null

    init {
        client.listener = ::onEvent
    }

    fun press() {
        if (state.value.phase != Phase.IDLE) return
        if (!client.isConnected) {
            showMessage("正在启动，请稍后再试")
            return
        }
        val current = Take(++lastId, editorGeneration, clock())
        take = current
        setPhase(Phase.RECORDING, HINT_RECORDING)
        scope.launch {
            client.start(current.id)
            var failure: Throwable? = null
            try {
                recorder.record { current.stopRequested }.collect { client.audio(current.id, it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
            if (take !== current) return@launch
            if (failure != null || current.cancelled) {
                client.cancel(current.id)
                take = null
                setPhase(Phase.IDLE, if (failure != null) "无法录音" else HINT_IDLE)
            } else {
                setPhase(Phase.PROCESSING, "识别中…")
                client.stop(current.id)
                // 回复可能已经同步到达
                if (take === current) startTimeout()
            }
        }
    }

    fun drag(inCancelZone: Boolean) {
        if (state.value.phase == Phase.RECORDING) {
            mutableState.update { it.copy(message = if (inCancelZone) "松开取消" else HINT_RECORDING) }
        }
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
        committed = null
        mutableState.update { it.copy(canUndo = false) }
    }

    fun undo() {
        val (text, raw) = committed ?: return
        editor.replaceBeforeCursor(text, raw)
        committed = null
        mutableState.update { it.copy(canUndo = false) }
    }

    fun insertPending() {
        pending?.let(editor::commit)
        pending = null
        mutableState.update { it.copy(canInsert = false, message = HINT_IDLE) }
    }

    fun showMessage(message: String) = mutableState.update { it.copy(message = message) }

    private fun onEvent(event: AiEvent) {
        val current = take ?: return
        if (event is AiEvent.Disconnected) {
            current.stopRequested = true
            finish(current, current.raw, "AI 进程已退出，请重试")
            return
        }
        if (state.value.phase != Phase.PROCESSING) return
        when (event) {
            is AiEvent.Raw -> if (event.id == current.id) {
                current.raw = event.text
                showMessage("整理中…")
            }
            is AiEvent.Final -> if (event.id == current.id) finish(current, event.text, null)
            is AiEvent.Error -> if (event.id == current.id) finish(current, current.raw, event.message)
            AiEvent.Disconnected -> Unit
        }
    }

    private fun startTimeout() {
        timeout = scope.launch {
            delay(TIMEOUT_MS)
            take?.let {
                timeout = null
                finish(it, it.raw, "处理超时，请重试")
            }
        }
    }

    private fun finish(current: Take, text: String?, error: String?) {
        timeout?.cancel()
        timeout = null
        take = null
        when {
            text.isNullOrEmpty() -> setPhase(Phase.IDLE, error ?: "没有识别到内容")
            current.editorGeneration != editorGeneration -> {
                pending = text
                mutableState.update { it.copy(canInsert = true) }
                setPhase(Phase.IDLE, "输入框已切换，请手动插入")
            }
            else -> {
                val raw = current.raw ?: text
                editor.commit(text)
                committed = text to raw
                mutableState.update { it.copy(canUndo = text != raw) }
                setPhase(Phase.IDLE, HINT_IDLE)
            }
        }
    }

    private fun setPhase(phase: Phase, message: String) =
        mutableState.update { it.copy(phase = phase, message = message) }

    private companion object {
        const val MIN_PRESS_MS = 300L
        const val TIMEOUT_MS = 15_000L
    }
}
