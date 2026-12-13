package com.yaku.assist.update

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.yaku.assist.ui.Yaku
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Uygulamalar sekmesi: asistanın kontrol ettiği uygulamaları kurar, günceller, açar; ayarların yedeği. */
@Composable
fun UpdatesScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var statuses by remember { mutableStateOf<List<AppStatus>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var canInstall by remember { mutableStateOf(Updater.canInstall(ctx)) }

    fun refresh() {
        scope.launch {
            loading = true
            error = null
            canInstall = Updater.canInstall(ctx)
            try {
                statuses = Updater.check(ctx)
            } catch (e: Exception) {
                error = "Kontrol edilemedi: ${Updater.describe(e)}."
                statuses = Updater.local(ctx)
            }
            loading = false
        }
    }

    suspend fun runUpdate(st: AppStatus) {
        busyId = st.app.id
        progress = 0f
        val outcome = Updater.update(ctx, st) { progress = it }
        message = when (outcome) {
            is InstallOutcome.Success -> "${st.app.name} ${st.latest?.version} kuruldu."
            is InstallOutcome.WaitingForUser -> "${st.app.name}: onay ekranı bekleniyor."
            is InstallOutcome.Cancelled -> "${st.app.name}: kurulum iptal edildi."
            is InstallOutcome.Failed -> "${st.app.name} kurulamadı: ${outcome.message}"
        }
        busyId = null
    }

    LaunchedEffect(Unit) { refresh() }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Uygulamalar", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Yaku.Text)
        Text(
            "Asistanın kontrol ettiği uygulamalar. Kurulu olmayanları buradan indirip kurabilir, kurulu olanları güncelleyebilirsin. Her uygulama kendi GitHub deposundan (github.com/Yakuzet) indirilir.",
            fontSize = 13.sp, lineHeight = 18.sp, color = Yaku.Dim,
        )

        if (!canInstall) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Uygulama kurabilmem için \"Bilinmeyen uygulamaları yükle\" iznini vermelisin.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { ctx.startActivity(Updater.installPermissionIntent(ctx)) }) { Text("İzin ver") }
                        OutlinedButton(onClick = { refresh() }) { Text("Verdim") }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { refresh() }, enabled = !loading && busyId == null) { Text("Yenile") }
            val updatable = statuses.filter { it.hasUpdate }
            Button(
                onClick = {
                    scope.launch {
                        // Asistan en sona: kendi kurulumunda süreç yeniden başlar.
                        for (st in updatable.sortedBy { it.app.packageName == ctx.packageName }) runUpdate(st)
                        refresh()
                    }
                },
                enabled = canInstall && updatable.isNotEmpty() && busyId == null,
            ) { Text(if (updatable.isEmpty()) "Hepsi güncel" else "Hepsini güncelle (${updatable.size})") }
            if (loading) CircularProgressIndicator(Modifier.padding(start = 4.dp).size(24.dp))
        }

        error?.let { Text(it, color = Yaku.Amber, fontSize = 14.sp, lineHeight = 20.sp) }
        message?.let { Text(it, color = Yaku.Text, fontSize = 14.sp) }

        statuses.forEach { st ->
            AppCard(
                st = st,
                busy = busyId == st.app.id,
                progress = progress,
                enabled = canInstall && busyId == null,
                onInstall = { scope.launch { runUpdate(st); refresh() } },
            )
        }

        BackupPanel()
    }
}

@Composable
private fun BackupPanel() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by com.yaku.assist.backup.Backup.status.collectAsState()
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            working = true
            result = try { com.yaku.assist.backup.Backup.restore(ctx, uri) } catch (e: Exception) { "Geri yüklenemedi: ${e.message}" }
            working = false
        }
    }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Yaku.Panel).border(1.dp, Yaku.Line, shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Ayarların yedeği", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Yaku.Text)
        Text(
            "Asistanın ayarları, özel komutların, alarmların ve uygulamaların ayarları (lamba bağlantısı, küp, TV eşleşmesi) kendiliğinden " +
                "İndirilenler/YakuAssist/${com.yaku.assist.backup.Backup.FILE} dosyasına yedeklenir. Yeni telefona bu dosyayı kopyala, " +
                "uygulamaları buradan kur, sonra “Yedekten geri yükle”ye bas. Dosyada bağlantı anahtarları da var; kimseyle paylaşma.",
            fontSize = 13.sp, lineHeight = 18.sp, color = Yaku.Dim,
        )
        Text(status ?: "Henüz yedek yok.", fontSize = 13.sp, lineHeight = 18.sp, color = Yaku.Text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                scope.launch {
                    working = true
                    result = try { com.yaku.assist.backup.Backup.write(ctx); null } catch (e: Exception) { "Yedeklenemedi: ${e.message}" }
                    working = false
                }
            }, enabled = !working) { Text("Şimdi yedekle") }
            Button(onClick = { pick.launch(arrayOf("application/json", "application/octet-stream", "text/plain", "*/*")) }, enabled = !working) { Text("Yedekten geri yükle") }
            if (working) CircularProgressIndicator(Modifier.size(24.dp))
        }
        result?.let { Text(it, color = Yaku.Text, fontSize = 14.sp, lineHeight = 20.sp) }
    }
}

@Composable
private fun AppCard(st: AppStatus, busy: Boolean, progress: Float, enabled: Boolean, onInstall: () -> Unit) {
    val ctx = LocalContext.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(Yaku.Panel).border(1.dp, Yaku.Line, shape)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(
                    when { st.installed == null -> Yaku.Dim; st.hasUpdate -> Yaku.Amber; else -> Yaku.Mint },
                    androidx.compose.foundation.shape.CircleShape))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(st.app.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Yaku.Text)
                    if (st.app.about.isNotBlank()) Text(st.app.about, fontSize = 13.sp, lineHeight = 18.sp, color = Yaku.Text.copy(alpha = 0.8f))
                    val installed = st.installed?.let { "Kurulu: $it" + if (!st.hasUpdate && st.latest != null) " (güncel)" else "" } ?: "Kurulu değil"
                    val latest = st.latest?.version?.let { "Son sürüm: $it" } ?: "Yayınlanmış sürüm yok"
                    Text("$installed · $latest", fontSize = 13.sp, lineHeight = 18.sp, color = Yaku.Dim)
                    st.installer?.let { Text("Yükleyici: $it", fontSize = 13.sp, color = Yaku.Dim) }
                }
                Spacer(Modifier.width(8.dp))
                when {
                    st.hasUpdate -> Button(onClick = onInstall, enabled = enabled) { Text("Güncelle") }
                    st.canInstallFresh -> Button(onClick = onInstall, enabled = enabled) { Text("İndir ve kur") }
                    st.installed != null && st.app.packageName != ctx.packageName -> {
                        val launch = ctx.packageManager.getLaunchIntentForPackage(st.app.packageName)
                        if (launch != null) OutlinedButton(onClick = { ctx.startActivity(launch) }) { Text("Aç") }
                    }
                }
            }
            if (busy) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            if (st.installed != null && !st.installedBySelf && (st.hasUpdate || st.installer == "Obtainium")) {
                val note = if (st.installer == "Obtainium") {
                    "Bu uygulamayı Obtainium yönetiyor. Asistandan kurarsan Android bir kez onay ister, sonra yükleyici asistan olur. İkisinden birini kullan."
                } else {
                    "İlk güncellemede Android bir kez onay ister; sonrakiler onaysız kurulur."
                }
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
