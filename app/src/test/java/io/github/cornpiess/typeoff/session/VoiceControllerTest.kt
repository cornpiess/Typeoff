package io.github.cornpiess.typeoff.session

import io.github.cornpiess.typeoff.ai.AiClient
import io.github.cornpiess.typeoff.ai.AiEvent
import io.github.cornpiess.typeoff.ai.PolishRequest
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.audio.Recorder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceControllerTest {

    private class FakeClient : AiClient {
        override var listener: (AiEvent) -> Unit = {}
        override val isConnected = true
        val calls = mutableListOf<String>()
        override fun start(id: Int, polish: Boolean) { calls += "start" }
        override fun audio(id: Int, samples: ShortArray) = Unit
        override fun stop(id: Int, polish: PolishRequest?) { calls += "stop" }
        override fun cancel(id: Int) { calls += "cancel" }
    }

    /** 光标固定在末尾的输入框。 */
    private class FakeEditor : TextEditor {
        var committed = ""
        var composing = ""
        val text get() = committed + composing
        override fun setPartial(text: String) { composing = text }
        override fun commit(text: String) { committed += text; composing = "" }
        override fun discardPartial() { composing = "" }
        override fun finishPartial() { committed += composing; composing = "" }
        override fun replaceBeforeCursor(old: String, new: String): Boolean {
            if (!committed.endsWith(old)) return false
            committed = committed.removeSuffix(old) + new
            return true
        }
        override fun clearAll() = text.also { committed = ""; composing = "" }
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
        VoiceController(backgroundScope, client, recorder, editor, clock = { currentTime })

    private fun TestScope.speak(controller: VoiceController, millis: Long = 1000) {
        controller.press(polish = PolishRequest(Preset.LIGHT))
        advanceTimeBy(millis)
        controller.release(cancel = false)
        advanceTimeBy(200)
        runCurrent()
    }

    @Test
    fun showsPartialThenReplacesAndCanUndo() = runTest {
        val controller = controller()
        controller.press(polish = PolishRequest(Preset.LIGHT))
        advanceTimeBy(1000)
        client.listener(AiEvent.Partial(1, "嗯你"))
        assertEquals("嗯你", editor.text)
        controller.release(cancel = false)
        advanceTimeBy(200)
        runCurrent()
        client.listener(AiEvent.Raw(1, "嗯你好"))
        assertEquals("嗯你好", editor.text)
        client.listener(AiEvent.Final(1, "你好。"))
        assertEquals("你好。", editor.text)
        controller.restoreRaw()
        assertEquals("嗯你好", editor.text)
    }

    @Test
    fun cancelRemovesPartial() = runTest {
        val controller = controller()
        controller.press(polish = PolishRequest(Preset.LIGHT))
        advanceTimeBy(1000)
        client.listener(AiEvent.Partial(1, "说错了"))
        controller.release(cancel = true)
        advanceTimeBy(200)
        runCurrent()
        assertEquals("", editor.text)
        assertEquals(listOf("start", "cancel"), client.calls)
    }

    @Test
    fun shortPressIsCancelled() = runTest {
        val controller = controller()
        speak(controller, millis = 100)
        assertEquals(listOf("start", "cancel"), client.calls)
        assertEquals(Phase.IDLE, controller.state.value.phase)
    }

    @Test
    fun timeoutKeepsRawText() = runTest {
        val controller = controller()
        speak(controller)
        client.listener(AiEvent.Raw(1, "原文"))
        advanceTimeBy(21_000)
        runCurrent()
        assertEquals("原文", editor.committed)
    }

    @Test
    fun doesNotWriteIntoAnotherField() = runTest {
        val controller = controller()
        speak(controller)
        controller.editorChanged()
        client.listener(AiEvent.Final(1, "你好"))
        assertEquals("", editor.text)
        assertFalse(controller.state.value.canRestoreRaw)
    }

    @Test
    fun clearCanBeUndone() = runTest {
        val controller = controller()
        editor.committed = "草稿"
        controller.clear()
        assertEquals("", editor.text)
        assertTrue(controller.state.value.canUndoClear)
        assertFalse(controller.state.value.canRestoreRaw)
        controller.undoClear()
        assertEquals("草稿", editor.text)
    }
}
