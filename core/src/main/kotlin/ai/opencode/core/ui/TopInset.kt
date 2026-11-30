package ai.opencode.core.ui

import androidx.compose.runtime.compositionLocalOf

/** True when an app-level bar already consumed the status-bar inset. */
val LocalTopInsetConsumed = compositionLocalOf { false }
