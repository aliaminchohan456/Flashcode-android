package ai.opencode.feature.session

import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.observe
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Antigravity-style empty home: a quiet brand mark above one large greeting in the upper-middle of
 * the canvas, leaving the composer and starter prompts the lower half. Only the empty New Session
 * draft shows it; real sessions and Catch Up previews keep their transcript.
 */
@Composable
internal fun DraftWelcomeHero(store: StoreOf<SessionFeature.State, SessionFeature.Action>, modifier: Modifier = Modifier) {
    val show by store.observe { state ->
        state.session == null && state.items.isEmpty() && state.queuedInputs.isEmpty() && !state.hasPendingRequests
    }
    if (!show) return
    val colors = OpenCodeTheme.colors
    // Antigravity's new-session canvas: near-black overhead sinking into midnight navy at the composer.
    val backdrop = if (colors.isDark) {
        Modifier.background(
            Brush.verticalGradient(
                0.0f to Color(0xFF070708),
                0.45f to Color(0xFF08090D),
                0.72f to Color(0xFF0A0E17),
                1.0f to Color(0xFF0B121F),
            ),
        )
    } else {
        Modifier
    }
    Box(modifier.fillMaxSize().then(backdrop).testTag("draft-welcome"), contentAlignment = Alignment.TopCenter) {
        // A barely-there blue bloom gives the dark canvas depth without becoming glass.
        Box(
            Modifier
                .size(360.dp)
                .background(
                    Brush.radialGradient(
                        listOf(if (colors.isDark) Color(0xFF4C8DF6).copy(alpha = 0.08f) else Color(0xFF4C8DF6).copy(alpha = 0.07f), Color.Transparent),
                    ),
                ),
        )
        Column(
            Modifier.fillMaxWidth().padding(top = 96.dp, start = 28.dp, end = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Box(
                Modifier
                    .size(66.dp)
                    .clip(OpenCodeShape.panel)
                    .background(colors.userBubble)
                    .padding(1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(OpenCodeShape.panel)
                        .background(
                            Brush.linearGradient(
                                if (colors.isDark) listOf(Color(0xFF25262D), Color(0xFF15161B))
                                else listOf(Color(0xFFFFFFFF), Color(0xFFE9ECF1)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    OpenCodeIcon(SFSymbol.Sparkles, contentDescription = null, size = 32.dp, tint = colors.text.copy(alpha = 0.86f))
                }
            }
            Text(
                stringResource(R.string.session_home_greeting),
                style = OpenCodeTextStyles.largeTitle.copy(fontSize = 28.sp, lineHeight = 36.sp, textAlign = TextAlign.Center),
                color = colors.text,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
