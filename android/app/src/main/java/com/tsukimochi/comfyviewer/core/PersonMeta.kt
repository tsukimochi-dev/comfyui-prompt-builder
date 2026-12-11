package com.tsukimochi.comfyviewer.core

/** v3.2: 人物タブのボタンの行（髪 / 顔 / 体） */
enum class PersonRow(val ja: String) { HAIR("髪"), FACE("顔"), BODY("体") }

/**
 * v3.2: 人物タブの「枠」。服装の部位×レイヤーと同じように、ボタンで枠を選んでから部品を選ぶ。
 * - single = その枠は1つだけ（選び直すと入れ替わる）
 * - colorable = 部品ごとの色シート（色・トーンだけ）が使える
 * - group = その枠に部品を足すときの標準のグループ名
 */
enum class PersonSlot(val id: String, val ja: String, val row: PersonRow, val single: Boolean, val colorable: Boolean, val group: String,
    /** v3.3: 枠ボタンに ◯/● を出すか（髪色は色そのものの部品なので出さない） */
    val marked: Boolean = true) {
    HAIRSTYLE("hairstyle", "髪型", PersonRow.HAIR, false, true, "髪型"),
    BANGS("bangs", "前髪", PersonRow.HAIR, true, false, "前髪"),
    HAIR_COLOR("haircolor", "髪色", PersonRow.HAIR, false, false, "髪色"),
    FACE("face", "顔立ち", PersonRow.FACE, false, false, "顔立ち"),
    EYES("eyes", "目", PersonRow.FACE, false, true, "目"),
    EXPRESSION("expression", "表情", PersonRow.FACE, true, false, "表情"),
    GAZE("gaze", "視線", PersonRow.FACE, true, false, "視線"),
    MAKEUP("makeup", "メイク", PersonRow.FACE, false, false, "メイク"),
    AGE("age", "年齢", PersonRow.BODY, true, false, "年齢"),
    BODY("body", "体型", PersonRow.BODY, false, false, "体型"),
    SKIN("skin", "肌", PersonRow.BODY, false, true, "肌"),
    MOOD("mood", "雰囲気", PersonRow.BODY, false, false, "雰囲気・タイプ");

    val label: String get() = "${row.ja}・$ja"

    companion object {
        fun of(id: String?): PersonSlot? = entries.firstOrNull { it.id == id }
        fun inRow(r: PersonRow): List<PersonSlot> = entries.filter { it.row == r }
    }
}

/** 服装の枠ボタン・人物の枠ボタンの印 */
sealed interface SlotMarker {
    /** 何も選んでいない：印なし */
    data object None : SlotMarker
    /** 選んでいるけど色は付けていない：◯ */
    data object Hollow : SlotMarker
    /** 色を付けている：その色の ● */
    data class Filled(val argb: Long) : SlotMarker
}

object PersonMeta {
    const val PERSON = "person"
    const val EXPRESSION = "expression"

    private val BANGS_JA = Regex("前髪|バング|センターパート|センター分け")
    private val NOT_BANGS_JA = Regex("ボブ|ショート|ロング")
    private val SKIN_JA = Regex("肌|そばかす|ほくろ|日焼け")

    /**
     * 人物（＋旧「表情・視線」）の部品がどの枠に入るか。グループ名で決めて、
     * 髪型 → 前髪、体型 → 肌 だけは部品の名前でさらに分ける。知らないグループ名は文から推測（最後は「雰囲気」）。
     */
    fun slotOf(groupName: String, ja: String, en: String): PersonSlot = when (groupName.trim()) {
        "髪型", "ヘアスタイル" -> if (BANGS_JA.containsMatchIn(ja) && !NOT_BANGS_JA.containsMatchIn(ja)) PersonSlot.BANGS else PersonSlot.HAIRSTYLE
        "前髪" -> PersonSlot.BANGS
        "髪色", "ヘアカラー" -> PersonSlot.HAIR_COLOR
        "顔立ち", "顔" -> PersonSlot.FACE
        "目", "目元", "瞳" -> PersonSlot.EYES
        "メイク" -> PersonSlot.MAKEUP
        "表情" -> PersonSlot.EXPRESSION
        "視線" -> PersonSlot.GAZE
        "年齢" -> PersonSlot.AGE
        "体型", "体" -> if (SKIN_JA.containsMatchIn(ja)) PersonSlot.SKIN else PersonSlot.BODY
        "肌" -> PersonSlot.SKIN
        "雰囲気・タイプ", "雰囲気", "タイプ" -> PersonSlot.MOOD
        else -> infer("$groupName $ja", en)
    }

    private fun infer(ja: String, en: String): PersonSlot {
        val e = en.lowercase()
        return when {
            Regex("前髪|バング").containsMatchIn(ja) || Regex("\\bbangs\\b|\\bfringe\\b").containsMatchIn(e) -> PersonSlot.BANGS
            Regex("髪色|ブロンド|金髪|黒髪|茶髪").containsMatchIn(ja) || Regex("(blonde|black|brown|red|silver|pink|blue) hair").containsMatchIn(e) -> PersonSlot.HAIR_COLOR
            Regex("髪|ヘア|ポニー|ボブ|三つ編み|お団子").containsMatchIn(ja) || Regex("\\bhair|ponytail|braid|\\bbob\\b|\\bbun\\b").containsMatchIn(e) -> PersonSlot.HAIRSTYLE
            Regex("視線|目線|見る|見つめ|眺め").containsMatchIn(ja) || Regex("looking|gaz|glanc").containsMatchIn(e) -> PersonSlot.GAZE
            Regex("表情|笑|微笑|泣|怒|顔をする").containsMatchIn(ja) || Regex("smil|laugh|expression|pout|grin").containsMatchIn(e) -> PersonSlot.EXPRESSION
            Regex("瞳|目元|まつ毛|二重").containsMatchIn(ja) || Regex("\\beyes?\\b|eyelid|lashes").containsMatchIn(e) -> PersonSlot.EYES
            Regex("メイク|リップ|チーク|アイシャドウ").containsMatchIn(ja) || Regex("makeup|lipstick|blush|eyeshadow").containsMatchIn(e) -> PersonSlot.MAKEUP
            Regex("歳|代").containsMatchIn(ja) || Regex("years old|twenties|thirties|forties").containsMatchIn(e) -> PersonSlot.AGE
            Regex("肌|そばかす|ほくろ").containsMatchIn(ja) || Regex("\\bskin\\b|freckle|complexion").containsMatchIn(e) -> PersonSlot.SKIN
            Regex("体型|身長|体").containsMatchIn(ja) || Regex("figure|\\bbuild\\b|physique|\\bframe\\b").containsMatchIn(e) -> PersonSlot.BODY
            Regex("顔|輪郭|鼻|唇|眉").containsMatchIn(ja) || Regex("\\bface\\b|facial|jaw|cheek|nose|lips").containsMatchIn(e) -> PersonSlot.FACE
            else -> PersonSlot.MOOD
        }
    }

    /** その枠に部品を足すときのグループ名（同じグループのまま入るならそのグループ、そうでなければ枠の標準グループ） */
    fun addGroupFor(slot: PersonSlot, groupName: String): String =
        if (slotOf(groupName, "", "") == slot) groupName else slot.group

    // ---------------- 旧「表情・視線」タブ（expression）の引っ越し ----------------

    /** 旧 ID → 新 ID（"expression|表情|はにかむ顔" → "person|表情|はにかむ顔"、自作 "u|expression|…" → "u|person|…"） */
    fun migrateId(id: String): String = PoseMeta.migrateId(when { // v3.4: ポーズの引っ越し（仕草・動作、右腕・右手）も続けてかける
        id.startsWith("$EXPRESSION|") -> "$PERSON|" + id.removePrefix("$EXPRESSION|")
        id.startsWith("u|$EXPRESSION|") -> "u|$PERSON|" + id.removePrefix("u|$EXPRESSION|")
        else -> id
    })

    fun migrateIds(ids: Set<String>): Set<String> = ids.mapTo(LinkedHashSet()) { migrateId(it) }
    fun <V> migrateKeys(m: Map<String, V>): Map<String, V> = m.entries.associate { (k, v) -> migrateId(k) to v }

    fun migrateEdits(e: PartEdits): PartEdits = PartEdits(
        added = e.added.map { p ->
            when (p.categoryId) {
                EXPRESSION -> p.copy(id = migrateId(p.id), categoryId = PERSON)
                PoseMeta.GESTURE -> p.copy(id = migrateId(p.id), categoryId = PoseMeta.POSE, groupName = PoseMeta.migrateGroup(p.groupName))
                else -> p.copy(id = migrateId(p.id))
            }
        },
        edited = migrateKeys(e.edited),
        deleted = migrateIds(e.deleted),
    )

    /**
     * 読み込んだカテゴリの「表情・視線」を「人物」にまとめる（同梱でも、読み込んだテンプレートでも）。
     * 部品の ID は person|グループ|名前 に変わる（保存済みの選択は migrateId で引っ越し）。
     * 人物が無いテンプレートなら、表情・視線のカテゴリをそのまま「人物」にする。
     */
    fun mergeExpression(cats: List<PartCategory>): List<PartCategory> {
        val ex = cats.firstOrNull { it.id == EXPRESSION } ?: return cats
        val person = cats.firstOrNull { it.id == PERSON }
        fun moved(g: PartGroup) = g.copy(parts = g.parts.map { it.copy(id = migrateId(it.id), categoryId = PERSON) })
        if (person == null) {
            return cats.map { if (it.id == EXPRESSION) PartCategory(PERSON, "人物", "Person", true, it.groups.map(::moved)) else it }
        }
        val groups = person.groups.toMutableList()
        for (g in ex.groups.map(::moved)) {
            val i = groups.indexOfFirst { it.name == g.name }
            if (i < 0) { groups += g; continue }
            val used = groups[i].parts.map { it.id }.toHashSet()
            val extra = g.parts.map { p ->
                var id = p.id; var n = 2
                while (!used.add(id)) id = p.id + "#e${n++}"
                p.copy(id = id)
            }
            groups[i] = groups[i].copy(parts = groups[i].parts + extra)
        }
        val merged = person.copy(multi = true, groups = groups)
        return cats.filter { it.id != EXPRESSION }.map { if (it.id == PERSON) merged else it }
    }

    // ---------------- v3.3: 肌の色（服・髪の色とは別のパレット） ----------------

    /** 人の肌色 */
    val SKIN_HUMAN: List<StyleOption> = listOf(
        StyleOption("skin-porcelain", "陶器のような色白", "porcelain", 0xFFF7E6DC),
        StyleOption("skin-fair", "色白", "fair", 0xFFF1D3C0),
        StyleOption("skin-light", "明るい肌", "light", 0xFFE8C0A2),
        StyleOption("skin-natural", "ナチュラル", "natural medium-toned", 0xFFD6A27F),
        StyleOption("skin-olive", "オリーブ", "olive", 0xFFC09468),
        StyleOption("skin-tan", "小麦色", "tan", 0xFFB97A50),
        StyleOption("skin-brown", "褐色", "brown", 0xFF8D5A3B),
        StyleOption("skin-darkbrown", "ダークブラウン", "deep dark brown", 0xFF5A3825),
    )
    /** 人じゃない色（ファンタジー・人外） */
    val SKIN_OTHER: List<StyleOption> = listOf(
        StyleOption("skin-ashen", "青白い", "pale ashen", 0xFFDCE0E4),
        StyleOption("skin-gray", "グレー", "gray", 0xFF8E949A),
        StyleOption("skin-red", "赤", "red", 0xFFC8423A),
        StyleOption("skin-blue", "青", "blue", 0xFF4A78C8),
        StyleOption("skin-green", "緑", "green", 0xFF5C9E5A),
        StyleOption("skin-purple", "紫", "purple", 0xFF8A5CB8),
        StyleOption("skin-gold", "金色", "shimmering golden", 0xFFD8B04A),
        StyleOption("skin-silver", "銀色", "metallic silver", 0xFFBFC6CE),
    )
    val SKIN_COLORS: List<StyleOption> get() = SKIN_HUMAN + SKIN_OTHER
    fun skinColor(id: String?): StyleOption? = id?.let { i -> SKIN_COLORS.firstOrNull { it.id == i } }

    /**
     * 肌の部品に肌の色を付けた文。色は部品の後ろに「〜 skin」で足す（「肌の色だけ」の部品＝英語が skin のときは「blue skin」だけ）。
     * 例: "natural skin texture with subtle realistic detail" ＋ 青 → "natural skin texture with subtle realistic detail, blue skin"
     */
    fun applySkin(en: String, style: StyleMod?): String {
        val cleaned = en.trim().trimEnd('.', ',').trim()
        val c = skinColor(style?.color) ?: return cleaned
        val tail = "${c.en} skin"
        return if (cleaned.equals("skin", ignoreCase = true) || cleaned.isEmpty()) tail else "$cleaned, $tail"
    }

    /** applySkin の逆。"…, blue skin" / "blue skin" → (部品の英語 or "skin", 色 ID) */
    fun peelSkin(phrase: String): Pair<String, String>? {
        val n = phrase.trim()
        for (c in SKIN_COLORS.sortedByDescending { it.en.length }) {
            val tail = "${c.en} skin"
            if (n.equals(tail, ignoreCase = true)) return "skin" to c.id
            if (n.lowercase().endsWith(", " + tail.lowercase())) return n.dropLast(tail.length + 2).trim() to c.id
        }
        return null
    }

    /** 部品の文（色付き）：服・髪・瞳は前に色、肌は後ろに「〜 skin」 */
    fun phrase(p: Part, style: StyleMod?): String =
        if (p.personSlot == PersonSlot.SKIN) applySkin(p.en, style) else if (p.interSlot != null) SecondPerson.phrase(p, style) else OutfitMeta.applyStyle(p.en, if (styleable(p)) style else null)

    // ---------------- 枠ボタンの印 ----------------

    /**
     * 枠ボタンの印：何も選んでいなければ None、選んだ部品に色が付いていればその色の ●、色が無ければ ◯。
     * いくつも選べる枠は、後ろ（新しい方）から見て最初に色がある部品の色。
     */
    fun marker(chosen: List<Part>, styles: Map<String, StyleMod>): SlotMarker {
        if (chosen.isEmpty()) return SlotMarker.None
        // v3.3: ポーズの枠は印なし（v3.4: 髪色は色を付けられなくても「選んでる」の ◯ を出す＝marked は全部 true）
        if (chosen.all { it.personSlot?.marked == false || it.poseSlot != null }) return SlotMarker.None
        val argb = chosen.asReversed().filter { styleable(it) }.firstNotNullOfOrNull { p -> styles[p.id]?.color?.let { OutfitMeta.color(it) }?.let { it.argb ?: 0xFF888888 } }
        return if (argb != null) SlotMarker.Filled(argb) else SlotMarker.Hollow
    }

    /** サムネのベースを決めるカテゴリ（表情・視線は前と同じ顔のアップ。保存済みのベースの上書きもそのまま効く） */
    fun thumbCategory(p: Part): String =
        if (p.categoryId == PERSON && (p.personSlot == PersonSlot.EXPRESSION || p.personSlot == PersonSlot.GAZE)) EXPRESSION
        else PoseMeta.thumbCategory(p) ?: p.categoryId

    /** 色を付けられる部品か（服装は全部、人物は髪型・目・肌（肌は肌の色パレット）） */
    fun styleable(p: Part): Boolean = p.categoryId == "outfit" || p.personSlot?.colorable == true || SecondPerson.styleable(p)
}
