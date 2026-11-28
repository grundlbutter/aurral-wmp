package org.aurral.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Colors from the Aurral web app's dark Glass theme. */
object Glass {
    val Night = Color(0xFF0B121E)
    val Deep = Color(0xFF0A111D)
    val Panel = Color(0xFF161E2A)
    val Hover = Color(0xFF232B38)
    val Selected = Color(0xFF15253B)
    val Line = Color(0x24E3EBF6)
    val Aqua = Color(0xFF4A8AD6)
    val Sky = Color(0xFFA9C7E6)
    val Text = Color(0xFFE3EBF6)
    val Muted = Color(0xFF9DA5AF)
    val Subtle = Color(0xFF6C737C)

    /** Text on the light glass band at the top of the screen. */
    val GlassText = Color(0xFF0C1D33)
    val GlassMuted = Color(0xFF5F7189)
    val GlassEdge = Color(0xFF20385C)
    val NavBar = Color(0xFF040506)

    /** The light glossy band behind the search field and tabs. */
    val bar = Brush.verticalGradient(
        0f to Color(0xFFBCD5EE),
        0.55f to Color(0xFF7FA3CD),
        1f to Color(0xFF4A73A3),
    )
    val field = Brush.verticalGradient(listOf(Color.White, Color(0xFFEEF3F9)))
    val page = Brush.verticalGradient(listOf(Night, Night))

    /** The dark glossy player bar. */
    val player = Brush.verticalGradient(
        0f to Color(0xFF3B4048),
        0.48f to Color(0xFF1A1D22),
        0.5f to Color(0xFF040506),
        1f to Color(0xFF0F1216),
    )
    val orb = Brush.radialGradient(
        0f to Color(0xFF9EC6F0),
        0.45f to Color(0xFF3A76C0),
        1f to Color(0xFF16345E),
    )
}

private val scheme = darkColorScheme(
    primary = Glass.Aqua,
    onPrimary = Color.White,
    primaryContainer = Glass.Selected,
    onPrimaryContainer = Glass.Text,
    secondary = Glass.Sky,
    onSecondary = Glass.GlassText,
    secondaryContainer = Glass.Selected,
    onSecondaryContainer = Glass.Text,
    background = Glass.Night,
    onBackground = Glass.Text,
    surface = Glass.Night,
    onSurface = Glass.Text,
    surfaceVariant = Glass.Panel,
    onSurfaceVariant = Glass.Muted,
    surfaceContainer = Glass.Panel,
    surfaceContainerHigh = Glass.Panel,
    surfaceContainerHighest = Glass.Hover,
    surfaceContainerLow = Glass.Deep,
    inverseSurface = Glass.Text,
    inverseOnSurface = Glass.Night,
    outline = Glass.Line,
    outlineVariant = Glass.Line,
)

@Composable
fun AurralTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme) {
        // Surface sets the default text and icon color; without it Material draws them black.
        Surface(color = Glass.Night, contentColor = Glass.Text, content = content)
    }
}

/** A round glass button like the player's play orb on the web. */
@Composable
fun GlassOrb(size: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Glass.orb)
            .border(1.dp, Color(0x88D6F1FF), CircleShape),
        contentAlignment = Alignment.Center,
    ) { content() }
}
