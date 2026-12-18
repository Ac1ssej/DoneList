package com.donelist.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.donelist.app.domain.model.ThemeMode

private val paper = lightColorScheme(
    background = Color(0xFFF7F6F2), surface = Color.White, surfaceVariant = Color(0xFFEFECE4),
    outlineVariant = Color(0xFFE5E1D8), onBackground = Color(0xFF1A1D1A), onSurface = Color(0xFF1A1D1A),
    onSurfaceVariant = Color(0xFF646B63), primary = Color(0xFF2D6A4F), secondary = Color(0xFFC48436),
    primaryContainer = Color(0xFFDFEEE5), onPrimaryContainer = Color(0xFF204B39)
)
private val charcoal = darkColorScheme(
    background = Color(0xFF111311), surface = Color(0xFF1A1D1A), surfaceVariant = Color(0xFF232723),
    outlineVariant = Color(0xFF2E332E), onBackground = Color(0xFFECEEE9), onSurface = Color(0xFFECEEE9),
    onSurfaceVariant = Color(0xFF959C93), primary = Color(0xFF57B58B), secondary = Color(0xFFDDA153),
    primaryContainer = Color(0xFF203F32), onPrimaryContainer = Color(0xFFBDEBD1), onPrimary = Color(0xFF103224)
)

@Composable
fun DoneListTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = if (mode == ThemeMode.SYSTEM) isSystemInDarkTheme() else mode == ThemeMode.DARK
    val type = Typography()
    MaterialTheme(
        colorScheme = if (dark) charcoal else paper,
        shapes = Shapes(large = RoundedCornerShape(20.dp)),
        typography = type.copy(
            displayLarge = type.displayLarge.copy(fontFeatureSettings = "tnum"),
            titleLarge = type.titleLarge.copy(fontFeatureSettings = "tnum"),
            labelLarge = type.labelLarge.copy(fontFeatureSettings = "tnum"),
            bodyMedium = type.bodyMedium.copy(fontFeatureSettings = "tnum")
        ),
        content = content
    )
}
