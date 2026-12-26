package ai.opencode.server.group

import ai.opencode.core.sharing.InstantSerializer
import ai.opencode.server.model.OpenCodeModelRef
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

@Serializable
enum class AgentGroupAutonomy {
    @SerialName("full_auto") FullAuto,
    @SerialName("approve_new_agents") ApproveNewAgents,
}

@Serializable
enum class AgentGroupMemberKind {
    @SerialName("supervisor") Supervisor,
    @SerialName("member") Member,
}

@Serializable
enum class AgentGroupMemberStatus {
    @SerialName("idle") Idle,
    @SerialName("working") Working,
    @SerialName("waiting_approval") WaitingApproval,
    @SerialName("removed") Removed,
}

@Serializable
enum class AgentRequestStatus {
    @SerialName("pending_user") PendingUser,
    @SerialName("pending_supervisor") PendingSupervisor,
    @SerialName("approved") Approved,
    @SerialName("declined") Declined,
    @SerialName("cancelled") Cancelled,
}

@Serializable
enum class SystemNoticeKind {
    @SerialName("budget_pause") BudgetPause,
    @SerialName("paused") Paused,
    @SerialName("resumed") Resumed,
    @SerialName("finished") Finished,
    @SerialName("request_declined") RequestDeclined,
    @SerialName("tools_unavailable") ToolsUnavailable,
    @SerialName("member_add_failed") MemberAddFailed,
    @SerialName("group_full") GroupFull,
    @SerialName("duplicate_name") DuplicateName,
    @SerialName("delivery_failed") DeliveryFailed,
    @SerialName("member_removed") MemberRemoved,
    @SerialName("member_left") MemberLeft,
    @SerialName("interrupted") Interrupted,
    @SerialName("team_forming") TeamForming,
    @SerialName("image_failed") ImageFailed,
    @SerialName("provider_error") ProviderError,
}

@Serializable
data class AgentGroupMember(
    val id: String,
    val name: String,
    val role: String,
    val kind: AgentGroupMemberKind,
    val instructions: String,
    val sessionID: String,
    val model: OpenCodeModelRef? = null,
    val colorIndex: Int = 0,
    val status: AgentGroupMemberStatus = AgentGroupMemberStatus.Idle,
    val currentTask: String? = null,
    val hasReceivedBootstrap: Boolean = false,
    @Serializable(with = InstantSerializer::class) val joinedAt: Instant,
) {
    val isSupervisor: Boolean get() = kind == AgentGroupMemberKind.Supervisor
    val isActive: Boolean get() = status != AgentGroupMemberStatus.Removed
}

@Serializable
sealed interface AgentGroupTimelineItem {
    val id: String
    val createdAt: Instant

    @Serializable
    @SerialName("user_text")
    data class UserText(
        override val id: String,
        val text: String,
        val mentions: List<String> = emptyList(),
        @Serializable(with = InstantSerializer::class) override val createdAt: Instant,
    ) : AgentGroupTimelineItem

    @Serializable
    @SerialName("agent_text")
    data class AgentText(
        override val id: String,
        val memberID: String,
        val text: String,
        val toMemberIDs: List<String> = emptyList(),
        @Serializable(with = InstantSerializer::class) override val createdAt: Instant,
        val isFallback: Boolean = false,
    ) : AgentGroupTimelineItem

    @Serializable
    @SerialName("image")
    data class ImagePost(
        override val id: String,
        /** Null means the human user sent the image; non-null is the member's ID. */
        val memberID: String?,
        val path: String,
        val caption: String? = null,
        @Serializable(with = InstantSerializer::class) override val createdAt: Instant,
    ) : AgentGroupTimelineItem

    @Serializable
    @SerialName("member_joined")
    data class MemberJoined(
        override val id: String,
        val memberID: String,
        val name: String,
        val role: String,
        val bySupervisor: Boolean = true,
        @Serializable(with = InstantSerializer::class) override val createdAt: Instant,
    ) : AgentGroupTimelineItem

    @Serializable
    @SerialName("agent_request")
    data class AgentRequestItem(
        override val id: String,
        val requestID: String,
        val requesterMemberID: String,
        val role: String,
        val reason: String,
        val suggestedName: String? = null,
        val status: AgentRequestStatus,
        val resolvedMemberID: String? = null,
        @Serializable(with = InstantSerializer::class) override val createdAt: Instant,
        @Serializable(with = InstantSerializer::class) val updatedAt: Instant = createdAt,
    ) : AgentGroupTimelineItem

    @Serializable
    @SerialName("system_notice")
    data class SystemNotice(
        override val id: String,
        val kind: SystemNoticeKind,
        val args: List<String> = emptyList(),
        @Serializable(with = InstantSerializer::class) override val createdAt: Instant,
    ) : AgentGroupTimelineItem
}

@Serializable
data class GroupEnvelope(
    val id: String,
    val senderLabel: String,
    val text: String,
    val isUser: Boolean = false,
    val priority: Boolean = false,
    @Serializable(with = InstantSerializer::class) val createdAt: Instant,
    val isBroadcast: Boolean = false,
    val imagePaths: List<String> = emptyList(),
    /** A private 1:1 message from another member: only [dmFromMemberID] and the recipient see it. */
    val isDm: Boolean = false,
    val dmFromMemberID: String? = null,
)

/** One private 1:1 DM between two members of a group. */
@Serializable
data class AgentDirectMessage(
    val id: String,
    /** The member who sent it; the thread's two members are derived from its key. */
    val fromMemberID: String,
    val text: String,
    @Serializable(with = InstantSerializer::class) val createdAt: Instant,
)

/** Canonical key for the private thread between [a] and [b]. */
fun dmThreadKey(a: String, b: String): String = if (a <= b) "$a|$b" else "$b|$a"

@Serializable
data class AgentGroup(
    val id: String,
    val serverPersistenceID: String,
    val title: String,
    val directory: String,
    val originalRequest: String,
    val autonomy: AgentGroupAutonomy = AgentGroupAutonomy.FullAuto,
    val supervisorModel: OpenCodeModelRef? = null,
    val defaultModel: OpenCodeModelRef? = null,
    val maxMembers: Int = DEFAULT_MAX_MEMBERS,
    val maxTurnsPerGoal: Int = DEFAULT_MAX_TURNS_PER_GOAL,
    val maxConcurrentRuns: Int = DEFAULT_MAX_CONCURRENT_RUNS,
    val isPaused: Boolean = false,
    val isFinished: Boolean = false,
    @Serializable(with = InstantSerializer::class) val createdAt: Instant,
    @Serializable(with = InstantSerializer::class) val updatedAt: Instant,
) {
    companion object {
        const val DEFAULT_MAX_MEMBERS = 8
        const val DEFAULT_MAX_TURNS_PER_GOAL = 40
        const val DEFAULT_MAX_CONCURRENT_RUNS = 1
    }
}

@Serializable
data class AgentGroupSnapshot(
    val group: AgentGroup,
    val members: List<AgentGroupMember>,
    val timeline: List<AgentGroupTimelineItem>,
    val inboxes: Map<String, List<GroupEnvelope>> = emptyMap(),
    val turnsUsed: Int = 0,
    /** Private 1:1 chats, keyed by [dmThreadKey] of the two member IDs. */
    val dmThreads: Map<String, List<AgentDirectMessage>> = emptyMap(),
) {
    val supervisor: AgentGroupMember? get() = members.firstOrNull { it.isSupervisor && it.isActive }
    val activeMembers: List<AgentGroupMember> get() = members.filter { it.isActive }
}

object AgentGroupCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }

    fun encode(snapshot: AgentGroupSnapshot): String = json.encodeToString(snapshot)

    fun decode(raw: String): AgentGroupSnapshot? =
        try {
            json.decodeFromString<AgentGroupSnapshot>(raw)
        } catch (_: Exception) {
            null
        }
}
