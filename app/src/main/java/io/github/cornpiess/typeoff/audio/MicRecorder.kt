package io.github.cornpiess.typeoff.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** 音频只在内存中分块传递，不落盘。 */
class MicRecorder(
    private val maxSeconds: Int = 60,
    private val source: Int = MediaRecorder.AudioSource.VOICE_RECOGNITION,
) : Recorder {
    @SuppressLint("MissingPermission") // 调用方已检查
    override fun record(shouldStop: () -> Boolean) = flow {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val audio = AudioRecord(
            source, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, CHUNK * 4),
        )
        try {
            audio.startRecording()
            val buffer = ShortArray(CHUNK)
            var total = 0
            while (!shouldStop() && total < SAMPLE_RATE * maxSeconds) {
                val read = audio.read(buffer, 0, buffer.size)
                check(read >= 0) { "Microphone read failed: $read" }
                total += read
                emit(buffer.copyOf(read))
            }
        } finally {
            audio.release()
        }
    }.flowOn(Dispatchers.IO)

    private companion object {
        const val CHUNK = SAMPLE_RATE / 10
    }
}
