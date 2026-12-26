package ai.opencode.feature.composer.modelpicker

import ai.opencode.core.motion.Motion
import ai.opencode.core.motion.MotionRollDirection
import ai.opencode.core.motion.MotionTransition
import ai.opencode.core.motion.rememberReduceMotion
import ai.opencode.core.ui.AppTheme
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.excludedFromDrawerPan
import ai.opencode.core.ui.openCodeSelectorLayer
import ai.opencode.core.ui.openCodeTapTarget
import ai.opencode.feature.composer.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * One Picker's composer chip, styled after Antigravity's round model capsule: a raised graphite
 * pill with a blue-teal sparkle, the compact model name in bright type and its chosen reasoning
 * level beside it in muted secondary type (for example "DeepSeek V4.1 Max"). The full name stays in
 * TalkBack; no chevron is drawn because the whole capsule is the picker target.
 *
 * A tap opens One Picker. The name rolls (a few dp of travel, a slight scale and blur) only when
 * [ModelKey] changes, so a level change rolls the word alone, and the chip's width eases with them;
 * neither animates while the picker is shown. Its root-dp frame goes to
 * [OnePickerController.chipFrame].
 *
 * TalkBack: one "Choose model" button whose value is the name and level; on an adjustable model it
 * is also a slider whose steps send [ModelPickerEvent.ModelRowLevelChanged].
 *
 * [targetDrop]: how far its target sits below its ink (the composer's `pickerTargetDrop`).
 */
@Composable
fun OnePickerChip(
    state: ModelPickerState,
    controller: OnePickerController,
    onEvent: (ModelPickerEvent) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
    targetDrop: Dp = 0.dp,
) {
    val reduceMotion = rememberReduceMotion()
    val density = LocalDensity.current
    val chooseModelDescription = stringResource(R.string.composer_model_choose_description)
    val key = OnePickerChip.ModelKey(state)
    val scale = state.currentLevelScale
    val levelLabel = state.currentChipLevelLabel
    val animates = !controller.isShown
    val model = state.currentModelInfo
    val level = state.currentLevel
    val value = listOfNotNull(key.shortName, scale?.let { ModelLevelScale.label(level) }).joinToString(", ")
    val colors = OpenCodeTheme.colors
    val chipFill = when {
        colors.isDark && colors.theme == AppTheme.OpenCode -> Color(0xFF222227)
        colors.isDark -> colors.variant.surfaceStrong.color
        else -> colors.userBubble
    }
    val chipBorder = if (colors.isDark && colors.theme == AppTheme.OpenCode) Color(0xFF2E3038) else colors.border
    val interactions = remember { MutableInteractionSource() }

    BoxWithConstraints(
        modifier
            .excludedFromDrawerPan()
            .onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInRoot()
                if (bounds.width > 0f) {
                    controller.chipFrame = Rect(
                        bounds.left / density.density,
                        bounds.top / density.density,
                        bounds.right / density.density,
                        bounds.bottom / density.density,
                    )
                }
            }
            // The target sits [targetDrop] below the ink: the chip's touch and TalkBack bounds move
            // down and its ink moves back up.
            .offset(y = targetDrop)
            .clickable(interactionSource = interactions, indication = null, enabled = isEnabled, role = Role.Button) { onOpen() }
            .openCodeTapTarget()
            .heightIn(min = 48.dp)
            .animateContentSize(if (animates) Motion.layout.animation(reduceMotion = reduceMotion) else snap())
            .clearAndSetSemantics {
                contentDescription = chooseModelDescription
                stateDescription = value
                role = Role.Button
                onClick { if (isEnabled) onOpen(); isEnabled }
                if (scale != null && model != null) {
                    val index = scale.index(level)
                    progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..(scale.count - 1).toFloat(), steps = (scale.count - 2).coerceAtLeast(0))
                    setProgress { target ->
                        val delta = target.roundToInt() - index
                        if (delta == 0) return@setProgress false
                        onEvent(ModelPickerEvent.ModelRowLevelChanged(model, scale.stepped(level, if (delta > 0) 1 else -1)))
                        true
                    }
                }
            }
            .testTag("composer-model")
            .offset(y = -targetDrop),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Antigravity's model chip: a raised capsule with a coloured mark, the model's short name in
        // bright type and its chosen reasoning level beside it in muted type. No chevron: the whole
        // capsule is the picker target.
        Row(
            Modifier
                .heightIn(min = 34.dp)
                .clip(OpenCodeShape.capsule)
                .background(chipFill)
                .openCodeSelectorLayer(OpenCodeShape.capsule, interactions, enabled = isEnabled, tint = colors.text)
                .border(1.dp, chipBorder, OpenCodeShape.capsule)
                .padding(start = 9.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(ChipGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModelChipSparkle(Modifier.size(15.dp))
            OnePickerChipRoll(key, animates, reduceMotion, label = "onePickerName", modifier = Modifier.weight(1f, fill = false)) { rolled ->
                Text(
                    compactChipName(rolled.shortName),
                    style = ChipTextStyle.copy(fontWeight = FontWeight.Bold),
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (scale != null && levelLabel != null) {
                OnePickerChipRoll(levelLabel, animates, reduceMotion, label = "onePickerLevel") { word ->
                    Text(
                        word,
                        style = ChipTextStyle,
                        color = colors.secondaryText,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** FlashCode's blue-teal model mark, echoing the coloured star on Antigravity's model capsule. */
@Composable
private fun ModelChipSparkle(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val path = Path().apply {
            moveTo(cx, 0f)
            quadraticTo(cx + w * 0.07f, cy - h * 0.09f, w, cy)
            quadraticTo(cx + w * 0.07f, cy + h * 0.09f, cx, h)
            quadraticTo(cx - w * 0.07f, cy + h * 0.09f, 0f, cy)
            quadraticTo(cx - w * 0.07f, cy - h * 0.09f, cx, 0f)
            close()
        }
        drawPath(
            path = path,
            brush = Brush.linearGradient(
                listOf(Color(0xFF4CD9FF), Color(0xFF4FD1B5), Color(0xFF4C8DF6)),
                start = Offset(0f, 0f),
                end = Offset(w, h),
            ),
        )
    }
}

/** Names [OnePickerChip]'s identity: what changes it rolls the name. */
object OnePickerChip {
    /**
     * The chip rolls its name only when the model, its label or its mark changes, never for a level
     * change or the catalogue arriving with the same label.
     */
    data class ModelKey(val id: String, val shortName: String, val icon: String) {
        constructor(state: ModelPickerState) : this(
            id = state.currentModel?.let { "${it.providerID}/${it.id}" } ?: "none",
            shortName = state.currentModelShortName,
            icon = (state.currentModel?.providerID ?: "opencode").let { providerID ->
                OnePickerProviderMark.resolvedAssetName(providerID, state.currentModelInfo?.canonicalProviderID)
                    ?: "fallback:${OnePickerProviderMark.fallbackInitial(providerID)}"
            },
        )
    }
}

private val ChipTextStyle: TextStyle get() = OpenCodeTextStyles.subheadline.copy(fontWeight = FontWeight.Medium)
private val ChipGap = 5.dp
private val ChevronSize = 11.dp

private val ChipNoiseTokens = setOf("free", "preview", "experimental", "latest", "build")
private val ChipTierTokens = setOf(
    "flash", "pro", "mini", "nano", "lite", "fast", "ultrafast", "ultra", "max", "plus", "turbo",
    "large", "medium", "small", "coder", "instruct", "chat", "thinking", "reasoning",
)

/**
 * The capsule's compact model name. Antigravity's chip pairs a short model alias with its level
 * ("Helium High"); real catalogue names can be much longer ("DeepSeek V4.1 Flash 1214 Free"), so
 * trailing build/free noise and, only while the name is still long, a trailing tier word are
 * dropped to keep room for the reasoning word beside it. The full name stays in semantics.
 */
internal fun compactChipName(raw: String): String {
    val tokens = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
    if (tokens.size <= 1) return tokens.firstOrNull().orEmpty()
    while (tokens.size > 1 && (tokens.last().lowercase() in ChipNoiseTokens || tokens.last().all { it.isDigit() || it in "-_./" })) {
        tokens.removeAt(tokens.lastIndex)
    }
    while (tokens.size > 1 && tokens.last().lowercase() in ChipTierTokens && tokens.joinToString(" ").length > 16) {
        tokens.removeAt(tokens.lastIndex)
    }
    return tokens.joinToString(" ")
}

/**
 * The incoming label rolls up from below on the frame the outgoing one rolls away
 * (`motionRoll`), its width following on `layout`; under Reduce Motion, a cross-fade. Not
 * animated ([animates] false: the picker is open) the value is swapped at once.
 */
@Composable
internal fun <T> OnePickerChipRoll(
    target: T,
    animates: Boolean,
    reduceMotion: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val density = LocalDensity.current
    AnimatedContent(
        targetState = target,
        modifier = modifier,
        transitionSpec = {
            if (!animates) {
                (fadeIn(snap()) togetherWith fadeOut(snap())).using(SizeTransform(clip = false) { _, _ -> snap() })
            } else {
                val size = SizeTransform(clip = false) { _, _ -> Motion.layout.animation(reduceMotion = reduceMotion) }
                MotionTransition.roll(MotionRollDirection.Up, reduceMotion, density).content.using(size)
            }
        },
        contentAlignment = Alignment.CenterStart,
        label = label,
    ) { value ->
        content(value)
    }
}
