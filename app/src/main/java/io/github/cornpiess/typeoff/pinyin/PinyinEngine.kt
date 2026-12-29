package io.github.cornpiess.typeoff.pinyin

import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.ln

/** [consumed] 是这个候选词用掉的输入字母数。 */
data class Candidate(val word: String, val consumed: Int)

/**
 * 轻量拼音引擎：按音节组织的词典树，支持全拼、简拼（声母）、末尾未打完的音节，
 * 并用词频做整句组合。词库来自 AOSP PinyinIME。
 */
class PinyinEngine(entries: Sequence<Triple<String, Int, String>>) {
    private class Word(val text: String, val frequency: Int)

    private class Node {
        val children = HashMap<Char, HashMap<String, Node>>()
        val words = ArrayList<Word>()
    }

    private class Match(val word: Word, val end: Int, val penalty: Int)

    private val root = Node()
    private var total = 1.0

    init {
        for ((text, frequency, pinyin) in entries) {
            var node = root
            for (syllable in pinyin.split(' ')) {
                node = node.children.getOrPut(syllable[0]) { HashMap() }.getOrPut(syllable) { Node() }
            }
            node.words.add(Word(text, frequency))
            total += frequency
        }
    }

    private fun matches(input: String, start: Int): List<Match> {
        val found = ArrayList<Match>()
        fun visit(node: Node, position: Int, penalty: Int) {
            var at = position
            if (at < input.length && input[at] == '\'' && node !== root) at++
            if (at >= input.length) return
            val children = node.children[input[at]] ?: return
            for ((syllable, child) in children) {
                val full = input.startsWith(syllable, at)
                val rest = input.length - at
                // 末尾还没打完的音节
                val partial = !full && rest < syllable.length && syllable.startsWith(input.substring(at))
                if (full) step(child, at + syllable.length, penalty, found, ::visit)
                if (partial) step(child, input.length, penalty + 1, found, ::visit)
                // 简拼：只打声母
                if (!full && !partial) {
                    val double = syllable.length > 1 && syllable[1] == 'h' && at + 1 < input.length && input[at + 1] == 'h'
                    step(child, at + if (double) 2 else 1, penalty + 2, found, ::visit)
                }
            }
        }
        visit(root, start, 0)
        return found
    }

    private fun step(node: Node, end: Int, penalty: Int, found: MutableList<Match>, visit: (Node, Int, Int) -> Unit) {
        node.words.forEach { found.add(Match(it, end, penalty)) }
        visit(node, end, penalty)
    }

    /** 整句：用完整音节（末尾可以没打完）的词拼出全部输入，取词频乘积最大的一种。 */
    private fun sentence(input: String): String? {
        val best = DoubleArray(input.length + 1) { Double.NEGATIVE_INFINITY }
        val text = arrayOfNulls<String>(input.length + 1)
        best[0] = 0.0
        text[0] = ""
        for (start in input.indices) {
            val prefix = text[start] ?: continue
            for (match in matches(input, start)) {
                if (match.penalty > 1) continue
                // 每多用一个词扣分，让长词优先
                val score = best[start] + ln(match.word.frequency / total) - 3 - match.penalty * 4
                if (score > best[match.end]) {
                    best[match.end] = score
                    text[match.end] = prefix + match.word.text
                }
            }
        }
        return text[input.length]
    }

    fun candidates(input: String, limit: Int = 60): List<Candidate> {
        if (input.isEmpty()) return emptyList()
        val all = matches(input, 0).sortedWith(
            compareByDescending<Match> { it.end }.thenBy { it.penalty }.thenByDescending { it.word.frequency },
        )
        val result = LinkedHashMap<String, Candidate>()
        // 没有一个词正好是全部输入时，先给整句
        if (all.none { it.end == input.length && it.penalty == 0 }) {
            sentence(input)?.let { result[it] = Candidate(it, input.length) }
        }
        // 覆盖全部输入的放前面，然后是能当开头的常用词和单字
        for (match in all) {
            if (result.size >= limit) break
            if (match.end == input.length || match.penalty == 0) {
                result.getOrPut(match.word.text) { Candidate(match.word.text, match.end) }
            }
        }
        for (match in all) {
            if (result.size >= limit) break
            result.getOrPut(match.word.text) { Candidate(match.word.text, match.end) }
        }
        return result.values.toList()
    }

    companion object {
        /** 读取 gzip 压缩的“词\t词频\t拼音”文本。 */
        fun load(stream: InputStream): PinyinEngine = GZIPInputStream(stream).bufferedReader().useLines { lines ->
            PinyinEngine(
                lines.map {
                    val (word, frequency, pinyin) = it.split('\t')
                    Triple(word, frequency.toInt(), pinyin)
                },
            )
        }
    }
}
