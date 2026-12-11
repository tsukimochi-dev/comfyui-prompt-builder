package com.tsukimochi.comfyviewer

import com.tsukimochi.comfyviewer.core.InterSlot
import com.tsukimochi.comfyviewer.core.OutfitMeta
import com.tsukimochi.comfyviewer.core.Part
import com.tsukimochi.comfyviewer.core.PersonMeta
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.SecondPerson
import com.tsukimochi.comfyviewer.core.SlotMarker
import com.tsukimochi.comfyviewer.core.StyleMod
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v3.5：2人目・関わり（9つの枠・2人目を追加・Krea 2 向けの文の組み立て） */
class V35Test {
    private val json = JSONObject(File("src/main/assets/prompt_parts.json").readText())
    private val cats = PromptParts.parse(json)
    private val inter = cats.first { it.id == SecondPerson.CAT }
    private fun slot(s: InterSlot) = inter.allParts.filter { it.interSlot == s }
    private fun ip(s: InterSlot, ja: String) = slot(s).first { it.ja == ja }
    private fun person(ja: String) = cats.first { it.id == PersonMeta.PERSON }.allParts.first { it.ja == ja }
    private val defaults = PromptParts.defaultSelection(cats)

    @Test fun schemaNineGroupsAndLegacyKept() {
        println("V35_COUNTS " + InterSlot.entries.associate { it.ja to slot(it).size } + " legacy=" + inter.allParts.count { it.interSlot == null } +
            " inter=" + inter.allParts.size + " cats=" + cats.size + " all=" + cats.sumOf { it.allParts.size })
        assertEquals("2人目・関わり", inter.nameJa)
        assertEquals("Second Person & Interaction", inter.nameEn)
        assertTrue(inter.multi)
        val raw = (0 until json.getJSONArray("categories").length()).map { json.getJSONArray("categories").getJSONObject(it) }.first { it.getString("id") == "interaction" }
        val groups = (0 until raw.getJSONArray("groups").length()).map { raw.getJSONArray("groups").getJSONObject(it).getString("name_ja") }
        assertEquals(listOf(SecondPerson.LEGACY_GROUP) + InterSlot.entries.map { it.group }, groups)
        // 前からの 18 個（with a companion）は ID もそのまま
        val legacy = inter.allParts.filter { it.interSlot == null }
        assertEquals(18, legacy.size)
        assertTrue(legacy.all { it.id.startsWith("interaction|すべて|") })
        assertTrue(inter.allParts.any { it.id == "interaction|すべて|手をつないで歩く" })
        InterSlot.entries.forEach { s ->
            val l = slot(s)
            assertTrue("${s.ja} empty", l.size >= 8)
            assertEquals("dup ja in ${s.ja}", l.size, l.map { it.ja }.toSet().size)
            assertEquals("dup en in ${s.ja}", l.size, l.map { it.en.lowercase() }.toSet().size)
            l.forEach { p ->
                assertFalse(p.en, Regex("\\b(with with|wearing wearing|having having)\\b|^(with|having|being|who is|a second person)\\b", RegexOption.IGNORE_CASE).containsMatchIn(p.en))
                assertFalse(p.en, p.en.contains("main subject"))
            }
        }
    }

    @Test fun colorRules() {
        // 髪色は色シートなし（でも選ぶと ◯）、服装は全部色が付けられる、小物は colorable のものだけ
        assertTrue(slot(InterSlot.HAIR_COLOR).none { PersonMeta.styleable(it) })
        assertTrue(slot(InterSlot.OUTFIT).all { PersonMeta.styleable(it) })
        assertTrue(PersonMeta.styleable(ip(InterSlot.FEATURE, "キャップ")))
        assertFalse(PersonMeta.styleable(ip(InterSlot.FEATURE, "そばかす")))
        assertEquals(SlotMarker.Hollow, PersonMeta.marker(listOf(ip(InterSlot.HAIR_COLOR, "金髪")), emptyMap()))
        val suit = ip(InterSlot.OUTFIT, "スーツ")
        val navy = "navy"
        assertTrue(PersonMeta.marker(listOf(suit), mapOf(suit.id to StyleMod(color = navy))) is SlotMarker.Filled)
        assertEquals("wearing a navy blue tailored business suit", SecondPerson.phrase(suit, StyleMod(color = navy)))
        assertEquals("carrying a navy blue backpack", SecondPerson.phrase(ip(InterSlot.FEATURE, "リュック"), StyleMod(color = navy)))
    }

    @Test fun offIsBackwardCompatible() {
        val walk = inter.allParts.first { it.id == "interaction|すべて|手をつないで歩く" }
        val sel = defaults + walk.id + ip(InterSlot.PARTNER, "彼氏").id + ip(InterSlot.HAIR_COLOR, "金髪").id
        val old = PromptParts.assemble(cats, defaults + walk.id, emptyMap(), emptySet(), "")
        // OFF：2人目の部品を選んでいても今までと同じ文
        assertEquals(old, PromptParts.assemble(cats, sel, emptyMap(), emptySet(), ""))
        // ON でも 2人目の部品が無ければ今までと同じ
        assertEquals(old, PromptParts.assemble(cats, defaults + walk.id, emptyMap(), emptySet(), "", secondPerson = true))
        assertTrue(old.contains("walking while holding hands with a male companion"))
        assertTrue(old.contains("alone in the frame"))
    }

    @Test fun secondPersonBlockKeepsAttributesApart() {
        val navy = "navy"
        val blonde = person("自然なブロンド").takeIf { true }
        val suit = ip(InterSlot.OUTFIT, "スーツ")
        val sel = defaults + blonde!!.id + listOf(
            ip(InterSlot.PARTNER, "彼氏"), ip(InterSlot.BUILD, "頭ひとつ高い"), ip(InterSlot.BUILD, "がっしり体型"),
            ip(InterSlot.HAIR, "短髪"), ip(InterSlot.HAIR_COLOR, "黒髪"), suit, ip(InterSlot.FEATURE, "丸眼鏡"),
            ip(InterSlot.FACE, "温かい笑顔"), ip(InterSlot.POSITION, "左隣"), ip(InterSlot.ACTION, "手をつないで歩く"),
        ).map { it.id }
        val out = PromptParts.assemble(cats, sel, mapOf(suit.id to StyleMod(color = navy)), emptySet(), "", secondPerson = true)
        println("V35_EXAMPLE $out")
        val (first, second) = out.split(". Two people in the frame. ").let { it[0] to it[1] }
        assertFalse(first.contains("alone in the frame")) // 「1人だけ」は外す
        assertTrue(first.contains("blonde"))
        assertFalse(first.contains("black hair")); assertFalse(first.contains("suit"))
        assertFalse(second.contains("blonde"))
        assertTrue(second.contains("The second person is her boyfriend, a young man in his twenties."))
        assertTrue(second.contains("The second person is taller than the first person by about a head and has a sturdy, athletic build."))
        assertTrue(second.contains("The second person has short, neatly trimmed, jet black hair."))
        assertTrue(second.contains("The second person is wearing a navy blue tailored business suit and wearing round glasses."))
        assertTrue(second.contains("The second person is smiling warmly at the first person."))
        assertTrue(second.contains("The second person is standing on the first person's left side."))
        assertTrue(second.contains("The two of them are holding hands while walking together."))
        assertFalse(Regex("\\b(with with|wearing wearing)\\b").containsMatchIn(out))
        // 一時OFF の部品は入らない
        val off = PromptParts.assemble(cats, sel, emptyMap(), slot(InterSlot.ACTION).map { it.id }.toSet(), "", secondPerson = true)
        assertFalse(off.contains("holding hands while walking together"))
    }

    @Test fun singleSlotsAndHairJoin() {
        var s = setOf<String>()
        s = PromptParts.toggle(cats, s, ip(InterSlot.PARTNER, "彼氏"))
        s = PromptParts.toggle(cats, s, ip(InterSlot.PARTNER, "彼女"))
        assertEquals(setOf(ip(InterSlot.PARTNER, "彼女").id), s)
        s = PromptParts.toggle(cats, s, ip(InterSlot.ACTION, "自撮り"))
        s = PromptParts.toggle(cats, s, ip(InterSlot.ACTION, "乾杯"))
        assertEquals(3, s.size)
        assertEquals("dark brown hair tied up in a ponytail", SecondPerson.hairPhrase("hair tied up in a ponytail", "dark brown hair"))
        assertEquals("a short bob cut and pink hair", SecondPerson.hairPhrase("a short bob cut", "pink hair"))
        assertEquals("is" to "slightly taller than the first person", SecondPerson.predicate("slightly taller than the first person"))
        assertEquals("has" to "a petite build", SecondPerson.predicate("a petite build"))
        assertEquals("A, B, and C", listOf("A", "B", "C").let { SecondPerson.joinPreds(it.map { x -> "is" to x }) }.replace("is ", ""))
    }
}
