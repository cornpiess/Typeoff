package io.github.cornpiess.typeoff.pinyin

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PinyinState(val buffer: String = "", val candidates: List<Candidate> = emptyList())

/** 正在输入的拼音。上屏通过 [commit]。 */
class PinyinInput(private val engine: () -> PinyinEngine?, private val commit: (String) -> Unit) {
    private val mutableState = MutableStateFlow(PinyinState())
    val state: StateFlow<PinyinState> = mutableState.asStateFlow()

    val isComposing get() = state.value.buffer.isNotEmpty()

    fun type(letter: String) = show(state.value.buffer + letter)

    /** 有未完成的拼音时删一个字母并返回 true。 */
    fun backspace(): Boolean {
        if (!isComposing) return false
        show(state.value.buffer.dropLast(1))
        return true
    }

    fun pick(candidate: Candidate) {
        commit(candidate.word)
        show(state.value.buffer.drop(candidate.consumed).trimStart('\''))
    }

    /** 空格：选第一个候选；没有拼音时输入空格。 */
    fun space() {
        if (!isComposing) commit(" ") else pickFirst()
    }

    /** 回车：原样输入字母。返回是否处理了。 */
    fun enter(): Boolean {
        if (!isComposing) return false
        commit(state.value.buffer.replace("'", ""))
        clear()
        return true
    }

    /** 标点前先把拼音全部转换掉。 */
    fun punctuation(mark: String) {
        finish()
        commit(mark)
    }

    fun finish() {
        while (isComposing) pickFirst()
    }

    fun clear() {
        mutableState.value = PinyinState()
    }

    fun refresh() = show(state.value.buffer)

    private fun pickFirst() {
        val first = state.value.candidates.firstOrNull()
        if (first == null) {
            commit(state.value.buffer.replace("'", ""))
            clear()
        } else {
            pick(first)
        }
    }

    private fun show(buffer: String) {
        mutableState.value = PinyinState(buffer, engine()?.candidates(buffer).orEmpty())
    }
}
