package io.github.cornpiess.typeoff.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import io.github.cornpiess.typeoff.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 两种键盘共用的背景和边距。底部抬高，避开系统的收起和切换按钮。 */
@Composable
fun KeyboardFrame(content: @Composable ColumnScope.() -> Unit) {
    val navigation = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = max(navigation, 48.dp) + 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
fun KeySurface(
    modifier: Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    pressed: Boolean = false,
    height: Dp = 48.dp,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = when {
            filled -> colors.primary
            pressed -> colors.surfaceContainerHighest
            else -> colors.surface
        },
        contentColor = when {
            !enabled -> colors.outline
            filled -> colors.onPrimary
            else -> colors.onSurface
        },
        border = if (filled) null else BorderStroke(1.dp, colors.outlineVariant),
        modifier = modifier.height(height),
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
fun Key(
    modifier: Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    height: Dp = 48.dp,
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
    KeySurface(pressable, enabled, filled, height = height, content = content)
}

enum class Swipe { NONE, CLEAR, RESTORE }

/** 点按删一个字，长按连删；上滑清空，下滑找回。 */
@Composable
fun DeleteKey(
    modifier: Modifier,
    enabled: Boolean,
    height: Dp = 48.dp,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    onRestore: () -> Unit,
    onSwipe: (Swipe) -> Unit = {},
) {
    val delete by rememberUpdatedState(onDelete)
    val clear by rememberUpdatedState(onClear)
    val restore by rememberUpdatedState(onRestore)
    val preview by rememberUpdatedState(onSwipe)
    val active by rememberUpdatedState(enabled)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val gestures = modifier
        .semantics {
            role = Role.Button
            this.onClick { if (active) delete(); true }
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
                        delete()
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
                            preview(next)
                        }
                    }
                    when (swipe) {
                        Swipe.CLEAR -> clear()
                        Swipe.RESTORE -> restore()
                        Swipe.NONE -> if (!repeated) delete()
                    }
                    if (swipe != Swipe.NONE) preview(Swipe.NONE)
                } finally {
                    repeating.cancel()
                }
            }
        }
    KeySurface(gestures, enabled, height = height) {
        Icon(painterResource(R.drawable.ic_backspace), contentDescription = stringResource(R.string.key_delete))
    }
}
