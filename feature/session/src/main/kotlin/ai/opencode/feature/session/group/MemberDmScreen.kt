package ai.opencode.feature.session.group

import ai.opencode.core.R as CoreR
import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.collectState
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeIconButton
import ai.opencode.core.ui.OpenCodeIconButtonStyle
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeSurfaces
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.core.ui.openCodeTapTarget
import ai.opencode.feature.session.ComposerControlLabel
import ai.opencode.feature.session.ComposerTunables
import ai.opencode.feature.session.R
import ai.opencode.server.group.AgentDirectMessage
import ai.opencode.server.group.AgentGroupMember
import ai.opencode.server.group.dmThreadKey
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * One member's private 1:1 chats. The user reads the DMs that member had with teammates and
 * writes through that member's identity ("ghostwrites"): the message is stored and delivered as
 * if that member sent it, so replies come back to them naturally.
 */
@Composable
internal fun MemberDmScreen(
    store: StoreOf<AgentGroupFeature.State, AgentGroupFeature.Action>,
    ownerMemberID: String,
    onBack: () -> Unit,
    onOpenSession: (AgentGroupMember) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OpenCodeTheme.colors
    val state by store.collectState()
    val owner = state.members.firstOrNull { it.id == ownerMemberID && it.isActive }
    if (owner == null) {
        Box(modifier.fillMaxSize().background(colors.canvas))
        return
    }
    val recipients = remember(state.members, owner.id) {
        state.activeMembers
            .filter { it.id != owner.id }
            .sortedBy { if (it.isSupervisor) 1 else 0 }
    }
    var selectedRecipientID by remember(owner.id) { mutableStateOf<String?>(null) }
    val selectedRecipient = recipients.firstOrNull { it.id == selectedRecipientID }
        ?: recipients.maxByOrNull { member ->
            state.dmThreads[dmThreadKey(owner.id, member.id)].orEmpty().maxOfOrNull { it.createdAt.toEpochMilli() } ?: Long.MIN_VALUE
        }
    LaunchedEffect(owner.id, recipients.map { it.id }) {
        if (recipients.none { it.id == selectedRecipientID }) {
            selectedRecipientID = recipients.maxByOrNull { member ->
                state.dmThreads[dmThreadKey(owner.id, member.id)].orEmpty().maxOfOrNull { it.createdAt.toEpochMilli() } ?: Long.MIN_VALUE
            }?.id
        }
    }
    var draft by remember(owner.id, selectedRecipient?.id) { mutableStateOf(TextFieldValue("")) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val thread: List<AgentDirectMessage> = if (selectedRecipient != null) {
        state.dmThreads[dmThreadKey(owner.id, selectedRecipient.id)].orEmpty()
    } else emptyList()

    LaunchedEffect(thread.size, selectedRecipient?.id) {
        if (thread.isNotEmpty()) listState.scrollToItem(thread.size - 1)
    }
    BackHandler(onBack = onBack)

    Column(modifier.fillMaxSize().background(colors.canvas)) {
        // Header
        Column(Modifier.fillMaxWidth().background(colors.canvas).statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OpenCodeIconButton(
                    symbol = SFSymbol.ChevronLeft,
                    contentDescription = stringResource(CoreR.string.common_back),
                    onClick = onBack,
                    style = OpenCodeIconButtonStyle.Standard,
                )
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        text = stringResource(R.string.session_group_dm_title, owner.name),
                        style = OpenCodeTextStyles.subheadline,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.session_group_dm_subtitle, owner.name),
                        style = OpenCodeTextStyles.caption1,
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OpenCodeIconButton(
                    symbol = SFSymbol.Terminal,
                    contentDescription = stringResource(R.string.session_group_dm_session),
                    onClick = { onOpenSession(owner) },
                    style = OpenCodeIconButtonStyle.Standard,
                    iconSize = 20.dp,
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.border)
        }

        if (recipients.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.session_group_dm_no_recipients),
                    style = OpenCodeTextStyles.subheadline,
                    color = colors.secondaryText,
                )
            }
            return@Column
        }

        // Recipient chips
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(recipients, key = { it.id }) { member ->
                val selected = member.id == selectedRecipient?.id
                val hasIncoming = state.dmThreads[dmThreadKey(owner.id, member.id)].orEmpty().any { it.fromMemberID != owner.id }
                Row(
                    Modifier
                        .clip(OpenCodeShape.capsule)
                        .background(if (selected) colors.accent.copy(alpha = 0.18f) else colors.groupedCard)
                        .border(1.dp, if (selected) colors.accent else colors.border, OpenCodeShape.capsule)
                        .clickable(role = Role.Button) {
                            selectedRecipientID = member.id
                            draft = TextFieldValue("")
                        }
                        .padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AgentAvatar(name = member.name, colorIndex = member.colorIndex, isSupervisor = member.isSupervisor, size = 24.dp)
                    Text(
                        text = member.name,
                        style = OpenCodeTextStyles.footnote,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) colors.accent else colors.text,
                        maxLines = 1,
                    )
                    if (hasIncoming) {
                        Box(Modifier.size(6.dp).clip(OpenCodeShape.circle).background(colors.signal))
                    }
                }
            }
        }

        // Thread
        val recipient = selectedRecipient
        if (recipient == null || thread.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = if (recipient != null) stringResource(R.string.session_group_dm_empty, recipient.name, owner.name) else "",
                    style = OpenCodeTextStyles.subheadline,
                    color = colors.secondaryText,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(thread, key = { it.id }) { message ->
                    DmBubble(
                        message = message,
                        owner = owner,
                        recipient = recipient,
                    )
                }
            }
        }

        if (state.budgetPaused || state.group.isPaused) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.border)
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(colors.groupedCard)
                    .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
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
        HorizontalDivider(thickness = 0.5.dp, color = colors.border)
        if (selectedRecipient != null) {
            DmComposer(
                draft = draft,
                placeholder = stringResource(R.string.session_group_dm_placeholder, selectedRecipient.name, owner.name),
                sendContentDescription = stringResource(R.string.session_group_send),
                owner = owner,
                onDraftChange = { draft = it },
                onSend = {
                    val text = draft.text.trim()
                    if (text.isNotEmpty()) {
                        store.send(AgentGroupFeature.Action.UserDmSent(owner.id, selectedRecipient.id, text))
                        draft = TextFieldValue("")
                        scope.launch {
                            if (thread.isNotEmpty()) listState.animateScrollToItem(thread.size - 1)
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun DmBubble(
    message: AgentDirectMessage,
    owner: AgentGroupMember,
    recipient: AgentGroupMember,
) {
    val colors = OpenCodeTheme.colors
    val fromOwner = message.fromMemberID == owner.id
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (fromOwner) Alignment.End else Alignment.Start) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!fromOwner) {
                AgentAvatar(name = recipient.name, colorIndex = recipient.colorIndex, isSupervisor = recipient.isSupervisor, size = 28.dp)
            }
            Column(horizontalAlignment = if (fromOwner) Alignment.End else Alignment.Start) {
                Text(
                    text = if (fromOwner) stringResource(R.string.session_group_dm_you, owner.name) else recipient.name,
                    style = OpenCodeTextStyles.caption1,
                    fontWeight = FontWeight.SemiBold,
                    color = if (fromOwner) colors.accent else agentAccentColor(recipient.colorIndex),
                )
                Spacer(Modifier.height(3.dp))
                Box(
                    Modifier
                        .widthIn(max = 300.dp)
                        .clip(OpenCodeShape.card)
                        .background(if (fromOwner) colors.userBubble else colors.groupedCard)
                        .border(1.dp, if (fromOwner) colors.border else colors.border, OpenCodeShape.card)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    SelectionContainer {
                        Column {
                            Text(message.text, style = OpenCodeTextStyles.subheadline, color = colors.text)
                            Spacer(Modifier.height(2.dp))
                            Text(formatGroupTime(message.createdAt), style = OpenCodeTextStyles.caption2, color = colors.secondaryText)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DmComposer(
    draft: TextFieldValue,
    placeholder: String,
    sendContentDescription: String,
    owner: AgentGroupMember,
    onDraftChange: (TextFieldValue) -> Unit,
    onSend: () -> Unit,
) {
    val colors = OpenCodeTheme.colors
    val pillShape = RoundedCornerShape(ComposerTunables.cornerRadius.dp)
    val canSend = draft.text.isNotBlank()
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .imePadding()
            .padding(horizontal = ComposerTunables.horizontalMargin.dp)
            .padding(top = 6.dp, bottom = 6.dp),
    ) {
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
            AgentAvatar(name = owner.name, colorIndex = owner.colorIndex, isSupervisor = owner.isSupervisor, size = 32.dp, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
            BasicTextField(
                value = draft,
                onValueChange = { next -> onDraftChange(sanitizeIncomingTextField(next)) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .padding(start = 8.dp)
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
                                text = placeholder,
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
                    .openCodeTapTarget(accessibility = false),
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
