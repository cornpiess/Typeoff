package io.github.voiceime.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.voiceime.session.Phase
import io.github.voiceime.session.VoiceUiState

class KeyboardActions(
    val press: () -> Unit,
    val release: (cancel: Boolean) -> Unit,
    val drag: (inCancelZone: Boolean) -> Unit,
    val undo: () -> Unit,
    val insert: () -> Unit,
    val switchKeyboard: () -> Unit,
    val delete: () -> Unit,
    val enter: () -> Unit,
)

@Composable
fun KeyboardScreen(state: VoiceUiState, actions: KeyboardActions) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = state.message,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row {
                if (state.canUndo) TextButton(onClick = actions.undo) { Text("撤销整理") }
                if (state.canInsert) TextButton(onClick = actions.insert) { Text("插入结果") }
            }
            TalkButton(state.phase, actions)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val key = Modifier.weight(1f)
                OutlinedButton(actions.switchKeyboard, key) { Text("切换键盘") }
                OutlinedButton(actions.delete, key) { Text("删除") }
                OutlinedButton(actions.enter, key) { Text("换行") }
            }
        }
    }
}

@Composable
private fun TalkButton(phase: Phase, actions: KeyboardActions) {
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(actions)
    val recording = phase == Phase.RECORDING
    Surface(
        shape = CircleShape,
        color = if (recording) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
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
        Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (recording) "正在听" else "按住说话",
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}
