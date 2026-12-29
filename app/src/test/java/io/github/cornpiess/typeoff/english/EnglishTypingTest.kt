package io.github.cornpiess.typeoff.english

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnglishTypingTest {
    private val words = WordList(
        sequenceOf("the" to 222, "there" to 180, "them" to 170, "hello" to 120, "help" to 149, "don't" to 160, "London" to 110),
    )

    private class FakeEditor : TypingEditor {
        var text = ""
        override fun before(length: Int) = text.takeLast(length)
        override fun commit(text: String) { this.text += text }
        override fun delete(length: Int) { text = text.dropLast(length) }
        override fun backspace() = delete(1)
        override fun wantsCaps() = text.isEmpty() || text.endsWith(". ")
    }

    private val editor = FakeEditor()
    private var now = 10_000L
    private val typing = EnglishTyping(editor, { words }) { now }

    private fun type(word: String) = word.forEach { typing.letter(it.toString()) }

    @Test
    fun correctsOnSpaceAndBackspaceRestores() {
        typing.start(FieldRules())
        type("helo")
        typing.space()
        assertEquals("Hello ", editor.text)
        typing.backspace()
        assertEquals("Helo ", editor.text)
    }

    @Test
    fun suggestsAndPicks() {
        typing.start(FieldRules())
        type("th")
        assertEquals(listOf("The", "There", "Them"), typing.state.value.suggestions)
        typing.pick("There")
        assertEquals("There ", editor.text)
    }

    @Test
    fun doubleSpaceMakesPeriodAndCapitalizes() {
        typing.start(FieldRules())
        type("hello")
        typing.space()
        now += 100
        typing.space()
        type("the")
        assertEquals("Hello. The", editor.text)
    }

    @Test
    fun leavesPasswordsAlone() {
        typing.start(FieldRules(suggest = false, autocorrect = false))
        type("helo")
        typing.space()
        assertEquals("helo ", editor.text)
        assertEquals(emptyList<String>(), typing.state.value.suggestions)
    }

    @Test
    fun correctionIsConservative() {
        assertEquals("don't", words.correct("dont"))
        assertEquals("the", words.correct("teh"))
        assertNull(words.correct("london"))
        assertNull(words.correct("iPhne"))
        assertNull(words.correct("xyzzy"))
    }
}
