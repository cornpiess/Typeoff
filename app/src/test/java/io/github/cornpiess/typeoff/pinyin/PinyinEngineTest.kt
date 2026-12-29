package io.github.cornpiess.typeoff.pinyin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 直接用打包进应用的真实词库。 */
class PinyinEngineTest {
    private val engine = File("src/main/assets/pinyin.dat").inputStream().use(PinyinEngine.Companion::load)

    private fun first(input: String) = engine.candidates(input).first().word

    @Test
    fun fullPinyin() {
        assertEquals("你好", first("nihao"))
        assertEquals("中国", first("zhongguo"))
        assertEquals("的", first("de"))
    }

    @Test
    fun abbreviationAndUnfinishedSyllable() {
        assertTrue("中国" in engine.candidates("zg").map { it.word }.take(8))
        assertEquals("你好", first("nih"))
    }

    @Test
    fun composesSentences() {
        val top = first("jintiantianqihenhao")
        assertTrue(top, top.startsWith("今天天气"))
    }

    @Test
    fun composingAndPartialSelection() {
        val out = StringBuilder()
        val input = PinyinInput({ engine }) { out.append(it) }
        "nihao".forEach { input.type(it.toString()) }
        input.pick(Candidate("你", 2))
        assertEquals("hao", input.state.value.buffer)
        input.punctuation("。")
        assertEquals("你好。", out.toString())
        assertTrue(!input.isComposing)
    }
}
