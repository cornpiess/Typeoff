package io.github.cornpiess.typeoff.download

import io.github.cornpiess.typeoff.model.ModelFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class Response(val code: Int, val body: InputStream)

fun interface Fetcher {
    fun open(url: String, offset: Long): Response
}

/** 本应用唯一访问网络的地方。 */
val HttpFetcher = Fetcher { url, offset ->
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 30_000
    connection.setRequestProperty("Accept-Encoding", "identity")
    if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
    val code = connection.responseCode
    if (code != 200 && code != 206) {
        connection.disconnect()
        throw IOException("HTTP $code")
    }
    Response(code, connection.inputStream)
}

/** 支持断点续传和多镜像；校验通过后才改成正式文件名。 */
class ModelDownloader(private val fetcher: Fetcher = HttpFetcher) {

    suspend fun download(model: ModelFile, root: File, onProgress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val target = File(root, model.path)
        if (target.length() == model.size) {
            onProgress(model.size)
            return@withContext
        }
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        var failure: IOException? = null
        for (url in model.urls) {
            try {
                if (part.length() > model.size) part.delete()
                if (part.length() < model.size) {
                    val offset = part.length()
                    val response = fetcher.open(url, offset)
                    // 服务器忽略 Range 时返回 200，需要从头写
                    val append = response.code == 206
                    var done = if (append) offset else 0L
                    response.body.use { input ->
                        FileOutputStream(part, append).use { output ->
                            val buffer = ByteArray(1 shl 16)
                            while (true) {
                                ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                done += read
                                onProgress(done)
                            }
                        }
                    }
                }
                if (part.length() != model.size) throw IOException("Incomplete download")
                if (sha256(part) != model.sha256) {
                    part.delete()
                    throw IOException("Checksum mismatch")
                }
                if (!part.renameTo(target)) throw IOException("Cannot save the file")
                return@withContext
            } catch (e: IOException) {
                failure = e
            }
        }
        throw failure ?: IOException("No download source")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
