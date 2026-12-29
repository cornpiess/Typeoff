package io.github.cornpiess.typeoff.note

import io.github.cornpiess.typeoff.audio.SAMPLE_RATE
import io.github.cornpiess.typeoff.audio.isSilent
import kotlin.math.sqrt

class Utterance(val startMs: Long, val samples: ShortArray) {
    val endMs get() = startMs + samples.size * 1000L / SAMPLE_RATE
}

/** 按停顿把连续录音切成一句一句。 */
class Segmenter(private val pauseChunks: Int = 6, private val maxChunks: Int = 120) {
    private val speech = ArrayList<ShortArray>()
    private var position = 0L
    private var start = 0L
    private var quiet = 0

    /** 输入约 100ms 的一块；一句话结束时返回它。 */
    fun add(chunk: ShortArray): Utterance? {
        val at = position
        position += chunk.size
        val silent = isSilent(chunk)
        if (speech.isEmpty()) {
            if (silent) return null
            start = at
        }
        speech.add(chunk)
        quiet = if (silent) quiet + 1 else 0
        return if (quiet >= pauseChunks || speech.size >= maxChunks) flush() else null
    }

    fun flush(): Utterance? {
        if (speech.isEmpty()) return null
        val samples = ShortArray(speech.sumOf { it.size })
        var offset = 0
        speech.forEach { it.copyInto(samples, offset); offset += it.size }
        speech.clear()
        quiet = 0
        return Utterance(start * 1000 / SAMPLE_RATE, samples)
    }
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

/** 相邻的同一说话人合并成一段。 */
fun mergeTurns(turns: List<Turn>, maxGapMs: Long = 2000): List<Turn> = turns.fold(ArrayList()) { merged, turn ->
    val last = merged.lastOrNull()
    if (last != null && last.speaker == turn.speaker && turn.startMs - last.endMs <= maxGapMs) {
        merged[merged.lastIndex] = last.copy(endMs = turn.endMs, text = last.text + turn.text)
    } else {
        merged.add(turn)
    }
    merged
}

/** 按行切成不超过 [limit] 字的块，适应小模型的上下文长度。 */
fun chunkText(text: String, limit: Int = 400): List<String> {
    val chunks = ArrayList<String>()
    val current = StringBuilder()
    for (line in text.lines().flatMap { it.chunked(limit) }) {
        if (current.isNotEmpty() && current.length + line.length + 1 > limit) {
            chunks.add(current.toString())
            current.clear()
        }
        if (current.isNotEmpty()) current.append('\n')
        current.append(line)
    }
    if (current.isNotEmpty()) chunks.add(current.toString())
    return chunks
}
