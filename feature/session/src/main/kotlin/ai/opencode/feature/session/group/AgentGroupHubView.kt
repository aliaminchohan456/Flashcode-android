package ai.opencode.feature.session.group

import ai.opencode.core.R as CoreR
import ai.opencode.core.dependencies.DateClient
import ai.opencode.core.dependencies.UuidClient
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.store.Reducer
import ai.opencode.core.store.Store
import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.collectState
import ai.opencode.core.ui.OpenCodeAlertDialog
import ai.opencode.core.ui.OpenCodeButtonRole
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeIconButton
import ai.opencode.core.ui.OpenCodeIconButtonStyle
import ai.opencode.core.ui.OpenCodePrimaryButton
import ai.opencode.core.ui.OpenCodeSecondaryButton
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeSwitch
import ai.opencode.core.ui.OpenCodeTextField
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.OpenCodeTopBar
import ai.opencode.core.ui.SFSymbol
import ai.opencode.core.ui.openCodeTapTarget
import ai.opencode.feature.session.FolderBrowserFeature
import ai.opencode.feature.session.R
import ai.opencode.feature.session.ProjectPickerSheet
import ai.opencode.feature.session.SessionFeature
import ai.opencode.feature.session.SessionView
import ai.opencode.server.OpenCodeClient
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.group.AgentGroup
import ai.opencode.server.group.AgentGroupAutonomy
import ai.opencode.server.group.AgentGroupMember
import ai.opencode.server.group.AgentGroupRuntimeClient
import ai.opencode.server.group.AgentGroupSnapshot
import ai.opencode.server.group.AgentGroupStoreClient
import ai.opencode.server.group.AgentGroupTimelineItem
import ai.opencode.server.model.OpenCodeModel
import ai.opencode.server.model.OpenCodeModelRef
import ai.opencode.server.model.OpenCodeProject
import ai.opencode.server.model.OpenCodeSession
import ai.opencode.server.runtime.LocalRuntimeClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import java.time.Instant
import kotlinx.coroutines.launch

private sealed interface HubPage {
    data object ListPage : HubPage
    data object NewGroupPage : HubPage
    data class RoomPage(val groupID: String) : HubPage
    data class InfoPage(val groupID: String) : HubPage
}

private data class MemberSessionPage(val groupID: String, val member: AgentGroupMember)
private data class MemberDmPage(val groupID: String, val memberID: String)

internal class AgentGroupHubHolder {
    val stores = mutableStateMapOf<String, Store<AgentGroupFeature.State, AgentGroupFeature.Action>>()
    var summaries by mutableStateOf<List<AgentGroupSnapshot>>(emptyList())

    fun createFresh(server: OpenCodeServer, group: AgentGroup): Store<AgentGroupFeature.State, AgentGroupFeature.Action> {
        val created = Store(AgentGroupFeature.State.fresh(server, group), AgentGroupFeature())
        stores[group.id] = created
        return created
    }

    fun adopt(server: OpenCodeServer, snapshot: AgentGroupSnapshot): Store<AgentGroupFeature.State, AgentGroupFeature.Action> {
        stores[snapshot.group.id]?.let { return it }
        val created = Store(AgentGroupFeature.State.restored(server, snapshot), AgentGroupFeature())
        stores[snapshot.group.id] = created
        return created
    }

    fun remove(groupID: String) {
        val store = stores.remove(groupID)
        if (store != null) {
            store.send(AgentGroupFeature.Action.Stopped)
            store.close()
        }
        summaries = summaries.filterNot { it.group.id == groupID }
    }

    fun closeAll() {
        for (store in stores.values) {
            store.send(AgentGroupFeature.Action.Stopped)
            store.close()
        }
        stores.clear()
    }
}

/**
 * Full-screen AI Agent Groups hub: saved groups list, New Group form, WhatsApp-style group room,
 * Group Info and each member's real OpenCode session view.
 */
@Composable
fun AgentGroupHubOverlay(
    server: OpenCodeServer,
    projects: List<OpenCodeProject>,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OpenCodeTheme.colors
    val holder = remember { AgentGroupHubHolder() }
    val storeClient = remember { dependency(AgentGroupStoreClient) }
    val pages = remember { mutableStateListOf<HubPage>(HubPage.ListPage) }
    var memberPage by remember { mutableStateOf<MemberSessionPage?>(null) }
    var dmPage by remember { mutableStateOf<MemberDmPage?>(null) }
    val currentServer by rememberUpdatedState(server)

    DisposableEffect(holder) {
        onDispose { holder.closeAll() }
    }

    fun popPage() {
        if (pages.size > 1) pages.removeAt(pages.lastIndex) else onClose()
    }

    BackHandler(enabled = true) {
        when {
            memberPage != null -> memberPage = null
            dmPage != null -> dmPage = null
            pages.size > 1 -> pages.removeAt(pages.lastIndex)
            else -> onClose()
        }
    }

    Surface(modifier = modifier.fillMaxSize(), color = colors.canvas) {
        Box(Modifier.fillMaxSize()) {
            when (val top = pages.last()) {
                HubPage.ListPage -> {
                    LaunchedEffect(top, currentServer) {
                        val all = try { storeClient.list() } catch (_: Exception) { emptyList() }
                        holder.summaries = all.filter { it.group.serverPersistenceID == currentServer.persistenceID }
                    }
                    AgentGroupListScreen(
                        summaries = holder.summaries,
                        server = server,
                        onNewGroup = { pages.add(HubPage.NewGroupPage) },
                        onOpenGroup = { snapshot ->
                            holder.adopt(server, snapshot)
                            pages.add(HubPage.RoomPage(snapshot.group.id))
                        },
                        onClose = onClose,
                    )
                }

                HubPage.NewGroupPage -> NewAgentGroupScreen(
                    server = server,
                    projects = projects,
                    onCancel = { popPage() },
                    onCreated = { group ->
                        holder.createFresh(server, group)
                        pages.remove(HubPage.NewGroupPage)
                        pages.add(HubPage.RoomPage(group.id))
                    },
                )

                is HubPage.RoomPage -> {
                    var store by remember(top.groupID) {
                        mutableStateOf(holder.stores[top.groupID])
                    }
                    LaunchedEffect(top.groupID) {
                        val existing = holder.stores[top.groupID]
                        if (existing != null) {
                            store = existing
                        } else {
                            val snapshot = try { storeClient.load(top.groupID) } catch (_: Exception) { null }
                            if (snapshot != null) store = holder.adopt(server, snapshot)
                            else if (pages.lastOrNull() == top) popPage()
                        }
                    }
                    val resolved = store
                    if (resolved == null) {
                        Box(Modifier.fillMaxSize())
                    } else {
                        AgentGroupRoomScreen(
                            store = resolved,
                            onBack = { popPage() },
                            onOpenInfo = { pages.add(HubPage.InfoPage(top.groupID)) },
                            onOpenMemberSession = { member -> memberPage = MemberSessionPage(top.groupID, member) },
                        )
                    }
                }

                is HubPage.InfoPage -> {
                    val store = holder.stores[top.groupID]
                    if (store == null) {
                        LaunchedEffect(top.groupID) { popPage() }
                        Box(Modifier.fillMaxSize())
                    } else {
                        GroupInfoScreen(
                            store = store,
                            onBack = { popPage() },
                            onOpenMemberDm = { member -> dmPage = MemberDmPage(top.groupID, member.id) },
                            onOpenMemberSession = { member -> memberPage = MemberSessionPage(top.groupID, member) },
                            onDeleted = {
                                holder.remove(top.groupID)
                                pages.clear()
                                pages.add(HubPage.ListPage)
                            },
                        )
                    }
                }
            }
            val dm = dmPage
            if (dm != null) {
                val dmStore = holder.stores[dm.groupID]
                if (dmStore == null) {
                    LaunchedEffect(dm) { dmPage = null }
                } else {
                    MemberDmScreen(
                        store = dmStore,
                        ownerMemberID = dm.memberID,
                        onBack = { dmPage = null },
                        onOpenSession = { member -> memberPage = MemberSessionPage(dm.groupID, member) },
                        modifier = Modifier.fillMaxSize().zIndex(2f).background(OpenCodeTheme.colors.canvas),
                    )
                }
            }
            val inspected = memberPage
            if (inspected != null) {
                MemberSessionHost(
                    server = currentServer,
                    sessionID = inspected.member.sessionID,
                    projects = projects,
                    onBack = { memberPage = null },
                    modifier = Modifier.fillMaxSize().zIndex(3f).background(OpenCodeTheme.colors.canvas),
                )
            }
        }
    }
}

@Composable
private fun AgentGroupListScreen(
    summaries: List<AgentGroupSnapshot>,
    server: OpenCodeServer,
    onNewGroup: () -> Unit,
    onOpenGroup: (AgentGroupSnapshot) -> Unit,
    onClose: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    Column(Modifier.fillMaxSize().background(colors.canvas)) {
        OpenCodeTopBar(
            title = {
                Text(stringResource(R.string.session_group_title), style = OpenCodeTextStyles.headline, color = colors.text)
            },
            navigation = {
                OpenCodeIconButton(
                    symbol = SFSymbol.ChevronLeft,
                    contentDescription = stringResource(CoreR.string.common_back),
                    onClick = onClose,
                    style = OpenCodeIconButtonStyle.Standard,
                )
            },
            actions = {
                OpenCodeIconButton(
                    symbol = SFSymbol.Plus,
                    contentDescription = stringResource(R.string.session_group_new_group),
                    onClick = onNewGroup,
                    style = OpenCodeIconButtonStyle.Standard,
                )
            },
        )
        if (summaries.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                OpenCodeIcon(SFSymbol.Person2, contentDescription = null, size = 48.dp, tint = colors.accent)
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.session_group_empty_title), style = OpenCodeTextStyles.title3, color = colors.text)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.session_group_empty_message),
                    style = OpenCodeTextStyles.subheadline,
                    color = colors.secondaryText,
                )
                Spacer(Modifier.height(24.dp))
                OpenCodePrimaryButton(
                    text = stringResource(R.string.session_group_new_group),
                    onClick = onNewGroup,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(summaries, key = { it.group.id }) { snapshot ->
                    GroupSummaryCard(snapshot = snapshot, onClick = { onOpenGroup(snapshot) })
                }
            }
        }
    }
}

@Composable
private fun GroupSummaryCard(snapshot: AgentGroupSnapshot, onClick: () -> Unit) {
    val colors = OpenCodeTheme.colors
    val active = snapshot.activeMembers
    val lastText = snapshot.timeline.lastOrNull {
        it is AgentGroupTimelineItem.AgentText || it is AgentGroupTimelineItem.UserText || it is AgentGroupTimelineItem.ImagePost
    }
    val preview = when (lastText) {
        is AgentGroupTimelineItem.ImagePost -> lastText.caption ?: stringResource(R.string.session_group_image_preview)
        is AgentGroupTimelineItem.AgentText -> {
            val sender = snapshot.members.firstOrNull { it.id == lastText.memberID }?.name
            if (sender != null) "$sender: ${lastText.text}" else lastText.text
        }
        is AgentGroupTimelineItem.UserText -> lastText.text
        else -> lastText?.let { (it as? AgentGroupTimelineItem.MemberJoined)?.let { joined -> "${joined.name} (${joined.role})" }.orEmpty() }.orEmpty()
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(OpenCodeShape.card)
            .background(colors.groupedCard)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    snapshot.group.title,
                    style = OpenCodeTextStyles.subheadline,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        R.string.session_group_members_time_summary,
                        groupMembersSummary(active.size),
                        formatGroupTime(snapshot.group.updatedAt),
                    ),
                    style = OpenCodeTextStyles.footnote,
                    color = colors.secondaryText,
                    maxLines = 1,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                active.take(4).forEach { member ->
                    AgentAvatar(name = member.name, colorIndex = member.colorIndex, isSupervisor = member.isSupervisor, size = 28.dp)
                }
            }
        }
        if (preview.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(preview, style = OpenCodeTextStyles.footnote, color = colors.secondaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun NewAgentGroupScreen(
    server: OpenCodeServer,
    projects: List<OpenCodeProject>,
    onCancel: () -> Unit,
    onCreated: (AgentGroup) -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val runtime = remember { dependency(LocalRuntimeClient) }
    val openCodeClient = remember { dependency(OpenCodeClient) }
    val uuid = remember { dependency(UuidClient) }
    val date = remember { dependency(DateClient) }

    var name by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf(TextFieldValue("")) }
    var directory by remember { mutableStateOf("") }
    var folderPickerOpen by remember { mutableStateOf(false) }
    var projectFilter by remember { mutableStateOf("") }
    var supervisorModel by remember { mutableStateOf<OpenCodeModelRef?>(null) }
    var teamModel by remember { mutableStateOf<OpenCodeModelRef?>(null) }
    var models by remember { mutableStateOf<List<OpenCodeModel>>(emptyList()) }
    var catalogDefault by remember { mutableStateOf<OpenCodeModel?>(null) }

    LaunchedEffect(server, directory) {
        try {
            val catalog = openCodeClient.modelCatalog(server, directory.ifBlank { null })
            models = catalog.models
            catalogDefault = catalog.defaultModel
        } catch (_: Exception) {
        }
    }

    val folderCallback by rememberUpdatedState { path: String ->
        directory = path
        folderPickerOpen = false
    }
    val folderStore: Store<FolderBrowserFeature.State, FolderBrowserFeature.Action> = remember(server) {
        val base = FolderBrowserFeature()
        Store<FolderBrowserFeature.State, FolderBrowserFeature.Action>(
            initialState = FolderBrowserFeature.State(
                server = server,
                rootPath = runtime.folderBrowserRoot(server),
                canCreateWorkspaces = runtime.isLocal(server),
            ),
            reducer = Reducer { state, action: FolderBrowserFeature.Action ->
                if (action is FolderBrowserFeature.Action.Delegate && action.delegate is FolderBrowserFeature.Delegate.Selected) {
                    folderCallback(action.delegate.directory)
                }
                base.reduce(state, action)
            },
        )
    }
    DisposableEffect(folderStore) { onDispose { folderStore.close() } }

    Column(Modifier.fillMaxSize().background(colors.canvas).imePadding()) {
        OpenCodeTopBar(
            title = {
                Text(stringResource(R.string.session_group_new_group_title), style = OpenCodeTextStyles.headline, color = colors.text)
            },
            navigation = {
                OpenCodeIconButton(
                    symbol = SFSymbol.ChevronLeft,
                    contentDescription = stringResource(CoreR.string.common_back),
                    onClick = onCancel,
                    style = OpenCodeIconButtonStyle.Standard,
                )
            },
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            OpenCodeTextField(
                value = detail,
                onValueChange = { detail = sanitizeIncomingTextField(it) },
                label = stringResource(R.string.session_group_detail_label),
                placeholder = stringResource(R.string.session_group_detail_placeholder),
                minLines = 5,
                modifier = Modifier.groupWordDeleteKeys(detail) { detail = sanitizeIncomingTextField(it) },
            )
            OpenCodeTextField(
                value = name,
                onValueChange = { name = sanitizeGroupInputText(it).take(80) },
                label = stringResource(R.string.session_group_title_label),
                placeholder = stringResource(R.string.session_group_title_placeholder),
                singleLine = true,
            )

            Column {
                Text(stringResource(R.string.session_group_folder_label), style = OpenCodeTextStyles.footnote, color = colors.secondaryText)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(OpenCodeShape.fill)
                        .background(colors.groupedCard)
                        .clickable(role = Role.Button) { folderPickerOpen = true }
                        .border(1.dp, colors.border, OpenCodeShape.fill)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OpenCodeIcon(SFSymbol.Folder, contentDescription = null, size = 22.dp, tint = if (directory.isBlank()) colors.secondaryText else colors.accent)
                    Column(Modifier.weight(1f)) {
                        if (directory.isBlank()) {
                            Text(stringResource(R.string.session_group_no_project), style = OpenCodeTextStyles.subheadline, color = colors.secondaryText)
                        } else {
                            Text(
                                directory.substringAfterLast('/').ifEmpty { directory },
                                style = OpenCodeTextStyles.subheadline,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                directory,
                                style = OpenCodeTextStyles.footnote,
                                fontFamily = ai.opencode.core.ui.OpenCodeFonts.monospace,
                                color = colors.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(stringResource(R.string.session_group_choose_folder), style = OpenCodeTextStyles.footnote, color = colors.accent)
                }
            }

            ModelSelectRow(
                server = server,
                label = stringResource(R.string.session_group_supervisor_model_label),
                selected = supervisorModel,
                models = models,
                defaultModel = catalogDefault,
                onSelect = { supervisorModel = it },
            )

            ModelSelectRow(
                server = server,
                label = stringResource(R.string.session_group_member_model_label),
                selected = teamModel,
                models = models,
                defaultModel = catalogDefault,
                onSelect = { teamModel = it },
            )

            OpenCodePrimaryButton(
                text = stringResource(R.string.session_group_start_button),
                onClick = {
                    val now = date.now()
                    val cleanDetail = detail.text.replace("\uFFFD", "").trim()
                    val cleanName = name.trim()
                    val fallbackTitle = cleanDetail.lineSequence().firstOrNull().orEmpty().take(40).ifBlank { cleanName }
                    val group = AgentGroup(
                        id = uuid.next().toString(),
                        serverPersistenceID = server.persistenceID,
                        title = cleanName.ifBlank { fallbackTitle.ifBlank { directory.substringAfterLast('/') } },
                        directory = directory.trim(),
                        originalRequest = cleanDetail,
                        autonomy = AgentGroupAutonomy.FullAuto,
                        supervisorModel = supervisorModel,
                        defaultModel = teamModel,
                        createdAt = now,
                        updatedAt = now,
                    )
                    onCreated(group)
                },
                enabled = detail.text.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }

    if (folderPickerOpen) {
        ProjectPickerSheet(
            projects = projects,
            draftProject = projects.firstOrNull { it.directory == directory },
            projectFilter = projectFilter,
            onProjectFilterChange = { projectFilter = it },
            onProjectPicked = { project: OpenCodeProject ->
                directory = project.directory
                projectFilter = ""
                folderPickerOpen = false
            },
            onCancel = {
                projectFilter = ""
                folderStore.send(FolderBrowserFeature.Action.RoutesChanged(emptyList()))
                folderPickerOpen = false
            },
            folderBrowser = folderStore,
        )
    }
}

@Composable
private fun GroupInfoScreen(
    store: StoreOf<AgentGroupFeature.State, AgentGroupFeature.Action>,
    onBack: () -> Unit,
    onOpenMemberDm: (AgentGroupMember) -> Unit,
    onOpenMemberSession: (AgentGroupMember) -> Unit,
    onDeleted: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val state by store.collectState()
    val storeClient = remember { dependency(AgentGroupStoreClient) }
    val runtime = remember { dependency(AgentGroupRuntimeClient) }
    val scope = rememberCoroutineScope()

    var showAddMember by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<OpenCodeModel>>(emptyList()) }
    var catalogDefault by remember { mutableStateOf<OpenCodeModel?>(null) }
    val openCodeClient = remember { dependency(OpenCodeClient) }
    LaunchedEffect(state.group.directory) {
        try {
            val catalog = openCodeClient.modelCatalog(store.state.server, state.group.directory)
            models = catalog.models
            catalogDefault = catalog.defaultModel
        } catch (_: Exception) {
        }
    }
    var memberName by remember { mutableStateOf("") }
    var memberRole by remember { mutableStateOf("") }
    var memberInstructions by remember { mutableStateOf("") }
    var memberTask by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().background(colors.groupedCanvas)) {
        OpenCodeTopBar(
            title = { Text(stringResource(R.string.session_group_info_title), style = OpenCodeTextStyles.headline, color = colors.text) },
            navigation = {
                OpenCodeIconButton(
                    symbol = SFSymbol.ChevronLeft,
                    contentDescription = stringResource(CoreR.string.common_back),
                    onClick = onBack,
                    style = OpenCodeIconButtonStyle.Standard,
                )
            },
        )
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(OpenCodeShape.card).background(colors.groupedCard).padding(16.dp),
                ) {
                    Text(stringResource(R.string.session_group_folder_label), style = OpenCodeTextStyles.footnote, color = colors.secondaryText)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        state.group.directory.ifBlank { stringResource(R.string.session_group_no_project) },
                        style = OpenCodeTextStyles.footnote,
                        fontFamily = ai.opencode.core.ui.OpenCodeFonts.monospace,
                        color = if (state.group.directory.isBlank()) colors.secondaryText else colors.text,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.session_group_approval_label), style = OpenCodeTextStyles.subheadline, color = colors.text)
                            Text(stringResource(R.string.session_group_approval_detail), style = OpenCodeTextStyles.footnote, color = colors.secondaryText)
                        }
                        OpenCodeSwitch(
                            checked = state.group.autonomy == AgentGroupAutonomy.ApproveNewAgents,
                            onCheckedChange = { checked ->
                                store.send(
                                    AgentGroupFeature.Action.AutonomyChanged(
                                        if (checked) AgentGroupAutonomy.ApproveNewAgents else AgentGroupAutonomy.FullAuto,
                                    ),
                                )
                            },
                        )
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.session_group_members_section),
                        style = OpenCodeTextStyles.headline,
                        color = colors.text,
                        modifier = Modifier.weight(1f),
                    )
                    OpenCodeSecondaryButton(onClick = { showAddMember = !showAddMember }) {
                        Text(stringResource(R.string.session_group_add_member))
                    }
                }
            }

            items(state.activeMembers, key = { it.id }) { member ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(OpenCodeShape.card)
                        .background(colors.groupedCard)
                        .clickable(role = Role.Button) { onOpenMemberDm(member) }
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AgentAvatar(name = member.name, colorIndex = member.colorIndex, isSupervisor = member.isSupervisor)
                        Column(Modifier.weight(1f)) {
                            Text(member.name, style = OpenCodeTextStyles.subheadline, fontWeight = FontWeight.SemiBold, color = colors.text)
                            Text(
                                stringResource(R.string.session_group_role_status_summary, member.role, memberStatusLabel(member.status)),
                                style = OpenCodeTextStyles.footnote,
                                color = colors.secondaryText,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OpenCodeIcon(SFSymbol.BubbleLeft, contentDescription = null, size = 16.dp, tint = colors.accent)
                            Text(
                                stringResource(R.string.session_group_dm_open),
                                style = OpenCodeTextStyles.caption1,
                                color = colors.accent,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    ModelSelectRow(
                        server = store.state.server,
                        label = stringResource(R.string.session_group_model_change),
                        selected = member.model,
                        models = models,
                        defaultModel = catalogDefault,
                        onSelect = { ref -> ref?.let { store.send(AgentGroupFeature.Action.MemberModelChanged(member.id, it)) } },
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { onOpenMemberSession(member) }) {
                            Text(stringResource(R.string.session_group_open_session))
                        }
                        if (!member.isSupervisor) {
                            TextButton(onClick = { store.send(AgentGroupFeature.Action.RemoveMember(member.id)) }) {
                                Text(stringResource(R.string.session_group_remove_member), color = colors.destructive)
                            }
                        }
                    }
                }
            }

            if (showAddMember) {
                item {
                    Column(
                        Modifier.fillMaxWidth().clip(OpenCodeShape.card).background(colors.groupedCard).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OpenCodeTextField(value = memberName, onValueChange = { memberName = it.take(40) }, label = stringResource(R.string.session_group_member_name_label), singleLine = true)
                        OpenCodeTextField(value = memberRole, onValueChange = { memberRole = it.take(80) }, label = stringResource(R.string.session_group_member_role_label), singleLine = true)
                        OpenCodeTextField(value = memberInstructions, onValueChange = { memberInstructions = it }, label = stringResource(R.string.session_group_member_instructions_label), minLines = 3)
                        OpenCodeTextField(value = memberTask, onValueChange = { memberTask = it }, label = stringResource(R.string.session_group_member_task_label), minLines = 2)
                        OpenCodePrimaryButton(
                            text = stringResource(R.string.session_group_member_add_button),
                            onClick = {
                                store.send(
                                    AgentGroupFeature.Action.MemberAddedManually(
                                        name = memberName,
                                        role = memberRole,
                                        instructions = memberInstructions,
                                        firstTask = memberTask.ifBlank { null },
                                    ),
                                )
                                memberName = ""
                                memberRole = ""
                                memberInstructions = ""
                                memberTask = ""
                                showAddMember = false
                            },
                            enabled = memberName.isNotBlank() && memberRole.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item {
                OpenCodeSecondaryButton(
                    onClick = { confirmDelete = true },
                    role = OpenCodeButtonRole.Destructive,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.session_group_delete_group))
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }

    if (confirmDelete) {
        OpenCodeAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.session_group_delete_title)) },
            text = { Text(stringResource(R.string.session_group_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        val sessionIDs = store.state.activeMembers.map { it.sessionID }
                        scope.launch {
                            try {
                                for (sessionID in sessionIDs) {
                                    try { runtime.archiveSession(store.state.server, sessionID) } catch (_: Exception) {}
                                }
                                storeClient.remove(store.state.group.id)
                            } catch (_: Exception) {
                            }
                            onDeleted()
                        }
                    },
                ) { Text(stringResource(R.string.session_group_delete_group), color = colors.destructive) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(CoreR.string.common_cancel)) }
            },
        )
    }
}

@Composable
private fun MemberSessionHost(
    server: OpenCodeServer,
    sessionID: String,
    projects: List<OpenCodeProject>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val client = remember { dependency(OpenCodeClient) }
    var session by remember(sessionID) { mutableStateOf<OpenCodeSession?>(null) }
    LaunchedEffect(server, sessionID) {
        session = try { client.getSession(server, sessionID) } catch (_: Exception) { null }
    }
    BackHandler(onBack = onBack)
    val current = session
    if (current == null) {
        Box(Modifier.fillMaxSize().background(OpenCodeTheme.colors.canvas), contentAlignment = Alignment.Center) {
            OpenCodeSecondaryButton(onClick = onBack) { Text(stringResource(CoreR.string.common_back)) }
        }
        return
    }
    val store = remember(current.id) {
        Store(
            SessionFeature.State.session(server, current, projects = projects, isRunning = current.busyMilliseconds != null),
            SessionFeature(),
        )
    }
    DisposableEffect(store) { onDispose { store.close() } }
    Box(modifier.fillMaxSize()) {
        SessionView(
            store = store,
            onBack = onBack,
            navigationIcon = {
                OpenCodeIconButton(
                    symbol = SFSymbol.ChevronLeft,
                    contentDescription = stringResource(CoreR.string.common_back),
                    onClick = onBack,
                    style = OpenCodeIconButtonStyle.Standard,
                )
            },
        )
    }
}
