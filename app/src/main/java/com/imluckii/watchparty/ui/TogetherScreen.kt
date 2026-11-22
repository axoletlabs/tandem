package com.imluckii.watchparty.ui

import android.content.Intent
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
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.imluckii.watchparty.sync.JoinLinks
import com.imluckii.watchparty.sync.JoinTarget
import com.imluckii.watchparty.sync.GuestRequest
import com.imluckii.watchparty.sync.RoomPhase
import com.imluckii.watchparty.sync.RoomRole
import com.imluckii.watchparty.sync.RoomSession

@Composable
fun TogetherScreen(model: WatchPartyModel, state: UiState) {
    val room = state.room
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding(),
    ) {
        LargeTitle("Together", Modifier.padding(top = 8.dp, bottom = 14.dp))
        when (room.phase) {
            RoomPhase.IDLE, RoomPhase.ENDED, RoomPhase.ERROR -> IdleContent(model, room)
            RoomPhase.CONNECTING -> ConnectingContent(model, room)
            RoomPhase.LIVE, RoomPhase.RECONNECTING -> LiveContent(model, state)
        }
    }
}

// -- Idle: host or join ---------------------------------------------------------------

@Composable
private fun IdleContent(model: WatchPartyModel, room: RoomSession) {
    Column(Modifier.fillMaxSize()) {
        WpText(
            "Watch together over the internet, or on the same Wi-Fi with no relay in between.",
            WpType.Sub,
            Wp.SecondaryLabel,
            Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = 4.dp),
        )
        Spacer(Modifier.height(14.dp))
        InsetGroup(header = "Rooms", footer = room.message?.takeIf { it.isNotBlank() }) {
            GroupRow(onClick = model::hostRoom) {
                Icon(WpIcons.Plus, contentDescription = null, tint = Wp.Accent, modifier = Modifier.width(22.dp))
                Spacer(Modifier.width(12.dp))
                WpText("Host a room", WpType.Body, Wp.Accent)
            }
            GroupDivider()
            JoinRow(model)
            GroupDivider()
            ScanRow(model)
        }
        Spacer(Modifier.height(18.dp))
        WpText(
            "The host controls what plays. Guests can ask to play, pause, or request a title from search.",
            WpType.Sub,
            Wp.SecondaryLabel,
            Modifier.padding(horizontal = WpMetrics.ScreenMargin),
        )
    }
}

@Composable
private fun JoinRow(model: WatchPartyModel) {
    var code by remember { mutableStateOf("") }
    GroupRow(onClick = null) {
        PlainTextField(
            value = code,
            onValueChange = { code = it.uppercase() },
            modifier = Modifier.weight(1f),
            placeholder = "Code or link, e.g. ABC123",
            imeAction = ImeAction.Done,
        )
        val canJoin = code.isNotBlank()
        Box(
            Modifier
                .heightIn(min = WpMetrics.MinTouch)
                .clickableNoRipple {
                    if (canJoin) {
                        model.joinRoom(code)
                        code = ""
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            WpText("Join", WpType.Title, if (canJoin) Wp.Accent else Wp.Tertiary)
        }
    }
}

@Composable
private fun ScanRow(model: WatchPartyModel) {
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
private fun ConnectingContent(model: WatchPartyModel, room: RoomSession) {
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
private fun LiveContent(model: WatchPartyModel, state: UiState) {
    val room = state.room
    val isHost = room.role == RoomRole.HOST
    LazyRoomColumn(model, room, isHost)
}

@Composable
private fun LazyRoomColumn(model: WatchPartyModel, room: RoomSession, isHost: Boolean) {
    Column(Modifier.fillMaxSize()) {
        if (room.phase == RoomPhase.RECONNECTING) {
            WpText(
                "Reconnecting…",
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = 2.dp),
            )
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = rememberTabBarPadding().calculateBottomPadding())) {
            RoomCodeGroup(model, room, isHost)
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
                    WpText("Leave room", WpType.Body, Wp.Red, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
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
}

@Composable
private fun RoomCodeGroup(model: WatchPartyModel, room: RoomSession, isHost: Boolean) {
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
                    if (room.local) "On your network" else "Over the relay",
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 2.dp),
                )
            }
            IconBox(WpIcons.Copy, "Copy join code") { clipboard.setText(AnnotatedString(room.code)) }
            IconBox(WpIcons.Share, "Share join link") { shareText(context, link) }
        }
        if (isHost) {
            GroupDivider()
            GroupRow(onClick = { model.showRoom(true) }) {
                Icon(WpIcons.Qr, contentDescription = null, tint = Wp.Accent, modifier = Modifier.width(22.dp))
                Spacer(Modifier.width(12.dp))
                WpText("Show QR code", WpType.Body, Wp.Accent, Modifier.weight(1f))
                Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.width(16.dp))
            }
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
                IconBox(WpIcons.Copy, "Copy address") {
                    clipboard.setText(AnnotatedString("${room.hostAddress}:${room.port} ${room.code}"))
                }
            }
        }
    }
}

/** 44dp tap area with a 20dp glyph. */
@Composable
private fun IconBox(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(WpMetrics.MinTouch)
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = Wp.Accent, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun RosterGroup(model: WatchPartyModel, room: RoomSession, isHost: Boolean) {
    InsetGroup(header = "In the room · ${room.participants.size}") {
        room.participants.forEachIndexed { index, participant ->
            if (index > 0) GroupDivider()
            GroupRow(onClick = null) {
                Column(Modifier.weight(1f)) {
                    WpText(participant.name.ifBlank { "Guest" }, WpType.Body, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val status = when {
                        participant.self && isHost -> "You · host"
                        participant.self -> "You"
                        participant.id == "host" -> "Host"
                        !participant.connected -> "Reconnecting…"
                        else -> null
                    }
                    if (status != null) {
                        WpText(status, WpType.Micro, Wp.SecondaryLabel, Modifier.padding(top = 1.dp))
                    }
                }
                if (isHost && !participant.self && participant.id != "host") {
                    WpText(
                        "Remove",
                        WpType.SubMedium,
                        Wp.Red,
                        Modifier
                            .heightIn(min = WpMetrics.MinTouch)
                            .clickableNoRipple { model.kick(participant.id) },
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
private fun RequestTrayGroup(model: WatchPartyModel, room: RoomSession) {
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
private fun GuestRequestGroup(model: WatchPartyModel, room: RoomSession) {
    InsetGroup(header = "Requests", footer = room.message?.takeIf { it.isNotBlank() }) {
        GroupRow(onClick = { model.request("play") }) {
            WpText("Ask to play", WpType.Body, Wp.Accent)
        }
        GroupDivider()
        GroupRow(onClick = { model.request("pause") }) {
            WpText("Ask to pause", WpType.Body, Wp.Accent)
        }
    }
}

// -- Room sheet: the QR ----------------------------------------------------------------

@Composable
fun RoomSheet(model: WatchPartyModel, state: UiState) {
    if (!state.roomSheet) return
    val room = state.room
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val link = remember(room.code, room.local, room.hostAddress, room.port) { joinLinkFor(room) }
    val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * 0.82f
    WpSheet(onDismiss = { model.showRoom(false) }) {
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
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                WpText(if (room.phase == RoomPhase.ENDED) "Room ended" else "Connection interrupted", WpType.RailTitle, Wp.Label)
                Spacer(Modifier.height(12.dp))
                WpText(room.message ?: "The host ended the room.", WpType.Sub, Wp.SecondaryLabel, textAlign = TextAlign.Center)
                Spacer(Modifier.height(20.dp))
                PrimaryButton("Close room", onClick = model::leaveRoom, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.navigationBarsPadding().height(12.dp))
            }
            return@WpSheet
        }
        var showQr by remember(room.code) { mutableStateOf(room.participants.size <= 1) }
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxSheetHeight).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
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
                IconActionPill(text = "Copy link", icon = WpIcons.Copy, onClick = { clipboard.setText(AnnotatedString(link)) })
            }
            Spacer(Modifier.height(18.dp))
            if (room.role == RoomRole.HOST && room.requests.isNotEmpty()) {
                RequestTrayGroup(model, room)
                Spacer(Modifier.height(18.dp))
            }
            if (room.role == RoomRole.GUEST) {
                GuestRequestGroup(model, room)
                Spacer(Modifier.height(18.dp))
            }
            RosterGroup(model, room, room.role == RoomRole.HOST)
            Spacer(Modifier.height(14.dp))
            GroupRow(onClick = { showQr = !showQr }) {
                WpText(if (showQr) "Hide QR code" else "Show QR code", WpType.Body, Wp.Accent, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
            if (showQr) {
                QrCodeImage(text = link, size = 220.dp)
                Spacer(Modifier.height(12.dp))
            }
            InsetGroup {
                GroupRow(onClick = model::leaveRoom) {
                    WpText(if (room.role == RoomRole.HOST) "End room" else "Leave room", WpType.Body, Wp.Red, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(20.dp))
        }
    }
}

// -- helpers --------------------------------------------------------------------------

private fun joinLinkFor(room: RoomSession): String =
    JoinLinks.encode(
        if (room.local && !room.hostAddress.isNullOrEmpty()) {
            JoinTarget(code = room.code, host = room.hostAddress, port = room.port)
        } else {
            JoinTarget(code = room.code)
        },
    )

private fun requestLabel(request: GuestRequest): String =
    when (request.kind) {
        "movie" -> "Wants to play “${request.payload?.title ?: "a title"}”"
        "pause" -> "Wants to pause"
        "play" -> "Wants to control playback"
        else -> "Wants something"
    }

private fun shareText(context: android.content.Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Share room")) }
}
