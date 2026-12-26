package com.gentastic.isle.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gentastic.isle.data.IslandState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Apple-geometry island with real icon/text blur morphs.
 *
 * Fast / low RAM rules:
 * - Blur is a RenderEffect (API 31+ = minSdk) attached only mid-morph
 *   (~320ms); at rest there is no blur layer, no infinite animation
 *   (equalizer runs only while media plays), and frames stop on settle.
 * - Same-type updates (new track, timer tick) swap in place, no morph.
 * - App icons are cached in a tiny bounded map instead of re-decoding
 *   a 96px bitmap on every state change.
 */
@Composable
fun IslandPill(state: IslandState) {
    var displayed by remember { mutableStateOf(state) }
    var previous by remember { mutableStateOf<IslandState?>(null) }
    val morph = remember { Animatable(1f) }

    LaunchedEffect(state) {
        if (displayed::class == state::class) {
            displayed = state
            previous = null
            morph.snapTo(1f)
        } else {
            previous = displayed
            displayed = state
            morph.snapTo(0f)
            morph.animateTo(1f, tween(durationMillis = 320, easing = FastOutSlowInEasing))
            previous = null
        }
    }

    var expanded by remember(displayed::class) { mutableStateOf(false) }
    val expandable = displayed is IslandState.Media || displayed is IslandState.Peek
    val haptics = LocalHapticFeedback.current

    val (tw, th) = when (displayed) {
        is IslandState.Idle -> 18.dp to 18.dp
        is IslandState.Media -> if (expanded) 320.dp to 72.dp else 150.dp to 36.dp
        is IslandState.Timer -> 150.dp to 36.dp
        is IslandState.Call -> 220.dp to 56.dp
        is IslandState.Assistant -> 220.dp to 56.dp
        is IslandState.Peek -> 320.dp to if (expanded) 84.dp else 56.dp
        is IslandState.Alert -> 320.dp to 56.dp
    }
    val spec = remember { spring<Dp>(dampingRatio = 0.72f, stiffness = 520f) }
    val w by animateDpAsState(tw, spec, label = "w")
    val h by animateDpAsState(th, spec, label = "h")
    val shape = RoundedCornerShape(50)
    val p = morph.value

    Box(
        Modifier
            .width(w)
            .height(h)
            .clip(shape)
            .background(Color.Black)
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = expandable,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                expanded = !expanded
            },
        contentAlignment = Alignment.Center,
    ) {
        previous?.let { old ->
            MorphLayer(alpha = 1f - p, blurDp = p * 10f, scale = 1f - 0.06f * p) {
                Content(old, expanded = false)
            }
        }
        MorphLayer(alpha = p, blurDp = (1f - p) * 10f, scale = 0.94f + 0.06f * p) {
            Content(displayed, expanded)
        }
    }
}

@Composable
private fun MorphLayer(alpha: Float, blurDp: Float, scale: Float, content: @Composable () -> Unit) {
    if (alpha <= 0.01f) return
    var modifier: Modifier = Modifier
        .fillMaxSize()
        .graphicsLayer {
            this.alpha = alpha
            scaleX = scale
            scaleY = scale
        }
    if (blurDp > 0.4f) modifier = modifier.blur(blurDp.dp)
    Box(modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Content(s: IslandState, expanded: Boolean) {
    when (s) {
        is IslandState.Idle -> Unit
        is IslandState.Media -> Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Art(s.art)
            if (expanded) {
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        s.title.ifBlank { "Now playing" }, color = Color.White, fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (s.artist.isNotBlank()) Text(
                        s.artist, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
            Wave(s.playing)
        }
        is IslandState.Timer -> {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(s.endsAtMs) {
                while (true) {
                    now = System.currentTimeMillis()
                    delay(500)
                }
            }
            val rem = ((s.endsAtMs - now) / 1000).coerceAtLeast(0)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("⏳", fontSize = 15.sp)
                Text(
                    String.format("%d:%02d", rem / 60, rem % 60),
                    color = if (rem <= 10) Color(0xFFFF453A) else Color(0xFFFF9F0A),
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace,
                )
            }
        }
        is IslandState.Peek -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(s.pkg)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    s.title, color = Color.White, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (s.text.isNotBlank()) Text(
                    s.text, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp,
                    maxLines = if (expanded) 2 else 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        is IslandState.Alert -> Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                s.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (s.value.isNotBlank()) Text(
                s.value, color = Color(0xFF30D158), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        is IslandState.Call -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(s.pkg)
            Spacer(Modifier.width(10.dp))
            Text(
                s.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text("📞", fontSize = 16.sp)
        }
        is IslandState.Assistant -> Text(
            "Listening…", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun Art(b: Bitmap?) {
    if (b != null) {
        Image(
            b.asImageBitmap(), null,
            Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)),
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(
            Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(Color.DarkGray),
            contentAlignment = Alignment.Center,
        ) { Text("♪", color = Color.White, fontSize = 13.sp) }
    }
}

@Composable
private fun Wave(playing: Boolean) {
    if (!playing) {
        // Static bars: zero animation frames while paused.
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(8, 14, 10, 6).forEach { barH ->
                Box(Modifier.width(3.dp).height(barH.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFFF9F0A)))
            }
        }
        return
    }
    val t = rememberInfiniteTransition(label = "wave")
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0..3) {
            val a by t.animateFloat(
                0.3f, 1f,
                infiniteRepeatable(tween(400 + i * 90), RepeatMode.Reverse),
                label = "b$i",
            )
            Box(
                Modifier.width(3.dp).height((6 + 14 * a).dp)
                    .clip(RoundedCornerShape(2.dp)).background(Color(0xFFFF9F0A)),
            )
        }
    }
}

/** Bounded icon cache: at most 16 x 96px bitmaps (~0.6MB worst case). */
private val iconCache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>) = size > 16
}

@Composable
private fun AppIcon(pkg: String) {
    val ctx = LocalContext.current
    var bmp by remember(pkg) { mutableStateOf(iconCache[pkg]) }
    LaunchedEffect(pkg) {
        if (pkg.isNotBlank() && bmp == null) {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val d = ctx.packageManager.getApplicationIcon(pkg)
                    val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(b)
                    d.setBounds(0, 0, 96, 96)
                    d.draw(c)
                    b
                } catch (e: Exception) {
                    null
                }
            }
            if (loaded != null) {
                iconCache[pkg] = loaded
                bmp = loaded
            }
        }
    }
    val current = bmp
    if (current != null) {
        Image(current.asImageBitmap(), null, Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
    } else {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(Color.DarkGray))
    }
}
