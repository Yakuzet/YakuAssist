package com.yaku.assist.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.UnknownHostException

data class AppStatus(
    val app: TrackedApp,
    /** Telefonda kurulu versionName; kurulu değilse null. */
    val installed: String?,
    /** GitHub'daki en yeni sürüm; hiç yayın yoksa null. */
    val latest: Release?,
    /** Uygulamayı kuran uygulamanın okunur adı (ör. "Obtainium", "My Files"). */
    val installer: String?,
    val installedBySelf: Boolean,
) {
    val hasUpdate: Boolean
        get() = installed != null && latest != null && Versions.compare(latest.version, installed) > 0
    val canInstallFresh: Boolean
        get() = installed == null && latest != null
}

object Updater {
    /** Asistanın kendi güncellemesi gibi, çağıranın ömrünü aşması gereken işler için. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** "Bilinmeyen uygulamaları yükle" izni verilmiş mi? */
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    suspend fun check(ctx: Context): List<AppStatus> = withContext(Dispatchers.IO) {
        statuses(ctx, Releases.fetchLatest(UpdateApps.all))
    }

    /** İnternete çıkmadan: yalnızca telefondaki durum (GitHub'a ulaşılamadığında da liste görünsün diye). */
    fun local(ctx: Context): List<AppStatus> = statuses(ctx, emptyMap())

    private fun statuses(ctx: Context, releases: Map<String, Release>): List<AppStatus> =
        UpdateApps.all.map { app ->
            val installerPkg = installerOf(ctx, app.packageName)
            AppStatus(
                app = app,
                installed = installedVersion(ctx, app.packageName),
                latest = releases[app.id],
                installer = installerPkg?.let(::installerLabel),
                installedBySelf = installerPkg == ctx.packageName,
            )
        }

    /** İndirir, doğrular, kurar. Asistanın kendisi için başarı dönmez: süreç yeniden başlar. */
    suspend fun update(ctx: Context, status: AppStatus, onProgress: (Float) -> Unit = {}): InstallOutcome {
        val rel = status.latest ?: return InstallOutcome.Failed("yayınlanmış sürüm yok")
        if (!canInstall(ctx)) return InstallOutcome.Failed("kurulum izni verilmemiş")
        val apk = try {
            Installer.download(ctx.applicationContext, status.app, rel, onProgress)
        } catch (e: Exception) {
            return InstallOutcome.Failed(describe(e))
        }
        Installer.verify(ctx, apk, status.app)?.let { apk.delete(); return InstallOutcome.Failed(it) }
        return Installer.install(ctx.applicationContext, status.app, apk)
    }

    /**
     * Sesli komut için: kurulu uygulamaların güncellemelerini kurar ve sonucu kısa bir Türkçe cümleyle döndürür.
     * Yeni uygulama kurmaz. Asistanın kendi güncellemesi en sona, cümle söylendikten sonraya bırakılır.
     */
    suspend fun checkAndInstallAll(ctx: Context): String {
        val app = ctx.applicationContext
        val statuses = try {
            check(app)
        } catch (e: Exception) {
            return "Güncellemeleri kontrol edemedim: ${describe(e)}."
        }
        val pending = statuses.filter { it.hasUpdate }
        if (pending.isEmpty()) return "Tüm uygulamalar güncel."
        if (!canInstall(app)) {
            return "${names(pending.map { it.app.name })} için güncelleme var, ama önce ayarlardan kurulum izni vermelisin."
        }

        val (self, others) = pending.partition { it.app.packageName == app.packageName }
        val ok = mutableListOf<String>()
        val failed = mutableListOf<String>()
        val waiting = mutableListOf<String>()
        for (st in others) {
            val label = "${st.app.name} ${st.latest!!.version}"
            when (val r = update(app, st)) {
                is InstallOutcome.Success -> ok += label
                is InstallOutcome.WaitingForUser -> waiting += st.app.name
                is InstallOutcome.Cancelled -> failed += st.app.name
                is InstallOutcome.Failed -> failed += "${st.app.name} (${r.message})"
            }
        }

        val parts = mutableListOf<String>()
        if (ok.isNotEmpty()) parts += "${names(ok)} kuruldu"
        if (waiting.isNotEmpty()) parts += "${names(waiting)} onayını bekliyor"
        if (failed.isNotEmpty()) parts += "${names(failed)} kurulamadı"
        self.firstOrNull()?.let { st ->
            parts += "asistan ${st.latest!!.version} sürümüne güncelleniyor, birazdan yeniden başlayacağım"
            scope.launch {
                delay(SELF_UPDATE_DELAY_MS) // cümle seslendirilsin diye
                update(app, st)
            }
        }
        return parts.joinToString("; ").replaceFirstChar { it.uppercase() } + "."
    }

    fun describe(e: Throwable): String = when (e) {
        is SecurityException -> "uygulamanın internet izni yok"
        is UnknownHostException -> "internete bağlanılamadı"
        is IOException -> if (e.message?.endsWith("404") == true)
            "GitHub'da ${UpdateApps.REPO} deposu bulunamadı ya da henüz hiç sürüm yayınlanmadı. Sürümler bilgisayardan yayınlanınca burada görünür"
            else e.message ?: "bağlantı hatası"
        else -> e.message ?: e.javaClass.simpleName
    }

    private const val SELF_UPDATE_DELAY_MS = 6_000L

    private fun names(list: List<String>): String = when (list.size) {
        0 -> ""
        1 -> list[0]
        else -> list.dropLast(1).joinToString(", ") + " ve " + list.last()
    }

    private fun installedVersion(ctx: Context, pkg: String): String? = try {
        ctx.packageManager.getPackageInfo(pkg, 0).versionName ?: "?"
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun installerOf(ctx: Context, pkg: String): String? = try {
        if (Build.VERSION.SDK_INT >= 30) {
            ctx.packageManager.getInstallSourceInfo(pkg).installingPackageName
        } else {
            @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(pkg)
        }
    } catch (_: Exception) {
        null
    }

    private fun installerLabel(pkg: String): String = when {
        pkg == "com.yaku.assist" -> "YakuAssist"
        pkg.startsWith("dev.imranr.obtainium") -> "Obtainium"
        pkg == "com.sec.android.app.myfiles" -> "My Files"
        pkg == "com.android.chrome" || pkg == "com.sec.android.app.sbrowser" -> "tarayıcı"
        pkg.contains("packageinstaller") -> "paket yükleyici"
        pkg == "com.android.shell" -> "adb"
        else -> pkg
    }
}

/** Sesli komut girişi ("uygulamaları güncelle"). Dönen cümle seslendirilebilir. */
suspend fun checkAndInstallAll(ctx: Context): String = Updater.checkAndInstallAll(ctx)
