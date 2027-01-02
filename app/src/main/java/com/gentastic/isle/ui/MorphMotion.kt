package com.gentastic.isle.ui

import kotlin.math.PI
import kotlin.math.sin

/**
 * One shared motion model for every island transition, driven by the
 * single morph clock in IslandPill. Deliberately slower and more
 * fluid than v0.29: the shell spring and the morph clock use the SAME
 * spring parameters, so content blur/scale and shell geometry resolve
 * as one body with a prominent blur the eye can actually follow.
 *
 * Every layer is described as a function of its own resolve progress
 * r (0 = fully blurred/absent, 1 = crisp/settled). Incoming uses
 * r = p, outgoing r = 1-p. That is what makes an interrupted morph
 * continuous: when a new transition reverses an in-flight one the
 * morph clock mirrors to 1-p, the incoming layer becomes the outgoing
 * layer, and its r is unchanged -- alpha, blur, scale and translation
 * are bit-for-bit identical to the frame before. No alpha or blur pop.
 */
internal object MorphMotion {
    enum class Phase { EXPAND, COLLAPSE, SMALL }

    /** Spring (damping, stiffness) for one phase. Shared by the
     * shell size spring, the morph clock and the presence envelope;
     * no independent springs per transition. */
    data class Spring(val damping: Float, val stiffness: Float)

    /** User animation-speed multiplier (1 = reference). Set from
     * prefs by the pill; stiffness scales with speed squared so
     * settle time scales inversely with speed. */
    @Volatile var speedMultiplier: Float = 1f
    fun spring(phase: Phase, speed: Float = speedMultiplier): Spring {
        val s = speed.coerceIn(0.5f, 2f)
        val base = when (phase) {
            Phase.EXPAND -> Spring(0.80f, 185f)
            Phase.COLLAPSE -> Spring(0.88f, 255f)
            Phase.SMALL -> Spring(0.72f, 235f)
        }
        return Spring(base.damping, base.stiffness * s * s)
    }

    /** Classify a geometry transition from the previous and new
     * shell targets. Big cards/stack/openings expand; anything
     * shrinking from a big card collapses; compact<->compact
     * (idle/activity/minimal) takes the small spring. */
    fun phase(
        prevW: Float?, prevH: Float?,
        w: Float, h: Float,
        compactW: Float, pillH: Float,
    ): Phase {
        val bigNow = w > compactW + 1f || h > pillH + 1f
        if (prevW == null) return if (bigNow) Phase.EXPAND else Phase.SMALL
        val bigBefore = prevW > compactW + 1f || (prevH ?: h) > pillH + 1f
        return when {
            bigNow && !bigBefore -> Phase.EXPAND
            !bigNow && bigBefore -> Phase.COLLAPSE
            bigNow && bigBefore ->
                if (w <= prevW && h <= (prevH ?: h)) Phase.COLLAPSE
                else Phase.EXPAND
            else -> Phase.SMALL
        }
    }

    fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Resolve window. a + b == 1 for every presence weight, which
     * makes incoming and outgoing alphas exactly complementary at
     * every frame (smooth(a,b,r) + smooth(a,b,1-r) == 1): the shell
     * is never an empty black slab mid-morph. Presence pulls resolve
     * slightly earlier so arriving/leaving activities melt through
     * their midpoint. */
    fun window(presence: Float): Pair<Float, Float> {
        val w = presence.coerceIn(0f, 1f)
        val a = 0.20f - 0.06f * w
        return a to (1f - a)
    }

    data class Layer(
        val alpha: Float,
        val scale: Float,
        val blurDp: Float,
        val translationYDp: Float,
    )

    /** One morph layer's visual state as a function of its OWN
     * resolve progress r (0..1). Blur is prominent and slow: it
     * peaks near the midpoint, then resolves to zero (no offscreen
     * pass survives a settled morph). Content-only; the shell stays
     * flat black alpha 1 every frame. */
    fun layer(r0: Float, presence: Float, maxBlurDp: Float = 5f): Layer {
        val w = presence.coerceIn(0f, 1f)
        val r = r0.coerceIn(0f, 1f)
        val (a, b) = window(w)
        val alpha = smooth(a, b, r)
        val ease = r * r * (3f - 2f * r)
        val depth = 0.07f + 0.03f * w
        val scale = 1f - depth * (1f - ease)
        val baseBlur = maxBlurDp * Math.pow(
            (1f - alpha).toDouble(), 0.85).toFloat()
        val dip = 1.0f * w * sin(PI.toFloat() * r)
        // Cap 2.6dp: at 4-6dp the expand mid-morph read as a
        // horizontal smear ghost wider than the content and
        // recording/stack grows looked like empty ovals (#9/#4).
        val blur = (baseBlur + dip).coerceIn(0f, 3.4f)
        val translationY = (1f - ease) * 3.5f * (1f - w)
        return Layer(alpha, scale, blur, translationY)
    }

    /** Presence dissolve envelope: 0 at both ends, 1 at the
     * midpoint, symmetric under r -> 1-r. Drives the sibling shell
     * shadow/bubble/privacy melt so an arriving or leaving activity
     * melts as one body instead of popping. */
    fun presenceDip(weight: Float, p: Float): Float {
        if (weight <= 0.001f) return 0f
        return (weight * sin(PI.toFloat() * p.coerceIn(0f, 1f))).coerceIn(0f, 1f)
    }

    /** Fade-out for a third (older) layer kept alive when A->B is
     * interrupted by C before B ever settled. Starts from the exact
     * Layer A already had at the interruption frame, so A melts away
     * instead of popping out in a single frame. */
    fun retainedLayer(p: Float, start: Layer): Layer {
        val t = smooth(0f, 0.48f, p.coerceIn(0f, 1f))
        return Layer(
            alpha = (start.alpha * (1f - t)).coerceIn(0f, 1f),
            scale = start.scale - 0.03f * t,
            blurDp = (start.blurDp + 1.0f * t).coerceIn(0f, 3.4f),
            translationYDp = start.translationYDp - 3f * t,
        )
    }
}
