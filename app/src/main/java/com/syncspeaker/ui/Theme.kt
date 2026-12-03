package com.syncspeaker.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.syncspeaker.R

// ---- palette: black, one loud accent ----
val Bg = Color(0xFF0A0A0A)
val Surface1 = Color(0xFF151515)
val Surface2 = Color(0xFF202020)
val Line = Color(0xFF2B2B2B)
val TextHi = Color(0xFFF4F4F1)
val Muted = Color(0xFF8C8C87)
val Accent = Color(0xFFD4FF3F) // lime
val Ink = Color(0xFF0A0A0A) // text on accent
val Danger = Color(0xFFFF5A4E)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun display(weight: Int) = Font(
    R.font.bricolage,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.Setting("opsz", 48f)),
)

val Display = FontFamily(display(600), display(700), display(800))

/** Numbers that don't jiggle while they change. */
val Tabular = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun SyncTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Ink,
            secondary = Accent,
            background = Bg,
            surface = Surface1,
            surfaceVariant = Surface2,
            surfaceContainerLow = Surface1,
            surfaceContainer = Surface1,
            surfaceContainerHigh = Surface2,
            onBackground = TextHi,
            onSurface = TextHi,
            onSurfaceVariant = Muted,
            outline = Line,
        ),
        content = content,
    )
}

// ---------------------------------------------------------------- building blocks

/** Full-width action. Primary = lime slab, secondary = dark slab. */
@Composable
fun BigButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val bg = when {
        !enabled -> Surface2
        primary -> Accent
        else -> Surface2
    }
    val fg = when {
        !enabled -> Muted
        primary -> Ink
        else -> TextHi
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = fg, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = fg, modifier = Modifier.size(20.dp))
    }
}

/** Small rounded pill used for secondary actions in headers and rows. */
@Composable
fun Pill(text: String, onClick: () -> Unit, accent: Boolean = false, icon: ImageVector? = null) {
    Row(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (accent) Accent else Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val fg = if (accent) Ink else TextHi
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
        Text(text, color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Square icon button on a dark tile. */
@Composable
fun TileButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, size: Dp = 40.dp, tint: Color = TextHi) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(Surface2)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(size * 0.5f)) }
}

@Composable
fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions? = null,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, color = Muted) },
        singleLine = true,
        leadingIcon = leading,
        trailingIcon = trailing,
        keyboardOptions = keyboardOptions ?: KeyboardOptions(keyboardType = keyboardType),
        keyboardActions = keyboardActions,
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Surface1,
            unfocusedContainerColor = Surface1,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            cursorColor = Accent,
            focusedTextColor = TextHi,
            unfocusedTextColor = TextHi,
        ),
        textStyle = TextStyle(fontSize = 17.sp),
        modifier = modifier,
    )
}

/** Small caps label above a field or section. */
@Composable
fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, modifier = modifier)
}

/** Three bouncing bars: the app's logo and the "now playing" marker. */
@Composable
fun EqBars(playing: Boolean, color: Color = Accent, height: Dp = 16.dp, barWidth: Dp = 3.dp) {
    val t = rememberInfiniteTransition(label = "eq")
    val durations = intArrayOf(520, 380, 640)
    val rest = floatArrayOf(0.45f, 0.9f, 0.65f)
    val levels = durations.mapIndexed { i, d ->
        if (playing) t.animateFloat(
            0.25f, 1f,
            infiniteRepeatable(tween(d, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar$i",
        ).value else rest[i]
    }
    Row(Modifier.height(height), horizontalArrangement = Arrangement.spacedBy(barWidth * 0.8f), verticalAlignment = Alignment.Bottom) {
        levels.forEach { l ->
            Box(
                Modifier
                    .width(barWidth)
                    .fillMaxHeight(l)
                    .clip(RoundedCornerShape(barWidth / 2))
                    .background(color)
            )
        }
    }
}

/**
 * Slim progress bar. Tap or drag to seek when [enabled].
 * [onScrub] reports the drag position (null when not dragging) so the time label can follow.
 */
@Composable
fun SeekBar(fraction: Float, enabled: Boolean, onScrub: (Float?) -> Unit, onSeek: (Float) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val seek by rememberUpdatedState(onSeek)
    val scrub by rememberUpdatedState(onScrub)
    val shown = (drag ?: fraction).coerceIn(0f, 1f)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .then(
                if (!enabled) Modifier else Modifier
                    .pointerInput(Unit) {
                        detectTapGestures { o -> seek((o.x / size.width).coerceIn(0f, 1f)) }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f); scrub(drag) },
                            onDragEnd = { drag?.let(seek); drag = null; scrub(null) },
                            onDragCancel = { drag = null; scrub(null) },
                            onHorizontalDrag = { change, _ ->
                                drag = (change.position.x / size.width).coerceIn(0f, 1f); scrub(drag)
                            },
                        )
                    }
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        val barH = if (drag != null) 6.dp else 4.dp
        Box(
            Modifier
                .fillMaxWidth()
                .height(barH)
                .clip(RoundedCornerShape(3.dp))
                .background(Line)
        )
        Box(
            Modifier
                .fillMaxWidth(shown)
                .height(barH)
                .clip(RoundedCornerShape(3.dp))
                .background(if (enabled || shown > 0f) TextHi else Line)
        )
        if (enabled) {
            val knob = if (drag != null) 16.dp else 12.dp
            Box(
                Modifier
                    .offset(x = maxWidth * shown - knob / 2)
                    .size(knob)
                    .clip(CircleShape)
                    .background(TextHi)
            )
        }
    }
}

/** The few media icons we need, without pulling in the huge extended icon pack. */
object AppIcons {
    val Play = icon("Play", "M8,5.14v13.72a1,1 0 0,0 1.52,0.85l10.29,-6.86a1,1 0 0,0 0,-1.7L9.52,4.29A1,1 0 0,0 8,5.14z")
    val Pause = icon("Pause", "M7,5h3a1,1 0 0,1 1,1v12a1,1 0 0,1 -1,1H7a1,1 0 0,1 -1,-1V6a1,1 0 0,1 1,-1zM14,5h3a1,1 0 0,1 1,1v12a1,1 0 0,1 -1,1h-3a1,1 0 0,1 -1,-1V6a1,1 0 0,1 1,-1z")
    val SkipNext = icon("SkipNext", "M5,6.4v11.2a1,1 0 0,0 1.55,0.83L14.6,13a1.2,1.2 0 0,0 0,-2L6.55,5.57A1,1 0 0,0 5,6.4zM17,5h1.5a0.5,0.5 0 0,1 0.5,0.5v13a0.5,0.5 0 0,1 -0.5,0.5H17a0.5,0.5 0 0,1 -0.5,-0.5v-13A0.5,0.5 0 0,1 17,5z")
    val SkipPrevious = icon("SkipPrevious", "M19,6.4v11.2a1,1 0 0,1 -1.55,0.83L9.4,13a1.2,1.2 0 0,1 0,-2l8.05,-5.43A1,1 0 0,1 19,6.4zM7,5H5.5A0.5,0.5 0 0,0 5,5.5v13a0.5,0.5 0 0,0 0.5,0.5H7a0.5,0.5 0 0,0 0.5,-0.5v-13A0.5,0.5 0 0,0 7,5z")
    val Folder = icon("Folder", "M10,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8l-2,-2z")
    val Minus = icon("Minus", "M5,11h14v2H5z")
    val Plus = icon("Plus", "M11,5h2v6h6v2h-6v6h-2v-6H5v-2h6z")
    val Check = icon("Check", "M9,16.2L4.8,12l-1.4,1.4L9,19 21,7l-1.4,-1.4L9,16.2z")

    private fun icon(name: String, path: String) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
            .build()
}

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    return if (h > 0) "%d:%02d:%02d".format(h, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
