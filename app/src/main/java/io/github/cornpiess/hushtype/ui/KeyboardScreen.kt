package io.github.cornpiess.hushtype.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cornpiess.hushtype.R
import io.github.cornpiess.hushtype.session.HINT_IDLE
import io.github.cornpiess.hushtype.session.Phase
import io.github.cornpiess.hushtype.session.VoiceUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    val switchKeyboard: () -> Unit,
    val hide: () -> Unit,
    val openSettings: () -> Unit,
)

private val PUNCTUATION = listOf("，", "。", "？", "！", "、", "：", "；", "…", "“", "”", "（", "）", "《", "》", "@", "#")
private val EMOJI = listOf("😀", "😂", "🥹", "😊", "😍", "🤔", "😅", "😭", "👍", "👌", "🙏", "👏", "❤️", "🔥", "🎉", "✅")

@Composable
fun KeyboardScreen(state: VoiceUiState, enterLabel: String, actions: KeyboardActions) {
    // 语音输入进行中时禁用编辑键，避免打断正在替换的文字
    val idle = state.phase == Phase.IDLE
    var symbols by rememberSaveable { mutableStateOf(false) }
    // 抬高底部，避开系统的收起和切换输入法按钮；部分系统报告的高度偏小
    val navigation = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = max(navigation, 48.dp) + 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = actions.openSettings) { Text("设置") }
                Text(
                    text = state.message,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = actions.hide) { Text("收起") }
            }
            // 固定高度，两种撤销各占一侧，出现和消失时键盘不跳动
            Box(Modifier.fillMaxWidth().height(MIDDLE_HEIGHT)) {
                if (symbols && idle) {
                    SymbolPanel(actions.type)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.height(40.dp)) {
                            if (state.canRestoreRaw) {
                                OutlinedButton(onClick = actions.restoreRaw, enabled = idle) { Text("恢复原话") }
                            }
                            Spacer(Modifier.weight(1f))
                            if (state.canUndoClear) {
                                OutlinedButton(onClick = actions.undoClear, enabled = idle) { Text("撤销清空") }
                            }
                        }
                        TalkButton(state.phase, actions)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Key(Modifier.weight(1f), onClick = actions.switchKeyboard) {
                    Icon(painterResource(R.drawable.ic_globe), contentDescription = "切换输入法")
                }
                Key(Modifier.weight(1f), idle, onClick = { symbols = !symbols }) {
                    Text(if (symbols) "语音" else "符号", maxLines = 1)
                }
                Key(Modifier.weight(2f), idle, onClick = { actions.type(" ") }) { Text("空格") }
                DeleteKey(Modifier.weight(1.2f), idle, actions)
                Key(Modifier.weight(1.3f), idle, filled = true, onClick = actions.enter) {
                    Text(enterLabel, maxLines = 1)
                }
            }
        }
    }
}

private val MIDDLE_HEIGHT = 144.dp

@Composable
private fun SymbolPanel(type: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        (PUNCTUATION.chunked(8) + EMOJI.chunked(8)).forEach { row ->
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
private fun KeySurface(modifier: Modifier, enabled: Boolean, filled: Boolean, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (filled) colors.primary else colors.surface,
        contentColor = when {
            !enabled -> colors.outline
            filled -> colors.onPrimary
            else -> colors.onSurface
        },
        border = if (filled) null else BorderStroke(1.dp, colors.outlineVariant),
        modifier = modifier.height(48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun Key(
    modifier: Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val action by rememberUpdatedState(onClick)
    val active by rememberUpdatedState(enabled)
    val haptics = LocalHapticFeedback.current
    val pressable = modifier
        .semantics {
            role = Role.Button
            this.onClick { if (active) action(); true }
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown().consume()
                if (!active) return@awaitEachGesture
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (waitForUpOrCancellation() != null) action()
            }
        }
    KeySurface(pressable, enabled, filled, content)
}

private enum class Swipe { NONE, CLEAR, RESTORE }

/** 点按删一个字，长按连删；上滑清空，下滑找回。 */
@Composable
private fun DeleteKey(modifier: Modifier, enabled: Boolean, actions: KeyboardActions) {
    val current by rememberUpdatedState(actions)
    val active by rememberUpdatedState(enabled)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val gestures = modifier
        .semantics {
            role = Role.Button
            this.onClick { if (active) current.delete(); true }
        }
        .pointerInput(Unit) {
            val distance = 36.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                if (!active) return@awaitEachGesture
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                var swipe = Swipe.NONE
                var repeated = false
                val repeating = scope.launch {
                    delay(400)
                    repeated = true
                    while (true) {
                        current.delete()
                        delay(50)
                    }
                }
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.first()
                        change.consume()
                        if (!change.pressed) break
                        val dy = change.position.y - down.position.y
                        val next = when {
                            repeated -> Swipe.NONE
                            dy < -distance -> Swipe.CLEAR
                            dy > distance -> Swipe.RESTORE
                            else -> Swipe.NONE
                        }
                        if (next != swipe) {
                            swipe = next
                            if (next != Swipe.NONE) repeating.cancel()
                            current.hint(
                                when (next) {
                                    Swipe.CLEAR -> "松手清空"
                                    Swipe.RESTORE -> "松手找回清空的内容"
                                    Swipe.NONE -> HINT_IDLE
                                },
                            )
                        }
                    }
                    when (swipe) {
                        Swipe.CLEAR -> current.clear()
                        Swipe.RESTORE -> current.undoClear()
                        Swipe.NONE -> if (!repeated) current.delete()
                    }
                    if (swipe != Swipe.NONE) current.hint(HINT_IDLE)
                } finally {
                    repeating.cancel()
                }
            }
        }
    KeySurface(gestures, enabled, filled = false) {
        Icon(painterResource(R.drawable.ic_backspace), contentDescription = "删除，上滑清空")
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
            .height(84.dp)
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
                    Phase.RECORDING -> "正在听  %d:%02d".format(seconds / 60, seconds % 60)
                    Phase.PROCESSING -> "请稍候…"
                    Phase.IDLE -> "按住说话"
                },
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}
