package io.github.cornpiess.typeoff.ai

/** 小模型可能回答问题、执行指令或吞掉内容；输出和原话差太多时退回原话。 */
object PolishGuard {
    private val thinking = Regex("(?s)<think>.*?</think>")
    private val fillers = Regex("嗯|呃|啊|哦|那个|就是说|然后")
    private val repeats = Regex("(.{1,4}?)\\1+")
    private val corrections = Regex("不对|不是|改成|算了|说错")
    private val question = Regex("[？?]|几|多少|什么|怎么|吗")
    private val asks = Regex("[？?]|吗|呢")

    private fun content(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

    /** 很短的话不需要整理，还容易被小模型改坏。 */
    fun shouldPolish(raw: String) = content(raw).length >= 5

    fun strip(output: String) = output.replace(thinking, "").trim()

    /** [thorough] 用于较大的模型，允许更多改写。 */
    fun accept(raw: String, output: String, thorough: Boolean = false): String {
        val text = output.replace(thinking, "").trim()
        val result = content(text)
        if (result.isEmpty() || text.contains("<think>")) return raw

        // 问句变成了陈述句：模型在回答问题
        if (question.containsMatchIn(raw) && raw.trimEnd().endsWith("？") && !asks.containsMatchIn(text)) return raw

        // 新增的字过多：模型在自己创作
        val available = content(raw).groupingBy { it }.eachCount().toMutableMap()
        val added = result.count { c ->
            val left = available[c] ?: 0
            if (left > 0) available[c] = left - 1
            left == 0
        }
        if (added > result.length * (if (thorough) 0.3 else 0.2)) return raw

        // 丢掉的字过多：模型吞了内容。改口本来就会删掉较多文字
        val essential = content(raw.replace(fillers, "").replace(repeats, "$1"))
        val kept = result.replace(repeats, "$1")
        val minimum = when {
            corrections.containsMatchIn(raw) -> 0.35
            thorough -> 0.55
            else -> 0.8
        }
        if (kept.length < essential.length * minimum) return raw
        return text
    }
}
