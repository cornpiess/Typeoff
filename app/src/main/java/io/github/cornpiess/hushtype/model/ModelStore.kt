package io.github.cornpiess.hushtype.model

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException

object ModelStore {
    fun root(context: Context) = File(context.filesDir, "models")

    fun file(context: Context, model: ModelFile) = File(root(context), model.path)

    fun isReady(context: Context, model: ModelFile) = file(context, model).length() == model.size

    fun isAsrReady(context: Context) = ModelCatalog.asr.all { isReady(context, it) }

    fun customPolish(context: Context) = File(root(context), "polish-custom.litertlm")

    /** 依次选用户导入的、增强的、默认的整理模型（默认模型可能还不存在）。 */
    fun activePolish(context: Context) = when {
        customPolish(context).exists() -> customPolish(context)
        isReady(context, ModelCatalog.enhanced) -> file(context, ModelCatalog.enhanced)
        else -> file(context, ModelCatalog.polish)
    }

    /** 先写临时文件再改名，避免中断后留下半个模型。耗时操作，不要在主线程调用。 */
    fun importPolishModel(context: Context, source: Uri) {
        val target = customPolish(context)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "import.tmp")
        try {
            val input = context.contentResolver.openInputStream(source) ?: throw IOException("无法读取文件")
            input.use { from -> temp.outputStream().use { from.copyTo(it) } }
            if (!temp.renameTo(target)) throw IOException("无法保存模型")
        } finally {
            temp.delete()
        }
    }

    fun deleteAll(context: Context) {
        root(context).deleteRecursively()
    }
}
