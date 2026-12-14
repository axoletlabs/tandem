package com.axolet.tandem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.axolet.tandem.sync.JoinLinks
import com.axolet.tandem.sync.RoomCode.CODE_CHARS

/**
 * The room-code keypad's state rules, kept free of Compose so they can be unit tested: six
 * characters drawn from the same unambiguous alphabet the relay mints codes from.
 */
internal object TvCode {
    const val LENGTH = 6

    /** Upper-cases and keeps only alphabet characters; a pasted invite link yields its code. */
    fun only(raw: String): String {
        val trimmed = raw.trim()
        val parsed = JoinLinks.parse(trimmed)
        val source = parsed?.code ?: trimmed
        return source.uppercase().filter { it in CODE_CHARS }.take(LENGTH)
    }

    fun append(code: String, character: Char): String =
        if (code.length >= LENGTH || character.uppercaseChar() !in CODE_CHARS) code
        else code + character.uppercaseChar()

    fun delete(code: String): String = code.dropLast(1)

    fun isComplete(code: String): Boolean = code.length == LENGTH
}

/** The keypad's rows: 31 unambiguous characters and delete, eight keys across. */
internal val TV_KEYPAD_ROWS: List<List<Char?>> = buildList {
    val keys = CODE_CHARS.map { it as Char? } + null // null is the delete key in the last slot
    keys.chunked(8).forEach { add(it) }
}

/**
 * TV code entry: six cells, a D-pad keypad over the room-code alphabet, and the system
 * on-screen keyboard for a pasted link. The sheet is a plain centred dialog, so Back closes it
 * and focus stays inside.
 */
@Composable
internal fun TvCodeEntrySheet(
    initial: String,
    onJoin: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var code by rememberSaveable { mutableStateOf(TvCode.only(initial)) }
    var keyboardMode by rememberSaveable { mutableStateOf(false) }
    val tvEntry = remember { FocusRequester() }
    // The sheet opens with the first keypad key (or the field) holding the ring.
    LaunchedEffect(keyboardMode) {
        withFrameNanos { }
        tvEntry.safeRequestFocus()
    }
    WpSheet(
        onDismiss = onDismiss,
        onBackToParent = if (keyboardMode) ({ keyboardMode = false }) else null,
    ) { sheet ->
        if (keyboardMode) {
            SheetTitleRow("Enter room code", onDismiss = sheet::close, onBack = { keyboardMode = false })
            TvKeyboardEntry(
                initial = code,
                onJoin = { raw -> sheet.close { onJoin(raw) } },
                entryFocus = tvEntry,
            )
            return@WpSheet
        }
        SheetTitleRow("Join a room", onDismiss = sheet::close)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TvCodeCells(code)
            TvKeypad(
                entryFocus = tvEntry,
                onKey = { code = TvCode.append(code, it) },
                onDelete = { code = TvCode.delete(code) },
                onKeyboard = { keyboardMode = true },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QuietButton(
                    text = "Clear",
                    onClick = { code = "" },
                    modifier = Modifier.weight(1f).testTag("tv-code-clear"),
                )
                PrimaryButton(
                    text = if (TvCode.isComplete(code)) "Join room $code" else "Join room",
                    onClick = { sheet.close { onJoin(code) } },
                    modifier = Modifier.weight(2f).testTag("tv-code-join"),
                    enabled = TvCode.isComplete(code),
                )
            }
            WpText(
                "Ask the host for their six-character code, or open the on-screen keyboard to paste an invite link.",
                WpType.Micro,
                Wp.SecondaryLabel,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Spacer(Modifier.navigationBarsPadding().height(10.dp))
    }
}

@Composable
private fun TvCodeCells(code: String) {
    Row(
        Modifier.fillMaxWidth().testTag("tv-code-cells"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(TvCode.LENGTH) { index ->
            val shape = RoundedCornerShape(12.dp)
            val isNext = index == code.length
            Box(
                Modifier
                    .weight(1f)
                    .height(76.dp)
                    .background(if (isNext) Wp.Raised else Wp.Group, shape)
                    .then(if (isNext) Modifier.border(2.dp, Wp.Accent, shape) else Modifier)
                    .semantics { contentDescription = if (index < code.length) "Code character $index" else "Empty" },
                contentAlignment = Alignment.Center,
            ) {
                WpText(
                    code.getOrNull(index)?.toString() ?: if (isNext) "•" else "",
                    WpType.LargeTitle,
                    if (index < code.length) Wp.Label else Wp.Accent,
                )
            }
        }
    }
}

@Composable
private fun TvKeypad(
    entryFocus: FocusRequester,
    onKey: (Char) -> Unit,
    onDelete: () -> Unit,
    onKeyboard: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TV_KEYPAD_ROWS.forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { columnIndex, key ->
                    val isDelete = key == null
                    val label = key?.toString() ?: "Delete"
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .then(
                                if (rowIndex == 0 && columnIndex == 0) Modifier.focusRequester(entryFocus)
                                else Modifier,
                            )
                            .tvFocus(shape = shape, scale = 1.06f, focusedBackground = Wp.Raised)
                            .clip(shape)
                            .background(Wp.Group)
                            .clickableNoRipple { if (key == null) onDelete() else onKey(key) }
                            .testTag(if (isDelete) "tv-key-delete" else "tv-key-$key")
                            .semantics { contentDescription = if (isDelete) "Delete" else "Key $key" },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isDelete) {
                            Icon(WpIcons.Backspace, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(24.dp))
                        } else {
                            WpText(label, WpType.Title, Wp.Label)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .tvFocus(shape = shape, scale = 1.04f, focusedBackground = Wp.Raised)
                    .clip(shape)
                    .background(Wp.Raised)
                    .clickableNoRipple(onKeyboard)
                    .testTag("tv-key-keyboard")
                    .semantics { contentDescription = "Use the on-screen keyboard" },
                contentAlignment = Alignment.Center,
            ) {
                WpText("On-screen keyboard", WpType.SubMedium, Wp.Accent)
            }
        }
    }
}

/** The system keyboard path: a focused field for a code or an invite link, Go joins. */
@Composable
private fun TvKeyboardEntry(
    initial: String,
    onJoin: (String) -> Unit,
    entryFocus: FocusRequester,
) {
    var raw by rememberSaveable { mutableStateOf(initial) }
    val keyboard = LocalSoftwareKeyboardController.current
    val canJoin = JoinLinks.parse(raw) != null
    LaunchedEffect(Unit) {
        withFrameNanos { }
        entryFocus.safeRequestFocus()
        keyboard?.show()
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .tvFocus(shape = RoundedCornerShape(12.dp), includeChildren = true, focusedBackground = Wp.Raised)
                .clip(RoundedCornerShape(12.dp))
                .background(Wp.Group)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            PlainTextField(
                value = raw,
                onValueChange = { raw = it.take(200) },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(entryFocus)
                    .semantics { contentDescription = "Room code or invite link" },
                placeholder = "Code or invite link",
                style = tvTextStyle(WpType.Body),
                imeAction = ImeAction.Go,
                keyboardActions = KeyboardActions(onGo = { if (canJoin) { keyboard?.hide(); onJoin(raw) } }),
            )
        }
        PrimaryButton(
            text = "Join room",
            onClick = { keyboard?.hide(); onJoin(raw) },
            modifier = Modifier.fillMaxWidth(),
            enabled = canJoin,
        )
        WpText("Type the six-character code, or paste the invite link the host shared.", WpType.Micro, Wp.SecondaryLabel)
    }
    Spacer(Modifier.navigationBarsPadding().height(10.dp))
}
