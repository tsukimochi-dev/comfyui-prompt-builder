package com.tsukimochi.comfyviewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tsukimochi.comfyviewer.data.CachedImage
import java.time.LocalDate

private val WEEK = listOf("月", "火", "水", "木", "金", "土", "日")

fun dateLabel(key: String): String = runCatching {
    val d = LocalDate.parse(key)
    "${d.year}年${d.monthValue}月${d.dayOfMonth}日（${WEEK[d.dayOfWeek.value - 1]}）"
}.getOrDefault(key)

val FAV_COLOR = Color(0xFFFFC107)

@Composable
fun ViewerScreen(vm: AppViewModel, allImages: List<CachedImage>, onOpen: (CachedImage, List<CachedImage>) -> Unit) {
    val images = remember(allImages, vm.favOnly) { if (vm.favOnly) allImages.filter { it.favorite } else allImages }
    val groups = remember(images) { images.groupBy { it.dateKey }.toList() } // images は既に新しい順
    val favCount = remember(allImages) { allImages.count { it.favorite } }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { if (vm.conn !is Conn.Offline) vm.sync() }

    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("ビューアー", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("${allImages.size}枚・" + (vm.syncMessage ?: "ComfyUIの生成履歴"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            if (vm.syncing) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else IconButton(onClick = { vm.sync() }) { Icon(Icons.Filled.Refresh, "履歴を同期") }
        }
        Row(Modifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = !vm.favOnly, onClick = { vm.favOnly = false }, label = { Text("すべて") })
            FilterChip(selected = vm.favOnly, onClick = { vm.favOnly = true }, label = { Text("お気に入り $favCount") },
                leadingIcon = { Icon(Icons.Filled.Star, null, tint = FAV_COLOR, modifier = Modifier.size(18.dp)) })
        }
        ConnectionBanner(vm, offlineNote = if (allImages.isNotEmpty()) "スマホに保存済みの画像は見られるよ" else null)

        if (images.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        vm.favOnly -> "お気に入りはまだないよ。\n全画面で ☆ をタップすると印がつくよ"
                        vm.syncing -> "読み込み中…"
                        else -> "まだ画像がないよ。\n生成するか、つながったら同期してね"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            groups.forEach { (date, list) ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "h_$date") {
                    val bytes = list.sumOf { it.fullBytes ?: 0L }
                    Text("${dateLabel(date)}　${list.size}枚" + if (bytes > 0) "・${fmtBytes(bytes)}" else "",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                }
                items(list, key = { it.key }) { img ->
                    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { onOpen(img, images) }) {
                        AsyncImage(
                            // 一覧はサムネ（長辺400px のJPEG）。原寸は開いたときだけ
                            model = ImageRequest.Builder(ctx).data(vm.store.gridFileOf(img)).size(360).build(),
                            contentDescription = img.filename,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (img.favorite) Icon(Icons.Filled.Star, "お気に入り", tint = FAV_COLOR,
                            modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp))
                        Text(
                            (img.fullBytes?.let { fmtBytes(it) } ?: "—") + if (img.hasFull) "" else "☁",
                            color = Color.White, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp)
                                .background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            }
        }
    }
}
