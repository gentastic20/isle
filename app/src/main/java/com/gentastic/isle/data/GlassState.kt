package com.gentastic.isle.data
import kotlinx.coroutines.flow.MutableStateFlow
/** Live glass state shared service -> UI.
 *
 * crossBlur is the only entry: whether SurfaceFlinger cross-window
 * blur is currently enabled (API 31+; OEM/Battery-Saver can
 * disable it -- reported off on many Samsung builds). When on,
 * Search can blur the real backdrop behind a translucent shell;
 * when off, the black shell with the liquid-glass rim is the look.
 *
 * Liquid glass itself needs no live state: it is always on, lit
 * from a fixed direction, with no screen capture, no tilt sensor
 * and no frame clock (see ui/Glass.kt). The old light/frame/
 * capture fields went with the old screen-capture service. */
object GlassState{
 val crossBlur=MutableStateFlow(false)}
