package io.github.cornpiess.typeoff.note

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProcessingTest {
    @get:Rule val folder = TemporaryFolder()

    private val loud = ShortArray(1600) { 2000 }
    private val quiet = ShortArray(1600)

    @Test
    fun splitsAtPauses() {
        val segmenter = Segmenter(pauseChunks = 3)
        assertNull(segmenter.add(quiet))
        assertNull(segmenter.add(loud))
        assertNull(segmenter.add(quiet))
        assertNull(segmenter.add(quiet))
        val utterance = segmenter.add(quiet)!!
        assertEquals(100L, utterance.startMs)
        assertEquals(500L, utterance.endMs)
        assertNull(segmenter.flush())
    }

    @Test
    fun clustersSimilarVoices() {
        val clusters = SpeakerClusters()
        assertEquals(0, clusters.assign(floatArrayOf(1f, 0f)))
        assertEquals(1, clusters.assign(floatArrayOf(0f, 1f)))
        assertEquals(0, clusters.assign(floatArrayOf(0.9f, 0.2f)))
    }

    @Test
    fun mergesAndChunks() {
        val turns = mergeTurns(listOf(Turn(0, 0, 1000, "早"), Turn(0, 1500, 2000, "上好"), Turn(1, 2100, 3000, "好")))
        assertEquals(listOf("早上好", "好"), turns.map { it.text })
        assertEquals(listOf("甲乙丙\n丁", "戊己庚"), chunkText("甲乙丙\n丁\n戊己庚", limit = 5))
    }

    @Test
    fun savesAndLoadsNotes() {
        val store = NoteStore(folder.root)
        val note = Note(
            "1", createdAt = 5, turns = listOf(Turn(1, 0, 10, "你好")), names = mapOf(1 to "小王"),
            status = NoteStatus.DONE, sections = listOf("要点"),
        )
        store.save(note)
        assertEquals(note, store.load("1"))
        assertEquals("小王：你好", store.list().single().transcript())
    }
}
