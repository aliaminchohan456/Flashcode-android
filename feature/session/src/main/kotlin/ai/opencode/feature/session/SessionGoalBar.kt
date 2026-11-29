package ai.opencode.feature.session

import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeIconButton
import ai.opencode.core.ui.OpenCodeIconButtonStyle
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeSurfaces
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.server.model.OpenCodeGoal
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun SessionGoalBar(
    goal: OpenCodeGoal,
    isUpdating: Boolean,
    onOpen: () -> Unit,
    onPrimary: () -> Unit,
    onStop: () -> Unit,
) {
    val status = stringResource(
        when (goal.status) {
            OpenCodeGoal.Status.Active -> R.string.session_goal_following
            OpenCodeGoal.Status.Paused -> R.string.session_goal_paused
            OpenCodeGoal.Status.Complete -> R.string.session_goal_complete
        },
    )
    val openLabel = stringResource(R.string.session_goal_open_description)
    Surface(
        shape = OpenCodeShape.control,
        color = OpenCodeSurfaces.color,
        border = OpenCodeSurfaces.border,
        shadowElevation = OpenCodeSurfaces.raisedShadow,
        modifier = Modifier.fillMaxWidth().testTag("composer-goal-bar").semantics(mergeDescendants = true) { contentDescription = "$status. ${goal.objective}" },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpenCodeIcon(
                        symbol = when (goal.status) {
                            OpenCodeGoal.Status.Active -> SFSymbol.RecordCircle
                            OpenCodeGoal.Status.Paused -> SFSymbol.PauseFill
                            OpenCodeGoal.Status.Complete -> SFSymbol.CheckmarkCircle
                        },
                        contentDescription = null,
                        size = 14.dp,
                        tint = OpenCodeTheme.colors.accent,
                    )
                    Text(status, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText)
                }
                Text(
                    goal.objective,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (goal.status != OpenCodeGoal.Status.Complete) {
                OpenCodeIconButton(
                    symbol = if (goal.status == OpenCodeGoal.Status.Active) SFSymbol.PauseFill else SFSymbol.PlayFill,
                    contentDescription = stringResource(
                        if (goal.status == OpenCodeGoal.Status.Active) R.string.session_goal_pause_click_label else R.string.session_goal_resume_click_label,
                    ),
                    onClick = onPrimary,
                    enabled = !isUpdating,
                    size = 48.dp,
                    style = OpenCodeIconButtonStyle.Standard,
                    modifier = Modifier.size(48.dp),
                )
            }
            OpenCodeIconButton(
                symbol = SFSymbol.Xmark,
                contentDescription = stringResource(R.string.session_goal_stop_click_label),
                onClick = onStop,
                enabled = !isUpdating,
                size = 48.dp,
                style = OpenCodeIconButtonStyle.Standard,
                modifier = Modifier.size(48.dp),
            )
        }
    }
}
