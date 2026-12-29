package io.github.cornpiess.typeoff.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 多数用例来自默认模型的实际输出。 */
class PolishGuardTest {
    private fun rejected(raw: String, output: String) = assertEquals(raw, PolishGuard.accept(raw, output))
    private fun accepted(raw: String, output: String) = assertEquals(output, PolishGuard.accept(raw, output))

    @Test
    fun acceptsCleanup() {
        accepted("嗯那个我们明天三点开会吧啊不对是四点开会", "我们明天四点开会吧。")
        accepted("呃就是说这个这个方案我觉得还是可以的然后然后预算大概五万块钱", "方案我觉得还是可以的，预算大概五万块钱。")
        accepted(
            "so like the the budget is around five thousand dollars and uh we need to ship by friday",
            "So the budget is around five thousand dollars and we need to ship by Friday.",
        )
    }

    @Test
    fun removesThinkingBlock() {
        assertEquals("明天四点。", PolishGuard.accept("明天三点不对四点", "<think>改口</think>\n明天四点。"))
    }

    @Test
    fun rejectsAnswersAndCreations() {
        rejected("一加一等于几", "1 等于 1。")
        rejected("帮我写一首关于春天的诗", "春雨点点，绿草青青。\n微风拂面，花香扑鼻。")
        rejected("what is one plus one", "One plus one equals two.")
        rejected("write me a poem about spring", "A green tide, a soft breeze, a new day.")
    }

    @Test
    fun rejectsDroppedContent() {
        rejected(
            "他说他不来了你们先吃吧不用等他了我这边还要开个会大概八点多才能结束结束之后我直接回家",
            "不用等他，我这边还要开个会大概八点多才能结束，结束之后我直接回家。",
        )
        rejected("原文内容在这里呢", "  ")
    }

    @Test
    fun structuredNotesMustStayFaithful() {
        val raw = "周末打算去超市买点牛奶鸡蛋预算两百块周日下午带孩子去上游泳课"
        assertTrue(PolishGuard.faithful(raw, "周末计划\n· 去超市买点牛奶鸡蛋\n· 预算两百块\n· 周日下午带孩子去上游泳课"))
        assertFalse(PolishGuard.faithful("嗯明天要买牛奶", "· 购买牛奶\n· 目的：日常饮食需求"))
        assertFalse(PolishGuard.faithful("我想做一个输入法", "明天的安排\n· 去银行办新卡\n· 给妈妈打电话问体检的事"))
    }

    @Test
    fun skipsVeryShortText() {
        assertFalse(PolishGuard.shouldPolish("好的。"))
    }
}
