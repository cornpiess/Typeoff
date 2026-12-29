package io.github.voiceime.ime

import android.Manifest
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.voiceime.ai.RemoteAiClient
import io.github.voiceime.audio.MicRecorder
import io.github.voiceime.session.TextEditor
import io.github.voiceime.session.VoiceController
import io.github.voiceime.ui.KeyboardActions
import io.github.voiceime.ui.KeyboardScreen
import io.github.voiceime.ui.VoiceImeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** 输入法进程：只负责界面、录音和上屏，不加载任何模型。 */
class VoiceImeService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner, TextEditor {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var client: RemoteAiClient
    private lateinit var controller: VoiceController

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        client = RemoteAiClient(this)
        controller = VoiceController(scope, client, MicRecorder(), this)
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let {
            it.setViewTreeLifecycleOwner(this)
            it.setViewTreeSavedStateRegistryOwner(this)
        }
        val actions = KeyboardActions(
            press = ::press,
            release = controller::release,
            drag = controller::drag,
            undo = controller::undo,
            insert = controller::insertPending,
            switchKeyboard = ::switchBack,
            delete = { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) },
            enter = { sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) },
        )
        return ComposeView(this).apply {
            setContent {
                VoiceImeTheme {
                    val state by controller.state.collectAsStateWithLifecycle()
                    KeyboardScreen(state, actions)
                }
            }
        }
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        client.connect()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) controller.editorChanged()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        controller.cancelRecording()
        controller.editorChanged()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        controller.cancelRecording()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    }

    override fun onDestroy() {
        controller.cancelRecording()
        scope.cancel()
        client.close()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    override fun commit(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    override fun replaceBeforeCursor(old: String, new: String): Boolean {
        val connection = currentInputConnection ?: return false
        // 只有光标前仍是刚上屏的内容时才替换，避免误删用户文字
        if (connection.getTextBeforeCursor(old.length, 0)?.toString() != old) return false
        connection.beginBatchEdit()
        connection.deleteSurroundingText(old.length, 0)
        connection.commitText(new, 1)
        connection.endBatchEdit()
        return true
    }

    private fun press() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            controller.showMessage("请先打开应用授予麦克风权限")
        } else {
            controller.press()
        }
    }

    private fun switchBack() {
        if (!switchToPreviousInputMethod()) {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }
    }
}
