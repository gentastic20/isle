package com.gentastic.isle.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.gentastic.isle.data.IsleHaptics

/** Universal press physics: every tappable surface in the
 * island and the app squishes on a spring, softens with the
 * signature transition blur while the finger is down, and
 * ticks haptically on press-down. Blur is layer-phase,
 * 0.25dp-quantized with a cached effect, null at rest, so a
 * settled button costs no offscreen pass. Release springs
 * back with a slight overshoot (damping < 1), so the blur
 * resolves through the rebound instead of cutting off. */
@Composable
fun Modifier.pressPhysics(
    interaction: InteractionSource,
    scaleTo: Float = 0.94f,
    blurMaxDp: Float = 2.4f,
    haptic: IsleHaptics.Kind? = IsleHaptics.Kind.SELECT,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    return pressPhysicsValue(pressed, scaleTo, blurMaxDp, haptic)
}

/** Same physics driven by a plain boolean (dragging, held). */
@Composable
fun Modifier.pressPhysicsValue(
    active: Boolean,
    scaleTo: Float = 0.94f,
    blurMaxDp: Float = 2.4f,
    haptic: IsleHaptics.Kind? = IsleHaptics.Kind.SELECT,
): Modifier {
    val ctx = LocalContext.current
    LaunchedEffect(active) {
        if (active && haptic != null) IsleHaptics.play(ctx, haptic)
    }
    val p = animateFloatAsState(
        if (active) 1f else 0f,
        spring(dampingRatio = 0.62f, stiffness = 420f),
        label = "pressPhysics")
    val cache = remember { PressBlurCache() }
    val stepPx = with(LocalDensity.current) { 0.25f.dp.toPx() }
    return this.graphicsLayer {
        val v = p.value.coerceIn(0f, 1.15f)
        val sc = 1f - (1f - scaleTo) * v
        scaleX = sc; scaleY = sc
        alpha = 1f - 0.10f * v.coerceIn(0f, 1f)
        val blur = blurMaxDp * v.coerceIn(0f, 1f)
        val step = (blur / 0.25f).toInt()
        renderEffect = if (step <= 0) {
            cache.step = -1; cache.effect = null; null
        } else {
            if (cache.step != step) {
                val r = step * stepPx
                cache.step = step
                cache.effect = BlurEffect(r * 0.7f, r, TileMode.Decal)
            }
            cache.effect
        }
    }
}

private class PressBlurCache {
    var step = -1
    var effect: BlurEffect? = null
}

/** Drop-in clickable with press physics + blur + haptic, for
 * one-off buttons that do not already hoist an interaction
 * source. Every button in the island/app goes through this
 * or pressPhysics directly -- no bare clickable anywhere. */
@Composable
fun Modifier.pressClickable(
    enabled: Boolean = true,
    scaleTo: Float = 0.94f,
    blurMaxDp: Float = 2.4f,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember {
        androidx.compose.foundation.interaction.MutableInteractionSource()
    }
    // Disabled: NO clickable at all. Compose clickable with
    // enabled=false still consumes down/up, which ate taps on
    // whatever sits underneath (the invisible bubble hit box
    // over the shell's right strip killed right-side taps).
    if (!enabled) return this.pressPhysics(
        interaction, scaleTo, blurMaxDp, null)
    return this
        .pressPhysics(interaction, scaleTo, blurMaxDp,
            IsleHaptics.Kind.SELECT)
        .clickable(
            interactionSource = interaction, indication = null,
            enabled = true, onClick = onClick)
}
