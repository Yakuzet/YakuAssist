package com.yaku.assist.voice

import android.util.Log
import com.sun.jna.Native
import com.sun.jna.Pointer
import org.vosk.Model

/** Bir kelimenin modelin sözlüğünde olup olmadığı. Vosk'un Java sarmalayıcısı bunu açmıyor, ama yerel
 *  kütüphanede `vosk_model_find_word` var; JNA ile doğrudan bağlanıyoruz. Bağlanamazsa her kelime
 *  "var" sayılır (Vosk sözlükte olmayanları kendisi de yok sayar, sadece uyarı yazar). */
object VoskWords {
    private val available: Boolean = runCatching { Native.register(VoskWords::class.java, "vosk"); true }
        .onFailure { Log.w("YakuAssist", "vosk_model_find_word bağlanamadı", it) }
        .getOrDefault(false)

    @JvmStatic private external fun vosk_model_find_word(model: Pointer, word: String): Int

    fun has(model: Model, word: String): Boolean {
        if (!available) return true
        return runCatching { vosk_model_find_word(model.pointer, word) >= 0 }.getOrDefault(true)
    }
}
