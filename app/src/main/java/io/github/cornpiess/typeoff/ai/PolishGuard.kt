package io.github.cornpiess.typeoff.ai

/**
 * 小模型可能回答问题、执行指令、吞内容或编内容；输出和原话差太多时退回原话。
 * 中文按字、英文按词比较。
 */
object PolishGuard {
    private val thinking = Regex("(?s)<think>.*?</think>")
    private val word = Regex("[a-z0-9']+|[^\\x00-\\x7f]")
    private val fillers = Regex("嗯|呃|啊|哦|那个|就是说|然后|\\b(um+|uh+|erm)\\b", RegexOption.IGNORE_CASE)
    private val repeats = Regex("(.{1,4}?)\\1+")
    private val corrections = Regex("不对|不是|改成|算了|说错|\\b(no,? sorry|i mean|actually|scratch that)\\b", RegexOption.IGNORE_CASE)
    private val question = Regex("[？?]|几|多少|什么|怎么|吗|\\b(what|how|why|when|where|who)\\b", RegexOption.IGNORE_CASE)
    private val asks = Regex("[？?]|吗|呢")

    private fun words(text: String) =
        word.findAll(text.lowercase()).map { it.value }.filter { it.any(Char::isLetterOrDigit) }.toList()

    private fun essential(text: String) = words(text.replace(fillers, "").replace(repeats, "$1"))

    private fun added(raw: List<String>, output: List<String>): Int {
        val available = raw.groupingBy { it }.eachCount().toMutableMap()
        return output.count { item ->
            val left = available[item] ?: 0
            if (left > 0) available[item] = left - 1
            left == 0
        }
    }

    /** 很短的话不需要整理，还容易被小模型改坏。 */
    fun shouldPolish(raw: String) = words(raw).size >= 4

    fun strip(output: String) = output.replace(thinking, "").trim()

    /** [thorough] 用于较大的模型，允许更多改写。 */
    fun accept(raw: String, output: String, thorough: Boolean = false): String {
        val text = strip(output)
        val result = words(text)
        if (result.isEmpty() || text.contains("<think>")) return raw
        // 问句变成了陈述句：模型在回答问题
        val asked = raw.trimEnd().let { it.endsWith("？") || it.endsWith("?") }
        if (asked && question.containsMatchIn(raw) && !asks.containsMatchIn(text)) return raw
        // 新增过多：模型在自己创作
        if (added(words(raw), result) > result.size * (if (thorough) 0.3 else 0.2)) return raw
        // 丢掉过多：模型吞了内容。改口本来就会删掉较多文字
        val minimum = when {
            corrections.containsMatchIn(raw) -> 0.35
            thorough -> 0.55
            else -> 0.8
        }
        if (essential(text).size < essential(raw).size * minimum) return raw
        return text
    }

    /** 结构化整理可以加小标题和换行，但不能编内容或大量丢内容。 */
    fun faithful(raw: String, output: String): Boolean {
        val source = words(raw)
        val result = words(strip(output))
        return result.isNotEmpty() &&
            added(source, result) <= maxOf(4, result.size / 6) &&
            result.size <= source.size * 1.3 + 6 &&
            result.size >= essential(raw).size * 0.6
    }
}
