package com.yaku.assist.brain

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.tool
import com.yaku.assist.nlu.AppCaps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.Executors

/** Dil modeli dosyası: telefonda Android/data/com.yaku.assist/files/models/ altındaki .litertlm. */
object BrainModel {
    fun dir(ctx: Context) = File(ctx.getExternalFilesDir(null), "models").apply { mkdirs() }

    fun file(ctx: Context): File? = dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".litertlm") }
        ?.maxByOrNull { it.length() }

    fun isInstalled(ctx: Context) = file(ctx) != null

    /** Seçilen dosyayı model klasörüne kopyalar (birkaç GB; ilerleme 0..1). */
    fun import(ctx: Context, uri: Uri, progress: (Float) -> Unit) {
        val total = ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        val tmp = File(dir(ctx), "import.tmp")
        ctx.contentResolver.openInputStream(uri)!!.use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(1 shl 20)
                var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) progress(done.toFloat() / total)
                }
            }
        }
        dir(ctx).listFiles { f -> f.name.endsWith(".litertlm") }?.forEach { it.delete() }
        check(tmp.renameTo(File(dir(ctx), "model.litertlm"))) { "Dosya taşınamadı" }
    }
}

/**
 * Telefonda çalışan dil modeli (Gemma, LiteRT-LM ile). Kurallı ayrıştırıcının anlayamadığı cümleleri
 * araç çağrılarına çevirir. Model yalnızca uygulamaların bildirdiği komutları seçebilir; araçları
 * kendisi çalıştırmaz (automaticToolCalling = false), çalıştırmayı asistan yapar.
 *
 * Model büyük olduğu için ilk istekte yüklenir ve bir süre kullanılmazsa bellekten atılır.
 */
class Brain(private val ctx: Context) {
    private val tag = "YakuAssist"
    // LiteRT-LM çağrıları bloklar; hepsi tek bir iş parçacığında sırayla yapılır. Model takılırsa bu iş parçacığı
    // bırakılır ve yenisi açılır (yerel kod zorla durdurulamaz).
    @Volatile private var executor = newExecutor()
    private fun newExecutor() = Executors.newSingleThreadExecutor { r -> Thread(r, "YakuBrain").apply { isDaemon = true } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    @Volatile private var engine: Engine? = null
    /** Takılan iş parçacığı bırakılınca artar; eski iş parçacığında biten yükleme sonucu atılır. */
    @Volatile private var generation = 0
    /** Şu an cevap üreten sohbet (durdurmak için). */
    @Volatile private var current: Conversation? = null
    private var unloadJob: Job? = null

    /** Soru sorulduysa cevabı aynı sohbete gider. */
    @Volatile private var pending: Pending? = null
    private class Pending(
        val conversation: Conversation?, val tools: List<ToolSpec>, val at: Long,
        val original: String, val question: String, val prompt: String,
    )
    private var lastPrompt = ""

    /** Model süresinde cevap vermedi (yeniden denendiyse o da olmadı). */
    class Stuck(msg: String) : Exception(msg)

    private fun open(e: Engine, prompt: String, tools: List<ToolSpec>): Conversation = e.createConversation(ConversationConfig(
        systemInstruction = Contents.of(prompt),
        tools = tools.map { tool(Spec(it)) },
        samplerConfig = SamplerConfig(1, 1.0, 0.0, 0),
        automaticToolCalling = false,
    ))

    val status = MutableStateFlow("")
    /** Arayüz animasyonları için: model belleğe yükleniyor / cevap üretiyor. */
    val loading = MutableStateFlow(false)
    val thinking = MutableStateFlow(false)
    var lastLatencyMs = 0L; private set

    fun isInstalled() = BrainModel.isInstalled(ctx)
    fun hasPendingQuestion() = pending?.let { SystemClock.elapsedRealtime() - it.at < FOLLOW_UP_MS } == true

    /**
     * Bloklayan işi model iş parçacığında çalıştırır ve en çok [timeoutMs] bekler.
     * Süre dolarsa üretim durdurulur; iş parçacığı yine de dönmezse bırakılır ve [Stuck] atılır.
     * Çağıran iptal edilirse (kullanıcı "durdur" dedi) üretim durdurulur; [keepOnCancel] ise iş (ör. yükleme)
     * arka planda bitmeye bırakılır.
     */
    private suspend fun <T> onThread(timeoutMs: Long, keepOnCancel: Boolean = false, block: () -> T): T {
        val done = CompletableDeferred<T>()
        val ex = executor
        ex.execute { try { done.complete(block()) } catch (t: Throwable) { done.completeExceptionally(t) } }
        try {
            return withTimeout(timeoutMs) { done.await() }
        } catch (e: TimeoutCancellationException) {
            Log.w(tag, "model ${timeoutMs / 1000} sn içinde bitmedi, durduruluyor")
            withContext(NonCancellable) { stopOrAbandon(done, ex) }
            throw Stuck("Model ${timeoutMs / 1000} saniyede cevap vermedi")
        } catch (e: CancellationException) {
            if (!keepOnCancel) withContext(NonCancellable) { stopOrAbandon(done, ex) }
            throw e
        }
    }

    private suspend fun stopOrAbandon(done: CompletableDeferred<*>, ex: java.util.concurrent.ExecutorService) {
        current?.let { c -> runCatching { c.cancelProcess() } }
        if (withTimeoutOrNull(GRACE_MS) { done.join() } != null) return
        // Yerel kod dönmüyor: iş parçacığını bırak, model bir sonraki istekte yeniden yüklenir.
        if (executor !== ex) return
        Log.w(tag, "model iş parçacığı takıldı; bırakılıp yenisi açılıyor")
        val old = engine; val oldPending = pending
        generation++
        engine = null; pending = null; current = null
        executor = newExecutor()
        ex.execute { runCatching { oldPending?.conversation?.close() }; runCatching { old?.close() } }
        ex.shutdown()
        loading.value = false; thinking.value = false
    }

    /** Modeli kapatır (iş parçacığı meşgulse bırakır); bir sonraki istekte baştan yüklenir. */
    private suspend fun resetEngine() {
        runCatching {
            onThread(GRACE_MS) {
                pending?.conversation?.close(); pending = null
                engine?.close(); engine = null
            }
        }
    }

    /** Takılırsa modeli kapatıp bir kez daha dener. */
    private suspend fun <T> retrying(block: suspend () -> T): T = try { block() } catch (s: Stuck) {
        status.value = "Model takıldı, yeniden başlatılıyor…"
        restarting.value = true
        try { resetEngine(); block() } finally { restarting.value = false }
    }
    /** Model takıldı ve yeniden deneniyor (arayüzde gösterilir). */
    val restarting = MutableStateFlow(false)

    /** Ayar değişince modeli bellekten atar; bir sonraki istekte yeni ayarla yüklenir. */
    fun reload() { scope.launch { lock.withLock { resetEngine() } } }

    /** Uyanınca çağrılır: model hazır değilse arka planda yüklemeye başlar. */
    fun warmUp() {
        if (!isInstalled() || engine != null) return
        scope.launch { runCatching { lock.withLock { onThread(LOAD_MS, keepOnCancel = true) { ensureEngine() } } } }
    }

    private fun ensureEngine(): Engine {
        engine?.let { return it }
        val gen = generation
        val f = BrainModel.file(ctx) ?: error("Dil modeli kurulu değil")
        status.value = "Model yükleniyor…"
        loading.value = true
        try {
        val t0 = SystemClock.elapsedRealtime()
        val gpu = com.yaku.assist.Prefs(ctx).brainBackend == "gpu"
        fun make(b: Backend) = Engine(EngineConfig(modelPath = f.absolutePath, backend = b, cacheDir = ctx.cacheDir.path, maxNumTokens = MAX_TOKENS))
            .also { it.initialize() }
        val e = if (gpu) {
            try { make(Backend.GPU()) } catch (ex: Throwable) {
                Log.w(tag, "GPU ile yüklenemedi, işlemciyle deneniyor", ex); make(Backend.CPU())
            }
        } else make(Backend.CPU())
        if (gen != generation) { runCatching { e.close() }; error("yükleme iptal edildi") }
        Log.d(tag, "model yüklendi: ${if (gpu) "gpu" else "cpu"}, ${SystemClock.elapsedRealtime() - t0} ms")
        status.value = "Model hazır (${(SystemClock.elapsedRealtime() - t0) / 1000} sn'de yüklendi)"
        engine = e
        return e
        } catch (ex: Throwable) {
            status.value = "Model yüklenemedi: ${ex.message}"
            throw ex
        } finally { if (gen == generation) loading.value = false }
    }

    private fun scheduleUnload() {
        unloadJob?.cancel()
        unloadJob = scope.launch {
            delay(IDLE_UNLOAD_MS)
            lock.withLock {
                resetEngine()
                status.value = "Model bellekten çıkarıldı (kullanılmıyordu)"
            }
        }
    }

    /** Sohbeti açıp mesajı gönderir; hata olursa sohbeti kapatır. */
    private suspend fun converse(prompt: String, tools: List<ToolSpec>, text: String, reuse: Conversation? = null): List<Step> {
        val e = engine ?: onThread(LOAD_MS, keepOnCancel = true) { ensureEngine() }
        return onThread(GEN_MS) {
            val conv = reuse ?: open(e, prompt, tools)
            current = conv
            try { run(conv, tools, text) } catch (ex: Throwable) {
                Log.e(tag, "model hata verdi (araç tanımları ${tools.sumOf { it.json.length }} karakter): ${ex.message}", ex)
                runCatching { conv.close() }
                throw ex
            } finally { current = null }
        }
    }

    /** Yeni bir cümleyi adımlara çevirir. */
    suspend fun plan(
        text: String, apps: List<AppCaps>, lastTarget: String?, lastSource: String? = null,
        states: suspend (List<AppCaps>) -> Map<String, String> = { emptyMap() },
    ): List<Step> = lock.withLock {
        pending?.let { p -> pending = null; runCatching { onThread(GRACE_MS) { p.conversation?.close() } } }
        val chosen = Tools.relevant(apps, text, lastSource)
        val tools = Tools.build(chosen)
        val now = runCatching { withTimeout(STATE_MS) { states(chosen) } }.getOrDefault(emptyMap())
        val prompt = Tools.systemPrompt(LocalDateTime.now(), lastTarget, now, com.yaku.assist.Prefs(ctx).userName, com.yaku.assist.Prefs(ctx).shortcuts)
        lastPrompt = prompt
        retrying { converse(prompt, tools, text) }
    }.also { scheduleUnload() }

    /** Asistanın sorduğu sorunun cevabı. */
    suspend fun answer(text: String): List<Step> = lock.withLock {
        val p = pending ?: return@withLock listOf(Step.Invalid("bekleyen soru yok"))
        pending = null
        lastPrompt = p.prompt
        val conv = p.conversation
        if (conv != null) {
            try { return@withLock converse(p.prompt, p.tools, text, reuse = conv) } catch (ex: Stuck) {
                resetEngine()
            } catch (ex: CancellationException) { throw ex } catch (ex: Throwable) {
                Log.w(tag, "soru-cevap sohbeti sürdürülemedi, yeniden kuruluyor: ${ex.message}")
            }
        }
        // Eski sohbet kullanılamıyorsa: ilk istek, sorulan soru ve cevap tek mesajda yeniden verilir.
        retrying { converse(p.prompt, p.tools, "${p.original}\n(Sen \"${p.question}\" diye sordun. Cevabım: $text)") }
    }.also { scheduleUnload() }

    fun dropPending() {
        val p = pending ?: return
        pending = null
        scope.launch { runCatching { onThread(GRACE_MS) { p.conversation?.close() } } }
    }

    private fun run(conv: Conversation, tools: List<ToolSpec>, text: String): List<Step> {
        val t0 = SystemClock.elapsedRealtime()
        thinking.value = true
        var broken = false
        val calls: List<Pair<String, Map<String, Any?>>>
        var said = ""
        try {
            val reply = conv.sendMessage(text)
            said = reply.contents.contents.filterIsInstance<Content.Text>().joinToString(" ") { it.text }.trim()
            // Model çağrıyı düz yazı olarak döndürdüyse ("soru_sor{…}") onu da çağrı say.
            calls = reply.toolCalls.map { it.name to it.arguments }.ifEmpty {
                if (LOOKS_LIKE_CALL.containsMatchIn(said)) Tools.parseLoose(said).also { if (it.isNotEmpty()) said = "" } else emptyList()
            }
        } catch (ex: Throwable) {
            // Model çağrıyı bozuk yazınca kütüphane reddeder; hata iletisindeki ham metinden kurtar.
            val raw = ex.message?.substringAfter("code block:", "")?.trim().orEmpty()
            val loose = Tools.parseLoose(raw)
            if (loose.isEmpty()) throw ex
            Log.w(tag, "model komutu bozuk yazdı, elle okundu: $raw")
            broken = true
            return finish(conv, tools, text, loose, "", t0, broken)
        } finally { thinking.value = false }
        return finish(conv, tools, text, calls, said, t0, broken)
    }

    private fun finish(
        conv: Conversation, tools: List<ToolSpec>, text: String,
        calls: List<Pair<String, Map<String, Any?>>>, said: String, t0: Long, broken: Boolean,
    ): List<Step> {
        lastLatencyMs = SystemClock.elapsedRealtime() - t0
        Log.d(tag, "model ${lastLatencyMs}ms, araç tanımları ${tools.sumOf { it.json.length }} karakter: \"$text\" → ${calls.map { it.first + it.second }} [$said]")
        val steps = if (calls.isEmpty()) {
            listOf(if (said.isNotBlank()) Step.Say(said) else Step.Invalid("model boş döndü"))
        } else calls.map { Tools.resolve(tools, it.first, it.second, text) }
        val ask = steps.filterIsInstance<Step.Ask>().firstOrNull()
        if (ask != null) {
            // Bozuk çağrıdan sonra konuşma kullanılamayabilir; cevap gelince yeni konuşmayla sürdürülür.
            pending = Pending(if (broken) null else conv, tools, SystemClock.elapsedRealtime(), text, ask.question, lastPrompt)
            if (broken) runCatching { conv.close() }
        } else runCatching { conv.close() }
        return steps
    }

    /** LiteRT-LM'e verilen araç tanımı; çalıştırmayı asistan yaptığı için execute hiç çağrılmaz. */
    private class Spec(val spec: ToolSpec) : OpenApiTool {
        override fun getToolDescriptionJsonString() = spec.json
        override fun execute(paramsJsonString: String) = "{}"
    }

    companion object {
        private val LOOKS_LIKE_CALL = Regex("^\\s*(call:)?\\s*[a-z][a-z0-9_]*\\s*\\{")
        private const val MAX_TOKENS = 8192
        private const val IDLE_UNLOAD_MS = 10 * 60_000L
        /** Modelin belleğe yüklenmesi için en uzun süre (GPU ilk seferde çekirdek derler). */
        private const val LOAD_MS = 75_000L
        /** Tek bir cevabın üretilmesi için en uzun süre; aşılırsa model kapatılıp bir kez daha denenir. */
        private const val GEN_MS = 40_000L
        /** Durdurulan modelin dönmesi beklenen süre; dönmezse iş parçacığı bırakılır. */
        private const val GRACE_MS = 3_000L
        private const val STATE_MS = 3_000L
        const val FOLLOW_UP_MS = 45_000L
    }
}
