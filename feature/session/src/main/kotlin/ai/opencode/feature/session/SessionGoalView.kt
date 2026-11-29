@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ai.opencode.feature.session

import ai.opencode.core.R as CoreR
import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.observe
import ai.opencode.core.ui.OpenCodeAlertDialog
import ai.opencode.core.ui.OpenCodeButtonRole
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeNotice
import ai.opencode.core.ui.OpenCodePrimaryButton
import ai.opencode.core.ui.OpenCodeSecondaryButton
import ai.opencode.core.ui.OpenCodeSheetHandle
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeTextField
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.server.model.OpenCodeGoal
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

@Immutable
private data class GoalSheetModel(
    val sessionID: String?,
    val goal: OpenCodeGoal?,
    val error: String?,
    val isLoading: Boolean,
    val isUpdating: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SessionGoalSheet(store: StoreOf<SessionFeature.State, SessionFeature.Action>) {
    val model by store.observe {
        GoalSheetModel(
            sessionID = it.session?.id,
            goal = it.goal?.takeIf { goal -> it.goalSessionID == it.session?.id },
            error = it.goalError,
            isLoading = it.goalIsLoading,
            isUpdating = it.goalCommand != null,
        )
    }
    val dismiss = { store.send(SessionFeature.Action.Binding(BindingAction.ActivePicker(null))) }
    var objective by rememberSaveable(model.sessionID) { mutableStateOf("") }
    var confirmsClear by remember { mutableStateOf(false) }
    val compactHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 480.dp
    LaunchedEffect(model.goal?.id) {
        if (model.goal != null) objective = ""
    }
    BackHandler(enabled = confirmsClear) { confirmsClear = false }
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = compactHeight),
        dragHandle = { OpenCodeSheetHandle() },
        shape = OpenCodeShape.sheetTop,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SheetTitleBar(
                title = stringResource(R.string.session_goal_title),
                leading = { TextButton(onClick = dismiss) { Text(stringResource(CoreR.string.common_done)) } },
            )
            val error = model.error
            if (error != null) {
                OpenCodeNotice(
                    title = error,
                    action = stringResource(CoreR.string.common_retry),
                    onClick = { store.send(SessionFeature.Action.GoalRefreshRequested) },
                )
            }
            val goal = model.goal
            if (goal != null) {
                GoalSummary(goal)
                if (model.isUpdating) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.session_goal_updating), style = MaterialTheme.typography.labelLarge)
                    }
                } else if (goal.status == OpenCodeGoal.Status.Active) {
                    OpenCodePrimaryButton(
                        text = stringResource(R.string.session_goal_pause),
                        onClick = { store.send(SessionFeature.Action.GoalCommandTapped("pause")) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (goal.status == OpenCodeGoal.Status.Paused) {
                    OpenCodePrimaryButton(
                        text = stringResource(R.string.session_goal_resume),
                        onClick = { store.send(SessionFeature.Action.GoalCommandTapped("resume")) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OpenCodeSecondaryButton(
                    text = stringResource(R.string.session_goal_clear),
                    onClick = { confirmsClear = true },
                    enabled = !model.isUpdating,
                    role = OpenCodeButtonRole.Destructive,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (model.isLoading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.session_goal_loading), style = MaterialTheme.typography.labelLarge)
                }
            } else {
                Text(stringResource(R.string.session_goal_empty_title), style = OpenCodeTextStyles.headline, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.session_goal_empty_message), style = MaterialTheme.typography.bodyMedium, color = OpenCodeTheme.colors.secondaryText)
                val tooLong = objective.length > MAX_GOAL_OBJECTIVE
                OpenCodeTextField(
                    value = objective,
                    onValueChange = { objective = it },
                    label = stringResource(R.string.session_goal_objective_label),
                    placeholder = stringResource(R.string.session_goal_objective_placeholder),
                    supportingText = if (tooLong) stringResource(R.string.session_goal_objective_too_long, MAX_GOAL_OBJECTIVE) else null,
                    isError = tooLong,
                    minLines = 3,
                    maxLines = 8,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    modifier = Modifier.fillMaxWidth(),
                )
                OpenCodePrimaryButton(
                    text = stringResource(R.string.session_goal_start),
                    onClick = { store.send(SessionFeature.Action.GoalCreateTapped(objective)) },
                    enabled = objective.isNotBlank() && !tooLong && !model.isUpdating,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
    if (confirmsClear) {
        OpenCodeAlertDialog(
            onDismissRequest = { confirmsClear = false },
            title = { Text(stringResource(R.string.session_goal_clear_title)) },
            text = { Text(stringResource(R.string.session_goal_clear_message)) },
            dismissButton = { TextButton(onClick = { confirmsClear = false }) { Text(stringResource(CoreR.string.common_cancel)) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmsClear = false
                        store.send(SessionFeature.Action.GoalCommandTapped("clear"))
                    },
                ) { Text(stringResource(R.string.session_goal_clear), color = OpenCodeTheme.colors.destructive) }
            },
        )
    }
}

@Composable
private fun GoalSummary(goal: OpenCodeGoal) {
    val status = stringResource(
        when (goal.status) {
            OpenCodeGoal.Status.Active -> R.string.session_goal_status_active
            OpenCodeGoal.Status.Paused -> R.string.session_goal_status_paused
            OpenCodeGoal.Status.Complete -> R.string.session_goal_status_complete
        },
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OpenCodeIcon(
            symbol = when (goal.status) {
                OpenCodeGoal.Status.Active -> SFSymbol.RecordCircle
                OpenCodeGoal.Status.Paused -> SFSymbol.PauseFill
                OpenCodeGoal.Status.Complete -> SFSymbol.CheckmarkCircle
            },
            contentDescription = null,
            size = 20.dp,
            tint = OpenCodeTheme.colors.accent,
        )
        Text(status, style = OpenCodeTextStyles.headline, modifier = Modifier.semantics { heading() })
    }
    Text(goal.objective, style = MaterialTheme.typography.bodyLarge)
    Text(
        stringResource(R.string.session_goal_rounds, goal.rounds, goal.maxRounds),
        style = MaterialTheme.typography.labelLarge,
        color = OpenCodeTheme.colors.secondaryText,
    )
    goal.stalls?.takeIf { it > 0 }?.let {
        Text(stringResource(R.string.session_goal_stalls, it), style = MaterialTheme.typography.labelLarge, color = OpenCodeTheme.colors.secondaryText)
    }
    goal.reason?.takeIf { it.isNotBlank() }?.let {
        Text(stringResource(R.string.session_goal_reason), style = MaterialTheme.typography.labelLarge, color = OpenCodeTheme.colors.secondaryText)
        Text(it, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val MAX_GOAL_OBJECTIVE = 4_000
