package com.yaku.assist

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.yaku.assist.actions.ActionResult
import com.yaku.assist.actions.AssistantSkill
import com.yaku.assist.actions.AlarmSkill
import com.yaku.assist.brain.Brain
import com.yaku.assist.brain.Step
import com.yaku.assist.actions.ProviderClient
import com.yaku.assist.actions.ProviderSkill
import com.yaku.assist.actions.Skill
import com.yaku.assist.brain.Tools
import com.yaku.assist.nlu.AppCaps
import com.yaku.assist.nlu.Lexicon
import com.yaku.assist.nlu.ParseResult
import com.yaku.assist.nlu.Parser
import com.yaku.assist.nlu.Shortcuts
import com.yaku.assist.nlu.Tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class SkillStatus(val source: String, val app: String, val commands: Int, val error: String?)

data class Reply(
    /** Sesli okunacak cevap; null ise sessiz kalınır (ör. yanlış uyanma, hiçbir şey söylenmedi). */
    val speech: String?,
    val understood: Boolean,
    val ok: Boolean,
    val parse: ParseResult?,
    /** Asistan soru sordu; cevap uyandırma kelimesi olmadan dinlenir. */
    val followUp: Boolean = false,
    /** Cümleyi kim çözdü: "kural" ya da "model". */
    val via: String = "kural",
    /** Kullanıcı konuşmayı bitirdi ("kapan", "işin bitti"): dinleme kapanır, uyandırma kelimesi beklenir. */
    val end: Boolean = false,
)

/** Uygulamaları bulur, komutu ayrıştırır, eylemleri sırayla çalıştırır. */
class Assistant(private val ctx: Context) {
    private val tag = "YakuAssist"
    private val lock = Mutex()
    private val local: List<Skill> = listOf(AlarmSkill(ctx), AssistantSkill(ctx))
    val brain = Brain(ctx)
    @Volatile private var skills: Map<String, Skill> = local.associateBy { it.source }
    @Volatile private var parser: Parser? = null
    @Volatile private var lastRefresh = 0L
    @Volatile var caps: List<AppCaps> = emptyList(); private set

    private val _status = MutableStateFlow<List<SkillStatus>>(emptyList())
    val status: StateFlow<List<SkillStatus>> = _status.asStateFlow()

    // Bir önceki konuşmanın hedefi ("televizyonu aç" … "sesi kıs").
    private var lastTarget: String? = null
    private var lastTargetAt = 0L
    @Volatile private var progress: (suspend (String) -> Unit)? = null

    val lexicon: Lexicon by lazy { loadLexicon() }

    private fun loadLexicon(): Lexicon {
        val base = ctx.assets.open("lexicon.json").bufferedReader().use { Lexicon.parse(it.readText()) }
        val override = File(ctx.getExternalFilesDir(null), "lexicon.json")
        return if (override.isFile) {
            runCatching { base.merge(Lexicon.parse(override.readText())) }
                .onFailure { Log.w(tag, "lexicon.json okunamadı", it) }
                .getOrDefault(base)
        } else base
    }

    /** Bütün uygulamalara `describe` sorar. Cevap vermeyen uygulama listede hata ile görünür. */
    suspend fun refresh() = lock.withLock {
        val found = ProviderClient.discover(ctx).map { ProviderSkill(ctx, it) }
        val all = found + local
        val results = coroutineScope {
            all.map { s -> async { s to runCatching { s.describe() } } }.map { it.await() }
        }
        val ok = results.mapNotNull { (_, r) -> r.getOrNull() }
        // Uygulamalar önce: aynı puanda cihaz komutu asistanın kendi komutunu geçer.
        caps = ok
        skills = all.associateBy { it.source }
        parser = Parser(ok, lexicon)
        lastRefresh = SystemClock.elapsedRealtime()
        // Uygulamaların ayarları kendi ekranlarında değişir: ara ara yedeğe alınır.
        com.yaku.assist.backup.Backup.maybe(ctx)
        _status.value = results.map { (s, r) ->
            val c = r.getOrNull()
            SkillStatus(s.source, c?.app ?: s.source, c?.commands?.size ?: 0, r.exceptionOrNull()?.message)
        }
    }

    suspend fun refreshIfStale(maxAgeMs: Long = 60_000) {
        if (parser == null || SystemClock.elapsedRealtime() - lastRefresh > maxAgeMs) refresh()
    }

    fun parse(text: String, wakeWords: List<String>): ParseResult? {
        val p = parser ?: return null
        val ctxTarget = lastTarget.takeIf { SystemClock.elapsedRealtime() - lastTargetAt < CONTEXT_MS }
        return p.parse(text, wakeWords.map { Tr.fold(it) }, ctxTarget)
    }

    /** [progress]: bir iş uzun sürerse ara cümle ("Tamam, şimdi yapıyorum") söyletmek için. */
    suspend fun handle(raw: String, wakeWords: List<String>, progress: (suspend (String) -> Unit)? = null): Reply {
        this.progress = progress
        if (parser == null) refresh()
        // Kullanıcının kendi komutları: tetik cümlesi karşılığıyla değiştirilir, sonra her şey her zamanki gibi.
        val text = Shortcuts.apply(raw, Prefs(ctx).shortcuts)?.also { Log.d(tag, "kısayol: \"$raw\" → \"$it\"") } ?: raw
        val parsed = parse(text, wakeWords) ?: return Reply("Henüz hazır değilim.", false, false, null)
        val spoken = stripWake(text, wakeWords)

        // "Kapan", "işin bitti", "gidebilirsin": tamam deyip dinlemeyi bırak (bekleyen soru da düşer).
        if (com.yaku.assist.nlu.Dismiss.matches(spoken)) {
            brain.dropPending()
            return Reply("Tamam.", true, true, parsed, end = true)
        }

        // Asistan az önce soru sorduysa bu cümle onun cevabıdır.
        if (brain.hasPendingQuestion()) {
            if (parsed.heard.isBlank()) { brain.dropPending(); return Reply(null, false, false, parsed) }
            if (parsed.intents.singleOrNull()?.command?.id == "assistant.cancel") {
                brain.dropPending(); return Reply("Tamam.", true, true, parsed)
            }
            val steps = try { brain.answer(spoken) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { modelFailed(e) }
            return runSteps(steps, parsed)
        }

        // Uyandırma kelimesinden sonra bir şey söylenmediyse sessiz kal.
        if (parsed.heard.isBlank()) return Reply(null, false, false, parsed)

        val alarm = parsed.intents.any { it.command.id.endsWith(".alarm.add") }
        val ruleSure = parsed.intents.isNotEmpty() && parsed.leftovers.isEmpty()
        if (ruleSure || !brain.isInstalled()) {
            if (parsed.intents.isEmpty()) return Reply("Anlayamadım.", false, false, parsed)
            val list = fixAlarms(parsed.intents.map { Triple(it.source, it.command, it.params) }, spoken)
            return runIntents(if (alarm) fanOutAlarm(list, parsed) else list, parsed)
        }
        val steps = try {
            brain.plan(spoken, caps, lastTargetName(), lastTarget?.takeIf { SystemClock.elapsedRealtime() - lastTargetAt < CONTEXT_MS }?.substringBefore("|")) { chosen ->
                chosen.mapNotNull { a -> skills[a.source]?.let { sk -> runCatching { sk.state() }.getOrNull()?.let { a.app to it } } }.toMap()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(tag, "dil modeli çalışmadı", e)
            // Model çalışmazsa kurallı ayrıştırıcının bulduğuyla devam et.
            if (parsed.intents.isNotEmpty()) return runIntents(parsed.intents.map { Triple(it.source, it.command, it.params) }, parsed)
            return Reply(if (e is Brain.Stuck) STUCK_SPEECH else "Dil modeli çalışmadı.", false, false, parsed)
        }
        return runSteps(fanOutSteps(steps, spoken), parsed)
    }

    /** Model bir alarm kurduysa kural yine geçerli: asistan ve küp birlikte (kullanıcı "sadece" demediyse). */
    private fun fanOutSteps(raw: List<Step>, spoken: String): List<Step> {
        val steps = raw.flatMap { st ->
            if (st !is Step.Run) listOf(st)
            else fixAlarms(listOf(Triple(st.source, st.command, st.params)), spoken).map { (s, c, p) -> Step.Run(s, c, p) }
        }
        val first = steps.filterIsInstance<Step.Run>().firstOrNull { it.command.id.endsWith(".alarm.add") } ?: return steps
        if (Tr.fold(spoken).split(Regex("\\s+")).contains("sadece")) return steps
        val out = steps.toMutableList()
        for (want in ALARM_TARGETS) {
            if (out.any { it is Step.Run && it.command.id == want }) continue
            val app = caps.firstOrNull { c -> c.commands.any { it.id == want } } ?: continue
            val cmd = app.commands.first { it.id == want }
            out.add(out.indexOf(first) + 1, Step.Run(app.source, cmd, first.params.filterKeys { k -> cmd.params.any { it.name == k } }))
        }
        return out
    }

    private fun modelFailed(e: Throwable): List<Step> {
        Log.e(tag, "dil modeli çalışmadı", e)
        return listOf(Step.Say(if (e is Brain.Stuck) STUCK_SPEECH else "Dil modeli çalışmadı."))
    }

    /** Kurallarla anlaşılan alarm: hem asistana hem küpe kurulur; lamba yalnızca söylendiyse (kurallı ayrıştırıcı zaten
     *  hedefi duymuşsa) eklenir. "sadece" denirse yalnızca söylenen cihaz. */
    private fun fanOutAlarm(list: List<Triple<String, com.yaku.assist.nlu.Command, Map<String, Any?>>>, parsed: ParseResult): List<Triple<String, com.yaku.assist.nlu.Command, Map<String, Any?>>> {
        val out = list.toMutableList()
        if ("sadece" in parsed.heard.split(" ")) return out
        val first = out.firstOrNull { it.second.id.endsWith(".alarm.add") } ?: return out
        for (want in ALARM_TARGETS) {
            if (out.any { it.second.id == want }) continue
            val app = caps.firstOrNull { c -> c.commands.any { it.id == want } } ?: continue
            val cmd = app.commands.first { it.id == want }
            out += Triple(app.source, cmd, first.third.filterKeys { k -> cmd.params.any { it.name == k } })
        }
        return out
    }

    /**
     * Alarm komutu, adı söylenmeyen bir cihaza gittiyse (ör. "yedide alarm kur" → lamba) asistanın kendi
     * alarm komutuna çevrilir. Asistan ve küp alarmın varsayılan yerleridir; diğerleri yalnızca adı geçerse.
     */
    private fun fixAlarms(list: List<Triple<String, com.yaku.assist.nlu.Command, Map<String, Any?>>>, spoken: String): List<Triple<String, com.yaku.assist.nlu.Command, Map<String, Any?>>> {
        val defaults = ALARM_TARGETS.mapNotNull { id -> caps.firstOrNull { c -> c.commands.any { it.id == id } }?.source }.toSet()
        val mine = caps.firstOrNull { it.source == "alarm" }
        return list.mapNotNull { t ->
            val (source, cmd, params) = t
            val app = caps.firstOrNull { it.source == source }
            if (!cmd.id.contains(".alarm.") || source in defaults || app == null || Tools.mentions(app, spoken)) return@mapNotNull t
            val swap = mine?.commands?.firstOrNull { it.id == "assistant.alarm." + cmd.id.substringAfterLast('.') } ?: return@mapNotNull null
            Log.d(tag, "alarm ${cmd.id} → ${swap.id} (cihaz adı söylenmedi)")
            Triple(mine.source, swap, params.filterKeys { k -> swap.params.any { it.name == k } })
        }.distinctBy { it.first to it.second.id }
    }

    private suspend fun runIntents(list: List<Triple<String, com.yaku.assist.nlu.Command, Map<String, Any?>>>, parsed: ParseResult) =
        runSteps(list.map { (src, cmd, params) -> Step.Run(src, cmd, params) }, parsed, via = "kural")

    private suspend fun runSteps(steps: List<Step>, parsed: ParseResult, via: String = "model"): Reply {
        val speeches = mutableListOf<String>()
        var allOk = true
        var ran = 0
        var followUp = false
        var announced = false
        for (step in steps) {
            when (step) {
                is Step.Run -> {
                    if (step.command.id == "assistant.cancel") { speeches.clear(); speeches += "Tamam"; break }
                    ran++
                    val action = skills[step.source]?.action(step.command.id)
                    val r = if (action == null) ActionResult.fail("Bu komutu çalıştıramadım.")
                        else try {
                            coroutineScope {
                                // İş uzun sürerse (ör. kapalı televizyonun açılması) beklerken haber ver.
                                val p = progress
                                val note = if (p == null || announced) null else launch {
                                    delay(SLOW_ACTION_MS); announced = true; p(SLOW_SPEECH)
                                }
                                try { action.execute(step.params) } finally { note?.cancel() }
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { ActionResult.fail("Bir hata oldu.") }
                    if (r.ok) r.speech?.takeIf { it.isNotBlank() }?.let { speeches += it }
                    else { allOk = false; speeches += r.error?.takeIf { it.isNotBlank() } ?: "Olmadı." }
                    step.command.target?.let { lastTarget = "${step.source}|$it"; lastTargetAt = SystemClock.elapsedRealtime() }
                }
                is Step.Ask -> { speeches += step.question; followUp = true }
                is Step.Say -> speeches += step.text
                is Step.Invalid -> { Log.w(tag, "geçersiz adım: ${step.reason}"); allOk = false }
            }
        }
        if (speeches.isEmpty() && ran == 0) return Reply("Anlayamadım.", false, false, parsed, via = via)
        // "Şimdi yapıyorum" dendiyse iş bitince "yaptım" de (uygulamanın kendi cümlesi varsa o).
        val done = if (announced && allOk) speeches.filterNot { Tr.fold(it).trim(' ', '.', '!') == "tamam" } else speeches
        val speech = done.joinToString(" ").ifBlank { if (allOk) (if (announced) "Yaptım." else "Tamam.") else "Olmadı." }
        return Reply(speech, true, allOk, parsed, followUp, via)
    }

    private fun lastTargetName(): String? {
        val key = lastTarget?.takeIf { SystemClock.elapsedRealtime() - lastTargetAt < CONTEXT_MS } ?: return null
        val (src, target) = key.split("|", limit = 2).let { it[0] to it.getOrNull(1) }
        val app = caps.firstOrNull { it.source == src } ?: return null
        return app.targets.firstOrNull { it.id == target }?.names?.firstOrNull()?.let { "$it (${app.app})" } ?: app.app
    }

    /** Uyandırma kelimesini asıl metinden çıkarır (model Türkçe harfleri görsün diye katlanmamış haliyle). */
    fun stripWake(text: String, wakeWords: List<String>): String {
        val wake = wakeWords.map { Tr.fold(it) }.toSet()
        return text.trim().split(Regex("\\s+")).filterNot { Tr.fold(it) in wake }.joinToString(" ")
    }

    /** Konuşma tanıma için sözlük: bütün uygulamaların adları, fiilleri ve ekli halleri. */
    fun vocabulary(): Set<String> = Vocabulary.build(caps, lexicon)

    companion object {
        const val CONTEXT_MS = 90_000L
        const val SLOW_ACTION_MS = 2_000L
        const val SLOW_SPEECH = "Tamam, şimdi yapıyorum."
        const val STUCK_SPEECH = "Düşünmem çok uzun sürdü, modeli yeniden başlattım ama olmadı. Bir daha söyler misin?"
        /** Alarm denince kurulan yerler: asistanın kendi alarmı ve küp. Lamba yalnızca söylenirse. */
        val ALARM_TARGETS = listOf("assistant.alarm.add", "cube.alarm.add")
    }
}
