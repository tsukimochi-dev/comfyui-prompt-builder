package com.tsukimochi.comfyviewer

import com.tsukimochi.comfyviewer.core.OutfitMeta
import com.tsukimochi.comfyviewer.core.PersonMeta
import com.tsukimochi.comfyviewer.core.PersonSlot
import com.tsukimochi.comfyviewer.core.PoseMeta
import com.tsukimochi.comfyviewer.core.PoseMode
import com.tsukimochi.comfyviewer.core.PoseSlot
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.SlotMarker
import com.tsukimochi.comfyviewer.core.StyleMod
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v3.3：ポーズの枠（かんたん/くわしく）・髪色は色なし・肌の色パレット */
class V33Test {
    private val text = File("src/main/assets/prompt_parts.json").readText()
    private val cats = PromptParts.parse(JSONObject(text))
    private val pose = cats.first { it.id == PoseMeta.POSE }
    private val person = cats.first { it.id == PersonMeta.PERSON }
    private fun pp(ja: String) = pose.allParts.first { it.ja == ja }
    private fun per(ja: String) = person.allParts.first { it.ja == ja }

    @Test fun poseSlotMappingAndCounts() {
        val counts = pose.allParts.groupingBy { it.poseSlot!! }.eachCount()
        println("POSE_SLOTS " + PoseSlot.entries.associateWith { counts[it] ?: 0 } + " total=" + pose.allParts.size +
            " person=" + person.allParts.size + " all=" + cats.sumOf { it.allParts.size })
        assertEquals(mapOf(PoseSlot.WHOLE to 101, PoseSlot.POSTURE to 11, PoseSlot.ACTION to 23, PoseSlot.HEAD to 8,
            PoseSlot.RIGHT_ARM to 12, PoseSlot.LEFT_ARM to 12, PoseSlot.LEGS to 10), counts)
        assertEquals(177, pose.allParts.size)
        // 公開版：前からある全身ポーズ 112個から寝そべり系 8個を外した 104個
        assertTrue(pose.allParts.none { p -> listOf("lying", "reclining").any { it in p.en.lowercase() } })
        assertTrue(pose.allParts.none { it.ja == "寝転ぶ" })
        val old = setOf("立つ", "座る", "寝そべる・もたれる", "歩く・動く")
        assertEquals(104, pose.allParts.count { it.groupName in old })
        assertEquals(PoseSlot.ACTION, pp("自転車に乗る").poseSlot)
        assertEquals(PoseSlot.ACTION, pp("階段を上る").poseSlot)
        assertEquals(PoseSlot.ACTION, pp("絵を描く").poseSlot)
        assertEquals(PoseSlot.POSTURE, pose.allParts.first { it.groupName == "姿勢" && it.ja == "立つ" }.poseSlot)
        assertEquals(PoseSlot.RIGHT_ARM, pose.allParts.first { it.groupName == "右腕・右手" && it.ja == "右手を上げる" }.poseSlot)
        // 新しい部品は全部 英語つき・ID も重複なし
        assertTrue(pose.allParts.all { it.en.isNotBlank() && it.ja.isNotBlank() })
        assertEquals(pose.allParts.size, pose.allParts.map { it.id }.toSet().size)
        // 右と左は同じ数の鏡写し
        assertEquals(pose.allParts.filter { it.poseSlot == PoseSlot.RIGHT_ARM }.map { it.ja.replace("右", "左") },
            pose.allParts.filter { it.poseSlot == PoseSlot.LEFT_ARM }.map { it.ja })
        assertTrue(pose.allParts.filter { it.poseSlot == PoseSlot.LEFT_ARM }.all { "left" in it.en.lowercase() })
        assertTrue(pose.allParts.filter { it.poseSlot == PoseSlot.RIGHT_ARM }.all { "right" in it.en.lowercase() })
    }

    @Test fun singleAndMultiPerSlot() {
        val w1 = pose.allParts.first { it.poseSlot == PoseSlot.WHOLE }
        val w2 = pose.allParts.filter { it.poseSlot == PoseSlot.WHOLE }[1]
        val a1 = pp("絵を描く"); val a2 = pp("コーヒーを飲む")
        var s = PromptParts.toggle(cats, emptySet(), w1)
        s = PromptParts.toggle(cats, s, w2)
        assertEquals(setOf(w2.id), s) // 全身ポーズは1つだけ
        s = PromptParts.toggle(cats, s, a1); s = PromptParts.toggle(cats, s, a2)
        assertEquals(setOf(w2.id, a1.id, a2.id), s) // 動作は重ねられる（いくつでも）
        val r1 = pose.allParts.first { it.poseSlot == PoseSlot.RIGHT_ARM }
        val r2 = pose.allParts.filter { it.poseSlot == PoseSlot.RIGHT_ARM }[1]
        val l1 = pose.allParts.first { it.poseSlot == PoseSlot.LEFT_ARM }
        s = PromptParts.toggle(cats, s, r1); s = PromptParts.toggle(cats, s, l1); s = PromptParts.toggle(cats, s, r2)
        assertTrue(r2.id in s && r1.id !in s && l1.id in s) // 右腕は1つ・左腕は別枠
        // ほかのカテゴリには影響しない
        val hair = per("ロングヘア")
        assertTrue(hair.id in PromptParts.toggle(cats, s + hair.id, w1))
    }

    @Test fun actionStacksOnWholeAndDetailOverrides() {
        val whole = pose.allParts.first { it.poseSlot == PoseSlot.WHOLE }
        val act = pp("絵を描く")
        val s1 = setOf(whole.id, act.id)
        val p1 = PromptParts.assemble(cats, s1)
        assertTrue(p1, p1.contains(whole.en.trim().trimEnd('.', ',')) && p1.contains(act.en.trim().trimEnd('.', ',')))
        assertTrue(p1.indexOf(whole.en.trim().trimEnd('.', ',')) < p1.indexOf(act.en.trim().trimEnd('.', ','))) // 全身 → 動作
        // くわしくの部品が入ると全身ポーズは外れる（動作は残る）
        val head = pose.allParts.first { it.poseSlot == PoseSlot.HEAD }
        val p2 = PromptParts.assemble(cats, s1 + head.id)
        assertFalse(p2, p2.contains(whole.en.trim().trimEnd('.', ',')))
        assertTrue(p2.contains(act.en.trim().trimEnd('.', ',')) && p2.contains(head.en.trim().trimEnd('.', ',')))
        assertTrue(PoseMeta.wholeOverridden(listOf(head)))
        assertFalse(PoseMeta.wholeOverridden(listOf(whole, act)))
        // くわしくを一時OFFにすれば全身が戻る
        val p3 = PromptParts.assemble(cats, s1 + head.id, emptyMap(), setOf(head.id), "")
        assertTrue(p3.contains(whole.en.trim().trimEnd('.', ',')))
        // 並び：姿勢 → 動作 → 頭 → 右腕 → 左腕 → 脚
        val order = listOf(PoseSlot.LEGS, PoseSlot.LEFT_ARM, PoseSlot.RIGHT_ARM, PoseSlot.HEAD, PoseSlot.ACTION, PoseSlot.POSTURE)
            .map { sl -> pose.allParts.first { it.poseSlot == sl } }
        val p4 = PromptParts.assemble(cats, order.map { it.id }.toSet())
        val idx = order.reversed().map { p4.indexOf(it.en.trim().trimEnd('.', ',')) }
        assertTrue(p4, idx.all { it >= 0 } && idx == idx.sorted())
    }

    @Test fun modesAndJump() {
        assertEquals(PoseMode.SIMPLE, PoseMode.of(null))
        assertEquals(listOf(PoseSlot.WHOLE, PoseSlot.ACTION), PoseSlot.rows(PoseMode.SIMPLE).flatten())
        assertEquals(setOf(PoseSlot.POSTURE, PoseSlot.ACTION, PoseSlot.HEAD, PoseSlot.RIGHT_ARM, PoseSlot.LEFT_ARM, PoseSlot.LEGS),
            PoseSlot.rows(PoseMode.DETAIL).flatten().toSet())
        assertEquals(PoseMode.DETAIL, PoseMeta.modeFor(PoseSlot.HEAD, PoseMode.SIMPLE))
        assertEquals(PoseMode.SIMPLE, PoseMeta.modeFor(PoseSlot.WHOLE, PoseMode.DETAIL))
        assertEquals(PoseMode.DETAIL, PoseMeta.modeFor(PoseSlot.ACTION, PoseMode.DETAIL)) // 動作はどっちでも
        assertEquals("pose_upper", PersonMeta.thumbCategory(pose.allParts.first { it.poseSlot == PoseSlot.LEFT_ARM }))
        assertEquals("pose", PersonMeta.thumbCategory(pose.allParts.first { it.poseSlot == PoseSlot.LEGS }))
    }

    @Test fun oldPoseIdsAndSavesStillResolve() {
        // v3.2 までの保存（ID）がそのまま使える
        val v32ids = listOf("pose|立つ|", "pose|座る|", "pose|歩く・動く|自転車に乗る")
        val all = cats.flatMap { it.allParts }.associateBy { it.id }
        val bike = all["pose|歩く・動く|自転車に乗る"]
        assertNotNull(bike); assertEquals(PoseSlot.ACTION, bike!!.poseSlot)
        assertEquals(v32ids, v32ids.map { PoseMeta.migrateId(it) })
        // 古いプロンプトからの逆引きでも同じ部品
        val r = PromptParts.reverseLookup(cats, bike.en)
        assertEquals(setOf(bike.id), r.selected)
    }

    @Test fun hairColorHasNoMarkerAndNoColor() {
        val hc = person.allParts.first { it.personSlot == PersonSlot.HAIR_COLOR }
        assertFalse(PersonSlot.HAIR_COLOR.marked)
        assertFalse(PersonMeta.styleable(hc))
        assertEquals(SlotMarker.None, PersonMeta.marker(listOf(hc), emptyMap()))
        assertEquals(SlotMarker.None, PersonMeta.marker(listOf(hc), mapOf(hc.id to StyleMod(color = "pink"))))
        // 髪型・前髪の色はこれまでどおり
        val hs = per("ロングヘア")
        assertTrue(PersonMeta.styleable(hs))
        assertEquals(SlotMarker.Hollow, PersonMeta.marker(listOf(hs), emptyMap()))
        assertTrue(PromptParts.assemble(cats, setOf(hs.id), mapOf(hs.id to StyleMod(color = "pink")), emptySet(), "").startsWith("pink"))
        // ポーズの枠も印なし
        assertEquals(SlotMarker.None, PersonMeta.marker(listOf(pose.allParts.first()), emptyMap()))
    }

    @Test fun skinPaletteAndPrompt() {
        assertEquals(8, PersonMeta.SKIN_HUMAN.size); assertEquals(8, PersonMeta.SKIN_OTHER.size)
        assertTrue(PersonMeta.SKIN_COLORS.all { it.argb != null && it.en.isNotBlank() })
        assertTrue(PersonMeta.SKIN_COLORS.map { it.id }.none { id -> OutfitMeta.COLORS.any { it.id == id } }) // 服・髪のパレットとは別
        val only = per("肌の色だけ（🎨で選ぶ）")
        assertEquals(PersonSlot.SKIN, only.personSlot)
        assertTrue(PersonMeta.styleable(only))
        assertEquals("blue skin", PromptParts.assemble(cats, setOf(only.id), mapOf(only.id to StyleMod(color = "skin-blue")), emptySet(), ""))
        assertEquals("skin", PromptParts.assemble(cats, setOf(only.id)))
        val other = person.allParts.first { it.personSlot == PersonSlot.SKIN && it.id != only.id }
        val withTan = PromptParts.assemble(cats, setOf(other.id), mapOf(other.id to StyleMod(color = "skin-tan")), emptySet(), "")
        assertEquals(other.en.trim().trimEnd('.', ',') + ", tan skin", withTan)
        // 肌は ● に肌の色
        val blue = PersonMeta.skinColor("skin-blue")!!.argb!!
        assertEquals(SlotMarker.Filled(blue), PersonMeta.marker(listOf(only), mapOf(only.id to StyleMod(color = "skin-blue"))))
        assertEquals(SlotMarker.Hollow, PersonMeta.marker(listOf(only), emptyMap()))
        // 逆引きで部品と色に戻る
        val r1 = PromptParts.reverseLookup(cats, "blue skin, 1girl")
        assertEquals(setOf(only.id), r1.selected); assertEquals("skin-blue", r1.styles[only.id]?.color); assertEquals("1girl", r1.freeText)
        val r2 = PromptParts.reverseLookup(cats, withTan)
        assertEquals(setOf(other.id), r2.selected); assertEquals("skin-tan", r2.styles[other.id]?.color)
        assertEquals("pale ashen" to "skin-ashen", PersonMeta.peelSkin("pale ashen skin")?.let { "pale ashen" to it.second })
        assertNull(PersonMeta.peelSkin("blue dress"))
    }
}
