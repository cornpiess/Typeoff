package io.github.voiceime.session

import io.github.voiceime.ai.AiClient
import io.github.voiceime.ai.AiEvent
import io.github.voiceime.audio.Recorder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceControllerTest {

    private class FakeClient : AiClient {
        override var listener: (AiEvent) -> Unit = {}
        override val isConnected = true
        val calls = mutableListOf<String>()
        override fun start(id: Int) { calls += "start" }
        override fun audio(id: Int, samples: ShortArray) = Unit
        override fun stop(id: Int) { calls += "stop" }
        override fun cancel(id: Int) { calls += "cancel" }
    }

    private class FakeEditor : TextEditor {
        var text = ""
        override fun commit(text: String) { this.text += text }
        override fun replaceBeforeCursor(old: String, new: String): Boolean {
            if (!text.endsWith(old)) return false
            text = text.removeSuffix(old) + new
            return true
        }
    }

    private val client = FakeClient()
    private val editor = FakeEditor()
    private val recorder = Recorder { shouldStop ->
        flow {
            while (!shouldStop()) {
                delay(100)
                emit(ShortArray(1600))
            }
        }
    }

    private fun TestScope.controller() =
        VoiceController(backgroundScope, client, recorder, editor) { currentTime }

    private fun TestScope.speak(controller: VoiceController, millis: Long = 1000) {
        controller.press()
        advanceTimeBy(millis)
        controller.release(cancel = false)
        advanceTimeBy(200)
        runCurrent()
    }

    @Test
    fun commitsPolishedTextAndCanUndo() = runTest {
        val controller = controller()
        speak(controller)
        client.listener(AiEvent.Raw(1, "嗯你好"))
        client.listener(AiEvent.Final(1, "你好。"))
        assertEquals("你好。", editor.text)
        assertTrue(controller.state.value.canUndo)
        controller.undo()
        assertEquals("嗯你好", editor.text)
    }

    @Test
    fun shortPressIsCancelled() = runTest {
        val controller = controller()
        speak(controller, millis = 100)
        assertEquals(listOf("start", "cancel"), client.calls)
        assertEquals(Phase.IDLE, controller.state.value.phase)
    }

    @Test
    fun timeoutCommitsRawText() = runTest {
        val controller = controller()
        speak(controller)
        client.listener(AiEvent.Raw(1, "原文"))
        advanceTimeBy(16_000)
        runCurrent()
        assertEquals("原文", editor.text)
    }

    @Test
    fun doesNotCommitIntoAnotherField() = runTest {
        val controller = controller()
        speak(controller)
        controller.editorChanged()
        client.listener(AiEvent.Final(1, "你好"))
        assertEquals("", editor.text)
        assertTrue(controller.state.value.canInsert)
        controller.insertPending()
        assertEquals("你好", editor.text)
    }
}
