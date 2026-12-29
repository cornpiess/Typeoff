package io.github.cornpiess.typeoff.english

import java.io.InputStream
import java.util.zip.GZIPInputStream

/** 英文词表：前缀补全和一处错误的自动纠正。 */
class WordList(entries: Sequence<Pair<String, Int>>) {
    private class Entry(val word: String, val frequency: Int)

    private val byKey = HashMap<String, Entry>(120_000).also { map ->
        for ((word, frequency) in entries) {
            val key = word.lowercase()
            if ((map[key]?.frequency ?: -1) < frequency) map[key] = Entry(word, frequency)
        }
    }
    private val keys = byKey.keys.toTypedArray().also { it.sort() }

    /** 最多三个建议：纠正结果在前，其后是按词频排列的补全。 */
    fun suggest(typed: String): List<String> {
        if (typed.isEmpty()) return emptyList()
        val prefix = typed.lowercase()
        var index = keys.binarySearch(prefix).let { if (it < 0) -it - 1 else it }
        val best = ArrayList<Entry>(4)
        while (index < keys.size && keys[index].startsWith(prefix)) {
            val entry = byKey.getValue(keys[index++])
            val at = best.indexOfFirst { it.frequency < entry.frequency }
            if (at >= 0) best.add(at, entry) else if (best.size < 3) best.add(entry)
            if (best.size > 3) best.removeAt(3)
        }
        return (listOfNotNull(correct(typed)) + best.map { matchCase(typed, it.word) }).distinct().take(3)
    }

    /** 不需要或没有把握纠正时返回 null。 */
    fun correct(typed: String): String? {
        if (typed == "i") return "I"
        // 词里带大写的多半是品牌名
        if (typed.length < 2 || typed.drop(1).any { it.isUpperCase() }) return null
        val word = typed.lowercase()
        if (word in byKey) return null
        var best: Entry? = null
        var bestScore = 0
        fun consider(candidate: String, bonus: Int) {
            val entry = byKey[candidate] ?: return
            if (entry.frequency >= MIN_CORRECTION && entry.frequency + bonus > bestScore) {
                best = entry
                bestScore = entry.frequency + bonus
            }
        }
        for (i in 0..word.length) {
            val head = word.substring(0, i)
            val tail = word.substring(i)
            // 漏打叠字母（helo）是最常见的错误之一，优先于邻键误触
            for (c in LETTERS) {
                val doubled = c == head.lastOrNull() || c == tail.firstOrNull()
                consider(head + c + tail, if (c == '\'') 60 else if (doubled) 50 else 10)
            }
            if (tail.isEmpty()) continue
            val rest = tail.substring(1)
            consider(head + rest, if (tail[0] == head.lastOrNull() || tail[0] == rest.firstOrNull()) 50 else 10)
            for (c in LETTERS) if (c != tail[0]) consider(head + c + rest, if (adjacent(tail[0], c)) 15 else 0)
            if (rest.isNotEmpty()) consider(head + rest[0] + tail[0] + rest.substring(1), 40)
        }
        return best?.let { matchCase(typed, it.word) }
    }

    private fun matchCase(typed: String, word: String) = when {
        typed.length > 1 && typed.all { !it.isLowerCase() } -> word.uppercase()
        typed.first().isUpperCase() -> word.replaceFirstChar { it.uppercaseChar() }
        else -> word
    }

    private fun adjacent(a: Char, b: Char): Boolean {
        for ((row, keys) in ROWS.withIndex()) {
            val x = keys.indexOf(a)
            if (x < 0) continue
            for ((other, line) in ROWS.withIndex()) {
                val y = line.indexOf(b)
                if (y >= 0) return kotlin.math.abs(row - other) <= 1 && kotlin.math.abs(x - y) <= 1
            }
        }
        return false
    }

    companion object {
        private const val LETTERS = "abcdefghijklmnopqrstuvwxyz'"
        private const val MIN_CORRECTION = 80
        private val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

        /** 读取 gzip 压缩的“词\t词频”文本。 */
        fun load(stream: InputStream): WordList = GZIPInputStream(stream).bufferedReader().useLines { lines ->
            WordList(lines.map { it.substringBefore('\t') to it.substringAfter('\t').toInt() })
        }
    }
}
