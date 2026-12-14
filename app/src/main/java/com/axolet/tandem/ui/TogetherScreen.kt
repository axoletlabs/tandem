package com.axolet.tandem.ui

import android.content.Intent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.axolet.tandem.sync.GuestRequest
import com.axolet.tandem.sync.JoinLinks
import com.axolet.tandem.sync.JoinTarget
import com.axolet.tandem.sync.Participant
import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole
import com.axolet.tandem.sync.RoomSession
import kotlinx.coroutines.delay

private val RoomColumnWidth = 560.dp
private val RoomSectionSpacing = 24.dp

private enum class RoomPanel { INVITE, END_ROOM }

@Composable
fun TogetherScreen(model: TandemModel, state: UiState) {
    val room = state.room
    val canManageRoom = room.role == RoomRole.HOST &&
        (room.phase == RoomPhase.LIVE || room.phase == RoomPhase.RECONNECTING)
    var panel by rememberSaveable(room.code, canManageRoom) { mutableStateOf<RoomPanel?>(null) }
    val layout = LocalTandemLayout.current
    val tv = layout.tv
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .then(
                if (tv) Modifier.padding(
                    start = (layout.contentGutter - WpMetrics.ScreenMargin).coerceAtLeast(0.dp),
                    end = (layout.screenGutter - WpMetrics.ScreenMargin).coerceAtLeast(0.dp),
                    top = layout.overscanVertical,
                ) else Modifier,
            )
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val split = maxWidth >= 740.dp &&
            (room.role != RoomRole.GUEST || room.phase == RoomPhase.ENDED || room.phase == RoomPhase.ERROR) &&
            room.phase != RoomPhase.CONNECTING
        val short = layout.short
        val contentWidth = if (split) 1000.dp else RoomColumnWidth
        Column(Modifier.widthIn(max = contentWidth).fillMaxWidth()) {
            LargeTitle("Together", Modifier.padding(top = if (short || tv) 4.dp else 12.dp, bottom = if (short) 8.dp else 16.dp))
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(bottom = if (tv) 40.dp else rememberTabBarPadding().calculateBottomPadding()),
            ) {
                when (room.phase) {
                    RoomPhase.IDLE, RoomPhase.ENDED, RoomPhase.ERROR -> IdleContent(model, state, split)
                    RoomPhase.CONNECTING -> ConnectingContent(room, onCancel = model::leaveRoom)
                    RoomPhase.LIVE, RoomPhase.RECONNECTING -> RoomContent(
                        model,
                        state,
                        onShowQr = { panel = RoomPanel.INVITE },
                        onEndRoom = { panel = RoomPanel.END_ROOM },
                        onLeaveRoom = model::leaveRoom,
                        split = split,
                    )
                }
            }
        }
    }
    val openPanel = panel
    if (canManageRoom && openPanel != null) {
        val dismiss = { panel = null }
        WpSheet(onDismiss = dismiss) { sheet ->
            when (openPanel) {
                RoomPanel.INVITE -> {
                    SheetTitleRow("Scan to join", onDismiss = sheet::close)
                    RoomSheetBody { RoomInviteContent(room) }
                }
                RoomPanel.END_ROOM -> RoomSheetBody {
                    EndRoomConfirmation(
                        onCancel = sheet::close,
                        onEndRoom = { sheet.closeThen(model::leaveRoom) },
                    )
                }
            }
        }
    }
    if (state.profilePrompt) {
        // A TV has no easy keyboard: start from the account name. Phones keep an empty field.
        ProfileOnboarding(model, defaultName = if (tv) state.account?.displayName.orEmpty() else "")
    }
}

/**
 * The name step, opened the first time Together is used and whenever a room is started without
 * one. It covers the Together feature only, and it can be closed: rooms need the name, but the
 * tab and the rest of the app do not. Saving continues into the room that asked for it.
 */
@Composable
private fun ProfileOnboarding(model: TandemModel, defaultName: String = "") {
    var step by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(defaultName.take(24)) }
    val canContinue = name.isNotBlank()
    WpSheet(onDismiss = model::dismissProfilePrompt) { sheet ->
        SheetScrollBody(Modifier.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                IconButtonPlain(
                    icon = WpIcons.Xmark,
                    contentDescription = "Close",
                    tint = Wp.SecondaryLabel,
                    onClick = sheet::close,
                    size = 40.dp,
                    glyph = 17.dp,
                    tooltip = "Close",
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
                                .tvFocus(shape = WpGroupShape, includeChildren = true, focusedBackground = Wp.Raised)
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
                    QuietSheetAction("Not now", sheet::close)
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
                        onClick = { sheet.close { model.saveProfileName(name) } },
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
            .tvFocus(shape = WpButtonShape, scale = 1.03f, focusedBackground = Wp.Raised)
            .clip(WpButtonShape)
            .clickableNoRipple {
                haptics.tap()
                onClick()
            }
            .padding(horizontal = 16.dp),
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
            .tvFocus(shape = WpButtonShape, scale = 1.06f, focusedBackground = Wp.PressedRaised)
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

@Composable
private fun IdleContent(model: TandemModel, state: UiState, split: Boolean) {
    val joinFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val layout = LocalTandemLayout.current
    val tv = layout.tv
    val bridge = LocalTvFocusBridge.current
    var enterCode by rememberSaveable { mutableStateOf(false) }
    var keypad by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(enterCode) {
        if (enterCode) {
            joinFocus.requestFocus()
            keyboard?.show()
            enterCode = false
        }
    }
    val profile: @Composable () -> Unit = {
        if (!state.settings.namePrompted || state.settings.name.isBlank()) {
            InsetGroup {
                GroupRow(onClick = model::openProfilePrompt) {
                    RoomRowIcon(WpIcons.Person, tint = Wp.SecondaryLabel)
                    WpText("Set your room name", WpType.Body, modifier = Modifier.weight(1f))
                    RoomChevron()
                }
            }
        }
    }
    RoomColumns(split, primary = {
        InsetGroup {
            GroupRow(
                onClick = {
                    if (!tv) focusManager.clearFocus()
                    model.hostRoom()
                },
                modifier = Modifier
                    .tvLeftToRail()
                    .then(if (bridge != null) Modifier.focusRequester(bridge.contentFocus) else Modifier)
                    .testTag("tv-host-row"),
            ) {
                Box(
                    Modifier.size(36.dp).clip(WpButtonShape).background(Wp.Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(WpIcons.Plus, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                    WpText("Host a room", WpType.Title)
                    WpText(
                        if (state.settings.localRooms) "Invite people on this Wi-Fi" else "Invite people from anywhere",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                    )
                }
                Spacer(Modifier.width(8.dp))
                RoomChevron()
            }
        }
        if (split) {
            profile()
        }
    }, secondary = {
        InsetGroup(header = "Join a room", footer = state.room.message?.takeIf { it.isNotBlank() }) {
            if (tv) {
                // No camera on a TV: the code is typed on a keypad or the on-screen keyboard.
                GroupRow(
                    onClick = { keypad = true },
                    modifier = Modifier.tvLeftToRail(enabled = !split).testTag("tv-join-row"),
                ) {
                    RoomRowIcon(WpIcons.Link, tint = Wp.SecondaryLabel)
                    Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        WpText(
                            state.joinDraft.ifBlank { "Enter room code" },
                            WpType.Body,
                            if (state.joinDraft.isBlank()) Wp.SecondaryLabel else Wp.Label,
                        )
                        WpText("Six characters, with the keypad or the on-screen keyboard", WpType.Micro, Wp.SecondaryLabel)
                    }
                    RoomChevron()
                }
            } else {
                JoinRow(model, state.joinDraft, joinFocus)
                GroupDivider(indent = 48.dp)
                ScanRow(model, onEnterCode = { enterCode = true })
            }
        }
        if (!split) {
            profile()
        }
    })
    if (keypad) {
        TvCodeEntrySheet(
            initial = state.joinDraft,
            onJoin = { raw ->
                keypad = false
                model.updateJoinDraft(raw)
                model.joinRoom(raw)
            },
            onDismiss = { keypad = false },
        )
    }
}

@Composable
private fun RoomColumns(
    split: Boolean,
    primary: @Composable () -> Unit,
    secondary: @Composable () -> Unit,
) {
    if (split) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RoomSectionSpacing)) { primary() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RoomSectionSpacing)) { secondary() }
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RoomSectionSpacing)) {
            primary()
            secondary()
        }
    }
}

@Composable
private fun JoinRow(model: TandemModel, code: String, focusRequester: FocusRequester) {
    val focusManager = LocalFocusManager.current
    val tv = LocalTandemLayout.current.tv
    val canJoin = code.isNotBlank()
    val join = {
        if (!tv) focusManager.clearFocus()
        model.joinRoom(code)
    }
    GroupRow {
        RoomRowIcon(WpIcons.Link, tint = Wp.SecondaryLabel)
        PlainTextField(
            value = code,
            onValueChange = model::updateJoinDraft,
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .semantics { contentDescription = "Room code or invite link" },
            placeholder = "Code or invite link",
            imeAction = ImeAction.Go,
            keyboardActions = KeyboardActions(onGo = { if (canJoin) join() }),
        )
        Spacer(Modifier.width(8.dp))
        RoomTextAction("Join", onClick = join, enabled = canJoin)
    }
}

@Composable
private fun ScanRow(model: TandemModel, onEnterCode: () -> Unit) {
    var cameraDenied by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val tv = LocalTandemLayout.current.tv
    val scan = rememberQrScanLauncher(
        onResult = model::joinRoom,
        onDenied = { cameraDenied = true },
        onEnterCode = onEnterCode,
    )
    GroupRow(onClick = {
        if (!tv) focusManager.clearFocus()
        cameraDenied = false
        scan()
    }) {
        RoomRowIcon(WpIcons.Qr)
        WpText("Scan QR code", WpType.Body, Wp.Accent, Modifier.weight(1f))
        RoomChevron()
    }
    if (cameraDenied) {
        GroupDivider(indent = 48.dp)
        GroupRow {
            WpText(
                "Allow camera access in Android Settings to scan a code.",
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier.padding(start = 32.dp, top = 8.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun ConnectingContent(room: RoomSession, onCancel: () -> Unit) {
    val bridge = LocalTvFocusBridge.current
    InsetGroup(footer = room.message?.takeIf { it.isNotBlank() }) {
        GroupRow {
            Spinner(size = 20.dp)
            Spacer(Modifier.width(12.dp))
            WpText(
                if (room.code.isBlank()) "Opening room…" else "Connecting to ${room.code}…",
                WpType.Body,
                Wp.Label,
                Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.width(8.dp))
            RoomTextAction(
                "Cancel",
                onCancel,
                modifier = Modifier
                    .tvLeftToRail()
                    .then(if (bridge != null) Modifier.focusRequester(bridge.contentFocus) else Modifier),
            )
        }
    }
}

@Composable
private fun RoomContent(
    model: TandemModel,
    state: UiState,
    onShowQr: () -> Unit,
    onEndRoom: () -> Unit,
    onLeaveRoom: () -> Unit,
    split: Boolean = false,
) {
    val room = state.room
    val isHost = room.role == RoomRole.HOST
    RoomColumns(split && isHost, primary = {
        val connectionNote = when {
            !state.online && room.local -> "The Wi-Fi connection is down."
            !state.online -> "You’re offline. The room will reconnect when you’re back online."
            room.phase == RoomPhase.RECONNECTING -> room.message ?: "Reconnecting…"
            else -> null
        }
        if (connectionNote != null) {
            WpText(
                connectionNote,
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier.padding(horizontal = WpMetrics.GroupTextInset).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (isHost) {
            RoomCodeGroup(room, onShowQr)
        }
    }, secondary = {
        RosterGroup(model, room, isHost)
        if (isHost && room.requests.isNotEmpty()) RequestTrayGroup(model, room)
        if (!isHost) GuestRequestGroup(model, room)
        if (room.lastResult?.ok == false) {
            room.lastResult.message?.let {
                WpText(it, WpType.Sub, Wp.SecondaryLabel, Modifier.padding(horizontal = WpMetrics.GroupTextInset))
            }
        }
        InsetGroup {
            GroupRow(onClick = if (isHost) onEndRoom else onLeaveRoom) {
                WpText(if (isHost) "End room" else "Leave room", WpType.Body, Wp.Red)
            }
        }
    })
}

@Composable
private fun RoomCodeGroup(room: RoomSession, onShowQr: () -> Unit) {
    val context = LocalContext.current
    val tv = LocalTandemLayout.current.tv
    val bridge = LocalTvFocusBridge.current
    val link = remember(room.code, room.local, room.hostAddress, room.port) { joinLinkFor(room) }
    InsetGroup {
        GroupRow {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    WpText(
                        if (room.local) "Wi-Fi room code" else "Room code",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.weight(1f),
                    )
                    if (room.code.isNotBlank()) {
                        CopyRoomAction(
                            label = if (room.local) "Copy invite" else "Copy code",
                            value = if (room.local) link else room.code,
                            modifier = Modifier
                                .tvLeftToRail()
                                .then(if (tv && bridge != null) Modifier.focusRequester(bridge.contentFocus) else Modifier),
                        )
                    }
                }
                RoomCode(room.code)
                if (tv && room.code.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        QrCodeImage(text = link, size = 148.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            WpText(
                                "Scan with Tandem on a phone",
                                WpType.SubMedium,
                                Wp.Label,
                            )
                            WpText(
                                link,
                                WpType.Micro,
                                Wp.SecondaryLabel,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        if (!tv) {
            GroupDivider()
            GroupRow(onClick = { shareText(context, link) }) {
                RoomRowIcon(WpIcons.Share)
                WpText("Share invite", WpType.Body, Wp.Accent)
            }
            GroupDivider(indent = 48.dp)
            GroupRow(onClick = onShowQr) {
                RoomRowIcon(WpIcons.Qr)
                WpText("Show QR code", WpType.Body, Wp.Accent, Modifier.weight(1f))
                RoomChevron()
            }
        }
        if (room.local && room.hostAddress != null) {
            GroupDivider()
            GroupRow {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    WpText("Wi-Fi address", WpType.Body)
                    WpText("${room.hostAddress}:${room.port}", WpType.Sub, Wp.SecondaryLabel)
                }
                CopyRoomAction(label = "Copy address", value = "${room.hostAddress}:${room.port} ${room.code}")
            }
        }
    }
}

@Composable
private fun EndRoomConfirmation(onCancel: () -> Unit, onEndRoom: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            WpText(
                "End this room?",
                WpType.RailTitle,
                modifier = Modifier.semantics { heading() },
                textAlign = TextAlign.Center,
            )
            WpText(
                "This closes the room for everyone.",
                WpType.Sub,
                Wp.SecondaryLabel,
                textAlign = TextAlign.Center,
            )
        }
        InsetGroup {
            GroupRow(onClick = onEndRoom, modifier = Modifier.semantics { role = Role.Button }) {
                WpText("End room", WpType.Title, Wp.Red, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        }
        InsetGroup {
            GroupRow(onClick = onCancel, modifier = Modifier.semantics { role = Role.Button }) {
                WpText("Cancel", WpType.Title, Wp.Accent, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun RoomCode(code: String) {
    WpText(
        code.ifBlank { "—" },
        style = WpType.LargeTitle.copy(fontSize = 32.sp, lineHeight = 40.sp, fontFeatureSettings = "tnum"),
        letterSpacing = 2.sp,
    )
}

@Composable
internal fun RoomRowIcon(icon: ImageVector, tint: Color = Wp.Accent) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(12.dp))
}

@Composable
private fun RoomChevron() {
    Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(16.dp))
}

@Composable
private fun RoomTextAction(
    label: String,
    onClick: () -> Unit,
    tint: Color = Wp.Accent,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val haptics = rememberHaptics()
    val tv = LocalTandemLayout.current.tv
    val shape = RoundedCornerShape(8.dp)
    val highlight = when {
        enabled && pressed -> Wp.Label.copy(alpha = 0.10f)
        enabled && hovered -> Wp.Label.copy(alpha = 0.06f)
        else -> Color.Transparent
    }
    Box(
        modifier
            .heightIn(min = if (tv) 48.dp else WpMetrics.MinTouch)
            .widthIn(min = if (tv) 72.dp else WpMetrics.MinTouch)
            .tvFocus(enabled = enabled, shape = shape, scale = 1.05f, focusedBackground = Wp.Label.copy(alpha = 0.10f))
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button) {
                haptics.tap()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        // Keep the visual feedback inside the larger touch target.
        WpText(
            label,
            WpType.SubMedium,
            if (enabled) tint else Wp.SecondaryLabel.copy(alpha = 0.5f),
            Modifier
                .background(if (tv) Color.Transparent else highlight, shape)
                .then(if (!tv && enabled && focused) Modifier.border(1.dp, Wp.Accent, shape) else Modifier)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun CopyRoomAction(label: String, value: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var copied by remember(value) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Box(Modifier.padding(start = 12.dp)) {
        RoomTextAction(
            label = if (copied) "Copied" else label,
            onClick = { copied = copyRoomInvite(context, "Room invite", value) },
            modifier = modifier,
        )
    }
}

@Composable
private fun RosterGroup(model: TandemModel, room: RoomSession, isHost: Boolean) {
    val count = room.participants.size
    InsetGroup(
        header = "People ($count)",
        footer = if (isHost) null else if (room.local) "Wi-Fi room" else "Online room",
    ) {
        room.participants.forEachIndexed { index, participant ->
            key(participant.id) {
                if (index > 0) GroupDivider(indent = 60.dp)
                GroupRow {
                    Box(
                        Modifier.size(32.dp).background(Wp.PressedRaised, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(WpIcons.Person, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        WpText(
                            participant.name.ifBlank { "Guest" },
                            WpType.Title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        WpText(rosterStatus(participant, isHost), WpType.Micro, Wp.SecondaryLabel)
                    }
                    if (isHost && !participant.self && participant.id != "host") {
                        Spacer(Modifier.width(12.dp))
                        RoomTextAction("Remove", onClick = { model.kick(participant.id) }, tint = Wp.Red)
                    }
                }
            }
        }
    }
}

private fun rosterStatus(participant: Participant, isHost: Boolean): String = when {
    participant.self && isHost -> "You (host)"
    participant.self -> "You"
    !participant.connected -> "Reconnecting…"
    participant.id == "host" -> "Host"
    else -> "Guest"
}

@Composable
private fun RequestTrayGroup(model: TandemModel, room: RoomSession) {
    InsetGroup(header = "Requests") {
        room.requests.forEachIndexed { index, request ->
            key(request.id) {
                if (index > 0) GroupDivider()
                GroupRow {
                    Column(Modifier.weight(1f).padding(top = 12.dp, bottom = 4.dp)) {
                        WpText(requestLabel(request), WpType.Body, Wp.Label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            RoomTextAction("Allow", onClick = { model.resolve(request.id, true) })
                            RoomTextAction("Decline", onClick = { model.resolve(request.id, false) }, tint = Wp.Red)
                        }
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
        val bridge = LocalTvFocusBridge.current
        // One action, named for what it will do right now: play when paused, pause when playing.
        if (hasFilm) {
            val askPause = playing
            GroupRow(
                onClick = { model.request(if (askPause) "pause" else "play") },
                modifier = Modifier
                    .tvLeftToRail()
                    .then(if (bridge != null) Modifier.focusRequester(bridge.contentFocus) else Modifier),
            ) {
                WpText(if (askPause) "Ask to pause" else "Ask to play", WpType.Body, Wp.Accent)
            }
            GroupDivider()
        }
        GroupRow(
            onClick = model::requestTitle,
            modifier = Modifier
                .tvLeftToRail()
                .then(if (!hasFilm && bridge != null) Modifier.focusRequester(bridge.contentFocus) else Modifier),
        ) {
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

@Composable
fun RoomSheet(model: TandemModel, state: UiState) {
    if (!state.roomSheet) return
    val room = state.room
    val active = room.phase == RoomPhase.LIVE || room.phase == RoomPhase.RECONNECTING
    val finished = room.phase == RoomPhase.ENDED || room.phase == RoomPhase.ERROR
    val canManageRoom = active && room.role == RoomRole.HOST
    var panel by rememberSaveable(room.code, canManageRoom) { mutableStateOf<RoomPanel?>(null) }
    val openPanel = panel.takeIf { canManageRoom }
    val controlsScroll = rememberScrollState()
    val closePanel = { panel = null }
    val dismiss = { model.showRoom(false) }
    val showQr = openPanel == RoomPanel.INVITE
    val confirming = openPanel == RoomPanel.END_ROOM
    WpSheet(
        onDismiss = dismiss,
        modal = !state.playback.visible,
        onBackToParent = if (showQr || confirming) closePanel else null,
    ) { sheet ->
        if (confirming) {
            RoomSheetBody {
                EndRoomConfirmation(
                    onCancel = closePanel,
                    onEndRoom = { sheet.close(model::leaveRoom) },
                )
            }
            return@WpSheet
        }
        val leaveRoom = { sheet.close(model::leaveRoom) }
        SheetTitleRow(
            title = if (showQr) "Scan to join" else "Watch together",
            onDismiss = if (finished) leaveRoom else sheet::close,
            onBack = if (showQr) closePanel else null,
        )
        if (showQr) {
            RoomSheetBody { RoomInviteContent(room) }
        } else {
            RoomSheetBody(scroll = controlsScroll) {
                when {
                    active -> RoomContent(
                        model,
                        state,
                        onShowQr = { panel = RoomPanel.INVITE },
                        onEndRoom = { panel = RoomPanel.END_ROOM },
                        onLeaveRoom = leaveRoom,
                    )
                    room.phase == RoomPhase.CONNECTING -> ConnectingContent(room, onCancel = leaveRoom)
                    finished -> RoomOutcome(model, room)
                    else -> Column(Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin)) {
                        PrimaryButton("Host a room", onClick = model::hostRoom, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** Holds the title in place while the sheet content scrolls on short screens. */
@Composable
private fun ColumnScope.RoomSheetBody(
    scroll: ScrollState = rememberScrollState(),
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxWidth().weight(1f, fill = false), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = RoomColumnWidth)
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(top = 8.dp, bottom = RoomSectionSpacing),
        ) { content() }
    }
}

@Composable
private fun RoomOutcome(model: TandemModel, room: RoomSession) {
    val retryable = room.phase == RoomPhase.ERROR && room.reason != "not-found" &&
        room.reason != "full" && room.code.isNotBlank()
    Column(Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin)) {
        WpText(roomOutcomeTitle(room), WpType.RailTitle, Wp.Label)
        Spacer(Modifier.height(8.dp))
        WpText(roomOutcomeDetail(room), WpType.Sub, Wp.SecondaryLabel)
        if (retryable) {
            Spacer(Modifier.height(20.dp))
            PrimaryButton("Retry", onClick = model::retryJoin, modifier = Modifier.fillMaxWidth())
        }
    }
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
