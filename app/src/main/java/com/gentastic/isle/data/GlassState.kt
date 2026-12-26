package com.gentastic.isle.data
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.flow.MutableStateFlow
/** Live glass inputs shared service -> UI.
 * crossBlur: SurfaceFlinger cross-window blur currently enabled
 * (API 31+; OEM/Battery-Saver can disable -- reported off on many
 * Samsung builds). lightX/lightY: specular light direction, base
 * top-left, nudged by device tilt like Apple's movement-reactive
 * highlights. Plain volatile floats: read in draw phase only.
 *
 * True glass (opt-in MediaProjection, GlassCaptureService):
 * frameState is the latest captured top-strip bitmap (0.4x res).
 * It is a Compose snapshot state read ONLY inside drawBehind, so a
 * new frame invalidates drawing, never composition. captureScale
 * is bitmap px per screen px. captureActive/status drive the
 * settings toggle; when inactive or frame is null the island
 * falls back to the neutral rim over the black shell. */
object GlassState{
 val crossBlur=MutableStateFlow(false)
 @Volatile var lightX=-0.55f
 @Volatile var lightY=-0.83f
 val frameState=mutableStateOf<Bitmap?>(null)
 val captureActive=MutableStateFlow(false)
 val captureStatus=MutableStateFlow<String?>(null)
 @Volatile var captureScale=0.4f
 fun clearFrame(){frameState.value=null}}
