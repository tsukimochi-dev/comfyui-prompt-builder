package com.tsukimochi.comfyviewer.core

/** v3.3: ポーズタブの見せ方。かんたん＝全身ポーズ1つ（＋動作）、くわしく＝姿勢・動作・頭・首・腕・脚 */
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
    RIGHT_ARM("rarm", "右腕・右手", true, "右腕・右手", 4),
    LEFT_ARM("larm", "左腕・左手", true, "左腕・左手", 5),
    LEGS("legs", "脚", true, "脚", 6);

    val overridesWhole: Boolean get() = this != WHOLE && this != ACTION
    /** 動作はどちらのモードでも使える */
    fun inMode(m: PoseMode): Boolean = this == ACTION || (if (m == PoseMode.SIMPLE) this == WHOLE else this != WHOLE)

    companion object {
        fun of(id: String?): PoseSlot? = entries.firstOrNull { it.id == id }
        val SIMPLE_ROWS: List<List<PoseSlot>> = listOf(listOf(WHOLE, ACTION))
        val DETAIL_ROWS: List<List<PoseSlot>> = listOf(listOf(POSTURE, ACTION, HEAD), listOf(RIGHT_ARM, LEFT_ARM, LEGS))
        fun rows(m: PoseMode) = if (m == PoseMode.SIMPLE) SIMPLE_ROWS else DETAIL_ROWS
    }
}

object PoseMeta {
    const val POSE = "pose"

    /** 前からある全身ポーズのうち、動きだけを表すもの → 動作の枠へ（ID は変わらない） */
    private val ACTION_JA = setOf("階段を上る", "階段を下りる", "自転車に乗る")

    fun slotOf(groupName: String, ja: String, en: String): PoseSlot = when (groupName.trim()) {
        "姿勢" -> PoseSlot.POSTURE
        "動作", "動き" -> PoseSlot.ACTION
        "頭・首", "頭", "首" -> PoseSlot.HEAD
        "右腕・右手", "右腕", "右手" -> PoseSlot.RIGHT_ARM
        "左腕・左手", "左腕", "左手" -> PoseSlot.LEFT_ARM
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
        PoseSlot.HEAD, PoseSlot.RIGHT_ARM, PoseSlot.LEFT_ARM -> "pose_upper"
        else -> null
    }

    /** 前の版の保存に入っている ID。v3.3 ではポーズの ID は変えていないのでそのまま（消えた部品の ID は読み込み時に無視される） */
    fun migrateId(id: String): String = id
}
