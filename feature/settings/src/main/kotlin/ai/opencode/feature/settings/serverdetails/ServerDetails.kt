package ai.opencode.feature.settings.serverdetails

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.Clock
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.haptics.Haptic
import ai.opencode.core.haptics.HapticsClient
import ai.opencode.core.log.AppLog
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.Reducer
import ai.opencode.core.strings.localized
import ai.opencode.feature.settings.R
import ai.opencode.core.store.cancellable
import ai.opencode.server.OpenCodeClient
import ai.opencode.server.OpenCodeClientError
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.model.OpenCodeAccount
import ai.opencode.server.model.OpenCodeCustomProvider
import ai.opencode.server.model.OpenCodeMCPConfig
import ai.opencode.server.model.OpenCodeMCPServer
import ai.opencode.server.model.OpenCodeOAuthAttempt
import ai.opencode.server.model.OpenCodeOAuthStatus
import ai.opencode.server.model.OpenCodeServerCapabilities
import ai.opencode.server.retry.NetworkRetry
import ai.opencode.server.retry.RetryPolicy
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Settings › Developer › Server Details: the server's MCP servers, provider sign-ins and skills as
 * three tiles that open into trays, with problems as banners on top. One read of each, for the
 * server's own folder. Effects are keyed by the server and cancelled by [Action.Disappeared] and by
 * SettingsFeature's `ifLet`, which keeps server-side sign-in cleanup alive.
 */
class ServerDetailsFeature : Reducer<ServerDetailsFeature.State, ServerDetailsFeature.Action> {
    /** What a tray shows: a tile's full list, or one MCP server. */
    sealed interface Tray {
        val id: String

        data object Mcp : Tray {
            override val id: String get() = "mcp"
        }

        data object Accounts : Tray {
            override val id: String get() = "accounts"
        }

        data object Skills : Tray {
            override val id: String get() = "skills"
        }

        data class Server(val name: String) : Tray {
            override val id: String get() = "server:$name"
        }
    }

    /** An integration sign-in in flight for an MCP server that needs one. */
    data class SignIn(val mcp: String, val integrationID: String, val attempt: OpenCodeOAuthAttempt, val isMCP: Boolean = true)

    data class State(
        val server: OpenCodeServer,
        val capabilities: OpenCodeServerCapabilities? = null,
        val isLoading: Boolean = false,
        val error: String? = null,
        /**
         * MCP servers waiting on Connect, Retry, Disconnect or a sign-in: shown as connecting
         * until the server answers.
         */
        val changingMCP: Set<String> = emptySet(),
        val mcpError: String? = null,
        val initialTray: Tray? = null,
        val tray: Tray? = initialTray,
        /** The MCP server a sign-in runs for, from the tap until it settles. */
        val signingIn: String? = null,
        val signIn: SignIn? = null,
        /** The sign-in page shows a code to paste back (`code` mode). */
        val awaitingCode: Boolean = false,
        val keyProvider: String? = null,
        val isConnectingKey: Boolean = false,
        val accountError: String? = null,
        val editingMCPName: String? = null,
        val editingMCPConfig: OpenCodeMCPConfig? = null,
        val isSavingMCP: Boolean = false,
        val pendingRemoveMCP: String? = null,
        val isRemovingMCP: Boolean = false,
        val pendingRemoveAccount: OpenCodeAccount? = null,
        val isRemovingAccount: Boolean = false,
        val editingCustomProvider: OpenCodeCustomProvider? = null,
        val isAddingCustomProvider: Boolean = false,
        val isSavingCustomProvider: Boolean = false,
        val savingCustomProviderID: String? = null,
        val customProviderError: String? = null,
        val pendingRemoveCustomProvider: OpenCodeCustomProvider? = null,
        val isRemovingCustomProvider: Boolean = false,
        val isAddingSkillSource: Boolean = false,
        val isSavingSkillSource: Boolean = false,
        val skillSourceError: String? = null,
        val pendingRemoveSkillSource: String? = null,
        val isCreatingSkill: Boolean = false,
        val skillCreateOpen: Boolean = false,
        val skillCreateError: String? = null,
    ) {
        /** The server as the person sees it, connecting while an action is in flight. */
        fun displayed(mcp: OpenCodeMCPServer): OpenCodeMCPServer =
            if (mcp.name in changingMCP) mcp.copy(status = OpenCodeMCPServer.Status.Pending) else mcp

        val mcpServers: List<OpenCodeMCPServer>
            get() = (capabilities?.mcpServers ?: emptyList()).map(::displayed)

        /** Servers that need the person, as banners: sign-in first, then failures. */
        val problems: List<OpenCodeMCPServer>
            get() {
                val all = mcpServers
                return all.filter { it.status is OpenCodeMCPServer.Status.NeedsAuth } +
                    all.filter { it.status is OpenCodeMCPServer.Status.Failed }
            }
    }

    sealed interface Action {
        data object Task : Action
        /**
         * The page left the screen (or its server changed): stop loading and any sign-in so
         * nothing polls in the background.
         */
        data object Disappeared : Action
        data object RefreshPulled : Action
        data object CapabilitiesChanged : Action
        data class Loaded(val capabilities: OpenCodeServerCapabilities) : Action
        data class LoadFailed(val message: String) : Action
        data class TrayChanged(val tray: Tray?) : Action
        /** Connect an Off server, or Retry a failed one. */
        data class ConnectTapped(val name: String) : Action
        data class DisconnectTapped(val name: String) : Action
        data class SignInTapped(val name: String) : Action
        data class IntegrationSignInTapped(val integrationID: String) : Action
        data class KeyProviderTapped(val integrationID: String) : Action
        data object KeyProviderDismissed : Action
        data class KeySubmitted(val integrationID: String, val key: String, val label: String?) : Action
        data class KeyFinished(val integrationID: String, val error: String?) : Action
        data class MCPChanged(val name: String) : Action
        data class MCPChangeFailed(val name: String, val message: String) : Action
        data object MCPAddTapped : Action
        data class MCPEditTapped(val name: String) : Action
        data object MCPEditorDismissed : Action
        data class MCPSaveTapped(val name: String, val config: OpenCodeMCPConfig) : Action
        data class MCPSaveFinished(val name: String, val error: String?) : Action
        data class MCPRemoveTapped(val name: String) : Action
        data object MCPRemoveDismissed : Action
        data object MCPRemoveConfirmed : Action
        data class MCPRemoveFinished(val name: String, val error: String?) : Action
        data class AccountRemoveTapped(val account: OpenCodeAccount) : Action
        data object AccountRemoveDismissed : Action
        data object AccountRemoveConfirmed : Action
        data class AccountRemoveFinished(val credentialID: String, val error: String?) : Action
        data object CustomProviderAddTapped : Action
        data class CustomProviderEditTapped(val id: String) : Action
        data object CustomProviderEditorDismissed : Action
        data class CustomProviderSaveTapped(val id: String, val name: String, val baseURL: String, val key: String, val modelIDs: List<String>) : Action
        data class CustomProviderSaveFinished(val id: String, val error: String?) : Action
        data class CustomProviderRemoveTapped(val provider: OpenCodeCustomProvider) : Action
        data object CustomProviderRemoveDismissed : Action
        data object CustomProviderRemoveConfirmed : Action
        data class CustomProviderRemoveFinished(val id: String, val error: String?) : Action
        data object SkillSourceAddTapped : Action
        data object SkillSourceDismissed : Action
        data class SkillSourceSubmitted(val source: String) : Action
        data class SkillSourceFinished(val error: String?) : Action
        data class SkillSourceRemoveTapped(val source: String) : Action
        data class SkillSourceRemoveConfirmed(val source: String) : Action
        data class SkillSourceRemoveFinished(val error: String?) : Action
        data object SkillCreateTapped : Action
        data class SkillCreateSubmitted(val name: String, val description: String, val body: String) : Action
        data class SkillCreateFinished(val error: String?) : Action
        data class SignInStarted(val signIn: SignIn) : Action
        data class SignInFinished(val name: String, val status: OpenCodeOAuthStatus, val isMCP: Boolean = true) : Action
        data class CodeSubmitted(val code: String) : Action
        data object CodeCancelled : Action

        companion object {
            fun primaryAction(mcp: OpenCodeMCPServer): Action? = when (mcp.status) {
                is OpenCodeMCPServer.Status.NeedsAuth -> SignInTapped(mcp.name)
                OpenCodeMCPServer.Status.Connected -> DisconnectTapped(mcp.name)
                OpenCodeMCPServer.Status.Pending -> null
                else -> ConnectTapped(mcp.name)
            }
        }
    }

    private enum class CancelKind { load, signIn, mcp, account, customProvider, skillSource }

    /** Keyed by the server, so a fresh page for another server never cancels or receives the old one's work. */
    private data class CancelID(val kind: CancelKind, val server: String, val key: String? = null)

    private fun loadID(state: State) = CancelID(CancelKind.load, state.server.persistenceID)
    private fun signInID(state: State) = CancelID(CancelKind.signIn, state.server.persistenceID)
    private fun mcpChangeID(state: State, name: String) = CancelID(CancelKind.mcp, state.server.persistenceID, name)
    private fun accountChangeID(state: State, credentialID: String) = CancelID(CancelKind.account, state.server.persistenceID, credentialID)
    private fun customProviderChangeID(state: State, id: String) = CancelID(CancelKind.customProvider, state.server.persistenceID, id)
    private fun skillSourceChangeID(state: State) = CancelID(CancelKind.skillSource, state.server.persistenceID)

    companion object {
        fun tray(raw: String?): Tray? = when (raw) {
            "providers" -> Tray.Accounts
            "mcp" -> Tray.Mcp
            "skills" -> Tray.Skills
            else -> null
        }

        /** How long a sign-in waits for the page to finish (`auto` mode). */
        val signInPollInterval: Duration = 2.seconds
        const val signInPollLimit = 150
    }

    internal fun cancelSignIn(state: State): Effect<Action> {
        val signIn = state.signIn ?: return Effect.none()
        val server = state.server
        return Effect.run {
            try {
                dependency(OpenCodeClient).cancelIntegrationOAuth(server, signIn.integrationID, signIn.attempt.attemptID)
            } catch (_: OpenCodeClientError) {
            }
        }
    }

    override fun reduce(state: State, action: Action): Reduced<State, Action> = when (action) {
        Action.Task ->
            if (state.capabilities != null) Reduced(state) else load(state)

        Action.Disappeared -> {
            var next = state.copy(
                isLoading = false, signIn = null, awaitingCode = false, keyProvider = null, isConnectingKey = false,
                editingMCPName = null, editingMCPConfig = null, isSavingMCP = false, pendingRemoveMCP = null, isRemovingMCP = false,
                pendingRemoveAccount = null, isRemovingAccount = false,
                editingCustomProvider = null, isAddingCustomProvider = false, isSavingCustomProvider = false, savingCustomProviderID = null,
                pendingRemoveCustomProvider = null, isRemovingCustomProvider = false,
                isAddingSkillSource = false, isSavingSkillSource = false, pendingRemoveSkillSource = null,
                isCreatingSkill = false, skillCreateOpen = false, skillCreateError = null,
            )
            state.signingIn?.let { name ->
                next = next.copy(changingMCP = if (state.signIn?.isMCP == true) next.changingMCP - name else next.changingMCP, signingIn = null)
            }
            Reduced(
                next,
                Effect.merge(
                    Effect.cancel(loadID(state)),
                    Effect.cancel(signInID(state)),
                    (state.editingMCPName ?: state.pendingRemoveMCP)?.let { Effect.cancel(mcpChangeID(state, it)) } ?: Effect.none(),
                    state.pendingRemoveAccount?.credentialID?.let { Effect.cancel(accountChangeID(state, it)) } ?: Effect.none(),
                    (state.savingCustomProviderID ?: state.editingCustomProvider?.id ?: state.pendingRemoveCustomProvider?.id)?.let { Effect.cancel(customProviderChangeID(state, it)) } ?: Effect.none(),
                    if (state.isAddingSkillSource || state.isSavingSkillSource || state.pendingRemoveSkillSource != null || state.isCreatingSkill) Effect.cancel(skillSourceChangeID(state)) else Effect.none(),
                    cancelSignIn(state),
                ),
            )
        }

        Action.RefreshPulled, Action.CapabilitiesChanged -> load(state)

        is Action.Loaded -> Reduced(
            state.copy(
                isLoading = false,
                error = null,
                capabilities = if (state.capabilities != action.capabilities) action.capabilities else state.capabilities,
            ),
        )

        is Action.LoadFailed -> Reduced(state.copy(isLoading = false, error = action.message))

        is Action.TrayChanged ->
            Reduced(if (state.tray != action.tray) state.copy(tray = action.tray) else state)

        is Action.ConnectTapped -> setConnected(state, action.name, true)

        is Action.DisconnectTapped -> setConnected(state, action.name, false)

        is Action.SignInTapped -> signInTapped(state, action.name)
        is Action.IntegrationSignInTapped -> integrationSignInTapped(state, action.integrationID)
        is Action.KeyProviderTapped -> Reduced(state.copy(keyProvider = action.integrationID, accountError = null))
        Action.KeyProviderDismissed -> Reduced(state.copy(keyProvider = null, accountError = null))
        is Action.KeySubmitted -> connectKey(state, action)
        is Action.KeyFinished -> Reduced(
            state.copy(isConnectingKey = false, keyProvider = null, accountError = action.error),
            if (action.error == null) load(state).effect else Effect.none(),
        )

        is Action.SignInStarted -> {
            val signIn = action.signIn
            val next = state.copy(signIn = signIn)
            val open: Effect<Action> = Effect.run { _ -> dependency(OpenURLClient).open(signIn.attempt.url) }
            if (signIn.attempt.mode != OpenCodeOAuthAttempt.Mode.Auto) {
                Reduced(next.copy(awaitingCode = true), open)
            } else {
                val server = state.server
                Reduced(
                    next,
                    Effect.merge(
                        open,
                        Effect.run<Action> { send ->
                            val status = NetworkRetry.policy.withValue(RetryPolicy.once) { poll(server, signIn) }
                            send(Action.SignInFinished(signIn.mcp, status, signIn.isMCP))
                        }.cancellable(signInID(state), cancelInFlight = true),
                    ),
                )
            }
        }

        is Action.CodeSubmitted -> {
            val signIn = state.signIn
            if (signIn == null || !state.awaitingCode) {
                Reduced(state)
            } else {
                val server = state.server
                val trimmed = action.code.trim()
                Reduced(
                    state.copy(awaitingCode = false),
                    Effect.run<Action> { send ->
                        try {
                            dependency(OpenCodeClient).completeIntegrationOAuth(server, signIn.integrationID, signIn.attempt.attemptID, trimmed)
                            send(Action.SignInFinished(signIn.mcp, OpenCodeOAuthStatus.Complete, signIn.isMCP))
                        } catch (error: OpenCodeClientError) {
                            send(Action.SignInFinished(signIn.mcp, OpenCodeOAuthStatus.Failed(error.message), signIn.isMCP))
                        }
                    }.cancellable(signInID(state), cancelInFlight = true),
                )
            }
        }

        Action.CodeCancelled -> {
            val signIn = state.signIn
            if (signIn == null) {
                Reduced(state)
            } else {
                val server = state.server
                Reduced(
                    state.copy(
                        awaitingCode = false,
                        signIn = null,
                        signingIn = null,
                        changingMCP = if (signIn.isMCP) state.changingMCP - signIn.mcp else state.changingMCP,
                    ),
                    Effect.merge(
                        Effect.cancel(signInID(state)),
                        Effect.run { _ ->
                            try {
                                dependency(OpenCodeClient).cancelIntegrationOAuth(server, signIn.integrationID, signIn.attempt.attemptID)
                            } catch (_: OpenCodeClientError) {
                            }
                        },
                    ),
                )
            }
        }

        is Action.SignInFinished -> {
            val isMCP = action.isMCP
            val next = state.copy(signIn = null, signingIn = null, awaitingCode = false)
            if (action.status != OpenCodeOAuthStatus.Complete) {
                if (!isMCP) return Reduced(next.copy(accountError = localized(R.string.settings_provider_sign_in_failed, action.name)))
                AppLog.network.notice("MCP sign-in ended without completing")
                Reduced(
                    next.copy(
                        changingMCP = next.changingMCP - action.name,
                        mcpError = "Couldn’t sign in to ${action.name}",
                    ),
                )
            } else {
                if (!isMCP) Reduced(next, load(state).effect)
                else Reduced(next, changeConnection(state.server, action.name, true))
            }
        }

        is Action.MCPChanged -> load(state.copy(changingMCP = state.changingMCP - action.name))

        is Action.MCPChangeFailed -> {
            AppLog.network.notice("MCP connection change failed: ${action.message.length} chars")
            load(
                state.copy(
                    changingMCP = state.changingMCP - action.name,
                    mcpError = localized(R.string.settings_mcp_change_failed, action.name),
                ),
            )
        }

        Action.MCPAddTapped -> Reduced(
            state.copy(
                editingMCPName = "",
                editingMCPConfig = OpenCodeMCPConfig(type = "remote", url = ""),
                mcpError = null,
            ),
        )

        is Action.MCPEditTapped -> {
            val config = state.capabilities?.mcpServers?.firstOrNull { it.name == action.name }?.config
                ?: OpenCodeMCPConfig(type = "remote", url = "")
            Reduced(state.copy(editingMCPName = action.name, editingMCPConfig = config, mcpError = null))
        }

        Action.MCPEditorDismissed ->
            Reduced(if (state.isSavingMCP) state else state.copy(editingMCPName = null, editingMCPConfig = null, mcpError = null))

        is Action.MCPSaveTapped -> saveMCP(state, action)

        is Action.MCPSaveFinished -> load(
            state.copy(
                isSavingMCP = false,
                editingMCPName = null,
                editingMCPConfig = null,
                changingMCP = state.changingMCP - action.name,
                mcpError = action.error,
            ),
        )

        is Action.MCPRemoveTapped -> Reduced(state.copy(pendingRemoveMCP = action.name, mcpError = null))

        Action.MCPRemoveDismissed ->
            Reduced(if (state.isRemovingMCP) state else state.copy(pendingRemoveMCP = null, mcpError = null))

        Action.MCPRemoveConfirmed -> removeMCP(state)

        is Action.MCPRemoveFinished -> load(
            state.copy(
                isRemovingMCP = false,
                pendingRemoveMCP = null,
                changingMCP = state.changingMCP - action.name,
                mcpError = action.error,
            ),
        )

        is Action.AccountRemoveTapped ->
            if (action.account.credentialID == null || action.account.method == OpenCodeAccount.Method.Environment) Reduced(state)
            else Reduced(state.copy(pendingRemoveAccount = action.account, accountError = null))

        Action.AccountRemoveDismissed ->
            Reduced(if (state.isRemovingAccount) state else state.copy(pendingRemoveAccount = null, accountError = null))

        Action.AccountRemoveConfirmed -> removeAccount(state)

        is Action.AccountRemoveFinished -> load(
            state.copy(
                isRemovingAccount = false,
                pendingRemoveAccount = null,
                accountError = action.error,
            ),
        )

        Action.CustomProviderAddTapped -> Reduced(
            state.copy(isAddingCustomProvider = true, editingCustomProvider = null, customProviderError = null),
        )

        is Action.CustomProviderEditTapped -> Reduced(
            state.copy(
                isAddingCustomProvider = false,
                editingCustomProvider = state.capabilities?.customProviders?.firstOrNull { it.id == action.id },
                customProviderError = null,
            ),
        )

        Action.CustomProviderEditorDismissed ->
            Reduced(
                if (state.isSavingCustomProvider) state else state.copy(
                    isAddingCustomProvider = false,
                    editingCustomProvider = null,
                    customProviderError = null,
                ),
            )

        is Action.CustomProviderSaveTapped -> saveCustomProvider(state, action)

        is Action.CustomProviderSaveFinished -> load(
            state.copy(
                isSavingCustomProvider = false,
                savingCustomProviderID = null,
                isAddingCustomProvider = false,
                editingCustomProvider = null,
                customProviderError = action.error,
            ),
        )

        is Action.CustomProviderRemoveTapped ->
            Reduced(state.copy(pendingRemoveCustomProvider = action.provider, customProviderError = null))

        Action.CustomProviderRemoveDismissed ->
            Reduced(if (state.isRemovingCustomProvider) state else state.copy(pendingRemoveCustomProvider = null, customProviderError = null))

        Action.CustomProviderRemoveConfirmed -> removeCustomProvider(state)

        is Action.CustomProviderRemoveFinished -> load(
            state.copy(
                isRemovingCustomProvider = false,
                pendingRemoveCustomProvider = null,
                customProviderError = action.error,
            ),
        )

        Action.SkillSourceAddTapped -> Reduced(state.copy(isAddingSkillSource = true, skillSourceError = null))

        Action.SkillSourceDismissed ->
            Reduced(if (state.isSavingSkillSource || state.isCreatingSkill) state else state.copy(isAddingSkillSource = false, pendingRemoveSkillSource = null, skillCreateOpen = false, skillSourceError = null))

        is Action.SkillSourceSubmitted -> addSkillSource(state, action.source)

        is Action.SkillSourceFinished -> load(
            state.copy(isAddingSkillSource = false, isSavingSkillSource = false, skillSourceError = action.error),
        )

        is Action.SkillSourceRemoveTapped -> Reduced(state.copy(pendingRemoveSkillSource = action.source, skillSourceError = null))

        is Action.SkillSourceRemoveConfirmed -> removeSkillSource(state, action.source)

        is Action.SkillSourceRemoveFinished -> load(
            state.copy(pendingRemoveSkillSource = null, skillSourceError = action.error),
        )

        Action.SkillCreateTapped -> Reduced(state.copy(skillCreateOpen = true, isCreatingSkill = false, skillCreateError = null))

        is Action.SkillCreateSubmitted -> createSkill(state, action)

        is Action.SkillCreateFinished -> load(
            state.copy(isCreatingSkill = false, skillCreateOpen = false, skillCreateError = action.error),
        )
    }

    private fun addSkillSource(state: State, raw: String): Reduced<State, Action> {
        if (state.isSavingSkillSource) return Reduced(state)
        val source = raw.trim()
        val current = state.capabilities?.skillSources.orEmpty()
        val error = when {
            source.isEmpty() -> localized(R.string.settings_skill_source_required)
            source in current -> localized(R.string.settings_skill_source_duplicate)
            else -> null
        }
        if (error != null) return Reduced(state.copy(skillSourceError = error))
        val server = state.server
        val sources = current + source
        return Reduced(
            state.copy(isSavingSkillSource = true, skillSourceError = null),
            Effect.run<Action> { send ->
                try {
                    dependency(OpenCodeClient).setSkillSources(server, sources)
                    send(Action.SkillSourceFinished(null))
                } catch (error: OpenCodeClientError) {
                    send(Action.SkillSourceFinished(error.message))
                }
            }.cancellable(skillSourceChangeID(state), cancelInFlight = true),
        )
    }

    private fun removeSkillSource(state: State, source: String): Reduced<State, Action> {
        if (state.isSavingSkillSource) return Reduced(state)
        val server = state.server
        val sources = state.capabilities?.skillSources.orEmpty() - source
        return Reduced(
            state.copy(isSavingSkillSource = true, skillSourceError = null),
            Effect.run<Action> { send ->
                try {
                    dependency(OpenCodeClient).setSkillSources(server, sources)
                    send(Action.SkillSourceRemoveFinished(null))
                } catch (error: OpenCodeClientError) {
                    send(Action.SkillSourceRemoveFinished(error.message))
                }
            }.cancellable(skillSourceChangeID(state), cancelInFlight = true),
        )
    }

    private fun createSkill(state: State, action: Action.SkillCreateSubmitted): Reduced<State, Action> {
        if (state.isCreatingSkill) return Reduced(state)
        if (action.name.isBlank() || action.body.isBlank()) {
            return Reduced(state.copy(skillCreateError = localized(R.string.settings_skill_source_required)))
        }
        val server = state.server
        return Reduced(
            state.copy(isCreatingSkill = true, skillCreateError = null),
            Effect.run<Action> { send ->
                try {
                    dependency(OpenCodeClient).createGlobalSkill(server, action.name, action.description, action.body)
                    send(Action.SkillCreateFinished(null))
                } catch (error: OpenCodeClientError) {
                    send(Action.SkillCreateFinished(error.message))
                }
            }.cancellable(skillSourceChangeID(state), cancelInFlight = true),
        )
    }

    private fun signInTapped(state: State, name: String): Reduced<State, Action> {
        if (name in state.changingMCP || state.signingIn != null) return Reduced(state)
        // No integration to sign in with: connecting runs the server's own auth.
        val integrationID = state.capabilities?.mcpServers?.firstOrNull { it.name == name }?.integrationID
            ?: return setConnected(state, name, true)
        val server = state.server
        return Reduced(
            state.copy(changingMCP = state.changingMCP + name, signingIn = name, mcpError = null),
            Effect.merge(
                Effect.run { _ -> dependency(HapticsClient).play(Haptic.tap) },
                Effect.run<Action> { send ->
                    try {
                        val attempt = dependency(OpenCodeClient).startIntegrationOAuth(server, integrationID)
                        send(Action.SignInStarted(SignIn(name, integrationID, attempt)))
                    } catch (error: OpenCodeClientError) {
                        send(Action.SignInFinished(name, OpenCodeOAuthStatus.Failed(error.message), isMCP = true))
                    }
                }.cancellable(signInID(state), cancelInFlight = true),
            ),
        )
    }

    private fun integrationSignInTapped(state: State, integrationID: String): Reduced<State, Action> {
        if (state.signingIn != null) return Reduced(state)
        val server = state.server
        return Reduced(
            state.copy(signingIn = integrationID, accountError = null),
            Effect.run<Action> { send ->
                try {
                    val attempt = dependency(OpenCodeClient).startIntegrationOAuth(server, integrationID)
                    send(Action.SignInStarted(SignIn(integrationID, integrationID, attempt, isMCP = false)))
                } catch (error: OpenCodeClientError) {
                    send(Action.SignInFinished(integrationID, OpenCodeOAuthStatus.Failed(error.message), isMCP = false))
                }
            }.cancellable(signInID(state), cancelInFlight = true),
        )
    }

    private fun connectKey(state: State, action: Action.KeySubmitted): Reduced<State, Action> {
        if (action.key.isBlank() || state.isConnectingKey) return Reduced(state)
        val server = state.server
        val integrationID = action.integrationID
        return Reduced(
            state.copy(isConnectingKey = true, accountError = null),
            Effect.run<Action> { send ->
                try {
                    dependency(OpenCodeClient).connectIntegrationKey(server, integrationID, action.key.trim(), emptyMap())
                    send(Action.KeyFinished(integrationID, null))
                } catch (error: OpenCodeClientError) {
                    send(Action.KeyFinished(integrationID, error.message))
                }
            },
        )
    }

    private fun saveMCP(state: State, action: Action.MCPSaveTapped): Reduced<State, Action> {
        if (state.isSavingMCP) return Reduced(state)
        val name = action.name.trim()
        val error = when {
            name.isEmpty() -> localized(R.string.settings_mcp_name_required)
            !Regex("[a-zA-Z0-9_-]+").matches(name) -> localized(R.string.settings_mcp_name_invalid)
            action.config.isRemote && action.config.url.isNullOrBlank() -> localized(R.string.settings_mcp_url_required)
            action.config.isRemote && action.config.url?.trim()?.startsWith("http://") != true && action.config.url?.trim()?.startsWith("https://") != true -> localized(R.string.settings_mcp_url_invalid)
            !action.config.isRemote && action.config.command.isNullOrEmpty() -> localized(R.string.settings_mcp_command_required)
            else -> null
        }
        if (error != null) return Reduced(state.copy(mcpError = error))
        val server = state.server
        val config = action.config.copy(
            url = action.config.url?.trim()?.takeIf(String::isNotEmpty),
            command = action.config.command?.map(String::trim)?.filter(String::isNotEmpty)?.takeIf(List<String>::isNotEmpty),
            cwd = action.config.cwd?.trim()?.takeIf(String::isNotEmpty),
        )
        return Reduced(
            state.copy(
                editingMCPName = name,
                editingMCPConfig = config,
                isSavingMCP = true,
                changingMCP = state.changingMCP + name,
                mcpError = null,
            ),
            Effect.merge(
                Effect.run { _ -> dependency(HapticsClient).play(Haptic.tap) },
                Effect.run<Action> { send ->
                    try {
                        val client = dependency(OpenCodeClient)
                        client.setMCPConfig(server, name, config)
                        client.persistMCPConfig(server, name, config)
                        send(Action.MCPSaveFinished(name, null))
                    } catch (error: OpenCodeClientError) {
                        send(Action.MCPSaveFinished(name, error.message))
                    }
                }.cancellable(mcpChangeID(state, name), cancelInFlight = true),
            ),
        )
    }

    private fun removeMCP(state: State): Reduced<State, Action> {
        val name = state.pendingRemoveMCP ?: return Reduced(state)
        if (state.isRemovingMCP) return Reduced(state)
        val server = state.server
        return Reduced(
            state.copy(isRemovingMCP = true, changingMCP = state.changingMCP + name, mcpError = null),
            Effect.run<Action> { send ->
                try {
                    val client = dependency(OpenCodeClient)
                    client.removeMCP(server, name)
                    client.persistMCPConfig(server, name, null)
                    send(Action.MCPRemoveFinished(name, null))
                } catch (error: OpenCodeClientError) {
                    send(Action.MCPRemoveFinished(name, error.message))
                }
            }.cancellable(mcpChangeID(state, name), cancelInFlight = true),
        )
    }

    private fun removeAccount(state: State): Reduced<State, Action> {
        val account = state.pendingRemoveAccount ?: return Reduced(state)
        val credentialID = account.credentialID ?: return Reduced(state)
        if (state.isRemovingAccount) return Reduced(state)
        val server = state.server
        return Reduced(
            state.copy(isRemovingAccount = true, accountError = null),
            Effect.run<Action> { send ->
                try {
                    dependency(OpenCodeClient).removeCredential(server, credentialID)
                    send(Action.AccountRemoveFinished(credentialID, null))
                } catch (error: OpenCodeClientError) {
                    send(Action.AccountRemoveFinished(credentialID, error.message))
                }
            }.cancellable(accountChangeID(state, credentialID), cancelInFlight = true),
        )
    }

    private fun saveCustomProvider(state: State, action: Action.CustomProviderSaveTapped): Reduced<State, Action> {
        if (state.isSavingCustomProvider) return Reduced(state)
        val id = action.id.trim()
        val name = action.name.trim()
        val baseURL = action.baseURL.trim()
        val modelIDs = action.modelIDs.map(String::trim).filter(String::isNotEmpty).distinct()
        val error = when {
            id.isEmpty() -> localized(R.string.settings_custom_provider_id_required)
            !Regex("[a-zA-Z0-9_.-]+").matches(id) -> localized(R.string.settings_custom_provider_id_invalid)
            name.isEmpty() -> localized(R.string.settings_custom_provider_name_required)
            baseURL.isEmpty() -> localized(R.string.settings_custom_provider_url_required)
            !baseURL.startsWith("http://") && !baseURL.startsWith("https://") -> localized(R.string.settings_custom_provider_url_invalid)
            modelIDs.isEmpty() -> localized(R.string.settings_custom_provider_models_required)
            else -> null
        }
        if (error != null) return Reduced(state.copy(customProviderError = error))
        val existing = state.editingCustomProvider?.raw ?: JsonObject(emptyMap())
        val existingSettings = existing["settings"] as? JsonObject ?: JsonObject(emptyMap())
        val existingModels = existing["models"] as? JsonObject ?: JsonObject(emptyMap())
        val settings = buildJsonObject {
            existingSettings.forEach { put(it.key, it.value) }
            put("baseURL", JsonPrimitive(baseURL))
            if (action.key.isNotBlank()) put("apiKey", JsonPrimitive(action.key.trim()))
        }
        val models = buildJsonObject {
            modelIDs.forEach { modelID ->
                put(modelID, existingModels[modelID] ?: buildJsonObject { put("name", JsonPrimitive(modelID)) })
            }
        }
        val raw = buildJsonObject {
            existing.forEach { put(it.key, it.value) }
            put("name", JsonPrimitive(name))
            put("package", existing["package"] ?: JsonPrimitive("aisdk:@ai-sdk/openai-compatible"))
            put("settings", settings)
            put("models", models)
        }
        val server = state.server
        return Reduced(
            state.copy(isSavingCustomProvider = true, savingCustomProviderID = id, customProviderError = null),
            Effect.run<Action> { send ->
                try {
                    dependency(OpenCodeClient).persistCustomProvider(server, id, raw)
                    send(Action.CustomProviderSaveFinished(id, null))
                } catch (error: OpenCodeClientError) {
                    send(Action.CustomProviderSaveFinished(id, error.message))
                }
            }.cancellable(customProviderChangeID(state, id), cancelInFlight = true),
        )
    }

    private fun removeCustomProvider(state: State): Reduced<State, Action> {
        val provider = state.pendingRemoveCustomProvider ?: return Reduced(state)
        if (state.isRemovingCustomProvider) return Reduced(state)
        val server = state.server
        val id = provider.id
        return Reduced(
            state.copy(isRemovingCustomProvider = true, customProviderError = null),
            Effect.run<Action> { send ->
                try {
                    dependency(OpenCodeClient).persistCustomProvider(server, id, null)
                    send(Action.CustomProviderRemoveFinished(id, null))
                } catch (error: OpenCodeClientError) {
                    send(Action.CustomProviderRemoveFinished(id, error.message))
                }
            }.cancellable(customProviderChangeID(state, id), cancelInFlight = true),
        )
    }

    private fun setConnected(state: State, name: String, connected: Boolean): Reduced<State, Action> {
        if (name in state.changingMCP) return Reduced(state)
        return Reduced(
            state.copy(changingMCP = state.changingMCP + name, mcpError = null),
            Effect.merge(
                Effect.run { _ -> dependency(HapticsClient).play(Haptic.tap) },
                changeConnection(state.server, name, connected),
            ),
        )
    }

    private fun changeConnection(server: OpenCodeServer, name: String, connected: Boolean): Effect<Action> =
        Effect.run { send ->
            try {
                dependency(OpenCodeClient).setMCPConnected(server, name, connected)
                send(Action.MCPChanged(name))
            } catch (error: OpenCodeClientError) {
                send(Action.MCPChangeFailed(name, error.message))
            }
        }

    private suspend fun poll(server: OpenCodeServer, signIn: SignIn): OpenCodeOAuthStatus {
        val client = dependency(OpenCodeClient)
        val clock = dependency(Clock)
        repeat(signInPollLimit) {
            try {
                clock.sleep(signInPollInterval)
                val status = client.integrationOAuthStatus(server, signIn.integrationID, signIn.attempt.attemptID)
                if (status != OpenCodeOAuthStatus.Pending) return status
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // Keep polling: one failed check doesn't end the sign-in.
            }
        }
        return OpenCodeOAuthStatus.Expired
    }

    private fun load(state: State): Reduced<State, Action> {
        val server = state.server
        return Reduced(
            state.copy(isLoading = true),
            Effect.run<Action> { send ->
                try {
                    send(Action.Loaded(dependency(OpenCodeClient).serverCapabilities(server)))
                } catch (error: OpenCodeClientError) {
                    send(Action.LoadFailed(error.message))
                }
            }.cancellable(loadID(state), cancelInFlight = true),
        )
    }
}

/**
 * Port of TCA's `@Dependency(\.openURL)` as Server Details uses it: opens a sign-in page in the
 * system browser. No other module offers a URL opener yet.
 */
class OpenURLClient(val open: suspend (URI) -> Unit) {
    companion object Key : DependencyKey<OpenURLClient> {
        override val liveValue: OpenURLClient by lazy {
            val context = dependency(AppContext)
            OpenURLClient { url ->
                withContext(Dispatchers.Main) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, url.toString().toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: ActivityNotFoundException) {
                        AppLog.app.notice("No app opens the sign-in page")
                    }
                }
            }
        }
        override val testValue = OpenURLClient { throw AssertionError("Unimplemented: OpenURLClient.open") }
    }
}
