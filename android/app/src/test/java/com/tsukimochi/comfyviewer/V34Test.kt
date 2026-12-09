package com.tsukimochi.comfyviewer

import com.tsukimochi.comfyviewer.core.Part
import com.tsukimochi.comfyviewer.core.PartEdits
import com.tsukimochi.comfyviewer.core.PersonMeta
import com.tsukimochi.comfyviewer.core.PoseMeta
import com.tsukimochi.comfyviewer.core.PoseMode
import com.tsukimochi.comfyviewer.core.PoseSlot
import com.tsukimochi.comfyviewer.core.PromptParts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v3.4：仕草・動作を動作にまとめた／右腕・右手・左腕・左手に分けた／走るポーズ（昔の ID の引っ越しも） */
class V34Test {
    private val cats = PromptParts.parse(JSONObject(File("src/main/assets/prompt_parts.json").readText()))
    private val pose = cats.first { it.id == PoseMeta.POSE }
    private val all = pose.allParts
    private fun slot(s: PoseSlot) = all.filter { it.poseSlot == s }
    private fun pp(group: String, ja: String) = all.first { it.groupName == group && it.ja == ja }
    /** v3.3 のポーズ・仕草・動作の部品の ID（同梱 JSON から書き出したもの） */
    private val oldIds = File("src/test/data/v33_pose_gesture_ids.txt").readLines().filter { it.isNotBlank() }

    @Test fun gestureTabIsMergedIntoAction() {
        println("V34_COUNTS " + PoseSlot.entries.associateWith { slot(it).size } + " pose=" + all.size + " cats=" + cats.size + " all=" + cats.sumOf { it.allParts.size })
        assertNull(cats.firstOrNull { it.id == "gesture" })
        // 動作：前の 23（20＋歩く・動くから3）＋仕草・動作 53（54 から英文まで同じ1つを除く）
        val gestureGroups = PoseMeta.GESTURE_GROUPS
        assertEquals(50, all.count { it.groupName in gestureGroups })
        assertEquals(23, slot(PoseSlot.ACTION).size - 50)
        assertEquals(setOf("手の位置・仕草" to 23, "持つ・触れる" to 11, "その他の動作" to 16),
            gestureGroups.map { g -> g to all.count { it.groupName == g } }.toSet())
        // 同じ枠の中に、英文まで同じ部品・同じ名前は並ばない
        val action = slot(PoseSlot.ACTION)
        assertEquals(action.size, action.map { it.en.lowercase().trim(' ', '.', ',') }.toSet().size)
        assertEquals(action.size, action.map { it.ja }.toSet().size)
        // 動作は今までどおりいくつでも・全身ポーズに重ねられる
        val whole = slot(PoseSlot.WHOLE).first()
        var s = PromptParts.toggle(cats, emptySet(), whole)
        for (a in listOf(pp("手の位置・仕草", "頬に手を添える"), pp("持つ・触れる", "スマホを見る"), pp("その他の動作", "ピアノを弾く"))) s = PromptParts.toggle(cats, s, a)
        assertEquals(4, s.size)
        // 旧「仕草・動作」の部品のサムネは今までと同じ上半身マネキン、動作の新しい部品は全身
        assertEquals("gesture", PersonMeta.thumbCategory(pp("手の位置・仕草", "頬に手を添える")))
        assertEquals("pose", PersonMeta.thumbCategory(pp("動作", "絵を描く")))
    }

    @Test fun everyOldPoseAndGestureIdStillResolves() {
        assertEquals(228, oldIds.size) // 公開版の v3.3：ポーズ 177＋仕草・動作 51
        val ids = all.map { it.id }.toSet()
        val missing = oldIds.filter { PersonMeta.migrateId(it) !in ids }
        assertTrue("引っ越し先が無い: $missing", missing.isEmpty())
        // 引っ越しは 2 回かけても同じ
        assertTrue(oldIds.all { PersonMeta.migrateId(PersonMeta.migrateId(it)) == PersonMeta.migrateId(it) })
        // 英文まで同じで外した部品と、名前を変えた部品
        assertEquals("pose|動作|買い物袋を持つ", PersonMeta.migrateId("gesture|持つ・触れる|買い物袋を提げる"))
        assertEquals("pose|手の位置・仕草|小さく手を振る", PersonMeta.migrateId("gesture|手の位置・仕草|手を振る"))
        assertEquals("pose|手の位置・仕草|頬に手を添える", PersonMeta.migrateId("gesture|手の位置・仕草|頬に手を添える"))
        // 旧 ID の部品が消えるのは「1つ減った」ぶんだけ（全部行き先がある＝部品は減っていない。重複の1つだけが同じ行き先に集まる）
        val dest = oldIds.map { PersonMeta.migrateId(it) }
        assertEquals(1, dest.size - dest.toSet().size)
        // 選択・一時OFF・色の保存が引っ越す
        val moved = PersonMeta.migrateIds(setOf("gesture|その他の動作|ピアノを弾く", "pose|右腕・右手|右手でピース", "expression|表情|はにかむ顔"))
        assertEquals(setOf("pose|その他の動作|ピアノを弾く", "pose|右手|右手でピース", "person|表情|はにかむ顔"), moved)
        // 自作部品（旧 仕草・動作 / 旧 右腕・右手）
        val e = PersonMeta.migrateEdits(PartEdits(
            added = listOf(Part("u|gesture|手の位置・仕草|1", "gesture", "手の位置・仕草", "指さし", "pointing"),
                Part("u|gesture|自分のグループ|2", "gesture", "自分のグループ", "おじぎ", "bowing"),
                Part("u|pose|右腕・右手|3", "pose", "右腕・右手", "拍手", "clapping")),
            edited = mapOf("gesture|持つ・触れる|スマホを見る" to ("スマホ" to "phone")),
            deleted = setOf("gesture|その他の動作|料理中"),
        ))
        assertEquals(listOf("u|pose|手の位置・仕草|1", "u|pose|自分のグループ|2", "u|pose|右腕・右手|3"), e.added.map { it.id })
        assertEquals(listOf("pose", "pose", "pose"), e.added.map { it.categoryId })
        assertEquals(listOf(PoseSlot.ACTION, PoseSlot.ACTION, PoseSlot.RIGHT_ARM), e.added.map { it.poseSlot })
        assertEquals("pose|持つ・触れる|スマホを見る", e.edited.keys.single()); assertEquals(setOf("pose|その他の動作|料理中"), e.deleted)
    }

    @Test fun importedTemplateWithGestureTabIsMerged() {
        val tpl = """{"categories":[
          {"id":"pose","name_ja":"ポーズ","multi":false,"groups":[{"name_ja":"動作","items":[{"ja":"立つ","en":"standing"}]}]},
          {"id":"gesture","name_ja":"仕草","multi":true,"groups":[{"name_ja":"動作","items":[{"ja":"立つ","en":"standing"},{"ja":"手を振る","en":"waving"}]},{"name_ja":"仕草","items":[{"ja":"ウインク","en":"winking"}]}]}]}"""
        val c = PromptParts.parse(JSONObject(tpl), mergeModular = false)
        assertEquals(listOf("pose"), c.map { it.id })
        val p = c.single().allParts
        assertEquals(setOf("pose|動作|立つ", "pose|動作|立つ#g2", "pose|動作|手を振る", "pose|仕草|ウインク"), p.map { it.id }.toSet()) // 同じ ID は消さずに残す
        assertTrue(p.filter { it.groupName == "動作" }.all { it.poseSlot == PoseSlot.ACTION })
        // ポーズが無いテンプレートは、仕草のカテゴリがそのままポーズに
        val only = PromptParts.parse(JSONObject("""{"categories":[{"id":"gesture","name_ja":"仕草","multi":true,"groups":[{"name_ja":"仕草","items":[{"ja":"ウインク","en":"winking"}]}]}]}"""), mergeModular = false)
        assertEquals("pose", only.single().id); assertEquals("pose|仕草|ウインク", only.single().allParts.single().id)
    }

    @Test fun armAndHandAreSeparateSlots() {
        for ((arm, hand, side, en) in listOf(Quad(PoseSlot.RIGHT_ARM, PoseSlot.RIGHT_HAND, "右", "right"), Quad(PoseSlot.LEFT_ARM, PoseSlot.LEFT_HAND, "左", "left"))) {
            assertEquals(17, slot(arm).size); assertEquals(15, slot(hand).size)
            assertTrue(slot(arm).all { it.groupName == side + "腕" && en in it.en }); assertTrue(slot(hand).all { it.groupName == side + "手" && en in it.en })
            assertTrue(slot(arm).all { it.ja.startsWith(side) } && slot(hand).all { it.ja.startsWith(side) })
        }
        // 右と左は鏡写し（名前の 右↔左）
        assertEquals(slot(PoseSlot.RIGHT_ARM).map { it.ja.replace("右", "左") }, slot(PoseSlot.LEFT_ARM).map { it.ja })
        assertEquals(slot(PoseSlot.RIGHT_HAND).map { it.ja.replace("右", "左") }, slot(PoseSlot.LEFT_HAND).map { it.ja })
        // 腕＝位置・曲げ伸ばし／手＝手の形。昔の部品の行き先
        assertEquals(PoseSlot.RIGHT_ARM, all.first { it.id == "pose|右腕|右手を上げる" }.poseSlot)
        assertEquals(PoseSlot.RIGHT_ARM, all.first { it.id == "pose|右腕|右手を腰に当てる" }.poseSlot)
        assertEquals(PoseSlot.RIGHT_HAND, all.first { it.id == "pose|右手|右手でピース" }.poseSlot)
        assertEquals(PoseSlot.LEFT_HAND, all.first { it.id == "pose|左手|左手で指さす" }.poseSlot)
        assertEquals(PoseSlot.LEFT_HAND, all.first { it.id == "pose|左手|左手を振る" }.poseSlot)
        // 手の形：開く・閉じる・ピース・指さし・サムズアップ・OK・持つ・力を抜く
        val handNames = slot(PoseSlot.RIGHT_HAND).map { it.ja }
        listOf("右手のひらを開く", "右手で拳を握る", "右手でピース", "右手で指さす", "右手でサムズアップ", "右手でOKサイン", "右手で何かを持つ", "右手の力を抜く", "右手を振る").forEach { assertTrue(it, it in handNames) }
        val armNames = slot(PoseSlot.RIGHT_ARM).map { it.ja }
        listOf("右腕を曲げる", "右腕をまっすぐ伸ばす", "右腕を背中に回す", "右手を上げる", "右手を腰に当てる").forEach { assertTrue(it, it in armNames) }
        // 4つの枠はそれぞれ1つだけ・別々に選べる（腕を曲げて ＋ 手でピース）
        val a = pp("右腕", "右腕を曲げる"); val h = pp("右手", "右手でピース"); val a2 = pp("右腕", "右腕を横に広げる"); val l = pp("左手", "左手で拳を握る")
        var s = PromptParts.toggle(cats, emptySet(), a); s = PromptParts.toggle(cats, s, h); s = PromptParts.toggle(cats, s, l)
        assertEquals(setOf(a.id, h.id, l.id), s)
        s = PromptParts.toggle(cats, s, a2)
        assertEquals(setOf(a2.id, h.id, l.id), s) // 右腕だけ入れ替わる（右手はそのまま）
        // プロンプトの順：右腕 → 右手 → 左手。くわしくなので全身ポーズは外れる
        val whole = slot(PoseSlot.WHOLE).first()
        val p = PromptParts.assemble(cats, s + whole.id)
        assertFalse(p, p.contains(whole.en.trim().trimEnd('.', ',')))
        val i1 = p.indexOf(a2.en); val i2 = p.indexOf(h.en); val i3 = p.indexOf(l.en)
        assertTrue(p, i1 in 0 until i2 && i2 < i3)
        assertTrue(PoseMeta.wholeOverridden(listOf(h)))
        // 画面：8つの枠が くわしく に並ぶ（4つ×2行）・かんたんは 全身＋動作
        assertEquals(listOf(listOf(PoseSlot.POSTURE, PoseSlot.ACTION, PoseSlot.HEAD, PoseSlot.LEGS),
            listOf(PoseSlot.RIGHT_ARM, PoseSlot.RIGHT_HAND, PoseSlot.LEFT_ARM, PoseSlot.LEFT_HAND)), PoseSlot.rows(PoseMode.DETAIL))
        assertEquals(PoseMode.DETAIL, PoseMeta.modeFor(PoseSlot.LEFT_HAND, PoseMode.SIMPLE))
        assertEquals("pose_upper", PersonMeta.thumbCategory(h))
        // 昔の「右腕・右手」グループに自作で足した部品は腕の枠へ
        assertEquals(PoseSlot.RIGHT_ARM, PoseMeta.slotOf("右腕・右手", "拍手", "clapping"))
        assertEquals(PoseSlot.LEFT_HAND, PoseMeta.slotOf("左手", "拍手", "clapping"))
    }
    private data class Quad(val arm: PoseSlot, val hand: PoseSlot, val side: String, val en: String)

    @Test fun innocentLyingPosesAreBackButNotBedroomOnes() {
        val ja = all.map { it.ja }.toSet()
        listOf("寝転ぶ", "仰向けで空を見る", "仰向けに寝転ぶ", "芝生の上に寝転がる", "浜辺の砂浜に寝そべる", "読書しながら寝そべる").forEach { assertTrue(it, it in ja) }
        assertEquals(PoseSlot.POSTURE, pp("姿勢", "寝転ぶ").poseSlot)
        listOf("クッションを抱えて寝そべる", "ソファに横になってくつろぐ", "寝転んでスマホを見る").forEach { assertFalse(it, it in ja) }
        val txt = File("src/main/assets/prompt_parts.json").readText().lowercase()
        listOf("bedroom", "in bed", "on a bed", "on the bed", "ベッド", "寝室").forEach { assertFalse(it, txt.contains(it)) }
    }

    @Test fun moreRunningPoses() {
        val posture = slot(PoseSlot.POSTURE).map { it.ja }
        listOf("走る", "ランニング", "ジョギング", "全力疾走", "軽く小走り", "スプリントのスタート", "マラソン風").forEach { assertTrue(it, it in posture) }
        assertEquals(18, posture.size)
        val whole = slot(PoseSlot.WHOLE).map { it.ja }
        listOf("小走りする", "駆け足で近づいてくる", "河川敷をジョギングする", "公園をランニングする", "全力で駆け抜ける", "走りながら振り返る", "マラソンランナーのように走る").forEach { assertTrue(it, it in whole) }
        assertEquals("sprinting at full speed", pp("姿勢", "全力疾走").en)
        assertEquals("jogging at a relaxed pace", pp("姿勢", "ジョギング").en)
        val p = PromptParts.assemble(cats, setOf(pp("姿勢", "ジョギング").id))
        assertTrue(p, p.contains("jogging at a relaxed pace"))
        // 走る英文が互いに別（ID・英文の重複なし）
        val runs = all.filter { Regex("run|jog|sprint|trot", RegexOption.IGNORE_CASE).containsMatchIn(it.en) }
        assertEquals(runs.size, runs.map { it.en.lowercase() }.toSet().size)
        assertNotNull(runs.firstOrNull { it.ja == "スプリントのスタート" })
    }
}
