package io.github.cornpiess.hushtype.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.windowInsetsPadding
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
import io.github.cornpiess.hushtype.session.Phase
import io.github.cornpiess.hushtype.session.VoiceUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class KeyboardActions(
    val press: () -> Unit,
    val release: (cancel: Boolean) -> Unit,
    val drag: (inCancelZone: Boolean) -> Unit,
    val undo: () -> Unit,
    val clear: () -> Unit,
    val type: (String) -> Unit,
    val delete: () -> Unit,
    val enter: () -> Unit,
    val switchKeyboard: () -> Unit,
    val hide: () -> Unit,
    val openSettings: () -> Unit,
)

@Composable
fun KeyboardScreen(state: VoiceUiState, enterLabel: String, actions: KeyboardActions) {
    // 语音输入进行中时禁用编辑键，避免打断正在替换的文字
    val idle = state.phase == Phase.IDLE
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 8.dp, vertical = 6.dp),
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
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("，", "。", "？", "！").forEach { mark ->
                    Key(mark, Modifier.weight(1f), idle) { actions.type(mark) }
                }
                val undo = state.undoLabel
                if (undo != null) Key(undo, Modifier.weight(2f), idle, onClick = actions.undo)
                else Key("清空", Modifier.weight(2f), idle, onClick = actions.clear)
            }
            TalkButton(state.phase, actions)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Key("切换", Modifier.weight(1f), onClick = actions.switchKeyboard)
                Key("空格", Modifier.weight(2f), idle) { actions.type(" ") }
                Key("删除", Modifier.weight(1f), idle, repeat = true, onClick = actions.delete)
                Key(enterLabel, Modifier.weight(1.3f), idle, filled = true, onClick = actions.enter)
            }
        }
    }
}

/** [repeat] 为 true 时长按连续触发。 */
@Composable
private fun Key(
    label: String,
    modifier: Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    repeat: Boolean = false,
    onClick: () -> Unit,
) {
    val action by rememberUpdatedState(onClick)
    val active by rememberUpdatedState(enabled)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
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
        modifier = modifier
            .height(46.dp)
            .semantics {
                role = Role.Button
                this.onClick { if (active) action(); true }
            }
            .pointerInput(repeat) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    if (!active) return@awaitEachGesture
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (repeat) {
                        action()
                        val repeating = scope.launch {
                            delay(400)
                            while (true) {
                                action()
                                delay(50)
                            }
                        }
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            repeating.cancel()
                        }
                    } else if (waitForUpOrCancellation() != null) {
                        action()
                    }
                }
            },
    ) {
        Box(contentAlignment = Alignment.Center) { Text(label, maxLines = 1) }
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
