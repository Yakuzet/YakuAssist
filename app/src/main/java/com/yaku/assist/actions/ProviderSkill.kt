package com.yaku.assist.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.yaku.assist.nlu.AppCaps
import com.yaku.assist.nlu.CapsJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Sözleşme v1 istemcisi: uygulamaları bulur ve `describe` / `execute` / `state` çağırır. */
object ProviderClient {
    const val ACTION = "com.yaku.assist.PROVIDER"
    private const val TAG = "YakuAssist"

    fun discover(ctx: Context): List<String> =
        ctx.packageManager.queryIntentContentProviders(Intent(ACTION), 0)
            .mapNotNull { it.providerInfo?.authority?.split(';')?.firstOrNull() }
            .filter { it != "${ctx.packageName}.yakuassist" }
            .distinct()

    /** Çağrı süre aşımına uğrarsa null. Uygulama çökerse asistan çökmesin diye "unstable" istemci kullanılır. */
    suspend fun call(ctx: Context, authority: String, method: String, extras: Bundle?, timeoutMs: Long): Bundle? =
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(timeoutMs) {
                runInterruptible {
                    val client = ctx.contentResolver.acquireUnstableContentProviderClient(Uri.parse("content://$authority"))
                        ?: return@runInterruptible null
                    try {
                        client.call(method, null, extras)
                    } catch (e: SecurityException) {
                        Log.w(TAG, "$authority izin vermedi: ${e.message}")
                        Bundle().apply { putBoolean("ok", false); putString("error", "İzin yok") }
                    } catch (e: Exception) {
                        Log.w(TAG, "$authority $method başarısız", e)
                        null
                    } finally {
                        client.close()
                    }
                }
            }
        }
}

class ProviderSkill(private val ctx: Context, override val source: String) : Skill {
    @Volatile private var caps: AppCaps? = null

    override suspend fun describe(): AppCaps {
        val b = ProviderClient.call(ctx, source, "describe", null, DESCRIBE_TIMEOUT_MS)
            ?: throw IllegalStateException("$source yanıt vermedi")
        if (b.containsKey("ok") && !b.getBoolean("ok")) throw IllegalStateException(b.getString("error") ?: "$source reddetti")
        val v = b.getInt("v", 1)
        require(v == 1) { "$source sözleşme v$v kullanıyor, asistan v1 bekliyor" }
        val json = b.getString("json") ?: throw IllegalStateException("$source boş yanıt verdi")
        android.util.Log.d("YakuAssist", "describe $source: ${json.length} karakter")
        // Sorun ararken bakmak için: Android/data/com.yaku.assist/files/caps/<uygulama>.json
        runCatching { java.io.File(ctx.getExternalFilesDir("caps"), "$source.json").writeText(json) }
        return CapsJson.parse(source, json).also { caps = it }
    }

    override suspend fun state(): String? =
        ProviderClient.call(ctx, source, "state", null, STATE_TIMEOUT_MS)?.takeIf { !it.containsKey("ok") || it.getBoolean("ok") }?.getString("json")

    override fun action(commandId: String): Action? {
        val c = caps?.commands?.firstOrNull { it.id == commandId } ?: return null
        return object : Action {
            override val name = c.id
            override val aliases = c.examples
            override suspend fun execute(params: Map<String, Any?>): ActionResult {
                val extras = Bundle().apply {
                    putString("command", c.id)
                    putString("params", CapsJson.paramsToJson(params))
                }
                val app = caps?.app ?: source
                val b = ProviderClient.call(ctx, source, "execute", extras, EXECUTE_TIMEOUT_MS)
                    ?: return ActionResult.fail("$app yanıt vermedi.")
                return ActionResult(b.getBoolean("ok", false), b.getString("speech"), b.getString("error"))
            }
        }
    }

    companion object {
        const val DESCRIBE_TIMEOUT_MS = 6_000L
        const val STATE_TIMEOUT_MS = 1_500L
        const val EXECUTE_TIMEOUT_MS = 27_000L
    }
}
