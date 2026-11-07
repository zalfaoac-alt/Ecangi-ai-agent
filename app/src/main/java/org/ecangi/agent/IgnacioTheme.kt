package org.ecangi.agent

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val BlueLight = lightColorScheme(
    primary = Color(0xFF6554C0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E7FF),
    onPrimaryContainer = Color(0xFF0B2949),
    secondary = Color(0xFF496781),
    background = Color(0xFFF0F1FB),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE6EFF9),
    onBackground = Color(0xFF192A3D),
    onSurface = Color(0xFF192A3D)
)
private val BlueDark = darkColorScheme(
    primary = Color(0xFFB7A6FF),
    onPrimary = Color(0xFF07365F),
    primaryContainer = Color(0xFF174A77),
    onPrimaryContainer = Color(0xFFD7E8FF),
    secondary = Color(0xFFB1CCE6),
    background = Color(0xFF0D1330),
    surface = Color(0xFF1B2145),
    surfaceVariant = Color(0xFF27394E),
    onBackground = Color(0xFFE2ECF8),
    onSurface = Color(0xFFE2ECF8)
)
private val Rounded = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(28.dp)
)

@Composable
fun IgnacioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) BlueDark else BlueLight,
        shapes = Rounded,
        content = content
    )
}
