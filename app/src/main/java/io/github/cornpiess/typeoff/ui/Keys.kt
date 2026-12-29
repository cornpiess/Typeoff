package io.github.cornpiess.typeoff.ui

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
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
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
import kotlin.math.abs

val KEY_HEIGHT = 46.dp

/** 三种键盘共用的背景和边距。底部抬高，避开系统的收起和切换按钮。 */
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
    height: Dp = KEY_HEIGHT,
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
        border = if (filled) null else BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = modifier.height(height),
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

/** [onLongClick] 不为空时长按触发它。 */
@Composable
fun Key(
    modifier: Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val action by rememberUpdatedState(onClick)
    val long by rememberUpdatedState(onLongClick)
    val active by rememberUpdatedState(enabled)
    val haptics = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    val pressable = modifier
        .semantics {
            role = Role.Button
            this.onClick { if (active) action(); true }
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown().consume()
                if (!active) return@awaitEachGesture
                pressed = true
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                try {
                    var finished = false
                    val held = long
                    val up = if (held == null) {
                        waitForUpOrCancellation().also { finished = true }
                    } else {
                        withTimeoutOrNull(400) { waitForUpOrCancellation().also { finished = true } }
                    }
                    if (!finished && held != null) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        held()
                        waitForUpOrCancellation()
                    } else if (up != null) {
                        action()
                    }
                } finally {
                    pressed = false
                }
            }
        }
    KeySurface(pressable, enabled, filled, pressed, content = content)
}

enum class Swipe { NONE, CLEAR, RESTORE }

/** 点按删一个字，长按连删；任何时候上滑清空、下滑撤回（交互参考常见中文输入法）。 */
@Composable
fun DeleteKey(
    modifier: Modifier,
    enabled: Boolean,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    onRestore: () -> Unit,
    onSwipe: (Swipe) -> Unit,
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
            val distance = 32.dp.toPx()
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
                        delay(60)
                    }
                }
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.first()
                        change.consume()
                        if (!change.pressed) break
                        val dy = change.position.y - down.position.y
                        val next = when {
                            dy < -distance -> Swipe.CLEAR
                            dy > distance -> Swipe.RESTORE
                            else -> Swipe.NONE
                        }
                        if (next != swipe) {
                            swipe = next
                            if (next != Swipe.NONE) {
                                repeating.cancel()
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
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
    KeySurface(gestures, enabled) {
        Icon(painterResource(R.drawable.ic_backspace), contentDescription = stringResource(R.string.key_delete))
    }
}

/** 点按空格；左右滑动移动光标；按住不动直接说话。 */
@Composable
fun SpaceKey(
    modifier: Modifier,
    label: String,
    onSpace: () -> Unit,
    onCursor: (steps: Int) -> Unit,
    onTalkStart: () -> Unit,
    onTalkDrag: (cancel: Boolean) -> Unit,
    onTalkEnd: (cancel: Boolean) -> Unit,
) {
    val space by rememberUpdatedState(onSpace)
    val cursor by rememberUpdatedState(onCursor)
    val start by rememberUpdatedState(onTalkStart)
    val drag by rememberUpdatedState(onTalkDrag)
    val end by rememberUpdatedState(onTalkEnd)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val gestures = modifier
        .semantics {
            role = Role.Button
            this.onClick { space(); true }
        }
        .pointerInput(Unit) {
            val step = 12.dp.toPx()
            val cancelDistance = 48.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                var origin = down.position.x
                var moved = false
                var talking = false
                var cancel = false
                val hold = scope.launch {
                    delay(350)
                    talking = true
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    start()
                }
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.first()
                        change.consume()
                        if (!change.pressed) break
                        if (talking) {
                            cancel = change.position.y < -cancelDistance
                            drag(cancel)
                            continue
                        }
                        val distance = change.position.x - origin
                        // 第一下需要滑得更远，避免误触
                        if (abs(distance) >= if (moved) step else step * 2) {
                            hold.cancel()
                            val steps = (distance / step).toInt()
                            cursor(steps)
                            origin += steps * step
                            moved = true
                        }
                    }
                    if (!talking && !moved) space()
                } finally {
                    hold.cancel()
                    if (talking) end(cancel)
                }
            }
        }
    KeySurface(gestures) {
        Text(label, color = MaterialTheme.colorScheme.outline, maxLines = 1)
    }
}
