package io.github.cornpiess.typeoff.ai

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File

/** [language] 为 "auto" 时自动判断语种；短而嘈杂的中文片段会被误判成日语、韩语。 */
class SenseVoiceEngine(private val directory: File, private val language: String = "auto") : AsrEngine {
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
                        language = language,
                        useInverseTextNormalization = true,
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4),
                ),
            ),
        )
    }

    override fun transcribe(samples: ShortArray, sampleRate: Int) =
        recognize(samples, sampleRate).tokens.joinToString("").trim()

    override fun recognize(samples: ShortArray, sampleRate: Int): Recognition {
        val current = checkNotNull(recognizer)
        val stream = current.createStream()
        try {
            stream.acceptWaveform(FloatArray(samples.size) { samples[it] / 32768f }, sampleRate)
            current.decode(stream)
            val result = current.getResult(stream)
            return Recognition(result.tokens.map { it.replace('▁', ' ') }, result.timestamps.toList())
        } finally {
            stream.release()
        }
    }

    override fun release() {
        recognizer?.release()
        recognizer = null
    }
}
