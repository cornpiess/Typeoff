package io.github.cornpiess.hushtype.download

import io.github.cornpiess.hushtype.model.ModelFile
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
    fun start(models: List<ModelFile>, root: File) {
        if (job?.isActive == true) return
        val total = models.sumOf { it.size }
        mutableState.value = DownloadState(running = true, total = total)
        job = scope.launch {
            try {
                root.mkdirs()
                val needed = models.sumOf { it.size - File(root, it.path).length() - File(root, it.path + ".part").length() }
                check(root.usableSpace > needed + 100_000_000) { "存储空间不足" }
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
                mutableState.value = DownloadState(error = e.message ?: "下载失败")
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }
}
