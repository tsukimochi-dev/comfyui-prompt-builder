package com.tsukimochi.comfyviewer.e2e

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tsukimochi.comfyviewer.core.Workflow
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.Layer
import com.tsukimochi.comfyviewer.core.OutfitMeta
import com.tsukimochi.comfyviewer.core.OutfitSlot
import com.tsukimochi.comfyviewer.core.StyleMod
import com.tsukimochi.comfyviewer.core.ThumbStyle
import com.tsukimochi.comfyviewer.core.Zone
import com.tsukimochi.comfyviewer.data.PartThumbs
import com.tsukimochi.comfyviewer.data.TemplateRepo
import com.tsukimochi.comfyviewer.ui.PartView
import com.tsukimochi.comfyviewer.ui.PickerTuning
import com.tsukimochi.comfyviewer.core.PersonSlot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import com.tsukimochi.comfyviewer.ui.ThumbGenConfig
import androidx.compose.ui.test.click
import com.tsukimochi.comfyviewer.data.TransDir
import com.tsukimochi.comfyviewer.ui.Conn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.security.MessageDigest
import java.time.Instant

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xxhdpi")
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AppE2eTest : E2eBase() {
    private val today = Workflow.jstDate(Instant.now())

    private fun ui(block: () -> Unit) = compose.runOnUiThread(block)
    private fun online() = waitFor("接続") { vm.conn is Conn.Online }
    private fun stats() = mockGet("/mock/stats")
    private fun JSONArray.strs(): List<String> = (0 until length()).map { opt(it).toString() }

    @Test fun t1_viewer_thumbnails_incremental_favorites_cache() {
        // モックは新しく起動した状態（履歴65件）で、最初に走る前提
        online()
        compose.onNodeWithText("ビューアー").performClick()
        waitFor("同期", 90_000) { !vm.syncing && vm.store.images.value.size >= 65 }
        val imgs = vm.store.images.value
        // 一覧はサムネだけ：原寸は1枚も落としていない
        assertTrue(imgs.none { it.hasFull })
        assertTrue(imgs.all { vm.store.thumbOf(it) != null })
        assertTrue(imgs.all { (it.fullBytes ?: 0) > 0 }) // HEAD でサイズは分かっている
        var s = stats()
        assertEquals(0, s.getLong("view_full_bytes"))
        assertTrue(s.getLong("view_preview_bytes") > 0)
        val req1 = s.getJSONArray("history_requests").strs()
        println("E2E: history requests (first sync) = $req1  preview bytes=${s.getLong("view_preview_bytes")}  full sizes=${imgs.sumOf { it.fullBytes ?: 0 }}")
        assertEquals(listOf("24", "96"), req1)
        shot("v2_01_viewer_thumbs.png")

        // 2回目の同期：新しい履歴だけ（24件のページ1回で終わる）
        ui { vm.sync() }
        waitFor("再同期") { !vm.syncing }
        s = stats()
        assertEquals(listOf("24", "96", "24"), s.getJSONArray("history_requests").strs())
        assertEquals("最新だよ", vm.syncMessage)

        // 全画面で開くと原寸を取る＋サイズ表示
        val first = vm.store.images.value.first()
        compose.onAllNodes(hasContentDescription(first.filename), useUnmergedTree = true).onFirst().performClick()
        waitFor("原寸", 20_000) { vm.store.find(first.key)?.hasFull == true }
        val got = vm.store.find(first.key)!!
        assertEquals(File(vm.store.imageDir, got.localName).length(), got.fullBytes)
        assertEquals(got.fullBytes, stats().getLong("view_full_bytes"))
        shot("v2_02_fullscreen_fullsize.png")

        // お気に入り
        compose.onNodeWithText("☆").performClick()
        waitFor("お気に入り") { vm.store.find(first.key)?.favorite == true }
        // このプロンプトを記憶欄に保存
        compose.onNodeWithText(" このプロンプトを記憶欄に保存").performClick()
        shot("v2_03_save_prompt_to_slot.png")
        compose.onAllNodesWithText("ここに保存").onFirst().performClick()
        waitFor("記憶欄") { vm.slots[0] != null }
        assertEquals(first.params!!.prompt, vm.slots[0]!!.prompt)
        ui { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("お気に入り 1").performClick()
        shot("v2_04_viewer_favorites.png")
        compose.onNodeWithText("すべて").performClick()

        // 設定 → キャッシュを日付ごとに
        compose.onNodeWithText("設定").performClick()
        compose.onNodeWithText("日付ごとに見る・消す").performScrollTo()
        shot("v2_05_settings.png")
        compose.onNodeWithText("日付ごとに見る・消す").performClick()
        waitFor("使用量") { vm.cacheUsage.isNotEmpty() }
        shot("v2_06_cache_by_date.png")
        val oldDate = vm.cacheUsage.maxBy { it.count }.dateKey
        val before = vm.store.images.value.size
        ui { vm.deleteCacheByDate(oldDate, fullOnly = false, keepFavorites = true) }
        waitFor("削除") { vm.store.images.value.size < before }
        assertEquals(before - 60, vm.store.images.value.size)
        // 原寸だけ消す：お気に入りは残す
        ui { vm.deleteCacheByDate(got.dateKey, fullOnly = true, keepFavorites = true) }
        waitFor("原寸削除") { vm.cacheUsage.none { it.dateKey == oldDate } }
        assertTrue(vm.store.find(first.key)!!.hasFull) // ★は残る
        // 消した日付は同期しても戻らない
        ui { vm.sync() }
        waitFor("再同期2") { !vm.syncing }
        assertEquals(before - 60, vm.store.images.value.size)
    }

    @Test fun t2_generate_preview_on_off_and_queue() {
        online()
        mockPost("/mock/reset_stats")
        ui { vm.updateForm(vm.form.copy(prompt = "a woman in a white dress on the beach at sunset", width = "832", height = "1216")) }
        compose.onNodeWithText("生成する").performScrollTo().performClick()
        waitFor("プレビュー", 30_000) { vm.gen.preview != null }
        shot("v2_10_generate_preview_on.png")
        waitFor("完成", 30_000) { !vm.gen.running && vm.gen.results.isNotEmpty() }
        var s = stats()
        val framesOn = s.getLong("binary_frames_sent")
        assertTrue("プレビューON でバイナリが来る", framesOn > 0)
        assertEquals("default", s.getJSONArray("preview_methods").getString(0))

        // プレビューOFF＋3枚予約
        ui { vm.updateLivePreview(false) }
        compose.onNodeWithText("＋").performScrollTo().performClick()
        compose.onNodeWithText("＋").performClick()
        compose.onNodeWithText("×3").assertExists()
        compose.onNodeWithText("生成する").performScrollTo().performClick()
        waitFor("予約") { vm.gen.running && vm.queue.size >= 1 }
        // 実行中にさらに1件「予約に追加」
        ui { vm.updateForm(vm.form.copy(prompt = "a cat sleeping on a sofa")) }
        compose.onNodeWithText("−").performScrollTo().performClick(); compose.onNodeWithText("−").performClick()
        compose.onNodeWithText("予約に追加").performScrollTo().performClick()
        waitFor("予約2") { vm.queue.size >= 2 }
        shot("v2_11_queue_preview_off.png")
        waitFor("予約ぜんぶ", 90_000) { vm.queue.isEmpty() && !vm.gen.running && vm.sessionResults.size >= 5 }
        s = stats()
        assertEquals("プレビューOFF ではバイナリを送らない", framesOn, s.getLong("binary_frames_sent"))
        assertEquals(listOf("default", "none", "none", "none", "none"), s.getJSONArray("preview_methods").strs())
        val prompts = s.getJSONArray("prompts")
        for (i in 0 until prompts.length()) assertEquals("$today/app", prompts.getJSONObject(i).getJSONArray("save_prefix").getString(0))
        assertTrue(vm.sessionResults.all { Regex("app_\\d{5}_\\.png").matches(it.filename) })
        assertTrue(vm.sessionResults.all { it.hasFull }) // 自分で生成した分は原寸で保存（既定）
        assertEquals(5, vm.sessionResults.mapNotNull { it.params?.seed }.toSet().size) // シードは全部ちがう
        shot("v2_12_generate_done.png")
    }

    @Test fun t3_krea2_import_keeps_workflow_values() {
        online()
        val json = File("src/test/resources/krea2_workflow_api.json").readText()
        ui { vm.importWorkflowText(json, "Krea2_api.json") }
        val f = vm.form
        assertEquals("12", f.steps); assertEquals("1", f.cfg)
        assertEquals("1440", f.width); assertEquals("1920", f.height)
        assertEquals("linear/euler", f.sampler); assertEquals("beta", f.scheduler)
        assertNull(f.ckpt)
        waitFor("サンプラー一覧") { vm.samplers.contains("linear/euler") } // ClownsharKSampler_Beta の選択肢
        compose.onNodeWithText("詳細設定（ステップ・CFG・サンプラー）").performScrollTo().performClick()
        compose.onNodeWithText("ワークフローのまま").performScrollTo()
        shot("v2_20_krea2_import_form.png")
        compose.onNodeWithText("全部ワークフローのまま").performScrollTo()
        shot("v2_21_krea2_import_advanced.png")

        ui { vm.updateForm(vm.form.copy(prompt = "A photorealistic portrait of a clearly adult Japanese woman on a seaside villa deck")) }
        compose.onNodeWithText("生成する").performScrollTo().performClick()
        waitFor("Krea2生成", 40_000) { !vm.gen.running && vm.gen.results.isNotEmpty() }
        val pid = vm.gen.results.first().promptId!!
        val g = mockGet("/history/$pid").getJSONObject(pid).getJSONArray("prompt").getJSONObject(2)
        val orig = JSONObject(json)
        val s1 = g.getJSONObject("91:108").getJSONObject("inputs")
        assertEquals(12, s1.getInt("steps")); assertEquals("1", s1.get("cfg").toString())
        assertEquals("linear/euler", s1.getString("sampler_name")); assertEquals("beta", s1.getString("scheduler"))
        assertEquals(orig.getJSONObject("91:109").getJSONObject("inputs").toString(), g.getJSONObject("91:109").getJSONObject("inputs").toString())
        assertEquals("$today/app", g.getJSONObject("112").getJSONObject("inputs").getString("filename_prefix"))
        assertTrue(g.getJSONObject("91:104").getJSONObject("inputs").getString("text").startsWith("A photorealistic"))
        assertEquals(1440, g.getJSONObject("91:93").getJSONObject("inputs").getInt("width"))
    }

    @Test fun t4_parts_picker() {
        online()
        ui { vm.updateForm(vm.form.copy(prompt = "")) }
        waitFor("部品読み込み") { vm.pc.loaded && vm.parts.isNotEmpty() }
        ui { vm.pc.reset() }
        assertEquals(7, vm.partSelection.size) // 品質の定番6つ＋「1人だけ」が最初からオン
        assertTrue(vm.partSelection.any { it.endsWith("|1人だけ") })
        compose.onNodeWithText(" 部品").performClick()
        tab("person")
        // v3.2: 人物は 髪・顔・体 の枠を選んでから（日本人・成人女性・アイドル風 は「体・雰囲気」）
        compose.onNodeWithTag("pslotBtn:mood").performClick()
        compose.onNodeWithText("日本人").performClick()
        compose.onNodeWithText("成人女性").performClick()
        compose.onNodeWithText("アイドル風").performClick()
        pickBySearch("25歳前後")
        tab("pose")
        val pose = vm.parts.first { it.id == "pose" }.allParts
        compose.onNodeWithText(pose[0].ja).performClick()
        compose.onNodeWithText(pose[1].ja).performClick() // ポーズは1つだけ → 入れ替わる
        assertFalse(pose[0].id in vm.partSelection); assertTrue(pose[1].id in vm.partSelection)
        pickBySearch("縦長4:5")
        assertTrue(vm.partSelection.any { it.contains("25歳前後") })
        assertEquals("4:5", PromptParts.selectedAspect(vm.parts, vm.partSelection)?.aspect)
        compose.onNodeWithText("人物 (${vm.parts.first { it.id == "person" }.allParts.count { it.id in vm.partSelection }})").performClick()
        shot("v3_01_parts_person.png")
        // 検索
        compose.onNodeWithTag("partsSearch").performTextInput("海")
        compose.onNodeWithTag("partsSearch").performImeAction()
        compose.onNodeWithContentDescription("検索を消す").performClick()
        // 部品の修正（v3 は画面の上に重ねるので、長押しの編集ダイアログも開ける）
        val sea = vm.parts.flatMap { it.allParts }.first { it.ja.contains("海") && it.categoryId == "location" }
        ui { vm.editPart(sea, sea.ja + "（夕方）", sea.en + ", at sunset") }
        assertTrue(vm.parts.flatMap { it.allParts }.any { it.edited && it.ja == sea.ja + "（夕方）" })
        compose.onNodeWithText("置き換え").performClick()
        val p = vm.form.prompt
        assertTrue(p, p.startsWith("solo, a single woman alone in the frame, no other people"))
        assertTrue(p, p.contains("a clearly adult woman, Japanese"))
        assertEquals(1, Regex("clearly adult").findAll(p).count()) // 自動では足さない・重複しない
        assertTrue(p, p.contains("naturally shaped hands")) // 既定オンの品質
        assertFalse(p, p.contains("4:5"))
        assertEquals("1488", vm.form.width); assertEquals("1856", vm.form.height)
        ui { vm.addPart("pose", "座る", "芝生で体育座り", "sitting on the lawn with both knees bent and feet flat on the ground") }
        assertTrue(vm.parts.first { it.id == "pose" }.allParts.any { it.custom && it.ja == "芝生で体育座り" })
    }

    @Test fun t5_translation_slots_clear() {
        online()
        ui { repeat(5) { vm.clearSlot(it) } }
        ui { vm.updateForm(vm.form.copy(prompt = "海辺のヴィラで微笑む女性")) }
        compose.onNodeWithText("日→英").performClick()
        waitFor("モデル確認") { vm.askModelDownload == TransDir.JA_EN }
        shot("v2_40_translate_model_dialog.png")
        compose.onNodeWithText("ダウンロード").performClick()
        waitFor("ダウンロード結果", 30_000) { !vm.downloadingModel }
        println("E2E: translate toast = " + ShadowToast.getTextOfLatestToast())
        assertEquals("海辺のヴィラで微笑む女性", vm.form.prompt) // 失敗してもプロンプトはそのまま・落ちない
        compose.onNodeWithText("英→日").performClick()
        compose.waitForIdle()
        if (vm.askModelDownload != null) ui { vm.askModelDownload = null }

        compose.onNodeWithText(" 記憶欄").performClick()
        compose.onAllNodesWithText("ここに保存").onFirst().performClick()
        waitFor("保存") { vm.slots[0]?.prompt == "海辺のヴィラで微笑む女性" }
        shot("v2_41_slots.png")
        compose.onNodeWithText("閉じる").performClick()
        compose.onNodeWithContentDescription("プロンプトを消す").performClick()
        assertEquals("", vm.form.prompt)
        shot("v2_42_prompt_cleared_undo.png")
        compose.onNodeWithText("↩ プロンプトを元に戻す").performClick()
        assertEquals("海辺のヴィラで微笑む女性", vm.form.prompt)
        ui { vm.updateForm(vm.form.copy(prompt = "")) }
        compose.onNodeWithText(" 記憶欄").performClick()
        compose.onAllNodesWithText("呼び出す").onFirst().performClick()
        assertEquals("海辺のヴィラで微笑む女性", vm.form.prompt)
    }

    @Test fun t6_reused_filename_does_not_mix() {
        online()
        ui { vm.updateLivePreview(false) }
        mockPost("/mock/delete_outputs")
        ui { vm.updateForm(vm.form.copy(prompt = "first image red", width = "512", height = "512")) }
        ui { vm.enqueue(1) }
        waitFor("1枚目", 30_000) { !vm.gen.running && vm.gen.results.isNotEmpty() }
        val a = vm.gen.results.first()
        mockPost("/mock/delete_outputs") // PCで出力フォルダを掃除 → 連番が戻る
        ui { vm.updateForm(vm.form.copy(prompt = "second image blue")) }
        ui { vm.enqueue(1) }
        waitFor("2枚目", 30_000) { !vm.gen.running && vm.gen.results.isNotEmpty() && vm.gen.results.first().key != a.key }
        val b = vm.gen.results.first()
        assertEquals("同じファイル名が使い回された", a.filename, b.filename)
        assertEquals(a.subfolder, b.subfolder)
        assertNotEquals(a.key, b.key)
        assertNotEquals(a.localName, b.localName)
        assertNotEquals("中身が別の画像として保存されている", md5(vm.store.fileOf(a)), md5(vm.store.fileOf(b)))
        assertNotNull(vm.store.find(a.key)); assertNotNull(vm.store.find(b.key))
        println("E2E: reused name ${a.filename}: ${a.key} / ${b.key}")
    }

    // ---------------- v3 ----------------

    private val pc get() = vm.pc
    private fun outfit() = vm.parts.first { it.id == "outfit" }
    private fun slotParts(z: Zone, l: Layer?) = outfit().allParts.filter { it.zone == z && it.layer == l }
    /** カテゴリのタブ（選んでいる数が付くことがある） */
    private fun tab(id: String) {
        val c = vm.parts.first { it.id == id }
        val n = c.allParts.count { it.id in vm.partSelection }
        compose.onNodeWithText(c.nameJa + if (n > 0) " ($n)" else "").performScrollTo().performClick()
    }
    private fun top() = compose.onNodeWithTag("partsGrid").performScrollToIndex(0)
    private fun clickPart(ja: String) {
        compose.onNodeWithTag("partsGrid").performScrollToNode(hasText(ja))
        compose.onAllNodesWithText(ja).onFirst().performClick()
    }
    /** 服の枠のボタン（v3.1: 頭/脚/小物/全身 と 上半身・下半身の各レイヤーが3行に並ぶ） */
    private fun slotBtn(z: Zone, l: Layer? = null) {
        top()
        compose.onNodeWithTag("slotBtn:" + OutfitSlot(z, l).key).performClick()
    }

    @Test fun t7_outfit_layers_style_mute_restore() {
        online()
        waitFor("部品読み込み") { pc.loaded }
        ui { pc.switchTemplate(TemplateRepo.BUILTIN); pc.reset(); vm.updateForm(vm.form.copy(prompt = "")) }
        waitFor("同梱") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN }
        compose.onNodeWithText(" 部品").performClick()
        tab("outfit")
        compose.onNodeWithTag("silhouette").assertExists()
        compose.onNodeWithTag("slotBadges").assertExists()
        compose.onNodeWithText("上半身・インナー をえらんでるよ").assertExists()
        // 上半身インナー：同じ枠は1つだけ
        // 同じグループ（画面の最初に出るグループ）から2つ
        val ui1 = slotParts(Zone.UPPER, Layer.INNER).let { l -> l.filter { it.groupName == l[0].groupName } }
        clickPart(ui1[0].ja)
        clickPart(ui1[1].ja)
        assertFalse(ui1[0].id in vm.partSelection); assertTrue(ui1[1].id in vm.partSelection)
        // シルエットの下の方をタップ → 下半身（レイヤーはそのまま）
        top()
        compose.onNodeWithTag("silhouette").performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, height * 0.6f)) }
        compose.onNodeWithText("下半身・インナー をえらんでるよ").assertExists()
        val low = slotParts(Zone.LOWER, Layer.INNER).first()
        clickPart(low.ja)
        // 上半身アウター（レイヤーの箱をタップ）
        slotBtn(Zone.UPPER, Layer.OUTER)
        compose.onNodeWithText("上半身・アウター をえらんでるよ").assertExists()
        val outer = slotParts(Zone.UPPER, Layer.OUTER).first()
        clickPart(outer.ja)
        val feet = slotParts(Zone.FEET, null).first()
        slotBtn(Zone.FEET)
        compose.onNodeWithText("脚 をえらんでるよ").assertExists()
        clickPart(feet.ja)
        assertTrue(vm.partSelection.containsAll(listOf(ui1[1].id, low.id, outer.id, feet.id)))
        slotBtn(Zone.UPPER, Layer.INNER)
        top()
        // v3.1: ボタンは3行（頭/脚/小物/全身 → 上半身の3レイヤー → 下半身の3レイヤー）で、400dp の画面からはみ出さず、背が高くならない
        val sil = compose.onNodeWithTag("silhouette").getBoundsInRoot()
        val keys = listOf(OutfitSlot(Zone.HEAD), OutfitSlot(Zone.FEET), OutfitSlot(Zone.ACCESSORY), OutfitSlot(Zone.FULL)) +
            Layer.entries.map { OutfitSlot(Zone.UPPER, it) } + Layer.entries.map { OutfitSlot(Zone.LOWER, it) }
        val b = keys.map { compose.onNodeWithTag("slotBtn:" + it.key).getBoundsInRoot() }
        b.forEach { assertTrue("はみ出し $it", it.left.value >= 0f && it.right.value <= 400f) }
        val rows = b.map { it.top.value.toInt() / 8 }.distinct().size
        assertEquals("ボタンは3行", 3, rows)
        println("E2E: slot buttons height ${b.maxOf { it.bottom.value } - b.minOf { it.top.value }}dp, from silhouette top ${b.maxOf { it.bottom.value } - sil.top.value}dp, rows tops ${b.map { it.top.value }.distinct()}")
        assertTrue("背が高すぎ ${b.maxOf { it.bottom.value } - b.minOf { it.top.value }}", b.maxOf { it.bottom.value } - b.minOf { it.top.value } <= 140f)
        // 選んでいる部品の名前と ● が出る
        compose.onNodeWithTag("slotBtn:" + OutfitSlot(Zone.UPPER, Layer.INNER).key).assertTextContains(ui1[1].ja, substring = true)
        // v3.2: 色なしは ◯、何も選んでいない枠は印なし
        compose.onNodeWithTag("mk:" + OutfitSlot(Zone.UPPER, Layer.INNER).key + ":hollow", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("mk:" + OutfitSlot(Zone.HEAD).key + ":hollow", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("mk:" + OutfitSlot(Zone.HEAD).key + ":filled", useUnmergedTree = true).assertDoesNotExist()
        shot("v31_01_outfit_compact.png")

        // 色・柄（下から出るシート）
        compose.onNodeWithText("🎨 「${ui1[1].ja}」の色・柄").performClick()
        compose.onAllNodesWithText("ピンク").onLast().performClick()
        compose.onAllNodesWithText("淡い").onLast().performClick()
        compose.onAllNodesWithText("花柄").onLast().performClick()
        compose.onAllNodesWithText("シフォン").onLast().performScrollTo().performClick()
        val st = StyleMod(color = "pink", tone = "pastel", pattern = "floral", material = "chiffon")
        assertEquals(st, pc.styles[ui1[1].id])
        compose.onNodeWithText("「${ui1[1].ja}」の色・柄・素材", useUnmergedTree = true).performScrollTo()
        shot("v31_02_style_sheet.png")
        compose.onNodeWithText("OK").performClick()
        // v3.2: 色を付けた枠は、その色の ●
        top()
        compose.onNodeWithTag("mk:" + OutfitSlot(Zone.UPPER, Layer.INNER).key + ":filled", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("mk:" + OutfitSlot(Zone.UPPER, Layer.INNER).key + ":hollow", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("mk:" + OutfitSlot(Zone.LOWER, Layer.INNER).key + ":hollow", useUnmergedTree = true).assertExists()
        shot("v32_02_outfit_markers.png")
        val styledEn = OutfitMeta.applyStyle(ui1[1].en, st)
        assertTrue(styledEn, styledEn.contains("pastel pink floral chiffon"))

        // 選択中：一時OFF と 部品以外の文
        compose.onAllNodesWithText("選択中", substring = true).onFirst().performScrollTo().performClick()
        // 画面の外にあっても押せるようにアクセシビリティの「クリック」で押す
        compose.onNodeWithTag("mute:${feet.ja}").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertTrue(feet.id in pc.disabled)
        compose.onNodeWithTag("freeText").performTextInput("holding a red umbrella")
        val text = pc.assembled()
        assertFalse(text, text.contains(feet.en))
        assertTrue(text, text.endsWith(", holding a red umbrella"))
        // 服の並び：上半身アウター → インナー → 下半身。最初の服に wearing
        val iOuter = text.indexOf(outer.en.removePrefix("wearing ")); val iInner = text.indexOf(styledEn.removePrefix("wearing ")); val iLow = text.indexOf(low.en.removePrefix("wearing "))
        assertTrue(text, iOuter in 0 until iInner && iInner < iLow)
        assertTrue(text, text.contains(if (outer.en.startsWith("wearing")) outer.en else "wearing " + outer.en))
        shot("v3_04_selected_mute.png")
        // 途中経過は自動保存される
        waitFor("自動保存") { pc.repo.loadSession(TemplateRepo.BUILTIN)?.let { it.disabled == setOf(feet.id) && it.freeText == "holding a red umbrella" && it.styles == pc.styles } == true }

        compose.onNodeWithText("置き換え").performClick()
        assertEquals(text, vm.form.prompt)

        // 生成した画像から部品に戻す（逆引き）
        ui { vm.updateLivePreview(false); vm.enqueue(1) }
        waitFor("生成", 30_000) { !vm.gen.running && vm.gen.results.isNotEmpty() }
        val img = vm.gen.results.first()
        assertEquals(text, img.params!!.prompt)
        ui { pc.clear() }
        assertTrue(vm.partSelection.isEmpty())
        // 全画面ビューアーの「部品に戻して編集」
        compose.onNodeWithText("ビューアー").performClick()
        waitFor("ビューアーに出る", 30_000) { vm.store.find(img.key) != null }
        ui { vm.restorePartsFromImage(vm.store.find(img.key)!!) }
        waitFor("部品画面") { vm.partsOpen }
        val expect = setOf(ui1[1].id, low.id, outer.id) + PromptParts.defaultSelection(vm.parts)
        assertEquals(expect, vm.partSelection) // ミュートしてた足元はプロンプトに無いので戻らない
        assertEquals(mapOf(ui1[1].id to st), pc.styles)
        assertEquals("holding a red umbrella", pc.freeText)
        assertEquals(text, vm.form.prompt)
        compose.onAllNodesWithText("選択中", substring = true).onFirst().performScrollTo().performClick()
        shot("v3_05_restored_from_image.png")
        compose.onNodeWithContentDescription("閉じる").performClick()
    }

    @Test fun t7b_style_sheet_new_colors_and_materials() {
        online()
        waitFor("部品読み込み") { pc.loaded }
        ui { pc.switchTemplate(TemplateRepo.BUILTIN); pc.reset() }
        waitFor("同梱") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN }
        // v3.1: 服装カテゴリに「色」「素材」グループはもう無い（部品ごとのシートで選ぶ）
        assertTrue(outfit().groups.none { it.name == "色" || it.name == "素材" })
        compose.onNodeWithText(" 部品").performClick()
        // 検索欄のヒントは1行ぶんの短い文
        compose.onNodeWithText("部品をさがす").assertExists()
        compose.onNodeWithText("部品をさがす（日本語でも英語でも）").assertDoesNotExist()
        tab("outfit")
        slotBtn(Zone.UPPER, Layer.OUTER)
        val jacket = slotParts(Zone.UPPER, Layer.OUTER).first()
        clickPart(jacket.ja)
        top()
        compose.onNodeWithText("🎨 「${jacket.ja}」の色・柄").performClick()
        // 新しい色・素材が全部出ていて、押すと StyleMod に入る
        listOf("エメラルドグリーン", "セージグリーン", "ミントグリーン", "マスタード", "テラコッタ", "キャメル", "ミルクティーベージュ", "ボルドー", "チャコールグレー", "シャンパンゴールド", "シルバー").forEach {
            compose.onAllNodesWithText(it).onLast().performScrollTo().assertExists()
        }
        listOf("ツイード", "リネン", "スエード", "チュール", "オーガンジー", "モヘア", "フリース", "リブニット", "カシミヤウール").forEach {
            compose.onAllNodesWithText(it).onLast().performScrollTo().assertExists()
        }
        compose.onAllNodesWithText("ウェットルック").assertCountEquals(if (OutfitMeta.MATERIALS.any { it.id == "wet-look" }) 1 else 0)
        compose.onAllNodesWithText("エメラルドグリーン").onLast().performScrollTo().performClick()
        compose.onAllNodesWithText("ツイード").onLast().performScrollTo().performClick()
        assertEquals(StyleMod(color = "emerald", material = "tweed"), pc.styles[jacket.id])
        assertTrue(OutfitMeta.applyStyle(jacket.en, pc.styles[jacket.id]), OutfitMeta.applyStyle(jacket.en, pc.styles[jacket.id]).contains("emerald green tweed"))
        compose.onAllNodesWithText("エメラルドグリーン").onLast().performScrollTo()
        compose.onNodeWithText("「${jacket.ja}」の色・柄・素材", useUnmergedTree = true).performScrollTo()
        shot("v31_03_style_sheet_colors.png")
        compose.onAllNodesWithText("カシミヤウール").onLast().performScrollTo()
        shot("v31_04_style_sheet_materials.png")
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithContentDescription("閉じる").performClick()
    }

    /** v3.1: 昔の保存（消えた「色」「素材」部品の ID が入っている）を開いても落ちない。残りの選択は生きている */
    @Test fun t7c_saved_selection_with_removed_part_ids() {
        online()
        waitFor("部品読み込み") { pc.loaded }
        val keep = slotParts(Zone.UPPER, Layer.INNER).first()
        val stale = "outfit|色|くすみピンク"; val stale2 = "outfit|素材|しっかりしたデニム生地"
        assertNull(pc.byId(stale)); assertNull(pc.byId(stale2))
        val tiny = """{"categories":[{"id":"outfit","name_ja":"服装","multi":true,"groups":[{"name_ja":"私服","items":[{"ja":"白ブラウス","en":"a white blouse"}]}]}]}"""
        ui { pc.importTemplateText(tiny, "tmp_v31.json") }
        waitFor("別テンプレート") { pc.templateId != TemplateRepo.BUILTIN }
        val tmpId = pc.templateId
        // v3 のときの保存を、同梱テンプレートの途中経過として書き込む
        pc.repo.saveSession(TemplateRepo.BUILTIN, com.tsukimochi.comfyviewer.data.PartsSession(
            setOf(stale, stale2, keep.id), setOf(stale), mapOf(stale to StyleMod(color = "pink"), keep.id to StyleMod(color = "emerald", material = "tweed")), "soft smile"))
        ui { pc.switchTemplate(TemplateRepo.BUILTIN) }
        waitFor("同梱に戻る") { pc.templateId == TemplateRepo.BUILTIN && keep.id in pc.selected }
        assertEquals(setOf(keep.id), pc.selected)
        assertTrue(pc.disabled.isEmpty())
        assertEquals(mapOf(keep.id to StyleMod(color = "emerald", material = "tweed")), pc.styles)
        assertEquals("soft smile", pc.freeText)
        assertTrue(pc.assembled().contains("emerald green tweed"))
        ui { pc.deleteTemplate(tmpId); pc.reset() }
    }

    @Test fun t8_templates_and_thumbnail_import() {
        online()
        waitFor("部品読み込み") { pc.loaded }
        ui { pc.switchTemplate(TemplateRepo.BUILTIN) }
        waitFor("同梱") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN }
        val builtinSel = vm.partSelection
        // Windows 版の「部品JSONを書き出す」の形（BOM 付き）
        val win = "\uFEFF" + """{"categories":[
          {"id":"person","name_ja":"人物","name_en":"Person","multi":true,"groups":[{"name_ja":"基本","items":[
            {"ja":"1人だけ","en":"solo, a single woman alone in the frame, no other people","default":true},
            {"ja":"ショートボブ","en":"a short bob haircut","source":["user"]}]}]},
          {"id":"outfit","name_ja":"服装","name_en":"Outfit","multi":true,"groups":[
            {"name_ja":"私服","items":[{"ja":"白ブラウス","en":"a white blouse"},{"ja":"デニムスカート","en":"a denim midi skirt"}]},
            {"name_ja":"上半身・アウター","items":[{"ja":"自作ジャケット","en":"a cropped tweed jacket"}]}]}]}"""
        lateinit var t: com.tsukimochi.comfyviewer.data.PartTemplate
        ui { t = pc.importTemplateText(win, "冬コーデ.json")!! }
        waitFor("切り替え") { pc.loaded && pc.templateId == t.id }
        assertEquals("冬コーデ", pc.templateName)
        assertTrue(vm.parts.first { it.id == "outfit" }.allParts.any { it.ja == "自作ジャケット" && it.zone == Zone.UPPER && it.layer == Layer.OUTER })
        assertTrue(vm.partSelection.any { it.endsWith("|1人だけ") })
        val blouse = vm.parts.flatMap { it.allParts }.first { it.ja == "白ブラウス" }
        ui { pc.toggle(blouse) }
        compose.onNodeWithText(" 部品").performClick()
        compose.onNodeWithText("📚 冬コーデ").performClick()
        compose.onNodeWithText("部品のテンプレート").assertExists()
        shot("v3_06_templates.png")
        // 同梱に戻す → 選択はテンプレートごと
        compose.onNodeWithText("汎用（同梱）").performClick()
        waitFor("同梱に戻る") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN }
        assertEquals(builtinSel, vm.partSelection)
        compose.onNodeWithText("冬コーデ").performClick()
        waitFor("冬に戻る") { pc.loaded && pc.templateId == t.id }
        assertTrue(blouse.id in vm.partSelection)
        // 消す
        compose.onNodeWithContentDescription("「冬コーデ」を消す").performClick()
        compose.onNodeWithText("消す").performClick()
        waitFor("消えた") { pc.loaded && pc.templates.size == 1 && pc.templateId == TemplateRepo.BUILTIN }
        compose.onNodeWithText("閉じる").performClick()
        compose.onNodeWithContentDescription("閉じる").performClick()

        // PC のサムネ（%APPDATA%\Prompt Studio\thumbs を zip にしたもの）を取り込む
        val names = slotParts(Zone.UPPER, Layer.INNER).take(4).map { it.ja } + slotParts(Zone.UPPER, Layer.OUTER).take(2).map { it.ja }
        val person = vm.parts.first { it.id == "person" }.allParts.take(6).map { it.ja }
        val zip = File(compose.activity.cacheDir, "thumbs_from_pc.zip")
        java.util.zip.ZipOutputStream(zip.outputStream(), java.nio.charset.Charset.forName("MS932")).use { z ->
            names.forEachIndexed { i, n -> z.putNextEntry(java.util.zip.ZipEntry("thumbs/mannequin/${PartThumbs.sanitize(n)}.jpg")); z.write(jpg(i)); z.closeEntry() }
            person.forEachIndexed { i, n -> z.putNextEntry(java.util.zip.ZipEntry("thumbs/${PartThumbs.sanitize(n)}.jpg")); z.write(jpg(i + 7)); z.closeEntry() }
            z.putNextEntry(java.util.zip.ZipEntry("thumbs/item/${PartThumbs.sanitize(names[0])}.jpg")); z.write(jpg(3)); z.closeEntry()
        }
        ui { pc.clearThumbs() }
        ui { pc.importThumbsZip(android.net.Uri.fromFile(zip)) }
        waitFor("サムネ取り込み") { pc.thumbs.total() == names.size + person.size + 1 }
        assertEquals(names.size, pc.thumbs.count(ThumbStyle.MANNEQUIN))
        val thumbDir = pc.thumbs.dir
        assertTrue(File(thumbDir, ".nomedia").exists() && File(thumbDir, "mannequin/.nomedia").exists())
        assertTrue(thumbDir.path, thumbDir.path.endsWith("/no_backup/part_thumbs")) // アプリの中だけ（noBackupFilesDir）
        // 画像で選ぶ
        ui { pc.updateThumbStyle(ThumbStyle.MANNEQUIN); pc.updateView(PartView.IMAGE_M) }
        compose.onNodeWithText(" 部品").performClick()
        tab("outfit")
        clickPart(names[0])
        shot("v3_07_image_mode_medium.png")
        tab("person")
        ui { pc.updateView(PartView.IMAGE_L); pc.updateThumbStyle(ThumbStyle.ITEM) } // 単体が無い部品は 人物 → マネキン へフォールバック
        assertNotNull(pc.thumbOf(vm.parts.first { it.id == "person" }.allParts[0]))
        shot("v3_08_image_mode_large.png")
        ui { pc.updateView(PartView.CHIP); pc.updateThumbStyle(ThumbStyle.MANNEQUIN) }
        compose.onNodeWithContentDescription("閉じる").performClick()
        // 設定のサムネ欄
        compose.onNodeWithText("設定").performClick()
        compose.onNodeWithText("📁 フォルダから").performScrollTo()
        shot("v3_09_settings_thumbs.png")
    }

    @Test fun t9_thumbnail_generator_against_mock() {
        online()
        waitFor("部品読み込み") { pc.loaded }
        ui { pc.switchTemplate(TemplateRepo.BUILTIN); pc.clearThumbs(); pc.updateThumbStyle(ThumbStyle.MANNEQUIN); vm.updateLivePreview(false) }
        waitFor("同梱") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN }
        ui { vm.sync() }
        waitFor("最初の同期", 90_000) { !vm.syncing }
        mockPost("/mock/reset_stats")
        val before = vm.store.images.value.size
        compose.onNodeWithText(" 部品").performClick()
        tab("outfit") // 上半身・インナー
        compose.onNodeWithText("🖼 サムネ").performClick()
        val targets = slotParts(Zone.UPPER, Layer.INNER).take(3)
        compose.onNodeWithText("▶ 3件つくる").assertExists()
        shot("v3_10_thumbgen_panel.png")
        compose.onNodeWithText("▶ 3件つくる").performClick()
        waitFor("サムネ生成", 60_000) { println("E2E gen: ${pc.gen}"); !pc.gen.running && pc.gen.done == 3 }
        assertEquals(3, pc.thumbs.count(ThumbStyle.MANNEQUIN))
        targets.forEach { assertTrue(it.ja, pc.thumbs.has(ThumbStyle.MANNEQUIN, it.ja)) }
        var s = stats()
        assertEquals("保存しないプレビューで作る", 3, s.getInt("temp_images"))
        assertEquals(0, s.getInt("output_images"))
        val prompts = s.getJSONArray("prompts")
        assertEquals(3, prompts.length())
        for (i in 0 until 3) {
            val pr = prompts.getJSONObject(i)
            assertEquals(0, pr.getJSONArray("save_prefix").length())
            assertTrue(pr.getJSONArray("preview_nodes").length() > 0)
            val pos = pr.getString("positive")
            assertTrue(pos, pos.startsWith("upper body torso mannequin wearing " + targets[i].en.trim().trimEnd('.')))
            assertTrue(pos, pos.contains("cropped at the waist"))
            assertFalse(pos, Regex("\\b(pants|jeans|trousers|skirt)\\b").containsMatchIn(pos))
        }
        // 小さい jpg で保存
        val f = pc.thumbs.file(ThumbStyle.MANNEQUIN, targets[0].ja)
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        assertTrue("${o.outWidth}x${o.outHeight}", maxOf(o.outWidth, o.outHeight) <= PartThumbs.MAX && f.length() < 60_000)
        compose.onNodeWithTag("genResults", useUnmergedTree = true).performScrollTo()
        shot("v3_11_thumbgen_done.png")
        // 未作成だけ → 次の3件
        assertEquals(slotParts(Zone.UPPER, Layer.INNER).drop(3).take(3), pc.genTargets(ThumbGenConfig("outfit", slot = OutfitSlot(Zone.UPPER, Layer.INNER))))
        compose.onNodeWithText("閉じる").performClick()
        // 作ったサムネで選ぶ（画像・大）
        ui { pc.updateView(PartView.IMAGE_M) }
        compose.onNodeWithTag("partsGrid").performScrollToIndex(2)
        shot("v3_12_generated_thumbs.png")
        ui { pc.updateView(PartView.CHIP) }

        // 単体（物撮り）：ネガティブに人を入れない語
        mockPost("/mock/reset_stats")
        val skirt = slotParts(Zone.LOWER, Layer.INNER).first()
        ui { pc.startThumbGen(ThumbGenConfig("outfit", slot = OutfitSlot(Zone.LOWER, Layer.INNER), style = ThumbStyle.ITEM, count = 1)) }
        waitFor("単体", 30_000) { !pc.gen.running && pc.gen.done == 1 }
        s = stats()
        val pr = s.getJSONArray("prompts").getJSONObject(0)
        assertTrue(pr.getString("positive"), pr.getString("positive").startsWith("flat lay photograph of " + skirt.en.trim().trimEnd('.') + " laid flat on a clean surface, empty garment only"))
        assertTrue(pr.getString("negative"), pr.getString("negative").contains("person, human, model, body, face, hands, mannequin"))
        assertTrue(pc.thumbs.has(ThumbStyle.ITEM, skirt.ja))
        // ポーズ（3Dマネキン）・場所（人なし）
        mockPost("/mock/reset_stats")
        val pose = vm.parts.first { it.id == "pose" }.allParts[0]
        val loc = vm.parts.first { it.id == "location" }.allParts[0]
        ui { pc.startThumbGen(ThumbGenConfig("pose", style = ThumbStyle.PERSON, single = pose)) }
        waitFor("ポーズ", 30_000) { !pc.gen.running && pc.gen.done == 1 }
        ui { pc.startThumbGen(ThumbGenConfig("location", style = ThumbStyle.PERSON, single = loc)) }
        waitFor("場所", 30_000) { !pc.gen.running && pc.gen.done == 1 && stats().getJSONArray("prompts").length() == 2 }
        val ps = stats().getJSONArray("prompts")
        assertTrue(ps.getJSONObject(0).getString("positive").contains("3D artist mannequin figure, " + pose.en.trim().trimEnd('.')))
        assertTrue(ps.getJSONObject(1).getString("positive").contains("no people"))
        assertTrue(ps.getJSONObject(1).getString("negative").contains("person, people"))
        // サムネ作りはビューアーの画像を増やさない
        ui { vm.sync() }
        waitFor("同期") { !vm.syncing }
        assertEquals(before, vm.store.images.value.size)
        // 部品の編集から1枚だけ消す
        ui { pc.deleteThumb(skirt, ThumbStyle.ITEM) }
        assertFalse(pc.thumbs.has(ThumbStyle.ITEM, skirt.ja))
    }

    // ---------------- v3.2 ----------------

    private fun pslot(id: String) { top(); compose.onNodeWithTag("pslotBtn:$id").performClick() }
    private fun mk(key: String, kind: String) = compose.onNodeWithTag("mk:$key:$kind", useUnmergedTree = true)

    /** v3.2: 人物タブ（髪・顔・体の枠）・枠の印・タブの上の「えらんでる」・ジャンプして光らせる・旧 ID の引っ越し */
    @Test fun t9b_v32_person_slots_markers_jump() {
        online()
        waitFor("部品読み込み") { pc.loaded }
        ui { pc.switchTemplate(TemplateRepo.BUILTIN); pc.updateView(PartView.CHIP) }
        waitFor("同梱") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN }
        assertNull(vm.parts.firstOrNull { it.id == "expression" })
        val person = vm.parts.first { it.id == "person" }
        fun pp(ja: String) = person.allParts.first { it.ja == ja }
        val smile = pp("はにかむ顔"); val pony = pp("ポニーテール")

        // --- v3.1 の保存（表情・視線の ID・自作部品）を開くと、人物に引っ越して残る ---
        val tiny = """{"categories":[{"id":"outfit","name_ja":"服装","multi":true,"groups":[{"name_ja":"私服","items":[{"ja":"白ブラウス","en":"a white blouse"}]}]}]}"""
        ui { pc.importTemplateText(tiny, "tmp_v32.json") }
        waitFor("別テンプレート") { pc.templateId != TemplateRepo.BUILTIN && pc.loaded }
        val tmpId = pc.templateId
        pc.repo.saveSession(TemplateRepo.BUILTIN, com.tsukimochi.comfyviewer.data.PartsSession(
            setOf("expression|表情|はにかむ顔", pony.id), setOf("expression|表情|はにかむ顔"), mapOf(pony.id to StyleMod(color = "pink")), ""))
        pc.repo.saveEdits(TemplateRepo.BUILTIN, com.tsukimochi.comfyviewer.core.PartEdits(added = listOf(
            com.tsukimochi.comfyviewer.core.Part("u|expression|視線|1", "expression", "視線", "窓辺を見る", "looking toward the windowsill", custom = true))))
        ui { pc.switchTemplate(TemplateRepo.BUILTIN) }
        waitFor("同梱に戻る") { pc.templateId == TemplateRepo.BUILTIN && smile.id in pc.selected }
        assertEquals(setOf(smile.id, pony.id), pc.selected)
        assertEquals(setOf(smile.id), pc.disabled)
        assertEquals(StyleMod(color = "pink"), pc.styles[pony.id])
        val mine = pc.parts.first { it.id == "person" }.allParts.first { it.ja == "窓辺を見る" }
        assertEquals(PersonSlot.GAZE, mine.personSlot); assertEquals("u|person|視線|1", mine.id)
        assertTrue(pc.assembled(), pc.assembled().contains("a pink high ponytail"))
        ui { pc.deleteTemplate(tmpId); pc.resetEdits(); pc.reset() }
        waitFor("最初に戻す") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN && pc.parts.flatMap { it.allParts }.none { it.custom } }

        PickerTuning.FLASH_MS = 600_000 // スクショ用に光ったままにする
        try {
            compose.onNodeWithText(" 部品").performClick()
            tab("person")
            compose.onNodeWithTag("personPanel").assertExists()
            compose.onNodeWithText("髪・髪型 をえらんでるよ（いくつでも）").assertExists()
            // 12の枠ボタンが 髪/顔/体 の3行で、400dp からはみ出さない
            val b = PersonSlot.entries.map { compose.onNodeWithTag("pslotBtn:" + it.id).getBoundsInRoot() }
            b.forEach { assertTrue("はみ出し $it", it.left.value >= 0f && it.right.value <= 400f) }
            assertEquals("ボタンは3行", 3, b.map { it.top.value.toInt() / 8 }.distinct().size)
            // 印：最初からオンの「1人だけ」がある雰囲気は ◯、髪型は印なし
            mk("mood", "hollow").assertExists()
            mk("hairstyle", "hollow").assertDoesNotExist(); mk("hairstyle", "filled").assertDoesNotExist()
            // 髪型（いくつでも）→ ◯
            clickPart(pony.ja)
            assertTrue(pony.id in pc.selected)
            top(); mk("hairstyle", "hollow").assertExists()
            // 髪色の枠から、選んでいる髪型に色を付ける（色シートは色とトーンだけ）→ その色の ●
            // v3.3: 髪色の枠には 🎨 が無い → 髪型の枠から色を付ける
            pslot("haircolor")
            compose.onNodeWithText("体・雰囲気 をえらんでるよ（いくつでも）").assertDoesNotExist()
            compose.onNodeWithTag("personColor").assertDoesNotExist()
            pslot("hairstyle")
            compose.onNodeWithTag("personColor").performClick()
            compose.onNodeWithText("「${pony.ja}」の色").assertExists()
            compose.onAllNodesWithText("素材").assertCountEquals(0)
            compose.onAllNodesWithText("ピンク").onLast().performClick()
            compose.onAllNodesWithText("淡い").onLast().performClick()
            assertEquals(StyleMod(color = "pink", tone = "pastel"), pc.styles[pony.id])
            compose.onNodeWithText("OK").performClick()
            top(); mk("hairstyle", "filled").assertExists(); mk("hairstyle", "hollow").assertDoesNotExist()
            mk("haircolor", "hollow").assertDoesNotExist()
            // 表情は1つだけ（選び直すと入れ替わる）
            val ex = person.allParts.filter { it.personSlot == PersonSlot.EXPRESSION }
            pslot("expression")
            clickPart(ex[0].ja); clickPart(ex[1].ja)
            assertFalse(ex[0].id in pc.selected); assertTrue(ex[1].id in pc.selected)
            // 目：🎨で瞳の色
            pslot("eyes")
            val eye = pp("たれ目")
            clickPart(eye.ja)
            top()
            compose.onNodeWithTag("personColor").performClick()
            compose.onAllNodesWithText("エメラルドグリーン").onLast().performScrollTo().performClick()
            compose.onNodeWithText("OK").performClick()
            assertTrue(pc.assembled(), pc.assembled().contains("emerald green " + eye.en))
            // 選んでいる部品には ✓、タブの上に「えらんでる」
            compose.onNodeWithText("✓ " + eye.ja, substring = true).assertExists()
            top()
            listOf(pony.ja, ex[1].ja, eye.ja, "1人だけ").forEach { compose.onNodeWithTag("curSel:$it").assertExists() }
            mk("eyes", "filled").assertExists(); mk("expression", "hollow").assertExists(); mk("gaze", "hollow").assertDoesNotExist()
            shot("v32_01_person_tab.png")

            // ポーズ：タブの上に選んでいる部品。いちばん下の部品を選んで、上のストリップから飛ぶ
            tab("pose")
            val lastPose = vm.parts.first { it.id == "pose" }.allParts.last { it.poseSlot == com.tsukimochi.comfyviewer.core.PoseSlot.WHOLE }
            clickPart(lastPose.ja)
            top()
            compose.onNodeWithTag("curSel:" + lastPose.ja).assertExists()
            compose.onNodeWithText("✓ えらんでる 1個", substring = true).assertExists()
            shot("v32_04_pose_current_selection.png")
            compose.onNodeWithTag("curSel:" + lastPose.ja).performClick()
            waitFor("ジャンプして光る") { runCatching { compose.onNodeWithTag("flash:" + lastPose.ja).assertExists() }.isSuccess }
            compose.onNodeWithTag("flash:" + lastPose.ja).assertIsDisplayed()
            compose.onNodeWithTag("curSel").assertIsNotDisplayed() // 縦にスクロールしている

            // 選択中タブから、別の枠（髪型）の部品へ：タブ・枠を切り替えて、スクロールして光る
            compose.onAllNodesWithText("選択中", substring = true).onFirst().performScrollTo().performClick()
            compose.onAllNodesWithText(pony.ja + "（淡いピンク）").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            waitFor("髪型へジャンプ") { runCatching { compose.onNodeWithTag("flash:" + pony.ja).assertIsDisplayed() }.isSuccess }
            top()
            compose.onNodeWithText("髪・髪型 をえらんでるよ（いくつでも）").assertExists()
            // 表情の深い部品へジャンプ（縦スクロール）
            val deepEx = ex.last()
            ui { pc.toggle(deepEx) }
            compose.onAllNodesWithText("選択中", substring = true).onFirst().performScrollTo().performClick()
            compose.onAllNodesWithText(deepEx.ja).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            waitFor("表情へジャンプ") { runCatching { compose.onNodeWithTag("flash:" + deepEx.ja).assertIsDisplayed() }.isSuccess }
            shot("v32_03_jump_highlight.png")
            compose.onNodeWithContentDescription("閉じる").performClick()
        } finally {
            PickerTuning.FLASH_MS = 1600
            ui { pc.reset() }
        }
    }

    // ---------------- v3.3 ----------------

    private fun poseBtn(id: String) { top(); compose.onNodeWithTag("poseSlotBtn:$id").performClick() }

    @Test fun t9c_v33_pose_modes_skin_palette_longpress() {
        online()
        waitFor("部品読み込み") { pc.loaded }
        ui { pc.switchTemplate(TemplateRepo.BUILTIN); pc.updateView(PartView.CHIP); pc.reset(); pc.updatePoseMode(com.tsukimochi.comfyviewer.core.PoseMode.SIMPLE) }
        waitFor("同梱") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN }
        val pose = vm.parts.first { it.id == "pose" }.allParts
        val person = vm.parts.first { it.id == "person" }.allParts
        val groupNames = vm.parts.first { it.id == "pose" }.groups.map { it.name }.toSet()
        val whole = pose.filter { it.poseSlot == com.tsukimochi.comfyviewer.core.PoseSlot.WHOLE && it.ja !in groupNames }[2]
        try {
            compose.onNodeWithText(" 部品").performClick()
            tab("pose")
            // --- かんたん：全身ポーズ＋動作（重ねられる） ---
            compose.onNodeWithTag("posePanel").assertExists()
            compose.onNodeWithTag("poseSlotBtn:whole").assertExists(); compose.onNodeWithTag("poseSlotBtn:action").assertExists()
            compose.onNodeWithTag("poseSlotBtn:head").assertDoesNotExist()
            clickPart(whole.ja)
            poseBtn("action")
            compose.onNodeWithText("動作 をえらんでるよ（いくつでも）").assertExists()
            clickPart("絵を描く"); clickPart("コーヒーを飲む")
            var a = pc.assembled()
            assertTrue(a, a.contains(whole.en.trim().trimEnd('.')) && a.contains("drawing in a sketchbook") && a.contains("drinking coffee"))
            top()
            compose.onNodeWithText("全身ポーズに動作を重ねてるよ").assertExists()
            mk("pose-whole", "hollow").assertDoesNotExist(); mk("pose-whole", "filled").assertDoesNotExist() // ポーズは印なし
            shot("v33_01_pose_simple.png")

            // --- くわしく：姿勢・頭・腕・脚。入れると全身ポーズはプロンプトから外れる（止めない） ---
            compose.onNodeWithTag("poseMode:detail").performClick()
            assertEquals(com.tsukimochi.comfyviewer.core.PoseMode.DETAIL, pc.poseMode)
            val slots8 = listOf("posture", "action", "head", "legs", "rarm", "rhand", "larm", "lhand")
            slots8.forEach { compose.onNodeWithTag("poseSlotBtn:$it").assertExists() }
            compose.onNodeWithTag("poseSlotBtn:whole").assertDoesNotExist()
            // 6つの枠ボタンは2行で、400dp からはみ出さない
            val b = slots8.map { compose.onNodeWithTag("poseSlotBtn:$it").getBoundsInRoot() }
            b.forEach { assertTrue("はみ出し $it", it.left.value >= 0f && it.right.value <= 400f) }
            assertEquals(2, b.map { it.top.value.toInt() / 8 }.distinct().size)
            poseBtn("rhand"); clickPart("右手でピース")
            poseBtn("larm"); clickPart("左手を腰に当てる")
            poseBtn("rhand"); clickPart("右手を振る") // 右手は1つだけ
            assertFalse(pose.first { it.ja == "右手でピース" }.id in pc.selected)
            poseBtn("head"); clickPart("首をかしげる")
            a = pc.assembled()
            assertFalse(a, a.contains(whole.en.trim().trimEnd('.')))
            assertTrue(a, a.contains("waving with her right hand") && a.contains("left hand on her hip") && a.contains("head tilted") && a.contains("drawing in a sketchbook"))
            assertTrue(whole.id in pc.selected) // 選んだまま（消さない）
            top()
            compose.onNodeWithTag("poseOverride").assertExists()
            compose.onNodeWithText("（くわしく優先）").assertExists()
            shot("v33_02_pose_detail.png")
            // 上の「えらんでる」から全身ポーズに飛ぶと、かんたんに切り替わる
            compose.onNodeWithTag("curSel:" + whole.ja).performClick()
            waitFor("かんたんへ") { pc.poseMode == com.tsukimochi.comfyviewer.core.PoseMode.SIMPLE }
            waitFor("ジャンプして光る") { runCatching { compose.onNodeWithTag("flash:" + whole.ja).assertExists() }.isSuccess }
            top()
            compose.onNodeWithText("全身ポーズ をえらんでるよ（1つだけ）").assertExists()

            // --- 肌：専用のパレット（人の肌色・人じゃない色） ---
            tab("person")
            pslot("skin")
            clickPart("肌の色だけ（🎨で選ぶ）")
            top(); mk("skin", "hollow").assertExists()
            compose.onNodeWithTag("personColor").performClick()
            compose.onNodeWithText("「肌の色だけ（🎨で選ぶ）」の肌の色").assertExists()
            compose.onNodeWithText("人の肌色").assertExists()
            compose.onNodeWithText("人じゃない色（ファンタジー）").assertExists()
            compose.onAllNodesWithText("トーン").assertCountEquals(0)
            compose.onNodeWithTag("swatch:skin-blue").performScrollTo().performClick()
            assertEquals("skin-blue", pc.styles[person.first { it.ja == "肌の色だけ（🎨で選ぶ）" }.id]?.color)
            shot("v33_03_skin_palette.png")
            compose.onNodeWithText("OK").performClick()
            assertTrue(pc.assembled(), pc.assembled().contains("blue skin"))
            top(); mk("skin", "filled").assertExists()
            // 髪色：v3.4 は選ぶと ◯（選んでる印）が出る。🎨 は無い（色は付けられない）
            pslot("haircolor")
            val hc = person.first { it.personSlot == PersonSlot.HAIR_COLOR }
            clickPart(hc.ja)
            top(); mk("haircolor", "hollow").assertExists(); mk("haircolor", "filled").assertDoesNotExist()
            compose.onNodeWithTag("personColor").assertDoesNotExist()
            compose.onNodeWithContentDescription("閉じる").performClick()
        } finally {
            ui { pc.reset(); pc.updatePoseMode(com.tsukimochi.comfyviewer.core.PoseMode.SIMPLE) }
        }

        // --- ビューアー：長押しで コピー / ダウンロード ---
        val media = org.robolectric.Robolectric.buildContentProvider(com.tsukimochi.comfyviewer.V33ExportTest.FakeMedia::class.java).create("media").get()
        compose.onNodeWithText("ビューアー").performClick()
        waitFor("同期", 90_000) { !vm.syncing && vm.store.images.value.isNotEmpty() }
        val first = vm.store.images.value.first()
        compose.onAllNodes(hasContentDescription(first.filename), useUnmergedTree = true).onFirst().performClick()
        waitFor("原寸", 20_000) { vm.store.find(first.key)?.hasFull == true }
        compose.onNodeWithTag("zoomable:" + first.key).performTouchInput { longClick() }
        compose.onNodeWithTag("imageMenu").assertExists()
        compose.onNodeWithTag("menu:copy").assertExists(); compose.onNodeWithTag("menu:download").assertExists()
        shot("v33_04_longpress_menu.png")
        com.tsukimochi.comfyviewer.V33ExportTest.resetFileProviderCache() // Robolectric はテストごとにデータの場所が変わるので
        compose.onNodeWithTag("menu:copy").performClick()
        com.tsukimochi.comfyviewer.data.ImageExport.lastClipboard = null
        // Robolectric は全テストを通すとクリップボードの実体がテストごとに分かれるので、アプリが使ったものを見る
        waitFor("クリップボード", 10_000) { com.tsukimochi.comfyviewer.data.ImageExport.lastClipboard?.primaryClip?.getItemAt(0)?.uri != null }
        val uri = com.tsukimochi.comfyviewer.data.ImageExport.lastClipboard!!.primaryClip!!.getItemAt(0).uri
        assertEquals(compose.activity.packageName + ".fileprovider", uri.authority)
        waitFor("コピーのトースト") { ShadowToast.getTextOfLatestToast() == "画像をコピーしたよ" }
        compose.onNodeWithTag("zoomable:" + first.key).performTouchInput { longClick() }
        compose.onNodeWithTag("menu:download").performClick()
        waitFor("保存のトースト") { ShadowToast.getTextOfLatestToast()?.contains("に保存したよ") == true }
        println("E2E: download toast = " + ShadowToast.getTextOfLatestToast())
        assertEquals(1, media.inserts.size)
        assertEquals(android.provider.MediaStore.Downloads.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY), media.inserts[0].first)
        assertEquals("Download/ComfyViewer/", media.inserts[0].second.getAsString(android.provider.MediaStore.MediaColumns.RELATIVE_PATH))
        @Suppress("DEPRECATION")
        assertTrue(File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "ComfyViewer/.nomedia").exists())
        assertArrayEquals(vm.store.fileOf(vm.store.find(first.key)!!).readBytes(), media.rows.values.single().file.readBytes())
        ui { compose.activity.onBackPressedDispatcher.onBackPressed() }
    }

    @Test fun t9d_v34_merged_actions_arm_hand_haircolor_migration() {
        online()
        waitFor("部品読み込み") { pc.loaded }
        ui { pc.switchTemplate(TemplateRepo.BUILTIN); pc.updateView(PartView.CHIP); pc.reset(); pc.updatePoseMode(com.tsukimochi.comfyviewer.core.PoseMode.SIMPLE) }
        waitFor("同梱") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN }
        assertNull(vm.parts.firstOrNull { it.id == "gesture" })
        val pose = vm.parts.first { it.id == "pose" }.allParts
        val person = vm.parts.first { it.id == "person" }.allParts

        // --- v3.3 の保存（仕草・動作 / 右腕・右手 の ID・自作部品）を開くと、ポーズの動作・腕・手に引っ越して残る ---
        val tiny = """{"categories":[{"id":"outfit","name_ja":"服装","multi":true,"groups":[{"name_ja":"私服","items":[{"ja":"白ブラウス","en":"a white blouse"}]}]}]}"""
        ui { pc.importTemplateText(tiny, "tmp_v34.json") }
        waitFor("別テンプレート") { pc.templateId != TemplateRepo.BUILTIN && pc.loaded }
        val tmpId = pc.templateId
        val old = setOf("gesture|その他の動作|ピアノを弾く", "gesture|持つ・触れる|買い物袋を提げる", "pose|右腕・右手|右手でピース", "pose|左腕・左手|左手を上げる")
        pc.repo.saveSession(TemplateRepo.BUILTIN, com.tsukimochi.comfyviewer.data.PartsSession(old, setOf("gesture|その他の動作|ピアノを弾く"), emptyMap(), ""))
        pc.repo.saveEdits(TemplateRepo.BUILTIN, com.tsukimochi.comfyviewer.core.PartEdits(added = listOf(
            com.tsukimochi.comfyviewer.core.Part("u|gesture|手の位置・仕草|1", "gesture", "手の位置・仕草", "窓を指さす", "pointing at the window", custom = true))))
        ui { pc.switchTemplate(TemplateRepo.BUILTIN) }
        waitFor("同梱に戻る") { pc.templateId == TemplateRepo.BUILTIN && pc.selected.any { it.startsWith("pose|") } }
        assertEquals(setOf("pose|その他の動作|ピアノを弾く", "pose|動作|買い物袋を持つ", "pose|右手|右手でピース", "pose|左腕|左手を上げる"), pc.selected)
        assertEquals(setOf("pose|その他の動作|ピアノを弾く"), pc.disabled)
        val mine = pc.parts.first { it.id == "pose" }.allParts.first { it.ja == "窓を指さす" }
        assertEquals("u|pose|手の位置・仕草|1", mine.id); assertEquals(com.tsukimochi.comfyviewer.core.PoseSlot.ACTION, mine.poseSlot)
        val asm = pc.assembled()
        assertTrue(asm, asm.contains("carrying shopping bags") && asm.contains("making a peace sign with her right hand") && asm.contains("raising her left hand"))
        assertFalse(asm, asm.contains("playing the piano")) // 一時OFFのまま
        ui { pc.deleteTemplate(tmpId); pc.resetEdits(); pc.reset() }
        waitFor("最初に戻す") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN && pc.parts.flatMap { it.allParts }.none { it.custom } }

        try {
            compose.onNodeWithText(" 部品").performClick()
            // 「仕草・動作」のタブは無い
            compose.onAllNodesWithText("仕草・動作", substring = true).assertCountEquals(0)
            tab("pose")
            // 動作の枠に、前の仕草・動作のグループが並ぶ
            poseBtn("action")
            compose.onNodeWithText("動作 をえらんでるよ（いくつでも）").assertExists()
            compose.onNodeWithTag("partsGrid").performScrollToNode(hasText("手の位置・仕草"))
            compose.onNodeWithText("手の位置・仕草").assertExists()
            clickPart("頬に手を添える"); clickPart("ピアノを弾く")
            assertTrue(pc.assembled(), pc.assembled().contains("resting one hand softly against her cheek") && pc.assembled().contains("playing the piano"))
            top(); shot("v34_01_action_merged.png")

            // くわしく：腕と手が別の枠（右腕・右手・左腕・左手）
            compose.onNodeWithTag("poseMode:detail").performClick()
            val slots8 = listOf("posture", "action", "head", "legs", "rarm", "rhand", "larm", "lhand")
            slots8.forEach { compose.onNodeWithTag("poseSlotBtn:$it").assertExists() }
            val b = slots8.map { compose.onNodeWithTag("poseSlotBtn:$it").getBoundsInRoot() }
            b.forEach { assertTrue("はみ出し $it", it.left.value >= 0f && it.right.value <= 400f) }
            assertEquals(2, b.map { it.top.value.toInt() / 8 }.distinct().size)
            poseBtn("rarm"); compose.onNodeWithText("右腕 をえらんでるよ（1つだけ）").assertExists(); clickPart("右腕を曲げる")
            poseBtn("rhand"); compose.onNodeWithText("右手 をえらんでるよ（1つだけ）").assertExists(); clickPart("右手でピース")
            poseBtn("larm"); clickPart("左腕を背中に回す")
            poseBtn("lhand"); clickPart("左手で拳を握る")
            val a = pc.assembled()
            assertTrue(a, a.contains("her right arm bent at the elbow") && a.contains("making a peace sign with her right hand")
                && a.contains("her left arm behind her back") && a.contains("her left hand clenched in a fist"))
            assertTrue(a, a.indexOf("right arm bent") < a.indexOf("peace sign") && a.indexOf("peace sign") < a.indexOf("left arm behind"))
            poseBtn("rhand"); top()
            shot("v34_02_pose_detail_arm_hand.png")
            // 右手の部品の一覧に 手の形が並ぶ
            compose.onNodeWithTag("partsGrid").performScrollToNode(hasText("右手でサムズアップ"))
            compose.onNodeWithText("右手でサムズアップ").assertExists()

            // 髪色：◯（選んでる印）。🎨はなし
            tab("person")
            pslot("haircolor")
            val hc = person.first { it.personSlot == com.tsukimochi.comfyviewer.core.PersonSlot.HAIR_COLOR }
            top(); mk("haircolor", "hollow").assertDoesNotExist()
            clickPart(hc.ja)
            top(); mk("haircolor", "hollow").assertExists()
            compose.onNodeWithTag("personColor").assertDoesNotExist()
            shot("v34_03_haircolor_marker.png")
            compose.onNodeWithContentDescription("閉じる").performClick()
        } finally {
            ui { pc.reset(); pc.updatePoseMode(com.tsukimochi.comfyviewer.core.PoseMode.SIMPLE) }
        }
    }

    @Test fun t9e_v35_second_person_toggle_slots_prompt() {
        online()
        waitFor("部品読み込み") { pc.loaded }
        ui { pc.switchTemplate(TemplateRepo.BUILTIN); pc.updateView(PartView.CHIP); pc.reset(); pc.updateSecondOn(false) }
        waitFor("同梱") { pc.loaded && pc.templateId == TemplateRepo.BUILTIN }
        try {
            compose.onNodeWithText(" 部品").performClick()
            tab("interaction")
            // OFF：枠は畳まれて、前からの「1人目の動き」だけ
            compose.onNodeWithTag("secondToggle").assertExists()
            compose.onNodeWithTag("islotBtn:partner").assertDoesNotExist()
            compose.onNodeWithText("1人目の動き（相手といっしょ・従来）").assertExists()
            clickPart("肩を並べて歩く")
            val offText = pc.assembled()
            assertTrue(offText, offText.contains("walking shoulder to shoulder with a companion") && offText.contains("alone in the frame"))
            top(); shot("v35_01_off.png")
            // ON：9つの枠
            compose.onNodeWithTag("secondToggle").performClick()
            waitFor("ON") { pc.secondOn }
            val ids = listOf("partner", "build", "hair", "haircolor", "outfit", "face", "position", "action", "feature")
            ids.forEach { compose.onNodeWithTag("islotBtn:$it").assertExists() }
            val b = ids.map { compose.onNodeWithTag("islotBtn:$it").getBoundsInRoot() }
            b.forEach { assertTrue("はみ出し $it", it.left.value >= 0f && it.right.value <= 400f) }
            assertEquals(3, b.map { it.top.value.toInt() / 8 }.distinct().size)
            assertEquals(offText, pc.assembled()) // まだ 2人目の部品が無いので同じ
            fun ib(id: String) { top(); compose.onNodeWithTag("islotBtn:$id").performClick() }
            ib("partner"); compose.onNodeWithText("2人目の相手 をえらんでるよ（1つだけ）").assertExists(); clickPart("彼氏")
            ib("hair"); clickPart("短髪")
            ib("haircolor"); top(); mk("inter-haircolor", "hollow").assertDoesNotExist()
            clickPart("黒髪"); top(); mk("inter-haircolor", "hollow").assertExists()
            compose.onNodeWithTag("interColor").assertDoesNotExist()
            ib("outfit"); clickPart("スーツ")
            top(); compose.onNodeWithTag("interColor").performClick()
            compose.onNodeWithText("「スーツ」の色・柄・素材").assertExists()
            compose.onNodeWithText("ネイビー").performScrollTo().performClick()
            waitFor("色") { pc.styles.values.any { it.color == "navy" } }
            compose.onNodeWithText("OK").performScrollTo().performClick()
            top(); mk("inter-outfit", "filled").assertExists()
            ib("position"); clickPart("左隣")
            ib("action"); clickPart("自撮り")
            val on = pc.assembled()
            assertTrue(on, on.contains(". Two people in the frame. The second person is her boyfriend, a young man in his twenties."))
            assertTrue(on, on.contains("The second person has short, neatly trimmed, jet black hair."))
            assertTrue(on, on.contains("The second person is wearing a navy blue tailored business suit."))
            assertTrue(on, on.contains("The two of them are taking a selfie together."))
            assertTrue(on, on.contains("walking shoulder to shoulder with a companion") && !on.contains("alone in the frame"))
            top(); shot("v35_02_on_slots.png")
            ib("action"); compose.onNodeWithTag("partsGrid").performScrollToNode(hasText("1人目の動き（相手といっしょ・従来）"))
            shot("v35_03_action_with_legacy.png")
            // OFF に戻すと 2人目は入らない（選んだのは残る）
            top(); compose.onNodeWithTag("secondToggle").performClick()
            waitFor("OFF") { !pc.secondOn }
            assertEquals(offText, pc.assembled())
            compose.onNodeWithTag("secondOffNote").assertExists()
            shot("v35_04_off_again.png")
            compose.onNodeWithContentDescription("閉じる").performClick()
        } finally {
            ui { pc.reset(); pc.updateSecondOn(false) }
        }
    }

    private fun jpg(seed: Int): ByteArray {
        val bmp = android.graphics.Bitmap.createBitmap(280, 373, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val hue = (seed * 47 % 360).toFloat()
        c.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.25f, 0.95f)))
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.5f, 0.55f)); isAntiAlias = true }
        // マネキンっぽい形（頭・胴）
        c.drawCircle(140f, 70f, 34f, paint)
        c.drawRoundRect(80f, 115f, 200f, 330f, 30f, 30f, paint)
        return java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    private fun pickBySearch(label: String) {
        compose.onNodeWithTag("partsSearch").performTextInput(label)
        compose.onNodeWithTag("partsSearch").performImeAction()
        compose.waitForIdle()
        compose.onAllNodesWithText(label, substring = true).filter(hasClickAction() and !hasSetTextAction()).onFirst().performClick()
        compose.onNodeWithContentDescription("検索を消す").performClick()
        compose.waitForIdle()
    }

    private fun md5(f: File) = MessageDigest.getInstance("MD5").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
}
