package io.github.voiceime.ai

sealed interface AiEvent {
    data class Raw(val id: Int, val text: String) : AiEvent
    data class Final(val id: Int, val text: String) : AiEvent
    data class Error(val id: Int, val message: String) : AiEvent
    data object Disconnected : AiEvent
}

/** 到 AI 进程的通道，回调在主线程。 */
interface AiClient {
    var listener: (AiEvent) -> Unit
    val isConnected: Boolean
    fun start(id: Int)
    fun audio(id: Int, samples: ShortArray)
    fun stop(id: Int)
    fun cancel(id: Int)
}
