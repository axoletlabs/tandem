package com.axolet.tandem.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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

private val TvKeyShape = RoundedCornerShape(12.dp)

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
    WpSheet(
        onDismiss = onDismiss,
        onBackToParent = if (keyboardMode) ({ keyboardMode = false }) else null,
    ) { sheet ->
        // Inside the dialog: its own window is the one whose first focus pass must be outlasted.
        // The sheet opens with the first keypad key (or the field) holding the ring.
        val requestTvFocus = rememberTvFocusRequester()
        LaunchedEffect(keyboardMode) {
            requestTvFocus(tvEntry, null)
        }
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
        // The whole body fits a 540dp TV viewport; the scroll is only for a denser display.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TvCodeDisplay(code)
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
                    text = if (TvCode.isComplete(code)) "Join $code" else "Join room",
                    onClick = { sheet.close { onJoin(code) } },
                    modifier = Modifier.weight(2f).testTag("tv-code-join"),
                    enabled = TvCode.isComplete(code),
                )
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(8.dp))
    }
}

/** Six typed characters over one raised bar, with the cursor under the cell being filled. */
@Composable
private fun TvCodeDisplay(code: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Wp.Raised)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("tv-code-cells"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(TvCode.LENGTH) { index ->
            val typed = index < code.length
            val isNext = index == code.length
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                WpText(
                    code.getOrNull(index)?.toString().orEmpty(),
                    WpType.LargeTitle,
                    if (typed) Wp.Label else Wp.SecondaryLabel,
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .semantics { contentDescription = if (typed) "Code character ${code[index]}" else "Empty" },
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (isNext) 3.dp else 2.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            when {
                                typed -> Wp.Accent
                                isNext -> Wp.Accent.copy(alpha = 0.45f)
                                else -> Wp.Tertiary
                            },
                        ),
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
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TV_KEYPAD_ROWS.forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEachIndexed { columnIndex, key ->
                    val isDelete = key == null
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .then(
                                if (rowIndex == 0 && columnIndex == 0) Modifier.focusRequester(entryFocus)
                                else Modifier,
                            )
                            .tvFocus(shape = TvKeyShape, scale = 1.06f, focusedBackground = Wp.Raised)
                            .clip(TvKeyShape)
                            .background(Wp.Group)
                            .clickableNoRipple { if (key == null) onDelete() else onKey(key) }
                            .testTag(if (isDelete) "tv-key-delete" else "tv-key-$key")
                            .semantics { contentDescription = if (isDelete) "Delete" else "Key $key" },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isDelete) {
                            Icon(WpIcons.Backspace, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(24.dp))
                        } else {
                            WpText(key.toString(), WpType.Title, Wp.Label)
                        }
                    }
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .tvFocus(shape = TvKeyShape, scale = 1.03f, focusedBackground = Wp.Group)
                .clip(TvKeyShape)
                .clickableNoRipple(onKeyboard)
                .testTag("tv-key-keyboard")
                .semantics { contentDescription = "Use the on-screen keyboard" },
            contentAlignment = Alignment.Center,
        ) {
            WpText("Type with the on-screen keyboard", WpType.SubMedium, Wp.Accent)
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
    val requestTvFocus = rememberTvFocusRequester()
    val canJoin = JoinLinks.parse(raw) != null
    LaunchedEffect(Unit) {
        requestTvFocus(entryFocus, null)
        keyboard?.show()
    }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .tvLeaveFieldOnDown()
                .tvFocus(shape = TvKeyShape, includeChildren = true, focusedBackground = Wp.Raised)
                .clip(TvKeyShape)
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
    Spacer(Modifier.navigationBarsPadding().height(8.dp))
}
