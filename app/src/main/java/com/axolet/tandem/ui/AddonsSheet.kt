@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.axolet.tandem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.axolet.tandem.data.AddonHubEntry
import com.axolet.tandem.data.InstalledAddon
import com.axolet.tandem.data.isCoreAddon
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The addon manager: install from a link, browse the community list, enable, reorder, configure
 * and remove. Reordering matters beyond taste: sources and Discover rails are listed in this
 * order, so the addon a person trusts most sits first.
 */
@Composable
fun AddonsSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var actionsFor by remember { mutableStateOf<String?>(null) }

    // One sheet with three bodies. Two stacked modal sheets fight over the window and can
    // dismiss the wrong one, so the per-addon detail and the community list replace the list
    // in place, with the back chevron returning to it.
    val detail = actionsFor?.let { target -> state.addons.firstOrNull { it.transportUrl == target } }
    val backToAddons: (() -> Unit)? = when {
        detail != null -> ({ actionsFor = null })
        state.addonHubVisible -> ({ model.showAddonHub(false) })
        else -> null
    }
    WpSheet(onDismiss = onDismiss, onBackToParent = backToAddons) { sheet ->
        if (detail != null) {
            AddonDetailBody(
                addon = detail,
                index = state.addons.indexOfFirst { it.transportUrl == detail.transportUrl },
                total = state.addons.size,
                model = model,
                onBack = { actionsFor = null },
                sheet = sheet,
            )
        } else if (state.addonHubVisible) {
            SheetTitleRow(
                "Community addons",
                onDismiss = sheet::close,
                onBack = { model.showAddonHub(false) },
            )
            HubBody(model, state)
        } else {
            SheetTitleRow("Addons", onDismiss = sheet::close)
            // One list for the whole body: the install field, the installed rows and the way to
            // the community list all scroll together, so nothing is pushed off a short sheet.
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                item(key = "install") {
                    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                        InsetGroup {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PlainTextField(
                                    value = url,
                                    onValueChange = { url = it },
                                    modifier = Modifier.weight(1f),
                                    placeholder = "Paste an addon link",
                                    style = WpType.Body,
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Done,
                                    keyboardActions = KeyboardActions(onDone = {
                                        if (url.isNotBlank()) model.addAddon(url)
                                    }),
                                )
                                Spacer(Modifier.width(10.dp))
                                val enabled = url.isNotBlank() && !state.addonBusy
                                Box(
                                    Modifier
                                        .heightIn(min = WpMetrics.MinTouch)
                                        .tvFocus(enabled = enabled, shape = RoundedCornerShape(10.dp), scale = 1.04f, focusedBackground = Wp.PressedRaised)
                                        .clip(RoundedCornerShape(10.dp))
                                        .then(if (enabled) Modifier.clickableNoRipple {
                                            model.addAddon(url)
                                            url = ""
                                        } else Modifier)
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    WpText(
                                        if (state.addonBusy) "Adding…" else "Add",
                                        WpType.SubMedium,
                                        if (enabled) Wp.Accent else Wp.Tertiary,
                                    )
                                }
                            }
                        }
                        if (state.addonError != null) {
                            ErrorNote(state.addonError)
                        } else if (state.addonMessage != null) {
                            WpText(
                                state.addonMessage,
                                WpType.Micro,
                                Wp.Accent,
                                Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 6.dp),
                            )
                        }
                    }
                }

                if (state.addons.isEmpty()) {
                    item(key = "empty") {
                        StateMessage(
                            message = "No addons installed yet. Tandem ships with Cinemeta and Torrentio, " +
                                "so this list is usually not empty.",
                            actionLabel = "Community list",
                            onAction = { model.showAddonHub(true) },
                        )
                    }
                } else {
                    item(key = "installed-header") {
                        Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                            InstalledHeader(
                                editing = state.addonEditing,
                                canEdit = state.addons.size > 1,
                                onToggleEdit = { model.setAddonEditing(!state.addonEditing) },
                            )
                        }
                    }
                    itemsIndexed(
                        state.addons,
                        key = { _, addon -> addon.transportUrl },
                    ) { index, addon ->
                        AddonRow(
                            addon = addon,
                            first = index == 0,
                            last = index == state.addons.lastIndex,
                            editing = state.addonEditing,
                            canMoveUp = index > 0,
                            canMoveDown = index < state.addons.lastIndex,
                            onToggle = { model.toggleAddon(addon.transportUrl, it) },
                            onTap = { actionsFor = addon.transportUrl },
                            onMove = { up -> model.moveAddon(addon.transportUrl, up) },
                        )
                    }
                    item(key = "installed-note") {
                        WpText(
                            if (state.addonEditing) {
                                "Use the arrows to set the order. Sources and Discover rails follow it."
                            } else {
                                "Tap an addon for details, reorder, configure or remove."
                            },
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 8.dp),
                        )
                    }
                }

                item(key = "hub") {
                    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                        InsetGroup {
                            GroupRow(onClick = { model.showAddonHub(true) }) {
                                Icon(WpIcons.Plus, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                WpText("Browse community addons", WpType.Body, Wp.Accent, Modifier.weight(1f))
                                if (state.addonHub.isNotEmpty()) {
                                    WpText("${state.addonHub.size}", WpType.Body, Wp.SecondaryLabel)
                                }
                                Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                item(key = "sync-note") {
                    WpText(
                        if (state.account != null && state.settings.librarySource == LibrarySource.STREMIO) {
                            "Addon changes sync to your Stremio account."
                        } else {
                            "Addon changes stay on this phone."
                        },
                        WpType.Micro,
                        Wp.SecondaryLabel,
                        Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 10.dp),
                    )
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(10.dp))
    }
}

@Composable
private fun InstalledHeader(editing: Boolean, canEdit: Boolean, onToggleEdit: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = WpMetrics.GroupTextInset)
            .padding(bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WpText("Installed", WpType.Sub, Wp.SecondaryLabel, Modifier.weight(1f))
        if (canEdit) {
            Box(
                Modifier
                    .heightIn(min = if (LocalTandemLayout.current.tv) 44.dp else 30.dp)
                    .tvFocus(shape = WpButtonShape, scale = 1.04f, focusedBackground = Wp.PressedRaised)
                    .clip(WpButtonShape)
                    .clickableNoRipple(onToggleEdit)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                WpText(if (editing) "Done" else "Reorder", WpType.SubMedium, Wp.Accent)
            }
        }
    }
}

@Composable
private fun AddonRow(
    addon: InstalledAddon,
    first: Boolean,
    last: Boolean,
    editing: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: (Boolean) -> Unit,
    onTap: () -> Unit,
    onMove: (Boolean) -> Unit,
) {
    // The same 20dp corner the inset groups use; 12dp here read as a different card family.
    val shape = when {
        first && last -> WpGroupShape
        first -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        last -> RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
        else -> RoundedCornerShape(0.dp)
    }
    Column(Modifier.padding(horizontal = WpMetrics.ScreenMargin).clip(shape).background(Wp.Group)) {
        if (!first) GroupDivider()
        GroupRow(onClick = onTap) {
            AddonBadge(addon.name, addon.logo, size = 38.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WpText(
                        addon.name,
                        WpType.Body,
                        if (addon.enabled) Wp.Label else Wp.SecondaryLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (addon.configurationRequired) {
                        Spacer(Modifier.width(6.dp))
                        WpText("Setup needed", WpType.Micro, Wp.Red)
                    } else if (isCoreAddon(addon.transportUrl)) {
                        Spacer(Modifier.width(6.dp))
                        WpText("Built in", WpType.Micro, Wp.Tertiary)
                    }
                }
                val subtitle = buildList {
                    addon.capabilities.joinToString(" · ").takeIf { it.isNotBlank() }?.let(::add)
                    addon.types.joinToString(", ").takeIf { it.isNotBlank() }?.let(::add)
                }.joinToString(" — ")
                WpText(
                    subtitle.ifBlank { redactedAddonUrl(addon.transportUrl) },
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 1.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (editing) {
                MoveButton(WpIcons.ChevronUp, "Move up", enabled = canMoveUp) { onMove(true) }
                MoveButton(WpIcons.ChevronDown, "Move down", enabled = canMoveDown) { onMove(false) }
            } else {
                CupertinoSwitch(checked = addon.enabled, onChange = onToggle, focusable = !LocalTandemLayout.current.tv)
            }
        }
    }
}

@Composable
private fun MoveButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width = 40.dp, height = WpMetrics.MinTouch)
            .tvFocus(enabled = enabled, shape = WpButtonShape, scale = 1.06f, focusedBackground = Wp.PressedRaised)
            .clip(WpButtonShape)
            .then(if (enabled) Modifier.clickableNoRipple(onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (enabled) Wp.Accent else Wp.Tertiary,
            modifier = Modifier.size(19.dp),
        )
    }
}

/** Per-addon detail, as a body of the same sheet so no second window opens. */
@Composable
private fun AddonDetailBody(
    addon: InstalledAddon,
    index: Int,
    total: Int,
    model: TandemModel,
    onBack: () -> Unit,
    sheet: SheetDismiss,
) {
    var confirmRemove by remember(addon.transportUrl) { mutableStateOf(false) }
    val core = isCoreAddon(addon.transportUrl)

    SheetTitleRow(addon.name, onDismiss = sheet::close, onBack = onBack)
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin)) {
            Row(verticalAlignment = Alignment.Top) {
                AddonBadge(addon.name, addon.logo, size = 56.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f).padding(top = 2.dp)) {
                    WpText(addon.name, WpType.Title, Wp.Label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val meta = listOfNotNull(
                        addon.version.takeIf { it.isNotBlank() }?.let { "v$it" },
                        addon.catalogs.takeIf { it > 0 }?.let { "$it catalogs" },
                        addon.types.takeIf { it.isNotEmpty() }
                            ?.joinToString(", ") { type -> type.replaceFirstChar { it.uppercase() } },
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        WpText(meta, WpType.Micro, Wp.SecondaryLabel, Modifier.padding(top = 2.dp))
                    }
                    if (addon.description.isNotBlank()) {
                        WpText(
                            addon.description,
                            WpType.Sub,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 8.dp),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (addon.capabilities.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    addon.capabilities.forEach { Chip(it, accent = true) }
                }
            }
            if (core) {
                WpText(
                    "Tandem ships this addon. Sources or Discover rely on it: keep it enabled unless you " +
                        "have another addon for the same job.",
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 10.dp),
                )
            }
            if (addon.configurationRequired) {
                WpText(
                    "This addon still needs its settings before it returns results.",
                    WpType.Micro,
                    Wp.Red,
                    Modifier.padding(top = 10.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        InsetGroup {
            // On a TV the whole row is the D-pad target; on a phone only the switch toggles, as before.
            if (LocalTandemLayout.current.tv) {
                SwitchRow(
                    title = "Enabled",
                    checked = addon.enabled,
                    onChange = { model.toggleAddon(addon.transportUrl, it) },
                )
            } else {
                GroupRow(onClick = null) {
                    WpText("Enabled", WpType.Body, Wp.Label, Modifier.weight(1f))
                    CupertinoSwitch(checked = addon.enabled, onChange = { model.toggleAddon(addon.transportUrl, it) })
                }
            }
            if (addon.configurable || addon.configurationRequired) {
                GroupDivider()
                GroupRow(onClick = {
                    sheet.closeThen { model.configureAddon(addon.transportUrl) }
                }) {
                    Icon(WpIcons.Settings, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    WpText("Configure", WpType.Body, Wp.Accent, Modifier.weight(1f))
                    Icon(WpIcons.ArrowUpRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(15.dp))
                }
            }
            GroupDivider()
            GroupRow(onClick = if (index > 0) {
                { model.moveAddon(addon.transportUrl, up = true) }
            } else {
                null
            }) {
                Icon(
                    WpIcons.ChevronUp,
                    contentDescription = null,
                    tint = if (index > 0) Wp.Label else Wp.Tertiary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                WpText("Move up", WpType.Body, if (index > 0) Wp.Label else Wp.Tertiary, Modifier.weight(1f))
            }
            GroupDivider()
            GroupRow(onClick = if (index in 0 until total - 1) {
                { model.moveAddon(addon.transportUrl, up = false) }
            } else {
                null
            }) {
                Icon(
                    WpIcons.ChevronDown,
                    contentDescription = null,
                    tint = if (index in 0 until total - 1) Wp.Label else Wp.Tertiary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                WpText(
                    "Move down",
                    WpType.Body,
                    if (index in 0 until total - 1) Wp.Label else Wp.Tertiary,
                    Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        if (confirmRemove) {
            InsetGroup(header = "Remove addon") {
                WpText(
                    if (core) {
                        "Cinemeta and Torrentio are the app's baseline. Removing this one leaves a gap " +
                            "until another addon covers it."
                    } else {
                        "The addon stops answering right away. You can add it again from its install link."
                    },
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 8.dp),
                )
                GroupRow(onClick = {
                    confirmRemove = false
                    onBack()
                    model.removeAddon(addon.transportUrl)
                }) {
                    Icon(WpIcons.Trash, contentDescription = null, tint = Wp.Red, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    WpText("Remove anyway", WpType.Body, Wp.Red, Modifier.weight(1f))
                }
                GroupDivider()
                GroupRow(onClick = { confirmRemove = false }) {
                    WpText("Keep addon", WpType.Body, Wp.Label, Modifier.weight(1f))
                }
            }
        } else {
            InsetGroup {
                GroupRow(onClick = {
                    if (core) {
                        confirmRemove = true
                    } else {
                        onBack()
                        model.removeAddon(addon.transportUrl)
                    }
                }) {
                    Icon(WpIcons.Trash, contentDescription = null, tint = Wp.Red, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    WpText("Remove addon", WpType.Body, Wp.Red, Modifier.weight(1f))
                }
            }
        }
        WpText(
            redactedAddonUrl(addon.transportUrl),
            WpType.Micro,
            Wp.Tertiary,
            Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 10.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.navigationBarsPadding().height(14.dp))
    }
}

/**
 * Show only the origin of an addon URL: configured Torrentio/Comet URLs carry paid debrid API
 * keys in the path, which must not appear in plain sight or land in screenshots.
 */
private fun redactedAddonUrl(raw: String): String {
    val parsed = raw.toHttpUrlOrNull() ?: return raw.substringBefore('?').substringBefore('#')
    val portSuffix = if (parsed.port != okhttp3.HttpUrl.defaultPort(parsed.scheme)) ":${parsed.port}" else ""
    val hasPath = parsed.encodedPath.isNotEmpty() && parsed.encodedPath != "/"
    return "${parsed.scheme}://${parsed.host}$portSuffix${if (hasPath) "/…" else ""}"
}

@Composable
private fun Chip(text: String, accent: Boolean = false) {
    Box(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (accent) Wp.PressedRaised else Wp.Raised)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        WpText(text, WpType.Micro, if (accent) Wp.Accent else Wp.SecondaryLabel, maxLines = 1)
    }
}

/** Logo tile with a letter fallback, shared by installed rows and the community list. */
@Composable
private fun AddonBadge(name: String, logo: String?, size: Dp) {
    val context = LocalContext.current
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.24f))
            .background(Wp.Tertiary),
        contentAlignment = Alignment.Center,
    ) {
        if (!logo.isNullOrBlank()) {
            val request = remember(logo) { ImageRequest.Builder(context).data(logo).build() }
            AsyncImage(
                model = request,
                imageLoader = SingletonImageLoader.get(context),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            WpText(
                name.firstOrNull()?.uppercase() ?: "A",
                WpType.Title,
                Wp.Label,
            )
        }
    }
}

@Composable
private fun ColumnScope.HubBody(model: TandemModel, state: UiState) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) }

    when {
        state.addonHubLoading && state.addonHub.isEmpty() -> {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 26.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spinner(size = 18.dp)
                Spacer(Modifier.width(10.dp))
                WpText("Loading addons…", WpType.Sub, Wp.SecondaryLabel)
            }
        }
        state.addonHubError != null && state.addonHub.isEmpty() -> {
            StateMessage(
                message = state.addonHubError ?: "Couldn't load the addon list.",
                actionLabel = "Try again",
                onAction = model::refreshAddonHub,
            )
        }
        state.addonHub.isEmpty() -> {
            StateMessage(
                message = "The community list is empty right now.",
                actionLabel = "Refresh",
                onAction = model::refreshAddonHub,
            )
        }
        else -> {
            val needle = query.trim()
            val shown = state.addonHub.filter { entry ->
                val typeMatch = when (filter) {
                    1 -> entry.types.any { it.equals("movie", true) }
                    2 -> entry.types.any { it.equals("series", true) }
                    else -> true
                }
                val textMatch = needle.isEmpty() ||
                    entry.name.contains(needle, true) ||
                    entry.description.contains(needle, true)
                typeMatch && textMatch
            }
            SearchField(
                value = query,
                onValueChange = { query = it.take(60) },
                modifier = Modifier.padding(horizontal = WpMetrics.ScreenMargin),
                placeholder = "Search addons",
            )
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                item(key = "filters") {
                    Column {
                        Spacer(Modifier.height(10.dp))
                        Segmented(
                            options = listOf("All", "Movies", "Series"),
                            selected = filter,
                            onSelect = { filter = it },
                            modifier = Modifier.padding(horizontal = WpMetrics.ScreenMargin),
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = WpMetrics.GroupTextInset)
                                .padding(top = 10.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            WpText(
                                if (shown.size == state.addonHub.size) {
                                    "${shown.size} addons"
                                } else {
                                    "${shown.size} of ${state.addonHub.size}"
                                },
                                WpType.Sub,
                                Wp.SecondaryLabel,
                                Modifier.weight(1f),
                            )
                            Box(
                                Modifier
                                    .heightIn(min = if (LocalTandemLayout.current.tv) 44.dp else 30.dp)
                                    .tvFocus(shape = WpButtonShape, scale = 1.04f, focusedBackground = Wp.PressedRaised)
                                    .clip(WpButtonShape)
                                    .clickableNoRipple(model::refreshAddonHub)
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (state.addonHubLoading) {
                                    Spinner(size = 16.dp)
                                } else {
                                    WpText("Refresh", WpType.SubMedium, Wp.Accent)
                                }
                            }
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item(key = "empty") {
                        StateMessage(
                            message = "No addons match that search.",
                            actionLabel = "Clear",
                            onAction = {
                                query = ""
                                filter = 0
                            },
                        )
                    }
                } else {
                    items(shown, key = { it.transportUrl }) { entry ->
                        Column(Modifier.padding(horizontal = WpMetrics.ScreenMargin)) {
                            HubRow(
                                entry = entry,
                                installed = state.addons.any { it.transportUrl == entry.transportUrl },
                                busy = state.addonBusy,
                                onInstall = { model.addAddon(entry.transportUrl) },
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HubRow(entry: AddonHubEntry, installed: Boolean, busy: Boolean, onInstall: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(WpGroupShape)
            .background(Wp.Group)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AddonBadge(entry.name, entry.logo, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            WpText(entry.name, WpType.Body, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.description.isNotBlank()) {
                WpText(
                    entry.description,
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 2.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (entry.types.isNotEmpty()) {
                WpText(
                    entry.types.joinToString(", ") { it.replaceFirstChar { c -> c.uppercase() } },
                    WpType.Micro,
                    Wp.Tertiary,
                    Modifier.padding(top = 2.dp),
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        if (installed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(WpIcons.Check, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                WpText("Added", WpType.SubMedium, Wp.Accent)
            }
        } else {
            Box(
                Modifier
                    .heightIn(min = if (LocalTandemLayout.current.tv) 44.dp else 34.dp)
                    .tvFocus(enabled = !busy, shape = RoundedCornerShape(17.dp), scale = 1.05f)
                    .clip(RoundedCornerShape(17.dp))
                    .then(if (busy) Modifier else Modifier.clickableNoRipple(onInstall))
                    .background(if (busy) Wp.Tertiary else Wp.Accent)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                WpText("Add", WpType.SubMedium, if (busy) Wp.SecondaryLabel else Wp.OnAccent)
            }
        }
    }
}

@Composable
private fun ErrorNote(message: String) {
    WpText(
        message,
        WpType.Micro,
        Wp.Red,
        Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 6.dp),
    )
}
