package mk.ry.redollars.ui.common

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import mk.ry.redollars.ui.chat.GlassFilter
import mk.ry.redollars.ui.chat.glassFinish

internal const val PopupReduction = 3

// Round outwards to avoid an unfiltered seam on odd window sizes.
internal fun popupPixels(px: Int): Int = (px + PopupReduction - 1) / PopupReduction

internal val LocalGlassEnabled = staticCompositionLocalOf { false }

// Material popups live in separate windows. Only materialize the backdrop when
// the popup enters composition, never for every message with a closed menu.
internal fun Modifier.popupGlass(shape: Shape, sampleChat: Boolean = true) = composed {
    val window = LocalActivity.current?.window
    if (!sampleChat || Build.VERSION.SDK_INT < 31 || window == null) {
        return@composed glassFinish(shape, filtered = false, popup = true) {}
    }
    val view = window.decorView
    val width = view.width
    val height = view.height
    val density = LocalDensity.current.density
    // A sheet can span the entire display. Blur at 1/3 resolution (1/9 of the pixels).
    val reduction = PopupReduction.toFloat()
    val filter = remember(density) { GlassFilter(density / reduction, 26.dp, 10f) }
    val layer = rememberGraphicsLayer()
    var image by remember(window, width, height) { mutableStateOf<ImageBitmap?>(null) }
    val origin = remember(window, width, height) {
        val xy = IntArray(2)
        view.getLocationOnScreen(xy)
        Offset(xy[0].toFloat(), xy[1].toFloat())
    }
    var position by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(window, width, height) {
        var active = true
        if (width > 0 && height > 0 && view.isAttachedToWindow) {
            // One reduced, memory-only frame of our own activity, excluding the
            // popup, keyboard and system UI. Never copy the login WebView.
            val bitmap = Bitmap.createBitmap((width / 5).coerceAtLeast(1),
                (height / 5).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(window, bitmap, { result ->
                    if (active && result == PixelCopy.SUCCESS) image = bitmap.asImageBitmap()
                }, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                // No backing surface during an activity transition. Use the tinted fallback.
            }
        }
        onDispose { active = false }
    }
    val frame = image
    onGloballyPositioned { position = it.positionOnScreen() - origin }
        .glassFinish(shape, filtered = frame != null, popup = true) {
            val offset = position
            if (frame != null && offset.x.isFinite() && offset.y.isFinite() && size.width >= 1 && size.height >= 1) {
                val bounds = IntSize(popupPixels(size.width.toInt()), popupPixels(size.height.toInt()))
                layer.renderEffect = filter.forSize(bounds)
                layer.record(size = bounds) {
                    drawImage(frame, dstOffset = (-offset / reduction).round(),
                        dstSize = IntSize(popupPixels(width), popupPixels(height)))
                }
                scale(reduction, pivot = Offset.Zero) { drawLayer(layer) }
            }
        }
}

@Composable
internal fun GlassMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalGlassEnabled.current) {
        DropdownMenu(expanded, onDismissRequest, content = content)
        return
    }
    val shape = RoundedCornerShape(24.dp)
    DropdownMenu(expanded, onDismissRequest, modifier = Modifier.popupGlass(shape),
        shape = shape, containerColor = Color.Transparent, tonalElevation = 0.dp,
        shadowElevation = 0.dp, content = content)
}

@Composable
internal fun GlassAlert(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    text: (@Composable () -> Unit)? = null,
    sampleChat: Boolean = true,
) {
    if (!LocalGlassEnabled.current) {
        AlertDialog(onDismissRequest, confirmButton, dismissButton = dismissButton, title = title, text = text)
        return
    }
    val shape = RoundedCornerShape(28.dp)
    AlertDialog(onDismissRequest, confirmButton, modifier = Modifier.popupGlass(shape, sampleChat),
        dismissButton = dismissButton, title = title, text = text, shape = shape,
        containerColor = Color.Transparent, tonalElevation = 0.dp)
}
