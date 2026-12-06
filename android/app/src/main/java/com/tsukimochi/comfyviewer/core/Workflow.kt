package com.tsukimochi.comfyviewer.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 生成パラメータ。null の項目はワークフローの値をそのまま使う。 */
data class GenParams(
    val prompt: String = "",
    val negative: String = "",
    val seed: Long = 0,
    val width: Int = 832,
    val height: Int = 1216,
    val ckpt: String? = null,
    val steps: Int? = null,
    val cfg: Double? = null,
    val sampler: String? = null,
    val scheduler: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("prompt", prompt); put("negative", negative); put("seed", seed)
        put("width", width); put("height", height)
        ckpt?.let { put("ckpt", it) }; steps?.let { put("steps", it) }
        cfg?.let { put("cfg", it) }; sampler?.let { put("sampler", it) }
        scheduler?.let { put("scheduler", it) }
    }

    companion object {
        fun fromJson(o: JSONObject?): GenParams? {
            if (o == null) return null
            return GenParams(
                prompt = o.optString("prompt", ""),
                negative = o.optString("negative", ""),
                seed = o.optLong("seed", 0),
                width = o.optInt("width", 0),
                height = o.optInt("height", 0),
                ckpt = o.optStringOrNull("ckpt"),
                steps = if (o.has("steps")) o.optInt("steps") else null,
                cfg = if (o.has("cfg")) o.optDouble("cfg") else null,
                sampler = o.optStringOrNull("sampler"),
                scheduler = o.optStringOrNull("scheduler"),
            )
        }
    }
}

internal fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key) else null

/** ワークフロー内の「ノードID + 入力名」 */
data class FieldRef(val nodeId: String, val input: String) {
    fun toJson() = JSONArray().put(nodeId).put(input)
    companion object {
        fun fromJson(a: JSONArray?): FieldRef? =
            if (a == null || a.length() < 2) null else FieldRef(a.getString(0), a.getString(1))
    }
}

/** アプリの各項目がワークフローのどこに入るかの対応表。 */
data class WorkflowMapping(
    val positive: FieldRef? = null,
    val negative: FieldRef? = null,
    val seed: FieldRef? = null,
    val steps: FieldRef? = null,
    val cfg: FieldRef? = null,
    val sampler: FieldRef? = null,
    val scheduler: FieldRef? = null,
    val width: FieldRef? = null,
    val height: FieldRef? = null,
    val ckpt: FieldRef? = null,
    val save: List<FieldRef> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        positive?.let { put("positive", it.toJson()) }
        negative?.let { put("negative", it.toJson()) }
        seed?.let { put("seed", it.toJson()) }
        steps?.let { put("steps", it.toJson()) }
        cfg?.let { put("cfg", it.toJson()) }
        sampler?.let { put("sampler", it.toJson()) }
        scheduler?.let { put("scheduler", it.toJson()) }
        width?.let { put("width", it.toJson()) }
        height?.let { put("height", it.toJson()) }
        ckpt?.let { put("ckpt", it.toJson()) }
        if (save.size == 1) put("save", save[0].toJson())
        else if (save.isNotEmpty()) put("save", JSONArray().apply { save.forEach { put(it.toJson()) } })
    }

    /** 設定画面に出す説明 */
    fun summary(): String = buildList {
        fun f(label: String, r: FieldRef?) = add("$label: " + (r?.let { "#${it.nodeId}.${it.input}" } ?: "（なし）"))
        f("プロンプト", positive); f("ネガティブ", negative); f("シード", seed)
        f("幅", width); f("高さ", height); f("モデル", ckpt)
        f("ステップ", steps); f("CFG", cfg); f("サンプラー", sampler); f("スケジューラ", scheduler)
        add("保存: " + if (save.isEmpty()) "（なし）" else save.joinToString { "#${it.nodeId}.${it.input}" })
    }.joinToString("\n")

    companion object {
        fun fromJson(o: JSONObject): WorkflowMapping {
            val saveAny = o.opt("save")
            val saves = when {
                saveAny is JSONArray && saveAny.length() > 0 && saveAny.opt(0) is JSONArray ->
                    (0 until saveAny.length()).mapNotNull { FieldRef.fromJson(saveAny.optJSONArray(it)) }
                saveAny is JSONArray -> listOfNotNull(FieldRef.fromJson(saveAny))
                else -> emptyList()
            }
            return WorkflowMapping(
                positive = FieldRef.fromJson(o.optJSONArray("positive")),
                negative = FieldRef.fromJson(o.optJSONArray("negative")),
                seed = FieldRef.fromJson(o.optJSONArray("seed")),
                steps = FieldRef.fromJson(o.optJSONArray("steps")),
                cfg = FieldRef.fromJson(o.optJSONArray("cfg")),
                sampler = FieldRef.fromJson(o.optJSONArray("sampler")),
                scheduler = FieldRef.fromJson(o.optJSONArray("scheduler")),
                width = FieldRef.fromJson(o.optJSONArray("width")),
                height = FieldRef.fromJson(o.optJSONArray("height")),
                ckpt = FieldRef.fromJson(o.optJSONArray("ckpt")),
                save = saves,
            )
        }
    }
}

class WorkflowFormatException(msg: String) : Exception(msg)

object Workflow {
    val JST: ZoneId = ZoneId.of("Asia/Tokyo")
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    private val SAMPLER_CLASSES = listOf("KSampler", "KSamplerAdvanced", "SamplerCustom", "SamplerCustomAdvanced")
    private val SAVE_CLASSES = setOf("SaveImage", "Image Save", "SaveImageWebsocket")

    fun jstDate(now: Instant): String = DATE_FMT.format(now.atZone(JST))

    /**
     * 生成時に SaveImage へ入れる filename_prefix。例: 2026-11-24/app → app_00001_.png
     * （v2 からプロンプトの中身はファイル名に入れない）
     */
    fun filenamePrefix(now: Instant): String = "${jstDate(now)}/app"

    /** UI形式（nodes/links）を誤って渡されたときなどにわかりやすく弾く */
    fun validateApiFormat(graph: JSONObject) {
        if (graph.has("nodes") && graph.has("links")) {
            throw WorkflowFormatException("これは UI 形式のワークフローみたい。ComfyUI のメニューから「Export (API)」で書き出したJSONを選んでね")
        }
        val keys = graph.keys().asSequence().toList()
        if (keys.isEmpty() || keys.none { graph.optJSONObject(it)?.has("class_type") == true }) {
            throw WorkflowFormatException("API形式のワークフローとして読めなかったよ（class_type を持つノードがない）")
        }
    }

    private fun node(graph: JSONObject, id: String?): JSONObject? = id?.let { graph.optJSONObject(it) }
    private fun inputs(graph: JSONObject, id: String?): JSONObject? = node(graph, id)?.optJSONObject("inputs")
    private fun classOf(graph: JSONObject, id: String?): String = node(graph, id)?.optString("class_type", "") ?: ""
    private fun linkTarget(v: Any?): String? =
        if (v is JSONArray && v.length() == 2 && v.opt(1) is Number) v.opt(0)?.toString() else null

    /** リンクをたどって、条件に合う入力を持つノードを探す（幅優先） */
    private fun findUpstream(graph: JSONObject, startId: String?, maxDepth: Int = 8, pred: (String, JSONObject) -> Boolean): String? {
        if (startId == null) return null
        val seen = HashSet<String>()
        var frontier = listOf(startId)
        repeat(maxDepth) {
            val next = ArrayList<String>()
            for (id in frontier) {
                if (!seen.add(id)) continue
                val inp = inputs(graph, id) ?: continue
                if (pred(id, inp)) return id
                for (k in inp.keys()) linkTarget(inp.opt(k))?.let { next.add(it) }
            }
            frontier = next
            if (frontier.isEmpty()) return null
        }
        return null
    }

    private fun textRef(graph: JSONObject, start: String?): FieldRef? {
        val id = findUpstream(graph, start) { _, inp ->
            inp.opt("text") is String || inp.opt("text_g") is String || inp.opt("prompt") is String
        } ?: return null
        val inp = inputs(graph, id)!!
        val key = listOf("text", "text_g", "prompt").first { inp.opt(it) is String }
        return FieldRef(id, key)
    }

    /** class_type からアプリの各項目の場所を自動で推定する */
    fun detectMapping(graph: JSONObject): WorkflowMapping {
        val ids = graph.keys().asSequence().toList().sortedWith(compareBy({ it.toIntOrNull() ?: Int.MAX_VALUE }, { it }))
        val samplerId = SAMPLER_CLASSES.firstNotNullOfOrNull { cls -> ids.firstOrNull { classOf(graph, it) == cls } }
            ?: ids.firstOrNull { val i = inputs(graph, it); i != null && i.has("positive") && i.has("negative") }
        val sIn = inputs(graph, samplerId)

        fun direct(key: String): FieldRef? =
            if (sIn != null && sIn.has(key) && linkTarget(sIn.opt(key)) == null) FieldRef(samplerId!!, key) else null

        // ガイダー経由(SamplerCustomAdvanced)にも一応対応
        val guiderId = linkTarget(sIn?.opt("guider"))
        val condSource = if (sIn?.has("positive") == true) samplerId else guiderId
        val condIn = inputs(graph, condSource)
        val positive = textRef(graph, linkTarget(condIn?.opt("positive")) ?: linkTarget(condIn?.opt("conditioning")))
        val negative = textRef(graph, linkTarget(condIn?.opt("negative")))

        val seed = direct("seed") ?: direct("noise_seed") ?: run {
            val src = linkTarget(sIn?.opt("seed")) ?: linkTarget(sIn?.opt("noise_seed")) ?: linkTarget(sIn?.opt("noise"))
            findUpstream(graph, src) { _, inp ->
                (inp.opt("seed") ?: inp.opt("noise_seed") ?: inp.opt("value")) is Number
            }?.let { id ->
                val inp = inputs(graph, id)!!
                FieldRef(id, listOf("seed", "noise_seed", "value").first { inp.opt(it) is Number })
            }
        }

        val latentId = findUpstream(graph, linkTarget(sIn?.opt("latent_image"))) { _, inp ->
            inp.opt("width") is Number && inp.opt("height") is Number
        }
        val modelStart = linkTarget(sIn?.opt("model")) ?: linkTarget(inputs(graph, guiderId)?.opt("model"))
        val ckptId = findUpstream(graph, modelStart) { _, inp -> inp.opt("ckpt_name") is String }
            ?: ids.firstOrNull { classOf(graph, it) == "CheckpointLoaderSimple" }

        val saves = ids.filter { classOf(graph, it) in SAVE_CLASSES && inputs(graph, it)?.opt("filename_prefix") is String }
            .map { FieldRef(it, "filename_prefix") }

        return WorkflowMapping(
            positive = positive,
            negative = negative,
            seed = seed,
            steps = direct("steps"),
            cfg = direct("cfg"),
            sampler = direct("sampler_name"),
            scheduler = direct("scheduler"),
            width = latentId?.let { FieldRef(it, "width") },
            height = latentId?.let { FieldRef(it, "height") },
            ckpt = ckptId?.let { FieldRef(it, "ckpt_name") },
            save = saves,
        )
    }

    private fun set(graph: JSONObject, ref: FieldRef?, value: Any?) {
        if (ref == null || value == null) return
        val inp = inputs(graph, ref.nodeId) ?: throw WorkflowFormatException("ワークフローにノード #${ref.nodeId} がないよ")
        // 同じ値なら触らない（cfg 1 → 1.0 のような書き換えもしない）
        val cur = inp.opt(ref.input)
        if (cur is Number && value is Number && cur.toDouble() == value.toDouble()) return
        if (cur == value) return
        inp.put(ref.input, value)
    }

    /** ステップ・サンプラー等が入っているノードの class_type（選択肢を /object_info から取るのに使う） */
    fun samplerClass(graph: JSONObject, mapping: WorkflowMapping): String? =
        (mapping.sampler ?: mapping.steps ?: mapping.cfg)?.let { classOf(graph, it.nodeId) }?.takeIf { it.isNotEmpty() }

    private fun get(graph: JSONObject, ref: FieldRef?): Any? {
        if (ref == null) return null
        val v = inputs(graph, ref.nodeId)?.opt(ref.input)
        return if (v == null || v == JSONObject.NULL || linkTarget(v) != null) null else v
    }

    /** テンプレートをコピーして値を差し込み、/prompt に投げられるグラフを返す（元は変更しない） */
    fun inject(template: JSONObject, mapping: WorkflowMapping, p: GenParams, now: Instant): JSONObject {
        val g = JSONObject(template.toString())
        set(g, mapping.positive, p.prompt)
        set(g, mapping.negative, p.negative)
        set(g, mapping.seed, p.seed)
        set(g, mapping.width, p.width)
        set(g, mapping.height, p.height)
        if (!p.ckpt.isNullOrBlank()) set(g, mapping.ckpt, p.ckpt)
        set(g, mapping.steps, p.steps)
        set(g, mapping.cfg, p.cfg)
        if (!p.sampler.isNullOrBlank()) set(g, mapping.sampler, p.sampler)
        if (!p.scheduler.isNullOrBlank()) set(g, mapping.scheduler, p.scheduler)
        val prefix = filenamePrefix(now)
        mapping.save.forEach { set(g, it, prefix) }
        return g
    }

    /**
     * SaveImage を PreviewImage に差し替える（サムネ作りなどで ComfyUI の output フォルダを汚さない）。
     * PreviewImage は temp フォルダに出て、ComfyUI を再起動すると消える。
     */
    fun toPreviewOnly(graph: JSONObject): JSONObject {
        val g = JSONObject(graph.toString())
        g.keys().asSequence().toList().forEach { id ->
            val n = g.optJSONObject(id) ?: return@forEach
            if (n.optString("class_type") == "SaveImage") {
                n.put("class_type", "PreviewImage")
                n.optJSONObject("inputs")?.remove("filename_prefix")
                n.optJSONObject("_meta")?.put("title", "Preview Image")
            }
        }
        return g
    }

    /** グラフから生成パラメータを読み出す（履歴の表示・描き直し用） */
    fun extractParams(graph: JSONObject, mapping: WorkflowMapping = detectMapping(graph)): GenParams {
        fun num(r: FieldRef?) = get(graph, r) as? Number
        return GenParams(
            prompt = get(graph, mapping.positive) as? String ?: "",
            negative = get(graph, mapping.negative) as? String ?: "",
            seed = num(mapping.seed)?.toLong() ?: 0,
            width = num(mapping.width)?.toInt() ?: 0,
            height = num(mapping.height)?.toInt() ?: 0,
            ckpt = get(graph, mapping.ckpt) as? String,
            steps = num(mapping.steps)?.toInt(),
            cfg = num(mapping.cfg)?.toDouble(),
            sampler = get(graph, mapping.sampler) as? String,
            scheduler = get(graph, mapping.scheduler) as? String,
        )
    }
}
