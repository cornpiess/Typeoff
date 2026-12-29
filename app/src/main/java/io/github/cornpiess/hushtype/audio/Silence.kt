package io.github.cornpiess.hushtype.audio

import kotlin.math.sqrt

/** 识别模型在静音上会凭空编出文字，所以整段都很安静时直接忽略。 */
fun isSilent(samples: ShortArray): Boolean {
    val frame = SAMPLE_RATE / 10
    return (0 until samples.size step frame).none { start ->
        val end = minOf(start + frame, samples.size)
        var sum = 0.0
        for (i in start until end) sum += samples[i].toDouble() * samples[i]
        sqrt(sum / (end - start)) >= SPEECH_RMS
    }
}

// 16 位采样的均方根；正常说话通常在 1000 以上，取保守值避免误杀轻声
private const val SPEECH_RMS = 100
