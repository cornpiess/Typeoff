package io.github.cornpiess.typeoff.note

import org.json.JSONArray
import org.json.JSONObject

/** [speaker] 从 0 开始；-1 表示未识别。 */
data class Turn(val speaker: Int, val startMs: Long, val endMs: Long, val text: String)

enum class NoteStatus { RECORDING, PROCESSING, DONE }

data class Note(
    val id: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val durationMs: Long = 0,
    val status: NoteStatus = NoteStatus.RECORDING,
    val turns: List<Turn> = emptyList(),
    val names: Map<Int, String> = emptyMap(),
    /** 录音过程中分段生成的要点。 */
    val sections: List<String> = emptyList(),
    val summary: String = "",
    val progress: String = "",
) {
    val speakers: List<Int> get() = turns.map { it.speaker }.filter { it >= 0 }.distinct().sorted()

    fun nameOf(speaker: Int) = names[speaker] ?: if (speaker < 0) "说话人" else "说话人 ${'A' + speaker % 26}"

    val title: String
        get() = summary.ifBlank { turns.joinToString("") { it.text } }
            .lineSequence().firstOrNull().orEmpty().take(24).ifBlank { "新录音" }

    fun transcript() = turns.joinToString("\n") { "${nameOf(it.speaker)}：${it.text}" }

    fun toJson(): String = JSONObject()
        .put("id", id)
        .put("createdAt", createdAt)
        .put("updatedAt", updatedAt)
        .put("durationMs", durationMs)
        .put("status", status.name)
        .put(
            "turns",
            JSONArray(
                turns.map {
                    JSONObject().put("speaker", it.speaker).put("start", it.startMs).put("end", it.endMs).put("text", it.text)
                },
            ),
        )
        .put("names", JSONObject(names.mapKeys { it.key.toString() }))
        .put("sections", JSONArray(sections))
        .put("summary", summary)
        .put("progress", progress)
        .toString()

    companion object {
        fun fromJson(text: String): Note {
            val json = JSONObject(text)
            val turns = json.getJSONArray("turns")
            val names = json.getJSONObject("names")
            val sections = json.getJSONArray("sections")
            return Note(
                id = json.getString("id"),
                createdAt = json.getLong("createdAt"),
                updatedAt = json.getLong("updatedAt"),
                durationMs = json.getLong("durationMs"),
                status = NoteStatus.valueOf(json.getString("status")),
                turns = List(turns.length()) {
                    val turn = turns.getJSONObject(it)
                    Turn(turn.getInt("speaker"), turn.getLong("start"), turn.getLong("end"), turn.getString("text"))
                },
                names = names.keys().asSequence().associate { it.toInt() to names.getString(it) },
                sections = List(sections.length()) { sections.getString(it) },
                summary = json.getString("summary"),
                progress = json.getString("progress"),
            )
        }
    }
}
