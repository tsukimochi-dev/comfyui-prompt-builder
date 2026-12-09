package com.tsukimochi.comfyviewer.ui

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tsukimochi.comfyviewer.core.ComfyEvent
import com.tsukimochi.comfyviewer.core.GenParams
import com.tsukimochi.comfyviewer.core.HistoryParser
import com.tsukimochi.comfyviewer.core.ObjectInfo
import com.tsukimochi.comfyviewer.core.Part
import com.tsukimochi.comfyviewer.core.PartCategory
import com.tsukimochi.comfyviewer.core.PartEdits
import com.tsukimochi.comfyviewer.core.PreviewFrame
import com.tsukimochi.comfyviewer.core.PreviewParser
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.Workflow
import com.tsukimochi.comfyviewer.core.WorkflowMapping
import com.tsukimochi.comfyviewer.data.CachedImage
import com.tsukimochi.comfyviewer.data.ComfyClient
import com.tsukimochi.comfyviewer.data.DateUsage
import com.tsukimochi.comfyviewer.data.FetchMode
import com.tsukimochi.comfyviewer.data.HistoryImageSource
import com.tsukimochi.comfyviewer.data.ImageStore
import com.tsukimochi.comfyviewer.data.OnDeviceTranslator
import com.tsukimochi.comfyviewer.data.PromptSlot
import com.tsukimochi.comfyviewer.data.PromptSlots
import com.tsukimochi.comfyviewer.data.Settings
import com.tsukimochi.comfyviewer.data.TransDir
import com.tsukimochi.comfyviewer.data.UnreachableException
import com.tsukimochi.comfyviewer.data.WorkflowRepo
import com.tsukimochi.comfyviewer.data.isUnreachable
import com.tsukimochi.comfyviewer.data.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.time.Instant
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor
import kotlin.random.Random

/** 数字を「1」「6.5」のように余計な .0 なしで */
fun fmtNum(d: Double): String = if (d == floor(d) && abs(d) < 1e12) d.toLong().toString() else d.toString()

/**
 * 生成フォーム（入力中の文字列のまま持つ）。
 * ckpt / sampler / scheduler が null、steps / cfg が空欄 →「ワークフローのまま」（ワークフローの値を書き換えない）
 */
data class GenForm(
    val prompt: String = "",
    val negative: String = "lowres, bad anatomy, bad hands, text, error, worst quality, low quality, jpeg artifacts, watermark",
    val randomSeed: Boolean = true,
    val seed: String = "0",
    val width: String = "832",
    val height: String = "1216",
    val ckpt: String? = null,
    val steps: String = "",
    val cfg: String = "",
    val sampler: String? = null,
    val scheduler: String? = null,
) {
    fun toJson() = JSONObject().apply {
        put("v", 2)
        put("prompt", prompt); put("negative", negative); put("randomSeed", randomSeed); put("seed", seed)
        put("width", width); put("height", height); ckpt?.let { put("ckpt", it) }
        put("steps", steps); put("cfg", cfg); sampler?.let { put("sampler", it) }; scheduler?.let { put("scheduler", it) }
    }

    companion object {
        fun fromJson(s: String?): GenForm? = runCatching {
            val o = JSONObject(s!!)
            GenForm(
                o.optString("prompt"), o.optString("negative"), o.optBoolean("randomSeed", true), o.optString("seed", "0"),
                o.optString("width", "832"), o.optString("height", "1216"),
                if (o.has("ckpt")) o.optString("ckpt") else null,
                o.optString("steps", ""), o.optString("cfg", ""),
                if (o.has("sampler")) o.optString("sampler") else null,
                if (o.has("scheduler")) o.optString("scheduler") else null,
            )
        }.getOrNull()

        fun from(p: GenParams, randomSeed: Boolean) = GenForm(
            prompt = p.prompt, negative = p.negative, randomSeed = randomSeed, seed = p.seed.toString(),
            width = (if (p.width > 0) p.width else 832).toString(), height = (if (p.height > 0) p.height else 1216).toString(),
            ckpt = p.ckpt, steps = p.steps?.toString() ?: "", cfg = p.cfg?.let { fmtNum(it) } ?: "",
            sampler = p.sampler, scheduler = p.scheduler,
        )

        /**
         * ワークフローを読み込んだときに、フォームをワークフロー自身の値でうめる。
         * モデルは「ワークフローのまま」（null）。プロンプトはワークフローが空なら今の入力を残す。
         */
        fun fromWorkflow(current: GenForm, graph: JSONObject, mapping: WorkflowMapping): GenForm {
            val p = Workflow.extractParams(graph, mapping)
            return current.copy(
                prompt = if (mapping.positive != null && p.prompt.isNotBlank()) p.prompt else current.prompt,
                negative = if (mapping.negative != null) p.negative else current.negative,
                seed = if (mapping.seed != null) p.seed.toString() else current.seed,
                width = if (mapping.width != null && p.width > 0) p.width.toString() else current.width,
                height = if (mapping.height != null && p.height > 0) p.height.toString() else current.height,
                ckpt = null,
                steps = p.steps?.toString() ?: "",
                cfg = p.cfg?.let { fmtNum(it) } ?: "",
                sampler = p.sampler,
                scheduler = p.scheduler,
            )
        }

        /** フォーム → 生成パラメータ（シードは渡されたもの） */
        fun toParams(f: GenForm, seed: Long): GenParams {
            val w = f.width.trim().toIntOrNull() ?: throw IllegalArgumentException("幅は数字で入れてね")
            val h = f.height.trim().toIntOrNull() ?: throw IllegalArgumentException("高さは数字で入れてね")
            if (w !in 64..8192 || h !in 64..8192) throw IllegalArgumentException("サイズは 64〜8192 の範囲にしてね")
            if (f.prompt.isBlank()) throw IllegalArgumentException("プロンプトを入れてね")
            val steps = f.steps.trim().takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: throw IllegalArgumentException("ステップは数字で入れてね（空欄ならワークフローのまま）") }
            val cfg = f.cfg.trim().takeIf { it.isNotEmpty() }?.let { it.toDoubleOrNull() ?: throw IllegalArgumentException("CFGは数字で入れてね（空欄ならワークフローのまま）") }
            return GenParams(
                prompt = f.prompt, negative = f.negative, seed = seed, width = w, height = h,
                ckpt = f.ckpt, steps = steps, cfg = cfg, sampler = f.sampler, scheduler = f.scheduler,
            )
        }
    }
}

/** 描き直し元の履歴ワークフロー（標準テンプレートのかわりに使う） */
data class BaseGraph(val graph: JSONObject, val mapping: WorkflowMapping, val label: String)

sealed class Conn {
    object Unknown : Conn()
    object Checking : Conn()
    object Online : Conn()
    data class Offline(val message: String) : Conn()
}

data class GenStatus(
    val running: Boolean = false,
    val phase: String = "",
    val value: Int = 0,
    val max: Int = 0,
    val preview: ImageBitmap? = null,
    val error: String? = null,
    val results: List<CachedImage> = emptyList(),
    val prefix: String? = null,
    val promptId: String? = null,
    /** 受け取って捨てたプレビューの数（プレビューオフ時の確認用） */
    val ignoredPreviews: Int = 0,
    val jobLabel: String? = null,
)

/** 生成の予約1件 */
data class QueuedJob(
    val id: Long,
    val params: GenParams,
    val graph: JSONObject,
    val mapping: WorkflowMapping,
    val wfLabel: String,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    val store = ImageStore(app)
    private val workflowRepo = WorkflowRepo(app)
    private val historySource = HistoryImageSource()
    private val slotRepo = PromptSlots(app)
    private val translator = OnDeviceTranslator()

    var serverUrl by mutableStateOf(settings.serverUrl); private set
    var secureScreen by mutableStateOf(settings.secureScreen); private set
    var livePreview by mutableStateOf(settings.livePreview); private set
    var autoFull by mutableStateOf(settings.autoFullForGenerated); private set
    var conn by mutableStateOf<Conn>(Conn.Unknown); private set
    var checkpoints by mutableStateOf<List<String>>(emptyList()); private set
    var samplers by mutableStateOf<List<String>>(emptyList()); private set
    var schedulers by mutableStateOf<List<String>>(emptyList()); private set

    var form by mutableStateOf(GenForm.fromJson(settings.lastForm) ?: GenForm()); private set
    var base by mutableStateOf<BaseGraph?>(null); private set
    var gen by mutableStateOf(GenStatus()); private set
    val queue = mutableStateListOf<QueuedJob>()
    /** この起動中にできた画像（新しい順） */
    val sessionResults = mutableStateListOf<CachedImage>()

    var syncing by mutableStateOf(false); private set
    var syncMessage by mutableStateOf<String?>(null); private set

    var workflow by mutableStateOf(workflowRepo.load()); private set
    var toast by mutableStateOf<String?>(null)

    /** 画面遷移の要求（描き直しで生成タブに飛ぶ等） */
    var requestedTab by mutableStateOf<Int?>(null)

    // ビューアー
    var favOnly by mutableStateOf(false)
    val fullLoading = mutableStateMapOf<String, Boolean>()
    val fullErrors = mutableStateMapOf<String, String>()
    var cacheUsage by mutableStateOf<List<DateUsage>>(emptyList()); private set

    // 記憶欄
    var slots by mutableStateOf(slotRepo.load()); private set

    // プロンプト部品（v3: テンプレート・服の部位×レイヤー・色柄・一時OFF・サムネ）
    val pc: PartsController = PartsController(app, viewModelScope, object : PartsController.Host {
        override fun toast(msg: String) { this@AppViewModel.toast = msg }
        override fun client(): ComfyClient = requireClient()
        override fun graph(): JSONObject = activeGraph
        override fun mapping(): WorkflowMapping = activeMapping
        override fun form(): GenForm = form
        override fun legacySelection(): Set<String>? = settings.partSelection
        override val prefs get() = settings.prefs
    })
    /** 部品えらびの画面を開いているか */
    var partsOpen by mutableStateOf(false)
    val parts: List<PartCategory> get() = pc.parts
    val partSelection: Set<String> get() = pc.selected

    // 翻訳
    var translating by mutableStateOf(false); private set
    var modelReady by mutableStateOf<Boolean?>(null); private set
    var downloadingModel by mutableStateOf(false); private set
    var askModelDownload by mutableStateOf<TransDir?>(null)
    var translateWifiOnly by mutableStateOf(settings.translateWifiOnly); private set
    var undoPrompt by mutableStateOf<String?>(null); private set

    private var client: ComfyClient? = makeClient()
    private var runnerJob: Job? = null
    private var currentJob: Job? = null
    private var nextJobId = 1L

    private fun makeClient(): ComfyClient? = runCatching { ComfyClient(serverUrl) }.getOrNull()

    init {
        refreshServer(syncAfter = true)
        viewModelScope.launch { modelReady = translator.isModelReady() }
    }

    private fun requireClient(): ComfyClient = client ?: throw IllegalArgumentException("サーバーURLが正しくないよ: $serverUrl")

    private fun markError(e: Throwable) {
        if (e.isUnreachable()) conn = Conn.Offline(e.userMessage())
    }

    /** いま生成に使うワークフロー（描き直し元があればそれ） */
    val activeGraph: JSONObject get() = base?.graph ?: workflow.graph
    val activeMapping: WorkflowMapping get() = base?.mapping ?: workflow.mapping
    val activeLabel: String get() = base?.label ?: workflow.name
    /** ワークフローに書いてある値（「ワークフローのまま」のときに何が使われるかの表示用） */
    fun workflowDefaults(): GenParams = runCatching { Workflow.extractParams(activeGraph, activeMapping) }.getOrDefault(GenParams())

    // ---------- 接続・サーバー情報 ----------
    fun refreshServer(syncAfter: Boolean = false) {
        viewModelScope.launch {
            conn = Conn.Checking
            try {
                val c = requireClient()
                val ck = ObjectInfo.comboOptions(c.objectInfo("CheckpointLoaderSimple"), "CheckpointLoaderSimple", "ckpt_name")
                checkpoints = ck
                loadSamplerOptions(c)
                fixCkpt()
                conn = Conn.Online
                if (syncAfter) sync()
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) {
                conn = Conn.Offline(e.userMessage())
            }
        }
    }

    /** サンプラー/スケジューラの選択肢は、ワークフローのサンプラーノードの種類から取る（ClownsharKSampler 等にも対応） */
    private suspend fun loadSamplerOptions(c: ComfyClient) {
        val cls = Workflow.samplerClass(activeGraph, activeMapping) ?: "KSampler"
        for (k in listOf(cls, "KSampler").distinct()) {
            val info = runCatching { c.objectInfo(k) }.getOrNull() ?: continue
            val s = ObjectInfo.comboOptions(info, k, "sampler_name")
            if (s.isEmpty()) continue
            samplers = s
            schedulers = ObjectInfo.comboOptions(info, k, "scheduler")
            return
        }
    }

    /**
     * モデル欄の整理。ワークフローにチェックポイントのノードがなければ常に「ワークフローのまま」。
     * あるときは、ワークフローのモデルがPCにない場合だけ一覧の最初を選んでおく（標準テンプレート用）。
     */
    private fun fixCkpt() {
        val m = activeMapping
        if (m.ckpt == null) { if (form.ckpt != null) updateForm(form.copy(ckpt = null)); return }
        val ck = checkpoints
        if (ck.isEmpty()) return
        if (form.ckpt != null && form.ckpt !in ck) updateForm(form.copy(ckpt = null))
        if (form.ckpt == null) {
            val wfv = workflowDefaults().ckpt
            if (wfv == null || wfv !in ck) updateForm(form.copy(ckpt = ck.first()))
        }
    }

    fun updateServerUrl(url: String) {
        val n = ComfyClient.normalize(url)
        if (n == null) { toast = "URLの形が正しくないよ"; return }
        serverUrl = n.toString().trimEnd('/')
        settings.serverUrl = serverUrl
        client = makeClient()
        refreshServer(syncAfter = true)
    }

    fun updateSecureScreen(v: Boolean) { secureScreen = v; settings.secureScreen = v }
    fun updateLivePreview(v: Boolean) { livePreview = v; settings.livePreview = v }
    fun updateAutoFull(v: Boolean) { autoFull = v; settings.autoFullForGenerated = v }

    // ---------- ビューアー同期（差分だけ） ----------
    fun sync() {
        if (syncing) return
        viewModelScope.launch {
            syncing = true
            syncMessage = "履歴を確認中…"
            try {
                val c = requireClient()
                val added = historySource.sync(c, store) { done, total ->
                    syncMessage = if (total == 0) "新しい画像はなかったよ" else "サムネを取得中 $done / $total"
                }
                settings.lastSyncAt = System.currentTimeMillis()
                conn = Conn.Online
                syncMessage = (if (added == 0) "最新だよ" else "${added}枚 取り込んだよ") +
                    (if (historySource.skipped > 0) "（PCで消えてた${historySource.skipped}件はとばしたよ）" else "")
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) {
                markError(e)
                syncMessage = if (e.isUnreachable()) "オフライン（キャッシュを表示中）" else e.userMessage()
            } finally {
                syncing = false
            }
        }
    }

    // ---------- v3.3: 長押しメニュー（コピー / ダウンロード） ----------

    /** クリップボードに原寸をコピー（アプリのキャッシュ経由の content://） */
    fun copyImage(opened: CachedImage) {
        val img = store.find(opened.key) ?: opened
        val f = store.fileOf(img)
        if (!img.hasFull || !f.exists()) { toast = "原寸を取ってからコピーしてね"; return }
        viewModelScope.launch {
            toast = try {
                withContext(kotlinx.coroutines.Dispatchers.IO) { com.tsukimochi.comfyviewer.data.ImageExport.copyToClipboard(getApplication(), f, img.filename) }
                "画像をコピーしたよ"
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { "コピーできなかったよ: ${e.message ?: e.javaClass.simpleName}" }
        }
    }

    /** Download/ComfyViewer に保存（.nomedia 付き・ギャラリーには出さない）。false なら Android 8〜9 で権限が要る */
    fun downloadImage(opened: CachedImage, legacyGranted: Boolean = false): Boolean {
        val img = store.find(opened.key) ?: opened
        val f = store.fileOf(img)
        if (!img.hasFull || !f.exists()) { toast = "原寸を取ってから保存してね"; return true }
        if (com.tsukimochi.comfyviewer.data.ImageExport.needsLegacyPermission() && !legacyGranted) return false
        viewModelScope.launch {
            val r = withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.tsukimochi.comfyviewer.data.ImageExport.download(getApplication(), f, img.filename, legacyGranted)
            }
            toast = when (r) {
                is com.tsukimochi.comfyviewer.data.ImageExport.Result.Saved -> "${r.where} に保存したよ（ギャラリーには出ないよ）"
                is com.tsukimochi.comfyviewer.data.ImageExport.Result.Failed -> r.reason
                com.tsukimochi.comfyviewer.data.ImageExport.Result.NeedsPermission -> "保存には許可が要るよ"
            }
        }
        return true
    }

    /** 全画面で開いたときに原寸を落とす */
    fun ensureFull(img: CachedImage) {
        if (img.hasFull || fullLoading[img.key] == true) return
        fullLoading[img.key] = true
        fullErrors.remove(img.key)
        viewModelScope.launch {
            try {
                store.ensureFull(img, requireClient())
                conn = Conn.Online
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) {
                markError(e)
                fullErrors[img.key] = if (e.isUnreachable()) "オフラインなので原寸は取れなかったよ（サムネを表示中）" else "原寸を取れなかったよ: ${e.userMessage()}"
            } finally {
                fullLoading.remove(img.key)
            }
        }
    }

    fun toggleFavorite(img: CachedImage) {
        viewModelScope.launch { store.setFavorite(img.key, !img.favorite) }
    }

    // ---------- キャッシュ ----------
    fun refreshCacheUsage() { viewModelScope.launch { cacheUsage = store.usageByDate() } }

    fun deleteCacheByDate(dateKey: String?, fullOnly: Boolean, keepFavorites: Boolean) {
        viewModelScope.launch {
            val n = store.deleteByDate(dateKey, fullOnly, keepFavorites)
            cacheUsage = store.usageByDate()
            toast = (dateKey?.let { dateLabel(it) + "の" } ?: "") + (if (fullOnly) "原寸を${n}枚消したよ（サムネは残してるよ）" else "${n}枚消したよ")
        }
    }

    fun clearCache() { viewModelScope.launch { store.clearAll(); cacheUsage = store.usageByDate(); toast = "キャッシュを消したよ" } }

    /** 取り込み済みの記録を忘れて、履歴を最初から取り込み直す */
    fun resyncFromScratch() {
        viewModelScope.launch { store.clearSeen(); sync() }
    }

    // ---------- 生成フォーム ----------
    fun updateForm(f: GenForm) { form = f; settings.lastForm = f.toJson().toString(); if (f.prompt.isNotEmpty()) undoPrompt = null }

    fun clearPrompt() {
        val old = form.prompt
        if (old.isEmpty()) return
        updateForm(form.copy(prompt = ""))
        undoPrompt = old
    }

    fun undoPromptChange() {
        undoPrompt?.let { p -> form = form.copy(prompt = p); settings.lastForm = form.toJson().toString() }
        undoPrompt = null
    }

    fun clearBase() {
        base = null
        viewModelScope.launch { runCatching { loadSamplerOptions(requireClient()) }; fixCkpt() }
    }

    // ---------- 生成（予約つき） ----------
    /** 今のフォームで count 回ぶん予約する（実行中でなければすぐ始まる） */
    fun enqueue(count: Int = 1) {
        val n = count.coerceIn(1, 20)
        val first: GenParams
        try {
            val seed0 = if (form.randomSeed) Random.nextLong(0, 1L shl 50) else form.seed.trim().toLongOrNull()
                ?: throw IllegalArgumentException("シードは数字で入れてね")
            first = GenForm.toParams(form, seed0)
        } catch (e: Throwable) {
            if (!gen.running) gen = GenStatus(error = e.message) else toast = e.message
            return
        }
        if (form.randomSeed) updateForm(form.copy(seed = first.seed.toString()))
        val g = JSONObject(activeGraph.toString())
        repeat(n) { i ->
            val seed = when {
                i == 0 -> first.seed
                form.randomSeed -> Random.nextLong(0, 1L shl 50)
                else -> first.seed + i // 固定シードで複数枚なら 1 ずつずらす
            }
            queue.add(QueuedJob(nextJobId++, first.copy(seed = seed), g, activeMapping, activeLabel))
        }
        if (runnerJob?.isActive == true) toast = "予約に${n}件追加したよ（待ち ${queue.size}件）"
        startRunner()
    }

    fun removeQueued(id: Long) { queue.removeAll { it.id == id } }
    fun clearQueue() { queue.clear() }

    /** いま生成中の1件を止める（予約は続く） */
    fun cancelCurrent() {
        val pid = gen.promptId
        viewModelScope.launch { runCatching { requireClient().interrupt(pid) } }
        currentJob?.cancel()
        gen = gen.copy(running = false, phase = "中止したよ")
    }

    /** 生成中のものも予約も全部やめる */
    fun cancelAll() { queue.clear(); cancelCurrent() }

    private fun startRunner() {
        if (runnerJob?.isActive == true) return
        runnerJob = viewModelScope.launch {
            while (queue.isNotEmpty()) {
                val job = queue.removeAt(0)
                var unreachable = false
                val j = launch { unreachable = !runJob(job) }
                currentJob = j
                j.join()
                currentJob = null
                if (unreachable) {
                    if (queue.isNotEmpty()) toast = "サーバーに届かないので、残りの予約（${queue.size}件）は止めておいたよ"
                    break
                }
            }
        }
    }

    /** 保留中の予約をもう一度動かす（つながらなくて止まったとき） */
    fun resumeQueue() = startRunner()

    private sealed class WsMsg {
        data class Ev(val e: ComfyEvent) : WsMsg()
        data class Preview(val p: PreviewFrame) : WsMsg()
        object PreviewIgnored : WsMsg()
        data class Closed(val t: Throwable?) : WsMsg()
    }

    /** 1件ぶんの生成。サーバーに届かなかったら false */
    private suspend fun runJob(job: QueuedJob): Boolean {
        val params = job.params
        val now = Instant.now()
        val prefix = Workflow.filenamePrefix(now)
        val label = params.prompt.replace("\n", " ").take(40)
        val wantPreview = livePreview
        gen = GenStatus(running = true, phase = "サーバーに接続中…", prefix = prefix, jobLabel = label)
        var ws: WebSocket? = null
        try {
            val c = requireClient()
            val graph = Workflow.inject(job.graph, job.mapping, params, now)
            val nodeTitles = graph.keys().asSequence().associateWith { id ->
                graph.optJSONObject(id)?.let { n -> n.optJSONObject("_meta")?.optString("title")?.takeIf { it.isNotBlank() } ?: n.optString("class_type") } ?: id
            }
            val clientId = UUID.randomUUID().toString()
            val ch = Channel<WsMsg>(Channel.UNLIMITED)
            val opened = CompletableDeferred<Unit>()
            ws = c.openWebSocket(clientId, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    ComfyEvent.parse(text)?.let { ch.trySend(WsMsg.Ev(it)) }
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    // プレビューオフ: 画像として読まずに捨てる（デコードもしない）
                    if (!wantPreview) { ch.trySend(WsMsg.PreviewIgnored); return }
                    PreviewParser.parse(bytes.toByteArray())?.let { ch.trySend(WsMsg.Preview(it)) }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    opened.completeExceptionally(ComfyClient.wrapNetwork(t)); ch.trySend(WsMsg.Closed(t))
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { ch.trySend(WsMsg.Closed(null)) }
            })
            try { withTimeout(10_000) { opened.await() } }
            catch (e: kotlinx.coroutines.TimeoutCancellationException) { throw UnreachableException("WebSocketがタイムアウト") }
            conn = Conn.Online

            gen = gen.copy(phase = "キューに追加中…")
            val pid = c.queuePrompt(graph, clientId, livePreview = wantPreview)
            gen = gen.copy(phase = "順番待ち…", promptId = pid)

            var wsAlive = true
            var running = false
            loop@ while (true) {
                val msg = if (wsAlive) withTimeoutOrNull(15_000) { ch.receive() } else null
                if (msg == null) {
                    // WS が静か or 切れた → 履歴をポーリングして完了を確認
                    val h = runCatching { c.history(pid) }.getOrNull()
                    val entry = h?.optJSONObject(pid)
                    if (entry != null && entry.optJSONObject("status")?.optBoolean("completed", true) != false) break@loop
                    if (entry?.optJSONObject("status")?.optString("status_str") == "error") throw IllegalStateException("生成でエラーになったよ")
                    if (!wsAlive) delay(2000)
                    continue@loop
                }
                when (msg) {
                    is WsMsg.Closed -> { wsAlive = false }
                    is WsMsg.PreviewIgnored -> gen = gen.copy(ignoredPreviews = gen.ignoredPreviews + 1)
                    is WsMsg.Preview -> {
                        if (msg.p.promptId == null || msg.p.promptId == pid) {
                            BitmapFactory.decodeByteArray(msg.p.image, 0, msg.p.image.size)?.let {
                                gen = gen.copy(preview = it.asImageBitmap())
                            }
                        }
                    }
                    is WsMsg.Ev -> {
                        val e = msg.e
                        if (e.promptId != null && e.promptId != pid) continue@loop
                        when (e) {
                            is ComfyEvent.Status -> if (!running) gen = gen.copy(phase = if (e.queueRemaining > 1) "順番待ち…（残り ${e.queueRemaining}）" else gen.phase)
                            is ComfyEvent.ExecutionStart -> { running = true; gen = gen.copy(phase = "生成開始！") }
                            is ComfyEvent.Cached -> {}
                            is ComfyEvent.Executing -> {
                                if (e.node == null) { if (e.promptId == pid || running) break@loop }
                                else { running = true; gen = gen.copy(phase = "実行中: ${nodeTitles[e.node] ?: e.node}", value = 0, max = 0) }
                            }
                            is ComfyEvent.Progress -> gen = gen.copy(
                                phase = "実行中: ${e.node?.let { nodeTitles[it] } ?: "サンプリング"}  ${e.value}/${e.max}",
                                value = e.value, max = e.max,
                            )
                            is ComfyEvent.Success -> break@loop
                            is ComfyEvent.Error -> throw IllegalStateException(
                                "生成でエラーになったよ" + (e.nodeType?.let { "（$it）" } ?: "") + "\n" + e.message)
                            is ComfyEvent.Interrupted -> throw IllegalStateException("中断されたよ")
                            else -> {}
                        }
                    }
                }
            }

            gen = gen.copy(phase = "画像を受け取り中…", value = 0, max = 0)
            val entry = HistoryParser.parse(c.history(pid)).firstOrNull { it.promptId == pid }
                ?: throw IllegalStateException("履歴に結果が見つからなかったよ")
            val saved = store.ingest(entry, historySource.id, if (autoFull) FetchMode.FULL else FetchMode.THUMB, c)
            store.markSeen(listOf(pid))
            saved.forEach { img -> sessionResults.removeAll { it.key == img.key }; sessionResults.add(0, img) }
            while (sessionResults.size > 30) sessionResults.removeAt(sessionResults.lastIndex)
            gen = gen.copy(running = false, phase = "できたよ！（${saved.size}枚）", results = saved, preview = null)
            return true
        } catch (e: CancellationException) {
            gen = gen.copy(running = false)
            throw e
        } catch (e: Throwable) {
            markError(e)
            gen = gen.copy(running = false, phase = "", error = e.userMessage())
            return !e.isUnreachable()
        } finally {
            ws?.close(1000, null)
        }
    }

    /** 同じ設定で描き直す */
    fun regenerate(img: CachedImage, sameSeed: Boolean, startNow: Boolean) {
        val p = img.params ?: run { toast = "この画像には設定が残ってなかったよ"; return }
        val g = store.graphFor(img.promptId)
        base = g?.let { BaseGraph(it, Workflow.detectMapping(it), "履歴のワークフロー（${img.filename}）") }
        updateForm(GenForm.from(p, randomSeed = !sameSeed))
        requestedTab = 0
        if (startNow) enqueue(1)
    }

    // ---------- 記憶欄 ----------
    fun saveSlot(index: Int, prompt: String, negative: String, note: String = "") {
        val l = slots.toMutableList()
        l[index] = PromptSlot(prompt, negative, System.currentTimeMillis(), note)
        slots = l; slotRepo.save(l)
        toast = "記憶欄 ${index + 1} に保存したよ"
    }

    fun loadSlot(index: Int) {
        val s = slots.getOrNull(index) ?: return
        updateForm(form.copy(prompt = s.prompt, negative = s.negative))
        toast = "記憶欄 ${index + 1} を呼び出したよ"
    }

    fun clearSlot(index: Int) {
        val l = slots.toMutableList(); l[index] = null
        slots = l; slotRepo.save(l)
    }

    // ---------- プロンプト部品 ----------
    fun togglePart(p: Part) = pc.toggle(p)
    fun resetPartSelection() = pc.reset()
    fun clearPartSelection() = pc.clear()
    fun addPart(categoryId: String, group: String, ja: String, en: String) = pc.addPart(categoryId, group, ja, en)
    fun editPart(p: Part, ja: String, en: String) = pc.editPart(p, ja, en)
    fun deletePart(p: Part) = pc.deletePart(p)
    val partEditCount: Int get() = pc.editCount
    fun resetPartEdits() = pc.resetEdits()

    /** 選んだ部品をプロンプトへ。replace=true なら置き換え、false なら後ろに足す */
    fun applyParts(replace: Boolean) {
        val text = pc.assembled()
        var f = form
        val asp = pc.aspectPart()
        asp?.aspect?.let { a -> PromptParts.sizeForAspect(a, asp.ja)?.let { (w, h) -> f = f.copy(width = w.toString(), height = h.toString()) } }
        if (text.isNotBlank()) f = f.copy(prompt = if (replace) text else PromptParts.appendToPrompt(f.prompt, text))
        val old = form.prompt
        updateForm(f)
        if (old != f.prompt && old.isNotEmpty()) undoPrompt = old
        toast = buildString {
            append(if (replace) "部品でプロンプトを作ったよ" else "部品をプロンプトに足したよ")
            if (asp != null) append("（サイズ ${f.width}×${f.height}）")
        }
    }

    /**
     * ビューアーの画像のプロンプトから部品を戻す（逆引き）。一致した部品はオン（色・柄も戻せるものは戻す）、
     * 残りは「部品以外の文」へ。設定（サイズ・シード等）もフォームに戻して、部品の画面を開く。
     */
    fun restorePartsFromImage(img: CachedImage) {
        val p = img.params ?: run { toast = "この画像にはプロンプトが残ってなかったよ"; return }
        val r = pc.restoreFrom(p.prompt)
        updateForm(GenForm.from(p, randomSeed = true).copy(prompt = pc.assembled()))
        requestedTab = 0
        partsOpen = true
        toast = "部品を${r.matched}個もどしたよ" + if (r.freeText.isNotBlank()) "（残りは「部品以外の文」に入れたよ）" else ""
    }

    // ---------- 翻訳（端末内） ----------
    fun translatePrompt(dir: TransDir) {
        val text = form.prompt
        if (text.isBlank()) { toast = "プロンプトが空っぽだよ"; return }
        if (translating) return
        viewModelScope.launch {
            if (!translator.isModelReady()) { modelReady = false; askModelDownload = dir; return@launch }
            translating = true
            try {
                val out = translator.translate(text, dir)
                updateForm(form.copy(prompt = out))
                undoPrompt = text
                toast = "${dir.label}に翻訳したよ（スマホの中だけで処理）"
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) {
                toast = "翻訳できなかったよ: ${e.message ?: e.javaClass.simpleName}"
            } finally { translating = false }
        }
    }

    fun updateTranslateWifiOnly(v: Boolean) { translateWifiOnly = v; settings.translateWifiOnly = v }

    /** 翻訳モデルをダウンロード。then があれば終わったらそのまま翻訳する */
    fun downloadTranslationModel(then: TransDir? = null) {
        askModelDownload = null
        if (downloadingModel) return
        viewModelScope.launch {
            downloadingModel = true
            try {
                translator.downloadModel(translateWifiOnly)
                modelReady = translator.isModelReady()
                if (modelReady == true) {
                    toast = "翻訳モデルの準備ができたよ"
                    then?.let { translatePrompt(it) }
                } else toast = "ダウンロードは予約されたよ。Wi-Fiにつながったら進むよ"
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) {
                toast = "翻訳モデルをダウンロードできなかったよ" + (if (translateWifiOnly) "（Wi-Fiのときだけの設定になってるよ）" else "") +
                    "\n" + (e.message ?: e.javaClass.simpleName)
            } finally { downloadingModel = false }
        }
    }

    fun deleteTranslationModel() {
        viewModelScope.launch { translator.deleteModel(); modelReady = translator.isModelReady(); toast = "翻訳モデルを消したよ" }
    }

    fun checkModel() { viewModelScope.launch { modelReady = translator.isModelReady() } }

    // ---------- ワークフロー ----------
    fun importWorkflow(uri: Uri) {
        val ctx = getApplication<Application>()
        try {
            val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "インポートしたワークフロー"
            val text = ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            importWorkflowText(text, name)
        } catch (e: Throwable) {
            toast = "読み込めなかったよ: ${e.message}"
        }
    }

    fun importWorkflowText(text: String, name: String) {
        try {
            workflow = workflowRepo.import(text, name)
            base = null
            updateForm(GenForm.fromWorkflow(form, workflow.graph, workflow.mapping))
            val d = workflowDefaults()
            toast = "「$name」を読み込んだよ（ステップ${d.steps ?: "-"}・CFG${d.cfg?.let { fmtNum(it) } ?: "-"}・${d.width}×${d.height}）"
            viewModelScope.launch { runCatching { loadSamplerOptions(requireClient()) }; fixCkpt() }
        } catch (e: Throwable) {
            toast = "読み込めなかったよ: ${e.message}"
        }
    }

    fun resetWorkflow() {
        workflowRepo.resetToBundled(); workflow = workflowRepo.load(); base = null
        updateForm(GenForm.fromWorkflow(form, workflow.graph, workflow.mapping).let { if (it.ckpt == null) it.copy(ckpt = form.ckpt) else it })
        toast = "標準のワークフローに戻したよ"
        viewModelScope.launch { runCatching { loadSamplerOptions(requireClient()) }; fixCkpt() }
    }

    /** 今のワークフローの値でフォームをうめ直す */
    fun refillFromWorkflow() {
        updateForm(GenForm.fromWorkflow(form, activeGraph, activeMapping))
        fixCkpt()
        toast = "ワークフローの値に戻したよ"
    }
}
