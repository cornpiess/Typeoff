package io.github.cornpiess.typeoff.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class TextCleanerTest {
    @Test
    fun removesHesitationsAndStutters() {
        assertEquals(
            "这个方案我觉得可以，然后预算大概五万。",
            TextCleaner.clean("嗯，呃，这个这个方案我我觉得可以，然后，然后预算大概五万。"),
        )
    }

    @Test
    fun dropsVerbalPausesButKeepsReferences() {
        assertEquals("I think we should go.", TextCleaner.clean("Um, I think, uh we should go.").replace("think, ", "think "))
        assertEquals("· 明天交报告\n· 然后去开会", TextCleaner.outline("明天交报告，然后去开会。"))
        assertEquals("只有一句话。", TextCleaner.outline("只有一句话。"))
        assertEquals(
            "我看了那个报告，我觉得，可以。",
            TextCleaner.clean("那个，我看了那个报告，我觉得吧，就是，可以。"),
        )
    }

    @Test
    fun keepsMeaningfulWords() {
        val text = "妈妈说谢谢你，也就是说那个报告看看就行。"
        assertEquals(text, TextCleaner.clean(text))
    }

    @Test
    fun formatsSpokenLists() {
        assertEquals(
            "今天要做三件事：\n1. 买牛奶\n2. 取快递\n3. 给妈妈打电话",
            TextCleaner.format("今天要做三件事，第一买牛奶，第二取快递，第三给妈妈打电话。"),
        )
        assertEquals("1. 张伟\n2. 李娜", TextCleaner.format("第一个是张伟，第二个是李娜。"))
    }

    @Test
    fun breaksLongTextAtTopicChangesWithoutMarkdown() {
        val first = "明天上午的会议改到十点开始，地点还是三楼的那个小会议室，记得带上周的报表。"
        val second = "另外下午客户要过来，麻烦提前准备一下茶水。"
        assertEquals("$first\n$second", TextCleaner.format(first + second))
        assertEquals("重要：明天交", TextCleaner.format("**重要**：明天交"))
    }

    @Test
    fun leavesOrdinaryOrdinalsAlone() {
        listOf("第一个方案不行，第二个方案更好。", "第一次见面，第二次就熟了。", "他考了第一，很高兴。")
            .forEach { assertEquals(it, TextCleaner.format(it)) }
    }
}
