package com.yaku.assist.nlu

/** Anlaşılan tek bir komut. key = "<kaynak>|<komut id>". */
data class Intent(
    val key: String,
    val source: String,
    val command: Command,
    val params: Map<String, Any?>,
    val targetKey: String?,
    val score: Double,
    val text: String,
)

data class ParseResult(
    val intents: List<Intent>,
    /** Hiçbir komuta uymayan parçalar ("anlayamadım" için). */
    val leftovers: List<String>,
    val heard: String,
)

/** Kural tabanlı ayrıştırıcı: fiil + hedef + parametreler, bulanık eşleştirmeyle.
 *
 *  Bir cümlede birden fazla komut olabilir ("televizyonu aç sonra netflixi başlat sesi dokuza indir").
 *  Cümle önce bağlaçlardan bölünür, sonra her parça dinamik programlamayla en yüksek puanlı komut
 *  dizisine ayrılır. Türkçede fiil sonda geldiği için bağlaç olmasa da parçalar doğal olarak ayrılır.
 *  Hedef söylenmezse bir önceki komutun hedefi kullanılır ("televizyonu aç, sesi kıs"). */
class Parser(apps: List<AppCaps>, private val lexicon: Lexicon) {

    private class Prepared(
        val key: String,
        val source: String,
        val command: Command,
        val targetKey: String?,
        val verbs: List<Pair<List<String>, Double>>,
        val targetNames: List<List<String>>,
        val keywords: List<List<String>>,
        val enumNames: Map<String, List<Pair<String, List<String>>>>,
    )

    private val prepared: List<Prepared> = apps.flatMap { app -> prepare(app) }

    private fun words(s: String) = Tr.tokens(s)

    private fun prepare(app: AppCaps): List<Prepared> {
        val targets = app.targets.associateBy { it.id }
        return app.commands.map { c ->
            val verbs = LinkedHashMap<List<String>, Double>()
            for (v in c.verbs) {
                val w = words(v)
                if (w.isNotEmpty()) verbs.putIfAbsent(w, 1.0)
            }
            // Eşanlamlılar sonra: uygulamanın kendi söylediği fiil hep tam puan alır.
            for (v in c.verbs) {
                for (syn in lexicon.foldedSynonyms[Tr.fold(v)].orEmpty()) {
                    val sw = words(syn)
                    if (sw.isNotEmpty()) verbs.putIfAbsent(sw, 0.9)
                }
            }
            val targetNames = c.target?.let { targets[it] }?.names.orEmpty().map { words(it) }.filter { it.isNotEmpty() }
            val enumNames = c.params.filter { it.type == "enum" }.associate { p ->
                p.name to p.values.flatMap { v ->
                    (v.names + v.names.flatMap { lexicon.foldedValueSynonyms[Tr.fold(it)].orEmpty() }).distinct().map { v.id to words(it) }
                }.filter { it.second.isNotEmpty() }
            }
            Prepared(
                key = "${app.source}|${c.id}",
                source = app.source,
                command = c,
                targetKey = c.target?.let { "${app.source}|$it" },
                verbs = verbs.entries.map { it.key to it.value },
                targetNames = targetNames,
                keywords = keywordsOf(c, verbs.keys, targetNames, enumNames.values.flatten().map { it.second }),
                enumNames = enumNames,
            )
        }
    }

    /** Örnek cümlelerde fiil, hedef, sayı ve dolgu dışında kalan kelimeler o komutun anahtar kelimeleridir:
     *  "sesi 9'a indir" → "ses". Böylece "sesi indir" ile "lambayı moda al" karışmaz, uygulamanın ayrıca
     *  bir alan bildirmesi gerekmez. */
    private fun keywordsOf(
        c: Command, verbs: Collection<List<String>>, targets: List<List<String>>, enums: List<List<String>>,
    ): List<List<String>> {
        val out = LinkedHashSet<String>()
        for (ex in c.examples) {
            val t = words(ex)
            val used = BooleanArray(t.size)
            fun mark(names: Collection<List<String>>, verb: Boolean) {
                while (true) {
                    val h = Match.best(t, 0, t.size, used, names.toList(), verb) ?: break
                    for (k in h.start until h.start + h.len) used[k] = true
                }
            }
            mark(verbs, true)
            mark(enums, false)
            mark(targets, false)
            for (i in t.indices) {
                if (used[i]) continue
                val w = t[i]
                if (w in lexicon.foldedFillers || w in lexicon.foldedConnectors) continue
                if (Num.at(t, i) != null || w.any { it.isDigit() }) continue
                if (Colors.find(listOf(w)).isNotEmpty()) continue  // renk adı değerdir, anahtar kelime değil
                if (w.length < 3) continue
                out += stem(w)
            }
        }
        return out.map { listOf(it) }
    }

    /** Kaba kök: sondaki tek ünlüyü atar ("sesi" → "ses", "kanalı" → "kanal"). */
    private fun stem(w: String): String =
        if (w.length >= 4 && w.last() in "aeiu" && w[w.length - 2] !in "aeiou") w.dropLast(1) else w

    private class Scored(val intent: Intent, val score: Double)

    private fun scoreChunk(
        tokens: List<String>, from: Int, to: Int, ctxTarget: String?, ctxWeight: Double, text: String,
    ): Scored? {
        var best: Scored? = null
        for (p in prepared) {
            val s = scoreCommand(p, tokens, from, to, ctxTarget, ctxWeight, text) ?: continue
            if (best == null || s.score > best.score) best = s
        }
        return best
    }

    private fun scoreCommand(
        p: Prepared, tokens: List<String>, from: Int, to: Int,
        ctxTarget: String?, ctxWeight: Double, text: String,
    ): Scored? {
        val used = BooleanArray(tokens.size)
        fun mark(h: Match.Hit) { for (k in h.start until h.start + h.len) used[k] = true }

        // Fiil
        var verbQ = 0.0
        var verbHit: Match.Hit? = null
        for ((w, weight) in p.verbs) {
            val h = Match.best(tokens, from, to, used, listOf(w), verb = true) ?: continue
            val q = h.quality * weight
            if (q > verbQ) { verbQ = q; verbHit = h }
        }
        if (p.verbs.isNotEmpty() && verbHit == null) return null
        verbHit?.let { mark(it) }

        // Parametreler
        val params = LinkedHashMap<String, Any?>()
        var paramScore = 0.0
        var enumMatched = false
        var colorMatched = false
        for (param in p.command.params) {
            when (param.type) {
                "enum" -> {
                    val names = p.enumNames[param.name].orEmpty()
                    var bestQ = 0.0; var bestId: String? = null; var bestHit: Match.Hit? = null
                    for ((id, w) in names) {
                        val h = Match.best(tokens, from, to, used, listOf(w), verb = false) ?: continue
                        if (h.quality > bestQ || (h.quality == bestQ && h.len > (bestHit?.len ?: 0))) {
                            bestQ = h.quality; bestId = id; bestHit = h
                        }
                    }
                    if (bestId != null && bestHit != null) {
                        mark(bestHit); params[param.name] = bestId; paramScore += bestQ; enumMatched = true
                    }
                }
                "int" -> {
                    val n = Num.first(tokens, from, to, used)
                    if (n != null) {
                        val v = n.value
                        val ok = (param.min == null || v >= param.min) && (param.max == null || v <= param.max)
                        if (ok) {
                            for (k in n.start until n.start + n.len) used[k] = true
                            params[param.name] = v; paramScore += 0.8
                        }
                    }
                }
                "time" -> {
                    val c = Num.time(tokens, from, to, used)
                    if (c != null) {
                        for (k in c.start until c.end) used[k] = true
                        params[param.name] = "%02d:%02d".format(c.hour, c.minute); paramScore += 0.8
                    }
                }
                "days" -> Num.days(tokens, from, to)?.let { params[param.name] = it; paramScore += 0.5 }
                "color" -> {
                    val hits = Colors.find(tokens, from, to, used)
                    val take = if (param.list) hits else hits.take(1)
                    val enough = !param.list || take.size >= (param.min?.toInt() ?: 1)
                    if (take.isNotEmpty() && enough) {
                        take.forEach { h -> h.positions.forEach { used[it] = true } }
                        params[param.name] = if (param.list) take.map { it.hex } else take[0].hex
                        paramScore += 0.8; colorMatched = true
                    }
                }
                else -> {}
            }
            if (param.required && !params.containsKey(param.name)) return null
        }

        // Hedef (parametrelerden sonra: "ana ekrana git" içindeki "ekran" televizyonun adı değil)
        val targetHit = Match.best(tokens, from, to, used, p.targetNames, verb = false)
        targetHit?.let { mark(it) }
        val targetQ = targetHit?.quality ?: 0.0

        // Anahtar kelime ("ses", "kanal")
        val kwHit = Match.best(tokens, from, to, used, p.keywords, verb = false)
        kwHit?.let { mark(it) }

        val ctxMatch = targetQ == 0.0 && ctxTarget != null && ctxTarget == p.targetKey
        val evidence = targetQ > 0 || ctxMatch || enumMatched || colorMatched || kwHit != null ||
            (p.command.standalone && to - from <= 2) || p.verbs.isEmpty()
        if (!evidence) return null

        var score = verbQ +
            (if (targetQ > 0) targetQ * 1.2 else if (ctxMatch) ctxWeight else 0.0) +
            paramScore +
            (if (kwHit != null) kwHit.quality * 1.2 else if (p.keywords.isNotEmpty() && !enumMatched && !colorMatched) -1.0 else 0.0)
        if (p.command.standalone && targetQ == 0.0 && ctxTarget == null) score += 1.0
        // Kullanılmayan kelimeler puanı biraz düşürür (dolgu kelimeleri hariç).
        for (i in from until to) {
            if (!used[i] && tokens[i] !in lexicon.foldedFillers) score -= 0.15
        }
        if (score < 2.0) return null

        val target = if (targetQ > 0 || ctxMatch) p.targetKey else p.targetKey.takeIf { enumMatched || colorMatched || kwHit != null }
        return Scored(Intent(p.key, p.source, p.command, params, target, score, text), score)
    }

    /**
     * @param wakeWords katlanmış uyandırma kelimeleri; cümlenin başındaysa atılır.
     * @param context önceki konuşmadan kalan hedef (ör. az önce televizyonla ilgili bir şey söylendi).
     */
    fun parse(text: String, wakeWords: List<String> = emptyList(), context: String? = null): ParseResult {
        val folded = lexicon.applyReplacements(Tr.tokens(text).joinToString(" "))
        var tokens = folded.split(' ').filter { it.isNotEmpty() }
        // Uyandırma kelimesini baştan at (bulanık).
        if (wakeWords.isNotEmpty() && tokens.size >= wakeWords.size) {
            val q = Match.phraseAt(tokens, 0, wakeWords, verb = false)
            if (q > 0) tokens = tokens.drop(wakeWords.size)
        }
        // Bağlaçlardan böl.
        val segments = mutableListOf<MutableList<String>>(mutableListOf())
        for (t in tokens) {
            if (t in lexicon.foldedConnectors) segments += mutableListOf<String>() else segments.last() += t
        }

        val intents = mutableListOf<Intent>()
        val leftovers = mutableListOf<String>()
        var ctx = context
        var ctxWeight = 1.0
        for (seg in segments.filter { it.isNotEmpty() }) {
            val (found, rest) = segment(seg, ctx, ctxWeight)
            intents += found
            leftovers += rest
            found.lastOrNull()?.targetKey?.let { ctx = it; ctxWeight = 1.0 }
        }
        return ParseResult(intents, leftovers, tokens.joinToString(" "))
    }

    private class Path(val score: Double, val intents: List<Intent>, val skipped: List<Int>, val ctx: String?)

    /** Parçayı komutlara böler: f[j] = en iyi (f[i] + parça(i, j)). Atlanan kelime küçük ceza alır. */
    private fun segment(tokens: List<String>, ctx0: String?, ctxWeight0: Double): Pair<List<Intent>, List<String>> {
        val n = tokens.size
        val f = arrayOfNulls<Path>(n + 1)
        f[0] = Path(0.0, emptyList(), emptyList(), ctx0)
        for (i in 0 until n) {
            val cur = f[i] ?: continue
            val weight = if (cur.intents.isEmpty()) ctxWeight0 else 1.0
            // Bu kelimeyi atla.
            val skipCost = if (tokens[i] in lexicon.foldedFillers) 0.05 else 0.4
            val skip = Path(cur.score - skipCost, cur.intents, cur.skipped + i, cur.ctx)
            if (f[i + 1] == null || skip.score > f[i + 1]!!.score) f[i + 1] = skip
            for (j in i + 1..n) {
                val text = tokens.subList(i, j).joinToString(" ")
                val s = scoreChunk(tokens, i, j, cur.ctx, weight, text) ?: continue
                val next = Path(cur.score + s.score, cur.intents + s.intent, cur.skipped, s.intent.targetKey ?: cur.ctx)
                if (f[j] == null || next.score > f[j]!!.score) f[j] = next
            }
        }
        val best = f[n]!!
        val leftovers = if (best.intents.isEmpty()) {
            listOf(tokens.joinToString(" "))
        } else {
            best.skipped.filter { tokens[it] !in lexicon.foldedFillers }.map { tokens[it] }
        }
        return best.intents to leftovers
    }
}
