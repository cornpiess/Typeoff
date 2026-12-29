package io.github.cornpiess.typeoff.ai

import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * 优先用 GPU，不行就退回 CPU。没有模型文件时原样返回识别结果。
 *
 * GPU 驱动出错时可能直接终止进程，无法捕获。所以加载前先在 [stateDir] 留下标记，
 * 试跑成功才删掉；下次看到标记还在，就知道这个模型在本机 GPU 上跑不了。
 */
class LiteRtPolishEngine(
    private val model: () -> File,
    private val cacheDir: File,
    private val stateDir: File,
) : PolishEngine {
    private var engine: Engine? = null
    private var loaded: String? = null
    private var onGpu = false

    private val gpuMarker get() = File(stateDir, "gpu-unusable")

    override suspend fun load() {
        val file = model()
        if (!file.exists()) {
            release()
            return
        }
        val stamp = "${file.path}:${file.lastModified()}"
        if (engine != null && loaded == stamp) return
        release()

        if (!gpuMarker.exists() || gpuMarker.readText() != stamp) {
            gpuMarker.writeText(stamp)
            try {
                val created = create(file, Backend.GPU())
                try {
                    generate(created, "你好", Prompts.CAREFUL_ZH) // 有些问题到第一次推理才暴露
                } catch (e: Exception) {
                    created.close()
                    throw e
                }
                gpuMarker.delete()
                engine = created
                onGpu = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "GPU unavailable, using CPU", e)
            }
        }
        if (engine == null) {
            engine = create(file, Backend.CPU())
            onGpu = false
        }
        loaded = stamp
        Log.i(TAG, "backend=${if (onGpu) "GPU" else "CPU"}")
    }

    override suspend fun polish(raw: String, request: PolishRequest): String {
        val current = engine ?: return raw
        // 提示词语言跟着内容走
        val chinese = raw.any { it in '\u4e00'..'\u9fff' }
        return try {
            when (request.preset) {
                Preset.LIGHT ->
                    PolishGuard.accept(raw, generate(current, raw, if (chinese) Prompts.CAREFUL_ZH else Prompts.CAREFUL_EN))
                Preset.MEDIUM -> PolishGuard.accept(
                    raw, generate(current, raw, if (chinese) Prompts.THOROUGH_ZH else Prompts.THOROUGH_EN), thorough = true,
                )
                // 用户可能要求翻译、改写，无法校验，只处理空输出
                Preset.CUSTOM -> if (request.prompt.isBlank()) {
                    raw
                } else {
                    val suffix = if (chinese) "\n只输出处理后的文字。" else "\nOutput only the resulting text."
                    PolishGuard.strip(generate(current, raw, Style(request.prompt + suffix))).ifBlank { raw }
                }
                // 是否采用由调用方按 PolishGuard.faithful 判断
                Preset.NOTE -> PolishGuard.strip(
                    generate(current, raw, if (chinese) Prompts.NOTE_ZH else Prompts.NOTE_EN),
                ).ifBlank { raw }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (onGpu) {
                // 下次改用 CPU
                loaded?.let(gpuMarker::writeText)
                release()
            }
            throw e
        }
    }

    override fun release() {
        engine?.close()
        engine = null
    }

    private fun create(file: File, backend: Backend): Engine {
        val created = Engine(
            EngineConfig(modelPath = file.absolutePath, backend = backend, cacheDir = cacheDir.absolutePath),
        )
        try {
            created.initialize()
        } catch (e: Exception) {
            // 未初始化成功时 close() 自己会抛异常，不能盖掉真正的错误
            runCatching { created.close() }
            throw e
        }
        return created
    }

    private suspend fun generate(target: Engine, input: String, style: Style): String {
        val output = StringBuilder()
        // 每次新建会话，避免上一段话影响下一段
        val config = ConversationConfig(
            systemInstruction = Contents.of(style.prompt),
            initialMessages = style.examples.flatMap { (said, result) -> listOf(Message.user(said), Message.model(result)) },
            samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.1, seed = 0),
            extraContext = mapOf("enable_thinking" to false),
        )
        target.createConversation(config).use { conversation ->
            conversation.sendMessageAsync(input).collect { output.append(it) }
        }
        return output.toString()
    }

    private companion object {
        const val TAG = "PolishEngine"
    }
}
