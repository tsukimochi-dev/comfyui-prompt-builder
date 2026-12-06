package com.tsukimochi.comfyviewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tsukimochi.comfyviewer.data.ComfyClient

@Composable
fun SettingsScreen(vm: AppViewModel) {
    var url by rememberSaveable { mutableStateOf(vm.serverUrl) }
    var confirmClear by remember { mutableStateOf(false) }
    var showMapping by remember { mutableStateOf(false) }
    var showCache by rememberSaveable { mutableStateOf(false) }
    var confirmResetParts by remember { mutableStateOf(false) }
    val images by vm.store.images.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.importWorkflow(it) } }
    val thumbTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { vm.pc.importThumbsTree(it) } }
    val thumbZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.pc.importThumbsZip(it) } }
    val tplPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.pc.importTemplate(it) } }
    var confirmClearThumbs by remember { mutableStateOf(false) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Section("サーバー") {
            OutlinedTextField(url, { url = it }, label = { Text("ComfyUI のURL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("スマホのTailscaleをオンにして、PCのMagicDNS名で接続するよ。ComfyUIは --listen 付きで起動してね",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.updateServerUrl(url) }) { Text("保存して接続") }
                OutlinedButton(onClick = { url = ComfyClient.DEFAULT_URL }) { Text("初期値") }
            }
            Text(
                when (val c = vm.conn) {
                    is Conn.Online -> "✅ つながってるよ（モデル ${vm.checkpoints.size}個）"
                    is Conn.Offline -> "❌ " + c.message
                    is Conn.Checking -> "確認中…"
                    else -> "未確認"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Section("ワークフロー") {
            Text("いま使用中: ${vm.workflow.name}")
            Text("ComfyUIで「Export (API)」したJSONを読み込むと、プロンプト等の差し込み先を自動で見つけるよ",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("JSONを読み込む") }
                if (vm.workflow.isCustom) OutlinedButton(onClick = { vm.resetWorkflow() }) { Text("標準に戻す") }
            }
            TextButton(onClick = { showMapping = !showMapping }) { Text(if (showMapping) "差し込み先を隠す" else "差し込み先を見る") }
            if (showMapping) Text(vm.workflow.mapping.summary(), style = MaterialTheme.typography.bodySmall)
        }

        Section("プライバシー") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("画面を隠す（スクショ禁止）")
                    Text("オンにすると、スクリーンショットや「最近のアプリ」のサムネイルに映らなくなるよ",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(vm.secureScreen, { vm.updateSecureScreen(it) })
            }
            Text("画像はアプリの中だけに保存してるよ。ギャラリー・写真アプリには出ないし、バックアップの対象外。アプリを消すと一緒に消えるよ",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("生成") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("途中経過のプレビュー")
                    Text("オフにすると、生成中の途中の画像を受け取らずに進み具合だけ出すよ（モバイル通信の節約）。新しめのComfyUIなら、PC側でもプレビューを作らないように頼むよ",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(vm.livePreview, { vm.updateLivePreview(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("生成した画像はすぐ原寸で保存")
                    Text("オフにすると、できた画像もサムネだけ受け取って、開いたときに原寸を取るよ（通信節約）",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(vm.autoFull, { vm.updateAutoFull(it) })
            }
            Text("保存名は「日付/app_00001_.png」（プロンプトはファイル名に入れないよ）",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("翻訳（スマホの中だけ）") {
            LaunchedEffect(Unit) { vm.checkModel() }
            Text(
                when (vm.modelReady) {
                    true -> "✅ 日本語⇄英語の翻訳モデルは準備OK（オフラインで動くよ）"
                    false -> "翻訳モデルはまだないよ（約30MB・最初に1回だけダウンロード）"
                    null -> "確認中…"
                },
            )
            Text("翻訳はGoogleの端末内翻訳(ML Kit)で、プロンプトはスマホの外に出ないよ。ネットを使うのはモデルのダウンロードのときだけ",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Wi-Fiのときだけダウンロード", modifier = Modifier.weight(1f))
                Switch(vm.translateWifiOnly, { vm.updateTranslateWifiOnly(it) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.modelReady != true) Button(onClick = { vm.downloadTranslationModel() }, enabled = !vm.downloadingModel) {
                    Text(if (vm.downloadingModel) "ダウンロード中…" else "モデルをダウンロード")
                }
                if (vm.modelReady == true) OutlinedButton(onClick = { vm.deleteTranslationModel() }) { Text("モデルを消す") }
            }
        }

        Section("プロンプト部品") {
            Text("いまのテンプレート: ${vm.pc.templateName}（${vm.parts.sumOf { c -> c.allParts.count { !it.custom } }}個＋自分で追加 ${vm.parts.sumOf { c -> c.allParts.count { it.custom } }}個）")
            OutlinedButton(onClick = { tplPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("📂 部品テンプレートの JSON を読み込む") }
            Text("部品の追加・直し・削除は別に保存してるから、アプリを更新しても残るよ",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (vm.partEditCount > 0) OutlinedButton(onClick = { confirmResetParts = true }) { Text("部品を最初の状態に戻す（${vm.partEditCount}件の変更）") }
        }
        Section("部品のサムネ") {
            val v = vm.pc.thumbsVersion
            val t = vm.pc.thumbs
            Text("保存済み ${t.total()}枚（" + com.tsukimochi.comfyviewer.core.ThumbStyle.entries.joinToString("・") { "${it.ja} ${t.count(it)}" } + "）・${fmtBytes(t.bytes())}" + if (v < 0) "" else "")
            Text("PC（Windows 版 Prompt Studio）で作ったサムネをそのまま使えるよ。%APPDATA%\\Prompt Studio\\thumbs フォルダをスマホにコピーして、そのフォルダか zip を選んでね（mannequin / item の中も読むよ）。スマホの中だけに保存して、ギャラリーには出ないよ。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { thumbTree.launch(null) }) { Text("📁 フォルダから") }
                OutlinedButton(onClick = { thumbZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) { Text("🗜 zip から") }
            }
            Text("部品の画面の「🖼 サムネ」で、つないだ ComfyUI に作ってもらうこともできるよ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (t.total() > 0) OutlinedButton(onClick = { confirmClearThumbs = true }) { Text("サムネを全部消す") }
        }

        Section("キャッシュ") {
            val full = remember(images) { vm.store.fullBytesTotal() }
            val thumbs = remember(images) { vm.store.thumbBytesTotal() }
            Text("保存済み ${images.size}枚・合計 ${fmtBytes(full + thumbs)}")
            Text("原寸 ${images.count { it.hasFull }}枚 ${fmtBytes(full)}／サムネ ${fmtBytes(thumbs)}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { showCache = true }) { Text("日付ごとに見る・消す") }
                OutlinedButton(onClick = { confirmClear = true }) { Text("全部消す") }
            }
        }

        Section("同期") {
            val last = vm.settings.lastSyncAt
            Text(if (last > 0) "最後の同期: " + java.time.Instant.ofEpochMilli(last).atZone(com.tsukimochi.comfyviewer.core.Workflow.JST)
                .format(java.time.format.DateTimeFormatter.ofPattern("M/d HH:mm")) + "（JST）" else "まだ同期してないよ")
            Text("同期は新しい履歴だけ取りに行くよ。取り込み済みの記録: ${vm.store.seenCount()}件",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { vm.resyncFromScratch() }) { Text("履歴を最初から取り込み直す") }
        }

        Text("ComfyUI 生成＆ビューアー v3.1", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (showCache) CacheDialog(vm, onClose = { showCache = false })
    if (confirmClearThumbs) AlertDialog(
        onDismissRequest = { confirmClearThumbs = false },
        title = { Text("部品のサムネを全部消す？") },
        text = { Text("スマホの中のサムネだけ消すよ（PCのサムネは消えないよ）") },
        confirmButton = { TextButton(onClick = { confirmClearThumbs = false; vm.pc.clearThumbs() }) { Text("消す") } },
        dismissButton = { TextButton(onClick = { confirmClearThumbs = false }) { Text("やめる") } },
    )
    if (confirmResetParts) AlertDialog(
        onDismissRequest = { confirmResetParts = false },
        title = { Text("部品を最初の状態に戻す？") },
        text = { Text("自分で追加・直し・削除した部品の変更を全部なかったことにするよ") },
        confirmButton = { TextButton(onClick = { confirmResetParts = false; vm.resetPartEdits() }) { Text("戻す") } },
        dismissButton = { TextButton(onClick = { confirmResetParts = false }) { Text("やめる") } },
    )
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("キャッシュを消す？") },
        text = { Text("スマホに保存した画像を全部消すよ（PCの画像は消えない）。取り込み済みの記録は残すから、同期しても戻ってこないよ。戻したいときは「履歴を最初から取り込み直す」") },
        confirmButton = { TextButton(onClick = { confirmClear = false; vm.clearCache() }) { Text("消す") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("やめる") } },
    )
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            HorizontalDivider()
            content()
        }
    }
}
