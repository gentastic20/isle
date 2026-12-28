package com.gentastic.isle.ui

/** Shared-element slot arithmetic for compact/expanded media.
 * Both the static content and SharedMediaGlide read these exact
 * numbers so the art and waveform land without a size/position
 * jump at either end of a morph. */
internal object MediaSlots {
    const val COMPACT_ART_X = 14f
    const val COMPACT_ART_Y = 6.5f
    const val COMPACT_ART_SIZE = 23f
    const val EXPANDED_ART_X = 18f
    const val EXPANDED_ART_Y = 16f
    const val EXPANDED_ART_SIZE = 56f
    const val WAVE_W = 23f // 5 bars * 3dp + 4 gaps * 2dp
    const val COMPACT_WAVE_H = 14f
    const val EXPANDED_WAVE_H = 18f
    const val COMPACT_WAVE_Y = 12f
    const val EXPANDED_WAVE_Y = 35f

    fun compactWaveX(compactW: Float) = compactW - 14f - WAVE_W
    fun expandedWaveX(expandedW: Float) = expandedW - 18f - WAVE_W

    /** Total height of MediaExpanded's column: art + 10 + scrubber
     * 16 + time row 16 + 4 + transport 56 = 158dp, inside the
     * 196dp shell minus 2*16dp padding (164dp). */
    const val EXPANDED_HEIGHT = 158f
}
