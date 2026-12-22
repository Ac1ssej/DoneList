package com.donelist.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.domain.model.*
import com.donelist.app.ui.today.Segments
import com.donelist.app.ui.today.TodayViewModel

internal fun ThemeMode.dark(systemDark: Boolean) = if (this == ThemeMode.SYSTEM) systemDark else this == ThemeMode.DARK

internal fun ColorPalette.colors(dark: Boolean): ColorScheme {
    fun scheme(primary: Long, accent: Long, canvas: Long, card: Long, muted: Long, ink: Long): ColorScheme {
        val main = Color(primary)
        val paper = Color(card)
        val text = Color(ink)
        val tint = lerp(paper, main, if (dark) 0.2f else 0.13f)
        return (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = main, secondary = Color(accent), onPrimary = if (dark) Color(canvas) else Color.White,
            surface = paper, background = Color(canvas), onBackground = text, onSurface = text,
            surfaceVariant = Color(muted), onSurfaceVariant = lerp(text, paper, 0.29f),
            outline = lerp(text, paper, 0.48f), outlineVariant = lerp(paper, text, 0.13f),
            primaryContainer = tint, secondaryContainer = tint, onPrimaryContainer = text,
            onSecondaryContainer = text, surfaceTint = main, surfaceContainer = paper,
            surfaceContainerLow = paper, surfaceContainerHigh = Color(muted), surfaceContainerHighest = Color(muted)
        )
    }
    return when (this) {
        ColorPalette.EMERALD -> if (dark) scheme(0xFF87D5AF, 0xFFF2BF78, 0xFF0E1915, 0xFF182520, 0xFF23352C, 0xFFE5F3EA)
            else scheme(0xFF17664D, 0xFF98611E, 0xFFF4F7F2, 0xFFFFFEFA, 0xFFE9F0E9, 0xFF192D25)
        ColorPalette.OCEAN -> if (dark) scheme(0xFFA5BFFE, 0xFF73D3D8, 0xFF101729, 0xFF192337, 0xFF24324B, 0xFFE4EBFE)
            else scheme(0xFF33589B, 0xFF116D80, 0xFFF2F6FC, 0xFFFEFEFF, 0xFFE6EDF8, 0xFF182844)
        ColorPalette.TERRACOTTA -> if (dark) scheme(0xFFFFAC8E, 0xFFFFD089, 0xFF201613, 0xFF2E201B, 0xFF402E24, 0xFFFFEDE2)
            else scheme(0xFFA04226, 0xFF926116, 0xFFFBF5EE, 0xFFFFFDFA, 0xFFF6E9DC, 0xFF3D2720)
        ColorPalette.WISTERIA -> if (dark) scheme(0xFFD3B5FF, 0xFFF4ABC8, 0xFF1A1523, 0xFF261F32, 0xFF372D45, 0xFFF4ECFF)
            else scheme(0xFF704398, 0xFFA1436A, 0xFFF7F4FA, 0xFFFFFDFF, 0xFFF0E8F7, 0xFF34273E)
        ColorPalette.GRAPHITE -> if (dark) scheme(0xFFD7DDE3, 0xFFA5C5D4, 0xFF141517, 0xFF212326, 0xFF303338, 0xFFF1F2F3)
            else scheme(0xFF343A43, 0xFF506D7F, 0xFFF4F4F5, 0xFFFFFFFF, 0xFFE9EBEF, 0xFF202327)
    }
}

@Composable
private fun fade(value: Color) = animateColorAsState(value, tween(320), label = "主题色").value

@Composable
fun DoneListTheme(mode: ThemeMode, palette: ColorPalette, content: @Composable () -> Unit) {
    val dark = mode.dark(isSystemInDarkTheme())
    val c = remember(dark, palette) { palette.colors(dark) }
    val type = remember {
        val base = Typography()
        base.copy(
            displayLarge = base.displayLarge.copy(fontFeatureSettings = "tnum"),
            titleLarge = base.titleLarge.copy(fontFeatureSettings = "tnum"),
            labelLarge = base.labelLarge.copy(fontFeatureSettings = "tnum"),
            bodyMedium = base.bodyMedium.copy(fontFeatureSettings = "tnum")
        )
    }
    val shapes = remember { Shapes(large = RoundedCornerShape(22.dp)) }
    MaterialTheme(
        colorScheme = c.copy(
            primary = fade(c.primary), secondary = fade(c.secondary), onPrimary = fade(c.onPrimary),
            background = fade(c.background), onBackground = fade(c.onBackground),
            surface = fade(c.surface), onSurface = fade(c.onSurface), surfaceVariant = fade(c.surfaceVariant),
            onSurfaceVariant = fade(c.onSurfaceVariant), primaryContainer = fade(c.primaryContainer),
            onPrimaryContainer = fade(c.onPrimaryContainer), outlineVariant = fade(c.outlineVariant),
            surfaceContainer = fade(c.surfaceContainer), secondaryContainer = fade(c.secondaryContainer)
        ),
        shapes = shapes,
        typography = type,
        content = content
    )
}

@Composable
internal fun PalettePicker(prefs: UserPreferences, vm: TodayViewModel) {
    val names = listOf("苔藓翡翠", "深海靛青", "陶土琥珀", "暮光紫藤", "极简石墨")
    Text(names[prefs.colorPalette.ordinal], color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        ColorPalette.entries.forEach { option ->
            val active = option == prefs.colorPalette
            val light = remember(option) { option.colors(false).primary }
            val dark = remember(option) { option.colors(true).primary }
            val outline = if (active) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier
            Box(Modifier.size(48.dp).then(outline).semantics {
                selected = active
                contentDescription = names[option.ordinal]
            }.clickable { vm.updatePreferences { it.copy(colorPalette = option) } }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(36.dp)) {
                    drawCircle(light)
                    drawArc(dark, -45f, 180f, true)
                }
            }
        }
    }
    Segments(listOf("跟随系统", "浅色", "深色"), prefs.themeMode.ordinal) { index ->
        vm.updatePreferences { it.copy(themeMode = ThemeMode.entries[index]) }
    }
}
