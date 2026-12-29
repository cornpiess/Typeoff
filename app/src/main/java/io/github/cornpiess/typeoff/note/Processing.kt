package io.github.cornpiess.typeoff.note

import io.github.cornpiess.typeoff.ai.Recognition
import io.github.cornpiess.typeoff.ai.SpeakerSegment
import io.github.cornpiess.typeoff.audio.SAMPLE_RATE
import kotlin.math.sqrt

class Utterance(val startMs: Long, val samples: ShortArray) {
    val endMs get() = startMs + samples.size * 1000L / SAMPLE_RATE
}

/**
 * 把连续录音切成几秒一段。段与段首尾相接，任何声音都不丢弃；
 * 优先在停顿处切，一直没停顿时在最安静的位置切。
 * 实测 SenseVoice 在嘈杂环境下段越长漏得越多，所以上限是 8 秒。
 */
class Segmenter(private val minChunks: Int = 30, private val maxChunks: Int = 80, private val pauseChunks: Int = 4) {
    private val chunks = ArrayList<ShortArray>()
    private val levels = ArrayList<Float>()
    private var position = 0L

    /** 输入约 100ms 的一块；切出一段时返回它。 */
    fun add(chunk: ShortArray): Utterance? {
        chunks.add(chunk)
        levels.add(level(chunk))
        if (chunks.size >= minChunks) {
            val quiet = (levels.maxOrNull() ?: 0f) * 0.15f
            if (levels.takeLast(pauseChunks).all { it <= quiet }) return cut(chunks.size - pauseChunks / 2)
        }
        if (chunks.size < maxChunks) return null
        var at = minChunks
        for (i in minChunks until chunks.size) if (levels[i] < levels[at]) at = i
        return cut(at + 1)
    }

    /** 还没切出来的部分，用于实时显示。 */
    fun pending(): Utterance? = if (chunks.isEmpty()) null else Utterance(position * 1000 / SAMPLE_RATE, join(chunks.size))

    fun flush(): Utterance? = if (chunks.isEmpty()) null else cut(chunks.size)

    private fun cut(count: Int): Utterance {
        val utterance = Utterance(position * 1000 / SAMPLE_RATE, join(count))
        position += utterance.samples.size
        chunks.subList(0, count).clear()
        levels.subList(0, count).clear()
        return utterance
    }

    private fun join(count: Int): ShortArray {
        val samples = ShortArray(chunks.take(count).sumOf { it.size })
        var offset = 0
        for (i in 0 until count) {
            chunks[i].copyInto(samples, offset)
            offset += chunks[i].size
        }
        return samples
    }

    private fun level(chunk: ShortArray): Float {
        var sum = 0.0
        for (s in chunk) sum += s.toDouble() * s
        return sqrt(sum / chunk.size.coerceAtLeast(1)).toFloat()
    }
}

private const val BREAKS = "。！？；，、.!?;,"

/** 按标点把识别结果分成带时间的小句；说话人按小句归属，避免把一个词劈开。 */
fun clauses(recognition: Recognition, startMs: Long, endMs: Long): List<Clause> {
    val result = ArrayList<Clause>()
    val text = StringBuilder()
    var from = startMs
    fun time(index: Int) = recognition.times.getOrNull(index)?.let { startMs + (it * 1000).toLong() } ?: startMs
    recognition.tokens.forEachIndexed { index, token ->
        if (text.isEmpty()) from = time(index)
        text.append(token)
        if (token.lastOrNull()?.let { it in BREAKS } == true) {
            result.add(Clause(from, time(index), text.toString()))
            text.clear()
        }
    }
    if (text.isNotBlank()) result.add(Clause(from, maxOf(from, time(recognition.tokens.lastIndex)), text.toString()))
    // 只有标点的识别结果是噪声
    return result.filter { clause -> clause.text.any { it.isLetterOrDigit() } }.map { it.copy(endMs = minOf(it.endMs + 200, endMs)) }
}

/** 把整段说话人分析的结果套到已有文字上，不重新识别，所以不会丢字。 */
fun attribute(clauses: List<Clause>, segments: List<SpeakerSegment>): List<Turn> {
    if (segments.isEmpty()) return emptyList()
    val turns = clauses.map { clause ->
        fun overlap(s: SpeakerSegment) = minOf(clause.endMs, s.endMs) - maxOf(clause.startMs, s.startMs)
        // 有重叠时取重叠总量最大的说话人，否则取时间上最近的
        val totals = segments.filter { overlap(it) > 0 }.groupBy { it.speaker }
            .mapValues { entry -> entry.value.sumOf { overlap(it) } }
        val speaker = totals.maxByOrNull { it.value }?.key ?: segments.maxBy { overlap(it) }.speaker
        Turn(speaker, clause.startMs, clause.endMs, clause.text)
    }
    return mergeTurns(turns)
}

/** 录音过程中的临时说话人归类；结束后会用整段分析结果替换。 */
class SpeakerClusters(private val threshold: Float = 0.55f) {
    private val centers = ArrayList<FloatArray>()

    fun assign(embedding: FloatArray): Int {
        val vector = normalized(embedding)
        var best = -1
        var score = threshold
        centers.forEachIndexed { index, center ->
            val unit = normalized(center)
            var similarity = 0f
            for (i in vector.indices) similarity += vector[i] * unit[i]
            if (similarity >= score) {
                best = index
                score = similarity
            }
        }
        if (best < 0) {
            centers.add(vector)
            return centers.lastIndex
        }
        for (i in vector.indices) centers[best][i] += vector[i]
        return best
    }

    private fun normalized(v: FloatArray): FloatArray {
        var sum = 0f
        for (x in v) sum += x * x
        val length = sqrt(sum).coerceAtLeast(1e-6f)
        return FloatArray(v.size) { v[it] / length }
    }
}

/** 相邻的同一说话人合并成一段，过长时另起一段方便阅读。 */
fun mergeTurns(turns: List<Turn>, maxGapMs: Long = 2000, maxLength: Int = 200): List<Turn> =
    turns.fold(ArrayList()) { merged, turn ->
        val last = merged.lastOrNull()
        if (last != null && last.speaker == turn.speaker && turn.startMs - last.endMs <= maxGapMs &&
            last.text.length < maxLength
        ) {
            merged[merged.lastIndex] = last.copy(endMs = turn.endMs, text = last.text + turn.text)
        } else {
            merged.add(turn)
        }
        merged
    }
