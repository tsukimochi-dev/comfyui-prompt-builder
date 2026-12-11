package com.tsukimochi.comfyviewer.core

/**
 * v3.5: 「2人目・関わり」タブの 2人目の枠（9つ）。グループ名で決まる。
 * 旧グループ「すべて」（with a companion の 1人目の動き 18個）は枠に入れない＝今までどおり 1人目の文として入る。
 */
enum class InterSlot(val id: String, val ja: String, val group: String, val single: Boolean) {
    PARTNER("partner", "相手", "相手（性別・関係性）", true),
    BUILD("build", "体格", "体格・身長差", false),
    HAIR("hair", "髪型", "髪型", true),
    HAIR_COLOR("haircolor", "髪色", "髪色", true),
    OUTFIT("outfit", "服装", "服装", false),
    FACE("face", "表情", "表情・視線", false),
    POSITION("position", "位置", "立ち位置・構図", true),
    ACTION("action", "関わり", "関わり・行動", false),
    FEATURE("feature", "小物", "特徴・小物", false);

    companion object {
        fun of(id: String?): InterSlot? = entries.firstOrNull { it.id == id }
        fun ofGroup(g: String): InterSlot? = entries.firstOrNull { it.group == g.trim() }
        val ROWS: List<List<InterSlot>> = listOf(listOf(PARTNER, BUILD, HAIR), listOf(HAIR_COLOR, OUTFIT, FACE), listOf(POSITION, ACTION, FEATURE))
    }
}

/**
 * v3.5: 2人目の組み立て（Krea 2 / Qwen3-VL 向け）。
 * 1人目のカンマ区切りのあとに、ピリオドで区切った英文のかたまりで 2人目を書く。主語は毎回 "The second person"
 * （she / he にしない＝1人目の髪色や服が混ざらないように）。2人に共通の動き（each other / together など）は "The two of them"。
 */
object SecondPerson {
    const val CAT = "interaction"
    const val LEGACY_GROUP = "すべて"
    /** 2人目を出すときに外す「1人だけ」の部品（人物 › 雰囲気・タイプ） */
    const val SOLO_JA = "1人だけ"
    const val OPENER = "Two people in the frame."
    private const val WHO = "The second person"
    private const val BOTH = "The two of them"

    fun slotOf(p: Part): InterSlot? = if (p.categoryId == CAT && p.aspect == null) InterSlot.ofGroup(p.groupName) else null

    /** 色を付けられる 2人目の部品（服装・小物とも、JSON の colorable のものと自分で足したもの） */
    fun styleable(p: Part): Boolean = when (slotOf(p)) {
        InterSlot.OUTFIT -> p.colorable || p.custom
        InterSlot.FEATURE -> p.colorable || p.custom
        else -> false
    }

    private val VERB = Regex("^((?:still )?wearing|carrying|holding)\\s+(.+)$", RegexOption.IGNORE_CASE)

    /** 色などを付けた英文（wearing / carrying / holding のあとの名詞に付ける） */
    fun phrase(p: Part, style: StyleMod?): String {
        val en = p.en.trim().trimEnd('.', ',').trim()
        val st = if (styleable(p)) style else null
        if (st == null || st.isEmpty) return en
        VERB.find(en)?.let { return it.groupValues[1] + " " + OutfitMeta.applyStyle(it.groupValues[2], st) }
        return OutfitMeta.applyStyle(en, st)
    }

    private fun firstWord(s: String) = s.trim().substringBefore(' ').lowercase()

    /** 主語のあとに続く述語：-ing → "is …"、a/an/the/their で始まる名詞句 → "has …"、それ以外（形容詞・前置詞句）→ "is …" */
    fun predicate(en: String): Pair<String, String> {
        val w = firstWord(en)
        return when {
            w.endsWith("ing") -> "is" to en
            w in setOf("a", "an", "the", "their") -> "has" to en
            else -> "is" to en
        }
    }

    private val BOTH_RE = Regex("\\b(each other|together|side by side|back to back|back-to-back|the other|their (shoulders|heads|glasses))\\b", RegexOption.IGNORE_CASE)
    fun isBoth(en: String) = BOTH_RE.containsMatchIn(en)

    /** 述語をつなぐ（同じ is / has が続くときは2つ目から省く。3つ以上は A, B, and C） */
    fun joinPreds(preds: List<Pair<String, String>>, plural: Boolean = false): String {
        var last: String? = null
        val parts = preds.map { (aux, body) ->
            val a = if (plural) (if (aux == "is") "are" else "have") else aux
            val s = if (a == last) body else "$a $body"
            last = a; s
        }
        return when (parts.size) { 0 -> ""; 1 -> parts[0]; 2 -> parts[0] + " and " + parts[1]; else -> parts.dropLast(1).joinToString(", ") + ", and " + parts.last() }
    }

    /** 髪型と髪色を1つの名詞句に（"dark brown hair tied up in a ponytail" / "short, neatly trimmed, black hair" / "a bob cut and black hair"） */
    fun hairPhrase(style: String?, color: String?): String? {
        if (style == null) return color
        if (color == null) return style
        val s = style.trim(); val c = color.trim()
        return when {
            s.startsWith("hair ", ignoreCase = true) && c.endsWith(" hair", ignoreCase = true) -> c + s.substring(4)
            s.endsWith(" hair", ignoreCase = true) && c.endsWith(" hair", ignoreCase = true) && !Regex("^(a|an)\\s", RegexOption.IGNORE_CASE).containsMatchIn(s) ->
                s.dropLast(5).trimEnd(',') + ", " + c
            else -> "$s and $c"
        }
    }

    /** 2人目のかたまり（部品が無ければ空） */
    fun block(parts: List<Part>, styles: Map<String, StyleMod>): String {
        val by = parts.groupBy { slotOf(it)!! }
        fun ph(p: Part) = phrase(p, styles[p.id])
        fun list(s: InterSlot) = by[s].orEmpty().map(::ph).filter { it.isNotBlank() }
        if (by.isEmpty()) return ""
        val out = ArrayList<String>()
        out += OPENER
        list(InterSlot.PARTNER).takeIf { it.isNotEmpty() }?.let { out += "$WHO is ${it.joinToString(" and ")}." }
        list(InterSlot.BUILD).takeIf { it.isNotEmpty() }?.let { out += "$WHO ${joinPreds(it.map(::predicate))}." }
        hairPhrase(list(InterSlot.HAIR).lastOrNull(), list(InterSlot.HAIR_COLOR).lastOrNull())?.let { out += "$WHO has $it." }
        (list(InterSlot.OUTFIT) + list(InterSlot.FEATURE)).takeIf { it.isNotEmpty() }?.let { out += "$WHO ${joinPreds(it.map(::predicate))}." }
        list(InterSlot.FACE).takeIf { it.isNotEmpty() }?.let { out += "$WHO ${joinPreds(it.map(::predicate))}." }
        for (s in listOf(InterSlot.POSITION, InterSlot.ACTION)) {
            val (both, one) = list(s).partition(::isBoth)
            if (one.isNotEmpty()) out += "$WHO ${joinPreds(one.map(::predicate))}."
            if (both.isNotEmpty()) out += "$BOTH ${joinPreds(both.map(::predicate), plural = true)}."
        }
        return out.joinToString(" ")
    }
}
