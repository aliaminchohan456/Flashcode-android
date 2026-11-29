package ai.opencode.server.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class OpenCodeGoal(
    val id: String,
    val objective: String,
    val status: Status,
    val reason: String? = null,
    val rounds: Int,
    val maxRounds: Int,
    val stalls: Int? = null,
    val boot: String,
    val updatedAt: Long,
) {
    @Serializable
    enum class Status(val rawValue: String) {
        @SerialName("active") Active("active"),
        @SerialName("paused") Paused("paused"),
        @SerialName("complete") Complete("complete"),
    }

    val isActive: Boolean get() = status == Status.Active
}
