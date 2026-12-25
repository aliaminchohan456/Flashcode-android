package ai.opencode.feature.settings

import ai.opencode.core.R as CoreR
import ai.opencode.core.sharing.SharedKeys
import ai.opencode.core.sharing.shared
import ai.opencode.server.ServerSharedKeys
import ai.opencode.server.model.AgentDisplayName
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource

/**
 * Settings › Agent: the Build / Plan / custom agent new sessions start as. The composer no longer
 * carries an agent chip; the default is picked here and stored in the same shared key the session
 * reducers already read when a draft is created or sent.
 */
@Composable
fun AgentSettingsView(store: SettingsStore) {
    val agentSelection by remember { shared(SharedKeys.agentSelection).flow }.collectAsState()
    val defaultAgent by remember { shared(SharedKeys.defaultAgentID).flow }.collectAsState()
    val agents by remember { shared(ServerSharedKeys.knownPrimaryAgents).flow }.collectAsState()
    val send = { action: HomeSettingsFeature.Action -> store.send(SettingsFeature.Action.Settings(action)) }
    val serverDefault = stringResource(R.string.settings_sessions_server_default)
    val selectionHeader = stringResource(R.string.settings_agent_selection_header)
    val selectionFooter = stringResource(R.string.settings_agent_selection_footer)
    val defaultHeader = stringResource(R.string.settings_agent_default_header)
    val defaultFooter = stringResource(R.string.settings_agent_default_footer)
    SettingsPageScaffold(title = stringResource(R.string.settings_agent_title), store = store) {
        settingsSection(
            key = "agent-selection",
            header = selectionHeader,
            footer = footerText(selectionFooter),
        ) {
            SettingsToggleRow(
                stringResource(CoreR.string.core_experiment_agent_selection_title),
                checked = agentSelection,
                onCheckedChange = { send(HomeSettingsFeature.Action.AgentSelectionChanged(it)) },
            )
        }
        if (agentSelection) {
            settingsSection(
                key = "default-agent",
                header = defaultHeader,
                footer = footerText(defaultFooter),
            ) {
                val options = buildList {
                    add(SettingsMenuOption("", serverDefault))
                    agents.forEach { add(SettingsMenuOption(it.id, it.displayName)) }
                    // A saved agent this server doesn't list stays choosable.
                    if (defaultAgent.isNotEmpty() && agents.none { it.id == defaultAgent }) {
                        add(SettingsMenuOption(defaultAgent, AgentDisplayName.titleCased(defaultAgent)))
                    }
                }
                SettingsMenuRow(
                    title = stringResource(R.string.settings_sessions_default_agent),
                    value = options.firstOrNull { it.value == defaultAgent }?.title ?: serverDefault,
                    selection = defaultAgent,
                    options = options,
                    onSelect = { send(HomeSettingsFeature.Action.DefaultAgentChanged(it)) },
                )
            }
        }
    }
}
