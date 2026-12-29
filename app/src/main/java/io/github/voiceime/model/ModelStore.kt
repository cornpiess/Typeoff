package io.github.voiceime.model

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException

object ModelStore {
    fun polishModel(context: Context) = File(context.filesDir, "models/polish.litertlm")

    /** 先写临时文件再改名，避免中断后留下半个模型。耗时操作，不要在主线程调用。 */
    fun importPolishModel(context: Context, source: Uri) {
        val target = polishModel(context)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "polish.tmp")
        try {
            val input = context.contentResolver.openInputStream(source) ?: throw IOException("无法读取文件")
            input.use { from -> temp.outputStream().use { from.copyTo(it) } }
            if (!temp.renameTo(target)) throw IOException("无法保存模型")
        } finally {
            temp.delete()
        }
    }
}
