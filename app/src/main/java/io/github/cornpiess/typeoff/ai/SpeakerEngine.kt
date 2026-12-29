package io.github.cornpiess.typeoff.ai

import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.File

class SpeakerSegment(val startMs: Long, val endMs: Long, val speaker: Int)

/** 声纹特征（录音中）和整段说话人分析（录音后）。 */
class SpeakerEngine(directory: File) {
    private val segmentation = File(directory, "segmentation.int8.onnx")
    private val embedding = File(directory, "embedding.onnx")
    private var extractor: SpeakerEmbeddingExtractor? = null

    val isReady get() = segmentation.exists() && embedding.exists()

    private fun embeddingConfig() = SpeakerEmbeddingExtractorConfig(model = embedding.absolutePath, numThreads = 2)

    fun embed(samples: ShortArray): FloatArray? {
        if (!isReady) return null
        val current = extractor ?: SpeakerEmbeddingExtractor(config = embeddingConfig()).also { extractor = it }
        val stream = current.createStream()
        try {
            stream.acceptWaveform(toFloat(samples), 16_000)
            stream.inputFinished()
            return if (current.isReady(stream)) current.compute(stream) else null
        } finally {
            stream.release()
        }
    }

    /** [count] 为 0 时自动估计人数。 */
    fun diarize(samples: ShortArray, count: Int = 0): List<SpeakerSegment> {
        check(isReady) { "Voiceprint model is not downloaded" }
        val diarization = OfflineSpeakerDiarization(
            config = OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = segmentation.absolutePath),
                    numThreads = 4,
                ),
                embedding = embeddingConfig(),
                // 人数未知时按相似度阈值聚类
                clustering = FastClusteringConfig(numClusters = if (count > 0) count else -1, threshold = 0.5f),
                minDurationOn = 0.3f,
                minDurationOff = 0.5f,
            ),
        )
        try {
            val found = diarization.process(toFloat(samples)).sortedBy { it.start }
            // 按出场顺序重新编号
            val order = found.map { it.speaker }.distinct()
            return found.map {
                SpeakerSegment((it.start * 1000).toLong(), (it.end * 1000).toLong(), order.indexOf(it.speaker))
            }
        } finally {
            diarization.release()
        }
    }

    fun release() {
        extractor?.release()
        extractor = null
    }

    private fun toFloat(samples: ShortArray) = FloatArray(samples.size) { samples[it] / 32768f }
}
