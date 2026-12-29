package io.github.cornpiess.typeoff.download

import java.util.Locale
import io.github.cornpiess.typeoff.model.ModelFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class DownloadState(
    val running: Boolean = false,
    val done: Long = 0,
    val total: Long = 0,
    val error: String? = null,
)

/** 进程级下载任务，离开页面后继续；进程被杀后下次从断点续传。 */
object DownloadCenter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow(DownloadState())
    val state: StateFlow<DownloadState> = mutableState.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(requested: List<ModelFile>, root: File) {
        if (job?.isActive == true) return
        // 中文环境优先国内源，其他语言优先 Hugging Face
        val models = if (Locale.getDefault().language == "zh") {
            requested
        } else {
            requested.map { model -> model.copy(urls = model.urls.sortedBy { !it.startsWith("https://huggingface.co/") }) }
        }
        val total = models.sumOf { it.size }
        mutableState.value = DownloadState(running = true, total = total)
        job = scope.launch {
            try {
                root.mkdirs()
                val needed = models.sumOf { it.size - File(root, it.path).length() - File(root, it.path + ".part").length() }
                check(root.usableSpace > needed + 100_000_000) { "Not enough storage" }
                var finished = 0L
                var reported = 0L
                val downloader = ModelDownloader()
                for (model in models) {
                    downloader.download(model, root) { bytes ->
                        val done = finished + bytes
                        // 每 1MB 更新一次界面
                        if (done - reported >= 1_000_000 || bytes == model.size) {
                            reported = done
                            mutableState.value = DownloadState(true, done, total)
                        }
                    }
                    finished += model.size
                }
                mutableState.value = DownloadState(done = total, total = total)
            } catch (e: CancellationException) {
                mutableState.value = DownloadState()
                throw e
            } catch (e: Exception) {
                mutableState.value = DownloadState(error = e.message ?: "Network error")
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }
}
