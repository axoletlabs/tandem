package com.imluckii.cinepair.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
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

    WpSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp),
        ) {
            SheetHeader(title = "Stremio account", onDismiss = onDismiss)
            if (account == null) {
                WpText(
                    "Cinepair uses your Stremio account, not one of its own. The library, watched " +
                        "episodes and resume points here are the same ones in the Stremio apps.",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                )
                InsetGroup {
                    FieldRow(label = "Email") {
                        PlainTextField(
                            value = email,
                            onValueChange = { email = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = "you@example.com",
                            keyboardType = KeyboardType.Email,
                            imeAction = ImeAction.Next,
                        )
                    }
                    GroupDivider()
                    FieldRow(label = if (useToken) "Token" else "Password") {
                        if (useToken) {
                            PlainTextField(
                                value = token,
                                onValueChange = { token = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = "Paste the auth key or session JSON",
                                imeAction = ImeAction.Done,
                                keyboardActions = KeyboardActions(onDone = {
                                    if (token.isNotBlank()) model.signInWithToken(token)
                                }),
                            )
                        } else {
                            PlainTextField(
                                value = password,
                                onValueChange = { password = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = "Stremio password",
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardActions = KeyboardActions(onDone = {
                                    if (email.isNotBlank() && password.isNotEmpty()) {
                                        model.signIn(email, password)
                                    }
                                }),
                            )
                        }
                    }
                    GroupDivider()
                    GroupRow(
                        onClick = {
                            if (useToken) model.signInWithToken(token) else model.signIn(email, password)
                        },
                    ) {
                        WpText("Sign in", WpType.Body, Wp.Accent, Modifier.weight(1f))
                        if (state.accountBusy) {
                            WpText("Signing in…", WpType.Sub, Wp.SecondaryLabel)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                GroupRow(onClick = { useToken = !useToken }) {
                    WpText(
                        if (useToken) "Use your email and password instead" else "Use a token instead",
                        WpType.Body,
                        Wp.Accent,
                    )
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
                    "Cinepair never sees or stores your password: Stremio returns a session key, and " +
                        "that key is kept encrypted on this phone.",
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            } else {
                WpText(
                    "Signed in. Library, watched marks and resume points sync through Stremio.",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                )
                InsetGroup {
                    GroupRow(onClick = null, modifier = Modifier.heightIn(min = 56.dp)) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            WpText("Stremio account", WpType.Micro, Wp.SecondaryLabel)
                            WpText(account.email.ifBlank { "Signed in" }, WpType.Body, Wp.Label)
                        }
                    }
                    GroupDivider()
                    GroupRow(onClick = model::syncNow) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            WpText("Sync now", WpType.Body, Wp.Label)
                            WpText(syncSubtitle(state), WpType.Micro, Wp.SecondaryLabel, Modifier.padding(top = 1.dp))
                        }
                    }
                    GroupDivider()
                    GroupRow(onClick = model::signOut) {
                        WpText("Sign out", WpType.Body, Wp.Red, Modifier.weight(1f))
                        if (state.accountBusy) {
                            WpText("Signing out…", WpType.Sub, Wp.SecondaryLabel)
                        }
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
                    Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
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

/** Title row with a Done button, matching the other sheets. */
@Composable
fun SheetHeader(title: String, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        WpText(title, WpType.Title, Wp.Label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .size(WpMetrics.MinTouch)
                .clickableNoRipple(onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            WpText("Done", WpType.SubMedium, Wp.Accent)
        }
    }
}

private fun syncSubtitle(state: UiState): String = when {
    state.syncing -> "Syncing…"
    state.syncMessage != null -> state.syncMessage.orEmpty()
    state.lastSyncAt > 0 -> {
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(state.lastSyncAt))
        "Last synced at $time"
    }
    else -> "Pull the latest library from Stremio."
}
