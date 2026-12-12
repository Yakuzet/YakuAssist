package com.yaku.assist.voice

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipInputStream

/** Vosk modelinin yeri: uygulamanın kendi klasöründe "model/". Model, ayarlardan bir .zip seçilerek kurulur
 *  (ör. vosk-model-small-tr-0.3.zip). Uygulamanın internet izni olmadığı için kendisi indiremez. */
object Models {
    fun dir(ctx: Context) = File(ctx.filesDir, "model")

    fun isInstalled(ctx: Context): Boolean = isModelDir(dir(ctx))

    private fun isModelDir(d: File) = File(d, "am/final.mdl").isFile || File(d, "final.mdl").isFile

    /** Zip'i açar, içindeki model klasörünü bulur ve "model/" olarak yerleştirir. */
    fun install(ctx: Context, zip: Uri) {
        val tmp = File(ctx.filesDir, "model_tmp").apply { deleteRecursively(); mkdirs() }
        val root = tmp.canonicalPath + File.separator
        ctx.contentResolver.openInputStream(zip).use { input ->
            requireNotNull(input) { "Dosya açılamadı." }
            ZipInputStream(input.buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val out = File(tmp, e.name)
                    // Zip içinden klasör dışına yazmayı engelle.
                    require(out.canonicalPath.startsWith(root)) { "Zip dosyası geçersiz." }
                    if (e.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { z.copyTo(it) }
                    }
                }
            }
        }
        val found = tmp.walkTopDown().maxDepth(3).firstOrNull { it.isDirectory && isModelDir(it) }
        require(found != null) { "Bu zip bir Vosk modeli değil." }
        val target = dir(ctx)
        target.deleteRecursively()
        require(found.renameTo(target)) { "Model yerleştirilemedi." }
        tmp.deleteRecursively()
    }
}
