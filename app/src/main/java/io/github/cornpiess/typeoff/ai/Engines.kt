package io.github.cornpiess.typeoff.ai

/** [tokens] 拼起来就是识别文本，[times] 是每个 token 在这段音频里的秒数。 */
class Recognition(val tokens: List<String>, val times: List<Float>)

/** 同一个实例的方法由调用方串行化。 */
interface AsrEngine {
    fun load()
    fun transcribe(samples: ShortArray, sampleRate: Int): String
    fun recognize(samples: ShortArray, sampleRate: Int): Recognition
    fun release()
}

interface PolishEngine {
    suspend fun load()
    suspend fun polish(raw: String, request: PolishRequest): String
    fun release()
}
