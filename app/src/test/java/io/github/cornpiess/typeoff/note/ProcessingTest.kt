package io.github.cornpiess.typeoff.note

import io.github.cornpiess.typeoff.ai.Recognition
import io.github.cornpiess.typeoff.ai.SpeakerSegment
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProcessingTest {
    @get:Rule val folder = TemporaryFolder()

    /** 不管怎么切，拼回去必须和原始录音一模一样。 */
    @Test
    fun segmentsKeepEverySample() {
        val segmenter = Segmenter(minChunks = 3, maxChunks = 8, pauseChunks = 2)
        val input = (0 until 50).map { i -> ShortArray(1600) { if (i % 11 < 7) (1000 + i).toShort() else (i % 3).toShort() } }
        val pieces = input.mapNotNull { segmenter.add(it) } + listOfNotNull(segmenter.flush())
        val joined = pieces.flatMap { it.samples.toList() }.toShortArray()
        assertArrayEquals(input.flatMap { it.toList() }.toShortArray(), joined)
        pieces.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
    }

    @Test
    fun cutsContinuousSpeechAtMaximumLength() {
        val segmenter = Segmenter(minChunks = 3, maxChunks = 8)
        val loud = ShortArray(1600) { 2000 }
        repeat(7) { segmenter.add(loud) }
        assertNotNull(segmenter.add(loud))
    }

    @Test
    fun splitsIntoClausesAndAssignsSpeakers() {
        val recognition = Recognition(listOf("早", "上", "好", "。", "你", "好", "。"), listOf(0.1f, 0.3f, 0.5f, 0.6f, 2.0f, 2.2f, 2.4f))
        val found = clauses(recognition, startMs = 1000, endMs = 4000)
        assertEquals(listOf("早上好。", "你好。"), found.map { it.text })
        val turns = attribute(found, listOf(SpeakerSegment(1000, 2000, 0), SpeakerSegment(2900, 3600, 1)))
        assertEquals(listOf(0 to "早上好。", 1 to "你好。"), turns.map { it.speaker to it.text })
    }

    @Test
    fun savesAndLoadsNotes() {
        val store = NoteStore(folder.root)
        val note = Note(
            "1", createdAt = 5, turns = listOf(Turn(1, 0, 10, "你好")), names = mapOf(1 to "小王"),
            status = NoteStatus.DONE, clauses = listOf(Clause(0, 10, "你好")), corrected = listOf("你好。"), partial = "",
        )
        store.save(note)
        assertEquals(note, store.load("1"))
        assertEquals("小王: 你好", store.list().single().transcript("S"))
        assertEquals("小王: 你好。", store.list().single().transcript("S", useCorrected = true))
    }
}
