package ai.opencode.feature.session

import ai.opencode.core.haptics.Haptic
import ai.opencode.core.strings.localized
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.cancellable
import ai.opencode.feature.session.SessionFeature.Action
import ai.opencode.feature.session.SessionFeature.CancelID
import ai.opencode.feature.session.SessionFeature.State
import ai.opencode.server.OpenCodeClientError
import ai.opencode.server.model.OpenCodeAutocompleteMentions
import ai.opencode.server.model.OpenCodeDelivery
import ai.opencode.server.model.OpenCodeGoal
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal fun SessionFeature.reduceGoals(state: State, action: Action): Reduced<State, Action>? = when (action) {
    Action.GoalTapped -> refreshGoal(state.copy(activePicker = State.ActivePicker.goal))
    Action.GoalRefreshRequested -> refreshGoal(state)
    is Action.GoalResponse -> goalResponse(state, action)
    is Action.GoalChanged -> {
        if (state.session?.id != action.sessionID) Reduced(state)
        else Reduced(state.copy(goal = action.goal, goalSessionID = action.sessionID, goalError = null, goalIsLoading = false))
    }
    is Action.GoalCreateTapped -> {
        val objective = action.objective.trim()
        when {
            objective.isEmpty() -> Reduced(state.copy(goalError = localized(R.string.session_goal_objective_required)))
            objective.length > MAX_GOAL_OBJECTIVE -> Reduced(state.copy(goalError = localized(R.string.session_goal_objective_too_long, MAX_GOAL_OBJECTIVE)))
            else -> runGoalCommand(state, objective, "create")
        }
    }
    is Action.GoalCommandTapped -> runGoalCommand(state, action.command, action.command)
    is Action.GoalCommandFinished -> {
        if (state.session?.id != action.sessionID || state.goalCommand != action.command) {
            Reduced(state)
        } else {
            val error = action.result.exceptionOrNull()
            if (error == null) haptics.play(Haptic.confirm)
            val next = state.copy(
                goalCommand = null,
                goalError = error?.let { localized(R.string.session_goal_command_failed, it.message ?: "") },
            )
            if (error == null) {
                val refreshed = refreshGoal(next)
                Reduced(refreshed.state, refreshed.effect)
            } else {
                Reduced(next)
            }
        }
    }
    else -> null
}

private fun goalResponse(state: State, action: Action.GoalResponse): Reduced<State, Action> {
    if (state.session?.id != action.sessionID || state.goalReadGeneration != action.generation) return Reduced(state)
    val goal = action.result.getOrNull()
    val error = action.result.exceptionOrNull()
    return Reduced(
        state.copy(
            goal = if (error == null) goal else state.goal.takeIf { state.goalSessionID == action.sessionID },
            goalSessionID = action.sessionID,
            goalError = error?.let { localized(R.string.session_goal_load_failed, it.message ?: "") },
            goalIsLoading = false,
        ),
    )
}

internal fun SessionFeature.refreshGoal(state: State): Reduced<State, Action> {
    val session = state.session ?: return Reduced(state.copy(goal = null, goalSessionID = null, goalError = null, goalCommand = null, goalIsLoading = false))
    val client = openCodeClient
    val server = state.server
    val sessionID = session.id
    val directory = session.directory
    val generation = state.goalReadGeneration + 1
    val next = state.copy(
        goal = state.goal.takeIf { state.goalSessionID == sessionID },
        goalSessionID = sessionID,
        goalError = null,
        goalIsLoading = true,
        goalReadGeneration = generation,
    )
    return Reduced(
        next,
        Effect.run<Action> { send ->
            try {
                val goal = client.goal(server, sessionID, directory)
                if (!currentCoroutineContext().isActive) return@run
                send(Action.GoalResponse(sessionID, generation, Result.success(goal)))
            } catch (error: OpenCodeClientError) {
                if (!currentCoroutineContext().isActive) return@run
                send(Action.GoalResponse(sessionID, generation, Result.failure(error)))
            }
        }.cancellable(CancelID.Goals, cancelInFlight = true),
    )
}

private fun SessionFeature.runGoalCommand(state: State, text: String, token: String): Reduced<State, Action> {
    val session = state.session ?: return Reduced(state)
    if (state.goalCommand != null) return Reduced(state)
    haptics.play(Haptic.tap)
    val client = openCodeClient
    val server = state.server
    val sessionID = session.id
    return Reduced(
        state.copy(goalCommand = token, goalError = null),
        Effect.run<Action> { send ->
            try {
                client.sendCommand(
                    server,
                    sessionID,
                    "goal",
                    text,
                    OpenCodeAutocompleteMentions(),
                    OpenCodeDelivery.Steer,
                )
                if (!currentCoroutineContext().isActive) return@run
                send(Action.GoalCommandFinished(sessionID, token, Result.success(Unit)))
            } catch (error: OpenCodeClientError) {
                if (!currentCoroutineContext().isActive) return@run
                send(Action.GoalCommandFinished(sessionID, token, Result.failure(error)))
            }
        },
    )
}

private const val MAX_GOAL_OBJECTIVE = 4_000
