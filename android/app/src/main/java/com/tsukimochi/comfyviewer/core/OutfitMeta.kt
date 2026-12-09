package com.tsukimochi.comfyviewer.core

import org.json.JSONObject

/** 服の部位（Windows 版 Prompt Studio の BodyZone と同じ） */
enum class Zone(val id: String, val ja: String) {
    HEAD("head", "頭"), UPPER("upper", "上半身"), LOWER("lower", "下半身"),
    FEET("feet", "脚"), FULL("full", "全身コーデ"), ACCESSORY("accessory", "小物");

    val hasLayers: Boolean get() = this == UPPER || this == LOWER

    companion object { fun of(s: String?): Zone? = entries.firstOrNull { it.id == s } }
}

/** 上半身・下半身の3レイヤー */
enum class Layer(val id: String, val ja: String) {
    OUTER("outer", "アウター"), INNER("inner", "インナー"), BASE("base", "ベース");

    companion object {
        /** 昔の書き出しの "underwear" は "base" として読む */
        fun of(s: String?): Layer? = entries.firstOrNull { it.id == s } ?: if (s == "underwear") BASE else null
    }
}

/** 服の「枠」：部位（＋レイヤー）。上半身・下半身はレイヤーごとに1つだけ選べる */
data class OutfitSlot(val zone: Zone, val layer: Layer? = null) {
    val label: String get() = if (layer != null) "${zone.ja}・${layer.ja}" else zone.ja
    val shortLabel: String get() = when {
        layer != null -> (if (zone == Zone.UPPER) "上" else "下") + "・" + layer.ja
        zone == Zone.FEET -> "足元"
        zone == Zone.FULL -> "全身"
        zone == Zone.ACCESSORY -> "小物"
        else -> zone.ja
    }
    val key: String get() = zone.id + (layer?.let { "-" + it.id } ?: "")

    companion object {
        /** バッジに並べる順番 */
        val ALL: List<OutfitSlot> = listOf(
            OutfitSlot(Zone.HEAD),
            OutfitSlot(Zone.UPPER, Layer.OUTER), OutfitSlot(Zone.UPPER, Layer.INNER), OutfitSlot(Zone.UPPER, Layer.BASE),
            OutfitSlot(Zone.LOWER, Layer.OUTER), OutfitSlot(Zone.LOWER, Layer.INNER), OutfitSlot(Zone.LOWER, Layer.BASE),
            OutfitSlot(Zone.FEET), OutfitSlot(Zone.FULL), OutfitSlot(Zone.ACCESSORY),
        )
        fun of(p: Part): OutfitSlot {
            val z = p.zone ?: Zone.FULL
            return OutfitSlot(z, if (z.hasLayers) (p.layer ?: Layer.INNER) else null)
        }
    }
}

data class StyleOption(val id: String, val ja: String, val en: String, val argb: Long? = null)
data class RawItem(val ja: String, val en: String, val zone: Zone, val layer: Layer? = null)
data class RawGroup(val name: String, val items: List<RawItem>)

/** 部品ごとの 色・トーン・柄・透け感・素材（id で持つ） */
data class StyleMod(
    val color: String? = null,
    val tone: String? = null,
    val pattern: String? = null,
    val sheer: String? = null,
    val material: String? = null,
) {
    val isEmpty: Boolean get() = color == null && tone == null && pattern == null && sheer == null && material == null

    /** 「くすみピンク・花柄」みたいな短い日本語 */
    fun labelJa(): String = listOfNotNull(
        sheer?.let { OutfitMeta.sheer(it)?.ja },
        (tone?.let { OutfitMeta.tone(it)?.ja } ?: "") + (color?.let { OutfitMeta.color(it)?.ja } ?: ""),
        pattern?.let { OutfitMeta.pattern(it)?.ja },
        material?.let { OutfitMeta.material(it)?.ja },
    ).filter { it.isNotBlank() }.joinToString("・")

    fun toJson(): JSONObject = JSONObject().apply {
        color?.let { put("color", it) }; tone?.let { put("tone", it) }; pattern?.let { put("pattern", it) }
        sheer?.let { put("sheer", it) }; material?.let { put("material", it) }
    }

    companion object {
        fun fromJson(o: JSONObject?): StyleMod? {
            if (o == null) return null
            fun s(k: String) = o.optString(k, "").takeIf { it.isNotBlank() }
            return StyleMod(s("color"), s("tone"), s("pattern"), s("sheer"), s("material")).takeIf { !it.isEmpty }
        }
    }
}

/** サムネのスタイル（Windows 版のフォルダ thumbs/ thumbs/mannequin/ thumbs/item/ と同じ） */
enum class ThumbStyle(val id: String, val ja: String, val folder: String) {
    PERSON("person", "人物", ""), MANNEQUIN("mannequin", "マネキン", "mannequin"), ITEM("item", "単体", "item");

    /** 未作成のときに見に行く順番（Windows 版と同じ優先度） */
    val fallbackOrder: List<ThumbStyle> get() = when (this) {
        PERSON -> listOf(PERSON, MANNEQUIN, ITEM)
        MANNEQUIN -> listOf(MANNEQUIN, PERSON, ITEM)
        ITEM -> listOf(ITEM, PERSON, MANNEQUIN)
    }

    companion object { fun of(s: String?): ThumbStyle = entries.firstOrNull { it.id == s } ?: PERSON }
}

object OutfitMeta {
    val COLORS get() = OutfitData.COLORS
    val TONES get() = OutfitData.TONES
    val PATTERNS get() = OutfitData.PATTERNS
    val SHEERS get() = OutfitData.SHEERS
    val MATERIALS get() = OutfitData.MATERIALS

    /** 服・髪の色。v3.3: 肌の色（skin-…）もここで引ける（印・ラベル用） */
    fun color(id: String) = COLORS.firstOrNull { it.id == id } ?: PersonMeta.skinColor(id)
    fun tone(id: String) = TONES.firstOrNull { it.id == id }
    fun pattern(id: String) = PATTERNS.firstOrNull { it.id == id }
    fun sheer(id: String) = SHEERS.firstOrNull { it.id == id }
    fun material(id: String) = MATERIALS.firstOrNull { it.id == id }

    /** 単体パーツのグループ名 → 部位・レイヤー（書き出し JSON を読み直すとき用） */
    val modularGroupSlot: Map<String, Pair<Zone, Layer?>> by lazy {
        OutfitData.MODULAR_GROUPS.associate { g -> g.name to (g.items.first().zone to g.items.first().layer) }
    }
    val modularJa: Set<String> by lazy { OutfitData.MODULAR_GROUPS.flatMap { g -> g.items.map { it.ja.trim() } }.toSet() }

    /**
     * 既存の服装部品を部位・レイヤーへ自動分類（Windows 版 inferOutfitMeta の移植）。
     * 上下にまたがるコーデ（「〜と〜」「上下」「セットアップ」等）は全身コーデへ。
     * Windows 版との違い：「ブラウス」が別の分類に、"that" が "hat" に当たらないようにした。
     */
    fun infer(groupName: String, ja: String, en: String): Pair<Zone, Layer?> {
        val text = "$groupName $ja $en".lowercase()
        if (groupName == "色" || groupName == "素材") return Zone.ACCESSORY to null
        if (Regex("(.+と.+)|(上下)|(セット)|(コーデ)|(ワンピ)|(ドレス)|(パジャマ)|(部屋着)|(ルームウェア)|(浴衣)|(着物)|(スーツ)|(メイド)|(シスター)|(キャビンアテンダント)|(巫女)|(セーラー服)").containsMatchIn(ja)) {
            if (!ja.contains("と") && Regex("(シャツ|ブラウス)$").containsMatchIn(ja)) return Zone.UPPER to Layer.INNER
            return Zone.FULL to null
        }
        if (Regex("帽|ベレー|カチューシャ|ヘア|リボン|メガネ|眼鏡|サングラス|イヤリング|ピアス|ヘッドホン|\\bhats?\\b|beret|glasses|hairpin").containsMatchIn(text)) return Zone.HEAD to null
        if (Regex("靴|ブーツ|スニーカー|ローファー|パンプス|サンダル|ソックス|ニーハイ|タイツ|ストッキング|裸足|socks|stockings|tights|boots|shoes|sneakers").containsMatchIn(text)) return Zone.FEET to null
        if (Regex("キャミ|camisole").containsMatchIn(text)) return Zone.UPPER to Layer.BASE
        if (Regex("ペチコート|petticoat|スパッツ").containsMatchIn(text)) return Zone.LOWER to Layer.BASE
        if (Regex("コート|ジャケット|カーディガン|パーカー|羽織り|ブレザー|ボレロ|ベスト|coat|jacket|cardigan|hoodie|blazer").containsMatchIn(text)) return Zone.UPPER to Layer.OUTER
        if (Regex("エプロン|apron|腰巻き").containsMatchIn(text)) return Zone.LOWER to Layer.OUTER
        if (Regex("スカート|ズボン|パンツ|デニム|ジーンズ|レギンス|スラックス|skirt|pants|jeans|trousers|shorts|leggings").containsMatchIn(text)) return Zone.LOWER to Layer.INNER
        if (Regex("シャツ|ブラウス|ニット|セーター|トップス|カットソー|スウェット|shirt|blouse|sweater|knit|\\btops?\\b").containsMatchIn(text)) return Zone.UPPER to Layer.INNER
        if (groupName == "アクセサリー") return Zone.ACCESSORY to null
        return Zone.FULL to null
    }

    /** 服装をプロンプトに並べる順（全身 → 上半身 → 下半身 → ベース → 頭 → 足元 → 小物） */
    fun sortOrder(p: Part): Int {
        val z = p.zone ?: Zone.FULL
        val l = p.layer
        return when {
            z == Zone.FULL -> 10
            z == Zone.UPPER && l == Layer.OUTER -> 20
            z == Zone.UPPER && l == Layer.INNER -> 25
            z == Zone.LOWER && l == Layer.OUTER -> 30
            z == Zone.LOWER && l == Layer.INNER -> 35
            z == Zone.UPPER && l == Layer.BASE -> 40
            z == Zone.LOWER && l == Layer.BASE -> 45
            z == Zone.HEAD -> 50
            z == Zone.FEET -> 55
            else -> 60
        }
    }

    private fun vowel(s: String) = s.firstOrNull()?.lowercaseChar() in setOf('a', 'e', 'i', 'o', 'u')

    /**
     * 部品の英語に 透け感・トーン・色・柄・素材 を自然な語順で入れる（Windows 版 applyStyleToPhrase の移植）。
     * 語順: [透け感] [トーン 色] [柄] [素材] [部品]
     */
    fun applyStyle(en: String, style: StyleMod?): String {
        val cleaned = en.trim().trimEnd('.', ',').trim()
        if (style == null || style.isEmpty || cleaned.isEmpty()) return cleaned
        val lower = cleaned.lowercase()
        val mods = ArrayList<String>()
        val sheerEn = style.sheer?.let { sheer(it)?.en }
        val toneEn = style.tone?.let { tone(it)?.en }
        val colorEn = style.color?.let { color(it)?.en }
        val patternEn = style.pattern?.let { pattern(it)?.en }
        val materialEn = style.material?.let { material(it)?.en }
        if (sheerEn != null && !lower.contains(sheerEn.lowercase())) mods += sheerEn
        if (colorEn != null) {
            val cp = if (toneEn != null && !colorEn.lowercase().startsWith(toneEn.lowercase())) "$toneEn $colorEn" else colorEn
            if (!lower.contains(colorEn.lowercase())) mods += cp
        } else if (toneEn != null) mods += toneEn
        if (patternEn != null && !lower.contains(patternEn.lowercase())) mods += patternEn
        if (materialEn != null && !lower.contains(materialEn.lowercase())) mods += materialEn
        if (mods.isEmpty()) return cleaned
        val prefix = mods.joinToString(" ")
        val article = if (vowel(prefix)) "an" else "a"
        Regex("^(wearing\\s+(?:a|an)\\s+)(.+)$", RegexOption.IGNORE_CASE).find(cleaned)?.let {
            return "wearing $article $prefix ${it.groupValues[2]}"
        }
        if (Regex("^(a|an)\\s+", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)) {
            return "$article $prefix ${cleaned.replace(Regex("^(a|an)\\s+", RegexOption.IGNORE_CASE), "")}"
        }
        return "$prefix $cleaned"
    }

    /**
     * applyStyle の逆。先頭の修飾語をはがして (残り, StyleMod) を返す。修飾語が無ければ null。
     * "a pastel pink floral lace blouse" → ("a blouse" / "blouse", {tone=pastel, color=pink, pattern=floral, material=lace})
     */
    fun peelStyle(phrase: String): Pair<List<String>, StyleMod>? {
        var s = phrase.trim()
        var article: String? = null
        Regex("^(a|an)\\s+", RegexOption.IGNORE_CASE).find(s)?.let { article = it.value.trim(); s = s.substring(it.value.length) }
        fun take(options: List<StyleOption>): StyleOption? {
            val hit = options.sortedByDescending { it.en.length }.firstOrNull { o ->
                s.lowercase().startsWith(o.en.lowercase() + " ")
            } ?: return null
            s = s.substring(hit.en.length).trimStart()
            return hit
        }
        val sh = take(SHEERS)
        var col = take(COLORS)
        var tn: StyleOption? = null
        if (col == null) { tn = take(TONES); col = take(COLORS) }
        val pt = take(PATTERNS)
        val mt = take(MATERIALS)
        val mod = StyleMod(col?.id, tn?.id, pt?.id, sh?.id, mt?.id)
        if (mod.isEmpty || s.isBlank()) return null
        val rest = s.trim()
        // 元の部品が "a blouse" か "blouse" かは分からないので両方ためす
        val candidates = listOf(rest, "a $rest", "an $rest")
        return candidates to mod
    }

    // ---------------- サムネ自動生成のベースプロンプト ----------------

    /** 単体（物撮り）のときに足すネガティブ */
    const val ITEM_NEGATIVE = "person, human, model, body, face, hands, mannequin"
    /** 人のいない風景のときに足すネガティブ */
    const val NO_PERSON_NEGATIVE = "person, people, human, woman, man, figure"

    private const val STUDIO = "clean neutral light gray studio background, soft even lighting"

    /** このカテゴリで「単体」スタイルが意味を持つか（物があるカテゴリだけ） */
    fun itemStyleApplies(categoryId: String): Boolean = categoryId == "outfit" || categoryId == "props"

    /**
     * 部品1つぶんのサムネ用ベースプロンプト（{part} に部品の英語が入る）。
     * Windows 版はグループ単位でベースを決めていたので「全部」で回すと上半身の部品に下半身用の構図が使われることがあった。
     * こちらは部品ごとに、その部品の部位・レイヤーから決める。
     */
    fun thumbBase(categoryId: String, zone: Zone?, layer: Layer?, style: ThumbStyle): String {
        val s = if (style == ThumbStyle.ITEM && !itemStyleApplies(categoryId)) ThumbStyle.MANNEQUIN else style
        if (s == ThumbStyle.ITEM) {
            return if (categoryId == "outfit" && zone != Zone.ACCESSORY)
                "flat lay photograph of {part} laid flat on a clean surface, empty garment only, top-down view, soft even lighting"
            else "product catalog photograph of {part}, centered on a clean neutral light gray background, sharp details, soft even studio lighting, no person"
        }
        when (categoryId) {
            // ポーズ・仕草は人ではなく 3D マネキンで形だけ見せる
            "pose" -> return "a simple articulated gray 3D artist mannequin figure, {part}, full body view from head to toe, $STUDIO, clear joint lines and silhouette"
            "gesture" -> return "a simple articulated gray 3D artist mannequin figure, {part}, upper body view, $STUDIO, clear joint lines"
            // v3.3: ポーズの 頭・首・腕 は上半身のマネキンで
            "pose_upper" -> return "a simple articulated gray 3D artist mannequin figure, {part}, upper body view from the waist up, $STUDIO, clear joint lines"
            "location" -> return "wide scenic photograph of {part}, no people, empty scene, natural lighting"
            "season" -> return "scenic outdoor landscape of a quiet Japanese town street and open sky, {part}, no people, atmospheric weather and season reference photo"
            "expression" -> return "close-up face portrait of an adult Japanese woman, {part}, $STUDIO"
            "light" -> return "{part}, a quiet room with a window and a simple white ceramic bust on a table, lighting and mood reference photo, no people"
            "color_palette" -> return "aesthetic still life composition of ceramic vases and draped fabric on a table, {part}, color palette reference, no people"
            "props" -> return "product catalog photograph of {part}, centered on a clean neutral light gray studio background, sharp details, no people"
            "effects" -> return "atmospheric visual scene showcasing {part}, clean simple dark backdrop to highlight the effect, no people"
        }
        if (s == ThumbStyle.MANNEQUIN) {
            if (categoryId == "outfit") return when (zone) {
                Zone.UPPER -> "upper body torso mannequin wearing {part}, cropped at the waist, centered studio catalog photo, $STUDIO"
                Zone.LOWER -> "lower body mannequin wearing {part}, from the waist down to the ankles, centered studio catalog photo, $STUDIO"
                Zone.HEAD -> "a simple gray 3D mannequin head wearing {part}, centered with headroom, $STUDIO"
                Zone.FEET -> "lower legs and feet of a simple gray 3D mannequin wearing {part}, full feet visible, $STUDIO"
                Zone.ACCESSORY -> "a fashion retail mannequin torso with {part}, centered studio catalog photo, $STUDIO"
                else -> "a full-body fashion retail mannequin wearing {part}, centered studio catalog photo, $STUDIO"
            }
            if (categoryId == "composition") return "a simple articulated gray 3D artist mannequin figure, {part}, $STUDIO"
        }
        return when (categoryId) {
            "art_style" -> "{part}, an adult Japanese woman standing in a sunlit park with trees, upper body portrait"
            "person" -> "upper body portrait of an adult Japanese woman, {part}, simple plain white t-shirt, $STUDIO"
            "composition" -> "{part}, an adult Japanese woman wearing a simple white t-shirt and jeans standing in a quiet studio room, camera framing reference"
            "interaction" -> "an adult Japanese woman, {part}, casual everyday outfit, natural daylight"
            "quality" -> "portrait of an adult Japanese woman, {part}, natural soft daylight"
            "outfit" -> when (zone) {
                Zone.UPPER -> "waist-up fashion catalog photo of an adult Japanese woman wearing {part}, cropped at the waist, centered, $STUDIO"
                Zone.LOWER -> "lower body fashion catalog photo of an adult Japanese woman wearing {part}, from the waist down to the ankles, centered, $STUDIO"
                Zone.HEAD -> "head and shoulders portrait of an adult Japanese woman wearing {part}, full head visible with headroom, $STUDIO"
                Zone.FEET -> "lower legs and feet of an adult Japanese woman wearing {part}, full feet visible, $STUDIO"
                Zone.ACCESSORY -> "upper body fashion catalog photo of an adult Japanese woman with {part}, centered, $STUDIO"
                else -> "full body fashion catalog photo from head to toe of an adult Japanese woman wearing {part}, standing straight facing camera, $STUDIO"
            }
            else -> "{part}, $STUDIO"
        }
    }

    /** ベースプロンプトの上書き保存用キー（スタイル・カテゴリ・部位ごと） */
    fun thumbBaseKey(categoryId: String, zone: Zone?, layer: Layer?, style: ThumbStyle): String {
        val slot = if (categoryId == "outfit") (zone?.id ?: "full") + (layer?.let { "-" + it.id } ?: "") else ""
        return "${style.id}|$categoryId|$slot"
    }

    /** {part} に部品の英語を入れる。{part} が無いテンプレートなら先頭に付ける。部品の英語が空なら例外 */
    fun buildThumbPrompt(template: String, partEn: String): String {
        val p = partEn.trim().trimEnd('.', ',').trim()
        require(p.isNotEmpty()) { "部品の英語が空だよ" }
        val t = template.trim()
        if (t.isEmpty()) return p
        return if (t.contains("{part}")) t.replace("{part}", p) else "$p, $t"
    }

    /** スタイルごとに足すネガティブ */
    fun thumbExtraNegative(categoryId: String, style: ThumbStyle): String = when {
        style == ThumbStyle.ITEM && itemStyleApplies(categoryId) -> ITEM_NEGATIVE
        categoryId in setOf("location", "season", "light", "color_palette", "props", "effects") -> NO_PERSON_NEGATIVE
        else -> ""
    }
}
