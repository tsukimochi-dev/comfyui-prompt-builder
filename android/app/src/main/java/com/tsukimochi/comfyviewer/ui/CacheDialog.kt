package com.tsukimochi.comfyviewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tsukimochi.comfyviewer.data.DateUsage

private data class DeleteAsk(val date: String?, val fullOnly: Boolean)

/** キャッシュの使用量を日付ごとに出して、日付単位で消せる画面 */
@Composable
fun CacheDialog(vm: AppViewModel, onClose: () -> Unit) {
    val images by vm.store.images.collectAsState()
    LaunchedEffect(images) { vm.refreshCacheUsage() }
    var keepFav by remember { mutableStateOf(true) }
    var ask by remember { mutableStateOf<DeleteAsk?>(null) }
    val usage = vm.cacheUsage
    val total = usage.sumOf { it.total }.coerceAtLeast(1)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, "閉じる") }
                    Column {
                        Text("キャッシュの使用量", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("合計 ${fmtBytes(usage.sumOf { it.total })}・${usage.sumOf { it.count }}枚", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Checkbox(keepFav, { keepFav = it })
                    Text("お気に入り（★）は消さずに残す")
                }
                Text("「原寸だけ消す」はサムネを残すから一覧には出たまま。開けばまたPCから取るよ（PCの画像は消えない）",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp))
                LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (usage.isEmpty()) item { Text("キャッシュは空っぽだよ") }
                    items(usage, key = { it.dateKey }) { u -> UsageRow(u, total) { fullOnly -> ask = DeleteAsk(u.dateKey, fullOnly) } }
                }
            }
        }
        ask?.let { a ->
            AlertDialog(
                onDismissRequest = { ask = null },
                title = { Text((a.date?.let { dateLabel(it) } ?: "全部") + if (a.fullOnly) "の原寸を消す？" else "の画像を消す？") },
                text = {
                    Text(
                        (if (a.fullOnly) "原寸だけ消して、サムネは残すよ。" else "スマホからこの日の画像を消すよ（一覧からも消える。同期しても戻らないよ）。") +
                            if (keepFav) "\nお気に入りは残すよ" else "\nお気に入りも消すよ"
                    )
                },
                confirmButton = { TextButton(onClick = { vm.deleteCacheByDate(a.date, a.fullOnly, keepFav); ask = null }) { Text("消す") } },
                dismissButton = { TextButton(onClick = { ask = null }) { Text("やめる") } },
            )
        }
    }
}

@Composable
private fun UsageRow(u: DateUsage, total: Long, onDelete: (fullOnly: Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(dateLabel(u.dateKey), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(fmtBytes(u.total), fontWeight = FontWeight.Bold)
            }
            LinearProgressIndicator(progress = { (u.total.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text("${u.count}枚（原寸 ${u.fullCount}枚 ${fmtBytes(u.fullBytes)}・サムネ ${fmtBytes(u.thumbBytes)}）" +
                if (u.favorites > 0) "・★${u.favorites}" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onDelete(true) }, enabled = u.fullCount > 0, contentPadding = SmallPad) { Text("原寸だけ消す") }
                OutlinedButton(onClick = { onDelete(false) }, contentPadding = SmallPad) { Text("全部消す") }
            }
        }
    }
}
