package com.gentastic.isle.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gentastic.isle.R
import com.gentastic.isle.data.IsleHaptics
import com.kyant.backdrop.Backdrop
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * iOS Settings design language, exact and flat:
 *
 *  - pure-black background, inset grouped lists on #1C1C1E
 *    cards, hairline separators inset past the icon tile,
 *    chevrons, coloured 29pt flat icon tiles with white glyphs
 *  - large 34pt bold titles, 17pt row labels, 13pt secondary
 *    footers, uppercase 13pt section headers, Inter throughout
 *    (free OFL, SF-like) instead of the system sans
 *  - NO liquid-glass buttons: actions are flat dark capsules
 *    (#1C1C1E on black, #2C2C2E inside a grouped card) with
 *    blue #0A84FF text, like Settings buttons. Press swells
 *    ~1.03 and brightens on a spring, with a haptic tick.
 *  - green #30D158 switches, iOS slider (blue track, white
 *    oval thumb), flat segmented control, flat search field.
 *
 * Glass survives only where it is the product: the floating
 * tab bar / blob and the progressive scroll-edge blur, which
 * sample the page backdrop (see MainActivity / Glass.kt).
 * The island overlay itself is untouched; this is only the app.
 */
object Ios {
    val Bg = Color(0xFF000000)
    val Group = Color(0xFF1C1C1E)          // secondarySystemGroupedBackground
    val GroupElevated = Color(0xFF2C2C2E)  // tertiarySystemGroupedBackground
    val Separator = Color(0xA6545458)      // separator rgba(84,84,88,.65)
    val Label = Color(0xFFFFFFFF)
    val Secondary = Color(0x99EBEBF5)      // secondaryLabel rgba(235,235,245,.6)
    val Tertiary = Color(0xFF48484A)
    val Fill = Color(0x3D767680)           // tertiarySystemFill
    val Blue = Color(0xFF0A84FF)
    val Green = Color(0xFF30D158)
    val Red = Color(0xFFFF453A)
    val Orange = Color(0xFFFF9F0A)
    val Yellow = Color(0xFFFFD60A)
    val Pink = Color(0xFFFF375F)
    val Purple = Color(0xFFBF5AF2)
    val Indigo = Color(0xFF5E5CE6)
    val Teal = Color(0xFF64D2FF)
    val Mint = Color(0xFF63E6BE)
    val Gray = Color(0xFF8E8E93)
    val SwitchOff = Color(0xFF39393D)
    val Chevron = Color(0x4DEBEBF5)      // tertiaryLabel rgba(235,235,245,.3)
    val ButtonBg = Color(0xFF1C1C1E)     // flat capsule on black
    val ButtonBgInGroup = Color(0xFF2C2C2E) // flat capsule inside a card
    val ButtonBgPressed = Color(0xFF3A3A3C)
    val SegmentSelected = Color(0xFF636366)
    val SliderTrackOff = Color(0xFF39393D)
}

/**
 * Brand wordmark: "isle" in modern bold cursive (Pacifico, OFL),
 * the same lettering baked into the launcher logo. The bundled
 * font is subset to just the wordmark glyphs (1.7 KB), so this
 * is ONLY for the word "isle" in headings/logo lockups -- body
 * text and other headings stay in the system sans.
 * Script x-height runs small, so callers size it ~1.3x the sans
 * heading it replaces.
 */
val IsleScript = FontFamily(Font(R.font.isle_script))

/**
 * Inter (SIL Open Font License 1.1, rsms/inter via Google
 * Fonts): the free SF-like sans used for ALL app text.
 * Static instances bundled in res/font (regular/medium/
 * semibold/bold); MainActivity also installs it as the
 * Material typography + LocalTextStyle family so plain
 * Text() call sites inherit it.
 */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

@Composable
fun IsleWordmark(fontSize: TextUnit, color: Color = Ios.Label,
                 modifier: Modifier = Modifier) {
    Text("isle", color = color, fontSize = fontSize,
        fontFamily = IsleScript, modifier = modifier)
}

enum class IosIconKind {
    Island, Music, Bell, Sparkle, Download, Drop, Layers, Mic, Phone,
    Install, Battery, Camera, Check, Heart, Gear, Refresh, Globe,
    Waveform, Info, Expand, Shield, Clock, Play, Pause, Next, Prev, Close, Search, Chai,
    Location, Bluetooth, Wifi, Plane, Moon, Silent, Flashlight,
    Accessibility, StatusBar
}

/**
 * The one heart shape used everywhere (tab bar, support card,
 * anywhere else): standard heart proportions, about 1.09:1
 * width to height -- not widened, not narrow. The outline is
 * a 24-unit heart grid (x 2..22, y 3..21.35, so 20 wide by
 * 18.35 tall) mapped with ONE uniform scale derived from the
 * smaller side and centred, so the ratio holds at every size
 * and in any box. Drawn width is 0.88 of the smaller side,
 * height 0.81 of it.
 */
fun heartPath(w: Float, h: Float): Path {
    val s = minOf(w, h)
    fun hx(x: Float) = w / 2f + (x - 12f) * s * 0.044f
    fun hy(y: Float) = h / 2f + (y - 12.175f) * s * 0.044f
    return Path().apply {
        moveTo(hx(12f), hy(21.35f))
        lineTo(hx(10.55f), hy(20.03f))
        cubicTo(hx(5.4f), hy(15.36f), hx(2f), hy(12.28f),
            hx(2f), hy(8.5f))
        cubicTo(hx(2f), hy(5.42f), hx(4.42f), hy(3f),
            hx(7.5f), hy(3f))
        cubicTo(hx(9.24f), hy(3f), hx(10.91f), hy(3.81f),
            hx(12f), hy(5.09f))
        cubicTo(hx(13.09f), hy(3.81f), hx(14.76f), hy(3f),
            hx(16.5f), hy(3f))
        cubicTo(hx(19.58f), hy(3f), hx(22f), hy(5.42f),
            hx(22f), hy(8.5f))
        cubicTo(hx(22f), hy(12.28f), hx(18.6f), hy(15.36f),
            hx(13.45f), hy(20.03f))
        close()
    }
}

/** SF-symbol-style line glyph, drawn on canvas (no emoji, no font). */
@Composable
fun IosGlyph(kind: IosIconKind, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val s = minOf(w, h)
        val sw = s * 0.09f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round)
        fun p(x: Float, y: Float) = Offset(w * x, h * y)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, p(x1, y1), p(x2, y2), sw, StrokeCap.Round)
        fun circle(cx: Float, cy: Float, r: Float, fill: Boolean = false) {
            if (fill) drawCircle(color, s * r, p(cx, cy))
            else drawCircle(color, s * r, p(cx, cy), style = stroke)
        }
        when (kind) {
            IosIconKind.Island -> {
                // Solid wide pill; lens and level bars are knocked
                // out of the fill so the bar shows through them.
                val pill = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRoundRect(RoundRect(
                        Rect(w * 0.03f, h * 0.27f, w * 0.97f, h * 0.73f),
                        CornerRadius(h * 0.23f, h * 0.23f)))
                    addOval(Rect(w * 0.17f, h * 0.41f, w * 0.35f, h * 0.59f))
                    listOf(0.62f to 0.40f, 0.73f to 0.33f, 0.84f to 0.45f)
                        .forEach { (x, top) ->
                            addRoundRect(RoundRect(
                                Rect(w * x, h * top, w * (x + 0.055f),
                                    h * (1f - top)),
                                CornerRadius(w * 0.028f, w * 0.028f)))
                        }
                }
                drawPath(pill, color)
            }
            IosIconKind.Music -> {
                // Filled double note: slanted beam, two stems,
                // elliptical heads -- one solid glyph.
                val beam = Path().apply {
                    moveTo(w * 0.36f, h * 0.30f)
                    lineTo(w * 0.78f, h * 0.16f)
                    lineTo(w * 0.78f, h * 0.34f)
                    lineTo(w * 0.36f, h * 0.48f); close()
                }
                drawPath(beam, color)
                drawRoundRect(color, p(0.36f, 0.30f),
                    Size(w * 0.085f, h * 0.44f),
                    CornerRadius(s * 0.04f, s * 0.04f))
                drawRoundRect(color, p(0.695f, 0.16f),
                    Size(w * 0.085f, h * 0.50f),
                    CornerRadius(s * 0.04f, s * 0.04f))
                drawOval(color, p(0.14f, 0.66f),
                    Size(w * 0.30f, h * 0.22f))
                drawOval(color, p(0.48f, 0.58f),
                    Size(w * 0.30f, h * 0.22f))
            }
            IosIconKind.Bell -> {
                val path = Path().apply {
                    moveTo(w * 0.50f, h * 0.14f)
                    cubicTo(w * 0.68f, h * 0.14f, w * 0.74f, h * 0.30f, w * 0.74f, h * 0.48f)
                    lineTo(w * 0.80f, h * 0.72f); lineTo(w * 0.20f, h * 0.72f)
                    lineTo(w * 0.26f, h * 0.48f)
                    cubicTo(w * 0.26f, h * 0.30f, w * 0.32f, h * 0.14f, w * 0.50f, h * 0.14f)
                    close()
                }
                drawPath(path, color)
                circle(0.50f, 0.84f, 0.07f, fill = true)
            }
            IosIconKind.Sparkle -> {
                val path = Path().apply {
                    moveTo(w * 0.50f, h * 0.06f)
                    quadraticBezierTo(w * 0.56f, h * 0.40f, w * 0.94f, h * 0.50f)
                    quadraticBezierTo(w * 0.56f, h * 0.60f, w * 0.50f, h * 0.94f)
                    quadraticBezierTo(w * 0.44f, h * 0.60f, w * 0.06f, h * 0.50f)
                    quadraticBezierTo(w * 0.44f, h * 0.40f, w * 0.50f, h * 0.06f)
                    close()
                }
                drawPath(path, color)
            }
            IosIconKind.Download -> {
                // Filled down arrow landing in a tray: solid shaft
                // and head, thick tray walls, no thin line work.
                // One union path: no shaft/head intersection seam.
                val arrow = Path().apply {
                    moveTo(w * 0.415f, h * 0.05f)
                    lineTo(w * 0.585f, h * 0.05f)
                    lineTo(w * 0.585f, h * 0.38f)
                    lineTo(w * 0.78f, h * 0.38f)
                    lineTo(w * 0.50f, h * 0.70f)
                    lineTo(w * 0.22f, h * 0.38f)
                    lineTo(w * 0.415f, h * 0.38f)
                    close()
                }
                drawPath(arrow, color)
                val tray = Path().apply {
                    moveTo(w * 0.13f, h * 0.58f)
                    lineTo(w * 0.26f, h * 0.58f)
                    lineTo(w * 0.26f, h * 0.79f)
                    lineTo(w * 0.74f, h * 0.79f)
                    lineTo(w * 0.74f, h * 0.58f)
                    lineTo(w * 0.87f, h * 0.58f)
                    lineTo(w * 0.87f, h * 0.84f)
                    quadraticBezierTo(w * 0.87f, h * 0.94f,
                        w * 0.77f, h * 0.94f)
                    lineTo(w * 0.23f, h * 0.94f)
                    quadraticBezierTo(w * 0.13f, h * 0.94f,
                        w * 0.13f, h * 0.84f)
                    close()
                }
                drawPath(tray, color)
            }
            IosIconKind.Install -> {
                // Same filled arrow-into-tray family as Download,
                // arrow a touch higher so the two stay distinct.
                val arrow = Path().apply {
                    moveTo(w * 0.425f, h * 0.04f)
                    lineTo(w * 0.575f, h * 0.04f)
                    lineTo(w * 0.575f, h * 0.32f)
                    lineTo(w * 0.73f, h * 0.32f)
                    lineTo(w * 0.50f, h * 0.60f)
                    lineTo(w * 0.27f, h * 0.32f)
                    lineTo(w * 0.425f, h * 0.32f)
                    close()
                }
                drawPath(arrow, color)
                val tray = Path().apply {
                    moveTo(w * 0.15f, h * 0.62f)
                    lineTo(w * 0.27f, h * 0.62f)
                    lineTo(w * 0.27f, h * 0.80f)
                    lineTo(w * 0.73f, h * 0.80f)
                    lineTo(w * 0.73f, h * 0.62f)
                    lineTo(w * 0.85f, h * 0.62f)
                    lineTo(w * 0.85f, h * 0.85f)
                    quadraticBezierTo(w * 0.85f, h * 0.94f,
                        w * 0.76f, h * 0.94f)
                    lineTo(w * 0.24f, h * 0.94f)
                    quadraticBezierTo(w * 0.15f, h * 0.94f,
                        w * 0.15f, h * 0.85f)
                    close()
                }
                drawPath(tray, color)
            }
            IosIconKind.Drop -> {
                val path = Path().apply {
                    moveTo(w * 0.50f, h * 0.08f)
                    cubicTo(w * 0.50f, h * 0.08f, w * 0.80f, h * 0.46f, w * 0.80f, h * 0.64f)
                    cubicTo(w * 0.80f, h * 0.82f, w * 0.66f, h * 0.92f, w * 0.50f, h * 0.92f)
                    cubicTo(w * 0.34f, h * 0.92f, w * 0.20f, h * 0.82f, w * 0.20f, h * 0.64f)
                    cubicTo(w * 0.20f, h * 0.46f, w * 0.50f, h * 0.08f, w * 0.50f, h * 0.08f)
                    close()
                }
                drawPath(path, color, style = stroke)
            }
            IosIconKind.Layers -> {
                drawRoundRect(color, p(0.14f, 0.30f), Size(w * 0.72f, h * 0.52f),
                    CornerRadius(s * 0.10f, s * 0.10f), style = stroke)
                line(0.26f, 0.18f, 0.86f, 0.18f)
            }
            IosIconKind.Mic -> {
                drawRoundRect(color, p(0.38f, 0.08f), Size(w * 0.24f, h * 0.48f),
                    CornerRadius(w * 0.12f, w * 0.12f), style = stroke)
                drawArc(color, 0f, 180f, false, p(0.24f, 0.30f),
                    Size(w * 0.52f, h * 0.52f), style = stroke)
                line(0.50f, 0.82f, 0.50f, 0.94f)
            }
            IosIconKind.Phone -> {
                val path = Path().apply {
                    moveTo(w * 0.24f, h * 0.14f)
                    cubicTo(w * 0.24f, h * 0.60f, w * 0.40f, h * 0.76f, w * 0.86f, h * 0.76f)
                    lineTo(w * 0.86f, h * 0.60f); lineTo(w * 0.66f, h * 0.56f)
                    cubicTo(w * 0.52f, h * 0.48f, w * 0.44f, h * 0.38f, w * 0.40f, h * 0.26f)
                    lineTo(w * 0.38f, h * 0.14f); close()
                }
                drawPath(path, color, style = stroke)
            }
            IosIconKind.Battery -> {
                drawRoundRect(color, p(0.08f, 0.30f), Size(w * 0.72f, h * 0.40f),
                    CornerRadius(s * 0.10f, s * 0.10f), style = stroke)
                drawRoundRect(color, p(0.13f, 0.36f), Size(w * 0.44f, h * 0.28f),
                    CornerRadius(s * 0.05f, s * 0.05f))
                line(0.88f, 0.42f, 0.88f, 0.58f)
            }
            IosIconKind.Camera -> {
                drawRoundRect(color, p(0.08f, 0.26f), Size(w * 0.84f, h * 0.56f),
                    CornerRadius(s * 0.10f, s * 0.10f), style = stroke)
                circle(0.50f, 0.54f, 0.16f)
                line(0.34f, 0.26f, 0.42f, 0.16f); line(0.58f, 0.16f, 0.66f, 0.26f)
            }
            IosIconKind.Check -> {
                line(0.20f, 0.54f, 0.42f, 0.76f); line(0.42f, 0.76f, 0.82f, 0.26f)
            }
            IosIconKind.Heart -> drawPath(heartPath(w, h), color)
            IosIconKind.Gear -> {
                circle(0.50f, 0.50f, 0.16f)
                for (i in 0 until 8) {
                    val a = i * PI / 4
                    line(0.50f + 0.26f * cos(a).toFloat(), 0.50f + 0.26f * sin(a).toFloat(),
                        0.50f + 0.40f * cos(a).toFloat(), 0.50f + 0.40f * sin(a).toFloat())
                }
            }
            IosIconKind.Refresh -> {
                // Bold open arc with a solid arrowhead at its
                // end, kept inside the box so nothing clips.
                drawArc(color, -20f, 310f, false, p(0.17f, 0.17f),
                    Size(w * 0.66f, h * 0.66f),
                    style = Stroke(width = sw * 1.30f, cap = StrokeCap.Round))
                val head = Path().apply {
                    moveTo(w * 0.763f, h * 0.245f)
                    lineTo(w * 0.651f, h * 0.061f)
                    lineTo(w * 0.563f, h * 0.305f)
                    close()
                }
                drawPath(head, color)
            }
            IosIconKind.Globe -> {
                circle(0.50f, 0.50f, 0.40f)
                drawArc(color, 90f, 180f, false, p(0.32f, 0.10f),
                    Size(w * 0.36f, h * 0.80f), style = stroke)
                drawArc(color, -90f, 180f, false, p(0.32f, 0.10f),
                    Size(w * 0.36f, h * 0.80f), style = stroke)
                line(0.12f, 0.50f, 0.88f, 0.50f)
            }
            IosIconKind.Waveform -> {
                val heights = listOf(0.30f, 0.58f, 0.86f, 0.48f, 0.70f, 0.36f)
                heights.forEachIndexed { i, hh ->
                    val x = 0.14f + i * 0.145f
                    line(x, 0.50f - hh / 2, x, 0.50f + hh / 2)
                }
            }
            IosIconKind.Info -> {
                circle(0.50f, 0.50f, 0.42f)
                circle(0.50f, 0.32f, 0.05f, fill = true)
                line(0.50f, 0.46f, 0.50f, 0.70f)
            }
            IosIconKind.Expand -> {
                line(0.38f, 0.14f, 0.14f, 0.14f); line(0.14f, 0.14f, 0.14f, 0.38f)
                line(0.14f, 0.14f, 0.40f, 0.40f)
                line(0.62f, 0.86f, 0.86f, 0.86f); line(0.86f, 0.86f, 0.86f, 0.62f)
                line(0.86f, 0.86f, 0.60f, 0.60f)
            }
            IosIconKind.Shield -> {
                val path = Path().apply {
                    moveTo(w * 0.50f, h * 0.08f)
                    lineTo(w * 0.82f, h * 0.20f); lineTo(w * 0.82f, h * 0.50f)
                    cubicTo(w * 0.82f, h * 0.74f, w * 0.66f, h * 0.86f, w * 0.50f, h * 0.94f)
                    cubicTo(w * 0.34f, h * 0.86f, w * 0.18f, h * 0.74f, w * 0.18f, h * 0.50f)
                    lineTo(w * 0.18f, h * 0.20f); close()
                }
                drawPath(path, color, style = stroke)
            }
            IosIconKind.Clock -> {
                circle(0.50f, 0.50f, 0.42f)
                line(0.50f, 0.50f, 0.50f, 0.28f); line(0.50f, 0.50f, 0.66f, 0.60f)
            }
            // Transport glyphs are FILLED shapes -- never emoji
            // text (a pause emoji rendered as an orange tile).
            IosIconKind.Play -> {
                // Rounded-corner triangle, optically centred.
                val path = Path().apply {
                    moveTo(w * 0.34f, h * 0.20f)
                    quadraticBezierTo(w * 0.34f, h * 0.13f,
                        w * 0.42f, h * 0.17f)
                    lineTo(w * 0.80f, h * 0.43f)
                    quadraticBezierTo(w * 0.88f, h * 0.50f,
                        w * 0.80f, h * 0.57f)
                    lineTo(w * 0.42f, h * 0.83f)
                    quadraticBezierTo(w * 0.34f, h * 0.87f,
                        w * 0.34f, h * 0.80f)
                    close()
                }
                drawPath(path, color)
            }
            IosIconKind.Pause -> {
                drawRoundRect(color, p(0.24f, 0.16f), Size(w * 0.20f, h * 0.68f),
                    CornerRadius(s * 0.05f, s * 0.05f))
                drawRoundRect(color, p(0.56f, 0.16f), Size(w * 0.20f, h * 0.68f),
                    CornerRadius(s * 0.05f, s * 0.05f))
            }
            IosIconKind.Next -> {
                // Double triangle, no bar.
                listOf(0.10f, 0.48f).forEach { x ->
                    val path = Path().apply {
                        moveTo(w * x, h * 0.22f)
                        quadraticBezierTo(w * x, h * 0.16f,
                            w * (x + 0.07f), h * 0.20f)
                        lineTo(w * (x + 0.36f), h * 0.44f)
                        quadraticBezierTo(w * (x + 0.42f), h * 0.50f,
                            w * (x + 0.36f), h * 0.56f)
                        lineTo(w * (x + 0.07f), h * 0.80f)
                        quadraticBezierTo(w * x, h * 0.84f,
                            w * x, h * 0.78f)
                        close()
                    }
                    drawPath(path, color)
                }
            }
            IosIconKind.Prev -> {
                listOf(0.90f, 0.52f).forEach { x ->
                    val path = Path().apply {
                        moveTo(w * x, h * 0.22f)
                        quadraticBezierTo(w * x, h * 0.16f,
                            w * (x - 0.07f), h * 0.20f)
                        lineTo(w * (x - 0.36f), h * 0.44f)
                        quadraticBezierTo(w * (x - 0.42f), h * 0.50f,
                            w * (x - 0.36f), h * 0.56f)
                        lineTo(w * (x - 0.07f), h * 0.80f)
                        quadraticBezierTo(w * x, h * 0.84f,
                            w * x, h * 0.78f)
                        close()
                    }
                    drawPath(path, color)
                }
            }
            IosIconKind.Close -> {
                line(0.28f, 0.28f, 0.72f, 0.72f); line(0.72f, 0.28f, 0.28f, 0.72f)
            }
            IosIconKind.Search -> {
                circle(0.42f, 0.42f, 0.26f); line(0.62f, 0.62f, 0.84f, 0.84f)
            }
            IosIconKind.Chai -> {
                // Cup with handle, saucer and steam curls.
                val cup = Path().apply {
                    moveTo(w * 0.16f, h * 0.42f); lineTo(w * 0.68f, h * 0.42f)
                    lineTo(w * 0.64f, h * 0.74f)
                    quadraticBezierTo(w * 0.62f, h * 0.84f, w * 0.50f, h * 0.84f)
                    lineTo(w * 0.34f, h * 0.84f)
                    quadraticBezierTo(w * 0.22f, h * 0.84f, w * 0.20f, h * 0.74f)
                    close()
                }
                drawPath(cup, color, style = stroke)
                drawArc(color, -70f, 140f, false, p(0.62f, 0.46f),
                    Size(w * 0.30f, h * 0.30f), style = stroke)
                line(0.14f, 0.94f, 0.72f, 0.94f)
                line(0.34f, 0.30f, 0.34f, 0.16f); line(0.52f, 0.30f, 0.52f, 0.16f)
            }
            IosIconKind.Location -> {
                // Map pin: round head tapering to a point, dot centre.
                val pin = Path().apply {
                    moveTo(w * 0.50f, h * 0.94f)
                    cubicTo(w * 0.50f, h * 0.94f, w * 0.16f, h * 0.62f,
                        w * 0.16f, h * 0.38f)
                    cubicTo(w * 0.16f, h * 0.18f, w * 0.31f, h * 0.06f,
                        w * 0.50f, h * 0.06f)
                    cubicTo(w * 0.69f, h * 0.06f, w * 0.84f, h * 0.18f,
                        w * 0.84f, h * 0.38f)
                    cubicTo(w * 0.84f, h * 0.62f, w * 0.50f, h * 0.94f,
                        w * 0.50f, h * 0.94f)
                    close()
                }
                drawPath(pin, color, style = stroke)
                circle(0.50f, 0.38f, 0.11f, fill = true)
            }
            IosIconKind.Bluetooth -> {
                // The bind-rune: stem with two triangles.
                line(0.38f, 0.14f, 0.62f, 0.34f)
                line(0.62f, 0.34f, 0.38f, 0.54f)
                line(0.38f, 0.54f, 0.62f, 0.74f)
                line(0.62f, 0.74f, 0.38f, 0.94f)
                line(0.38f, 0.14f, 0.38f, 0.94f)
                line(0.24f, 0.28f, 0.38f, 0.40f)
                line(0.24f, 0.80f, 0.38f, 0.68f)
            }
            IosIconKind.Wifi -> {
                // Three arcs over a dot.
                listOf(0.72f, 0.50f, 0.28f).forEach { d ->
                    drawArc(color, 225f, 90f, false,
                        p(0.50f - d / 2f, 0.78f - d / 2f),
                        Size(w * d, h * d), style = stroke)
                }
                circle(0.50f, 0.80f, 0.06f, fill = true)
            }
            IosIconKind.Plane -> {
                // Filled plane silhouette, nose up.
                val plane = Path().apply {
                    moveTo(w * 0.50f, h * 0.06f)
                    cubicTo(w * 0.56f, h * 0.06f, w * 0.58f, h * 0.16f,
                        w * 0.58f, h * 0.30f)
                    lineTo(w * 0.90f, h * 0.52f); lineTo(w * 0.90f, h * 0.66f)
                    lineTo(w * 0.58f, h * 0.56f); lineTo(w * 0.58f, h * 0.76f)
                    lineTo(w * 0.72f, h * 0.86f); lineTo(w * 0.72f, h * 0.94f)
                    lineTo(w * 0.50f, h * 0.88f); lineTo(w * 0.28f, h * 0.94f)
                    lineTo(w * 0.28f, h * 0.86f); lineTo(w * 0.42f, h * 0.76f)
                    lineTo(w * 0.42f, h * 0.56f); lineTo(w * 0.10f, h * 0.66f)
                    lineTo(w * 0.10f, h * 0.52f); lineTo(w * 0.42f, h * 0.30f)
                    cubicTo(w * 0.42f, h * 0.16f, w * 0.44f, h * 0.06f,
                        w * 0.50f, h * 0.06f)
                    close()
                }
                drawPath(plane, color)
            }
            IosIconKind.Moon -> {
                // Crescent: outer arc, inner arc back.
                val moon = Path().apply {
                    moveTo(w * 0.78f, h * 0.66f)
                    cubicTo(w * 0.70f, h * 0.84f, w * 0.54f, h * 0.94f,
                        w * 0.38f, h * 0.90f)
                    cubicTo(w * 0.18f, h * 0.84f, w * 0.08f, h * 0.64f,
                        w * 0.12f, h * 0.44f)
                    cubicTo(w * 0.16f, h * 0.24f, w * 0.34f, h * 0.10f,
                        w * 0.54f, h * 0.08f)
                    cubicTo(w * 0.40f, h * 0.20f, w * 0.34f, h * 0.36f,
                        w * 0.38f, h * 0.52f)
                    cubicTo(w * 0.43f, h * 0.68f, w * 0.60f, h * 0.72f,
                        w * 0.78f, h * 0.66f)
                    close()
                }
                drawPath(moon, color)
            }
            IosIconKind.Silent -> {
                // Bell outline with a slash through it.
                val bell = Path().apply {
                    moveTo(w * 0.50f, h * 0.16f)
                    cubicTo(w * 0.66f, h * 0.16f, w * 0.72f, h * 0.30f,
                        w * 0.72f, h * 0.46f)
                    lineTo(w * 0.78f, h * 0.68f); lineTo(w * 0.22f, h * 0.68f)
                    lineTo(w * 0.28f, h * 0.46f)
                    cubicTo(w * 0.28f, h * 0.30f, w * 0.34f, h * 0.16f,
                        w * 0.50f, h * 0.16f)
                    close()
                }
                drawPath(bell, color, style = stroke)
                circle(0.50f, 0.82f, 0.06f, fill = true)
                line(0.16f, 0.14f, 0.84f, 0.86f)
            }
            IosIconKind.Flashlight -> {
                // Torch: flared head, straight body, short rays.
                val torch = Path().apply {
                    moveTo(w * 0.34f, h * 0.30f); lineTo(w * 0.66f, h * 0.30f)
                    lineTo(w * 0.60f, h * 0.48f); lineTo(w * 0.60f, h * 0.92f)
                    lineTo(w * 0.40f, h * 0.92f); lineTo(w * 0.40f, h * 0.48f)
                    close()
                }
                drawPath(torch, color, style = stroke)
                line(0.50f, 0.08f, 0.50f, 0.20f)
                line(0.22f, 0.14f, 0.30f, 0.24f)
                line(0.78f, 0.14f, 0.70f, 0.24f)
                line(0.40f, 0.62f, 0.60f, 0.62f)
            }
            IosIconKind.Accessibility -> {
                // Figure with outstretched arms.
                circle(0.50f, 0.16f, 0.09f, fill = true)
                line(0.14f, 0.34f, 0.86f, 0.34f)
                line(0.50f, 0.34f, 0.50f, 0.62f)
                line(0.50f, 0.62f, 0.30f, 0.92f)
                line(0.50f, 0.62f, 0.70f, 0.92f)
            }
            IosIconKind.StatusBar -> {
                // Top strip with a centred pill and side dots.
                drawRoundRect(color, p(0.06f, 0.24f),
                    Size(w * 0.88f, h * 0.52f),
                    CornerRadius(s * 0.12f, s * 0.12f), style = stroke)
                drawRoundRect(color, p(0.36f, 0.42f),
                    Size(w * 0.28f, h * 0.16f),
                    CornerRadius(s * 0.08f, s * 0.08f))
                circle(0.18f, 0.50f, 0.045f, fill = true)
                circle(0.82f, 0.50f, 0.045f, fill = true)
            }
        }
    }
}

/** Coloured rounded icon tile, Settings-row style: flat fill,
 * no sheen/border (Settings tiles are flat paint). */
@Composable
fun IosIconTile(kind: IosIconKind, tile: Color, size: androidx.compose.ui.unit.Dp = 32.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.26f))
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(tile, tile.copy(alpha = 0.82f)))),
        contentAlignment = Alignment.Center,
    ) {
        IosGlyph(kind, Color.White, Modifier.size(size * 0.62f))
    }
}

/** Inset grouped list card with optional uppercase header / footer. */
@Composable
fun IosGroup(
    header: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column {
        if (header != null) Text(
            header.uppercase(), color = Ios.Secondary, fontFamily = Inter, fontSize = 13.sp,
            lineHeight = 18.sp, letterSpacing = (-0.08).sp,
            modifier = Modifier.padding(start = 16.dp, bottom = 7.dp),
        )
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Ios.Group),
            content = content,
        )
        if (footer != null) Text(
            footer, color = Ios.Secondary, fontFamily = Inter, fontSize = 13.sp, lineHeight = 18.sp,
            letterSpacing = (-0.08).sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        )
    }
}

/** Hairline separator, inset past the icon tile. */
@Composable
fun IosDivider(inset: androidx.compose.ui.unit.Dp = 60.dp) {
    // Hairline starts under the label (past the icon tile) and
    // stops short of the card's right edge, like the grouped
    // lists in the reference screenshots. Full-width dividers
    // were the onboarding tell.
    Box(Modifier.fillMaxWidth().padding(start = inset, end = 16.dp)
        .height(0.5.dp).background(Ios.Separator))
}

/** Standard settings row: icon tile, label (+subtitle), value/chevron.
 * Tappable rows highlight under the finger (no ripple). */
@Composable
fun IosRow(
    kind: IosIconKind? = null,
    tile: Color = Ios.Gray,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    valueColor: Color = Ios.Secondary,
    chevron: Boolean = false,
    titleColor: Color = Ios.Label,
    onClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val ctx = LocalContext.current
    val highlight by animateColorAsState(
        if (pressed && onClick != null) Ios.GroupElevated else Color.Transparent,
        spring(dampingRatio = 0.92f, stiffness = 460f), label = "rowHighlight")
    Row(
        Modifier.fillMaxWidth().background(highlight)
            .pressPhysics(interaction, scaleTo = 0.985f, blurMaxDp = 1.6f,
                haptic = if (onClick != null) IsleHaptics.Kind.SELECT else null)
            .then(if (onClick != null) Modifier.clickable(
                interactionSource = interaction,
                indication = null, onClick = {
                IsleHaptics.play(ctx, IsleHaptics.Kind.TAP)
                onClick?.invoke()
            }) else Modifier)
            .padding(horizontal = 16.dp, vertical = if (subtitle == null) 11.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (kind != null) {
            IosIconTile(kind, tile)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f).padding(end = if (value != null) 10.dp else 0.dp)) {
            Text(title, color = titleColor, fontFamily = Inter, fontSize = 17.sp,
                lineHeight = 22.sp, letterSpacing = (-0.41).sp)
            if (subtitle != null) Text(
                subtitle, color = Ios.Secondary, fontFamily = Inter, fontSize = 13.sp,
                lineHeight = 18.sp, letterSpacing = (-0.08).sp)
        }
        if (value != null) Text(value, color = valueColor, fontFamily = Inter, fontSize = 17.sp,
            lineHeight = 22.sp, letterSpacing = (-0.41).sp)
        if (chevron) {
            Spacer(Modifier.width(8.dp))
            Canvas(Modifier.size(8.dp, 14.dp)) {
                val sw = size.minDimension * 0.22f
                drawLine(Ios.Chevron, Offset(size.width * 0.2f, size.height * 0.08f),
                    Offset(size.width * 0.85f, size.height * 0.5f), sw, StrokeCap.Round)
                drawLine(Ios.Chevron, Offset(size.width * 0.85f, size.height * 0.5f),
                    Offset(size.width * 0.2f, size.height * 0.92f), sw, StrokeCap.Round)
            }
        }
    }
}

/** Switch: 51x31, green on, white knob. */
@Composable
fun IosSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val swell = animateFloatAsState(if (pressed) 1.03f else 1f,
        spring(dampingRatio = 0.68f, stiffness = 360f), label = "switchSwell")
    val knobX by animateDpAsState(if (checked) 22.dp else 2.dp,
        spring(dampingRatio = 0.88f, stiffness = 340f), label = "switch")
    val track by animateColorAsState(if (checked) Ios.Green else Ios.SwitchOff,
        spring(dampingRatio = 0.88f, stiffness = 340f), label = "switchTrack")
    Box(
        Modifier.pressPhysics(interaction, scaleTo = 0.94f, blurMaxDp = 2f,
                haptic = null)
            .size(51.dp, 31.dp).clip(CircleShape)
            .background(track)
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null, role = Role.Switch) {
                IsleHaptics.play(ctx, if (!checked)
                    IsleHaptics.Kind.TOGGLE_ON else IsleHaptics.Kind.TOGGLE_OFF)
                onChange(!checked)
            },
    ) {
        Box(
            Modifier.offset(x = knobX, y = 2.dp).size(27.dp)
                .shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White)
        )
    }
}

@Composable
fun IosToggleRow(
    kind: IosIconKind, tile: Color, title: String,
    subtitle: String? = null, initial: Boolean, onChange: (Boolean) -> Unit,
) {
    var v by remember(initial) { mutableStateOf(initial) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IosIconTile(kind, tile)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ios.Label, fontFamily = Inter, fontSize = 17.sp,
                lineHeight = 22.sp, letterSpacing = (-0.41).sp)
            if (subtitle != null) Text(
                subtitle, color = Ios.Secondary, fontFamily = Inter, fontSize = 13.sp,
                lineHeight = 18.sp, letterSpacing = (-0.08).sp)
        }
        Spacer(Modifier.width(10.dp))
        IosSwitch(v) { v = it; onChange(it) }
    }
}

/**
 * Segmented control: capsule track, ONE flat selected indicator
 * (#636366, iOS dark segmented) that slides between segments on
 * a spring. No glass, no gradient. Position is a layout-phase
 * offset reading an Animatable, so sliding never recomposes
 * the labels.
 */
@Composable
fun IosSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val ctx = LocalContext.current
    val sel = selected.coerceIn(0, options.lastIndex)
    val pos = remember { Animatable(sel.toFloat()) }
    LaunchedEffect(sel) {
        pos.animateTo(sel.toFloat(), spring(dampingRatio = 0.84f, stiffness = 230f))
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(CircleShape).background(Ios.Fill)
            .border(0.5.dp, Color.White.copy(alpha = 0.06f), CircleShape)
            .padding(2.dp),
    ) {
        val segW = maxWidth / options.size
        val segWPx = constraints.maxWidth / options.size.toFloat()
        Box(
            Modifier.offset { IntOffset((pos.value * segWPx).roundToInt(), 0) }
                .width(segW).height(28.dp)
                .shadow(2.dp, CircleShape, clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.35f),
                    spotColor = Color.Black.copy(alpha = 0.35f))
                .clip(CircleShape)
                .background(Ios.SegmentSelected),
        )
        Row(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, label ->
                val segInteraction = remember { MutableInteractionSource() }
                Box(
                    Modifier.weight(1f).height(28.dp)
                        .pressPhysics(segInteraction, scaleTo = 0.92f,
                            blurMaxDp = 2f, haptic = null)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = segInteraction,
                            indication = null) {
                            if (i != sel) IsleHaptics.play(ctx,
                                IsleHaptics.Kind.SELECT)
                            onSelect(i)
                        }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (i == sel) Ios.Label
                            else Ios.Label.copy(alpha = 0.75f),
                        fontFamily = Inter, fontSize = 13.sp,
                        lineHeight = 18.sp, letterSpacing = (-0.08).sp,
                        fontWeight = if (i == sel) FontWeight.SemiBold
                            else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Flat iOS Settings button: dark capsule (#1C1C1E on the black
 * page, #2C2C2E when it sits inside a #1C1C1E grouped card),
 * blue semibold text, no glass/gradient/rim/shadow stack.
 * Press: swells ~1.03 and brightens on a spring, haptic tick
 * on release-tap. Scale/colour read the animated press state
 * in draw/layout phase, so idle buttons cost zero redraws.
 *
 * [backdrop] is accepted for call-site compatibility and
 * deliberately ignored -- buttons no longer refract anything.
 */
@Composable
private fun FlatIosButton(
    text: String,
    enabled: Boolean,
    inGroup: Boolean,
    height: androidx.compose.ui.unit.Dp,
    textColor: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val ctx = LocalContext.current
    val press = animateFloatAsState(if (pressed && enabled) 1f else 0f,
        spring(dampingRatio = 0.68f, stiffness = 360f), label = "buttonPress")
    val shape = RoundedCornerShape(percent = 50)
    val baseBg = if (inGroup) Ios.ButtonBgInGroup else Ios.ButtonBg
    Box(
        Modifier.fillMaxWidth().height(height)
            .pressPhysics(interaction, scaleTo = 0.97f, blurMaxDp = 2.2f,
                haptic = if (enabled) IsleHaptics.Kind.SELECT else null)
            .graphicsLayer {
                val sc = 1f - press.value * 0.025f
                scaleX = sc; scaleY = sc
                alpha = if (enabled) 1f else 0.5f
            }
            .clip(shape)
            .drawBehind {
                // Brighten toward ButtonBgPressed as press -> 1.
                val p = press.value
                drawRect(Color(
                    red = baseBg.red + (Ios.ButtonBgPressed.red - baseBg.red) * p,
                    green = baseBg.green + (Ios.ButtonBgPressed.green - baseBg.green) * p,
                    blue = baseBg.blue + (Ios.ButtonBgPressed.blue - baseBg.blue) * p,
                ))
            }
            .clickable(
                interactionSource = interaction,
                indication = null, enabled = enabled) {
                IsleHaptics.play(ctx, IsleHaptics.Kind.TAP)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        // Signature blur: label dissolves/resolves on change
        // and softens under the finger, like the island morph.
        AnimatedContent(text, transitionSpec = {
            fadeIn(tween(650)) togetherWith fadeOut(tween(420))
        }, label = "buttonText") { label ->
            val entry = remember(label) { Animatable(8f) }
            LaunchedEffect(label) {
                entry.animateTo(0f, tween(700,
                    easing = androidx.compose.animation.core
                        .CubicBezierEasing(0.22f, 1f, 0.36f, 1f)))
            }
            Text(
                label, color = if (enabled) textColor else Ios.Secondary,
                fontFamily = Inter,
                fontSize = 17.sp, lineHeight = 22.sp,
                letterSpacing = (-0.41).sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.blur(
                    (entry.value + press.value * 2.6f).dp),
            )
        }
    }
}

/** Primary action: flat dark capsule, blue text (Settings style). */
@Composable
fun IosButton(
    text: String,
    enabled: Boolean = true,
    @Suppress("UNUSED_PARAMETER") backdrop: Backdrop? = null,
    onClick: () -> Unit,
) {
    FlatIosButton(text, enabled, inGroup = false, height = 50.dp,
        textColor = Ios.Blue, onClick = onClick)
}

/** Secondary action: same flat capsule, blue text. */
@Composable
fun IosSecondaryButton(
    text: String,
    enabled: Boolean = true,
    @Suppress("UNUSED_PARAMETER") backdrop: Backdrop? = null,
    onClick: () -> Unit,
) {
    FlatIosButton(text, enabled, inGroup = false, height = 50.dp,
        textColor = Ios.Blue, onClick = onClick)
}

/**
 * In-group action (Restart Island):
 * flat #2C2C2E capsule inset to the group's 16dp padding so it
 * reads as a button inside the #1C1C1E card. Pass inset = 0.dp
 * where the caller already pads (onboarding Skip). Default
 * text is blue; callers may pass a quieter colour (Skip).
 */
@Composable
fun IosPlainButton(
    text: String,
    color: Color = Ios.Blue,
    inset: androidx.compose.ui.unit.Dp = 16.dp,
    @Suppress("UNUSED_PARAMETER") backdrop: Backdrop? = null,
    onClick: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 8.dp)) {
        FlatIosButton(text, enabled = true, inGroup = inset > 0.dp,
            height = 44.dp, textColor = color, onClick = onClick)
    }
}

/**
 * iOS slider: 4dp rounded track, blue filled portion, dark
 * remainder, white oval thumb (30x24dp) with a soft shadow.
 * Drag or tap anywhere on the track; thumb swells while
 * dragging, haptic tick on grab and on hitting either end.
 * Value is hoisted; position reads it in layout phase.
 */
@Composable
fun IosSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val latestOnChange by rememberUpdatedState(onChange)
    var dragging by remember { mutableStateOf(false) }
    var atEnd by remember { mutableStateOf(false) }
    val swell = animateFloatAsState(if (dragging) 1.12f else 1f,
        spring(dampingRatio = 0.68f, stiffness = 360f), label = "sliderSwell")
    val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value - range.start) / span).coerceIn(0f, 1f)
    BoxWithConstraints(modifier.fillMaxWidth().height(32.dp)) {
        val thumbW = 30.dp
        val widthPx = constraints.maxWidth.toFloat()
        val thumbPx = with(LocalDensity.current) { thumbW.toPx() }
        val usablePx = (widthPx - thumbPx).coerceAtLeast(1f)
        var lastTickStep = -1
        fun setFromX(x: Float) {
            val f = ((x - thumbPx / 2f) / usablePx).coerceIn(0f, 1f)
            val end = f <= 0f || f >= 1f
            // Selection tick per 2% step, rigid tick at the ends.
            val step = (f * 50f).toInt()
            if (end && !atEnd) IsleHaptics.play(ctx,
                IsleHaptics.Kind.SLIDER_END)
            else if (step != lastTickStep && lastTickStep >= 0)
                IsleHaptics.play(ctx, IsleHaptics.Kind.SLIDER)
            lastTickStep = step
            atEnd = end
            latestOnChange(range.start + f * span)
        }
        // Track, inset by half the thumb so the fill ends
        // under the thumb centre, like UISlider.
        Box(
            Modifier.align(Alignment.Center)
                .fillMaxWidth().padding(horizontal = thumbW / 2)
                .height(4.dp).clip(CircleShape).background(Ios.SliderTrackOff),
        ) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight()
                .clip(CircleShape).background(Ios.Blue))
        }
        // White oval thumb.
        Box(
            Modifier.align(Alignment.CenterStart)
                .offset { IntOffset((fraction * usablePx).roundToInt(), 0) }
                .pressPhysicsValue(dragging, scaleTo = 1.06f,
                    blurMaxDp = 1.8f, haptic = null)
                .graphicsLayer { scaleX = swell.value; scaleY = swell.value }
                .size(thumbW, 24.dp)
                .shadow(3.dp, CircleShape, clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.4f),
                    spotColor = Color.Black.copy(alpha = 0.4f))
                .clip(CircleShape).background(Color.White)
                .border(0.5.dp, Color.Black.copy(alpha = 0.08f), CircleShape),
        )
        // Gesture surface over the whole control.
        Box(
            Modifier.fillMaxSize()
                .pointerInput(widthPx, range) {
                    detectTapGestures { offset -> setFromX(offset.x) }
                }
                .pointerInput(widthPx, range) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            IsleHaptics.play(ctx, IsleHaptics.Kind.SELECT)
                            setFromX(offset.x)
                        },
                        onDragEnd = { dragging = false; atEnd = false },
                        onDragCancel = { dragging = false; atEnd = false },
                    ) { change, _ ->
                        change.consume()
                        setFromX(change.position.x)
                    }
                },
        )
    }
}

/**
 * Flat search field, Settings style: #1C1C1E capsule (the
 * grouped-card colour on the black page), magnifier glyph,
 * secondary placeholder, clear button while typing. No glass.
 * Focus only deepens the hairline slightly.
 */
@Composable
fun IosSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "Search",
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier.fillMaxWidth().height(40.dp)
            .clip(shape)
            .background(Ios.Group)
            .border(0.5.dp,
                Color.White.copy(alpha = if (focused) 0.16f else 0.06f), shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IosGlyph(IosIconKind.Search, Ios.Secondary, Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(
                placeholder, color = Ios.Secondary, fontFamily = Inter,
                fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.41).sp)
            BasicTextField(
                value = value, onValueChange = onValueChange,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = Ios.Label, fontFamily = Inter, fontSize = 17.sp,
                    lineHeight = 22.sp, letterSpacing = (-0.41).sp),
                cursorBrush = SolidColor(Ios.Blue),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            val clearInteraction = remember { MutableInteractionSource() }
            Box(
                Modifier.size(20.dp)
                    .pressPhysics(clearInteraction, scaleTo = 0.88f)
                    .clip(CircleShape)
                    .background(Ios.Tertiary)
                    .clickable(
                        interactionSource = clearInteraction,
                        indication = null) { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                IosGlyph(IosIconKind.Close, Color.White, Modifier.size(11.dp))
            }
        }
    }
}

/** Large title, aligned with the grouped cards below it. */
@Composable
fun IosLargeTitle(title: String) {
    Text(
        title, color = Ios.Label, fontFamily = Inter, fontSize = 34.sp, fontWeight = FontWeight.Bold,
        lineHeight = 41.sp, letterSpacing = (-0.4).sp,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
    )
}
