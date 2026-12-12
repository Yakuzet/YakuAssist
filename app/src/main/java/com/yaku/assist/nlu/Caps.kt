package com.yaku.assist.nlu

import org.json.JSONArray
import org.json.JSONObject

/** Bir uygulamanın `describe` cevabı (sözleşme v1, bkz. docs/assist-contract-v1.md).
 *  source: sağlayıcının adresi (authority) ya da asistanın kendi eylemleri için "local". */
data class AppCaps(
    val source: String,
    val app: String,
    val targets: List<Target>,
    val commands: List<Command>,
)

data class Target(val id: String, val names: List<String>)

data class Command(
    val id: String,
    val target: String?,
    val verbs: List<String>,
    val params: List<Param> = emptyList(),
    val examples: List<String> = emptyList(),
    /** Asistanın kendi eylemleri için: fiil tek başına yeter ("kapat", "iptal"). */
    val standalone: Boolean = false,
    /** Dil modeli için komutun ne yaptığı (sözleşme 3a). */
    val description: String? = null,
)

data class Param(
    val name: String,
    val type: String,
    val required: Boolean,
    val min: Int? = null,
    val max: Int? = null,
    val values: List<EnumValue> = emptyList(),
    val description: String? = null,
    /** Birden fazla değer alır (JSON dizisi). */
    val list: Boolean = false,
    val default: Any? = null,
)

data class EnumValue(val id: String, val names: List<String>, val description: String? = null)

object CapsJson {
    /** Bilinmeyen alanlar yok sayılır (sözleşme kuralı: değişiklikler hep eklemeyle yapılır). */
    fun parse(source: String, text: String): AppCaps {
        val o = JSONObject(text)
        val targets = o.optJSONArray("targets").objects().map { t ->
            Target(t.getString("id"), t.optJSONArray("names").strings())
        }
        val commands = o.optJSONArray("commands").objects().map { c ->
            Command(
                id = c.getString("id"),
                target = c.optString("target").ifBlank { null },
                verbs = c.optJSONArray("verbs").strings(),
                params = c.optJSONArray("params").objects().map { p ->
                    Param(
                        name = p.getString("name"),
                        type = p.optString("type", "text"),
                        required = p.optBoolean("required", false),
                        min = if (p.has("min")) p.optInt("min") else null,
                        max = if (p.has("max")) p.optInt("max") else null,
                        values = p.optJSONArray("values").objects().map { v ->
                            EnumValue(v.get("id").toString(), v.optJSONArray("names").strings(), v.text("description"))
                        },
                        description = p.text("description"),
                        list = p.optBoolean("list", false),
                        default = if (p.has("default") && !p.isNull("default")) p.get("default") else null,
                    )
                },
                examples = c.optJSONArray("examples").strings(),
                description = c.text("description"),
            )
        }
        return AppCaps(source, o.optString("app", source), targets, commands)
    }

    private fun JSONObject.text(key: String): String? = optString(key).takeIf { has(key) && it.isNotBlank() }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).ifBlank { null } }

    fun paramsToJson(params: Map<String, Any?>): String {
        val o = JSONObject()
        for ((k, v) in params) {
            when (v) {
                null -> {}
                is List<*> -> o.put(k, JSONArray(v))
                else -> o.put(k, v)
            }
        }
        return o.toString()
    }
}
