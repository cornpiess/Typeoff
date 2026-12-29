package io.github.voiceime.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class PolishGuardTest {
    @Test
    fun removesThinkingBlock() {
        assertEquals("明天四点。", PolishGuard.accept("明天三点不对四点", "<think>改口</think>\n明天四点。"))
    }

    @Test
    fun fallsBackWhenEmpty() {
        assertEquals("原文", PolishGuard.accept("原文", "  "))
    }

    @Test
    fun fallsBackWhenModelRambles() {
        assertEquals("你好吗", PolishGuard.accept("你好吗", "我很好，谢谢你的关心。请问有什么可以帮助你的吗？"))
    }
}
