package com.yaku.assist.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

data class Palette(
    val id: String, val name: String, val light: Boolean,
    val night: Color, val deep: Color, val panel: Color, val panelHigh: Color, val line: Color,
    val text: Color, val dim: Color,
    val primary: Color, val second: Color, val listen: Color, val glow: Color, val warm: Color,
    val amber: Color, val red: Color, val off: Color,
)

object Palettes {
    val Dawn = Palette(
        "dawn", "Şafak (açık turuncu)", true,
        night = Color(0xFFFFF7EA), deep = Color(0xFFFFEFD6), panel = Color(0xFFFFFCF6), panelHigh = Color(0xFFFFE9C7), line = Color(0x1F7A4A12),
        text = Color(0xFF3B2410), dim = Color(0xFF8C6A4A),
        primary = Color(0xFFFF8A3D), second = Color(0xFFFFB627), listen = Color(0xFFFFCB47), glow = Color(0xFFFFA24C), warm = Color(0xFFFF7A59),
        amber = Color(0xFFE8A200), red = Color(0xFFE5484D), off = Color(0xFFD9C3A5),
    )
    val Sunset = Palette(
        "sunset", "Gün batımı (koyu turuncu)", false,
        night = Color(0xFF120A05), deep = Color(0xFF1B1009), panel = Color(0xFF24170D), panelHigh = Color(0xFF332114), line = Color(0x22FFE2C0),
        text = Color(0xFFFFF3E3), dim = Color(0xFFC2A07E),
        primary = Color(0xFFFF8A3D), second = Color(0xFFFFB627), listen = Color(0xFFFFD25C), glow = Color(0xFFFFA24C), warm = Color(0xFFFF6F61),
        amber = Color(0xFFFFC14D), red = Color(0xFFFF5D6C), off = Color(0xFF4A3727),
    )
    val Lemon = Palette(
        "lemon", "Limon (açık sarı)", true,
        night = Color(0xFFFFFBE6), deep = Color(0xFFFFF4C7), panel = Color(0xFFFFFEF7), panelHigh = Color(0xFFFFF0B3), line = Color(0x1F6B5A00),
        text = Color(0xFF332B05), dim = Color(0xFF7D6E35),
        primary = Color(0xFFF2A900), second = Color(0xFFFFD000), listen = Color(0xFFFFE066), glow = Color(0xFFFFC233), warm = Color(0xFFFF9F43),
        amber = Color(0xFFE09A00), red = Color(0xFFE5484D), off = Color(0xFFDDD2A2),
    )
    val Night = Palette(
        "night", "Gece (mor)", false,
        night = Color(0xFF05060B), deep = Color(0xFF0B0D17), panel = Color(0xFF121522), panelHigh = Color(0xFF1B1F31), line = Color(0x22FFFFFF),
        text = Color(0xFFF2F3FA), dim = Color(0xFF9097B4),
        primary = Color(0xFF8B7CFF), second = Color(0xFF4C5BFF), listen = Color(0xFF4FE3C1), glow = Color(0xFF45C6FF), warm = Color(0xFFFF7AB6),
        amber = Color(0xFFFFB45C), red = Color(0xFFFF5D6C), off = Color(0xFF3A3F5C),
    )
    val all = listOf(Dawn, Sunset, Lemon, Night)
    fun of(id: String?) = all.firstOrNull { it.id == id } ?: Dawn
}

object Yaku {
    var palette by mutableStateOf(Palettes.Dawn)
    val Night get() = palette.night
    val Deep get() = palette.deep
    val Panel get() = palette.panel
    val PanelHigh get() = palette.panelHigh
    val Line get() = palette.line
    val Text get() = palette.text
    val Dim get() = palette.dim
    val Violet get() = palette.primary
    val Indigo get() = palette.second
    val Mint get() = palette.listen
    val Cyan get() = palette.glow
    val Pink get() = palette.warm
    val Amber get() = palette.amber
    val Red get() = palette.red
    val Off get() = palette.off
}

private fun scheme(p: Palette) = if (p.light) lightColorScheme(
    primary = p.primary, onPrimary = Color.White,
    primaryContainer = p.panelHigh, onPrimaryContainer = p.text,
    secondary = p.second, onSecondary = p.text,
    tertiary = p.warm,
    background = p.night, onBackground = p.text,
    surface = p.deep, onSurface = p.text,
    surfaceVariant = p.panel, onSurfaceVariant = p.dim,
    surfaceContainer = p.panel, surfaceContainerHigh = p.panelHigh, surfaceContainerHighest = p.panelHigh,
    surfaceContainerLow = p.panel, surfaceContainerLowest = p.deep,
    outline = p.line.copy(alpha = 0.35f), outlineVariant = p.line,
    error = p.red,
) else darkColorScheme(
    primary = p.primary, onPrimary = p.night,
    primaryContainer = p.panelHigh, onPrimaryContainer = p.text,
    secondary = p.second, onSecondary = p.night,
    tertiary = p.warm,
    background = p.night, onBackground = p.text,
    surface = p.deep, onSurface = p.text,
    surfaceVariant = p.panel, onSurfaceVariant = p.dim,
    surfaceContainer = p.panel, surfaceContainerHigh = p.panelHigh, surfaceContainerHighest = p.panelHigh,
    surfaceContainerLow = p.panel, surfaceContainerLowest = p.deep,
    outline = Color(0x33FFFFFF), outlineVariant = p.line,
    error = p.red,
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(26.dp), extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun YakuTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme(Yaku.palette), shapes = shapes, content = content)
