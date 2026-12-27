package mk.ry.redollars.ui.chat

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

private val Margin = 8.dp
private val Top = 4.dp
private val Bottom = 8.dp
private val Radius = 32.dp
private val RowHeight = 72.dp
internal val GlassVerticalSpace = Top + Bottom

/** null ChatGlass = classic bar; null backdrop = lightweight, no GPU filtering. */
internal class ChatGlass(val backdrop: GraphicsLayer?, val upper: GraphicsLayer?) {
    var upperHeight by mutableIntStateOf(0)
    val overlap = if (backdrop == null) 0.dp else RowHeight + GlassVerticalSpace
}

@Composable
internal fun rememberChatGlass(enabled: Boolean, mini: Boolean): ChatGlass? {
    if (!enabled) return null
    val layer = if (Build.VERSION.SDK_INT >= 31) rememberGraphicsLayer() else null
    val upper = if (mini && Build.VERSION.SDK_INT >= 31) rememberGraphicsLayer() else null
    return remember(layer, upper) { ChatGlass(layer, upper) }
}

// The layout extension and the reverse list's bottom content padding cancel out.
// Record the narrow strip on the LIST side: an IME resize can move the composer
// without redrawing its contents, but always relays out the list.
@Composable
internal fun Modifier.glassSource(glass: ChatGlass?, state: LazyListState): Modifier {
    val backdrop = glass?.backdrop ?: return this
    if (Build.VERSION.SDK_INT < 31) return this
    val list = rememberGraphicsLayer()
    val density = LocalDensity.current
    val filter = remember(density) { GlassFilter(density.density) }
    val upperFilter = if (glass.upper != null) remember(density) { GlassFilter(density.density) } else null
    val surface = MaterialTheme.colorScheme.surface
    return layout { measurable, constraints ->
        val extra = glass.overlap.roundToPx() + glass.upperHeight
        val child = measurable.measure(constraints.offset(vertical = extra))
        layout(child.width, child.height - extra) { child.place(0, -glass.upperHeight) }
    }.drawWithContent {
        list.record { this@drawWithContent.drawContent() }
        drawLayer(list)

        // Never capture controls or the IME. Limit filtering to one row even with
        // a multiline draft, replies, or the entire smiley panel open.
        // Android 12 can reuse a filtered display list when only its children move.
        // Read layoutInfo in draw (never composition) to invalidate the strip on scroll.
        val viewport = if (Build.VERSION.SDK_INT <= 32) state.layoutInfo.viewportSize else list.size
        val x = Margin.roundToPx()
        // Resolve dp before nested GraphicsLayer.record. Its draw scope can
        // delegate density back to itself, overflowing the UI thread stack.
        val topInsetPx = Top.roundToPx()
        val y = viewport.height - glass.overlap.roundToPx() + topInsetPx
        val width = viewport.width - 2 * x
        val upper = glass.upper
        val upperHeight = glass.upperHeight - GlassVerticalSpace.roundToPx()
        if (upper != null && upperFilter != null && width > 0 && upperHeight > 0) {
            val topSize = IntSize(width, upperHeight)
            upper.renderEffect = upperFilter.forSize(topSize)
            upper.record(size = topSize) {
                drawRect(surface)
                translate(-x.toFloat(), -topInsetPx.toFloat()) { drawLayer(list) }
            }
        }
        if (width > 0) {
            val strip = IntSize(width, RowHeight.roundToPx())
            backdrop.renderEffect = filter.forSize(strip)
            backdrop.record(size = strip) {
                drawRect(surface)
                translate(-x.toFloat(), -y.toFloat()) { drawLayer(list) }
            }
        }
    }
}

@Composable
internal fun Modifier.glassPanel(glass: ChatGlass?, mini: Boolean = false): Modifier {
    if (glass == null) return this
    val layer = if (mini) glass.upper else glass.backdrop
    val measured = if (mini && layer != null) onSizeChanged { glass.upperHeight = it.height } else this
    return measured.padding(start = Margin, end = Margin, top = Top, bottom = Bottom)
        .glassFinish(RoundedCornerShape(Radius), layer != null, fadeBelowRow = !mini) {
            layer?.let { drawLayer(it) }
        }
}

// Avoid a dark halo on pale surfaces and a second shadow in popup windows.
internal fun useGlassShadow(light: Boolean, popup: Boolean) = !light && !popup

@Composable
internal fun Modifier.glassFinish(
    shape: Shape,
    filtered: Boolean,
    fadeBelowRow: Boolean = false,
    popup: Boolean = false,
    background: DrawScope.() -> Unit,
): Modifier {
    val colors = MaterialTheme.colorScheme
    var target by remember { mutableFloatStateOf(.23f) }
    val gleam = animateFloatAsState(target, label = "glass highlight")
    var heightFraction by remember { mutableFloatStateOf(0f) }
    val gleamY = animateFloatAsState(heightFraction, label = "glass highlight height")
    val light = colors.surface.luminance() > .5f
    val rim = remember(colors) {
        if (light) Brush.linearGradient(
            listOf(Color.White, colors.primary.copy(.11f), Color.White.copy(.8f),
                colors.primary.copy(.16f), Color.White),
        ) else Brush.linearGradient(
            listOf(Color.White.copy(.87f), colors.primary.copy(.26f), Color.White.copy(.1f),
                colors.primary.copy(.42f), Color.White.copy(.72f)),
        )
    }
    return (if (useGlassShadow(light, popup)) shadow(6.dp, shape) else this)
        .clip(shape)
        .border(1.dp, rim, shape)
        .pointerInput(Unit) {
            // Observe without consuming gestures from the text field or buttons.
            awaitPointerEventScope {
                while (true) {
                    val touch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull()
                    if (popup) heightFraction = if (touch != null && touch.pressed)
                        (touch.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f) else 0f
                    target = if (touch != null && touch.pressed)
                        (touch.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) else .23f
                }
            }
        }
        .drawWithCache {
            val tint = if (!filtered) .94f else if (popup) .81f else if (light) .65f else .55f
            val base = colors.surface.copy(tint)
            val row = RowHeight.toPx()
            val wash = Brush.verticalGradient(
                listOf(colors.primary.copy(if (light) .075f else .14f), colors.surface.copy(.03f), colors.primary.copy(.1f)),
                endY = size.height.coerceAtLeast(1f),
            )
            val fade = if (fadeBelowRow && size.height > row + 1f) Brush.verticalGradient(
                listOf(Color.Transparent, colors.surface), startY = row * .55f, endY = row,
            ) else null
            val glint = Brush.radialGradient(
                listOf(Color.White.copy(.21f), Color.Transparent),
                center = Offset.Zero, radius = 104.dp.toPx(),
            )
            onDrawWithContent {
                background()
                drawRect(base)
                fade?.let { drawRect(it) }
                drawRect(wash)
                // Move the light, keeping the shader and its resources cached.
                translate(left = size.width * gleam.value, top = size.height * gleamY.value) {
                    val r = 104.dp.toPx()
                    drawRect(glint, topLeft = Offset(-r, -r), size = androidx.compose.ui.geometry.Size(2 * r, 2 * r))
                }
                drawContent()
            }
        }
}

/** Reuse native filters across scroll and keyboard animation frames. */
@RequiresApi(31)
internal class GlassFilter(private val density: Float, private val radius: Dp = Radius, private val blurDp: Float = 4f) {
    private fun createBlur() = android.graphics.RenderEffect.createBlurEffect(
        blurDp * density, blurDp * density, android.graphics.Shader.TileMode.CLAMP,
    )
    private val blur = createBlur()
    private var size = IntSize.Zero
    private var effect = blur.asComposeRenderEffect()
    private var alternate = if (Build.VERSION.SDK_INT <= 32) createBlur().asComposeRenderEffect() else null

    fun forSize(strip: IntSize): RenderEffect {
        if (Build.VERSION.SDK_INT < 33) {
            // Re-recording alone leaves a stale filtered texture on Android 12.
            // Switch between identical filters to invalidate it without allocating per frame.
            val next = checkNotNull(alternate)
            alternate = effect
            effect = next
        } else if (size != strip) {
            size = strip
            effect = runCatching { refract(strip) }.getOrDefault(blur).asComposeRenderEffect()
        }
        return effect
    }

    @RequiresApi(33)
    private fun refract(strip: IntSize): android.graphics.RenderEffect {
        // Signed distance to the rounded rim. Bend samples along its inward
        // normal, leaving the central area undistorted. No per-frame bitmaps.
        val shader = android.graphics.RuntimeShader(
            """
            uniform shader backdrop;
            uniform float2 extent;
            uniform float radius;
            uniform float scale;
            half4 main(float2 p) {
                float2 delta = p - extent;
                float2 q = abs(delta) - (extent - radius);
                float2 corner = max(q, float2(0.0));
                float len = length(corner);
                float d = radius - len - min(max(q.x, q.y), 0.0);
                float2 normal = len > 0.001 ? corner / len :
                    (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
                normal *= sign(delta);
                float edge = 1.0 - smoothstep(0.0, 14.0 * scale, d);
                float2 uv = p - normal * (8.0 * scale * edge);
                return backdrop.eval(uv);
            }
            """.trimIndent(),
        )
        shader.setFloatUniform("extent", strip.width * .5f, strip.height * .5f)
        shader.setFloatUniform("radius", minOf(radius.value * density, strip.width * .5f, strip.height * .5f))
        shader.setFloatUniform("scale", density)
        return android.graphics.RenderEffect.createChainEffect(
            android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "backdrop"), blur,
        )
    }
}
