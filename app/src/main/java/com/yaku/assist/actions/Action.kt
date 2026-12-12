package com.yaku.assist.actions

import com.yaku.assist.nlu.AppCaps

/** Asistanın çalıştırabildiği tek bir iş. name = komut kimliği ("lamp.on"),
 *  aliases = söyleniş örnekleri (yardım ve test ekranı için). */
interface Action {
    val name: String
    val aliases: List<String>
    suspend fun execute(params: Map<String, Any?>): ActionResult
}

data class ActionResult(val ok: Boolean, val speech: String? = null, val error: String? = null) {
    companion object {
        fun ok(speech: String? = null) = ActionResult(true, speech)
        fun fail(error: String) = ActionResult(false, error = error)
    }
}

/** Bir grup eylem ve bunların nasıl söylendiği. Yeni bir yerel yetenek eklemek için bu arayüzü uygulayan
 *  tek bir dosya yazıp [Skills.local] listesine eklemek yeter. Uygulamalardaki yetenekler ise
 *  [ProviderSkill] ile kendiliğinden gelir, asistanda hiçbir şey değiştirmek gerekmez. */
interface Skill {
    val source: String
    suspend fun describe(): AppCaps
    fun action(commandId: String): Action?
    /** Cihazın şu anki durumu, JSON (ör. lamba açık mı, parlaklık). Model "biraz kıs" gibi göreli istekleri bununla hesaplar. */
    suspend fun state(): String? = null
}
