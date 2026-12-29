package io.github.voiceime.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/** 16 kHz 单声道 PCM，只在内存中分块传递，不落盘。回调运行在录音线程。 */
class Recorder(
    private val onChunk: (ShortArray) -> Unit,
    private val onDone: (cancelled: Boolean, error: String?) -> Unit,
) {
    @Volatile private var running = true
    @Volatile private var cancelled = false

    fun start() {
        Thread(::record, "recorder").start()
    }

    fun stop(cancelled: Boolean) {
        if (cancelled) this.cancelled = true
        running = false
    }

    @SuppressLint("MissingPermission") // 调用方已检查
    private fun record() {
        var audio: AudioRecord? = null
        var error: String? = null
        try {
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            audio = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, CHUNK * 4),
            )
            audio.startRecording()
            val buffer = ShortArray(CHUNK)
            var total = 0
            while (running && total < SAMPLE_RATE * MAX_SECONDS) {
                val read = audio.read(buffer, 0, buffer.size)
                check(read >= 0) { "录音读取失败 $read" }
                total += read
                onChunk(buffer.copyOf(read))
            }
        } catch (e: Exception) {
            error = "无法录音：${e.message}"
            cancelled = true
        } finally {
            audio?.release()
            onDone(cancelled, error)
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val MAX_SECONDS = 60
        private const val CHUNK = SAMPLE_RATE / 10
    }
}
