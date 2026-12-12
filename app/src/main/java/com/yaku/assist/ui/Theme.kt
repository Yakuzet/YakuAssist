package com.yaku.assist.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Asistanın kendi görünümü: koyu, derin lacivert zemin; mor, nane ve pembe vurgular. */
object Yaku {
    val Night = Color(0xFF05060B)
    val Deep = Color(0xFF0B0D17)
    val Panel = Color(0xFF121522)
    val PanelHigh = Color(0xFF1B1F31)
    val Line = Color(0x22FFFFFF)
    val Text = Color(0xFFF2F3FA)
    val Dim = Color(0xFF9097B4)
    val Violet = Color(0xFF8B7CFF)
    val Indigo = Color(0xFF4C5BFF)
    val Mint = Color(0xFF4FE3C1)
    val Cyan = Color(0xFF45C6FF)
    val Pink = Color(0xFFFF7AB6)
    val Amber = Color(0xFFFFB45C)
    val Red = Color(0xFFFF5D6C)
}

private val scheme = darkColorScheme(
    primary = Yaku.Violet, onPrimary = Color(0xFF0B0820),
    primaryContainer = Color(0xFF2A2560), onPrimaryContainer = Color(0xFFE5E1FF),
    secondary = Yaku.Mint, onSecondary = Color(0xFF03221B),
    tertiary = Yaku.Pink,
    background = Yaku.Night, onBackground = Yaku.Text,
    surface = Yaku.Deep, onSurface = Yaku.Text,
    surfaceVariant = Yaku.Panel, onSurfaceVariant = Yaku.Dim,
    surfaceContainer = Yaku.Panel, surfaceContainerHigh = Yaku.PanelHigh, surfaceContainerHighest = Yaku.PanelHigh,
    surfaceContainerLow = Yaku.Panel, surfaceContainerLowest = Yaku.Deep,
    outline = Color(0x33FFFFFF), outlineVariant = Yaku.Line,
    error = Yaku.Red, errorContainer = Color(0xFF3A1620), onErrorContainer = Color(0xFFFFD9DE),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(26.dp), extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun YakuTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, shapes = shapes, content = content)
