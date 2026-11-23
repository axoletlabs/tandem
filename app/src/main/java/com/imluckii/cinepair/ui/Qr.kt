package com.imluckii.cinepair.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
 * Renders [text] as a QR code. Encoding runs off the main thread and paints the bitmap in
 * one bulk [Bitmap.setPixels] pass; a blank white box shows for the first frame.
 */
@Composable
fun QrCodeImage(text: String, size: Dp = 240.dp, modifier: Modifier = Modifier) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = text) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val pixels = (size.value * 2).toInt().coerceIn(320, 1024)
                val hints = mapOf(
                    EncodeHintType.MARGIN to 1,
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                )
                val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, pixels, pixels, hints)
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
            .clip(RoundedCornerShape(16.dp))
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
                modifier = Modifier.size(size),
            )
        } else {
            Box(Modifier.size(size))
        }
    }
}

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
            Column(
                Modifier
                    .padding(horizontal = 32.dp)
                    .clip(WpGroupShape)
                    .background(Wp.Raised)
                    .clickableNoRipple {} // swallow taps on the card itself
                    .padding(horizontal = 22.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WpText("Scan to join", WpType.Title, Wp.Label)
                Spacer(Modifier.height(4.dp))
                WpText(
                    "Point the camera at this code, or type ${code.ifBlank { "the room code" }}.",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier
                        .pressScale(pressed, minScale = 0.94f)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(interactionSource = interaction, indication = null) { haptics.tap() },
                ) {
                    QrCodeImage(text = link, size = 220.dp)
                }
                Spacer(Modifier.height(18.dp))
                PrimaryButton("Done", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Opens the ZXing scanner after making sure camera permission was asked for. */
@Composable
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
