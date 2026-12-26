package com.gentastic.isle.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Liquid glass, two tiers:
 *  - Default: neutral AGSL rim/specular over the black shell (like
 *    Apple's island, which is never glass itself). A third-party
 *    overlay cannot sample another app's pixels with normal APIs.
 *  - Opt-in TRUE glass: GlassCaptureService (MediaProjection,
 *    consent per session) feeds real backdrop pixels of the top
 *    strip; this shader then frosts (multi-tap blur), refracts
 *    (SDF-normal offset, strongest at the rim) and disperses
 *    (per-channel split) the actual backdrop, Apple-style.
 * In-app cards sit over our own gradient backdrop either way.
 */

// Liquid-glass AGSL: SDF rounded-box rim with refraction bands sampled
// per channel at SDF offsets (chromatic dispersion, widest at grazing
// angles), an orbiting specular highlight + travelling perimeter glint
// driven by [time], and an inner glow that decays from the edge.
// Output is premultiplied (alpha >= max(rgb)) so it composites cleanly
// over the opaque black shell or a translucent card. API 33+ only.
private const val LIQUID_GLASS_AGSL = """
uniform float2 size;
uniform float time;
uniform float radius;
uniform float intensity;
uniform float density;
uniform float2 light;
uniform float press;
uniform shader backdrop;
uniform float useBackdrop;
uniform float2 backdropOrigin;
uniform float backdropScale;
uniform float2 backdropSize;
uniform float glassAlpha;
uniform float backdropTint;

float sdRoundBox(float2 p, float2 b, float r){
  float2 q = abs(p) - b + r;
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

// Apple liquid glass, as close as an overlay can get: the island
// shell itself is BLACK (Apple's island is never glass); glass is
// the edge optics -- lensing strongest at the rim, a 1px specular
// rim lit from top-left with a fainter counter-highlight, darker
// outer edge for separation, chromatic aberration <= 1px at the
// rim only, soft inner shadow at the bottom. No rainbow body:
// v0.6's aurora fill was the cheap imitation. Light direction is
// fed from device tilt (service accelerometer), so highlights
// shift as the phone moves, like Apple's movement-reactive rim.
// Real backdrop pixels enter two ways: cross-window blur-behind
// in Search (blur only, off on many Samsung builds), or the
// opt-in MediaProjection capture (useBackdrop=1) sampled below
// with frost + refraction + dispersion -- true liquid glass.
// Frosted sample of the captured backdrop: 13 taps in a disc,
// per-channel refraction offset along the SDF normal (dispersion
// widest at the rim), saturation/vibrancy lift like Apple's.
float3 sampleGlass(float2 base, float2 n, float bend){
  float refractPx = bend * 16.0 * density;
  float splitPx = bend * 1.6 * density;
  float blurPx = (5.0 + 7.0 * bend) * density * backdropScale;
  float3 acc = float3(0.0);
  float wsum = 0.0;
  for (int i = 0; i < 13; i++){
    float ang = float(i) * 2.39996;
    float rad = (i == 0) ? 0.0 : blurPx * (0.45 + 0.55 * fract(float(i) * 0.618));
    float2 tap = float2(cos(ang), sin(ang)) * rad;
    float2 c = base + tap;
    float2 cr = clamp(c + n * (refractPx + splitPx) * backdropScale,
                      float2(0.0), backdropSize - 1.0);
    float2 cg = clamp(c + n * refractPx * backdropScale,
                      float2(0.0), backdropSize - 1.0);
    float2 cb = clamp(c + n * (refractPx - splitPx) * backdropScale,
                      float2(0.0), backdropSize - 1.0);
    float w = (i == 0) ? 2.0 : 1.0;
    acc += float3(backdrop.eval(cr).r, backdrop.eval(cg).g,
                  backdrop.eval(cb).b) * w;
    wsum += w;
  }
  float3 col = acc / wsum;
  float lum = dot(col, float3(0.299, 0.587, 0.114));
  col = mix(float3(lum), col, 1.25);
  return clamp(col, 0.0, 1.0);
}
half4 main(float2 coord){
  float2 halfSize = size * 0.5;
  float2 p = coord - halfSize;
  float r = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
  float d = sdRoundBox(p, halfSize, r);
  float coverage = smoothstep(1.0, -1.0, d);
  if (coverage <= 0.001) return half4(0.0);
  float e = 1.0;
  float2 grad = float2(
    sdRoundBox(p + float2(e, 0.0), halfSize, r) - sdRoundBox(p - float2(e, 0.0), halfSize, r),
    sdRoundBox(p + float2(0.0, e), halfSize, r) - sdRoundBox(p - float2(0.0, e), halfSize, r));
  float2 n = grad / max(length(grad), 0.001);
  float2 lightDir = light / max(length(light), 0.001);
  float band = clamp(min(size.x, size.y) * 0.30, 8.0 * density, 20.0 * density);
  float depth = clamp(-d / band, 0.0, 1.0);
  // Lens profile: circular-arc bend, strongest at rim, zero inside.
  float bend = 1.0 - sqrt(max(1.0 - (1.0 - depth) * (1.0 - depth), 0.0));
  float fresnel = bend * bend;
  // Neutral rim light, dispersion split <= ~1px, grazing-weighted.
  float split = 0.65 * density * (0.3 + 0.7 * abs(n.x));
  float rimBand = exp(d / (band * 0.55));
  float facing = 0.35 + 0.65 * max(dot(n, lightDir), 0.0);
  float3 rim = float3(
    exp((d + split) / (band * 0.55)),
    rimBand,
    exp((d - split) / (band * 0.55))) * facing;
  float3 rgb = rim * 0.30 * fresnel + float3(rimBand * 0.10);
  // Inner refraction band: light bent through the lens edge,
  // brightest just inside the rim, fading to black centre.
  rgb += float3(exp(d / (band * 0.9)) * 0.10 * facing);
  // Specular: tight highlight where rim faces light, faint opposite.
  float spec = pow(max(dot(n, lightDir), 0.0), 22.0) * exp(d / (4.5 * density))
             + pow(max(dot(n, -lightDir), 0.0), 30.0) * exp(d / (4.0 * density)) * 0.30;
  // Crisp 1px specular edge line + darker separation edge just inside.
  float edgeLine = smoothstep(1.5 * density, 0.0, abs(d + 0.7 * density));
  rgb += float3(spec * 1.15 + edgeLine * (0.16 + 0.55 * facing));
  // Top sheen, bottom inner shadow: thickness illusion.
  rgb += float3(smoothstep(0.45, 0.0, coord.y / size.y) * 0.085 * (0.6 + 0.4 * fresnel));
  rgb -= float3(smoothstep(0.75, 1.0, coord.y / size.y) * 0.05);
  // Press: glass swells and rim brightens (Apple gel press).
  rgb *= (1.0 + press * 0.55) * intensity;
  rgb = clamp(rgb, 0.0, 1.0);
  if (useBackdrop > 0.5){
    // TRUE glass: frosted, refracted real backdrop under the rim.
    // Centre bend=0 samples straight through (tinted dark, so the
    // island stays near-black like Apple's); the rim bends the
    // surrounding backdrop inward with dispersion.
    float2 base = backdropOrigin + coord * backdropScale;
    float3 glass = sampleGlass(base, n, bend) * backdropTint;
    float3 col = clamp(glass + rgb, 0.0, 1.0);
    float a = clamp(glassAlpha + max(max(rgb.r, rgb.g), rgb.b),
                    0.0, 1.0);
    return half4(col * a * coverage, a * coverage);
  }
  float alpha = clamp(max(max(rgb.r, rgb.g), rgb.b), 0.0, 1.0);
  return half4(rgb * coverage, alpha * coverage);
}
"""

/**
 * Realtime liquid-glass rim overlay. Apply after the shell background
 * (and clip) in the modifier chain; it paints only the rim/glow, so
 * content drawn later stays crisp.
 *
 * @param time provider of monotonic seconds; drives the orbiting
 *   specular, travelling glint and refraction-ring motion. Read
 *   inside drawBehind, so a frame-clock value invalidates drawing
 *   only, never composition.
 * @param radiusDp corner radius matching [shape] in dp; values larger
 *   than half the smaller side clamp, so 50f suits a pill.
 * @param intensity overall strength, 1f nominal (clamped to 0..2).
 *
 * API 33+ uses a [RuntimeShader]; below that it falls back to a
 * gradient border in [shape].
 */
@Composable
fun Modifier.liquidGlass(
    time: () -> Float,
    radiusDp: Float,
    intensity: Float = 1f,
    shape: RoundedCornerShape,
    press: Float = 0f,
    // True-glass backdrop: shell top-left in dp from screen top-left.
    // Null (default) = rim-only glass. When set and a captured frame
    // exists, the shader refracts the real backdrop.
    backdropOriginDp: Offset? = null,
    glassAlpha: Float = 0.65f,
    backdropTint: Float = 0.6f,
): Modifier {
    val strength = intensity.coerceIn(0f, 2f)
    if (Build.VERSION.SDK_INT < 33) {
        val a = (0.55f * strength).coerceIn(0f, 1f)
        return this.border(
            (1.5f * strength.coerceIn(0.5f, 1.5f)).dp,
            Brush.verticalGradient(
                listOf(Color.White.copy(alpha = a), Color.White.copy(alpha = a * 0.25f),
                    Color.White.copy(alpha = a * 0.6f))
            ),
            shape,
        )
    }
    val shader = remember { RuntimeShader(LIQUID_GLASS_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }
    // Cache the BitmapShader per captured frame (frames land ~15fps;
    // allocating one per draw would churn). 1x1 placeholder keeps
    // the shader input bound when true glass is off.
    val frameShader = remember { arrayOfNulls<Any>(2) } // bitmap, shader
    return this.drawBehind {
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("time", time())
        shader.setFloatUniform("radius", radiusDp * density)
        shader.setFloatUniform("intensity", strength)
        shader.setFloatUniform("density", density)
        shader.setFloatUniform("light",
            com.gentastic.isle.data.GlassState.lightX,
            com.gentastic.isle.data.GlassState.lightY)
        shader.setFloatUniform("press", press)
        // Snapshot read in draw phase: a new captured frame
        // invalidates drawing only, never composition.
        val frame = if (backdropOriginDp != null)
            com.gentastic.isle.data.GlassState.frameState.value else null
        if (frame != null && !frame.isRecycled) {
            if (frameShader[0] !== frame) {
                frameShader[0] = frame
                frameShader[1] = BitmapShader(frame,
                    Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            val scale = com.gentastic.isle.data.GlassState.captureScale
            shader.setInputShader("backdrop", frameShader[1] as Shader)
            shader.setFloatUniform("useBackdrop", 1f)
            shader.setFloatUniform("backdropOrigin",
                backdropOriginDp!!.x * density * scale,
                backdropOriginDp.y * density * scale)
            shader.setFloatUniform("backdropScale", scale)
            shader.setFloatUniform("backdropSize",
                frame.width.toFloat(), frame.height.toFloat())
            shader.setFloatUniform("glassAlpha", glassAlpha.coerceIn(0f, 1f))
            shader.setFloatUniform("backdropTint", backdropTint.coerceIn(0f, 1.5f))
        } else {
            if (frameShader[0] !== PLACEHOLDER) {
                frameShader[0] = PLACEHOLDER
                frameShader[1] = BitmapShader(PLACEHOLDER,
                    Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            shader.setInputShader("backdrop", frameShader[1] as Shader)
            shader.setFloatUniform("useBackdrop", 0f)
            shader.setFloatUniform("backdropOrigin", 0f, 0f)
            shader.setFloatUniform("backdropScale", 0.4f)
            shader.setFloatUniform("backdropSize", 1f, 1f)
            shader.setFloatUniform("glassAlpha", 0f)
            shader.setFloatUniform("backdropTint", 0f)
        }
        drawRect(brush = brush)
    }
}

private val PLACEHOLDER: Bitmap =
    Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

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
// Simulated backdrop: drifting aurora blobs. A third-party overlay
// cannot capture what is behind it, so the glass refracts this
// procedural scene instead -- sampled at SDF-normal-offset coords,
// per channel, so the rim genuinely bends/splits the scene in
// realtime as it drifts and as the shell morphs.
float3 backdrop(float2 uv){
  float3 col = float3(0.015, 0.02, 0.05);
  col += float3(0.05, 0.35, 0.95) * exp(-3.2 * length(uv - float2(0.22 + 0.13 * sin(time * 0.43), 0.15 + 0.25 * cos(time * 0.31))));
  col += float3(0.62, 0.18, 0.95) * exp(-3.4 * length(uv - float2(0.82 + 0.12 * cos(time * 0.37), 0.30 + 0.30 * sin(time * 0.29))));
  col += float3(0.95, 0.30, 0.45) * exp(-3.8 * length(uv - float2(0.55 + 0.20 * sin(time * 0.23 + 1.7), 0.95)));
  col += float3(1.0, 0.55, 0.10) * exp(-4.2 * length(uv - float2(0.08, 0.85 + 0.12 * cos(time * 0.41))));
  return col;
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

/** Realtime glass clock (~30fps, draw-phase reads only). Returns a
 * provider of monotonic seconds for [liquidGlass]/[siriRim]. */
private object GlassClock {
    val t = Animatable(0f)
    var driver: Any? = null
}

@Composable
fun rememberGlassTime(): () -> Float {
    // One shared clock for every glass surface (island + app cards):
    // first composed surface drives it, others just read. Driver
    // hand-off on dispose so closing the app never freezes the island.
    val token = remember { Any() }
    androidx.compose.runtime.DisposableEffect(token) {
        onDispose { if (GlassClock.driver === token) GlassClock.driver = null }
    }
    LaunchedEffect(token) {
        val t0 = withFrameMillis { it }
        var last = 0L
        while (true) {
            val ms = withFrameMillis { it }
            if (GlassClock.driver == null) GlassClock.driver = token
            // Neutral glass shader is time-invariant (tilt drives
            // the specular); snapping a 30fps clock only forced
            // pointless redraws that read as shimmer/jitter.
            if (GlassClock.driver === token && ms - last >= 1000L) {
                last = ms
                GlassClock.t.snapTo(((ms - t0) % 3_600_000L) / 1000f)
            }
        }
    }
    return { GlassClock.t.value }
}

/** In-app liquid-glass card over our gradient backdrop. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 28.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    val time = rememberGlassTime()
    Box(
        modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.08f))
                )
            )
            .liquidGlass(time = time, radiusDp = corner.value, intensity = 0.6f, shape = shape)
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.12f))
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
        Color.White.copy(alpha = 0.35f),
        Color.White.copy(alpha = 0.06f),
        Color.White.copy(alpha = 0.18f),
    )
)

/** Colourful backdrop so in-app glass has something to refract. */
@Composable
fun GlassBackdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier.background(
            Brush.linearGradient(
                listOf(Color(0xFF0B1026), Color(0xFF1B2A4A), Color(0xFF2A1B3D)),
                start = Offset.Zero, end = Offset(900f, 1600f),
            )
        ).drawBehind {
            drawCircle(Color(0xFF3A86FF).copy(alpha = 0.35f), radius = size.width * 0.55f,
                center = Offset(size.width * 0.15f, size.height * 0.08f))
            drawCircle(Color(0xFFBF5AF2).copy(alpha = 0.30f), radius = size.width * 0.5f,
                center = Offset(size.width * 0.9f, size.height * 0.35f))
            drawCircle(Color(0xFFFF9F0A).copy(alpha = 0.22f), radius = size.width * 0.45f,
                center = Offset(size.width * 0.3f, size.height * 0.95f))
        },
        content = content,
    )
}
