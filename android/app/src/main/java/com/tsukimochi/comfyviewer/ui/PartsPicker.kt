@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.tsukimochi.comfyviewer.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tsukimochi.comfyviewer.core.InterSlot
import com.tsukimochi.comfyviewer.core.Layer
import com.tsukimochi.comfyviewer.core.SecondPerson
import com.tsukimochi.comfyviewer.core.OutfitMeta
import com.tsukimochi.comfyviewer.core.OutfitSlot
import com.tsukimochi.comfyviewer.core.Part
import com.tsukimochi.comfyviewer.core.PartCategory
import com.tsukimochi.comfyviewer.core.PersonMeta
import com.tsukimochi.comfyviewer.core.PersonRow
import com.tsukimochi.comfyviewer.core.PersonSlot
import com.tsukimochi.comfyviewer.core.PoseMeta
import com.tsukimochi.comfyviewer.core.PoseMode
import com.tsukimochi.comfyviewer.core.PoseSlot
import com.tsukimochi.comfyviewer.core.SlotMarker
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.StyleMod
import com.tsukimochi.comfyviewer.core.StyleOption
import com.tsukimochi.comfyviewer.core.ThumbStyle
import com.tsukimochi.comfyviewer.core.Zone
import java.io.File

private data class PartEditTarget(val part: Part?, val categoryId: String, val group: String)

/** v3.2: ジャンプした部品を光らせる時間（テストでは長くする） */
object PickerTuning { var FLASH_MS = 1600L }

/**
 * プロンプト部品をえらぶ画面（全画面）。v3 では Dialog ではなく画面の上に重ねて出す
 * （中で色・柄のシートや編集ダイアログを出しても入れ子にならないように）。
 */
@Composable
fun PartsPicker(vm: AppViewModel, onClose: () -> Unit) {
    val pc = vm.pc
    val cats = pc.parts
    var tab by rememberSaveable { mutableIntStateOf(0) } // 0 = 選択中
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<PartEditTarget?>(null) }
    var confirmDelete by remember { mutableStateOf<Part?>(null) }
    var styleTarget by remember { mutableStateOf<Part?>(null) }
    var showTemplates by remember { mutableStateOf(false) }
    var genConfig by remember { mutableStateOf<ThumbGenConfig?>(null) }
    var zoneId by rememberSaveable { mutableStateOf(Zone.UPPER.id) }
    var layerId by rememberSaveable { mutableStateOf(Layer.INNER.id) }
    val slot = Zone.of(zoneId)!!.let { z -> OutfitSlot(z, if (z.hasLayers) Layer.of(layerId) else null) }
    // v3.2: 人物タブの枠（髪型・前髪・髪色 / 顔立ち・目・表情・視線・メイク / 年齢・体型・肌・雰囲気）
    var personSlotId by rememberSaveable { mutableStateOf(PersonSlot.HAIRSTYLE.id) }
    val pslot = PersonSlot.of(personSlotId) ?: PersonSlot.HAIRSTYLE
    // v3.3: ポーズタブの枠（かんたん: 全身ポーズ・動作 / くわしく: 姿勢・動作・頭・首・右腕・左腕・脚）
    var poseSlotId by rememberSaveable { mutableStateOf(if (pc.poseMode == PoseMode.SIMPLE) PoseSlot.WHOLE.id else PoseSlot.POSTURE.id) }
    val poseSlot = (PoseSlot.of(poseSlotId) ?: PoseSlot.WHOLE).let { s -> if (s.inMode(pc.poseMode)) s else PoseSlot.rows(pc.poseMode)[0][0] }
    // v3.5: 2人目・関わりタブの枠
    var interSlotId by rememberSaveable { mutableStateOf(InterSlot.PARTNER.id) }
    val islot = InterSlot.of(interSlotId) ?: InterSlot.PARTNER
    val focusManager = LocalFocusManager.current
    val gridState = rememberLazyGridState()
    // v3.2: 選んだ部品へのジャンプ（タブを切り替えて、その部品まで縦にスクロールして少し光らせる）
    var jumpTo by remember { mutableStateOf<String?>(null) }
    var flashId by remember { mutableStateOf<String?>(null) }
    val itemIndex = remember { HashMap<String, Int>() } // 部品 ID → グリッドの何番目の item にいるか
    val chipY = remember { HashMap<String, Int>() }      // チップ表示：選んでいる部品の、グループの中での縦位置（px）
    val jumpMargin = with(LocalDensity.current) { 48.dp.roundToPx() }
    LaunchedEffect(tab, query, zoneId, layerId, personSlotId, poseSlot, interSlotId) { if (jumpTo == null) gridState.scrollToItem(0) }
    LaunchedEffect(jumpTo) {
        val id = jumpTo ?: return@LaunchedEffect
        var idx: Int? = null
        for (i in 0 until 40) { withFrameNanos { }; idx = itemIndex[id]; if (idx != null) break }
        if (idx != null) {
            gridState.scrollToItem(idx)
            withFrameNanos { }; withFrameNanos { }
            val y = chipY[id]
            if (y != null && y > jumpMargin) gridState.scrollToItem(idx, y - jumpMargin)
        }
        flashId = id
        jumpTo = null
    }
    LaunchedEffect(flashId) { if (flashId != null) { kotlinx.coroutines.delay(PickerTuning.FLASH_MS); flashId = null } }

    BackHandler {
        when {
            styleTarget != null -> styleTarget = null
            genConfig != null -> { if (!pc.gen.running) genConfig = null }
            else -> onClose()
        }
    }

    val sel = pc.selected
    val muted = pc.disabled
    val assembled = remember(cats, sel, muted, pc.styles, pc.freeText, pc.secondOn) { pc.assembled() }
    val aspect = remember(cats, sel, muted) { pc.aspectPart() }
    val results = remember(cats, query) { PromptParts.search(cats, query) }
    val cur: PartCategory? = if (tab >= 1) cats.getOrNull(tab - 1) else null
    val jump: (Part) -> Unit = { p ->
        query = ""
        val i = cats.indexOfFirst { it.id == p.categoryId }
        if (i >= 0) tab = i + 1
        p.slot?.let { s -> zoneId = s.zone.id; s.layer?.let { layerId = it.id } }
        p.personSlot?.let { personSlotId = it.id }
        p.interSlot?.let { if (!pc.secondOn) pc.updateSecondOn(true); interSlotId = it.id }
        p.poseSlot?.let { ps -> pc.updatePoseMode(PoseMeta.modeFor(ps, pc.poseMode)); poseSlotId = ps.id }
        jumpTo = p.id
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                // ---- 上のバー ----
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, end = 8.dp)) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, "閉じる") }
                    Column(Modifier.weight(1f)) {
                        Text("プロンプト部品", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("${sel.size}個えらんでるよ" + (if (muted.isNotEmpty()) "（${muted.size}個OFF）" else "") + "・長押しで直す",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    AssistChip(onClick = { showTemplates = true }, label = { Text("📚 " + pc.templateName, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp)) })
                }
                // 表示（チップ / 画像）とサムネのスタイル
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PartView.entries.forEach { v -> FilterChip(selected = pc.view == v, onClick = { pc.updateView(v) }, label = { Text(v.ja) }) }
                    if (pc.view != PartView.CHIP) {
                        Text("｜", color = MaterialTheme.colorScheme.outline)
                        ThumbStyle.entries.forEach { s -> FilterChip(selected = pc.thumbStyle == s, onClick = { pc.updateThumbStyle(s) }, label = { Text(s.ja) }) }
                    }
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("部品をさがす", maxLines = 1, softWrap = false) },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "検索を消す") } }) else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("partsSearch"),
                )
                if (!pc.loaded) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    if (query.isBlank()) {
                        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("選択中 ${sel.size}") })
                            cats.forEachIndexed { i, c ->
                                val n = c.allParts.count { it.id in sel }
                                Tab(selected = tab == i + 1, onClick = { tab = i + 1 }, text = { Text(c.nameJa + if (n > 0) " ($n)" else "") })
                            }
                        }
                    }
                    val minCell = when (pc.view) { PartView.CHIP -> 400.dp; PartView.IMAGE_M -> 100.dp; PartView.IMAGE_L -> 150.dp }
                    val onPartLong: (Part) -> Unit = { p -> editing = PartEditTarget(p, p.categoryId, p.groupName) }
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minCell), state = gridState,
                        modifier = Modifier.weight(1f).fillMaxWidth().testTag("partsGrid"),
                        contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemIndex.clear()
                        var n = 0
                        fun full(key: Any? = null, content: @Composable () -> Unit) { item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }; n++ }
                        fun partsBlock(groupKey: String, list: List<Part>) {
                            if (pc.view == PartView.CHIP) {
                                list.forEach { itemIndex.putIfAbsent(it.id, n) }
                                full(groupKey) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        list.forEach { p ->
                                            val on = p.id in sel
                                            PartChip(p, on, p.id in muted, pc.styles[p.id], flash = p.id == flashId, onClick = { pc.toggle(p) }, onLongClick = { onPartLong(p) },
                                                modifier = if (on) Modifier.onGloballyPositioned { chipY[p.id] = it.positionInParent().y.toInt() } else Modifier)
                                        }
                                    }
                                }
                            } else {
                                list.forEachIndexed { i, p -> itemIndex.putIfAbsent(p.id, n + i) }
                                items(list.size, key = { i -> groupKey + "/" + list[i].id }) { i ->
                                    val p = list[i]
                                    PartCard(p, p.id in sel, p.id in muted, pc.styles[p.id], pc.thumbOf(p), pc.view == PartView.IMAGE_L, flash = p.id == flashId, onClick = { pc.toggle(p) }, onLongClick = { onPartLong(p) })
                                }
                                n += list.size
                            }
                        }
                        when {
                            query.isNotBlank() -> {
                                full { Text("「$query」の部品 ${results.size}個", style = MaterialTheme.typography.labelLarge) }
                                partsBlock("search", results.take(300))
                            }
                            tab == 0 -> full("selected") {
                                SelectedPanel(vm, onStyle = { styleTarget = it }, onJump = jump)
                            }
                            cur != null -> {
                                full("head") {
                                    CategoryHeader(cur, onRandom = {
                                        when (cur.id) {
                                            PersonMeta.PERSON -> pc.random(cur.id) { it.personSlot == pslot }
                                            PoseMeta.POSE -> pc.random(cur.id) { it.poseSlot == poseSlot }
                                            SecondPerson.CAT -> if (pc.secondOn) pc.random(cur.id) { it.interSlot == islot } else pc.random(cur.id) { it.interSlot == null }
                                            else -> pc.random(cur.id)
                                        }
                                    }, onGen = {
                                        genConfig = ThumbGenConfig(cur.id, slot = if (cur.id == "outfit") slot else null,
                                            personSlot = if (cur.id == PersonMeta.PERSON) pslot else null,
                                            poseSlot = if (cur.id == PoseMeta.POSE) poseSlot else null, style = pc.thumbStyle)
                                    })
                                }
                                // v3.2: このタブで選んでいる部品を上に出す（タップでその部品へ）
                                full("cursel") { CurrentSelStrip(cur.allParts.filter { it.id in sel }, pc, onTap = jump) }
                                if (cur.id == PoseMeta.POSE) {
                                    full("pose") {
                                        PosePanel(vm, poseSlot, onSlot = { poseSlotId = it.id }, onMode = { m ->
                                            pc.updatePoseMode(m); poseSlotId = PoseSlot.rows(m)[0][0].id
                                        })
                                    }
                                    val inSlot = cur.groups.map { g -> g.name to g.parts.filter { it.poseSlot == poseSlot } }.filter { it.second.isNotEmpty() }
                                    if (inSlot.isEmpty()) full("empty") {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("この枠の部品はまだないよ", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                            TextButton(onClick = { editing = PartEditTarget(null, cur.id, poseSlot.group) }, contentPadding = SmallPad) { Text("＋追加") }
                                        }
                                    }
                                    inSlot.forEach { (gname, list) ->
                                        val label = if (PoseMeta.slotOf(gname, "", "") == poseSlot) gname else "${poseSlot.ja}（$gname から）"
                                        full("g-$gname") { GroupHeader(label, list.size) { editing = PartEditTarget(null, cur.id, PoseMeta.addGroupFor(poseSlot, gname)) } }
                                        partsBlock("p-$gname", list)
                                    }
                                } else if (cur.id == SecondPerson.CAT) {
                                    full("inter") { InterPanel(vm, islot, onSlot = { interSlotId = it.id }, onStyle = { styleTarget = it }) }
                                    val legacy = cur.groups.filter { g -> g.parts.any { it.interSlot == null } }.map { g -> g.name to g.parts.filter { it.interSlot == null } }
                                    if (pc.secondOn) {
                                        val inSlot = cur.groups.map { g -> g.name to g.parts.filter { it.interSlot == islot } }.filter { it.second.isNotEmpty() }
                                        if (inSlot.isEmpty()) full("empty") {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("この枠の部品はまだないよ", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                                TextButton(onClick = { editing = PartEditTarget(null, cur.id, islot.group) }, contentPadding = SmallPad) { Text("＋追加") }
                                            }
                                        }
                                        inSlot.forEach { (gname, list) ->
                                            full("g-$gname") { GroupHeader("2人目・$gname", list.size) { editing = PartEditTarget(null, cur.id, islot.group) } }
                                            partsBlock("p-$gname", list)
                                        }
                                    }
                                    if (!pc.secondOn || islot == InterSlot.ACTION) legacy.forEach { (gname, list) ->
                                        full("g-legacy-$gname") { GroupHeader("1人目の動き（相手といっしょ・従来）", list.size) { editing = PartEditTarget(null, cur.id, gname) } }
                                        partsBlock("p-legacy-$gname", list)
                                    }
                                } else if (cur.id == PersonMeta.PERSON) {
                                    full("person") {
                                        PersonPanel(vm, pslot, onSlot = { personSlotId = it.id }, onStyle = { styleTarget = it })
                                    }
                                    val inSlot = cur.groups.map { g -> g.name to g.parts.filter { it.personSlot == pslot } }.filter { it.second.isNotEmpty() }
                                    if (inSlot.isEmpty()) full("empty") {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("この枠の部品はまだないよ", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                            TextButton(onClick = { editing = PartEditTarget(null, cur.id, pslot.group) }, contentPadding = SmallPad) { Text("＋追加") }
                                        }
                                    }
                                    inSlot.forEach { (gname, list) ->
                                        val label = if (PersonMeta.slotOf(gname, "", "") == pslot || gname == pslot.ja) gname else "${pslot.ja}（$gname から）"
                                        full("g-$gname") { GroupHeader(label, list.size) { editing = PartEditTarget(null, cur.id, PersonMeta.addGroupFor(pslot, gname)) } }
                                        partsBlock("p-$gname", list)
                                    }
                                } else if (cur.id == "outfit") {
                                    full("outfit") {
                                        OutfitPanel(vm, cur, slot, onSlot = { s -> zoneId = s.zone.id; s.layer?.let { layerId = it.id } }, onStyle = { styleTarget = it })
                                    }
                                    val inSlot = cur.groups.map { g -> g.name to g.parts.filter { OutfitSlot.of(it) == slot } }.filter { it.second.isNotEmpty() }
                                    if (inSlot.isEmpty()) full("empty") { Text("この枠の部品はまだないよ。グループの「＋追加」で足せるよ", style = MaterialTheme.typography.bodySmall) }
                                    inSlot.forEach { (gname, list) ->
                                        full("g-$gname") { GroupHeader(gname, list.size) { editing = PartEditTarget(null, cur.id, gname) } }
                                        partsBlock("p-$gname", list)
                                    }
                                } else {
                                    cur.groups.forEach { g ->
                                        full("g-${g.name}") { GroupHeader(g.name, g.parts.size) { editing = PartEditTarget(null, cur.id, g.name) } }
                                        partsBlock("p-${g.name}", g.parts)
                                    }
                                }
                            }
                        }
                    }
                }
                // ---- できあがり ----
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("できあがり（英語のままプロンプトに入るよ）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(assembled.ifBlank { "（まだ何も選んでないよ）" }, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.heightIn(max = 80.dp).verticalScroll(rememberScrollState()))
                    aspect?.aspect?.let { a -> PromptParts.sizeForAspect(a, aspect.ja)?.let { (w, h) -> Text("サイズ: ${aspect.ja} → $w×$h", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold) } }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { pc.reset() }, contentPadding = SmallPad) { Text("最初に戻す") }
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(onClick = { vm.applyParts(replace = false); onClose() }, enabled = assembled.isNotBlank() || aspect != null, contentPadding = SmallPad) { Text("後ろに足す") }
                        Button(onClick = { vm.applyParts(replace = true); onClose() }, enabled = assembled.isNotBlank() || aspect != null, contentPadding = SmallPad) { Text("置き換え") }
                    }
                }
            }

            // ---- 重ねて出すもの ----
            styleTarget?.let { p -> StyleSheet(p, pc.styles[p.id], colorOnly = p.categoryId != "outfit" && p.interSlot != InterSlot.OUTFIT, skin = p.personSlot == PersonSlot.SKIN,
                onChange = { pc.setStyle(p, it) }, onClose = { styleTarget = null }) }
            genConfig?.let { c -> ThumbGenPanel(vm, c, onChange = { genConfig = it }, onClose = { genConfig = null }) }
        }
    }

    editing?.let { t ->
        PartEditDialog(t, vm, onDismiss = { editing = null }, onDelete = { confirmDelete = t.part; editing = null },
            onRegenThumb = { p -> editing = null; genConfig = ThumbGenConfig(p.categoryId, style = pc.thumbStyle, single = p, onlyMissing = false, count = 1) })
    }
    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("「${p.ja}」を消す？") },
            text = { Text(if (p.custom) "自分で足した部品だよ。消すと戻せないよ。" else "同梱の部品だよ。設定の「部品を最初に戻す」で戻せるよ。") },
            confirmButton = { TextButton(onClick = { vm.deletePart(p); confirmDelete = null }) { Text("消す") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("やめる") } },
        )
    }
    if (showTemplates) TemplateDialog(vm, onDismiss = { showTemplates = false })
}

@Composable
private fun CategoryHeader(c: PartCategory, onRandom: () -> Unit, onGen: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                c.id == "outfit" -> "服装: 上半身・下半身はレイヤーごとに1つ（選び直すと入れ替わる）"
                c.id == PersonMeta.PERSON -> "人物: 髪・顔・体の枠を選んでから部品を選んでね（🎲は今の枠だけ）"
                c.id == SecondPerson.CAT -> "2人目・関わり: 「2人目を追加」をONにすると、相手・髪・服などの枠が出るよ（🎲は今の枠だけ）"
                c.id == PoseMeta.POSE -> "ポーズ: 枠を選んでから部品を選んでね。動作は全身ポーズにも重ねられるよ（🎲は今の枠だけ）"
                !c.multi -> "${c.nameJa}: 1つだけ選べるよ（選び直すと入れ替わる）"
                else -> "${c.nameJa}: いくつでも選べるよ"
            },
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRandom, contentPadding = SmallPad) { Text("🎲") }
        TextButton(onClick = onGen, contentPadding = SmallPad) { Text("🖼 サムネ") }
    }
}

@Composable
private fun GroupHeader(name: String, count: Int, onAdd: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text("  $count", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onAdd, contentPadding = SmallPad) { Text("＋追加") }
    }
}

private fun partLabel(p: Part, selected: Boolean, style: StyleMod?): String =
    (if (selected) "✓ " else "") + p.ja + (style?.takeIf { !it.isEmpty }?.let { "（${it.labelJa()}）" } ?: "") +
        (if (p.custom) " ★" else if (p.edited) " ✎" else "") + (if (p.aspect != null) " ⬚" else "")

@Composable
private fun PartChip(p: Part, selected: Boolean, muted: Boolean, style: StyleMod?, flash: Boolean = false, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier.then(if (flash) Modifier.testTag("flash:" + p.ja) else Modifier).clip(RoundedCornerShape(8.dp))
            .background(if (flash) cs.tertiaryContainer else if (selected) cs.secondaryContainer else cs.surface)
            .border(if (flash) 3.dp else 1.dp, if (flash) cs.tertiary else if (selected) cs.secondary else cs.outlineVariant, RoundedCornerShape(8.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .alpha(if (muted) 0.45f else 1f),
    ) {
        Text(partLabel(p, selected, style), style = MaterialTheme.typography.bodyMedium,
            color = if (selected) cs.onSecondaryContainer else cs.onSurface,
            textDecoration = if (muted) TextDecoration.LineThrough else null)
    }
}

@Composable
fun PartThumb(file: File?, label: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (file != null) AsyncImage(
            model = ImageRequest.Builder(ctx).data(file).memoryCacheKey(file.path + ":" + file.lastModified()).size(320).build(),
            contentDescription = label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
        ) else Text(label.take(6), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 2)
    }
}

@Composable
private fun PartCard(p: Part, selected: Boolean, muted: Boolean, style: StyleMod?, thumb: File?, large: Boolean, flash: Boolean = false, onClick: () -> Unit, onLongClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.then(if (flash) Modifier.testTag("flash:" + p.ja) else Modifier).clip(RoundedCornerShape(10.dp))
            .border(if (flash) 3.dp else if (selected) 2.dp else 1.dp, if (flash) cs.tertiary else if (selected) cs.primary else cs.outlineVariant, RoundedCornerShape(10.dp))
            .background(if (flash) cs.tertiaryContainer else if (selected) cs.secondaryContainer else cs.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(4.dp)
            .alpha(if (muted) 0.45f else 1f),
    ) {
        Box {
            PartThumb(thumb, p.ja, Modifier.fillMaxWidth().aspectRatio(0.8f))
            if (selected) Text("✓", color = Color.White, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).clip(CircleShape).background(cs.primary).padding(horizontal = 6.dp))
        }
        Text(partLabel(p, false, style), style = if (large) MaterialTheme.typography.bodySmall else MaterialTheme.typography.labelSmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
            textDecoration = if (muted) TextDecoration.LineThrough else null)
    }
}

/** 選択中の一覧：ON/OFF（一時的に外す）・色柄・外す、と「部品以外の文」 */
@Composable
private fun SelectedPanel(vm: AppViewModel, onStyle: (Part) -> Unit, onJump: (Part) -> Unit) {
    val pc = vm.pc
    val list = pc.selectedParts()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (list.isEmpty()) Text("まだ何も選んでないよ。上のタブから選んでね", style = MaterialTheme.typography.bodyMedium)
        else Text("チェックを外すと、選んだまま一時的にプロンプトから外せるよ（効き目の確認に）", style = MaterialTheme.typography.bodySmall)
        val catName = pc.parts.associate { it.id to it.nameJa }
        list.forEach { p ->
            val on = p.id !in pc.disabled
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (on) 0.5f else 0.2f)).clickable { onJump(p) }.padding(end = 4.dp)) {
                Checkbox(checked = on, onCheckedChange = { pc.setEnabled(p, it) }, modifier = Modifier.testTag("mute:" + p.ja))
                Column(Modifier.weight(1f).alpha(if (on) 1f else 0.5f)) {
                    Text(p.ja + (pc.styles[p.id]?.let { "（${it.labelJa()}）" } ?: ""), style = MaterialTheme.typography.bodyMedium,
                        textDecoration = if (on) null else TextDecoration.LineThrough)
                    Text((catName[p.categoryId] ?: p.categoryId) + " › " + (p.slot?.label ?: p.personSlot?.label ?: p.poseSlot?.ja ?: p.interSlot?.let { "2人目・" + it.ja } ?: p.groupName) + if (on) "" else "・OFF", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
                if (PersonMeta.styleable(p)) TextButton(onClick = { onStyle(p) }, contentPadding = SmallPad) { Text("🎨") }
                IconButton(onClick = { pc.toggle(p) }) { Icon(Icons.Filled.Clear, "外す") }
            }
        }
        OutlinedTextField(
            value = pc.freeText, onValueChange = { pc.updateFreeText(it) },
            label = { Text("部品以外の文（最後に付くよ）") }, minLines = 2, maxLines = 5,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).testTag("freeText"),
        )
        if (list.isNotEmpty()) TextButton(onClick = { pc.clear() }) { Text("全部外す") }
    }
}

// ---------------- 服装：シルエット ＋ 部位 ＋ レイヤー ＋ 枠バッジ ----------------

@Composable
private fun OutfitPanel(vm: AppViewModel, cat: PartCategory, slot: OutfitSlot, onSlot: (OutfitSlot) -> Unit, onStyle: (Part) -> Unit) {
    val pc = vm.pc
    val filledZones = OutfitSlot.ALL.filter { pc.outfitPart(it).isNotEmpty() }.map { it.zone }.toSet()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Silhouette(slot.zone, filledZones, onZone = { z ->
                onSlot(OutfitSlot(z, if (z.hasLayers) (slot.layer ?: Layer.INNER) else null))
            }, modifier = Modifier.size(width = 60.dp, height = 126.dp).testTag("silhouette"))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${slot.label} をえらんでるよ", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // v3.1: 3行にまとめた。1行目 = 頭 / 脚 / 小物 / 全身、2行目 = 上半身の3レイヤー、3行目 = 下半身の3レイヤー
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(Zone.HEAD, Zone.FEET, Zone.ACCESSORY, Zone.FULL).forEach { z ->
                        val s = OutfitSlot(z)
                        val ch = pc.outfitPart(s)
                        SlotButton(if (z == Zone.FULL) "全身" else z.ja, ch, slot == s, pc.markerOf(ch), "mk:" + s.key, Modifier.weight(1f).testTag("slotBtn:" + s.key)) { onSlot(s) }
                    }
                }
                listOf(Zone.UPPER, Zone.LOWER).forEach { z ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (z == Zone.UPPER) "上" else "下", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(14.dp))
                        Layer.entries.forEach { l ->
                            val s = OutfitSlot(z, l)
                            val ch = pc.outfitPart(s)
                            SlotButton(l.ja, ch, slot == s, pc.markerOf(ch), "mk:" + s.key, Modifier.weight(1f).testTag("slotBtn:" + s.key)) { onSlot(s) }
                        }
                    }
                }
            }
        }
        pc.outfitPart(slot).lastOrNull()?.let { p ->
            OutlinedButton(onClick = { onStyle(p) }, contentPadding = SmallPad, modifier = Modifier.fillMaxWidth()) {
                Text("🎨 「${p.ja}」の色・柄" + (pc.styles[p.id]?.let { "（${it.labelJa()}）" } ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // 枠ごとのバッジ（横にスクロール）
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("slotBadges")) {
            items(OutfitSlot.ALL, key = { it.key }) { s ->
                val chosen = pc.outfitPart(s)
                SlotBadge(s, chosen, current = s == slot, pc = pc, onClick = { onSlot(s) }, onStyle = onStyle)
            }
        }
    }
}

/** 枠の印：色なし ◯ / 色あり その色の ● / 未選択 なし（v3.2） */
@Composable
private fun MarkerDot(m: SlotMarker, tag: String) {
    val cs = MaterialTheme.colorScheme
    when (m) {
        SlotMarker.None -> {}
        SlotMarker.Hollow -> Box(Modifier.padding(start = 3.dp).size(9.dp).border(1.5.dp, cs.primary, CircleShape).testTag("$tag:hollow"))
        is SlotMarker.Filled -> Box(Modifier.padding(start = 3.dp).size(10.dp).clip(CircleShape).background(Color(m.argb))
            .border(1.dp, cs.outline, CircleShape).testTag("$tag:filled"))
    }
}

/** 枠を選ぶ小さなボタン：名前と印（◯ / 色の ●）と、いま選んでいる部品の名前（長いときは …） */
@Composable
private fun SlotButton(label: String, chosen: List<Part>, current: Boolean, marker: SlotMarker, markerTag: String, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val p = chosen.lastOrNull()
    Column(
        modifier.clip(RoundedCornerShape(8.dp))
            .border(if (current) 2.dp else 1.dp, if (current) cs.primary else cs.outlineVariant, RoundedCornerShape(8.dp))
            .background(if (current) cs.primaryContainer else if (p != null) cs.secondaryContainer.copy(alpha = 0.5f) else cs.surfaceVariant.copy(alpha = 0.4f))
            .clickable(onClick = onClick).padding(horizontal = 5.dp, vertical = 3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            MarkerDot(marker, markerTag)
        }
        Text((p?.ja ?: "なし") + if (chosen.size > 1) " +${chosen.size - 1}" else "", style = MaterialTheme.typography.labelSmall,
            color = if (p != null) cs.onSurface else cs.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------- v3.2: 人物（髪・顔・体の枠） ----------------

@Composable
private fun PersonPanel(vm: AppViewModel, slot: PersonSlot, onSlot: (PersonSlot) -> Unit, onStyle: (Part) -> Unit) {
    val pc = vm.pc
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("personPanel")) {
        Text("${slot.label} をえらんでるよ" + if (slot.single) "（1つだけ）" else "（いくつでも）",
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        PersonRow.entries.forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(r.ja, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(14.dp))
                PersonSlot.inRow(r).forEach { s ->
                    val ch = pc.personPart(s)
                    SlotButton(s.ja, ch, slot == s, pc.markerOf(ch), "mk:" + s.id, Modifier.weight(1f).testTag("pslotBtn:" + s.id)) { onSlot(s) }
                }
            }
        }
        // 髪の色・瞳の色は部品ごとの色シートで（髪色の枠からも、選んでいる髪型に色を付けられる）
        // v3.3: 髪色の枠には 🎨 を出さない（髪色の部品が色そのもの）。肌は肌の色パレット
        val colorFor = when (slot) {
            PersonSlot.HAIRSTYLE, PersonSlot.BANGS -> PersonSlot.HAIRSTYLE
            PersonSlot.EYES -> PersonSlot.EYES
            PersonSlot.SKIN -> PersonSlot.SKIN
            else -> null
        }
        if (colorFor != null) {
            val target = pc.personPart(colorFor).lastOrNull()
            if (target != null) OutlinedButton(onClick = { onStyle(target) }, contentPadding = SmallPad, modifier = Modifier.fillMaxWidth().testTag("personColor")) {
                Text((when (colorFor) { PersonSlot.EYES -> "🎨 瞳の色（「${target.ja}」）"; PersonSlot.SKIN -> "🎨 肌の色（「${target.ja}」）"; else -> "🎨 髪の色（「${target.ja}」）" }) +
                    (pc.styles[target.id]?.let { "：${it.labelJa()}" } ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else Text(when (colorFor) {
                PersonSlot.EYES -> "目を選ぶと、🎨で瞳の色も付けられるよ"
                PersonSlot.SKIN -> "肌の部品を選ぶと、🎨で肌の色（人の肌色・人じゃない色）を選べるよ。「肌の色だけ」もあるよ"
                else -> "髪型を選ぶと、🎨で好きな髪の色にもできるよ"
            },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

// ---------------- v3.5: 2人目・関わり ----------------

@Composable
private fun InterPanel(vm: AppViewModel, slot: InterSlot, onSlot: (InterSlot) -> Unit, onStyle: (Part) -> Unit) {
    val pc = vm.pc
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("interPanel")) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { pc.updateSecondOn(!pc.secondOn) }) {
            Column(Modifier.weight(1f)) {
                Text("2人目を追加", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(if (pc.secondOn) "2人目は別の文で書くよ（1人目に髪色や服が混ざりにくい）" else "OFF：1人だけのプロンプト（2人目の部品は入らないよ）",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 2)
            }
            Switch(checked = pc.secondOn, onCheckedChange = { pc.updateSecondOn(it) }, modifier = Modifier.testTag("secondToggle"))
        }
        if (pc.secondOn) {
            Text("2人目の${slot.ja} をえらんでるよ" + if (slot.single) "（1つだけ）" else "（いくつでも）",
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            InterSlot.ROWS.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { s ->
                        val ch = pc.interPart(s)
                        SlotButton(s.ja, ch, slot == s, pc.markerOf(ch), "mk:inter-" + s.id, Modifier.weight(1f).testTag("islotBtn:" + s.id)) { onSlot(s) }
                    }
                }
            }
            if (slot == InterSlot.OUTFIT || slot == InterSlot.FEATURE) {
                val target = pc.interPart(slot).lastOrNull { PersonMeta.styleable(it) }
                if (target != null) OutlinedButton(onClick = { onStyle(target) }, contentPadding = SmallPad, modifier = Modifier.fillMaxWidth().testTag("interColor")) {
                    Text("🎨 2人目の色（「${target.ja}」）" + (pc.styles[target.id]?.let { "：${it.labelJa()}" } ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else Text("服や小物を選ぶと、🎨で色も付けられるよ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
        } else {
            val n = InterSlot.entries.sumOf { pc.interPart(it).size }
            if (n > 0) Text("2人目の部品を${n}個えらんでるけど、OFFなので今は入らないよ", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("secondOffNote"))
        }
    }
}

// ---------------- v3.3: ポーズ（かんたん / くわしく） ----------------

@Composable
private fun PosePanel(vm: AppViewModel, slot: PoseSlot, onSlot: (PoseSlot) -> Unit, onMode: (PoseMode) -> Unit) {
    val pc = vm.pc
    val mode = pc.poseMode
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("posePanel")) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            PoseMode.entries.forEach { m ->
                FilterChip(selected = mode == m, onClick = { onMode(m) }, label = { Text(m.ja) }, modifier = Modifier.testTag("poseMode:" + m.id))
            }
            Text(if (mode == PoseMode.SIMPLE) "全身ポーズを1つ（＋動作）" else "姿勢・頭・腕・手・脚を組み合わせる",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 2)
        }
        Text("${slot.ja} をえらんでるよ" + if (slot.single) "（1つだけ）" else "（いくつでも）",
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        PoseSlot.rows(mode).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { s ->
                    val ch = pc.posePart(s)
                    SlotButton(s.ja, ch, slot == s, SlotMarker.None, "mk:pose-" + s.id, Modifier.weight(1f).testTag("poseSlotBtn:" + s.id)) { onSlot(s) }
                }
            }
        }
        // 決まりごとの説明だけ（止めたり警告したりはしない）
        val whole = pc.posePart(PoseSlot.WHOLE).lastOrNull()
        if (whole != null && pc.wholePoseOverridden()) Text(
            "くわしくの部品（姿勢・頭・腕・手・脚）があるので、全身ポーズ「${whole.ja}」より優先するよ（全身ポーズは今はプロンプトに入らない・外すと戻る）",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("poseOverride"))
        else if (mode == PoseMode.SIMPLE && pc.posePart(PoseSlot.ACTION).isNotEmpty() && whole != null) Text(
            "全身ポーズに動作を重ねてるよ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
    }
}

/** v3.2: そのタブで選んでいる部品（上に出す）。タップでその部品までスクロールして光らせる、✕で外す */
@Composable
private fun CurrentSelStrip(list: List<Part>, pc: PartsController, onTap: (Part) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(cs.secondaryContainer.copy(alpha = 0.35f)).padding(6.dp).testTag("curSel"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (list.isEmpty()) "このタブではまだ何も選んでないよ" else "✓ えらんでる ${list.size}個（タップでその部品へ）",
            style = MaterialTheme.typography.labelSmall, color = if (list.isEmpty()) cs.outline else cs.onSurface)
        if (list.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            list.forEach { p ->
                val on = p.id !in pc.disabled
                val where = p.slot?.shortLabel ?: p.personSlot?.ja ?: p.poseSlot?.ja ?: p.interSlot?.let { "2人目" + it.ja }
                val overridden = p.poseSlot == PoseSlot.WHOLE && pc.wholePoseOverridden()
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(cs.surface).border(1.dp, cs.secondary, RoundedCornerShape(12.dp))
                        .alpha(if (on) 1f else 0.5f)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { onTap(p) }.padding(start = 8.dp, top = 3.dp, bottom = 3.dp).testTag("curSel:" + p.ja)) {
                        if (where != null) Text("$where ", style = MaterialTheme.typography.labelSmall, color = cs.primary)
                        Text(p.ja, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp),
                            textDecoration = if (on && !overridden) null else TextDecoration.LineThrough)
                        if (overridden) Text("（くわしく優先）", style = MaterialTheme.typography.labelSmall, color = cs.outline)
                        pc.styles[p.id]?.color?.let { OutfitMeta.color(it) }?.let { c ->
                            Box(Modifier.padding(start = 3.dp).size(9.dp).clip(CircleShape).background(Color(c.argb ?: 0xFF888888)).border(1.dp, cs.outline, CircleShape))
                        }
                    }
                    Icon(Icons.Filled.Clear, "「${p.ja}」を外す", modifier = Modifier.padding(start = 2.dp, end = 4.dp).size(16.dp).clip(CircleShape).clickable { pc.toggle(p) })
                }
            }
        }
    }
}

@Composable
private fun SlotBadge(s: OutfitSlot, chosen: List<Part>, current: Boolean, pc: PartsController, onClick: () -> Unit, onStyle: (Part) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val p = chosen.lastOrNull()
    Column(
        Modifier.width(92.dp).clip(RoundedCornerShape(10.dp))
            .border(if (current) 2.dp else 1.dp, if (current) cs.primary else cs.outlineVariant, RoundedCornerShape(10.dp))
            .background(if (p != null) cs.secondaryContainer.copy(alpha = 0.6f) else cs.surface)
            .clickable(onClick = onClick).padding(4.dp),
    ) {
        Text(s.shortLabel + if (chosen.size > 1) " ×${chosen.size}" else "", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        if (p != null) {
            val on = p.id !in pc.disabled
            PartThumb(pc.thumbOf(p), p.ja, Modifier.fillMaxWidth().height(48.dp).alpha(if (on) 1f else 0.4f))
            Text(p.ja, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textDecoration = if (on) null else TextDecoration.LineThrough)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = on, onCheckedChange = { pc.setEnabled(p, it) }, modifier = Modifier.size(28.dp))
                Spacer(Modifier.weight(1f))
                Text("🎨", modifier = Modifier.clip(CircleShape).clickable { onStyle(p) }.padding(4.dp))
            }
        } else {
            Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(6.dp)).background(cs.surfaceVariant.copy(alpha = 0.4f)), contentAlignment = Alignment.Center) {
                Text("なし", style = MaterialTheme.typography.labelSmall, color = cs.outline)
            }
            Spacer(Modifier.height(30.dp))
        }
    }
}

/** タップできる小さい人のシルエット（頭・上半身・下半身・足元） */
@Composable
private fun Silhouette(active: Zone, filled: Set<Zone>, onZone: (Zone) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    fun col(z: Zone) = when { z == active -> cs.primary; z in filled -> cs.tertiary.copy(alpha = 0.7f); else -> cs.surfaceVariant }
    androidx.compose.foundation.Canvas(modifier.pointerInput(Unit) {
        detectTapGestures { o ->
            val y = o.y / size.height
            onZone(when { y < 0.21f -> Zone.HEAD; y < 0.48f -> Zone.UPPER; y < 0.77f -> Zone.LOWER; else -> Zone.FEET })
        }
    }) {
        val w = size.width; val h = size.height
        fun px(x: Float) = x / 200f * w
        fun py(y: Float) = y / 420f * h
        // 頭（Windows 版の SVG と同じ座標系 200×420）
        drawOval(col(Zone.HEAD), topLeft = Offset(px(76f), py(14f)), size = Size(px(48f), py(60f)))
        drawRect(col(Zone.HEAD), topLeft = Offset(px(91f), py(72f)), size = Size(px(18f), py(14f)))
        fun path(vararg pts: Pair<Float, Float>) = Path().apply { pts.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(px(x), py(y)) else lineTo(px(x), py(y)) }; close() }
        drawPath(path(64f to 90f, 136f to 90f, 144f to 116f, 156f to 192f, 141f to 196f, 130f to 130f, 127f to 198f, 73f to 198f, 70f to 130f, 59f to 196f, 44f to 192f, 56f to 116f), col(Zone.UPPER))
        drawPath(path(73f to 202f, 127f to 202f, 134f to 244f, 126f to 318f, 104f to 318f, 100f to 256f, 96f to 318f, 74f to 318f, 66f to 244f), col(Zone.LOWER))
        drawPath(path(74f to 322f, 95f to 322f, 92f to 390f, 98f to 406f, 70f to 406f, 76f to 386f), col(Zone.FEET))
        drawPath(path(105f to 322f, 126f to 322f, 124f to 386f, 130f to 406f, 102f to 406f, 108f to 390f), col(Zone.FEET))
    }
}

// ---------------- 色・トーン・柄・透け感・素材（下から出るシート） ----------------

@Composable
private fun StyleSheet(p: Part, current: StyleMod?, colorOnly: Boolean = false, skin: Boolean = false, onChange: (StyleMod?) -> Unit, onClose: () -> Unit) {
    val s = current ?: StyleMod()
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0x88000000)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose)) {
        // v3.1: 色・素材が増えたので、画面の高さの85%まで伸ばす（それ以上は中でスクロール）
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * 0.85f).navigationBarsPadding()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), tonalElevation = 6.dp,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline))
                Text(if (skin) "「${p.ja}」の肌の色" else if (colorOnly) "「${p.ja}」の色" else "「${p.ja}」の色・柄・素材", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(PersonMeta.phrase(p, s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (skin) {
                    // v3.3: 肌は服・髪とは別のパレット（人の肌色 ＋ 人じゃない色）
                    SwatchRow("人の肌色", PersonMeta.SKIN_HUMAN, s.color) { onChange(StyleMod(color = it)) }
                    SwatchRow("人じゃない色（ファンタジー）", PersonMeta.SKIN_OTHER, s.color) { onChange(StyleMod(color = it)) }
                }
                if (!skin) Text("色", style = MaterialTheme.typography.labelLarge)
                if (!skin) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutfitMeta.COLORS.forEach { c ->
                        val on = s.color == c.id
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp).clip(RoundedCornerShape(6.dp))
                            .clickable { onChange(s.copy(color = if (on) null else c.id)) }.padding(2.dp)) {
                            Box(Modifier.size(28.dp).clip(CircleShape).background(Color(c.argb ?: 0xFF888888))
                                .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
                            Text(c.ja, fontSize = 9.sp, lineHeight = 10.sp, maxLines = 3, textAlign = androidx.compose.ui.text.style.TextAlign.Center, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (!skin) StyleRow("トーン", OutfitMeta.TONES, s.tone) { onChange(s.copy(tone = it)) }
                if (!colorOnly) {
                    StyleRow("柄", OutfitMeta.PATTERNS, s.pattern) { onChange(s.copy(pattern = it)) }
                    StyleRow("透け感", OutfitMeta.SHEERS, s.sheer) { onChange(s.copy(sheer = it)) }
                    StyleRow("素材", OutfitMeta.MATERIALS, s.material) { onChange(s.copy(material = it)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onChange(null) }) { Text("なしに戻す") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onClose) { Text("OK") }
                }
            }
        }
    }
}

/** 色見本の丸を並べる（肌の色） */
@Composable
private fun SwatchRow(title: String, options: List<StyleOption>, current: String?, onPick: (String?) -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { c ->
            val on = current == c.id
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp).clip(RoundedCornerShape(6.dp))
                .clickable { onPick(if (on) null else c.id) }.padding(2.dp).testTag("swatch:" + c.id)) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(Color(c.argb ?: 0xFF888888))
                    .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
                Text(c.ja, fontSize = 9.sp, lineHeight = 10.sp, maxLines = 3, textAlign = androidx.compose.ui.text.style.TextAlign.Center, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun StyleRow(title: String, options: List<StyleOption>, current: String?, onPick: (String?) -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        options.forEach { o -> FilterChip(selected = current == o.id, onClick = { onPick(if (current == o.id) null else o.id) }, label = { Text(o.ja) }) }
    }
}

// ---------------- 部品の編集 ----------------

@Composable
private fun PartEditDialog(t: PartEditTarget, vm: AppViewModel, onDismiss: () -> Unit, onDelete: () -> Unit, onRegenThumb: (Part) -> Unit) {
    var ja by remember { mutableStateOf(t.part?.ja ?: "") }
    var en by remember { mutableStateOf(t.part?.en ?: "") }
    val pc = vm.pc
    val catName = pc.parts.firstOrNull { it.id == t.categoryId }?.nameJa ?: t.categoryId
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (t.part == null) "部品を追加" else "部品を直す") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$catName › ${t.group}" + ((t.part?.slot?.label ?: t.part?.personSlot?.label ?: t.part?.poseSlot?.ja)?.let { "（$it）" } ?: ""), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(ja, { ja = it }, label = { Text("日本語（えらぶときの名前）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(en, { en = it }, label = { Text("英語（そのままプロンプトに入る）") }, minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth())
                t.part?.aspect?.let { Text("縦横比 $it の部品（サイズを決める）", style = MaterialTheme.typography.bodySmall) }
                t.part?.takeIf { it.aspect == null }?.let { p ->
                    val th = pc.thumbs.resolve(p.ja, pc.thumbStyle)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PartThumb(th?.first, p.ja, Modifier.size(64.dp, 80.dp))
                        Column {
                            Text(th?.let { "サムネ: ${it.second.ja}" + if (it.second != pc.thumbStyle) "（${pc.thumbStyle.ja}はまだ）" else "" } ?: "サムネはまだないよ", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { onRegenThumb(p) }, contentPadding = SmallPad) { Text("🖼 ${pc.thumbStyle.ja}サムネを作る") }
                            if (pc.thumbs.has(pc.thumbStyle, p.ja)) TextButton(onClick = { pc.deleteThumb(p) }, contentPadding = SmallPad) { Text("${pc.thumbStyle.ja}サムネを消す") }
                        }
                    }
                }
                if (t.part != null) TextButton(onClick = onDelete) { Text("この部品を消す", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (t.part == null) vm.addPart(t.categoryId, t.group, ja, en) else vm.editPart(t.part, ja, en)
                onDismiss()
            }, enabled = ja.isNotBlank() && en.isNotBlank()) { Text(if (t.part == null) "追加" else "保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
    )
}

// ---------------- テンプレート ----------------

@Composable
private fun TemplateDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val pc = vm.pc
    var confirm by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { pc.importTemplate(it); onDismiss() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("部品のテンプレート") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("merged.json と同じ形の JSON（Windows 版 Prompt Studio の「書き出し」もOK）を読み込んで切り替えられるよ。選んだ部品はテンプレートごとに覚えておくよ。",
                    style = MaterialTheme.typography.bodySmall)
                pc.templates.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { pc.switchTemplate(t.id) }) {
                        RadioButton(selected = pc.templateId == t.id, onClick = { pc.switchTemplate(t.id) })
                        Column(Modifier.weight(1f)) {
                            Text(t.name, style = MaterialTheme.typography.bodyMedium)
                            Text("${t.partCount}個" + if (t.builtin) "・同梱" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                        if (!t.builtin) {
                            if (confirm == t.id) TextButton(onClick = { pc.deleteTemplate(t.id); confirm = null }) { Text("消す", color = MaterialTheme.colorScheme.error) }
                            else IconButton(onClick = { confirm = t.id }) { Icon(Icons.Filled.Delete, "「${t.name}」を消す") }
                        }
                    }
                }
                OutlinedButton(onClick = { picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text("📂 JSON を読み込む")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

// ---------------- サムネ自動生成 ----------------

@Composable
private fun ThumbGenPanel(vm: AppViewModel, c: ThumbGenConfig, onChange: (ThumbGenConfig) -> Unit, onClose: () -> Unit) {
    val pc = vm.pc
    val g = pc.gen
    val cat = pc.parts.firstOrNull { it.id == c.categoryId }
    val targets = remember(c, pc.thumbsVersion, pc.parts) { pc.genTargets(c) }
    // このバッチで使うベースプロンプト（部品の部位ごとに違う）
    val bases = remember(targets, c.style, pc.baseOverrides) {
        targets.groupBy { OutfitMeta.thumbBaseKey(PersonMeta.thumbCategory(it), it.zone, it.layer, c.style) }
            .map { (k, ps) -> Triple(k, ps.first(), ps.size) }
    }
    Surface(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}, color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                IconButton(onClick = onClose, enabled = !g.running) { Icon(Icons.Filled.ArrowBack, "閉じる") }
                Text(c.single?.let { "「${it.ja}」のサムネを作る" } ?: "部品サムネの自動生成", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.conn !is Conn.Online) Text("⚠ ComfyUI につながってないよ（設定タブで確認してね）", color = MaterialTheme.colorScheme.error)
                Text("つないでいる ComfyUI（${vm.activeLabel}）で、部品ごとの見本画像を作るよ。小さな JPEG にしてスマホの中だけに保存するよ。",
                    style = MaterialTheme.typography.bodySmall)
                Text("スタイル", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThumbStyle.entries.forEach { s -> FilterChip(selected = c.style == s, onClick = { onChange(c.copy(style = s)) }, label = { Text(s.ja) }, enabled = !g.running) }
                }
                if (c.single == null) {
                    Text("対象: ${cat?.nameJa ?: c.categoryId}", style = MaterialTheme.typography.labelLarge)
                    if (c.categoryId == "outfit") FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = c.slot == null, onClick = { onChange(c.copy(slot = null)) }, label = { Text("服装ぜんぶ") }, enabled = !g.running)
                        OutfitSlot.ALL.forEach { s -> FilterChip(selected = c.slot == s, onClick = { onChange(c.copy(slot = s)) }, label = { Text(s.shortLabel) }, enabled = !g.running) }
                    }
                    if (c.categoryId == PoseMeta.POSE) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = c.poseSlot == null, onClick = { onChange(c.copy(poseSlot = null)) }, label = { Text("ポーズぜんぶ") }, enabled = !g.running)
                        PoseSlot.entries.forEach { s -> FilterChip(selected = c.poseSlot == s, onClick = { onChange(c.copy(poseSlot = s)) }, label = { Text(s.ja) }, enabled = !g.running) }
                    }
                    if (c.categoryId == PersonMeta.PERSON) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = c.personSlot == null, onClick = { onChange(c.copy(personSlot = null)) }, label = { Text("人物ぜんぶ") }, enabled = !g.running)
                        PersonSlot.entries.forEach { s -> FilterChip(selected = c.personSlot == s, onClick = { onChange(c.copy(personSlot = s)) }, label = { Text(s.ja) }, enabled = !g.running) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("件数")
                        listOf(3, 5, 10, 0).forEach { n -> FilterChip(selected = c.count == n, onClick = { onChange(c.copy(count = n)) }, label = { Text(if (n == 0) "すべて" else "${n}件") }, enabled = !g.running) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = c.onlyMissing, onCheckedChange = { onChange(c.copy(onlyMissing = it)) }, enabled = !g.running)
                        Text("まだサムネが無い部品だけ")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = c.previewOnly, onCheckedChange = { onChange(c.copy(previewOnly = it)) }, enabled = !g.running)
                    Text("ComfyUI の output に残さない（SaveImage → PreviewImage）", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("サイズ")
                    listOf(576 to 768, 768 to 1024).forEach { (w, h) -> FilterChip(selected = c.width == w && c.height == h, onClick = { onChange(c.copy(width = w, height = h)) }, label = { Text("$w×$h") }, enabled = !g.running) }
                }
                var stepsText by remember { mutableStateOf(c.steps?.toString() ?: "") }
                OutlinedTextField(stepsText, { v -> stepsText = v.filter { it.isDigit() }.take(3); onChange(c.copy(steps = stepsText.toIntOrNull())) },
                    label = { Text("ステップ（空ならワークフローのまま）") }, singleLine = true, enabled = !g.running, modifier = Modifier.fillMaxWidth())
                Text("ベースのプロンプト（{part} に部品の英語が入るよ・部品の部位ごとに自動で切り替え）", style = MaterialTheme.typography.labelLarge)
                bases.forEach { (key, sample, n) ->
                    val def = OutfitMeta.thumbBase(PersonMeta.thumbCategory(sample), sample.zone, sample.layer, c.style)
                    val curText = pc.baseOverrides[key] ?: def
                    val label = (sample.slot?.label ?: (when (PersonMeta.thumbCategory(sample)) {
                        PersonMeta.EXPRESSION -> "人物・表情と視線"; "pose_upper" -> "ポーズ・頭と腕と手"; PoseMeta.GESTURE -> "ポーズ・動作（旧 仕草）"; else -> null
                    }) ?: (cat?.nameJa ?: sample.categoryId)) + "（${n}件）"
                    OutlinedTextField(curText, { pc.setBaseOverride(key, if (it == def) null else it) }, label = { Text(label) }, minLines = 2, maxLines = 5,
                        enabled = !g.running, modifier = Modifier.fillMaxWidth().testTag("base:$key"),
                        trailingIcon = if (pc.baseOverrides.containsKey(key)) ({ IconButton(onClick = { pc.setBaseOverride(key, null) }) { Text("↺") } }) else null)
                }
                OutfitMeta.thumbExtraNegative(c.categoryId, c.style).takeIf { it.isNotBlank() }?.let { Text("ネガティブに自動で足す: $it", style = MaterialTheme.typography.bodySmall) }
                Text("作る部品 ${targets.size}件: " + targets.take(12).joinToString("、") { it.ja } + if (targets.size > 12) " …" else "", style = MaterialTheme.typography.bodySmall)
                targets.firstOrNull()?.let { p -> Text("例: " + pc.promptFor(p, c.style).first, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                if (g.message.isNotBlank()) {
                    if (g.running) LinearProgressIndicator(progress = { if (g.total > 0) g.done.toFloat() / g.total else 0f }, modifier = Modifier.fillMaxWidth())
                    Text(g.message, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                }
                if (pc.genResults.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("genResults")) {
                    items(pc.genResults.toList(), key = { it.first + it.second.lastModified() }) { (ja, f) ->
                        Column(Modifier.width(76.dp)) {
                            PartThumb(f, ja, Modifier.size(76.dp, 95.dp))
                            Text(ja, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (g.running) Button(onClick = { pc.stopThumbGen() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("止める") }
                else {
                    OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f)) { Text("閉じる") }
                    Button(onClick = { pc.startThumbGen(c) }, enabled = targets.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("▶ ${targets.size}件つくる") }
                }
            }
        }
    }
}
