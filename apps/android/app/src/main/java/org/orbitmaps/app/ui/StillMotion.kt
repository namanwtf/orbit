package org.orbitmaps.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.orbitmaps.app.ui.theme.LocalReduceMotion

/**
 * [AnimatedVisibility], or a plain `if` while the system removes animations
 * ([LocalReduceMotion]): with every spec a snap there is nothing to show, and
 * the content must not wait on a transition to appear or go (the e2e
 * emulator runs with all animation scales at 0).
 */
@Composable
fun MotionVisibility(
    visible: Boolean,
    enter: EnterTransition,
    exit: ExitTransition,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (LocalReduceMotion.current) {
        if (visible) Box(modifier) { content() }
    } else {
        AnimatedVisibility(visible, modifier, enter = enter, exit = exit) { content() }
    }
}

/**
 * [AnimatedContent], or the [targetState]'s content drawn at once while the
 * system removes animations (see [MotionVisibility]). [content] gets whether
 * its state is the one coming in (`false` for an outgoing one still fading
 * out), so only the incoming content takes Back or marks the sheet.
 */
@Composable
fun <S> MotionContent(
    targetState: S,
    modifier: Modifier = Modifier,
    contentKey: (S) -> Any? = { it },
    contentAlignment: Alignment = Alignment.TopStart,
    label: String = "MotionContent",
    transitionSpec: AnimatedContentTransitionScope<S>.() -> ContentTransform,
    content: @Composable (state: S, incoming: Boolean) -> Unit,
) {
    if (LocalReduceMotion.current) {
        Box(modifier, contentAlignment = contentAlignment) {
            key(contentKey(targetState)) { content(targetState, true) }
        }
    } else {
        AnimatedContent(targetState, modifier, transitionSpec, contentAlignment, label, contentKey) { s ->
            content(s, transition.targetState == EnterExitState.Visible)
        }
    }
}
