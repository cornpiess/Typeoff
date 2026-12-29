package io.github.voiceime.ai

/** 实现类只会在 AI 进程的同一个串行调度器上被调用。 */
interface AsrEngine {
    fun load()
    fun transcribe(samples: ShortArray, sampleRate: Int): String
    fun release()
}

interface PolishEngine {
    fun load()
    suspend fun polish(raw: String): String
    fun release()
}

/** 占位实现，用于先跑通交互流程。TODO: 换成 sherpa-onnx + SenseVoice。 */
class PlaceholderAsrEngine : AsrEngine {
    override fun load() = Unit
    override fun transcribe(samples: ShortArray, sampleRate: Int): String =
        "（占位识别结果：录到 %.1f 秒音频）".format(samples.size.toFloat() / sampleRate)
    override fun release() = Unit
}
