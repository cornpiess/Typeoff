package io.github.cornpiess.typeoff.ai

private val spaceBeforeCjk = Regex("^ +(?=[\\u3000-\\u9fff\\uff00-\\uffef])")

/**
 * 统一各模型的输出。有逐词时间戳且和文本对得上时直接用；
 * 否则（比如 Qwen3-ASR 不给时间戳）把文本按字均匀分配到这段时间里。
 */
fun recognition(text: String, tokens: Array<String>, times: FloatArray, seconds: Float): Recognition {
    val cleaned = tokens.map { it.replace('▁', ' ').replace(spaceBeforeCjk, "") }
    fun compact(value: String) = value.filterNot { it.isWhitespace() }
    if (times.size == tokens.size && compact(cleaned.joinToString("")) == compact(text)) {
        return Recognition(cleaned, times.toList())
    }
    val pieces = Regex("\\s*(?:[A-Za-z0-9']+|\\S)").findAll(text.trim()).map { it.value }.toList()
    return Recognition(pieces, pieces.indices.map { seconds * it / pieces.size })
}
