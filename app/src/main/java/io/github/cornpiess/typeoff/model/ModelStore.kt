package io.github.cornpiess.typeoff.model

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException

/** 整理用的模型：默认 0.8B、增强 2B 或用户导入的文件。 */
enum class LlmChoice { DEFAULT, ENHANCED, CUSTOM }

/**
 * 模型文件和“选了哪个模型”。选择写成小文件而不是 SharedPreferences，
 * 因为 :ai 进程要马上读到界面进程的改动。
 */
object ModelStore {
    fun root(context: Context) = File(context.filesDir, "models")

    fun file(context: Context, model: ModelFile) = File(root(context), model.path)

    fun isReady(context: Context, model: ModelFile) = file(context, model).length() == model.size

    fun isReady(context: Context, model: AsrModel) = model.files.all { isReady(context, it) }

    private fun choice(context: Context, name: String) =
        File(context.filesDir, name).takeIf { it.exists() }?.readText()?.trim()

    fun selectedAsr(context: Context): AsrModel =
        AsrModel.entries.firstOrNull { it.name == choice(context, ASR_CHOICE) } ?: AsrModel.SENSEVOICE

    fun selectAsr(context: Context, model: AsrModel) = File(context.filesDir, ASR_CHOICE).writeText(model.name)

    /** 当前选中的识别模型已经下载好。 */
    fun isAsrReady(context: Context) = isReady(context, selectedAsr(context))

    fun deleteAsr(context: Context, model: AsrModel) {
        File(root(context), model.directory).deleteRecursively()
    }

    fun llmFile(context: Context, choice: LlmChoice) = when (choice) {
        LlmChoice.DEFAULT -> file(context, ModelCatalog.polish)
        LlmChoice.ENHANCED -> file(context, ModelCatalog.enhanced)
        LlmChoice.CUSTOM -> File(root(context), "polish-custom.litertlm")
    }

    /** 选中的模型不存在时退回默认模型（默认模型也可能还没下载）。 */
    fun selectedLlm(context: Context): LlmChoice {
        val wanted = LlmChoice.entries.firstOrNull { it.name == choice(context, LLM_CHOICE) } ?: LlmChoice.DEFAULT
        return if (llmFile(context, wanted).exists()) wanted else LlmChoice.DEFAULT
    }

    fun selectLlm(context: Context, choice: LlmChoice) = File(context.filesDir, LLM_CHOICE).writeText(choice.name)

    fun activePolish(context: Context) = llmFile(context, selectedLlm(context))

    /** 先写临时文件再改名，避免中断后留下半个模型。耗时操作，不要在主线程调用。 */
    fun importPolishModel(context: Context, source: Uri) {
        val target = llmFile(context, LlmChoice.CUSTOM)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "import.tmp")
        try {
            val input = context.contentResolver.openInputStream(source) ?: throw IOException("Cannot read the file")
            input.use { from -> temp.outputStream().use { from.copyTo(it) } }
            if (!temp.renameTo(target)) throw IOException("Cannot save the model")
        } finally {
            temp.delete()
        }
    }

    private const val ASR_CHOICE = "asr-model"
    private const val LLM_CHOICE = "llm-model"
}
