package com.gentastic.isle.ui

import android.graphics.RuntimeShader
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
 * Simulated liquid glass (techniques from AGSL liquid-glass research:
 * SDF rim refraction, chromatic dispersion, specular edge, saturation).
 * A third-party overlay cannot capture the backdrop behind it, so the
 * island shell stays opaque black (like Apple) and glass is faked with
 * a specular rim + dispersion edge; in-app cards sit over our own
 * gradient backdrop, so translucency there is real.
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
// Real backdrop pixels only enter via cross-window blur-behind
// in Search (service); AGSL here refracts nothing behind the
// window -- no public API can sample another app's pixels.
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
  float split = 0.45 * density * (0.3 + 0.7 * abs(n.x));
  float rimBand = exp(d / (band * 0.55));
  float facing = 0.35 + 0.65 * max(dot(n, lightDir), 0.0);
  float3 rim = float3(
    exp((d + split) / (band * 0.55)),
    rimBand,
    exp((d - split) / (band * 0.55))) * facing;
  float3 rgb = rim * 0.16 * fresnel + float3(rimBand * 0.05);
  // Specular: tight highlight where rim faces light, faint opposite.
  float spec = pow(max(dot(n, lightDir), 0.0), 22.0) * exp(d / (4.5 * density))
             + pow(max(dot(n, -lightDir), 0.0), 30.0) * exp(d / (4.0 * density)) * 0.30;
  // Crisp 1px specular edge line + darker separation edge just inside.
  float edgeLine = smoothstep(1.5 * density, 0.0, abs(d + 0.7 * density));
  rgb += float3(spec * 0.85 + edgeLine * (0.10 + 0.38 * facing));
  // Top sheen, bottom inner shadow: thickness illusion.
  rgb += float3(smoothstep(0.45, 0.0, coord.y / size.y) * 0.045 * (0.6 + 0.4 * fresnel));
  rgb -= float3(smoothstep(0.75, 1.0, coord.y / size.y) * 0.05);
  // Press: glass swells and rim brightens (Apple gel press).
  rgb *= (1.0 + press * 0.55) * intensity;
  rgb = clamp(rgb, 0.0, 1.0);
  float alpha = clamp(max(max(rgb.r, rgb.g), rgb.b), 0.0, 1.0);
  return half4(rgb * coverage, alpha * coverage);
}
"""
uniform float2 size;
uniform float time;
uniform float radius;
uniform float intensity;
uniform float density;

float sdRoundBox(float2 p, float2 b, float r){
  float2 q = abs(p) - b + r;
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

// Refraction profile across the rim band: caustic rings just inside the
// edge, decaying inward, plus a crisp rim line. [d] is the SDF distance
// (negative inside); sampling it at per-channel offsets splits the rings
// into R/G/B fringes.
float bandProfile(float d, float band, float wobble){
  float t = clamp(-d / band, 0.0, 1.0);
  float decay = pow(1.0 - t, 1.6);
  float rings = 0.72 + 0.28 * sin(-d * (0.55 / density) - time * 1.4 + wobble);
  float edge = smoothstep(2.6 * density, 0.0, abs(d + 1.1 * density));
  return decay * rings + edge * 0.85;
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
  float2 halfSize = size * 0.5;
  float2 p = coord - halfSize;
  float r = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
  float d = sdRoundBox(p, halfSize, r);
  float coverage = smoothstep(1.0, -1.0, d);
  if (coverage <= 0.001) return half4(0.0);

  // Outward surface normal from the SDF gradient.
  float e = 1.0;
  float2 grad = float2(
    sdRoundBox(p + float2(e, 0.0), halfSize, r) - sdRoundBox(p - float2(e, 0.0), halfSize, r),
    sdRoundBox(p + float2(0.0, e), halfSize, r) - sdRoundBox(p - float2(0.0, e), halfSize, r));
  float2 n = grad / max(length(grad), 0.001);
  float ang = atan(p.y, p.x);
  float band = clamp(min(size.x, size.y) * 0.42, 12.0 * density, 30.0 * density);
  float depth = clamp(-d / band, 0.0, 1.0);

  // Chromatic dispersion: split widest where the rim faces sideways
  // (grazing angle), tint sweeping spectrally around the perimeter and
  // shifting with depth like light bending through the rim.
  float split = 1.6 * density * intensity * (0.35 + 0.65 * abs(n.x));
  float wobble = 1.8 * sin(ang * 3.0 + time * 0.6);
  float3 bands = float3(
    bandProfile(d + split, band, wobble),
    bandProfile(d, band, wobble),
    bandProfile(d - split, band, wobble));
  float3 tint = 0.72 + 0.28 * cos(ang + depth * 2.0 + time * 0.25 + float3(0.0, 2.1, 4.2));
  // Refraction: bend the backdrop sample along the surface normal,
  // strongest in the rim band (depth 0 at edge -> 1 inside), split
  // per channel for dispersion. Fresnel keeps the centre dark like
  // Apple's black shell while the rim glows with bent colour.
  float bend = (1.0 - depth) * (1.0 - depth);
  float2 baseUv = coord / size;
  float2 refr = n * bend * 0.16 * intensity;
  float3 body = float3(
    backdrop(baseUv + refr * 1.25).r,
    backdrop(baseUv + refr).g,
    backdrop(baseUv + refr * 0.75).b);
  float fresnel = 0.02 + 0.98 * bend * bend;
  float3 rgb = body * fresnel * 0.45 + bands * tint * 0.28;

  // Moving specular: light direction orbits with time; tight highlight
  // where the rim normal faces it, faint counter-highlight opposite,
  // plus a narrow glint travelling along the perimeter.
  float lightAng = time * 0.5 - 2.35;
  float2 lightDir = float2(cos(lightAng), sin(lightAng));
  float spec = pow(max(dot(n, lightDir), 0.0), 18.0) * exp(d / (6.0 * density)) * 1.1
             + pow(max(dot(n, -lightDir), 0.0), 24.0) * exp(d / (5.0 * density)) * 0.35;
  float glint = pow(max(cos(ang - time * 0.8), 0.0), 60.0)
              * smoothstep(4.0 * density, 0.0, abs(d + 1.0 * density));
  rgb += float3(spec + glint * 0.8);

  // Inner glow hugging the edge (stronger at the top) + faint top sheen
  // and translucent fill so the glass body reads over black.
  float glow = exp(d / (band * 0.9));
  float topness = 0.5 - 0.5 * n.y;
  rgb += float3(0.55, 0.75, 1.0) * glow * (0.10 + 0.16 * topness);
  rgb += float3(smoothstep(0.55, 0.0, coord.y / size.y) * 0.05);
  rgb += float3(0.80, 0.90, 1.0) * 0.012;
  // Crisp outer edge line so even the idle pill reads as glass
  // against a black camera hole / dark wallpaper.
  rgb += float3(smoothstep(1.6 * density, 0.0, abs(d + 0.6 * density)) * 0.35);
  rgb *= intensity;

  rgb = clamp(rgb, 0.0, 1.0);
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
            if (GlassClock.driver === token && ms - last >= 33L) {
                last = ms
                // Wrap hourly: float32 sin() phases degrade after days.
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
