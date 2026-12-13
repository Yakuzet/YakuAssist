package com.yaku.assist.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yaku.assist.AssistState
import com.yaku.assist.AssistState.Phase
import com.yaku.assist.Prefs
import com.yaku.assist.YakuApp
import com.yaku.assist.alarm.AlarmRingService
import com.yaku.assist.alarm.AlarmTime
import com.yaku.assist.alarm.Alarms
import com.yaku.assist.brain.BrainModel
import com.yaku.assist.brain.Step
import com.yaku.assist.service.AssistService
import com.yaku.assist.update.UpdateApps
import com.yaku.assist.voice.Models
import com.yaku.assist.voice.DeviceRecognizer
import com.yaku.assist.voice.Feedback
import com.yaku.assist.voice.Speaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Panel(title: String, hint: String? = null, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Yaku.Panel)
            .border(1.dp, Yaku.Line, RoundedCornerShape(26.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Yaku.Text)
        if (hint != null) Text(hint, fontSize = 13.sp, lineHeight = 18.sp, color = Yaku.Dim)
        content()
    }
}

@Composable
private fun Note(text: String) = Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = Yaku.Dim)

@Composable
private fun Toggle(label: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Yaku.Text, fontSize = 15.sp)
        Spacer(Modifier.width(12.dp))
        Switch(on, set)
    }
}

/** Ayarlar sekmesi. [onNameChanged] ana ekrandaki selamı anında günceller; [openUpdates] Uygulamalar sekmesine geçer. */
@Composable
fun SettingsScreen(speaker: Speaker, onNameChanged: (String) -> Unit, onEngineChanged: () -> Unit, openUpdates: () -> Unit, openSetup: () -> Unit = {}, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val app = YakuApp.of(ctx)
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    val state by AssistState.state.collectAsState()
    val skills by app.assistant.status.collectAsState()
    val running = state.phase != Phase.STOPPED

    fun restartIfRunning() { if (running) { AssistService.stop(ctx); AssistService.start(ctx) } }

    Column(
        modifier.fillMaxSize().background(Yaku.Night).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Ayarlar", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Yaku.Text)

        Panel("Görünüm", "Uygulamanın renkleri.") {
            var themeMenu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { themeMenu = true }) {
                    Box(Modifier.size(14.dp).background(Brush.linearGradient(listOf(Yaku.Violet, Yaku.Indigo)), CircleShape))
                    Spacer(Modifier.width(10.dp))
                    Text(Yaku.palette.name)
                }
                DropdownMenu(themeMenu, { themeMenu = false }) {
                    for (p in Palettes.all) {
                        DropdownMenuItem(
                            leadingIcon = { Box(Modifier.size(18.dp).background(Brush.linearGradient(listOf(p.primary, p.second)), CircleShape)) },
                            text = { Text(p.name) },
                            onClick = {
                                themeMenu = false
                                prefs.theme = p.id
                                Yaku.palette = p
                                (ctx as? MainActivity)?.applyBars()
                            },
                        )
                    }
                }
            }
        }

        Panel("Kurulum", "İzinler, modeller, Türkçe ses ve uygulamalar için adım adım kurulum.") {
            OutlinedButton(onClick = openSetup) { Text("Kurulum sihirbazını aç") }
        }

        Panel("Sen", "Adını yazarsan asistan sana adınla hitap eder.") {
            var name by remember { mutableStateOf(prefs.userName) }
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Adın") })
            Button(onClick = { prefs.userName = name; onNameChanged(name.trim()) }, enabled = name.trim() != prefs.userName) { Text("Kaydet") }
        }

        Panel("Uyandırma kelimesi", "İki heceden uzun ve günlük konuşmada az geçen bir kelime daha az yanlış uyanır. Kelime konuşma modelinin sözlüğünde olmalı.") {
            var wake by remember { mutableStateOf(prefs.wakeWord) }
            OutlinedTextField(wake, { wake = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Ör. köle, asistan, hey yaku") })
            Button(onClick = { prefs.wakeWord = wake; restartIfRunning() }, enabled = wake.isNotBlank() && wake != prefs.wakeWord) { Text("Kaydet") }
        }

        Panel("Özel komutlar", "Bir cümle söyleyince başka bir komut söylemiş gibi davranır. Ör. “ışık tam açık” → “beyaz modu aç”. Ekli ya da biraz farklı söylesen de (“ışığı tam açsana”) anlar.") {
            var list by remember { mutableStateOf(prefs.shortcuts) }
            var from by remember { mutableStateOf("") }
            var to by remember { mutableStateOf("") }
            for (sc in list) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("“${sc.from}”", color = Yaku.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Note("→ ${sc.to}")
                }
                OutlinedButton(onClick = { list = list - sc; prefs.shortcuts = list }) { Text("Sil") }
            }
            if (list.isEmpty()) Note("Henüz özel komut yok.")
            OutlinedTextField(from, { from = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Söylediğin (ör. ışık tam açık)") })
            OutlinedTextField(to, { to = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Yapılacak komut (ör. beyaz modu aç)") })
            Button(onClick = {
                val n = com.yaku.assist.nlu.Shortcut(from.trim(), to.trim())
                list = list.filterNot { com.yaku.assist.nlu.Tr.fold(it.from) == com.yaku.assist.nlu.Tr.fold(n.from) } + n
                prefs.shortcuts = list; from = ""; to = ""
            }, enabled = from.isNotBlank() && to.isNotBlank()) { Text("Ekle") }
        }

        Panel("Uygulamalar", "Asistanın kontrol edebildiği uygulamalar ve telefondaki durumları.") {
            val pm = ctx.packageManager
            for (t in UpdateApps.all.filter { it.packageName != ctx.packageName }) {
                val version = runCatching { pm.getPackageInfo(t.packageName, 0).versionName }.getOrNull()
                val skill = skills.firstOrNull { it.source == "${t.packageName}.yakuassist" }
                val (color, line) = when {
                    version == null -> Yaku.Dim to "Kurulu değil"
                    skill == null -> Yaku.Amber to "Kurulu (sürüm $version), asistan desteği yok: uygulamayı güncelle"
                    skill.error != null -> Yaku.Red to "Kurulu (sürüm $version), bağlanılamadı: ${skill.error}"
                    else -> Yaku.Mint to "Kurulu (sürüm $version), ${skill.commands} komut"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(color, CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, color = Yaku.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(line, color = Yaku.Dim, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                    if (version == null || skill == null) OutlinedButton(onClick = openUpdates) { Text(if (version == null) "Kur" else "Güncelle") }
                }
            }
            // Listede olmayan ama asistan desteği sunan başka uygulamalar
            val known = UpdateApps.all.map { "${it.packageName}.yakuassist" }.toSet()
            for (s in skills.filter { it.source.endsWith(".yakuassist") && it.source !in known }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(if (s.error == null) Yaku.Mint else Yaku.Red, CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Text("${s.app}: ${s.error ?: "${s.commands} komut"}", color = Yaku.Text, fontSize = 15.sp)
                }
            }
            OutlinedButton(onClick = { scope.launch { runCatching { app.assistant.refresh() } } }) { Text("Yeniden tara") }
        }

        Panel("Konuşma tanıma", "Uyandırma kelimesini Vosk dinler. Komut cümlesini telefonun cihaz içi tanıyıcısı yazıya döker; ses telefondan çıkmaz. Telefonda tanıyıcı yoksa komutları da Vosk yazar.") {
            val deviceOk = remember { DeviceRecognizer.available(ctx) }
            var useDevice by remember { mutableStateOf(prefs.recognizer == "device") }
            var trStatus by remember { mutableStateOf<String?>(null) }
            val deviceError by DeviceRecognizer.lastError.collectAsState()
            LaunchedEffect(Unit) { trStatus = DeviceRecognizer.turkishStatus(ctx) }
            if (!deviceOk) Note("Bu telefonda cihaz içi tanıyıcı yok (Android 13+ ve Google konuşma hizmetleri gerekir); Vosk kullanılıyor.")
            else {
                Toggle("Komutları telefonun tanıyıcısıyla anla (daha doğru)", useDevice) {
                    useDevice = it; prefs.recognizer = if (it) "device" else "vosk"; restartIfRunning()
                }
                Note("Türkçe çevrimdışı paket: ${trStatus ?: "bakılıyor…"}")
                if (deviceError != null) Note("Son hata: $deviceError")
                if (trStatus != "kurulu" && trStatus != null) OutlinedButton(onClick = {
                    DeviceRecognizer.downloadTurkish(ctx)
                    scope.launch { kotlinx.coroutines.delay(3_000); trStatus = DeviceRecognizer.turkishStatus(ctx) }
                }) { Text("Türkçe paketi indir") }
            }
            var modelOk by remember { mutableStateOf(Models.isInstalled(ctx)) }
            var modelMsg by remember { mutableStateOf("") }
            var restrict by remember { mutableStateOf(prefs.restrictVocabulary) }
            val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                if (uri != null) {
                    modelMsg = "Kuruluyor…"
                    scope.launch {
                        modelMsg = withContext(Dispatchers.IO) {
                            runCatching { Models.install(ctx, uri); "Model kuruldu." }.getOrElse { "Kurulamadı: ${it.message}" }
                        }
                        modelOk = Models.isInstalled(ctx)
                        restartIfRunning()
                    }
                }
            }
            Note(if (modelOk) "Model kurulu." else "Model kurulu değil. vosk-model-small-tr-0.3.zip dosyasını telefona indirip buradan seç.")
            if (modelMsg.isNotBlank()) Note(modelMsg)
            OutlinedButton(onClick = { pickModel.launch(arrayOf("application/zip", "application/octet-stream")) }) {
                Text(if (modelOk) "Modeli değiştir" else "Model zip'ini seç")
            }
            Toggle("Yalnızca uygulamaların kelimelerini tanı", restrict) { restrict = it; prefs.restrictVocabulary = it; restartIfRunning() }
        }

        Panel("Dil modeli", "Gemma, tamamen çevrimdışı. Kurallarla anlaşılmayan cümleleri ve sohbeti bu çözer.") {
            var brainFile by remember { mutableStateOf(BrainModel.file(ctx)) }
            var brainFiles by remember { mutableStateOf(BrainModel.all(ctx)) }
            var brainMsg by remember { mutableStateOf("") }
            var gpu by remember { mutableStateOf(prefs.brainBackend == "gpu") }
            val brainStatus by app.assistant.brain.status.collectAsState()
            val pickBrain = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                if (uri != null) {
                    brainMsg = "Kopyalanıyor… %0"
                    scope.launch {
                        brainMsg = withContext(Dispatchers.IO) {
                            runCatching {
                                BrainModel.import(ctx, uri) { f -> brainMsg = "Kopyalanıyor… %${(f * 100).toInt()}" }
                                "Dil modeli kuruldu."
                            }.getOrElse { "Kurulamadı: ${it.message}" }
                        }
                        brainFile = BrainModel.file(ctx)
                        brainFiles = BrainModel.all(ctx)
                        restartIfRunning()
                    }
                }
            }
            var brainMenu by remember { mutableStateOf(false) }
            fun brainLabel(f: java.io.File) = "${f.name.removeSuffix(".litertlm")} (${f.length() / 1_000_000} MB)"
            if (brainFile == null) Note("Kurulu değil; yalnızca kurallı komutlar anlaşılır. gemma-4-E2B-it.litertlm (hızlı) ya da gemma-4-E4B-it.litertlm (daha akıllı, daha yavaş) dosyasını telefona indirip buradan seç.")
            else if (brainFiles.size < 2) Note("Kurulu: ${brainLabel(brainFile!!)}")
            else Column {
                Note("Kullanılan model (birden fazla kurulu):")
                OutlinedButton(onClick = { brainMenu = true }) { Text(brainLabel(brainFile!!)) }
                DropdownMenu(brainMenu, { brainMenu = false }) {
                    for (f in brainFiles) {
                        DropdownMenuItem(text = { Text(brainLabel(f)) }, onClick = {
                            prefs.brainModel = f.name; brainFile = f; brainMenu = false; app.assistant.brain.reload()
                        })
                    }
                }
            }
            if (brainStatus.isNotBlank()) Note(brainStatus)
            if (brainMsg.isNotBlank()) Note(brainMsg)
            OutlinedButton(onClick = { pickBrain.launch(arrayOf("*/*")) }) { Text(if (brainFile != null) "Model ekle" else ".litertlm dosyasını seç") }
            Toggle("Ekran kartında çalıştır (daha hızlı)", gpu) { gpu = it; prefs.brainBackend = if (it) "gpu" else "cpu"; app.assistant.brain.reload() }
            var stream by remember { mutableStateOf(prefs.streamSpeech) }
            Toggle("Model yazarken okumaya başla", stream) { stream = it; prefs.streamSpeech = it }
            var idle by remember { mutableStateOf(prefs.brainIdleMin) }
            var idleMenu by remember { mutableStateOf(false) }
            fun idleLabel(m: Int) = if (m <= 0) "Hiç kapatma" else "$m dakika kullanılmayınca"
            Note("Model bellekte yer kaplar. Bu süre boyunca kullanılmazsa bellekten çıkarılır, uyandırınca yeniden yüklenir.")
            Column {
                OutlinedButton(onClick = { idleMenu = true }) { Text(idleLabel(idle)) }
                DropdownMenu(idleMenu, { idleMenu = false }) {
                    for (m in listOf(1, 2, 5, 10, 30, 0)) {
                        DropdownMenuItem(text = { Text(idleLabel(m)) }, onClick = {
                            idle = m; prefs.brainIdleMin = m; idleMenu = false; app.assistant.brain.rescheduleUnload()
                        })
                    }
                }
            }
        }

        Panel("Sesli cevap", speaker.problem ?: "Telefonun ses motoru kullanılıyor, internet gerekmez.") {
            var engine by remember { mutableStateOf(prefs.ttsEngine) }
            var engineMenu by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column {
                    OutlinedButton(onClick = { engineMenu = true }) {
                        Text(speaker.engines.firstOrNull { it.name == engine }?.label ?: "Varsayılan motor")
                    }
                    DropdownMenu(engineMenu, { engineMenu = false }) {
                        DropdownMenuItem(text = { Text("Varsayılan motor") }, onClick = {
                            engine = null; prefs.ttsEngine = null; engineMenu = false; onEngineChanged(); restartIfRunning()
                        })
                        speaker.engines.forEach { e ->
                            DropdownMenuItem(text = { Text(e.label) }, onClick = {
                                engine = e.name; prefs.ttsEngine = e.name; engineMenu = false; onEngineChanged(); restartIfRunning()
                            })
                        }
                    }
                }
                Button(onClick = {
                    val who = prefs.userName.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""
                    scope.launch { speaker.say("Merhaba$who, ben YakuAssist.") }
                }) { Text("Dene") }
            }
            OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) } }) { Text("Türkçe ses verisini kur") }
        }

        Panel("Asistan sesleri", "Uyanma, düşünmeye geçiş ve onay sesleri. Telefonun medya sesine göre çalar; buradaki düzey onun üstüne uygulanır.") {
            val fx = remember { Feedback(ctx) }
            DisposableEffect(Unit) { onDispose { fx.release() } }
            var volume by remember { mutableStateOf(prefs.soundVolume.toFloat()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ses düzeyi", color = Yaku.Text, fontSize = 15.sp, modifier = Modifier.width(96.dp))
                Slider(
                    volume, { volume = it }, Modifier.weight(1f), valueRange = Prefs.MIN_SOUND.toFloat()..100f,
                    onValueChangeFinished = { prefs.soundVolume = volume.toInt(); fx.wake() },
                )
                Text("%${volume.toInt()}", color = Yaku.Dim, fontSize = 13.sp, modifier = Modifier.width(52.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { fx.wake() }) { Text("Uyanma") }
                OutlinedButton(onClick = { fx.thinking() }) { Text("Düşünme") }
                OutlinedButton(onClick = { fx.success() }) { Text("Onay") }
            }
        }

        Panel("Alarmlar", "Asistanın kendi alarmı; telefonun saat uygulamasına dokunmaz. “Yedide alarm kur” deyince buraya ve küpe kurulur. Alarm vakti gelince telefonda ne olacağını aşağıdan seç; hepsi kapalıysa telefonda hiçbir şey olmaz.") {
            val changed by Alarms.changes.collectAsState()
            val ringingNow by AlarmRingService.ringing.collectAsState()
            val alarms = remember(changed) { Alarms(ctx).all() }
            var sound by remember { mutableStateOf(prefs.alarmSound) }
            var vibrate by remember { mutableStateOf(prefs.alarmVibrate) }
            var notify by remember { mutableStateOf(prefs.alarmNotify) }
            Toggle("Ses", sound) { sound = it; prefs.alarmSound = it }
            Toggle("Titreşim", vibrate) { vibrate = it; prefs.alarmVibrate = it }
            Toggle("Bildirim (ekranda belirsin)", notify) { notify = it; prefs.alarmNotify = it }
            if (ringingNow) Button(onClick = { AlarmRingService.stop(ctx) }) { Text("Çalan alarmı kapat") }
            if (alarms.isEmpty()) Note("Kurulu alarm yok.")
            for (a in alarms) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.clock, color = Yaku.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    Note(AlarmTime.days(a.days) + (a.label?.let { " · $it" } ?: ""))
                }
                OutlinedButton(onClick = { Alarms(ctx).remove(a.id) }) { Text("Sil") }
            }
        }

        Panel("Pil") {
            val pm = ctx.getSystemService(PowerManager::class.java)
            val ignoring = pm.isIgnoringBatteryOptimizations(ctx.packageName)
            Note(if (ignoring) "Pil kısıtlaması yok, ekran kapalıyken de dinler." else "Samsung pil tasarrufu asistanı durdurabilir. Kısıtlamayı kaldır.")
            if (!ignoring) OutlinedButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
            }) { Text("Kısıtlamayı kaldır") }
        }

        Panel("Deneme alanı", "Bir cümleyi nasıl anladığını görmek için. “Anla” ve “Modelle anla” hiçbir şeyi çalıştırmaz.") {
            var test by remember { mutableStateOf("lambayı kırmızı ile mavi arasında yumuşak geçiş yap") }
            var testOut by remember { mutableStateOf("") }
            OutlinedTextField(test, { test = it }, Modifier.fillMaxWidth(), label = { Text("Komut") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val p = app.assistant.parse(test, prefs.wakeWords)
                    testOut = if (p == null) "Henüz hazır değil." else buildString {
                        p.intents.forEach { appendLine("• ${it.command.id} ${it.params}  (puan ${"%.1f".format(it.score)})") }
                        if (p.leftovers.isNotEmpty()) appendLine("Anlaşılmayan: ${p.leftovers.joinToString(", ")}")
                        if (p.intents.isEmpty()) appendLine("Komut bulunamadı.")
                    }
                }) { Text("Anla") }
                if (BrainModel.file(ctx) != null) OutlinedButton(onClick = {
                    testOut = "Model düşünüyor…"
                    scope.launch {
                        testOut = runCatching {
                            val steps = app.assistant.brain.plan(test, app.assistant.caps, null)
                            buildString {
                                steps.forEach { st ->
                                    appendLine(when (st) {
                                        is Step.Run -> "• ${st.command.id} ${st.params}"
                                        is Step.Ask -> "? ${st.question}"
                                        is Step.Say -> "» ${st.text}"
                                        is Step.Invalid -> "✗ ${st.reason}"
                                    })
                                }
                                append("(${app.assistant.brain.lastLatencyMs} ms, hiçbir şey çalıştırılmadı)")
                            }
                        }.getOrElse { "Model çalışmadı: ${it.message?.take(300)}" }
                    }
                }) { Text("Modelle anla") }
            }
            if (testOut.isNotBlank()) Text(testOut, color = Yaku.Text, fontSize = 13.sp, lineHeight = 18.sp)
        }

        Note("Sesin ve komutların telefondan çıkmaz. Uygulamanın internete bağlandığı tek yer Uygulamalar sekmesidir: GitHub'dan sürüm listesini okur ve seçtiğin uygulamaları indirir. Ayar yedeği telefonda kalır.")
        Spacer(Modifier.size(4.dp))
    }
}
