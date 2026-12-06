package com.tsukimochi.comfyviewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** つながらないときの帯。再接続ボタンつき */
@Composable
fun ConnectionBanner(vm: AppViewModel, offlineNote: String? = null) {
    when (val c = vm.conn) {
        is Conn.Offline -> Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        ) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text(c.message, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                }
                offlineNote?.let {
                    Text(it, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp))
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    Button(onClick = { vm.refreshServer(syncAfter = true) }) {
                        Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(4.dp)); Text("再接続")
                    }
                }
            }
        }
        is Conn.Checking -> Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("サーバーに接続中…", style = MaterialTheme.typography.bodySmall)
        }
        else -> {}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Dropdown(label: String, value: String?, options: List<String>, onSelect: (String?) -> Unit, modifier: Modifier = Modifier, allowDefault: String? = null) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = value ?: (allowDefault ?: ""),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor().fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (allowDefault != null) DropdownMenuItem(text = { Text(allowDefault) }, onClick = { onSelect(null); expanded = false })
            if (options.isEmpty()) DropdownMenuItem(text = { Text("（サーバーから取得できていません）") }, onClick = { expanded = false }, enabled = false)
            options.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { onSelect(o); expanded = false }) }
        }
    }
}

val SmallPad = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp)

fun fmtBytes(b: Long): String = when {
    b >= 1024L * 1024 * 1024 -> "%.2f GB".format(b / 1024.0 / 1024 / 1024)
    b >= 1024L * 1024 -> "%.1f MB".format(b / 1024.0 / 1024)
    b >= 1024 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

private val SLOT_TIME = java.time.format.DateTimeFormatter.ofPattern("M/d HH:mm")

/**
 * 記憶欄（5つ）。saveFrom があれば「ここに保存」、呼び出しは onlySave=false のときだけ。
 * 生成画面からは 呼び出す/保存、画像からは 保存だけ。
 */
@Composable
fun SlotsDialog(vm: AppViewModel, saveFrom: Pair<String, String>?, onDismiss: () -> Unit, onlySave: Boolean = false, title: String = "記憶欄") {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onlySave) Text("どこに保存する？（プロンプトとネガティブを一緒に覚えるよ）", style = MaterialTheme.typography.bodySmall)
                vm.slots.forEachIndexed { i, s ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${i + 1}", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    s?.let { java.time.Instant.ofEpochMilli(it.savedAt).atZone(com.tsukimochi.comfyviewer.core.Workflow.JST).format(SLOT_TIME) + " に保存" } ?: "（空き）",
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (s != null) {
                                Text(s.prompt.ifBlank { "（プロンプトなし）" }, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall)
                                if (s.negative.isNotBlank()) Text("ネガ: " + s.negative, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (!onlySave && s != null) Button(onClick = { vm.loadSlot(i); onDismiss() }, contentPadding = SmallPad) { Text("呼び出す") }
                                if (saveFrom != null) androidx.compose.material3.OutlinedButton(
                                    onClick = { vm.saveSlot(i, saveFrom.first, saveFrom.second); if (onlySave) onDismiss() },
                                    enabled = saveFrom.first.isNotBlank() || saveFrom.second.isNotBlank(), contentPadding = SmallPad,
                                ) { Text(if (s == null) "ここに保存" else "上書き保存") }
                                if (!onlySave && s != null) androidx.compose.material3.TextButton(onClick = { vm.clearSlot(i) }, contentPadding = SmallPad) { Text("空にする") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

/** 翻訳モデルがまだないときの確認 */
@Composable
fun ModelDownloadDialog(vm: AppViewModel, dir: com.tsukimochi.comfyviewer.data.TransDir) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { vm.askModelDownload = null },
        title = { Text("翻訳モデルをダウンロードする？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("スマホの中だけで翻訳するために、日本語の翻訳モデル（約30MB）を1回だけダウンロードするよ。そのあとはオフラインで動いて、プロンプトが外に送られることはないよ。")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(vm.translateWifiOnly, { vm.updateTranslateWifiOnly(it) })
                    Text("Wi-Fiのときだけダウンロード")
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.downloadTranslationModel(then = dir) }) { Text("ダウンロード") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { vm.askModelDownload = null }) { Text("やめる") } },
    )
}
