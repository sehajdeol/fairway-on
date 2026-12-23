package ca.fairway

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The look: a soft gradient backdrop with a couple of light glows, and translucent "glass" cards on top.
// Everything is drawn with plain gradients and alpha (no blur, no images, no extra libraries), so it stays light.

class Look(val top: Color, val bottom: Color, val glows: List<Triple<Color, Float, Float>>,
    val glass: Color, val edge: Brush)

fun lookFor(theme: String) = when (theme) {
    "Dark" -> Look(Color(0xFF0B120E), Color(0xFF121C16),
        listOf(Triple(Color(0x332E9E5B), 0.85f, 0.0f), Triple(Color(0x1A3D7BFF), 0.0f, 0.9f)),
        Color(0x12FFFFFF), Brush.linearGradient(listOf(Color(0x30FFFFFF), Color(0x08FFFFFF))))
    "Neon" -> Look(Color(0xFF07040D), Color(0xFF0E0718),
        listOf(Triple(Color(0x4DFF2E97), 0.0f, 0.0f), Triple(Color(0x3300F0E0), 1.0f, 0.75f), Triple(Color(0x26C04BFF), 0.5f, 1.1f)),
        Color(0x2E2A1440), Brush.linearGradient(listOf(Color(0x99FF2E97), Color(0x6600F0E0))))
    else -> Look(Color(0xFFEAF4EA), Color(0xFFF8FBF7),
        listOf(Triple(Color(0x6699D8A6), 0.9f, 0.0f), Triple(Color(0x33B9D7F5), 0.0f, 0.8f)),
        Color(0xA6FFFFFF), Brush.linearGradient(listOf(Color(0xE6FFFFFF), Color(0x14000000))))
}

val LocalLook = staticCompositionLocalOf { lookFor("Light") }

/** Full-screen gradient with soft glows, behind every screen. */
@Composable fun Backdrop(content: @Composable BoxScope.() -> Unit) {
    val l = LocalLook.current
    Box(Modifier.fillMaxSize().drawBehind {
        drawRect(Brush.verticalGradient(listOf(l.top, l.bottom)))
        l.glows.forEach { (color, fx, fy) ->
            val c = Offset(size.width * fx, size.height * fy); val r = size.maxDimension * 0.65f
            drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), center = c, radius = r), r, c)
        }
    }, content = content)
}

/** A translucent card with a fine light edge. */
@Composable fun Glass(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, padding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit) {
    val l = LocalLook.current
    val shape = RoundedCornerShape(26.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(l.glass).border(1.dp, l.edge, shape)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(padding), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** A small rounded label, such as "Par 4" or "3.2 km". */
@Composable fun Pill(text: String, modifier: Modifier = Modifier) = Text(text,
    modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
        .padding(horizontal = 11.dp, vertical = 4.dp),
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

@Composable fun Chip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) =
    FilterChip(selected, onClick, label, modifier, shape = CircleShape)

@Composable fun SectionTitle(text: String) = Text(text, Modifier.padding(start = 4.dp, top = 6.dp),
    style = MaterialTheme.typography.titleLarge)

@Composable fun Caption(text: String, modifier: Modifier = Modifier) = Text(text, modifier,
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

val FairwayType = Typography(
    displayLarge = TextStyle(fontSize = 104.sp, fontWeight = FontWeight.Light, letterSpacing = (-4).sp,
        lineHeight = 108.sp, fontFeatureSettings = "tnum"),
    headlineLarge = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp, lineHeight = 40.sp),
    headlineSmall = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp,
        lineHeight = 32.sp, fontFeatureSettings = "tnum"),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.1).sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp))

@Composable fun Big(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().height(58.dp), enabled = enabled, shape = RoundedCornerShape(20.dp)) {
        Text(text, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
    }

/** A label with round − and + buttons; the number rolls up or down when it changes. */
@Composable fun Stepper(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        FilledTonalButton({ onChange(value - 1) }, Modifier.size(50.dp), enabled = value > min,
            shape = CircleShape, contentPadding = PaddingValues(0.dp)) { Text("−", fontSize = 24.sp) }
        AnimatedContent(value, transitionSpec = {
            val up = targetState > initialState
            (slideInVertically { if (up) it else -it } + fadeIn()) togetherWith (slideOutVertically { if (up) -it else it } + fadeOut())
        }, label = "stepper") { v ->
            Text("$v", Modifier.width(58.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
        }
        FilledTonalButton({ onChange(value + 1) }, Modifier.size(50.dp), enabled = value < max,
            shape = CircleShape, contentPadding = PaddingValues(0.dp)) { Text("+", fontSize = 24.sp) }
    }

@Composable fun rememberLook(theme: String) = remember(theme) { lookFor(theme) }
