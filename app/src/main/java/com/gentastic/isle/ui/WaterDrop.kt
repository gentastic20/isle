package com.gentastic.isle.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.gentastic.isle.data.IslandState
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * OriginOS-style water-drop morph: on a state-class change the island
 * stretches toward the opening direction like a gel droplet — pivoting
 * from the trailing edge, pinching vertically to roughly preserve
 * volume, then overshooting into the opposite squish as the spring
 * settles. Blur exists only mid-morph (sine envelope: zero at both
 * ends, peak halfway), so at rest there is no blur layer and the
 * scale/alpha work happens in the draw phase via [graphicsLayer].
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
            morph.snapTo(0f)
            // Under-damped on purpose: the overshoot past 1f is what
            // flips the stretch into a gel bulge before settling.
            morph.animateTo(1f, spring(dampingRatio = 0.48f, stiffness = 340f))
        }
    }

    // Compact/idle hug the camera anchor; banner/expanded settle to screen centre.
    val hug = state is IslandState.Idle || state is IslandState.Media || state is IslandState.Timer
    val dir = when (opening) {
        "left" -> -1f
        "right" -> 1f
        else -> if (anchorOffsetDp < 0) -1f else 1f
    }
    val targetX = if (hug) anchorOffsetDp else 0f
    val x by animateFloatAsState(
        targetX, spring(dampingRatio = 0.68f, stiffness = 460f), label = "anchorX",
    )

    // Mid-morph blur only, quantised to 0.5dp steps so recomposition
    // happens a handful of times per morph instead of every frame.
    val blurDp by remember {
        derivedStateOf {
            val p = morph.value.coerceIn(0f, 1f)
            (sin(PI * p) * 14.0).roundToInt() / 2f
        }
    }

    var m: Modifier = Modifier
        .offset(x = x.dp)
        .graphicsLayer {
            // Read in the draw phase: per-frame morph updates invalidate
            // drawing only, not composition/layout.
            val p = morph.value
            // drive > 0 while reaching out, < 0 on spring overshoot.
            val drive = (1f - p).coerceIn(-0.35f, 1f)
            val stretch = 0.22f * drive
            val pop = 0.96f + 0.04f * p.coerceIn(0f, 1f)
            // Pivot on the trailing edge so growth extends toward the
            // opening; a small translation sells the reach.
            transformOrigin = TransformOrigin(if (dir > 0f) 0.12f else 0.88f, 0.5f)
            scaleX = (1f + stretch) * pop
            // Gel squish: pinch vertically as it stretches, bulge on overshoot.
            scaleY = (1f - 0.55f * stretch) * pop
            translationX = dir * drive * 10.dp.toPx()
            alpha = (0.45f + 0.55f * p).coerceIn(0f, 1f)
        }
    if (blurDp > 0.4f) m = m.blur(blurDp.dp)
    Box(m) { content() }
}
