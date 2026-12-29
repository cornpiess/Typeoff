package io.github.cornpiess.typeoff.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.ai.Preset
import io.github.cornpiess.typeoff.english.Shift
import io.github.cornpiess.typeoff.english.TypingState
import io.github.cornpiess.typeoff.pinyin.Candidate
import io.github.cornpiess.typeoff.pinyin.PinyinState
import io.github.cornpiess.typeoff.session.Phase
import io.github.cornpiess.typeoff.session.VoiceUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Mode { VOICE, CHINESE, ENGLISH }

enum class Page { LETTERS, NUMBERS, SYMBOLS }

data class KeyboardState(
    val mode: Mode,
    val voice: VoiceUiState,
    val typing: TypingState,
    val pinyin: PinyinState,
    val page: Page,
    val enterLabel: String,
    /** null 表示整理已关闭。 */
    val style: Preset?,
    val hasCustomStyle: Boolean,
)

class KeyboardActions(
    val press: () -> Unit,
    val release: (cancel: Boolean) -> Unit,
    val drag: (inCancelZone: Boolean) -> Unit,
    val restoreRaw: () -> Unit,
    val undoClear: () -> Unit,
    val delete: () -> Unit,
    val clear: () -> Unit,
    val restore: () -> Unit,
    val letter: (String) -> Unit,
    val alternate: (String) -> Unit,
    val symbol: (String) -> Unit,
    val space: () -> Unit,
    val enter: () -> Unit,
    val cursor: (steps: Int) -> Unit,
    val shift: () -> Unit,
    val page: (Page) -> Unit,
    val pickWord: (String) -> Unit,
    val pickCandidate: (Candidate) -> Unit,
    val nextMode: () -> Unit,
    val systemPicker: () -> Unit,
    val style: (Preset?) -> Unit,
    val openNotes: () -> Unit,
    val openSettings: () -> Unit,
    val hide: () -> Unit,
)

private val TOOLBAR_HEIGHT = 44.dp
private val BODY_HEIGHT = 208.dp // 四行按键加三个间距
private val GAP = 5.dp
private const val DIGITS = "1234567890"

private val SYMBOLS = listOf(
    "，", "。", "？", "！", "、", "：", "；", "…",
    "“", "”", "（", "）", "《", "》", "@", "#",
    "😀", "😂", "🥹", "😊", "😍", "🤔", "😅", "😭",
    "👍", "👌", "🙏", "👏", "❤️", "🔥", "🎉", "✅",
)

@Composable
fun Keyboard(state: KeyboardState, actions: KeyboardActions) {
    var menu by remember { mutableStateOf(false) }
    var symbols by remember { mutableStateOf(false) }
    var deleteHint by remember { mutableStateOf<String?>(null) }
    val idle = state.voice.phase == Phase.IDLE
    val clearHint = stringResource(R.string.key_release_clear)
    val restoreHint = stringResource(R.string.key_release_restore)
    val onSwipe: (Swipe) -> Unit = {
        deleteHint = when (it) {
            Swipe.CLEAR -> clearHint
            Swipe.RESTORE -> restoreHint
            Swipe.NONE -> null
        }
    }
    KeyboardFrame {
        Toolbar(state, actions, deleteHint, menuOpen = menu) {
            menu = !menu
            symbols = false
        }
        Column(Modifier.fillMaxWidth().height(BODY_HEIGHT), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                symbols -> SymbolPanel(actions.symbol) { symbols = false }
                menu -> MenuPanel(state, actions, openSymbols = { symbols = true; menu = false }) { menu = false }
                state.mode == Mode.VOICE -> VoiceBody(state, actions, idle, onSwipe)
                else -> LetterBody(state, actions, onSwipe)
            }
        }
    }
}

/** 左侧功能入口，中间按情况显示候选词、建议或状态，右侧收起。 */
@Composable
private fun Toolbar(state: KeyboardState, actions: KeyboardActions, hint: String?, menuOpen: Boolean, toggleMenu: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(TOOLBAR_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
        val composing = state.mode == Mode.CHINESE && state.pinyin.buffer.isNotEmpty()
        if (composing) {
            Candidates(state.pinyin, actions.pickCandidate)
            return@Row
        }
        IconButton(onClick = toggleMenu) {
            Icon(
                painterResource(R.drawable.ic_grid),
                contentDescription = stringResource(R.string.key_menu),
                tint = if (menuOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val idle = state.voice.phase == Phase.IDLE
        val message = hint ?: state.voice.message.takeIf { !idle }
        val suggestions = if (state.mode == Mode.ENGLISH) state.typing.suggestions else emptyList()
        if (message == null && suggestions.isNotEmpty()) {
            suggestions.forEachIndexed { index, word ->
                if (index > 0) VerticalDivider(Modifier.height(20.dp))
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable { actions.pickWord(word) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(word, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else if (message == null && (state.voice.canRestoreRaw || state.voice.canUndoClear)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
                if (state.voice.canRestoreRaw) {
                    TextButton(onClick = actions.restoreRaw) { Text(stringResource(R.string.key_restore_raw)) }
                }
                if (state.voice.canUndoClear) {
                    TextButton(onClick = actions.undoClear) { Text(stringResource(R.string.key_undo_clear)) }
                }
            }
        } else {
            // 空闲时只在语音界面显示识别结果类的提示
            val idleText = stringResource(R.string.voice_idle)
            val note = message ?: state.voice.message.takeIf { state.mode == Mode.VOICE && it != idleText }
            Text(
                note.orEmpty(),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = actions.hide) {
            Icon(
                painterResource(R.drawable.ic_collapse),
                contentDescription = stringResource(R.string.key_hide),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Candidates(pinyin: PinyinState, pick: (Candidate) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(pinyin.buffer) { list.scrollToItem(0) }
    Column(Modifier.fillMaxWidth()) {
        Text(
            pinyin.buffer,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 10.dp),
        )
        LazyRow(state = list, modifier = Modifier.fillMaxWidth()) {
            items(pinyin.candidates) { candidate ->
                Text(
                    candidate.word,
                    fontSize = 20.sp,
                    modifier = Modifier.clickable { pick(candidate) }.padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun VoiceBody(state: KeyboardState, actions: KeyboardActions, idle: Boolean, onSwipe: (Swipe) -> Unit) {
    Box(Modifier.fillMaxWidth().height(BODY_HEIGHT - KEY_HEIGHT - 8.dp), contentAlignment = Alignment.Center) {
        TalkPill(state.voice.phase, actions)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GlobeKey(Modifier.weight(1f), idle, actions)
        Key(Modifier.weight(1f), idle, onClick = { actions.symbol("，") }) { Text("，", fontSize = 20.sp) }
        SpaceKey(
            Modifier.weight(2.6f), stringResource(R.string.key_space), actions.space, actions.cursor,
            actions.press, actions.drag, actions.release,
        )
        Key(Modifier.weight(1f), idle, onClick = { actions.symbol("。") }) { Text("。", fontSize = 20.sp) }
        DeleteKey(Modifier.weight(1.1f), idle, actions.delete, actions.clear, actions.restore, onSwipe)
        Key(Modifier.weight(1.4f), idle, filled = true, onClick = actions.enter) { Text(state.enterLabel, maxLines = 1) }
    }
}

@Composable
private fun GlobeKey(modifier: Modifier, enabled: Boolean, actions: KeyboardActions) {
    Key(modifier, enabled, onLongClick = actions.systemPicker, onClick = actions.nextMode) {
        Icon(painterResource(R.drawable.ic_globe), contentDescription = stringResource(R.string.key_switch))
    }
}

@Composable
private fun TalkPill(phase: Phase, actions: KeyboardActions) {
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(actions)
    val recording = phase == Phase.RECORDING
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(recording) {
        seconds = 0
        while (recording) {
            delay(1000)
            seconds++
        }
    }
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (recording) colors.surface else colors.primary,
        contentColor = if (recording) colors.onSurface else colors.onPrimary,
        border = if (recording) BorderStroke(2.dp, colors.primary) else null,
        modifier = Modifier
            .width(if (recording) 240.dp else 200.dp)
            .height(64.dp)
            .semantics { role = Role.Button }
            .pointerInput(Unit) {
                val cancelDistance = 48.dp.toPx()
                awaitEachGesture {
                    awaitFirstDown().consume()
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    current.press()
                    var cancel = false
                    var released = false
                    try {
                        while (!released) {
                            val change = awaitPointerEvent().changes.first()
                            cancel = change.position.y < -cancelDistance
                            released = !change.pressed
                            if (!released) current.drag(cancel)
                            change.consume()
                        }
                    } finally {
                        // 手势被系统打断时按取消处理
                        current.release(!released || cancel)
                    }
                }
            },
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (phase == Phase.IDLE) {
                Icon(painterResource(R.drawable.ic_voice), contentDescription = null, Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                when (phase) {
                    Phase.RECORDING -> stringResource(R.string.key_listening) + "  %d:%02d".format(seconds / 60, seconds % 60)
                    Phase.PROCESSING -> stringResource(R.string.key_wait)
                    Phase.IDLE -> stringResource(R.string.key_hold)
                },
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

/** 整理方式和不常用的入口收在这里，键盘主界面保持干净。 */
@Composable
private fun MenuPanel(state: KeyboardState, actions: KeyboardActions, openSymbols: () -> Unit, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.style_title), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val options = listOfNotNull(
                null to R.string.style_off,
                Preset.LIGHT to R.string.style_light,
                Preset.MEDIUM to R.string.style_medium,
                (Preset.CUSTOM to R.string.style_custom).takeIf { state.hasCustomStyle },
            )
            options.forEach { (preset, label) ->
                FilterChip(
                    selected = state.style == preset,
                    onClick = { actions.style(preset) },
                    label = { Text(stringResource(label)) },
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val tile = Modifier.weight(1f)
            Key(tile, onClick = openSymbols) { Text(stringResource(R.string.menu_symbols), maxLines = 1) }
            Key(tile, onClick = { close(); actions.openNotes() }) { Text(stringResource(R.string.notes_memos), maxLines = 1) }
            Key(tile, onClick = { close(); actions.openSettings() }) { Text(stringResource(R.string.key_settings), maxLines = 1) }
            Key(tile, onClick = close) { Text(stringResource(R.string.back), maxLines = 1) }
        }
    }
}

@Composable
private fun SymbolPanel(type: (String) -> Unit, close: () -> Unit) {
    Column(
        Modifier.height(BODY_HEIGHT - KEY_HEIGHT - 8.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SYMBOLS.chunked(8).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { symbol ->
                    Surface(
                        onClick = { type(symbol) },
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) { Text(symbol, fontSize = 20.sp) }
                    }
                }
            }
        }
    }
    Key(Modifier.fillMaxWidth(), onClick = close) { Text(stringResource(R.string.back)) }
}

@Composable
private fun LetterBody(state: KeyboardState, actions: KeyboardActions, onSwipe: (Swipe) -> Unit) {
    val chinese = state.mode == Mode.CHINESE
    val upper = !chinese && state.typing.shift != Shift.OFF
    val delete: @Composable (Modifier) -> Unit = {
        DeleteKey(it, true, actions.delete, actions.clear, actions.restore, onSwipe)
    }
    when (state.page) {
        Page.LETTERS -> {
            Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                "qwertyuiop".forEachIndexed { index, c ->
                    LetterKey(c.toString(), upper, DIGITS[index].toString(), actions, Modifier.weight(1f))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                Spacer(Modifier.weight(0.5f))
                "asdfghjkl".forEach { LetterKey(it.toString(), upper, null, actions, Modifier.weight(1f)) }
                Spacer(Modifier.weight(0.5f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                if (chinese) {
                    // 分隔音节：xi'an
                    Key(Modifier.weight(1.5f), onClick = { actions.letter("'") }) { Text("分词", maxLines = 1) }
                } else {
                    Key(Modifier.weight(1.5f), filled = state.typing.shift == Shift.LOCK, onClick = actions.shift) {
                        Text(if (state.typing.shift == Shift.LOCK) "⇪" else if (upper) "⬆" else "⇧", fontSize = 20.sp)
                    }
                }
                "zxcvbnm".forEach { LetterKey(it.toString(), upper, null, actions, Modifier.weight(1f)) }
                delete(Modifier.weight(1.5f))
            }
        }
        Page.NUMBERS -> SymbolRows(
            if (chinese) listOf("1234567890", "-/：；（）¥@“”", "。，、？！…~") else listOf("1234567890", "@#\$_&-+()/", "*\"':;!?"),
            "=\\<", Page.SYMBOLS, actions, delete,
        )
        Page.SYMBOLS -> SymbolRows(
            listOf("【】{}#%^*+=", "_\\|~《》$€£•", "&<>「」·"),
            "123", Page.NUMBERS, actions, delete,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
        val letters = state.page == Page.LETTERS
        Key(Modifier.weight(1.4f), onClick = { actions.page(if (letters) Page.NUMBERS else Page.LETTERS) }) {
            Text(if (letters) "123" else "ABC")
        }
        GlobeKey(Modifier.weight(1f), true, actions)
        val comma = if (chinese) "，" else ","
        val period = if (chinese) "。" else "."
        Key(Modifier.weight(1f), onClick = { actions.symbol(comma) }) { Text(comma, fontSize = 20.sp) }
        SpaceKey(
            Modifier.weight(3.6f), if (chinese) "中文" else "English", actions.space, actions.cursor,
            actions.press, actions.drag, actions.release,
        )
        Key(Modifier.weight(1f), onClick = { actions.symbol(period) }) { Text(period, fontSize = 20.sp) }
        Key(Modifier.weight(1.6f), filled = true, onClick = actions.enter) { Text(state.enterLabel, maxLines = 1) }
    }
}

@Composable
private fun SymbolRows(
    rows: List<String>,
    switchLabel: String,
    target: Page,
    actions: KeyboardActions,
    delete: @Composable (Modifier) -> Unit,
) {
    rows.take(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
            row.forEach { SymbolKey(it.toString(), actions, Modifier.weight(1f)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
        Key(Modifier.weight(1.5f), onClick = { actions.page(target) }) { Text(switchLabel) }
        rows[2].forEach { SymbolKey(it.toString(), actions, Modifier.weight(1f)) }
        delete(Modifier.weight(1.5f))
    }
}

@Composable
private fun SymbolKey(symbol: String, actions: KeyboardActions, modifier: Modifier) {
    Key(modifier, onClick = { actions.symbol(symbol) }) { Text(symbol, fontSize = 20.sp) }
}

/** 按下即出字，快速连打时顺序不会乱；长按换成备用字符。 */
@Composable
private fun LetterKey(letter: String, upper: Boolean, alternate: String?, actions: KeyboardActions, modifier: Modifier) {
    val current by rememberUpdatedState(actions)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    val gestures = modifier
        .semantics { role = Role.Button }
        .pointerInput(letter) {
            awaitEachGesture {
                awaitFirstDown().consume()
                pressed = true
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                current.letter(letter)
                val longPress = alternate?.let {
                    scope.launch {
                        delay(350)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        current.alternate(it)
                    }
                }
                try {
                    do {
                        val change = awaitPointerEvent().changes.first()
                        change.consume()
                    } while (change.pressed)
                } finally {
                    longPress?.cancel()
                    pressed = false
                }
            }
        }
    KeySurface(gestures, pressed = pressed) {
        Text(if (upper) letter.uppercase() else letter, fontSize = 22.sp)
        if (alternate != null) {
            Box(Modifier.fillMaxHeight().width(30.dp), contentAlignment = Alignment.TopEnd) {
                Text(alternate, fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}
