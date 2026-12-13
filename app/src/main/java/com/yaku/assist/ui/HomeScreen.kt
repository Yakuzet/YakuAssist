package com.yaku.assist.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yaku.assist.AssistState
import com.yaku.assist.AssistState.Phase
import com.yaku.assist.Prefs
import com.yaku.assist.YakuApp
import com.yaku.assist.service.AssistService
import com.yaku.assist.voice.Speaker
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/** Ana sekme: ortada yüzen görsel, altında o an söylenen söz ve konuşma baloncukları. */
@Composable
fun HomeScreen(speaker: Speaker, userName: String, onStart: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val app = YakuApp.of(ctx)
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    val state by AssistState.state.collectAsState()
    val partial by AssistState.partial.collectAsState()
    val heard by AssistState.lastHeard.collectAsState()
    val reply by AssistState.lastReply.collectAsState()
    val speaking by AssistState.speaking.collectAsState()
    val speechBeat by AssistState.speechBeat.collectAsState()
    val history by AssistState.history.collectAsState()
    val modelLoading by app.assistant.brain.loading.collectAsState()
    val modelThinking by app.assistant.brain.thinking.collectAsState()
    val restarting by app.assistant.brain.restarting.collectAsState()
    var busy by remember { mutableStateOf(false) }      // yazarak verilen komut işleniyor
    var typedJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var typed by remember { mutableStateOf("") }

    val mode = when {
        speaking -> OrbMode.SPEAKING
        // Dinlerken model arka planda yükleniyor olabilir; kullanıcı konuşurken "dinliyorum" görünmeli.
        state.phase == Phase.LISTENING -> OrbMode.LISTENING
        modelLoading -> OrbMode.LOADING
        modelThinking || busy || state.phase == Phase.WORKING -> OrbMode.THINKING
        state.phase == Phase.LOADING -> OrbMode.LOADING
        state.phase == Phase.ERROR -> OrbMode.ERROR
        state.phase == Phase.WAITING -> OrbMode.IDLE
        else -> OrbMode.OFF
    }

    fun send() {
        val text = typed.trim()
        if (text.isEmpty() || busy) return
        typed = ""
        focus.clearFocus()
        typedJob = scope.launch {
            busy = true
            AssistState.say(true, text)
            AssistState.lastHeard.value = text
            try {
                var interim: kotlinx.coroutines.Job? = null
                val r = try {
                    kotlinx.coroutines.withTimeoutOrNull(120_000) {
                        app.assistant.handle(text, prefs.wakeWords) { note ->
                            AssistState.say(false, note)
                            interim = scope.launch { speaker.say(note) }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                interim?.join()
                busy = false
                val speech = r?.speech ?: if (r == null) "Bir şeyler ters gitti." else null
                if (speech != null) {
                    AssistState.lastReply.value = speech
                    AssistState.say(false, speech)
                    speaker.say(speech)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                AssistState.say(false, "İptal edildi.")
                throw e
            } finally { busy = false; typedJob = null }
        }
    }

    /** Dinlemeyi, düşünmeyi ve konuşmayı keser (sesle ya da yazıyla verilmiş olsun). */
    fun cancel() {
        typedJob?.cancel()
        speaker.stop()
        if (state.phase != Phase.STOPPED) AssistService.cancel(ctx)
    }
    val cancellable = mode == OrbMode.LISTENING || mode == OrbMode.THINKING || mode == OrbMode.SPEAKING ||
        (mode == OrbMode.LOADING && (busy || state.phase == Phase.WORKING))

    Column(modifier.fillMaxSize().then(aurora(mode)).padding(horizontal = 20.dp)) {
        // Üst satır: selam ve açma/kapama
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (userName.isBlank()) "YakuAssist" else "Merhaba, $userName", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Yaku.Text)
                StatusLine(mode, state.text)
            }
            PowerPill(on = state.phase != Phase.STOPPED) {
                if (state.phase == Phase.STOPPED) onStart() else AssistService.stop(ctx)
            }
        }

        // Görsel: dokununca başlatır ya da uyandırma kelimesi olmadan dinler.
        Box(Modifier.fillMaxWidth().weight(1.15f), contentAlignment = Alignment.Center) {
            Orb(
                mode, beat = speechBeat + partial.length,
                modifier = Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) {
                    when (mode) {
                        OrbMode.OFF, OrbMode.ERROR -> onStart()
                        OrbMode.IDLE -> AssistService.listenNow(ctx)
                        else -> if (cancellable) cancel()
                    }
                },
            )
        }

        // Görselin altında: o an söylenen söz ya da asistanın durumu
        Caption(mode, partial, heard, reply, prefs.wakeWord, restarting, Modifier.fillMaxWidth().heightIn(min = 64.dp))
        StopButton(cancellable, ::cancel)

        // Konuşma baloncukları (en yeni altta)
        val listState = rememberLazyListState()
        LaunchedEffect(history.size, history.lastOrNull()?.text?.length) { if (history.isNotEmpty()) listState.animateScrollToItem(0) }
        LazyColumn(
            Modifier.fillMaxWidth().weight(0.85f).fadeTop(),
            state = listState, reverseLayout = true,
            contentPadding = PaddingValues(top = 28.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(history.asReversed(), key = { it.id }) { m -> Bubble(m, Modifier.animateItem()) }
        }

        // Yazarak konuşma
        Row(
            Modifier.fillMaxWidth().padding(bottom = 10.dp)
                .clip(RoundedCornerShape(28.dp)).background(Yaku.Panel).border(1.dp, Yaku.Line, RoundedCornerShape(28.dp))
                .padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (typed.isEmpty()) Text("Bir şey yaz…", color = Yaku.Dim, fontSize = 16.sp)
                BasicTextField(
                    typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = TextStyle(color = Yaku.Text, fontSize = 16.sp), cursorBrush = SolidColor(Yaku.Violet),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                )
            }
            val ready = typed.isNotBlank() && !busy
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .background(if (ready) Brush.linearGradient(listOf(Yaku.Violet, Yaku.Indigo)) else SolidColor(Yaku.PanelHigh))
                    .clickable(enabled = ready) { send() },
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
                    val col = if (ready) Color.White else Yaku.Dim
                    val w = size.width; val s = w * 0.11f
                    drawLine(col, Offset(w / 2, w * 0.86f), Offset(w / 2, w * 0.16f), s, StrokeCap.Round)
                    drawLine(col, Offset(w / 2, w * 0.14f), Offset(w * 0.2f, w * 0.46f), s, StrokeCap.Round)
                    drawLine(col, Offset(w / 2, w * 0.14f), Offset(w * 0.8f, w * 0.46f), s, StrokeCap.Round)
                }
            }
        }
    }
}

/** Zeminde ağır ağır gezinen renkli ışıklar; asistanın durumuna göre renk değiştirir. */

@Composable
private fun AuroraTime(): Float {
    val t by rememberInfiniteTransition(label = "aurora").animateFloat(
        0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(26_000, easing = androidx.compose.animation.core.LinearEasing)), label = "t",
    )
    return t
}

@Composable
private fun aurora(mode: OrbMode): Modifier {
    val t = AuroraTime()
    val tint by androidx.compose.animation.animateColorAsState(
        when (mode) {
            OrbMode.LISTENING -> Yaku.Mint; OrbMode.THINKING -> Yaku.Pink; OrbMode.SPEAKING -> Yaku.Violet
            OrbMode.ERROR -> Yaku.Red; OrbMode.OFF -> Yaku.Off; else -> Yaku.Indigo
        }, tween(900), label = "tint",
    )
    return Modifier.drawBehind {
        drawRect(Brush.verticalGradient(listOf(Yaku.Deep, Yaku.Night)))
        val w = size.width; val h = size.height
        val p1 = Offset(w * (0.25f + 0.12f * cos(t)), h * (0.22f + 0.05f * sin(t * 2)))
        val p2 = Offset(w * (0.80f + 0.10f * sin(t)), h * (0.42f + 0.06f * cos(t)))
        drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.20f), Color.Transparent), p1, w * 0.75f), w * 0.75f, p1)
        drawCircle(Brush.radialGradient(listOf(Yaku.Violet.copy(alpha = 0.10f), Color.Transparent), p2, w * 0.65f), w * 0.65f, p2)
    }
}

/** Listenin üst kenarını yumuşakça karartır; baloncuklar görselin altına doğru erir. */
private fun Modifier.fadeTop(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.16f to Color.Black, 1f to Color.Black), blendMode = BlendMode.DstIn)
    }

@Composable
private fun StatusLine(mode: OrbMode, text: String) {
    val color = when (mode) {
        OrbMode.LISTENING -> Yaku.Mint; OrbMode.THINKING -> Yaku.Pink; OrbMode.SPEAKING -> Yaku.Violet
        OrbMode.ERROR -> Yaku.Red; OrbMode.OFF -> Yaku.Dim; OrbMode.LOADING -> Yaku.Amber; OrbMode.IDLE -> Yaku.Cyan
    }
    val blink by rememberInfiniteTransition(label = "dot").animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "blink")
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Box(Modifier.size(8.dp).graphicsLayer { alpha = if (mode == OrbMode.OFF) 0.6f else blink }.background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(
            when (mode) {
                OrbMode.OFF -> "Kapalı"; OrbMode.LOADING -> "Hazırlanıyor"; OrbMode.IDLE -> "Seni bekliyorum"
                OrbMode.LISTENING -> "Dinliyorum"; OrbMode.THINKING -> "Düşünüyorum"; OrbMode.SPEAKING -> "Konuşuyorum"
                OrbMode.ERROR -> text
            },
            color = Yaku.Dim, fontSize = 13.sp, maxLines = 2,
        )
    }
}

@Composable
private fun PowerPill(on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (on) Yaku.Mint.copy(alpha = 0.12f) else Yaku.Panel)
            .border(1.dp, if (on) Yaku.Mint.copy(alpha = 0.45f) else Yaku.Line, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(if (on) Yaku.Mint else Yaku.Dim, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(if (on) "Açık" else "Başlat", color = if (on) Yaku.Mint else Yaku.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Caption(mode: OrbMode, partial: String, heard: String, reply: String, wakeWord: String, restarting: Boolean, modifier: Modifier) {
    val (main, sub) = when (mode) {
        OrbMode.LISTENING -> (partial.ifBlank { "…" }) to "Dinliyorum"
        OrbMode.THINKING -> heard.ifBlank { "…" } to (if (restarting) "Takıldım, yeniden deniyorum" else "Düşünüyorum")
        OrbMode.LOADING if restarting -> heard.ifBlank { "…" } to "Takıldım, model yeniden yükleniyor"
        OrbMode.SPEAKING -> reply to ""
        OrbMode.LOADING -> "Model hazırlanıyor" to "İlk seferde biraz sürebilir"
        OrbMode.IDLE -> "“$wakeWord” de ya da dokun" to ""
        OrbMode.OFF -> "Başlatmak için dokun" to ""
        OrbMode.ERROR -> "Bir sorun var" to "Yeniden denemek için dokun"
    }
    val strong = mode == OrbMode.LISTENING || mode == OrbMode.THINKING || mode == OrbMode.SPEAKING
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedContent(
            targetState = main, label = "caption",
            transitionSpec = { (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 }) togetherWith (fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 4 }) },
        ) { text ->
            Text(
                text, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 3,
                color = if (strong) Yaku.Text else Yaku.Dim,
                fontSize = if (strong) 20.sp else 15.sp, lineHeight = if (strong) 26.sp else 20.sp,
                fontWeight = if (strong) FontWeight.Medium else FontWeight.Normal,
            )
        }
        if (sub.isNotEmpty()) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(sub, color = Yaku.Dim, fontSize = 13.sp)
            if (mode == OrbMode.THINKING || mode == OrbMode.LISTENING || mode == OrbMode.LOADING) Dots()
        }
    }
}

/** Dinlerken, düşünürken ya da konuşurken beliren "Durdur" düğmesi. */
@Composable
private fun StopButton(visible: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
        androidx.compose.animation.AnimatedVisibility(
            visible,
            enter = fadeIn(tween(220)) + androidx.compose.animation.scaleIn(tween(220), initialScale = 0.85f),
            exit = fadeOut(tween(160)) + androidx.compose.animation.scaleOut(tween(160), targetScale = 0.85f),
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Yaku.PanelHigh)
                    .border(1.dp, Yaku.Line, RoundedCornerShape(50))
                    .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(Yaku.Pink))
                Spacer(Modifier.width(10.dp))
                Text("Durdur", color = Yaku.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** Sırayla yanıp sönen üç nokta. */
@Composable
private fun Dots() {
    val tr = rememberInfiniteTransition(label = "dots")
    Row(Modifier.padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (i in 0 until 3) {
            val a by tr.animateFloat(0.2f, 1f, infiniteRepeatable(tween(520, delayMillis = i * 160), RepeatMode.Reverse), label = "d$i")
            Box(Modifier.size(5.dp).graphicsLayer { alpha = a; translationY = -3f * a }.background(Yaku.Dim, CircleShape))
        }
    }
}

@Composable
private fun Bubble(m: AssistState.Msg, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start) {
        val shape = if (m.fromUser) RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp) else RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp)
        Box(
            Modifier.widthIn(max = 320.dp).animateContentSize().clip(shape)
                .then(
                    if (m.fromUser) Modifier.background(Brush.linearGradient(listOf(Yaku.Violet, Yaku.Indigo)))
                    else Modifier.background(Yaku.PanelHigh).border(1.dp, Yaku.Line, shape)
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(m.text, color = if (m.fromUser) Color.White else Yaku.Text, fontSize = 15.sp, lineHeight = 21.sp)
        }
    }
}
