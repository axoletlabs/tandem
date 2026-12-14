package com.axolet.tandem.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.axolet.tandem.data.StremioAccount
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Stremio account sheet. Signing in is the whole point: with the source set to the account,
 * the library, watched marks and resume points it shows are the ones the Stremio apps already
 * have, not a Tandem copy. With the source set to this phone, the account is just a backup you
 * can switch to. Signing out leaves the last mirrored copy where it is.
 */
@Composable
fun AccountSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    val account = state.account
    var email by remember(account) { mutableStateOf(account?.email.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(SignInMode.SCAN) }
    var reveal by remember { mutableStateOf(false) }
    var signInSubmitted by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }
    val cancelSignOut = { confirmSignOut = false }
    WpSheet(onDismiss = onDismiss, onBackToParent = cancelSignOut.takeIf { confirmSignOut }) { sheet ->
        val focusManager = LocalFocusManager.current
        val tv = LocalTandemLayout.current.tv
        LaunchedEffect(signInSubmitted, account) {
            if (signInSubmitted && account != null) sheet.close()
        }
        // Approval reaches the view model, so a completed QR sign-in leaves the sheet the
        // same way a typed one does instead of showing a stale waiting line.
        LaunchedEffect(state.linkSignIn) {
            if (state.linkSignIn is LinkSignIn.SigningIn) signInSubmitted = true
        }
        if (confirmSignOut) {
            SheetTitleRow("Sign out", onDismiss = sheet::close, onBack = cancelSignOut)
            SheetScrollBody {
                SignOutBody(
                    onCancel = cancelSignOut,
                    onSignOut = { sheet.closeThen(model::signOut) },
                )
                Spacer(Modifier.height(12.dp))
            }
        } else {
            SheetTitleRow("Stremio account", onDismiss = sheet::close)
            key(mode) {
                SheetScrollBody {
                    if (account == null || signInSubmitted) {
                        SignInBody(
                            model = model,
                            state = state,
                            mode = mode,
                            onMode = {
                                if (!tv) focusManager.clearFocus()
                                mode = it
                            },
                            email = email,
                            onEmail = { email = it },
                            password = password,
                            onPassword = { password = it },
                            token = token,
                            onToken = { token = it },
                            reveal = reveal,
                            onReveal = { reveal = !reveal },
                            passwordFocus = passwordFocus,
                            onNextField = { passwordFocus.requestFocus() },
                            onSubmit = {
                                if (!tv) focusManager.clearFocus()
                                signInSubmitted = true
                            },
                        )
                    } else {
                        SignedInBody(
                            model = model,
                            state = state,
                            account = account,
                            onSignOut = { confirmSignOut = true },
                            onOpenLibrary = { sheet.closeThen(model::openLibrary) },
                            onOpenAddons = { sheet.closeThen { model.showAddons(true) } },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

/** The confirmation is a body of the same sheet, so no second window opens over it. */
@Composable
private fun SignOutBody(onCancel: () -> Unit, onSignOut: () -> Unit) {
    WpText(
        "Tandem stops syncing. The library already on this phone stays, and new watched marks " +
            "and resume points stay here too.",
        WpType.Sub,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 10.dp),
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

/** The three ways to sign in. Scan is first: Stremio confirms, so no password passes through. */
internal enum class SignInMode { SCAN, PASSWORD, TOKEN }

@Composable
private fun SignInBody(
    model: TandemModel,
    state: UiState,
    mode: SignInMode,
    onMode: (SignInMode) -> Unit,
    email: String,
    onEmail: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    token: String,
    onToken: (String) -> Unit,
    reveal: Boolean,
    onReveal: () -> Unit,
    passwordFocus: FocusRequester,
    onNextField: () -> Unit,
    onSubmit: () -> Unit,
) {
    // The code belongs to the moment the mode is shown: create it on entry, drop it on exit,
    // so a sheet left open never keeps Stremio polling for a code nobody is looking at.
    LaunchedEffect(mode) {
        if (mode == SignInMode.SCAN) model.startLinkSignIn() else model.cancelLinkSignIn()
    }
    val ready = when {
        state.accountBusy || state.account != null -> false
        mode == SignInMode.TOKEN -> token.isNotBlank()
        else -> email.isNotBlank() && password.isNotEmpty()
    }
    val submit = {
        if (ready) {
            onSubmit()
            if (mode == SignInMode.TOKEN) model.signInWithToken(token) else model.signIn(email, password)
        }
    }

    if (!LocalTandemLayout.current.short) {
        WpText(
            "Sign in and your library, watched marks and resume points are the ones your Stremio " +
                "account already has. You can keep the library on this phone instead at any time.",
            WpType.Sub,
            Wp.SecondaryLabel,
            Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 10.dp),
        )
    }
    if (mode == SignInMode.SCAN) {
        LinkSignInPanel(model, state)
    } else {
        InsetGroup {
            FieldRow(if (mode == SignInMode.TOKEN) "Sign-in token" else "Email") {
                if (mode == SignInMode.TOKEN) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PlainTextField(
                            value = token,
                            onValueChange = onToken,
                            modifier = Modifier.weight(1f),
                            placeholder = "Paste the auth key",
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
                } else {
                    PlainTextField(
                        value = email,
                        onValueChange = onEmail,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = "you@example.com",
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                        contentType = ContentType.EmailAddress,
                        keyboardActions = KeyboardActions(onNext = { onNextField() }),
                    )
                }
            }
            if (mode == SignInMode.PASSWORD) {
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
                Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 8.dp),
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    InsetGroup {
        SourceRow(
            title = "Scan with Stremio",
            subtitle = "Approve on Stremio's site",
            icon = WpIcons.Qr,
            selected = mode == SignInMode.SCAN,
            onClick = { onMode(SignInMode.SCAN) },
        )
        GroupDivider()
        SourceRow(
            title = "Email and password",
            subtitle = "Type your Stremio password",
            icon = WpIcons.Person,
            selected = mode == SignInMode.PASSWORD,
            onClick = { onMode(SignInMode.PASSWORD) },
        )
        GroupDivider()
        SourceRow(
            title = "Sign-in token",
            subtitle = "Paste a session key",
            icon = WpIcons.Link,
            selected = mode == SignInMode.TOKEN,
            onClick = { onMode(SignInMode.TOKEN) },
        )
    }
    WpText(
        "Your password goes only to api.strem.io and is never stored. Stremio returns a " +
            "session key that stays encrypted on this phone.",
        WpType.Micro,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 10.dp),
    )
}

/**
 * The QR Stremio's own clients show: the code as a locally drawn QR, the same link as text, and
 * what Tandem is doing while it waits. Approving happens on Stremio's site, never in Tandem.
 */
@Composable
private fun LinkSignInPanel(model: TandemModel, state: UiState) {
    val context = LocalContext.current
    val linkSignIn = state.linkSignIn
    val waiting = linkSignIn as? LinkSignIn.Waiting
    val link = waiting?.link.orEmpty()
    val signInCode = waiting?.code.orEmpty()
    val failure = linkSignIn as? LinkSignIn.Failed
    val layout = LocalTandemLayout.current
    val qrSize = if (layout.short) 120.dp else 176.dp
    val instructions: @Composable () -> Unit = {
        if (layout.tv && signInCode.isNotBlank()) {
            RoomCode(signInCode)
        }
        WpText(
            if (layout.tv) "Scan the QR code with your phone, or enter this code at the link below."
            else "Scan with your camera, or open the link in a browser signed in to Stremio.",
            WpType.Sub,
            Wp.SecondaryLabel,
        )
        if (link.isNotBlank()) {
            WpText(link, WpType.Micro, Wp.SecondaryLabel)
        }
        if (failure != null) {
            WpText(failure.message, WpType.Sub, Wp.Red)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spinner(size = 16.dp)
                Spacer(Modifier.width(8.dp))
                WpText(
                    if (linkSignIn is LinkSignIn.SigningIn) "Signing in…" else "Waiting for Stremio…",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                )
            }
        }
    }
    val code: @Composable () -> Unit = {
        if (link.isNotBlank()) {
            QrCodeImage(text = link, size = qrSize, contentDescription = "Stremio sign-in QR code")
        } else if (failure == null) {
            Box(Modifier.size(qrSize + 20.dp), contentAlignment = Alignment.Center) {
                Spinner(size = 24.dp)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin, vertical = 10.dp)) {
        if (LocalTandemLayout.current.short && maxWidth >= 304.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                code()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { instructions() }
            }
        } else {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                code()
                instructions()
            }
        }
    }
    if (link.isNotBlank() || failure != null) {
        InsetGroup {
            if (link.isNotBlank()) {
                GroupRow(onClick = { openStremioLink(context, link) }) {
                    WpText("Open link", WpType.Body, Wp.Accent, Modifier.weight(1f))
                    Icon(
                        WpIcons.ArrowUpRight,
                        contentDescription = null,
                        tint = Wp.Tertiary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            if (failure != null) {
                if (link.isNotBlank()) GroupDivider()
                GroupRow(onClick = { model.startLinkSignIn() }) {
                    WpText("Try again", WpType.Body, Wp.Accent, Modifier.weight(1f))
                }
            }
        }
    }
}

/** The link opens in the browser the user is already signed in to Stremio with. */
private fun openStremioLink(context: Context, link: String) {
    if (link.isBlank()) return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
    } catch (_: ActivityNotFoundException) {
        // No browser on this device; the link stays visible to open elsewhere.
    }
}

@Composable
private fun SignedInBody(
    model: TandemModel,
    state: UiState,
    account: StremioAccount,
    onSignOut: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenAddons: () -> Unit,
) {
    AccountHeader(account, syncing = state.sync.busy)

    val onAccount = state.settings.librarySource == LibrarySource.STREMIO
    InsetGroup(header = "Library source") {
        SourceRow(
            title = "Stremio account",
            subtitle = if (onAccount) "Synced to every Stremio app" else "Switch to sync everywhere",
            icon = WpIcons.Cloud,
            selected = onAccount,
            onClick = { model.setLibrarySource(LibrarySource.STREMIO) },
        )
        GroupDivider()
        SourceRow(
            title = "This phone",
            subtitle = if (onAccount) "Switch to keep it here only" else "Only on this device",
            icon = WpIcons.Bookmark,
            selected = !onAccount,
            onClick = { model.setLibrarySource(LibrarySource.LOCAL) },
        )
    }
    WpText(
        if (onAccount) {
            "Changes here reach your account. Switching to this phone stops syncing and keeps the copy."
        } else {
            "Nothing is uploaded. Switching to the account merges what this phone has."
        },
        WpType.Micro,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 10.dp),
    )

    InsetGroup {
        GroupRow(onClick = onOpenLibrary) {
            WpText("Library", WpType.Body, Wp.Label, Modifier.weight(1f))
            WpText(libraryCount(state), WpType.Body, Wp.SecondaryLabel)
            Spacer(Modifier.width(5.dp))
            Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(14.dp))
        }
        GroupDivider()
        GroupRow(onClick = null) {
            WpText("Watched", WpType.Body, Wp.Label, Modifier.weight(1f))
            WpText(watchedCount(state), WpType.Body, Wp.SecondaryLabel)
        }
        GroupDivider()
        GroupRow(onClick = onOpenAddons) {
            WpText("Addons", WpType.Body, Wp.Label, Modifier.weight(1f))
            WpText(addonCount(state), WpType.Body, Wp.SecondaryLabel)
            Spacer(Modifier.width(5.dp))
            Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(14.dp))
        }
    }

    Spacer(Modifier.height(14.dp))
    InsetGroup(header = "Sync") {
        GroupRow(onClick = if (onAccount) model::syncNow else null) {
            WpText(
                if (onAccount) "Sync now" else "Sync paused",
                WpType.Body,
                if (onAccount) Wp.Accent else Wp.SecondaryLabel,
                Modifier.weight(1f),
            )
            if (state.sync.busy) {
                Spinner(size = 18.dp)
            } else {
                WpText(syncPhase(state), WpType.Body, Wp.SecondaryLabel)
            }
        }
        GroupDivider()
        GroupRow(onClick = null) {
            WpText("Last sync", WpType.Body, Wp.Label, Modifier.weight(1f))
            WpText(
                if (state.sync.at > 0) relativeTime(state.sync.at) else "Never",
                WpType.Body,
                Wp.SecondaryLabel,
            )
        }
        if (state.sync.phase == SyncPhase.DONE && state.sync.at > 0) {
            GroupDivider()
            GroupRow(onClick = null) {
                WpText(syncSummary(state), WpType.Sub, Wp.SecondaryLabel, Modifier.weight(1f))
            }
        }
    }
    val error = state.sync.error ?: state.accountError
    if (error != null) {
        WpText(
            error,
            WpType.Sub,
            Wp.Red,
            Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 8.dp),
        )
    }

    Spacer(Modifier.height(14.dp))
    InsetGroup {
        GroupRow(onClick = onSignOut) {
            WpText("Sign out", WpType.Body, Wp.Red, Modifier.weight(1f))
        }
    }
    WpText(
        "Signing out stops syncing but keeps the last library copy on this phone.",
        WpType.Micro,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 10.dp),
    )
    Spacer(Modifier.navigationBarsPadding().height(4.dp))
}

/** Avatar, name and the account state, with the sync spinner where the eye expects it. */
@Composable
private fun AccountHeader(account: StremioAccount, syncing: Boolean) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = WpMetrics.GroupTextInset)
            .padding(bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Wp.Accent),
            contentAlignment = Alignment.Center,
        ) {
            if (account.avatar != null) {
                val request = remember(account.avatar) {
                    ImageRequest.Builder(context).data(account.avatar).build()
                }
                AsyncImage(
                    model = request,
                    imageLoader = SingletonImageLoader.get(context),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                WpText(account.initials, WpType.Title, Wp.OnAccent)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            WpText(
                account.displayName,
                WpType.Body,
                Wp.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            WpText(
                account.email.ifBlank { "Signed in to Stremio" },
                WpType.Micro,
                Wp.SecondaryLabel,
                Modifier.padding(top = 1.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (syncing) Spinner(size = 18.dp)
    }
}

/** One row of the source switch: icon, title, one-line consequence, check when selected. */
@Composable
private fun SourceRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    GroupRow(onClick = onClick) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (selected) Wp.Accent else Wp.SecondaryLabel,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            WpText(title, WpType.Body, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            WpText(
                subtitle,
                WpType.Micro,
                Wp.SecondaryLabel,
                Modifier.padding(top = 1.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(WpIcons.Check, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(18.dp))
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

private fun libraryCount(state: UiState): String =
    if (state.library.isEmpty()) "Empty" else "${state.library.size} titles"

private fun watchedCount(state: UiState): String {
    val titles = state.watched.mapTo(HashSet()) { it.substringBefore('|') }.size
    return if (titles == 0) "None" else "$titles"
}

private fun addonCount(state: UiState): String =
    if (state.addons.isEmpty()) "None" else "${state.addons.count { it.enabled }} on"

/** What the sync row says while it is doing the work, and once it is done. */
internal fun syncPhase(state: UiState): String = when (state.sync.phase) {
    SyncPhase.PULLING, SyncPhase.APPLYING -> "Pulling…"
    SyncPhase.UPLOADING -> "Uploading…"
    SyncPhase.ADDONS -> "Addons…"
    SyncPhase.DONE -> "Up to date"
    SyncPhase.FAILED -> "Try again"
    SyncPhase.IDLE -> if (state.sync.at > 0) "Up to date" else "Ready"
}

/** One line of what the last sync actually did, only shown after a completed sync. */
internal fun syncSummary(state: UiState): String {
    val sync = state.sync
    val parts = buildList {
        if (sync.pulled > 0) add("${sync.pulled} in the library")
        if (sync.pushed > 0) add("${sync.pushed} uploaded")
        if (sync.addons > 0) add("${sync.addons} ${if (sync.addons == 1) "addon" else "addons"} added")
    }
    return when {
        parts.isEmpty() -> "Everything already matched."
        else -> parts.joinToString(", ") + "."
    }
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
