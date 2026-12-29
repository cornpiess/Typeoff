package io.github.cornpiess.typeoff.note

import java.io.File

/** 每条笔记一个目录：note.json 和 audio.wav。写入方是 :ai 进程，界面只读和改名、删除。 */
class NoteStore(private val root: File) {
    fun directory(id: String) = File(root, id)
    fun audio(id: String) = File(directory(id), "audio.wav")

    fun save(note: Note) {
        val folder = directory(note.id).apply { mkdirs() }
        val temp = File(folder, "note.tmp")
        temp.writeText(note.toJson())
        temp.renameTo(File(folder, "note.json"))
    }

    fun load(id: String): Note? = runCatching { Note.fromJson(File(directory(id), "note.json").readText()) }.getOrNull()

    /** 新的在前。长时间没有更新的“录音中”视为被系统中断。 */
    fun list(now: Long = System.currentTimeMillis()): List<Note> =
        root.listFiles().orEmpty()
            .mapNotNull { load(it.name) }
            .map {
                if (it.status != NoteStatus.DONE && now - it.updatedAt > STALE_MS) {
                    it.copy(status = NoteStatus.DONE, progress = "")
                } else {
                    it
                }
            }
            .sortedByDescending { it.createdAt }

    fun delete(id: String) {
        directory(id).deleteRecursively()
    }

    private companion object {
        const val STALE_MS = 5 * 60 * 1000L
    }
}
