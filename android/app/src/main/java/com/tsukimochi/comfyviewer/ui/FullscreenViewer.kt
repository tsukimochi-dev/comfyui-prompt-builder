package com.tsukimochi.comfyviewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tsukimochi.comfyviewer.data.CachedImage
import java.time.Instant
import java.time.format.DateTimeFormatter
import com.tsukimochi.comfyviewer.core.Workflow

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FullscreenViewer(vm: AppViewModel, images: List<CachedImage>, startIndex: Int, onClose: () -> Unit) {
    val pager = rememberPagerState(initialPage = startIndex) { images.size }
    var zoomed by remember { mutableStateOf(false) }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    var showUi by remember { mutableStateOf(true) }
    var regenFor by remember { mutableStateOf<CachedImage?>(null) }
    var slotFor by remember { mutableStateOf<CachedImage?>(null) }
    // v3.3: 長押しメニュー（コピー / ダウンロード）
    var menuFor by remember { mutableStateOf<CachedImage?>(null) }
    var pendingDownload by remember { mutableStateOf<CachedImage?>(null) }
    val permLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        val img = pendingDownload; pendingDownload = null
        if (img != null) { if (ok) vm.downloadImage(img, legacyGranted = true) else vm.toast = "許可がないので保存しなかったよ" }
    }
    menuFor?.let { opened ->
        // ページャーの一覧は開いたときのものなので、原寸を取ったあとの最新を見る
        val img = vm.store.images.collectAsState().value.firstOrNull { it.key == opened.key } ?: opened
        AlertDialog(
            onDismissRequest = { menuFor = null },
            modifier = Modifier.testTag("imageMenu"),
            title = { Text("この画像", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!img.hasFull) Text("原寸を取ってる途中だよ。取れたら使えるよ", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { menuFor = null; vm.copyImage(img) }, enabled = img.hasFull,
                        modifier = Modifier.fillMaxWidth().testTag("menu:copy")) { Text("📋 コピー", modifier = Modifier.fillMaxWidth()) }
                    TextButton(onClick = {
                        menuFor = null
                        if (!vm.downloadImage(img)) { pendingDownload = img; permLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) }
                    }, enabled = img.hasFull, modifier = Modifier.fillMaxWidth().testTag("menu:download")) { Text("⬇ ダウンロード", modifier = Modifier.fillMaxWidth()) }
                    Text("保存先は Download/ComfyViewer（ギャラリーには出ないよ）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { menuFor = null }) { Text("閉じる") } },
        )
    }
    // 開いたページ（と両隣）の原寸を取りに行く。一覧はサムネだけなので
    LaunchedEffect(pager.currentPage, images.size) {
        images.getOrNull(pager.currentPage)?.let { vm.ensureFull(it) }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, userScrollEnabled = !zoomed, key = { images[it].key }, beyondBoundsPageCount = 1) { page ->
            ZoomableImage(
                vm = vm, img = images[page],
                onZoomChange = { if (page == pager.currentPage) zoomed = it },
                onTap = { showUi = !showUi },
                onLongPress = { menuFor = images[page] },
            )
        }
        val cur = images.getOrNull(pager.currentPage)
        AnimatedVisibility(showUi, modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color(0x99000000)).statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, "戻る", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text("${pager.currentPage + 1} / ${images.size}", color = Color.White, fontWeight = FontWeight.Bold)
                    cur?.let {
                        val size = it.fullBytes?.let { b -> fmtBytes(b) } ?: "サイズ不明"
                        val dims = it.params?.takeIf { p -> p.width > 0 && p.height > 0 }?.let { p -> "・${p.width}×${p.height}" } ?: ""
                        Text(dateLabel(it.dateKey) + "・" + size + dims + if (it.hasFull) "" else "（原寸取得前）",
                            color = Color(0xFFBBBBBB), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                }
                if (cur != null) IconButton(onClick = { vm.toggleFavorite(cur) }) {
                    if (cur.favorite) Icon(Icons.Filled.Star, "お気に入りから外す", tint = FAV_COLOR)
                    else Text("☆", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                }
                IconButton(onClick = { showInfo = !showInfo }) { Icon(Icons.Filled.Info, "プロンプト", tint = Color.White) }
            }
        }
        if (cur != null) AnimatedVisibility(showUi, modifier = Modifier.align(Alignment.BottomCenter)) {
            Column(
                Modifier.fillMaxWidth().background(Color(0xCC000000)).navigationBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val p = cur.params
                if (showInfo) {
                    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (p == null) Text("設定情報なし", color = Color.White)
                                else {
                                    Label("プロンプト"); Text(p.prompt.ifBlank { "（なし）" }, color = Color.White)
                                    Label("ネガティブ"); Text(p.negative.ifBlank { "（なし）" }, color = Color(0xFFDDDDDD))
                                    Label("設定")
                                    Text(buildString {
                                        append("シード ${p.seed}"); if (p.width > 0 && p.height > 0) append("　サイズ ${p.width}×${p.height}")
                                        p.steps?.let { append("　ステップ $it") }
                                        p.cfg?.let { append("　CFG $it") }
                                        p.sampler?.let { append("\nサンプラー $it") }
                                        p.scheduler?.let { append(" / $it") }
                                        p.ckpt?.let { append("\nモデル $it") }
                                    }, color = Color(0xFFDDDDDD), style = MaterialTheme.typography.bodySmall)
                                }
                                Text("ファイル ${cur.subfolder.ifEmpty { "." }}/${cur.filename}・" + (cur.fullBytes?.let { fmtBytes(it) } ?: "サイズ不明"),
                                    color = Color(0xFF999999), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                } else if (p != null) {
                    Text(p.prompt, color = Color.White, maxLines = 2, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth())
                }
                vm.fullErrors[cur.key]?.let { Text(it, color = Color(0xFFFFB4A9), style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { regenFor = cur }, enabled = p != null, contentPadding = SmallPad) {
                        Icon(Icons.Filled.Refresh, null); Text(" 同じ設定で描き直す")
                    }
                    OutlinedButton(onClick = { vm.restorePartsFromImage(cur); onClose() }, enabled = p != null, contentPadding = SmallPad) {
                        Text("🧩 部品に戻して編集", color = Color.White)
                    }
                    OutlinedButton(onClick = { slotFor = cur }, enabled = p != null, contentPadding = SmallPad) {
                        Icon(Icons.Filled.List, null, tint = Color.White); Text(" このプロンプトを記憶欄に保存", color = Color.White)
                    }
                    TextButton(onClick = { showInfo = !showInfo }) { Text(if (showInfo) "閉じる" else "プロンプトを見る") }
                }
            }
        }
    }

    slotFor?.let { img ->
        val p = img.params
        if (p != null) SlotsDialog(vm, saveFrom = p.prompt to p.negative, onDismiss = { slotFor = null }, onlySave = true,
            title = "このプロンプトを記憶欄に保存")
    }

    regenFor?.let { img ->
        AlertDialog(
            onDismissRequest = { regenFor = null },
            title = { Text("同じ設定で描き直す") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("シードはどうする？")
                    Button(onClick = { regenFor = null; vm.regenerate(img, sameSeed = false, startNow = true) }, modifier = Modifier.fillMaxWidth()) { Text("新しいシードで生成") }
                    Button(onClick = { regenFor = null; vm.regenerate(img, sameSeed = true, startNow = true) }, modifier = Modifier.fillMaxWidth()) { Text("同じシードで生成") }
                    TextButton(onClick = { regenFor = null; vm.regenerate(img, sameSeed = true, startNow = false) }, modifier = Modifier.fillMaxWidth()) { Text("生成画面で編集してから") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { regenFor = null }) { Text("やめる") } },
        )
    }
}

@Composable
private fun Label(t: String) = Text(t, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)

/** ピンチズーム・パン・ダブルタップ拡大。等倍のときは横スワイプをページャーに渡す */
@Composable
fun ZoomableImage(vm: AppViewModel, img: CachedImage, onZoomChange: (Boolean) -> Unit, onTap: () -> Unit, onLongPress: () -> Unit = {}) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val ctx = LocalContext.current

    fun clamp(o: Offset, s: Float): Offset {
        val mx = size.width * (s - 1f) / 2f
        val my = size.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }
    fun apply(s: Float, o: Offset) {
        val ns = s.coerceIn(1f, 8f)
        scale = ns
        offset = if (ns <= 1.001f) Offset.Zero else clamp(o, ns)
        onZoomChange(ns > 1.001f)
    }

    Box(
        Modifier.fillMaxSize().testTag("zoomable:" + img.key)
            .onSizeChanged { size = it }
            .pointerInput(img.key) {
                detectTapGestures(
                    onTap = { onTap() },
                    onLongPress = { onLongPress() },
                    onDoubleTap = { tap ->
                        if (scale > 1.001f) apply(1f, Offset.Zero)
                        else {
                            val s = 2.5f
                            val center = Offset(size.width / 2f, size.height / 2f)
                            apply(s, (center - tap) * (s - 1f))
                        }
                    },
                )
            }
            .pointerInput(img.key) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2 || scale > 1.001f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val ns = (scale * zoom).coerceIn(1f, 8f)
                            apply(ns, offset * (ns / scale) + pan)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val data = if (img.hasFull) vm.store.fileOf(img) else vm.store.gridFileOf(img)
        AsyncImage(
            model = ImageRequest.Builder(ctx).data(data).size(if (img.hasFull) coil.size.Size.ORIGINAL else coil.size.Size(600, 600)).build(),
            contentDescription = img.filename,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale
                translationX = offset.x; translationY = offset.y
            },
        )
        if (!img.hasFull && vm.fullLoading[img.key] == true) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White)
                Text("原寸を取得中…", color = Color.White, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.background(Color(0x88000000)).padding(4.dp))
            }
        }
    }
}
