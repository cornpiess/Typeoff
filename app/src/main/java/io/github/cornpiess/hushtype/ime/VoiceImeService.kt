package io.github.cornpiess.hushtype.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsetsController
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
import io.github.cornpiess.hushtype.ai.RemoteAiClient
import io.github.cornpiess.hushtype.audio.MicRecorder
import io.github.cornpiess.hushtype.model.ModelStore
import io.github.cornpiess.hushtype.session.TextEditor
import io.github.cornpiess.hushtype.session.VoiceController
import io.github.cornpiess.hushtype.settings.Prefs
import io.github.cornpiess.hushtype.ui.KeyboardActions
import io.github.cornpiess.hushtype.ui.KeyboardScreen
import io.github.cornpiess.hushtype.ui.SettingsActivity
import io.github.cornpiess.hushtype.ui.VoiceImeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow

/** 输入法进程：只负责界面、录音和上屏，不加载任何模型。 */
class VoiceImeService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner, TextEditor {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var client: RemoteAiClient
    private lateinit var controller: VoiceController
    private val enterLabel = MutableStateFlow("换行")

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
            restoreRaw = controller::restoreRaw,
            undoClear = controller::undoClear,
            clear = controller::clear,
            hint = controller::showMessage,
            type = { currentInputConnection?.commitText(it, 1) },
            delete = { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) },
            enter = ::enter,
            switchKeyboard = ::switchBack,
            hide = { requestHideSelf(0) },
            openSettings = {
                startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
        )
        return ComposeView(this).apply {
            setContent {
                VoiceImeTheme {
                    val state by controller.state.collectAsStateWithLifecycle()
                    val label by enterLabel.collectAsStateWithLifecycle()
                    KeyboardScreen(state, label, actions)
                }
            }
        }
    }

    override fun onEvaluateFullscreenMode() = false

    // 系统认为接了实体键盘时默认不弹出，记下原因便于排查
    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean {
        val show = super.onShowInputRequested(flags, configChange)
        val config = resources.configuration
        Log.i("HushTypeIme", "show=$show flags=$flags keyboard=${config.keyboard} hidden=${config.hardKeyboardHidden}")
        return show
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        enterLabel.value = labelFor(info)
        styleNavigationBar()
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

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (candidatesStart >= 0 && (newSelStart < candidatesStart || newSelStart > candidatesEnd)) {
            controller.userMovedCursor()
        }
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

    // TextEditor

    override fun setPartial(text: String) {
        currentInputConnection?.setComposingText(text, 1)
    }

    override fun commit(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    override fun discardPartial() {
        val connection = currentInputConnection ?: return
        connection.setComposingText("", 1)
        connection.finishComposingText()
    }

    override fun finishPartial() {
        currentInputConnection?.finishComposingText()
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

    override fun clearAll(): String {
        val connection = currentInputConnection ?: return ""
        val before = connection.getTextBeforeCursor(MAX_CLEAR, 0)?.toString().orEmpty()
        val selected = connection.getSelectedText(0)?.toString().orEmpty()
        val after = connection.getTextAfterCursor(MAX_CLEAR, 0)?.toString().orEmpty()
        connection.beginBatchEdit()
        if (selected.isNotEmpty()) connection.commitText("", 1)
        connection.deleteSurroundingText(before.length, after.length)
        connection.endBatchEdit()
        return before + selected + after
    }

    // 按键

    private fun press() {
        when {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                controller.showMessage("请点“设置”授予麦克风权限")
            !ModelStore.isAsrReady(this) -> controller.showMessage("请点“设置”下载语音模型")
            else -> controller.press(polish = shouldPolish())
        }
    }

    private fun shouldPolish(): Boolean {
        if (!Prefs(this).polishEnabled) return false
        // 网址、邮箱、密码框不做整理
        val type = currentInputEditorInfo?.inputType ?: return true
        if (type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        return type and InputType.TYPE_MASK_VARIATION !in LITERAL_VARIATIONS
    }

    private fun action(info: EditorInfo?): Int {
        val options = info?.imeOptions ?: return EditorInfo.IME_ACTION_NONE
        if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return EditorInfo.IME_ACTION_NONE
        return options and EditorInfo.IME_MASK_ACTION
    }

    private fun labelFor(info: EditorInfo?) = when (action(info)) {
        EditorInfo.IME_ACTION_SEND -> "发送"
        EditorInfo.IME_ACTION_SEARCH -> "搜索"
        EditorInfo.IME_ACTION_GO -> "前往"
        EditorInfo.IME_ACTION_NEXT -> "下一项"
        EditorInfo.IME_ACTION_DONE -> "完成"
        else -> "换行"
    }

    private fun enter() {
        if (labelFor(currentInputEditorInfo) == "换行") {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        } else {
            currentInputConnection?.performEditorAction(action(currentInputEditorInfo))
        }
    }

    private fun switchBack() {
        if (!switchToPreviousInputMethod()) {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }
    }

    /** 让系统导航栏和键盘背景连成一体。 */
    private fun styleNavigationBar() {
        val target = window.window ?: return
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        @Suppress("DEPRECATION") // Android 15 起由键盘自己绘制到导航栏下方
        target.navigationBarColor = if (night) 0xFF121212.toInt() else 0xFFF2F2F2.toInt()
        target.isNavigationBarContrastEnforced = false
        val light = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        target.insetsController?.setSystemBarsAppearance(if (night) 0 else light, light)
    }

    private companion object {
        const val MAX_CLEAR = 20_000
        val LITERAL_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )
    }
}
