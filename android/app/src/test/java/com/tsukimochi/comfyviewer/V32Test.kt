package com.tsukimochi.comfyviewer

import com.tsukimochi.comfyviewer.core.OutfitMeta
import com.tsukimochi.comfyviewer.core.Part
import com.tsukimochi.comfyviewer.core.PartEdits
import com.tsukimochi.comfyviewer.core.PersonMeta
import com.tsukimochi.comfyviewer.core.PersonRow
import com.tsukimochi.comfyviewer.core.PersonSlot
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.SlotMarker
import com.tsukimochi.comfyviewer.core.StyleMod
import com.tsukimochi.comfyviewer.core.ThumbStyle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** v3.2：枠ボタンの印（◯ / 色の ●）・人物と表情のタブをまとめた枠・旧 ID の引っ越し */
class V32Test {
    private val text = File("src/main/assets/prompt_parts.json").readText()
    private val cats = PromptParts.parse(JSONObject(text))
    private val person = cats.first { it.id == "person" }
    private fun p(ja: String) = person.allParts.first { it.ja == ja }

    /** 同梱 JSON そのまま（まとめる前）の 人物＋表情・視線 の部品数 */
    private val rawCount: Int = JSONObject(text).getJSONArray("categories").let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.filter { it.getString("id") in setOf("person", "expression") }
            .sumOf { c -> c.getJSONArray("groups").let { g -> (0 until g.length()).sumOf { g.getJSONObject(it).getJSONArray("items").length() } } }
    }

    // ---------------- 印 ----------------

    @Test fun markerNoneHollowFilled() {
        val a = Part("outfit|x|a", "outfit", "x", "A", "a")
        val b = Part("outfit|x|b", "outfit", "x", "B", "b")
        assertEquals(SlotMarker.None, PersonMeta.marker(emptyList(), emptyMap()))
        assertEquals(SlotMarker.Hollow, PersonMeta.marker(listOf(a), emptyMap()))
        // トーンだけ・柄だけは「色なし」扱い
        assertEquals(SlotMarker.Hollow, PersonMeta.marker(listOf(a), mapOf(a.id to StyleMod(tone = "pastel", pattern = "floral"))))
        val pink = OutfitMeta.color("pink")!!.argb!!
        assertEquals(SlotMarker.Filled(pink), PersonMeta.marker(listOf(a), mapOf(a.id to StyleMod(color = "pink"))))
        // いくつもあるときは新しい方の色
        val navy = OutfitMeta.color("navy")!!.argb!!
        assertEquals(SlotMarker.Filled(navy), PersonMeta.marker(listOf(a, b), mapOf(a.id to StyleMod(color = "pink"), b.id to StyleMod(color = "navy"))))
        assertEquals(SlotMarker.Filled(pink), PersonMeta.marker(listOf(a, b), mapOf(a.id to StyleMod(color = "pink"))))
        // 消えた色 ID は色なし
        assertEquals(SlotMarker.Hollow, PersonMeta.marker(listOf(a), mapOf(a.id to StyleMod(color = "no-such-color"))))
    }

    // ---------------- 人物の枠 ----------------

    @Test fun expressionTabIsMergedIntoPerson() {
        assertNull(cats.firstOrNull { it.id == "expression" })
        assertTrue(person.multi)
        assertEquals("人物", person.nameJa)
        // 部品は1つも減らない（同梱 JSON の 人物＋表情・視線 と同じ数）
        assertEquals(rawCount, person.allParts.size)
        assertEquals(335, person.allParts.size) // 公開版は 人物264＋表情・視線70（v3.3: ＋肌の色だけ）
        assertEquals(person.allParts.size, person.allParts.map { it.id }.toSet().size)
        assertTrue(person.allParts.all { it.categoryId == "person" && it.personSlot != null })
        // 表情・視線のグループは人物の後ろに付く。ID は person|表情|…
        assertEquals(listOf("表情", "視線"), person.groups.takeLast(2).map { it.name })
        assertEquals("person|表情|はにかむ顔", p("はにかむ顔").id)
    }

    @Test fun personSlotMapping() {
        val counts = PersonSlot.entries.associateWith { s -> person.allParts.count { it.personSlot == s } }
        println("V32: person slots " + counts.entries.joinToString { "${it.key.label}=${it.value}" })
        assertEquals(mapOf(
            PersonSlot.HAIRSTYLE to 28, PersonSlot.BANGS to 7, PersonSlot.HAIR_COLOR to 35,
            PersonSlot.FACE to 33, PersonSlot.EYES to 35, PersonSlot.EXPRESSION to 35, PersonSlot.GAZE to 35, PersonSlot.MAKEUP to 34,
            PersonSlot.AGE to 27, PersonSlot.BODY to 27, PersonSlot.SKIN to 7, PersonSlot.MOOD to 32,
        ), counts)
        assertEquals(person.allParts.size, counts.values.sum())
        assertEquals(PersonSlot.BANGS, p("ぱっつん前髪").personSlot)
        assertEquals(PersonSlot.BANGS, p("シースルーバング").personSlot)
        assertEquals(PersonSlot.HAIRSTYLE, p("前髪ありのショートボブ").personSlot) // ボブはカットなので髪型
        assertEquals(PersonSlot.SKIN, p("そばかすのある肌").personSlot)
        assertEquals(PersonSlot.SKIN, p("頬のほくろ").personSlot)
        assertEquals(PersonSlot.BODY, p("華奢な体型").personSlot)
        assertEquals(PersonSlot.MOOD, p("1人だけ").personSlot)
        // 行：髪 3つ / 顔 5つ / 体 4つ
        assertEquals(listOf(3, 5, 4), PersonRow.entries.map { PersonSlot.inRow(it).size })
        // 服装など他のカテゴリには人物の枠は付かない
        assertTrue(cats.filter { it.id != "person" }.all { c -> c.allParts.all { it.personSlot == null } })
    }

    @Test fun singleSlotsReplaceAndMultiSlotsAdd() {
        val e1 = person.allParts.first { it.personSlot == PersonSlot.EXPRESSION }
        val e2 = person.allParts.filter { it.personSlot == PersonSlot.EXPRESSION }[1]
        val hair = p("ポニーテール"); val hair2 = p("ウルフカット")
        var s = PromptParts.toggle(cats, emptySet(), e1)
        s = PromptParts.toggle(cats, s, hair)
        s = PromptParts.toggle(cats, s, e2) // 表情は1つだけ → 入れ替わる
        assertEquals(setOf(e2.id, hair.id), s)
        s = PromptParts.toggle(cats, s, hair2) // 髪型はいくつでも
        assertEquals(setOf(e2.id, hair.id, hair2.id), s)
        val a1 = p("20歳"); val a2 = p("30代前半")
        s = PromptParts.toggle(cats, PromptParts.toggle(cats, s, a1), a2)
        assertFalse(a1.id in s); assertTrue(a2.id in s)
    }

    @Test fun randomOnlyInsideTheCurrentSlot() {
        val defaults = PromptParts.defaultSelection(cats)
        val hair = p("ポニーテール"); val eye = p("たれ目")
        val (next, picked) = PromptParts.pickRandom(cats, defaults + hair.id + eye.id, "person", Random(3)) { it.personSlot == PersonSlot.EXPRESSION }
        assertEquals(PersonSlot.EXPRESSION, picked!!.personSlot)
        assertTrue(next.containsAll(defaults + hair.id + eye.id)) // ほかの枠は消えない
    }

    @Test fun hairAndEyeColorUseTheStyleSheet() {
        val hair = p("ポニーテール"); val eye = p("たれ目"); val age = p("20歳")
        assertTrue(PersonMeta.styleable(hair)); assertTrue(PersonMeta.styleable(eye)); assertFalse(PersonMeta.styleable(age))
        val st = StyleMod(color = "pink", tone = "pastel")
        val sel = setOf(hair.id, eye.id, age.id)
        val styles = mapOf(hair.id to st, eye.id to StyleMod(color = "emerald"), age.id to StyleMod(color = "navy"))
        val text = PromptParts.assemble(cats, sel, styles, emptySet(), "")
        assertTrue(text, text.contains("a pastel pink high ponytail"))
        assertTrue(text, text.contains("emerald green gently downturned"))
        assertFalse(text, text.contains("navy")) // 年齢には色は付かない
        // 画像のプロンプトから戻すと、色も戻る
        val r = PromptParts.reverseLookup(cats, text)
        assertEquals(sel, r.selected)
        assertEquals(st, r.styles[hair.id])
        assertEquals(StyleMod(color = "emerald"), r.styles[eye.id])
        assertEquals("", r.freeText)
    }

    @Test fun thumbnailsForExpressionKeepTheCloseUpBase() {
        val smile = p("はにかむ顔")
        assertEquals("expression", PersonMeta.thumbCategory(smile))
        assertTrue(OutfitMeta.thumbBase(PersonMeta.thumbCategory(smile), null, null, ThumbStyle.PERSON).startsWith("close-up face"))
        assertEquals("person", PersonMeta.thumbCategory(p("ポニーテール")))
    }

    // ---------------- 引っ越し ----------------

    @Test fun oldExpressionIdsAreMigrated() {
        assertEquals("person|表情|はにかむ顔", PersonMeta.migrateId("expression|表情|はにかむ顔"))
        assertEquals("u|person|視線|123", PersonMeta.migrateId("u|expression|視線|123"))
        assertEquals("person|髪型|ポニーテール", PersonMeta.migrateId("person|髪型|ポニーテール"))
        assertEquals("pose|立ち|x", PersonMeta.migrateId("pose|立ち|x"))
        val all = cats.flatMap { it.allParts }.map { it.id }.toSet()
        // v3.1 の保存（表情・視線の ID）は全部、今の部品に戻る
        val old = listOf("expression|表情|はにかむ顔", "expression|視線|カメラ目線")
        assertTrue(PersonMeta.migrateIds(old.toSet()).all { it in all })
    }

    @Test fun oldEditsAreMigrated() {
        val mine = Part("u|expression|表情|1", "expression", "表情", "ウインク", "winking playfully", custom = true)
        val e = PersonMeta.migrateEdits(PartEdits(added = listOf(mine), edited = mapOf("expression|表情|はにかむ顔" to ("はにかみ" to "a shy smile")), deleted = setOf("expression|視線|カメラ目線")))
        assertEquals("person", e.added[0].categoryId); assertEquals("u|person|表情|1", e.added[0].id)
        val applied = PromptParts.applyEdits(cats, e).first { it.id == "person" }
        assertTrue(applied.allParts.any { it.ja == "ウインク" && it.personSlot == PersonSlot.EXPRESSION })
        assertTrue(applied.allParts.any { it.ja == "はにかみ" && it.edited })
        assertTrue(applied.allParts.none { it.ja == "カメラ目線" })
        // JSON に書いて読み直しても同じ（引っ越しは何回やっても同じ）
        assertEquals(e, PersonMeta.migrateEdits(PartEdits.fromJson(e.toJson())))
    }

    @Test fun addingToSplitSlotsUsesTheirOwnGroup() {
        assertEquals("前髪", PersonMeta.addGroupFor(PersonSlot.BANGS, "髪型"))
        assertEquals("肌", PersonMeta.addGroupFor(PersonSlot.SKIN, "体型"))
        assertEquals("髪型", PersonMeta.addGroupFor(PersonSlot.HAIRSTYLE, "髪型"))
        val mine = Part("u|person|前髪|1", "person", "前髪", "流し前髪", "side-swept bangs", custom = true)
        val applied = PromptParts.applyEdits(cats, PartEdits(added = listOf(mine))).first { it.id == "person" }
        assertEquals(PersonSlot.BANGS, applied.allParts.first { it.ja == "流し前髪" }.personSlot)
    }

    @Test fun importedTemplatesAreMergedToo() {
        // 表情・視線だけのテンプレート → 人物 になる
        val onlyEx = PromptParts.parseText("""{"categories":[{"id":"expression","name_ja":"表情・視線","multi":true,"groups":[{"name_ja":"表情","items":[{"ja":"笑顔","en":"smiling"}]}]}]}""")
        assertEquals(listOf("person"), onlyEx.map { it.id })
        assertEquals("person|表情|笑顔", onlyEx[0].allParts[0].id)
        // 同じグループ名があっても ID はぶつからない
        val both = PromptParts.parseText("""{"categories":[
          {"id":"person","name_ja":"人物","multi":true,"groups":[{"name_ja":"表情","items":[{"ja":"笑顔","en":"smiling"}]}]},
          {"id":"expression","name_ja":"表情","multi":true,"groups":[{"name_ja":"表情","items":[{"ja":"笑顔","en":"big smile"},{"ja":"泣き顔","en":"crying"}]}]}]}""")
        val pp = both.single().allParts
        assertEquals(3, pp.size); assertEquals(3, pp.map { it.id }.toSet().size)
        // 知らないグループ名は文から推測
        assertEquals(PersonSlot.GAZE, PersonMeta.slotOf("基本", "窓の外を見る", "looking out the window"))
        assertEquals(PersonSlot.MOOD, PersonMeta.slotOf("基本", "日本人", "Japanese"))
    }
}
