package com.tsukimochi.comfyviewer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tsukimochi.comfyviewer.data.CachedImage
import com.tsukimochi.comfyviewer.data.TransDir
import kotlinx.coroutines.delay

private val SIZE_PRESETS = listOf(
    1440 to 1920, 1920 to 1440, 1488 to 1856, 1664 to 1664, 1088 to 1920,
    832 to 1216, 1216 to 832, 1024 to 1024, 896 to 1152, 768 to 1344, 512 to 512,
)

@Composable
fun GenerateScreen(vm: AppViewModel, onOpenImage: (CachedImage) -> Unit) {
    val f = vm.form
    val g = vm.gen
    var advanced by rememberSaveable { mutableStateOf(false) }
    var showSlots by rememberSaveable { mutableStateOf(false) }
    var count by rememberSaveable { mutableIntStateOf(1) }
    val scroll = rememberScrollState()
    val focus = LocalFocusManager.current
    val ctx = LocalContext.current
    val wfDefaults = remember(vm.workflow, vm.base) { vm.workflowDefaults() }
    val hasCkptNode = vm.activeMapping.ckpt != null
    // 生成を始めたら・できあがったら、進み具合のカードが見えるところまでスクロール
    LaunchedEffect(g.running, g.results, g.error) {
        if (g.running || g.results.isNotEmpty() || g.error != null) {
            delay(150)
            scroll.animateScrollTo(scroll.maxValue)
        }
    }

    Column(
        Modifier.verticalScroll(scroll).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ConnectionBanner(vm)

        vm.base?.let { b ->
            AssistChip(onClick = { vm.clearBase() }, label = { Text("ベース: ${b.label}", maxLines = 1) },
                trailingIcon = { Icon(Icons.Filled.Close, "標準に戻す", Modifier.size(16.dp)) })
        }

        OutlinedTextField(
            value = f.prompt, onValueChange = { vm.updateForm(f.copy(prompt = it)) },
            label = { Text("プロンプト") }, minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth(),
            trailingIcon = if (f.prompt.isNotEmpty()) ({
                IconButton(onClick = { vm.clearPrompt() }) { Icon(Icons.Filled.Clear, "プロンプトを消す") }
            }) else null,
        )
        // プロンプトの道具：部品・記憶欄・翻訳
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = { vm.partsOpen = true }, contentPadding = SmallPad) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text(" 部品") }
            FilledTonalButton(onClick = { showSlots = true }, contentPadding = SmallPad) { Icon(Icons.Filled.List, null, Modifier.size(18.dp)); Text(" 記憶欄") }
            OutlinedButton(onClick = { vm.translatePrompt(TransDir.JA_EN) }, enabled = !vm.translating && !vm.downloadingModel, contentPadding = SmallPad) { Text("日→英") }
            OutlinedButton(onClick = { vm.translatePrompt(TransDir.EN_JA) }, enabled = !vm.translating && !vm.downloadingModel, contentPadding = SmallPad) { Text("英→日") }
            if (vm.translating || vm.downloadingModel) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(if (vm.downloadingModel) "モデル準備中…" else "翻訳中…", style = MaterialTheme.typography.bodySmall)
            }
        }
        vm.undoPrompt?.let {
            AssistChip(onClick = { vm.undoPromptChange() }, label = { Text("↩ プロンプトを元に戻す") })
        }
        OutlinedTextField(
            value = f.negative, onValueChange = { vm.updateForm(f.copy(negative = it)) },
            label = { Text("ネガティブプロンプト") }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth(),
        )

        if (hasCkptNode) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dropdown("モデル", f.ckpt, vm.checkpoints, { vm.updateForm(f.copy(ckpt = it)) }, Modifier.weight(1f),
                    allowDefault = "ワークフローのまま" + (wfDefaults.ckpt?.let { "（$it）" } ?: ""))
                IconButton(onClick = { vm.refreshServer() }) { Icon(Icons.Filled.Refresh, "モデル一覧を更新") }
            }
        } else {
            OutlinedTextField(
                value = "ワークフローのまま", onValueChange = {}, readOnly = true, enabled = false, singleLine = true,
                label = { Text("モデル") },
                supportingText = { Text("このワークフローはチェックポイント以外（UNETLoaderなど）でモデルを読むから、アプリからは変えないよ") },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Text("サイズ", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SIZE_PRESETS.forEach { (w, h) ->
                FilterChip(
                    selected = f.width == w.toString() && f.height == h.toString(),
                    onClick = { vm.updateForm(f.copy(width = w.toString(), height = h.toString())) },
                    label = { Text("${w}×${h}") },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NumField("幅", f.width, { vm.updateForm(f.copy(width = it)) }, Modifier.weight(1f))
            Text("×")
            NumField("高さ", f.height, { vm.updateForm(f.copy(height = it)) }, Modifier.weight(1f))
            TextButton(onClick = { vm.updateForm(f.copy(width = f.height, height = f.width)) }) { Text("縦横入替") }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumField("シード", f.seed, { vm.updateForm(f.copy(seed = it)) }, Modifier.weight(1f), enabled = !f.randomSeed)
            Text("ランダム")
            Switch(checked = f.randomSeed, onCheckedChange = { vm.updateForm(f.copy(randomSeed = it)) })
        }

        TextButton(onClick = { advanced = !advanced }) {
            Icon(if (advanced) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
            Text("詳細設定（ステップ・CFG・サンプラー）")
        }
        if (advanced) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("ステップ", f.steps, { vm.updateForm(f.copy(steps = it)) }, Modifier.weight(1f),
                    placeholder = "ワークフローのまま" + (wfDefaults.steps?.let { "（$it）" } ?: ""))
                NumField("CFG", f.cfg, { vm.updateForm(f.copy(cfg = it)) }, Modifier.weight(1f), decimal = true,
                    placeholder = "ワークフローのまま" + (wfDefaults.cfg?.let { "（${fmtNum(it)}）" } ?: ""))
            }
            Text("ステップ・CFGは空欄にすると「ワークフローのまま」（ワークフローの値を書き換えない）",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Dropdown("サンプラー", f.sampler, vm.samplers, { vm.updateForm(f.copy(sampler = it)) }, Modifier.fillMaxWidth(),
                allowDefault = "ワークフローのまま" + (wfDefaults.sampler?.let { "（$it）" } ?: ""))
            Dropdown("スケジューラ", f.scheduler, vm.schedulers, { vm.updateForm(f.copy(scheduler = it)) }, Modifier.fillMaxWidth(),
                allowDefault = "ワークフローのまま" + (wfDefaults.scheduler?.let { "（$it）" } ?: ""))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.updateForm(f.copy(steps = "", cfg = "", sampler = null, scheduler = null)) }) { Text("全部ワークフローのまま") }
                TextButton(onClick = { vm.refillFromWorkflow() }) { Text("ワークフローの値を入れる") }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("途中経過のプレビュー", style = MaterialTheme.typography.bodyMedium)
                Text(if (vm.livePreview) "オン（画像を受け取るので通信多め）" else "オフ（進み具合だけ・通信節約）",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(vm.livePreview, { vm.updateLivePreview(it) })
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { focus.clearFocus(); vm.enqueue(count) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(4.dp))
                Text(if (g.running || vm.queue.isNotEmpty()) "予約に追加" else "生成する")
            }
            // 枚数（同じ設定で何回続けるか）
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (count > 1) count-- }, contentPadding = SmallPad) { Text("−") }
                Text("×$count", fontWeight = FontWeight.Bold)
                TextButton(onClick = { if (count < 20) count++ }, contentPadding = SmallPad) { Text("＋") }
            }
        }
        if (g.running || vm.queue.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (g.running) OutlinedButton(onClick = { vm.cancelCurrent() }) { Text("いまの1枚を中止") }
            if (vm.queue.isNotEmpty()) OutlinedButton(onClick = { vm.cancelAll() }) { Text("予約も全部やめる") }
        }

        if (vm.queue.isNotEmpty()) QueueCard(vm)

        if (g.running || g.error != null || g.results.isNotEmpty() || g.phase.isNotEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (g.phase.isNotEmpty()) Text(g.phase, fontWeight = FontWeight.Bold)
                    if (g.running) g.jobLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (g.running) {
                        if (g.max > 0) LinearProgressIndicator(progress = { g.value.toFloat() / g.max }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    g.prefix?.let { Text("保存先: ${it}_#####_.png", style = MaterialTheme.typography.bodySmall) }
                    g.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (g.running && !vm.livePreview) {
                        Text("プレビューはオフ（通信節約中）" + if (g.ignoredPreviews > 0) "・サーバーが送ってきた${g.ignoredPreviews}枚は読まずに捨てたよ" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (g.running && g.preview != null && vm.livePreview) {
                        Image(g.preview, "プレビュー", Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
                    }
                    if (!g.running) g.results.forEach { img ->
                        val file = if (img.hasFull) vm.store.fileOf(img) else vm.store.gridFileOf(img)
                        AsyncImage(
                            model = ImageRequest.Builder(ctx).data(file).build(), contentDescription = img.filename,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).clip(RoundedCornerShape(8.dp)).clickable { onOpenImage(img) },
                            contentScale = ContentScale.Fit,
                        )
                        Text("${img.filename}・${img.fullBytes?.let { fmtBytes(it) } ?: "サイズ不明"}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!g.running && g.results.isNotEmpty()) Text("タップで拡大・ビューアーにも保存済みだよ", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        if (vm.sessionResults.size > 1) {
            Text("さっきできた画像（${vm.sessionResults.size}枚）", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(vm.sessionResults, key = { it.key }) { img ->
                    AsyncImage(
                        model = ImageRequest.Builder(ctx).data(vm.store.gridFileOf(img)).size(240).build(),
                        contentDescription = img.filename, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(84.dp).clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant).clickable { onOpenImage(img) },
                    )
                }
            }
        }
        Text("ワークフロー: ${vm.workflow.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (showSlots) SlotsDialog(vm, saveFrom = Pair(f.prompt, f.negative), onDismiss = { showSlots = false })
    vm.askModelDownload?.let { dir -> ModelDownloadDialog(vm, dir) }
}

@Composable
private fun QueueCard(vm: AppViewModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("予約 ${vm.queue.size}件", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (!vm.gen.running) TextButton(onClick = { vm.resumeQueue() }) { Text("再開") }
                TextButton(onClick = { vm.clearQueue() }) { Text("予約を全部消す") }
            }
            vm.queue.forEachIndexed { i, j ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}.", modifier = Modifier.width(24.dp), style = MaterialTheme.typography.bodySmall)
                    Column(Modifier.weight(1f)) {
                        Text(j.params.prompt.replace("\n", " "), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text("シード ${j.params.seed}・${j.params.width}×${j.params.height}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.removeQueued(j.id) }) { Icon(Icons.Filled.Close, "この予約を消す") }
                }
            }
        }
    }
}

@Composable
fun NumField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, decimal: Boolean = false, placeholder: String? = null) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, enabled = enabled,
        // 空欄のときはラベルに「ワークフローのまま（12）」を出す（M3 の placeholder はフォーカス時しか出ないので）
        label = { Text(if (value.isEmpty() && placeholder != null) "$label・$placeholder" else label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
    )
}
