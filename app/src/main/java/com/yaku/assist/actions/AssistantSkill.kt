package com.yaku.assist.actions

import com.yaku.assist.nlu.AppCaps
import com.yaku.assist.nlu.Command
import com.yaku.assist.nlu.Target
import java.time.LocalTime

/** Asistanın kendi eylemleri: iptal ve saat. Telefon alarmı bir sonraki adımda buraya eklenecek. */
class AssistantSkill(private val ctx: android.content.Context) : Skill {
    override val source = "local"

    private val caps = AppCaps(
        source = source,
        app = "YakuAssist",
        targets = listOf(Target("assistant", listOf("asistan", "sen"))),
        commands = listOf(
            Command(
                id = "assistant.cancel", target = "assistant",
                verbs = listOf("kapat", "iptal", "vazgeç", "boşver", "sus", "dur"),
                examples = listOf("kapat", "iptal", "vazgeç"), standalone = true,
            ),
            Command(
                id = "assistant.time", target = null,
                verbs = listOf("kaç", "söyle"),
                examples = listOf("saat kaç"),
            ),
            Command(
                id = "assistant.date", target = null,
                verbs = listOf("ne", "kaç", "kaçı", "söyle"),
                examples = listOf("bugün günlerden ne", "tarih ne", "bugün ayın kaçı"),
                description = "Bugünün tarihini ve gününü söyler.",
            ),
            Command(
                id = "assistant.update", target = null,
                verbs = listOf("güncelle", "güncelleştir", "yenile"),
                examples = listOf("uygulamaları güncelle", "güncellemeleri kontrol et"),
                description = "Asistanın ve kontrol ettiği uygulamaların yeni sürümlerini GitHub'dan indirip kurar.",
            ),
        ),
    )

    private val actions: Map<String, Action> = listOf(
        simple("assistant.cancel", caps.commands[0].examples) { ActionResult.ok("Tamam") },
        simple("assistant.time", caps.commands[1].examples) {
            val t = LocalTime.now()
            ActionResult.ok("Saat %d %s".format(t.hour, if (t.minute == 0) "" else t.minute.toString()).trim())
        },
        simple("assistant.date", caps.commands[2].examples) {
            val d = java.time.LocalDate.now()
            ActionResult.ok("Bugün " + d.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM EEEE", java.util.Locale.forLanguageTag("tr-TR"))) + ".")
        },
        simple("assistant.update", caps.commands[3].examples) {
            ActionResult.ok(com.yaku.assist.update.checkAndInstallAll(ctx))
        },
    ).associateBy { it.name }

    override suspend fun describe() = caps
    override fun action(commandId: String) = actions[commandId]

    private fun simple(id: String, aliases: List<String>, run: suspend (Map<String, Any?>) -> ActionResult) =
        object : Action {
            override val name = id
            override val aliases = aliases
            override suspend fun execute(params: Map<String, Any?>) = run(params)
        }
}
