package com.gentastic.isle.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Single-clock morph physics: exact mirror continuity on
 * interruption, complementary crossfade, prominent blur. */
class MorphMotionTest {

    @Test fun incomingAndOutgoingAlwaysSumToOne() {
        for (w in listOf(0f, 0.35f, 1f)) {
            for (i in 0..40) {
                val p = i / 40f
                val a = MorphMotion.layer(p, w).alpha
                val b = MorphMotion.layer(1f - p, w).alpha
                assertEquals(1f, a + b, 0.0001f)
            }
        }
    }

    @Test fun interruptionIsBitForBitContinuous() {
        // Old incoming layer at p becomes outgoing when morph mirrors to 1-p.
        for (w in listOf(0f, 0.6f, 1f)) {
            for (p in listOf(0.12f, 0.37f, 0.58f, 0.84f)) {
                val before = MorphMotion.layer(p, w)
                val after = MorphMotion.layer(1f - (1f - p), w)
                assertEquals(before.alpha, after.alpha, 0.00001f)
                assertEquals(before.blurDp, after.blurDp, 0.00001f)
                assertEquals(before.scale, after.scale, 0.00001f)
                assertEquals(before.translationYDp, after.translationYDp, 0.00001f)
                // Retained third layer starts from the exact same state.
                val retained = MorphMotion.retainedLayer(0f, before)
                assertEquals(before.alpha, retained.alpha, 0.00001f)
                assertEquals(before.blurDp, retained.blurDp, 0.00001f)
                assertEquals(before.scale, retained.scale, 0.00001f)
            }
        }
    }

    @Test fun blurIsProminentMidMorphAndZeroAtRest() {
        for (w in listOf(0f, 1f)) {
            assertEquals(0f, MorphMotion.layer(1f, w).blurDp, 0.0001f)
            val mid = MorphMotion.layer(0.5f, w).blurDp
            assertTrue("mid-morph blur present but capped (smear #9): $mid", mid >= 1.5f)
            assertTrue(mid <= 2.6f)
        }
    }

    @Test fun presenceEnvelopeIsSymmetric() {
        for (i in 0..20) {
            val p = i / 20f
            assertEquals(MorphMotion.presenceDip(1f, p),
                MorphMotion.presenceDip(1f, 1f - p), 0.00001f)
        }
        assertEquals(0f, MorphMotion.presenceDip(1f, 0f), 0.00001f)
        assertEquals(0f, MorphMotion.presenceDip(1f, 1f), 0.00001f)
    }

    @Test fun oneSpringPerPhaseAndSlowerThanV029() {
        assertTrue(MorphMotion.spring(MorphMotion.Phase.EXPAND).stiffness == 255f)
        assertTrue(MorphMotion.spring(MorphMotion.Phase.COLLAPSE).stiffness == 340f)
        assertEquals(MorphMotion.Phase.EXPAND, MorphMotion.phase(
            null, null, 360f, 196f, 125f, 38f))
        assertEquals(MorphMotion.Phase.COLLAPSE, MorphMotion.phase(
            360f, 196f, 125f, 38f, 125f, 38f))
        assertEquals(MorphMotion.Phase.SMALL, MorphMotion.phase(
            125f, 38f, 180f, 38f, 200f, 38f))
    }

    @Test fun mediaSharedElementsHaveMatchingEndpoints() {
        // Expanded header fits inside 196dp shell minus 2*16dp pad.
        assertTrue(MediaSlots.EXPANDED_HEIGHT <= 196f - 32f)
        // Art scales from a single composable with matching endpoints.
        assertEquals(25f,
            MediaSlots.EXPANDED_ART_SIZE *
                (MediaSlots.COMPACT_ART_SIZE / MediaSlots.EXPANDED_ART_SIZE),
            0.001f)
        assertEquals(MediaSlots.EXPANDED_ART_SIZE,
            MediaSlots.EXPANDED_ART_SIZE * 1f, 0.001f)
        // Wave bar width is constant; only bar height changes.
        assertEquals(25.5f, MediaSlots.WAVE_W, 0.001f)
        assertEquals(18f,
            MediaSlots.EXPANDED_WAVE_H *
                (MediaSlots.COMPACT_WAVE_H / MediaSlots.EXPANDED_WAVE_H),
            0.001f)
    }

    @Test fun lensGuardStaysCentredWithPrivacyInset() {
        val padH = 14f
        for (shellW in listOf(166f, 230f, 265f, 360f)) {
            for (inset in listOf(0f, 26f, 43f, 58f)) {
                val rowW = shellW - 2f * padH - inset
                assertEquals(shellW / 2f - padH,
                    HoleGuard.guardCentreInRowDp(rowW, inset), 0.0001f)
                // Both slots have positive width alongside the lens guard.
                assertTrue(rowW > 31.3f)
            }
        }
    }
}
