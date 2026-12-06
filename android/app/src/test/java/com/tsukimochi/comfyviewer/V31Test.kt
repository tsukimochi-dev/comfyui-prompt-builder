package com.tsukimochi.comfyviewer

import com.tsukimochi.comfyviewer.core.Layer
import com.tsukimochi.comfyviewer.core.OutfitData
import com.tsukimochi.comfyviewer.core.OutfitMeta
import com.tsukimochi.comfyviewer.core.OutfitSlot
import com.tsukimochi.comfyviewer.core.Part
import com.tsukimochi.comfyviewer.core.PartEdits
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.StyleMod
import com.tsukimochi.comfyviewer.core.Zone
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v3.1：服装の「色」「素材」グループを外した・色/素材が増えた・枠のラベル */
class V31Test {
    private val text = File("src/main/assets/prompt_parts.json").readText()
    private val cats = PromptParts.parse(JSONObject(text))
    private val outfit = cats.first { it.id == "outfit" }

    @Test fun outfitHasNoColorOrMaterialGroupsAnymore() {
        assertTrue(outfit.groups.none { it.name == "色" || it.name == "素材" })
        // 服装以外の「色」グループ（光・色・雰囲気）はそのまま
        assertTrue(cats.first { it.id == "light" }.groups.any { it.name == "色" })
        // 同梱 JSON にも merged.json にも残っていない
        val merged = JSONObject(File("../../prompt-parts/merged.json").readText())
        val mo = (0 until merged.getJSONArray("categories").length()).map { merged.getJSONArray("categories").getJSONObject(it) }.first { it.getString("id") == "outfit" }
        val names = (0 until mo.getJSONArray("groups").length()).map { mo.getJSONArray("groups").getJSONObject(it).getString("name_ja") }
        assertFalse(names.toString(), names.contains("色") || names.contains("素材"))
        // 小物ゾーンの部品は残っている（色・素材が無くても使える）
        assertTrue(outfit.allParts.any { it.zone == Zone.ACCESSORY })
    }

    @Test fun newColorsAndMaterialsExist() {
        val colors = OutfitData.COLORS
        assertEquals(colors.size, colors.map { it.id }.toSet().size)
        assertEquals(colors.size, colors.map { it.en }.toSet().size)
        mapOf("emerald" to "エメラルドグリーン", "sage" to "セージグリーン", "mint" to "ミントグリーン", "mustard" to "マスタード", "terracotta" to "テラコッタ",
            "camel" to "キャメル", "milktea" to "ミルクティーベージュ", "bordeaux" to "ボルドー", "charcoal" to "チャコールグレー",
            "champagne" to "シャンパンゴールド", "silver" to "シルバー").forEach { (id, ja) ->
            val c = OutfitMeta.color(id); assertNotNull(id, c); assertEquals(ja, c!!.ja); assertNotNull(id, c.argb)
        }
        val mats = OutfitData.MATERIALS
        assertEquals(mats.size, mats.map { it.id }.toSet().size)
        listOf("tweed", "linen", "suede", "tulle", "organza", "mohair", "fleece", "ribbed knit", "cashmere wool").forEach { en ->
            assertTrue(en, mats.any { it.en == en })
        }
        // 元からある色・素材はそのまま
        assertEquals("navy blue", OutfitMeta.color("navy")!!.en); assertEquals("denim", OutfitMeta.material("denim")!!.en)
    }

    @Test fun newOptionsRoundTripThroughApplyAndPeel() {
        val blazer = outfit.allParts.first { it.en == "tailored blazer jacket" }
        val st = StyleMod(color = "charcoal", material = "cashmere")
        val phrase = OutfitMeta.applyStyle(blazer.en, st)
        assertEquals("charcoal gray cashmere wool tailored blazer jacket", phrase)
        val r = PromptParts.reverseLookup(cats, "wearing a $phrase, soft smile")
        assertEquals(setOf(blazer.id), r.selected)
        assertEquals(st, r.styles[blazer.id])
        assertEquals("soft smile", r.freeText)
        // 長い名前を先に読む（ミルクティーベージュが「ベージュ」に化けない・リブニットが「ニット」に化けない）
        val tee = outfit.allParts.first { it.en == "t-shirt" }
        val st2 = StyleMod(color = "milktea", material = "ribbed-knit")
        val r2 = PromptParts.reverseLookup(cats, OutfitMeta.applyStyle(tee.en, st2))
        assertEquals(st2, r2.styles[tee.id])
        val st3 = StyleMod(color = "emerald", material = "tulle")
        val skirt = outfit.allParts.first { it.en == "pleated skirt" }
        assertEquals(st3, PromptParts.reverseLookup(cats, OutfitMeta.applyStyle(skirt.en, st3)).styles[skirt.id])
    }

    @Test fun oldColorAndMaterialPhrasesStayAsFreeTextWhenRestoring() {
        // v3 の「色」「素材」部品の英文（今は部品に無い）が入った昔のプロンプトでも落ちず、文は消えずに「部品以外の文」へ
        val old = "an outfit in muted dusty rose, made of classic sturdy washed denim, soft smile"
        val r = PromptParts.reverseLookup(cats, old)
        assertTrue(r.freeText, r.freeText.contains("an outfit in muted dusty rose") && r.freeText.contains("made of classic sturdy washed denim"))
        // 保存済みの選択に消えた ID が入っていても、組み立ては落ちない（無視される）
        val a = PromptParts.assemble(cats, setOf("outfit|色|くすみピンク", "outfit|素材|しっかりしたデニム生地"), mapOf("outfit|色|くすみピンク" to StyleMod(color = "pink")), emptySet(), "")
        assertEquals("", a)
    }

    @Test fun customPartsAddedToRemovedGroupsAreKept() {
        val mine = Part("u|outfit|色|1", "outfit", "色", "マイカラー", "a my-own-color outfit", custom = true)
        val applied = PromptParts.applyEdits(cats, PartEdits(added = listOf(mine))).first { it.id == "outfit" }
        val g = applied.groups.first { it.name == "色" }
        assertEquals(listOf("マイカラー"), g.parts.map { it.ja })
        assertEquals(Zone.ACCESSORY, g.parts[0].zone)
        // 消した自作部品は戻らない
        assertTrue(PromptParts.applyEdits(cats, PartEdits(added = listOf(mine), deleted = setOf(mine.id))).first { it.id == "outfit" }.groups.none { it.name == "色" })
    }

    @Test fun slotLabelsAreShort() {
        assertEquals("脚", Zone.FEET.ja); assertEquals("小物", Zone.ACCESSORY.ja)
        assertEquals("脚", OutfitSlot(Zone.FEET).label)
        // 昔の呼び名「足元」でも検索で見つかる
        assertTrue(PromptParts.search(cats, "足元").isNotEmpty())
        assertEquals(listOf("アウター", "インナー"), Layer.entries.map { it.ja }.take(2))
    }
}
