package com.gentastic.isle.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gentastic.isle.data.IslandState
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * OriginOS-style water-drop morph: on a state-class change the island
 * stretches toward the opening direction like a gel droplet — pivoting
 * from the trailing edge, pinching vertically to roughly preserve
 * volume, then overshooting into the opposite squish as the spring
 * settles. No whole-shell blur here: the icon/text blur morph lives
 * in IslandPill's content layers, and blurring the shell too meant
 * two stacked blur RenderEffects per morph (and a smeared edge
 * against the camera hole). Scale/alpha work happens in the draw
 * phase via [graphicsLayer].
 *
 * The detached secondary/minimal bubble uses the droplet geometry
 * below instead: it buds out of the shell's right cap, stretches a
 * metaball neck that thins as it travels, pinches off, and merges
 * back the same way in reverse. IslandPill's shell itself springs
 * its size in place (centre-anchored on the cutout), so [WaterDrop]
 * remains the whole-shell variant; [DropletNeck] is the live path.
 */
@Composable
fun WaterDrop(
    state: IslandState,
    anchorOffsetDp: Float,
    opening: String,
    content: @Composable () -> Unit,
) {
    val morph = remember { Animatable(1f) }
    var last by remember { mutableStateOf(state.javaClass) }
    LaunchedEffect(state.javaClass) {
        if (last != state.javaClass) {
            last = state.javaClass
            // Interruptible: a class change mid-morph resumes
            // from mirrored progress, never snaps back to the
            // fully stretched first frame.
            morph.snapTo(
                if (morph.value >= 0.99f) 0f
                else (1f - morph.value).coerceIn(0f, 1f))
            // Under-damped on purpose: the overshoot past 1f is what
            // flips the stretch into a gel bulge before settling.
            morph.animateTo(1f, spring(dampingRatio = 0.68f, stiffness = 190f))
        }
    }

    // Compact/idle hug the camera anchor; banner/expanded settle to screen centre.
    val hug = state is IslandState.Idle || state is IslandState.Media ||
        state is IslandState.Timer || state is IslandState.Live ||
        state is IslandState.Call
    val dir = when (opening) {
        "left" -> -1f
        "right" -> 1f
        else -> if (anchorOffsetDp < 0) -1f else 1f
    }
    val targetX = if (hug) anchorOffsetDp else 0f
    val x by animateFloatAsState(
        targetX, spring(dampingRatio = 0.78f, stiffness = 240f), label = "anchorX",
    )

    val m: Modifier = Modifier
        .offset(x = x.dp)
        .graphicsLayer {
            // Read in the draw phase: per-frame morph updates invalidate
            // drawing only, not composition/layout.
            val p = morph.value
            // drive > 0 while reaching out, < 0 on spring overshoot.
            val drive = (1f - p).coerceIn(-0.35f, 1f)
            val stretch = 0.16f * drive
            val pop = 0.96f + 0.04f * p.coerceIn(0f, 1f)
            // Pivot on the trailing edge so growth extends toward the
            // opening; a small translation sells the reach.
            transformOrigin = TransformOrigin(if (dir > 0f) 0.12f else 0.88f, 0.5f)
            scaleX = (1f + stretch) * pop
            // Gel squish: pinch vertically as it stretches, bulge on overshoot.
            scaleY = (1f - 0.55f * stretch) * pop
            translationX = dir * drive * 10.dp.toPx()
            // The shell stays opaque through the whole morph;
            // only its shape and the content inside it move.
            alpha = 1f
        }
    Box(m) { content() }
}

/** Fraction at which the neck has pinched to a point and the bubble
 * is fully detached. Before it the neck is drawn; after it the
 * bubble just settles the last few dp into its gap. */
internal const val DROPLET_DETACH = 0.72f

/** Bubble travel along the split: slow while it is still a bud on
 * the shell cap, fastest mid-stretch, easing into the detached
 * slot. Spring overshoot (f > 1) carries it a little past the slot
 * before it recoils — the snap-off recoil — and undershoot on a
 * merge pulls it back into the shell the same way. */
internal fun dropletTravel(f: Float): Float {
    // Slow bud, fast neck stretch, soft landing; overshoot
    // (f>1) passes through so the snap-off recoil survives.
    val c = f.coerceIn(0f, 1f)
    val eased = c * c * (3f - 2f * c)
    return eased + (f - c)
}

/** Bubble scale while splitting/merging: buds small on the cap and
 * grows to full size, stretched along the travel axis and pinched
 * vertically mid-flight (volume-preserving gel), relaxing to a
 * plain circle once detached. Overshoot squashes it slightly. */
internal fun dropletScaleX(f: Float): Float {
return 1f + 0.16f * sin(PI.toFloat() * f.coerceIn(0f, 1f))
}

internal fun dropletScaleY(f: Float): Float {
    return 1f - 0.5f * (dropletScaleX(f) - 1f)
}

/** Unscaled left edge of the bubble for split fraction [f]: starts
 * mostly inside the shell (only a cap budding out of its right
 * edge, once the bud scale is applied around the centre) and ends
 * [gapPx] clear of the shell. Shared by the bubble layout and the
 * neck drawing so the two can never disagree mid-flight. */
internal fun dropletBubbleLeftPx(
    shellRightPx: Float,
    bubbleWPx: Float,
    gapPx: Float,
    f: Float,
): Float {
    val startLeft = shellRightPx - bubbleWPx * 0.72f
    val endLeft = shellRightPx + gapPx
    return startLeft + (endLeft - startLeft) * dropletTravel(f)
}

/**
 * Metaball neck between the shell's right cap and the detached
 * bubble, drawn flat opaque black like both bodies it joins.
 *
 * The contour is the analytic smooth-min union of the two cap
 * circles, approximated as a bridge: it leaves each circle at the
 * height where the neck meets it and pinches concavely at the
 * midpoint. Neck half-height starts at the full cap radius (one
 * merged blob), thins as the bubble travels, and reaches zero at
 * [DROPLET_DETACH] — the pinch-off. Merging runs it backwards:
 * the neck re-forms as the returning bubble closes the gap and
 * thickens until the bubble is absorbed.
 *
 * Draw-phase only: [frac] is read first and, when the bubble is
 * absent or fully detached, nothing else is read and nothing is
 * drawn — a settled island (bubble or not) never redraws this.
 */
/**
 * True SDF metaball neck (AGSL, API 33+): smooth-minimum union
 * of the shell cap circle and the bubble circle, evaluated per
 * pixel in one draw pass over the small neck region only.
 * The smooth-min k grows as the neck stretches, so the waist
 * strings out thin and pinches exactly like a liquid droplet;
 * edge softness (uBlur) feathers the contour through the
 * split/merge so it blur-transitions with the glyph morph
 * instead of cutting. API 31-32 fall back to the analytic
 * Canvas bridge below. Nothing is drawn at rest (detached or
 * absent), so idle cost is zero either way.
 */
private const val METABALL_AGSL = """
uniform float2 uA;
uniform float2 uB;
uniform float uRA;
uniform float uRB;
uniform float uK;
uniform float uBlur;
uniform float uAlpha;
float sdCircle(float2 p, float2 c, float r) {
    return length(p - c) - r;
}
float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}
half4 main(float2 fragCoord) {
    float d = smin(sdCircle(fragCoord, uA, uRA),
                   sdCircle(fragCoord, uB, uRB), uK);
    float aa = max(uBlur, 1.0);
    float alpha = (1.0 - smoothstep(-aa, aa, d)) * uAlpha;
    return half4(0.0, 0.0, 0.0, alpha);
}
"""
private class MetaballShader {
    val shader: RuntimeShader? =
        if (Build.VERSION.SDK_INT >= 33) {
            try { RuntimeShader(METABALL_AGSL) }
            catch (e: Exception) { null }
        } else null
    val brush: ShaderBrush? = shader?.let { ShaderBrush(it) }
}

@Composable
internal fun DropletNeck(
    frac: State<Float>,
    shellWidth: State<Dp>,
    shellHeight: State<Dp>,
    bubbleWidthDp: Float,
    pillHDp: Float,
    topDp: Float,
    gapDp: Float,
    wiggle: Animatable<Float, AnimationVector1D>,
    hairlineDp: Float = 0.75f,
    dropDir: String = "right",
    // Presence dissolve alpha from IslandPill: the neck fades
    // with the shell/bubble it joins instead of staying an
    // opaque black streak between two melted bodies. Read
    // only after the frac gate, so a settled island (bubble
    // or not) still never redraws this.
    presenceAlpha: State<Float>? = null,
    centreOffsetDp: Float = 0f,
    fixedCentreDp: Float? = null,
) {
    val isLeft = dropDir == "left"
    val metaball = remember { MetaballShader() }
    Canvas(Modifier.fillMaxSize()) {
        val f = frac.value
        if (f <= 0.015f || f >= DROPLET_DETACH) return@Canvas
        val pAlpha = presenceAlpha?.value ?: 1f
        if (pAlpha <= 0.01f) return@Canvas
        val fc = f.coerceIn(0f, 1f)
        val wigglePx = wiggle.value.dp.toPx()
        val centrePx = fixedCentreDp?.dp?.toPx() ?: (size.width / 2f + centreOffsetDp.dp.toPx())
        val shellRight = centrePx + shellWidth.value.toPx() / 2f + wigglePx
        val shellLeft = centrePx - shellWidth.value.toPx() / 2f - wigglePx
        val useShell = if (isLeft) shellLeft else shellRight
        val pillHPx = pillHDp.dp.toPx()
        val bubbleWPx = bubbleWidthDp.dp.toPx()
        val cy = topDp.dp.toPx() + pillHPx / 2f
        // Shell cap circle: radius follows the animated shell
        // height (capped, so a shell expanding into a card still
        // reads as an edge the bubble merges into, not a balloon).
        val rA = min(shellHeight.value.toPx(), pillHPx * 1.6f) / 2f
        val aCx = if (isLeft) useShell + rA else useShell - rA
        // Bubble left cap circle, from the same left-edge/scale
        // math the bubble layout and layer use.
        val scaleY = dropletScaleY(f)
        val visualLeft = if (isLeft) {
            val endLeft = useShell - gapDp.dp.toPx() - bubbleWPx
            val startLeft = useShell - bubbleWPx * 0.28f
            startLeft + (endLeft - startLeft) * dropletTravel(f) +
                bubbleWPx * (1f - dropletScaleX(f)) / 2f
        } else dropletBubbleLeftPx(useShell, bubbleWPx, gapDp.dp.toPx(), f) +
            bubbleWPx * (1f - dropletScaleX(f)) / 2f
        val rB = min(bubbleWPx, pillHPx) / 2f * scaleY
        val bCx = visualLeft + bubbleWPx / 2f
        // Neck half-height: full cap when merged, pinching to a
        // point at detach. The exponent keeps it fleshy early and
        // lets it string out thin just before the snap.
        val pinch = (1f - fc / DROPLET_DETACH).coerceIn(0f, 1f)
        val neckHalf = rA * 0.94f * Math.pow(pinch.toDouble(), 0.65).toFloat()
        if (neckHalf < 0.5f) return@Canvas
        // AGSL SDF metaball: one pass over the neck region.
        // k (smooth-min blend) scales with cap distance so the
        // waist thins as it stretches; blur feathers the edge
        // mid-split and resolves crisp at both ends.
        val mb = metaball.shader
        val mbBrush = metaball.brush
        if (mb != null && mbBrush != null) {
            val dist = kotlin.math.abs(bCx - aCx)
            mb.setFloatUniform("uA", aCx, cy)
            mb.setFloatUniform("uB", bCx, cy)
            mb.setFloatUniform("uRA", rA)
            mb.setFloatUniform("uRB", rB)
            mb.setFloatUniform("uK",
                (dist * 0.55f).coerceIn(6f * density, rA * 1.15f))
            val blurPx = (1f + 5f * sin(PI.toFloat() * fc)) * density
            mb.setFloatUniform("uBlur", blurPx)
            mb.setFloatUniform("uAlpha", pAlpha)
            val left = min(aCx - rA, bCx - rB) - 8f * density
            val right = max(aCx + rA, bCx + rB) + 8f * density
            drawRect(mbBrush, Offset(left, cy - rA - 8f * density),
                androidx.compose.ui.geometry.Size(
                    right - left, (rA + 8f * density) * 2f))
            return@Canvas
        }
        val halfB = min(neckHalf, rB * 0.98f)
        // Where the neck leaves each circle (right side of the
        // shell cap, left side of the bubble cap).
        val dirSign = if (isLeft) -1f else 1f
        val xA = aCx + dirSign * sqrt(max(0f, rA * rA - neckHalf * neckHalf))
        val xB = bCx - dirSign * sqrt(max(0f, rB * rB - halfB * halfB))
        val midX = (xA + xB) / 2f
        // Concave pinch: control points pulled toward the centre
        // line, so the bridge waist is thinner than its roots —
        // the SDF smooth-min waist, not a rectangle or a lens.
        val waist = 0.18f
        val path = Path().apply {
            moveTo(xA, cy - neckHalf)
            quadraticBezierTo(midX, cy - neckHalf * waist, xB, cy - halfB)
            lineTo(xB, cy + halfB)
            quadraticBezierTo(midX, cy + neckHalf * waist, xA, cy + neckHalf)
            close()
        }
        // Drawn shadow under the neck, matching the bodies it
        // joins, then the fill, then a very thin hairline along
        // the two concave waists so the boundary stays readable
        // mid-split without a seam across either body.
        val shadowDy = 2.5f * density
        withTransform({ translate(0f, shadowDy) }) {
            drawPath(path, Color.Black.copy(alpha = 0.05f * pAlpha))
        }
        drawPath(path, Color.Black.copy(alpha = pAlpha))
        val hairline = Path().apply {
            moveTo(xA, cy - neckHalf)
            quadraticBezierTo(midX, cy - neckHalf * waist, xB, cy - halfB)
            moveTo(xB, cy + halfB)
            quadraticBezierTo(midX, cy + neckHalf * waist, xA, cy + neckHalf)
        }
        drawPath(
            hairline, Color.White.copy(alpha = 0.08f * pAlpha),
            style = Stroke(width = max(1f, hairlineDp * density)),
        )
        // Round the roots into both bodies so no corner shows
        // where the bridge meets either cap.
        drawCircle(Color.Black.copy(alpha = pAlpha), neckHalf, Offset(xA, cy))
        drawCircle(Color.Black.copy(alpha = pAlpha), halfB, Offset(xB, cy))
    }
}
