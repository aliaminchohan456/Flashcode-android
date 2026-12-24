package ai.opencode.feature.settings

import ai.opencode.core.store.observe
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Settings › Developer › Local Engine: the maintenance controls for the on-device OpenCode engine.
 * These are advanced, device-only tools; the main Settings page stays focused on everyday preferences.
 */
@Composable
fun LocalEngineSettingsView(store: SettingsStore) {
    val runtimeVersion by store.observe { it.runtimeVersion }
    val runtimeStatus by store.observe { it.runtimeStatus }
    val runtimeProgress by store.observe { it.runtimeProgress }
    val runtimeError by store.observe { it.runtimeError }
    val toolchainVersion by store.observe { it.toolchainVersion }
    val toolchainStatus by store.observe { it.toolchainStatus }
    val toolchainProgress by store.observe { it.toolchainProgress }
    val toolchainError by store.observe { it.toolchainError }
    val folders by store.observe { it.safFolders }
    val runtimeHeader = stringResource(R.string.settings_runtime_title)
    val toolchainHeader = stringResource(R.string.settings_toolchain_title)
    val foldersHeader = stringResource(R.string.settings_folders_title)
    val foldersDescription = stringResource(R.string.settings_local_engine_folders_description)
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) store.send(SettingsFeature.Action.SafFolderGranted(uri.toString()))
    }

    SettingsPageScaffold(title = stringResource(R.string.settings_local_engine_title), store = store) {
        settingsSection(
            key = "local-runtime",
            header = runtimeHeader,
            footer = {
                if (runtimeError != null) {
                    Text(runtimeError.orEmpty(), style = SettingsText.summary, color = OpenCodeTheme.colors.destructive)
                } else {
                    SettingsFooterText(stringResource(R.string.settings_local_engine_runtime_description))
                }
            },
        ) {
            if (runtimeVersion.isNotBlank()) {
                SettingsValueRow(stringResource(R.string.settings_local_engine_version_label), runtimeVersion)
                SettingsDivider()
            }
            SettingsValueRow(stringResource(R.string.settings_local_engine_status_label), runtimeStatusLabel(runtimeStatus, runtimeProgress))
            SettingsDivider()
            SettingsButtonRow(
                title = stringResource(R.string.settings_runtime_check),
                onClick = { store.send(SettingsFeature.Action.RuntimeCheckTapped) },
                symbol = SFSymbol.ArrowClockwise,
                enabled = runtimeStatus != "downloading",
            )
            when (runtimeStatus) {
                "downloading" -> {
                    SettingsDivider()
                    SettingsButtonRow(stringResource(R.string.settings_runtime_cancel), onClick = { store.send(SettingsFeature.Action.RuntimeDownloadCancelled) })
                }
                "available" -> {
                    SettingsDivider()
                    SettingsButtonRow(
                        title = stringResource(R.string.settings_runtime_download),
                        onClick = { store.send(SettingsFeature.Action.RuntimeDownloadTapped) },
                        symbol = SFSymbol.SquareAndArrowDown,
                    )
                }
                "ready" -> {
                    SettingsDivider()
                    SettingsButtonRow(
                        title = stringResource(R.string.settings_runtime_apply),
                        onClick = { store.send(SettingsFeature.Action.RuntimeApplyTapped) },
                        symbol = SFSymbol.CheckmarkCircle,
                    )
                }
                "installed" -> {
                    SettingsDivider()
                    SettingsButtonRow(
                        title = stringResource(R.string.settings_runtime_rollback),
                        onClick = { store.send(SettingsFeature.Action.RuntimeRollbackTapped) },
                        symbol = SFSymbol.ArrowCounterclockwise,
                    )
                }
            }
        }

        settingsSection(
            key = "local-toolchain",
            header = toolchainHeader,
            footer = {
                if (toolchainError != null) {
                    Text(toolchainError.orEmpty(), style = SettingsText.summary, color = OpenCodeTheme.colors.destructive)
                } else {
                    SettingsFooterText(stringResource(R.string.settings_local_engine_toolchain_description))
                }
            },
        ) {
            if (toolchainVersion.isNotBlank()) {
                SettingsValueRow(stringResource(R.string.settings_local_engine_version_label), toolchainVersion)
                SettingsDivider()
            }
            SettingsValueRow(stringResource(R.string.settings_local_engine_status_label), toolchainStatusLabel(toolchainStatus, toolchainProgress))
            when (toolchainStatus) {
                "downloading" -> {
                    SettingsDivider()
                    SettingsButtonRow(stringResource(R.string.settings_toolchain_cancel), onClick = { store.send(SettingsFeature.Action.ToolchainDownloadCancelled) })
                }
                "available" -> {
                    SettingsDivider()
                    SettingsButtonRow(
                        title = stringResource(R.string.settings_toolchain_download),
                        onClick = { store.send(SettingsFeature.Action.ToolchainDownloadTapped) },
                        symbol = SFSymbol.SquareAndArrowDown,
                    )
                    SettingsDivider()
                    SettingsButtonRow(
                        title = stringResource(R.string.settings_toolchain_check),
                        onClick = { store.send(SettingsFeature.Action.ToolchainCheckTapped) },
                        symbol = SFSymbol.ArrowClockwise,
                    )
                }
                "installed", "current" -> {
                    SettingsDivider()
                    SettingsButtonRow(
                        title = stringResource(R.string.settings_toolchain_remove),
                        onClick = { store.send(SettingsFeature.Action.ToolchainRemoveTapped) },
                        destructive = true,
                    )
                }
                else -> {
                    SettingsDivider()
                    SettingsButtonRow(
                        title = stringResource(R.string.settings_toolchain_check),
                        onClick = { store.send(SettingsFeature.Action.ToolchainCheckTapped) },
                        symbol = SFSymbol.ArrowClockwise,
                    )
                }
            }
        }

        settingsSection(
            key = "saf-folders",
            header = foldersHeader,
            footer = footerText(foldersDescription),
        ) {
            for (uri in folders.sorted()) {
                SettingsRowFrame {
                    SettingsIcon(SFSymbol.Folder, SettingsTint.Orange)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            folderDisplayName(uri, stringResource(R.string.settings_local_engine_folder_fallback)),
                            style = SettingsText.title,
                            color = OpenCodeTheme.colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource(R.string.settings_local_engine_folder_note),
                            style = SettingsText.summary,
                            color = OpenCodeTheme.colors.secondaryText,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { store.send(SettingsFeature.Action.SafFolderOpened(uri)) }) {
                                Text(stringResource(R.string.settings_folders_open))
                            }
                            TextButton(
                                onClick = { store.send(SettingsFeature.Action.SafFolderRemoved(uri)) },
                                colors = ButtonDefaults.textButtonColors(contentColor = OpenCodeTheme.colors.destructive),
                            ) {
                                Text(stringResource(R.string.settings_folders_remove))
                            }
                        }
                    }
                }
                SettingsDivider(inset = true)
            }
            SettingsButtonRow(
                title = stringResource(R.string.settings_folders_add),
                onClick = { folderLauncher.launch(null) },
                symbol = SFSymbol.FolderBadgePlus,
            )
        }
    }
}

@Composable
private fun runtimeStatusLabel(status: String, progress: Float): String = when (status) {
    "bundled" -> stringResource(R.string.settings_local_engine_runtime_bundled)
    "current" -> stringResource(R.string.settings_local_engine_runtime_current)
    "available" -> stringResource(R.string.settings_local_engine_runtime_available)
    "downloading" -> stringResource(R.string.settings_local_engine_runtime_downloading, (progress.coerceIn(0f, 1f) * 100).roundToInt())
    "ready" -> stringResource(R.string.settings_local_engine_runtime_ready)
    "installed" -> stringResource(R.string.settings_local_engine_runtime_installed)
    "failed" -> stringResource(R.string.settings_local_engine_runtime_failed)
    else -> status
}

@Composable
private fun toolchainStatusLabel(status: String, progress: Float): String = when (status) {
    "idle" -> stringResource(R.string.settings_local_engine_toolchain_idle)
    "current" -> stringResource(R.string.settings_local_engine_toolchain_current)
    "available" -> stringResource(R.string.settings_local_engine_toolchain_available)
    "downloading" -> stringResource(R.string.settings_local_engine_toolchain_downloading, (progress.coerceIn(0f, 1f) * 100).roundToInt())
    "installed" -> stringResource(R.string.settings_local_engine_toolchain_installed)
    "failed" -> stringResource(R.string.settings_local_engine_toolchain_failed)
    else -> status
}

private fun folderDisplayName(uri: String, fallback: String): String {
    val decoded = android.net.Uri.decode(uri).trimEnd('/')
    val tail = decoded.substringAfterLast('/').substringAfterLast(':')
    return tail.ifBlank { fallback }
}
