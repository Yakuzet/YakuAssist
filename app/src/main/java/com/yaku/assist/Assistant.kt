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
    val series: Boolean = false,
    val toSpeak: String? = speech,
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
    @Volatile private var stream: ((String) -> Unit)? = null
    @Volatile private var live: ((String) -> Unit)? = null
    @Volatile var series = false; private set
    @Volatile private var seriesAt = 0L

    fun seriesActive(): Boolean {
        if (series && SystemClock.elapsedRealtime() - seriesAt > SERIES_IDLE_MS) series = false
        return series
    }

    fun endSeries() { series = false }

    private fun contextTarget(): String? =
        lastTarget.takeIf { series || SystemClock.elapsedRealtime() - lastTargetAt < CONTEXT_MS }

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
        return p.parse(text, wakeWords.map { Tr.fold(it) }, contextTarget())
    }

    /** [progress]: bir iş uzun sürerse ara cümle ("Tamam, şimdi yapıyorum") söyletmek için. */
    suspend fun handle(
        raw: String, wakeWords: List<String>,
        progress: (suspend (String) -> Unit)? = null, stream: ((String) -> Unit)? = null, live: ((String) -> Unit)? = null,
    ): Reply {
        this.progress = progress
        this.stream = stream?.takeIf { Prefs(ctx).streamSpeech }
        this.live = live?.takeIf { this.stream != null }
        if (parser == null) refresh()
        com.yaku.assist.nlu.Series.command(stripWake(raw, wakeWords))?.let { on ->
            brain.dropPending()
            series = on
            seriesAt = SystemClock.elapsedRealtime()
            Log.d(tag, "seri komut modu ${if (on) "açıldı" else "kapandı"}")
            return if (on) Reply(SERIES_ON_SPEECH, true, true, null, followUp = true, series = true)
                else Reply(SERIES_OFF_SPEECH, true, true, null, end = true)
        }
        val text = Shortcuts.apply(raw, Prefs(ctx).shortcuts)?.also { Log.d(tag, "kısayol: \"$raw\" → \"$it\"") } ?: raw
        val spoken = stripWake(text, wakeWords)
        if (com.yaku.assist.nlu.Dismiss.matches(spoken)) {
            brain.dropPending()
            val was = series
            series = false
            return Reply(if (was) SERIES_OFF_SPEECH else "Tamam.", true, true, null, end = true)
        }
        if (!seriesActive()) return understand(text, spoken, wakeWords)
        seriesAt = SystemClock.elapsedRealtime()
        val reply = understand(confirmKey(spoken) ?: text, spoken, wakeWords)
        seriesAt = SystemClock.elapsedRealtime()
        return when {
            reply.end -> { series = false; reply }
            reply.followUp -> reply.copy(series = true)
            reply.speech == null -> reply.copy(followUp = true, series = true)
            reply.ok && reply.understood -> reply.copy(speech = "Tamam.", toSpeak = "Tamam.", followUp = true, series = true)
            else -> reply.copy(followUp = true, series = true)
        }
    }

    private fun confirmKey(spoken: String): String? {
        if (!com.yaku.assist.nlu.Series.isConfirm(spoken)) return null
        val src = contextTarget()?.substringBefore("|") ?: return null
        val app = caps.firstOrNull { it.source == src } ?: return null
        for (c in app.commands) {
            for (p in c.params.filter { it.type == "enum" }) {
                val ok = p.values.firstOrNull { it.id == "ok" } ?: continue
                val verb = c.verbs.firstOrNull() ?: continue
                val name = ok.names.firstOrNull() ?: continue
                return "$name $verb"
            }
        }
        return null
    }

    private fun numeric(cmd: com.yaku.assist.nlu.Command) = cmd.params.any { it.type in setOf("int", "number", "time") }

    private fun repeated(parsed: ParseResult, spoken: String, wakeWords: List<String>): List<com.yaku.assist.nlu.Intent>? {
        val r = com.yaku.assist.nlu.Repeat.split(spoken) ?: return null
        val full = parsed.intents.isNotEmpty() && parsed.leftovers.isEmpty()
        if (!r.marked && full) return null
        val again = parse(r.rest, wakeWords) ?: return null
        if (again.intents.isEmpty() || again.leftovers.isNotEmpty() || again.intents.any { numeric(it.command) }) return null
        Log.d(tag, "tekrar: \"${r.rest}\" × ${r.times}")
        return again.intents.flatMap { i -> List(r.times) { i } }
    }

    private suspend fun understand(text: String, spoken: String, wakeWords: List<String>): Reply {
        val parsed = parse(text, wakeWords) ?: return Reply("Henüz hazır değilim.", false, false, null)

        // Asistan az önce soru sorduysa bu cümle onun cevabıdır.
        if (brain.hasPendingQuestion()) {
            if (parsed.heard.isBlank()) { brain.dropPending(); return Reply(null, false, false, parsed) }
            if (parsed.intents.singleOrNull()?.command?.id == "assistant.cancel") {
                brain.dropPending(); return Reply("Tamam.", true, true, parsed)
            }
            val original = brain.pendingOriginal()
            if (original != null) {
                val both = listOf("$original $spoken", "$spoken $original", original).firstNotNullOfOrNull { t ->
                    parse(t, wakeWords)?.takeIf { it.intents.isNotEmpty() && it.leftovers.isEmpty() }
                }
                if (both != null) {
                    Log.d(tag, "soru cevabı kurallarla çözüldü: \"$original\" + \"$spoken\"")
                    brain.dropPending()
                    val list = fixAlarms(both.intents.map { Triple(it.source, it.command, it.params) }, "$original $spoken")
                    return runIntents(if (both.intents.any { it.command.id.endsWith(".alarm.add") }) fanOutAlarm(list, both) else list, both)
                }
            }
            val steps = try { brain.answer(spoken, stream, live) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { modelFailed(e) }
            return runSteps(steps, parsed)
        }

        if (parsed.heard.isBlank()) return Reply(null, false, false, parsed)
        repeated(parsed, spoken, wakeWords)?.let { list ->
            return runIntents(list.map { Triple(it.source, it.command, it.params) }, parsed)
        }

        val alarm = parsed.intents.any { it.command.id.endsWith(".alarm.add") }
        val ruleSure = parsed.intents.isNotEmpty() && parsed.leftovers.isEmpty()
        if (ruleSure || !brain.isInstalled()) {
            if (parsed.intents.isEmpty()) return Reply("Anlayamadım.", false, false, parsed)
            val list = fixAlarms(parsed.intents.map { Triple(it.source, it.command, it.params) }, spoken)
            return runIntents(if (alarm) fanOutAlarm(list, parsed) else list, parsed)
        }
        val steps = try {
            brain.plan(spoken, caps, lastTargetName(), contextTarget()?.substringBefore("|"), states = { chosen ->
                chosen.mapNotNull { a -> skills[a.source]?.let { sk -> runCatching { sk.state() }.getOrNull()?.let { a.app to it } } }.toMap()
            }, stream = stream, live = live)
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

    private suspend fun runSteps(raw: List<Step>, parsed: ParseResult, via: String = "model"): Reply {
        val steps = if (raw.none { it is Step.Run } && raw.any { it is Step.Say && Tools.isFakeClaim(it.text) }) {
            Log.w(tag, "model bir şey yapmadan yaptım dedi: ${raw.filterIsInstance<Step.Say>().joinToString { it.text }}")
            listOf(Step.Say(FAKE_SPEECH))
        } else raw
        val speeches = mutableListOf<String>()
        val streamed = mutableListOf<String>()
        var allOk = true
        var ran = 0
        var followUp = false
        var announced = false
        var previous: Step.Run? = null
        for (step in steps) {
            when (step) {
                is Step.Run -> {
                    if (previous?.command?.id == step.command.id && previous.params == step.params) delay(REPEAT_GAP_MS)
                    previous = step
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
                is Step.Say -> { speeches += step.text; if (step.streamed.isNotBlank()) streamed += step.streamed }
                is Step.Invalid -> { Log.w(tag, "geçersiz adım: ${step.reason}"); allOk = false }
            }
        }
        if (speeches.isEmpty() && ran == 0) return Reply("Anlayamadım.", false, false, parsed, via = via)
        // "Şimdi yapıyorum" dendiyse iş bitince "yaptım" de (uygulamanın kendi cümlesi varsa o).
        val done = if (announced && allOk) speeches.filterNot { Tr.fold(it).trim(' ', '.', '!') == "tamam" } else speeches
        val speech = done.joinToString(" ").ifBlank { if (allOk) (if (announced) "Yaptım." else "Tamam.") else "Olmadı." }
        val rest = streamed.fold(speech) { acc, s -> acc.replaceFirst(s, "") }.trim()
        return Reply(speech, true, allOk, parsed, followUp, via, toSpeak = if (streamed.isEmpty()) speech else rest.ifBlank { null })
    }

    private fun lastTargetName(): String? {
        val key = contextTarget() ?: return null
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
        const val SERIES_IDLE_MS = 120_000L
        const val FAKE_SPEECH = "Bunu yapamadım. Bir daha, biraz farklı söyler misin?"
        const val REPEAT_GAP_MS = 250L
        const val SERIES_ON_SPEECH = "Seri komut modu açık. Dinliyorum."
        const val SERIES_OFF_SPEECH = "Kapatıldı."
        const val SLOW_ACTION_MS = 2_000L
        const val SLOW_SPEECH = "Tamam, şimdi yapıyorum."
        const val STUCK_SPEECH = "Düşünmem çok uzun sürdü, modeli yeniden başlattım ama olmadı. Bir daha söyler misin?"
        /** Alarm denince kurulan yerler: asistanın kendi alarmı ve küp. Lamba yalnızca söylenirse. */
        val ALARM_TARGETS = listOf("assistant.alarm.add", "cube.alarm.add")
    }
}
