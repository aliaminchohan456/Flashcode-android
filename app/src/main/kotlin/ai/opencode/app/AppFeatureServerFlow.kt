package ai.opencode.app

import ai.opencode.core.dependencies.Clock
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.log.AppLog
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.cancellable
import ai.opencode.feature.drawer.HomeFeature
import ai.opencode.feature.drawer.ServerSwitchNote
import ai.opencode.feature.session.ServerFlowTunables
import ai.opencode.feature.system.notifications.NotificationPermission
import ai.opencode.feature.system.notifications.NotificationPermissionClient
import ai.opencode.server.OpenCodeClientError
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.friendlyName
import ai.opencode.server.runtime.LocalRuntimeClient
import kotlinx.coroutines.CancellationException
import kotlin.time.Duration.Companion.seconds

// A switch from the drawer keeps the Home it left, and goes back to it if the server fails or
// doesn't answer in [ServerFlowTunables.timeout].

internal fun AppFeature.switchServer(
    server: OpenCodeServer,
    state: AppFeature.State,
    preservingPending: Boolean = false,
): Reduced<AppFeature.State, AppFeature.Action> {
    val home = state.home ?: return Reduced(state)
    var next = state.copy(home = home.copy(serverSwitchNote = null))
    // Picking the server in use while another connects turns back.
    if (home.server.persistenceID == server.persistenceID) {
        return if (home.switchingTo == null) Reduced(next) else switchBack(next, reason = null)
    }
    if (home.switchingTo?.persistenceID == server.persistenceID) return Reduced(next)
    // A switch that fails leaves the picker offering the way back.
    next = next.copy(returnServer = home.server)
    val keepsHome = next.keepsHome(switchingTo = server)
    if (keepsHome) next = next.showingSwitch(server)
    val runtime = dependency(LocalRuntimeClient)
    if (runtime.isLocal(server)) {
        // The engine may have stopped or its process may be gone since the last status; ensureStarted confirms or restarts it.
        return startLocalSwitch(server, next, keepingHome = keepsHome, preservingPending = preservingPending)
    }
    val connecting = selectServer(server, next, preservingPending = preservingPending, keepingHome = keepsHome)
    return armSwitchTimeout(connecting, keepsHome)
}

/** Starts the on-device engine for a switch, keeping the Home it left until the engine is ready. */
private fun AppFeature.startLocalSwitch(
    server: OpenCodeServer,
    state: AppFeature.State,
    keepingHome: Boolean,
    preservingPending: Boolean,
): Reduced<AppFeature.State, AppFeature.Action> {
    val runtime = dependency(LocalRuntimeClient)
    var next = state
    if (!preservingPending) next = next.copy(pendingNotification = null, pendingSystemAction = null)
    val generation = next.connectionGeneration + 1
    val attempt = AppFeature.ConnectionAttempt(id = generation, server = server, switchesBack = keepingHome)
    next = next.copy(
        connection = AppFeature.State.Connection.Connecting,
        connectionGeneration = generation,
        connectionAttempt = attempt,
        localRuntime = LocalRuntimeClient.State(status = LocalRuntimeClient.State.Status.Starting),
    ).load(server)
    if (!keepingHome) next = next.withoutHome().copy(returnServer = null)
    val notifications = dependency(NotificationPermissionClient)
    val notificationPermission = Effect.run<AppFeature.Action> {
        if (notifications.status() == NotificationPermission.NotDetermined) notifications.request()
    }
    val start = Effect.run<AppFeature.Action> { send ->
        try {
            val ready = runtime.ensureStarted()
            send(AppFeature.Action.LocalRuntimeReady(ready, runtime.state.value.version))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            send(AppFeature.Action.LocalRuntimeFailed(error.message?.take(1_000) ?: "Couldn’t start OpenCode on this phone."))
        }
    }.cancellable(AppFeature.CancelID.LocalRuntime, cancelInFlight = true)
    return Reduced(
        next,
        Effect.merge(
            Effect.cancel(AppFeature.CancelID.Health),
            Effect.cancel(AppFeature.CancelID.Home),
            Effect.cancel(AppFeature.CancelID.SwitchTimeout),
            Effect.run { dependency(LocalRuntimeServiceClient).start() },
            notificationPermission,
            start,
        ),
    )
}

/** Once the on-device engine answers, probes and loads its Home as a normal drawer switch. */
internal fun AppFeature.continueLocalSwitch(server: OpenCodeServer, state: AppFeature.State): Reduced<AppFeature.State, AppFeature.Action> {
    val openHome = state.home
    val keepsHome = openHome != null && openHome.switchingTo?.persistenceID == server.persistenceID && openHome.server.persistenceID != server.persistenceID
    val connecting = selectServer(server, state, preservingPending = true, keepingHome = keepsHome)
    return armSwitchTimeout(connecting, keepsHome)
}

private fun AppFeature.armSwitchTimeout(connecting: Reduced<AppFeature.State, AppFeature.Action>, keepsHome: Boolean): Reduced<AppFeature.State, AppFeature.Action> {
    val attempt = connecting.state.connectionAttempt
    if (!keepsHome || attempt == null) return connecting
    val clock = dependency(Clock)
    val seconds = ServerFlowTunables.timeout
    return Reduced(
        connecting.state.copy(connectionAttempt = attempt.copy(switchesBack = true)),
        Effect.merge(
            connecting.effect,
            Effect.run<AppFeature.Action> { send ->
                clock.sleep(seconds.seconds)
                send(AppFeature.Action.ServerSwitchTimedOut(attempt.id))
            }.cancellable(AppFeature.CancelID.SwitchTimeout, cancelInFlight = true),
        ),
    )
}

internal fun serverSwitchTimedOut(attemptID: Int, state: AppFeature.State): Reduced<AppFeature.State, AppFeature.Action> {
    val attempt = state.connectionAttempt
    if (attempt?.id != attemptID || !attempt.switchesBack) return Reduced(state)
    AppLog.network.notice { "Server switch timed out attempt=$attemptID" }
    return switchBack(state, reason = ServerSwitchNote.Reason.TimedOut(ServerFlowTunables.timeout))
}

/** A failed switch's error, as the note's reason. */
internal fun switchBack(state: AppFeature.State, after: OpenCodeClientError): Reduced<AppFeature.State, AppFeature.Action> {
    val rejected = after.statusCode == HomeFeature.credentialsRejectedStatus
    AppLog.network.notice { "Server switch failed status=${after.statusCode ?: 0}, switching back" }
    return switchBack(state, reason = if (rejected) ServerSwitchNote.Reason.SignInFailed else ServerSwitchNote.Reason.Unreachable)
}

/**
 * Ends the switch and keeps the Home it left. With a reason, it went back on its own: the note
 * says why, and the menu marks the server.
 */
internal fun switchBack(state: AppFeature.State, reason: ServerSwitchNote.Reason?): Reduced<AppFeature.State, AppFeature.Action> {
    val home = state.home ?: return Reduced(state)
    val target = home.switchingTo ?: return Reduced(state)
    var next = state.copy(
        connectionAttempt = null,
        connection = AppFeature.State.Connection.Connected,
        returnServer = null,
        pendingNotification = state.pendingNotification?.takeIf { it.serverKey != target.persistenceID },
    ).load(home.server)
    // The target's health check remembered it as the server to reopen.
    if (next.savedServer.value?.persistenceID != home.server.persistenceID) next.savedServer.set(home.server)
    var kept = home.copy(switchingTo = null)
    if (reason != null) {
        val note = ServerSwitchNote(server = target, returnedTo = home.server.friendlyName, reason = reason)
        kept = kept.copy(
            serverSwitchNote = note,
            serverReachability = kept.serverReachability + (target.persistenceID to note.reachability),
        )
    }
    next = next.copy(home = kept)
    return Reduced(
        next,
        Effect.cancel(listOf(AppFeature.CancelID.Health, AppFeature.CancelID.Home, AppFeature.CancelID.SwitchTimeout, AppFeature.CancelID.LocalRuntime)),
    )
}
