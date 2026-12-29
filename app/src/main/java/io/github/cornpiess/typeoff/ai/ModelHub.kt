package io.github.cornpiess.typeoff.ai

import android.content.Context
import io.github.cornpiess.typeoff.model.ModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/** :ai 进程里输入法和笔记共用一份模型，避免重复占内存。 */
class ModelHub private constructor(private val context: Context) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val asrDispatcher = Dispatchers.Default.limitedParallelism(1)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val llmDispatcher = Dispatchers.Default.limitedParallelism(1)

    // 识别和整理分开排队，加载大模型时不耽误识别
    private val asrLock = Mutex()
    private val llmLock = Mutex()

    private var asr: SherpaAsrEngine? = null
    private var asrKey = ""
    private val llm = LiteRtPolishEngine({ ModelStore.activePolish(context) }, context.cacheDir, context.filesDir)

    /** 用户换了模型或语种时，释放旧的再加载新的。 */
    private fun engine(language: String): SherpaAsrEngine {
        val model = ModelStore.selectedAsr(context)
        val key = "${model.name}/$language"
        asr?.takeIf { asrKey == key }?.let { return it }
        asr?.release()
        asrKey = key
        return SherpaAsrEngine(model, ModelStore.root(context), language).also { asr = it }
    }

    private suspend fun <T> withAsr(language: String, block: (AsrEngine) -> T): T = asrLock.withLock {
        withContext(asrDispatcher) {
            val current = engine(language)
            current.load()
            block(current)
        }
    }

    suspend fun <T> recognize(block: (AsrEngine) -> T): T = withAsr("auto", block)

    /** 录音笔记的片段短而嘈杂，中文界面下固定按中文识别，避免被误判成其他语种。 */
    suspend fun <T> recognizeNote(block: (AsrEngine) -> T): T =
        withAsr(if (Locale.getDefault().language == "zh") "zh" else "auto", block)

    suspend fun <T> generate(block: suspend (PolishEngine) -> T): T = llmLock.withLock {
        withContext(llmDispatcher) {
            llm.load()
            block(llm)
        }
    }

    suspend fun release() {
        asrLock.withLock {
            withContext(asrDispatcher) {
                asr?.release()
                asr = null
            }
        }
        llmLock.withLock { withContext(llmDispatcher) { llm.release() } }
    }

    companion object {
        @Volatile private var instance: ModelHub? = null

        fun get(context: Context): ModelHub = instance ?: synchronized(this) {
            instance ?: ModelHub(context.applicationContext).also { instance = it }
        }
    }
}
