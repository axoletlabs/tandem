package com.imluckii.cinepair.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.imluckii.cinepair.data.AddonHubEntry
import com.imluckii.cinepair.data.InstalledAddon

/**
 * The addon manager: install from a link, browse the community list, enable, reorder, configure
 * and remove. Reordering matters beyond taste: sources and Discover rails are listed in this
 * order, so the addon a person trusts most sits first.
 */
@Composable
fun AddonsSheet(model: CinepairModel, state: UiState, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var actionsFor by remember { mutableStateOf<String?>(null) }
    val maxListHeight = LocalConfiguration.current.screenHeightDp.dp * 0.56f

    // One sheet with three bodies. Two stacked modal sheets fight over the window and can
    // dismiss the wrong one, so the per-addon actions and the community list replace the list
    // in place, with the back chevron returning to it.
    val editing = actionsFor?.let { target -> state.addons.firstOrNull { it.transportUrl == target } }
    WpSheet(onDismiss = onDismiss) {
        if (editing != null) {
            AddonActionBody(
                addon = editing,
                model = model,
                onBack = { actionsFor = null },
                onDismiss = onDismiss,
            )
        } else if (state.addonHubVisible) {
            SheetTitleRow(
                "Community addons",
                onDismiss = onDismiss,
                onBack = { model.showAddonHub(false) },
            )
            HubBody(model, state, maxListHeight)
        } else {
            SheetTitleRow("Addons", onDismiss = onDismiss)
            Column(Modifier.fillMaxWidth().imePadding()) {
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
                        Modifier.padding(start = 20.dp, top = 6.dp, end = 20.dp),
                    )
                }

                if (state.addons.isEmpty()) {
                    StateMessage(
                        message = "No addons installed. Add one from a link above, or pick one from the community list.",
                        actionLabel = "Community list",
                        onAction = { model.showAddonHub(true) },
                    )
                } else {
                    Spacer(Modifier.height(14.dp))
                    WpText(
                        "Installed",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(start = 20.dp, bottom = 7.dp),
                    )
                    LazyColumn(Modifier.heightIn(max = maxListHeight)) {
                        items(state.addons, key = { it.transportUrl }) { addon ->
                            AddonRow(
                                addon = addon,
                                first = addon == state.addons.firstOrNull(),
                                last = addon == state.addons.lastOrNull(),
                                onToggle = { model.toggleAddon(addon.transportUrl, it) },
                                onTap = { actionsFor = addon.transportUrl },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                InsetGroup {
                    GroupRow(onClick = { model.showAddonHub(true) }) {
                        Icon(WpIcons.Plus, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            WpText("Browse community addons", WpType.Body, Wp.Accent)
                            WpText(
                                "Catalogs, subtitles and sources other people publish.",
                                WpType.Micro,
                                Wp.SecondaryLabel,
                                Modifier.padding(top = 1.dp),
                            )
                        }
                        Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                    }
                }
                WpText(
                    if (state.account != null) {
                        "Changes sync to your Stremio account, so the same addons appear in the Stremio apps."
                    } else {
                        "Addons stay on this phone until you sign in to Stremio. Tap an addon to reorder, configure or remove it."
                    },
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(10.dp))
    }
}

@Composable
private fun AddonRow(
    addon: InstalledAddon,
    first: Boolean,
    last: Boolean,
    onToggle: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    val shape = when {
        first && last -> WpGroupShape
        first -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
        last -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
        else -> RoundedCornerShape(0.dp)
    }
    Column(Modifier.padding(horizontal = WpMetrics.ScreenMargin).clip(shape).background(Wp.Group)) {
        if (!first) GroupDivider()
        GroupRow(onClick = onTap) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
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
                    }
                }
                val subtitle = buildList {
                    addon.capabilities.take(3).joinToString(" · ").takeIf { it.isNotBlank() }?.let(::add)
                    addon.types.joinToString(", ").takeIf { it.isNotBlank() }?.let(::add)
                }.joinToString(" — ")
                WpText(
                    subtitle.ifBlank { addon.transportUrl },
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 1.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            CupertinoSwitch(checked = addon.enabled, onChange = onToggle)
        }
    }
}

/** Per-addon actions, as a body of the same sheet so no second window opens. */
@Composable
private fun AddonActionBody(
    addon: InstalledAddon,
    model: CinepairModel,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    SheetTitleRow(addon.name, onDismiss = onDismiss, onBack = onBack)
    Column(Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin).padding(bottom = 10.dp)) {
        WpText(
            listOfNotNull(
                addon.version.takeIf { it.isNotBlank() }?.let { "v$it" },
                addon.types.joinToString(", ").takeIf { it.isNotBlank() },
            ).joinToString(" · ").ifBlank { addon.transportUrl },
            WpType.Micro,
            Wp.SecondaryLabel,
        )
    }
    InsetGroup {
        if (addon.configurable || addon.configurationRequired) {
            GroupRow(onClick = {
                onDismiss()
                model.configureAddon(addon.transportUrl)
            }) {
                Icon(WpIcons.Settings, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                WpText("Configure in browser", WpType.Body, Wp.Accent, Modifier.weight(1f))
            }
            GroupDivider()
        }
        GroupRow(onClick = {
            onBack()
            model.moveAddon(addon.transportUrl, up = true)
        }) {
            Icon(WpIcons.ChevronUp, contentDescription = null, tint = Wp.Label, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            WpText("Move up", WpType.Body, Wp.Label, Modifier.weight(1f))
        }
        GroupDivider()
        GroupRow(onClick = {
            onBack()
            model.moveAddon(addon.transportUrl, up = false)
        }) {
            Icon(WpIcons.ChevronDown, contentDescription = null, tint = Wp.Label, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            WpText("Move down", WpType.Body, Wp.Label, Modifier.weight(1f))
        }
        GroupDivider()
        GroupRow(onClick = {
            onBack()
            model.removeAddon(addon.transportUrl)
        }) {
            Icon(WpIcons.Xmark, contentDescription = null, tint = Wp.Red, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            WpText("Remove addon", WpType.Body, Wp.Red, Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(10.dp))
    InsetGroup {
        GroupRow(onClick = onBack) {
            WpText("Back to addons", WpType.Body, Wp.Label, Modifier.weight(1f), textAlign = TextAlign.Center)
        }
    }
    Spacer(Modifier.navigationBarsPadding().height(14.dp))
}

@Composable
private fun HubBody(model: CinepairModel, state: UiState, maxListHeight: Dp) {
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
            LazyColumn(
                Modifier.heightIn(max = maxListHeight),
                contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin, vertical = 4.dp),
            ) {
                items(state.addonHub, key = { it.transportUrl }) { entry ->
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
                    entry.types.joinToString(", "),
                    WpType.Micro,
                    Wp.Tertiary,
                    Modifier.padding(top = 2.dp),
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        if (installed) {
            WpText("Added", WpType.SubMedium, Wp.SecondaryLabel)
        } else {
            Box(
                Modifier
                    .heightIn(min = 34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .then(if (busy) Modifier else Modifier.clickableNoRipple(onInstall))
                    .background(if (busy) Wp.Tertiary else Wp.Accent)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                WpText("Add", WpType.SubMedium, if (busy) Wp.SecondaryLabel else Wp.Label)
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
        Modifier.padding(start = 20.dp, top = 6.dp, end = 20.dp),
    )
}
