package io.github.cornpiess.typeoff

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.cornpiess.typeoff.ai.LiteRtPolishEngine
import io.github.cornpiess.typeoff.ai.PolishRequest
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.ai.SenseVoiceEngine
import io.github.cornpiess.typeoff.ai.SpeakerEngine
import io.github.cornpiess.typeoff.download.ModelDownloader
import io.github.cornpiess.typeoff.model.ModelCatalog
import io.github.cornpiess.typeoff.model.ModelStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 在模拟器上真正下载模型并跑一遍识别和整理。 */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun downloadsModelsAndRunsBothEngines() = runBlocking {
        val root = ModelStore.root(context)
        val downloader = ModelDownloader()
        (ModelCatalog.asr + ModelCatalog.speaker + ModelCatalog.polish).forEach { downloader.download(it, root) {} }

        // 模型仓库自带的测试录音
        val audio = File(context.cacheDir, "zh.wav")
        URL(
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/test_wavs/zh.wav",
        ).openStream().use { input -> audio.outputStream().use { input.copyTo(it) } }
        val bytes = audio.readBytes()
        val pcm = ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = ShortArray(pcm.remaining()).also { pcm.get(it) }

        val asr = SenseVoiceEngine(File(root, "asr"))
        asr.load()
        val recognized = asr.transcribe(samples, 16_000)
        asr.release()
        Log.i("EngineTest", "ASR: $recognized")
        assertTrue(recognized, recognized.contains("开"))

        // 四人中文对话样例，检查声纹区分
        val meeting = File(context.cacheDir, "four.wav")
        URL("https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/0-four-speakers-zh.wav")
            .openStream().use { input -> meeting.outputStream().use { input.copyTo(it) } }
        val meetingBytes = meeting.readBytes()
        val meetingPcm = ByteBuffer.wrap(meetingBytes, 44, meetingBytes.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val meetingSamples = ShortArray(meetingPcm.remaining()).also { meetingPcm.get(it) }
        val speakers = SpeakerEngine(File(root, "speaker"))
        val segments = speakers.diarize(meetingSamples)
        val count = segments.map { it.speaker }.distinct().size
        Log.i("EngineTest", "Speakers: $count in ${segments.size} segments")
        assertTrue("speakers=$count", count in 3..5)
        assertTrue(speakers.embed(meetingSamples.copyOfRange(16_000, 64_000)) != null)
        speakers.release()

        val polish = LiteRtPolishEngine({ ModelStore.activePolish(context) }, context.cacheDir, context.filesDir)
        polish.load()
        val result = polish.polish("嗯那个我们明天三点开会吧啊不对是四点开会", PolishRequest(Preset.LIGHT))
        Log.i("EngineTest", "Polish: $result")
        val custom = polish.polish("今天天气很好。", PolishRequest(Preset.CUSTOM, "把用户的话翻译成英文。"))
        Log.i("EngineTest", "Custom: $custom")
        val summary = polish.polish(
            "说话人 A：下周的发布会定在周四下午。说话人 B：好的，我负责准备演示，小王订会议室。说话人 A：预算控制在五万以内。",
            PolishRequest(Preset.CUSTOM, "你是会议记录员。用一到两句话概括下面这段谈话的要点，只写谈话里出现过的内容。"),
        )
        Log.i("EngineTest", "Summary: $summary")
        polish.release()
        assertTrue(result, result.contains("四点"))
    }
}
