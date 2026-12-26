package ai.opencode.core.ui

import androidx.compose.runtime.compositionLocalOf

/**
 * A ready-to-render update offer from the app shell. Settings shows it at the top even when
 * Home copy was dismissed.
 */
data class UpdateBarInfo(
    val title: String,
    val subtitle: String,
    val actionLabel: String?,
    val progress: Float,
    val isDownloading: Boolean,
    val isFailed: Boolean,
    val isInstalling: Boolean = false,
    val onAction: () -> Unit,
)

val LocalUpdateBarInfo = compositionLocalOf<UpdateBarInfo?> { null }
