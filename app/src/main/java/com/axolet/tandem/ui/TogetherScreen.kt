package com.axolet.tandem.ui

import android.content.Intent
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.axolet.tandem.sync.JoinLinks
import com.axolet.tandem.sync.JoinTarget
import com.axolet.tandem.sync.GuestRequest
import com.axolet.tandem.sync.Participant
import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole
import com.axolet.tandem.sync.RoomSession
import kotlinx.coroutines.delay

@Composable
fun TogetherScreen(model: TandemModel, state: UiState) {
    val room = state.room
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding(),
    ) {
        LargeTitle("Together", Modifier.padding(top = 8.dp, bottom = 14.dp))
        when (room.phase) {
            RoomPhase.IDLE, RoomPhase.ENDED, RoomPhase.ERROR -> IdleContent(model, state)
            RoomPhase.CONNECTING -> ConnectingContent(model, room)
            RoomPhase.LIVE, RoomPhase.RECONNECTING -> LiveContent(model, state)
        }
    }
    if (state.profilePrompt) ProfileOnboarding(model)
}

/**
 * The name step, opened the first time Together is used and whenever a room is started without
 * one. It covers the Together feature only, and it can be closed: rooms need the name, but the
 * tab and the rest of the app do not. Saving continues into the room that asked for it.
 */
@Composable
private fun ProfileOnboarding(model: TandemModel) {
    var step by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    val canContinue = name.isNotBlank()
    WpSheet(onDismiss = model::dismissProfilePrompt) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                IconButtonPlain(
                    icon = WpIcons.Xmark,
                    contentDescription = "Close",
                    tint = Wp.SecondaryLabel,
                    onClick = model::dismissProfilePrompt,
                    size = 40.dp,
                    glyph = 17.dp,
                )
            }
            when (step) {
                0 -> {
                    WpText("What should we call you?", WpType.RailTitle, Wp.Label, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    WpText(
                        "People in a room see this name. Try the dice if you can't decide.",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .clip(WpGroupShape)
                                .background(Wp.Group)
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            PlainTextField(
                                value = name,
                                onValueChange = { name = it.take(24) },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = "Your name",
                                alignment = TextAlign.Center,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        DiceButton { name = randomRoomName(excluding = name) }
                    }
                    Spacer(Modifier.height(16.dp))
                    PrimaryButton("Continue", onClick = { step = 1 }, enabled = canContinue, modifier = Modifier.fillMaxWidth())
                    if (!canContinue) {
                        Spacer(Modifier.height(6.dp))
                        WpText("Enter a name to continue.", WpType.Micro, Wp.SecondaryLabel)
                    }
                    QuietSheetAction("Not now", model::dismissProfilePrompt)
                }
                else -> {
                    WpText("How rooms connect", WpType.RailTitle, Wp.Label, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    OnboardingPoint(
                        "A code works anywhere",
                        "Rooms start over the relay, so a guest needs only the six-character code.",
                    )
                    OnboardingPoint(
                        "Or stay on your Wi-Fi",
                        "Turn on Host on this Wi-Fi in Settings and the room never leaves your network.",
                    )
                    Spacer(Modifier.height(18.dp))
                    PrimaryButton(
                        "Continue as $name",
                        onClick = { model.saveProfileName(name) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    QuietSheetAction("Use a different name") { step = 0 }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(14.dp))
        }
    }
}

/** Quiet text action under a sheet's primary button. Keeps the sheet from dead-ending. */
@Composable
private fun QuietSheetAction(label: String, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Box(
        Modifier
            .padding(top = 6.dp)
            .heightIn(min = WpMetrics.MinTouch)
            .clickableNoRipple {
                haptics.tap()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        WpText(label, WpType.SubMedium, Wp.SecondaryLabel)
    }
}

/** Square dice beside the name field; one tap rolls a new handle. */
@Composable
private fun DiceButton(onRoll: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    Box(
        Modifier
            .pressScale(pressed, minScale = 0.9f)
            .size(50.dp)
            .clip(WpButtonShape)
            .background(if (pressed) Wp.PressedRaised else Wp.Group)
            .clickable(interactionSource = interaction, indication = null) {
                haptics.tap()
                onRoll()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(WpIcons.Dice, contentDescription = "Random name", tint = Wp.Accent, modifier = Modifier.size(23.dp))
    }
}

private val RoomNamePool = listOf(
    "Nova", "Pixel", "Mango", "Echo", "Juno", "Comet", "Willow", "Atlas",
    "Jasper", "Luna", "Milo", "Onyx", "Pepper", "Rune", "Sage", "Tango",
    "Vesper", "Wren", "Zephyr", "Biscuit", "Cinder", "Dune", "Ember", "Fig",
)

private fun randomRoomName(excluding: String): String =
    RoomNamePool.filter { !it.equals(excluding, ignoreCase = true) }.random()


@Composable
private fun OnboardingPoint(title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 7.dp).size(6.dp).background(Wp.Accent, CircleShape))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            WpText(title, WpType.Body, Wp.Label)
            WpText(body, WpType.Sub, Wp.SecondaryLabel, Modifier.padding(top = 1.dp))
        }
    }
}

// -- Idle: host or join ---------------------------------------------------------------

@Composable
private fun IdleContent(model: TandemModel, state: UiState) {
    val room = state.room
    Column(Modifier.fillMaxSize()) {
        WpText(
            "Watch together over the internet, or on the same Wi-Fi with no relay in between.",
            WpType.Sub,
            Wp.SecondaryLabel,
            Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = 4.dp),
        )
        Spacer(Modifier.height(14.dp))
        // The name step was closed for now. The tab still works, and this row is the way back to
        // it; starting a room asks again on its own.
        if (!state.settings.namePrompted || state.settings.name.isBlank()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = WpMetrics.ScreenMargin)
                    .clip(WpGroupShape)
                    .background(Wp.Group)
                    .clickableNoRipple { model.openProfilePrompt() }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(Wp.Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(WpIcons.Person, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    WpText("Set your name", WpType.SubMedium, Wp.Label)
                    WpText(
                        "Rooms show this name to everyone in them.",
                        WpType.Micro,
                        Wp.SecondaryLabel,
                        Modifier.padding(top = 1.dp),
                    )
                }
                Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.height(14.dp))
        }
        // The shelf belongs here as much as on Discover: deciding what to watch together starts
        // from what you both have saved. It opens as a sheet over this tab.
        InsetGroup(header = "Library") {
            GroupRow(onClick = model::openLibrary) {
                Icon(WpIcons.Bookmark, contentDescription = null, tint = Wp.Accent, modifier = Modifier.width(22.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    WpText("Your shelf", WpType.Body, Wp.Label)
                    WpText(
                        buildString {
                            append(
                                if (state.settings.librarySource == LibrarySource.STREMIO) "Stremio account"
                                else "This phone",
                            )
                            append(" · ")
                            append(
                                when (state.library.size) {
                                    0 -> "empty"
                                    1 -> "1 title"
                                    else -> "${state.library.size} titles"
                                },
                            )
                        },
                        WpType.Micro,
                        Wp.SecondaryLabel,
                        Modifier.padding(top = 1.dp),
                    )
                }
                Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.height(18.dp))
        InsetGroup(header = "Rooms", footer = room.message?.takeIf { it.isNotBlank() }) {
            GroupRow(onClick = model::hostRoom) {
                Icon(WpIcons.Plus, contentDescription = null, tint = Wp.Accent, modifier = Modifier.width(22.dp))
                Spacer(Modifier.width(12.dp))
                WpText("Host a room", WpType.Body, Wp.Accent)
            }
            GroupDivider()
            JoinRow(model, state)
            GroupDivider()
            ScanRow(model)
        }
    }
}

@Composable
private fun JoinRow(model: TandemModel, state: UiState) {
    val code = state.joinDraft
    GroupRow(onClick = null) {
        PlainTextField(
            value = code,
            onValueChange = { model.updateJoinDraft(it.uppercase().take(200)) },
            modifier = Modifier.weight(1f),
            placeholder = "Code or link, e.g. ABC123",
            imeAction = ImeAction.Done,
            keyboardActions = KeyboardActions(
                onDone = { if (code.isNotBlank()) model.joinRoom(code) },
            ),
        )
        val canJoin = code.isNotBlank()
        Box(
            Modifier
                .heightIn(min = WpMetrics.MinTouch)
                .clickableNoRipple {
                    // Keep the typed code: a failed join must be retryable without retyping.
                    if (canJoin) model.joinRoom(code)
                },
            contentAlignment = Alignment.Center,
        ) {
            WpText("Join", WpType.Title, if (canJoin) Wp.Accent else Wp.Tertiary)
        }
    }
}

@Composable
private fun ScanRow(model: TandemModel) {
    var cameraDenied by remember { mutableStateOf(false) }
    val scan = rememberQrScanLauncher(
        onResult = { raw ->
            cameraDenied = false
            model.joinRoom(raw)
        },
        onDenied = { cameraDenied = true },
    )
    GroupRow(onClick = scan) {
        Icon(WpIcons.Qr, contentDescription = null, tint = Wp.Accent, modifier = Modifier.width(22.dp))
        Spacer(Modifier.width(12.dp))
        WpText("Scan a room QR code", WpType.Body, Wp.Accent)
    }
    if (cameraDenied) {
        GroupRow(onClick = null) {
            WpText(
                "Camera access is off. Allow it in Settings to scan codes.",
                WpType.Sub,
                Wp.Red,
            )
        }
    }
}

// -- Connecting -----------------------------------------------------------------------

@Composable
private fun ConnectingContent(model: TandemModel, room: RoomSession) {
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(14.dp))
        InsetGroup {
            GroupRow(onClick = null) {
                Spinner(size = 18.dp)
                Spacer(Modifier.width(12.dp))
                WpText("Connecting to room ${room.code.ifBlank { "…" }}", WpType.Body, Wp.Label)
            }
            GroupDivider()
            GroupRow(onClick = model::leaveRoom) {
                WpText("Cancel", WpType.Body, Wp.Red, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        }
        room.message?.takeIf { it.isNotBlank() }?.let {
            WpText(it, WpType.Sub, Wp.SecondaryLabel, Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = 8.dp))
        }
    }
}

// -- Live -----------------------------------------------------------------------------

@Composable
private fun LiveContent(model: TandemModel, state: UiState) {
    val room = state.room
    val isHost = room.role == RoomRole.HOST
    LazyRoomColumn(model, room, isHost, online = state.online)
}

@Composable
private fun LazyRoomColumn(model: TandemModel, room: RoomSession, isHost: Boolean, online: Boolean) {
    var showQr by remember(room.code) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        when {
            !online -> WpText(
                if (room.local) "This phone is offline. Guests cannot reach this Wi-Fi room until the network returns."
                else "You're offline. The room reconnects when the network returns.",
                WpType.Sub,
                Wp.Red,
                Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = 2.dp),
            )
            room.phase == RoomPhase.RECONNECTING -> WpText(
                room.message ?: "Reconnecting…",
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = 2.dp),
            )
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = rememberTabBarPadding().calculateBottomPadding())) {
            RoomCodeGroup(model, room, isHost, onShowQr = { showQr = true })
            Spacer(Modifier.height(18.dp))
            RosterGroup(model, room, isHost)
            if (isHost && room.requests.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                RequestTrayGroup(model, room)
            }
            if (!isHost) {
                Spacer(Modifier.height(18.dp))
                GuestRequestGroup(model, room)
            }
            Spacer(Modifier.height(18.dp))
            InsetGroup {
                GroupRow(onClick = model::leaveRoom) {
                    WpText(if (isHost) "End room" else "Leave room", WpType.Body, Wp.Red, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
            room.lastResult?.let { result ->
                if (!result.ok && result.message != null) {
                    WpText(
                        result.message,
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (showQr) QrDialog(link = joinLinkFor(room), code = room.code, onDismiss = { showQr = false })
}

@Composable
private fun RoomCodeGroup(
    model: TandemModel,
    room: RoomSession,
    isHost: Boolean,
    onShowQr: () -> Unit,
) {
    if (!isHost) {
        // A guest holds no invite: the code, the link and the QR are the host's to give out.
        val host = room.participants.firstOrNull { it.id == "host" }?.name.orEmpty()
        InsetGroup(header = "In the room") {
            GroupRow(onClick = null) {
                Column(Modifier.weight(1f)) {
                    WpText(
                        if (host.isNotBlank()) "You're watching with $host" else "You're in the room",
                        WpType.Body,
                        Wp.Label,
                    )
                    WpText(
                        if (room.local) "Connected over this Wi-Fi" else "Connected over the relay",
                        WpType.Micro,
                        Wp.SecondaryLabel,
                        Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        return
    }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val link = remember(room.code, room.local, room.hostAddress, room.port) {
        joinLinkFor(room)
    }
    InsetGroup(header = "Room code") {
        GroupRow(onClick = null) {
            Column(Modifier.weight(1f)) {
                WpText(
                    room.code.ifBlank { "—" },
                    WpType.RailTitle,
                    Wp.Label,
                    letterSpacing = 2.sp,
                )
                WpText(
                    if (room.local) "Same Wi-Fi only" else "Over the relay",
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 2.dp),
                )
            }
            IconBox(WpIcons.Copy, "Copy join code", copyFeedback = true) {
                clipboard.setText(AnnotatedString(room.code))
            }
            IconBox(WpIcons.Share, "Share join link") { shareText(context, link) }
        }
        GroupDivider()
        GroupRow(onClick = onShowQr) {
            Icon(WpIcons.Qr, contentDescription = null, tint = Wp.Accent, modifier = Modifier.width(22.dp))
            Spacer(Modifier.width(12.dp))
            WpText("Show QR code", WpType.Body, Wp.Accent, Modifier.weight(1f))
            Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.width(16.dp))
        }
        if (room.local && room.hostAddress != null) {
            GroupDivider()
            GroupRow(onClick = null) {
                Column(Modifier.weight(1f)) {
                    WpText("Same Wi-Fi address", WpType.Body, Wp.Label)
                    WpText(
                        "${room.hostAddress}:${room.port}",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(top = 1.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconBox(WpIcons.Copy, "Copy address", copyFeedback = true) {
                    clipboard.setText(AnnotatedString("${room.hostAddress}:${room.port} ${room.code}"))
                }
            }
        }
    }
}

/** 44dp tap area with a 20dp glyph; a copy action flips to a check for 1.5 s. */
@Composable
private fun IconBox(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    copyFeedback: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(done) {
        if (done) {
            delay(1500)
            done = false
        }
    }
    Box(
        Modifier
            .pressScale(pressed, minScale = 0.86f)
            .size(WpMetrics.MinTouch)
            .clickable(interactionSource = interaction, indication = null) {
                haptics.tap()
                onClick()
                if (copyFeedback) done = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(if (done) WpIcons.Check else icon, label = "copy-state") { current ->
            Icon(
                current,
                contentDescription = if (done) "Copied" else description,
                tint = Wp.Accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun RosterGroup(model: TandemModel, room: RoomSession, isHost: Boolean) {
    InsetGroup(header = "In the room · ${room.participants.size}") {
        room.participants.forEachIndexed { index, participant ->
            if (index > 0) GroupDivider()
            GroupRow(onClick = null) {
                Column(Modifier.weight(1f)) {
                    WpText(
                        participant.name.ifBlank { "Guest" },
                        WpType.Title,
                        Wp.Label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    WpText(
                        rosterStatus(participant, isHost),
                        WpType.Micro,
                        Wp.SecondaryLabel,
                        Modifier.padding(top = 2.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isHost && !participant.self && participant.id != "host") {
                    Spacer(Modifier.width(12.dp))
                    RemoveGuest { model.kick(participant.id) }
                }
            }
        }
    }
}

/** Role under the name, so a guest fills the row the same way "You · host" does. */
private fun rosterStatus(participant: Participant, isHost: Boolean): String = when {
    participant.self && isHost -> "You · host"
    participant.self -> "You"
    participant.id == "host" -> "Host"
    !participant.connected -> "Reconnecting…"
    else -> "Guest"
}

/**
 * Trailing remove. The word has to live in a Box: a min height on the Text itself
 * pins the glyphs to the top of the row, which is why Remove sat on the divider.
 */
@Composable
private fun RemoveGuest(onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Box(
        Modifier
            .heightIn(min = WpMetrics.MinRowHeight)
            .widthIn(min = WpMetrics.MinTouch)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                haptics.tap()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        WpText("Remove", WpType.Body, Wp.Red)
    }
}

@Composable
private fun RequestTrayGroup(model: TandemModel, room: RoomSession) {
    InsetGroup(header = "Requests") {
        room.requests.forEachIndexed { index, request ->
            if (index > 0) GroupDivider()
            GroupRow(onClick = null) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    WpText(requestLabel(request), WpType.Body, Wp.Label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 4.dp)) {
                        WpText(
                            "Allow",
                            WpType.SubMedium,
                            Wp.Accent,
                            Modifier
                                .heightIn(min = 40.dp)
                                .clickableNoRipple { model.resolve(request.id, true) },
                        )
                        Spacer(Modifier.width(24.dp))
                        WpText(
                            "Decline",
                            WpType.SubMedium,
                            Wp.Red,
                            Modifier
                                .heightIn(min = 40.dp)
                                .clickableNoRipple { model.resolve(request.id, false) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GuestRequestGroup(model: TandemModel, room: RoomSession) {
    val pending = room.pendingRequest
    val hasFilm = room.lastState?.let { it.title.isNotBlank() || it.infoHash.isNotBlank() } == true
    val playing = room.lastState?.playing == true
    // No footer when a request is pending: the spinner row already says what is being waited for.
    InsetGroup(header = "Requests") {
        if (pending != null) {
            GroupRow(onClick = null) {
                Spinner(size = 18.dp)
                Spacer(Modifier.width(12.dp))
                WpText(
                    when (pending) {
                        "pause" -> "Waiting to pause"
                        "play" -> "Waiting to play"
                        "movie" -> "Waiting for the host to look at your title"
                        else -> "Waiting for the host"
                    },
                    WpType.Body,
                    Wp.SecondaryLabel,
                )
            }
            return@InsetGroup
        }
        // One action, named for what it will do right now: play when paused, pause when playing.
        if (hasFilm) {
            val askPause = playing
            GroupRow(onClick = { model.request(if (askPause) "pause" else "play") }) {
                WpText(if (askPause) "Ask to pause" else "Ask to play", WpType.Body, Wp.Accent)
            }
            GroupDivider()
        }
        GroupRow(onClick = model::requestTitle) {
            WpText("Request a title", WpType.Body, Wp.Accent)
        }
        if (!hasFilm) {
            GroupRow(onClick = null) {
                WpText(
                    "The host has nothing playing yet. Pick a title and they can load it.",
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(vertical = 4.dp),
                )
            }
        }
    }
}

// -- Room sheet: the QR ----------------------------------------------------------------

@Composable
fun RoomSheet(model: TandemModel, state: UiState) {
    if (!state.roomSheet) return
    val room = state.room
    val context = LocalContext.current
    val link = remember(room.code, room.local, room.hostAddress, room.port) { joinLinkFor(room) }
    val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * 0.82f
    WpSheet(onDismiss = { model.showRoom(false) }, modal = !state.playback.visible) {
        if (room.phase == RoomPhase.IDLE) {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                WpText("Watch together", WpType.RailTitle, Wp.Label)
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Create room", onClick = model::hostRoom, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.navigationBarsPadding().height(12.dp))
            }
            return@WpSheet
        }
        if (room.phase == RoomPhase.CONNECTING) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spinner(size = 24.dp)
                Spacer(Modifier.height(12.dp))
                WpText("Opening room…", WpType.Body, Wp.SecondaryLabel)
            }
            return@WpSheet
        }
        if (room.phase == RoomPhase.ENDED || room.phase == RoomPhase.ERROR) {
            val retryable = room.phase == RoomPhase.ERROR && room.reason != "not-found" && room.reason != "full" && room.code.isNotBlank()
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                WpText(roomOutcomeTitle(room), WpType.RailTitle, Wp.Label, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                WpText(
                    roomOutcomeDetail(room),
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                if (retryable) {
                    PrimaryButton("Retry", onClick = model::retryJoin, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                }
                PrimaryButton(
                    "OK",
                    onClick = {
                        model.showRoom(false)
                        model.leaveRoom()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.navigationBarsPadding().height(12.dp))
            }
            return@WpSheet
        }
        var showQr by remember(room.code) { mutableStateOf(false) }
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxSheetHeight).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (room.role == RoomRole.HOST) {
                WpText("Room code", WpType.Sub, Wp.SecondaryLabel)
                WpText(room.code, WpType.RailTitle, Wp.Label, letterSpacing = 2.sp)
                WpText(
                    if (room.local) "Share the link with someone on this Wi-Fi." else "Share the code with someone to join.",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 6.dp, bottom = 16.dp),
                    textAlign = TextAlign.Center,
                )
                Row {
                    IconActionPill(text = "Share", icon = WpIcons.Share, onClick = { shareText(context, link) })
                    Spacer(Modifier.width(12.dp))
                    CopyLinkPill(link)
                }
                Spacer(Modifier.height(18.dp))
            } else {
                val host = room.participants.firstOrNull { it.id == "host" }?.name.orEmpty()
                WpText(
                    if (host.isNotBlank()) "You're watching with $host" else "You're in the room",
                    WpType.Title,
                    Wp.Label,
                    Modifier.padding(top = 4.dp, bottom = 16.dp),
                    textAlign = TextAlign.Center,
                )
            }
            if (room.role == RoomRole.HOST && room.requests.isNotEmpty()) {
                RequestTrayGroup(model, room)
                Spacer(Modifier.height(18.dp))
            }
            if (room.role == RoomRole.GUEST) {
                GuestRequestGroup(model, room)
                Spacer(Modifier.height(18.dp))
            }
            RosterGroup(model, room, room.role == RoomRole.HOST)
            if (room.role == RoomRole.HOST) {
                Spacer(Modifier.height(14.dp))
                InsetGroup {
                    GroupRow(onClick = { showQr = true }) {
                        WpText("Show QR code", WpType.Body, Wp.Accent, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            InsetGroup {
                GroupRow(onClick = model::leaveRoom) {
                    WpText(if (room.role == RoomRole.HOST) "End room" else "Leave room", WpType.Body, Wp.Red, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(20.dp))
        }
        if (showQr && room.role == RoomRole.HOST) QrDialog(link = link, code = room.code, onDismiss = { showQr = false }, immersive = state.playback.visible)
    }
}

// -- helpers --------------------------------------------------------------------------

/** Copy-link pill that turns into a tick for a moment after it fires. */
@Composable
private fun CopyLinkPill(link: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    IconActionPill(
        text = if (copied) "Copied" else "Copy link",
        icon = if (copied) WpIcons.Check else WpIcons.Copy,
        onClick = {
            clipboard.setText(AnnotatedString(link))
            copied = true
        },
    )
}

internal fun joinLinkFor(room: RoomSession): String =
    JoinLinks.encode(
        if (room.local && !room.hostAddress.isNullOrEmpty()) {
            JoinTarget(code = room.code, host = room.hostAddress, port = room.port)
        } else {
            JoinTarget(code = room.code)
        },
    )

/** A failed join names what actually happened; "Connection interrupted" is the last resort. */
private fun roomOutcomeTitle(room: RoomSession): String {
    val message = room.message.orEmpty().lowercase()
    val removed = message.contains("removed") || message.contains("kicked")
    if (room.phase == RoomPhase.ENDED) return if (removed) "You were removed" else "The room ended"
    return when {
        room.reason == "not-found" || message.contains("isn't active") || message.contains("not open") || message.contains("not found") -> "Room isn't active"
        removed -> "You were removed"
        room.reason == "full" || message.contains("full") -> "Room is full"
        room.reason == "host-away" || message.contains("reconnecting") -> "The host is reconnecting"
        message.contains("same wi-fi") || message.contains("could not stay connected") -> "Can't reach the host"
        message.contains("sync server") || message.contains("relay") -> "Can't reach the relay"
        else -> "Connection interrupted"
    }
}

/** Plain-language follow-up under the outcome title; raw protocol text only as a last resort. */
private fun roomOutcomeDetail(room: RoomSession): String {
    val message = room.message.orEmpty().lowercase()
    val removed = message.contains("removed") || message.contains("kicked")
    val code = room.code.ifBlank { "that room" }
    if (room.phase == RoomPhase.ENDED) {
        return if (removed) {
            "The host removed you, so you can't rejoin this room."
        } else {
            "The host ended the screening."
        }
    }
    return when {
        room.reason == "not-found" || message.contains("isn't active") || message.contains("not open") || message.contains("not found") ->
            "Room $code isn't active right now. Ask the host for a new link."
        removed -> "The host removed you from this room."
        room.reason == "full" || message.contains("full") -> "The room already has eight guests. Ask the host to make room."
        room.reason == "host-away" || message.contains("reconnecting") -> "The host is reconnecting. Try again in a moment."
        message.contains("same wi-fi") || message.contains("could not stay connected") ->
            "Make sure you're on the host's Wi-Fi and the room is still open."
        message.contains("sync server") || message.contains("relay") -> "Check your connection and try again."
        room.message.isNullOrBlank() -> "Check your connection and try again."
        else -> room.message ?: "Check your connection and try again."
    }
}

internal fun requestLabel(request: GuestRequest): String {
    val who = request.name.takeIf { it.isNotBlank() }?.let { "$it " } ?: "A guest "
    return when (request.kind) {
        "movie" -> "${who}wants to play “${request.payload?.title ?: "a title"}”"
        "pause" -> "${who}wants to pause"
        "play" -> "${who}wants to play"
        else -> "${who}sent a request"
    }
}

/** Name on the host banner. Blank stays "Guest" so the line never opens with a hole. */
internal fun requestWho(request: GuestRequest): String =
    request.name.trim().ifEmpty { "Guest" }

/** The ask, without the name, so the banner can show who and what on two lines. */
internal fun requestAsk(request: GuestRequest): String = when (request.kind) {
    "movie" -> "Wants to play “${request.payload?.title?.takeIf { it.isNotBlank() } ?: "a title"}”"
    "pause" -> "Wants to pause"
    "play" -> "Wants to play"
    else -> "Sent a request"
}

/** What Accept will actually do, named on the button. */
internal fun requestAcceptLabel(request: GuestRequest): String = when (request.kind) {
    "pause" -> "Pause"
    "play", "movie" -> "Play"
    else -> "Accept"
}

private fun shareText(context: android.content.Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Share room")) }
}
