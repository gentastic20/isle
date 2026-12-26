package com.gentastic.isle.data
import kotlinx.coroutines.flow.MutableStateFlow
/** Live glass inputs shared service -> UI.
 * crossBlur: SurfaceFlinger cross-window blur currently enabled
 * (API 31+; OEM/Battery-Saver can disable -- reported off on many
 * Samsung builds). lightX/lightY: specular light direction, base
 * top-left, nudged by device tilt like Apple's movement-reactive
 * highlights. Plain volatile floats: read in draw phase only. */
object GlassState{
 val crossBlur=MutableStateFlow(false)
 @Volatile var lightX=-0.55f
 @Volatile var lightY=-0.83f}
