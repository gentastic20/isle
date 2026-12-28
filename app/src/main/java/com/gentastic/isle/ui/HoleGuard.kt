package com.gentastic.isle.ui

/** Keeps the empty centre spacer of HoleSlots on the physical lens
 * when an in-shell privacy disc forces an asymmetric trailing inset.
 * The row is inset by [mirroredInset] on both sides, so the guard's
 * centre in row coordinates is (rowWidth + shift) / 2. */
internal object HoleGuard {
    fun mirroredInset(trailingInsetDp: Float) = trailingInsetDp.coerceAtLeast(0f)

    fun guardCentreInRowDp(rowWidthDp: Float, shiftDp: Float) =
        (rowWidthDp + mirroredInset(shiftDp)) / 2f
}
