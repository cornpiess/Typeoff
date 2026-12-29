package io.github.cornpiess.typeoff.note

import org.json.JSONArray
import org.json.JSONObject

/** [speaker] 从 0 开始；-1 表示未识别。 */
data class Turn(val speaker: Int, val startMs: Long, val endMs: Long, val text: String)

/** 识别出的一个小句。保留下来，重新区分说话人时不用再识别。 */
data class Clause(val startMs: Long, val endMs: Long, val text: String)

enum class NoteStatus { RECORDING, PROCESSING, DONE }

/** RECORDING 是录音转写；MEMO 是自己写或口述的笔记。 */
enum class NoteKind { RECORDING, MEMO }

data class Note(
    val id: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val durationMs: Long = 0,
    val status: NoteStatus = NoteStatus.RECORDING,
    val turns: List<Turn> = emptyList(),
    val names: Map<Int, String> = emptyMap(),
    val clauses: List<Clause> = emptyList(),
    /** 校对后的文字，和 [turns] 一一对应；空表示没校对过。 */
    val corrected: List<String> = emptyList(),
    /** 正在说、还没定稿的文字。 */
    val partial: String = "",
    val progress: String = "",
    val kind: NoteKind = NoteKind.RECORDING,
    /** 自己笔记的正文。 */
    val body: String = "",
    /** 口述笔记整理前的原话。 */
    val original: String = "",
) {
    val speakers: List<Int> get() = turns.map { it.speaker }.filter { it >= 0 }.distinct().sorted()

    fun nameOf(speaker: Int, label: String) = names[speaker] ?: if (speaker < 0) label else "$label ${'A' + speaker % 26}"

    /** 空字符串表示还没有内容，由界面给默认标题。 */
    val title: String
        get() = if (kind == NoteKind.MEMO) {
            body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(32)
        } else {
            turns.firstOrNull()?.text.orEmpty().trim().take(32)
        }

    fun textOf(index: Int, useCorrected: Boolean) =
        (if (useCorrected) corrected.getOrNull(index) else null) ?: turns[index].text

    fun transcript(speakerLabel: String, useCorrected: Boolean = false) = turns.indices.joinToString("\n") {
        "${nameOf(turns[it].speaker, speakerLabel)}: ${textOf(it, useCorrected).trim()}"
    }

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
        .put("clauses", JSONArray(clauses.map { JSONObject().put("start", it.startMs).put("end", it.endMs).put("text", it.text) }))
        .put("corrected", JSONArray(corrected))
        .put("partial", partial)
        .put("progress", progress)
        .put("kind", kind.name)
        .put("body", body)
        .put("original", original)
        .toString()

    companion object {
        fun fromJson(text: String): Note {
            val json = JSONObject(text)
            fun <T> list(key: String, read: (JSONArray, Int) -> T): List<T> {
                val array = json.optJSONArray(key) ?: return emptyList()
                return List(array.length()) { read(array, it) }
            }
            val names = json.getJSONObject("names")
            return Note(
                id = json.getString("id"),
                createdAt = json.getLong("createdAt"),
                updatedAt = json.getLong("updatedAt"),
                durationMs = json.getLong("durationMs"),
                status = NoteStatus.valueOf(json.getString("status")),
                turns = list("turns") { array, i ->
                    val turn = array.getJSONObject(i)
                    Turn(turn.getInt("speaker"), turn.getLong("start"), turn.getLong("end"), turn.getString("text"))
                },
                names = names.keys().asSequence().associate { it.toInt() to names.getString(it) },
                clauses = list("clauses") { array, i ->
                    val clause = array.getJSONObject(i)
                    Clause(clause.getLong("start"), clause.getLong("end"), clause.getString("text"))
                },
                corrected = list("corrected") { array, i -> array.getString(i) },
                partial = json.optString("partial"),
                progress = json.optString("progress"),
                kind = NoteKind.entries.firstOrNull { it.name == json.optString("kind") } ?: NoteKind.RECORDING,
                body = json.optString("body"),
                original = json.optString("original"),
            )
        }
    }
}
