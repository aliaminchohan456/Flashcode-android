package ai.opencode.feature.session.group

import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.feature.session.R
import ai.opencode.server.group.AgentGroupMember
import ai.opencode.server.group.AgentGroupMemberStatus
import ai.opencode.server.group.AgentGroupTimelineItem
import ai.opencode.server.group.SystemNoticeKind
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun agentAccentColor(index: Int): Color {
    val colors = OpenCodeTheme.colors
    val scheme = MaterialTheme.colorScheme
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
            .background(accent.copy(alpha = if (isSupervisor) 0.22f else 0.15f))
            .then(if (isSupervisor) Modifier.border(1.dp, accent.copy(alpha = 0.5f), OpenCodeShape.circle) else Modifier),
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
