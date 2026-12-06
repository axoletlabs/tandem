package com.axolet.tandem.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.axolet.tandem.sync.RoomSession
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Renders [text] as a QR code on a clean white tile.
 *
 * The bitmap is encoded once at a fixed pixel size with a four-module quiet zone, so the code
 * never runs into the tile edge (the "black boxes" look), and painted in one bulk
 * [Bitmap.setPixels] pass off the main thread.
 */
@Composable
fun QrCodeImage(
    text: String,
    size: Dp = 168.dp,
    modifier: Modifier = Modifier,
    contentDescription: String = "Room QR code",
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = text) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val hints = mapOf(
                    EncodeHintType.MARGIN to 4,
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
                contentDescription = contentDescription,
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

/** The invite view shared by the Together tab and the player's room sheet. */
@Composable
internal fun RoomInviteContent(room: RoomSession) {
    val context = LocalContext.current
    val link = remember(room.code, room.local, room.hostAddress, room.port) { joinLinkFor(room) }
    var copied by remember(link) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    val layout = LocalTandemLayout.current
    val instructions: @Composable () -> Unit = {
        RoomCode(room.code)
        WpText(
            if (room.local) "Guests need to be on the same Wi-Fi."
            else "Guests can also enter this code in Tandem.",
            WpType.Sub,
            Wp.SecondaryLabel,
            textAlign = TextAlign.Center,
        )
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin),
            contentAlignment = Alignment.Center,
        ) {
            val qrSize = if (layout.short) 132.dp else 176.dp
            if (layout.landscape && maxWidth >= 344.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    QrCodeImage(text = link, size = qrSize)
                    Column(
                        Modifier.weight(1f).padding(start = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { instructions() }
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    QrCodeImage(text = link, size = qrSize)
                    Spacer(Modifier.height(12.dp))
                    instructions()
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        InsetGroup {
            GroupRow(onClick = { copied = copyRoomInvite(context, "Room link", link) }) {
                RoomRowIcon(if (copied) WpIcons.Check else WpIcons.Copy)
                WpText(if (copied) "Copied" else "Copy link", WpType.Body, Wp.Accent)
            }
        }
    }
}

/** Mark room credentials as sensitive so Android can hide them in clipboard previews. */
internal fun copyRoomInvite(context: Context, label: String, text: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
    }
    return runCatching { clipboard.setPrimaryClip(clip) }.isSuccess
}

/** Requests camera access before opening the room scanner. */
@Composable
internal fun rememberQrScanLauncher(
    onResult: (String) -> Unit,
    onDenied: () -> Unit,
    onEnterCode: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        when (result.resultCode) {
            Activity.RESULT_OK -> result.data?.getStringExtra(Intent.EXTRA_TEXT)?.let(onResult)
            RoomScannerActivity.EnterCodeResult -> onEnterCode()
            else -> Unit
        }
    }
    val intent = remember(context) { Intent(context, RoomScannerActivity::class.java) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scanLauncher.launch(intent) else onDenied()
    }
    return remember(context, intent, scanLauncher, permissionLauncher) {
        {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) scanLauncher.launch(intent) else permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
}
