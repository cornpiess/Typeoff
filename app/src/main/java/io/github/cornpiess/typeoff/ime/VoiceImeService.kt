package io.github.cornpiess.typeoff.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.text.InputType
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
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.ai.PolishRequest
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.ai.RemoteAiClient
import io.github.cornpiess.typeoff.audio.MicRecorder
import io.github.cornpiess.typeoff.english.EnglishTyping
import io.github.cornpiess.typeoff.english.FieldRules
import io.github.cornpiess.typeoff.english.TypingEditor
import io.github.cornpiess.typeoff.english.WordList
import io.github.cornpiess.typeoff.model.ModelStore
import io.github.cornpiess.typeoff.pinyin.PinyinEngine
import io.github.cornpiess.typeoff.pinyin.PinyinInput
import io.github.cornpiess.typeoff.session.Phase
import io.github.cornpiess.typeoff.session.TextEditor
import io.github.cornpiess.typeoff.session.VoiceController
import io.github.cornpiess.typeoff.session.voiceStrings
import io.github.cornpiess.typeoff.settings.Prefs
import io.github.cornpiess.typeoff.ui.Keyboard
import io.github.cornpiess.typeoff.ui.KeyboardActions
import io.github.cornpiess.typeoff.ui.KeyboardState
import io.github.cornpiess.typeoff.ui.Mode
import io.github.cornpiess.typeoff.ui.NotesActivity
import io.github.cornpiess.typeoff.ui.Page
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

    private val mode = MutableStateFlow(Mode.VOICE)
    private val page = MutableStateFlow(Page.LETTERS)
    private val enterLabel = MutableStateFlow("")
    private val style = MutableStateFlow<Preset?>(null)

    private var words: WordList? = null
    private var engine: PinyinEngine? = null
    private var loading = mutableSetOf<String>()
    private val typing = EnglishTyping(this, { words })
    private val pinyin = PinyinInput({ engine }) { type(it) }

    /** 本次删掉的内容，下滑删除键时放回去。 */
    private val deleted = StringBuilder()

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
            undoClear = ::undoClear,
            delete = ::deleteOne,
            clear = ::clearField,
            restore = ::restoreDeleted,
            letter = ::letter,
            alternate = ::alternate,
            symbol = ::symbol,
            space = ::space,
            enter = ::enterKey,
            cursor = ::moveCursor,
            shift = typing::toggleShift,
            page = { page.value = it },
            pickWord = { deleted.clear(); typing.pick(it) },
            pickCandidate = pinyin::pick,
            nextMode = ::nextMode,
            systemPicker = { getSystemService(InputMethodManager::class.java).showInputMethodPicker() },
            style = ::chooseStyle,
            openNotes = { open(NotesActivity::class.java) },
            openSettings = { open(SettingsActivity::class.java) },
            hide = { requestHideSelf(0) },
        )
        return ComposeView(this).apply {
            setContent {
                VoiceImeTheme {
                    val voice by controller.state.collectAsStateWithLifecycle()
                    val currentMode by mode.collectAsStateWithLifecycle()
                    val typingState by typing.state.collectAsStateWithLifecycle()
                    val pinyinState by pinyin.state.collectAsStateWithLifecycle()
                    val currentPage by page.collectAsStateWithLifecycle()
                    val label by enterLabel.collectAsStateWithLifecycle()
                    val currentStyle by style.collectAsStateWithLifecycle()
                    Keyboard(
                        KeyboardState(
                            currentMode, voice, typingState, pinyinState, currentPage, label, currentStyle,
                            hasCustomStyle = Prefs(this@VoiceImeService).customPrompt.isNotBlank(),
                        ),
                        actions,
                    )
                }
            }
        }
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        enterLabel.value = labelFor(info)
        styleNavigationBar()
        client.connect()
        updateStyle()

        // 密码、邮箱、网址和数字框直接用英文键盘
        val type = info?.inputType ?: 0
        val kind = type and InputType.TYPE_MASK_CLASS
        val numeric = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE ||
            kind == InputType.TYPE_CLASS_DATETIME
        val literal = isLiteral(type)
        show(if (numeric || literal) Mode.ENGLISH else savedMode())
        page.value = if (numeric) Page.NUMBERS else Page.LETTERS
        val suggest = !numeric && !literal
        typing.start(FieldRules(suggest, suggest && type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0))
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) {
            controller.editorChanged()
            pinyin.clear()
            deleted.clear()
        }
    }

    override fun onFinishInput() {
        super.onFinishInput()
        controller.cancelRecording()
        controller.editorChanged()
        pinyin.clear()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (mode.value == Mode.ENGLISH) typing.refresh()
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
        pinyin.clear()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    }

    override fun onDestroy() {
        controller.cancelRecording()
        scope.cancel()
        client.close()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    // 键盘切换

    private fun modes() = listOfNotNull(Mode.VOICE, Mode.CHINESE.takeIf { Prefs(this).chineseKeyboard }, Mode.ENGLISH)

    private fun savedMode() =
        modes().firstOrNull { it.name == Prefs(this).keyboardMode } ?: Mode.VOICE

    private fun nextMode() {
        controller.cancelRecording()
        pinyin.finish()
        val modes = modes()
        val next = modes[(modes.indexOf(mode.value) + 1) % modes.size]
        Prefs(this).keyboardMode = next.name
        show(next)
        page.value = Page.LETTERS
    }

    private fun show(next: Mode) {
        mode.value = next
        if (next == Mode.ENGLISH) {
            typing.updateCaps()
            typing.refresh()
            load("en", { words != null }) {
                words = assets.open("en_words.dat").use { WordList.load(it) }
            }
        } else if (next == Mode.CHINESE) {
            load("zh", { engine != null }) {
                engine = assets.open("pinyin.dat").use { PinyinEngine.load(it) }
            }
        }
    }

    /** 词库在后台加载一次。 */
    private fun load(name: String, ready: () -> Boolean, work: () -> Unit) {
        if (ready() || !loading.add(name)) return
        scope.launch {
            withContext(Dispatchers.IO) { work() }
            typing.refresh()
            pinyin.refresh()
        }
    }

    // 整理方式

    private fun updateStyle() {
        val prefs = Prefs(this)
        style.value = if (prefs.polishEnabled) prefs.preset else null
    }

    private fun chooseStyle(preset: Preset?) {
        val prefs = Prefs(this)
        prefs.polishEnabled = preset != null
        if (preset != null) prefs.preset = preset
        updateStyle()
    }

    // 打字

    private fun type(text: String) {
        deleted.clear()
        currentInputConnection?.commitText(text, 1)
    }

    private fun letter(letter: String) {
        deleted.clear()
        if (mode.value == Mode.CHINESE) pinyin.type(letter) else typing.letter(letter)
    }

    private fun alternate(symbol: String) {
        if (mode.value == Mode.CHINESE) {
            pinyin.backspace()
            pinyin.punctuation(symbol)
        } else {
            typing.alternate(symbol)
        }
    }

    private fun symbol(symbol: String) {
        deleted.clear()
        when (mode.value) {
            Mode.CHINESE -> pinyin.punctuation(symbol)
            Mode.ENGLISH -> typing.symbol(symbol)
            Mode.VOICE -> type(symbol)
        }
    }

    private fun space() {
        deleted.clear()
        when (mode.value) {
            Mode.CHINESE -> pinyin.space()
            Mode.ENGLISH -> typing.space()
            Mode.VOICE -> type(" ")
        }
    }

    private fun enterKey() {
        if (mode.value == Mode.CHINESE && pinyin.enter()) return
        if (mode.value == Mode.ENGLISH) typing.finishWord("")
        val action = action(currentInputEditorInfo)
        if (action in EDITOR_ACTIONS) {
            currentInputConnection?.performEditorAction(action)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    private fun deleteOne() {
        if (mode.value == Mode.CHINESE && pinyin.backspace()) return
        val connection = currentInputConnection ?: return
        val selected = connection.getSelectedText(0)?.toString().orEmpty()
        val before = connection.getTextBeforeCursor(2, 0)?.toString().orEmpty()
        deleted.insert(
            0,
            when {
                selected.isNotEmpty() -> selected
                before.length == 2 && before[1].isLowSurrogate() -> before
                else -> before.takeLast(1)
            },
        )
        if (mode.value == Mode.ENGLISH) typing.backspace() else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    private fun clearField() {
        pinyin.clear()
        deleted.clear()
        controller.clear()
        typing.refresh()
    }

    private fun undoClear() {
        controller.undoClear()
        typing.refresh()
    }

    /** 下滑撤回：先找回清空的内容，否则放回刚才删掉的字。 */
    private fun restoreDeleted() {
        if (controller.state.value.canUndoClear) {
            undoClear()
        } else if (deleted.isNotEmpty()) {
            currentInputConnection?.commitText(deleted.toString(), 1)
            deleted.clear()
            typing.refresh()
        }
    }

    private fun moveCursor(steps: Int) {
        pinyin.finish()
        val key = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(key) }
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

    // 语音

    private fun press() {
        pinyin.finish()
        deleted.clear()
        if (controller.state.value.phase != Phase.IDLE) return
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

    private fun isLiteral(type: Int) = type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
        type and InputType.TYPE_MASK_VARIATION in LITERAL_VARIATIONS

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

    private fun open(activity: Class<*>) {
        startActivity(Intent(this, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
