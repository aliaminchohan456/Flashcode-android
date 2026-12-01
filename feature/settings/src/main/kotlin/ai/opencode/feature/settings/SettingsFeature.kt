package ai.opencode.feature.settings

import ai.opencode.core.store.Effect
import ai.opencode.core.store.cancellable
import ai.opencode.core.store.PresentationAction
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.Reducer
import ai.opencode.core.store.combine
import ai.opencode.core.store.ifLet
import ai.opencode.core.store.map
import ai.opencode.core.store.scope
import ai.opencode.feature.settings.onboarding.OnboardingPlaygroundFeature
import ai.opencode.feature.settings.serverdetails.ServerDetailsFeature
import ai.opencode.feature.settings.whatsnew.WhatsNewEntry
import ai.opencode.feature.settings.whatsnew.WhatsNewFeature
import ai.opencode.feature.settings.whatsnew.canTryWhatsNew
import ai.opencode.feature.settings.whatsnew.whatsNewVoiceAvailable
import ai.opencode.core.sharing.shared
import ai.opencode.feature.system.notifications.NotificationPermission
import ai.opencode.feature.voice.VoiceCallLog
import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.dependency
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.files.SafFolderBridge
import ai.opencode.server.files.ToolchainClient
import ai.opencode.server.runtime.LocalRuntimeClient
import ai.opencode.server.runtime.RuntimeUpdater
import ai.opencode.server.ServerSharedKeys
import ai.opencode.server.friendlyName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Home's connection, as Settings shows it. Home owns the stream and passes the status in
 * ([SettingsFeature.Action.HomeChanged]).
 */
enum class ConnectionStatus { reconnecting, connected, disconnected }

/**
 * One page on Settings' own stack. [SettingsFeature.State.path] is the stack above the root page.
 */
sealed interface SettingsPage {
    /** Connection card › the server page (status, address, version, Servers, Rename Server…). */
    data object Server : SettingsPage
    data object Appearance : SettingsPage
    data object Themes : SettingsPage
    data object Language : SettingsPage
    /** Settings › Sessions: the transcript and composer preferences. */
    data object Sessions : SettingsPage
    /** Settings › Models (experimental `hideModels`). */
    data object Models : SettingsPage
    /** Settings › Models › one provider (`ModelVisibilityProviderView`). */
    data class ModelProvider(val providerID: String) : SettingsPage
    data object Voice : SettingsPage
    /** Settings › Voice › Voice Provider; [opensAccount] pushes Your Account over it. */
    data class VoiceProvider(val opensAccount: Boolean = false) : SettingsPage
    /** Settings › Voice › Voice Provider › API Key. */
    data object VoiceAccount : SettingsPage
    /** Settings › Voice › Delegator. */
    data object VoiceDelegator : SettingsPage
    /** Settings › Voice › Voice (`CallVoicePicker`). */
    data object CallVoicePicker : SettingsPage
    /** Settings › Voice › Call History (`VoiceCallLogList`, `:feature:voice`). */
    data object CallHistory : SettingsPage
    /** Settings › Voice › Call History › one call (`VoiceCallReplayView`, `:feature:voice`). */
    data class CallReplay(val log: VoiceCallLog) : SettingsPage
    data object Notifications : SettingsPage
    data object WhatsNew : SettingsPage
    /** One entry's page in What's New. */
    data class WhatsNewDetail(val entryID: String) : SettingsPage
    /** What's New › Smaller Changes. */
    data object WhatsNewSmallerChanges : SettingsPage
    /** Settings › Developer › Server Details. */
    data class ServerDetails(val tray: String? = null) : SettingsPage
    /** Settings › Experimental; [focus] scrolls to and tints that experiment's row (What's New). */
    data class Experimental(val focus: String? = null) : SettingsPage
    /** Settings › Developer. */
    data object Developer : SettingsPage
    data object Playgrounds : SettingsPage
    /** Settings › Playgrounds › Motion. */
    data object MotionPlayground : SettingsPage
}

/**
 * Home presents it (`HomeFeature.State.settings`) over the drawer and session: an overlay with its
 * own stack, never a push over Home.
 *
 * Home keeps owning the connection and server management: it passes the server and its health
 * in through [Action.HomeChanged] and handles every [Action.Delegate] (switch, rename, edit,
 * pair, add, remove, retry, notifications, What's New's try actions, close).
 */
class SettingsFeature : Reducer<SettingsFeature.State, SettingsFeature.Action> {
    internal enum class CancelID { RuntimeDownload, ToolchainDownload }

    data class State(
        /** The server in use; null only before Home hands it over. */
        val server: OpenCodeServer? = null,
        /** Kept for callers that only know the name (pre-port Home). */
        val serverName: String = "",
        val connectionStatus: ConnectionStatus = ConnectionStatus.connected,
        /** The server a switch is connecting to; Settings stays open through it. */
        val switchingTo: OpenCodeServer? = null,
        val connectionErrorMessage: String? = null,
        val credentialsRejected: Boolean = false,
        /** This phone's notification permission (`:feature:system`); null when this build offers no notifications (the row is hidden). */
        val notificationPermission: NotificationPermission? = null,
        val isRequestingNotifications: Boolean = false,
        val notificationSetupError: String? = null,
        /** The server half of notifications, read when Notifications opens. */
        val notifyPlugin: NotifyPluginCheck? = null,
        /** What the push shows, fixed as it opens: Settings, or What's New from the drawer's row. */
        val root: Root = Root.settings,
        /** Pages pushed above the root, innermost last. */
        val path: List<SettingsPage> = emptyList(),
        val whatsNew: WhatsNewFeature.State = WhatsNewFeature.State(),
        val serverDetails: ServerDetailsFeature.State? = null,
        val modelVisibility: ModelVisibilityFeature.State? = null,
        val voice: VoiceSettingsFeature.State = VoiceSettingsFeature.State(),
        val onboardingPlayground: OnboardingPlaygroundFeature.State? = null,
        val runtimeVersion: String = "",
        val runtimeStatus: String = "bundled",
        val runtimeProgress: Float = 0f,
        val runtimeError: String? = null,
        val safFolders: Set<String> = emptySet(),
        val safError: String? = null,
        val toolchainVersion: String = "",
        val toolchainStatus: String = "idle",
        val toolchainProgress: Float = 0f,
        val toolchainError: String? = null,
    ) {
        enum class Root { settings, whatsNew }

        val displayName: String get() = server?.friendlyName ?: serverName

        companion object {
            /**
             * Opened from the drawer's Manage Servers…: Settings arrives showing the server page.
             */
            fun focusingServers(server: OpenCodeServer?) = State(server = server, path = listOf(SettingsPage.Server))

            /** What's New opened from the drawer's row, pushed the same way as Settings. */
            fun whatsNew(server: OpenCodeServer?) = State(server = server, root = Root.whatsNew)
        }
    }

    sealed interface Action {
        /** The view appeared (TCA `.task`). */
        data object Task : Action
        /** Servers: leave this server to pick or pair another (Home forwards it to `AppFeature`). */
        data object ServersTapped : Action

        /** Home's connection changed; Home sends it whenever these values change while Settings is up. */
        data class HomeChanged(
            val server: OpenCodeServer?,
            val connectionStatus: ConnectionStatus,
            val switchingTo: OpenCodeServer?,
            val connectionErrorMessage: String?,
            val credentialsRejected: Boolean,
        ) : Action

        /** Home's notification state changed. */
        data class NotificationsChanged(
            val permission: NotificationPermission?,
            val isRequesting: Boolean,
            val setupError: String?,
            val notifyPlugin: NotifyPluginCheck? = null,
        ) : Action

        /** Push a page. */
        data class PagePushed(val page: SettingsPage) : Action
        /** Back from the top page; at the root it closes Settings (`SettingsNavigator.escape`). */
        data object BackTapped : Action
        /**
         * Settings asked for while What's New is the page up cross-fades to Settings' root, keeping
         * what was read.
         */
        data object ShowSettingsRoot : Action

        data class Settings(val action: HomeSettingsFeature.Action) : Action
        data class WhatsNew(val action: WhatsNewFeature.Action) : Action
        data class ServerDetails(val action: ServerDetailsFeature.Action) : Action
        data class ModelVisibility(val action: ModelVisibilityFeature.Action) : Action
        data class Voice(val action: VoiceSettingsFeature.Action) : Action
        data object RuntimeCheckTapped : Action
        data class RuntimeChecked(
            val result: Result<RuntimeUpdater.Manifest?>,
            val activeVersion: String,
            val bundledVersion: String,
        ) : Action
        data object RuntimeDownloadTapped : Action
        data object RuntimeDownloadCancelled : Action
        data class RuntimeProgress(val fraction: Float) : Action
        data class RuntimeDownloaded(val result: Result<Unit>, val version: String?) : Action
        data object RuntimeApplyTapped : Action
        data class RuntimeApplied(val error: String?) : Action
        data object RuntimeRollbackTapped : Action
        data class RuntimeRolledBack(val error: String?) : Action
        data object ToolchainCheckTapped : Action
        data class ToolchainChecked(val result: Result<ToolchainClient.Manifest?>) : Action
        data object ToolchainDownloadTapped : Action
        data class ToolchainProgress(val fraction: Float) : Action
        data class ToolchainDownloaded(
            val result: Result<Unit>,
            val version: String?,
            val restartError: String? = null,
        ) : Action
        data object ToolchainRemoveTapped : Action
        data class ToolchainRemoved(
            val result: Result<Unit>,
            val restartError: String? = null,
        ) : Action
        data object ToolchainDownloadCancelled : Action
        data class SafFolderGranted(val uri: String) : Action
        data class SafFolderImported(val result: Result<String>) : Action
        data class SafFolderRemoved(val uri: String) : Action
        data class SafFolderRemovalFinished(val uri: String, val result: Result<Unit>) : Action
        data class SafFolderOpened(val uri: String) : Action
        data class OnboardingPlayground(val action: PresentationAction<OnboardingPlaygroundFeature.Action>) : Action

        data class Delegate(val action: SettingsDelegate) : Action
    }

    /** What Settings asks of Home. */
    sealed interface SettingsDelegate {
        /** Back at the root, or the swipe that closes Settings. */
        data object Close : SettingsDelegate
        data class OpenFolder(val directory: String) : SettingsDelegate
        data class SwitchServer(val server: OpenCodeServer) : SettingsDelegate
        data class RenameServer(val server: OpenCodeServer, val name: String) : SettingsDelegate
        data object RetryConnection : SettingsDelegate
        data class EditServer(val server: OpenCodeServer) : SettingsDelegate
        data object PairServer : SettingsDelegate
        data object AddServer : SettingsDelegate
        data class RemoveServer(val server: OpenCodeServer) : SettingsDelegate
        data object EnableNotificationsTapped : SettingsDelegate
        data object NotificationSettingsRequested : SettingsDelegate
        /** Check Again, and opening Notifications. */
        data object NotifyPluginCheckRequested : SettingsDelegate
        /** Set Up with OpenCode. */
        data object NotifyPluginSetUpTapped : SettingsDelegate
        /** What's New's action that leaves Settings for a session (`HomeFeature.tryWhatsNew`). */
        data class TryWhatsNew(val destination: WhatsNewEntry.Destination, val entryID: String) : SettingsDelegate
    }

    private object OnboardingSlot

    private val core = Reducer<State, Action> { state, action -> reduceCore(state, action) }

    private val body: Reducer<State, Action> = combine(
        scope(
            state = { HomeSettingsFeature.State(server = it.server) },
            setState = { s, _ -> s },
            action = { (it as? Action.Settings)?.action },
            embed = { Action.Settings(it) },
            child = HomeSettingsFeature(),
        ),
        scope(
            state = { it.whatsNew },
            setState = { s, c -> s.copy(whatsNew = c) },
            action = { (it as? Action.WhatsNew)?.action },
            embed = { Action.WhatsNew(it) },
            child = WhatsNewFeature(),
        ),
        scope(
            state = { it.voice },
            setState = { s, c -> s.copy(voice = c) },
            action = { (it as? Action.Voice)?.action },
            embed = { Action.Voice(it) },
            child = VoiceSettingsFeature(),
        ),
        ifLet(
            parent = ifLet(
                parent = ifLet(
                    id = OnboardingSlot,
                    parent = core,
                    state = { it.onboardingPlayground },
                    setState = { s, c -> s.copy(onboardingPlayground = c) },
                    action = { (it as? Action.OnboardingPlayground)?.action },
                    embed = { Action.OnboardingPlayground(it) },
                    child = OnboardingPlaygroundFeature(),
                ),
                state = { it.serverDetails },
                setState = { s, c -> s.copy(serverDetails = c) },
                action = { (it as? Action.ServerDetails)?.action },
                embed = { Action.ServerDetails(it) },
                child = ServerDetailsFeature(),
                childID = { it.server.persistenceID },
            ),
            state = { it.modelVisibility },
            setState = { s, c -> s.copy(modelVisibility = c) },
            action = { (it as? Action.ModelVisibility)?.action },
            embed = { Action.ModelVisibility(it) },
            child = ModelVisibilityFeature(),
            childID = { it.server.persistenceID },
        ),
    )

    override fun reduce(state: State, action: Action): Reduced<State, Action> = body.reduce(state, action)

    private fun reduceCore(state: State, action: Action): Reduced<State, Action> = when (action) {
        Action.Task -> {
            // Until Home hands the server over (HomeChanged), Settings shows the last connected one.
            val server = state.server ?: shared(ServerSharedKeys.savedServer).value
            Reduced(state.copy(server = server, voice = state.voice.copy(server = server)))
        }
        Action.ServersTapped -> Reduced(state)
        is Action.HomeChanged -> {
            val serverChanged = state.server?.persistenceID != action.server?.persistenceID
            var next = state.copy(
                server = action.server,
                connectionStatus = action.connectionStatus,
                switchingTo = action.switchingTo,
                connectionErrorMessage = action.connectionErrorMessage,
                credentialsRejected = action.credentialsRejected,
                voice = state.voice.copy(server = action.server),
            )
            // Server Details is keyed by the server: a switch opens a fresh page.
            if (serverChanged && next.serverDetails != null) {
                next = next.copy(serverDetails = action.server?.let { ServerDetailsFeature.State(it) })
            }
            if (serverChanged && next.modelVisibility != null) {
                next = next.copy(modelVisibility = action.server?.let { ModelVisibilityFeature.State(it) })
            }
            Reduced(
                next,
                if (serverChanged) {
                    Effect.merge(
                        leaveServerDetails(state.serverDetails),
                        if (next.modelVisibility != null) Effect.send(Action.ModelVisibility(ModelVisibilityFeature.Action.Task)) else Effect.none(),
                    )
                } else {
                    Effect.none()
                },
            )
        }
        is Action.NotificationsChanged -> Reduced(
            state.copy(
                notificationPermission = action.permission,
                isRequestingNotifications = action.isRequesting,
                notificationSetupError = action.setupError,
                notifyPlugin = action.notifyPlugin,
            ),
        )
        is Action.PagePushed -> push(state, action.page)
        Action.BackTapped ->
            if (state.path.isEmpty()) close(state) else setPath(state, state.path.dropLast(1))
        Action.ShowSettingsRoot -> Reduced(
            state.copy(root = State.Root.settings, path = emptyList(), whatsNew = state.whatsNew.copy(isPresented = false)),
        )
        is Action.Settings -> when (action.action) {
            HomeSettingsFeature.Action.OnboardingPlaygroundOpened ->
                Reduced(state.copy(onboardingPlayground = OnboardingPlaygroundFeature.State()))
            else -> Reduced(state)
        }
        is Action.WhatsNew -> whatsNew(state, action.action)
        is Action.ServerDetails, is Action.ModelVisibility, is Action.Voice -> Reduced(state)
        Action.RuntimeCheckTapped -> {
            val updater = dependency(RuntimeUpdater.Key)
            val context = dependency(AppContext)
            Reduced(
                state.copy(runtimeError = null, runtimeStatus = "checking"),
                Effect.run<Action> { send ->
                    withContext(Dispatchers.IO) {
                        val active = RuntimeUpdater.activeVersion(context)
                        val bundled = RuntimeUpdater.bundledVersion(context)
                        send(Action.RuntimeChecked(updater.check(context), active, bundled))
                    }
                },
            )
        }
        is Action.RuntimeChecked -> {
            val manifest = action.result.getOrNull()
            if (action.result.isFailure) {
                Reduced(state.copy(runtimeStatus = "failed", runtimeError = action.result.exceptionOrNull()?.message))
            } else {
                Reduced(
                    state.copy(
                        runtimeVersion = manifest?.version ?: action.activeVersion,
                        runtimeStatus = when {
                            manifest == null -> "bundled"
                            manifest.version == action.bundledVersion -> "current"
                            else -> "available"
                        },
                    ),
                )
            }
        }
        Action.RuntimeDownloadTapped -> {
            if (state.runtimeStatus == "downloading") return Reduced(state)
            val updater = dependency(RuntimeUpdater.Key)
            val context = dependency(AppContext)
            Reduced(
                state.copy(runtimeStatus = "downloading", runtimeProgress = 0f, runtimeError = null),
                Effect.run<Action> { send ->
                    val fresh = updater.check(context).getOrNull()
                    if (fresh == null) {
                        send(Action.RuntimeDownloaded(Result.failure(IllegalStateException("Runtime manifest unavailable")), null))
                    } else {
                        val result = updater.download(fresh) { send(Action.RuntimeProgress(it)) }.map { Unit }
                        send(Action.RuntimeDownloaded(result, fresh.version))
                    }
                }.cancellable(CancelID.RuntimeDownload, cancelInFlight = true),
            )
        }
        Action.RuntimeDownloadCancelled -> Reduced(
            state.copy(runtimeStatus = "bundled", runtimeProgress = 0f, runtimeError = null),
            Effect.cancel(CancelID.RuntimeDownload),
        )
        is Action.RuntimeProgress -> Reduced(state.copy(runtimeProgress = action.fraction))
        is Action.RuntimeDownloaded -> Reduced(
            state.copy(
                runtimeVersion = action.version ?: state.runtimeVersion,
                runtimeStatus = if (action.result.isSuccess) "ready" else "failed",
                runtimeError = action.result.exceptionOrNull()?.message,
            ),
        )
        Action.RuntimeApplyTapped -> {
            val updater = dependency(RuntimeUpdater.Key)
            val context = dependency(AppContext)
            val version = state.runtimeVersion
            val server = state.server
            Reduced(
                state.copy(runtimeStatus = "applying", runtimeError = null),
                Effect.run<Action> { send ->
                    val result = withContext(Dispatchers.IO) { updater.apply(context, version) }
                    val restartError = if (result.isSuccess) restartLocalRuntime(server) else null
                    send(Action.RuntimeApplied(result.exceptionOrNull()?.message ?: restartError))
                },
            )
        }
        is Action.RuntimeApplied -> Reduced(
            state.copy(
                runtimeStatus = if (action.error == null) "installed" else "failed",
                runtimeError = action.error,
            ),
        )
        Action.RuntimeRollbackTapped -> {
            val updater = dependency(RuntimeUpdater.Key)
            val context = dependency(AppContext)
            val server = state.server
            Reduced(
                state.copy(runtimeStatus = "applying", runtimeError = null),
                Effect.run<Action> { send ->
                    val result = withContext(Dispatchers.IO) {
                        runCatching { updater.rollback(context) }
                    }
                    val restartError = if (result.isSuccess) restartLocalRuntime(server) else null
                    send(Action.RuntimeRolledBack(result.exceptionOrNull()?.message ?: restartError))
                },
            )
        }
        is Action.RuntimeRolledBack -> Reduced(
            state.copy(
                runtimeStatus = if (action.error == null) "bundled" else "failed",
                runtimeVersion = RuntimeUpdater.bundledVersion(dependency(AppContext)),
                runtimeError = action.error,
            ),
        )
        is Action.SafFolderGranted -> {
            val bridge = dependency(SafFolderBridge.Key)
            val context = dependency(AppContext)
            Reduced(
                state.copy(safError = null),
                Effect.run<Action> { send ->
                    withContext(Dispatchers.IO) { bridge.import(context, action.uri) }
                        .let { send(Action.SafFolderImported(it)) }
                },
            )
        }
        is Action.SafFolderImported -> Reduced(
            state.copy(
                safFolders = dependency(SafFolderBridge.Key).granted(),
                safError = action.result.exceptionOrNull()?.message,
            ),
        )
        is Action.SafFolderRemoved -> {
            val bridge = dependency(SafFolderBridge.Key)
            val context = dependency(AppContext)
            Reduced(
                state.copy(safError = null),
                Effect.run<Action> { send ->
                    val result = withContext(Dispatchers.IO) { runCatching { bridge.remove(context, action.uri) } }
                    send(Action.SafFolderRemovalFinished(action.uri, result))
                },
            )
        }
        is Action.SafFolderRemovalFinished -> Reduced(
            state.copy(
                safFolders = dependency(SafFolderBridge.Key).granted(),
                safError = action.result.exceptionOrNull()?.message,
            ),
        )
        is Action.SafFolderOpened -> {
            val bridge = dependency(SafFolderBridge.Key)
            val directory = bridge.mirrorDir(dependency(AppContext), action.uri).path
            Reduced(state, Effect.send(Action.Delegate(SettingsDelegate.OpenFolder(directory))))
        }
        Action.ToolchainCheckTapped -> {
            val context = dependency(AppContext)
            Reduced(
                state.copy(toolchainVersion = ToolchainClient.installedVersion(context), toolchainError = null),
                Effect.run<Action> { send -> send(Action.ToolchainChecked(dependency(ToolchainClient.Key).check())) },
            )
        }
        is Action.ToolchainChecked -> {
            val manifest = action.result.getOrNull()
            when {
                manifest == null -> Reduced(state.copy(toolchainError = action.result.exceptionOrNull()?.message))
                !ToolchainClient.compatible(manifest) -> Reduced(
                    state.copy(
                        toolchainStatus = "failed",
                        toolchainError = "This toolchain is for ${manifest.abi}, not ${RuntimeUpdater.abi()}.",
                    ),
                )
                else -> {
                    val installed = ToolchainClient.installedVersion(dependency(AppContext))
                    Reduced(
                        state.copy(
                            toolchainVersion = installed.ifBlank { manifest.version },
                            toolchainStatus = if (installed == manifest.version) "current" else "available",
                        ),
                    )
                }
            }
        }
        Action.ToolchainDownloadTapped -> {
            if (state.toolchainStatus == "downloading") return Reduced(state)
            val client = dependency(ToolchainClient.Key)
            val context = dependency(AppContext)
            val server = state.server
            Reduced(
                state.copy(toolchainStatus = "downloading", toolchainProgress = 0f, toolchainError = null),
                Effect.run<Action> { send ->
                    val fresh = client.check().getOrNull()
                    if (fresh == null) {
                        send(Action.ToolchainDownloaded(Result.failure(IllegalStateException("Toolchain manifest unavailable")), null))
                    } else {
                        val result = client.download(fresh) { send(Action.ToolchainProgress(it)) }.map { Unit }
                        val restartError = if (result.isSuccess) restartLocalRuntime(server) else null
                        send(Action.ToolchainDownloaded(result, fresh.version, restartError))
                    }
                }.cancellable(CancelID.ToolchainDownload, cancelInFlight = true),
            )
        }
        is Action.ToolchainProgress -> Reduced(state.copy(toolchainProgress = action.fraction))
        is Action.ToolchainDownloaded -> Reduced(
            state.copy(
                toolchainStatus = if (action.result.isSuccess) "installed" else "failed",
                toolchainVersion = action.version ?: state.toolchainVersion,
                toolchainError = action.result.exceptionOrNull()?.message ?: action.restartError,
            ),
        )
        Action.ToolchainRemoveTapped -> {
            val client = dependency(ToolchainClient.Key)
            val context = dependency(AppContext)
            val server = state.server
            Reduced(
                state.copy(toolchainStatus = "removing", toolchainError = null),
                Effect.run<Action> { send ->
                    val result = withContext(Dispatchers.IO) { runCatching { client.remove(context) } }
                    val restartError = if (result.isSuccess) restartLocalRuntime(server) else null
                    send(Action.ToolchainRemoved(result, restartError))
                },
            )
        }
        is Action.ToolchainRemoved -> Reduced(
            state.copy(
                toolchainStatus = if (action.result.isSuccess) "idle" else "failed",
                toolchainVersion = if (action.result.isSuccess) "" else state.toolchainVersion,
                toolchainError = action.result.exceptionOrNull()?.message ?: action.restartError,
            ),
        )
        Action.ToolchainDownloadCancelled -> Reduced(
            state.copy(toolchainStatus = "idle", toolchainProgress = 0f),
            Effect.cancel(CancelID.ToolchainDownload),
        )
        is Action.OnboardingPlayground -> Reduced(state)
        is Action.Delegate -> when (action.action) {
            else -> Reduced(state)
        }
    }

    /** Restarts the local engine after changing the runtime or toolchain, if this server is local. */
    private suspend fun restartLocalRuntime(server: OpenCodeServer?): String? {
        if (server == null) return null
        val runtime = dependency(LocalRuntimeClient)
        if (!runtime.isLocal(server)) return null
        return runCatching { runtime.restart() }.exceptionOrNull()?.message
    }

    private fun close(state: State): Reduced<State, Action> =
        markWhatsNewRead(state, Effect.send(Action.Delegate(SettingsDelegate.Close)))

    /**
     * Settings closing marks what was read in What's New as seen. Reduced inline, before the close
     * delegate, because Home drops this state when it handles the delegate.
     */
    private fun markWhatsNewRead(state: State, then: Effect<Action>): Reduced<State, Action> {
        val closed = WhatsNewFeature().reduce(state.whatsNew, WhatsNewFeature.Action.Closed)
        return Reduced(state.copy(whatsNew = closed.state), Effect.merge(closed.effect.map { Action.WhatsNew(it) }, then))
    }

    private fun push(state: State, page: SettingsPage): Reduced<State, Action> {
        var next = state.copy(path = state.path + page)
        val server = state.server
        when (page) {
            is SettingsPage.ServerDetails ->
                if (server != null && next.serverDetails?.server?.persistenceID != server.persistenceID) {
                    next = next.copy(serverDetails = ServerDetailsFeature.State(server, initialTray = ServerDetailsFeature.tray(page.tray)))
                }
            SettingsPage.Models ->
                if (server != null && next.modelVisibility?.server?.persistenceID != server.persistenceID) {
                    next = next.copy(modelVisibility = ModelVisibilityFeature.State(server))
                }
            else -> Unit
        }
        return Reduced(next)
    }

    /** Leaving a page drops what only it owned, which cancels its reads. */
    private fun setPath(state: State, path: List<SettingsPage>): Reduced<State, Action> {
        var next = state.copy(path = path)
        if (path.none { it is SettingsPage.ServerDetails }) next = next.copy(serverDetails = null)
        if (path.none { it == SettingsPage.Models || it is SettingsPage.ModelProvider }) next = next.copy(modelVisibility = null)
        var effect: Effect<Action> = Effect.none()
        if (SettingsPage.CallVoicePicker in state.path && SettingsPage.CallVoicePicker !in path) {
            effect = Effect.send(Action.Voice(VoiceSettingsFeature.Action.VoicePickerDisappeared))
        }
        if (next.serverDetails == null) effect = Effect.merge(effect, leaveServerDetails(state.serverDetails))
        return Reduced(next, effect)
    }

    /**
     * `ifLet` cancels the removed child's reads and polling. Cancel its server-side sign-in from
     * the parent so that cleanup survives the child's removal.
     */
    private fun leaveServerDetails(old: ServerDetailsFeature.State?): Effect<Action> {
        old ?: return Effect.none()
        return ServerDetailsFeature().cancelSignIn(old).map { Action.ServerDetails(it) }
    }

    private fun whatsNew(state: State, action: WhatsNewFeature.Action): Reduced<State, Action> = when (action) {
        is WhatsNewFeature.Action.TryTapped -> when (val destination = action.destination) {
            // A Settings page pushes over the entry's page; the rest leave through Home.
            is WhatsNewEntry.Destination.Open -> push(state, destination.page.settingsPage())
            // A call before Voice is set up keeps the page and pushes Voice's settings over it.
            WhatsNewEntry.Destination.Call ->
                if (whatsNewVoiceAvailable(state.server)) {
                    Reduced(state, Effect.send(Action.Delegate(SettingsDelegate.TryWhatsNew(destination, action.entryID))))
                } else {
                    push(state, SettingsPage.Voice)
                }
            // A new session needs the server: offline the page stays.
            else -> if (!state.canTryWhatsNew(destination)) {
                Reduced(state)
            } else {
                Reduced(state, Effect.send(Action.Delegate(SettingsDelegate.TryWhatsNew(destination, action.entryID))))
            }
        }
        else -> Reduced(state)
    }
}

/** The Settings page a What's New action opens. */
fun WhatsNewEntry.SettingsDestination.settingsPage(): SettingsPage = when (this) {
    WhatsNewEntry.SettingsDestination.Themes -> SettingsPage.Themes
    WhatsNewEntry.SettingsDestination.Sessions -> SettingsPage.Sessions
    WhatsNewEntry.SettingsDestination.Voice -> SettingsPage.Voice
    WhatsNewEntry.SettingsDestination.Notifications -> SettingsPage.Notifications
    WhatsNewEntry.SettingsDestination.Servers -> SettingsPage.Server
    WhatsNewEntry.SettingsDestination.Experimental -> SettingsPage.Experimental()
    is WhatsNewEntry.SettingsDestination.Experiment -> SettingsPage.Experimental(focus = id)
    WhatsNewEntry.SettingsDestination.Developer -> SettingsPage.Developer
}
