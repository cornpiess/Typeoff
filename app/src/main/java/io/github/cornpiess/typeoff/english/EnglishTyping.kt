package io.github.cornpiess.typeoff.english

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

interface TypingEditor {
    fun before(length: Int): String
    fun commit(text: String)
    fun delete(length: Int)
    fun backspace()
    fun wantsCaps(): Boolean
}

enum class Shift { OFF, ONCE, LOCK }

data class TypingState(val suggestions: List<String> = emptyList(), val shift: Shift = Shift.OFF)

/** 密码、网址等输入框不提示也不纠正。 */
data class FieldRules(val suggest: Boolean = true, val autocorrect: Boolean = true)

/** 英文打字逻辑：大写、建议、自动纠正。不依赖 Android 类。 */
class EnglishTyping(
    private val editor: TypingEditor,
    private val words: () -> WordList?,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val mutableState = MutableStateFlow(TypingState())
    val state: StateFlow<TypingState> = mutableState.asStateFlow()

    private var rules = FieldRules()
    private var fixed: Pair<String, String>? = null // 原文 to 纠正后，紧接着退格可撤回
    private var spaceAt = -DOUBLE_TAP
    private var shiftAt = -DOUBLE_TAP

    fun start(rules: FieldRules) {
        this.rules = rules
        fixed = null
        mutableState.value = TypingState()
        updateCaps()
        refresh()
    }

    fun letter(letter: String) {
        val shift = state.value.shift
        editor.commit(if (shift == Shift.OFF) letter else letter.uppercase())
        if (shift == Shift.ONCE) mutableState.update { it.copy(shift = Shift.OFF) }
        fixed = null
        spaceAt = -DOUBLE_TAP
        refresh()
    }

    /** 长按：把刚输入的字母换成备用字符。 */
    fun alternate(symbol: String) {
        editor.delete(1)
        editor.commit(symbol)
        refresh()
    }

    fun symbol(symbol: String) {
        if (symbol.length == 1 && symbol[0] in ".,!?;:") finishWord(symbol) else {
            editor.commit(symbol)
            fixed = null
        }
        spaceAt = -DOUBLE_TAP
        updateCaps()
        refresh()
    }

    fun space() {
        val now = clock()
        val last = editor.before(2)
        // 连按两次空格输入句号
        if (rules.autocorrect && now - spaceAt < DOUBLE_TAP && last.length == 2 &&
            last[1] == ' ' && last[0].isLetterOrDigit()
        ) {
            editor.delete(1)
            editor.commit(". ")
            fixed = null
            spaceAt = -DOUBLE_TAP
        } else {
            finishWord(" ")
            spaceAt = now
        }
        updateCaps()
        refresh()
    }

    /** 在单词后输入 [separator]，需要时先纠正单词。 */
    fun finishWord(separator: String) {
        val word = currentWord()
        val correction = if (rules.autocorrect) words()?.correct(word) else null
        if (correction != null) {
            editor.delete(word.length)
            editor.commit(correction + separator)
            fixed = (word + separator) to (correction + separator)
        } else {
            editor.commit(separator)
            fixed = null
        }
    }

    fun backspace() {
        val last = fixed
        if (last != null && editor.before(last.second.length) == last.second) {
            editor.delete(last.second.length)
            editor.commit(last.first)
        } else {
            editor.backspace()
        }
        fixed = null
        spaceAt = -DOUBLE_TAP
        updateCaps()
        refresh()
    }

    fun pick(suggestion: String) {
        editor.delete(currentWord().length)
        editor.commit("$suggestion ")
        fixed = null
        updateCaps()
        refresh()
    }

    /** 连点两下锁定大写。 */
    fun toggleShift() {
        val now = clock()
        val next = when (state.value.shift) {
            Shift.OFF -> Shift.ONCE
            Shift.ONCE -> if (now - shiftAt < DOUBLE_TAP) Shift.LOCK else Shift.OFF
            Shift.LOCK -> Shift.OFF
        }
        shiftAt = now
        mutableState.update { it.copy(shift = next) }
    }

    fun updateCaps() {
        if (state.value.shift == Shift.LOCK) return
        val shift = if (rules.autocorrect && editor.wantsCaps()) Shift.ONCE else Shift.OFF
        mutableState.update { it.copy(shift = shift) }
    }

    fun refresh() {
        val suggestions = if (rules.suggest) words()?.suggest(currentWord()).orEmpty() else emptyList()
        mutableState.update { it.copy(suggestions = suggestions) }
    }

    private fun currentWord() =
        editor.before(48).takeLastWhile { it in 'a'..'z' || it in 'A'..'Z' || it == '\'' }

    private companion object {
        const val DOUBLE_TAP = 500L
    }
}
