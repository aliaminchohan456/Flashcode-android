package ai.opencode.core.ui

import ai.opencode.core.motion.Motion
import ai.opencode.core.motion.MotionPhase
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

/**
 * A pointer/keyboard selector layer drawn inside the control's own visual [shape]. Apply after the
 * control's base fill so hover, focus and press lighten or darken that exact face rather than a
 * rectangular touch-target box around it.
 *
 * When [interactionSource] is supplied it must be the one owned by the surrounding clickable or
 * pointer handler; otherwise this adds its own hover tracking for custom-gesture controls.
 */
@Composable
fun Modifier.openCodeSelectorLayer(
    shape: Shape,
    interactionSource: MutableInteractionSource? = null,
    enabled: Boolean = true,
    tint: Color = OpenCodeTheme.colors.text,
): Modifier {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val target = when {
        !enabled -> 0f
        pressed -> 0.16f
        focused -> 0.14f
        hovered -> 0.09f
        else -> 0f
    }
    val alpha by animateFloatAsState(target, Motion.microIn.animation(MotionPhase.Enter), label = "selectorLayer")
    val tracking = if (interactionSource == null) Modifier.hoverable(source, enabled = enabled) else Modifier
    return then(tracking).then(if (alpha > 0.001f) Modifier.background(tint.copy(alpha = alpha), shape) else Modifier)
}
