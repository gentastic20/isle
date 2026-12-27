package com.gentastic.isle.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur

/**
 * Liquid glass, always on, no screen capture -- ever.
 *
 * A third-party overlay cannot sample another app's pixels with
 * normal APIs, and screen capture (the old opt-in "true glass")
 * cost a consent sheet every session, a capture indicator,
 * a foreground service and a steady stream of frames to frost --
 * heat and battery for a ghostly double image. It is gone.
 *
 * What remains is the part that actually shows on the island: the
 * shell itself is BLACK (the island is never glass); glass is
 * the edge optics. This shader paints a strong neutral rim,
 * specular edge, inner refraction band, diagonal sheen and a hint
 * of chromatic dispersion over whatever shell/card is beneath it,
 * lit from a fixed top-left direction. Where the device supports
 * cross-window blur, Search additionally blurs the real backdrop
 * behind a translucent shell (see IslandService/GlassState); where
 * it does not (many Samsung builds), the black shell + this rim is
 * the look. In-app cards are translucent over our own saturated
 * gradient backdrop, so the glass reads clearly there.
 *
 * Efficiency is a design constraint, not an afterthought: ONE
 * rounded-box SDF evaluation per pixel, the rim normal derived
 * analytically from the same intermediate value (no finite-
 * difference taps), no backdrop sampling, no time input -- a
 * static shell redraws only when it morphs, is pressed, or its
 * intensity changes. Nothing here wakes per frame.
 */

// Liquid-glass AGSL. Premultiplied output (alpha = max(rgb)) so it
// composites cleanly over the opaque black shell or a translucent
// card. API 33+ only; API 31-32 gets a gradient fallback below.
private const val LIQUID_GLASS_AGSL = """
uniform float2 size;
uniform float radius;
uniform float intensity;
uniform float density;
uniform float press;

half4 main(float2 coord){
  float2 halfSize = size * 0.5;
  float2 p = coord - halfSize;
  float r = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
  // Single SDF evaluation; q is reused for the analytic normal.
  float2 q = abs(p) - halfSize + r;
  float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
  float coverage = smoothstep(1.0, -1.0, d);
  if (coverage <= 0.001) return half4(0.0);
  // Interior early-out: deep inside, rim/specular/dispersion are
  // all ~zero -- only the faint diagonal sheen remains. Skipping
  // the exp/pow chain for ~90% of a Search card's pixels is the
  // difference between glass and jank at 120Hz.
  float bandMax = clamp(min(size.x, size.y) * 0.32,
                        10.0 * density, 22.0 * density)
                * (1.0 + press * 0.35);
  if (d < -bandMax * 1.6) {
    float diagI = clamp(0.55 - (coord.x / size.x * 0.35
                                + coord.y / size.y * 0.65), 0.0, 1.0);
    float sheen = diagI * diagI * 0.06 * intensity
                * (1.0 + press * 0.5);
    return half4(float3(sheen), sheen);
  }
  // Analytic rounded-box normal (exact at the rim, where it
  // matters): radial in the corner-arc region (q both positive),
  // axis-aligned along the straight edges. Replaces the old four
  // extra SDF evaluations for a finite-difference gradient.
  float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
  float2 n = float2(0.0, s.y);
  if (q.x > 0.0 && q.y > 0.0) n = s * q / max(length(q), 0.001);
  else if (q.x > q.y) n = float2(s.x, 0.0);
  // Fixed light, top-left. No tilt sensor, no time: the highlight
  // never moves, so a still island costs zero redraws.
  float2 lightDir = float2(-0.55, -0.83);
  float band = clamp(min(size.x, size.y) * 0.32,
                     10.0 * density, 22.0 * density)
             * (1.0 + press * 0.35);
  float depth = clamp(-d / band, 0.0, 1.0);
  // Lens profile: circular-arc bend, strongest at rim, zero inside.
  float bend = 1.0 - sqrt(max(1.0 - (1.0 - depth) * (1.0 - depth), 0.0));
  float fresnel = bend * bend;
  float facing = max(dot(n, lightDir), 0.0);
  float counter = max(dot(n, -lightDir), 0.0);
  // Every edge catches some light (0.45 floor) so the whole rim
  // reads against black; the lit side is roughly twice as bright,
  // with a fainter counter-highlight opposite, like real glass.
  float lightAmt = 0.45 + 0.55 * facing + 0.25 * counter;
  // Neutral rim with subtle dispersion: per-channel rim bands
  // offset by <= ~1px, widest at grazing (side) edges. One exp;
  // the split channels are scalar multiples of the green band.
  float rimBand = exp(d / (band * 0.5));
  float splitK = exp(0.8 * density * (0.35 + 0.65 * abs(n.x))
                     / (band * 0.5));
  float3 rim = rimBand * float3(splitK, 1.0, 1.0 / splitK);
  float3 rgb = rim * lightAmt * (0.30 + 0.55 * fresnel);
  // Inner refraction band: light bent through the lens edge,
  // brightest just inside the rim, fading toward the centre.
  rgb += float3(exp(d / (band * 0.95)) * 0.17 * lightAmt);
  // Specular: tight highlight where the rim faces the light,
  // fainter opposite. One shared falloff band.
  float specBand = exp(d / (5.0 * density));
  float spec = pow(facing, 18.0) * specBand
             + pow(counter, 26.0) * specBand * 0.35;
  // Crisp specular edge line + a softer inner highlight just
  // inside it: the bright top edge that sells thickness.
  float edgeLine = smoothstep(1.6 * density, 0.0,
                              abs(d + 0.8 * density));
  float innerLine = smoothstep(1.4 * density, 0.0,
                               abs(d + 2.4 * density));
  rgb += float3(spec * 0.95
              + edgeLine * (0.28 + 0.62 * facing + 0.18 * counter)
              + innerLine * 0.20 * lightAmt);
  // Diagonal sheen from the lit corner, fresnel-weighted so it
  // hugs the rim on the shell and washes the card face in-app;
  // slight falloff toward the bottom for the thickness illusion.
  float diag = clamp(0.55 - (coord.x / size.x * 0.35
                             + coord.y / size.y * 0.65), 0.0, 1.0);
  rgb += float3(diag * diag * 0.13 * (0.45 + 0.55 * fresnel));
  rgb -= float3(smoothstep(0.78, 1.0, coord.y / size.y) * 0.04);
  // Press: glass swells (wider band above) and the rim brightens,
  // Gel press. Intensity scales the whole effect.
  rgb *= (1.0 + press * 0.5) * intensity;
  rgb = clamp(rgb, 0.0, 1.0);
  float alpha = max(max(rgb.r, rgb.g), rgb.b);
  return half4(rgb * coverage, alpha * coverage);
}
"""

/**
 * Liquid-glass rim overlay. Apply after the shell/card background
 * (and clip) in the modifier chain; it paints only rim/sheen, so
 * content drawn later stays crisp.
 *
 * @param time kept for interface stability; deliberately never
 *   read. The shader is time-invariant (fixed light, no orbiting
 *   highlight), so there is no frame clock to feed it -- see
 *   [rememberGlassTime].
 * @param radiusDp corner radius matching [shape] in dp; values
 *   larger than half the smaller side clamp, so 50f suits a pill.
 * @param intensity overall strength, 1f nominal (clamped 0..2).
 * @param press 0..1 gel-press amount; widens and brightens the rim.
 *
 * API 33+ uses a [RuntimeShader]; below that, a gradient sheen +
 * border in [shape].
 */
@Composable
fun Modifier.liquidGlass(
    time: () -> Float,
    radiusDp: Float,
    intensity: Float = 1f,
    shape: RoundedCornerShape,
    press: Float = 0f,
    // Deferred-read providers: when set, radius/press are read
    // inside drawBehind (draw phase) instead of composition, so
    // an animated shell radius / gel press redraws only the rim
    // and never recomposes the caller per frame.
    radiusProvider: (() -> Float)? = null,
    pressProvider: (() -> Float)? = null,
    hairlineDp: Float = 0.75f,
): Modifier {
    val strength = intensity.coerceIn(0f, 2f)
    if (Build.VERSION.SDK_INT < 33) {
        val a = (0.50f * strength).coerceIn(0f, 1f)
        return this
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.10f * strength.coerceIn(0f, 1f)),
                        Color.White.copy(alpha = 0.02f),
                        Color.White.copy(alpha = 0.05f * strength.coerceIn(0f, 1f)),
                    )
                ),
                shape,
            )
            .border(
                (hairlineDp.coerceIn(0.5f, 2.0f) *
                    strength.coerceIn(0.5f, 1.5f)).dp,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = a),
                        Color.White.copy(alpha = a * 0.3f),
                        Color.White.copy(alpha = a * 0.65f),
                    )
                ),
                shape,
            )
    }
    val shader = remember { RuntimeShader(LIQUID_GLASS_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }
    return this.drawBehind {
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("radius",
            (radiusProvider?.invoke() ?: radiusDp) * density)
        shader.setFloatUniform("intensity", strength)
        shader.setFloatUniform("density", density)
        shader.setFloatUniform("press",
            (pressProvider?.invoke() ?: press).coerceIn(0f, 1f))
        drawRect(brush = brush)
    }
}

// Siri-blob rim: AGSL shader painting a refractive rainbow edge.
// API 33+ only; below that callers fall back to a gradient border.
private const val RIM_AGSL = """
uniform float2 size;
uniform float time;
uniform float radius;
uniform float density;
float sdRoundBox(float2 p, float2 b, float r){
  float2 q = abs(p) - b + r;
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
half4 main(float2 coord){
  float2 half_ = size * 0.5;
  float2 p = coord - half_;
  float r = clamp(radius, 0.0, min(half_.x, half_.y));
  float d = sdRoundBox(p, half_, r);
  float rim = smoothstep(5.0 * density, 0.0, abs(d + 1.1 * density));
  float ang = atan(p.y, p.x) + time;
  float3 col = 0.5 + 0.5 * cos(ang + float3(0.0, 2.1, 4.2));
  float spec = smoothstep(2.2 * density, 0.0, abs(d + 0.4 * density)) * (0.5 + 0.5 * sin(ang * 2.0));
  float3 rgb = col * rim * 0.9 + float3(spec);
  return half4(rgb, rim);
}
"""

/**
 * Siri rainbow rim. [radiusDp] should match [shape]'s corner radius
 * (default 50f clamps to a pill); existing two-arg calls are unchanged.
 */
@Composable
fun Modifier.siriRim(time: Float, shape: RoundedCornerShape, radiusDp: Float = 50f): Modifier {
    if (Build.VERSION.SDK_INT < 33) {
        return this.border(
            2.dp,
            Brush.sweepGradient(
                listOf(
                    Color(0xFF64D2FF), Color(0xFFBF5AF2), Color(0xFFFF6482),
                    Color(0xFFFFD60A), Color(0xFF64D2FF),
                )
            ),
            shape,
        )
    }
    val shader = remember { RuntimeShader(RIM_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }
    return this.drawBehind {
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("radius", radiusDp * density)
        shader.setFloatUniform("density", density)
        drawRect(brush = brush)
    }
}

/** Glass time provider: deliberately NO frame clock. The liquid-
 * glass shader is time-invariant (fixed light; morphs/press drive
 * redraws through their own animations), so a clock would wake
 * every vsync forever to redraw an identical rim -- pure battery
 * drain in an always-on overlay. Kept as a provider so call sites
 * and a future time-driven rim (siriRim) need no reshaping. */
@Composable
fun rememberGlassTime(): () -> Float = { 0f }

/**
 * In-app liquid-glass card. Obvious on purpose: a translucent dark
 * fill (alpha ~0.4) so the saturated [GlassBackdrop] blobs show
 * through and shift as the list scrolls, full-strength liquid-
 * glass rim/sheen, a bright top edge with a fainter counter-edge
 * at the bottom, an inner highlight wash under the top edge, and
 * a soft shadow lifting it off the backdrop.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 28.dp,
    hairlineDp: Float = 0.75f,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    val time = rememberGlassTime()
    Box(
        modifier
            .shadow(
                elevation = 12.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.35f),
                spotColor = Color.Black.copy(alpha = 0.35f),
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    // Inner highlight just under the top edge, then
                    // translucent dark glass, deepening downward.
                    0f to Color.White.copy(alpha = 0.12f),
                    0.16f to Color(0xFF0A0E1A).copy(alpha = 0.34f),
                    1f to Color(0xFF05070F).copy(alpha = 0.42f),
                )
            )
            .liquidGlass(time = time, radiusDp = corner.value, intensity = 1.0f, shape = shape)
            .border(
                hairlineDp.coerceIn(0.5f, 2.0f).dp,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.55f),
                        Color.White.copy(alpha = 0.14f),
                        Color.White.copy(alpha = 0.32f),
                    )
                ),
                shape,
            )
            .padding(18.dp),
        content = content,
    )
}

/** Specular highlight sweep used on black island shell edges. */
fun shellRimBrush(): Brush = Brush.verticalGradient(
    listOf(
        Color.White.copy(alpha = 0.50f),
        Color.White.copy(alpha = 0.10f),
        Color.White.copy(alpha = 0.28f),
    )
)

/**
 * Rich, saturated backdrop so the translucent in-app glass has
 * colour to show through. Soft radial blobs (no hard circle
 * edges), spread so every card region sits over some colour;
 * drawn once per size change, static thereafter.
 */
@Composable
fun GlassBackdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier.background(
            Brush.linearGradient(
                listOf(Color(0xFF0A1230), Color(0xFF1D2B6B), Color(0xFF2E1450)),
                start = Offset.Zero, end = Offset(900f, 1600f),
            )
        ).drawBehind {
            val blob: (Color, Float, Float, Float, Float) -> Unit =
                { color, alpha, radiusFrac, cx, cy ->
                val center = Offset(size.width * cx, size.height * cy)
                val radius = size.width * radiusFrac
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(color.copy(alpha = alpha), color.copy(alpha = 0f)),
                        center = center, radius = radius,
                    ),
                    radius = radius, center = center,
                )
            }
            blob(Color(0xFF2E7CFF), 0.60f, 0.75f, 0.10f, 0.06f)  // blue, top-left
            blob(Color(0xFF9D4DFF), 0.55f, 0.70f, 0.95f, 0.30f)  // violet, right
            blob(Color(0xFFFF3D7F), 0.42f, 0.65f, 0.05f, 0.58f)  // pink, mid-left
            blob(Color(0xFF00D4C5), 0.36f, 0.60f, 0.55f, 0.72f)  // teal, centre-low
            blob(Color(0xFFFF8A00), 0.40f, 0.70f, 0.90f, 0.98f)  // orange, bottom-right
        },
        content = content,
    )
}

/**
 * Progressive scroll-edge blur, two-pass (the WhatsApp/system
 * look in the reference: content dissolves under the floating
 * chrome, strongest at the very edge, resolving to sharp).
 *
 * The old single pass -- one 28dp blur faded out with a
 * gradient alpha mask over the sharp page -- reads as a ghost
 * double image and bands visibly (Gen: "glitchy"). Real
 * progressive blur varies the RADIUS across the band. Two
 * backdrop passes approximate that: a strong blur masked to
 * the edge third, over a weaker blur masked across the whole
 * band, both with eased multi-stop masks, plus a faint dark
 * tint on the same ramp for legibility. Radius effectively
 * ramps 24 -> 8 -> 0 instead of alpha-fading one radius.
 *
 * [intensity] is read only in draw phase; at 0 nothing is
 * sampled. API < 33 / no backdrop: eased scrim fallback.
 * The band takes no touches.
 */
@Composable
fun ScrollEdgeBlur(
    backdrop: Backdrop?,
    top: Boolean,
    modifier: Modifier = Modifier,
    intensity: () -> Float,
) {
    val density = LocalDensity.current
    val strongPx = with(density) { 17.dp.toPx() }
    val weakPx = with(density) { 7.dp.toPx() }
    fun maskBrush(edgeFrac: Float, i: Float): Brush {
        // Eased ramp: near-full at the edge, dissolving by
        // edgeFrac of the band. Smoothstep-ish stops, no
        // linear segment to band against dark content.
        val stops = listOf(
            0f to 1f, 0.25f to 0.92f, 0.5f to 0.68f,
            0.75f to 0.34f, 0.9f to 0.12f, 1f to 0f)
        val mapped = stops.map { (f, a) ->
            val pos = if (top) f * edgeFrac else 1f - f * edgeFrac
            pos to Color.Black.copy(alpha = a * i)
        }.sortedBy { it.first }
        return Brush.verticalGradient(*mapped.toTypedArray())
    }
    @Composable
    fun BoxScope.Pass(blurPx: Float, edgeFrac: Float) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    val i = intensity().coerceIn(0f, 1f)
                    if (i <= 0.01f) return@drawWithContent
                    drawContent()
                    drawRect(brush = maskBrush(edgeFrac, i),
                        blendMode = BlendMode.DstIn)
                }
                .then(
                    if (backdrop != null && Build.VERSION.SDK_INT >= 33)
                        Modifier.drawBackdrop(
                            backdrop = backdrop,
                            shape = { RectangleShape },
                            effects = { blur(blurPx) },
                            highlight = { null }, shadow = { null },
                            onDrawSurface = {
                                drawRect(Color.Black.copy(alpha = 0.10f)) },
                        )
                    else Modifier.drawBehind {
                        drawRect(Brush.verticalGradient(
                            colorStops = if (top) arrayOf(
                                0f to Color.Black.copy(alpha = 0.92f),
                                0.55f to Color.Black.copy(alpha = 0.55f),
                                1f to Color.Transparent)
                            else arrayOf(
                                0f to Color.Transparent,
                                0.45f to Color.Black.copy(alpha = 0.55f),
                                1f to Color.Black.copy(alpha = 0.92f))))
                    }
                )
        )
    }
    Box(modifier) {
        Pass(weakPx, 1f)      // weak blur, whole band
        Pass(strongPx, 0.55f) // strong blur, edge half
        // Tint rides the full ramp for chrome legibility.
        Box(Modifier.matchParentSize().drawWithContent {
            val i = intensity().coerceIn(0f, 1f)
            if (i <= 0.01f) return@drawWithContent
            drawRect(brush = Brush.verticalGradient(
                colorStops = if (top) arrayOf(
                    0f to Color.Black.copy(alpha = 0.34f * i),
                    0.6f to Color.Black.copy(alpha = 0.12f * i),
                    1f to Color.Transparent)
                else arrayOf(
                    0f to Color.Transparent,
                    0.4f to Color.Black.copy(alpha = 0.12f * i),
                    1f to Color.Black.copy(alpha = 0.34f * i))))
        })
    }
}

/**
 * Capsule rim for floating chrome. Glass on: the refractive
 * rim/sheen layer plus a bright top hairline fading to a
 * fainter counter-edge at the bottom, so the capsule edge
 * catches light over any backdrop. Glass off: the same
 * hairline at flat strength only -- same geometry, no optics.
 * Paints over the surface beneath it and under later content,
 * so labels drawn after it stay crisp.
 */
@Composable
fun Modifier.capsuleRim(
    shape: RoundedCornerShape,
    radiusDp: Float,
    glass: Boolean,
    hairlineDp: Float = 0.75f,
): Modifier {
    val rim = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (glass) 0.55f else 0.16f),
            Color.White.copy(alpha = if (glass) 0.10f else 0.05f),
            Color.White.copy(alpha = if (glass) 0.32f else 0.10f),
        )
    )
    val time = rememberGlassTime()
    val base = if (glass) liquidGlass(time = time,
        radiusDp = radiusDp, intensity = 0.9f, shape = shape)
    else this
    return base.border(
        hairlineDp.coerceIn(0.5f, 2.0f).dp, rim, shape)
}
