package ai.opencode.feature.session

import ai.opencode.core.R as CoreR
import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.observe
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime

/** Antigravity's new-session canvas bottom, shared by the hero, scroll edge and composer chrome. */
internal val WelcomeDraftNavy = Color(0xFF0B121F)
internal val WelcomeDraftComposerFill = Color(0xFF181B25)
internal val WelcomeDraftComposerBorder = Color(0xFF2B2E39)

/** An untouched New Session: no session yet, no rows, queued input or pending request. */
internal val SessionFeature.State.isWelcomeDraft: Boolean
    get() = session == null && items.isEmpty() && queuedInputs.isEmpty() && !hasPendingRequests

/**
 * Antigravity-style empty home: the FlashCode mark glowing in the centre over a
 * near-black-to-midnight-navy canvas, a time-aware greeting with a quiet prompt below it, and the
 * composer left to the lower half. Only the empty New Session draft shows it; real sessions and
 * Catch Up previews keep their transcript.
 */
@Composable
internal fun DraftWelcomeHero(store: StoreOf<SessionFeature.State, SessionFeature.Action>, modifier: Modifier = Modifier) {
    val show by store.observe { it.isWelcomeDraft }
    if (!show) return
    val colors = OpenCodeTheme.colors
    val backdrop = if (colors.isDark) {
        Modifier.background(
            Brush.verticalGradient(
                0.0f to Color(0xFF070708),
                0.45f to Color(0xFF08090D),
                0.72f to Color(0xFF0A0E17),
                1.0f to WelcomeDraftNavy,
            ),
        )
    } else {
        Modifier
    }
    Box(modifier.fillMaxSize().then(backdrop).testTag("draft-welcome"), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxWidth().padding(top = 142.dp, start = 24.dp, end = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(Modifier.size(232.dp), contentAlignment = Alignment.Center) {
                // Antigravity's coloured glow around its mark: a soft blue bloom behind our brand mark.
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    (if (colors.isDark) Color(0xFF2F71E3).copy(alpha = 0.24f) else Color(0xFF2F71E3).copy(alpha = 0.08f)),
                                    Color(0xFF4C8DF6).copy(alpha = if (colors.isDark) 0.07f else 0.03f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )
                // The neon mark is emitted for dark glass; on the light canvas it sits on a rounded
                // black tile like the launcher icon instead of leaving a grey halo on white.
                val markModifier = if (colors.isDark) {
                    Modifier.size(120.dp)
                } else {
                    Modifier.size(132.dp).clip(RoundedCornerShape(32.dp)).background(Color(0xFF070708)).padding(6.dp)
                }
                Image(
                    painter = painterResource(CoreR.drawable.flashcode_logo),
                    contentDescription = "FlashCode",
                    modifier = markModifier,
                )
            }
            Text(
                welcomeGreeting(),
                style = OpenCodeTextStyles.largeTitle.copy(
                    fontSize = 32.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                ),
                color = colors.strongText,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.session_home_subtitle),
                style = OpenCodeTextStyles.callout,
                color = colors.secondaryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun welcomeGreeting(): String {
    val hour = LocalTime.now().hour
    val greeting = when {
        hour in 5..11 -> R.string.session_home_greeting_morning
        hour in 12..16 -> R.string.session_home_greeting_afternoon
        else -> R.string.session_home_greeting_evening
    }
    return stringResource(greeting)
}
