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
import ai.opencode.core.ui.OpenCodeSurfaces
import ai.opencode.core.ui.OpenCodeTextField
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.server.group.AgentGroupImageClient
import ai.opencode.server.group.AgentGroupMember
import ai.opencode.server.group.AgentGroupMemberStatus
import ai.opencode.server.group.AgentGroupTimelineItem
import ai.opencode.server.group.AgentRequestStatus
import ai.opencode.server.model.OpenCodePermissionReply
import ai.opencode.server.model.OpenCodePermissionRequest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ai.opencode.core.ui.openCodeTapTarget
import ai.opencode.feature.session.ComposerControlLabel
import ai.opencode.feature.session.ComposerTunables
import ai.opencode.feature.session.R
import coil3.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.launch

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
    val scope = rememberCoroutineScope()
    var draft by remember(state.group.id) { mutableStateOf(TextFieldValue("")) }
    var viewerPath by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(store) { store.send(AgentGroupFeature.Action.Started) }

    val typingMembers = if (state.group.isPaused) emptyList() else state.activeMembers.filter { member ->
        member.id in state.inFlightDeliveries || member.id in state.memberActivity || member.status == AgentGroupMemberStatus.Working
    }
    val bottomExtraCount = state.pendingPermissions.size + state.pendingForms.size
    val totalItems = state.timeline.size + bottomExtraCount
    val isAtBottom by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= maxOf(0, totalItems - 3)
        }
    }

    LaunchedEffect(state.timeline.size, bottomExtraCount) {
        if (totalItems > 0) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            if (lastVisible == null || lastVisible >= totalItems - 6) {
                listState.scrollToItem(totalItems - 1)
            }
        }
    }

    val subtitle = if (typingMembers.isNotEmpty()) {
        typingSubtitle(typingMembers, state.memberActivity)
    } else {
        groupMembersSummary(state.activeMembers.size)
    }

    Column(Modifier.fillMaxSize().background(colors.canvas)) {
        RoomHeader(
            title = state.group.title,
            subtitle = subtitle,
            subtitleActive = typingMembers.isNotEmpty(),
            isFinished = state.group.isFinished,
            isPaused = state.group.isPaused,
            canStop = typingMembers.isNotEmpty(),
            onBack = onBack,
            onPauseToggle = { store.send(AgentGroupFeature.Action.PauseToggled) },
            onStop = { store.send(AgentGroupFeature.Action.InterruptAllTapped) },
            onOpenInfo = onOpenInfo,
        )

        Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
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
                    is AgentGroupTimelineItem.ImagePost -> {
                        val sender = item.memberID?.let { id -> state.members.firstOrNull { it.id == id } }
                        ImageBubble(
                            item = item,
                            sender = sender,
                            onImageClick = { viewerPath = item.path },
                        )
                    }
                    is AgentGroupTimelineItem.MemberJoined -> {
                        NoticePillText(
                            text = stringResource(R.string.session_group_joined, item.name, item.role),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        )
                    }
                    is AgentGroupTimelineItem.SystemNotice -> SystemNoticePill(item, Modifier.fillMaxWidth().padding(vertical = 2.dp))
                    is AgentGroupTimelineItem.AgentRequestItem -> {
                        val requesterName = state.members.firstOrNull { it.id == item.requesterMemberID }?.name
                            ?: stringResource(R.string.session_group_your_team)
                        AgentRequestCard(
                            item = item,
                            requesterName = requesterName,
                            onApprove = { store.send(AgentGroupFeature.Action.ApproveAgentRequest(item.requestID)) },
                            onDecline = { store.send(AgentGroupFeature.Action.DeclineAgentRequest(item.requestID)) },
                        )
                    }
                }
            }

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

        if (!isAtBottom && totalItems > 0) {
            OpenCodeIconButton(
                symbol = SFSymbol.ArrowDownCircleFill,
                contentDescription = stringResource(R.string.session_group_scroll_to_latest),
                onClick = {
                    scope.launch { listState.scrollToItem(maxOf(0, totalItems - 1)) }
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 12.dp),
                style = OpenCodeIconButtonStyle.Circle,
                iconSize = 22.dp,
            )
        }
        }

        HorizontalDivider(thickness = 0.5.dp, color = colors.border)
        GroupComposer(
            draft = draft,
            members = state.activeMembers,
            onDraftChange = { draft = it },
            onSend = {
                val text = draft.text.trim()
                if (text.isNotEmpty()) {
                    store.send(AgentGroupFeature.Action.UserSentMessage(text))
                    draft = TextFieldValue("")
                }
            },
            sendContentDescription = stringResource(R.string.session_group_send),
            mentionContentDescription = stringResource(R.string.session_group_mention),
        )
    }

    viewerPath?.let { path ->
        FullScreenImageDialog(path = path, onClose = { viewerPath = null })
    }
}

@Composable
private fun RoomHeader(
    title: String,
    subtitle: String,
    subtitleActive: Boolean,
    isFinished: Boolean,
    isPaused: Boolean,
    canStop: Boolean,
    onBack: () -> Unit,
    onPauseToggle: () -> Unit,
    onStop: () -> Unit,
    onOpenInfo: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.canvas).statusBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OpenCodeIconButton(
                symbol = SFSymbol.ChevronLeft,
                contentDescription = stringResource(CoreR.string.common_back),
                onClick = onBack,
                style = OpenCodeIconButtonStyle.Standard,
            )
            Column(
                Modifier
                    .weight(1f)
                    .clickable(onClick = onOpenInfo)
                    .padding(horizontal = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = OpenCodeTextStyles.subheadline,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isFinished) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.session_group_finished_badge),
                            style = OpenCodeTextStyles.caption1,
                            color = colors.accent,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    subtitle,
                    style = OpenCodeTextStyles.caption1,
                    color = if (subtitleActive) colors.accent else colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OpenCodeIconButton(
                symbol = if (isPaused) SFSymbol.PlayFill else SFSymbol.PauseFill,
                contentDescription = stringResource(if (isPaused) R.string.session_group_resume else R.string.session_group_pause),
                onClick = onPauseToggle,
                style = OpenCodeIconButtonStyle.Standard,
                iconSize = 19.dp,
            )
            OpenCodeIconButton(
                symbol = SFSymbol.StopFill,
                contentDescription = stringResource(R.string.session_group_stop_all),
                onClick = onStop,
                style = OpenCodeIconButtonStyle.Standard,
                iconSize = 19.dp,
                enabled = canStop,
            )
            OpenCodeIconButton(
                symbol = SFSymbol.Person2,
                contentDescription = stringResource(R.string.session_group_info_title),
                onClick = onOpenInfo,
                style = OpenCodeIconButtonStyle.Standard,
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.border)
    }
}

@Composable
private fun GroupComposer(
    draft: TextFieldValue,
    members: List<AgentGroupMember>,
    onDraftChange: (TextFieldValue) -> Unit,
    onSend: () -> Unit,
    sendContentDescription: String,
    mentionContentDescription: String,
) {
    val colors = OpenCodeTheme.colors
    val pillShape = RoundedCornerShape(ComposerTunables.cornerRadius.dp)
    val canSend = draft.text.isNotBlank()

    val mentionQuery = remember(draft.text, draft.selection) {
        val caret = draft.selection.start.coerceIn(0, draft.text.length)
        val before = draft.text.substring(0, caret)
        val match = Regex("""(?:^|\s)@([^\s@]{0,24})$""").find(before)
        if (match != null) {
            val query = match.groupValues[1]
            val tokenStart = caret - query.length - 1
            query to tokenStart
        } else null
    }
    val suggestions = if (mentionQuery != null) {
        members.filter { it.name.startsWith(mentionQuery.first, ignoreCase = true) }.take(6)
    } else emptyList()

    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .imePadding()
            .padding(horizontal = ComposerTunables.horizontalMargin.dp)
            .padding(top = 6.dp, bottom = 6.dp),
    ) {
        if (suggestions.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            ) {
                items(suggestions, key = { it.id }) { member ->
                    Text(
                        text = "@${member.name}",
                        style = OpenCodeTextStyles.footnote,
                        color = colors.accent,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(OpenCodeShape.control)
                            .background(colors.groupedCard)
                            .border(1.dp, colors.border, OpenCodeShape.control)
                            .clickable {
                                val (query, start) = mentionQuery ?: return@clickable
                                val end = start + query.length + 1
                                val insert = "@${member.name} "
                                val newText = draft.text.replaceRange(start, end.coerceAtMost(draft.text.length), insert)
                                onDraftChange(TextFieldValue(text = newText, selection = TextRange(start + insert.length)))
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(1.5.dp, pillShape)
                .clip(pillShape)
                .background(OpenCodeSurfaces.color)
                .border(1.dp, colors.border, pillShape)
                .padding(horizontal = ComposerTunables.innerHorizontal.dp)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        val pos = draft.selection.start.coerceIn(0, draft.text.length)
                        val prefix = if (pos == 0 || draft.text[pos - 1].isWhitespace()) "@" else " @"
                        val newText = draft.text.substring(0, pos) + prefix + draft.text.substring(pos)
                        onDraftChange(TextFieldValue(text = newText, selection = TextRange(pos + prefix.length)))
                    }
                    .semantics { contentDescription = mentionContentDescription },
                contentAlignment = Alignment.Center,
            ) {
                OpenCodeIcon(SFSymbol.Plus, contentDescription = null, size = 22.dp, tint = colors.text)
            }

            BasicTextField(
                value = draft,
                onValueChange = { next -> onDraftChange(sanitizeIncomingTextField(next)) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .groupWordDeleteKeys(draft) { next -> onDraftChange(sanitizeIncomingTextField(next)) },
                textStyle = OpenCodeTextStyles.body.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                maxLines = 5,
                decorationBox = { inner ->
                    Box(
                        Modifier.padding(horizontal = 4.dp, vertical = 11.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (draft.text.isEmpty()) {
                            Text(
                                text = stringResource(R.string.session_group_composer_placeholder),
                                style = OpenCodeTextStyles.body,
                                color = colors.tertiaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )

            Box(
                Modifier
                    .size(48.dp)
                    .clickable(enabled = canSend, role = Role.Button, onClick = onSend)
                    .openCodeTapTarget(accessibility = false)
                    .semantics(mergeDescendants = true) {
                        contentDescription = sendContentDescription
                        if (!canSend) disabled()
                    },
                contentAlignment = Alignment.Center,
            ) {
                ComposerControlLabel(
                    systemImage = "arrow.up",
                    showsProgress = false,
                    foreground = if (canSend) colors.sendButtonForeground else colors.tertiaryText,
                    background = if (canSend) colors.sendButtonBackground else colors.variant.surfaceStrong.color,
                    faceDiameter = ComposerTunables.faceDiameter,
                    glyphSize = 20.dp,
                )
            }
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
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
            SelectionContainer {
                Column {
                    Text(item.text, style = OpenCodeTextStyles.subheadline, color = colors.text)
                    Spacer(Modifier.height(2.dp))
                    Text(formatGroupTime(item.createdAt), style = OpenCodeTextStyles.caption2, color = colors.secondaryText)
                }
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
    val roleText = if (sender.isSupervisor) null else sender.role
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.clickable(onClick = onAvatarClick)) {
            AgentAvatar(name = sender.name, colorIndex = sender.colorIndex, isSupervisor = sender.isSupervisor, size = 32.dp)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    sender.name,
                    style = OpenCodeTextStyles.subheadline,
                    fontWeight = FontWeight.SemiBold,
                    color = if (sender.isSupervisor) colors.accent else accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (roleText != null) {
                    Spacer(Modifier.width(5.dp))
                    Text(
                        roleText,
                        style = OpenCodeTextStyles.caption1,
                        color = colors.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(formatGroupTime(item.createdAt), style = OpenCodeTextStyles.caption2, color = colors.tertiaryText)
            }
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier
                    .widthIn(max = 340.dp)
                    .clip(OpenCodeShape.card)
                    .background(colors.groupedCard)
                    .border(1.dp, if (sender.isSupervisor) accent.copy(alpha = 0.4f) else colors.border, OpenCodeShape.card)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                SelectionContainer {
                    Text(item.text, style = OpenCodeTextStyles.subheadline, color = colors.text)
                }
            }
        }
    }
}

@Composable
private fun ImageBubble(
    item: AgentGroupTimelineItem.ImagePost,
    sender: AgentGroupMember?,
    onImageClick: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    if (sender == null) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Column(
                Modifier
                    .widthIn(max = 270.dp)
                    .clip(OpenCodeShape.card)
                    .background(colors.userBubble)
                    .padding(6.dp),
            ) {
                ImagePreviewThumb(path = item.path, onClick = onImageClick)
                item.caption?.takeIf { it.isNotBlank() }?.let { captionText ->
                    Text(captionText, style = OpenCodeTextStyles.subheadline, color = colors.text, modifier = Modifier.padding(8.dp))
                }
            }
        }
        return
    }
    val accent = agentAccentColor(if (sender.isSupervisor) 0 else sender.colorIndex)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        AgentAvatar(name = sender.name, colorIndex = sender.colorIndex, isSupervisor = sender.isSupervisor, size = 32.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sender.name, style = OpenCodeTextStyles.subheadline, fontWeight = FontWeight.SemiBold, color = accent)
                if (!sender.isSupervisor) {
                    Spacer(Modifier.width(5.dp))
                    Text(sender.role, style = OpenCodeTextStyles.caption1, color = colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(4.dp))
            Column(
                Modifier
                    .widthIn(max = 270.dp)
                    .clip(OpenCodeShape.card)
                    .background(colors.groupedCard)
                    .border(1.dp, colors.border, OpenCodeShape.card)
                    .padding(6.dp),
            ) {
                ImagePreviewThumb(path = item.path, onClick = onImageClick)
                item.caption?.takeIf { it.isNotBlank() }?.let { captionText ->
                    Text(captionText, style = OpenCodeTextStyles.subheadline, color = colors.text, modifier = Modifier.padding(8.dp))
                }
            }
        }
    }
}

@Composable
private fun ImagePreviewThumb(path: String, onClick: () -> Unit) {
    Box(
        Modifier
            .width(240.dp)
            .height(300.dp)
            .clip(OpenCodeShape.fill)
            .background(OpenCodeTheme.colors.canvas)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = File(path),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun FullScreenImageDialog(path: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.96f)),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = File(path),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp)) {
                OpenCodeIconButton(
                    symbol = SFSymbol.ChevronLeft,
                    contentDescription = stringResource(CoreR.string.common_back),
                    onClick = onClose,
                    style = OpenCodeIconButtonStyle.Circle,
                )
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
        Text(stringResource(R.string.session_group_request_subtitle, requesterName), style = OpenCodeTextStyles.footnote, color = colors.secondaryText)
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
            Text(permission.resources.joinToString("\n"), style = OpenCodeTextStyles.footnote, color = colors.text, maxLines = 4, overflow = TextOverflow.Ellipsis)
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
