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

// Siri-blob rim: AGSL shader painting a refractive rainbow edge.
// API 33+ only; below that callers fall back to a gradient border.
private const val RIM_AGSL = """
uniform float2 size;
uniform float time;
float sdRoundBox(float2 p, float2 b, float r){
  float2 q = abs(p) - b + r;
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
half4 main(float2 coord){
  float2 half_ = size * 0.5;
  float2 p = coord - half_;
  float r = min(half_.x, half_.y);
  float d = sdRoundBox(p, half_, r);
  float rim = smoothstep(14.0, 0.0, abs(d + 3.0));
  float ang = atan(p.y, p.x) + time;
  float3 col = 0.5 + 0.5 * cos(ang + float3(0.0, 2.1, 4.2));
  float spec = smoothstep(6.0, 0.0, abs(d + 1.0)) * (0.5 + 0.5 * sin(ang * 2.0));
  float3 rgb = col * rim * 0.9 + float3(spec);
  return half4(rgb, rim);
}
"""

@Composable
fun Modifier.siriRim(time: Float, shape: RoundedCornerShape): Modifier {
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
    return this.drawBehind {
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("time", time)
        drawRect(brush = ShaderBrush(shader))
    }
}

/** In-app liquid-glass card over our gradient backdrop. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 28.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.08f))
                )
            )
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
