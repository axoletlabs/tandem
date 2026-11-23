package com.imluckii.cinepair.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Stremio account sheet. Signing in is the whole point: the library, watched marks and resume
 * points it shows are the ones the Stremio apps already have, not a Cinepair copy. Signing out
 * leaves the last pulled mirror on the phone.
 */
@Composable
fun AccountSheet(model: CinepairModel, state: UiState, onDismiss: () -> Unit) {
    val account = state.account
    var email by remember(account) { mutableStateOf(account?.email.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var useToken by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    WpSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp),
        ) {
            if (confirmSignOut) {
                SheetTitleRow("Sign out", onDismiss = { confirmSignOut = false })
                SignOutBody(
                    onCancel = { confirmSignOut = false },
                    onSignOut = {
                        confirmSignOut = false
                        onDismiss()
                        model.signOut()
                    },
                )
            } else {
                SheetTitleRow("Stremio account", onDismiss = onDismiss)
            }
            if (confirmSignOut) {
                Spacer(Modifier.height(12.dp))
            } else if (account == null) {
                SignInBody(
                    model = model,
                    state = state,
                    email = email,
                    onEmail = { email = it },
                    password = password,
                    onPassword = { password = it },
                    token = token,
                    onToken = { token = it },
                    useToken = useToken,
                    onToggleToken = { useToken = !useToken },
                    reveal = reveal,
                    onReveal = { reveal = !reveal },
                    passwordFocus = passwordFocus,
                    onNextField = { passwordFocus.requestFocus() },
                    onDone = { focusManager.clearFocus() },
                )
            } else {
                SignedInBody(
                    model = model,
                    state = state,
                    email = account.email,
                    onSignOut = { confirmSignOut = true },
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** The confirmation is a body of the same sheet, so no second window opens over it. */
@Composable
private fun SignOutBody(onCancel: () -> Unit, onSignOut: () -> Unit) {
    WpText(
        "Cinepair stops syncing. The library already on this phone stays, and new watched marks " +
            "and resume points stay here too.",
        WpType.Sub,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
    )
    InsetGroup {
        GroupRow(onClick = onSignOut) {
            WpText("Sign out", WpType.Body, Wp.Red, Modifier.weight(1f))
        }
        GroupDivider()
        GroupRow(onClick = onCancel) {
            WpText("Keep syncing", WpType.Body, Wp.Accent, Modifier.weight(1f))
        }
    }
    Spacer(Modifier.navigationBarsPadding().height(14.dp))
}

@Composable
private fun SignInBody(
    model: CinepairModel,
    state: UiState,
    email: String,
    onEmail: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    token: String,
    onToken: (String) -> Unit,
    useToken: Boolean,
    onToggleToken: () -> Unit,
    reveal: Boolean,
    onReveal: () -> Unit,
    passwordFocus: FocusRequester,
    onNextField: () -> Unit,
    onDone: () -> Unit,
) {
    val ready = when {
        state.accountBusy -> false
        useToken -> token.isNotBlank()
        else -> email.isNotBlank() && password.isNotEmpty()
    }
    val submit = {
        if (ready) {
            onDone()
            if (useToken) model.signInWithToken(token) else model.signIn(email, password)
        }
    }

    WpText(
        "Cinepair uses your Stremio account, not one of its own. The library, watched episodes " +
            "and resume points here are the same ones in the Stremio apps.",
        WpType.Sub,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
    )
    InsetGroup {
        FieldRow(if (useToken) "Sign-in token" else "Email") {
            if (useToken) {
                PlainTextField(
                    value = token,
                    onValueChange = onToken,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "Paste the auth key",
                    imeAction = ImeAction.Done,
                    contentType = ContentType.Username,
                    keyboardActions = KeyboardActions(onDone = { if (ready) submit() }),
                )
            } else {
                PlainTextField(
                    value = email,
                    onValueChange = onEmail,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "you@example.com",
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                    contentType = ContentType.EmailAddress + ContentType.Username,
                    keyboardActions = KeyboardActions(onNext = { onNextField() }),
                )
            }
        }
        if (!useToken) {
            GroupDivider()
            FieldRow("Password") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlainTextField(
                        value = password,
                        onValueChange = onPassword,
                        modifier = Modifier.weight(1f).focusRequester(passwordFocus),
                        placeholder = "Stremio password",
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                        visualTransformation = if (reveal) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        contentType = ContentType.Password,
                        keyboardActions = KeyboardActions(onDone = { if (ready) submit() }),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .heightIn(min = WpMetrics.MinTouch)
                            .clickable(onClick = onReveal, indication = null, interactionSource = null)
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        WpText(
                            if (reveal) "Hide" else "Show",
                            WpType.SubMedium,
                            Wp.Accent,
                        )
                    }
                }
            }
        }
        GroupDivider()
        GroupRow(onClick = submit) {
            WpText(
                when {
                    state.accountBusy -> "Signing in…"
                    else -> "Sign in"
                },
                WpType.Body,
                if (ready || state.accountBusy) Wp.Accent else Wp.Tertiary,
                Modifier.weight(1f),
            )
            if (state.accountBusy) Spinner(size = 18.dp)
        }
    }
    if (state.accountError != null) {
        WpText(
            state.accountError,
            WpType.Sub,
            Wp.Red,
            Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }
    Spacer(Modifier.height(10.dp))
    InsetGroup {
        GroupRow(onClick = onToggleToken) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                WpText(
                    if (useToken) "Use your email and password" else "Use a sign-in token",
                    WpType.Body,
                    Wp.Accent,
                )
                WpText(
                    if (useToken) {
                        "The usual way in."
                    } else {
                        "For account setups without a password, or when Stremio asks for a code."
                    },
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 1.dp),
                )
            }
        }
    }
    WpText(
        "Cinepair never sees or stores your password: Stremio returns a session key, and that " +
            "key is kept encrypted on this phone.",
        WpType.Micro,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
    )
}

@Composable
private fun SignedInBody(
    model: CinepairModel,
    state: UiState,
    email: String,
    onSignOut: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = WpMetrics.ScreenMargin)
            .padding(bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Wp.Accent),
            contentAlignment = Alignment.Center,
        ) {
            WpText(
                email.firstOrNull()?.uppercase() ?: "S",
                WpType.Title,
                Wp.Canvas,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            WpText(
                email.ifBlank { "Stremio account" },
                WpType.Body,
                Wp.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            WpText(syncSubtitle(state), WpType.Micro, Wp.SecondaryLabel, Modifier.padding(top = 1.dp))
        }
        if (state.syncing) Spinner(size = 18.dp)
    }

    InsetGroup(
        footer = "Library, watched marks and resume points are the records the Stremio apps use. " +
            "Changes save as you make them.",
    ) {
        GroupRow(onClick = model::syncNow) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                WpText("Sync now", WpType.Body, Wp.Label)
                WpText(
                    when {
                        state.syncing -> "Syncing…"
                        state.syncMessage != null -> state.syncMessage.orEmpty()
                        else -> "Pull the latest from Stremio."
                    },
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 1.dp),
                )
            }
            if (state.syncing) {
                Spinner(size = 18.dp)
            } else {
                WpText("Sync", WpType.Sub, Wp.Accent)
            }
        }
        GroupDivider()
        GroupRow(onClick = null) {
            WpText("In your library", WpType.Body, Wp.Label, Modifier.weight(1f))
            WpText(libraryCount(state), WpType.Body, Wp.SecondaryLabel)
        }
        GroupDivider()
        GroupRow(onClick = onSignOut) {
            WpText("Sign out", WpType.Body, Wp.Red, Modifier.weight(1f))
        }
    }
    if (state.accountError != null) {
        WpText(
            state.accountError,
            WpType.Sub,
            Wp.Red,
            Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }
    WpText(
        "Signing out stops syncing but keeps the last pulled library on this phone.",
        WpType.Micro,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
    )
}

@Composable
private fun FieldRow(label: String, content: @Composable () -> Unit) {
    GroupRow(onClick = null, modifier = Modifier.heightIn(min = 64.dp)) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            WpText(label, WpType.Micro, Wp.SecondaryLabel)
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

private fun libraryCount(state: UiState): String =
    if (state.library.isEmpty()) "Empty" else "${state.library.size} titles"

private fun syncSubtitle(state: UiState): String = when {
    state.syncing -> "Syncing…"
    state.syncMessage != null -> state.syncMessage.orEmpty()
    state.lastSyncAt > 0 -> "Synced ${relativeTime(state.lastSyncAt)}"
    else -> "Signed in."
}

/**
 * Short, human distances. A clock time means nothing after a day away, and "just now" reads
 * better than a spinner that has already finished.
 */
internal fun relativeTime(then: Long, now: Long = System.currentTimeMillis()): String {
    val delta = (now - then).coerceAtLeast(0L)
    val minutes = delta / 60_000L
    return when {
        minutes < 1 -> "just now"
        minutes == 1L -> "1 minute ago"
        minutes < 60 -> "$minutes minutes ago"
        minutes < 120 -> "1 hour ago"
        minutes < 24 * 60 -> "${minutes / 60} hours ago"
        minutes < 48 * 60 -> "yesterday"
        else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(then))
    }
}
