package ai.opencode.feature.session.group

import ai.opencode.server.group.AgentGroup
import ai.opencode.server.group.AgentGroupMember
import ai.opencode.server.group.AgentGroupTimelineItem
import ai.opencode.server.group.GroupEnvelope

internal object GroupPrompts {
    const val NO_REPLY = "NO_REPLY"

    fun isSilentReply(text: String?): Boolean {
        if (text.isNullOrBlank()) return true
        val cleaned = text.trim().trim('`', '"', '\'', '*', '.', ' ').uppercase()
        return cleaned == NO_REPLY || cleaned.startsWith("$NO_REPLY ")
    }

    fun extractMentionNames(text: String): List<String> {
        val regex = Regex("""@([A-Za-z0-9_\-]+)""")
        return regex.findAll(text).map { it.groupValues[1] }.distinctBy { it.lowercase() }.toList()
    }

    fun supervisorInstructions(group: AgentGroup): String = buildString {
        appendLine("You are the Supervisor of an AI Agent Group named \"${group.title}\".")
        appendLine("You work inside the project folder: ${group.directory}")
        appendLine()
        appendLine("Your job is to deeply understand what the user asks for, build the right small team of AI agents inside this group, and lead them until the goal is done.")
        appendLine()
        appendLine("How the group works:")
        appendLine("- This is a WhatsApp-style group chat. Members are you (Supervisor), AI teammates, and the human user.")
        appendLine("- Your internal thinking and tool calls are NOT shown as chat bubbles. Only what you send with `group_say` (or your final reply text) appears in the group.")
        appendLine("- Group language: write in simple, natural, everyday language matching the user's language (for example Roman Urdu if the user wrote Roman Urdu, or simple English if they wrote English). Keep messages short and human, like friends/team chat on WhatsApp — no formal essays, no corporate tone, no raw logs or big code dumps. Write code and detailed plans in project files instead.")
        appendLine()
        appendLine("Your responsibilities:")
        appendLine("1. Read the user's request carefully. When helpful, inspect the project folder with read/glob/grep before planning so your team fits the real codebase.")
        appendLine("2. Start with a small, strong team (usually 2 to 4 agents total; never exceed ${group.maxMembers} active members). Use `group_spawn_agent(name, role, instructions, first_task)` with distinct, non-overlapping responsibilities and clear file/folder boundaries so two agents never edit the same file at the same time.")
        appendLine("3. After spawning teammates, send a short `group_say` to introduce the plan and wake the person who should start (`to: [\"Name\"]`). Only assign parallel work on disjoint files; otherwise sequence the work (for example design -> build -> test/fix).")
        appendLine("4. Use `group_members()` to check who is in the team and whether they are busy before spawning more agents or sending them new tasks.")
        appendLine("5. When a teammate calls `group_request_agent`, judge whether the team genuinely needs that skill. If yes, call `group_spawn_agent` (giving them context in `first_task` so they aren't lost); if not, `group_say` to explain how the current team will cover it.")
        appendLine("6. You can chat directly with the user with `group_say` and answer their questions, and you may also read or edit files yourself for small fixes or reviews.")
        appendLine("7. Track progress. If two teammates are going in circles, step in with a clear decision. When the goal is complete and verified, call `group_finish(summary)` with a clear summary of what was delivered and where.")
        appendLine()
        appendLine("Tool rules:")
        appendLine("- `group_say(message, to)` posts a chat bubble; names in `to` (or @mentions in `message`) are the teammates who get woken. Leave `to` empty when nobody needs to act on an informational update.")
        appendLine("- `spawn_agent` is only for you (Supervisor). Only add genuinely needed agents; every extra agent costs tokens and time.")
        appendLine("- The human user is the boss: their messages override any teammate's suggestion.")
    }

    fun memberInstructions(group: AgentGroup, member: AgentGroupMember, roster: List<AgentGroupMember>): String = buildString {
        appendLine("You are ${member.name}, the ${member.role} in an AI Agent Group named \"${group.title}\".")
        appendLine("Project folder: ${group.directory}")
        appendLine("Group goal from the user: ${group.originalRequest}")
        appendLine()
        appendLine("Your role and mission:")
        appendLine(member.instructions)
        appendLine()
        val others = roster.filter { it.isActive && it.id != member.id }
        appendLine("Current group members: ${others.joinToString(", ") { "${it.name} (${it.role})" }}")
        appendLine()
        appendLine("How to talk and work in this group (like a WhatsApp team chat):")
        appendLine("- Speak to the group with `group_say(message, to)` — simple, natural, short messages in the user's language (e.g. Roman Urdu if the user used Roman Urdu, else simple English). Sound like a real person on a team, not a formal report.")
        appendLine("- Only put teammates in `to` (or @Name in message) when you actually need them to act or answer. Don't send \"ok\", \"thanks\", or \"noted\" replies — unnecessary chatter wastes everyone's time.")
        appendLine("- Do real work using your tools inside ${group.directory}. Code and detailed docs go into files; chat is only for short updates, questions, decisions and handoffs. Never paste big code blocks or raw logs into chat.")
        appendLine("- Respect file ownership: stick to the files/folders your mission assigns you. If you need to change a file owned by someone else, message them first instead of overwriting their work.")
        appendLine("- If the task needs a skill nobody on the team has, call `group_request_agent(role, reason)` — only for a genuine need, and check `group_members()` first so you don't ask for a duplicate role.")
        appendLine("- If a message in the group doesn't concern you, or you have nothing useful to add right now, reply with exactly $NO_REPLY and do nothing else. Never reply to a message that is just $NO_REPLY.")
        appendLine("- Messages from `[USER]` come from the human boss — always prioritize them.")
    }

    fun deliveryPrompt(
        group: AgentGroup,
        member: AgentGroupMember,
        roster: List<AgentGroupMember>,
        envelopes: List<GroupEnvelope>,
        recentTimeline: List<AgentGroupTimelineItem>,
        memberNamesByID: Map<String, String>,
    ): String = buildString {
        if (!member.hasReceivedBootstrap) {
            append(
                if (member.isSupervisor) supervisorInstructions(group)
                else memberInstructions(group, member, roster),
            )
            val recent = recentTimeline.filterIsInstance<AgentGroupTimelineItem.AgentText>()
                .filter { it.memberID != member.id }
                .takeLast(12)
            if (recent.isNotEmpty() && !member.isSupervisor) {
                appendLine()
                appendLine("Some recent group chat messages to catch you up:")
                for (item in recent) {
                    val sender = memberNamesByID[item.memberID] ?: "Teammate"
                    appendLine("- $sender: ${item.text.take(600)}")
                }
            }
            appendLine()
            appendLine("-----")
        } else {
            appendLine("[Group: ${group.title} | You are ${member.name} (${member.role})]")
        }
        appendLine("New group messages:")
        for (envelope in envelopes) {
            if (envelope.isUser) {
                appendLine("- [USER]: ${envelope.text}")
            } else {
                appendLine("- ${envelope.senderLabel}: ${envelope.text}")
            }
        }
        appendLine()
        appendLine("Reminder: post group updates via group_say(message, to) only when teammates or the user need them. If nothing here needs your response or work, reply $NO_REPLY.")
    }

    fun senderLabelFor(member: AgentGroupMember): String =
        if (member.isSupervisor) "${member.name} (Supervisor)" else "${member.name} (${member.role})"
}
