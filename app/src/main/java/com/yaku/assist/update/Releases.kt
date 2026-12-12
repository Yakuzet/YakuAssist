package com.yaku.assist.update

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Güncelleyicinin takip ettiği uygulama. [id], release.ps1'deki kısa addır (etiket: "<id>-v<sürüm>"). */
data class TrackedApp(val id: String, val name: String, val packageName: String, val about: String = "")

object UpdateApps {
    /** APK'ların yayınlandığı herkese açık depo (D:\Documents\dev\apk-releases\release.ps1). */
    const val REPO = "Yakuzet/apk-releases"

    /** Sıra önemli: asistan kendini en son günceller (kurulumda işlem yeniden başlar). */
    val all = listOf(
        TrackedApp("lamba", "Lamba", "com.lamba.app", "Akıllı ampulü açar, kapatır; renk, mod ve geçişler."),
        TrackedApp("magicube", "magiCube", "com.magicube.app", "Masa küpü: saat, alarm ve ekran."),
        TrackedApp("stv", "sTV-remote", "io.github.stvremote.stv_remote", "Samsung televizyon kumandası: aç, kapat, ses, uygulamalar."),
        TrackedApp("yakuassist", "YakuAssist", "com.yaku.assist", "Bu asistan."),
    )
}

data class Release(
    val version: String,
    val apkUrl: String,
    val apkName: String,
    val size: Long,
    val notes: String,
)

internal object Versions {
    /** "1.4" < "1.4.1" < "1.10.0". Sayı olmayan kısımlar ayraç sayılır. */
    fun compare(a: String, b: String): Int {
        val pa = a.split(Regex("\\D+")).filter { it.isNotEmpty() }.map { it.toLongOrNull() ?: 0L }
        val pb = b.split(Regex("\\D+")).filter { it.isNotEmpty() }.map { it.toLongOrNull() ?: 0L }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val c = (pa.getOrElse(i) { 0L }).compareTo(pb.getOrElse(i) { 0L })
            if (c != 0) return c
        }
        return 0
    }
}

internal object Releases {
    private const val TIMEOUT_MS = 15_000

    /** Her uygulama için GitHub'daki en yeni (taslak/ön sürüm olmayan) sürümü döndürür. */
    fun fetchLatest(apps: List<TrackedApp>): Map<String, Release> {
        val url = URL("https://api.github.com/repos/${UpdateApps.REPO}/releases?per_page=100")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "YakuAssist-updater")
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("GitHub yanıtı $code")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return parse(body, apps)
        } finally {
            conn.disconnect()
        }
    }

    fun parse(json: String, apps: List<TrackedApp>): Map<String, Release> {
        val arr = JSONArray(json)
        val best = mutableMapOf<String, Release>()
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val tag = r.optString("tag_name")
            val app = apps.firstOrNull { tag.startsWith("${it.id}-v") } ?: continue
            val version = tag.removePrefix("${app.id}-v")
            val asset = findApk(r.optJSONArray("assets"), app.id) ?: continue
            val current = best[app.id]
            if (current == null || Versions.compare(version, current.version) > 0) {
                best[app.id] = Release(
                    version = version,
                    apkUrl = asset.getString("browser_download_url"),
                    apkName = asset.getString("name"),
                    size = asset.optLong("size"),
                    notes = r.optString("body"),
                )
            }
        }
        return best
    }

    private fun findApk(assets: JSONArray?, id: String): JSONObject? {
        if (assets == null) return null
        for (j in 0 until assets.length()) {
            val a = assets.getJSONObject(j)
            val n = a.optString("name")
            if (n.startsWith("$id-") && n.endsWith(".apk")) return a
        }
        return null
    }
}
