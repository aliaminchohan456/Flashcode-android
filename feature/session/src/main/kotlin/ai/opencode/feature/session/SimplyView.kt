package ai.opencode.feature.session

import ai.opencode.core.R as CoreR
import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.observe
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeIconButton
import ai.opencode.core.ui.OpenCodeIconButtonStyle
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.feature.transcript.markdown.rememberMarkdownBlocks
import ai.opencode.feature.transcript.markdown.ui.LocalMarkdownSecondary
import ai.opencode.feature.transcript.markdown.ui.MarkdownBlocksView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/**
 * Simply's page over the root session: a back control, the observer's title and its plain-language
 * updates. It stays in sync with the reducer's timer even while the page was closed.
 */
@Composable
internal fun SimplyOverlay(store: StoreOf<SessionFeature.State, SessionFeature.Action>, modifier: Modifier = Modifier) {
    val simply by store.observe { it.simply }
    val active by store.observe { state -> state.isBusy || state.hasBackgroundWork }
    val idleContent by store.observe { state ->
        val current = state.simply
        if (current.started && !current.isUpdating && current.failure == null && !state.isBusy && !state.hasBackgroundWork) {
            simplySignature(state)
        } else {
            null
        }
    }
    // Waking on the run starting or settling never polls an idle session; the 30-second cadence runs only while work is active.
    LaunchedEffect(simply.started, active) {
        if (simply.started) store.send(SessionFeature.Action.SimplyWake)
    }
    LaunchedEffect(idleContent) {
        if (idleContent != null) store.send(SessionFeature.Action.SimplyWake)
    }
    LaunchedEffect(simply.started, simply.generation, active) {
        if (!simply.started || !active) return@LaunchedEffect
        val generation = simply.generation
        while (true) {
            delay(simplyIntervalSeconds.seconds)
            store.send(SessionFeature.Action.SimplyTick(generation))
        }
    }
    if (!simply.isOpen) return
    BackHandler { store.send(SessionFeature.Action.SimplyClosed) }
    val colors = OpenCodeTheme.colors
    val listState = rememberLazyListState()
    // Follow new updates only while the reader is already at the newest one. Scrolling up to read
    // an earlier update pauses following until they return to the bottom themselves.
    var followsLatest by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (scrolling, moreBelow) ->
                if (scrolling) followsLatest = !moreBelow
            }
    }
    LaunchedEffect(simply.updates.size) {
        if (simply.updates.isNotEmpty() && followsLatest) listState.scrollToItem(simply.updates.lastIndex)
    }
    Surface(modifier.fillMaxSize().testTag("simply-page"), color = colors.canvas) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OpenCodeIconButton(
                    symbol = SFSymbol.ChevronBackward,
                    contentDescription = stringResource(CoreR.string.common_back),
                    onClick = { store.send(SessionFeature.Action.SimplyClosed) },
                    style = OpenCodeIconButtonStyle.Standard,
                    modifier = Modifier.testTag("simply-back"),
                )
                Column(Modifier.padding(start = 4.dp).weight(1f)) {
                    Text(
                        stringResource(R.string.session_simply_title),
                        style = OpenCodeTextStyles.headline,
                        color = colors.text,
                    )
                    Text(
                        stringResource(R.string.session_simply_subtitle),
                        style = OpenCodeTextStyles.footnote,
                        color = colors.secondaryText,
                    )
                }
                OpenCodeIcon(SFSymbol.Sparkles, contentDescription = null, size = 20.dp, tint = colors.accent)
            }
            HorizontalDivider(color = colors.border)
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (simply.updates.isEmpty() && !simply.isUpdating && simply.failure == null) {
                    item(key = "simply-waiting") {
                        Text(
                            stringResource(R.string.session_simply_waiting),
                            Modifier.fillMaxWidth().padding(top = 24.dp),
                            style = OpenCodeTextStyles.subheadline,
                            color = colors.secondaryText,
                        )
                    }
                }
                items(simply.updates, key = { it.id }) { update -> SimplyUpdateCard(update) }
                if (simply.isUpdating) {
                    item(key = "simply-updating") { SimplyWorkingRow() }
                }
                simply.failure?.let { failure ->
                    item(key = "simply-failure") {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.userBubble).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(failure, style = OpenCodeTextStyles.footnote, color = colors.danger)
                            TextButton(onClick = { store.send(SessionFeature.Action.SimplyRetryTapped) }) {
                                Text(stringResource(CoreR.string.common_try_again))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SimplyUpdateCard(update: SimplyUpdate) {
    val colors = OpenCodeTheme.colors
    val blocks = rememberMarkdownBlocks("simply-${update.id}", update.text)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.userBubble).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OpenCodeIcon(SFSymbol.Sparkles, contentDescription = null, size = 12.dp, tint = colors.accent)
            Text(
                stringResource(R.string.session_simply_title),
                style = OpenCodeTextStyles.footnote.copy(fontWeight = FontWeight.Medium),
                color = colors.secondaryText,
            )
        }
        CompositionLocalProvider(LocalContentColor provides colors.text, LocalMarkdownSecondary provides false) {
            MarkdownBlocksView(blocks, Modifier.fillMaxWidth(), revealItem = null)
        }
    }
}

@Composable
private fun SimplyWorkingRow() {
    val colors = OpenCodeTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(Modifier.size(12.dp), color = colors.secondaryText, strokeWidth = 1.5.dp)
        Text(
            stringResource(R.string.session_simply_updating),
            style = OpenCodeTextStyles.footnote,
            color = colors.secondaryText,
        )
    }
}
