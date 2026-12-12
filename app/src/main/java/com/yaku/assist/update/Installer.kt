package com.yaku.assist.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

sealed class InstallOutcome {
    /** [askedUser]: Android onay ekranı gösterdi mi (sessiz kurulum koşulları tutmadıysa). */
    data class Success(val askedUser: Boolean) : InstallOutcome()
    data class Failed(val message: String) : InstallOutcome()
    data object Cancelled : InstallOutcome()
    /** Onay ekranı açıldı ama süre içinde yanıt gelmedi; kurulum hâlâ sürebilir. */
    data object WaitingForUser : InstallOutcome()
}

/** PackageInstaller oturumlarının sonuçlarını bekleyen korutinlere iletir. */
internal object InstallResults {
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<InstallOutcome>>()
    private val askedUser = ConcurrentHashMap.newKeySet<Int>()

    fun register(sessionId: Int): CompletableDeferred<InstallOutcome> =
        CompletableDeferred<InstallOutcome>().also { waiting[sessionId] = it }

    fun userActionRequested(sessionId: Int) { askedUser += sessionId }

    fun wasUserAsked(sessionId: Int) = sessionId in askedUser

    fun finish(sessionId: Int, outcome: InstallOutcome) {
        askedUser -= sessionId
        waiting.remove(sessionId)?.complete(outcome)
    }
}

/** Manifestte exported="false" olarak tanımlanmalı (bkz. docs/updater-integration.md). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                InstallResults.userActionRequested(sessionId)
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                }
            }
            PackageInstaller.STATUS_SUCCESS ->
                InstallResults.finish(sessionId, InstallOutcome.Success(InstallResults.wasUserAsked(sessionId)))
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                InstallResults.finish(sessionId, InstallOutcome.Cancelled)
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "durum $status"
                InstallResults.finish(sessionId, InstallOutcome.Failed(explain(status, msg)))
            }
        }
    }

    private fun explain(status: Int, msg: String) = when (status) {
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "imza ya da sürüm çakışması ($msg)"
        PackageInstaller.STATUS_FAILURE_STORAGE -> "yer yetersiz"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "cihazla uyumsuz"
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "kurulum engellendi (Auto Blocker?)"
        else -> msg
    }
}

internal object Installer {
    private const val CONFIRM_TIMEOUT_MS = 5 * 60_000L

    suspend fun download(ctx: Context, app: TrackedApp, rel: Release, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles { f -> f.name.startsWith("${app.id}-") }?.forEach { it.delete() }
            val target = File(dir, rel.apkName)
            val part = File(dir, rel.apkName + ".part")
            val conn = URL(rel.apkUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "YakuAssist-updater")
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) throw IOException("İndirme yanıtı ${conn.responseCode}")
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: rel.size
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (!part.renameTo(target)) throw IOException("İndirilen dosya kaydedilemedi")
            target
        }

    /** APK'nın doğru paket olduğunu ve asistanla aynı anahtarla imzalandığını kontrol eder. Hata yoksa null. */
    fun verify(ctx: Context, apk: File, app: TrackedApp): String? {
        val pm = ctx.packageManager
        val info = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return "APK okunamadı"
        if (info.packageName != app.packageName) return "APK başka bir pakete ait (${info.packageName})"
        val mine = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val theirs = signers(info) ?: return null // Bazı sürümlerde arşivden okunamıyor; Android yine de kontrol eder.
        if (theirs != signers(mine)) return "APK farklı bir anahtarla imzalanmış"
        return null
    }

    private fun signers(info: PackageInfo): Set<String>? =
        info.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()

    suspend fun install(ctx: Context, app: TrackedApp, apk: File): InstallOutcome {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= 31) {
                // Asistan uygulamanın kayıtlı yükleyicisiyse onaysız kurulur; değilse Android onay ister.
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = withContext(Dispatchers.IO) { pi.createSession(params) }
        val result = InstallResults.register(sessionId)
        try {
            withContext(Dispatchers.IO) {
                pi.openSession(sessionId).use { session ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val intent = Intent(ctx, InstallResultReceiver::class.java).setPackage(ctx.packageName)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pending = PendingIntent.getBroadcast(ctx, sessionId, intent, flags)
                    session.commit(pending.intentSender)
                }
            }
        } catch (e: Exception) {
            InstallResults.finish(sessionId, InstallOutcome.Failed(e.message ?: "kurulum başlatılamadı"))
            runCatching { pi.abandonSession(sessionId) }
        }
        val outcome = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { result.await() } ?: InstallOutcome.WaitingForUser
        if (outcome !is InstallOutcome.WaitingForUser) apk.delete()
        return outcome
    }
}
