package com.tsukimochi.comfyviewer.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import com.tsukimochi.comfyviewer.core.GenParams
import com.tsukimochi.comfyviewer.core.HistoryParser
import com.tsukimochi.comfyviewer.core.Layer
import com.tsukimochi.comfyviewer.core.OutfitMeta
import com.tsukimochi.comfyviewer.core.OutfitSlot
import com.tsukimochi.comfyviewer.core.Part
import com.tsukimochi.comfyviewer.core.PartCategory
import com.tsukimochi.comfyviewer.core.PartEdits
import com.tsukimochi.comfyviewer.core.PersonMeta
import com.tsukimochi.comfyviewer.core.PersonSlot
import com.tsukimochi.comfyviewer.core.PoseMode
import com.tsukimochi.comfyviewer.core.PoseSlot
import com.tsukimochi.comfyviewer.core.SlotMarker
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.StyleMod
import com.tsukimochi.comfyviewer.core.ThumbStyle
import com.tsukimochi.comfyviewer.core.Workflow
import com.tsukimochi.comfyviewer.core.Zone
import com.tsukimochi.comfyviewer.data.ComfyClient
import com.tsukimochi.comfyviewer.data.PartThumbs
import com.tsukimochi.comfyviewer.data.PartTemplate
import com.tsukimochi.comfyviewer.data.PartsSession
import com.tsukimochi.comfyviewer.data.TemplateRepo
import com.tsukimochi.comfyviewer.data.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID

/** 部品の見せ方 */
enum class PartView(val ja: String) { CHIP("チップ"), IMAGE_M("画像・中"), IMAGE_L("画像・大") }

/** サムネ自動生成の設定 */
data class ThumbGenConfig(
    val categoryId: String,
    /** 服装だけ：この枠（部位×レイヤー）の部品だけ。null = 服装ぜんぶ */
    val slot: OutfitSlot? = null,
    /** v3.2: 人物だけ：この枠（髪型・表情など）の部品だけ。null = 人物ぜんぶ */
    val personSlot: com.tsukimochi.comfyviewer.core.PersonSlot? = null,
    /** v3.3: ポーズだけ：この枠の部品だけ */
    val poseSlot: com.tsukimochi.comfyviewer.core.PoseSlot? = null,
    val style: ThumbStyle = ThumbStyle.MANNEQUIN,
    /** 3 / 5 / 10 / 0=すべて */
    val count: Int = 3,
    val onlyMissing: Boolean = true,
    val width: Int = 768,
    val height: Int = 1024,
    val steps: Int? = null,
    /** SaveImage → PreviewImage にして ComfyUI の output に残さない */
    val previewOnly: Boolean = true,
    val seed: Long = 123456789,
    /** 1つだけ作り直す */
    val single: Part? = null,
)

data class ThumbGenState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val current: String = "",
    val message: String = "",
    val lastPrompt: String = "",
)

/**
 * プロンプト部品まわりの状態（テンプレート・選択・一時OFF・色柄・サムネ・サムネ自動生成）。
 * AppViewModel が1つ持つ。画面は vm.pc.xxx を見る。
 */
class PartsController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val host: Host,
    filesRoot: File = app.noBackupFilesDir,
) {
    interface Host {
        fun toast(msg: String)
        fun client(): ComfyClient
        fun graph(): JSONObject
        fun mapping(): com.tsukimochi.comfyviewer.core.WorkflowMapping
        fun form(): GenForm
        fun legacySelection(): Set<String>?
        val prefs: android.content.SharedPreferences
    }

    val repo = TemplateRepo(app, filesRoot)
    val thumbs = PartThumbs(filesRoot)

    var templates by mutableStateOf<List<PartTemplate>>(emptyList()); private set
    var templateId by mutableStateOf(host.prefs.getString("parts_template", TemplateRepo.BUILTIN) ?: TemplateRepo.BUILTIN); private set
    var parts by mutableStateOf<List<PartCategory>>(emptyList()); private set
    private var base: List<PartCategory> = emptyList()
    private var edits = PartEdits()
    var selected by mutableStateOf<Set<String>>(emptySet()); private set
    var disabled by mutableStateOf<Set<String>>(emptySet()); private set
    var styles by mutableStateOf<Map<String, StyleMod>>(emptyMap()); private set
    var freeText by mutableStateOf(""); private set
    var loaded by mutableStateOf(false); private set

    var view by mutableStateOf(PartView.entries.getOrElse(host.prefs.getInt("parts_view", 0)) { PartView.CHIP }); private set
    var thumbStyle by mutableStateOf(ThumbStyle.of(host.prefs.getString("thumb_style", "mannequin"))); private set
    /** v3.3: ポーズタブ かんたん / くわしく（画面の見せ方だけ。プロンプトは選んだ部品で決まる） */
    var poseMode by mutableStateOf(PoseMode.of(host.prefs.getString("pose_mode", null))); private set
    fun updatePoseMode(m: PoseMode) { poseMode = m; host.prefs.edit().putString("pose_mode", m.id).apply() }
    /** サムネが増えた・消えたら +1（画面の作り直し用） */
    var thumbsVersion by mutableStateOf(0); private set

    var gen by mutableStateOf(ThumbGenState()); private set
    val genResults = mutableStateListOf<Pair<String, File>>()
    private var genJob: Job? = null
    private var genPromptId: String? = null

    /** サムネ生成のベースプロンプトの上書き（キー = OutfitMeta.thumbBaseKey） */
    var baseOverrides by mutableStateOf(loadOverrides()); private set

    init { load(templateId, firstStart = true) }

    // ---------- テンプレート ----------
    private fun load(id: String, firstStart: Boolean = false) {
        scope.launch {
            val (b, e, ss, list) = withContext(Dispatchers.IO) {
                // v3.2: 旧「表情・視線」の ID（expression|…）は人物（person|…）へ引っ越し
                val b = repo.load(id); val e = PersonMeta.migrateEdits(repo.loadEdits(id))
                Quad(b, e, repo.loadSession(id)?.let(::migrateSession), repo.list())
            }
            base = b; edits = e; templates = list
            templateId = if (list.any { it.id == id }) id else TemplateRepo.BUILTIN
            parts = PromptParts.applyEdits(b, e)
            val valid = parts.flatMap { it.allParts }.map { it.id }.toSet()
            val session = ss ?: run {
                // v2 からの引っ越し：前の選択 ＋ v3 で増えた最初からオンの部品（1人だけ）
                val legacy = if (firstStart && id == TemplateRepo.BUILTIN) host.legacySelection()?.let(PersonMeta::migrateIds) else null
                val defaults = PromptParts.defaultSelection(parts)
                PartsSession(legacy?.let { it + defaults.filter { d -> d.startsWith("person|") && d.endsWith("|1人だけ") } } ?: defaults)
            }
            selected = session.selected.filter { it in valid }.toSet()
            disabled = session.disabled.filter { it in selected }.toSet()
            styles = session.styles.filterKeys { it in selected }
            freeText = session.freeText
            loaded = true
        }
    }

    private fun migrateSession(s: PartsSession) = PartsSession(
        PersonMeta.migrateIds(s.selected), PersonMeta.migrateIds(s.disabled), PersonMeta.migrateKeys(s.styles), s.freeText,
    )

    fun switchTemplate(id: String) {
        if (id == templateId) return
        saveSession()
        host.prefs.edit().putString("parts_template", id).apply()
        load(id)
        host.toast("部品を「${templates.firstOrNull { it.id == id }?.name ?: id}」に切り替えたよ")
    }

    fun importTemplate(uri: Uri) {
        scope.launch {
            try {
                val name = displayName(uri) ?: "読み込んだ部品.json"
                val text = withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } }
                importTemplateText(text, name)
            } catch (e: Throwable) { host.toast("読み込めなかったよ: ${e.message}") }
        }
    }

    fun importTemplateText(text: String, name: String): PartTemplate? = try {
        val t = repo.import(text, name)
        templates = repo.list()
        switchTemplate(t.id)
        host.toast("「${t.name}」（${t.partCount}個）を読み込んで切り替えたよ")
        t
    } catch (e: Throwable) { host.toast("読み込めなかったよ: ${e.message}"); null }

    fun deleteTemplate(id: String) {
        if (id == TemplateRepo.BUILTIN) return
        val name = templates.firstOrNull { it.id == id }?.name
        if (id == templateId) { host.prefs.edit().putString("parts_template", TemplateRepo.BUILTIN).apply(); templateId = "" ; load(TemplateRepo.BUILTIN) }
        repo.delete(id)
        templates = repo.list()
        host.toast("「$name」を消したよ")
    }

    val templateName: String get() = templates.firstOrNull { it.id == templateId }?.name ?: "汎用（同梱）"

    // ---------- 選択 ----------
    fun saveSession() {
        val s = PartsSession(selected, disabled, styles, freeText)
        val id = templateId.ifEmpty { return }
        scope.launch(Dispatchers.IO) { runCatching { repo.saveSession(id, s) } }
    }

    private fun set(sel: Set<String>, dis: Set<String> = disabled, st: Map<String, StyleMod> = styles) {
        selected = sel; disabled = dis.filter { it in sel }.toSet(); styles = st.filterKeys { it in sel }
        saveSession()
    }

    fun toggle(p: Part) = set(PromptParts.toggle(parts, selected, p))
    fun isOn(p: Part) = p.id in selected
    fun reset() { freeText = ""; set(PromptParts.defaultSelection(parts), emptySet(), emptyMap()) }
    fun clear() { freeText = ""; set(emptySet(), emptySet(), emptyMap()) }

    /** 選んだまま一時的にプロンプトから外す（ミュート） */
    fun setEnabled(p: Part, on: Boolean) = set(selected, if (on) disabled - p.id else disabled + p.id)

    fun setStyle(p: Part, s: StyleMod?) = set(selected, disabled, if (s == null || s.isEmpty) styles - p.id else styles + (p.id to s))

    fun updateFreeText(t: String) { freeText = t; saveSession() }

    fun random(categoryId: String, within: ((Part) -> Boolean)? = null): Part? {
        val (next, picked) = PromptParts.pickRandom(parts, selected, categoryId, within = within)
        set(next)
        picked?.let { host.toast("🎲 「${it.ja}」にしたよ") }
        return picked
    }

    /** v3.5: 「2人目を追加」（OFF のときは 2人目の枠を畳んで、2人目の部品はプロンプトに入れない） */
    var secondOn by mutableStateOf(host.prefs.getBoolean("second_person", false)); private set
    fun updateSecondOn(on: Boolean) { secondOn = on; host.prefs.edit().putBoolean("second_person", on).apply() }
    fun interPart(slot: com.tsukimochi.comfyviewer.core.InterSlot): List<Part> = selectedParts().filter { it.interSlot == slot }

    fun assembled(): String = PromptParts.assemble(parts, selected, styles, disabled, freeText, secondPerson = secondOn)
    fun aspectPart(): Part? = PromptParts.selectedAspect(parts, selected - disabled)
    fun byId(id: String): Part? = parts.firstNotNullOfOrNull { c -> c.allParts.firstOrNull { it.id == id } }
    fun selectedParts(): List<Part> = parts.flatMap { it.allParts }.filter { it.id in selected }
    fun outfitPart(slot: OutfitSlot): List<Part> = selectedParts().filter { it.categoryId == "outfit" && OutfitSlot.of(it) == slot }
    /** v3.2: 人物の枠で選んでいる部品 */
    fun personPart(slot: PersonSlot): List<Part> = selectedParts().filter { it.personSlot == slot }
    /** v3.3: ポーズの枠で選んでいる部品 */
    fun posePart(slot: PoseSlot): List<Part> = selectedParts().filter { it.poseSlot == slot }
    /** v3.3: くわしくの部品があって、全身ポーズがプロンプトに入らない状態か */
    fun wholePoseOverridden(): Boolean = com.tsukimochi.comfyviewer.core.PoseMeta.wholeOverridden(selectedParts().filter { it.id !in disabled })
    /** 枠ボタンの印（◯ / 色の ● / なし） */
    fun markerOf(chosen: List<Part>): SlotMarker = PersonMeta.marker(chosen, styles)

    /** 画像のプロンプトから部品を戻す（戻らなかった文は「部品以外の文」へ） */
    fun restoreFrom(prompt: String): PromptParts.Restored {
        val r = PromptParts.reverseLookup(parts, prompt)
        freeText = r.freeText
        set(r.selected, emptySet(), r.styles)
        return r
    }

    // ---------- 部品の追加・修正・削除 ----------
    private fun saveEdits(e: PartEdits) {
        edits = e
        val id = templateId
        scope.launch(Dispatchers.IO) { repo.saveEdits(id, e) }
        parts = PromptParts.applyEdits(base, e)
    }

    fun addPart(categoryId: String, group: String, ja: String, en: String) {
        if (ja.isBlank() || en.isBlank()) { host.toast("日本語と英語の両方を入れてね"); return }
        val id = "u|$categoryId|$group|${System.currentTimeMillis()}"
        val (z, l) = PromptParts.slotForAdded(categoryId, group, ja, en)
        saveEdits(edits.copy(added = edits.added + Part(id, categoryId, group, ja.trim(), en.trim(), custom = true, zone = z, layer = l)))
        host.toast("「${ja.trim()}」を追加したよ")
    }

    fun editPart(p: Part, ja: String, en: String) {
        if (ja.isBlank() || en.isBlank()) { host.toast("日本語と英語の両方を入れてね"); return }
        if (p.custom) saveEdits(edits.copy(added = edits.added.map { if (it.id == p.id) it.copy(ja = ja.trim(), en = en.trim()) else it }))
        else saveEdits(edits.copy(edited = edits.edited + (p.id to (ja.trim() to en.trim()))))
    }

    fun deletePart(p: Part) {
        if (p.custom) saveEdits(edits.copy(added = edits.added.filter { it.id != p.id }))
        else saveEdits(edits.copy(deleted = edits.deleted + p.id, edited = edits.edited - p.id))
        if (p.id in selected) set(selected - p.id)
        host.toast("「${p.ja}」を消したよ")
    }

    val editCount: Int get() = edits.added.size + edits.edited.size + edits.deleted.size
    fun resetEdits() { saveEdits(PartEdits()); host.toast("部品を最初の状態に戻したよ") }

    // ---------- 表示 ----------
    fun updateView(v: PartView) { view = v; host.prefs.edit().putInt("parts_view", v.ordinal).apply() }
    fun updateThumbStyle(s: ThumbStyle) { thumbStyle = s; host.prefs.edit().putString("thumb_style", s.id).apply() }

    /** 部品のサムネ（無ければ他のスタイル） */
    fun thumbOf(p: Part): File? { thumbsVersion; return thumbs.resolve(p.ja, thumbStyle)?.first }

    // ---------- サムネの取り込み（PC で作った .jpg） ----------
    fun importThumbsZip(uri: Uri) {
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { thumbs.importZip({ app.contentResolver.openInputStream(uri)!! }, app.cacheDir) }
                thumbsVersion++
                host.toast(importMessage(r))
            } catch (e: Throwable) { host.toast("取り込めなかったよ: ${e.message}") }
        }
    }

    fun importThumbsTree(uri: Uri) {
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) {
                    val root = DocumentFile.fromTreeUri(app, uri) ?: throw IllegalArgumentException("フォルダが開けなかったよ")
                    val counts = HashMap<ThumbStyle, Int>(); var skipped = 0
                    fun walk(d: DocumentFile, path: String, depth: Int) {
                        if (depth > 4) return
                        for (f in d.listFiles()) {
                            val name = f.name ?: continue
                            if (f.isDirectory) walk(f, "$path$name/", depth + 1)
                            else {
                                val st = runCatching { app.contentResolver.openInputStream(f.uri)!!.use { thumbs.importOne(path + name, it, app.cacheDir) } }.getOrNull()
                                if (st != null) counts[st] = (counts[st] ?: 0) + 1 else skipped++
                            }
                        }
                    }
                    // 選んだのが thumbs の親（Prompt Studio のデータフォルダ）なら thumbs の中から
                    val start = root.findFile("thumbs")?.takeIf { it.isDirectory } ?: root
                    walk(start, "", 0)
                    PartThumbs.ImportResult(counts, skipped)
                }
                thumbsVersion++
                host.toast(importMessage(r))
            } catch (e: Throwable) { host.toast("取り込めなかったよ: ${e.message}") }
        }
    }

    private fun importMessage(r: PartThumbs.ImportResult): String =
        if (r.total == 0) "サムネが見つからなかったよ（.jpg / .png が入ったフォルダか zip を選んでね）"
        else "サムネを ${r.total}枚 取り込んだよ（" + ThumbStyle.entries.joinToString("・") { "${it.ja}${r.imported[it] ?: 0}" } + "）"

    fun deleteThumb(p: Part, style: ThumbStyle = thumbStyle) { thumbs.delete(style, p.ja); thumbsVersion++; host.toast("「${p.ja}」の${style.ja}サムネを消したよ") }
    fun clearThumbs() { thumbs.clearAll(); thumbsVersion++; host.toast("部品のサムネを全部消したよ") }

    // ---------- サムネ自動生成（つないでいる ComfyUI で） ----------
    private fun overridesFile() = File(app.noBackupFilesDir, "thumb_base_prompts.json")
    private fun loadOverrides(): Map<String, String> = runCatching {
        val o = JSONObject(overridesFile().readText()); o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())

    fun setBaseOverride(key: String, text: String?) {
        baseOverrides = if (text.isNullOrBlank()) baseOverrides - key else baseOverrides + (key to text)
        runCatching { overridesFile().writeText(JSONObject(baseOverrides).toString()) }
    }

    fun baseFor(p: Part, style: ThumbStyle): String =
        PersonMeta.thumbCategory(p).let { tc -> baseOverrides[OutfitMeta.thumbBaseKey(tc, p.zone, p.layer, style)] ?: OutfitMeta.thumbBase(tc, p.zone, p.layer, style) }

    /** 生成の対象（順番どおり） */
    fun genTargets(c: ThumbGenConfig): List<Part> {
        c.single?.let { return listOf(it) }
        val cat = parts.firstOrNull { it.id == c.categoryId } ?: return emptyList()
        thumbsVersion
        val all = cat.allParts.filter { p ->
            p.aspect == null && p.en.isNotBlank() &&
                (c.slot == null || p.categoryId != "outfit" || OutfitSlot.of(p) == c.slot) &&
                (c.personSlot == null || p.personSlot == c.personSlot) &&
                (c.poseSlot == null || p.poseSlot == c.poseSlot) &&
                (!c.onlyMissing || !thumbs.has(c.style, p.ja))
        }
        return if (c.count > 0) all.take(c.count) else all
    }

    /** 1件ぶんのプロンプト（部品ごとに部位から構図を決めて、{part} に必ずその部品の英語を入れる） */
    fun promptFor(p: Part, style: ThumbStyle): Pair<String, String> {
        val pos = OutfitMeta.buildThumbPrompt(baseFor(p, style), p.en)
        val neg = listOf(host.form().negative.trim(), OutfitMeta.thumbExtraNegative(p.categoryId, style)).filter { it.isNotBlank() }.joinToString(", ")
        return pos to neg
    }

    fun startThumbGen(c: ThumbGenConfig) {
        if (gen.running) return
        val targets = genTargets(c)
        if (targets.isEmpty()) { host.toast(if (c.onlyMissing) "未作成の部品はもう無いよ" else "作る部品が無いよ"); return }
        genResults.clear()
        gen = ThumbGenState(running = true, total = targets.size, message = "はじめるよ…")
        genJob = scope.launch {
            var ok = 0
            try {
                val client = host.client()
                val f = host.form()
                for ((i, p) in targets.withIndex()) {
                    if (!isActive) break
                    val (pos, neg) = promptFor(p, c.style)
                    gen = gen.copy(done = i, current = p.ja, message = "${i + 1}/${targets.size}: 「${p.ja}」を作ってるよ…", lastPrompt = pos)
                    val params = GenParams(
                        prompt = pos, negative = neg, seed = c.seed, width = c.width, height = c.height,
                        ckpt = f.ckpt, steps = c.steps, cfg = null, sampler = null, scheduler = null,
                    )
                    var graph = Workflow.inject(host.graph(), host.mapping(), params, Instant.now())
                    if (c.previewOnly) graph = Workflow.toPreviewOnly(graph)
                    // 待ち・ダウンロード・縮小は IO スレッドで（画面を止めない）
                    val file = withContext(Dispatchers.IO) { runOne(client, graph) } ?: continue
                    try {
                        if (withContext(Dispatchers.IO) { thumbs.saveForPart(c.style, p.ja, file) }) {
                            ok++; thumbsVersion++
                            genResults.add(0, p.ja to thumbs.file(c.style, p.ja))
                        }
                    } finally { file.delete() }
                }
                gen = gen.copy(running = false, done = targets.size, current = "", message = "できたよ！サムネを${ok}枚保存したよ")
                host.toast("サムネを${ok}枚保存したよ")
            } catch (e: kotlinx.coroutines.CancellationException) {
                gen = gen.copy(running = false, current = "", message = "止めたよ（${ok}枚保存済み）")
            } catch (e: Throwable) {
                gen = gen.copy(running = false, current = "", message = "止まっちゃった: ${e.userMessage()}（${ok}枚保存済み）")
            }
        }
    }

    /** ComfyUI に1件送って、できた画像を一時ファイルに落とす（履歴をポーリング。プレビューは頼まない） */
    private suspend fun runOne(client: ComfyClient, graph: JSONObject): File? {
        val pid = client.queuePrompt(graph, "thumbs-" + UUID.randomUUID(), livePreview = false)
        genPromptId = pid
        val started = System.currentTimeMillis()
        while (true) {
            delay(POLL_MS)
            val h = runCatching { client.history(pid) }.getOrNull()?.optJSONObject(pid)
            if (h != null) {
                val st = h.optJSONObject("status")
                if (st?.optString("status_str") == "error") throw IllegalStateException("ComfyUI でエラーになったよ")
                if (st == null || st.optBoolean("completed", true)) {
                    val entry = HistoryParser.parseEntry(pid, h, includeTemp = true)
                    val ref = entry.images.firstOrNull() ?: return null
                    val tmp = File(app.cacheDir, "thumbgen_${System.nanoTime()}.img")
                    client.download(ref, tmp)
                    genPromptId = null
                    return tmp
                }
            }
            if (System.currentTimeMillis() - started > 15 * 60_000) throw IllegalStateException("時間がかかりすぎたよ")
        }
    }

    fun stopThumbGen() {
        val pid = genPromptId
        genJob?.cancel()
        scope.launch { runCatching { if (pid != null) host.client().interrupt(pid) } }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    companion object { var POLL_MS = 700L }
}
