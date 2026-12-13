package com.yaku.assist.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yaku.assist.Prefs
import com.yaku.assist.YakuApp
import com.yaku.assist.service.AssistService
import com.yaku.assist.update.UpdatesScreen
import com.yaku.assist.voice.Speaker

class MainActivity : ComponentActivity() {
    fun applyBars() {
        val t = android.graphics.Color.TRANSPARENT
        val style = if (Yaku.palette.light) SystemBarStyle.light(t, t) else SystemBarStyle.dark(t)
        enableEdgeToEdge(style, style)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Yaku.palette = Palettes.of(com.yaku.assist.Prefs(this).theme)
        applyBars()
        super.onCreate(savedInstanceState)
        setContent { YakuTheme { androidx.compose.material3.Surface(color = Yaku.Night, contentColor = Yaku.Text) { Root() } } }
    }
}

private enum class Tab(val label: String) { HOME("Asistan"), UPDATES("Uygulamalar"), SETTINGS("Ayarlar") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Root() {
    val ctx = LocalContext.current
    val app = YakuApp.of(ctx)
    val prefs = remember { Prefs(ctx) }
    var tab by remember { mutableIntStateOf(0) }
    var userName by remember { mutableStateOf(prefs.userName) }
    var engineKey by remember { mutableIntStateOf(0) }

    // Yazarak verilen komutların cevabını okumak için (sesli komutlarda servis kendi sesini kullanır).
    val speaker = remember(engineKey) { Speaker(ctx, prefs.ttsEngine) }
    DisposableEffect(speaker) { onDispose { speaker.shutdown() } }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.RECORD_AUDIO] == true) AssistService.start(ctx)
    }
    fun start() {
        val need = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            .filter { ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) AssistService.start(ctx) else permissions.launch(need.toTypedArray())
    }

    LaunchedEffect(Unit) { runCatching { app.assistant.refresh() } }
    var setup by remember { mutableStateOf(Setup.needed(ctx)) }
    if (setup) {
        Box(Modifier.fillMaxSize().background(Yaku.Night).safeDrawingPadding()) {
            SetupScreen(
                speaker, onName = { userName = it },
                openApps = { setup = false; tab = Tab.UPDATES.ordinal },
                onFinish = { go -> setup = false; tab = Tab.HOME.ordinal; if (go) start() },
            )
        }
        return
    }

    Column(Modifier.fillMaxSize().background(Yaku.Night).safeDrawingPadding()) {
        AnimatedContent(
            targetState = tab, modifier = Modifier.weight(1f).fillMaxWidth(), label = "tab",
            transitionSpec = { (fadeIn(tween(260)) + scaleIn(tween(260), initialScale = 0.985f)) togetherWith (fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 1.01f)) },
        ) { t ->
            when (Tab.entries[t]) {
                Tab.HOME -> HomeScreen(speaker, userName, onStart = ::start)
                Tab.UPDATES -> UpdatesScreen(Modifier.background(Yaku.Night))
                Tab.SETTINGS -> SettingsScreen(
                    speaker, onNameChanged = { userName = it }, onEngineChanged = { engineKey++ }, openUpdates = { tab = Tab.UPDATES.ordinal }, openSetup = { setup = true },
                )
            }
        }
        // Klavye açıkken sekme çubuğu gizlenir; yazı alanı klavyenin hemen üstünde kalır.
        AnimatedVisibility(!WindowInsets.isImeVisible, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            TabBar(tab) { tab = it }
        }
    }
}

/** Alttaki sekme çubuğu: seçili sekmenin altında yaylanarak kayan ışıklı bir hap. */
@Composable
private fun TabBar(selected: Int, onSelect: (Int) -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp).height(64.dp)
            .clip(RoundedCornerShape(32.dp)).background(Yaku.Panel).border(1.dp, Yaku.Line, RoundedCornerShape(32.dp)).padding(6.dp),
    ) {
        val item = maxWidth / Tab.entries.size
        val x by animateDpAsState(item * selected, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow), label = "pill")
        Box(
            Modifier.offset(x = x).width(item).fillMaxHeight().clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(Yaku.Violet.copy(alpha = 0.32f), Yaku.Indigo.copy(alpha = 0.18f))))
                .border(1.dp, Yaku.Violet.copy(alpha = 0.35f), RoundedCornerShape(26.dp)),
        )
        Row(Modifier.fillMaxSize()) {
            Tab.entries.forEachIndexed { i, t ->
                val on by animateFloatAsState(if (i == selected) 1f else 0f, tween(260), label = "on$i")
                Column(
                    Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, indication = null) { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                ) {
                    val color = lerpColor(Yaku.Dim, if (Yaku.palette.light) Yaku.Text else Color.White, on)
                    Canvas(Modifier.size(22.dp).graphicsLayer { scaleX = 1f + 0.12f * on; scaleY = 1f + 0.12f * on }) { tabIcon(t, color) }
                    Text(t.label, color = color, fontSize = 11.sp, fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
    }
}

private fun lerpColor(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)

/** Sekme simgeleri çizgiyle çizilir; simge paketi bağımlılığı gerekmez. */
private fun DrawScope.tabIcon(tab: Tab, color: Color) {
    val w = size.width
    val s = Stroke(w * 0.09f, cap = StrokeCap.Round)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, Offset(w * x1, w * y1), Offset(w * x2, w * y2), s.width, StrokeCap.Round)
    when (tab) {
        Tab.HOME -> {
            drawCircle(color, w * 0.20f)
            drawCircle(color.copy(alpha = 0.55f), w * 0.40f, style = s)
        }
        Tab.UPDATES -> {
            // Dört kare: uygulamalar
            val r = androidx.compose.ui.geometry.CornerRadius(w * 0.08f)
            for ((x, y) in listOf(0.12f to 0.12f, 0.56f to 0.12f, 0.12f to 0.56f, 0.56f to 0.56f))
                drawRoundRect(color, Offset(w * x, w * y), androidx.compose.ui.geometry.Size(w * 0.32f, w * 0.32f), r, style = s)
        }
        Tab.SETTINGS -> {
            line(0.12f, 0.26f, 0.88f, 0.26f); line(0.12f, 0.74f, 0.88f, 0.74f)
            drawCircle(color, w * 0.11f, Offset(w * 0.66f, w * 0.26f)); drawCircle(color, w * 0.11f, Offset(w * 0.34f, w * 0.74f))
        }
    }
}
