package io.github.cornpiess.typeoff.ime

import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.session.voiceStrings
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
import io.github.cornpiess.typeoff.ai.PolishRequest
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.english.EnglishTyping
import io.github.cornpiess.typeoff.english.FieldRules
import io.github.cornpiess.typeoff.english.TypingEditor
import io.github.cornpiess.typeoff.english.WordList
import io.github.cornpiess.typeoff.ui.EnglishActions
import io.github.cornpiess.typeoff.ui.EnglishKeyboard
import io.github.cornpiess.typeoff.ui.Page
import io.github.cornpiess.typeoff.ai.RemoteAiClient
import io.github.cornpiess.typeoff.audio.MicRecorder
import io.github.cornpiess.typeoff.model.ModelStore
import io.github.cornpiess.typeoff.session.TextEditor
import io.github.cornpiess.typeoff.session.VoiceController
import io.github.cornpiess.typeoff.settings.Prefs
import io.github.cornpiess.typeoff.ui.KeyboardActions
import io.github.cornpiess.typeoff.ui.KeyboardScreen
import io.github.cornpiess.typeoff.ui.SettingsActivity
import io.github.cornpiess.typeoff.ui.VoiceImeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 输入法进程：只负责界面、录音和上屏，不加载任何模型。 */
class VoiceImeService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner, TextEditor, TypingEditor {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var client: RemoteAiClient
    private lateinit var controller: VoiceController
    private val enterLabel = MutableStateFlow("")
    private val english = MutableStateFlow(false)
    private val page = MutableStateFlow(Page.LETTERS)
    /** 整理方式的名称，null 表示整理已关闭。 */
    private val styleLabel = MutableStateFlow<String?>(null)
    private var words: WordList? = null
    private var loadingWords = false
    private val typing = EnglishTyping(this, { words })

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        client = RemoteAiClient(this)
        controller = VoiceController(scope, client, MicRecorder(), this, strings = voiceStrings())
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
            english = ::showEnglish,
            nextStyle = ::nextStyle,
            switchKeyboard = ::switchBack,
            hide = { requestHideSelf(0) },
            openSettings = {
                startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
        )
        val englishActions = EnglishActions(
            letter = typing::letter,
            alternate = typing::alternate,
            symbol = typing::symbol,
            space = typing::space,
            backspace = typing::backspace,
            pick = typing::pick,
            shift = typing::toggleShift,
            cursor = ::moveCursor,
            page = { page.value = it },
            clear = { controller.clear(); typing.refresh() },
            undoClear = { controller.undoClear(); typing.refresh() },
            enter = { typing.finishWord(""); enter() },
            voice = ::showVoice,
            switchKeyboard = ::switchBack,
            hide = { requestHideSelf(0) },
        )
        return ComposeView(this).apply {
            setContent {
                VoiceImeTheme {
                    val state by controller.state.collectAsStateWithLifecycle()
                    val label by enterLabel.collectAsStateWithLifecycle()
                    val showEnglish by english.collectAsStateWithLifecycle()
                    if (showEnglish) {
                        val typingState by typing.state.collectAsStateWithLifecycle()
                        val currentPage by page.collectAsStateWithLifecycle()
                        EnglishKeyboard(typingState, currentPage, label, state.canUndoClear, englishActions)
                    } else {
                        val style by styleLabel.collectAsStateWithLifecycle()
                        KeyboardScreen(state, label, style, actions)
                    }
                }
            }
        }
    }

    override fun onEvaluateFullscreenMode() = false

    // 系统认为接了实体键盘时默认不弹出，记下原因便于排查
    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean {
        val show = super.onShowInputRequested(flags, configChange)
        val config = resources.configuration
        Log.i("TypeoffIme", "show=$show flags=$flags keyboard=${config.keyboard} hidden=${config.hardKeyboardHidden}")
        return show
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        enterLabel.value = labelFor(info)
        styleNavigationBar()
        client.connect()
        updateStyleLabel()

        // 密码、邮箱、网址和数字框直接用英文键盘
        val type = info?.inputType ?: 0
        val kind = type and InputType.TYPE_MASK_CLASS
        val numeric = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE ||
            kind == InputType.TYPE_CLASS_DATETIME
        val literal = isLiteral(type)
        english.value = numeric || literal || Prefs(this).english
        page.value = if (numeric) Page.NUMBERS else Page.LETTERS
        val suggest = !numeric && !literal
        typing.start(FieldRules(suggest, suggest && type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0))
        if (english.value) loadWords()
    }

    private fun isLiteral(type: Int) = type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
        type and InputType.TYPE_MASK_VARIATION in LITERAL_VARIATIONS

    private fun showEnglish() {
        controller.cancelRecording()
        Prefs(this).english = true
        english.value = true
        page.value = Page.LETTERS
        typing.updateCaps()
        typing.refresh()
        loadWords()
    }

    private fun showVoice() {
        Prefs(this).english = false
        english.value = false
        updateStyleLabel()
    }

    private fun loadWords() {
        if (words != null || loadingWords) return
        loadingWords = true
        scope.launch {
            words = withContext(Dispatchers.IO) { assets.open("en_words.dat").use { WordList.load(it) } }
            typing.refresh()
        }
    }

    private fun updateStyleLabel() {
        val prefs = Prefs(this)
        styleLabel.value = if (!prefs.polishEnabled) null else getString(
            when (prefs.preset) {
                Preset.MEDIUM -> R.string.style_medium
                Preset.CUSTOM -> R.string.style_custom
                else -> R.string.style_light
            },
        )
    }

    /** 在键盘上轮换整理方式；没写自定义提示词时跳过它。 */
    private fun nextStyle() {
        val prefs = Prefs(this)
        val choices = Preset.keyboard.filter { it != Preset.CUSTOM || prefs.customPrompt.isNotBlank() }
        prefs.preset = choices[(choices.indexOf(prefs.preset) + 1) % choices.size]
        updateStyleLabel()
    }

    private fun moveCursor(steps: Int) {
        val key = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(key) }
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
        if (english.value) typing.refresh()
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

    // TypingEditor

    override fun before(length: Int) =
        currentInputConnection?.getTextBeforeCursor(length, 0)?.toString().orEmpty()

    override fun delete(length: Int) {
        currentInputConnection?.deleteSurroundingText(length, 0)
    }

    override fun backspace() = sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)

    override fun wantsCaps(): Boolean {
        val type = currentInputEditorInfo?.inputType ?: return false
        return (currentInputConnection?.getCursorCapsMode(type) ?: 0) != 0
    }

    // 按键

    private fun press() {
        when {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                controller.showMessage(getString(R.string.voice_need_permission))
            !ModelStore.isAsrReady(this) -> controller.showMessage(getString(R.string.voice_need_model))
            else -> controller.press(polish = polishRequest())
        }
    }

    private fun polishRequest(): PolishRequest? {
        val prefs = Prefs(this)
        if (!prefs.polishEnabled) return null
        // 网址、邮箱、密码和数字框不做整理
        val type = currentInputEditorInfo?.inputType ?: 0
        if (type != 0 && (type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT || isLiteral(type))) return null
        return PolishRequest(prefs.preset, prefs.customPrompt)
    }

    private fun action(info: EditorInfo?): Int {
        val options = info?.imeOptions ?: return EditorInfo.IME_ACTION_NONE
        if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return EditorInfo.IME_ACTION_NONE
        return options and EditorInfo.IME_MASK_ACTION
    }

    private fun labelFor(info: EditorInfo?) = getString(
        when (action(info)) {
            EditorInfo.IME_ACTION_SEND -> R.string.enter_send
            EditorInfo.IME_ACTION_SEARCH -> R.string.enter_search
            EditorInfo.IME_ACTION_GO -> R.string.enter_go
            EditorInfo.IME_ACTION_NEXT -> R.string.enter_next
            EditorInfo.IME_ACTION_DONE -> R.string.enter_done
            else -> R.string.enter_newline
        },
    )

    private fun enter() {
        val action = action(currentInputEditorInfo)
        if (action in EDITOR_ACTIONS) {
            currentInputConnection?.performEditorAction(action)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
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
        val EDITOR_ACTIONS = setOf(
            EditorInfo.IME_ACTION_SEND,
            EditorInfo.IME_ACTION_SEARCH,
            EditorInfo.IME_ACTION_GO,
            EditorInfo.IME_ACTION_NEXT,
            EditorInfo.IME_ACTION_DONE,
        )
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
