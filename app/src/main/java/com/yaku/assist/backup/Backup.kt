package com.yaku.assist.backup

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.yaku.assist.actions.ProviderClient
import com.yaku.assist.alarm.Alarms
import com.yaku.assist.update.UpdateApps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Ayarların yedeği: asistanın kendi ayarları, özel komutları, alarmları ve bağlı uygulamaların ayarları
 * (lamba bağlantısı, küp adresi, TV eşleşmesi) tek bir dosyada. Dosya telefonda kalır:
 * İndirilenler/YakuAssist/YakuAssist-yedek.json. İnternete hiçbir şey gönderilmez.
 * Yeni telefonda bu dosya kopyalanıp Uygulamalar sekmesinden "Yedekten geri yükle" ile açılır.
 */
object Backup {
    const val FILE = "YakuAssist-yedek.json"
    private const val TAG = "YakuAssist"
    private const val VERSION = 1
    /** Asistanın yedeklenen kendi ayar dosyaları. */
    private val OWN = listOf("prefs", "alarms")
    private const val MIN_GAP_MS = 10 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var pending: Job? = null
    @Volatile private var lastAt = 0L
    private var watchers: List<SharedPreferences.OnSharedPreferenceChangeListener> = emptyList()

    /** Ekranda gösterilen son durum ("Son yedek: …"). */
    val status = MutableStateFlow<String?>(null)

    /** Asistanın ayarları değişince birkaç saniye sonra yedekle. Uygulama açılışında bir kez çağrılır. */
    fun watch(ctx: Context) {
        val app = ctx.applicationContext
        status.value = state(app).getString("status", null)
        watchers = OWN.map { name ->
            SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> schedule(app) }.also {
                app.getSharedPreferences(name, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(it)
            }
        }
    }

    fun schedule(ctx: Context, delayMs: Long = 5_000) {
        val app = ctx.applicationContext
        pending?.cancel()
        pending = scope.launch {
            delay(delayMs)
            runCatching { write(app) }.onFailure { Log.w(TAG, "yedek yazılamadı", it); status.value = "Yedek yazılamadı: ${it.message}" }
        }
    }

    /** Uygulamaların ayarları kendi ekranlarında değişir; ara ara (en çok 10 dakikada bir) yedeklenir. */
    fun maybe(ctx: Context) {
        if (System.currentTimeMillis() - lastAt > MIN_GAP_MS && pending?.isActive != true) schedule(ctx, 2_000)
    }

    private fun state(ctx: Context) = ctx.getSharedPreferences("backup_state", Context.MODE_PRIVATE)

    /** Bütün ayarları toplar. Şu an cevap vermeyen uygulamanın bir önceki yedekteki ayarı korunur. */
    suspend fun collect(ctx: Context): JSONObject {
        val own = JSONObject()
        for (name in OWN) own.put(name, PrefsJson.export(ctx.getSharedPreferences(name, Context.MODE_PRIVATE)))
        val apps = JSONObject()
        val previous = runCatching { JSONObject(File(ctx.filesDir, "last_backup.json").readText()).optJSONObject("apps") }.getOrNull()
        for (authority in ProviderClient.discover(ctx)) {
            val pkg = authority.removeSuffix(".yakuassist")
            val b = ProviderClient.call(ctx, authority, "backup", null, 6_000)
            val json = b?.takeIf { it.getBoolean("ok", false) }?.getString("json")
            when {
                json != null -> apps.put(pkg, JSONObject(json))
                previous?.has(pkg) == true -> apps.put(pkg, previous.get(pkg))
                else -> Log.w(TAG, "$pkg yedek vermedi: ${b?.getString("error")}")
            }
        }
        return JSONObject()
            .put("v", VERSION)
            .put("time", LocalDateTime.now().toString())
            .put("yakuassist", own)
            .put("apps", apps)
    }

    suspend fun write(ctx: Context) = withContext(Dispatchers.IO) {
        val data = collect(ctx)
        val text = data.toString(1)
        File(ctx.filesDir, "last_backup.json").writeText(text)
        val where = save(ctx, text)
        lastAt = System.currentTimeMillis()
        val names = names(data.getJSONObject("apps"))
        val msg = "Son yedek: ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("d.MM HH:mm"))} · asistan" +
            (if (names.isEmpty()) "" else ", " + names.joinToString(", ")) + " · $where"
        state(ctx).edit().putString("status", msg).apply()
        status.value = msg
        Log.d(TAG, msg)
    }

    private fun names(apps: JSONObject) = apps.keys().asSequence().map { pkg ->
        UpdateApps.all.firstOrNull { it.packageName == pkg }?.name ?: pkg
    }.toList()

    /** İndirilenler/YakuAssist içine yazar (Android 10+: izin gerekmez). Döner: kullanıcıya gösterilecek yer. */
    private fun save(ctx: Context, text: String): String {
        if (Build.VERSION.SDK_INT < 29) {
            val f = File(ctx.getExternalFilesDir(null), FILE)
            f.writeText(text)
            return f.absolutePath
        }
        val r = ctx.contentResolver
        val st = state(ctx)
        // Daha önce yazdığımız dosyayı güncelle; silinmişse yenisini oluştur.
        val known = st.getString("uri", null)?.let(Uri::parse)
        val ok = known != null && runCatching {
            r.openOutputStream(known, "wt")!!.use { it.write(text.toByteArray()) }
        }.isSuccess
        if (!ok) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, FILE)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/YakuAssist")
            }
            val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("dosya oluşturulamadı")
            r.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            st.edit().putString("uri", uri.toString()).apply()
        }
        return "İndirilenler/YakuAssist"
    }

    /** Seçilen yedek dosyasını geri yükler. Döner: kullanıcıya okunacak özet. */
    suspend fun restore(ctx: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("dosya açılamadı")
        val data = runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.has("yakuassist") }
            ?: error("bu bir YakuAssist yedeği değil")
        val done = mutableListOf("asistan")
        val missing = mutableListOf<String>()
        val failed = mutableListOf<String>()
        val apps = data.optJSONObject("apps") ?: JSONObject()
        val installed = ProviderClient.discover(ctx).associateBy { it.removeSuffix(".yakuassist") }
        for (pkg in apps.keys()) {
            val name = UpdateApps.all.firstOrNull { it.packageName == pkg }?.name ?: pkg
            val authority = installed[pkg]
            if (authority == null) { missing += name; continue }
            val b = ProviderClient.call(ctx, authority, "restore", Bundle().apply { putString("json", apps.get(pkg).toString()) }, 10_000)
            if (b?.getBoolean("ok", false) == true) done += name
            else failed += "$name (${b?.getString("error") ?: "cevap vermedi"})"
        }
        // Asistanın kendi ayarları en sona: değişince yeni yedek de yazılır.
        val own = data.getJSONObject("yakuassist")
        for (name in OWN) own.optJSONObject(name)?.let { PrefsJson.import(ctx.getSharedPreferences(name, Context.MODE_PRIVATE), it) }
        Alarms(ctx).rescheduleAll()
        Alarms.changes.value++
        buildString {
            append("Geri yüklendi: ${done.joinToString(", ")}.")
            if (missing.isNotEmpty()) append(" Kurulu olmadığı için atlandı: ${missing.joinToString(", ")}; kurduktan sonra yeniden geri yükle.")
            if (failed.isNotEmpty()) append(" Olmadı: ${failed.joinToString(", ")}.")
        }
    }
}
