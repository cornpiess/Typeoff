package io.github.cornpiess.typeoff.ai

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import io.github.cornpiess.typeoff.model.AsrModel
import java.io.File

/** [root] 是模型根目录。[language] 只对 SenseVoice 有效。 */
class SherpaAsrEngine(
    private val model: AsrModel,
    private val root: File,
    private val language: String = "auto",
) : AsrEngine {
    private var recognizer: OfflineRecognizer? = null

    override fun load() {
        if (recognizer != null) return
        // 原生库遇到缺失文件会直接终止进程，必须先检查
        check(model.files.all { File(root, it.path).length() == it.size }) { "Speech model is not downloaded" }
        recognizer = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                modelConfig = modelConfig(),
            ),
        )
    }

    private fun modelConfig(): OfflineModelConfig {
        val directory = File(root, model.directory)
        fun path(name: String) = File(directory, name).absolutePath
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
        return when (model) {
            AsrModel.SENSEVOICE -> OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = path("model.int8.onnx"),
                    language = language,
                    useInverseTextNormalization = true,
                ),
                tokens = path("tokens.txt"),
                numThreads = threads,
            )
            AsrModel.XASR -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = path("encoder.onnx"),
                    decoder = path("decoder.onnx"),
                    joiner = path("joiner.onnx"),
                ),
                tokens = path("tokens.txt"),
                numThreads = threads,
            )
            AsrModel.QWEN3 -> OfflineModelConfig(
                qwen3Asr = OfflineQwen3AsrModelConfig(
                    convFrontend = path("conv_frontend.onnx"),
                    encoder = path("encoder.onnx"),
                    decoder = path("decoder.onnx"),
                    tokenizer = path("tokenizer"),
                ),
                tokens = "",
                numThreads = threads,
            )
        }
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
            return recognition(result.text, result.tokens, result.timestamps, samples.size.toFloat() / sampleRate)
        } finally {
            stream.release()
        }
    }

    override fun release() {
        recognizer?.release()
        recognizer = null
    }
}
