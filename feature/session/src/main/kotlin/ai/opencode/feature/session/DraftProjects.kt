package ai.opencode.feature.session

import ai.opencode.core.R as CoreR
import ai.opencode.core.ui.OpenCodeAlertDialog
import ai.opencode.core.ui.OpenCodeContentUnavailable
import ai.opencode.core.ui.OpenCodeIconButton
import ai.opencode.core.ui.OpenCodeIconButtonStyle
import ai.opencode.core.ui.OpenCodeSearchField
import ai.opencode.core.ui.OpenCodeTextField

import ai.opencode.core.motion.Motion
import ai.opencode.core.motion.MotionRollDirection
import ai.opencode.core.motion.MotionTransition
import ai.opencode.core.motion.rememberReduceMotion
import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.collectState
import ai.opencode.core.ui.AppTheme
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.server.model.OpenCodeProject
import ai.opencode.feature.composer.OpenCodeBottomSheet
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.text.Normalizer
import kotlin.math.roundToInt

/** The shipped defaults (developer tuning isn't ported). */
object ProjectPickerTunables {
    val rowInset = 16.dp
    val rowPadding = 10.dp
    val pathGap = 4.dp
    val accessoryWidth = 20.dp
    val sectionGap = 12.dp
    val searchGap = 8.dp
}

/**
 * Screen-local slots, not recency. A refresh or another pick must not move a folder out from under
 * the finger. An unlisted choice uses the last slot. A new draft visit or server starts again from
 * its current recency order.
 *
 * Immutable: [update] returns the next order. [identity] is the draft's
 * `SessionFeature.State.TaskIdentity` (typed `Any?` so this file doesn't depend on it).
 */
data class DraftProjectOrder(
    val projects: List<OpenCodeProject> = emptyList(),
    private val identity: Any? = null,
    private val hasIdentity: Boolean = false,
) {
    fun update(
        candidates: List<OpenCodeProject>,
        chosen: OpenCodeProject?,
        identity: Any?,
        limit: Int = RECENT_PROJECT_LIMIT,
    ): DraftProjectOrder {
        var projects = if (!hasIdentity || this.identity != identity) emptyList() else this.projects
        if (projects.isEmpty()) {
            val directories = HashSet<String>()
            projects = candidates.filter { directories.add(it.directory) }.take(limit)
        } else {
            // Refresh names/IDs without changing the folders' screen positions.
            val refreshed = projects.map { project -> candidates.firstOrNull { it.directory == project.directory } ?: project }.toMutableList()
            for (project in candidates) {
                if (refreshed.size >= limit) break
                if (refreshed.none { it.directory == project.directory }) refreshed += project
            }
            projects = refreshed
        }
        if (chosen != null && projects.none { it.directory == chosen.directory }) {
            projects = (if (projects.size == limit) projects.dropLast(1) else projects) + chosen
        }
        return DraftProjectOrder(projects, identity, hasIdentity = true)
    }

    companion object {
        const val RECENT_PROJECT_LIMIT = 5
    }
}

/**
 * The header's project name, replaced with an upward slide-and-fade when it changes; a cross-fade
 * under Reduce Motion.
 */
@Composable
fun ProjectHeaderSubtitle(
    project: String,
    modifier: Modifier = Modifier,
    animates: Boolean = true,
    content: @Composable (String) -> Unit = { Text(it) },
) {
    val reducedMotion = rememberReduceMotion()
    val density = LocalDensity.current
    AnimatedContent(
        targetState = project,
        modifier = modifier,
        transitionSpec = {
            // A subtitle swapped in place without animation doesn't move.
            if (!animates) (fadeIn(snap()) togetherWith fadeOut(snap())) using null
            else MotionTransition.roll(MotionRollDirection.Up, reducedMotion, density).content
        },
        label = "projectHeaderSubtitle",
    ) { content(it) }
}

/**
 * A draft's projects, set as a horizontal row of Antigravity-style navy pills above the composer:
 * recent projects first (the chosen one bright with a filled folder), then All Projects, which
 * opens the Project sheet and browses the server's folders. While composing, only the chosen
 * project pill stays; with no project chosen, only All Projects stays. Each pill is a 48 dp target.
 *
 * Values the SessionView group passes from `SessionFeature.State`:
 * @param identity `state.taskIdentity` (a new visit or server restarts the screen order).
 * @param projects `state.recentProjects` (recency order).
 * @param chosen `state.draftProject`; a listed one at its folder counts as it.
 * @param isComposing the composer has text or attachments.
 * @param onPick `.projectPicked(project)`.
 * @param onAll opens the Project sheet (`.projectButtonTapped`).
 */
@Composable
fun DraftProjectList(
    identity: Any?,
    projects: List<OpenCodeProject>,
    chosen: OpenCodeProject?,
    isComposing: Boolean,
    onPick: (OpenCodeProject) -> Unit,
    onAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var order by remember { mutableStateOf(DraftProjectOrder()) }
    val visible = order.update(projects, chosen, identity)
    SideEffect { if (visible != order) order = visible }
    val shown = visible.projects
    val chosenIndex = shown.indexOfFirst { isChosen(it, chosen) }
    val composing = isComposing
    val scroll = rememberScrollState()
    Row(
        modifier
            .testTag("draft-projects")
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (composing) {
            // Composing keeps only the chosen project pill, or All Projects when none is chosen.
            if (chosenIndex >= 0) {
                val project = shown[chosenIndex]
                DraftProjectPill(
                    title = project.name,
                    symbol = SFSymbol.FolderFill,
                    highlighted = true,
                    onClick = onAll,
                    hint = stringResource(R.string.session_draft_project_choose_label),
                    tag = "draft-project-row",
                )
            } else {
                DraftProjectPill(
                    title = if (shown.isEmpty()) stringResource(R.string.session_project_choose_folder) else stringResource(R.string.session_project_all_projects),
                    symbol = if (shown.isEmpty()) SFSymbol.FolderBadgePlus else SFSymbol.Magnifyingglass,
                    highlighted = false,
                    onClick = onAll,
                    hint = null,
                    tag = "draft-projects-all",
                )
            }
        } else {
            shown.forEachIndexed { index, project ->
                val selected = index == chosenIndex
                DraftProjectPill(
                    title = project.name,
                    symbol = if (selected) SFSymbol.FolderFill else SFSymbol.Folder,
                    highlighted = selected,
                    onClick = if (selected) onAll else ({ onPick(project) }),
                    hint = null,
                    tag = "draft-project-row",
                )
            }
            DraftProjectPill(
                title = if (shown.isEmpty()) stringResource(R.string.session_project_choose_folder) else stringResource(R.string.session_project_all_projects),
                symbol = if (shown.isEmpty()) SFSymbol.FolderBadgePlus else SFSymbol.Magnifyingglass,
                highlighted = false,
                onClick = onAll,
                hint = null,
                tag = "draft-projects-all",
            )
        }
    }
}

/** Antigravity's project pill: a compact navy-glass capsule with a leading glyph and a chevron. */
@Composable
private fun DraftProjectPill(
    title: String,
    symbol: SFSymbol,
    highlighted: Boolean,
    onClick: () -> Unit,
    hint: String?,
    tag: String,
) {
    val colors = OpenCodeTheme.colors
    val navy = colors.isDark && colors.theme == AppTheme.OpenCode
    val fill = if (navy) Color(0xFF1A1C24) else colors.userBubble
    val edge = if (navy) Color(0xFF2C2E35) else colors.border
    val content = if (highlighted) colors.text else colors.secondaryText
    val selectedDescription = stringResource(R.string.session_project_selected_description)
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = hint, onClick = onClick)
            .testTag(tag)
            .clearAndSetSemantics {
                if (highlighted) stateDescription = selectedDescription
                contentDescription = title
                role = Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .heightIn(min = 34.dp)
                .clip(OpenCodeShape.capsule)
                .background(fill)
                .border(1.dp, edge, OpenCodeShape.capsule)
                .padding(start = 11.dp, end = 11.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OpenCodeIcon(symbol, contentDescription = null, size = 16.dp, tint = content.copy(alpha = if (highlighted) 0.9f else 0.72f))
            Text(
                title,
                style = OpenCodeTextStyles.subheadline.copy(fontWeight = FontWeight.Medium),
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            OpenCodeIcon(SFSymbol.ChevronDown, contentDescription = null, size = 12.dp, tint = content.copy(alpha = 0.62f))
        }
    }
}

private fun isChosen(project: OpenCodeProject, chosen: OpenCodeProject?): Boolean =
    chosen != null && (project.id == chosen.id || project.directory == chosen.directory)

/**
 * Search, Choose Folder… (the server's folders), then every project, the chosen one checked. One
 * navigation stack throughout, so nothing swaps under it while it slides away.
 *
 * Values the SessionView group passes from `SessionFeature`:
 * @param projects `state.filteredProjects`.
 * @param draftProject `state.draftProject`.
 * @param projectFilter `state.projectFilter`, with [onProjectFilterChange] its binding.
 * @param onProjectPicked `.projectPicked(project)`.
 * @param onCancel Cancel and swipe-away: `activePicker = nil` (binding).
 * @param folderBrowser `store.scope(\.folderBrowser, \.folderBrowser.presented)`, or null when
 *   the session can't browse folders (Choose Folder… is hidden).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProjectPickerSheet(
    projects: List<OpenCodeProject>,
    draftProject: OpenCodeProject?,
    projectFilter: String,
    onProjectFilterChange: (String) -> Unit,
    onProjectPicked: (OpenCodeProject) -> Unit,
    onCancel: () -> Unit,
    folderBrowser: StoreOf<FolderBrowserFeature.State, FolderBrowserFeature.Action>?,
) {
    // Half of it there showed only the title, the search and a row under the gesture bar.
    val compactHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 480.dp
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = compactHeight)
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(imeVisible) {
        if (imeVisible) sheetState.expand()
    }
    OpenCodeBottomSheet(onDismissRequest = onCancel, sheetState = sheetState, modifier = Modifier.imePadding()) {
        val routes = folderBrowser?.let { browser -> browser.collectState().value.routes }.orEmpty()
        BackHandler(enabled = routes.isNotEmpty()) {
            folderBrowser?.send(FolderBrowserFeature.Action.RoutesChanged(routes.dropLast(1)))
        }
        val slideSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
        AnimatedContent(
            targetState = routes,
            transitionSpec = {
                val forward = targetState.size >= initialState.size
                (slideInHorizontally { (if (forward) it else -it / 3) * slideSign } + fadeIn()) togetherWith
                    (slideOutHorizontally { (if (forward) -it / 3 else it) * slideSign } + fadeOut())
            },
            contentKey = { it.size to it.lastOrNull() },
            label = "projectPickerStack",
        ) { stack ->
            val route = stack.lastOrNull()
            if (route == null || folderBrowser == null) {
                ProjectList(projects, draftProject, projectFilter, onProjectFilterChange, onProjectPicked, onCancel, folderBrowser)
            } else {
                // A climb replaces the folder in place: a fresh view loads it and clears the search.
                FolderBrowserView(folderBrowser, route)
            }
        }
    }
}

@Composable
private fun ProjectList(
    projects: List<OpenCodeProject>,
    draftProject: OpenCodeProject?,
    projectFilter: String,
    onProjectFilterChange: (String) -> Unit,
    onProjectPicked: (OpenCodeProject) -> Unit,
    onCancel: () -> Unit,
    folderBrowser: StoreOf<FolderBrowserFeature.State, FolderBrowserFeature.Action>?,
) {
    Column(Modifier.fillMaxWidth()) {
        SheetTitleBar(
            title = stringResource(R.string.session_project_picker_title),
            leading = { TextButton(onClick = onCancel) { Text(stringResource(CoreR.string.common_cancel)) } },
        )
        SearchField(projectFilter, onProjectFilterChange)
        Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            LazyColumn(
                Modifier.fillMaxWidth().padding(top = ProjectPickerTunables.searchGap),
                contentPadding = WindowInsets.navigationBars.asPaddingValues(),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                if (folderBrowser != null) {
                    item(key = "choose-folder") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .background(sessionGroupedCard(), RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) {
                                    folderBrowser.send(FolderBrowserFeature.Action.RoutesChanged(folderBrowser.state.routes + FolderBrowserFeature.Route(folderBrowser.state.rootPath)))
                                }
                                .heightIn(min = 48.dp)
                                .padding(horizontal = ProjectPickerTunables.rowInset, vertical = ProjectPickerTunables.rowPadding),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.session_project_choose_folder), style = OpenCodeTextStyles.body, color = OpenCodeTheme.colors.accent, modifier = Modifier.weight(1f))
                            Box(Modifier.width(ProjectPickerTunables.accessoryWidth), contentAlignment = Alignment.Center) {
                                OpenCodeIcon(SFSymbol.FolderBadgePlus, contentDescription = null, size = 20.dp, tint = OpenCodeTheme.colors.accent)
                            }
                        }
                        Spacer(Modifier.size(ProjectPickerTunables.sectionGap))
                    }
                }
                items(projects, key = { it.id + "|" + it.directory }) { project ->
                    val chosen = isChosen(project, draftProject)
                    val selectedDescription = stringResource(R.string.session_project_selected_description)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .background(sessionGroupedCard())
                            .clickable(role = Role.Button) { onProjectPicked(project) }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = ProjectPickerTunables.rowInset, vertical = ProjectPickerTunables.rowPadding)
                            .clearAndSetSemantics {
                                contentDescription = project.name
                                stateDescription = listOfNotNull(if (chosen) selectedDescription else null, project.directory).joinToString(", ")
                                role = Role.Button
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ProjectPickerTunables.rowInset),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ProjectPickerTunables.pathGap)) {
                            Text(project.name, style = OpenCodeTextStyles.body, color = OpenCodeTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(project.directory, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        }
                        Box(Modifier.width(ProjectPickerTunables.accessoryWidth).alpha(if (chosen) 1f else 0f), contentAlignment = Alignment.Center) {
                            OpenCodeIcon(SFSymbol.Checkmark, contentDescription = null, size = 18.dp, tint = OpenCodeTheme.colors.accent)
                        }
                    }
                }
            }
            if (projectFilter.isNotEmpty() && projects.isEmpty()) SearchUnavailable(projectFilter)
        }
    }
}

/**
 * One folder on the server, its path, the folders inside it, and Select. The title menu climbs to
 * any folder above it.
 */
@Composable
fun FolderBrowserView(store: StoreOf<FolderBrowserFeature.State, FolderBrowserFeature.Action>, route: FolderBrowserFeature.Route) {
    val state by store.collectState()
    var filter by rememberSaveable(route) { mutableStateOf("") }
    val directory = state.directory(route)
    val listing = state.listings[route]
    val selectFolderDescription = stringResource(R.string.session_folder_select_description)
    val newWorkspaceDescription = stringResource(R.string.session_folder_new_workspace)
    val pathDescription = stringResource(R.string.session_folder_path_description)
    LaunchedEffect(route) { store.send(FolderBrowserFeature.Action.FolderAppeared(route)) }
    Column(Modifier.fillMaxWidth()) {
        var menuOpen by remember { mutableStateOf(false) }
        SheetTitleBar(
            title = directory?.let(FolderBrowserFeature::name) ?: stringResource(R.string.session_folder_title),
            onTitleClick = if (directory != null) ({ menuOpen = true }) else null,
            titleMenu = {
                if (directory != null) {
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        for (ancestor in state.ancestors(directory).asReversed()) {
                            DropdownMenuItem(
                                text = { Text(FolderBrowserFeature.name(ancestor)) },
                                leadingIcon = { OpenCodeIcon(SFSymbol.Folder, contentDescription = null, size = 20.dp) },
                                onClick = {
                                    menuOpen = false
                                    store.send(FolderBrowserFeature.Action.AncestorTapped(ancestor))
                                },
                            )
                        }
                    }
                }
            },
            leading = {
                TextButton(onClick = { store.send(FolderBrowserFeature.Action.RoutesChanged(state.routes.dropLast(1))) }) { Text(stringResource(CoreR.string.common_back)) }
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.canCreateWorkspaces) {
                        OpenCodeIconButton(
                            symbol = SFSymbol.FolderBadgePlus,
                            contentDescription = newWorkspaceDescription,
                            onClick = { store.send(FolderBrowserFeature.Action.NewWorkspaceTapped) },
                            style = OpenCodeIconButtonStyle.Standard,
                            enabled = !state.isCreatingWorkspace,
                        )
                    }
                    TextButton(
                        onClick = { store.send(FolderBrowserFeature.Action.SelectTapped(route)) },
                        enabled = state.canSelect(route),
                        modifier = Modifier.semantics {
                            contentDescription = selectFolderDescription
                            stateDescription = directory ?: ""
                        },
                    ) { Text(stringResource(R.string.session_folder_select), fontWeight = FontWeight.SemiBold) }
                }
            },
        )
        SearchField(filter, { filter = it })
        if (directory != null) {
            Text(
                directory,
                style = OpenCodeTextStyles.footnote,
                color = OpenCodeTheme.colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .semantics {
                        contentDescription = pathDescription
                        stateDescription = directory
                    },
            )
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 240.dp).weight(1f, fill = false)) {
            val loaded = (listing as? FolderBrowserFeature.Listing.Loaded)?.listing
            val folders = loaded?.folders?.let { visibleFolders(it, filter) }.orEmpty()
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
                items(folders, key = { it }) { folder ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                store.send(FolderBrowserFeature.Action.RoutesChanged(state.routes + FolderBrowserFeature.Route(folder)))
                            }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OpenCodeIcon(SFSymbol.Folder, contentDescription = null, size = 22.dp, tint = OpenCodeTheme.colors.accent)
                        Text(FolderBrowserFeature.name(folder), style = OpenCodeTextStyles.body, color = OpenCodeTheme.colors.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        OpenCodeIcon(SFSymbol.ChevronRight, contentDescription = null, size = 16.dp, tint = OpenCodeTheme.colors.tertiaryText)
                    }
                }
            }
            when (listing) {
                null, FolderBrowserFeature.Listing.Loading -> Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is FolderBrowserFeature.Listing.Failed -> OpenCodeContentUnavailable(
                    symbol = SFSymbol.ExclamationmarkTriangle,
                    title = stringResource(R.string.session_folder_open_failed_title),
                    modifier = Modifier.fillMaxSize(),
                    description = listing.message,
                    action = stringResource(CoreR.string.common_try_again),
                    onAction = { store.send(FolderBrowserFeature.Action.RetryTapped(route)) },
                )
                is FolderBrowserFeature.Listing.Loaded -> if (folders.isEmpty()) {
                    if (filter.isEmpty()) OpenCodeContentUnavailable(SFSymbol.Folder, stringResource(R.string.session_folder_empty_title), Modifier.fillMaxSize()) else SearchUnavailable(filter)
                }
            }
        }
    }
    if (state.isNewWorkspaceOpen) NewWorkspaceDialog(store, state)
}

@Composable
private fun NewWorkspaceDialog(store: StoreOf<FolderBrowserFeature.State, FolderBrowserFeature.Action>, state: FolderBrowserFeature.State) {
    val errorMessage = when (state.workspaceError) {
        FolderBrowserFeature.State.WorkspaceError.InvalidName -> stringResource(R.string.session_folder_workspace_name_invalid)
        FolderBrowserFeature.State.WorkspaceError.Failed -> stringResource(R.string.session_folder_workspace_create_failed)
        null -> null
    }
    OpenCodeAlertDialog(
        onDismissRequest = { store.send(FolderBrowserFeature.Action.NewWorkspaceDismissed) },
        title = { Text(stringResource(R.string.session_folder_new_workspace)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.session_folder_new_workspace_description), style = OpenCodeTextStyles.subheadline, color = OpenCodeTheme.colors.secondaryText)
                OpenCodeTextField(
                    value = state.newWorkspaceName,
                    onValueChange = { store.send(FolderBrowserFeature.Action.NewWorkspaceNameChanged(it)) },
                    label = stringResource(R.string.session_folder_workspace_name),
                    enabled = !state.isCreatingWorkspace,
                    isError = errorMessage != null,
                    supportingText = errorMessage,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { store.send(FolderBrowserFeature.Action.CreateWorkspaceTapped) },
                enabled = !state.isCreatingWorkspace && state.newWorkspaceName.isNotBlank(),
            ) { Text(stringResource(CoreR.string.common_add)) }
        },
        dismissButton = {
            TextButton(
                onClick = { store.send(FolderBrowserFeature.Action.NewWorkspaceDismissed) },
                enabled = !state.isCreatingWorkspace,
            ) { Text(stringResource(CoreR.string.common_cancel)) }
        },
    )
}

/** Case- and diacritic-insensitive. */
private fun visibleFolders(folders: List<String>, filter: String): List<String> {
    if (filter.isEmpty()) return folders
    val needle = folded(filter)
    return folders.filter { folded(FolderBrowserFeature.name(it)).contains(needle) }
}

private val combiningMarks = Regex("\\p{Mn}+")
private fun folded(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).replace(combiningMarks, "").lowercase()

@Composable
private fun sessionGroupedCard(): Color = OpenCodeTheme.colors.userBubble

@Composable
internal fun SheetTitleBar(
    title: String,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
    onTitleClick: (() -> Unit)? = null,
    titleMenu: @Composable () -> Unit = {},
) {
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp)) {
        Box(Modifier.align(Alignment.CenterStart)) { leading() }
        Box(Modifier.align(Alignment.Center).padding(horizontal = 96.dp)) {
            Row(
                Modifier
                    .then(if (onTitleClick != null) Modifier.clickable(role = Role.DropdownList, onClick = onTitleClick) else Modifier)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 8.dp)
                    .semantics { heading() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(title, style = OpenCodeTextStyles.headline, color = OpenCodeTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (onTitleClick != null) OpenCodeIcon(SFSymbol.ChevronDown, contentDescription = null, size = 16.dp, tint = OpenCodeTheme.colors.secondaryText)
            }
            titleMenu()
        }
        Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}

@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit) {
    OpenCodeSearchField(
        value = value,
        onValueChange = onValueChange,
        placeholder = stringResource(CoreR.string.common_search),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
}

@Composable
private fun SearchUnavailable(text: String) {
    OpenCodeContentUnavailable(
        SFSymbol.Magnifyingglass,
        stringResource(R.string.session_folder_search_empty_title, text),
        Modifier.fillMaxSize(),
        description = stringResource(R.string.session_folder_search_empty_message),
    )
}
