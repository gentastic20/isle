package com.gentastic.isle.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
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
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Settings-style design language (dark grouped lists,
 * liquid-glass chrome):
 *
 *  - pure-black background, inset grouped lists on #1C1C1E
 *    cards with hairline separators inset past the icon
 *  - large 34pt bold titles, 17pt row labels, 13pt secondary
 *    footers, uppercase 13pt section headers
 *  - coloured 29pt rounded icon tiles with white line glyphs
 *    (drawn, no icon font / emoji)
 *  - green #30D158 switches, blue #0A84FF accent, glass search
 *    field, and liquid-glass buttons throughout: refracting
 *    (drawBackdrop) where a backdrop legitimately sits behind
 *    the button, refined translucent surface glass matching the
 *    tab-bar blob where it does not. No tint colour anywhere --
 *    Gen rejected the blue/orange tinted variants, and the old
 *    chunky grey-gradient fake glass.
 *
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

@Composable
fun IsleWordmark(fontSize: TextUnit, color: Color = Ios.Label,
                 modifier: Modifier = Modifier) {
    Text("isle", color = color, fontSize = fontSize,
        fontFamily = IsleScript, modifier = modifier)
}

enum class IosIconKind {
    Island, Music, Bell, Sparkle, Download, Drop, Layers, Mic, Phone,
    Install, Battery, Camera, Check, Heart, Gear, Refresh, Globe,
    Waveform, Info, Expand, Shield, Clock, Play, Pause, Next, Prev, Close, Search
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
                drawRoundRect(color, p(0.06f, 0.30f), Size(w * 0.88f, h * 0.40f),
                    CornerRadius(h * 0.20f, h * 0.20f), style = stroke)
                circle(0.50f, 0.50f, 0.07f, fill = true)
            }
            IosIconKind.Music -> {
                line(0.38f, 0.72f, 0.38f, 0.24f); line(0.74f, 0.64f, 0.74f, 0.16f)
                line(0.38f, 0.24f, 0.74f, 0.16f)
                drawCircle(color, s * 0.13f, p(0.27f, 0.74f))
                drawCircle(color, s * 0.13f, p(0.63f, 0.66f))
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
                drawPath(path, color, style = stroke)
                circle(0.50f, 0.84f, 0.06f, fill = true)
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
                line(0.50f, 0.12f, 0.50f, 0.62f)
                line(0.32f, 0.46f, 0.50f, 0.64f); line(0.68f, 0.46f, 0.50f, 0.64f)
                line(0.18f, 0.82f, 0.82f, 0.82f)
            }
            IosIconKind.Install -> {
                line(0.50f, 0.10f, 0.50f, 0.54f)
                line(0.34f, 0.38f, 0.50f, 0.56f); line(0.66f, 0.38f, 0.50f, 0.56f)
                val path = Path().apply {
                    moveTo(w * 0.16f, h * 0.62f); lineTo(w * 0.16f, h * 0.88f)
                    lineTo(w * 0.84f, h * 0.88f); lineTo(w * 0.84f, h * 0.62f)
                }
                drawPath(path, color, style = stroke)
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
            IosIconKind.Heart -> {
                val path = Path().apply {
                    moveTo(w * 0.50f, h * 0.86f)
                    cubicTo(w * 0.10f, h * 0.58f, w * 0.14f, h * 0.18f, w * 0.34f, h * 0.18f)
                    cubicTo(w * 0.44f, h * 0.18f, w * 0.50f, h * 0.26f, w * 0.50f, h * 0.32f)
                    cubicTo(w * 0.50f, h * 0.26f, w * 0.56f, h * 0.18f, w * 0.66f, h * 0.18f)
                    cubicTo(w * 0.86f, h * 0.18f, w * 0.90f, h * 0.58f, w * 0.50f, h * 0.86f)
                    close()
                }
                drawPath(path, color)
            }
            IosIconKind.Gear -> {
                circle(0.50f, 0.50f, 0.16f)
                for (i in 0 until 8) {
                    val a = i * PI / 4
                    line(0.50f + 0.26f * cos(a).toFloat(), 0.50f + 0.26f * sin(a).toFloat(),
                        0.50f + 0.40f * cos(a).toFloat(), 0.50f + 0.40f * sin(a).toFloat())
                }
            }
            IosIconKind.Refresh -> {
                drawArc(color, -40f, 290f, false, p(0.16f, 0.16f),
                    Size(w * 0.68f, h * 0.68f), style = stroke)
                line(0.86f, 0.14f, 0.84f, 0.36f); line(0.86f, 0.14f, 0.64f, 0.16f)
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
                val path = Path().apply {
                    moveTo(w * 0.30f, h * 0.16f)
                    lineTo(w * 0.84f, h * 0.50f); lineTo(w * 0.30f, h * 0.84f); close()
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
                val path = Path().apply {
                    moveTo(w * 0.14f, h * 0.20f)
                    lineTo(w * 0.58f, h * 0.50f); lineTo(w * 0.14f, h * 0.80f); close()
                }
                drawPath(path, color)
                drawRoundRect(color, p(0.66f, 0.20f), Size(w * 0.16f, h * 0.60f),
                    CornerRadius(s * 0.04f, s * 0.04f))
            }
            IosIconKind.Prev -> {
                val path = Path().apply {
                    moveTo(w * 0.86f, h * 0.20f)
                    lineTo(w * 0.42f, h * 0.50f); lineTo(w * 0.86f, h * 0.80f); close()
                }
                drawPath(path, color)
                drawRoundRect(color, p(0.18f, 0.20f), Size(w * 0.16f, h * 0.60f),
                    CornerRadius(s * 0.04f, s * 0.04f))
            }
            IosIconKind.Close -> {
                line(0.28f, 0.28f, 0.72f, 0.72f); line(0.72f, 0.28f, 0.28f, 0.72f)
            }
            IosIconKind.Search -> {
                circle(0.42f, 0.42f, 0.26f); line(0.62f, 0.62f, 0.84f, 0.84f)
            }
        }
    }
}

/** Coloured rounded icon tile, Settings-row style, with a soft
 * top sheen and hairline so it reads as a lit surface, not flat
 * paint. */
@Composable
fun IosIconTile(kind: IosIconKind, tile: Color, size: androidx.compose.ui.unit.Dp = 29.dp) {
    val shape = RoundedCornerShape(size * 0.24f)
    Box(
        Modifier.size(size).clip(shape).background(tile)
            .background(Brush.verticalGradient(listOf(
                Color.White.copy(alpha = 0.20f),
                Color.White.copy(alpha = 0f),
                Color.Black.copy(alpha = 0.14f))))
            .border(0.5.dp, Color.White.copy(alpha = 0.14f), shape),
        contentAlignment = Alignment.Center,
    ) {
        IosGlyph(kind, Color.White, Modifier.size(size * 0.66f))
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
            header.uppercase(), color = Ios.Secondary, fontSize = 13.sp,
            lineHeight = 18.sp, letterSpacing = (-0.08).sp,
            modifier = Modifier.padding(start = 16.dp, bottom = 7.dp),
        )
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Ios.Group),
            content = content,
        )
        if (footer != null) Text(
            footer, color = Ios.Secondary, fontSize = 13.sp, lineHeight = 18.sp,
            letterSpacing = (-0.08).sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        )
    }
}

/** Hairline separator, inset past the icon tile. */
@Composable
fun IosDivider(inset: androidx.compose.ui.unit.Dp = 57.dp) {
    Box(Modifier.fillMaxWidth().padding(start = inset).height(0.5.dp).background(Ios.Separator))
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
    val highlight by animateColorAsState(
        if (pressed && onClick != null) Ios.GroupElevated else Color.Transparent,
        spring(dampingRatio = 0.9f, stiffness = 700f), label = "rowHighlight")
    Row(
        Modifier.fillMaxWidth().background(highlight)
            .then(if (onClick != null) Modifier.clickable(
                interactionSource = interaction,
                indication = null, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = if (subtitle == null) 7.5.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (kind != null) {
            IosIconTile(kind, tile)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = titleColor, fontSize = 17.sp,
                lineHeight = 22.sp, letterSpacing = (-0.41).sp)
            if (subtitle != null) Text(
                subtitle, color = Ios.Secondary, fontSize = 13.sp,
                lineHeight = 18.sp, letterSpacing = (-0.08).sp)
        }
        if (value != null) Text(value, color = valueColor, fontSize = 17.sp,
            lineHeight = 22.sp, letterSpacing = (-0.41).sp)
        if (chevron) {
            Spacer(Modifier.width(8.dp))
            Canvas(Modifier.size(8.dp, 14.dp)) {
                val sw = size.minDimension * 0.22f
                drawLine(Ios.Tertiary, Offset(size.width * 0.2f, size.height * 0.08f),
                    Offset(size.width * 0.85f, size.height * 0.5f), sw, StrokeCap.Round)
                drawLine(Ios.Tertiary, Offset(size.width * 0.85f, size.height * 0.5f),
                    Offset(size.width * 0.2f, size.height * 0.92f), sw, StrokeCap.Round)
            }
        }
    }
}

/** Switch: 51x31, green on, white knob. */
@Composable
fun IosSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val knobX by animateDpAsState(if (checked) 22.dp else 2.dp,
        spring(dampingRatio = 0.85f, stiffness = 500f), label = "switch")
    val track by animateColorAsState(if (checked) Ios.Green else Ios.SwitchOff,
        spring(dampingRatio = 0.85f, stiffness = 500f), label = "switchTrack")
    Box(
        Modifier.size(51.dp, 31.dp).clip(CircleShape)
            .background(track)
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, role = Role.Switch) { onChange(!checked) },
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
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IosIconTile(kind, tile)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ios.Label, fontSize = 17.sp,
                lineHeight = 22.sp, letterSpacing = (-0.41).sp)
            if (subtitle != null) Text(
                subtitle, color = Ios.Secondary, fontSize = 13.sp,
                lineHeight = 18.sp, letterSpacing = (-0.08).sp)
        }
        Spacer(Modifier.width(10.dp))
        IosSwitch(v) { v = it; onChange(it) }
    }
}

/**
 * Segmented control: capsule track, ONE selected indicator that
 * slides between segments on a spring, like the tab-bar blob.
 * The indicator is the same refined surface glass as the blob --
 * translucent white, specular edge, soft shadow -- never the
 * chunky grey gradient stack that read as a button inside the
 * track. Position is a layout-phase offset reading an
 * Animatable, so sliding never recomposes the labels.
 */
@Composable
fun IosSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val sel = selected.coerceIn(0, options.lastIndex)
    val pos = remember { Animatable(sel.toFloat()) }
    LaunchedEffect(sel) {
        pos.animateTo(sel.toFloat(), spring(dampingRatio = 0.82f, stiffness = 420f))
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
                .shadow(3.dp, CircleShape, clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.35f),
                    spotColor = Color.Black.copy(alpha = 0.35f))
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(
                    Color.White.copy(alpha = 0.20f),
                    Color.White.copy(alpha = 0.13f))))
                .border(0.5.dp, Brush.verticalGradient(listOf(
                    Color.White.copy(alpha = 0.45f),
                    Color.White.copy(alpha = 0.10f),
                    Color.White.copy(alpha = 0.25f))), CircleShape),
        )
        Row(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, label ->
                Box(
                    Modifier.weight(1f).height(28.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null) { onSelect(i) }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (i == sel) Ios.Label
                            else Ios.Label.copy(alpha = 0.75f),
                        fontSize = 13.sp,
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
 * Liquid-glass button, Kyant LiquidButton style, clear and
 * untinted. Two honest variants:
 *
 *  - [backdrop] supplied (the button floats OVER recorded
 *    content, e.g. the onboarding CTA over the permission list):
 *    true refraction via drawBackdrop -- vibrancy, light blur,
 *    lens with depth effect, library highlight + shadow -- the
 *    same recipe as the tab bar and its blob.
 *  - No backdrop (in-flow buttons inside a grouped card, where
 *    the only thing behind is flat card/black and the button
 *    sits inside the very layer the tab bar records, so sampling
 *    it would be circular): refined surface glass matching the
 *    tab blob -- translucent white surface (never an opaque grey
 *    gradient), the AGSL liquidGlass rim for fresnel/specular/
 *    dispersion, and a hairline specular edge brightest at top.
 *
 * Press is a gel response -- capsule swells slightly, surface
 * brightens, rim widens -- all read in draw/layout phase from
 * the animated press state, so a press never recomposes the
 * label and idle buttons cost zero redraws.
 */
@Composable
private fun LiquidGlassButton(
    text: String,
    enabled: Boolean,
    primary: Boolean,
    height: androidx.compose.ui.unit.Dp,
    textColor: Color,
    backdrop: Backdrop?,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press = animateFloatAsState(if (pressed && enabled) 1f else 0f,
        spring(dampingRatio = 0.62f, stiffness = 520f), label = "liquidPress")
    val shape = RoundedCornerShape(percent = 50)
    val density = LocalDensity.current
    val blurPx = with(density) { 2.dp.toPx() }
    val lensPx = with(density) { 16.dp.toPx() }
    // Surface alpha matched to the tab blob (white 0.14): primary
    // a touch brighter, secondary quieter, press lifts both.
    val base = if (primary) 0.15f else 0.09f
    val refracting = backdrop != null && Build.VERSION.SDK_INT >= 33
    val glass = if (backdrop != null && Build.VERSION.SDK_INT >= 33) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(blurPx)
                lens(lensPx, lensPx, depthEffect = true)
            },
            highlight = { Highlight.Default },
            shadow = { Shadow.Default },
            onDrawSurface = {
                drawRect(Color.White.copy(
                    alpha = base + press.value * 0.10f))
            },
        )
    } else {
        Modifier.drawBehind {
            val p = press.value
            val top = base + 0.05f + p * 0.10f
            val mid = base + p * 0.08f
            val bottom = base - 0.02f + p * 0.06f
            drawRect(Brush.verticalGradient(
                0f to Color.White.copy(alpha = top.coerceIn(0f, 1f)),
                0.45f to Color.White.copy(alpha = mid.coerceIn(0f, 1f)),
                1f to Color.White.copy(alpha = bottom.coerceIn(0f, 1f)),
            ))
        }
    }
    Box(
        Modifier.fillMaxWidth().height(height)
            .graphicsLayer {
                val s = 1f + press.value * 0.03f
                scaleX = s; scaleY = s
                alpha = if (enabled) 1f else 0.5f
            }
            // drawBackdrop brings its own shadow/highlight and
            // clips to the shape; the surface variant needs both.
            .then(if (refracting) Modifier else Modifier
                .shadow(8.dp, shape, clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.35f),
                    spotColor = Color.Black.copy(alpha = 0.35f))
                .clip(shape))
            .then(glass)
            // Fresnel rim / specular / dispersion over either
            // variant; press widens and brightens it in draw phase.
            .liquidGlass(
                time = rememberGlassTime(), radiusDp = 50f,
                intensity = if (enabled) 0.9f else 0.4f,
                shape = shape, pressProvider = { press.value })
            // Hairline specular edge, brightest where it faces
            // the light (top), fainter counter-edge below.
            .drawBehind {
                val p = press.value
                val w = 1.dp.toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(
                        Color.White.copy(alpha = 0.55f + p * 0.30f),
                        Color.White.copy(alpha = 0.12f + p * 0.08f),
                        Color.White.copy(alpha = 0.30f + p * 0.15f))),
                    topLeft = Offset(w / 2, w / 2),
                    size = Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius(size.height / 2, size.height / 2),
                    style = Stroke(width = w),
                )
            }
            .clickable(
                interactionSource = interaction,
                indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (enabled) textColor else Ios.Secondary,
            fontSize = 17.sp, lineHeight = 22.sp,
            letterSpacing = (-0.41).sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Primary button: liquid-glass capsule. Pass [backdrop] only
 * when the button floats over content recorded as that backdrop
 * (never from inside the recorded layer itself). */
@Composable
fun IosButton(
    text: String,
    enabled: Boolean = true,
    backdrop: Backdrop? = null,
    onClick: () -> Unit,
) {
    LiquidGlassButton(text, enabled, primary = true, height = 50.dp,
        textColor = Ios.Label, backdrop = backdrop, onClick = onClick)
}

/** Secondary button: same capsule, quieter surface. */
@Composable
fun IosSecondaryButton(
    text: String,
    enabled: Boolean = true,
    backdrop: Backdrop? = null,
    onClick: () -> Unit,
) {
    LiquidGlassButton(text, enabled, primary = false, height = 50.dp,
        textColor = Ios.Label, backdrop = backdrop, onClick = onClick)
}

/**
 * In-group action button (Restart Island, Make Isle the
 * Assistant, ...): same liquid-glass capsule, inset to the
 * group's 16dp padding so it floats inside the card instead of
 * touching its edges. Pass inset = 0.dp where the caller
 * already pads (the onboarding Skip button).
 */
@Composable
fun IosPlainButton(
    text: String,
    color: Color = Ios.Label,
    inset: androidx.compose.ui.unit.Dp = 16.dp,
    backdrop: Backdrop? = null,
    onClick: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 8.dp)) {
        LiquidGlassButton(text, enabled = true, primary = false,
            height = 44.dp, textColor = color, backdrop = backdrop,
            onClick = onClick)
    }
}

/**
 * Glass search field, Settings/Contacts style: translucent
 * capsule, magnifier glyph, secondary placeholder, clear button
 * while typing. Surface glass (it lives in the scrolling page,
 * so no backdrop sampling); focus brightens the specular edge.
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
            .background(Brush.verticalGradient(listOf(
                Color.White.copy(alpha = 0.13f),
                Color.White.copy(alpha = 0.08f))))
            .liquidGlass(
                time = rememberGlassTime(), radiusDp = 50f,
                intensity = 0.65f, shape = shape)
            .border(0.5.dp, Brush.verticalGradient(listOf(
                Color.White.copy(alpha = if (focused) 0.50f else 0.32f),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.20f))), shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IosGlyph(IosIconKind.Search, Ios.Secondary, Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(
                placeholder, color = Ios.Secondary, fontSize = 17.sp,
                lineHeight = 22.sp, letterSpacing = (-0.41).sp)
            BasicTextField(
                value = value, onValueChange = onValueChange,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = Ios.Label, fontSize = 17.sp,
                    lineHeight = 22.sp, letterSpacing = (-0.41).sp),
                cursorBrush = SolidColor(Ios.Blue),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(20.dp).clip(CircleShape)
                    .background(Ios.Tertiary)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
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
        title, color = Ios.Label, fontSize = 34.sp, fontWeight = FontWeight.Bold,
        lineHeight = 41.sp, letterSpacing = (-0.4).sp,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
    )
}
