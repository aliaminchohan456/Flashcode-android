package ai.opencode.feature.settings.serverdetails

import ai.opencode.feature.settings.R
import ai.opencode.core.R as CoreR
import ai.opencode.core.strings.localized
import ai.opencode.core.ui.OpenCodeContentUnavailable
import ai.opencode.core.ui.OpenCodeSearchField
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeSheetHandle
import ai.opencode.core.ui.OpenCodeRadius
import ai.opencode.core.motion.Motion
import ai.opencode.core.motion.MotionRole
import ai.opencode.core.motion.PageTransitions
import ai.opencode.core.motion.rememberReduceMotion
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeIconButton
import ai.opencode.core.ui.OpenCodeIconButtonStyle
import ai.opencode.core.ui.OpenCodePrimaryButton
import ai.opencode.core.ui.OpenCodeSecondaryButton
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.feature.settings.SettingsDivider
import ai.opencode.feature.settings.SettingsText
import ai.opencode.feature.settings.SettingsTint
import ai.opencode.server.model.OpenCodeAccount
import ai.opencode.server.model.OpenCodeCustomProvider
import ai.opencode.server.model.OpenCodeAutocompleteSkill
import ai.opencode.server.model.OpenCodeIntegration
import ai.opencode.server.model.OpenCodeMCPServer
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import ai.opencode.core.ui.OpenCodeFonts
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * The sheet a Server Details tile or banner opens, one job per tray. Skills open full height; the
 * rest at half height first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServerDetailsTray(
    state: ServerDetailsFeature.State,
    tray: ServerDetailsFeature.Tray,
    send: (ServerDetailsFeature.Action) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = tray == ServerDetailsFeature.Tray.Skills)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = {
        scope.launch { sheetState.hide() }.invokeOnCompletion { send(ServerDetailsFeature.Action.TrayChanged(null)) }
    }
    ModalBottomSheet(
        onDismissRequest = { send(ServerDetailsFeature.Action.TrayChanged(null)) },
        sheetState = sheetState,
        containerColor = OpenCodeTheme.colors.groupedCanvas,
        dragHandle = { OpenCodeSheetHandle() },
        shape = OpenCodeShape.sheetTop,
    ) {
        when (tray) {
            ServerDetailsFeature.Tray.Mcp -> MCPServersTray(state, send, close)
            ServerDetailsFeature.Tray.Accounts -> AccountsTray(state, send, close)
            ServerDetailsFeature.Tray.Skills -> SkillsTray(state, send, close)
            is ServerDetailsFeature.Tray.Server -> MCPServerTray(state, tray.name, send, close, onBack = null)
        }
    }
}

/** The tray's inline title bar: Back inside the MCP list, the title and subtitle, Close. */
@Composable
internal fun TrayHeader(
    title: String?,
    subtitle: String?,
    onClose: () -> Unit,
    onBack: (() -> Unit)? = null,
    action: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(48.dp)) {
            if (onBack != null) {
                OpenCodeIconButton(SFSymbol.ChevronBackward, contentDescription = stringResource(CoreR.string.common_back), onClick = onBack, style = OpenCodeIconButtonStyle.Standard)
            }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            if (title != null) Text(title, style = OpenCodeTextStyles.headline, color = OpenCodeTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText, maxLines = 1)
            }
        }
        if (action != null) Box(Modifier.width(48.dp)) { action() }
        Box(Modifier.width(48.dp)) {
            OpenCodeIconButton(SFSymbol.Xmark, contentDescription = stringResource(CoreR.string.common_close), onClick = onClose, style = OpenCodeIconButtonStyle.Standard)
        }
    }
}

/** The inset-grouped card a tray's rows sit on. */
@Composable
private fun TrayCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.padding(horizontal = OpenCodeRadius.card).fillMaxWidth().clip(RoundedCornerShape(OpenCodeRadius.panel)).background(OpenCodeTheme.colors.groupedCard)) {
        content()
    }
}

// MCP servers

@Composable
private fun MCPServersTray(
    state: ServerDetailsFeature.State,
    send: (ServerDetailsFeature.Action) -> Unit,
    close: () -> Unit,
) {
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = detail != null) { detail = null }
    val reduceMotion = rememberReduceMotion()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val slidePx = with(LocalDensity.current) { PageTransitions.SlideDistance.roundToPx() }
    // The server's page comes and goes on Material's shared axis, as Settings' pages do.
    AnimatedContent(
        targetState = detail,
        transitionSpec = {
            val pushing = targetState != null
            if (pushing) {
                PageTransitions.forward(slidePx, rtl, reduceMotion)
            } else {
                PageTransitions.backward(slidePx, rtl, reduceMotion)
            }.using(
                // The sheet keeps its height through the move: it grows at once for a taller page
                // and shrinks only once the move is done.
                SizeTransform(clip = true) { initial, target ->
                    if (target.height >= initial.height) snap() else snap(delayMillis = Motion.millis(PageTransitions.DURATION_SECONDS))
                },
            )
        },
        label = "mcp-tray-push",
    ) { name ->
        // Each page is opaque and reaches to the sheet's bottom, as a NavigationStack page fills
        // its detent: the page beneath never shows through or below it. The sheet's clip
        // (SizeTransform) bounds the paint.
        val canvas = OpenCodeTheme.colors.groupedCanvas
        Box(
            Modifier
                .fillMaxWidth()
                .drawBehind { drawRect(canvas, size = Size(size.width, size.height + PageUnderpaint.toPx())) },
        ) {
            if (name != null) {
                MCPServerTray(state, name, send, close, onBack = { detail = null })
            } else {
                MCPServersList(state, send, close) { detail = it }
            }
        }
    }
}

/** How far below its content a tray page paints its canvas (more than any sheet is tall). */
private val PageUnderpaint = 2000.dp

@Composable
private fun MCPServersList(
    state: ServerDetailsFeature.State,
    send: (ServerDetailsFeature.Action) -> Unit,
    close: () -> Unit,
    open: (String) -> Unit,
) {
    val servers = state.mcpServers
    val connected = servers.count { it.status == OpenCodeMCPServer.Status.Connected }
    val reduceMotion = rememberReduceMotion()
    Column(Modifier.fillMaxWidth()) {
        TrayHeader(
            stringResource(R.string.settings_mcp_title),
            stringResource(R.string.settings_mcp_subtitle, connected, servers.size),
            close,
            action = {
                OpenCodeIconButton(
                    SFSymbol.Plus,
                    contentDescription = stringResource(R.string.settings_mcp_add),
                    onClick = { send(ServerDetailsFeature.Action.MCPAddTapped) },
                    style = OpenCodeIconButtonStyle.Standard,
                )
            },
        )
        state.mcpError?.let { error ->
            Text(error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.danger)
        }
        LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            itemsIndexed(servers, key = { _, mcp -> mcp.name }) { index, mcp ->
                val shape = when {
                    servers.size == 1 -> RoundedCornerShape(OpenCodeRadius.panel)
                    index == 0 -> RoundedCornerShape(topStart = OpenCodeRadius.panel, topEnd = OpenCodeRadius.panel)
                    index == servers.lastIndex -> RoundedCornerShape(bottomStart = OpenCodeRadius.panel, bottomEnd = OpenCodeRadius.panel)
                    else -> RoundedCornerShape(0.dp)
                }
                Column(Modifier.animateItem(MotionRole.Layout.animation(reduceMotion = reduceMotion), MotionRole.Layout.animation(reduceMotion = reduceMotion, visibilityThreshold = IntOffset.VisibilityThreshold), MotionRole.Layout.animation(reduceMotion = reduceMotion)).padding(horizontal = 16.dp).clip(shape).background(OpenCodeTheme.colors.groupedCard)) {
                    MCPServerRow(
                        mcp = mcp,
                        onOpen = { open(mcp.name) },
                        action = { ServerDetailsFeature.Action.primaryAction(mcp)?.let(send) },
                    )
                    if (index != servers.lastIndex) SettingsDivider(inset = true)
                }
            }
        }
    }
}

@Composable
private fun MCPServerRow(mcp: OpenCodeMCPServer, onOpen: () -> Unit, action: () -> Unit) {
    val brand = ServerBrand.mcp(mcp.name)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusRingTile(brand, mcp.status)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(brand.name, style = SettingsText.title.copy(fontWeight = FontWeight.SemiBold), color = OpenCodeTheme.colors.text)
            Text(mcp.status.title, style = OpenCodeTextStyles.subheadline, color = mcp.status.tintColor())
        }
        if (mcp.status == OpenCodeMCPServer.Status.Pending) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        } else {
            CapsuleAction(actionTitle(mcp.status), actionKind(mcp.status), action)
        }
    }
}

internal fun actionTitle(status: OpenCodeMCPServer.Status): String = when (status) {
    is OpenCodeMCPServer.Status.NeedsAuth -> "Sign In"
    is OpenCodeMCPServer.Status.Failed -> "Retry"
    OpenCodeMCPServer.Status.Connected -> "Disconnect"
    else -> "Connect"
}

internal fun actionKind(status: OpenCodeMCPServer.Status): CapsuleKind = when (status) {
    is OpenCodeMCPServer.Status.NeedsAuth -> CapsuleKind.Prominent
    is OpenCodeMCPServer.Status.Failed -> CapsuleKind.Inverse
    OpenCodeMCPServer.Status.Connected -> CapsuleKind.Neutral
    else -> CapsuleKind.Tinted
}

/** One MCP server: its status, the full error when it failed, and one action. */
@Composable
private fun MCPServerTray(
    state: ServerDetailsFeature.State,
    name: String,
    send: (ServerDetailsFeature.Action) -> Unit,
    close: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val mcp = state.mcpServers.firstOrNull { it.name == name }
    Column(Modifier.fillMaxWidth()) {
        TrayHeader(null, null, close, onBack)
        if (mcp == null) {
            OpenCodeContentUnavailable(SFSymbol.ServerRack, "Server Removed", Modifier.fillMaxWidth().padding(vertical = 16.dp))
            return@Column
        }
        val brand = ServerBrand.mcp(mcp.name)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusRingTile(brand, mcp.status, size = 48.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(brand.name, style = OpenCodeTextStyles.title2.copy(fontWeight = FontWeight.Bold), color = OpenCodeTheme.colors.text)
                    Text(
                        mcp.status.title,
                        style = OpenCodeTextStyles.subheadline.copy(fontWeight = FontWeight.Medium),
                        color = mcp.status.tintColor(),
                    )
                }
            }

            when (mcp.status) {
                is OpenCodeMCPServer.Status.Failed -> mcp.errorText?.let { error ->
                    val red = SettingsTint.Red.color()
                    val shape = RoundedCornerShape(OpenCodeRadius.card)
                    SelectionContainer(
                        Modifier.fillMaxWidth().background(red.copy(alpha = 0.1f), shape).border(0.5.dp, red.copy(alpha = 0.25f), shape).padding(14.dp),
                    ) {
                        Text(
                            error,
                            style = OpenCodeTextStyles.footnote.copy(fontFamily = OpenCodeFonts.monospace),
                            color = OpenCodeTheme.colors.text,
                        )
                    }
                }
                is OpenCodeMCPServer.Status.NeedsAuth -> Text(
                    // Android opens the default browser.
                    "Its tools work once you sign in. Sign In opens ${brand.name} in your browser.",
                    style = SettingsText.title,
                    color = OpenCodeTheme.colors.secondaryText,
                )
                else -> Unit
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Config Name", style = OpenCodeTextStyles.subheadline, color = OpenCodeTheme.colors.secondaryText)
                Spacer(Modifier.weight(1f))
                Text(
                    mcp.name,
                    style = OpenCodeTextStyles.subheadline.copy(fontFamily = OpenCodeFonts.monospace),
                    color = OpenCodeTheme.colors.secondaryText,
                )
            }

            Text(
                stringResource(R.string.settings_mcp_runtime_note),
                style = OpenCodeTextStyles.footnote,
                color = OpenCodeTheme.colors.secondaryText,
            )

            when (mcp.status) {
                OpenCodeMCPServer.Status.Pending -> OpenCodeSecondaryButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Connecting…")
                }
                OpenCodeMCPServer.Status.Connected -> OpenCodeSecondaryButton(
                    "Disconnect",
                    onClick = { send(ServerDetailsFeature.Action.DisconnectTapped(mcp.name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                else -> OpenCodePrimaryButton(
                    actionTitle(mcp.status),
                    onClick = { ServerDetailsFeature.Action.primaryAction(mcp)?.let(send) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OpenCodeSecondaryButton(
                    stringResource(CoreR.string.common_edit),
                    onClick = { send(ServerDetailsFeature.Action.MCPEditTapped(mcp.name)) },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { send(ServerDetailsFeature.Action.MCPRemoveTapped(mcp.name)) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(contentColor = OpenCodeTheme.colors.danger),
                ) { Text(stringResource(CoreR.string.common_remove)) }
            }
        }
    }
}

// Accounts

@Composable
private fun AccountsTray(state: ServerDetailsFeature.State, send: (ServerDetailsFeature.Action) -> Unit, close: () -> Unit) {
    val integrations = state.capabilities?.integrations.orEmpty()
    val accounts = state.capabilities?.accounts.orEmpty()
    val customProviders = state.capabilities?.customProviders.orEmpty()
    Column(Modifier.fillMaxWidth()) {
        TrayHeader(
            stringResource(R.string.settings_providers_title),
            stringResource(R.string.settings_providers_subtitle),
            close,
            action = {
                OpenCodeIconButton(
                    SFSymbol.Plus,
                    contentDescription = stringResource(R.string.settings_custom_provider_add),
                    onClick = { send(ServerDetailsFeature.Action.CustomProviderAddTapped) },
                    style = OpenCodeIconButtonStyle.Standard,
                )
            },
        )
        state.customProviderError?.let { error ->
            Text(error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.danger)
        }
        state.accountError?.let { error ->
            Text(error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.danger)
        }
        LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            if (integrations.isNotEmpty()) {
                item(key = "integrations") {
                    TrayCard {
                        Column {
                            integrations.forEachIndexed { index, integration ->
                                IntegrationRow(integration, state.signingIn == integration.id) { action ->
                                    when (action) {
                                        IntegrationAction.Key -> send(ServerDetailsFeature.Action.KeyProviderTapped(integration.id))
                                        IntegrationAction.OAuth -> send(ServerDetailsFeature.Action.IntegrationSignInTapped(integration.id))
                                    }
                                }
                                if (index != integrations.lastIndex) SettingsDivider(inset = true)
                            }
                        }
                    }
                }
            }
            if (customProviders.isNotEmpty()) {
                item(key = "custom-providers") {
                    Text(stringResource(R.string.settings_custom_providers_title), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = SettingsText.header, color = OpenCodeTheme.colors.accent)
                    TrayCard {
                        Column {
                            customProviders.forEachIndexed { index, provider ->
                                CustomProviderRow(
                                    provider,
                                    onEdit = { send(ServerDetailsFeature.Action.CustomProviderEditTapped(provider.id)) },
                                    onRemove = { send(ServerDetailsFeature.Action.CustomProviderRemoveTapped(provider)) },
                                )
                                if (index != customProviders.lastIndex) SettingsDivider(inset = true)
                            }
                        }
                    }
                }
            }
            if (accounts.isNotEmpty()) {
                item(key = "accounts") {
                    Text(stringResource(R.string.settings_accounts_title), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = SettingsText.header, color = OpenCodeTheme.colors.accent)
                    TrayCard {
                        Column {
                            accounts.forEachIndexed { index, account ->
                                AccountRow(account) { send(ServerDetailsFeature.Action.AccountRemoveTapped(account)) }
                                if (index != accounts.lastIndex) SettingsDivider(inset = true)
                            }
                        }
                    }
                }
            }
            if (integrations.isEmpty() && accounts.isEmpty() && customProviders.isEmpty()) {
                item(key = "empty") {
                    OpenCodeContentUnavailable(SFSymbol.PersonCropCircle, stringResource(R.string.settings_providers_empty), Modifier.fillMaxWidth().padding(vertical = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun CustomProviderRow(
    provider: OpenCodeCustomProvider,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BrandTile(ServerBrand.monogramBrand(provider.name), size = 36.dp, round = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(provider.name, style = SettingsText.title.copy(fontWeight = FontWeight.SemiBold), color = OpenCodeTheme.colors.text)
            provider.baseURL?.takeIf(String::isNotEmpty)?.let {
                Text(it, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                stringResource(R.string.settings_custom_provider_summary, provider.modelIDs.size),
                style = OpenCodeTextStyles.footnote,
                color = OpenCodeTheme.colors.secondaryText,
            )
        }
        OpenCodeIconButton(SFSymbol.Pencil, contentDescription = stringResource(CoreR.string.common_edit), onClick = onEdit, style = OpenCodeIconButtonStyle.Standard)
        OpenCodeIconButton(SFSymbol.Trash, contentDescription = stringResource(CoreR.string.common_remove), onClick = onRemove, style = OpenCodeIconButtonStyle.Standard)
    }
}

private enum class IntegrationAction { Key, OAuth }

@Composable
private fun IntegrationRow(integration: OpenCodeIntegration, isSigningIn: Boolean, action: (IntegrationAction) -> Unit) {
    val supportsKey = integration.methods.any { it is OpenCodeIntegration.Method.Key }
    val supportsOAuth = integration.methods.any { it is OpenCodeIntegration.Method.OAuth }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BrandTile(ServerBrand.integration(integration), size = 36.dp, round = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(integration.name, style = SettingsText.title.copy(fontWeight = FontWeight.SemiBold), color = OpenCodeTheme.colors.text)
            val methods = listOfNotNull(
                stringResource(R.string.settings_provider_api_key).takeIf { supportsKey },
                stringResource(R.string.settings_provider_oauth).takeIf { supportsOAuth },
            ).joinToString(" · ")
            if (methods.isNotEmpty()) Text(methods, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText)
        }
        when {
            supportsKey -> CapsuleAction(stringResource(R.string.settings_provider_connect_key), CapsuleKind.Tinted, onClick = { action(IntegrationAction.Key) })
            supportsOAuth -> if (isSigningIn) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
            } else CapsuleAction(stringResource(R.string.settings_provider_sign_in), CapsuleKind.Prominent, onClick = { action(IntegrationAction.OAuth) })
        }
    }
}

@Composable
private fun AccountRow(account: OpenCodeAccount, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BrandTile(ServerBrand.account(account), size = 36.dp, round = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(account.provider, style = SettingsText.title.copy(fontWeight = FontWeight.SemiBold), color = OpenCodeTheme.colors.text)
            account.subtitle?.let {
                Text(it, style = OpenCodeTextStyles.subheadline, color = OpenCodeTheme.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            account.methodTitle,
            style = OpenCodeTextStyles.caption1.copy(fontWeight = FontWeight.SemiBold),
            color = OpenCodeTheme.colors.secondaryText,
            modifier = Modifier.background(tertiarySystemFill(), CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
        )
        if (account.credentialID != null && account.method != OpenCodeAccount.Method.Environment) {
            OpenCodeIconButton(
                SFSymbol.Trash,
                contentDescription = stringResource(CoreR.string.common_remove),
                onClick = onRemove,
                style = OpenCodeIconButtonStyle.Standard,
            )
        }
    }
}

val OpenCodeAccount.methodTitle: String
    get() = when (method) {
        OpenCodeAccount.Method.OAuth -> localized(R.string.settings_connections_method_sign_in)
        OpenCodeAccount.Method.Key -> localized(R.string.settings_connections_api_key)
        OpenCodeAccount.Method.External -> localized(R.string.settings_connections_method_external)
        OpenCodeAccount.Method.Environment -> localized(R.string.settings_connections_method_environment)
    }

/** A Console workspace, a key's variable, or nothing for “default”. */
val OpenCodeAccount.subtitle: String?
    get() {
        if (method == OpenCodeAccount.Method.Environment) return if (label.isEmpty()) null else localized(R.string.settings_connections_key_from, label)
        return if (label.isEmpty() || label == "default") null else label
    }

// Skills

@Composable
private fun SkillsTray(state: ServerDetailsFeature.State, send: (ServerDetailsFeature.Action) -> Unit, close: () -> Unit) {
    val skills = state.capabilities?.skills.orEmpty()
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    val reduceMotion = rememberReduceMotion()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val slidePx = with(LocalDensity.current) { PageTransitions.SlideDistance.roundToPx() }
    val canvas = OpenCodeTheme.colors.groupedCanvas
    BackHandler(enabled = detail != null) { detail = null }
    AnimatedContent(
        targetState = detail,
        transitionSpec = {
            if (targetState != null) PageTransitions.forward(slidePx, rtl, reduceMotion)
            else PageTransitions.backward(slidePx, rtl, reduceMotion)
        },
        label = "skills-tray-push",
    ) { selected ->
        Box(Modifier.fillMaxWidth().drawBehind { drawRect(canvas, size = Size(size.width, size.height + PageUnderpaint.toPx())) }) {
            val skill = skills.firstOrNull { it.id == selected }
            if (skill == null) SkillsList(state, send, close) { detail = it } else SkillDetail(skill, close) { detail = null }
        }
    }
}

@Composable
private fun SkillsList(
    state: ServerDetailsFeature.State,
    send: (ServerDetailsFeature.Action) -> Unit,
    close: () -> Unit,
    open: (String) -> Unit,
) {
    val skills = state.capabilities?.skills.orEmpty()
    val sources = state.capabilities?.skillSources.orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    val shown = if (query.isEmpty()) skills else skills.filter {
        it.name.contains(query, ignoreCase = true) || (it.description ?: "").contains(query, ignoreCase = true)
    }
    Column(Modifier.fillMaxSize()) {
        TrayHeader(
            stringResource(R.string.settings_skills_title),
            stringResource(R.string.settings_skills_subtitle, skills.size),
            close,
            action = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OpenCodeIconButton(
                        SFSymbol.FolderBadgePlus,
                        contentDescription = stringResource(R.string.settings_skill_create),
                        onClick = { send(ServerDetailsFeature.Action.SkillCreateTapped) },
                        style = OpenCodeIconButtonStyle.Standard,
                    )
                    OpenCodeIconButton(
                        SFSymbol.Plus,
                        contentDescription = stringResource(R.string.settings_skill_source_add),
                        onClick = { send(ServerDetailsFeature.Action.SkillSourceAddTapped) },
                        style = OpenCodeIconButtonStyle.Standard,
                    )
                }
            },
        )
        state.skillSourceError?.let { error ->
            Text(error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.danger)
        }
        if (sources.isNotEmpty()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_skill_sources_title), style = SettingsText.header, color = OpenCodeTheme.colors.accent)
                TrayCard {
                    sources.forEachIndexed { index, source ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SelectionContainer(Modifier.weight(1f)) {
                                Text(source, style = OpenCodeTextStyles.footnote.copy(fontFamily = OpenCodeFonts.monospace), color = OpenCodeTheme.colors.text)
                            }
                            OpenCodeIconButton(
                                SFSymbol.Trash,
                                contentDescription = stringResource(CoreR.string.common_remove),
                                onClick = { send(ServerDetailsFeature.Action.SkillSourceRemoveTapped(source)) },
                                style = OpenCodeIconButtonStyle.Standard,
                            )
                        }
                        if (index != sources.lastIndex) SettingsDivider(inset = true)
                    }
                }
            }
        }
        OpenCodeSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = stringResource(R.string.settings_skills_search),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (shown.isEmpty()) {
            OpenCodeContentUnavailable(
                SFSymbol.BookClosed,
                stringResource(if (query.isEmpty()) R.string.settings_skills_empty else R.string.settings_skills_no_results),
                Modifier.fillMaxWidth().padding(vertical = 16.dp),
            )
            return@Column
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            itemsIndexed(shown, key = { _, skill -> skill.id }) { index, skill ->
                val shape = when {
                    shown.size == 1 -> RoundedCornerShape(OpenCodeRadius.panel)
                    index == 0 -> RoundedCornerShape(topStart = OpenCodeRadius.panel, topEnd = OpenCodeRadius.panel)
                    index == shown.lastIndex -> RoundedCornerShape(bottomStart = OpenCodeRadius.panel, bottomEnd = OpenCodeRadius.panel)
                    else -> RoundedCornerShape(0.dp)
                }
                Column(Modifier.padding(horizontal = 16.dp).clip(shape).background(OpenCodeTheme.colors.groupedCard)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { open(skill.id) }.padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                skill.name,
                                style = SettingsText.title.copy(fontFamily = OpenCodeFonts.monospace, fontWeight = FontWeight.Medium),
                                color = OpenCodeTheme.colors.text,
                            )
                            val description = skill.description
                            if (!description.isNullOrEmpty()) {
                                Text(
                                    description,
                                    style = OpenCodeTextStyles.subheadline,
                                    color = OpenCodeTheme.colors.secondaryText,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        OpenCodeIcon(SFSymbol.ChevronRight, contentDescription = null, tint = OpenCodeTheme.colors.secondaryText)
                    }
                    if (index != shown.lastIndex) SettingsDivider()
                }
            }
        }
    }
}

@Composable
private fun SkillDetail(skill: OpenCodeAutocompleteSkill, close: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        TrayHeader(null, null, close, onBack)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(skill.name, style = OpenCodeTextStyles.title2.copy(fontFamily = OpenCodeFonts.monospace, fontWeight = FontWeight.Bold), color = OpenCodeTheme.colors.text)
                skill.description?.takeIf(String::isNotEmpty)?.let {
                    Text(it, style = SettingsText.title, color = OpenCodeTheme.colors.secondaryText)
                }
                if (skill.autoinvoke == true) {
                    Text(
                        stringResource(R.string.settings_skills_autoinvoke),
                        style = OpenCodeTextStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                        color = OpenCodeTheme.colors.accent,
                    )
                }
            }
            skill.path?.takeIf(String::isNotEmpty)?.let { path ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.settings_skills_path), style = SettingsText.header, color = OpenCodeTheme.colors.secondaryText)
                    SelectionContainer(Modifier.fillMaxWidth()) {
                        Text(path, style = OpenCodeTextStyles.footnote.copy(fontFamily = OpenCodeFonts.monospace), color = OpenCodeTheme.colors.text)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_skills_content), style = SettingsText.header, color = OpenCodeTheme.colors.secondaryText)
                val content = skill.content?.takeIf(String::isNotBlank)
                if (content == null) {
                    Text(stringResource(R.string.settings_skills_on_demand), style = SettingsText.title, color = OpenCodeTheme.colors.secondaryText)
                } else {
                    TrayCard {
                        SelectionContainer(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text(content, style = OpenCodeTextStyles.footnote.copy(fontFamily = OpenCodeFonts.monospace), color = OpenCodeTheme.colors.text)
                        }
                    }
                }
            }
        }
    }
}
