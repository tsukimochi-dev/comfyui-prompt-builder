package com.tsukimochi.comfyviewer.core

/** v3.3: ポーズタブの見せ方。かんたん＝全身ポーズ1つ（＋動作）、くわしく＝姿勢・動作・頭・首・腕・手・脚 */
enum class PoseMode(val id: String, val ja: String) {
    SIMPLE("simple", "かんたん"), DETAIL("detail", "くわしく");
    companion object { fun of(id: String?): PoseMode = entries.firstOrNull { it.id == id } ?: SIMPLE }
}

/**
 * v3.3: ポーズの枠。
 * - single = その枠は1つだけ（選び直すと入れ替わる）
 * - overridesWhole = この枠の部品があると、全身ポーズはプロンプトに入らない（くわしくの部品が優先）
 * - order = プロンプトに並べる順
 */
enum class PoseSlot(val id: String, val ja: String, val single: Boolean, val group: String, val order: Int) {
    WHOLE("whole", "全身ポーズ", true, "立つ", 1),
    POSTURE("posture", "姿勢", true, "姿勢", 0),
    ACTION("action", "動作", false, "動作", 2),
    HEAD("head", "頭・首", true, "頭・首", 3),
    /** v3.4: 腕＝位置・曲げ伸ばし、手＝手の形（右・左それぞれ） */
    RIGHT_ARM("rarm", "右腕", true, "右腕", 4),
    RIGHT_HAND("rhand", "右手", true, "右手", 5),
    LEFT_ARM("larm", "左腕", true, "左腕", 6),
    LEFT_HAND("lhand", "左手", true, "左手", 7),
    LEGS("legs", "脚", true, "脚", 8);

    val overridesWhole: Boolean get() = this != WHOLE && this != ACTION
    /** 動作はどちらのモードでも使える */
    fun inMode(m: PoseMode): Boolean = this == ACTION || (if (m == PoseMode.SIMPLE) this == WHOLE else this != WHOLE)

    companion object {
        fun of(id: String?): PoseSlot? = entries.firstOrNull { it.id == id }
        val SIMPLE_ROWS: List<List<PoseSlot>> = listOf(listOf(WHOLE, ACTION))
        // v3.4: 8つの枠を 4つ×2行（400dp に収まる）。上は体と動き、下は 右腕・右手・左腕・左手
        val DETAIL_ROWS: List<List<PoseSlot>> = listOf(listOf(POSTURE, ACTION, HEAD, LEGS), listOf(RIGHT_ARM, RIGHT_HAND, LEFT_ARM, LEFT_HAND))
        fun rows(m: PoseMode) = if (m == PoseMode.SIMPLE) SIMPLE_ROWS else DETAIL_ROWS
    }
}

object PoseMeta {
    const val POSE = "pose"

    /** 前からある全身ポーズのうち、動きだけを表すもの → 動作の枠へ（ID は変わらない） */
    private val ACTION_JA = setOf("階段を上る", "階段を下りる", "自転車に乗る")

    /** v3.4: 旧「仕草・動作」タブのグループ（今は動作の枠に入っている。名前はそのまま） */
    val GESTURE_GROUPS = setOf("手の位置・仕草", "持つ・触れる", "その他の動作")
    const val GESTURE = "gesture"

    fun slotOf(groupName: String, ja: String, en: String): PoseSlot = when (groupName.trim()) {
        "姿勢" -> PoseSlot.POSTURE
        "動作", "動き", "手の位置・仕草", "持つ・触れる", "その他の動作" -> PoseSlot.ACTION
        "頭・首", "頭", "首" -> PoseSlot.HEAD
        "右腕", "右腕・右手" -> PoseSlot.RIGHT_ARM   // 旧「右腕・右手」に足した自作部品は腕へ
        "右手" -> PoseSlot.RIGHT_HAND
        "左腕", "左腕・左手" -> PoseSlot.LEFT_ARM
        "左手" -> PoseSlot.LEFT_HAND
        "脚", "足" -> PoseSlot.LEGS
        else -> if (ja.trim() in ACTION_JA) PoseSlot.ACTION else PoseSlot.WHOLE
    }

    /** その枠に部品を足すときのグループ名 */
    fun addGroupFor(slot: PoseSlot, groupName: String): String =
        if (slotOf(groupName, "", "") == slot) groupName else slot.group

    /** 枠の部品を開くモード（動作は今のモードのまま） */
    fun modeFor(slot: PoseSlot, current: PoseMode): PoseMode = when {
        slot.inMode(current) -> current
        slot == PoseSlot.WHOLE -> PoseMode.SIMPLE
        else -> PoseMode.DETAIL
    }

    /** くわしくの部品（姿勢・頭・腕・脚）が入っていて、全身ポーズがプロンプトに入らない状態か */
    fun wholeOverridden(active: List<Part>): Boolean = active.any { it.poseSlot?.overridesWhole == true }

    /**
     * ポーズカテゴリの、プロンプトに入れる部品と順番。
     * 動作は全身ポーズにも重ねられる。姿勢・頭・腕・脚 があると全身ポーズは外す（くわしく優先）。
     */
    fun forPrompt(active: List<Part>): List<Part> {
        val drop = wholeOverridden(active)
        return active.filter { !(drop && it.poseSlot == PoseSlot.WHOLE) }.sortedBy { it.poseSlot?.order ?: 1 }
    }

    /** サムネのベースを決めるカテゴリ（頭・首・腕は上半身のマネキン） */
    fun thumbCategory(p: Part): String? = when (p.poseSlot) {
        PoseSlot.HEAD, PoseSlot.RIGHT_ARM, PoseSlot.RIGHT_HAND, PoseSlot.LEFT_ARM, PoseSlot.LEFT_HAND -> "pose_upper"
        // 旧「仕草・動作」の部品は前と同じ 上半身マネキン（サムネのベースの上書きもそのまま効く）
        PoseSlot.ACTION -> if (p.groupName in GESTURE_GROUPS) GESTURE else null
        else -> null
    }

    // ---------------- v3.4: 旧 ID の引っ越し ----------------

    /** 旧「仕草・動作」から入れ替わった部品（英文まで同じで外した・名前を変えた） */
    private val GESTURE_SPECIAL = mapOf(
        "gesture|持つ・触れる|買い物袋を提げる" to "pose|動作|買い物袋を持つ", // 英文まで同じ（carrying shopping bags）で重複 → 動作の方に
        "gesture|手の位置・仕草|手を振る" to "pose|手の位置・仕草|小さく手を振る", // 動作の「手を振る」と同じ名前が並ばないように
        "gesture|持つ・触れる|傘をさす" to "pose|持つ・触れる|傘を持つ",
    )
    /** 旧「右腕・右手」「左腕・左手」のうち、手の形・仕草になった部品（右/左 を外した名前） */
    private val OLD_HAND_TAILS = setOf("手を振る", "手でピース", "手で指さす")

    /**
     * 旧 ID → 新 ID。
     * - v3.3 まで：仕草・動作 `gesture|グループ|名前` → `pose|グループ|名前`（自作 `u|gesture|…` → `u|pose|…`）
     * - v3.3 まで：`pose|右腕・右手|右手を上げる` → `pose|右腕|…` ／ `pose|右腕・右手|右手でピース` → `pose|右手|…`（左も同じ）
     */
    fun migrateId(id: String): String {
        GESTURE_SPECIAL[id]?.let { return it }
        if (id.startsWith("$GESTURE|")) return "$POSE|" + id.removePrefix("$GESTURE|")
        if (id.startsWith("u|$GESTURE|")) return "u|$POSE|" + id.removePrefix("u|$GESTURE|")
        for ((side, old) in listOf("右" to "右腕・右手", "左" to "左腕・左手")) {
            val pre = "$POSE|$old|"
            if (id.startsWith(pre)) {
                val ja = id.removePrefix(pre)
                val hand = ja.startsWith(side) && ja.drop(1) in OLD_HAND_TAILS
                return "$POSE|${side}${if (hand) "手" else "腕"}|$ja"
            }
        }
        return id
    }

    /** 旧「仕草・動作」の自作部品のグループ名：元のグループがまだあればそのまま、なければ「動作」 */
    fun migrateGroup(groupName: String): String = if (groupName in GESTURE_GROUPS) groupName else "動作"

    /**
     * 読み込んだカテゴリの「仕草・動作」を「ポーズ」の動作の枠にまとめる（読み込んだテンプレートでも）。
     * ポーズが無いテンプレートなら、仕草・動作のカテゴリがそのままポーズになる。ID が重なったら #g2 を付ける。
     */
    fun mergeGesture(cats: List<PartCategory>): List<PartCategory> {
        val ges = cats.firstOrNull { it.id == GESTURE } ?: return cats
        val pose = cats.firstOrNull { it.id == POSE }
        fun moved(g: PartGroup) = g.copy(parts = g.parts.map { it.copy(id = migrateId(it.id), categoryId = POSE) })
        if (pose == null) {
            return cats.map { if (it.id == GESTURE) PartCategory(POSE, "ポーズ", "Pose", false, it.groups.map(::moved)) else it }
        }
        val groups = pose.groups.toMutableList()
        for (g in ges.groups.map(::moved)) {
            val i = groups.indexOfFirst { it.name == g.name }
            if (i < 0) { groups += g; continue }
            val used = groups[i].parts.map { it.id }.toHashSet()
            val extra = g.parts.map { p ->
                var id = p.id; var n = 2
                while (!used.add(id)) id = p.id + "#g${n++}"
                p.copy(id = id)
            }
            groups[i] = groups[i].copy(parts = groups[i].parts + extra)
        }
        return cats.filter { it.id != GESTURE }.map { if (it.id == POSE) pose.copy(groups = groups) else it }
    }
}
