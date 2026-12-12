package com.yaku.assist.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Asistanın o an ne yaptığı; görsel buna göre renk, hız ve biçim değiştirir. */
enum class OrbMode { OFF, LOADING, IDLE, LISTENING, THINKING, SPEAKING, ERROR }

private data class Look(val a: Color, val b: Color, val c: Color, val energy: Float, val speed: Float, val scale: Float, val glow: Float)

private fun look(mode: OrbMode) = when (mode) {
    OrbMode.OFF -> Look(Color(0xFF3A3F5C), Color(0xFF2A2E45), Color(0xFF4A4F70), 0.25f, 0.25f, 0.86f, 0.18f)
    OrbMode.LOADING -> Look(Yaku.Indigo, Yaku.Violet, Yaku.Cyan, 0.45f, 0.7f, 0.90f, 0.35f)
    OrbMode.IDLE -> Look(Yaku.Indigo, Yaku.Violet, Yaku.Cyan, 0.55f, 0.45f, 1.00f, 0.55f)
    OrbMode.LISTENING -> Look(Yaku.Mint, Yaku.Cyan, Yaku.Indigo, 1.00f, 1.10f, 1.10f, 0.90f)
    OrbMode.THINKING -> Look(Yaku.Violet, Yaku.Pink, Yaku.Amber, 0.85f, 1.90f, 0.96f, 0.75f)
    OrbMode.SPEAKING -> Look(Yaku.Pink, Yaku.Violet, Yaku.Cyan, 0.95f, 1.00f, 1.06f, 0.95f)
    OrbMode.ERROR -> Look(Yaku.Red, Color(0xFF8A2D48), Yaku.Amber, 0.40f, 0.50f, 0.92f, 0.50f)
}

/**
 * Ortada yüzen canlı görsel. Üst üste binen, sürekli biçim değiştiren ışık katmanlarından oluşur.
 * [beat] her arttığında (asistan bir kelime söylediğinde ya da kullanıcının sözü yazıya döküldükçe) atar.
 */
@Composable
fun Orb(mode: OrbMode, beat: Long, modifier: Modifier = Modifier) {
    val target = look(mode)
    val soft = tween<Color>(700, easing = FastOutSlowInEasing)
    val a by animateColorAsState(target.a, soft, label = "a")
    val b by animateColorAsState(target.b, soft, label = "b")
    val c by animateColorAsState(target.c, soft, label = "c")
    val springy = spring<Float>(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow)
    val energy by animateFloatAsState(target.energy, springy, label = "energy")
    val scale by animateFloatAsState(target.scale, springy, label = "scale")
    val glow by animateFloatAsState(target.glow, tween(700), label = "glow")
    val speed by animateFloatAsState(target.speed, tween(900), label = "speed")
    val listening by animateFloatAsState(if (mode == OrbMode.LISTENING) 1f else 0f, tween(500), label = "listening")
    val thinking by animateFloatAsState(if (mode == OrbMode.THINKING) 1f else 0f, tween(500), label = "thinking")
    val loading by animateFloatAsState(if (mode == OrbMode.LOADING) 1f else 0f, tween(500), label = "loading")

    // Her kelimede küçük bir atım: anında büyür, yumuşakça söner.
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(beat) {
        if (beat > 0) { pulse.snapTo(1f); pulse.animateTo(0f, tween(420, easing = FastOutSlowInEasing)) }
    }

    // Hız değişse de sıçrama olmasın diye zaman, hızla çarpılarak biriktirilir.
    var phase by remember { mutableFloatStateOf(0f) }
    var clock by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { now ->
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            phase += dt * speed
            clock += dt
        }
    }

    Canvas(modifier) {
        val r = min(size.width, size.height) * 0.27f * scale * (1f + 0.07f * pulse.value)
        val drift = Offset(cos(clock * 0.45f) * r * 0.05f, sin(clock * 0.7f) * r * 0.09f)
        translate(drift.x, drift.y) {
            val center = this.center

            // Arkadaki ışıma
            drawCircle(
                Brush.radialGradient(listOf(a.copy(alpha = 0.42f * glow), b.copy(alpha = 0.16f * glow), Color.Transparent), center, r * 2.5f),
                r * 2.5f, center,
            )

            // Dinlerken dışa yayılan halkalar
            if (listening > 0.01f) for (i in 0 until 3) {
                val p = ((clock * 0.55f + i / 3f) % 1f)
                drawCircle(a.copy(alpha = (1f - p) * 0.35f * listening), r * (1.05f + p * 1.1f), center, style = Stroke(r * 0.018f))
            }

            // Üst üste üç ışık katmanı; her biri farklı hızda dalgalanır.
            val e = energy * (1f + 0.6f * pulse.value)
            blob(center, r * 1.06f, phase * 0.9f, e, 0f, Brush.radialGradient(listOf(c.copy(alpha = 0.55f), c.copy(alpha = 0.05f)), center + Offset(r * 0.3f, r * 0.35f), r * 1.5f))
            blob(center, r * 1.00f, phase * 1.3f + 2.1f, e, 1.7f, Brush.radialGradient(listOf(b.copy(alpha = 0.85f), b.copy(alpha = 0.10f)), center + Offset(-r * 0.35f, r * 0.2f), r * 1.4f))
            blob(center, r * 0.94f, phase * 1.7f + 4.0f, e, 3.1f, Brush.radialGradient(listOf(a.copy(alpha = 0.95f), a.copy(alpha = 0.25f)), center + Offset(r * 0.1f, -r * 0.3f), r * 1.3f))

            // İçteki parlak çekirdek ve üstten vuran ışık (cam küre hissi)
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.55f + 0.25f * pulse.value), Color.Transparent), center, r * 0.75f), r * 0.75f, center, blendMode = BlendMode.Plus)
            drawOval(
                Brush.radialGradient(listOf(Color.White.copy(alpha = 0.50f), Color.Transparent), center + Offset(-r * 0.28f, -r * 0.42f), r * 0.5f),
                topLeft = center + Offset(-r * 0.68f, -r * 0.78f), size = Size(r * 0.8f, r * 0.6f),
            )

            // Düşünürken çevrede dönen üç ışık noktası
            if (thinking > 0.01f) for (i in 0 until 3) {
                val ang = clock * 2.6f + i * (2f * PI.toFloat() / 3f)
                val pos = center + Offset(cos(ang) * r * 1.38f, sin(ang) * r * 1.38f * 0.9f)
                val col = listOf(a, b, c)[i]
                drawCircle(Brush.radialGradient(listOf(col.copy(alpha = thinking), Color.Transparent), pos, r * 0.16f), r * 0.16f, pos, blendMode = BlendMode.Plus)
                drawCircle(Color.White.copy(alpha = 0.9f * thinking), r * 0.035f, pos)
            }

            // Model yüklenirken çevrede dönen ince yay
            if (loading > 0.01f) rotate(clock * 220f, center) {
                val d = r * 2.75f
                drawArc(
                    Brush.sweepGradient(listOf(Color.Transparent, a.copy(alpha = loading), Color.White.copy(alpha = loading)), center),
                    0f, 300f, false, topLeft = center - Offset(d / 2, d / 2), size = Size(d, d),
                    style = Stroke(r * 0.035f, cap = StrokeCap.Round),
                )
            }
        }
    }
}

/** Kenarı dalgalanan dolu bir biçim: yarıçap, açıya ve zamana göre birkaç dalganın toplamıyla değişir. */
private fun DrawScope.blob(center: Offset, radius: Float, t: Float, energy: Float, seed: Float, brush: Brush) {
    val path = Path()
    val steps = 72
    for (i in 0..steps) {
        val th = i.toFloat() / steps * 2f * PI.toFloat()
        val wobble = 0.060f * sin(3f * th + t + seed) + 0.045f * sin(5f * th - 1.3f * t + seed * 2f) + 0.035f * sin(2f * th + 0.7f * t - seed)
        val rr = radius * (1f + energy * wobble)
        val x = center.x + cos(th) * rr
        val y = center.y + sin(th) * rr
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, brush, blendMode = BlendMode.Screen)
}
