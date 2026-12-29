package io.github.cornpiess.typeoff.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.cornpiess.typeoff.R
import io.github.cornpiess.typeoff.session.Phase
import io.github.cornpiess.typeoff.session.VoiceUiState
import kotlinx.coroutines.delay

class KeyboardActions(
    val press: () -> Unit,
    val release: (cancel: Boolean) -> Unit,
    val drag: (inCancelZone: Boolean) -> Unit,
    val restoreRaw: () -> Unit,
    val undoClear: () -> Unit,
    val clear: () -> Unit,
    val hint: (String) -> Unit,
    val type: (String) -> Unit,
    val delete: () -> Unit,
    val enter: () -> Unit,
    val english: () -> Unit,
    val nextStyle: () -> Unit,
    val switchKeyboard: () -> Unit,
    val hide: () -> Unit,
    val openSettings: () -> Unit,
)

private val PUNCTUATION_ZH = listOf("，", "。", "？", "！", "、", "：", "；", "…", "“", "”", "（", "）", "《", "》", "@", "#")
private val PUNCTUATION_EN = listOf(",", ".", "?", "!", "'", "\"", ":", ";", "-", "(", ")", "…", "@", "#", "&", "/")
private val EMOJI = listOf("😀", "😂", "🥹", "😊", "😍", "🤔", "😅", "😭", "👍", "👌", "🙏", "👏", "❤️", "🔥", "🎉", "✅")
private val MIDDLE_HEIGHT = 144.dp

/** [style] 为 null 表示整理已关闭。 */
@Composable
fun KeyboardScreen(state: VoiceUiState, enterLabel: String, style: String?, actions: KeyboardActions) {
    // 语音输入进行中时禁用编辑键，避免打断正在替换的文字
    val idle = state.phase == Phase.IDLE
    var symbols by rememberSaveable { mutableStateOf(false) }
    val hintClear = stringResource(R.string.key_release_clear)
    val hintRestore = stringResource(R.string.key_release_restore)
    val hintIdle = stringResource(R.string.voice_idle)
    KeyboardFrame {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = actions.openSettings) { Text(stringResource(R.string.key_settings)) }
            Text(
                text = state.message,
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = actions.hide) { Text(stringResource(R.string.key_hide)) }
        }
        // 固定高度，按钮出现和消失时键盘不跳动
        Box(Modifier.fillMaxWidth().height(MIDDLE_HEIGHT)) {
            if (symbols && idle) {
                SymbolPanel(actions.type)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (state.canRestoreRaw) {
                            OutlinedButton(onClick = actions.restoreRaw, enabled = idle) { Text(stringResource(R.string.key_restore_raw)) }
                        }
                        Spacer(Modifier.weight(1f))
                        if (style != null) TextButton(onClick = actions.nextStyle, enabled = idle) { Text("$style ▾") }
                        Spacer(Modifier.weight(1f))
                        if (state.canUndoClear) {
                            OutlinedButton(onClick = actions.undoClear, enabled = idle) { Text(stringResource(R.string.key_undo_clear)) }
                        }
                    }
                    TalkButton(state.phase, actions)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Key(Modifier.weight(1f), onClick = actions.switchKeyboard) {
                Icon(painterResource(R.drawable.ic_globe), contentDescription = stringResource(R.string.key_switch))
            }
            Key(Modifier.weight(1f), idle, onClick = actions.english) { Text("ABC", maxLines = 1) }
            Key(Modifier.weight(1f), idle, onClick = { symbols = !symbols }) {
                Text(stringResource(if (symbols) R.string.key_voice else R.string.key_symbols), maxLines = 1)
            }
            Key(Modifier.weight(1.6f), idle, onClick = { actions.type(" ") }) { Text(stringResource(R.string.key_space), maxLines = 1) }
            DeleteKey(
                Modifier.weight(1.1f),
                enabled = idle,
                onDelete = actions.delete,
                onClear = actions.clear,
                onRestore = actions.undoClear,
                onSwipe = {
                    actions.hint(
                        when (it) {
                            Swipe.CLEAR -> hintClear
                            Swipe.RESTORE -> hintRestore
                            Swipe.NONE -> hintIdle
                        },
                    )
                },
            )
            Key(Modifier.weight(1.3f), idle, filled = true, onClick = actions.enter) { Text(enterLabel, maxLines = 1) }
        }
    }
}

@Composable
private fun SymbolPanel(type: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val chinese = LocalConfiguration.current.locales[0].language == "zh"
        val punctuation = if (chinese) PUNCTUATION_ZH else PUNCTUATION_EN
        (punctuation.chunked(8) + EMOJI.chunked(8)).forEach { row ->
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
}

@Composable
private fun TalkButton(phase: Phase, actions: KeyboardActions) {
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
        border = if (recording) BorderStroke(3.dp, colors.primary) else BorderStroke(0.dp, Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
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
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = when (phase) {
                    Phase.RECORDING ->
                        stringResource(R.string.key_listening) + "  %d:%02d".format(seconds / 60, seconds % 60)
                    Phase.PROCESSING -> stringResource(R.string.key_wait)
                    Phase.IDLE -> stringResource(R.string.key_hold)
                },
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}
