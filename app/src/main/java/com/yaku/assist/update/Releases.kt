package com.yaku.assist.update

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Güncelleyicinin takip ettiği uygulama. Sürümleri kendi GitHub deposunda ([repo]) yayınlanır, etiket "v<sürüm>". */
data class TrackedApp(val id: String, val name: String, val packageName: String, val repo: String, val about: String = "")

object UpdateApps {
    /** Sıra önemli: asistan kendini en son günceller (kurulumda işlem yeniden başlar). */
    val all = listOf(
        TrackedApp("lamba", "Lamba", "com.lamba.app", "Yakuzet/lamp-control", "Akıllı ampulü açar, kapatır; renk, mod ve geçişler."),
        TrackedApp("magicube", "magiCube", "com.magicube.app", "Yakuzet/magicube", "Masa küpü: saat, alarm ve ekran."),
        TrackedApp("stv", "sTV-remote", "io.github.stvremote.stv_remote", "Yakuzet/sTV-remote", "Samsung televizyon kumandası: aç, kapat, ses, uygulamalar."),
        TrackedApp("yakuassist", "YakuAssist", "com.yaku.assist", "Yakuzet/YakuAssist", "Bu asistan."),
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

    /** Her uygulama için kendi deposundaki en yeni (taslak/ön sürüm olmayan) sürümü döndürür. Bir depoya
     *  ulaşılamazsa o uygulama atlanır; hiçbirine ulaşılamazsa hata verilir. */
    fun fetchLatest(apps: List<TrackedApp>): Map<String, Release> {
        val out = mutableMapOf<String, Release>()
        var failure: IOException? = null
        for (app in apps) {
            try { latest(get("https://api.github.com/repos/${app.repo}/releases?per_page=30"))?.let { out[app.id] = it } }
            catch (e: IOException) { failure = e }
        }
        if (out.isEmpty() && failure != null) throw failure!!
        return out
    }

    private fun get(address: String): String {
        val conn = URL(address).openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "YakuAssist-updater")
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("GitHub yanıtı $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** Bir deponun sürüm listesinden APK'sı olan en yeni sürüm. Etiket "v1.2.3" ya da "ad-v1.2.3" olabilir. */
    fun latest(json: String): Release? {
        val arr = JSONArray(json)
        var best: Release? = null
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val version = Regex("(\\d+(\\.\\d+)*)$").find(r.optString("tag_name"))?.value ?: continue
            val asset = findApk(r.optJSONArray("assets")) ?: continue
            if (best == null || Versions.compare(version, best.version) > 0) {
                best = Release(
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

    private fun findApk(assets: JSONArray?): JSONObject? {
        if (assets == null) return null
        for (j in 0 until assets.length()) {
            val a = assets.getJSONObject(j)
            if (a.optString("name").endsWith(".apk")) return a
        }
        return null
    }
}
