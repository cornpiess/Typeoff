package io.github.cornpiess.typeoff.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.english.Shift
import io.github.cornpiess.typeoff.english.TypingState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class Page { LETTERS, NUMBERS, SYMBOLS }

class EnglishActions(
    val letter: (String) -> Unit,
    val alternate: (String) -> Unit,
    val symbol: (String) -> Unit,
    val space: () -> Unit,
    val backspace: () -> Unit,
    val pick: (String) -> Unit,
    val shift: () -> Unit,
    val cursor: (steps: Int) -> Unit,
    val page: (Page) -> Unit,
    val clear: () -> Unit,
    val undoClear: () -> Unit,
    val enter: () -> Unit,
    val voice: () -> Unit,
    val switchKeyboard: () -> Unit,
    val hide: () -> Unit,
)

private val KEY_HEIGHT = 46.dp
private val GAP = 5.dp
private const val DIGITS = "1234567890"

@Composable
fun EnglishKeyboard(
    state: TypingState,
    page: Page,
    enterLabel: String,
    canUndoClear: Boolean,
    actions: EnglishActions,
) {
    KeyboardFrame {
        SuggestionBar(state.suggestions, canUndoClear, actions)
        val upper = state.shift != Shift.OFF
        when (page) {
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
                    Key(Modifier.weight(1.5f), filled = state.shift == Shift.LOCK, height = KEY_HEIGHT, onClick = actions.shift) {
                        Text(if (state.shift == Shift.LOCK) "⇪" else if (upper) "⬆" else "⇧", fontSize = 20.sp)
                    }
                    "zxcvbnm".forEach { LetterKey(it.toString(), upper, null, actions, Modifier.weight(1f)) }
                    Backspace(Modifier.weight(1.5f), actions)
                }
            }
            Page.NUMBERS -> SymbolRows(
                listOf("1234567890", "@#\$_&-+()/", "*\"':;!?"),
                "=\\<", Page.SYMBOLS, actions,
            )
            Page.SYMBOLS -> SymbolRows(
                listOf("~`|•√π÷×¶∆", "£¢€¥^°={}\\", "%©®™[]<"),
                "123", Page.NUMBERS, actions,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
            val letters = page == Page.LETTERS
            Key(Modifier.weight(1.4f), height = KEY_HEIGHT, onClick = { actions.page(if (letters) Page.NUMBERS else Page.LETTERS) }) {
                Text(if (letters) "123" else "ABC")
            }
            Key(Modifier.weight(1f), height = KEY_HEIGHT, onClick = actions.switchKeyboard) {
                Icon(painterResource(R.drawable.ic_globe), contentDescription = stringResource(R.string.key_switch))
            }
            Key(Modifier.weight(1f), height = KEY_HEIGHT, onClick = { actions.symbol(",") }) { Text(",", fontSize = 20.sp) }
            SpaceKey(Modifier.weight(3.6f), actions)
            Key(Modifier.weight(1f), height = KEY_HEIGHT, onClick = { actions.symbol(".") }) { Text(".", fontSize = 20.sp) }
            Key(Modifier.weight(1.6f), filled = true, height = KEY_HEIGHT, onClick = actions.enter) {
                Text(enterLabel, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SuggestionBar(suggestions: List<String>, canUndoClear: Boolean, actions: EnglishActions) {
    Row(Modifier.height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = actions.voice) {
            Icon(painterResource(R.drawable.ic_voice), contentDescription = stringResource(R.string.key_voice_input))
        }
        if (suggestions.isEmpty()) {
            Spacer(Modifier.weight(1f))
            if (canUndoClear) TextButton(onClick = actions.undoClear) { Text(stringResource(R.string.key_undo_clear)) }
        } else {
            suggestions.forEachIndexed { index, word ->
                if (index > 0) VerticalDivider(Modifier.height(20.dp))
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable { actions.pick(word) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(word, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        TextButton(onClick = actions.hide) { Text(stringResource(R.string.key_hide)) }
    }
}

@Composable
private fun SymbolRows(rows: List<String>, switchLabel: String, target: Page, actions: EnglishActions) {
    rows.take(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
            row.forEach { SymbolKey(it.toString(), actions, Modifier.weight(1f)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
        Key(Modifier.weight(1.5f), height = KEY_HEIGHT, onClick = { actions.page(target) }) { Text(switchLabel) }
        rows[2].forEach { SymbolKey(it.toString(), actions, Modifier.weight(1f)) }
        Backspace(Modifier.weight(1.5f), actions)
    }
}

@Composable
private fun SymbolKey(symbol: String, actions: EnglishActions, modifier: Modifier) {
    Key(modifier, height = KEY_HEIGHT, onClick = { actions.symbol(symbol) }) { Text(symbol, fontSize = 20.sp) }
}

@Composable
private fun Backspace(modifier: Modifier, actions: EnglishActions) {
    DeleteKey(
        modifier,
        enabled = true,
        height = KEY_HEIGHT,
        onDelete = actions.backspace,
        onClear = actions.clear,
        onRestore = actions.undoClear,
    )
}

/** 按下即出字，快速连打时顺序不会乱；长按换成备用字符。 */
@Composable
private fun LetterKey(letter: String, upper: Boolean, alternate: String?, actions: EnglishActions, modifier: Modifier) {
    val current by rememberUpdatedState(actions)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    val gestures = modifier
        .semantics {
            role = Role.Button
            this.onClick { current.letter(letter); true }
        }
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
    KeySurface(gestures, pressed = pressed, height = KEY_HEIGHT) {
        Text(if (upper) letter.uppercase() else letter, fontSize = 22.sp)
        if (alternate != null) {
            Box(Modifier.fillMaxHeight().width(30.dp), contentAlignment = Alignment.TopEnd) {
                Text(alternate, fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

/** 点按输入空格；左右滑动移动光标。 */
@Composable
private fun SpaceKey(modifier: Modifier, actions: EnglishActions) {
    val current by rememberUpdatedState(actions)
    val haptics = LocalHapticFeedback.current
    val gestures = modifier
        .semantics {
            role = Role.Button
            this.onClick { current.space(); true }
        }
        .pointerInput(Unit) {
            val step = 12.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                var origin = down.position.x
                var moved = false
                while (true) {
                    val change = awaitPointerEvent().changes.first()
                    change.consume()
                    if (!change.pressed) break
                    val distance = change.position.x - origin
                    // 第一下需要滑得更远，避免误触
                    if (abs(distance) >= if (moved) step else step * 2) {
                        val steps = (distance / step).toInt()
                        current.cursor(steps)
                        origin += steps * step
                        moved = true
                    }
                }
                if (!moved) current.space()
            }
        }
    KeySurface(gestures, height = KEY_HEIGHT) {
        Text("English", color = MaterialTheme.colorScheme.outline)
    }
}
