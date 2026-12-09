package com.tsukimochi.comfyviewer

import com.tsukimochi.comfyviewer.core.Layer
import com.tsukimochi.comfyviewer.core.OutfitData
import com.tsukimochi.comfyviewer.core.OutfitMeta
import com.tsukimochi.comfyviewer.core.OutfitSlot
import com.tsukimochi.comfyviewer.core.PartCategory
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.StyleMod
import com.tsukimochi.comfyviewer.core.ThumbStyle
import com.tsukimochi.comfyviewer.core.Workflow
import com.tsukimochi.comfyviewer.core.Zone
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** v3：部品データの直し・服の部位×レイヤー・色柄・逆引き・🎲・テンプレート・サムネ用プロンプト */
class V3Test {
    private val assetText = File("src/main/assets/prompt_parts.json").readText()
    private val cats = PromptParts.parse(JSONObject(assetText))
    private val all = cats.flatMap { it.allParts }
    private fun cat(id: String) = cats.first { it.id == id }
    private fun p(ja: String) = all.first { it.ja == ja }

    // ---------- A. 部品データ ----------
    @Test fun soloIsDefaultAndAdultIsSeparatePart() {
        val person = cat("person").allParts
        assertEquals("1人だけ", person[0].ja)
        assertEquals("solo, a single woman alone in the frame, no other people", person[0].en)
        assertTrue(person[0].default)
        val adult = p("成人女性")
        assertEquals("a clearly adult woman", adult.en)
        assertFalse(adult.default) // 自動では入れない
        assertTrue(p("1人だけ").id in PromptParts.defaultSelection(cats))
        // 年齢の部品は残っている
        assertTrue(person.any { it.groupName.contains("年齢") || it.ja.contains("代") })
    }

    @Test fun partsAreContentOnly() {
        // 「a clearly adult woman」や同じ意味の言い回しは「成人女性」以外の部品から消えている
        val bad = Regex("clearly adult|for an adult woman|an adult woman|adult woman", RegexOption.IGNORE_CASE)
        val offenders = all.filter { it.ja != "成人女性" && bad.containsMatchIn(it.en) }
        assertTrue(offenders.joinToString { "${it.ja}=${it.en}" }, offenders.isEmpty())
        assertEquals("Japanese", p("日本人").en)
        // 組み立てても自動で足したり重複を消したりしない
        val text = PromptParts.assemble(cats, setOf(p("1人だけ").id, p("日本人").id))
        assertEquals("solo, a single woman alone in the frame, no other people, Japanese", text)
        // merged.json も同じに直っている
        val merged = File("../../prompt-parts/merged.json").readText()
        assertTrue(merged.contains("\"1人だけ\"") && merged.contains("\"成人女性\""))
    }

    // ---------- C. 服 ----------
    @Test fun modularGroupsMergedWithSlots() {
        val outfit = cat("outfit")
        val names = outfit.groups.map { it.name }
        OutfitData.MODULAR_GROUPS.forEach { g -> assertTrue(g.name, g.name in names) }
        // 部品の ja は服装の中で重複しない
        val jas = outfit.allParts.map { it.ja.trim() }
        assertEquals(jas.size, jas.toSet().size)
        // 全部の服に部位が付いている。上半身・下半身はレイヤーもある
        assertTrue(outfit.allParts.all { it.zone != null })
        assertTrue(outfit.allParts.filter { it.zone == Zone.UPPER || it.zone == Zone.LOWER }.all { it.layer != null })
        // 既存グループからの推定（inferOutfitMeta）
        assertEquals(Zone.UPPER to Layer.INNER, OutfitMeta.infer("私服", "白ブラウス", "a white blouse"))
        assertEquals(Zone.FEET, OutfitMeta.infer("私服", "スニーカー", "white sneakers").first)
        assertEquals(Zone.LOWER, OutfitMeta.infer("私服", "デニム", "slim blue jeans").first)
        // mergeModular=false なら足さない
        val plain = PromptParts.parse(JSONObject(assetText), mergeModular = false)
        assertTrue(plain.first { it.id == "outfit" }.allParts.size < outfit.allParts.size)
    }

    @Test fun layerExclusivePerSlot() {
        val outfit = cat("outfit").allParts
        val upperOuter = outfit.filter { it.zone == Zone.UPPER && it.layer == Layer.OUTER }
        val upperInner = outfit.filter { it.zone == Zone.UPPER && it.layer == Layer.INNER }
        val access = outfit.filter { it.zone == Zone.ACCESSORY }
        var s = PromptParts.toggle(cats, emptySet(), upperOuter[0])
        s = PromptParts.toggle(cats, s, upperInner[0])
        s = PromptParts.toggle(cats, s, upperOuter[1]) // 同じ枠は入れ替え
        assertEquals(setOf(upperOuter[1].id, upperInner[0].id), s)
        s = PromptParts.toggle(cats, s, access[0]); s = PromptParts.toggle(cats, s, access[1]) // 小物はいくつでも
        assertTrue(s.containsAll(listOf(access[0].id, access[1].id, upperOuter[1].id, upperInner[0].id)))
        assertEquals(OutfitSlot(Zone.UPPER, Layer.OUTER), upperOuter[0].slot)
    }

    @Test fun assembleSortsOutfitAddsWearingStylesAndMute() {
        val outfit = cat("outfit").allParts
        val shoes = outfit.first { it.zone == Zone.FEET }
        val top = outfit.first { it.zone == Zone.UPPER && it.layer == Layer.INNER && !it.en.startsWith("wearing") }
        val bottom = outfit.first { it.zone == Zone.LOWER && it.layer == Layer.OUTER && !it.en.startsWith("wearing") }
        val sel = setOf(shoes.id, bottom.id, top.id, p("日本人").id)
        val text = PromptParts.assemble(cats, sel, emptyMap(), emptySet(), "")
        val iTop = text.indexOf(top.en); val iBottom = text.indexOf(bottom.en); val iShoes = text.indexOf(shoes.en)
        assertTrue(text, iTop in 0 until iBottom && iBottom < iShoes)
        assertTrue(text, text.contains("wearing ${top.en}"))
        assertFalse(text, text.contains("wearing ${bottom.en}"))
        // 色・柄
        val styled = PromptParts.assemble(cats, sel, mapOf(top.id to StyleMod(color = "pink", tone = "pastel")), emptySet(), "")
        assertTrue(styled, styled.contains("pastel pink"))
        // 一時OFF（ミュート）は入らない、自由文は最後
        val muted = PromptParts.assemble(cats, sel, emptyMap(), setOf(top.id), "soft smile")
        assertFalse(muted.contains(top.en))
        assertTrue(muted, muted.contains("wearing ${bottom.en}"))
        assertTrue(muted.endsWith(", soft smile"))
    }

    @Test fun applyStyleWordOrderAndPeel() {
        val st = StyleMod(color = "pink", tone = "pastel", pattern = "floral", sheer = "sheer", material = "lace")
        assertNotNull(OutfitMeta.color("pink")); assertNotNull(OutfitMeta.tone("pastel"))
        val out = OutfitMeta.applyStyle("a blouse", st)
        val c = OutfitMeta.color("pink")!!.en; val t = OutfitMeta.tone("pastel")!!.en
        val pt = OutfitMeta.pattern("floral")!!.en; val sh = OutfitMeta.sheer("sheer")!!.en; val m = OutfitMeta.material("lace")!!.en
        assertEquals("a $sh $t $c $pt $m blouse", out)
        assertEquals("wearing an ${OutfitMeta.color("orange")?.en ?: "orange"} dress".let { it.startsWith("wearing") }, true)
        // 色だけ・母音の冠詞
        val red = OutfitMeta.COLORS.first { it.en.first().lowercaseChar() !in "aeiou" }
        assertEquals("a ${red.en} skirt", OutfitMeta.applyStyle("a skirt", StyleMod(color = red.id)))
        assertEquals("wearing a ${red.en} coat", OutfitMeta.applyStyle("wearing a coat", StyleMod(color = red.id)))
        assertEquals("${red.en} jeans", OutfitMeta.applyStyle("jeans", StyleMod(color = red.id)))
        // 逆
        val (cands, mod) = OutfitMeta.peelStyle(out)!!
        assertTrue("blouse" in cands || "a blouse" in cands)
        assertEquals(st, mod)
        assertNull(OutfitMeta.peelStyle("a blouse"))
        assertEquals(29, OutfitMeta.COLORS.size); assertEquals(5, OutfitMeta.TONES.size)
    }

    @Test fun reverseLookupRestoresPartsStylesAndLeftovers() {
        val outfit = cat("outfit").allParts
        val top = outfit.first { it.zone == Zone.UPPER && it.layer == Layer.INNER && it.en.startsWith("a ") }
        val skirt = outfit.first { it.zone == Zone.LOWER && it.layer == Layer.OUTER && !it.en.startsWith("wearing") }
        val sel = setOf(p("1人だけ").id, p("日本人").id, p("成人女性").id, top.id, skirt.id)
        val styles = mapOf(top.id to StyleMod(color = "pink", pattern = "floral"))
        val prompt = PromptParts.assemble(cats, sel, styles, emptySet(), "holding a red umbrella, (rim light:1.2)")
        val r = PromptParts.reverseLookup(cats, prompt)
        assertEquals(sel, r.selected)
        assertEquals(styles, r.styles)
        assertEquals("holding a red umbrella, rim light", r.freeText) // 重みは外して残りへ
        // 戻したもので組み立て直すと同じ文（重み以外）
        assertEquals(PromptParts.assemble(cats, sel, styles, emptySet(), "holding a red umbrella, rim light"),
            PromptParts.assemble(cats, r.selected, r.styles, emptySet(), r.freeText))
        // 何も一致しない
        val none = PromptParts.reverseLookup(cats, "zzz qqq")
        assertTrue(none.selected.isEmpty()); assertEquals("zzz qqq", none.freeText)
    }

    @Test fun randomPerCategory() {
        val base = PromptParts.defaultSelection(cats)
        // 1つだけのカテゴリ：入れ替わる
        var s = base
        val pose = cat("pose")
        repeat(5) { i ->
            val (n, picked) = PromptParts.pickRandom(cats, s, "pose", Random(i))
            assertNotNull(picked)
            assertEquals(1, n.count { id -> pose.allParts.any { it.id == id } })
            s = n
        }
        // 人物：既定（1人だけ・品質）は残る
        val (n2, picked2) = PromptParts.pickRandom(cats, base, "person", Random(1))
        assertTrue(base.all { it in n2 })
        assertFalse(picked2!!.default)
        // 服：部位×レイヤーのルールを守る
        var o = base
        repeat(30) { i -> o = PromptParts.pickRandom(cats, o, "outfit", Random(i)).first }
        val chosen = cat("outfit").allParts.filter { it.id in o }
        assertEquals(1, chosen.size)
    }

    // ---------- B. テンプレート ----------
    @Test fun parseTextAcceptsWindowsExportAndRoundTrips() {
        // Windows 版 exportMergedJson の形（name_ja のグループ・source・zone なし）。BOM 付き
        val win = JSONObject("""
        {"categories":[
          {"id":"outfit","name_ja":"服装","name_en":"Outfit","multi":true,"groups":[
            {"name_ja":"私服","items":[
              {"ja":"白ブラウス","en":"a white blouse","source":["user"]},
              {"ja":"キャミソール","en":"a lace camisole"}]},
            {"name_ja":"上半身・アウター","items":[{"ja":"自作ジャケット","en":"a custom cropped jacket"}]}]},
          {"id":"person","name_ja":"人物","multi":true,"groups":[
            {"name_ja":"基本","items":[{"ja":"1人だけ","en":"solo","default":true}]}]}]}
        """)
        val c = PromptParts.parseText("\uFEFF" + win.toString(2))
        val outfit = c.first { it.id == "outfit" }
        assertTrue(outfit.allParts.any { it.ja == "自作ジャケット" && it.zone == Zone.UPPER && it.layer == Layer.OUTER })
        assertEquals(Zone.UPPER, outfit.allParts.first { it.ja == "白ブラウス" }.zone)
        assertTrue(c.first { it.id == "person" }.allParts[0].default)
        // 配列のルート・template.categories のルート
        val arr = PromptParts.parseText(win.getJSONArray("categories").toString())
        assertEquals(c.size, arr.size)
        val wrapped = PromptParts.parseText(JSONObject().put("template", win).toString())
        assertEquals(c.flatMap { it.allParts }.size, wrapped.flatMap { it.allParts }.size)
        // 壊れた・空の JSON は例外
        assertThrows(Exception::class.java) { PromptParts.parseText("{\"categories\":[]}") }
        assertThrows(Exception::class.java) { PromptParts.parseText("not json") }
        // 同梱の JSON も読める
        assertEquals(all.size, PromptParts.parseText(assetText).flatMap { it.allParts }.size)
    }

    // ---------- D. サムネ用プロンプト ----------
    @Test fun thumbPromptAlwaysContainsTheParts() {
        val outfit = cat("outfit").allParts
        for (style in ThumbStyle.entries) for (part in all) {
            val base = OutfitMeta.thumbBase(part.categoryId, part.zone, part.layer, style)
            if (part.en.isBlank()) continue
            val prompt = OutfitMeta.buildThumbPrompt(base, part.en)
            assertTrue("${part.ja} $style", prompt.contains(part.en.trim().trimEnd('.', ',').trim()))
            assertFalse(prompt.contains("{part}"))
        }
        // 上半身の部品にズボン類が混ざらない（Windows 版の「トップスなのにパンツ」対策）
        val lowerWords = Regex("\\b(pants|jeans|trousers|skirt|shorts|leggings)\\b", RegexOption.IGNORE_CASE)
        for (style in ThumbStyle.entries) for (part in outfit.filter { it.zone == Zone.UPPER }) {
            val prompt = OutfitMeta.buildThumbPrompt(OutfitMeta.thumbBase("outfit", part.zone, part.layer, style), part.en)
            if (!lowerWords.containsMatchIn(part.en)) assertFalse("${part.ja} $style: $prompt", lowerWords.containsMatchIn(prompt))
        }
        val up = outfit.first { it.zone == Zone.UPPER }
        assertTrue(OutfitMeta.thumbBase("outfit", Zone.UPPER, up.layer, ThumbStyle.MANNEQUIN).startsWith("upper body torso mannequin wearing {part}, cropped at the waist"))
        assertTrue(OutfitMeta.thumbBase("outfit", Zone.LOWER, Layer.OUTER, ThumbStyle.MANNEQUIN).startsWith("lower body mannequin wearing {part}"))
        assertTrue(OutfitMeta.thumbBase("outfit", Zone.UPPER, Layer.INNER, ThumbStyle.ITEM).startsWith("flat lay photograph of {part} laid flat on a clean surface, empty garment only"))
        assertEquals("person, human, model, body, face, hands, mannequin", OutfitMeta.thumbExtraNegative("outfit", ThumbStyle.ITEM))
        assertTrue(OutfitMeta.thumbBase("pose", null, null, ThumbStyle.PERSON).contains("3D artist mannequin"))
        assertTrue(OutfitMeta.thumbBase("location", null, null, ThumbStyle.PERSON).contains("no people"))
        assertTrue(OutfitMeta.thumbExtraNegative("location", ThumbStyle.PERSON).contains("person"))
        assertTrue(OutfitMeta.thumbBase("expression", null, null, ThumbStyle.PERSON).startsWith("close-up face"))
        // 単体が意味のないカテゴリはマネキンに
        assertEquals(OutfitMeta.thumbBase("expression", null, null, ThumbStyle.MANNEQUIN), OutfitMeta.thumbBase("expression", null, null, ThumbStyle.ITEM))
        // 人物スタイルは成人と明記
        assertTrue(OutfitMeta.thumbBase("outfit", Zone.FULL, null, ThumbStyle.PERSON).contains("adult"))
        // {part} が無いテンプレートは先頭に付ける・英語が空なら作らない
        assertEquals("a hat, studio", OutfitMeta.buildThumbPrompt("studio", "a hat"))
        assertThrows(IllegalArgumentException::class.java) { OutfitMeta.buildThumbPrompt("x {part}", "  ") }
        // キーは部位ごと
        assertFalse(OutfitMeta.thumbBaseKey("outfit", Zone.UPPER, Layer.OUTER, ThumbStyle.MANNEQUIN) == OutfitMeta.thumbBaseKey("outfit", Zone.LOWER, Layer.OUTER, ThumbStyle.MANNEQUIN))
        // フォールバック順は Windows 版と同じ
        assertEquals(listOf(ThumbStyle.PERSON, ThumbStyle.MANNEQUIN, ThumbStyle.ITEM), ThumbStyle.PERSON.fallbackOrder)
        assertEquals(listOf(ThumbStyle.MANNEQUIN, ThumbStyle.PERSON, ThumbStyle.ITEM), ThumbStyle.MANNEQUIN.fallbackOrder)
        assertEquals(listOf(ThumbStyle.ITEM, ThumbStyle.PERSON, ThumbStyle.MANNEQUIN), ThumbStyle.ITEM.fallbackOrder)
    }

    @Test fun previewOnlySwapsSaveImage() {
        val g = JSONObject(File("src/test/resources/krea2_workflow_api.json").readText())
        val saves = g.keys().asSequence().count { g.getJSONObject(it).optString("class_type") == "SaveImage" }
        assertTrue(saves > 0)
        val pv = Workflow.toPreviewOnly(g)
        assertEquals(0, pv.keys().asSequence().count { pv.getJSONObject(it).optString("class_type") == "SaveImage" })
        val previews = pv.keys().asSequence().map { pv.getJSONObject(it) }.filter { it.optString("class_type") == "PreviewImage" }.toList()
        assertEquals(saves, previews.size)
        assertTrue(previews.all { !it.getJSONObject("inputs").has("filename_prefix") && it.getJSONObject("inputs").has("images") })
        // 元のグラフは変わらない
        assertEquals(saves, g.keys().asSequence().count { g.getJSONObject(it).optString("class_type") == "SaveImage" })
    }
}

/** 公開用の同梱データに、きわどい語が入っていないことを確かめる */
class PublicSafeDataTest {
    private val text = File("src/main/assets/prompt_parts.json").readText().lowercase()
    @Test fun bundledPartsAreAllAges() {
        val banned = listOf("lingerie", "panties", "thong", "garter", "bikini", "swimsuit", "monokini", "bra ", " bra,", "babydoll",
            "wet-look", "nipple", "cleavage", "ランジェリー", "ショーツ", "ビキニ", "水着", "ベビードール", "ガーター", "寝室", "ベッド",
            // v3.4: 健全な寝そべり系（空を見る・芝生・砂浜・読書）は戻した。ベッド・寝室っぽいものは入れない
            "bedroom", "in bed", "on a bed", "on the bed", "bed sheet", "bedsheet", "under the covers", "うつ伏せ", "うつぶせ",
            "クッションを抱えて寝そべる", "ソファに横になってくつろぐ", "寝転んでスマホを見る")
        val hits = banned.filter { text.contains(it) }
        assertTrue("きわどい語が残ってるよ: $hits", hits.isEmpty())
    }
}
