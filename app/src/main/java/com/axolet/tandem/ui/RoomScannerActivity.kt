package com.axolet.tandem.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.axolet.tandem.sync.JoinLinks
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory

private const val ScanMargin = 0.08

/** Keeps the camera lifecycle independent of playback and Together. */
class RoomScannerActivity : ComponentActivity() {
    private lateinit var preview: BarcodeView
    private var scanning = false
    private var previewReady by mutableStateOf(false)
    private var cameraFailed by mutableStateOf(false)
    private var invalidCode by mutableStateOf(false)
    private var torchOn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.BLACK),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.BLACK),
        )
        preview = BarcodeView(this).apply {
            setUseTextureView(true)
            setMarginFraction(ScanMargin)
            decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            addStateListener(object : CameraPreview.StateListener {
                override fun previewSized() = Unit
                override fun previewStarted() { previewReady = scanning }
                override fun previewStopped() { previewReady = false }
                override fun cameraClosed() = Unit
                override fun cameraError(error: Exception) {
                    if (scanning) cameraFailed = true
                }
            })
            decodeContinuous { result ->
                if (!scanning || isFinishing) return@decodeContinuous
                val raw = result.text.orEmpty().trim()
                if (JoinLinks.parse(raw) == null) {
                    invalidCode = true
                } else {
                    stopDecoding()
                    setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_TEXT, raw))
                    finish()
                }
            }
        }
        val hasFlash = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
        setContent {
            ScannerScreen(
                preview = preview,
                previewReady = previewReady,
                cameraFailed = cameraFailed,
                invalidCode = invalidCode,
                torchOn = torchOn,
                onTorch = if (hasFlash && previewReady) {
                    {
                        torchOn = !torchOn
                        preview.setTorch(torchOn)
                    }
                } else null,
                onClose = { finish() },
                onEnterCode = {
                    setResult(EnterCodeResult)
                    finish()
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cameraFailed = true
            return
        }
        cameraFailed = false
        scanning = true
        preview.resume()
    }

    override fun onPause() {
        scanning = false
        if (torchOn) {
            preview.setTorch(false)
            torchOn = false
        }
        preview.pause()
        super.onPause()
    }

    companion object {
        internal const val EnterCodeResult = Activity.RESULT_FIRST_USER
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScannerScreen(
    preview: BarcodeView,
    previewReady: Boolean,
    cameraFailed: Boolean,
    invalidCode: Boolean,
    torchOn: Boolean,
    onTorch: (() -> Unit)?,
    onClose: () -> Unit,
    onEnterCode: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().background(Wp.Canvas).windowInsetsPadding(WindowInsets.safeDrawing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.size(WpMetrics.MinTouch))
            WpText(
                "Scan room QR code",
                WpType.Title,
                modifier = Modifier.weight(1f).semantics { heading() },
                textAlign = TextAlign.Center,
            )
            IconButtonPlain(
                icon = WpIcons.Xmark,
                contentDescription = "Close scanner",
                tint = Wp.Label,
                onClick = onClose,
                modifier = Modifier.clip(CircleShape).background(Wp.Group),
                size = WpMetrics.MinTouch,
                glyph = 18.dp,
                tooltip = "Close",
            )
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val sideBySide = maxWidth >= 600.dp && maxWidth > maxHeight + 80.dp
            val viewport = minOf(
                (maxWidth - 40.dp).coerceAtLeast(0.dp),
                maxHeight * if (sideBySide) 0.84f else 0.53f,
                360.dp,
            )
            val controlWidth = if (sideBySide) minOf(320.dp, maxWidth - viewport - 64.dp) else minOf(420.dp, maxWidth - 32.dp)
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    maxItemsInEachRow = if (sideBySide) 2 else 1,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(viewport).clip(WpGroupShape).background(Wp.Group),
                        contentAlignment = Alignment.Center,
                    ) {
                        AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
                        if (cameraFailed) {
                            Box(Modifier.fillMaxSize().background(Wp.Group))
                        } else {
                            ScanFrame(Modifier.fillMaxSize())
                        }
                        if (!previewReady || cameraFailed) {
                            Icon(WpIcons.Qr, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(36.dp))
                        }
                    }
                    Column(
                        Modifier.width(controlWidth.coerceAtLeast(0.dp)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        WpText(
                            when {
                                cameraFailed -> "Camera unavailable. Enter the room code instead."
                                invalidCode -> "That QR code isn’t a Tandem invite."
                                !previewReady -> "Starting camera…"
                                else -> "Fit the host’s room QR code inside the frame."
                            },
                            WpType.Sub,
                            Wp.SecondaryLabel,
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            textAlign = TextAlign.Center,
                        )
                        if (onTorch != null) {
                            CircleIconButton(
                                icon = WpIcons.Flashlight,
                                contentDescription = if (torchOn) "Turn flashlight off" else "Turn flashlight on",
                                onClick = onTorch,
                                modifier = Modifier.background(if (torchOn) Wp.AccentPressed else Wp.Group, CircleShape),
                                size = WpMetrics.MinTouch,
                                tooltip = if (torchOn) "Turn flashlight off" else "Turn flashlight on",
                            )
                        }
                        QuietButton("Enter code instead", onClick = onEnterCode)
                    }
                }
            }
        }
    }
}

/** Draws brackets at the same crop boundary used by the decoder. */
@Composable
private fun ScanFrame(modifier: Modifier) {
    Canvas(modifier) {
        val inset = size.minDimension * ScanMargin.toFloat()
        val end = size.width - inset
        val bottom = size.height - inset
        val shade = Wp.Canvas.copy(alpha = 0.36f)
        drawRect(shade, size = Size(size.width, inset))
        drawRect(shade, Offset(0f, bottom), Size(size.width, inset))
        drawRect(shade, Offset(0f, inset), Size(inset, bottom - inset))
        drawRect(shade, Offset(end, inset), Size(inset, bottom - inset))

        val length = minOf(28.dp.toPx(), (end - inset) / 2f)
        for (x in listOf(inset, end - length)) {
            for (y in listOf(inset, bottom - length)) {
                clipRect(x - 2.dp.toPx(), y - 2.dp.toPx(), x + length + 2.dp.toPx(), y + length + 2.dp.toPx()) {
                    drawRoundRect(
                        Wp.Label,
                        topLeft = Offset(inset, inset),
                        size = Size(end - inset, bottom - inset),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(width = 3.dp.toPx()),
                    )
                }
            }
        }
    }
}
