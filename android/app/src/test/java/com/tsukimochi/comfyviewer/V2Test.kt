package com.tsukimochi.comfyviewer

import com.tsukimochi.comfyviewer.core.GenParams
import com.tsukimochi.comfyviewer.core.HistoryParser
import com.tsukimochi.comfyviewer.core.ImageKeys
import com.tsukimochi.comfyviewer.core.ImageRef
import com.tsukimochi.comfyviewer.core.IncrementalHistory
import com.tsukimochi.comfyviewer.core.PartEdits
import com.tsukimochi.comfyviewer.core.Part
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.Workflow
import com.tsukimochi.comfyviewer.ui.GenForm
import com.tsukimochi.comfyviewer.ui.fmtNum
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** Krea2 ワークフロー（UNETLoader + ClownsharKSampler_Beta の2パス） */
class Krea2WorkflowTest {
    private val graph = JSONObject(File("src/test/resources/krea2_workflow_api.json").readText())
    private val mapping = Workflow.detectMapping(graph)

    @Test fun detectsKrea2Mapping() {
        Workflow.validateApiFormat(graph)
        assertEquals("91:108", mapping.steps!!.nodeId)      // 1パス目のサンプラーにフォールバック
        assertEquals("91:108", mapping.sampler!!.nodeId)
        assertEquals("91:104", mapping.positive!!.nodeId)   // KreaSeedVarianceEnhancer の先
        assertEquals("91:96", mapping.negative!!.nodeId)
        assertEquals("91:93", mapping.width!!.nodeId)
        assertNull(mapping.ckpt)                             // チェックポイントのノードはない
        assertEquals(listOf("112"), mapping.save.map { it.nodeId })
        assertEquals("ClownsharKSampler_Beta", Workflow.samplerClass(graph, mapping))
    }

    @Test fun importFillsFormFromWorkflow() {
        val f = GenForm.fromWorkflow(GenForm(prompt = "いまの入力", ckpt = "x.safetensors", steps = "25", cfg = "7"), graph, mapping)
        assertEquals("12", f.steps)
        assertEquals("1", f.cfg)
        assertEquals("1440", f.width); assertEquals("1920", f.height)
        assertEquals("linear/euler", f.sampler)
        assertEquals("beta", f.scheduler)
        assertNull(f.ckpt)                                   // モデルは「ワークフローのまま」
        assertEquals("328972846081330", f.seed)
        assertEquals("いまの入力", f.prompt)                 // ワークフロー側が空なら入力を残す
        assertTrue(f.negative.startsWith("blurry, lowres"))
    }

    @Test fun injectLeavesWorkflowValuesUntouched() {
        val f = GenForm.fromWorkflow(GenForm(prompt = "a woman on the beach"), graph, mapping)
        val p = GenForm.toParams(f, 42L)
        val g = Workflow.inject(graph, mapping, p, Instant.parse("2026-11-28T03:00:00Z"))
        val s1 = g.getJSONObject("91:108").getJSONObject("inputs")
        val orig1 = graph.getJSONObject("91:108").getJSONObject("inputs")
        assertEquals(12, s1.get("steps"))
        assertEquals(orig1.get("cfg"), s1.get("cfg"))       // 1 のまま（1.0 に書き換えない）
        assertEquals("linear/euler", s1.getString("sampler_name"))
        assertEquals("beta", s1.getString("scheduler"))
        assertEquals(42L, s1.getLong("seed"))
        // 2パス目は全く触らない
        assertEquals(graph.getJSONObject("91:109").toString(), g.getJSONObject("91:109").toString())
        assertEquals("a woman on the beach", g.getJSONObject("91:104").getJSONObject("inputs").getString("text"))
        assertEquals("2026-11-28/app", g.getJSONObject("112").getJSONObject("inputs").getString("filename_prefix"))
        assertEquals("example_unet.safetensors", g.getJSONObject("91:100").getJSONObject("inputs").getString("unet_name"))
    }

    @Test fun blankStepsCfgMeanWorkflowValue() {
        val f = GenForm(prompt = "x", width = "1440", height = "1920", steps = "", cfg = " ")
        val p = GenForm.toParams(f, 1L)
        assertNull(p.steps); assertNull(p.cfg)
        val g = Workflow.inject(graph, mapping, p.copy(ckpt = "should-not-appear"), Instant.now())
        assertEquals(12, g.getJSONObject("91:108").getJSONObject("inputs").get("steps"))
        assertFalse(g.toString().contains("should-not-appear")) // ckpt ノードがないので入らない
    }

    @Test fun fmtNumDropsZero() {
        assertEquals("1", fmtNum(1.0)); assertEquals("6.5", fmtNum(6.5)); assertEquals("7", fmtNum(7.0))
    }
}

class PromptPartsTest {
    private val cats = PromptParts.parse(JSONObject(File("src/main/assets/prompt_parts.json").readText()))
    private fun part(cat: String, ja: String) = cats.first { it.id == cat }.allParts.first { it.ja == ja }

    @Test fun loadsBundledParts() {
        assertEquals(13, cats.size) // v3.4: 「仕草・動作」はポーズの動作にまとめた。v3.2: 「表情・視線」は「人物」にまとめた
        // v3.1: 同梱 1363（服装の「色」「素材」グループ69個を外した）＋ 服の部位×レイヤー部品（重複は除く）
        assertEquals(1881, cats.sumOf { it.allParts.size }) // v3.5: 2人目の9グループ +325 ← v3.3: ポーズ枠 +73・肌の色だけ +1・寝そべり系 -8 → v3.4: 走る＋腕と手 +50・健全な寝そべり +6・仕草の重複 -1・残りの寝そべり +3
        assertEquals(cats.sumOf { it.allParts.size }, cats.flatMap { it.allParts }.map { it.id }.toSet().size) // ID は重複しない
        assertFalse(cats.first { it.id == "pose" }.multi)
        assertNull(cats.firstOrNull { it.id == "gesture" })
        assertEquals(7, PromptParts.defaultSelection(cats).size) // v3 で「1人だけ」が増えた
    }

    @Test fun poseIsSingleGestureIsMulti() {
        val pose = cats.first { it.id == "pose" }.allParts
        var s = PromptParts.toggle(cats, emptySet(), pose[0])
        s = PromptParts.toggle(cats, s, pose[5])
        assertEquals(setOf(pose[5].id), s)
        val g = pose.filter { it.poseSlot == com.tsukimochi.comfyviewer.core.PoseSlot.ACTION }
        s = PromptParts.toggle(cats, s, g[0]); s = PromptParts.toggle(cats, s, g[1])
        assertTrue(s.containsAll(listOf(g[0].id, g[1].id, pose[5].id)))
        s = PromptParts.toggle(cats, s, g[0]) // もう一度タップで外れる
        assertFalse(g[0].id in s)
    }

    @Test fun aspectSetsSizeNotText() {
        val a45 = part("composition", "縦長4:5")
        val a169 = part("composition", "横長16:9")
        var s = PromptParts.toggle(cats, emptySet(), a45)
        s = PromptParts.toggle(cats, s, part("composition", "全身"))
        s = PromptParts.toggle(cats, s, a169) // 縦横比は1つだけ
        assertFalse(a45.id in s)
        assertEquals(a169, PromptParts.selectedAspect(cats, s))
        assertFalse(PromptParts.assemble(cats, s).contains("16:9"))
        assertEquals(1488 to 1856, PromptParts.sizeForAspect("4:5", "縦長4:5"))
        assertEquals(1440 to 1920, PromptParts.sizeForAspect("3:4", "縦長3:4"))
        assertEquals(1664 to 1664, PromptParts.sizeForAspect("1:1", "正方形"))
        assertEquals(1088 to 1920, PromptParts.sizeForAspect("9:16"))
        assertEquals(1920 to 1088, PromptParts.sizeForAspect("16:9", "横長16:9"))
        assertEquals(1920 to 816, PromptParts.sizeForAspect("21:9"))
        // ラベルが「縦長」なのに 4:3 と書いてあるデータでも縦長にする
        assertEquals(1440 to 1920, PromptParts.sizeForAspect("4:3", "縦長4:3"))
        // 長辺は 1440〜1920
        for (p in cats.flatMap { it.allParts }.filter { it.aspect != null }) {
            val (w, h) = PromptParts.sizeForAspect(p.aspect!!, p.ja)!!
            assertTrue("${p.ja} $w×$h", maxOf(w, h) in 1440..1920 && w % 16 == 0 && h % 16 == 0)
            if (p.ja.contains("縦")) assertTrue(p.ja, h > w)
            if (p.ja.contains("横")) assertTrue(p.ja, w > h)
        }
    }

    @Test fun assemblesInCategoryOrder() {
        val s = setOf(part("location", cats.first { it.id == "location" }.allParts[0].ja).id,
            cats.first { it.id == "art_style" }.allParts[0].id,
            cats.first { it.id == "person" }.allParts.first { it.ja == "日本人" }.id)
        val text = PromptParts.assemble(cats, s)
        val i1 = text.indexOf(cats.first { it.id == "art_style" }.allParts[0].en)
        val i2 = text.indexOf("Japanese")
        val i3 = text.indexOf(cats.first { it.id == "location" }.allParts[0].en)
        assertTrue(text, i1 in 0 until i2 && i2 < i3)
        assertTrue(text.contains(", "))
        assertEquals("a, b", PromptParts.appendToPrompt("a", "b"))
        assertEquals("a, b", PromptParts.appendToPrompt("a,", "b"))
        assertEquals("b", PromptParts.appendToPrompt("  ", "b"))
    }

    @Test fun searchFindsJaAndEn() {
        assertTrue(PromptParts.search(cats, "アイドル").any { it.ja.contains("アイドル") })
        assertTrue(PromptParts.search(cats, "beach").isNotEmpty())
        assertTrue(PromptParts.search(cats, "").isEmpty())
    }

    @Test fun userEditsAreLayered() {
        val target = cats.first { it.id == "pose" }.allParts[0]
        val gone = cats.first { it.id == "pose" }.allParts[1]
        val mine = Part("u|pose|座る|1", "pose", "座る", "芝生で体育座り", "sitting on the lawn with both knees bent", custom = true)
        val edits = PartEdits(added = listOf(mine), edited = mapOf(target.id to Pair("直した", "edited text")), deleted = setOf(gone.id))
        val round = PartEdits.fromJson(JSONObject(edits.toJson().toString()))
        assertEquals(edits, round)
        val merged = PromptParts.applyEdits(cats, round)
        val pose = merged.first { it.id == "pose" }.allParts
        assertEquals("edited text", pose.first { it.id == target.id }.en)
        assertTrue(pose.none { it.id == gone.id })
        assertTrue(pose.any { it.id == mine.id && it.custom })
    }
}

class SyncAndKeysTest {
    private fun historyJson(ids: List<Int>): JSONObject {
        val o = JSONObject()
        for (i in ids) o.put("p$i", JSONObject("""{"prompt":[$i,"p$i",{},{"create_time":${1_700_000_000_000L + i * 1000}},["9"]],
            "outputs":{"9":{"images":[{"filename":"app_00001_.png","subfolder":"2026-11-28","type":"output"}]}},
            "status":{"status_str":"success","completed":true,"messages":[]}}"""))
        return o
    }

    @Test fun incrementalOnlyAsksForNewItems() = runBlocking {
        val all = (1..500).toList() // 1 が一番古い
        val asked = ArrayList<Int>()
        val fetch: suspend (Int) -> JSONObject = { n -> asked += n; historyJson(all.takeLast(n)) }
        // 前回 480 件まで取り込み済み → 新しい 20 件だけ。1回のリクエスト(24件)で済む
        val seen = (1..480).map { "p$it" }.toSet()
        val r = IncrementalHistory.fetchNew(fetch, { it in seen })
        assertEquals(20, r.newEntries.size)
        assertEquals(listOf(24), asked)
        // 初回（何も見ていない）は広げながら全部
        asked.clear()
        val r2 = IncrementalHistory.fetchNew(fetch, { false })
        assertEquals(500, r2.newEntries.size)
        assertEquals(listOf(24, 96, 384, 1536), asked)
        // 新しいものがない
        asked.clear()
        val r3 = IncrementalHistory.fetchNew(fetch, { true })
        assertEquals(0, r3.newEntries.size); assertEquals(1, r3.requests)
    }

    @Test fun reusedFilenameGetsDifferentKey() {
        val ref = ImageRef("app_00001_.png", "2026-11-28", "output")
        val k1 = ImageKeys.key("history", "prompt-A", ref)
        val k2 = ImageKeys.key("history", "prompt-B", ref)
        assertNotEquals(k1, k2)
        assertNotEquals(ImageKeys.localBase(k1), ImageKeys.localBase(k2))
        assertEquals(k1, ImageKeys.key("history", "prompt-A", ref.copy()))
    }

    @Test fun finishedFlag() {
        val e = HistoryParser.parse(historyJson(listOf(1))).first()
        assertTrue(e.finished)
    }
}
