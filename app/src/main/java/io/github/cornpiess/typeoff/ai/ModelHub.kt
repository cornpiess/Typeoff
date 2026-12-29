package io.github.cornpiess.typeoff.ai

import android.content.Context
import io.github.cornpiess.typeoff.model.ModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** :ai 进程里输入法和录音笔记共用一份模型，避免重复占内存。 */
class ModelHub private constructor(context: Context) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val asrDispatcher = Dispatchers.Default.limitedParallelism(1)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val llmDispatcher = Dispatchers.Default.limitedParallelism(1)

    // 识别和整理分开排队，加载大模型时不耽误识别
    private val asrLock = Mutex()
    private val llmLock = Mutex()

    private val asr = SenseVoiceEngine(File(ModelStore.root(context), "asr"))
    // 录音笔记固定按中文识别（夹杂的英文仍能识别）；只在用到时才占内存
    private val noteAsr = SenseVoiceEngine(File(ModelStore.root(context), "asr"), language = "zh")
    private val llm = LiteRtPolishEngine({ ModelStore.activePolish(context) }, context.cacheDir, context.filesDir)

    suspend fun <T> recognize(block: (AsrEngine) -> T): T = asrLock.withLock {
        withContext(asrDispatcher) {
            asr.load()
            block(asr)
        }
    }

    suspend fun <T> generate(block: suspend (PolishEngine) -> T): T = llmLock.withLock {
        withContext(llmDispatcher) {
            llm.load()
            block(llm)
        }
    }

    suspend fun <T> recognizeNote(block: (AsrEngine) -> T): T = asrLock.withLock {
        withContext(asrDispatcher) {
            // 录音时不需要输入法的那一份
            asr.release()
            noteAsr.load()
            block(noteAsr)
        }
    }

    suspend fun release() {
        asrLock.withLock {
            withContext(asrDispatcher) {
                asr.release()
                noteAsr.release()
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
