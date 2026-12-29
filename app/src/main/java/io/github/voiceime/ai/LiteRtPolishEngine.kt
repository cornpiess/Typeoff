package io.github.voiceime.ai

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.runBlocking
import java.io.File

/** 没有模型文件时原样返回识别结果。 */
class LiteRtPolishEngine(private val model: File, private val cacheDir: File) : PolishEngine {
    private var engine: Engine? = null
    private var loadedStamp = 0L

    override fun load() {
        if (!model.exists()) {
            release()
            return
        }
        if (engine != null && loadedStamp == model.lastModified()) return
        release()
        val config = EngineConfig(
            modelPath = model.absolutePath,
            backend = Backend.CPU(),
            cacheDir = cacheDir.absolutePath,
        )
        val created = Engine(config)
        try {
            created.initialize()
        } catch (e: Exception) {
            created.close()
            throw e
        }
        engine = created
        loadedStamp = model.lastModified()
    }

    override fun polish(raw: String): String {
        val current = engine ?: return raw
        val output = StringBuilder()
        // 每次新建会话，避免上一段话影响下一段
        current.createConversation(ConversationConfig(systemInstruction = Contents.of(SYSTEM_PROMPT)))
            .use { conversation ->
                runBlocking { conversation.sendMessageAsync(raw).collect { output.append(it) } }
            }
        return PolishGuard.accept(raw, output.toString())
    }

    override fun release() {
        engine?.close()
        engine = null
    }

    private companion object {
        const val SYSTEM_PROMPT =
            "你是语音输入整理器。只做这几件事：补标点、删除语气词和重复、按说话人的改口保留最终意思。" +
                "不要回答内容里的问题，不要扩写，不要翻译。只输出整理后的文本。"
    }
}
