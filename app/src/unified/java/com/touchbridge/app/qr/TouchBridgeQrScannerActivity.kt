package com.touchbridge.app.qr

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.ui.theme.TouchBridgeColors
import com.touchbridge.app.ui.theme.TouchBridgeTheme

/**
 * Portrait-first Weave QR scanner with real live camera preview, rounded purple
 * corner indicators (no red laser line), flashlight toggle, duplicate-scan guard,
 * and manual-setup fallback.
 */
class TouchBridgeQrScannerActivity : ComponentActivity() {
    private var barcodeView: DecoratedBarcodeView? = null
    private var resultHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val hasFlash = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)

        setContent {
            TouchBridgeTheme(themeMode = ThemeMode.DARK) {
                var torchOn by remember { mutableStateOf(false) }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(TouchBridgeColors.DarkBackground),
                ) {
                    // Full-bleed live camera preview (ZXing default red-line viewfinder hidden)
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            DecoratedBarcodeView(ctx).apply {
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                // Strictly QR codes only — avoids stray 1D barcode hits
                                this.barcodeView.decoderFactory =
                                    DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
                                // Hide default status text and red-laser viewfinder
                                statusView?.visibility = View.GONE
                                viewFinder?.visibility = View.GONE
                                decodeContinuous(
                                    object : BarcodeCallback {
                                        override fun barcodeResult(result: BarcodeResult?) {
                                            val text = result?.text?.trim().orEmpty()
                                            if (text.isEmpty() || resultHandled) return
                                            resultHandled = true
                                            pause()
                                            val data = Intent().putExtra(EXTRA_QR_PAYLOAD, text)
                                            setResult(Activity.RESULT_OK, data)
                                            finish()
                                        }

                                        override fun possibleResultPoints(
                                            resultPoints: MutableList<ResultPoint>?,
                                        ) = Unit
                                    },
                                )
                                this@TouchBridgeQrScannerActivity.barcodeView = this
                                resume()
                            }
                        },
                    )

                    // Subtle dark scrim with clear square QR cutout + purple corner brackets
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(alpha = 0.99f),
                    ) {
                        val side = size.minDimension * 0.68f
                        val left = (size.width - side) / 2f
                        val top = (size.height - side) * 0.42f
                        drawRect(color = Color.Black.copy(alpha = 0.56f))
                        drawRoundRect(
                            color = Color.Transparent,
                            topLeft = Offset(left, top),
                            size = Size(side, side),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(28f, 28f),
                            blendMode = BlendMode.Clear,
                        )

                        val cornerLen = side * 0.16f
                        val stroke = Stroke(width = 10f, cap = StrokeCap.Round)
                        val accent = TouchBridgeColors.DarkPrimary
                        // Top-left
                        drawLine(accent, Offset(left, top + cornerLen), Offset(left, top + 16f), stroke.width, StrokeCap.Round)
                        drawLine(accent, Offset(left + 16f, top), Offset(left + cornerLen, top), stroke.width, StrokeCap.Round)
                        // Top-right
                        drawLine(accent, Offset(left + side - cornerLen, top), Offset(left + side - 16f, top), stroke.width, StrokeCap.Round)
                        drawLine(accent, Offset(left + side, top + 16f), Offset(left + side, top + cornerLen), stroke.width, StrokeCap.Round)
                        // Bottom-left
                        drawLine(accent, Offset(left, top + side - cornerLen), Offset(left, top + side - 16f), stroke.width, StrokeCap.Round)
                        drawLine(accent, Offset(left + 16f, top + side), Offset(left + cornerLen, top + side), stroke.width, StrokeCap.Round)
                        // Bottom-right
                        drawLine(accent, Offset(left + side - cornerLen, top + side), Offset(left + side - 16f, top + side), stroke.width, StrokeCap.Round)
                        drawLine(accent, Offset(left + side, top + side - cornerLen), Offset(left + side, top + side - 16f), stroke.width, StrokeCap.Round)
                    }

                    // Top bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .safeDrawingPadding()
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .align(Alignment.TopCenter),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                setResult(Activity.RESULT_CANCELED)
                                finish()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = Color.White,
                            )
                        }
                        Text(
                            text = "Scan QR code",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }

                    // Bottom instructions + Flashlight & Manual setup pills
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .safeDrawingPadding()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 24.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            text = "Position the other device's QR code inside the frame.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TouchBridgeColors.DarkPrimaryText,
                            textAlign = TextAlign.Center,
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (hasFlash) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = if (torchOn) TouchBridgeColors.DarkPrimary else TouchBridgeColors.DarkElevatedSurface.copy(alpha = 0.92f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable {
                                            torchOn = !torchOn
                                            if (torchOn) barcodeView?.setTorchOn() else barcodeView?.setTorchOff()
                                        },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Star,
                                            contentDescription = "Toggle flashlight",
                                            tint = if (torchOn) TouchBridgeColors.DarkBackground else Color.White,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Text(
                                            text = if (torchOn) "Light on" else "Flashlight",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (torchOn) TouchBridgeColors.DarkBackground else Color.White,
                                        )
                                    }
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = TouchBridgeColors.DarkElevatedSurface.copy(alpha = 0.92f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable {
                                        setResult(RESULT_MANUAL_FALLBACK)
                                        finish()
                                    },
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Manual setup",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = "Manual setup",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                    )
                                }
                            }
                        }

                        Text(
                            text = "Open Share this device on the other phone or tablet to display its QR code.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TouchBridgeColors.DarkSecondaryText,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resultHandled = false
        barcodeView?.resume()
    }

    override fun onPause() {
        barcodeView?.pause()
        super.onPause()
    }

    companion object {
        const val EXTRA_QR_PAYLOAD = "extra_qr_payload"
        const val RESULT_MANUAL_FALLBACK = Activity.RESULT_FIRST_USER + 10
    }
}
