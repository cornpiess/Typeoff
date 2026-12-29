package io.github.cornpiess.hushtype.download

import io.github.cornpiess.hushtype.model.ModelFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ModelDownloaderTest {
    @get:Rule val folder = TemporaryFolder()

    private val data = "hello model".toByteArray()
    // sha256("hello model")
    private val sha = java.security.MessageDigest.getInstance("SHA-256").digest(data)
        .joinToString("") { "%02x".format(it) }
    private val model = ModelFile("m/x.bin", data.size.toLong(), sha, listOf("bad", "good"))

    @Test
    fun resumesAndFallsBackToNextMirror() = runBlocking {
        val root = folder.root
        File(root, "m").mkdirs()
        File(root, "m/x.bin.part").writeBytes(data.copyOfRange(0, 5))
        val offsets = mutableListOf<Long>()
        val downloader = ModelDownloader { url, offset ->
            offsets += offset
            if (url == "bad") throw IOException("down")
            Response(206, data.copyOfRange(offset.toInt(), data.size).inputStream())
        }
        downloader.download(model, root) {}
        assertEquals("hello model", File(root, "m/x.bin").readText())
        assertEquals(listOf(5L, 5L), offsets)
    }

    @Test
    fun discardsCorruptedContent() = runBlocking {
        val downloader = ModelDownloader { url, _ ->
            Response(200, (if (url == "bad") "HELLO MODEL".toByteArray() else data).inputStream())
        }
        downloader.download(model, folder.root) {}
        assertEquals("hello model", File(folder.root, "m/x.bin").readText())
    }
}
