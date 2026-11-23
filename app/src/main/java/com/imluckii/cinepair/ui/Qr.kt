package com.imluckii.cinepair.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Renders [text] as a QR code on a clean white tile.
 *
 * The bitmap is encoded once at a fixed pixel size with a two-module quiet zone, so the code
 * never runs into the tile edge (the "black boxes" look), and painted in one bulk
 * [Bitmap.setPixels] pass off the main thread.
 */
@Composable
fun QrCodeImage(text: String, size: Dp = 168.dp, modifier: Modifier = Modifier) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = text) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val hints = mapOf(
                    EncodeHintType.MARGIN to 2,
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                )
                val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, QR_PIXELS, QR_PIXELS, hints)
                val image = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
                val buffer = IntArray(matrix.width * matrix.height)
                for (y in 0 until matrix.height) {
                    val row = y * matrix.width
                    for (x in 0 until matrix.width) {
                        buffer[row + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
                    }
                }
                image.setPixels(buffer, 0, matrix.width, 0, 0, matrix.width, matrix.height)
                image
            }.getOrNull()
        }
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = "Room QR code",
                contentScale = ContentScale.Fit,
                // Nearest-neighbour keeps module edges square instead of the smeared, grey
                // pixels bilinear scaling produces on a high-density screen.
                filterQuality = FilterQuality.None,
                modifier = Modifier.size(size),
            )
        } else {
            Box(Modifier.size(size))
        }
    }
}

/** QR is encoded at this many pixels, independent of how large the view draws it. */
private const val QR_PIXELS = 512

/**
 * Layered popover with the room QR: scrim, one floating card, tap outside to dismiss. Used
 * from both the Together tab and the player's room sheet so the sheet body stays short.
 */
@Composable
fun QrDialog(link: String, code: String, onDismiss: () -> Unit, immersive: Boolean = false) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // The player's popover must not hand the system bars back; hide them on this dialog's
        // own window, which is the one that owns bar visibility while it is focused.
        if (immersive) {
            val view = LocalView.current
            DisposableEffect(view) {
                val window = (view.parent as? DialogWindowProvider)?.window
                val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
                controller?.hide(WindowInsetsCompat.Type.systemBars())
                onDispose { }
            }
        }
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val haptics = rememberHaptics()
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickableNoRipple(onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            // Fixed cap so the card cannot grow with the screen or shrink when the
            // copy label changes. That resize was the popover softening on tap.
            Column(
                Modifier
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 300.dp)
                    .fillMaxWidth()
                    .clip(WpGroupShape)
                    .background(Wp.Raised)
                    .clickableNoRipple {} // swallow taps on the card itself
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WpText("Scan to join", WpType.Title, Wp.Label)
                Spacer(Modifier.height(4.dp))
                WpText(
                    if (code.isBlank()) "Point the camera at this code." else "Or type the code ${code.uppercase()}.",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier
                        .pressScale(pressed, minScale = 0.97f)
                        .clickable(interactionSource = interaction, indication = null) { haptics.tap() },
                ) {
                    QrCodeImage(text = link, size = 168.dp)
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    CopyQrLink(link, Modifier.weight(1f))
                    Spacer(Modifier.width(10.dp))
                    PrimaryButton("Done", onClick = onDismiss, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Copy the invite beside the QR. Same height and width as Done, and the label
 * swaps in place so the card does not reflow.
 */
@Composable
private fun CopyQrLink(link: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1600)
            copied = false
        }
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val background = when {
        copied -> Wp.Accent
        pressed -> Wp.PressedRaised
        else -> Wp.Group
    }
    val content = if (copied) Wp.Label else Wp.Accent
    Row(
        modifier
            .heightIn(min = 50.dp)
            .clip(WpButtonShape)
            .background(background)
            .clickable(interactionSource = interaction, indication = null) {
                if (copyRoomLink(context, link)) {
                    haptics.confirm()
                    copied = true
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (copied) {
            Icon(WpIcons.Check, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        WpText(if (copied) "Copied" else "Copy link", WpType.Title, content, maxLines = 1)
    }
}

/** Copies [link] without the system preview bubble, which dims the dialog underneath. */
private fun copyRoomLink(context: android.content.Context, link: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    val clip = ClipData.newPlainText("Room link", link)
    clip.description.extras = PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
    }
    return runCatching { clipboard.setPrimaryClip(clip) }.isSuccess
}

/** Opens the ZXing scanner after making sure camera permission was asked for. */@Composable
fun rememberQrScanLauncher(onResult: (String) -> Unit, onDenied: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val raw = result.contents?.trim().orEmpty()
        if (raw.isNotEmpty()) onResult(raw)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scanLauncher.launch(scanOptions()) else onDenied()
    }
    return remember(scanLauncher, permissionLauncher) {
        {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) scanLauncher.launch(scanOptions()) else permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
}

private fun scanOptions(): ScanOptions =
    ScanOptions()
        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
        .setPrompt("Point the camera at a Cinepair QR code")
        .setBeepEnabled(false)
        .setOrientationLocked(true)
