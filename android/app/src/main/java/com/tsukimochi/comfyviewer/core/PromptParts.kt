package com.tsukimochi.comfyviewer.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** プロンプト部品 1つ。ja は表示用、en はそのままプロンプトに入れる文 */
data class Part(
    val id: String,
    val categoryId: String,
    val groupName: String,
    val ja: String,
    val en: String,
    /** "4:5" など。これがある部品は文ではなく幅・高さを決める */
    val aspect: String? = null,
    /** 最初から選んでおく（品質の定番など） */
    val default: Boolean = false,
    /** 自分で追加した部品 */
    val custom: Boolean = false,
    /** 同梱の部品を自分で書き換えた */
    val edited: Boolean = false,
    /** 服装だけ：部位とレイヤー */
    val zone: Zone? = null,
    val layer: Layer? = null,
    /** v3.5: 2人目の小物など、色シートが使える部品（JSON の colorable） */
    val colorable: Boolean = false,
) {
    val slot: OutfitSlot? get() = if (categoryId == "outfit") OutfitSlot.of(this) else null
    /** v3.2: 人物だけ：髪・顔・体の枠 */
    val personSlot: PersonSlot? get() = if (categoryId == PersonMeta.PERSON) PersonMeta.slotOf(groupName, ja, en) else null
    /** v3.3: ポーズだけ：全身ポーズ・姿勢・動作・頭・首・腕・脚の枠 */
    val poseSlot: PoseSlot? get() = if (categoryId == PoseMeta.POSE && aspect == null) PoseMeta.slotOf(groupName, ja, en) else null
    /** v3.5: 2人目・関わりの 2人目の枠（旧「すべて」は null） */
    val interSlot: InterSlot? get() = SecondPerson.slotOf(this)
}

data class PartGroup(val name: String, val parts: List<Part>)

data class PartCategory(
    val id: String,
    val nameJa: String,
    val nameEn: String,
    /** false = このカテゴリから1つだけ */
    val multi: Boolean,
    val groups: List<PartGroup>,
) {
    val allParts: List<Part> get() = groups.flatMap { it.parts }
}

/** ユーザーが足した・書き換えた・消した部品（同梱の JSON とは別に保存） */
data class PartEdits(
    val added: List<Part> = emptyList(),
    val edited: Map<String, Pair<String, String>> = emptyMap(), // id -> (ja, en)
    val deleted: Set<String> = emptySet(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("added", JSONArray().apply {
            added.forEach { p ->
                put(JSONObject().put("id", p.id).put("category", p.categoryId).put("group", p.groupName).put("ja", p.ja).put("en", p.en))
            }
        })
        put("edited", JSONObject().apply { edited.forEach { (id, v) -> put(id, JSONObject().put("ja", v.first).put("en", v.second)) } })
        put("deleted", JSONArray().apply { deleted.forEach { put(it) } })
    }

    companion object {
        fun fromJson(o: JSONObject?): PartEdits {
            if (o == null) return PartEdits()
            val a = o.optJSONArray("added") ?: JSONArray()
            val added = (0 until a.length()).mapNotNull { i ->
                val x = a.optJSONObject(i) ?: return@mapNotNull null
                Part(x.optString("id"), x.optString("category"), x.optString("group"), x.optString("ja"), x.optString("en"), custom = true)
            }
            val e = o.optJSONObject("edited") ?: JSONObject()
            val edited = e.keys().asSequence().mapNotNull { k ->
                e.optJSONObject(k)?.let { k to (it.optString("ja") to it.optString("en")) }
            }.toMap()
            val d = o.optJSONArray("deleted") ?: JSONArray()
            return PartEdits(added, edited, (0 until d.length()).map { d.optString(it) }.toSet())
        }
    }
}

object PromptParts {
    /**
     * merged.json 形式（{categories:[{id,name_ja,name_en,multi,groups:[{name_ja,items:[{ja,en,aspect?,default?,zone?,layer?}]}]}]}）を読む。
     * Windows 版の書き出し JSON もこの形。ルートが配列や {template:{...}} でも受け付ける。
     * 服装（outfit）は Windows 版と同じく、部位×レイヤーの単体パーツを先頭に足して、同名の重複を外し、残りは部位を自動分類する。
     */
    fun parse(json: JSONObject, mergeModular: Boolean = true): List<PartCategory> {
        val cats = rootCategories(json) ?: return emptyList()
        // v3.2: 「表情・視線」は「人物」にまとめる
        // v3.4: 「仕草・動作」は「ポーズ」の動作の枠にまとめる
        return PoseMeta.mergeGesture(PersonMeta.mergeExpression(parseRaw(cats, mergeModular)))
    }

    private fun parseRaw(cats: JSONArray, mergeModular: Boolean): List<PartCategory> {
        return (0 until cats.length()).mapNotNull { ci ->
            val c = cats.optJSONObject(ci) ?: return@mapNotNull null
            val cid = c.optString("id").ifBlank { return@mapNotNull null }
            val groupsArr = c.optJSONArray("groups") ?: JSONArray()
            data class RG(val name: String, val items: List<JSONObject>, val modular: Boolean)
            val base = (0 until groupsArr.length()).mapNotNull { gi -> groupsArr.optJSONObject(gi) }.map { g ->
                val items = g.optJSONArray("items") ?: JSONArray()
                RG(g.optString("name_ja", "").ifBlank { "すべて" }, (0 until items.length()).mapNotNull { items.optJSONObject(it) }, false)
            }
            val rawGroups: List<RG> = if (cid == "outfit" && mergeModular) {
                val existing = base.map { it.name }.toSet()
                val modular = OutfitData.MODULAR_GROUPS.filter { it.name !in existing }.map { mg ->
                    RG(mg.name, mg.items.map { JSONObject().put("ja", it.ja).put("en", it.en).put("zone", it.zone.id).apply { it.layer?.let { l -> put("layer", l.id) } } }, true)
                }
                // 単体パーツと同名の部品（と旧「パンプス」）は外す。ただし単体パーツのグループそのもの（書き出し JSON）はそのまま
                modular + base.map { g ->
                    if (g.name in OutfitMeta.modularGroupSlot) g
                    else g.copy(items = g.items.filter { val j = it.optString("ja").trim(); j !in OutfitMeta.modularJa && j != "パンプス" })
                }
            } else base
            val groups = rawGroups.map { g ->
                val usedIds = HashSet<String>()
                val parts = g.items.mapNotNull { it ->
                    val ja = it.optString("ja").trim(); val en = it.optString("en").trim()
                    if (ja.isBlank() || en.isBlank()) return@mapNotNull null
                    var id = "$cid|${g.name}|$ja"
                    var n = 2
                    while (!usedIds.add(id)) id = "$cid|${g.name}|$ja#${n++}"
                    var zone = Zone.of(it.optStringOrNull("zone")); var layer = Layer.of(it.optStringOrNull("layer"))
                    if (cid == "outfit" && zone == null) {
                        val (z, l) = OutfitMeta.modularGroupSlot[g.name] ?: OutfitMeta.infer(g.name, ja, en)
                        zone = z; layer = l
                    }
                    Part(id, cid, g.name, ja, en,
                        aspect = it.optStringOrNull("aspect")?.takeIf { a -> a.isNotBlank() },
                        default = it.optBoolean("default", false), colorable = it.optBoolean("colorable", false), zone = zone, layer = if (zone?.hasLayers == true) layer ?: Layer.INNER else null)
                }
                PartGroup(g.name, parts)
            }
            PartCategory(cid, c.optString("name_ja", cid).ifBlank { cid }, c.optString("name_en", cid), c.optBoolean("multi", true), groups)
        }
    }

    private fun rootCategories(json: JSONObject): JSONArray? =
        json.optJSONArray("categories")
            ?: json.optJSONObject("template")?.optJSONArray("categories")
            ?: json.optJSONObject("parts")?.optJSONArray("categories")
            ?: json.optJSONArray("parts")

    /** テキストから読む（ルートが配列でもOK）。部品が1つも無ければ例外 */
    fun parseText(text: String, mergeModular: Boolean = true): List<PartCategory> {
        val t = text.removePrefix("\uFEFF").trim()
        val json = if (t.startsWith("[")) JSONObject().put("categories", JSONArray(t)) else JSONObject(t)
        val cats = parse(json, mergeModular)
        val n = cats.sumOf { it.allParts.size }
        require(n > 0) { "部品が1つも見つからなかったよ（merged.json と同じ形の JSON を選んでね）" }
        return cats
    }

    /** 服装のグループに足した部品の部位・レイヤー */
    fun slotForAdded(categoryId: String, group: String, ja: String, en: String): Pair<Zone?, Layer?> {
        if (categoryId != "outfit") return null to null
        val (z, l) = OutfitMeta.modularGroupSlot[group] ?: OutfitMeta.infer(group, ja, en)
        return z to (if (z.hasLayers) l ?: Layer.INNER else null)
    }

    /** 同梱の部品にユーザーの追加・編集・削除を重ねる */
    fun applyEdits(base: List<PartCategory>, edits: PartEdits): List<PartCategory> = base.map { c ->
        // v3.1: 同梱から無くなったグループ（服装の「色」「素材」など）に自分で足した部品は、同じ名前の新しいグループとして残す
        val known = c.groups.map { it.name }.toSet()
        val orphans = edits.added.filter { it.categoryId == c.id && it.groupName !in known && it.id !in edits.deleted }
            .groupBy { it.groupName }
            .map { (name, list) ->
                PartGroup(name, list.map { a ->
                    if (a.categoryId == "outfit" && a.zone == null) slotForAdded(a.categoryId, a.groupName, a.ja, a.en).let { (z, l) -> a.copy(zone = z, layer = l) } else a
                })
            }
        c.copy(groups = c.groups.map { g ->
            val mine = edits.added.filter { it.categoryId == c.id && it.groupName == g.name }.map { a ->
                if (a.categoryId == "outfit" && a.zone == null) slotForAdded(a.categoryId, a.groupName, a.ja, a.en).let { (z, l) -> a.copy(zone = z, layer = l) } else a
            }
            val parts = g.parts.filter { it.id !in edits.deleted }.map { p ->
                edits.edited[p.id]?.let { (ja, en) -> p.copy(ja = ja, en = en, edited = true) } ?: p
            } + mine.filter { it.id !in edits.deleted }
            g.copy(parts = parts)
        } + orphans)
    }

    fun defaultSelection(cats: List<PartCategory>): Set<String> =
        cats.flatMap { it.allParts }.filter { it.default }.map { it.id }.toSet()

    /**
     * 部品をタップしたときの選択の更新。
     * - multi=false のカテゴリは1つだけ（ポーズ・画風・場所など）
     * - 縦横比の部品（aspect あり）はカテゴリに関係なく1つだけ
     * - 服装の上半身・下半身は レイヤー（アウター/インナー/ベース）ごとに1つだけ
     */
    fun toggle(cats: List<PartCategory>, selected: Set<String>, part: Part): Set<String> {
        if (part.id in selected) return selected - part.id
        val cat = cats.firstOrNull { it.id == part.categoryId }
        var s = selected
        if (part.aspect != null) {
            val aspectIds = cats.flatMap { it.allParts }.filter { it.aspect != null }.map { it.id }.toSet()
            s = s - aspectIds
        } else if (cat != null && part.poseSlot != null) {
            // v3.3: ポーズは枠ごと（動作だけいくつでも。全身ポーズと動作は重ねられる）
            val ps = part.poseSlot!!
            if (ps.single) s = s - cat.allParts.filter { it.poseSlot == ps }.map { it.id }.toSet()
        } else if (cat != null && part.interSlot?.single == true) {
            // v3.5: 2人目の 相手・髪型・髪色・位置 は1つだけ
            val isl = part.interSlot
            s = s - cat.allParts.filter { it.interSlot == isl }.map { it.id }.toSet()
        } else if (cat != null && !cat.multi) {
            s = s - cat.allParts.filter { it.aspect == null }.map { it.id }.toSet()
        } else if (cat != null && part.categoryId == "outfit" && part.zone?.hasLayers == true) {
            s = s - cat.allParts.filter { it.zone == part.zone && it.layer == part.layer }.map { it.id }.toSet()
        } else if (cat != null && part.personSlot?.single == true) {
            // v3.2: 人物の 前髪・表情・視線・年齢 は枠ごとに1つ
            val ps = part.personSlot
            s = s - cat.allParts.filter { it.aspect == null && it.personSlot == ps }.map { it.id }.toSet()
        }
        return s + part.id
    }

    /** 選んだ部品の英文を、カテゴリ → 小分類 → 部品の順でつなぐ（縦横比の部品は文に入れない） */
    fun assemble(cats: List<PartCategory>, selected: Set<String>, separator: String = ", "): String =
        assemble(cats, selected, emptyMap(), emptySet(), "", separator)

    /**
     * 組み立て（Windows 版 assemblePrompt と同じ）。
     * - 一時OFF（disabled）の部品は入れない
     * - 服装は 全身 → 上半身アウター → インナー → 下半身 → ベース → 頭 → 足元 → 小物 の順にして、最初の服に wearing を付ける
     * - 部品ごとの色・柄などは英語の語順で前に付ける
     * - freeText（部品以外の文）は最後に
     */
    fun assemble(
        cats: List<PartCategory>, selected: Set<String>, styles: Map<String, StyleMod>,
        disabled: Set<String>, freeText: String, separator: String = ", ",
        /** v3.5: 「2人目を追加」が ON（OFF なら 2人目の部品は入れない＝今までと同じ） */
        secondPerson: Boolean = false,
    ): String {
        val tokens = ArrayList<String>()
        val second = if (secondPerson) cats.flatMap { it.allParts }.filter { it.id in selected && it.id !in disabled && it.interSlot != null } else emptyList()
        for (cat in cats) {
            var catParts = cat.allParts.filter { it.id in selected && it.id !in disabled && it.aspect == null && it.interSlot == null }
            if (second.isNotEmpty()) catParts = catParts.filterNot { it.categoryId == PersonMeta.PERSON && it.ja == SecondPerson.SOLO_JA }
            if (catParts.isEmpty()) continue
            if (cat.id == "outfit") catParts = catParts.sortedBy { OutfitMeta.sortOrder(it) } // 安定ソート
            if (cat.id == PoseMeta.POSE) catParts = PoseMeta.forPrompt(catParts) // v3.3: 姿勢 → 全身 → 動作 → 頭 → 腕 → 脚（くわしく優先）
            var wearingAdded = false
            for (p in catParts) {
                var phrase = PersonMeta.phrase(p, styles[p.id])
                if (phrase.isEmpty()) continue
                if (cat.id == "outfit" && !wearingAdded) {
                    if (!Regex("^wearing\\b", RegexOption.IGNORE_CASE).containsMatchIn(phrase) && p.zone != Zone.ACCESSORY) phrase = "wearing $phrase"
                    wearingAdded = true
                }
                tokens += phrase
            }
        }
        val base = tokens.joinToString(separator)
        val extra = freeText.trim()
        val first = when { extra.isEmpty() -> base; base.isEmpty() -> extra; else -> base + separator + extra }
        val block = SecondPerson.block(second, styles)
        if (block.isEmpty()) return first
        return if (first.isEmpty()) block else first.trimEnd().trimEnd('.', ',') + ". " + block
    }

    private fun norm(s: String) = s.trim().trimEnd('.', ',').trim().replace(Regex("\\s+"), " ").lowercase()

    data class Restored(val selected: Set<String>, val styles: Map<String, StyleMod>, val freeText: String, val matched: Int, val aspect: Part? = null)

    /**
     * 英語のプロンプトから部品を逆引き（Windows 版 reverseLookupParts ＋α）。
     * - 部品の英文にカンマが入っていても（「1人だけ」など）続きのかたまりで照合する
     * - 先頭の wearing や、色・柄などの修飾語をはがして服の部品に戻し、その修飾は StyleMod に戻す
     * - (word:1.2) の重みは外して照合（重みは使わない）
     * 一致しなかった部分は freeText に入れる。
     */
    fun reverseLookup(cats: List<PartCategory>, prompt: String): Restored {
        val all = cats.flatMap { it.allParts }.filter { it.aspect == null }
        val byEn = LinkedHashMap<String, Part>()
        all.forEach { p -> norm(p.en).takeIf { it.isNotEmpty() }?.let { k -> byEn.putIfAbsent(k, p) } }
        val maxTok = (all.maxOfOrNull { it.en.count { ch -> ch == ',' } + 1 } ?: 1) + 1 // v3.3: 肌の色「, blue skin」の分
        val skinByEn = all.filter { it.personSlot == PersonSlot.SKIN }.associateBy { norm(it.en) }
        val tokens = prompt.split(Regex(",\\s*|\\n+")).map { it.trim() }.filter { it.isNotEmpty() }.map { t ->
            Regex("^\\((.+):(\\d+(?:\\.\\d+)?)\\)$").find(t)?.groupValues?.get(1)?.trim() ?: t
        }
        fun match(phrase: String): Pair<Part, StyleMod?>? {
            val n = norm(phrase)
            byEn[n]?.let { return it to null }
            PersonMeta.peelSkin(n)?.let { (rest, color) -> skinByEn[norm(rest)]?.let { return it to StyleMod(color = color) } }
            val noWear = n.removePrefix("wearing ").trim()
            if (noWear != n) byEn[noWear]?.let { return it to null }
            val peeled = OutfitMeta.peelStyle(noWear) ?: return null
            for (cand in peeled.first) {
                val p = byEn[norm(cand)] ?: byEn["wearing " + norm(cand)]
                if (p != null && PersonMeta.styleable(p)) return p to peeled.second
            }
            return null
        }
        val selected = LinkedHashSet<String>(); val styles = LinkedHashMap<String, StyleMod>(); val left = ArrayList<String>()
        var matched = 0
        var i = 0
        while (i < tokens.size) {
            var hit: Pair<Part, StyleMod?>? = null; var len = 0
            for (l in minOf(maxTok, tokens.size - i) downTo 1) {
                hit = match(tokens.subList(i, i + l).joinToString(", "))
                if (hit != null) { len = l; break }
            }
            if (hit != null) {
                selected += hit.first.id; hit.second?.let { styles[hit.first.id] = it }; matched++; i += len
            } else { left += tokens[i]; i++ }
        }
        return Restored(selected, styles, left.joinToString(", "), matched)
    }

    /**
     * カテゴリの 🎲。そのカテゴリから選ばれていない部品を1つ選ぶ。
     * 1つだけのカテゴリは入れ替え、いくつでも選べるカテゴリは「最初から入っている部品（品質の定番・1人だけ等）」以外の選択を入れ替える。
     * 服装は部位×レイヤーのルールに従う。
     */
    fun pickRandom(
        cats: List<PartCategory>, selected: Set<String>, categoryId: String, rnd: kotlin.random.Random = kotlin.random.Random.Default,
        /** v3.2: 人物は今の枠（髪型など）の中だけで入れ替える */
        within: ((Part) -> Boolean)? = null,
    ): Pair<Set<String>, Part?> {
        val cat = cats.firstOrNull { it.id == categoryId } ?: return selected to null
        val candidates = cat.allParts.filter { it.aspect == null && !it.default && (within == null || within(it)) }
        if (candidates.isEmpty()) return selected to null
        val pool = candidates.filter { it.id !in selected }.ifEmpty { candidates }
        val picked = pool[rnd.nextInt(pool.size)]
        val cleared = selected - candidates.map { it.id }.toSet()
        return toggle(cats, cleared, picked) to picked
    }

    /** 選ばれている縦横比の部品 */
    fun selectedAspect(cats: List<PartCategory>, selected: Set<String>): Part? =
        cats.flatMap { it.allParts }.firstOrNull { it.id in selected && it.aspect != null }

    fun search(cats: List<PartCategory>, query: String): List<Part> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val words = q.split(Regex("\\s+"))
        return cats.flatMap { it.allParts }.filter { p ->
            val hay = (p.ja + " " + p.en + " " + p.groupName + " " + (p.slot?.label ?: "") + " " + (p.slot?.shortLabel ?: "") + " " + (p.personSlot?.label ?: "")).lowercase()
            words.all { hay.contains(it) }
        }
    }

    /**
     * "4:5" → 幅×高さ。Krea2 向けに面積を 1440×1920 くらいに合わせ、長辺は 1440〜1920 に収める。16の倍数。
     * ラベルに「縦」があれば縦長、「横」があれば横長になるように向きを直す（データの書き間違い対策）。
     */
    fun sizeForAspect(aspect: String, label: String = "", targetArea: Int = 1440 * 1920, minLong: Int = 1440, maxLong: Int = 1920): Pair<Int, Int>? {
        val m = Regex("^\\s*(\\d+(?:\\.\\d+)?)\\s*[:：x×]\\s*(\\d+(?:\\.\\d+)?)\\s*$").find(aspect) ?: return null
        var a = m.groupValues[1].toDouble(); var b = m.groupValues[2].toDouble()
        if (a <= 0 || b <= 0) return null
        val portraitLabel = label.contains("縦"); val landscapeLabel = label.contains("横")
        if ((portraitLabel && a > b) || (landscapeLabel && a < b)) { val t = a; a = b; b = t }
        val r = a / b // 幅 / 高さ
        var w = sqrt(targetArea * r); var h = sqrt(targetArea / r)
        val long = maxOf(w, h)
        val scale = when { long > maxLong -> maxLong / long; long < minLong -> minLong / long; else -> 1.0 }
        w *= scale; h *= scale
        fun r16(x: Double) = maxOf(64, (x / 16.0).roundToInt() * 16)
        return r16(w) to r16(h)
    }

    /** プロンプト欄に部品の文を足す */
    fun appendToPrompt(current: String, addition: String): String {
        if (addition.isBlank()) return current
        val c = current.trimEnd()
        if (c.isEmpty()) return addition
        val sep = if (c.endsWith(",") || c.endsWith("、") || c.endsWith(".") || c.endsWith("。")) " " else ", "
        return c + sep + addition
    }
}
