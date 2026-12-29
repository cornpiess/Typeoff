package io.github.cornpiess.typeoff.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class RecognitionTest {
    @Test
    fun keepsModelTimestampsWhenTokensMatch() {
        val result = recognition("这是 ok", arrayOf(" 这", " 是", "▁ok"), floatArrayOf(0.1f, 0.2f, 0.3f), 1f)
        assertEquals("这是 ok", result.tokens.joinToString(""))
        assertEquals(listOf(0.1f, 0.2f, 0.3f), result.times)
    }

    @Test
    fun spreadsTimeWhenModelGivesNone() {
        val result = recognition("好的。Hello world.", emptyArray(), FloatArray(0), 6f)
        assertEquals("好的。Hello world.", result.tokens.joinToString(""))
        assertEquals(result.tokens.size, result.times.size)
    }
}
