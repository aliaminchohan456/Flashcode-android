package ai.opencode.feature.session.group

import ai.opencode.core.R as CoreR
import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.collectState
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeIconButton
import ai.opencode.core.ui.OpenCodeIconButtonStyle
import ai.opencode.core.ui.OpenCodePrimaryButton
import ai.opencode.core.ui.OpenCodeSecondaryButton
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeTextField
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.OpenCodeTopBar
import ai.opencode.core.ui.SFSymbol
import ai.opencode.core.ui.openCodeTapTarget
import ai.opencode.feature.session.R
import ai.opencode.feature.transcript.markdown.rememberMarkdownBlocks
import ai.opencode.feature.transcript.markdown.ui.MarkdownBlocksView
import ai.opencode.server.group.AgentGroupMember
import ai.opencode.server.group.AgentGroupMemberStatus
import ai.opencode.server.group.AgentGroupTimelineItem
import ai.opencode.server.group.AgentRequestStatus
import ai.opencode.server.model.OpenCodePermissionReply
import ai.opencode.server.model.OpenCodePermissionRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun AgentGroupRoomScreen(
    store: StoreOf<AgentGroupFeature.State, AgentGroupFeature.Action>,
    onBack: () -> Unit,
    onOpenInfo: () -> Unit,
    onOpenMemberSession: (AgentGroupMember) -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val state by store.collectState()
    val listState = rememberLazyListState()
    var draft by remember(state.group.id) { mutableStateOf("") }

    LaunchedEffect(store) { store.send(AgentGroupFeature.Action.Started) }

    val extraBottomCount = state.pendingPermissions.size + state.pendingForms.size
    LaunchedEffect(state.timeline.size, extraBottomCount) {
        val total = state.timeline.size + extraBottomCount
        if (total > 0) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (lastVisible >= total - 5 || lastVisible == 0) {
                listState.scrollToItem(total - 1)
            }
        }
    }

    val workingMembers = state.activeMembers.filter { it.status == AgentGroupMemberStatus.Working }
    val subtitle = if (workingMembers.isNotEmpty()) {
        stringResource(R.string.session_group_working_summary, workingMembers.joinToString(", ") { it.name })
    } else {
        groupMembersSummary(state.activeMembers.size)
    }

    Column(Modifier.fillMaxSize().background(colors.canvas)) {
        OpenCodeTopBar(
            title = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            state.group.title,
                            style = OpenCodeTextStyles.subheadline,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (state.group.isFinished) {
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.session_group_finished_badge), style = OpenCodeTextStyles.caption2, color = colors.accent)
                        }
                    }
                    Text(subtitle, style = OpenCodeTextStyles.caption1, color = colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            navigation = {
                OpenCodeIconButton(
                    symbol = SFSymbol.ChevronLeft,
                    contentDescription = stringResource(CoreR.string.common_back),
                    onClick = onBack,
                    style = OpenCodeIconButtonStyle.Standard,
                )
            },
            actions = {
                OpenCodeIconButton(
                    symbol = if (state.group.isPaused) SFSymbol.PlayFill else SFSymbol.PauseFill,
                    contentDescription = stringResource(if (state.group.isPaused) R.string.session_group_resume else R.string.session_group_pause),
                    onClick = { store.send(AgentGroupFeature.Action.PauseToggled) },
                    style = OpenCodeIconButtonStyle.Standard,
                    iconSize = 20.dp,
                )
                OpenCodeIconButton(
                    symbol = SFSymbol.StopFill,
                    contentDescription = stringResource(R.string.session_group_stop_all),
                    onClick = { store.send(AgentGroupFeature.Action.InterruptAllTapped) },
                    style = OpenCodeIconButtonStyle.Standard,
                    iconSize = 20.dp,
                    enabled = workingMembers.isNotEmpty(),
                )
                OpenCodeIconButton(
                    symbol = SFSymbol.Person2,
                    contentDescription = stringResource(R.string.session_group_info_title),
                    onClick = onOpenInfo,
                    style = OpenCodeIconButtonStyle.Standard,
                )
            },
        )

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.budgetPaused || state.group.isPaused) {
                item(key = "status-banner") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(OpenCodeShape.card)
                            .background(colors.groupedCard)
                            .border(1.dp, colors.border, OpenCodeShape.card)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(if (state.budgetPaused) R.string.session_group_budget_banner else R.string.session_group_paused_banner),
                            style = OpenCodeTextStyles.footnote,
                            color = colors.text,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                if (state.budgetPaused) store.send(AgentGroupFeature.Action.ContinueAfterBudgetTapped)
                                else store.send(AgentGroupFeature.Action.PauseToggled)
                            },
                        ) {
                            Text(
                                stringResource(if (state.budgetPaused) R.string.session_group_continue else R.string.session_group_resume),
                                style = OpenCodeTextStyles.subheadline,
                            )
                        }
                    }
                }
            }

            items(state.timeline, key = { it.id }) { item ->
                when (item) {
                    is AgentGroupTimelineItem.UserText -> UserBubble(item)
                    is AgentGroupTimelineItem.AgentText -> {
                        val sender = state.members.firstOrNull { it.id == item.memberID }
                        if (sender != null) {
                            AgentBubble(
                                item = item,
                                sender = sender,
                                onAvatarClick = { onOpenMemberSession(sender) },
                            )
                        }
                    }
                    is AgentGroupTimelineItem.MemberJoined -> {
                        NoticePillText(
                            text = stringResource(R.string.session_group_joined, item.name, item.role),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        )
                    }
                    is AgentGroupTimelineItem.SystemNotice -> SystemNoticePill(item, Modifier.fillMaxWidth().padding(vertical = 2.dp))
                    is AgentGroupTimelineItem.AgentRequestItem -> {
                        val requesterName = state.members.firstOrNull { it.id == item.requesterMemberID }?.name ?: stringResource(R.string.session_group_your_team)
                        AgentRequestCard(
                            item = item,
                            requesterName = requesterName,
                            onApprove = { store.send(AgentGroupFeature.Action.ApproveAgentRequest(item.requestID)) },
                            onDecline = { store.send(AgentGroupFeature.Action.DeclineAgentRequest(item.requestID)) },
                        )
                    }
                }
            }

            if (state.pendingPermissions.isNotEmpty()) {
                items(state.pendingPermissions, key = { "perm_${it.id}" }) { permission ->
                    PermissionCard(
                        permission = permission,
                        memberName = state.memberBySessionID(permission.sessionID)?.name ?: permission.sessionID,
                        onReply = { reply ->
                            store.send(
                                AgentGroupFeature.Action.PermissionReplied(
                                    sessionID = permission.sessionID,
                                    requestID = permission.id,
                                    reply = reply,
                                ),
                            )
                        },
                    )
                }
            }

            items(state.pendingForms, key = { "form_${it.id}" }) { form ->
                val member = state.memberBySessionID(form.sessionID)
                val memberName = member?.name ?: stringResource(R.string.session_group_your_team)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(OpenCodeShape.card)
                        .background(colors.groupedCard)
                        .border(1.dp, colors.border, OpenCodeShape.card)
                        .padding(14.dp),
                ) {
                    Text(stringResource(R.string.session_group_form_card_title, memberName), style = OpenCodeTextStyles.subheadline, fontWeight = FontWeight.SemiBold, color = colors.text)
                    Spacer(Modifier.height(4.dp))
                    Text(form.title, style = OpenCodeTextStyles.footnote, color = colors.secondaryText)
                    if (member != null) {
                        Spacer(Modifier.height(8.dp))
                        OpenCodeSecondaryButton(onClick = { onOpenMemberSession(member) }) {
                            Text(stringResource(R.string.session_group_answer_in_session))
                        }
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = colors.border)
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.canvas)
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (state.activeMembers.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(state.activeMembers, key = { "mention_${it.id}" }) { member ->
                        Text(
                            text = "@${member.name}",
                            style = OpenCodeTextStyles.footnote,
                            color = colors.accent,
                            modifier = Modifier
                                .clip(OpenCodeShape.control)
                                .background(colors.groupedCard)
                                .clickable {
                                    val insert = "@${member.name} "
                                    draft = if (draft.endsWith(" ") || draft.isEmpty()) draft + insert else "$draft $insert"
                                }
                                .openCodeTapTarget()
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OpenCodeTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = stringResource(R.string.session_group_composer_placeholder),
                    minLines = 1,
                    maxLines = 4,
                    modifier = Modifier.weight(1f),
                )
                OpenCodePrimaryButton(
                    onClick = {
                        val text = draft.trim()
                        if (text.isNotEmpty()) {
                            store.send(AgentGroupFeature.Action.UserSentMessage(text))
                            draft = ""
                        }
                    },
                    enabled = draft.isNotBlank(),
                ) {
                    OpenCodeIcon(SFSymbol.Paperplane, contentDescription = stringResource(R.string.session_group_send), size = 18.dp)
                }
            }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

@Composable
private fun UserBubble(item: AgentGroupTimelineItem.UserText) {
    val colors = OpenCodeTheme.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Box(
            Modifier
                .widthIn(max = 320.dp)
                .clip(OpenCodeShape.card)
                .background(colors.userBubble)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Column {
                Text(item.text, style = OpenCodeTextStyles.subheadline, color = colors.text)
                Spacer(Modifier.height(2.dp))
                Text(formatGroupTime(item.createdAt), style = OpenCodeTextStyles.caption2, color = colors.secondaryText)
            }
        }
    }
}

@Composable
private fun AgentBubble(
    item: AgentGroupTimelineItem.AgentText,
    sender: AgentGroupMember,
    onAvatarClick: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val accent = agentAccentColor(if (sender.isSupervisor) 0 else sender.colorIndex)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.clickable(onClick = onAvatarClick).openCodeTapTarget()) {
            AgentAvatar(name = sender.name, colorIndex = sender.colorIndex, isSupervisor = sender.isSupervisor, size = 32.dp)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    sender.name,
                    style = OpenCodeTextStyles.subheadline,
                    fontWeight = FontWeight.SemiBold,
                    color = if (sender.isSupervisor) colors.accent else accent,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    if (sender.isSupervisor) stringResource(R.string.session_group_supervisor_label) else sender.role,
                    style = OpenCodeTextStyles.caption1,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Text(formatGroupTime(item.createdAt), style = OpenCodeTextStyles.caption2, color = colors.tertiaryText)
            }
            Spacer(Modifier.height(4.dp))
            Column(
                Modifier
                    .widthIn(max = 340.dp)
                    .clip(OpenCodeShape.card)
                    .background(colors.groupedCard)
                    .border(1.dp, if (sender.isSupervisor) accent.copy(alpha = 0.4f) else colors.border, OpenCodeShape.card)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                val blocks = rememberMarkdownBlocks(item.id, item.text)
                MarkdownBlocksView(blocks = blocks, rowID = item.id)
            }
        }
    }
}

@Composable
private fun AgentRequestCard(
    item: AgentGroupTimelineItem.AgentRequestItem,
    requesterName: String,
    onApprove: () -> Unit,
    onDecline: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(OpenCodeShape.card)
            .background(colors.groupedCard)
            .border(1.dp, colors.accent.copy(alpha = 0.4f), OpenCodeShape.card)
            .padding(14.dp),
    ) {
        Text(
            stringResource(R.string.session_group_request_subtitle, requesterName),
            style = OpenCodeTextStyles.footnote,
            color = colors.secondaryText,
        )
        Spacer(Modifier.height(4.dp))
        Text(item.role, style = OpenCodeTextStyles.subheadline, fontWeight = FontWeight.SemiBold, color = colors.text)
        Spacer(Modifier.height(4.dp))
        Text(item.reason, style = OpenCodeTextStyles.footnote, color = colors.text)
        Spacer(Modifier.height(8.dp))
        when (item.status) {
            AgentRequestStatus.PendingUser, AgentRequestStatus.PendingSupervisor -> {
                if (item.status == AgentRequestStatus.PendingSupervisor) {
                    Text(stringResource(R.string.session_group_request_status_waiting_supervisor), style = OpenCodeTextStyles.caption1, color = colors.secondaryText)
                    Spacer(Modifier.height(6.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OpenCodePrimaryButton(onClick = onApprove) {
                        Text(stringResource(R.string.session_group_approve))
                    }
                    OpenCodeSecondaryButton(onClick = onDecline) {
                        Text(stringResource(R.string.session_group_decline))
                    }
                }
            }
            AgentRequestStatus.Approved -> {
                Text(stringResource(R.string.session_group_request_status_approved), style = OpenCodeTextStyles.footnote, color = colors.accent)
            }
            AgentRequestStatus.Declined, AgentRequestStatus.Cancelled -> {
                Text(stringResource(R.string.session_group_request_status_declined), style = OpenCodeTextStyles.footnote, color = colors.secondaryText)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionCard(
    permission: OpenCodePermissionRequest,
    memberName: String,
    onReply: (OpenCodePermissionReply) -> Unit,
) {
    val colors = OpenCodeTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(OpenCodeShape.card)
            .background(colors.groupedCard)
            .border(1.dp, colors.accent.copy(alpha = 0.5f), OpenCodeShape.card)
            .padding(14.dp),
    ) {
        Text(stringResource(R.string.session_group_permission_title, memberName), style = OpenCodeTextStyles.subheadline, fontWeight = FontWeight.SemiBold, color = colors.text)
        Spacer(Modifier.height(4.dp))
        Text(permission.action, style = OpenCodeTextStyles.footnote, color = colors.secondaryText)
        if (permission.resources.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                permission.resources.joinToString("\n"),
                style = OpenCodeTextStyles.footnote,
                color = colors.text,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OpenCodePrimaryButton(onClick = { onReply(OpenCodePermissionReply.Once) }) {
                Text(stringResource(R.string.session_group_permission_allow_once))
            }
            OpenCodeSecondaryButton(onClick = { onReply(OpenCodePermissionReply.Always) }) {
                Text(stringResource(R.string.session_group_permission_allow_always))
            }
            TextButton(onClick = { onReply(OpenCodePermissionReply.Reject) }) {
                Text(stringResource(R.string.session_group_permission_deny), color = colors.destructive)
            }
        }
    }
}
