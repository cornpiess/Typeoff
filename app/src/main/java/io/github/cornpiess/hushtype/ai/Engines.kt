package io.github.cornpiess.hushtype.ai

/** 同一个实例的方法由调用方串行化。 */
interface AsrEngine {
    fun load()
    fun transcribe(samples: ShortArray, sampleRate: Int): String
    fun release()
}

interface PolishEngine {
    suspend fun load()
    suspend fun polish(raw: String): String
    fun release()
}
