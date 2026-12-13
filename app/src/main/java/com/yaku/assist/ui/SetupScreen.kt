package com.yaku.assist.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.yaku.assist.Prefs
import com.yaku.assist.brain.BrainModel
import com.yaku.assist.update.UpdateApps
import com.yaku.assist.voice.DeviceRecognizer
import com.yaku.assist.voice.Models
import com.yaku.assist.voice.Speaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SetupStep(val title: String) {
    WELCOME("Hoş geldin"), PERMISSIONS("İzinler"), WAKE("Uyandırma modeli"), RECOGNIZER("Türkçe tanıma"),
    VOICE("Türkçe ses"), BATTERY("Pil"), APPS("Uygulamalar"), BRAIN("Dil modeli"), DONE("Hazır"),
}

private const val VOSK_URL = "https://alphacephei.com/vosk/models/vosk-model-small-tr-0.3.zip"
private const val E2B_URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
private const val E4B_URL = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm"

object Setup {
    fun needed(ctx: android.content.Context): Boolean {
        val prefs = Prefs(ctx)
        if (prefs.setupDone) return false
        val mic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        return !(mic && Models.isInstalled(ctx))
    }
}

@Composable
fun SetupScreen(speaker: Speaker, onName: (String) -> Unit, openApps: () -> Unit, onFinish: (start: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }

    DisposableEffect(Unit) {
        val owner = ctx as? ComponentActivity
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }

    fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun open(url: String) = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    var voskMsg by remember { mutableStateOf("") }
    val pickVosk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            voskMsg = "Kuruluyor…"
            scope.launch {
                voskMsg = withContext(Dispatchers.IO) { runCatching { Models.install(ctx, uri); "Kuruldu." }.getOrElse { "Kurulamadı: ${it.message}" } }
                tick++
            }
        }
    }
    var brainMsg by remember { mutableStateOf("") }
    val pickBrain = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            brainMsg = "Kopyalanıyor… %0"
            scope.launch {
                brainMsg = withContext(Dispatchers.IO) {
                    runCatching {
                        BrainModel.import(ctx, uri) { f -> brainMsg = "Kopyalanıyor… %${(f * 100).toInt()}" }
                        "Kuruldu."
                    }.getOrElse { "Kurulamadı: ${it.message}" }
                }
                tick++
            }
        }
    }
    var trStatus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tick) { trStatus = DeviceRecognizer.turkishStatus(ctx) }

    val steps = SetupStep.entries
    val current = steps[step]

    Column(Modifier.fillMaxSize().background(Yaku.Night).padding(horizontal = 22.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Kurulum", color = Yaku.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { prefs.setupDone = true; onFinish(false) }) { Text("Sonra", color = Yaku.Dim) }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            steps.forEachIndexed { i, _ ->
                Box(
                    Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp))
                        .background(if (i <= step) Yaku.Violet else Yaku.Line)
                        .clickable { step = i },
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        AnimatedContent(current, Modifier.weight(1f), label = "setup", transitionSpec = { fadeIn() togetherWith fadeOut() }) { s ->
            val t = tick
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("${s.ordinal + 1}. ${s.title}", color = Yaku.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                when (s) {
                    SetupStep.WELCOME -> {
                        Say("YakuAssist internetsiz çalışan Türkçe bir sesli asistan. Birkaç adımda kuralım; her adımda ne yapman gerektiği yazıyor, gerekli ekranı tek dokunuşla açabilirsin.")
                        var name by remember { mutableStateOf(prefs.userName) }
                        OutlinedTextField(name, { name = it; prefs.userName = it.trim(); onName(it.trim()) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Adın (isteğe bağlı)") })
                        Say("Renk")
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (p in Palettes.all) {
                                val on = Yaku.palette.id == p.id
                                Box(
                                    Modifier.size(44.dp).clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(p.night, p.primary, p.second)))
                                        .border(if (on) 3.dp else 1.dp, if (on) Yaku.Text else Yaku.Line, CircleShape)
                                        .clickable { prefs.theme = p.id; Yaku.palette = p; (ctx as? MainActivity)?.applyBars() },
                                )
                            }
                        }
                        Say(Yaku.palette.name)
                    }
                    SetupStep.PERMISSIONS -> {
                        val mic = granted(Manifest.permission.RECORD_AUDIO)
                        val notif = granted(Manifest.permission.POST_NOTIFICATIONS)
                        Say("Asistanın seni duyabilmesi için mikrofon, arka planda çalıştığını gösterebilmesi için bildirim izni gerekir. Ses telefondan dışarı çıkmaz.")
                        Status("Mikrofon", mic)
                        Status("Bildirim", notif)
                        if (!mic || !notif) Button(onClick = {
                            permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                        }) { Text("İzin ver") }
                    }
                    SetupStep.WAKE -> {
                        val ok = Models.isInstalled(ctx)
                        Say("“Hey köle” gibi uyandırma kelimesini dinleyen küçük Türkçe konuşma modeli (35 MB). Bu olmadan asistan uyanmaz.")
                        Status("Vosk Türkçe modeli", ok)
                        if (!ok) {
                            Say("1. Aşağıdaki düğmeyle dosyayı indir.\n2. İndirme bitince “İndirdiğim dosyayı seç”e dokun ve İndirilenler'deki vosk-model-small-tr-0.3.zip dosyasını seç.")
                            OutlinedButton(onClick = { open(VOSK_URL) }) { Text("Modeli indir (35 MB)") }
                            Button(onClick = { pickVosk.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("İndirdiğim dosyayı seç") }
                        }
                        if (voskMsg.isNotBlank()) Say(voskMsg)
                    }
                    SetupStep.RECOGNIZER -> {
                        val st = trStatus
                        if (!DeviceRecognizer.available(ctx)) {
                            Say("Bu telefonda cihaz içi tanıyıcı yok; komutları da Vosk modeli anlayacak. Bu adımda yapacak bir şey yok.")
                            Status("Vosk ile tanıma", Models.isInstalled(ctx))
                        } else {
                            Say("Komutları telefonun kendi tanıyıcısı daha doğru anlar. Bunun için Türkçe çevrimdışı paketin telefonda olması gerekir.")
                            Status("Türkçe paket: ${st ?: "bakılıyor…"}", st == "kurulu")
                            if (st != null && st != "kurulu") {
                                Button(onClick = {
                                    DeviceRecognizer.downloadTurkish(ctx)
                                    scope.launch { kotlinx.coroutines.delay(3_000); tick++ }
                                }) { Text("Türkçe paketi indir") }
                                Say("Paket inmezse telefonun Ayarlar → Genel yönetim → Dil kısmından Türkçe'yi bir kez ekle.")
                            }
                        }
                    }
                    SetupStep.VOICE -> {
                        val problem = speaker.problem
                        Say("Asistan cevaplarını telefonun ses motoruyla okur. Türkçe ses verisi kurulu olmalı.")
                        Status(problem ?: "Türkçe ses hazır", problem == null)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) } }) { Text("Türkçe sesi kur") }
                            OutlinedButton(onClick = { scope.launch { speaker.say("Merhaba, sesim duyuluyor mu?") } }) { Text("Dene") }
                        }
                    }
                    SetupStep.BATTERY -> {
                        val ignoring = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
                        Say("Pil tasarrufu ekran kapalıyken asistanı durdurabilir. Kısıtlamayı kaldırırsan her zaman dinler.")
                        Status("Pil kısıtlaması kaldırıldı", ignoring)
                        if (!ignoring) Button(onClick = {
                            runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }
                        }) { Text("Kısıtlamayı kaldır") }
                    }
                    SetupStep.APPS -> {
                        Say("Asistan bu uygulamalar üzerinden cihazlarını kontrol eder. Hangi cihazların varsa onların uygulamasını kur; olmayanları atlayabilirsin.")
                        for (a in UpdateApps.all.filter { it.packageName != ctx.packageName }) {
                            val installed = runCatching { ctx.packageManager.getPackageInfo(a.packageName, 0) }.isSuccess
                            Status("${a.name}: ${a.about}", installed)
                        }
                        OutlinedButton(onClick = openApps) { Text("Uygulamalar sekmesinde kur") }
                    }
                    SetupStep.BRAIN -> {
                        val have = BrainModel.file(ctx)
                        Say("İsteğe bağlı. Kurallarla anlaşılmayan cümleleri ve sohbeti çözer. Olmadan da kurallı komutlar (ışığı aç, sesi kıs, yedide alarm kur) çalışır.")
                        Status(have?.let { "Kurulu: ${it.name}" } ?: "Kurulu değil", have != null)
                        Say("Hızlı model çoğu telefon için uygun. Akıllı model daha iyi cevap verir ama birkaç kat yavaştır ve daha çok bellek ister.")
                        OutlinedButton(onClick = { open(E2B_URL) }) { Text("Hızlı modeli indir (2,6 GB)") }
                        OutlinedButton(onClick = { open(E4B_URL) }) { Text("Akıllı modeli indir (3,7 GB)") }
                        Button(onClick = { pickBrain.launch(arrayOf("*/*")) }) { Text("İndirdiğim dosyayı seç") }
                        if (brainMsg.isNotBlank()) Say(brainMsg)
                    }
                    SetupStep.DONE -> {
                        val ready = granted(Manifest.permission.RECORD_AUDIO) && Models.isInstalled(ctx)
                        Say(if (ready) "Her şey hazır. Asistanı başlat, sonra “${prefs.wakeWords.firstOrNull() ?: "hey köle"}” deyip komutunu söyle. Ayarları istediğin zaman Ayarlar sekmesinden değiştirebilirsin."
                            else "Mikrofon izni ve uyandırma modeli olmadan asistan çalışmaz. Eksik adımlara geri dönebilirsin.")
                        Status("Mikrofon izni", granted(Manifest.permission.RECORD_AUDIO))
                        Status("Uyandırma modeli", Models.isInstalled(ctx))
                        Button(
                            onClick = { prefs.setupDone = true; onFinish(ready) },
                            colors = ButtonDefaults.buttonColors(containerColor = Yaku.Violet),
                        ) { Text(if (ready) "Asistanı başlat" else "Yine de bitir") }
                    }
                }
                if (t < 0) Text("")
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (step > 0) OutlinedButton(onClick = { step-- }) { Text("Geri") }
            Spacer(Modifier.weight(1f))
            if (step < steps.lastIndex) Button(onClick = { step++ }) { Text("İleri") }
        }
    }
}

@Composable
private fun Say(text: String) = Text(text, color = Yaku.Dim, fontSize = 15.sp, lineHeight = 22.sp)

@Composable
private fun Status(label: String, ok: Boolean) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Yaku.Panel)
            .border(1.dp, Yaku.Line, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).background(if (ok) Color(0xFF3CC47C) else Yaku.Amber, CircleShape))
        Spacer(Modifier.width(12.dp))
        Text(label, color = Yaku.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.weight(1f))
        Text(if (ok) "Tamam" else "Eksik", color = if (ok) Color(0xFF3CC47C) else Yaku.Amber, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
