package io.github.voiceime.ai

/** 小模型可能跑题，输出明显异常时退回识别原文。 */
object PolishGuard {
    private val thinking = Regex("(?s)<think>.*?</think>")

    fun accept(raw: String, output: String): String {
        val text = output.replace(thinking, "").trim()
        val unusable = text.isEmpty() ||
            text.contains("<think>") ||
            text.length > raw.length * 3 / 2 + 8
        return if (unusable) raw else text
    }
}
