package io.github.cornpiess.typeoff

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.cornpiess.typeoff.ai.LiteRtPolishEngine
import io.github.cornpiess.typeoff.ai.PolishRequest
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.ai.SenseVoiceEngine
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
        (ModelCatalog.asr + ModelCatalog.polish).forEach { downloader.download(it, root) {} }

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

        val polish = LiteRtPolishEngine({ ModelStore.activePolish(context) }, context.cacheDir, context.filesDir)
        polish.load()
        val result = polish.polish("嗯那个我们明天三点开会吧啊不对是四点开会", PolishRequest(Preset.LIGHT))
        Log.i("EngineTest", "Polish: $result")
        val custom = polish.polish("今天天气很好。", PolishRequest(Preset.CUSTOM, "把用户的话翻译成英文。"))
        Log.i("EngineTest", "Custom: $custom")
        polish.release()
        assertTrue(result, result.contains("四点"))
    }
}
