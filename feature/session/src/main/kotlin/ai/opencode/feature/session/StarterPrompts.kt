package ai.opencode.feature.session

import ai.opencode.core.strings.localized
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

object StarterPromptTunables {
    /** Header to prompts. */
    const val headerGap = 2f

    /** Prompts to projects. */
    const val listGap = 12f
}

/**
 * The first computer's ready session: questions any project can answer from its files alone, so the
 * first send shows the agent reading and replying.
 */
val SessionFeature.State.Companion.firstSessionStarters: List<String>
    get() = listOf(
        localized(R.string.session_starter_project_purpose),
        localized(R.string.session_starter_code_tour),
        localized(R.string.session_starter_recent_changes),
    )

/** The first computer's ready session when it has no project yet, only its home folder, and no sessions. */
val SessionFeature.State.Companion.firstHomeSessionStarters: List<String>
    get() = listOf(
        localized(R.string.session_starter_get_set_up),
        localized(R.string.session_starter_what_can_you_do),
        localized(R.string.session_starter_organize_plan),
    )

/**
 * Once there's something to send, the starter prompts retire for good: erasing it doesn't bring
 * them back.
 */
val SessionFeature.State.composingRetiresStarterPrompts: Boolean
    get() = starterPrompts.isNotEmpty() && hasPromptContent

/**
 * Starter prompts above a draft's recent projects. A tap types the prompt into the composer for the
 * person to send; composing, they fade away.
 */
@Composable
fun StarterPromptList(prompts: List<String>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = OpenCodeTheme.colors
    Column(modifier.testTag("starter-prompts").padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.session_starter_prompts_title),
            style = OpenCodeTextStyles.footnote.copy(fontWeight = FontWeight.Medium),
            color = colors.secondaryText,
            modifier = Modifier.padding(start = 6.dp, bottom = 2.dp).semantics { heading() },
        )
        for (prompt in prompts) {
            Surface(
                color = colors.groupedCard,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.session_starter_prompt_pick_label)) { onPick(prompt) }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("starter-prompt"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(34.dp).background(colors.inlineCodeFill, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        OpenCodeIcon(SFSymbol.Sparkles, contentDescription = null, size = 17.dp, tint = colors.link)
                    }
                    Text(
                        prompt,
                        style = OpenCodeTextStyles.callout.copy(fontWeight = FontWeight.Medium),
                        color = colors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    OpenCodeIcon(SFSymbol.ChevronRight, contentDescription = null, size = 14.dp, tint = colors.tertiaryText)
                }
            }
        }
    }
}
