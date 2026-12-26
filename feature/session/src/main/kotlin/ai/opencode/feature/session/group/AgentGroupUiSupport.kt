package ai.opencode.feature.session.group

import ai.opencode.core.R as CoreR
import ai.opencode.core.ui.OpenCodeAlertDialog
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeTextField
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.core.ui.openCodeTapTarget
import ai.opencode.feature.session.R
import ai.opencode.server.group.AgentGroupMember
import ai.opencode.server.group.AgentGroupMemberStatus
import ai.opencode.server.group.AgentGroupTimelineItem
import ai.opencode.server.group.SystemNoticeKind
import ai.opencode.server.model.OpenCodeModel
import ai.opencode.server.model.OpenCodeModelRef
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun sanitizeGroupInputText(text: String): String =
    text.replace("\uFFFD", "").filter { ch -> ch >= ' ' || ch == '\n' || ch == '\t' }

internal fun sanitizeIncomingTextField(incoming: TextFieldValue): TextFieldValue {
    val clean = sanitizeGroupInputText(incoming.text)
    if (clean == incoming.text) return incoming
    val removedCount = (incoming.text.length - clean.length).coerceAtLeast(0)
    val caret = (incoming.selection.end - removedCount).coerceIn(0, clean.length)
    return TextFieldValue(text = clean, selection = TextRange(caret))
}

internal fun deletePreviousWord(value: TextFieldValue): TextFieldValue {
    val text = value.text
    val startSel = value.selection.start.coerceIn(0, text.length)
    val endSel = value.selection.end.coerceIn(0, text.length)
    if (startSel != endSel) {
        val min = minOf(startSel, endSel)
        val max = maxOf(startSel, endSel)
        val next = text.removeRange(min, max)
        return TextFieldValue(text = next, selection = TextRange(min))
    }
    var index = startSel
    while (index > 0) {
        val prev = text.offsetByCodePoints(index, -1)
        if (!text[prev].isWhitespace()) break
        index = prev
    }
    while (index > 0) {
        val prev = text.offsetByCodePoints(index, -1)
        if (text[prev].isWhitespace()) break
        index = prev
    }
    val next = text.removeRange(index, startSel)
    return TextFieldValue(text = next, selection = TextRange(index))
}

internal fun deleteNextWord(value: TextFieldValue): TextFieldValue {
    val text = value.text
    val startSel = value.selection.start.coerceIn(0, text.length)
    val endSel = value.selection.end.coerceIn(0, text.length)
    if (startSel != endSel) {
        val min = minOf(startSel, endSel)
        val max = maxOf(startSel, endSel)
        val next = text.removeRange(min, max)
        return TextFieldValue(text = next, selection = TextRange(min))
    }
    var index = endSel
    while (index < text.length) {
        val cp = text.codePointAt(index)
        if (!Character.isWhitespace(cp)) break
        index += Character.charCount(cp)
    }
    while (index < text.length) {
        val cp = text.codePointAt(index)
        if (Character.isWhitespace(cp)) break
        index += Character.charCount(cp)
    }
    val next = text.removeRange(endSel, index)
    return TextFieldValue(text = next, selection = TextRange(endSel))
}

internal fun Modifier.groupWordDeleteKeys(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
): Modifier = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    val isBackspace = event.key == Key.Backspace
    val isForwardDelete = event.key == Key.Delete
    if (!isBackspace && !isForwardDelete) return@onPreviewKeyEvent false
    val wordModifier = event.isCtrlPressed || event.isMetaPressed || (event.isAltPressed && isBackspace)
    if (!wordModifier) return@onPreviewKeyEvent false
    onValueChange(if (isBackspace) deletePreviousWord(value) else deleteNextWord(value))
    true
}

@Composable
internal fun agentAccentColor(index: Int): Color {
    val colors = OpenCodeTheme.colors
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    val palette = listOf(
        colors.accent,
        scheme.primary,
        scheme.tertiary,
        colors.signal,
        colors.link,
        scheme.secondary,
        colors.accent,
        scheme.primary,
    )
    return palette[index.mod(palette.size)]
}

@Composable
internal fun AgentAvatar(
    name: String,
    colorIndex: Int,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    isSupervisor: Boolean = false,
) {
    val accent = agentAccentColor(if (isSupervisor) 0 else colorIndex)
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    Box(
        modifier = modifier
            .size(size)
            .clip(OpenCodeShape.circle)
            .background(accent.copy(alpha = if (isSupervisor) 0.2f else 0.14f))
            .then(if (isSupervisor) Modifier.border(1.dp, accent.copy(alpha = 0.45f), OpenCodeShape.circle) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = OpenCodeTextStyles.subheadline,
            fontWeight = FontWeight.SemiBold,
            color = accent,
        )
    }
}

@Composable
internal fun memberStatusLabel(status: AgentGroupMemberStatus): String = when (status) {
    AgentGroupMemberStatus.Idle -> stringResource(R.string.session_group_status_idle)
    AgentGroupMemberStatus.Working -> stringResource(R.string.session_group_status_working)
    AgentGroupMemberStatus.WaitingApproval -> stringResource(R.string.session_group_status_waiting)
    AgentGroupMemberStatus.Removed -> ""
}

@Composable
internal fun systemNoticeText(item: AgentGroupTimelineItem.SystemNotice): String {
    val a0 = item.args.getOrNull(0).orEmpty()
    val a1 = item.args.getOrNull(1).orEmpty()
    return when (item.kind) {
        SystemNoticeKind.Paused -> stringResource(R.string.session_group_notice_paused)
        SystemNoticeKind.Resumed -> stringResource(R.string.session_group_notice_resumed)
        SystemNoticeKind.BudgetPause -> stringResource(R.string.session_group_notice_budget_pause, a0)
        SystemNoticeKind.Finished -> stringResource(R.string.session_group_notice_finished)
        SystemNoticeKind.RequestDeclined -> stringResource(R.string.session_group_notice_request_declined, a0)
        SystemNoticeKind.ToolsUnavailable -> stringResource(R.string.session_group_notice_tools_unavailable)
        SystemNoticeKind.MemberAddFailed -> stringResource(R.string.session_group_notice_member_add_failed, a0, a1)
        SystemNoticeKind.GroupFull -> stringResource(R.string.session_group_notice_group_full, a0)
        SystemNoticeKind.DuplicateName -> stringResource(R.string.session_group_notice_duplicate_name, a0)
        SystemNoticeKind.DeliveryFailed -> stringResource(R.string.session_group_notice_delivery_failed, a0)
        SystemNoticeKind.MemberRemoved -> stringResource(R.string.session_group_notice_member_removed, a0, a1)
        SystemNoticeKind.MemberLeft -> stringResource(R.string.session_group_notice_member_left, a0)
        SystemNoticeKind.Interrupted -> stringResource(R.string.session_group_notice_interrupted)
        SystemNoticeKind.TeamForming -> stringResource(R.string.session_group_notice_team_forming)
        SystemNoticeKind.ImageFailed -> stringResource(R.string.session_group_notice_image_failed)
        SystemNoticeKind.ProviderError -> stringResource(R.string.session_group_notice_provider_error, a0, a1)
    }
}

@Composable
internal fun NoticePillText(text: String, modifier: Modifier = Modifier) {
    val colors = OpenCodeTheme.colors
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = OpenCodeTextStyles.footnote,
            color = colors.secondaryText,
            modifier = Modifier
                .clip(OpenCodeShape.fill)
                .background(colors.groupedCard)
                .border(1.dp, colors.border, OpenCodeShape.fill)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
internal fun SystemNoticePill(item: AgentGroupTimelineItem.SystemNotice, modifier: Modifier = Modifier) {
    NoticePillText(text = systemNoticeText(item), modifier = modifier)
}

internal fun formatGroupTime(instant: java.time.Instant): String =
    DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(Date.from(instant))

@Composable
internal fun groupMembersSummary(count: Int): String = pluralStringResource(R.plurals.session_group_members_plural, count, count)

@Composable
internal fun typingSubtitle(
    members: List<AgentGroupMember>,
    activity: Map<String, AgentGroupFeature.MemberActivity>,
): String = when {
    members.isEmpty() -> ""
    members.size == 1 -> {
        val member = members.single()
        val verb = when (activity[member.id]) {
            AgentGroupFeature.MemberActivity.Thinking -> stringResource(R.string.session_group_typing_verb_thinking)
            AgentGroupFeature.MemberActivity.UsingTools -> stringResource(R.string.session_group_typing_verb_working)
            else -> stringResource(R.string.session_group_typing_verb_typing)
        }
        stringResource(R.string.session_group_typing_single, member.name, verb)
    }
    else -> stringResource(
        R.string.session_group_typing_multiple,
        members.take(2).joinToString(", ") { it.name } + if (members.size > 2) " +${members.size - 2}" else "",
    )
}

@Composable
internal fun ModelSelectRow(
    server: ai.opencode.server.OpenCodeServer,
    label: String,
    selected: OpenCodeModelRef?,
    models: List<OpenCodeModel>,
    defaultModel: OpenCodeModel?,
    onSelect: (OpenCodeModelRef?) -> Unit,
) {
    val colors = OpenCodeTheme.colors
    var pickerOpen by remember { mutableStateOf(false) }
    var loadedModels by remember(server) { mutableStateOf<List<OpenCodeModel>>(emptyList()) }
    var loadedDefault by remember(server) { mutableStateOf<OpenCodeModel?>(null) }
    val client = remember { ai.opencode.core.dependencies.dependency(ai.opencode.server.OpenCodeClient) }

    androidx.compose.runtime.LaunchedEffect(server) {
        repeat(3) { attempt ->
            try {
                val catalog = client.modelCatalog(server, null)
                if (catalog.models.isNotEmpty()) {
                    loadedModels = catalog.models
                    loadedDefault = catalog.defaultModel
                    return@LaunchedEffect
                }
            } catch (_: Exception) {
            }
            kotlinx.coroutines.delay((attempt + 1) * 1200L)
        }
    }

    val allModels = remember(models, loadedModels) {
        (models + loadedModels).distinctBy { it.id }
    }
    val effectiveDefault = defaultModel ?: loadedDefault

    val displayText = if (selected != null) {
        val found = allModels.firstOrNull { it.matches(selected) }
        found?.let { "${it.name} · ${it.providerID}" } ?: "${selected.id} · ${selected.providerID}"
    } else {
        effectiveDefault?.let {
            stringResource(R.string.session_group_model_with_default, "${it.name} · ${it.providerID}")
        } ?: stringResource(R.string.session_group_model_default)
    }

    Column {
        Text(label, style = OpenCodeTextStyles.footnote, color = colors.secondaryText)
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(OpenCodeShape.fill)
                .background(colors.groupedCard)
                .border(1.dp, colors.border, OpenCodeShape.fill)
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { pickerOpen = true }
                .openCodeTapTarget()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = displayText,
                style = OpenCodeTextStyles.subheadline,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            OpenCodeIcon(SFSymbol.ChevronDown, contentDescription = null, size = 16.dp, tint = colors.secondaryText)
        }
    }

    if (pickerOpen) {
        ModelPickerDialog(
            models = allModels,
            defaultModel = effectiveDefault,
            selected = selected,
            onSelect = {
                onSelect(it)
                pickerOpen = false
            },
            onDismiss = { pickerOpen = false },
        )
    }
}

@Composable
private fun ModelPickerDialog(
    models: List<OpenCodeModel>,
    defaultModel: OpenCodeModel?,
    selected: OpenCodeModelRef?,
    onSelect: (OpenCodeModelRef?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf(TextFieldValue("")) }
    val filtered = remember(models, query.text) {
        val q = query.text.trim()
        if (q.isEmpty()) models
        else models.filter { it.name.contains(q, ignoreCase = true) || it.providerID.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true) }
    }
    OpenCodeAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_group_model_change), style = OpenCodeTextStyles.headline) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OpenCodeTextField(
                    value = query,
                    onValueChange = { next -> query = sanitizeIncomingTextField(next) },
                    placeholder = stringResource(R.string.session_group_model_search),
                    singleLine = true,
                    modifier = Modifier.groupWordDeleteKeys(query) { next ->
                        query = sanitizeIncomingTextField(next)
                    },
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(Modifier.fillMaxWidth().height(320.dp)) {
                    item(key = "__default__") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(null) }
                                .openCodeTapTarget()
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.session_group_model_default), style = OpenCodeTextStyles.subheadline, color = OpenCodeTheme.colors.text)
                                if (defaultModel != null) {
                                    Text("${defaultModel.name} · ${defaultModel.providerID}", style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText)
                                }
                            }
                            if (selected == null) {
                                OpenCodeIcon(SFSymbol.Checkmark, contentDescription = null, size = 18.dp, tint = OpenCodeTheme.colors.accent)
                            }
                        }
                    }
                    items(filtered, key = { it.id }) { model ->
                        val isSelected = selected != null && model.matches(selected)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(model.ref) }
                                .openCodeTapTarget()
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(model.name, style = OpenCodeTextStyles.subheadline, color = OpenCodeTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(model.providerID, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText, maxLines = 1)
                            }
                            if (isSelected) {
                                OpenCodeIcon(SFSymbol.Checkmark, contentDescription = null, size = 18.dp, tint = OpenCodeTheme.colors.accent)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(CoreR.string.common_cancel)) }
        },
    )
}
