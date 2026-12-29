package io.github.cornpiess.hushtype.audio

import kotlinx.coroutines.flow.Flow

const val SAMPLE_RATE = 16_000

fun interface Recorder {
    /** 16 kHz 单声道 PCM 分块；[shouldStop] 返回 true 或达到时长上限后结束。 */
    fun record(shouldStop: () -> Boolean): Flow<ShortArray>
}
