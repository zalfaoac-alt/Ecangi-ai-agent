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
    primary = Color(0xFF155DFC),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFBCEBFF),
    onPrimaryContainer = Color(0xFF0B2949),
    secondary = Color(0xFF00A86B),
    background = Color(0xFFF4F3FF),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEDE3FF),
    onBackground = Color(0xFF192A3D),
    onSurface = Color(0xFF192A3D)
)
private val BlueDark = darkColorScheme(
    primary = Color(0xFF6EA8FF),
    onPrimary = Color(0xFF07365F),
    primaryContainer = Color(0xFF48358F),
    onPrimaryContainer = Color(0xFFD7E8FF),
    secondary = Color(0xFF43E6A2),
    background = Color(0xFF0D1330),
    surface = Color(0xFF1B2145),
    surfaceVariant = Color(0xFF27394E),
    onBackground = Color(0xFFE2ECF8),
    onSurface = Color(0xFFE2ECF8)
)
private val Rounded = Shapes(
    small = RoundedCornerShape(16.dp),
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
