package io.github.cornpiess.hushtype.ai

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File

class SenseVoiceEngine(private val directory: File) : AsrEngine {
    private var recognizer: OfflineRecognizer? = null

    override fun load() {
        if (recognizer != null) return
        val model = File(directory, "model.int8.onnx")
        val tokens = File(directory, "tokens.txt")
        // 原生库遇到缺失文件会直接终止进程，必须先检查
        check(model.exists() && tokens.exists()) { "语音模型未下载" }
        recognizer = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = model.absolutePath,
                        language = "auto",
                        useInverseTextNormalization = true,
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4),
                ),
            ),
        )
    }

    override fun transcribe(samples: ShortArray, sampleRate: Int): String {
        val current = checkNotNull(recognizer)
        val stream = current.createStream()
        try {
            stream.acceptWaveform(FloatArray(samples.size) { samples[it] / 32768f }, sampleRate)
            current.decode(stream)
            return current.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    override fun release() {
        recognizer?.release()
        recognizer = null
    }
}
